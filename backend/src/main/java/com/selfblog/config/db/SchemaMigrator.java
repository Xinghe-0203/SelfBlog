package com.selfblog.config.db;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 版本化、幂等的 schema 迁移器：给<b>已有数据库</b>补列、补索引。
 *
 * <p><b>为什么需要它</b>：本仓库此前没有任何列级迁移手段——SQLite 启动脚本与
 * {@code migration-selfblog.sql} 只有 {@code CREATE TABLE IF NOT EXISTS}，{@code ALTER TABLE}
 * 全仓零出现。结果是给 {@code blog_post} 加一列对老库会<b>静默不生效</b>（新代码读写一个不存在的列，
 * 线上直接 500），功能只能绕路（例如 SEO 元数据被迫放进独立的 {@code post_seo} 表）。
 * 作者在多处文档里把这一点记为已知限制。</p>
 *
 * <p><b>设计</b>：</p>
 * <ul>
 *   <li>迁移按整数版本号登记在 {@code schema_migration} 表里；已登记的版本不再执行。</li>
 *   <li>每个步骤都<b>自带存在性判断</b>（列是否已存在、索引是否已存在），所以重放安全：
 *       全新数据库（建表语句里已有该列）、老库（缺列）、执行到一半崩溃的库，最终都会收敛。</li>
 *   <li>方言由 JDBC 驱动自报的产品名判定（SQLite / MySQL / H2），而不是读 {@code DB_TYPE}——
 *       测试里的 H2 并没有那个配置。</li>
 *   <li>只做 {@code CREATE TABLE IF NOT EXISTS} 做不到的事：加列、建索引。
 *       <b>新表</b>仍然按既有约定追加到四份 schema 文件，不在这里重复一份 DDL。</li>
 *   <li>每个版本成功后立即提交并登记。失败则抛出带「可手动执行的 SQL」的异常，由调用方决定是否
 *       中止启动；下次启动只会重放未登记的版本。</li>
 * </ul>
 *
 * <p><b>MySQL 的特别说明</b>：MySQL 的 DDL 会隐式提交，单条 {@code ALTER TABLE} 本身是原子的；
 * 一个版本里若有多条 DDL 而中途失败，已完成的那些因为幂等不会在重放时出错。</p>
 */
public final class SchemaMigrator {

    private static final Logger log = LoggerFactory.getLogger(SchemaMigrator.class);

    /** 迁移历史表名。这张表由迁移器自己创建与维护，不出现在四份 schema 文件里。 */
    static final String HISTORY_TABLE = "schema_migration";

    /** 本仓库的表名 / 列名 / 索引名一律是小写蛇形；工厂方法用它挡住拼写错误与注入。 */
    private static final Pattern IDENTIFIER = Pattern.compile("[a-z][a-z0-9_]*");

    /** 列类型只允许出现字母、数字与括号逗号空格（如 {@code VARCHAR(200)}、{@code DATETIME}）。 */
    private static final Pattern TYPE = Pattern.compile("[A-Za-z0-9(), ]+");

    private SchemaMigrator() {
    }

    /** 支持的数据库方言。 */
    public enum Dialect { SQLITE, MYSQL, H2 }

    /** 迁移里的一步。必须幂等：对已经生效的库再次执行不产生任何改动。 */
    public interface Step {
        void apply(Connection connection, Dialect dialect) throws SQLException;

        /** 这一步在给定方言下实际会执行的 SQL，用于日志与「请手动执行」提示。 */
        String describe(Dialect dialect);
    }

    /** 一个带版本号的迁移：版本号在全仓库内唯一且只增不减。 */
    public record Migration(int version, String description, List<Step> steps) {
        public Migration {
            if (version < 1) throw new IllegalArgumentException("迁移版本号必须从 1 开始：" + version);
            steps = List.copyOf(steps);
        }
    }

    /** 一次迁移执行的结果。 */
    public record Outcome(Dialect dialect, List<Integer> applied) {
        public Outcome {
            applied = List.copyOf(applied);
        }

