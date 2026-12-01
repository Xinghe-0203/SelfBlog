package com.selfblog.config.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * CORS 的作用范围：**只覆盖 /api 与 /uploads**，绝不覆盖页面与静态产物。
 *
 * <p>2026-11-30 线上事故：{@code registerCorsConfiguration("/**", …)} 让浏览器加载
 * {@code /assets/index-xxx.css|js} 时（同源请求也会带 {@code Origin}）落到白名单校验，
 * 而作者的白名单通常只写了开发地址 → 浏览器拿到 <b>403</b>，页面完全没有样式；
 * 但 {@code curl} 不带 {@code Origin}，同一文件返回 200，于是看起来像「jar 里没有前端产物」。</p>
 *
 * <p>这里钉住两件事：</p>
 * <ol>
 *   <li>页面/静态资源路径**拿不到** CorsConfiguration（值为 null ⇒ CorsFilter 直接放行）；</li>
 *   <li>接口与上传资源仍然按白名单校验（跨域调用该被拒的时候还是被拒）。</li>
 * </ol>
 */
class CorsScopeTest {

    private CorsConfigurationSource source(String allowed) {
        SecurityConfig config = new SecurityConfig();
        ReflectionTestUtils.setField(config, "allowedOrigins", allowed);
        return config.corsConfigurationSource();
    }

    private static CorsConfiguration forPath(CorsConfigurationSource source, String path) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
        return source.getCorsConfiguration(request);
    }

    @Test
    void pagesAndBundledAssetsAreNeverSubjectToCors() {
        CorsConfigurationSource source = source("http://localhost:3000");
        // 这些路径都是同源资源：浏览器带 Origin 也不能被白名单拦下（否则就是白屏/无样式）。
        for (String path : new String[]{
                "/", "/admin", "/post/12", "/tags", "/pages/about",
                "/assets/index-abc123.js", "/assets/index-abc123.css",
                "/favicon.svg", "/seo-reading.css", "/feed.xml", "/atom.xml", "/sitemap.xml"}) {
            assertNull(forPath(source, path), path + " 不应受 CORS 约束");
        }
    }

    @Test
    void apiAndUploadsStillHonourTheAllowList() {
        CorsConfigurationSource source = source("http://localhost:3000");
        CorsConfiguration api = forPath(source, "/api/site/public");
        assertNotNull(api, "/api 必须仍走 CORS 校验");
        assertEquals(Boolean.TRUE, api.getAllowCredentials());
        assertEquals(java.util.List.of("http://localhost:3000"), api.getAllowedOriginPatterns());

        assertNotNull(forPath(source, "/uploads/site-assets/background/a.png"), "/uploads 仍走 CORS");
    }

    @Test
    void wildcardOriginsAreStillRejected() {
        CorsConfigurationSource source = source("http://localhost:3000,https://evil.*");
        CorsConfiguration api = forPath(source, "/api/site/public");
        assertNotNull(api);
        assertFalse(api.getAllowedOriginPatterns().contains("https://evil.*"),
                "以 * 结尾的来源必须被丢弃");
    }

    @Test
    void anUnlistedOriginIsNotReflectedBack() {
        CorsConfigurationSource source = source("http://localhost:3000");
        CorsConfiguration api = forPath(source, "/api/site/public");
        assertNotNull(api);
        assertEquals(java.util.List.of("http://localhost:3000"), api.getAllowedOriginPatterns());
        // checkOrigin 返回 String（允许则返回规范化的 origin，拒绝则 null）
        assertNull(api.checkOrigin("https://blog.example.com"),
                "白名单外的来源不得被判为允许（跨域请求会 403，这是期望行为）");
    }

    /** 空来源表也要能构造（不能因为配置为空而在启动期抛异常）。 */
    @Test
    void emptyAllowListDoesNotBreakStartup() {
        CorsConfigurationSource source = source("");
        assertNotNull(source);
        assertNull(forPath(source, "/"), "页面仍不参与 CORS");
        assertEquals(new UrlBasedCorsConfigurationSource().getClass(), source.getClass());
    }
}
