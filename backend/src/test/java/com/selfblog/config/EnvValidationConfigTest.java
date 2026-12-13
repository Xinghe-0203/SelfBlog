package com.selfblog.config;

import com.selfblog.config.db.DatabaseConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.BeanCreationException;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.io.FileSystemResource;
import org.springframework.mock.env.MockEnvironment;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EnvValidationConfigTest {
    private final MockEnvironment env = new MockEnvironment()
            .withProperty("JWT_SECRET", "1234567890abcdef".repeat(2))
            .withProperty("ADMIN_PASSWORD", "test-password-only");

    @BeforeEach
    void loadRuntimeDefaults() throws IOException {
        // 不读取宿主机的环境变量（CI 可能设置了 DB_TYPE=mysql），也不使用测试用 H2 配置。
        new YamlPropertySourceLoader().load("runtime", new FileSystemResource("src/main/resources/application.yml"))
                .forEach(source -> env.getPropertySources().addLast(source));
    }

    @Test
    void dotenvResolvesSpringProfileAndHonoursExplicitJvmProperties() {
        Properties file = new Properties();
        Properties system = new Properties();
        file.setProperty("SPRING_PROFILES_ACTIVE", "prod");
        file.setProperty("ADMIN_NICKNAME", "作者");
        system.setProperty("ADMIN_NICKNAME", "站长");
        DotenvConfig.apply(file, system);
        assertThat(system.getProperty("spring.profiles.active")).isEqualTo("prod");
        assertThat(system.getProperty("ADMIN_NICKNAME")).isEqualTo("站长");
        system.setProperty("spring.profiles.active", "dev");
        DotenvConfig.apply(file, system);
        assertThat(system.getProperty("spring.profiles.active")).isEqualTo("dev");
    }

    @Test
    void emptyLegacyProfileDoesNotOverridePlatformProfile() {
        Properties file = new Properties();
        file.setProperty("SPRING_PROFILES_ACTIVE", "");
        Properties system = new Properties();
        DotenvConfig.apply(file, system);
        assertThat(system).doesNotContainKey("spring.profiles.active");
    }

    @Test
    void noConfigurationPersistsOneKeyAndRejectsCorruptFiles(@TempDir Path directory) throws IOException {
        LocalSecrets secrets = new LocalSecrets(directory);
        MockEnvironment runtime = new MockEnvironment();
        new YamlPropertySourceLoader().load("runtime", new FileSystemResource("src/main/resources/application.yml"))
                .forEach(source -> runtime.getPropertySources().addLast(source));
        secrets.configureJwt(runtime);
        new EnvValidationConfig(runtime);
        String key = runtime.getRequiredProperty("jwt.secret");
        assertThat(key).matches("[0-9a-f]{64}").isEqualTo(runtime.getProperty("app.visitor-hash-secret"));
        MockEnvironment restart = new MockEnvironment().withProperty("JWT_SECRET", "");
        new LocalSecrets(directory).configureJwt(restart);
        assertThat(restart.getProperty("JWT_SECRET")).isEqualTo(key);
        Files.writeString(directory.resolve("jwt.key"), "damaged");
        assertThatThrownBy(() -> secrets.configureJwt(new MockEnvironment()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("jwt.key");
        assertThat(Files.readString(directory.resolve("jwt.key"))).isEqualTo("damaged");
    }

    @Test
    void explicitKeyDoesNotRequireLocalStorage(@TempDir Path directory) {
        new LocalSecrets(directory).configureJwt(env);
        assertThat(env.getProperty("jwt.secret")).isEqualTo("1234567890abcdef".repeat(2));
        assertThat(directory).isEmptyDirectory();
    }

    @Test
    void twoCredentialsAreEnoughForSqlite() {
        new EnvValidationConfig(env);
        assertThat(env.getProperty("DB_TYPE")).isEqualTo("sqlite");
        assertThat(env.getProperty("jwt.expiration", Long.class)).isEqualTo(86400000L);
        assertThat(env.getProperty("jwt.refresh-expiration", Long.class)).isEqualTo(604800000L);
    }

    @ParameterizedTest
    @ValueSource(strings = {"JWT_SECRET", "ADMIN_PASSWORD", "JWT_EXPIRATION", "JWT_REFRESH_EXPIRATION"})
    void rejectsInvalidOverrides(String key) {
        env.setProperty(key, "0");
        assertThatThrownBy(() -> new EnvValidationConfig(env))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining(key);
    }

    @Test
    void mysqlStillRequiresExplicitConnectionSettings() {
        env.setProperty("DB_TYPE", "mysql");
        assertThatThrownBy(() -> new EnvValidationConfig(env))
                .hasMessageContainingAll("DB_HOST", "DB_PORT", "DB_NAME", "DB_USERNAME", "DB_PASSWORD");
        env.withProperty("DB_HOST", "localhost").withProperty("DB_PORT", "3306")
                .withProperty("DB_NAME", "blog").withProperty("DB_USERNAME", "author")
                .withProperty("DB_PASSWORD", "test-pass");
        new EnvValidationConfig(env);
    }

    @Test
    void malformedSchemaStopsStartupBeforeMigrations(@TempDir Path tempDir) throws Exception {
        String url = "jdbc:sqlite:" + tempDir.resolve("broken.db");
        env.setProperty("DB_URL_SQLITE", url);
        try (var connection = DriverManager.getConnection(url); var sql = connection.createStatement()) {
            // 缺少 user_id，建表脚本无法创建第一条索引。
            sql.execute("CREATE TABLE blog_post (id INTEGER PRIMARY KEY)");
        }
        try (var context = new AnnotationConfigApplicationContext()) {
            context.setEnvironment(env);
            context.register(DatabaseConfig.class);
            assertThatThrownBy(context::refresh).isInstanceOf(BeanCreationException.class)
                    .hasMessageContaining("idx_blog_post_user_id");
        }
        try (var connection = DriverManager.getConnection(url); var sql = connection.createStatement();
                var rows = sql.executeQuery("SELECT name FROM sqlite_master WHERE name = 'schema_migration'")) {
            assertThat(rows.next()).isFalse();
        }
    }
}
