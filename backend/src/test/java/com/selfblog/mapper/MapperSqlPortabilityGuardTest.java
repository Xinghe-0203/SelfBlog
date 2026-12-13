package com.selfblog.mapper;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 守护：Mapper SQL 的三库可移植性。
 *
 * <p>本仓库同一套 SQL 要在 MySQL（可选）、SQLite（默认）与 H2（测试）上运行，而 H2 会把
 * 只在真实 MySQL 上才出现的错误藏起来（CI 的 mysql job 是唯一的判据，本地跑不了）。
 * {@code docs/agents/backend.md} 里的两条规则此前只靠人记，并且都已被违反过：</p>
 * <ol>
 *   <li>{@code ORDER BY} 不能用双引号别名 —— MySQL 默认（未开 ANSI_QUOTES）把它当成字符串常量，
 *       等于不排序。{@code countPostsGroupByDate} 与 {@code countUsersGroupByDate} 都中过招；</li>
 *   <li>不要把数据库专有 SQL 写进「共享语句」—— 没有其它方言版本的语句必须在三库上都能执行。</li>
 * </ol>
 *
 * <p>这里把规则变成可执行检查：按语句归类（共享 / mysql / sqlite / H2 兜底），
 * 各自只允许出现所属方言的写法。新增 SQL 违规时测试直接失败并指出语句与写法。</p>
 */
@DisplayName("Mapper SQL 三库可移植性守护")
class MapperSqlPortabilityGuardTest {

    /** 一条规则：违规说明 + 在「不该出现的语句」里匹配的正则。 */
    private record Rule(String name, Pattern pattern) {
        boolean hits(String sql) {
            return pattern.matcher(sql).find();
        }
    }

    private static Rule rule(String name, String regex) {
        return new Rule(name, Pattern.compile(regex, Pattern.CASE_INSENSITIVE));
    }

    /**
     * ORDER BY 子句：到下一个子句关键字或语句末尾为止。
     * 不在右括号处截断——{@code ORDER BY COUNT(*) DESC, "views"} 里的违规出现在括号之后。
     */
    private static final Pattern ORDER_BY_CLAUSE = Pattern.compile(
            "(?is)\\border\\s+by\\s+(.*?)(?=\\blimit\\b|\\boffset\\b|\\bfor\\s+update\\b|\\bunion\\b|$)");
    private static final String ORDER_BY_MESSAGE =
            "ORDER BY 子句里出现了引号（MySQL 默认把双引号内容当成字符串常量，等于不排序）；请重复列或聚合表达式";

    private static final List<Rule> SQLITE_ONLY = List.of(
            rule("SQLite 专有 datetime('now' …)", "\\bdatetime\\s*\\(\\s*'"),
            rule("SQLite 专有 json_each(…)", "\\bjson_each\\s*\\("),
            rule("SQLite 专有 strftime(…)", "\\bstrftime\\s*\\(")
    );
    private static final List<Rule> MYSQL_ONLY = List.of(
            rule("MySQL 专有 DATE_FORMAT(…)", "\\bdate_format\\s*\\("),
            rule("MySQL 专有 TIMESTAMPADD(…)", "\\btimestampadd\\s*\\("),
            rule("MySQL 专有 JSON_CONTAINS(…)", "\\bjson_contains\\s*\\("),
            rule("MySQL 专有 ON DUPLICATE KEY UPDATE", "\\bon\\s+duplicate\\s+key\\b"),
            rule("MySQL 的 NOW()", "\\bnow\\s*\\(\\s*\\)")
    );
    private static final List<Rule> H2_ONLY = List.of(
            rule("H2 专有 DATEADD(…)", "\\bdateadd\\s*\\("),
            rule("H2 专有 MERGE INTO … KEY", "\\bmerge\\s+into\\b")
    );

    /**
     * 文档中登记为「已知遗留、暂不补 H2 兜底」的语句：只有 mysql / sqlite 两个版本。
     * 新语句不得加入此清单；清单里的条目被修复后应立即移除。
     */
    private static final Set<String> LEGACY_WITHOUT_FALLBACK = Set.of(
            "CirclePostMapper.countByTopicId",
            "CirclePostMapper.countByTopicIdsRaw",
            "TopicMapper.recalculateAllTrendingScore",
            "TopicMapper.recalculateAllPostCount"
    );

    /** 一条已解析的语句：来源 + id + 方言（null = 共享或 H2 兜底）+ 去掉注释后的 SQL。 */
    private record Statement(String qualifiedId, String dialect, String sql) { }

