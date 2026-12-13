# 2026-12-12 验证记录：数据库迁移器 + 内容运营（置顶/定时/回收站/修订）+ 留言回复与反垃圾

本文件记录这一批改动的**可复现验证证据**，以及仍未验证的部分。结论先行：

- 后端全量 **1598 测试 / 0 失败**（基线 1493）。
- 前端六道门禁全绿：`lint:check` 0 警告、`format:check`、`type-check`、`test:run` **64 文件 / 673 测试**、`test:deployment` 29/29、`build`。
- **真实老库升级实测通过**：基线版本跑出来的 SQLite 库上启动本批 JAR，迁移器自动补列；二次启动无待执行迁移；修好脚本顺序后在同一「半升级」库上重启，缺失的新表被补建。
- **单 JAR 端到端 21 项全通过**（真实 HTTP + 管理员登录 + 老库 + 最新前端）。
- 未验证（与基线一致）：真实 MySQL 8（本机无实例，由 CI `mysql` job 覆盖）、真实 Vercel 部署、搜索引擎收录。

## 1. 环境与命令

```
JDK 21；Maven（本机 3.10 或仓库 mvnw）
后端全量：cd backend && mvn -B -ntp test -Dskip.npm=true -Dskip.installnodenpm=true
前端：cd frontend && npm run lint:check && npm run format:check && npm run type-check \
      && npm run test:run && npm run test:deployment && npm run build
单 JAR：cd backend && mvn -B -ntp clean package -DskipTests -Dskip.npm=true -Dskip.installnodenpm=true
```

打包时 `-Dskip.npm` 复用 `frontend/dist`：单 JAR 里的前端产物必须是先跑过 `npm run build` 的那一份
（本次核对过 jar 内 `BOOT-INF/classes/static/assets/PostEdit-*.js` 含新增的「定时发布 / 历史版本」文案）。

## 2. 老库升级实测（SQLite）

