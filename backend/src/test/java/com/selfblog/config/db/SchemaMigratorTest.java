package com.selfblog.config.db;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.selfblog.config.db.SchemaMigrator.Dialect.H2;
import static com.selfblog.config.db.SchemaMigrator.Dialect.MYSQL;
import static com.selfblog.config.db.SchemaMigrator.Dialect.SQLITE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link SchemaMigrator} 的行为测试：跑在真实的 SQLite 文件库与真实的 H2 内存库上，
 * 不用 mock。
 *
 * <p>两个方向都要证明：</p>
 * <ul>
 *   <li><b>老库升级</b>：建表时不带新列的老库，迁移后列出现、老数据原样保留、版本被登记；</li>
 *   <li><b>全新库幂等</b>：建表时已经带新列的库（全新安装），迁移不报「列重复」，只登记版本。</li>
 * </ul>
 *
 * <p>MySQL 走的是另一条代码路径（{@code information_schema}），本机没有 MySQL 实例，
 * 由 CI 的 mysql 任务在真实 MySQL 8 上覆盖：那里的库是全新建的，迁移器会执行
 * {@code CREATE TABLE IF NOT EXISTS schema_migration}、读一次历史表、逐个迁移跳过。</p>
 */
@DisplayName("SchemaMigrator")
class SchemaMigratorTest {

    /** 改动之前的 blog_post（SQLite 方言），代表一个真实的老库。 */
    private static final String OLD_SQLITE_BLOG_POST = """
            CREATE TABLE blog_post (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                user_id INTEGER NOT NULL,
                title TEXT NOT NULL,
                summary TEXT DEFAULT NULL,
                cover_url TEXT DEFAULT NULL,
                content TEXT NOT NULL,
                topic_ids TEXT DEFAULT NULL,
                category TEXT DEFAULT '其他',
                view_count INTEGER DEFAULT 0,
                like_count INTEGER DEFAULT 0,
                comment_count INTEGER DEFAULT 0,
                collect_count INTEGER DEFAULT 0,
                share_count INTEGER DEFAULT 0,
                status INTEGER DEFAULT 1,
                reviewer_id INTEGER DEFAULT NULL,
                review_time TEXT DEFAULT NULL,
                reject_reason TEXT DEFAULT NULL,
                create_time TEXT DEFAULT (datetime('now','localtime')),
                update_time TEXT DEFAULT (datetime('now','localtime')),
                is_deleted INTEGER DEFAULT 0
            )""";

    /** 同一张表的 H2 方言（取自 src/test/resources/schema.sql 改动前的形状）。 */
    private static final String OLD_H2_BLOG_POST = """
            CREATE TABLE blog_post (
                id BIGINT AUTO_INCREMENT PRIMARY KEY,
                user_id BIGINT NOT NULL,
                title VARCHAR(255) NOT NULL,
                summary VARCHAR(500),
                content CLOB,
                topic_ids VARCHAR(500),
                category VARCHAR(50),
                cover_url VARCHAR(500),
                view_count BIGINT DEFAULT 0,
                like_count INT DEFAULT 0,
                comment_count INT DEFAULT 0,
                collect_count INT DEFAULT 0,
                share_count INT DEFAULT 0,
                status INT DEFAULT 1,
                reviewer_id BIGINT,
                review_time TIMESTAMP NULL,
                reject_reason VARCHAR(500),
                create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                update_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                is_deleted INT DEFAULT 0
            )""";

    /** 新建一张最小的探针表，供自定义迁移测试使用。 */
    private static final String PROBE_TABLE = "CREATE TABLE probe_table (id INTEGER PRIMARY KEY, probe_a TEXT)";

    @TempDir
    Path tempDir;

    private DataSource sqlite() {
        return new DriverManagerDataSource("jdbc:sqlite:" + tempDir.resolve("old.db").toAbsolutePath());
    }

    private static DataSource h2() {
        // 每个测试一个独立的内存库；DB_CLOSE_DELAY=-1 让迁移器关掉连接后库仍然存在
        String name = "mig_" + UUID.randomUUID().toString().replace("-", "");
        return new DriverManagerDataSource("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=-1;MODE=MySQL", "sa", "");
    }

    // ------------------------------------------------------------------
    // 老库升级
    // ------------------------------------------------------------------

