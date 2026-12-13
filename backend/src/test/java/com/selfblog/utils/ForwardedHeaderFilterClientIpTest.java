package com.selfblog.utils;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.filter.ForwardedHeaderFilter;

import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 回归：经真实的 {@link ForwardedHeaderFilter}（{@code server.forward-headers-strategy=framework}，
 * 本项目的默认值）之后，客户端 IP 解析仍以真实 TCP 对端为信任起点。
 *
 * <p><b>2026-12-12 线上可复现的缺陷</b>：12-01 为修复反向代理下的 CORS 问题启用了 framework 策略。
 * Spring 的这个过滤器会<b>无条件</b>（不区分对端是否可信）用 {@code Forwarded: for=} /
 * {@code X-Forwarded-For} 改写包装后请求的 {@code getRemoteAddr()}，并把转发头对下游隐藏。
 * 于是 {@link LogUtils#getClientIp} 的可信代理白名单拿到的是攻击者填的地址——
 * 任何直连客户端伪造一个 {@code X-Forwarded-For} 就能换一个限流桶、伪造审计日志里的 IP。
 * 实测：从非环回地址直连并伪造 {@code X-Forwarded-For: 203.0.113.9}，审计日志记录的 clientIp
 * 正是 203.0.113.9。</p>
 *
 * <p>本测试直接让请求穿过真实的过滤器，在过滤器下游取包装后的请求做断言，
 * 因此同时钉住两件事：① 过滤器确实改写了 {@code getRemoteAddr()}（缺陷成立的前提）；
 * ② 修复后的解析不受它影响。</p>
 */
@DisplayName("经 ForwardedHeaderFilter 后的客户端 IP 归属")
class ForwardedHeaderFilterClientIpTest {

    private final ForwardedHeaderFilter filter = new ForwardedHeaderFilter();

    @BeforeEach
    @AfterEach
    void resetTrustedProxies() {
        LogUtils.configureTrustedProxies(null);
    }

    @Test
    @DisplayName("非可信直连对端伪造 X-Forwarded-For：过滤器会改写地址，但解析仍归因到真实对端")
    void untrustedPeerCannotForgeItsIpThroughTheFilter() throws Exception {
        MockHttpServletRequest raw = new MockHttpServletRequest("GET", "/api/user/login");
        raw.setRemoteAddr("10.44.193.36");
        raw.addHeader("X-Forwarded-For", "203.0.113.9");

        jakarta.servlet.http.HttpServletRequest downstream = passThroughFilter(raw);

        // ① 缺陷前提：包装后的 getRemoteAddr 已被攻击者控制的头改写，且转发头对下游不可见。
        assertEquals("203.0.113.9", downstream.getRemoteAddr());
        assertNull(downstream.getHeader("X-Forwarded-For"));

        // ② 修复后：信任起点是最内层请求上的真实对端，非可信对端的伪造头被忽略。
        assertEquals("10.44.193.36", LogUtils.getClientIp(downstream));
    }

    @Test
    @DisplayName("非可信直连对端伪造 Forwarded: for= 同样无效")
    void untrustedPeerCannotForgeItsIpWithForwardedHeader() throws Exception {
        MockHttpServletRequest raw = new MockHttpServletRequest("GET", "/api/user/login");
        raw.setRemoteAddr("10.44.193.36");
        raw.addHeader("Forwarded", "for=198.51.100.77");

        jakarta.servlet.http.HttpServletRequest downstream = passThroughFilter(raw);

        assertEquals("198.51.100.77", downstream.getRemoteAddr());
        assertEquals("10.44.193.36", LogUtils.getClientIp(downstream));
    }

    @Test
    @DisplayName("可信代理后从右向左解析：客户端自带的最左一节不被采信")
    void trustedProxyChainIsWalkedRightToLeftBehindTheFilter() throws Exception {
        MockHttpServletRequest raw = new MockHttpServletRequest("GET", "/api/user/login");
        raw.setRemoteAddr("127.0.0.1");
        // nginx $proxy_add_x_forwarded_for：左边是客户端自己带来的，右边才是代理看到的对端。
        raw.addHeader("X-Forwarded-For", "6.6.6.6, 203.0.113.7");

        jakarta.servlet.http.HttpServletRequest downstream = passThroughFilter(raw);

        // Spring 自己的解析取最左一节（客户端可控）——不能把客户端 IP 交给它决定。
        assertEquals("6.6.6.6", downstream.getRemoteAddr());
        assertEquals("203.0.113.7", LogUtils.getClientIp(downstream));
    }

    @Test
    @DisplayName("限流归属：同一真实对端换着伪造头，得到的仍是同一个限流桶键")
    void rateLimitBucketKeyIsStableUnderForgedHeaders() throws Exception {
        String first = LogUtils.getClientIp(passThroughFilter(forged("203.0.113.1")));
        String second = LogUtils.getClientIp(passThroughFilter(forged("203.0.113.2")));
        String third = LogUtils.getClientIp(passThroughFilter(forged("198.51.100.3")));

        assertEquals(first, second);
        assertEquals(first, third);
        assertEquals("10.44.193.36", first);
    }

    private static MockHttpServletRequest forged(String forwardedFor) {
        MockHttpServletRequest raw = new MockHttpServletRequest("GET", "/api/guest-comments");
        raw.setRemoteAddr("10.44.193.36");
        raw.addHeader("X-Forwarded-For", forwardedFor);
        return raw;
    }

    /** 让请求穿过滤滤器，返回过滤器交给下游的（已包装的）请求。 */
    private jakarta.servlet.http.HttpServletRequest passThroughFilter(MockHttpServletRequest raw) throws Exception {
        AtomicReference<jakarta.servlet.http.HttpServletRequest> seen = new AtomicReference<>();
        FilterChain chain = (request, response) -> seen.set((jakarta.servlet.http.HttpServletRequest) request);
        filter.doFilter(raw, new MockHttpServletResponse(), chain);
        return seen.get();
    }
}
