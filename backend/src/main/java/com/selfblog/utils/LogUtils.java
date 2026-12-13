package com.selfblog.utils;

import jakarta.servlet.ServletRequestWrapper;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 日志工具类
 * 提供统一的日志记录方法和MDC上下文管理
 */
public class LogUtils {

    private static final Logger log = LoggerFactory.getLogger(LogUtils.class);

    /**
     * 性能日志专用 logger。
     * 使用独立 logger 名，使 logback 能把 {@code [PERFORMANCE]} 事件路由到 performance.log，
     * 而不是跟着 {@link #log} 落进 audit.log。绑定见 logback-spring.xml 的
     * {@code <logger name="com.selfblog.performance">}。
     */
    private static final Logger perfLog = LoggerFactory.getLogger("com.selfblog.performance");

    /** IPv4正则表达式 */
    private static final Pattern IPV4_PATTERN = Pattern.compile(
            "^((25[0-5]|2[0-4]\\d|[01]?\\d\\d?)\\.){3}(25[0-5]|2[0-4]\\d|[01]?\\d\\d?)$"
    );

    /** IPv6正则表达式（简化版，覆盖主要格式） */
    private static final Pattern IPV6_PATTERN = Pattern.compile(
            "^([0-9a-fA-F]{1,4}:){7}[0-9a-fA-F]{1,4}$|^::$|^([0-9a-fA-F]{1,4}:){1,7}:$|^([0-9a-fA-F]{1,4}:){1,6}:[0-9a-fA-F]{1,4}$|^([0-9a-fA-F]{1,4}:){1,5}(:[0-9a-fA-F]{1,4}){1,2}$|^([0-9a-fA-F]{1,4}:){1,4}(:[0-9a-fA-F]{1,4}){1,3}$|^([0-9a-fA-F]{1,4}:){1,3}(:[0-9a-fA-F]{1,4}){1,4}$|^([0-9a-fA-F]{1,4}:){1,2}(:[0-9a-fA-F]{1,4}){1,5}$|^[0-9a-fA-F]{1,4}:((:[0-9a-fA-F]{1,4}){1,6})$|^:((:[0-9a-fA-F]{1,4}){1,7}|:)$|^fe80:([0-9a-fA-F]{0,4}){0,4}%[0-9a-zA-Z]+$|^::(ffff(:0{1,4})?:)?((25[0-5]|(2[0-4]|1?\\d)\\d?)\\.){3}(25[0-5]|(2[0-4]|1?\\d)\\d?)$|^([0-9a-fA-F]{1,4}:){1,4}:((25[0-5]|(2[0-4]|1?\\d)\\d?)\\.){3}(25[0-5]|(2[0-4]|1?\\d)\\d?)$"
    );

    /** 记录整条代理链的请求头；只有直连对端是可信代理时才读取。 */
    private static final String FORWARDED_FOR_HEADER = "X-Forwarded-For";

    /**
     * 只记录「一跳」客户端地址的代理头（按优先级排序）。
     * 仅当 {@code X-Forwarded-For} 缺失或整段不可用时才使用。
     */
    private static final String[] SINGLE_HOP_PROXY_HEADERS = {
            "Proxy-Client-IP",
            "WL-Proxy-Client-IP",
            "X-Real-IP"
    };

    /**
     * Tomcat 的 RemoteIpValve（{@code server.forward-headers-strategy=native}）改写
     * {@code getRemoteAddr()} 时，会把真实的直连对端地址放进这个请求属性。
     */
    private static final String TOMCAT_REMOTE_ADDR_ATTRIBUTE = "org.apache.tomcat.remoteAddr";

    /** 拆请求包装链的最大层数：防御性上限，正常请求链远小于此值。 */
    private static final int MAX_UNWRAP_DEPTH = 16;

    /** 不可信的IP值 */
    private static final String UNKNOWN_IP = "unknown";

    /** 无法得到有效客户端地址时的占位值。 */
    private static final String FALLBACK_IP = "0.0.0.0";

    /** MDC键常量 */
    public static final String TRACE_ID = "traceId";
    public static final String USER_ID = "userId";
    public static final String USERNAME = "username";
    public static final String REQUEST_URI = "requestUri";
    public static final String REQUEST_METHOD = "requestMethod";
    public static final String CLIENT_IP = "clientIp";
    public static final String USER_AGENT = "userAgent";
    public static final String REQUEST_PARAMS = "requestParams";
    public static final String RESPONSE_CODE = "responseCode";
    public static final String EXECUTION_TIME = "executionTime";

