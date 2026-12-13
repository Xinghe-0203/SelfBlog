package com.selfblog.utils;

import com.selfblog.common.exception.BusinessException;
import com.selfblog.entity.SysUser;
import com.selfblog.mapper.SysUserMapper;
import com.selfblog.utils.DeviceSessions.TokenRef;
import com.selfblog.vo.user.UserLoginResponse;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import jakarta.annotation.PostConstruct;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Date;
import java.util.UUID;

/**
 * JWT 工具类
 */
@Component
@Slf4j
public class JwtUtils {

    @Value("${jwt.secret}")
    private String secret;

    @Value("${jwt.expiration}")
    private Long expiration;

    @Value("${jwt.refresh-expiration}")
    private Long refreshExpiration;

    private static final String AUTHORIZATION_HEADER = "Authorization";
    private static final String BEARER_PREFIX = "Bearer ";
    private static final String CREDENTIAL_VERSION = "credentialVersion";

    @Autowired
    private SysUserMapper sysUserMapper;

    /**
     * 使用持久密码哈希作为凭据版本；只将域分离的 HMAC 放入 JWT，不暴露 BCrypt 哈希。
     * 登录必须传入实际通过密码验证的快照，不能在验证后重新读取新版密码来签发令牌。
     */
    public String credentialVersionFor(SysUser user) {
        if (user == null || user.getId() == null || !StringUtils.hasText(user.getPassword())) {
            throw new BusinessException(401, "用户凭据不可用，请重新登录");
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String input = "selfblog:credential-version:v1\n" + user.getId() + "\n" + user.getPassword();
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(mac.doFinal(input.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("无法计算凭据版本", e);
        }
    }

    public String getCredentialVersionFromToken(String token) {
        String version = parseToken(token).get(CREDENTIAL_VERSION, String.class);
        if (!StringUtils.hasText(version)) {
            throw new BusinessException(401, "登录凭据已升级，请重新登录");
        }
        return version;
    }

    private final DeviceSessions sessions = new DeviceSessions();

    @PostConstruct
    public void validateSecret() {
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalStateException("JWT密钥长度必须至少32个字符");
        }
    }

    /**
     * 生成 Token（包含角色）
     */
    public String generateToken(Long userId, String username, String role) {
        return generateToken(userId, username, role, credentialVersionFor(sysUserMapper.selectById(userId)));
    }

    public String generateToken(Long userId, String username, String role, String credentialVersion) {
        return createToken(userId, username, role, credentialVersion, false);
    }

    /**
     * 生成刷新Token（用于获取新的访问Token）
     */
    public String generateRefreshToken(Long userId, String username, String role) {
        return generateRefreshToken(userId, username, role, credentialVersionFor(sysUserMapper.selectById(userId)));
    }

    public String generateRefreshToken(Long userId, String username, String role, String credentialVersion) {
        return createToken(userId, username, role, credentialVersion, true);
    }

    private String createToken(Long userId, String username, String role, String version, boolean refresh) {
        SecretKey key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        long now = System.currentTimeMillis();
        var builder = Jwts.builder()
                // JWT 时间精度为秒；同账号同秒签发的不同设备令牌仍需独立登出。
                .id(UUID.randomUUID().toString())
                .claim("userId", userId)
                .claim("username", username)
                .claim("role", role)
                .claim(CREDENTIAL_VERSION, version)
                .subject(username)
                .issuedAt(new Date(now))
                .expiration(new Date(now + (refresh ? refreshExpiration : expiration)));
        if (refresh) {
            builder.claim("type", "refresh");
        }
        return builder.signWith(key).compact();
    }

    public void registerDeviceToken(Long userId, String token) {
        registerDeviceToken(userId, token, null);
    }

    public void registerDeviceToken(Long userId, String token, String refreshToken) {
        if (userId != null && token != null) {
            sessions.register(userId, tokenRef(token), tokenRef(refreshToken), null);
        }
    }

    private TokenRef tokenRef(String token) {
        if (token == null) {
            return null;
        }
        try {
            Date expiresAt = parseToken(token).getExpiration();
            return TokenRef.of(token, expiresAt == null
                    ? System.currentTimeMillis() + refreshExpiration : expiresAt.getTime());
        } catch (io.jsonwebtoken.ExpiredJwtException e) {
            return TokenRef.of(token, e.getClaims().getExpiration().getTime());
        } catch (io.jsonwebtoken.JwtException | IllegalArgumentException e) {
            // 无法解析时撤销保留一个刷新周期，不留下永久条目。
            return TokenRef.of(token, System.currentTimeMillis() + refreshExpiration);
        }
    }

    public void logoutDevice(Long userId, String token) {
        if (userId != null && token != null) {
            sessions.logout(userId, tokenRef(token), false);
            log.info("设备登出: userId={}", userId);
        }
    }

    public void logoutOtherDevices(Long userId, String excludeToken) {
        if (userId != null) {
            sessions.logout(userId, tokenRef(excludeToken), true);
            log.info("其他设备已登出: userId={}", userId);
        }
    }

    public int getUserDeviceCount(Long userId) {
        return userId == null ? 0 : sessions.count(userId);
    }

    /**
     * 验证刷新Token是否有效
     */
    public boolean isRefreshToken(String token) {
        try {
            Claims claims = parseToken(token);
            return "refresh".equals(claims.get("type", String.class));
        } catch (Exception e) {
            return false;
        }
    }

    /** 将Token加入黑名单（撤销Token）。 */
    public void revokeToken(String token) {
        if (token == null) {
            return;
        }
        try {
            Date expiresAt = parseToken(token).getExpiration();
            if (expiresAt != null) {
                sessions.revoke(TokenRef.of(token, expiresAt.getTime()));
            }
        } catch (io.jsonwebtoken.JwtException | IllegalArgumentException e) {
            log.debug("无需撤销无效或已过期的令牌");
        }
    }

    public boolean isTokenRevoked(String token) {
        try {
            return token == null || sessions.isRevoked(token) || currentUser(parseToken(token)) == null;
        } catch (io.jsonwebtoken.JwtException | IllegalArgumentException e) {
            return true;
        }
    }

    /** 每次从数据库校验当前角色和密码版本，不缓存用户快照。 */
    private SysUser currentUser(Claims claims) {
        String version = claims.get(CREDENTIAL_VERSION, String.class);
        Long userId = claims.get("userId", Long.class);
        String role = claims.get("role", String.class);
        if (!StringUtils.hasText(version) || !StringUtils.hasText(role) || userId == null
                || claims.getExpiration() == null || !claims.getExpiration().after(new Date())) {
            return null;
        }
        SysUser user = sysUserMapper.selectById(userId);
        if (user == null || !StringUtils.hasText(user.getPassword()) || !role.equals(user.getRole())
                || Integer.valueOf(1).equals(user.getIsDeleted()) || !Integer.valueOf(1).equals(user.getStatus())) {
            return null;
        }
        return MessageDigest.isEqual(version.getBytes(StandardCharsets.UTF_8),
                credentialVersionFor(user).getBytes(StandardCharsets.UTF_8)) ? user : null;
    }

    /** 两个轮换入口共用校验、单次消费和签发逻辑；只继承旧凭据版本，不升级并发改密前的会话。 */
    public String rotateRefreshToken(String oldRefreshToken) {
        return rotate(oldRefreshToken, false).getRefreshToken();
    }

    public UserLoginResponse refreshSession(String oldRefreshToken) {
        return rotate(oldRefreshToken, true);
    }

    private UserLoginResponse rotate(String oldRefreshToken, boolean issueAccessToken) {
        if (!StringUtils.hasText(oldRefreshToken)) {
            throw new BusinessException(401, "Refresh token不能为空");
        }
        try {
            Claims claims = parseToken(oldRefreshToken);
            if (!"refresh".equals(claims.get("type", String.class))) {
                throw new BusinessException(401, "无效的refresh token类型");
            }
            SysUser user = sessions.isRevoked(oldRefreshToken) ? null : currentUser(claims);
            if (user == null) {
                throw new BusinessException(401, "刷新Token已过期或已撤销");
            }
            if (user.getLockUntil() != null && user.getLockUntil().isAfter(java.time.LocalDateTime.now())) {
                throw new BusinessException(403, "账号已被锁定");
            }
            Long userId = claims.get("userId", Long.class);
            String username = claims.getSubject();
            String role = claims.get("role", String.class);
            String version = claims.get(CREDENTIAL_VERSION, String.class);
            UserLoginResponse response = new UserLoginResponse();
            response.setRefreshToken(generateRefreshToken(userId, username, role, version));
            if (issueAccessToken) {
                response.setToken(generateToken(userId, username, role, version));
            }
            sessions.register(userId, tokenRef(response.getToken()), tokenRef(response.getRefreshToken()),
                    TokenRef.of(oldRefreshToken, claims.getExpiration().getTime()));
            return response;
        } catch (DataAccessException e) {
            throw new BusinessException(503, "暂时无法校验用户，请稍后重试");
        } catch (io.jsonwebtoken.JwtException | IllegalArgumentException e) {
            throw new BusinessException(401, "Refresh token无效或已过期");
        }
    }

    /**
     * 密码更新后清理当前进程登记的设备。
     * 所有访问/刷新令牌的持久撤销由 credentialVersion 与数据库密码不一致保证，
     * 调用方必须先在同一事务中更新密码；此内存映射不承担跨重启的撤销职责。
     * @param userId 用户ID
     */
    public void revokeAllUserTokens(Long userId) {
        if (userId == null) {
            return;
        }
        sessions.logout(userId, null, true);
        log.info("已撤销用户所有Token: userId={}", userId);
    }

    /**
     * 清理过期Token黑名单
     * 注意：生产环境应使用Redis并设置TTL自动过期
     */
    public void cleanExpiredTokens() {
        sessions.cleanExpired();
    }

    /**
     * 从请求中提取 Token
     * @param request HTTP请求
     * @return Token字符串，如果不存在返回null
     */
    public String extractTokenFromRequest(HttpServletRequest request) {
        String bearerToken = request.getHeader(AUTHORIZATION_HEADER);
        if (StringUtils.hasText(bearerToken) && bearerToken.startsWith(BEARER_PREFIX)) {
            return bearerToken.substring(BEARER_PREFIX.length());
        }
        return null;
    }

    /**
     * 解析 Token
     */
    public Claims parseToken(String token) {
        SecretKey key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        return Jwts.parser()
                .verifyWith(key)
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    /**
     * 验证 Token 是否过期
     */
    public boolean isTokenExpired(String token) {
        try {
            Claims claims = parseToken(token);
            return claims.getExpiration().before(new Date());
        } catch (io.jsonwebtoken.ExpiredJwtException e) {
            return true; // 已过期
        } catch (io.jsonwebtoken.JwtException e) {
            // 其他 JWT 解析错误（格式错误、签名验证失败等）不算过期，而是无效
            // 这里返回 false 让调用方通过 parseToken 的结果判断
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 从 Token 中获取用户ID
     */
    public Long getUserIdFromToken(String token) {
        Claims claims = parseToken(token);
        if (claims == null) {
            return null;
        }
        Long userId = claims.get("userId", Long.class);
        if (userId == null) {
            throw new BusinessException(401, "无效的Token");
        }
        return userId;
    }

    /**
     * 从 Token 中获取用户名
     */
    public String getUsernameFromToken(String token) {
        Claims claims = parseToken(token);
        return claims.getSubject();
    }

    /**
     * 从 Token 中获取用户角色
     */
    public String getRoleFromToken(String token) {
        try {
            Claims claims = parseToken(token);
            return claims.get("role", String.class);
        } catch (Exception e) {
            return null;
        }
    }
}