**夹具**：`%TEMP%\selfblog-run\campus_blog.db`（基线 JAR 生成的真实 SQLite 文件：`blog_post` 无
`pinned_at`/`scheduled_at`，`guest_comment` 无 `parent_id`/`is_author`，无 `post_trash_meta`/`post_revision`）。
升级前把 `campus_blog.db` + `-wal` + `-shm` 备份到 `%TEMP%\selfblog-old-db-backup\`。

| 步骤 | 观测 | 结果 |
| --- | --- | --- |
| 启动本批 JAR | `[SchemaMigrator] 版本 1 已应用：文章置顶…` / 版本 2 / 版本 3 / `SQLITE 本次应用了 3 个迁移：[1, 2, 3]` | 通过 |
| 老数据可读 | `/api/site/public` 200（站点设置来自老库）；`/` 服务端阅读页 200 且含 `seo-reading`；`/feed.xml` 200；`/api/post/archives` 200 | 通过 |
| 二次启动 | `[SchemaMigrator] SQLITE 上没有待执行的迁移（已登记 3 个版本）` | 通过 |
| **发现缺陷** | 首次启动脚本在 `CREATE INDEX … guest_comment (parent_id)` 处失败（老库还没有该列），`ResourceDatabasePopulator` 遇错即停 → 脚本末尾的 `post_revision`/`post_trash_meta` 未创建 → `GET /api/post/{id}/revisions` **500**（`no such table: post_revision`） | **已修复** |
| 修复后重启同一「半升级」库 | 脚本完整执行，新表被补建；`E2E` 全通过 | 通过 |

修复内容：`schema-sqlite.sql` 不再给「迁移器负责补的列」建索引（该索引由迁移 V3 创建），并新增守护测试
`SchemaFilesParityTest.indexesOnlyReferenceColumnsDeclaredInTheSameFile`（任何 `CREATE INDEX` 引用的列必须
在本文件的 `CREATE TABLE` 里声明过）。这正是「H2 测试库每次全新建，看不见老库问题」的典型盲区。

## 3. 单 JAR 端到端（真实 HTTP，21/21）

脚本：`%TEMP%\selfblog-run\e2e-verify.py`（本地临时文件，不入库；凭据只从 `.env` 读取，不打印）。

覆盖：管理员登录 → 创建文章并置顶（公开「最新」列表第一条即该文且带 `pinnedAt`）→ 创建定时文章
（`status=3` 且带 `scheduledAt`）→ `publish-now`（转为 1）→ 连续两次更新（修订历史 2 条、列表不带正文）
→ 恢复到旧修订（正文回到第二版）→ 删除（进回收站、显示删除前阅读量）→ 恢复（公开可读）→ 访客留言
→ 站长回复 → 公开列表回复挂在父留言下且 `isAuthor=1` → 「打开即提交」（400）→ 蜜罐被填（400）。

## 4. 其它已实测项

- **客户端 IP 伪造**：基线 JAR 在局域网用伪造 `X-Forwarded-For` 写入审计日志成功（复现）；
  修复后经真实 `ForwardedHeaderFilter` 的回归测试断言伪造头被忽略、可信代理链从右向左解析。
- **MySQL 排序**：`ORDER BY "date"` 在未开 `ANSI_QUOTES` 的 MySQL 上是字符串常量（按常量排序）；
  改为 `ORDER BY DATE(create_time)` 并由 `MapperSqlPortabilityGuardTest` 守护。
- **H2 隐式提交**：把「修订表缺表」用 `ALTER TABLE … RENAME` 模拟的集成测试会因 H2 的 DDL 隐式提交
  把测试数据留在共享库里，污染后续 SEO 用例（实测 `batch_OnlyMissing_SkipsPostsThatAlreadyHaveSeo` 失败）。
  改为 mock 单元测试验证「修订写入失败不影响保存」，不再对共享库做 DDL。

## 5. 仍未验证 / 已知边界

- **真实 MySQL 8**：本机无 MySQL/Docker。迁移器的 MySQL 分支（`information_schema` 查询、
  `CREATE TABLE IF NOT EXISTS schema_migration`、DDL 隐式提交语义）只在 CI `mysql` job 的真库上跑；
  本地只有 SQLite/H2 两条路径有实测。新增表的升级仍需人工执行 `backend/migration-selfblog.sql`（既有流程）。
- **定时发布调度器**：测试里通过 `app.scheduled-publish.enabled=false` 关闭，到点发布由测试直接调用；
  「真的等 30 秒后自动上线」只在代码路径上成立，未做长时间挂机观测。
- 真实 Vercel 部署、搜索引擎收录（与基线一致，未在本批触碰）。

## 6. 第二批（同日）：随机一文 / JSON Feed / 相册封面与排序 / 访客来源 / 阅读快捷键

- 后端全量 **1606 测试 / 0 失败**（较第一批 +8）；前端六门禁全绿 **65 文件 / 680 测试**（较第一批 +7）。
- **增量迁移实测**：在第一批已升到 V3 的同一个 SQLite 库上启动第二批 JAR，日志只出现
  `版本 4 已应用：访客来源：visitor_event 增加 referrer_host` 与 `本次应用了 1 个迁移：[4]`——
  已登记版本没有重放，新版本正常补列 + 建索引。
- **单 JAR 端到端 32/32**：在第一轮 21 项之上追加——随机一文（`/api/post/random`）、
  JSON Feed（版本号 `https://jsonfeed.org/version/1.1` + 条目 `content_html`）、
  访客看板下发 `topSources`、建相册 → 上传两张真实 PNG → 设封面 → 重排 → 公开相册
  顺序与封面 URL 生效（测试相册结束后删除）。
- 相册封面/排序的整份顺序必须恰好覆盖全部照片（漏项/多项都 400），由
  `PhotoAlbumServiceImplFileLifecycleTest` 覆盖；访客来源的「站内跳转记 null、
  40 天前的来源不计入」由 `VisitorDashboardSummaryTest` 覆盖。
- IndexNow（C8 的「可选」部分）未做：需要外部服务与托管 key 文件，本批只交付 JSON Feed。
