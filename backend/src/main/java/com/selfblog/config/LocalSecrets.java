package com.selfblog.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Map;

/** 单机安装的密钥文件。置于持久化数据目录，远离静态资源和上传目录。 */
@Slf4j
@Component
public class LocalSecrets {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String PENDING = "!setup!";
    private static final String CODE_FILE = "setup-code.txt";
    private final Path directory;

    public LocalSecrets() {
        this(Path.of("data", ".selfblog"));
    }

    public LocalSecrets(Path directory) {
        this.directory = directory;
    }

    /** 在解析 jwt.secret 与访客哈希密钥之前提供同一个稳定值。 */
    public void configureJwt(ConfigurableEnvironment env) {
        if (!env.getProperty("JWT_SECRET", "").isBlank()) {
            return;
        }
        String key = readOrCreate("jwt.key", 32);
        // Compose 会把 JWT_SECRET 作为空环境变量传入。Spring 对系统环境做别名解析，
        // 此时直接查 jwt.secret 会命中空串而非 application.yml 的引用；两个名字都要兜底。
        // 若已明确指定非空的 --jwt.secret，仍保留其优先级。
        Map<String, Object> defaults = env.getProperty("jwt.secret", "").isBlank()
                ? Map.of("JWT_SECRET", key, "jwt.secret", key)
                : Map.of("JWT_SECRET", key);
        env.getPropertySources().addFirst(new MapPropertySource("selfblogLocalKey", defaults));
    }

    public String pendingPassword() {
        String code = readOrCreate(CODE_FILE, 16);
        log.info("请打开作者入口，用服务器上的 {} 设置首次登录密码", directory.resolve(CODE_FILE).toAbsolutePath());
        return digest(code);
    }

    public static boolean isPending(String hash) {
        return hash != null && hash.startsWith(PENDING);
    }

    public static boolean matchesCode(String code, String hash) {
        return isPending(hash) && code != null && MessageDigest.isEqual(
                digest(code).getBytes(StandardCharsets.US_ASCII), hash.getBytes(StandardCharsets.US_ASCII));
    }

    // 128 位随机设置码，数据库只存带标记的摘要，永远无法作为 BCrypt 密码通过普通登录。
    private static String digest(String code) {
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest(code.getBytes(StandardCharsets.UTF_8));
            return PENDING + HexFormat.of().formatHex(bytes);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    public void removeCode() {
        try {
            Files.deleteIfExists(directory.resolve(CODE_FILE));
        } catch (IOException ex) {
            // 数据库中的条件更新已经使设置码失效。
            log.warn("设置码已失效，请手动清理 {}", directory.resolve(CODE_FILE));
        }
    }

    private synchronized String readOrCreate(String name, int bytes) {
        Path path = directory.resolve(name);
        try {
            boolean posix = directory.getFileSystem().supportedFileAttributeViews().contains("posix");
            if (posix) {
                Files.createDirectories(directory, PosixFilePermissions.asFileAttribute(
                        PosixFilePermissions.fromString("rwx------")));
            } else {
                Files.createDirectories(directory);
            }
            if (Files.isSymbolicLink(directory)) {
                throw new IOException("密钥目录不能是符号链接");
            }
            if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) {
                byte[] random = new byte[bytes];
                RANDOM.nextBytes(random);
                Path tmp = Files.createTempFile(directory, ".secret-", ".tmp");
                try {
                    Files.writeString(tmp, HexFormat.of().formatHex(random), StandardOpenOption.WRITE);
                    // 同目录发布完整文件，不能覆盖并发启动的另一实例已生成的密钥。
                    Files.move(tmp, path);
                } catch (FileAlreadyExistsException ignored) {
                    // 读取已发布的值。
                } finally {
                    Files.deleteIfExists(tmp);
                }
            }
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) > 256) {
                throw new IOException("密钥文件类型或长度异常");
            }
            String value = Files.readString(path).strip();
            if (value.length() != bytes * 2 || !value.matches("[0-9a-f]+")) {
                throw new IOException("密钥格式异常，请从备份恢复");
            }
            return value;
        } catch (IOException e) {
            throw new IllegalStateException("无法加载 " + path.toAbsolutePath() + "，请检查权限或备份", e);
        }
    }
}