    private static final Pattern XML_STATEMENT = Pattern.compile(
            "<(select|insert|update|delete)\\b([^>]*)>(.*?)</\\1>", Pattern.DOTALL);
    private static final Pattern XML_COMMENT = Pattern.compile("(?s)<!--.*?-->");
    private static final Pattern ATTRIBUTE = Pattern.compile("\\b(id|databaseId)=\"([^\"]*)\"");
    private static final Pattern STRING_LITERAL = Pattern.compile("\"(?:[^\"\\\\]|\\\\.)*\"");
    private static final Pattern JAVA_COMMENT_BLOCK = Pattern.compile("(?s)/\\*.*?\\*/");
    private static final Pattern JAVA_COMMENT_LINE = Pattern.compile("(?m)(^|\\s)//.*$");

    @Test
    @DisplayName("XML 与注解 SQL 里没有任何语句用引号别名排序")
    void noStatementOrdersByQuotedAlias() throws IOException {
        List<String> violations = new ArrayList<>();
        for (Statement statement : xmlStatements()) {
            if (ordersByQuotedAlias(statement.sql())) {
                violations.add(statement.qualifiedId() + "（" + dialectLabel(statement) + "）" + ORDER_BY_MESSAGE);
            }
        }
        annotationLiterals().forEach((where, sql) -> {
            if (ordersByQuotedAlias(sql)) violations.add(where + ORDER_BY_MESSAGE);
        });
        assertTrue(violations.isEmpty(), "发现不可移植的排序写法：" + violations);
    }

    @Test
    @DisplayName("每条语句只使用所属方言的写法")
    void statementsOnlyUseTheirOwnDialect() throws IOException {
        Map<String, List<Statement>> byId = new LinkedHashMap<>();
        for (Statement statement : xmlStatements()) {
            byId.computeIfAbsent(statement.qualifiedId(), key -> new ArrayList<>()).add(statement);
        }

        List<String> violations = new ArrayList<>();
        byId.forEach((id, variants) -> {
            boolean hasDialectVariants = variants.stream().anyMatch(s -> s.dialect() != null);
            for (Statement statement : variants) {
                String label = id + "（" + dialectLabel(statement) + "）：";
                if ("mysql".equals(statement.dialect())) {
                    check(statement.sql(), concat(SQLITE_ONLY, H2_ONLY), label, violations);
                } else if ("sqlite".equals(statement.dialect())) {
                    check(statement.sql(), concat(MYSQL_ONLY, H2_ONLY), label, violations);
                } else if (!hasDialectVariants) {
                    // 共享语句：三种数据库都会执行它，任何方言专有写法都不允许。
                    check(statement.sql(), concat(SQLITE_ONLY, MYSQL_ONLY, H2_ONLY), label, violations);
                }
                // 带方言变体的 H2 兜底语句只在 H2 上执行，H2 专有写法是预期行为。
            }
        });
        annotationLiterals().forEach((where, sql) ->
                check(sql, concat(SQLITE_ONLY, MYSQL_ONLY, H2_ONLY), where + "：", violations));

        assertTrue(violations.isEmpty(), "发现不属于该语句方言的写法：" + violations);
    }

    @Test
    @DisplayName("带方言变体的语句必须同时提供 H2 兜底（否则测试覆盖不到）")
    void dialectVariantsHaveAnH2Fallback() throws IOException {
        Map<String, Set<String>> dialectsById = new HashMap<>();
        xmlStatements().forEach(s -> dialectsById
                .computeIfAbsent(s.qualifiedId(), key -> new HashSet<>())
                .add(s.dialect() == null ? "fallback" : s.dialect()));

        List<String> missing = dialectsById.entrySet().stream()
                .filter(entry -> !entry.getValue().contains("fallback"))
                .map(Map.Entry::getKey)
                .filter(id -> !LEGACY_WITHOUT_FALLBACK.contains(id))
                .sorted()
                .toList();

        assertTrue(missing.isEmpty(), "这些语句只有方言版本、没有 H2 兜底，测试无法覆盖：" + missing);
        // 清单里的遗留条目若已被补上兜底，就把它从清单移除，避免清单长期失真。
        List<String> stale = LEGACY_WITHOUT_FALLBACK.stream()
                .filter(id -> dialectsById.containsKey(id) && dialectsById.get(id).contains("fallback"))
                .toList();
        assertTrue(stale.isEmpty(), "这些语句已有 H2 兜底，请从 LEGACY_WITHOUT_FALLBACK 移除：" + stale);
    }