        public boolean changedDatabase() {
            return !applied.isEmpty();
        }
    }

    /**
     * 迁移失败。消息里带上失败步骤的 SQL，运维可以手动执行后重启。
     * 不继承 {@link SQLException}：调用方（数据源装配）只需要决定是否中止启动。
     */
    public static final class MigrationFailedException extends IllegalStateException {
        private final int version;

        MigrationFailedException(Migration migration, String sql, Throwable cause) {
            super("数据库迁移失败（版本 " + migration.version() + "：" + migration.description() + "）。"
                    + "请先在数据库上手动执行下面的语句，然后重启应用：" + sql, cause);
            this.version = migration.version();
        }

        public int getVersion() {
            return version;
        }
    }

    /** 执行仓库登记的全部待执行迁移。 */
    public static Outcome migrate(DataSource dataSource) throws SQLException {
        return migrate(dataSource, SchemaMigrations.ALL);
    }

    /** 执行给定迁移列表中尚未登记的版本（测试里传入自定义迁移）。 */
    static Outcome migrate(DataSource dataSource, List<Migration> migrations) throws SQLException {
        verifyVersions(migrations);
        try (Connection connection = dataSource.getConnection()) {
            Dialect dialect = dialectOf(connection);
            ensureHistoryTable(connection, dialect);
            Set<Integer> applied = appliedVersions(connection);
            List<Integer> newlyApplied = new ArrayList<>();
            boolean previousAutoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
            try {
                for (Migration migration : migrations) {
                    if (applied.contains(migration.version())) continue;
                    if (!applyVersion(connection, dialect, migration)) {
                        applied.add(migration.version());
                        continue;
                    }
                    connection.commit();
                    newlyApplied.add(migration.version());
                    log.info("[SchemaMigrator] 版本 {} 已应用：{}", migration.version(), migration.description());
                }
            } catch (SQLException | RuntimeException | Error e) {
                // setAutoCommit(true) 会隐式提交。失败后只能回滚并关闭连接，不能把
                // SQLite 预占的版本和半成品 DDL 当作成功提交，也不能覆盖原始异常。
                try {
                    connection.rollback();
                } catch (SQLException rollbackFailure) {
                    e.addSuppressed(rollbackFailure);
                }
                throw e;
            }
            connection.setAutoCommit(previousAutoCommit);
            if (newlyApplied.isEmpty()) {
                log.info("[SchemaMigrator] {} 上没有待执行的迁移（已登记 {} 个版本）", dialect, applied.size());
            } else {
                log.info("[SchemaMigrator] {} 本次应用了 {} 个迁移：{}", dialect, newlyApplied.size(), newlyApplied);
            }
            return new Outcome(dialect, newlyApplied);
        }
    }

    // ------------------------------------------------------------------
    // 步骤工厂
    // ------------------------------------------------------------------

    /**
     * 给已有表加一列（列已存在则跳过）。三种方言的列类型分别给出：
     * 时间一般是 {@code TEXT} / {@code DATETIME} / {@code TIMESTAMP}，
     * 标志位一般是 {@code INTEGER} / {@code TINYINT} / {@code INT}。
     */
    public static Step addColumn(String table, String column, String sqliteType, String mysqlType, String h2Type) {
        requireIdentifier(table, "表名");
        requireIdentifier(column, "列名");
        requireType(sqliteType, mysqlType, h2Type);
        return new GuardedStep() {
            @Override
            boolean alreadyApplied(Connection connection, Dialect dialect) throws SQLException {
                // 表本身不存在（MySQL 老库可能只建了核心表、没跑 migration-selfblog.sql）时直接跳过：
                // 没有表就没有「缺列」，硬 ALTER 只会让应用启动失败。表将来由建表脚本创建时，
                // 四份 schema 里已经带着这些列（SchemaFilesParityTest 守着这一点）。
                return !tableExists(connection, dialect, table)
                        || columnExists(connection, dialect, table, column);
            }

            @Override
            String sql(Dialect dialect) {
                String type = switch (dialect) {
                    case SQLITE -> sqliteType;
                    case MYSQL -> mysqlType;
                    case H2 -> h2Type;
                };
                return "ALTER TABLE " + table + " ADD COLUMN " + column + " " + type;
            }
        };
    }

