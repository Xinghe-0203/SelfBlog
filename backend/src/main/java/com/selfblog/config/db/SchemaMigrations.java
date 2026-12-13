package com.selfblog.config.db;

import java.util.List;

/**
 * 仓库登记的全部 schema 迁移，<b>按版本号升序</b>排列。
 *
 * <p><b>怎么新增一条</b>（给已有表加列 / 建索引时）：</p>
 * <ol>
 *   <li>在 {@link #ALL} 末尾追加一个 {@link SchemaMigrator.Migration}，版本号取当前最大值 + 1。
 *       已发布的版本号<b>永远不复用、不修改、不删除</b>——线上库的 {@code schema_migration}
 *       表里已经记着它。</li>
 *   <li>同时把这一列 / 索引补进四份 schema 文件（全新安装直接带上）：
 *       {@code schema-fresh-install.sql}（MySQL 全新）、{@code migration-selfblog.sql}（MySQL 老库，
 *       只放新表）、{@code schema-sqlite.sql}、{@code src/test/resources/schema.sql}（H2）。</li>
 *   <li><b>新表</b>不走这里：按既有约定在四份 schema 文件里追加 {@code CREATE TABLE IF NOT EXISTS}
 *       （SQLite 每次启动都会执行该脚本，MySQL 老库由运维执行 {@code migration-selfblog.sql}）。</li>
 * </ol>
 *
 * <p>列类型按方言各给一份：时间列 SQLite 用 {@code TEXT}（项目里 LocalDateTime 一直按文本存）、
 * MySQL 用 {@code DATETIME}、H2 用 {@code TIMESTAMP}。</p>
 */
final class SchemaMigrations {

    static final List<SchemaMigrator.Migration> ALL = List.of(
            new SchemaMigrator.Migration(1, "文章置顶：blog_post 增加 pinned_at", List.of(
                    SchemaMigrator.addColumn("blog_post", "pinned_at", "TEXT", "DATETIME", "TIMESTAMP"))),
            new SchemaMigrator.Migration(2, "定时发布：blog_post 增加 scheduled_at", List.of(
                    SchemaMigrator.addColumn("blog_post", "scheduled_at", "TEXT", "DATETIME", "TIMESTAMP"))),
            new SchemaMigrator.Migration(3, "评论回复：guest_comment 增加 parent_id / is_author", List.of(
                    SchemaMigrator.addColumn("guest_comment", "parent_id", "INTEGER", "BIGINT", "BIGINT"),
                    SchemaMigrator.addColumn("guest_comment", "is_author", "INTEGER", "TINYINT(1)", "INT"),
                    SchemaMigrator.createIndex("idx_guest_comment_parent", "guest_comment", "parent_id"))),
            new SchemaMigrator.Migration(4, "访客来源：visitor_event 增加 referrer_host", List.of(
                    SchemaMigrator.addColumn("visitor_event", "referrer_host", "TEXT", "VARCHAR(255)", "VARCHAR(255)"),
                    SchemaMigrator.createIndex("idx_visitor_event_host_time", "visitor_event", "referrer_host, create_time")))
    );

    private SchemaMigrations() {
    }
}
