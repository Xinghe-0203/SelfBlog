package com.selfblog.config.db;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 「四份 schema 必须同步」的守护测试。
 *
 * <p>本仓库的库结构散落在四处，各有各的用途，改一处忘另一处是这里最贵的一类事故
 * （新列在老库上不存在 → 全站 SQL 报错；新表只在 SQLite 有 → MySQL 用户的功能 500）：</p>
 * <ol>
 *   <li>{@code schema-fresh-install.sql}——MySQL 全新安装（DROP + CREATE）；</li>
 *   <li>{@code migration-selfblog.sql}——MySQL 老库追加（只放新表，列由启动时的迁移器补）；</li>
 *   <li>{@code src/main/resources/schema-sqlite.sql}——SQLite 每次启动执行；</li>
 *   <li>{@code src/test/resources/schema.sql}——H2 测试库。</li>
 * </ol>
 *
 * <p>覆盖两件事：① 迁移器登记过的每一列，在三份「建表」文件里都必须存在；
 * ② 本功能新增的表在四份文件里都存在，且列集合完全一致（类型按方言各自表述，只比列名）。</p>
 */
@DisplayName("四份 schema 文件必须同步")
class SchemaFilesParityTest {

    private static final List<String> FILES = List.of(
            "schema-fresh-install.sql",
            "migration-selfblog.sql",
            "src/main/resources/schema-sqlite.sql",
            "src/test/resources/schema.sql");

    /** 真正「建表」的三份（migration-selfblog.sql 只追加新表，不重建既有表）。 */
    private static final List<String> INSTALL_FILES = List.of(
            "schema-fresh-install.sql",
            "src/main/resources/schema-sqlite.sql",
            "src/test/resources/schema.sql");

    /** 本功能新增的表：四份都必须有。 */
    private static final List<String> NEW_TABLES = List.of("post_trash_meta", "post_revision");

    @Test
    @DisplayName("迁移器补的每一列，在三份建表文件里都已经存在")
    void everyMigratedColumnExistsInInstallSchemas() {
        List<SchemaMigrator.Migration> migrations = SchemaMigrations.ALL;
        assertFalse(migrations.isEmpty(), "迁移清单为空时这条守护没有意义");

        int checked = 0;
        for (SchemaMigrator.Migration migration : migrations) {
            for (SchemaMigrator.Step step : migration.steps()) {
                for (SchemaMigrator.Dialect dialect : SchemaMigrator.Dialect.values()) {
                    String sql = step.describe(dialect);
                    String[] parts = addColumnParts(sql);
                    if (parts == null) {
                        continue; // 不是加列步骤（例如建索引），由下面的索引检查覆盖
                    }
                    checked++;
                    String table = parts[0];
                    String column = parts[1];
                    for (String file : INSTALL_FILES) {
                        assertTrue(tableColumns(file, table).contains(column),
                                "迁移版本 " + migration.version() + " 给 " + table + " 补列 " + column
                                        + "，但 " + file + " 的建表语句里没有它——全新安装会缺列");
                    }
                }
            }
        }
        assertTrue(checked > 0, "至少要检查到一个加列步骤");
    }