    /**
     * 建索引（同名索引已存在则跳过）。{@code columns} 是原样拼进括号的片段，
     * 例如 {@code "post_id, revision_no"}。
     */
    public static Step createIndex(String indexName, String table, String columns) {
        requireIdentifier(indexName, "索引名");
        requireIdentifier(table, "表名");
        if (columns == null || !columns.matches("[a-z0-9_, ]+")) {
            throw new IllegalArgumentException("索引列只能包含小写字母、数字、下划线、逗号与空格：" + columns);
        }
        return new GuardedStep() {
            @Override
            boolean alreadyApplied(Connection connection, Dialect dialect) throws SQLException {
                return !tableExists(connection, dialect, table)
                        || indexExists(connection, dialect, indexName, table);
            }

            @Override
            String sql(Dialect dialect) {
                // MySQL 不支持 CREATE INDEX IF NOT EXISTS，靠 alreadyApplied 的判断保证幂等。
                String ifNotExists = dialect == Dialect.MYSQL ? "" : "IF NOT EXISTS ";
                return "CREATE INDEX " + ifNotExists + indexName + " ON " + table + " (" + columns + ")";
            }
        };
    }

    /** 带存在性判断的 DDL 步骤：已生效则跳过，否则执行并记录。 */
    private abstract static class GuardedStep implements Step {
        abstract boolean alreadyApplied(Connection connection, Dialect dialect) throws SQLException;

        abstract String sql(Dialect dialect);

        @Override
        public final void apply(Connection connection, Dialect dialect) throws SQLException {
            if (alreadyApplied(connection, dialect)) return;
            try (Statement statement = connection.createStatement()) {
                statement.executeUpdate(sql(dialect));
            } catch (SQLException e) {
                // 多个实例同时启动时，另一个实例可能刚执行过同一条 DDL：复核一次，对方已经做了就视为成功。
                if (alreadyApplied(connection, dialect)) return;
                throw e;
            }
            // SQLite / H2 的 IF NOT EXISTS 遇到其他表上的同名索引也会静默跳过。
            if (!alreadyApplied(connection, dialect)) {
                throw new SQLException("DDL 执行后未找到目标列或索引，请检查表名和索引归属：" + sql(dialect));
            }
        }

        @Override
        public final String describe(Dialect dialect) {
            return sql(dialect);
        }
    }

    // ------------------------------------------------------------------
    // 内部流程
    // ------------------------------------------------------------------

    private static void verifyVersions(List<Migration> migrations) {
        Set<Integer> seen = new LinkedHashSet<>();
        int previous = 0;
        for (Migration migration : migrations) {
            if (!seen.add(migration.version())) {
                throw new IllegalStateException("迁移版本号重复：" + migration.version());
            }
            if (migration.version() < previous) {
                throw new IllegalStateException("迁移必须按版本号升序登记，版本 " + migration.version() + " 出现在 " + previous + " 之后");
            }
            previous = migration.version();
        }
    }

