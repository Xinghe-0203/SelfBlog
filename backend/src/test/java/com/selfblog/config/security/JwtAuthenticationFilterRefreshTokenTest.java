package com.selfblog.config.security;

import com.selfblog.utils.JwtUtils;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 回归：刷新令牌只能在刷新端点上使用。
 *
 * <p>旧判断是 {@code uri.endsWith("/user/refresh")} —— 后缀匹配。它意味着「任何以该后缀结尾的
 * 路径」都会接受有效期 7 天的刷新令牌作为访问凭据。当前没有这样的路由，所以不构成可利用漏洞；
 * 但这是一颗地雷：以后新增一条同后缀的路由，长效令牌就会悄悄变成可用的访问凭据。
 * 现在改为精确匹配刷新端点本身。</p>
 */
@DisplayName("刷新令牌只能用于刷新端点")
class JwtAuthenticationFilterRefreshTokenTest {

    private static final String REFRESH_TOKEN = "a-refresh-token";
    private static final String JSON_401 = "{\"code\":401,\"message\":\"Refresh token cannot be used for API access\"}";

    private JwtAuthenticationFilter filter;
    private JwtUtils jwtUtils;

    @BeforeEach
    void setUp() {
        jwtUtils = mock(JwtUtils.class);
        when(jwtUtils.extractTokenFromRequest(any())).thenReturn(REFRESH_TOKEN);
        when(jwtUtils.isRefreshToken(REFRESH_TOKEN)).thenReturn(true);
        filter = new JwtAuthenticationFilter();
        ReflectionTestUtils.setField(filter, "jwtUtils", jwtUtils);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("刷新端点本身放行（带与不带 /api 前缀两种形态）")
    void refreshTokenIsAllowedOnTheRefreshEndpoint() throws Exception {
        assertTrue(reachesChain("/api/user/refresh"));
        assertTrue(reachesChain("/user/refresh"));
    }

    @Test
    @DisplayName("仅后缀相同的其它路径一律拒绝（旧实现会放行）")
    void refreshTokenIsRefusedOnPathsWithTheSameSuffix() throws Exception {
        assertFalse(reachesChain("/api/admin/notes/user/refresh"));
        assertFalse(reachesChain("/api/user/refresh/extra"));
        assertFalse(reachesChain("/api/user/refresh-all"));
        assertFalse(reachesChain("/user/refresh/sub"));
    }

    @Test
    @DisplayName("普通接口上使用刷新令牌：401，过滤器链不再继续")
    void refreshTokenIsRefusedOnOrdinaryEndpoints() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/post/draft/latest");
        request.addHeader("Authorization", "Bearer " + REFRESH_TOKEN);
        AtomicBoolean reached = new AtomicBoolean();
        FilterChain chain = (req, res) -> reached.set(true);

        filter.doFilter(request, response, chain);

        assertFalse(reached.get());
        assertEquals(401, response.getStatus());
        assertEquals(JSON_401, response.getContentAsString());
    }

    @Test
    @DisplayName("精确匹配判定本身")
    void refreshEndpointMatchIsExact() {
        assertTrue(JwtAuthenticationFilter.isRefreshEndpoint("/api/user/refresh"));
        assertTrue(JwtAuthenticationFilter.isRefreshEndpoint("/user/refresh"));
        assertFalse(JwtAuthenticationFilter.isRefreshEndpoint("/api/admin/x/user/refresh"));
        assertFalse(JwtAuthenticationFilter.isRefreshEndpoint("/api/user/refresh/"));
        assertFalse(JwtAuthenticationFilter.isRefreshEndpoint(null));
    }

    /** 带刷新令牌访问 uri，返回过滤器是否把请求交给了下游。 */
    private boolean reachesChain(String uri) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", uri);
        request.addHeader("Authorization", "Bearer " + REFRESH_TOKEN);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean reached = new AtomicBoolean();
        filter.doFilter(request, response, (req, res) -> reached.set(true));
        return reached.get();
    }
}
