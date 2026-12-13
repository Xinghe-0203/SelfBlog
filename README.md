# SelfBlog

[![CI](https://github.com/Xinghe-0203/SelfBlog/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/Xinghe-0203/SelfBlog/actions/workflows/ci.yml)
[![License](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)

**一个人写作，一个 JAR 部署。** SelfBlog 是一款可以自己托管的个人博客。你可以用 Markdown 写文章、整理相册、回复留言。读者无需注册，打开网页就能阅读，也可以用订阅器追更。

Spring Boot 3 将 Vue 3 前端和后端 API 打包在一起。默认使用 SQLite，运行机器只需 Java 21，**无需创建 `.env` 文件**。

[快速开始](#快速开始) · [手机深色模式](docs/images/mobile-dark.png) · [写作与阅读](#写作与阅读) · [部署指南](backend/DEPLOY.md) · [更新日志](CHANGELOG.md)

![SelfBlog 首页，展示作者横幅、置顶文章、排序与标签导航](docs/images/home.png)

## 快速开始

### 运行博客

已有 `selfblog.jar` 时，把它放进一个有写入权限的目录，在该目录运行以下命令。

```sh
java -jar selfblog.jar
```

<details>
<summary>从源码构建 JAR</summary>

准备 Git 和 JDK 21。首次构建需要联网，仓库中的 Maven Wrapper 会下载构建工具，安装前端依赖，并把编译好的页面打进 JAR。

```sh
git clone https://github.com/Xinghe-0203/SelfBlog.git
cd SelfBlog/backend
./mvnw clean package -DskipTests
java -jar target/selfblog.jar
```

Windows PowerShell 用户将 `./mvnw` 换成 `.\mvnw.cmd`。构建产物是 `backend/target/selfblog.jar`。将它复制到服务器即可运行。

</details>

<details>
<summary>用 Docker Compose 启动</summary>

在仓库根目录执行以下命令。SQLite 方案使用命名卷保存数据库、密钥和媒体文件。

```sh
docker compose -f backend/docker-compose.sqlite.yml up -d --build
docker exec selfblog-app cat /app/data/.selfblog/setup-code.txt
```

第二条命令在应用首次启动完成后执行，用来读取一次性设置码。容器默认只将端口发布到宿主机的 `127.0.0.1:8825`。

</details>

### 设置管理员密码

1. 打开 [作者后台](http://localhost:8825/admin)，默认用户名为 `admin`。
2. 从**启动目录**下的 `data/.selfblog/setup-code.txt` 复制一次性设置码。使用 Docker 时，按上面的命令读取。
3. 输入并确认新密码，点击「设置密码并登录」。设置码随即失效，之后直接用密码登录。
4. 在「文章管理」中点击「写文章」，发布后打开 [博客首页](http://localhost:8825/) 查看。

[查看首次设置页面](docs/images/first-login.png) · [检查服务状态](http://localhost:8825/actuator/health)

## 写作与阅读

| 场景 | 可以做什么 |
| --- | --- |
| 写作 | 用 Markdown 写草稿、预览排版、设置封面和标签，立即发布或预约发布时间 |
| 管理文章 | 置顶文章、查看修订历史、恢复旧版本，从回收站找回误删的文章 |
| 阅读 | 按标签、时间或关键词找文章，使用目录跳转、复制代码，再次打开时继续上次的阅读进度 |
| 互动与相册 | 读者可匿名点赞、留言，作者可审核和回复。相册可以公开，也可以设置访问密码 |
| 定制站点 | 调整主题和首页横幅，编辑关于页、自建内容页与导航，查看访问量和来源网站 |
| 订阅与搜索 | 服务端直接输出可读正文，提供 RSS、Atom、JSON Feed 和站点地图 |

[文章编辑器](docs/images/editor.png) · [文章管理](docs/images/posts.png) · [页面定制指南](docs/page-management.md)

可选的 AI 写作工具支持润色、续写、精简和翻译。需要时在后台「SEO 管理」中连接兼容 OpenAI 接口的模型服务，写作和发布本身无需模型密钥。

想在阅读器中订阅，可以把站点域名加上 `/feed.xml`、`/atom.xml` 或 `/feed.json`。站点地图位于 `/sitemap.xml`。

## 部署与备份

公网部署时，使用 `java -jar selfblog.jar --spring.profiles.active=prod` 启动，通过 HTTPS 反向代理访问。在后台「网站设置」中填写站点域名，订阅源和站点地图就能生成正确的绝对链接。

默认数据路径都相对于**启动进程时的工作目录**。建议在固定目录运行，停服后一起备份以下文件。

| 路径 | 内容 |
| --- | --- |
| `campus_blog.db` | SQLite 数据库，保存文章、账号和站点配置 |
| `data/.selfblog/jwt.key` | 首次启动生成的签名密钥，重启时复用。请随数据库妥善保管 |
| `uploads/`、`gallery-media/` | 文章图片、站点素材和相册原图 |

需要使用 MySQL 8、更换端口或配置反向代理时，请查看[部署指南](backend/DEPLOY.md)和[可选配置](backend/.env.example)。

## 本地开发

`backend/` 使用 Java 21、Spring Boot 3 和 MyBatis-Plus。`frontend/` 使用 Vue 3、TypeScript、Pinia 和 Vite。开发时可在两个终端分别启动，以下命令均从仓库根目录开始。

**终端一 · 后端**

```sh
cd backend
./mvnw spring-boot:run "-Dskip.npm=true" "-Dskip.installnodenpm=true"
```

**终端二 · 前端**（推荐 Node.js 24.15.0）

```sh
cd frontend
npm ci
npm run dev
```

打开 [localhost:3000](http://localhost:3000/)。开发服务器会把 `/api` 和 `/uploads` 转发到后端的 `8825` 端口。

[后端开发](backend/README.md) · [前端开发](frontend/README.md) · [全栈教程](docs/tutorial/README.md) · [测试记录](docs/reviews/)

---

[刘畅](https://github.com/Xinghe-0203) · [作者博客](https://blog.starsx.top/) · [MIT License](LICENSE)