    @Test
    @DisplayName("SQLite 老库：补列、登记版本、老数据原样保留")
    void upgradesOldSqliteDatabaseInPlace() throws Exception {
        DataSource dataSource = sqlite();
        exec(dataSource, OLD_SQLITE_BLOG_POST);
        exec(dataSource, "INSERT INTO blog_post(user_id, title, content) VALUES (1, '老文章', '正文')");

        SchemaMigrator.Outcome outcome = SchemaMigrator.migrate(dataSource);

        assertEquals(SQLITE, outcome.dialect());
        // 老库里没有 guest_comment 表：V3（评论回复列）跳过补列但仍登记——表将来出现时四份 schema 已带列
        assertEquals(List.of(1, 2, 3, 4), outcome.applied());
        assertTrue(outcome.changedDatabase());
        try (Connection connection = dataSource.getConnection()) {
            assertTrue(SchemaMigrator.columnExists(connection, SQLITE, "blog_post", "pinned_at"));
            assertTrue(SchemaMigrator.columnExists(connection, SQLITE, "blog_post", "scheduled_at"));
        }
        // 老数据还在，新列对老行是 NULL（正好是「未置顶 / 未定时」）
        assertEquals(1, queryLong(dataSource,
                "SELECT COUNT(*) FROM blog_post WHERE title = '老文章' AND pinned_at IS NULL AND scheduled_at IS NULL"));
        // 两条迁移都被登记（含描述，便于运维追溯）
        assertEquals(4, queryLong(dataSource, "SELECT COUNT(*) FROM schema_migration"));
        assertEquals("文章置顶：blog_post 增加 pinned_at",
                queryString(dataSource, "SELECT description FROM schema_migration WHERE version = 1"));
    }

    @Test
    @DisplayName("SQLite 老库：第二次启动没有任何迁移可做")
    void secondRunOnSqliteIsNoOp() throws Exception {
        DataSource dataSource = sqlite();
        exec(dataSource, OLD_SQLITE_BLOG_POST);
        SchemaMigrator.migrate(dataSource);

        SchemaMigrator.Outcome again = SchemaMigrator.migrate(dataSource);

        assertEquals(SQLITE, again.dialect());
        assertTrue(again.applied().isEmpty());
        assertFalse(again.changedDatabase());
        assertEquals(4, queryLong(dataSource, "SELECT COUNT(*) FROM schema_migration"));
    }

    @Test
    @DisplayName("SQLite 全新库（列已存在）：不报列重复，只登记版本")
    void freshSqliteDatabaseOnlyRecordsVersions() throws Exception {
        DataSource dataSource = sqlite();
        exec(dataSource, OLD_SQLITE_BLOG_POST.replace("is_deleted INTEGER DEFAULT 0",
                "is_deleted INTEGER DEFAULT 0, pinned_at TEXT DEFAULT NULL, scheduled_at TEXT DEFAULT NULL"));

        SchemaMigrator.Outcome outcome = SchemaMigrator.migrate(dataSource);

        assertEquals(List.of(1, 2, 3, 4), outcome.applied(), "已存在的列不应阻止版本登记");
        assertEquals(1, queryLong(dataSource,
                "SELECT COUNT(*) FROM pragma_table_info('blog_post') WHERE name = 'pinned_at'"),
                "列不能因为迁移而出现两份");
    }

    @Test
    @DisplayName("H2 老库：补列、登记版本、老数据原样保留")
    void upgradesOldH2DatabaseInPlace() throws Exception {
        DataSource dataSource = h2();
        exec(dataSource, OLD_H2_BLOG_POST);
        exec(dataSource, "INSERT INTO blog_post(user_id, title, content) VALUES (1, '老文章', '正文')");

        SchemaMigrator.Outcome outcome = SchemaMigrator.migrate(dataSource);

        assertEquals(H2, outcome.dialect());
        assertEquals(List.of(1, 2, 3, 4), outcome.applied());
        try (Connection connection = dataSource.getConnection()) {
            assertTrue(SchemaMigrator.columnExists(connection, H2, "blog_post", "pinned_at"));
            // 传小写的表名/列名即可：H2 把标识符折叠成大写，columnExists 内部按大写比较
            assertTrue(SchemaMigrator.columnExists(connection, H2, "blog_post", "scheduled_at"));
        }
        assertEquals(1, queryLong(dataSource,
                "SELECT COUNT(*) FROM blog_post WHERE title = '老文章' AND pinned_at IS NULL AND scheduled_at IS NULL"));
    }