    @Test
    @DisplayName("守护规则自身有效：能识别典型违规与合规写法")
    void rulesRecogniseViolationsAndValidSql() {
        assertTrue(ordersByQuotedAlias("GROUP BY DATE(create_time) ORDER BY \"date\""));
        assertTrue(ordersByQuotedAlias("ORDER BY COUNT(*) DESC, \"views\" ASC"));
        assertTrue(ordersByQuotedAlias("order by `t`.`date` desc".replace("`", "\"")));
        assertTrue(ordersByQuotedAlias("ORDER BY t.id, \\\"views\\\" DESC"));
        assertFalse(ordersByQuotedAlias("GROUP BY DATE(create_time) ORDER BY DATE(create_time)"));
        assertFalse(ordersByQuotedAlias("ORDER BY COUNT(*) DESC LIMIT 8"));
        assertFalse(ordersByQuotedAlias("ORDER BY postCount DESC, t.name ASC"));
        assertFalse(ordersByQuotedAlias("SELECT \"date\" FROM t ORDER BY id"));

        assertTrue(SQLITE_ONLY.get(1).hits("SELECT * FROM json_each(topic_ids)"));
        assertTrue(SQLITE_ONLY.get(0).hits("datetime('now', 'localtime')"));
        assertTrue(MYSQL_ONLY.get(3).hits("INSERT INTO t VALUES(1) ON DUPLICATE KEY UPDATE a = 1"));
        assertTrue(MYSQL_ONLY.get(4).hits("WHERE lock_until <= NOW()"));
        assertTrue(H2_ONLY.get(0).hits("DATEADD('MINUTE', 5, CURRENT_TIMESTAMP)"));
        assertFalse(H2_ONLY.get(0).hits("TIMESTAMPADD(MINUTE, 5, NOW())"));
    }

    // ------------------------------------------------------------------

    /** ORDER BY 子句里出现引号（双引号别名，或 Java 字符串里转义的 \"）即违规。 */
    private static boolean ordersByQuotedAlias(String sql) {
        Matcher matcher = ORDER_BY_CLAUSE.matcher(sql);
        while (matcher.find()) {
            String clause = matcher.group(1);
            if (clause.indexOf('"') >= 0 || clause.indexOf('\\') >= 0) return true;
        }
        return false;
    }

    @SafeVarargs
    private static List<Rule> concat(List<Rule>... groups) {
        List<Rule> all = new ArrayList<>();
        for (List<Rule> group : groups) {
            all.addAll(group);
        }
        return all;
    }

    private static void check(String sql, List<Rule> rules, String label, List<String> violations) {
        for (Rule rule : rules) {
            if (rule.hits(sql)) violations.add(label + rule.name());
        }
    }

    private static String dialectLabel(Statement statement) {
        return statement.dialect() != null ? statement.dialect() : "共享/H2 兜底";
    }

    /** 解析全部 mapper XML 里的语句（去掉 XML 注释）。 */
    private static List<Statement> xmlStatements() throws IOException {
        Path root = Path.of("src", "main", "resources", "mapper");
        assertFalse(Files.notExists(root), "找不到 mapper XML 目录，测试工作目录应为 backend/");
        List<Statement> statements = new ArrayList<>();
        try (Stream<Path> files = Files.list(root)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".xml")).sorted().toList()) {
                Matcher matcher = XML_STATEMENT.matcher(Files.readString(file));
                while (matcher.find()) {
                    String id = null;
                    String databaseId = null;
                    Matcher attributes = ATTRIBUTE.matcher(matcher.group(2));
                    while (attributes.find()) {
                        if ("id".equals(attributes.group(1))) id = attributes.group(2);
                        else databaseId = attributes.group(2);
                    }
                    String sql = XML_COMMENT.matcher(matcher.group(3)).replaceAll(" ");
                    String namespace = file.getFileName().toString().replaceFirst("\\.xml$", "");
                    statements.add(new Statement(namespace + "." + id, databaseId, sql));
                }
            }
        }
        assertFalse(statements.isEmpty(), "没有从 mapper XML 里解析出任何语句，解析器可能已失效");
        return statements;
    }

    /** mapper 接口里注解 SQL 的全部字符串字面量（注释已去除）：位置 → 字面量。 */
    private static Map<String, String> annotationLiterals() throws IOException {
        Path root = Path.of("src", "main", "java", "com", "selfblog", "mapper");
        assertFalse(Files.notExists(root), "找不到 mapper 接口目录，测试工作目录应为 backend/");
        Map<String, String> literals = new LinkedHashMap<>();
        try (Stream<Path> files = Files.list(root)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".java")).sorted().toList()) {
                String source = JAVA_COMMENT_LINE.matcher(
                        JAVA_COMMENT_BLOCK.matcher(read(file)).replaceAll(" ")).replaceAll("$1");
                Matcher matcher = STRING_LITERAL.matcher(source);
                int ordinal = 0;
                while (matcher.find()) {
                    // 去掉字面量自己的首尾引号：它们是 Java 语法，不是 SQL 里的引号。
                    String literal = matcher.group();
                    literals.put(file.getFileName() + " 字面量#" + (++ordinal),
                            literal.substring(1, literal.length() - 1));
                }
            }
        }
        assertFalse(literals.isEmpty(), "没有从 mapper 接口里解析出任何字符串字面量，解析器可能已失效");
        return literals;
    }

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
