package com.selfblog.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Properties;

/**
 * .env 文件加载器
 *
 * 在应用启动最早阶段加载 .env 文件到系统属性
 * 确保在 Spring Boot 读取任何配置之前，环境变量已经可用
 */
public final class DotenvConfig {

    private static final Logger log = LoggerFactory.getLogger(DotenvConfig.class);
    private static final String ENV_FILE = ".env";

    private DotenvConfig() {
        // 私有构造函数，防止实例化
    }

    /**
     * 手动加载 .env 文件
     * 在 SpringApplication.run() 之前调用
     */
    public static void load() {
        load(System.getProperties());
    }

    static void load(Properties system) {
        // 隔离测试在查找文件之前显式退出：既不读取工作目录，也不回退到用户主目录。
        if (Boolean.parseBoolean(system.getProperty("selfblog.test.skip-dotenv"))) {
            return;
        }
        Path envPath = findEnvFile(system);
        if (envPath == null) {
            log.debug("[Dotenv] 使用系统环境变量或默认值");
            return;
        }

        log.info("[Dotenv] 加载配置文件: {}", envPath.toAbsolutePath());

        try {
            Properties properties = new Properties();
            // 必须按 UTF-8 读取：Properties.load(InputStream) 会按 ISO-8859-1 解码，
            // 导致 .env 中的中文值（如 ADMIN_NICKNAME=站长）变成乱码。
            try (var reader = Files.newBufferedReader(envPath, StandardCharsets.UTF_8)) {
                properties.load(reader);
            }

            apply(properties, system);
        } catch (IOException e) {
            log.error("[Dotenv] 加载 .env 文件失败: {}", e.getMessage());
        }
    }

    /**
     * 查找 .env 文件
     * 搜索顺序：当前工作目录 -> 用户主目录
     */
    private static Path findEnvFile(Properties system) {
        String[] searchPaths = {
            system.getProperty("user.dir"),
            system.getProperty("user.home")
        };

        for (String dir : searchPaths) {
            if (dir != null) {
                Path envFile = Paths.get(dir, ENV_FILE);
                if (Files.exists(envFile)) {
                    return envFile;
                }
            }
        }

        return null;
    }

    static void apply(Properties file, Properties system) {
        file.forEach(system::putIfAbsent);
        // Spring 对 OS 环境变量支持下划线别名，但在选择 profile 时只读点分 JVM 属性。
        // 兼容旧模板中的空值，保留显式 -Dspring.profiles.active 的优先级。
        String profiles = system.getProperty("SPRING_PROFILES_ACTIVE");
        if (profiles != null && !profiles.isBlank()) {
            system.putIfAbsent("spring.profiles.active", profiles.trim());
        }
    }
}