    // ------------------------------------------------------------------
    // 失败与重放
    // ------------------------------------------------------------------

    @Test
    @DisplayName("某一步失败：该版本不登记、异常带出可手动执行的 SQL，修好后可以接着跑")
    void failedVersionIsNotRecordedAndCanBeResumed() throws Exception {
        DataSource dataSource = sqlite();
        exec(dataSource, PROBE_TABLE);
        AtomicBoolean firstAttempt = new AtomicBoolean(true);
        SchemaMigrator.Step flaky = new SchemaMigrator.Step() {
            @Override
            public void apply(Connection connection, SchemaMigrator.Dialect dialect) throws SQLException {
                if (firstAttempt.compareAndSet(true, false)) {
                    throw new SQLException("模拟：迁移执行到一半失败");
                }
                try (Statement statement = connection.createStatement()) {
                    statement.executeUpdate("CREATE INDEX IF NOT EXISTS idx_probe_a ON probe_table (probe_a)");
                }
            }

            @Override
            public String describe(SchemaMigrator.Dialect dialect) {
                return "CREATE INDEX idx_probe_a ON probe_table (probe_a)";
            }
        };
        List<SchemaMigrator.Migration> migrations = List.of(
                new SchemaMigrator.Migration(1, "加列 probe_a", List.of(
                        SchemaMigrator.addColumn("probe_table", "probe_a", "TEXT", "VARCHAR(100)", "VARCHAR(100)"))),
                new SchemaMigrator.Migration(2, "加列 probe_b 并建索引", List.of(
                        SchemaMigrator.addColumn("probe_table", "probe_b", "TEXT", "VARCHAR(100)", "VARCHAR(100)"),
                        flaky)),
                new SchemaMigrator.Migration(3, "加列 probe_c", List.of(
                        SchemaMigrator.addColumn("probe_table", "probe_c", "TEXT", "VARCHAR(100)", "VARCHAR(100)"))));

        SchemaMigrator.MigrationFailedException failure = assertThrows(
                SchemaMigrator.MigrationFailedException.class,
                () -> SchemaMigrator.migrate(dataSource, migrations));
        assertEquals(2, failure.getVersion());
        assertTrue(failure.getMessage().contains("版本 2"), failure.getMessage());
        assertTrue(failure.getMessage().contains("CREATE INDEX idx_probe_a ON probe_table (probe_a)"),
                "异常消息必须带出可以手动执行的 SQL：" + failure.getMessage());

        // 1 已提交并登记；2、3 都没有
        assertEquals(1, queryLong(dataSource, "SELECT COUNT(*) FROM schema_migration"));
        assertEquals(1, queryLong(dataSource, "SELECT version FROM schema_migration"));

        // 修好之后重跑：接着完成 2、3（步骤各自幂等，重放安全）
        SchemaMigrator.Outcome resumed = SchemaMigrator.migrate(dataSource, migrations);
        assertEquals(List.of(2, 3), resumed.applied());
        assertEquals(3, queryLong(dataSource, "SELECT COUNT(*) FROM schema_migration"));
        try (Connection connection = dataSource.getConnection()) {
            assertTrue(SchemaMigrator.columnExists(connection, SQLITE, "probe_table", "probe_b"));
            assertTrue(SchemaMigrator.columnExists(connection, SQLITE, "probe_table", "probe_c"));
            assertTrue(SchemaMigrator.indexExists(connection, SQLITE, "idx_probe_a", "probe_table"));
        }
    }

