# Backend agent notes

Applies to `backend/` (Spring Boot 3.3 + MyBatis Plus + Java 21). `AGENTS.md` is the entrypoint; this file holds the verified commands and backend-specific rules.

## Run and verify

Requires JDK 21. `mvn` is **not on `PATH`** on this machine (`MAVEN_HOME` points at an empty `D:\Javawebexe`, and `JAVA_HOME` points at a JDK 25 the project does not target). The repository has a Maven Wrapper (`backend/mvnw`, `backend/mvnw.cmd`, wrapper 3.3.4, Maven 3.9.12, canonical `repo.maven.apache.org` distribution URL) — use it. All commands run from `backend/`. Verified working invocation:

```powershell
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-21'
.\mvnw.cmd test "-Dskip.npm=true" "-Dskip.installnodenpm=true"
```

- **Quote the `-D…` arguments in PowerShell.** An unquoted `-Dskip.npm=true` can be split by PowerShell's argument parsing and Maven fails with `Unknown lifecycle phase ".npm=true"` (observed).
- **Always pass `-Dskip.npm=true -Dskip.installnodenpm=true` for backend test runs.** `pom.xml` wires `frontend-maven-plugin`, which otherwise runs `npm ci` + `npm run build` in `../frontend` on every build (bound to `initialize`/`generate-resources`). With the skips a single test class finishes in ~8s; without them the whole frontend is rebuilt first.
- **Consequence: a plain `mvn test` mutates frontend build output.** Never run it while frontend files are mid-edit.
- Baseline as of 2026-11-21: full suite = **1486 tests, 0 failures, BUILD SUCCESS** (grew from 589 through the production-log hardening batch, the CI-red-fix batch, the appearance-customization batch, the 2026-10-20/21 repo-wide correctness+security sweep, the 2026-10-22 LLM-assisted-SEO batch, the same day's A–F AI-assistant batch, the same day's appearance-deep-customization + read-path rate-limit batch, the 2026-10-23 page-banner + glass-default batch, the 2026-10-24 markdown-link/rendering batch, the 2026-11-07 AI-inline-writing + read-path-caching batch, the same day's related-posts/archives/translate batch, the same day's breadcrumb/suggest-budget batch, the same day's full-text-feed batch, the 2026-11-19 UI-redo batch, and the 2026-11-21 deep-audit batch). Never leave the suite below that.
- The plugin provisions its own Node **v24.15.0** at `backend/target/frontend/node/` (`node.exe`, `npm.cmd`, `npx.cmd`, npm 11.12.1). This is the Node that satisfies `engine-strict`; see `docs/agents/frontend.md`. It lives under `target/`, so a `mvn clean` (or manual target cleanup) removes it — the next full Maven build re-provisions it.

```sh
./mvnw spring-boot:run
./mvnw test -Dskip.npm=true -Dskip.installnodenpm=true
./mvnw test "-Dtest=AuthControllerTest" -Dskip.npm=true -Dskip.installnodenpm=true
./mvnw clean package -DskipTests
```

- Local startup needs no `.env`. `LocalSecrets` persists `data/.selfblog/jwt.key` and the one-time `setup-code.txt` for the initial password at `/admin`. Keep existing `JWT_SECRET` values on upgrades. Runtime `application.yml` supplies `DB_TYPE=sqlite` and both token lifetimes (1 day / 7 days). SQLite initializes from `src/main/resources/schema-sqlite.sql` and defaults to `campus_blog.db` in the working directory.
- `config/DotenvConfig.java` parses `.env` with Java `Properties`, not shell dotenv: use unquoted values. It searches the working directory, then the user's home directory. File values become JVM properties, outranking OS environment variables; existing JVM `-D` properties win.
- MySQL requires `DB_TYPE=mysql`, all `DB_HOST/DB_PORT/DB_NAME/DB_USERNAME/DB_PASSWORD` values, and startup validation requires a password of at least 8 characters. Use `schema-fresh-install.sql` only for a new empty database; migrate an existing database with `backend/migration-selfblog.sql`. Docker Compose explicitly sets `DB_TYPE=mysql`.
- Tests use H2 via `src/test/resources/application.yml`, optional `application-test.yml`, and test `schema.sql`; test request paths omit `/api`. Keep `DB_TYPE` unset for H2: a runtime database selection activates `DatabaseConfig` and replaces the test datasource, even with the `test` profile. CI runs the same suite against real MySQL 8 with `SPRING_SQL_INIT_MODE=never` (`schema-fresh-install.sql` initializes that database instead).
- Runtime API controllers are prefixed with `/api` by MVC; the SPA is served at `/`, Knife4j is `/doc.html`, and Actuator health is `/actuator/health` (API docs disabled under `prod`). Tests clear the MVC API prefix and use unprefixed request paths.
- **Testing an admin controller with `@WebMvcTest` needs `@MockBean JwtUtils` plus an authenticated user** (both verified empirically). The slice pulls in `SecurityConfig`, whose `jwtAuthenticationFilter` requires `JwtUtils` — without the mock the context fails with `NoSuchBeanDefinitionException`. Method-level `@PreAuthorize` *is* enforced in the slice: role `admin` → 200, any other user → 403, anonymous → 403. The working recipe is `@MockBean JwtUtils` + a per-test `@WithMockUser(roles = "admin")`; do **not** reach for `@AutoConfigureMockMvc(addFilters = false)`, which was measured to return 401 rather than bypassing authorization.
- **MyBatis local session cache inside `@Transactional` tests**: a write made with `JdbcTemplate` does not invalidate MyBatis's local session cache, so a re-read through a mapper can still return the pre-update row. Regression tests for "content changed → cache invalidated" must perform the write through a MyBatis mapper (`updateById`), as the real service path does (`ReadingHtmlControllerTest`).
- **`updateById(entity)` cannot write `NULL`, and it cannot soft-delete.** Two independent consequences of MyBatis-Plus defaults, both silent (they match 1 row and report success):
  - The default update strategy is `NOT_NULL`, so a `null` field is dropped from the `SET` clause entirely. "Clear this column" therefore never happens; the row keeps its old value. When a clear must actually persist, use `mapper.update(null, new LambdaUpdateWrapper<T>().eq(...).set(Col, value))` — `set` assigns each column explicitly, `null` included. `MetaObjectHandler` does **not** fill `updateTime` on `update(null, wrapper)` (there is no entity to fill), so set it by hand.
  - The logic-delete column is filtered out of `SET` and `AND is_deleted = 0` is appended to `WHERE`, so `entity.setIsDeleted(1); updateById(entity)` matches 0 rows and never deletes. Soft-delete through an explicit wrapper `set`, and remember that a later `update().set(...)` on a soft-deleted row also matches 0 rows.
  - This applies to any property named `isDeleted`, even without `@TableLogic`, because `application.yml` sets a global `logic-delete-field: isDeleted`. See `SeoMetadataService.save` (clear path) and `ReportServiceImpl` (soft-delete path) for the two reference shapes.

## Change boundaries

Java source root: `backend/src/main/java/com/selfblog/`.

- Post/circle CRUD services delegate queries and interactions to `PostQueryService`/`PostInteractionService` and `CircleQueryService`/`CircleInteractionService`; modify the owning service rather than duplicating logic in the facade.
- Use `common.result.Result<T>` and `common.exception.BusinessException`; obtain identity through `utils.SecurityUtils` (`getCurrentUserId()` requires login; `getCurrentUserIdOrNull()` allows guests). Public endpoints also need an explicit rule in `config/security/SecurityConfig.java`.
- Site brand assets (logo / favicon / avatar / music) go through `SiteAssetService` + `AdminSiteAssetController` (`POST /api/admin/site-assets`): per-kind extension whitelist, magic-number sniffing and SVG sanitization, stored under `uploads/site-assets/<kind>/` and served from `/uploads/**`. Do not reuse `MediaService` — it re-encodes every image to JPG.
- User articles and circle posts publish directly with `status=1`; do not introduce a pending-review gate despite the existing moderation APIs/status fields.
- Preserve service transaction conventions: writes use `@Transactional(rollbackFor = Exception.class)`, reads use `@Transactional(readOnly = true)`.
- **Never write inside a read transaction, and never open a `REQUIRES_NEW` write inside a read path.** Counter bumps (post views, circle-post views) happen in the controller, *before* the read, through the interaction service, wrapped in `try/catch` so a counter failure cannot fail the page (`BlogPostController.getPostDetail` and `CircleController.getPostDetail` are the two reference shapes). The rejected alternative — `TransactionTemplate` + `PROPAGATION_REQUIRES_NEW` inside a `readOnly` read — self-deadlocks: when the caller already holds an uncommitted row lock on that row, the inner transaction waits out `innodb_lock_wait_timeout` and throws `CannotAcquireLockException` (real MySQL only; **H2 reports green**, so CI's `mysql` job is the sole oracle). It also burns two pool connections per request. `REQUIRES_NEW`/`PROPAGATION_` should stay at zero occurrences repo-wide.
- Database changes must account for MySQL `backend/schema-fresh-install.sql`, MySQL existing DBs `backend/migration-selfblog.sql`, SQLite `src/main/resources/schema-sqlite.sql`, and H2 `src/test/resources/schema.sql`. **Adding a column to an existing table** now goes through the versioned migrator (see "Schema migrations" below) instead of `CREATE TABLE IF NOT EXISTS`; new tables keep the `CREATE TABLE IF NOT EXISTS` convention in all four files (SQLite's startup script creates them automatically, MySQL users run `migration-selfblog.sql`).
- Mapper XML supports `databaseId="mysql"`/`"sqlite"`; H2 has no mapped database ID and uses untagged fallback statements. Do not put MySQL-only SQL in shared statements. Custom SQL must handle soft deletion explicitly (`is_deleted=0`); generated MyBatis Plus queries use `isDeleted`/`@TableLogic`.
- **Rate limits are keyed by path prefix, so read and write must be separate tables.** `RateLimitProperties` holds two tables (`buildLimits()` for writes, `buildReadLimits()` for `GET`/`HEAD`/`OPTIONS`) and `RateLimitInterceptor` resolves them independently: for a safe method it also scans the read table and takes a read prefix that is **at least as long** as the matched write prefix (equal length covers "same prefix, GET uses the read budget, PUT/DELETE keeps the write budget"; longer covers deeper read paths like `/api/guest-comments/post`), while a longer *write* prefix (`/api/post/list`) still wins. Counters are additionally bucketed per read/write (`:read` / `:write`) — without that, a reader who exhausts the 60/min read budget would make the author's `PUT` on the same path 429. When adding an endpoint under an existing prefix, check whether the prefix is shared by reads and writes; `GET /api/post/{id}` was once limited to 10/min (the `PUT` budget) and `GET /api/guest-comments/post/{id}` to 5/min (the create-comment budget), so a normal visitor hit 429 on the 11th article read.

## Schema migrations (2026-12-12)

Verified on a **real old database**: a SQLite file created by the previous build (no `blog_post.pinned_at`, no `guest_comment.parent_id`) starts the new JAR, `SchemaMigrator` applies V1–V3; a second start reports "no pending migrations"; restarting the same file after V4 was added applied **only V4** (`本次应用了 1 个迁移：[4]`), and the full API chain (pin / schedule / publish-now / revisions / trash / guest replies / random post / JSON feed / album cover+order / visitor sources) passes end to end.

- **Adding a column to an existing table** = append a `SchemaMigrator.Migration` to `config/db/SchemaMigrations.ALL` (next version number, never reuse or edit a released version), give one type per dialect (SQLite `TEXT`/`INTEGER`, MySQL `DATETIME`/`TINYINT(1)`, H2 `TIMESTAMP`/`INT`), **and** add the column to the three install schemas (`schema-fresh-install.sql`, `src/main/resources/schema-sqlite.sql`, `src/test/resources/schema.sql`). `migration-selfblog.sql` is only for new tables. `SchemaFilesParityTest` enforces this.
- **New tables** stay on the `CREATE TABLE IF NOT EXISTS` convention in all four schema files. SQLite creates them at startup; an existing MySQL DB needs `backend/migration-selfblog.sql` run once (same as every earlier batch).
- **A startup script must never reference a column the migrator adds.** `schema-sqlite.sql` runs *before* the migrator on every start, and `ResourceDatabasePopulator` aborts the whole script at the first failed statement — an index on a not-yet-added column made every new table at the end of the script silently missing on upgraded DBs (live old-DB test caught it: revision history 500). Indexes on migrated columns belong in the migration (`createIndex` step). `SchemaFilesParityTest.indexesOnlyReferenceColumnsDeclaredInTheSameFile` guards it.
- Migration steps must be **idempotent and guarded**: `addColumn`/`createIndex` check existence first, and **skip when the table does not exist at all** (a MySQL DB with only the legacy core tables must still boot). A failed migration aborts startup with the failing SQL in the exception message for manual execution; a half-applied state is safe to replay (each version commits separately, MySQL DDL commits implicitly).
- Steps are also concurrency-safe: if another instance applied the same DDL between the check and the ALTER, the guard is re-checked and the step counts as done.
- V4 (`visitor_event.referrer_host` + `idx_visitor_event_host_time`) is the reference for "add a column plus an index that lives *only* in the migration": the SQLite startup script adds the column but must not create the index (old DBs lack the column until the migrator runs — see the index rule above).
- The new runtime tables `post_trash_meta` (recycle bin snapshot) and `post_revision` (revision history) are **feature-local, fail-safe on write**: if a MySQL DB predates `migration-selfblog.sql`, deletion/update still succeed and only the recovery/history capability is degraded (logged as an error). Revision snapshot methods therefore carry **no `@Transactional`** — a rollback-only mark from an inner failure would break the author's save.

## Reader HTML, discovery and JSON-LD

- `SpaController` returns server-rendered reading HTML for public history routes; `ReadingPageService` + `ReadingHtmlRenderer` + `ReadingContent` + `SafeMarkdown` build it from published data only. `ReadingPageService` deliberately has **no class-level `@Transactional`**: sharing a transaction with inner "not found" exceptions marks it rollback-only and turns real 404s into 500s (live-audit finding). Use `@Transactional(propagation = NOT_SUPPORTED)` when regression-testing 404 paths.
- Public HTML uses `PostQueryService.getPublishedPostDetail` for article bodies and `getRecentPublishedMetadata` for the recent archive preview. Sitemap pagination uses `getPublishedMetadata`. None may use the author-permissive `getPostDetail`; GET/HEAD must not touch view counters or visitor events. Templates come from the built `static/index.html`; a missing template is 503, not an empty page.
- Successful reader HTML (200) is served with `ETag` + `Cache-Control: public, max-age=0, must-revalidate`; error pages and the SPA shell stay `no-store`. Recompute the ETag from the rendered bytes; don't cache page HTML in process memory.
- `SafeMarkdown` must match the browser's GFM output (`marked` + DOMPurify): tables, strikethrough and task lists are enabled via commonmark extensions; task-list checkboxes are stripped on both sides (Jsoup safelist / DOMPurify `FORBID_TAGS`) while the item text stays. The shared fixture is `docs/fixtures/gfm-sample.md`, asserted by both `SafeMarkdownTest` and the frontend `markdownGfm.test.ts` — update both when changing markdown features.
- `SiteOrigin` owns the canonical origin (`SITE_BASE_URL`, validated http(s) origin). Once configured, `Host`/`X-Forwarded-*` cannot change canonical/feeds/sitemap. The rendered HTML carries `meta[name=selfblog-site-origin]`, which `frontend/src/composables/useSeoMeta.ts` prefers over `window.location.origin`.
- Discovery: `/sitemap.xml` is an index over `sitemap-site.xml`, `sitemap-posts-N.xml`, `sitemap-tags-N.xml`, `sitemap-pages-N.xml` (1000 URLs/shard; empty collections have no shard and their shard request is 404 — index and shard must agree). Feeds keep the 100-item limit. robots is generated from the live `adminPath`. `/search`, `/admin`, drafts and index-disabled pages stay out of the sitemap. Tag shards use `MAX(COALESCE(update_time, create_time))` of published posts as `lastmod`; tags without published posts are listed without `lastmod` (typed DTO `TagLastModified`; H2 uppercases unquoted aliases, so don't read these as `Map`).
- Home reading HTML carries `WebSite` + `SearchAction` JSON-LD in addition to the page-level graph; `ReadingHtmlRenderer` rebuilds only its own `ld+json` block and must leave other inline scripts (including the first-paint theme bootstrap) untouched.
- The canonical origin can also be set in the admin UI (`siteBaseUrl` setting). Priority: admin setting → `SITE_BASE_URL` env → direct request origin; clearing falls back, invalid stored values log + fall back (never 500). Saving evicts the settings cache so it applies to the next request. Do not add request-time writes or a second origin source.

## LLM-assisted SEO (2026-10-22)

- Per-post SEO lives in its **own table `post_seo`** (PK `post_id`, no FK), never as columns on `blog_post`. It was built in 2026-10-22, **before** the repo had a column-migration mechanism (added 2026-12-12, see "Schema migrations"): back then adding a column on `blog_post` would silently never exist on an existing SQLite/MySQL database. Any `post_seo` change still follows the four-file rule (`backend/schema-fresh-install.sql`, `backend/migration-selfblog.sql`, `src/main/resources/schema-sqlite.sql`, `src/test/resources/schema.sql`) in the same edit.
- `SeoFallback` is the **single** source of truth for "which title/description/image actually renders". `ReadingPageService` (public HTML) and `SeoAuditService` (admin preview) both call it; do not re-derive effective values in either place or the admin preview drifts from the real page. `og:image` precedence is `post_seo.og_image_url` → `blog_post.cover_url` → `siteLogoUrl`; it only feeds `og:image`/`twitter:image`/JSON-LD, never the article hero.
- `ReadingPageService` must keep its **no class-level `@Transactional`** rule (line 50) when reading `post_seo`: adding a transaction there re-introduces the 404-becomes-500 rollback bug. `SeoGenerationService` deliberately has **no `@Transactional`** either — a model call can take tens of seconds and must never hold a DB connection; each `post_seo` write is a single-row upsert.
- LLM settings are **eleven** `site_setting` keys: the original six (`llmEnabled`, `llmBaseUrl`, `llmApiKey`, `llmModel`, `llmTimeoutSeconds`, `llmAutoOnPublish`) plus the v2.0.28 five (`llmProvider` `deepseek|custom`, `llmThinking` `enabled|disabled`, `llmReasoningEffort` `low|high|max`, `llmMaxTokens` `0`..`131072` with `0` meaning "omit the field", `llmCommentModeration` `true|false`). The admin settings endpoint stays a flat `Map<String,String>`: a stored key is returned as the literal sentinel `"••••••••"` (8 U+2022), an unconfigured key as `""`. On save, sentinel ⇒ keep, `""` ⇒ clear, anything else ⇒ replace. `getPublicSettings()` must filter the **whole `llm*` group** — and must **copy** the cached map before filtering: `SiteSettingsCacheTest` pins that `getPublicSettings()` hits the mapper exactly once, so an in-place `remove()` would both corrupt the cache and break that contract.
- `SeoLlmConfigProvider.normalizeBaseUrl` strips trailing slashes **and** a trailing `/chat/completions`; the client appends that path exactly once. Keep the normalization in both the save path and the provider (hand-edited/legacy values).
- Outbound HTTP uses JDK `java.net.http.HttpClient` (`OpenAiCompatibleLlmClient`) — the repo has **no** `RestTemplate`/`WebClient`/`RestClient` and no outbound HTTP dependency; do not add one. Responses are read with a bounded body size, and every user-visible message is sanitized: never echo the API key, the endpoint or upstream body text (details go to the log only, truncated).
- Failure semantics: not configured ⇒ `BusinessException(400, …)`; upstream failure ⇒ `code 502` (explicitly mapped in `GlobalExceptionHandler`); `POST /test-connection` is always HTTP 200 with `ok:false` on failure. Auto-generation on publish is fire-and-forget: `SeoAutoGenerationTrigger` is a **separate bean** (so `@Async` isn't self-invoked) and registers on `afterCommit` so the worker never reads an uncommitted post; every layer swallows exceptions so SEO can never fail a post save.
- Tests must not reach the network: LLM tests start a `com.sun.net.httpserver.HttpServer` stub.

## A–F AI assistant batch (2026-10-22, v2.0.28)

- **Provider-aware sampling** (`OpenAiCompatibleLlmClient.applySampling`): with `llmProvider=deepseek` **and** `llmThinking=enabled`, send `thinking:{type:"enabled"}` + `reasoning_effort` and **never send `temperature`** — DeepSeek silently ignores temperature/presence_penalty/frequency_penalty in thinking mode, so sending it only fakes control. Otherwise send `temperature: 0.4`. `max_tokens` only when `llmMaxTokens > 0`. `SeoLlmConfig` keeps its **6-arg constructor** for compatibility; new call sites should use the 10-arg one.
- **`response_format: json_object` needs the literal word `json` in the prompt.** DeepSeek enforces this outside its public docs and answers 400 `Prompt must contain the word 'json' in some form...`. `complete()` runs `withJsonHint(...)` first: if no message contains `json` (case-insensitive) it appends the hint to the **last** message; the 400-retry branch still sends the original messages so the hint is never doubled. Never remove this — without it every JSON-mode call burns one extra round trip and silently loses JSON mode on the retry.
- **Image support must be predicted from `/models`, never from the upstream response.** A real text-only DeepSeek model answers **HTTP 200** with `{"error": "无法读取图片..."}` inside `content`. Rule: `listModels` failure ⇒ fail-**open** (still call `completeVision`; a self-hosted gateway may have no `/models`); `listModels` success with `supportsImage=false` ⇒ fail-**closed** 502 「当前模型不支持图像输入…」 without spending an upstream call.
- `AiCommentModerationTrigger` is a **separate bean** with `@Lazy self`, registered on `afterCommit`, dispatching into `@Async("taskExecutor")`. Self-invoking `@Async` bypasses the proxy and would make a guest comment submission wait for the model. With `llmCommentModeration` off (or LLM unconfigured) nothing is registered at all — behaviour must stay byte-identical to before the feature.
- `AiModelCaller` has **no `@Transactional`**: a model call must never hold a DB connection. Invalid model output ⇒ one repair round trip with the parse error; second failure ⇒ `BusinessException(502, "模型返回的内容不符合要求，请重试或手动填写")`. Upstream errors are **not** retried.
- `AiImageLoader` caps inline images at **4 MiB** and accepts only site-relative `/uploads/...` or absolute http(s) URLs; album photo paths must resolve inside `galleryDir`.
- `album_photo.caption` had **no write path** before v2.0.28 (the column and `AlbumPhotoVO` existed, upload only wrote `file_path`/`mime_type`/`sort_order`). It is written by `PUT /api/admin/albums/{albumId}/photos/{photoId}` (`PhotoCaptionForm`, cap 500 matching `caption VARCHAR(500)`, `null`/blank clears). This must go through `update(null, LambdaUpdateWrapper.set(...))` — `updateById` cannot write NULL under the default `NOT_NULL` strategy.

## Markdown 存储与渲染策略（2026-11-19 复查批次）

- **正文原样保存，安全边界在渲染时。** `HtmlSanitizer.sanitizeMarkdown` 只做两件事：
  去 UTF-8 BOM、统一换行符（CRLF/CR → LF）。**绝不整篇转义** —— 曾经的
  `HtmlUtils.htmlEscape(markdown)` 会把 `>` 变成 `&gt;`（引用块消失）、把代码块里的
  `>` 和 `'` 变成实体（读者在代码块里看到 `&gt;` / `&#39;`），这正是「正文里直接显示
  `&nbsp;` 这类实体」的根因。两侧净化器都已覆盖：服务端 `SafeMarkdown` 的 Jsoup 白名单、
  前端 `utils/markdown.ts` 的 DOMPurify。
- **历史数据还原脚本**：`backend/src/main/resources/fix-markdown-escaping.sql`
  （SQLite / MySQL 通用，只匹配 `&#39;` / `&quot;` / `&gt;` / `&lt;` 这几类 htmlEscape 产物，
  反解顺序与转义顺序相反，可重复执行）。它不会自动跑 —— 升级既有站点时手动执行一次。
- **`SafeMarkdown` 必须与前端 marked 逐字对齐的三点**（改任一处都要同时跑
  `SafeMarkdownTest` 与 `markdownGfm.test.ts`）：
  1. `escapeHtml(false)` —— 否则文本里的 `&nbsp;` 被二次转义成 `&amp;nbsp;`，
     服务端显示字面量而浏览器显示空格；
  2. `softbreak("<br />
")` —— 否则「第一行
第二行」在服务端被折叠成一行
     （前端 `breaks: true` 渲染成两行）；
  3. 安全只靠 Jsoup 白名单：关掉 `escapeHtml` 不等于允许原始 HTML 通过，
     裸 `<script>` 会连内容一起被 Jsoup 清掉（与 DOMPurify 的 `FORBID_CONTENTS` 一致），
     而**代码段/围栏里的同名字面量保留成转义文本**（作者讲安全时就是这么写的）。
- **正文标题统一降一级**（`#`→`h2` … `h6` 封顶，`SafeMarkdown.demoteHeadings`）：
  阅读页的 `h1` 只属于文章标题，否则服务端 HTML 里会有两个一级标题。
  **必须与前端 `utils/markdown.ts::demoteMarkdownHeadings` 同步**：两侧大纲要一致
  （`ReadingHtmlRendererTest` 与 `markdownGfm.test.ts` 各钉一条）。
  降级后正文标题是 `h2..h6`，`seo-reading.css` 必须给出这五档的字阶，
  否则 `##`/`###` 会落到浏览器默认字号。- **背景图按需瘦身**（`SiteAssetServiceImpl.optimizeBackground`）：**只处理 JPEG 背景**，
  超过 700KB 时等比缩到 2560px + 质量 0.82 重编码；PNG/WebP/SVG 与 logo/头像/图标一律原样落盘，
  解码前过 `ImageDimensionUtils.validatePixelCount`，**任何异常都保留原文件**（上传不能因优化失败而失败）。
  这与「站点资产不重新编码」的既有边界并存：那条边界的理由是「不能毁掉透明通道与 SVG」，
  JPEG 背景是唯一既无透明、又按视口铺满、且动辄数 MB 的类别。- **`seo-reading.css` 必须覆盖正文的基础元素**：`blockquote`（左竖线 + 淡底）、
  行内 `code`（浅底强调色）、`pre code`（透明底继承深色块）、`ul/ol`、`hr`、`del`。
  漏掉任何一个，服务端阅读页与浏览器里长得就不一样（禁用 JS 的读者与搜索引擎看到的是另一份）。

## 公开标签索引与结构化数据 (2026-11-19, v2.0.30 第五批)

- **公开标签索引**：`GET /api/tag/with-counts` → `List<TagWithCountVO>`（id / name / postCount）。
  计数来自 `BlogTagMapper.selectTagsWithPostCounts()` 的**一条** `LEFT JOIN + GROUP BY` 聚合查询
  （不是逐标签 N+1）。**只数 status=1 且 is_deleted=0 的文章**：草稿与已删除文章不公开，
  计数里也不能出现（否则公开页面会泄露「有几篇草稿」）。关联表 `blog_post_tag.is_deleted=0` 同样要过滤。
  排序：`postCount DESC, name ASC`。缓存在 `trendingCache` 的 `'tagsWithCounts'` 键，
  与文章列表一起在文章发布、改标签、删除、恢复、标签写入时失效；`allTags` 保留在 `hotTagsCache`。
- **`/tags` 只列有已发布文章的标签**（`postCount > 0`），0 篇的标签不进公开索引；
  **空标签页（`/tag/{id}` 无已发布文章）保持可访问但 `noindex,follow`** ——
  只有标题的清单页是薄内容。有文章后无需手工操作，下次抓取自动恢复 `index,follow`。
  两条判定与服务端同一份实现，前端（`TagsIndex.vue` / `TagDetail.vue` 的 `indexable`）保持一致。
- **`--seo-accent` 缺省取后台「强调色」**（`ReadingPageService.withSiteAccent`）：页面级
  `style.accent` 优先，其次是 `site_setting.themePrimaryColor`，非法值丢弃。返回**新** `PageConfig`，
  不改 `pageCache` 里的缓存对象。写这条设置的测试必须经 MyBatis mapper（`JdbcTemplate` 的写不会
  让本地会话缓存失效，同一个事务里再读仍是旧行）。
- **`/tags` 公开页**：`SeoModels.Kind.TAGS` + `ReadingPageService.tags()` + `ReadingContent.tags()`。
  服务端渲染（搜索引擎与禁用 JS 的读者都能读到），进入 `PageCatalog.BUILTINS`（后台「页面管理」可配置）
  与 `sitemap-site.xml`。注意 `indexable(config, false)` 的第二个参数是「强制 noindex」，
  传 `true` 会让这一页永远不被收录。
- **首页 JSON-LD 增补 `ItemList`**：`ReadingHtmlRenderer.appendWebsiteJsonLd` 在首页额外声明
  「最新文章」列表（URL 一律经 `SiteOrigin` 绝对化，position 从 1 连续递增）。
  **归档页不声明** —— 它的语义是时间线，不是「最新文章」。
- **`og:image:alt` / `twitter:image:alt`**：社交平台据此决定卡片版式与无图回退文案。

## Full-text feeds (2026-11-07, v2.0.30 batch 4)

- `/feed.xml`, `/atom.xml` and `/feed.json` obtain up to 100 recent published bodies in one `getRecentPublishedForFeed` query and render through the **same `SafeMarkdown` entry point the reader HTML uses** — the GFM-parity contract now spans three surfaces (reader HTML, admin preview, feeds). RSS `content:encoded` is CDATA with `]]>` split (`cdata()` helper, defense-in-depth since SafeMarkdown escapes `>` anyway); Atom `content type="html"` reuses the existing `escape()`. The original `<description>` summary is unchanged.
- **`feedCache`** (5 min, 16 MiB estimated UTF-16 key + body weight, at most 20 completed documents): `FeedDocumentCache` is the Spring cache cleared by article and settings writes. The controller resolves the origin **once** for the cache key and absolute links; RSS, Atom and JSON have distinct keys. Concurrent readers share the same pending result. Never put a result back after rendering: a write can evict its placeholder mid-render. Oversized feeds are returned intact but not retained.
- Tests parse both feeds with `DocumentBuilderFactory` and pin cache no-rerender via `@SpyBean SafeMarkdown`. `postLicense` (≤200 chars, blank = off) registered in the usual three places.

## Breadcrumb JSON-LD & suggest budget (2026-11-07, v2.0.30 batch 3)

- The reading HTML's `BlogPosting` JSON-LD node carries a nested **`breadcrumb`** property (schema.org CreativeWork.breadcrumb — chosen over a second script block so the SPA's existing `clearArticleJsonLd` lifecycle removes it on hydration navigation): `BreadcrumbList` with 首页 → article, both URLs from the same `SiteOrigin` resolution as the rest of the block. **Missing origin or canonical ⇒ omit the breadcrumb entirely** — never relative URLs. `ReadingHtmlRenderer` still rebuilds only its own block; the theme-boot script preservation test stays green.
- `GET /api/post/search/suggest` previously shared the `/api/post#2:read` 60/min bucket with advanced search — a fast typist 429s after ~18s of typeahead. `buildReadLimits()` now has a dedicated read entry `/api/post/search` → **120/min** (longest-prefix wins, own bucket); no write budget changed. `SearchSuggestTest` pins: null/blank/1-char keyword → empty list, drafts never appear.
- Appearance keys 18 → **20** (`linkStyle` CSS hook, `summaryCallout` template toggle default `off`).

## Related posts, archives & translate (2026-11-07, v2.0.30 batch 2)

- `GET /api/post/{id}/related` (public, read-only, no counter bump): tag-overlap ranking (shared count DESC → id DESC) over **published candidates fetched BEFORE ranking** — an early draft ranked raw join rows first, so an unpublished post could displace a valid candidate from the top 5; the fix is pinned by `PostRelatedAndArchivesTest`. Fallback fill by createTime DESC; current post unpublished → empty list; missing → 404; summary ≤100 chars.
- `GET /api/post/archives` (public, read-only): single 6-column projection (never pulls `content`), createTime DESC, 2000-row cap. **Literal path beats `{id}`** by Spring's pattern comparator — `BlogPostControllerTest.getArchives_LiteralPathBeatsIdVariable_NeverRoutedToDetail` pins that it never reaches the detail handler or the view counter.
- **SecurityConfig needed explicit GET rules for both** — `/api/post/**` is NOT broadly public: `/{id}/related` would have fallen through to the admin-only anyRequest rule, and `/archives` was only accidentally covered by the `/api/post/{id}` matcher. Both now have explicit prefixed+unprefixed GET rules. Rate limits: no `RateLimitProperties` change — the existing `/api/post` read entry (60/min) wins over the write prefix per the equal-or-longer rule, bucketed per path depth.
- `inlineWrite` action whitelist gained `translate` (language auto-detect 中↔英, keep format markers); invalid-action message is now 「处理方式仅支持 polish、continue、shorten、translate」.
- Appearance keys grew to **18** (`homeSidebarOrder` 6-permutation whitelist, `tocStyle` default|hidden) — both template/logic-driven, registered in the usual three places.

## AI inline writing + internal links (2026-11-07, v2.0.30)

- Two new endpoints on `AdminAiController`: `POST /admin/ai/writing/inline` (`AiInlineWritingRequest{action,text}` → `AiInlineWritingVO{action,text,model,latencyMs}`, action ∈ `polish|continue|shorten`, text ≤3000 chars) and `POST /admin/ai/writing/links` (`AiLinkSuggestionRequest{postId}` → `AiLinkSuggestionsVO`). Both live in `AiWritingService` (no `@Transactional`, `AiAvailability.requireUsable()` first, fixed Chinese error catalog).
- **Inline writes operate on unsaved drafts**: the endpoint takes text, not a postId — the editor captures the textarea selection client-side before its `await`. The selection is passed to the prompt **without** markdown stripping (polish must preserve format markers), unlike summary/tags which use plain-text.
- **Link suggestions never trust the model's title field.** Candidates are the latest 40 other published posts (metadata only, MyBatis-Plus wrapper — no new SQL, logic delete via `@TableLogic`); suggestions whose `postId` is not in the candidate set or whose anchor is blank are dropped, cap 5, `targetTitle` is backfilled from the candidate map. No candidates → 400 「暂无其他已发布文章…」; zero valid suggestions after filtering → empty list, not an error.
- Rate limits: both fall under the existing `/api/admin/` 60/min catch-all — no `RateLimitProperties` change needed for new admin AI endpoints.

## Read-path caching batch (2026-11-07, v2.0.30)

- **New `pageCache`** (5 min, `CaffeineCacheConfig`) caches `PageServiceImpl`'s `getPublished`/`getBySlug`/`getManifest`/`getNavigation`; every page mutation (`createPage`, `saveDraft`, `publish`, `unpublish`, `deletePage`, `saveNavigation`) evicts allEntries. `getManifest` returns `List.copyOf` because Caffeine hands back the cached reference — any caller mutating a cached list would corrupt the cache. The 5-min TTL also bounds the one cross-dependency: `getBySlug` consults `adminPath` from the settings table, which this class must not write-evict.
- **`listAllTags`** is `@Cacheable(hotTagsCache, key="'allTags'")`; `createTag`/`getOrCreateTag`/`deleteTag` evict `hotTagsCache` **and** `categoryCache` (the latter fixes tag rename leaving `tagsByPost:*` stale for up to 30 min).
- **Album N+1 fixed**: `PhotoAlbumServiceImpl.getPublicAlbums`/`getAdminAlbums` load all photos for the album set in ONE `album_id IN (…)` query (same `ORDER BY sort_order, create_time` and logic-delete semantics as the per-album path) and group in memory; single-album callers still use `getPhotos`.
- **Visitor dashboard is SQL-aggregated now** (`VisitorEventMapper.selectTopPagePaths`/`selectDailyStats`, `BlogPostMapper.sumPublishedPostViews`): TopPages = `GROUP BY page_path ORDER BY COUNT(*) DESC LIMIT 8`, totals = `COALESCE(SUM(view_count),0) WHERE is_deleted=0 AND status=1`, the 14-day loop = 2 GROUP BY queries. **Date-grouping portability**: mirror `countPostsGroupByDate`'s exact databaseId/fallback structure (`DATE(create_time)`), and normalize the date column type in Java (H2 `LocalDate` / MySQL `java.sql.Date` / SQLite string) into a typed DTO — never `Map` (H2 uppercases unquoted aliases). `ORDER BY COUNT(*)` deliberately avoids a quoted alias (MySQL would treat `"views"` as a constant without ANSI_QUOTES). Old `getTopPages` silently undercounted past 20 000 rows; the SQL version counts all.
- gzip `mime-types` now includes `image/svg+xml`. Deliberately NOT done: post-detail caching (stale view counters are user-visible), JWT-credential-version caching (delays password-change revocation), visitor-track async (the response currently guarantees the row).

## Appearance deep customization (2026-10-22, v2.0.29)

- Eleven new `site_setting` keys (zero schema migration): `fontFamily` `system|sans|serif|mono`, `baseFontSize` `14..19`, `bodyLineHeight` `1.5..2.2`, `readerWidth` `640..960`, `paragraphSpacing` `0..2`, `radiusScale` `none|sharp|default|soft|round`, `shadowDepth` `flat|default|deep`, `layoutDensity` `compact|default|comfortable`, `homeHeroStyle` `default|compact|minimal|off`, `postCoverStyle` `default|wide|hidden`, `motionIntensity` `off|subtle|default|lively`. Three places must be edited together in `SiteSettingsServiceImpl`: `ALLOWED_KEYS`, `defaults()`, and the `validateValue()` switch. Defaults are exactly the pre-change hard-coded values (`system`/`16`/`1.75`/`760`/`1`/`default`×6) so upgrading an existing site is a pixel-for-pixel no-op.
- Decimal-valued keys go through `requireDecimalInRange(String, double, double, String)`; its regex `-?\d{1,3}(\.\d{1,3})?` deliberately rejects scientific notation, a leading `+`, and `.5`-style values with no integer part. The frontend splices these strings straight into CSS, so the validator and the consumer must agree on one grammar.
- The eleven keys **must stay in `getPublicSettings()`** — they are cosmetic and the public pages consume them directly; `LLM_SETTING_KEYS` remains the only filtered group. On the frontend, keep them out of `PREPAINT_APPEARANCE_VARS` (they depend on the `#selfblog` scope), not out of the public response.

## Configurable pages (2026-10-16)

- Page management is `/api/admin/pages` plus `/api/admin/page-navigation`; published-only reads are `/api/site/pages`. Runtime adds `/api` automatically. Keep `page.draft.*` out of the global settings whitelist/public response.
- PageService reuses `site_setting` without schema changes: separate draft/published documents, slug reservations and navigation revisions. Conditional database updates claim the expected revision; do not replace with process-local locks. Body ≤10000 characters, one JSON document ≤48KiB UTF-8.
- Builtins cannot be deleted/unpublished. Custom slugs may change only before first publication. Keep existing `adminPath=pages` intact and require changing that path before custom content-page creation.
- The user canceled whole-site enlargement: preserve default fonts/scale. PageFrame appearance variables stay local. Preview uses blank same-origin srcdoc plus the same components in an actual viewport, with no public draft route or relaxed security headers.
- Live evidence and remaining SEO/deployment scope are in `docs/reviews/2026-10-16-page-management-verification.md`; don't treat runtime metadata as initial-HTML SEO or proof of search-engine indexing.

## Post publishing fixes (2026-10-17)

- Join tables combine UNIQUE keys with logical deletion (`blog_post_tag` UNIQUE(post_id, tag_id)): re-inserting after a logical delete must **upsert and reset `is_deleted = 0`** (MySQL `ON DUPLICATE KEY UPDATE`, SQLite `ON CONFLICT … DO UPDATE`, H2 `MERGE … KEY`). `INSERT IGNORE`/`INSERT OR IGNORE` is silently blocked by the soft-deleted row and permanently loses the relation. Keep the H2 test schema's UNIQUE keys identical to MySQL/SQLite, otherwise tests cannot reproduce this class of bug.
- Hand-written SELECTs must add `is_deleted = 0` themselves; `BlogPostMediaMapper.selectByPostId` was returning removed images. Every mapper XML needs a fallback statement without `databaseId` (H2 relies on it).
- `BlogPostServiceImpl.resolveTagIds` treats `tagIds` and `tagNames` as a **union**: the editor sends existing tag ids plus free-typed names, so "ids win" drops new tags. Do not restore that shortcut.
- Editor inputs must match backend validation: article-editor tag input is 20 characters, same as the backend rule and the admin tag page.
- Recreating a logically deleted row that has a UNIQUE key (tag names, daily trending rows) must **find the raw row and restore `is_deleted`**, not just catch the duplicate-key error and query with the logical-delete filter (that returns null → 500 on tag create, lost tag on publish). `BlogTagMapper.selectRawByName` + `restoreById` is the reference pattern.
- DTO bounds must match column widths (`category` VARCHAR(50), `cover_image` VARCHAR(500)) so oversized input returns 400 instead of a database-level 500.
- The H2 test schema mirrors production UNIQUE keys (username, user email, tag name, like, collect, follow, post_tag, trending, draft_tag, circle like, topic name, anonymous post like). Keep that parity when adding tables — missing constraints hide this whole class of bugs.
- Known unused/legacy SQL without an H2 fallback (kept as-is, documented not fixed): `BlogPostMapper.fullTextSearch*`/`countFullTextSearch`, `CirclePostMapper.countByTopicId*`, `TopicMapper.recalculateAll*`, and the uncalled `BlogDraftTagMapper.batchInsertDraftTags`.
- **Unique-constraint exceptions are not portable**: Spring translates H2/MySQL violations into `DuplicateKeyException`, but SQLite (SQLState null, error code 19) produces `UncategorizedSQLException`. Recovery paths must catch the portable parent **`DataAccessException`** and only convert when the conflicting row is actually found; otherwise rethrow the original error. Applied to tags (`BlogTagMapper.selectRawByName` + `restoreById`), page-slug reservation, follow, circle likes, user creation and topics. `BlogTagConflictTest`/`PageSlugConflictTest` pin the contract with the real SQLite exception shape.

## Database portability (CI-verified on real MySQL 8, 2026-10-17)

The first CI run's `mysql` job (real MySQL 8 + `schema-fresh-install.sql`) surfaced four classes of defects that H2 could not see. Keep all of these in mind when writing SQL:

- **`TIMESTAMPADD` needs an unquoted unit keyword on MySQL**: `TIMESTAMPADD(MINUTE, #{lockMinutes}, NOW())` is valid; `TIMESTAMPADD('MINUTE', …)` is a syntax error. H2's fallback uses `DATEADD('MINUTE', …)` (quoted is fine there). `SysUserMapper.incrementLoginFailCount` had the broken MySQL form — the databaseId-tagged statement had never actually been exercised before CI.
- **Never put underscore numeric literals inside SQL strings.** H2 accepts `VALUES(2_999_999, …)`, but MySQL parses `2_999_999` as an identifier (`Unknown column '2_999_999' in 'field list'`). This only occurs in test fixtures; write `2999999` instead.
- **`blog_trending` counters and `date` are `NOT NULL` in MySQL and SQLite.** Trend upserts must never bind null for `score`/`view_count`/`like_count`/`comment_count`; `TrendingServiceImpl` now maps null post counters to `0` explicitly. The H2 test schema mirrors the NOT NULL constraints so H2 reproduces this class of bug; do not relax it back to nullable.
- The Docker smoke test runs without credentials and checks the generated files and setup state. Runtime `application.yml` defaults to SQLite. The separate test `application.yml` leaves `DB_TYPE` unset for H2.
- **MySQL single-table `UPDATE` evaluates assignments left to right, and later expressions see the new values of earlier assignments.** `SysUserMapper.incrementLoginFailCount` originally did `SET login_fail_count = login_fail_count + 1, lock_until = CASE WHEN login_fail_count + 1 >= max …`, so on MySQL the `CASE` saw `old + 1` and added another `+1` — locking one attempt early (4th failure instead of 5th). H2 and SQLite use the old row values and were correct. Keep the `lock_until` assignment **before** `login_fail_count`; `SysUserServiceImplTest.testLogin_AccountLocked` pins the 4×401-then-403 sequence and runs against real MySQL in CI.

## 2026-11-21 audit batch lessons

四条来自深度审计批、经源码/实测验证的长效陷阱：

1. **String 字段挂 `JacksonTypeHandler` 而无 `autoResultMap` 是双编码陷阱**：写入时把「已是 JSON 的字符串」再编码一次（库里落成 `"[884002]"` 带引号 JSON 字符串而非数组），读取时又不过 handler，解析永远失败。本次对 `blog_post.topic_ids` 的修复是**移除 typeHandler + 容错解析器**（`BlogPost.parseTopicIds` 同时容忍存量双编码行，无需数据迁移）。读了 MyBatis-Plus 3.5.8 源码后**否决了给该列开 `autoResultMap` 的方案**：它会让单编码的历史行在读库 `readValue` 反序列化时直接抛异常——**禁止对该列开启**。
2. **`Timestamp` 与 `LocalDateTime` 的绑定不对称只在真实 MySQL 暴露**：`serverTimezone` 连接时区会平移经 `setTimestamp` 绑定的 `Timestamp`，而 `LocalDateTime` 字面量按原样落库不平移——H2 上看不出差别，CI 的 `mysql` job 会。**测试种子一律用 `LocalDateTime`**。
3. **纯单元测试的 logback 捕获必须显式 `setLevel`/restore**：Spring 上下文先行启动/关闭会改写有效日志级别（测试类顺序敏感），靠默认级别断言日志输出的单测要自己抬级别并在结束后还原，不要假设配置文件里的级别仍然生效。
4. **`updateById` 写不了 NULL 的清除语义已用 wrapper `set` 落地**（topics / cover / 草稿 `summary`/`coverImage`）——延续上文「Run and verify」一节的两条 wrapper 规则：新的「清除」路径必须走 `LambdaUpdateWrapper` 显式 `set`，并配 `BlogPostServiceNullClearTest` 这类钉子测试。