    /**
     * SQLite 在同一事务里先争取版本，再执行 DDL，避免两个 DEFERRED 事务都先读元数据、
     * 随后升级为写事务时发生 SQLITE_BUSY_SNAPSHOT。登记与 DDL 一起提交或回滚。
     * MySQL / H2 的 DDL 会隐式提交，只能先执行幂等步骤，最后再尝试登记。
     */
    private static boolean applyVersion(Connection connection, Dialect dialect, Migration migration) throws SQLException {
        if (dialect == Dialect.SQLITE && !record(connection, dialect, migration)) {
            connection.rollback();
            return false;
        }
        apply(connection, dialect, migration);
        if (dialect == Dialect.SQLITE) return true;
        try {
            return record(connection, dialect, migration);
        } catch (SQLException e) {
            // 只在登记语句的唯一键冲突时复核，不吞掉迁移步骤本身的失败。
            boolean duplicate = dialect == Dialect.MYSQL ? e.getErrorCode() == 1062 : "23505".equals(e.getSQLState());
            if (!duplicate) throw e;
            connection.rollback();
            if (!appliedVersions(connection).contains(migration.version())) throw e;
            return false;
        }
    }

    private static void apply(Connection connection, Dialect dialect, Migration migration) {
        for (Step step : migration.steps()) {
            try {
                step.apply(connection, dialect);
            } catch (SQLException e) {
                throw new MigrationFailedException(migration, step.describe(dialect), e);
            }
        }
    }