    @Test
    @DisplayName("SQLite 在预占版本并补列后发生 Error：版本和 DDL 必须一起回滚，下次可重试")
    void sqliteRollsBackClaimAndDdlOnError() throws Exception {
        DataSource db = sqlite();
        exec(db, PROBE_TABLE);
        var column = SchemaMigrator.addColumn("probe_table", "probe_b", "TEXT", "TEXT", "TEXT");
        var interrupted = new SchemaMigrator.Step() {
            @Override
            public void apply(Connection connection, SchemaMigrator.Dialect dialect) {
                throw new AssertionError("模拟步骤异常中断");
            }

            @Override
            public String describe(SchemaMigrator.Dialect dialect) {
                return "中断";
            }
        };
        var migration = new SchemaMigrator.Migration(1, "补列", List.of(column, interrupted));
        assertThrows(AssertionError.class, () -> SchemaMigrator.migrate(db, List.of(migration)));
        assertEquals(0, queryLong(db, "SELECT COUNT(*) FROM schema_migration"));
        try (Connection connection = db.getConnection()) {
            assertFalse(SchemaMigrator.columnExists(connection, SQLITE, "probe_table", "probe_b"));
        }
        var retry = new SchemaMigrator.Migration(1, "补列", List.of(column));
        assertEquals(List.of(1), SchemaMigrator.migrate(db, List.of(retry)).applied());
    }

    @Test
    @DisplayName("索引步骤幂等：重复执行不会重复建索引")
    void createIndexStepIsIdempotent() throws Exception {
        DataSource dataSource = sqlite();
        exec(dataSource, PROBE_TABLE);
        List<SchemaMigrator.Migration> migrations = List.of(new SchemaMigrator.Migration(1, "建索引", List.of(
                SchemaMigrator.createIndex("idx_probe_a", "probe_table", "probe_a"))));

        assertEquals(List.of(1), SchemaMigrator.migrate(dataSource, migrations).applied());
        assertTrue(SchemaMigrator.migrate(dataSource, migrations).applied().isEmpty());
        try (Connection connection = dataSource.getConnection()) {
            assertTrue(SchemaMigrator.indexExists(connection, SQLITE, "idx_probe_a", "probe_table"));
        }
    }

    @Test
    @DisplayName("表不存在时加列/建索引步骤跳过：MySQL 老库只建了核心表也能正常启动")
    void columnStepsAreSkippedWhenTheTableIsMissing() throws Exception {
        DataSource dataSource = sqlite();
        List<SchemaMigrator.Migration> migrations = List.of(new SchemaMigrator.Migration(1, "给不存在的表补列", List.of(
                SchemaMigrator.addColumn("missing_table", "probe", "TEXT", "VARCHAR(100)", "VARCHAR(100)"),
                SchemaMigrator.createIndex("idx_missing_probe", "missing_table", "probe"))));

        SchemaMigrator.Outcome outcome = SchemaMigrator.migrate(dataSource, migrations);

        assertEquals(List.of(1), outcome.applied(), "缺表时跳过并登记版本（表将来出现时四份 schema 已带这些列）");
        assertEquals(0, queryLong(dataSource, "SELECT COUNT(*) FROM sqlite_master WHERE name = 'missing_table'"));

        // 表后来由建表脚本创建（带着列）：版本已登记，不会重复补列
        exec(dataSource, "CREATE TABLE missing_table (id INTEGER PRIMARY KEY, probe TEXT)");
        assertTrue(SchemaMigrator.migrate(dataSource, migrations).applied().isEmpty());
        try (Connection connection = dataSource.getConnection()) {
            assertTrue(SchemaMigrator.columnExists(connection, SQLITE, "missing_table", "probe"));
        }
    }

