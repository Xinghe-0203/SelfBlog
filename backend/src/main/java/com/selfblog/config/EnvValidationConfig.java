package com.selfblog.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/** 校验运行配置。测试使用独立数据源和测试凭据。错误信息只列键名，不输出配置值。 */
@ConditionalOnProperty(name = "env.validation.enabled", havingValue = "true", matchIfMissing = true)
@Component
public class EnvValidationConfig {

    public EnvValidationConfig(Environment env) {
        List<String> errors = new ArrayList<>();
        String dbType = env.getRequiredProperty("DB_TYPE");
        if ("mysql".equalsIgnoreCase(dbType)) {
            for (String key : List.of("DB_HOST", "DB_PORT", "DB_NAME", "DB_USERNAME")) {
                if (env.getProperty(key, "").isBlank()) {
                    errors.add(key + " 未配置");
                }
            }
            requireSecret(env, "DB_PASSWORD", 8, errors);
        } else if (!"sqlite".equalsIgnoreCase(dbType)) {
            errors.add("DB_TYPE 只支持 sqlite 或 mysql");
        }

        requireSecret(env, "JWT_SECRET", 32, errors);
        if (!env.getProperty("ADMIN_PASSWORD", "").isBlank()) {
            requireSecret(env, "ADMIN_PASSWORD", 12, errors);
        }
        // 与 JwtUtils 使用同一组属性，未覆盖时沿用 application.yml 中的时长。
        if (env.getRequiredProperty("jwt.expiration", Long.class) <= 0) {
            errors.add("JWT_EXPIRATION 必须为正毫秒数");
        }
        if (env.getRequiredProperty("jwt.refresh-expiration", Long.class) <= 0) {
            errors.add("JWT_REFRESH_EXPIRATION 必须为正毫秒数");
        }

        if (!errors.isEmpty()) {
            throw new IllegalStateException("请检查 .env 或环境变量，" + String.join("，", errors));
        }
    }

    private static void requireSecret(Environment env, String key, int minLength, List<String> errors) {
        String value = env.getProperty(key, "");
        if (value.isBlank() || value.length() < minLength) {
            errors.add(key + " 未配置或长度不足 " + minLength + " 位");
        }
    }
}