    private static void ensureHistoryTable(Connection connection, Dialect dialect) throws SQLException {
        String ddl = switch (dialect) {
            case SQLITE -> "CREATE TABLE IF NOT EXISTS " + HISTORY_TABLE + " ("
                    + "version INTEGER PRIMARY KEY, description TEXT NOT NULL, applied_at TEXT NOT NULL)";
            case MYSQL -> "CREATE TABLE IF NOT EXISTS " + HISTORY_TABLE + " ("
                    + "version INT NOT NULL PRIMARY KEY, description VARCHAR(200) NOT NULL, applied_at DATETIME NOT NULL)"
                    + " ENGINE=InnoDB DEFAULT CHARSET=utf8mb4";
            case H2 -> "CREATE TABLE IF NOT EXISTS " + HISTORY_TABLE + " ("
                    + "version INT PRIMARY KEY, description VARCHAR(200) NOT NULL, applied_at TIMESTAMP NOT NULL)";
        };
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate(ddl);
        }
    }

    private static Set<Integer> appliedVersions(Connection connection) throws SQLException {
        Set<Integer> applied = new LinkedHashSet<>();
        try (Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery("SELECT version FROM " + HISTORY_TABLE + " ORDER BY version")) {
            while (rows.next()) {
                applied.add(rows.getInt(1));
            }
        }
        return applied;
    }

    private static boolean record(Connection connection, Dialect dialect, Migration migration) throws SQLException {
        String onConflict = dialect == Dialect.SQLITE ? " ON CONFLICT(version) DO NOTHING" : "";
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO " + HISTORY_TABLE + " (version, description, applied_at) VALUES (?, ?, ?)" + onConflict)) {
            statement.setInt(1, migration.version());
            statement.setString(2, migration.description());
            statement.setObject(3, LocalDateTime.now());
            int affected = statement.executeUpdate();
            if (affected == 1) return true;
            if (dialect == Dialect.SQLITE && affected == 0) return false;
            throw new SQLException("登记迁移版本 " + migration.version() + " 时影响行数异常：" + affected);
        }
    }

    // ------------------------------------------------------------------
    // 元数据查询（三种方言各写一句，全部参数化或只接受已校验的标识符）
    // ------------------------------------------------------------------

    static Dialect dialectOf(Connection connection) throws SQLException {
        DatabaseMetaData metaData = connection.getMetaData();
        String product = metaData.getDatabaseProductName();
        String name = product == null ? "" : product.toLowerCase(Locale.ROOT);
        if (name.contains("sqlite")) return Dialect.SQLITE;
        if (name.contains("mysql") || name.contains("mariadb")) return Dialect.MYSQL;
        if (name.equals("h2") || name.startsWith("h2 ")) return Dialect.H2;
        throw new IllegalStateException("不支持的数据库产品，无法执行 schema 迁移：" + product);
    }

    /** 表是否存在（三种方言各一句）。加列/建索引前先查它，缺表时跳过而不是让启动失败。 */
    static boolean tableExists(Connection connection, Dialect dialect, String table) throws SQLException {
        requireIdentifier(table, "表名");
        return switch (dialect) {
            case SQLITE -> count(connection,
                    "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND LOWER(name) = ?", table) > 0;
            case MYSQL -> count(connection,
                    "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA = DATABASE()"
                            + " AND LOWER(TABLE_NAME) = ?", table) > 0;
            case H2 -> count(connection,
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES"
                            + " WHERE TABLE_SCHEMA = CURRENT_SCHEMA() AND UPPER(TABLE_NAME) = ?", table.toUpperCase(Locale.ROOT)) > 0;
        };
    }

    static boolean columnExists(Connection connection, Dialect dialect, String table, String column) throws SQLException {
        requireIdentifier(table, "表名");
        requireIdentifier(column, "列名");
        switch (dialect) {
            case SQLITE -> {
                try (Statement statement = connection.createStatement();
                     ResultSet rows = statement.executeQuery("PRAGMA table_info(" + table + ")")) {
                    while (rows.next()) {
                        if (column.equalsIgnoreCase(rows.getString("name"))) return true;
                    }
                }
                return false;
            }
            case MYSQL -> {
                // 只看当前库：同一实例上的别的库可能有同名表。
                return count(connection, "SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE()"
                        + " AND LOWER(TABLE_NAME) = ? AND LOWER(COLUMN_NAME) = ?", table, column) > 0;
            }
            case H2 -> {
                // H2 默认把不带引号的标识符折叠成大写；按大写比较，建表时是否加引号都能对上。
                return count(connection, "SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS"
                                + " WHERE TABLE_SCHEMA = CURRENT_SCHEMA() AND UPPER(TABLE_NAME) = ? AND UPPER(COLUMN_NAME) = ?",
                        table.toUpperCase(Locale.ROOT), column.toUpperCase(Locale.ROOT)) > 0;
            }
        }
        return false;
    }

    static boolean indexExists(Connection connection, Dialect dialect, String indexName, String table) throws SQLException {
        requireIdentifier(indexName, "索引名");
        requireIdentifier(table, "表名");
        switch (dialect) {
            case SQLITE -> {
                return count(connection, "SELECT COUNT(*) FROM sqlite_master WHERE type = 'index'"
                                + " AND LOWER(tbl_name) = ? AND LOWER(name) = ?", table, indexName) > 0;
            }
            case MYSQL -> {
                return count(connection, "SELECT COUNT(*) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA = DATABASE()"
                        + " AND LOWER(TABLE_NAME) = ? AND LOWER(INDEX_NAME) = ?", table, indexName) > 0;
            }
            case H2 -> {
                return count(connection, "SELECT COUNT(*) FROM INFORMATION_SCHEMA.INDEXES"
                                + " WHERE TABLE_SCHEMA = CURRENT_SCHEMA() AND UPPER(TABLE_NAME) = ? AND UPPER(INDEX_NAME) = ?",
                        table.toUpperCase(Locale.ROOT), indexName.toUpperCase(Locale.ROOT)) > 0;
            }
        }
        return false;
    }

    private static long count(Connection connection, String sql, String... parameters) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < parameters.length; i++) {
                statement.setString(i + 1, parameters[i]);
            }
            try (ResultSet rows = statement.executeQuery()) {
                return rows.next() ? rows.getLong(1) : 0;
            }
        }
    }

    private static void requireIdentifier(String value, String what) {
        if (value == null || !IDENTIFIER.matcher(value).matches()) {
            throw new IllegalArgumentException(what + "只能使用小写字母、数字与下划线，且以字母开头：" + value);
        }
    }

    private static void requireType(String... types) {
        for (String type : types) {
            if (type == null || !TYPE.matcher(type).matches() || type.isBlank()) {
                throw new IllegalArgumentException("列类型只能包含字母、数字、括号、逗号与空格：" + type);
            }
        }
    }
}
