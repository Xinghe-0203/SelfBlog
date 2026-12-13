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
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.mock.env.MockEnvironment;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.Map;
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
        EnvValidationConfig.validateOverrides(runtime);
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
        EnvValidationConfig.validateOverrides(env);
        assertThat(env.getProperty("DB_TYPE")).isEqualTo("sqlite");
        assertThat(env.getProperty("jwt.expiration", Long.class)).isEqualTo(86400000L);
        assertThat(env.getProperty("jwt.refresh-expiration", Long.class)).isEqualTo(604800000L);
    }

    @ParameterizedTest
    @ValueSource(strings = {"JWT_SECRET", "ADMIN_PASSWORD", "JWT_EXPIRATION", "JWT_REFRESH_EXPIRATION"})
    void rejectsInvalidOverrides(String key) {
        env.setProperty(key, "0");
        assertThatThrownBy(() -> EnvValidationConfig.validateOverrides(env))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining(key);
    }

    @Test
    void mysqlStillRequiresExplicitConnectionSettings() {
        env.setProperty("DB_TYPE", "mysql");
        assertThatThrownBy(() -> EnvValidationConfig.validateOverrides(env))
                .hasMessageContainingAll("DB_HOST", "DB_PORT", "DB_NAME", "DB_USERNAME", "DB_PASSWORD");
        env.withProperty("DB_HOST", "localhost").withProperty("DB_PORT", "3306")
                .withProperty("DB_NAME", "blog").withProperty("DB_USERNAME", "author")
                .withProperty("DB_PASSWORD", "test-pass");
        EnvValidationConfig.validateOverrides(env);
    }

    @Test
    void wrongRuntimeValuesFailTogetherBeforeKeysOrDatabaseAreCreated(@TempDir Path directory) {
        env.withProperty("JWT_SECRET", "")
                .withProperty("JWT_EXPIRATION", "invalid-test-value")
                .withProperty("JWT_REFRESH_EXPIRATION", "9223372036854775808")
                .withProperty("DB_URL_SQLITE", "jdbc:sqlite:" + directory.resolve("unused.db"));
        try (var context = runtimeContext(directory)) {
            context.register(DatabaseConfig.class);
            assertThatThrownBy(context::refresh).isInstanceOf(IllegalStateException.class)
                    .hasMessageContainingAll("JWT_EXPIRATION", "JWT_REFRESH_EXPIRATION")
                    .hasMessageNotContaining("invalid-test-value")
                    .hasNoCause();
        }
        assertThat(directory).isEmptyDirectory();
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "65536", "invalid-port", "999999999999999999999"})
    void checksPortOnlyWhenUsingMysql(String port) {
        env.setProperty("DB_PORT", port);
        EnvValidationConfig.validateOverrides(env);
        env.setProperty("DB_TYPE", "mysql");
        assertThatThrownBy(() -> EnvValidationConfig.validateOverrides(env))
                .hasMessageContaining("DB_PORT").hasNoCause();
    }

    @ParameterizedTest
    @ValueSource(strings = {"sqlite", "mysql"})
    void composeBlankOverridesShareOnePersistentKeyAcrossRestarts(String db, @TempDir Path directory) {
        // 不能只用 MockEnvironment.withProperty：真实系统环境把 JWT_SECRET 同时映射到 jwt.secret。
        env.getPropertySources().addFirst(new SystemEnvironmentPropertySource("compose",
                Map.of("JWT_SECRET", "", "ADMIN_PASSWORD", "")));
        assertThat(env.getProperty("jwt.secret")).isEmpty();
        env.withProperty("DB_TYPE", db)
                .withProperty("DB_HOST", "db").withProperty("DB_PORT", "3306")
                .withProperty("DB_NAME", "blog").withProperty("DB_USERNAME", "author")
                .withProperty("DB_PASSWORD", "test-only-password");
        String first;
        try (var context = runtimeContext(directory)) {
            context.refresh();
            first = env.getRequiredProperty("jwt.secret");
            assertThat(first).matches("[0-9a-f]{64}").isEqualTo(env.getProperty("app.visitor-hash-secret"));
        }
        env.getPropertySources().remove("selfblogLocalKey");
        try (var context = runtimeContext(directory)) {
            context.refresh();
            assertThat(env.getProperty("jwt.secret")).isEqualTo(first);
        }
    }

    @Test
    void testProfileCanSupplyIndependentCredentialsWithoutStorage(@TempDir Path directory) {
        env.withProperty("env.validation.enabled", "false")
                .withProperty("JWT_SECRET", "")
                .withProperty("jwt.secret", "test-fixture");
        try (var context = runtimeContext(directory)) {
            context.refresh();
            assertThat(env.getProperty("jwt.secret")).isEqualTo("test-fixture");
        }
        assertThat(directory).isEmptyDirectory();
    }

    private AnnotationConfigApplicationContext runtimeContext(Path directory) {
        var context = new AnnotationConfigApplicationContext();
        context.setEnvironment(env);
        context.registerBean(LocalSecrets.class, () -> new LocalSecrets(directory));
        context.register(EnvValidationConfig.class);
        return context;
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
