package com.selfblog.support;

import org.apache.ibatis.executor.statement.StatementHandler;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.apache.ibatis.session.SqlSessionFactory;

import java.sql.Connection;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;

/**
 * 测试工具：捕获 MyBatis 实际发给数据库的 SQL 文本。
 *
 * <p>用途是断言「这条查询到底读没读某一列 / 有没有走某张表」这类只在 SQL 层面才看得见的
 * 性能契约（例如后台文章列表不再读取 {@code content} 列）。它是 {@code StatementHandler.prepare}
 * 上的 MyBatis 插件，记录的是 {@link BoundSql#getSql()}——带占位符、不含参数值。</p>
 *
 * <p>用完必须 {@link #uninstall()}（停用）：插件挂在共享的 {@link SqlSessionFactory} 上，
 * 不停用会一直记录后续所有测试的 SQL。</p>
 */
@Intercepts({
        @Signature(type = StatementHandler.class, method = "prepare", args = {Connection.class, Integer.class})
})
public final class SqlCapture implements Interceptor {

    private final List<String> statements = new CopyOnWriteArrayList<>();
    private volatile boolean active = true;

    private SqlCapture() {
    }

    /** 把捕获器装到会话工厂上；从这一刻起记录每条准备执行的语句。 */
    public static SqlCapture install(SqlSessionFactory factory) {
        SqlCapture capture = new SqlCapture();
        factory.getConfiguration().addInterceptor(capture);
        return capture;
    }

    /**
     * 停用并清空：之后不再记录任何语句。
     *
     * <p>MyBatis 的拦截器列表对外是只读的，注册后无法移除；所以这里是「停用」而不是「卸载」——
     * 插件本身仍挂在共享的会话工厂上，但每次调用只多一个布尔判断，直接放行。</p>
     */
    public void uninstall() {
        active = false;
        statements.clear();
    }

    @Override
    public Object intercept(Invocation invocation) throws Throwable {
        if (active && invocation.getTarget() instanceof StatementHandler handler) {
            BoundSql boundSql = handler.getBoundSql();
            statements.add(normalize(boundSql.getSql()));
        }
        return invocation.proceed();
    }

    private static String normalize(String sql) {
        return sql.replaceAll("\\s+", " ").trim();
    }

    /** 清空已记录的语句（同一个测试里分段断言时用）。 */
    public void reset() {
        statements.clear();
    }

    /** 捕获到的全部语句（空白已规整）。 */
    public List<String> statements() {
        return List.copyOf(statements);
    }

    /** 含有某个片段的语句，例如 {@code containing("FROM blog_post")}。 */
    public List<String> containing(String fragment) {
        return statements.stream().filter(sql -> sql.contains(fragment)).toList();
    }

    /** 这些片段都出现的语句（全部区分大小写匹配）。 */
    public List<String> containingAll(String... fragments) {
        Stream<String> stream = statements.stream();
        for (String fragment : fragments) {
            stream = stream.filter(sql -> sql.contains(fragment));
        }
        return stream.toList();
    }
}