    @Test
    @DisplayName("并发启动：两个 H2 实例同时登记版本，只有一个实例报告新增")
    void concurrentRegistrationsConverge() throws Exception {
        DataSource db = h2();
        SchemaMigrator.migrate(db, List.of());
        var ready = new CyclicBarrier(2);
        var step = new SchemaMigrator.Step() {
            @Override
            public void apply(Connection connection, SchemaMigrator.Dialect dialect) throws SQLException {
                // 强制两个连接都读过同一份空历史后再登记，避免把串行启动误测为并发启动。
                try {
                    ready.await(10, TimeUnit.SECONDS);
                } catch (Exception e) {
                    throw new SQLException("启动同步失败", e);
                }
            }

            @Override
            public String describe(SchemaMigrator.Dialect dialect) {
                return "等待另一条连接";
            }
        };
        var migrations = List.of(new SchemaMigrator.Migration(1, "登记探针", List.of(step)));
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> SchemaMigrator.migrate(db, migrations));
            var b = pool.submit(() -> SchemaMigrator.migrate(db, migrations));
            assertEquals(1, a.get(15, TimeUnit.SECONDS).applied().size() + b.get(15, TimeUnit.SECONDS).applied().size());
        }
        assertEquals(1, queryLong(db, "SELECT COUNT(*) FROM schema_migration"));
    }

    @Test
    @DisplayName("SQLite 两个连接并发升级同一老库：每个版本只登记一次")
    void concurrentSqliteUpgradeConverges() throws Exception {
        try (var db = DatabaseConfig.buildSqliteDataSource("jdbc:sqlite:" + tempDir.resolve("shared.db"), 2, 5000);
             var pool = Executors.newFixedThreadPool(2)) {
            exec(db, OLD_SQLITE_BLOG_POST);
            SchemaMigrator.migrate(db, List.of());
            var ready = new CyclicBarrier(2);
            java.util.concurrent.Callable<SchemaMigrator.Outcome> migrate = () -> {
                ready.await(10, TimeUnit.SECONDS);
                return SchemaMigrator.migrate(db);
            };
            var a = pool.submit(migrate);
            var b = pool.submit(migrate);
            assertEquals(SchemaMigrations.ALL.size(),
                    a.get(15, TimeUnit.SECONDS).applied().size() + b.get(15, TimeUnit.SECONDS).applied().size());
            assertEquals(SchemaMigrations.ALL.size(), queryLong(db, "SELECT COUNT(*) FROM schema_migration"));
            assertEquals(0, queryLong(db, "SELECT COUNT(*) FROM blog_post WHERE pinned_at IS NULL AND scheduled_at IS NULL"));
        }
    }

    @Test
    @DisplayName("H2 迁移只对当前 schema 检查表、列和索引")
    void ignoresObjectsInOtherH2Schemas() throws Exception {
        DataSource db = h2();
        exec(db, "CREATE SCHEMA archive");
        exec(db, "CREATE TABLE archive.probe_table (id INT, probe_a TEXT)");
        exec(db, "CREATE INDEX archive.idx_probe ON archive.probe_table (probe_a)");
        try (var connection = db.getConnection()) {
            assertFalse(SchemaMigrator.tableExists(connection, H2, "probe_table"));
            assertFalse(SchemaMigrator.columnExists(connection, H2, "probe_table", "probe_a"));
            assertFalse(SchemaMigrator.indexExists(connection, H2, "idx_probe", "probe_table"));
        }
        exec(db, "CREATE TABLE probe_table (id INT)");
        var migrations = List.of(new SchemaMigrator.Migration(1, "本地补列和索引", List.of(
                SchemaMigrator.addColumn("probe_table", "probe_a", "TEXT", "TEXT", "TEXT"),
                SchemaMigrator.createIndex("idx_probe", "probe_table", "probe_a"))));
        assertEquals(List.of(1), SchemaMigrator.migrate(db, migrations).applied());
        assertEquals(0, queryLong(db, "SELECT COUNT(probe_a) FROM probe_table"));
        assertEquals(1, queryLong(db, "SELECT COUNT(*) FROM INFORMATION_SCHEMA.INDEXES "
                + "WHERE TABLE_SCHEMA = CURRENT_SCHEMA() AND INDEX_NAME = 'IDX_PROBE'"));
    }

    @Test
    @DisplayName("同名索引属于另一张表，不能把无效建索引步骤登记为成功")
    void sameNameOnAnotherTableDoesNotCompleteIndexMigration() throws Exception {
        for (DataSource db : List.of(sqlite(), h2())) {
            exec(db, PROBE_TABLE);
            exec(db, "CREATE TABLE old_probe (probe_a TEXT)");
            exec(db, "CREATE INDEX idx_probe ON old_probe (probe_a)");
            var migration = new SchemaMigrator.Migration(1, "同名索引", List.of(
                    SchemaMigrator.createIndex("idx_probe", "probe_table", "probe_a")));
            assertThrows(SchemaMigrator.MigrationFailedException.class,
                    () -> SchemaMigrator.migrate(db, List.of(migration)));
            assertEquals(0, queryLong(db, "SELECT COUNT(*) FROM schema_migration"));
            exec(db, "DROP INDEX idx_probe");
            assertEquals(List.of(1), SchemaMigrator.migrate(db, List.of(migration)).applied());
        }
    }

    // ------------------------------------------------------------------
    // 登记规则与输入校验
    // ------------------------------------------------------------------

    @Test
    @DisplayName("版本号重复或倒序登记：直接拒绝，不碰数据库")
    void invalidVersionListsAreRejected() throws Exception {
        DataSource dataSource = sqlite();
        List<SchemaMigrator.Migration> duplicated = List.of(
                new SchemaMigrator.Migration(1, "一", List.of()),
                new SchemaMigrator.Migration(1, "又一", List.of()));
        List<SchemaMigrator.Migration> descending = List.of(
                new SchemaMigrator.Migration(2, "二", List.of()),
                new SchemaMigrator.Migration(1, "一", List.of()));

        assertThrows(IllegalStateException.class, () -> SchemaMigrator.migrate(dataSource, duplicated));
        assertThrows(IllegalStateException.class, () -> SchemaMigrator.migrate(dataSource, descending));
        assertEquals(0, queryLong(dataSource, "SELECT COUNT(*) FROM sqlite_master WHERE name = 'schema_migration'"));
    }

    @Test
    @DisplayName("表名/列名/类型/索引列只接受白名单形状，挡住拼写错误与注入")
    void stepFactoriesValidateTheirInputs() {
        assertThrows(IllegalArgumentException.class, () ->
                SchemaMigrator.addColumn("blog_post; DROP TABLE blog_post", "x", "TEXT", "TEXT", "TEXT"));
        assertThrows(IllegalArgumentException.class, () ->
                SchemaMigrator.addColumn("blog_post", "PinnedAt", "TEXT", "TEXT", "TEXT"));
        assertThrows(IllegalArgumentException.class, () ->
                SchemaMigrator.addColumn("blog_post", "pinned_at", "TEXT", "TEXT); DROP TABLE x--", "TEXT"));
        assertThrows(IllegalArgumentException.class, () ->
                SchemaMigrator.createIndex("idx_bad", "blog_post", "a); DROP TABLE blog_post--"));
    }

    @Test
    @DisplayName("同一步骤在三种方言下给出各自的 SQL")
    void stepsDescribeDialectSpecificSql() {
        SchemaMigrator.Step column = SchemaMigrator.addColumn("blog_post", "pinned_at", "TEXT", "DATETIME", "TIMESTAMP");
        assertEquals("ALTER TABLE blog_post ADD COLUMN pinned_at TEXT", column.describe(SQLITE));
        assertEquals("ALTER TABLE blog_post ADD COLUMN pinned_at DATETIME", column.describe(MYSQL));
        assertEquals("ALTER TABLE blog_post ADD COLUMN pinned_at TIMESTAMP", column.describe(H2));

        SchemaMigrator.Step index = SchemaMigrator.createIndex("idx_pin", "blog_post", "pinned_at");
        assertEquals("CREATE INDEX IF NOT EXISTS idx_pin ON blog_post (pinned_at)", index.describe(SQLITE));
        assertEquals("CREATE INDEX idx_pin ON blog_post (pinned_at)", index.describe(MYSQL), "MySQL 不支持 CREATE INDEX IF NOT EXISTS");
    }

    @Test
    @DisplayName("方言由驱动自报的产品名判定")
    void dialectIsDetectedFromTheDriver() throws Exception {
        try (Connection sqliteConnection = sqlite().getConnection();
             Connection h2Connection = h2().getConnection()) {
            assertEquals(SQLITE, SchemaMigrator.dialectOf(sqliteConnection));
            assertEquals(H2, SchemaMigrator.dialectOf(h2Connection));
            assertNotNull(SchemaMigrator.dialectOf(h2Connection).name());
        }
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    private static void exec(DataSource dataSource, String sql) throws SQLException {
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            statement.executeUpdate(sql);
        }
    }

    private static long queryLong(DataSource dataSource, String sql) throws SQLException {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery(sql)) {
            return rows.next() ? rows.getLong(1) : -1;
        }
    }

    private static String queryString(DataSource dataSource, String sql) throws SQLException {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery(sql)) {
            return rows.next() ? rows.getString(1) : null;
        }
    }
}