    @Test
    @DisplayName("建表脚本里的 CREATE INDEX 只能引用本文件声明过的列（否则老库上脚本会整体中止）")
    void indexesOnlyReferenceColumnsDeclaredInTheSameFile() {
        // 这是 2026-12-12 老库升级实测发现的真实缺陷：SQLite 启动脚本先于迁移器执行，
        // 在老库上给「迁移器才补的列」建索引会失败，ResourceDatabasePopulator 遇错即停，
        // 脚本末尾的新表就建不出来（表现为升级后新功能 500）。
        // H2 测试库是每次全新建的，所以这条问题在常规测试里完全看不见。
        for (String file : List.of("src/main/resources/schema-sqlite.sql", "src/test/resources/schema.sql")) {
            java.util.regex.Matcher matcher = java.util.regex.Pattern.compile(
                    "(?i)CREATE\\s+INDEX\\s+(?:IF\\s+NOT\\s+EXISTS\\s+)?([a-z0-9_]+)\\s+ON\\s+([a-z0-9_]+)\\s*\\(([^)]*)\\)")
                    .matcher(readFile(file));
            int checked = 0;
            while (matcher.find()) {
                String table = matcher.group(2).toLowerCase(Locale.ROOT);
                Set<String> declared = tableColumns(file, table);
                assertFalse(declared.isEmpty(), file + " 的索引 " + matcher.group(1) + " 指向未声明的表 " + table);
                for (String column : matcher.group(3).split(",")) {
                    // 每个索引项可能是「列名」「列名 DESC」或「列名(长度)」：取第一个标识符
                    String name = column.strip().split("\\s|\\(")[0].toLowerCase(Locale.ROOT);
                    if (name.isEmpty()) {
                        continue;
                    }
                    checked++;
                    assertTrue(declared.contains(name),
                            file + " 的索引 " + matcher.group(1) + " 引用了列 " + name + "，但同文件的 "
                                    + table + " 建表语句没有声明它——老库上这一条会让整个脚本中止");
                }
            }
            assertTrue(checked > 0, file + " 至少要解析到一个 CREATE INDEX");
        }
    }

    @Test
    @DisplayName("新表在四份文件里都存在，且列集合一致")
    void newTablesAreIdenticalAcrossAllSchemaFiles() {
        for (String table : NEW_TABLES) {
            Set<String> expected = null;
            for (String file : FILES) {
                Set<String> columns = tableColumns(file, table);
                assertFalse(columns.isEmpty(), file + " 缺少新表 " + table);
                if (expected == null) {
                    expected = columns;
                } else {
                    assertEquals(expected, columns, file + " 里 " + table + " 的列与 schema-fresh-install.sql 不一致");
                }
            }
        }
    }

    @Test
    @DisplayName("新表确实带 post_id 列（回收站与修订都按它关联文章）")
    void newTablesKeyOnPostId() {
        for (String table : NEW_TABLES) {
            for (String file : FILES) {
                assertTrue(tableColumns(file, table).contains("post_id"),
                        file + " 的 " + table + " 缺少 post_id 列");
            }
        }
    }

    // ------------------------------------------------------------------
    // 解析
    // ------------------------------------------------------------------

    /** 识别 `ALTER TABLE t ADD COLUMN c TYPE` 形状，返回 [表, 列]；其它形状返回 null。 */
    private static String[] addColumnParts(String sql) {
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("(?i)ALTER\\s+TABLE\\s+([a-z0-9_]+)\\s+ADD\\s+COLUMN\\s+([a-z0-9_]+)\\s+.+")
                .matcher(sql.trim());
        if (!matcher.matches()) {
            return null;
        }
        return new String[]{matcher.group(1), matcher.group(2)};
    }

    static String readFile(String relativePath) {
        Path path = Paths.get(relativePath);
        assertTrue(Files.exists(path), "找不到 schema 文件（工作目录应为 backend/）：" + path.toAbsolutePath());
        try {
            return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("读取失败：" + path, e);
        }
    }

    /**
     * 解析某个 schema 文件里 {@code CREATE TABLE <table>} 的列名集合（小写）。
     * 找不到该表时返回空集合。
     *
     * <p>手写一个小扫描器而不是正则：列类型里有括号（{@code VARCHAR(200)}）、
     * MySQL 的 COMMENT 里有中文标点、表内还有 PRIMARY KEY/INDEX/UNIQUE 这类约束行，
     * 必须正确跳过引号内的内容、跳过 {@code --} 注释，并在括号深度回到 0 时结束。</p>
     */
    static Set<String> tableColumns(String relativePath, String table) {
        String sql = readFile(relativePath);
        java.util.regex.Matcher start = java.util.regex.Pattern
                .compile("(?i)CREATE\\s+TABLE\\s+(?:IF\\s+NOT\\s+EXISTS\\s+)?`?" + java.util.regex.Pattern.quote(table) + "`?\\s*\\(")
                .matcher(sql);
        if (!start.find()) {
            return Set.of();
        }
        String body = tableBody(sql, start.end());
        Set<String> columns = new LinkedHashSet<>();
        for (String definition : splitTopLevel(body)) {
            String name = columnName(definition);
            if (name != null) {
                columns.add(name);
            }
        }
        return columns;
    }