    /**
     * 客户端可自报的追踪 ID 白名单字符集。
     * 只允许 8-64 位的字母/数字/下划线/连字符，因此不可能包含 CRLF、控制字符或日志分隔符，
     * 也就无法借 X-Trace-Id 伪造日志行。不匹配时一律改用服务端 UUID。
     */
    private static final Pattern TRUSTED_TRACE_ID = Pattern.compile("^[A-Za-z0-9_-]{8,64}$");

    /** 日志值清洗时替换控制字符的占位符 */
    private static final String SANITIZE_PLACEHOLDER = "_";

    /** 敏感查询参数名（小写比较）。命中即掩码，避免令牌/凭据整串入盘。 */
    private static final Set<String> SENSITIVE_QUERY_PARAMS = Set.of(
            "token",
            "access_token",
            "refresh_token",
            "id_token",
            "password",
            "passwd",
            "pwd",
            "secret",
            "client_secret",
            "code",
            "key",
            "apikey",
            "api_key",
            "auth",
            "authorization",
            "credential",
            "credentials",
            "signature",
            "sign"
    );

    /** 敏感值的掩码 */
    private static final String MASK = "***";

    private LogUtils() {
        // 私有构造函数，防止实例化
    }

    /**
     * 初始化MDC上下文
     * 为每个请求生成唯一的traceId并设置请求相关信息
     */
    public static void initMdc() {
        // 生成或获取traceId：MDC 里已有的值也必须过白名单，因为它是外部可控的
        // X-Trace-Id 在过滤器里预置进来的；不校验就会把攻击者选定的字符串写进每一行日志。
        String traceId = trustedTraceId(MDC.get(TRACE_ID));
        if (traceId == null) {
            traceId = newTraceId();
        }
        MDC.put(TRACE_ID, traceId);

        // 获取请求信息
        ServletRequestAttributes attrs = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        if (attrs != null) {
            HttpServletRequest request = attrs.getRequest();
            MDC.put(REQUEST_URI, sanitizeLogValue(request.getRequestURI(), 512));
            MDC.put(REQUEST_METHOD, sanitizeLogValue(request.getMethod(), 16));
            MDC.put(CLIENT_IP, sanitizeLogValue(getClientIp(request), 64));
            MDC.put(USER_AGENT, sanitizeLogValue(request.getHeader("User-Agent"), 256));
        }
    }

