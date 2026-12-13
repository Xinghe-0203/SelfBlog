# SelfBlog 后端开发指南

后端用 Java 21、Spring Boot 3 和 MyBatis-Plus 实现。一个进程同时提供 REST API、公开阅读页、订阅源和前端静态资源。只想运行博客，请看[项目首页](../README.md)；服务器配置、升级和备份见[部署指南](DEPLOY.md)。

## 本地调试

在 `backend/` 下执行。需要 JDK 21，仓库自带 Maven Wrapper。Windows PowerShell 将 `./mvnw` 换成 `.\mvnw.cmd`，保留参数的引号。

```sh
./mvnw spring-boot:run "-Dskip.npm=true" "-Dskip.installnodenpm=true"
```

这条命令跳过 Node 安装和前端构建，适合与[前端开发服务器](../frontend/README.md)并行运行。默认端口为 `8825`，可用 `SERVER_PORT` 修改。

| 要检查什么 | 从哪里看 |
| --- | --- |
| 服务是否启动 | [健康检查](http://localhost:8825/actuator/health) |
| API 路由与公开配置 | [GET /api/site/public](http://localhost:8825/api/site/public) |
| 接口文档 | 本地设置 `SWAGGER_ENABLED=true` 后访问 `/doc.html`，生产配置关闭此功能 |
| 首次请求的阅读 HTML | 完整构建 JAR 后直接访问后端，禁用 JavaScript 检查正文、标题和链接 |

**健康检查成功，首页却返回 503？** 先检查前端模板。跳过构建时，干净的检出目录没有 `frontend/dist/index.html`。完整打包会构建 Vue，将产物复制到类路径的 `static/`，并在打包前[检查入口和资源引用](src/build/VerifyFrontend.java)。调试 API 不需要绕过打包检查。

## 从请求找到代码

Java 源码在 [com.selfblog](src/main/java/com/selfblog/)。常规请求从 `controller/` 进入，业务逻辑与事务在 `service/`，持久化由 `mapper/`、[SQL 映射](src/main/resources/mapper/) 和 `entity/` 负责。运行时 MVC 为 REST 控制器统一加上 `/api`，MockMvc 测试通常省略此前缀。

| 改动 | 入口与约束 |
| --- | --- |
| 接口权限 | `config/security/` 控制匿名访问，管理操作还要校验管理员角色。公开读接口和写接口分别检查限流配置。 |
| 文章列表和详情 | `service/post/` 区分查询、互动与发布。列表不取正文，先分页再批量查标签，避免一篇多标签的文章被重复计数。 |
| 发布、修订与回收站 | 写操作在事务内处理。定时发布在更新时再次检查资格；浏览计数与只读查询分开，计数失败不能阻断阅读。 |
| 页面和站点设置 | `service/site/` 管理草稿、已发布页面、站点参数与访客记录。修改缓存数据后检查写入成功、回滚两种情况。 |
| 公开 HTML 与订阅 | `service/site/seo/` 负责阅读页、Markdown 净化、站点地图及规范地址。只使用公开数据，读取 HTML 不增加浏览量。 |

普通 JSON 接口以 `Result<T>` 返回，分页数据包含 `records`、`total`、`current`、`size`、`pages`。HTML、订阅源和文件响应不套这一层。公开地址依次采用后台保存的站点域名、`SITE_BASE_URL`、当前请求来源；反向代理部署时应明确设置公开域名。

### 站点外观与敏感配置

`PUT /api/admin/site-settings` 接受局部更新，`GET /api/site/public` 只返回公开项。[SiteSettingsServiceImpl](src/main/java/com/selfblog/service/site/impl/SiteSettingsServiceImpl.java) 负责允许的键、默认值、校验与持久化。外观值以字符串返回，旧站缺少新键时补默认值，不需要改表。

| 键 | 默认值 | 可用值 |
| --- | --- | --- |
| `glassMode` | `on` | `on`、`off` |
| `glassStyle` | `classic` | `classic`、`liquid` |
| `glassHighlight` | `38` | 0–100 的整数，单位 % |
| `glassSaturation` | `135` | 100–180 的整数，单位 % |
| `glassCornerRadius` | `0` | 0 跟随主题，或 6–40 的整数，单位 px；不依赖玻璃开关 |

高光和饱和度只用于开启后的液态玻璃。关闭玻璃不用清空参数。[GlassSettingsTest](src/test/java/com/selfblog/controller/site/GlassSettingsTest.java) 验证默认值、保存后读取以及非法值拒绝。模型密钥不应出现在公开响应中；管理员读到的掩码原样提交表示保留密钥，空字符串表示清除。

## 数据库与配置

本地运行不要求 `.env`。可选项见[配置示例](.env.example)与[运行配置](src/main/resources/application.yml)。应用先查工作目录，再查用户主目录，只读取找到的第一份 `.env`。文件按 UTF-8 Java Properties 解析，值不用加引号。同名配置的优先级为 JVM `-D` 属性、文件值、系统环境变量。排查配置未生效时先确认启动目录。

| 数据库 | 初始化和升级 |
| --- | --- |
| SQLite（运行默认） | `DB_URL_SQLITE` 默认指向工作目录的 `campus_blog.db`。启动时执行 [SQLite 建表脚本](src/main/resources/schema-sqlite.sql)，再应用版本迁移。 |
| MySQL 8 | 设置 `DB_TYPE=mysql` 以及 `DB_HOST`、`DB_PORT`、`DB_NAME`、`DB_USERNAME`、`DB_PASSWORD`。已有库先备份，选中目标库后只运行[增量脚本](migration-selfblog.sql)，再启动应用。 |
| H2（仅测试） | 使用[测试结构](src/test/resources/schema.sql)。H2 通过不代表真实 MySQL 的排序、锁和事务行为正确。 |

**[MySQL 全新安装脚本](schema-fresh-install.sql) 会切换到 `campus_blog` 并执行 `DROP TABLE`。** 仅限隔离的新实例或确认无数据的空库。仅在客户端指定另一个库名不能改变脚本里的 `USE`。

更改表结构或查询时：

- 新表同步维护上面四份 SQL。已有表加列时，更新三份安装结构，并在 [SchemaMigrations](src/main/java/com/selfblog/config/db/SchemaMigrations.java) 追加新版本，不改已发布版本。依赖新列的索引放在迁移中，避免 SQLite 在加列前建索引。
- 共享 SQL 需兼容三种数据库。专用语句用 `databaseId="mysql"` 或 `databaseId="sqlite"`，保留 H2 的无标记实现。手写查询显式过滤逻辑删除行，不要用双引号包裹排序别名。
- 需要清空字段时显式设置 `NULL`，不要依赖 `updateById` 写入空值。修改分页查询时覆盖相同排序值、空页和总数，参考 [ReadQueryBudgetTest](src/test/java/com/selfblog/controller/ReadQueryBudgetTest.java)。

## 运行测试

在**仓库根目录**用 Python 3.9+ 和 JDK 21 执行。Windows 可以把 `python3` 换成 `py -3`。

```sh
python3 -B scripts/test_backend_runner.py
python3 scripts/test_backend.py h2
python3 scripts/test_backend.py sqlite
```

[测试脚本](../scripts/test_backend.py) 隔离应用配置、跳过前端构建、为 SQLite 创建临时文件，并核对本轮 Surefire 报告和预期测试类。资源有限时可以加 `--shard 1/3`，在同一版本依次跑完三个分片；`--list` 只列出测试类，`--offline` 需要已有 Wrapper 和依赖缓存。

MySQL 测试会写入数据。先用全新安装脚本初始化**可丢弃的本机 MySQL 8 实例**，设置 `SELFBLOG_TEST_MYSQL_PORT`、`SELFBLOG_TEST_MYSQL_NAME`、`SELFBLOG_TEST_MYSQL_USERNAME`、`SELFBLOG_TEST_MYSQL_PASSWORD`，再执行 `python3 scripts/test_backend.py mysql`。脚本只连接 `127.0.0.1`，不会代为建库。

仅跑单个测试时，确认当前终端没有应用数据库配置，再从 `backend/` 执行：

```sh
./mvnw test "-Dtest=GlassSettingsTest" "-Dskip.npm=true" "-Dskip.installnodenpm=true" "-Dselfblog.test.skip-dotenv=true" "-Dspring.config.location=classpath:/"
```