    /** 取出从 {@code openingParenEnd} 之后到配对的右括号之间的文本。 */
    private static String tableBody(String sql, int openingParenEnd) {
        int depth = 1;
        boolean inSingleQuote = false;
        boolean inBacktick = false;
        int i = openingParenEnd;
        while (i < sql.length()) {
            char c = sql.charAt(i);
            if (inSingleQuote) {
                if (c == '\'' && i + 1 < sql.length() && sql.charAt(i + 1) == '\'') {
                    i += 2;
                    continue;
                }
                if (c == '\'') {
                    inSingleQuote = false;
                }
            } else if (inBacktick) {
                if (c == '`') {
                    inBacktick = false;
                }
            } else if (c == '\'') {
                inSingleQuote = true;
            } else if (c == '`') {
                inBacktick = true;
            } else if (c == '-' && i + 1 < sql.length() && sql.charAt(i + 1) == '-') {
                int newline = sql.indexOf('\n', i);
                i = newline < 0 ? sql.length() : newline + 1;
                continue;
            } else if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
                if (depth == 0) {
                    return sql.substring(openingParenEnd, i);
                }
            }
            i++;
        }
        throw new IllegalStateException("建表语句的括号没有闭合：" + openingParenEnd);
    }

    /** 按深度 0 的逗号切分列定义。 */
    private static List<String> splitTopLevel(String body) {
        List<String> parts = new java.util.ArrayList<>();
        StringBuilder current = new StringBuilder();
        int depth = 0;
        boolean inSingleQuote = false;
        boolean inBacktick = false;
        for (int i = 0; i < body.length(); i++) {
            char c = body.charAt(i);
            if (inSingleQuote) {
                current.append(c);
                if (c == '\'' && i + 1 < body.length() && body.charAt(i + 1) == '\'') {
                    current.append(body.charAt(++i));
                } else if (c == '\'') {
                    inSingleQuote = false;
                }
                continue;
            }
            if (inBacktick) {
                current.append(c);
                if (c == '`') {
                    inBacktick = false;
                }
                continue;
            }
            switch (c) {
                case '\'' -> {
                    inSingleQuote = true;
                    current.append(c);
                }
                case '`' -> {
                    inBacktick = true;
                    current.append(c);
                }
                case '(' -> {
                    depth++;
                    current.append(c);
                }
                case ')' -> {
                    depth--;
                    current.append(c);
                }
                case ',' -> {
                    if (depth == 0) {
                        parts.add(current.toString());
                        current.setLength(0);
                    } else {
                        current.append(c);
                    }
                }
                default -> current.append(c);
            }
        }
        if (!current.toString().isBlank()) {
            parts.add(current.toString());
        }
        return parts;
    }

    private static final Set<String> CONSTRAINT_KEYWORDS = Set.of(
            "primary", "unique", "index", "key", "constraint", "foreign", "check");

    /** 从一条定义里取出列名；约束行（PRIMARY KEY/UNIQUE/INDEX/...）返回 null。 */
    private static String columnName(String definition) {
        String trimmed = definition.strip();
        if (trimmed.isEmpty()) {
            return null;
        }
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("^`?([A-Za-z_][A-Za-z0-9_]*)`?(?:\\s|$)")
                .matcher(trimmed);
        if (!matcher.find()) {
            return null;
        }
        String name = matcher.group(1).toLowerCase(Locale.ROOT);
        return CONSTRAINT_KEYWORDS.contains(name) ? null : name;
    }
}