    /**
     * 生成服务端追踪 ID（UUID 去掉连字符后取前 16 位）。
     *
     * @return 16 位十六进制追踪 ID
     */
    public static String newTraceId() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }

    /**
     * 校验客户端自报的追踪 ID 是否可采信。
     * 只有完全匹配 {@code ^[A-Za-z0-9_-]{8,64}$} 的值才会被原样返回，否则返回 {@code null}
     * 由调用方改用服务端生成的 UUID。白名单字符集天然排除 CRLF 与控制字符，
     * 因此伪造的 X-Trace-Id 无法注入日志行。
     *
     * @param candidate 客户端自报的追踪 ID（可为 null）
     * @return 合法的追踪 ID，或 null 表示不可采信
     */
    public static String trustedTraceId(String candidate) {
        return candidate != null && TRUSTED_TRACE_ID.matcher(candidate).matches() ? candidate : null;
    }

    /**
     * 清洗进入日志的外部可控值：剥离 CRLF 与控制字符并截断，保证一条日志恒为一行。
     * 可打印字符（含中文）原样保留，不做转义，避免破坏既有日志文案与解析口径。
     *
     * @param value  原始值（可为 null）
     * @param maxLen 截断长度（&lt;=0 表示不截断）
     * @return 清洗后的值；入参为 null 时返回 "null"
     */
    public static String sanitizeLogValue(String value, int maxLen) {
        if (value == null) {
            return "null";
        }
        StringBuilder sb = new StringBuilder(Math.min(value.length(), Math.max(maxLen, 0)));
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\r' || c == '\n' || c == '\t' || c < 0x20 || c == 0x7F) {
                sb.append(SANITIZE_PLACEHOLDER);
            } else {
                sb.append(c);
            }
            if (maxLen > 0 && sb.length() >= maxLen) {
                break;
            }
        }
        return sb.toString();
    }

    /**
     * 对查询串里的敏感参数值做掩码，参数名与其余参数保持可读。
     * 例如 {@code token=abc123&tag=xx} → {@code token=***&tag=xx}。
     * 大小写不敏感；不含敏感参数时原样返回，因此 {@code ?tag=xx} 等正常查询串不受影响。
     *
     * @param queryString 原始查询串（可为 null）
     * @return 掩码后的查询串
     */
    public static String maskSensitiveQuery(String queryString) {
        if (queryString == null || queryString.isEmpty()) {
            return queryString;
        }
        String[] pairs = queryString.split("&", -1);
        StringBuilder out = new StringBuilder(queryString.length());
        for (int i = 0; i < pairs.length; i++) {
            if (i > 0) {
                out.append('&');
            }
            String pair = pairs[i];
            int eq = pair.indexOf('=');
            if (eq < 0) {
                out.append(pair);
                continue;
            }
            String name = pair.substring(0, eq);
            if (isSensitiveParam(name)) {
                out.append(name).append('=').append(MASK);
            } else {
                out.append(pair);
            }
        }
        return out.toString();
    }

    /** 参数名是否为敏感参数（大小写不敏感，忽略 URL 编码或字面量的方括号后缀） */
    private static boolean isSensitiveParam(String name) {
        String normalized = name.toLowerCase(Locale.ROOT).trim();
        // 兼容 token[] / token[0] 这类数组式写法，以及 URL 编码的 token%5B%5D
        int bracket = normalized.indexOf('[');
        if (bracket < 0) {
            bracket = normalized.indexOf("%5b");
        }
        if (bracket > 0) {
            normalized = normalized.substring(0, bracket);
        }
        return SENSITIVE_QUERY_PARAMS.contains(normalized);
    }

    /**
     * 设置用户信息到MDC
     *
     * @param userId   用户ID
     * @param username 用户名
     */
    public static void setUserContext(Long userId, String username) {
        if (userId != null) {
            MDC.put(USER_ID, String.valueOf(userId));
        }
        if (username != null) {
            MDC.put(USERNAME, sanitizeLogValue(username, 64));
        }
    }

    /**
     * 清理MDC上下文
     * 在请求结束时调用，防止内存泄漏
     */
    public static void clearMdc() {
        MDC.clear();
    }

    /**
     * 获取客户端真实IP地址
     * 安全实现：防止IP伪造攻击
     *
     * <p>策略：</p>
     * <ol>
     *   <li>信任的起点永远是<b>真实的 TCP 对端</b>（见 {@link #unwrap}），而不是可能已被
     *       包装器改写过的 {@code getRemoteAddr()}；</li>
     *   <li>只有对端本身是可信代理时才读取代理头；</li>
     *   <li>{@code X-Forwarded-For} <b>从右向左</b>逐跳解析：跳过仍在白名单里的代理，
     *       第一个不是可信代理的地址才是客户端；</li>
     *   <li>所有进入结果的地址都经过格式校验。</li>
     * </ol>
     *
     * <p><b>为什么不能取「第一个合法 IP」（2026-12-12 修复）</b>：nginx 的
     * {@code $proxy_add_x_forwarded_for} 会把客户端<b>自己带来的</b> X-Forwarded-For 拼在最左边，
     * 最左一节完全由客户端控制。旧实现取最左一节，等于让客户端自己指定限流桶与审计 IP；
     * 客户端只要伪造这个头就能绕过登录、留言、相册解锁等所有按 IP 的限流。</p>
     *
     * <p><b>为什么必须拆包装</b>：{@code server.forward-headers-strategy=framework} 时，
     * Spring 的 {@code ForwardedHeaderFilter} 会<b>无条件</b>（不看对端是谁）用转发头改写
     * {@code getRemoteAddr()}，并把转发头从包装后的请求里隐藏。于是旧实现在直连场景下拿到的
     * 「remoteAddr」就是攻击者填的值，白名单判断形同虚设（已用真实请求复现）。
     * 拆到最内层请求后，对端地址与转发头都恢复为网络层看到的样子。</p>
     *
     * @param request HTTP请求
     * @return 客户端IP地址，如果无法获取则返回"0.0.0.0"
     */
    public static String getClientIp(HttpServletRequest request) {
        HttpServletRequest raw = unwrap(request);
        String peer = rawPeerAddress(raw);
        // 对端不在白名单：它自报的任何代理头都不可信，归因就是对端本身。
        if (!isTrustedProxy(peer)) {
            return usableIpOrFallback(peer);
        }
        return usableIpOrFallback(resolveThroughTrustedProxies(raw, peer));
    }

    /**
     * 拆掉请求包装链，返回最内层的请求。
     *
     * <p> Spring 的 {@code ForwardedHeaderFilter} 与 Spring Security 都会包装请求；
     * 前者的包装器会改写 {@code getRemoteAddr()} 并隐藏转发头。只有最内层请求上的
     * 对端地址与请求头才是未经改写的原值。层数上限只是防御，防止病态的自包装链死循环。</p>
     */
    static HttpServletRequest unwrap(HttpServletRequest request) {
        HttpServletRequest current = request;
        for (int depth = 0; depth < MAX_UNWRAP_DEPTH; depth++) {
            if (!(current instanceof ServletRequestWrapper wrapper)) break;
            if (!(wrapper.getRequest() instanceof HttpServletRequest inner) || inner == current) break;
            current = inner;
        }
        return current;
    }

    /** 未经代理头改写的直连对端地址（兼容 Tomcat RemoteIpValve）。 */
    private static String rawPeerAddress(HttpServletRequest raw) {
        Object valvePeer = raw.getAttribute(TOMCAT_REMOTE_ADDR_ATTRIBUTE);
        return valvePeer instanceof String value ? value : raw.getRemoteAddr();
    }

    /**
     * 对端是可信代理时，沿代理链找出客户端。
     *
     * <p>{@code X-Forwarded-For} 的语义是「每一跳代理把自己看到的对端追加到右边」，
     * 所以最右边一节由离应用最近的可信代理写入、最不可伪造；越往左越接近客户端、
     * 也越不可信。从右向左走，只要当前地址还是可信代理就继续向左取上一跳，
     * 遇到第一个非可信地址即为客户端。任何非法的中间段都会让解析在此止步——
     * 不能越过一段不可信的数据再去相信它左边的值。</p>
     */
    private static String resolveThroughTrustedProxies(HttpServletRequest raw, String peer) {
        String forwardedFor = raw.getHeader(FORWARDED_FOR_HEADER);
        if (forwardedFor != null && !forwardedFor.isBlank()) {
            String[] hops = forwardedFor.split(",");
            String client = peer;
            for (int i = hops.length - 1; i >= 0 && isTrustedProxy(client); i--) {
                String hop = normalizeIpLiteral(hops[i]);
                if (!isValidIp(hop)) break;
                client = hop;
            }
            if (!client.equals(peer)) {
                log.debug("IP from {}: {}", FORWARDED_FOR_HEADER, client);
                return client;
            }
        }
        // 没有（可用的）代理链：退而使用只记录一跳的代理头。
        for (String header : SINGLE_HOP_PROXY_HEADERS) {
            String candidate = normalizeIpLiteral(raw.getHeader(header));
            if (isValidIp(candidate)) {
                log.debug("IP from {}: {}", header, candidate);
                return candidate;
            }
        }
        log.debug("IP from getRemoteAddr: {}", peer);
        return peer;
    }

    /**
     * 把代理头里的一节规整成纯 IP 字面量：去空白、忽略 {@code unknown}、
     * 去掉 IPv6 的方括号写法（{@code [2001:db8::1]:443}）与 IPv4 的端口后缀
     * （{@code 203.0.113.5:8443}）。不是合法写法时原样返回，交由格式校验拒绝。
     */
    private static String normalizeIpLiteral(String raw) {
        if (raw == null) return null;
        String value = raw.trim();
        if (value.isEmpty() || UNKNOWN_IP.equalsIgnoreCase(value)) return null;
        int bracket = value.indexOf(']');
        if (value.startsWith("[") && bracket > 0) return value.substring(1, bracket);
        int colon = value.indexOf(':');
        if (colon > -1 && value.indexOf(':', colon + 1) < 0 && value.indexOf('.') > -1) {
            return value.substring(0, colon);
        }
        return value;
    }

    /** 地址合法则原样返回，否则（无法取得有效地址）返回占位值。 */
    private static String usableIpOrFallback(String ip) {
        if (isValidIp(ip)) return ip;
        log.warn("Unable to get valid client IP, returning {}", FALLBACK_IP);
        return FALLBACK_IP;
    }

    /**
     * 从当前请求上下文获取客户端 IP。
     * 供没有 {@link HttpServletRequest} 形参的服务层审计调用；不在请求线程内
     * （定时任务、直接调用服务方法的单元测试）时返回 {@link #UNKNOWN_IP}。
     *
     * @return 客户端IP，无法获取时返回 "unknown"
     */
    public static String getClientIpFromCurrentRequest() {
        ServletRequestAttributes attrs = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        return attrs != null ? getClientIp(attrs.getRequest()) : UNKNOWN_IP;
    }

    /**
     * 可信代理白名单（S2）。
     *
     * <p>旧实现在这里硬编码"整个私有网段都可信"（10./192.168./172.16-31./环回）。
     * 用 {@code docker run -p 8825:8825} 发布端口时，直连对端是网桥网关
     * {@code 172.17.0.1} —— 落在私有网段里 —— 于是任何客户端都能伪造
     * {@code X-Forwarded-For} 来控制限流桶与审计 IP。现在改为显式白名单，
     * 默认只信任环回地址；宿主机反向代理需由 {@code app.trusted-proxies}
     * 显式登记，未登记时客户端 IP 退化为直连对端地址（安全的失败方向）。</p>
     *
     * <p>该判定是审计、限流、访客哈希共用的唯一来源，三处必须同源。</p>
     */
    private static volatile TrustedProxyMatcher trustedProxyMatcher = TrustedProxyMatcher.parse(null);

    /**
     * 注入可信代理白名单（由 {@code TrustedProxyConfig} 在启动时用配置值调用）。
     * 传入 null/空值时回退到默认的环回白名单，绝不退化成"全部信任"。
     *
     * @param csv 逗号分隔的 IP 或 CIDR 列表，例如 {@code 127.0.0.1/32,::1/128,10.0.0.0/8}
     */
    public static void configureTrustedProxies(String csv) {
        TrustedProxyMatcher matcher = TrustedProxyMatcher.parse(csv);
        trustedProxyMatcher = matcher;
        log.info("[TrustedProxy] 可信代理白名单已加载: {}", matcher);
    }

    /**
     * 判断直连对端地址是否属于可信代理网段（默认仅环回地址）。
     *
     * @param addr 直连对端地址（request.getRemoteAddr()）
     * @return true 表示可信代理，可采用代理头
     */
    public static boolean isTrustedProxy(String addr) {
        return trustedProxyMatcher.matches(addr);
    }

    /**
     * 验证IP地址格式是否合法
     *
     * @param ip IP地址字符串
     * @return true表示合法，false表示非法
     */
    private static boolean isValidIp(String ip) {
        if (ip == null || ip.isEmpty() || UNKNOWN_IP.equalsIgnoreCase(ip)) {
            return false;
        }

        // 去除空格
        ip = ip.trim();

        // 检查长度（IPv4最大15字符，IPv6最大39字符）。
        // 下限不能卡在 7：IPv6 的合法写法可以很短（环回是 "::1"，3 个字符），
        // 是否合法交给下面的两个正则判断，这里只挡明显超长与空串。
        if (ip.length() > 39 || ip.length() < 2) {
            return false;
        }

        // 检查是否包含非法字符（只允许数字、点、冒号、a-f、A-F）
        for (int i = 0; i < ip.length(); i++) {
            char c = ip.charAt(i);
            if (!Character.isDigit(c) && c != '.' && c != ':' &&
                    !(c >= 'a' && c <= 'f') && !(c >= 'A' && c <= 'F')) {
                return false;
            }
        }

        // 优先匹配IPv4（更常见）
        if (IPV4_PATTERN.matcher(ip).matches()) {
            return true;
        }

        // 尝试匹配IPv6
        if (IPV6_PATTERN.matcher(ip).matches()) {
            return true;
        }

        return false;
    }

    /**
     * 记录安全事件日志
     *
     * @param event    事件类型
     * @param detail   详细信息
     * @param clientIp 客户端IP
     */
    public static void logSecurityEvent(String event, String detail, String clientIp) {
        log.warn("[SECURITY] event={}, detail={}, clientIp={}",
                sanitizeLogValue(event, 64),
                sanitizeLogValue(detail, 512),
                sanitizeLogValue(clientIp, 64));
    }

    /**
     * 记录性能日志
     *
     * @param operation 操作名称
     * @param startTime 开始时间（毫秒）
     */
    public static void logPerformance(String operation, long startTime) {
        long duration = System.currentTimeMillis() - startTime;
        String safeOperation = sanitizeLogValue(operation, 512);
        if (duration > 3000) {
            perfLog.warn("[PERFORMANCE] SLOW operation={}, duration={}ms", safeOperation, duration);
        } else if (duration > 1000) {
            perfLog.info("[PERFORMANCE] operation={}, duration={}ms", safeOperation, duration);
        } else {
            perfLog.debug("[PERFORMANCE] operation={}, duration={}ms", safeOperation, duration);
        }
    }

    /**
     * 记录登录日志
     *
     * @param username 用户名
     * @param success  是否成功
     * @param clientIp 客户端IP
     * @param reason   失败原因（成功时为null）
     */
    public static void logLogin(String username, boolean success, String clientIp, String reason) {
        String safeUsername = sanitizeLogValue(username, 64);
        String safeClientIp = sanitizeLogValue(clientIp, 64);
        if (success) {
            log.info("[LOGIN] username={}, clientIp={}, success=true", safeUsername, safeClientIp);
        } else {
            log.warn("[LOGIN] username={}, clientIp={}, success=false, reason={}",
                    safeUsername, safeClientIp, sanitizeLogValue(reason, 256));
        }
    }
}
