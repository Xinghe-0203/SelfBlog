package com.selfblog.config.security;

import com.selfblog.utils.LogUtils;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Spring Security 配置类
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    private static final Logger log = LoggerFactory.getLogger(SecurityConfig.class);

    @Autowired
    private JwtAuthenticationFilter jwtAuthenticationFilter;

    /**
     * CORS 允许的来源列表
     * 可通过环境变量 CORS_ALLOWED_ORIGINS 配置，多个来源用逗号分隔
     * 示例: http://localhost:8080,http://127.0.0.1:8080,https://selfblog.com
     */
    @Value("${cors.allowed-origins:http://localhost:3000,http://localhost:8825,http://127.0.0.1:3000,http://127.0.0.1:8825}")
    private String allowedOrigins;

    @Value("${bcrypt.strength:12}")
    private int bcryptStrength;

    @Value("${app.single-author-mode:true}")
    private boolean singleAuthorMode;

    @Value("${app.api-prefix:/api}")
    private String apiPrefix;

    /**
     * 站点对外地址（`SITE_BASE_URL`）。它会被自动并入 CORS 允许列表：
     * 部署在反向代理后时，浏览器发来的 {@code Origin} 就是它，而应用内看到的
     * scheme/host 可能已经被代理改写（见 {@code server.forward-headers-strategy}）。
     * 只要把「站点自己的 origin」始终视为同源，就不会出现「浏览器登录 403、
     * curl 登录成功」这种诡异现象。
     */
    @Value("${SITE_BASE_URL:}")
    private String siteBaseUrl;

    /** 后台「网站设置 → 网站域名」里配置的 origin（可能与环境变量不同）。 */
    @org.springframework.beans.factory.annotation.Autowired
    @org.springframework.context.annotation.Lazy
    private com.selfblog.service.site.SiteSettingsService siteSettingsService;

    @Bean
    public BCryptPasswordEncoder passwordEncoder() {
        // 启动期显式记录生效的 bcrypt cost：运维据此确认密码校验强度未被调低。
        // cost 每 +1 约翻倍 CPU 耗时（cost=12 单次 matches 实测约 0.4-0.5s），
        // 登录链路已把 BCrypt 移出数据库事务，因此不再独占连接。
        if (bcryptStrength < 12) {
            log.warn("bcrypt.strength={} 低于推荐值 12，密码哈希强度被调低，请确认这是有意配置", bcryptStrength);
        } else {
            log.info("BCrypt password encoder initialized with strength={}", bcryptStrength);
        }
        return new BCryptPasswordEncoder(bcryptStrength);
    }

    /**
     * CORS 只作用于**接口与上传资源**，绝不覆盖页面与静态产物。
     *
     * <p><b>为什么必须收窄（2026-11-30 线上事故）</b>：此前这里是
     * {@code registerCorsConfiguration("/**", …)}，于是任何带 {@code Origin} 头的请求
     * 都要过一遍白名单。浏览器加载 {@code <script src="/assets/index-xxx.js">} 与
     * {@code <link href="/assets/index-xxx.css">} 时会带上 {@code Origin}（同源请求在
     * Chromium 上也发），而作者的 {@code CORS_ALLOWED_ORIGINS} 通常只写了开发地址
     * （{@code http://localhost:3000}）。结果就是：</p>
     *
     * <ul>
     *   <li>{@code curl} 直接取 {@code /assets/*.css} → <b>200</b>（没有 Origin 头）；</li>
     *   <li>浏览器取同一个文件 → <b>403</b>（带了 Origin，不在白名单）→ 页面完全没有样式，
     *       控制台报 {@code Refused to apply style … MIME type ('')}。</li>
     * </ul>
     *
     * <p>看起来像「jar 里没有前端产物」，其实是 CORS 拒绝。页面与静态资源是**同源**的，
     * 本来就不需要任何 CORS 头；只有跨域调用 {@code /api} 或加载 {@code /uploads}
     * （例如 Vercel 前置代理、独立前端域）才需要。所以这里只注册这两个前缀 ——
     * {@link UrlBasedCorsConfigurationSource} 对未匹配的路径返回 {@code null}，
     * {@code CorsFilter} 随即放行，不会再产出 403。</p>
     */
    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();
        List<String> origins = Arrays.asList(allowedOrigins.split(","));
        for (String origin : origins) {
            String trimmed = origin.trim();
            if (trimmed.isEmpty()) continue;
            if (trimmed.endsWith("*")) {
                log.warn("CORS 配置包含通配符，已拒绝: {}", trimmed);
                continue;
            }
            configuration.addAllowedOriginPattern(trimmed);
        }
        configuration.addAllowedHeader("Authorization");
        configuration.addAllowedHeader("Content-Type");
        configuration.addAllowedHeader("Refresh-Token");
        configuration.addAllowedHeader("X-Requested-With");
        configuration.addAllowedHeader("X-Trace-Id");
        configuration.addAllowedHeader("X-XSRF-TOKEN");
        configuration.addAllowedHeader("X-Visitor-Id");
        configuration.addAllowedMethod(HttpMethod.GET);
        configuration.addAllowedMethod(HttpMethod.POST);
        configuration.addAllowedMethod(HttpMethod.PUT);
        configuration.addAllowedMethod(HttpMethod.DELETE);
        configuration.addAllowedMethod(HttpMethod.PATCH);
        configuration.addAllowedMethod(HttpMethod.OPTIONS);
        configuration.setAllowCredentials(true);
        configuration.setMaxAge(3600L);

        // 站点自己的对外地址永远视为同源：反向代理后浏览器发来的 Origin 就是它，
        // 而应用内的 scheme/host 可能已被代理改写。不并入就会「浏览器 403、curl 200」。
        List<String> sameSiteOrigins = siteOrigins();
        for (String origin : sameSiteOrigins) {
            configuration.addAllowedOriginPattern(origin);
        }
        if (!sameSiteOrigins.isEmpty()) {
            log.info("CORS 自动并入站点自身 origin: {}", sameSiteOrigins);
        }

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        // 只有接口与上传资源走 CORS；页面、SPA 路由、/assets/*、/favicon、订阅源、
        // sitemap、/seo-reading.css 一律不进 CORS 过滤（它们是同源资源）。
        source.registerCorsConfiguration("/api/**", configuration);
        source.registerCorsConfiguration("/uploads/**", configuration);
        return source;
    }

    /**
     * 站点自己的对外 origin（环境变量 {@code SITE_BASE_URL} 与后台设置的合并结果）。
     *
     * <p>两处来源都可能为空或非法，非法值一律丢弃（它们会被 `SiteOrigin` 判为无效并回落），
     * 绝不能因为一个脏值把 CORS 白名单写坏。</p>
     */
    private List<String> siteOrigins() {
        List<String> origins = new ArrayList<>();
        addSiteOrigin(origins, siteBaseUrl);
        try {
            String stored = siteSettingsService.getSettings().get("siteBaseUrl");
            addSiteOrigin(origins, stored);
        } catch (RuntimeException e) {
            // 启动早期设置表可能还没准备好：拿不到就算了，环境变量那条仍然有效。
            log.debug("读取后台 siteBaseUrl 失败（忽略）: {}", e.getClass().getSimpleName());
        }
        return origins;
    }

    /** 只接受 http(s) origin（无 userinfo / path / query / fragment），并去掉结尾斜杠。 */
    private void addSiteOrigin(List<String> target, String raw) {
        String value = raw == null ? "" : raw.trim();
        if (value.isEmpty()) return;
        // origin 里出现逗号说明被写成了列表（会产生启动失败，这里直接忽略该值）
        if (value.indexOf(',') >= 0 || value.indexOf('%') >= 0 || value.indexOf('\\') >= 0) return;
        try {
            java.net.URI uri = java.net.URI.create(value);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();
            if (!"http".equals(scheme) && !"https".equals(scheme)) return;
            if (uri.getHost() == null || uri.getUserInfo() != null) return;
            if (uri.getRawQuery() != null || uri.getRawFragment() != null) return;
            String path = uri.getRawPath();
            if (path != null && !path.isEmpty() && !"/".equals(path)) return;
            int port = uri.getPort();
            if (port != -1 && (port == 0 || port > 65535)) return;
            boolean defaultPort = port == -1 || ("http".equals(scheme) && port == 80)
                    || ("https".equals(scheme) && port == 443);
            String origin = scheme + "://" + uri.getHost().toLowerCase() + (defaultPort ? "" : ":" + port);
            if (!target.contains(origin)) target.add(origin);
        } catch (IllegalArgumentException ignored) {
            // 非法的 origin 直接丢弃
        }
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
            // CSRF disabled原因: 本系统使用JWT Bearer Token认证，token通过Authorization header传递
            // 浏览器同源策略阻止跨域网站读取Authorization header，因此CSRF攻击不可行
            // 如未来改用Cookie认证，需重新启用CSRF保护
            .csrf(csrf -> csrf.disable())
            .cors(cors -> cors.configurationSource(corsConfigurationSource()))
            .headers(headers -> headers
                .frameOptions(frameOptions -> frameOptions.deny())
                // S9：HSTS 与 nosniff 是全局安全响应头。这里刻意不加全局 CSP——
                // Vue SPA 依赖内联样式与构建期注入的脚本，全局 CSP 会直接白屏；
                // 站点资源（/uploads/site-assets/**）另由 SiteAssetSecurityHeaderInterceptor
                // 单独下发严格 CSP。
                .httpStrictTransportSecurity(hsts -> hsts
                    .includeSubDomains(true)
                    .maxAgeInSeconds(31536000))
                .contentTypeOptions(contentTypeOptions -> { })
                .referrerPolicy(referrer -> referrer
                    .policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.STRICT_ORIGIN_WHEN_CROSS_ORIGIN))
                .permissionsPolicy(permissions -> permissions
                    .policy("camera=(), geolocation=(), microphone=(), payment=(), usb=()"))
            )
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .exceptionHandling(exception -> exception
                .authenticationEntryPoint((request, response, authException) -> {
                    response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                    response.setCharacterEncoding("UTF-8");
                    String json = "{\"code\":401,\"message\":\"认证失败，请先登录\"}";
                    response.getWriter().write(json);
                    response.getWriter().flush();
                    LogUtils.logSecurityEvent("AUTH_ENTRY_POINT", authException.getMessage(),
                            LogUtils.getClientIp(request));
                })
                .accessDeniedHandler((request, response, accessDeniedException) -> {
                    response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                    response.setCharacterEncoding("UTF-8");
                    String json = "{\"code\":403,\"message\":\"权限不足，拒绝访问\"}";
                    response.getWriter().write(json);
                    response.getWriter().flush();
                    LogUtils.logSecurityEvent("ACCESS_DENIED", accessDeniedException.getMessage(),
                            LogUtils.getClientIp(request));
                })
            )
            .authorizeHttpRequests(authorize -> {
                authorize.requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .requestMatchers("/error", "/error/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/user/setup-required", "/user/setup-required").permitAll()
                        // Let disabled registration handlers return their explicit 403 response,
                        // rather than converting anonymous denials to the authentication entry point's 401.
                        .requestMatchers("/api/user/register", "/api/auth/register/**", "/user/register", "/auth/register/**").permitAll()
                        .requestMatchers("/api/user/login", "/api/user/refresh", "/api/auth/password/send-code", "/api/auth/password/reset-password",
                                "/user/login", "/user/refresh", "/auth/password/send-code", "/auth/password/reset-password").permitAll()
                        .requestMatchers("/uploads/**").permitAll()
                        .requestMatchers("/doc.html", "/swagger-ui/**", "/v3/api-docs/**", "/swagger-resources/**", "/webjars/**",
                                "/api/v3/api-docs/**").permitAll()
                        .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                        .requestMatchers("/api/admin/**").hasRole("admin")
                         .requestMatchers(HttpMethod.GET, "/api/site/public", "/site/public").permitAll()
                         .requestMatchers(HttpMethod.GET, "/api/site/pages", "/api/site/pages/**", "/site/pages", "/site/pages/**").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/visitor/track", "/visitor/track").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/post/{id}", "/post/{id}").permitAll()
                        // 文章详情页底部的上一篇/下一篇，访客也要能拿
                        .requestMatchers(HttpMethod.GET, "/api/post/{id}/adjacent", "/post/{id}/adjacent").permitAll()
                        // 详情页「相关阅读」推荐，同为公开只读 GET（不触碰阅读计数）
                        .requestMatchers(HttpMethod.GET, "/api/post/{id}/related", "/post/{id}/related").permitAll()
                        // 全站归档（精简字段）。字面量段落比 {id} 更具体，MVC 路由总是先命中
                        // 字面量映射，这里只需保证安全层放行；声明放 {id} 规则之后语义不变。
                        .requestMatchers(HttpMethod.GET, "/api/post/archives", "/post/archives").permitAll()
                        // 「随便看看」：随机取一篇已发布文章，公开只读
                        .requestMatchers(HttpMethod.GET, "/api/post/random", "/post/random").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/post/list", "/post/list").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/post/search/**", "/post/search/**").permitAll()
                        .requestMatchers(HttpMethod.PUT, "/api/post/{id}/view", "/post/{id}/view").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/tag/**", "/tag/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/media/post/**", "/media/post/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/statistics/community", "/statistics/community").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/trending/**", "/trending/**").permitAll()
                        .requestMatchers("/api/anonymous-likes/**", "/anonymous-likes/**").permitAll()
                        .requestMatchers("/api/guest-comments/**", "/guest-comments/**").permitAll()
                        .requestMatchers("/api/gallery/**", "/gallery/**").permitAll();

                // Outside /api the production app only exposes the bundled SPA and public uploads.
                // Disable this broad history fallback in tests, where controller paths are unprefixed.
                if (apiPrefix != null && !apiPrefix.isBlank()) {
                    // /feed.xml、/atom.xml、/sitemap.xml 带扩展名，不会被下面的 SPA 回退
                    // （[^\.]* 只匹配不含点号的路径）命中，必须单独放行，否则会落到
                    // 末尾「仅 ROLE_admin」的兜底规则返回 401，订阅器与爬虫都取不到。
                    // /favicon.svg 同理：它是 index.html 的默认图标兜底；
                    // /seo-reading.css 是服务端阅读 HTML 的局部样式。
                    authorize.requestMatchers("/", "/index.html", "/assets/**", "/favicon.ico", "/favicon.svg", "/seo-reading.css",
                            "/robots.txt", "/feed.xml", "/atom.xml", "/feed.json", "/sitemap.xml", "/sitemap-site.xml", "/sitemap-*.xml",
                            "/{path:^(?!api$|assets$|uploads$|actuator$|v3$|swagger-ui$|doc\\.html$)[^\\.]*$}",
                            "/{path:^(?!api$|assets$|uploads$|actuator$|v3$|swagger-ui$|doc\\.html$)[^\\.]*$}/**").permitAll();
                }

                // The public site is read-only. Every other API, including legacy social
                // endpoints and all content mutations, is reserved for the site author.
                authorize.anyRequest().access((authentication, context) -> {
                    if (!singleAuthorMode) {
                        return new org.springframework.security.authorization.AuthorizationDecision(authentication.get().isAuthenticated());
                    }
                    return new org.springframework.security.authorization.AuthorizationDecision(
                            authentication.get().getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_admin")));
                });
            })
            .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

}
