package com.selfblog.config;

import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.Environment;

import java.util.ArrayList;
import java.util.List;

/** 在数据源、迁移器、作者账号和令牌服务初始化之前处理运行配置。 */
@Configuration(proxyBeanMethods = false)
public class EnvValidationConfig {

    /**
     * 配置文件和 profile 已加载，普通单例尚未实例化。不依赖扫描顺序，也不依赖是否调用了 main。
     * LocalSecrets 是无注入依赖的文件存储，首次登录与 JWT 共用同一实例。
     */
    @Bean
    static BeanFactoryPostProcessor prepareRuntime(ConfigurableEnvironment env, LocalSecrets secrets) {
        return ignored -> {
            boolean validate = env.getProperty("env.validation.enabled", Boolean.class, true);
            if (validate) {
                validateOverrides(env);
            }
            // 测试独立提供 jwt.secret，不应读写工作目录；关闭校验时仍允许常规部署自动生成密钥。
            if (validate || env.getProperty("jwt.secret", "").isBlank()) {
                secrets.configureJwt(env);
            }
        };
    }

    /** 先聚合显式配置错误，再写本地文件。异常仅包含配置名和约束，不回显输入值。 */
    static void validateOverrides(Environment env) {
        List<String> errors = new ArrayList<>();
        String dbType = env.getProperty("DB_TYPE");
        if ("mysql".equalsIgnoreCase(dbType)) {
            for (String key : List.of("DB_HOST", "DB_NAME", "DB_USERNAME")) {
                if (env.getProperty(key, "").isBlank()) {
                    errors.add(key + " 未配置");
                }
            }
            requirePositiveNumber(env, "DB_PORT", "DB_PORT", 65535, errors);
            requireSecret(env, "DB_PASSWORD", 8, errors);
        } else if (!"sqlite".equalsIgnoreCase(dbType)) {
            errors.add("DB_TYPE 只支持 sqlite 或 mysql");
        }

        // 空值与未配置含义相同：Compose 默认传入空串，首次启动由 LocalSecrets 生成。
        if (!env.getProperty("JWT_SECRET", "").isBlank()) {
            requireSecret(env, "JWT_SECRET", 32, errors);
        }
        if (!env.getProperty("ADMIN_PASSWORD", "").isBlank()) {
            requireSecret(env, "ADMIN_PASSWORD", 12, errors);
        }
        requirePositiveNumber(env, "jwt.expiration", "JWT_EXPIRATION", Long.MAX_VALUE, errors);
        requirePositiveNumber(env, "jwt.refresh-expiration", "JWT_REFRESH_EXPIRATION", Long.MAX_VALUE, errors);

        if (!errors.isEmpty()) {
            throw new IllegalStateException("请检查 .env 或环境变量，" + String.join("，", errors));
        }
    }

    private static void requirePositiveNumber(Environment env, String property, String key, long maximum,
                                              List<String> errors) {
        try {
            long value = Long.parseLong(env.getProperty(property, ""));
            if (value > 0 && value <= maximum) {
                return;
            }
        } catch (NumberFormatException ignored) {
            // 不附带原异常，避免失败值随堆栈被打印。
        }
        errors.add(key + (maximum == Long.MAX_VALUE ? " 必须为正毫秒数" : " 必须在 1 至 " + maximum + " 之间"));
    }

    private static void requireSecret(Environment env, String key, int minLength, List<String> errors) {
        String value = env.getProperty(key, "");
        if (value.isBlank() || value.length() < minLength) {
            errors.add(key + " 未配置或长度不足 " + minLength + " 位");
        }
    }
}
