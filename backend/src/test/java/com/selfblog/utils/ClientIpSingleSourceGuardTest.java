package com.selfblog.utils;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 守护：客户端 IP 只能有一个来源。
 *
 * <p>2026-12-12 修复的缺陷根因是「两套取 IP 的办法」：{@code LogUtils.getClientIp} 带可信代理校验，
 * 而浏览量去重直接读请求的对端地址。启用 {@code server.forward-headers-strategy=framework} 后，
 * 后者的值由任何客户端都能伪造的转发头决定。这里把约定固化成测试：主代码里除
 * {@code LogUtils} 外，任何地方都不得直接调用 {@code getRemoteAddr()} ——
 * 需要客户端 IP 一律走 {@link LogUtils#getClientIp}。</p>
 */
@DisplayName("客户端 IP 单一来源守护")
class ClientIpSingleSourceGuardTest {

    private static final String FORBIDDEN_CALL = "getRemoteAddr(";

    @Test
    @DisplayName("除 LogUtils 外，主代码不得直接读取 getRemoteAddr()")
    void onlyLogUtilsMayReadRemoteAddrDirectly() throws IOException {
        Path root = Path.of("src", "main", "java");
        assertFalse(Files.notExists(root), "找不到主代码目录，测试工作目录应为 backend/");

        List<String> offenders;
        try (Stream<Path> files = Files.walk(root)) {
            offenders = files.filter(path -> path.toString().endsWith(".java"))
                    .filter(path -> !path.endsWith("LogUtils.java"))
                    .filter(ClientIpSingleSourceGuardTest::readsRemoteAddr)
                    .map(root::relativize)
                    .map(Path::toString)
                    .sorted()
                    .toList();
        }

        assertTrue(offenders.isEmpty(),
                "以下文件直接读取了 getRemoteAddr()，其值会被 ForwardedHeaderFilter 按客户端可伪造的转发头改写；"
                        + "请改用 LogUtils.getClientIp(request)：" + offenders);
    }

    @Test
    @DisplayName("守护本身有效：真实调用会被识别，注释里的提及不会误报")
    void guardDetectsCallsButNotComments() {
        assertTrue(readsRemoteAddr("String ip = request.getRemoteAddr();"));
        assertTrue(readsRemoteAddr("String a = \"http://x\";\nString b = req.getRemoteAddr();"));
        assertFalse(readsRemoteAddr("// 旧实现是 request.getRemoteAddr()，已被替换"));
        assertFalse(readsRemoteAddr("/** 此前直接读 {@code getRemoteAddr()} */\nString ip = LogUtils.getClientIp(r);"));
    }

    private static boolean readsRemoteAddr(String source) {
        // 先去掉注释：只看可执行代码里的调用，文档里「提到」这个方法不算违规。
        String withoutBlockComments = source.replaceAll("(?s)/\\*.*?\\*/", "");
        String withoutLineComments = withoutBlockComments.replaceAll("(?m)(^|\\s)//.*$", "$1");
        return withoutLineComments.contains(FORBIDDEN_CALL);
    }

    private static boolean readsRemoteAddr(Path file) {
        try {
            return readsRemoteAddr(Files.readString(file));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
