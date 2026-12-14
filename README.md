# SelfBlog

[![CI](https://github.com/Xinghe-0203/SelfBlog/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/Xinghe-0203/SelfBlog/actions/workflows/ci.yml)
[![License](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)

**一个人写作，一个 JAR 部署。** SelfBlog 是为独立作者做的自托管博客。你可以把它放在 NAS、家用服务器或云服务器上，用自己的域名发文章、整理照片、与读者交流。读者不用注册，打开链接就能读，也能用订阅器追更。

[下载 JAR](https://github.com/Xinghe-0203/SelfBlog/releases/latest/download/selfblog.jar) · [快速开始](#快速开始) · [AI 写作与 SEO](#ai-写作与-seo) · [外观与首页](docs/appearance.md) · [部署与备份](backend/DEPLOY.md) · [完整文档](docs/README.md)

![SelfBlog 首页：文章列表、侧栏、首页封面和可选的液态玻璃导航](docs/images/selfblog-home.webp)

*实际运行截图，使用演示内容。默认保留经典外观；图中为后台可选的液态玻璃预设。*

## 关于 SelfBlog

SelfBlog 想做的是**让个人博客好搭、好写，也好带走**。不必先搭一堆服务，更不用为了改首页一句话去编辑源码。

- **装起来省事。** 前端与 API 打在同一个 JAR 里，服务器只需 Java 21。SQLite 默认可用，不强制要求 `.env`、独立数据库或 Node.js；要改端口、切 MySQL 或配 SMTP，再通过可选配置处理。
- **写作有自己的节奏。** Markdown 编辑器支持草稿、预览和定时发布；发布后还能置顶、查看修订和恢复旧版本。主题、横幅、导航、侧栏文字都能在后台调，改完先预览再发布。
- **读起来也顺手。** 读者可按标签、时间和关键词找文章。目录、代码复制、阅读进度和手机深色模式都为长文设计。相册可公开或设密码，读者留言可由作者审核和回复。
- **内容不被平台锁住。** 数据库、上传文件和签名密钥都在自己的部署目录，照着[备份指南](backend/DEPLOY.md#3-数据与备份)就能带走。站点还提供 RSS、Atom、JSON Feed 和站点地图。

## AI 写作与 SEO

AI 是**可选工具**，不是启动条件。不配置模型，也能照常写作、发布和维护博客。

| 什么时候用 | SelfBlog 能帮什么 |
| --- | --- |
| 正在写 | 对选中的文字润色、续写、精简或翻译，也能生成摘要候选。改动发生在当前编辑稿里，由你存稿和发布。 |
| 准备发布 | 从后台校对文章，生成或手工调整 SEO 标题、描述等元数据。可选择发布后异步生成 SEO；它不会代你发布文章。 |
| 维护内容 | AI 给出留言审核建议，不会自动放行或隐藏；支持图像输入的模型还可为相册生成说明候选。 |

在 **后台 → SEO 管理 → AI 辅助与 SEO** 接入 DeepSeek 或其他 OpenAI 兼容接口。使用 AI 时，任务所需的文章内容、选区或图片会交给你配置的模型服务，请按你的隐私要求选择服务。

![SelfBlog 后台：配置 AI 服务、测试连通性与管理 SEO](docs/images/selfblog-ai.webp)

## 快速开始

**直接运行发行版**。安装 Java 21，从 [GitHub Releases](https://github.com/Xinghe-0203/SelfBlog/releases/latest) 下载 `selfblog.jar` 和对应的 `selfblog.jar.sha256` 校验文件。将 JAR 放在固定、可写的目录中，从该目录执行以下命令。

```sh
java -jar selfblog.jar
```

启动后[设置管理员密码](#首次登录)。换目录启动可能会创建另一套空数据库。

**从源码运行？** 先用 Git 获取仓库，再从下面三种方式中选一种。首次构建需要联网。

```sh
git clone https://github.com/Xinghe-0203/SelfBlog.git
cd SelfBlog
```

### Linux / macOS

准备 JDK 21。仓库自带 Maven Wrapper，构建时会自动下载 Node.js、安装前端依赖并打包页面。

```sh
cd backend
./mvnw clean package -DskipTests
java -jar target/selfblog.jar
```

### Windows PowerShell

准备 JDK 21，在 PowerShell 中运行：

```powershell
cd backend
.\mvnw.cmd clean package -DskipTests
java -jar .\target\selfblog.jar
```

上面两种方式的产物都是 `backend/target/selfblog.jar`。运行数据保存在启动目录（示例为 `backend/`），不在 `target/` 中。

### Docker Compose

使用支持可选 `env_file` 的 Docker Compose v2。在仓库根目录执行，宿主机不需要安装 Java 或 Node.js：

```sh
docker compose -f backend/docker-compose.sqlite.yml up -d --build
docker compose -f backend/docker-compose.sqlite.yml ps
```

等应用健康后，读取首次设置码：

```sh
docker exec selfblog-app cat /app/data/.selfblog/setup-code.txt
```

此方案只在宿主机 `127.0.0.1:8825` 提供访问。数据库和媒体存放在命名卷中，升级时不要使用 `down -v` 删除数据卷。

## 首次登录

1. 打开 [作者后台](http://localhost:8825/admin)，默认用户名是 `admin`。如果页面还打不开，先看[健康检查](http://localhost:8825/actuator/health)。
2. 从启动目录下的 `data/.selfblog/setup-code.txt` 读取一次性设置码。容器用户使用上面的 `docker exec` 命令。不要把设置码发给别人。
3. 输入设置码，设置并确认新密码，点「设置密码并登录」。设置码随即失效。若启动时已指定 `ADMIN_PASSWORD`，直接使用该密码登录。
4. 在「文章管理」点「写文章」，发布后回到[博客首页](http://localhost:8825/)查看。

以上地址指向运行博客的电脑。部署在远程服务器时，请先按[部署指南](backend/DEPLOY.md)配置生产环境和 HTTPS 反向代理。

## 把博客改成自己的

| 想做什么 | 从哪里开始 |
| --- | --- |
| 先写一篇，再决定何时公开 | 在[编辑器](docs/images/editor.png)保存草稿、设置封面和标签，选择立即或定时发布。可在[文章管理](docs/images/posts.png)置顶、查看历史版本或恢复误删文章。 |
| 改首页和关于页 | 在[页面管理](docs/page-management.md)编辑介绍、侧栏文字和横幅，预览后再发布。也可以新建项目页、友链页。 |
| 换个视觉风格 | 默认保留经典玻璃。到[网站设置 → 外观](docs/appearance.md)试用 Apple 风格预设，预览手机和桌面效果，保存后生效。 |
| 让读者追更 | 把站点域名加上 `/feed.xml`、`/atom.xml` 或 `/feed.json` 发给读者。站点地图在 `/sitemap.xml`。 |

## 部署与维护

- **准备上线**：单 JAR 用 `java -jar selfblog.jar --spring.profiles.active=prod` 启动。Compose 已启用生产配置。配置站点域名，检查订阅源的绝对链接。
- **备份或迁移**：默认 SQLite 安装停服后，一起备份 `campus_blog.db`、`data/.selfblog/`、`uploads/` 和 `gallery-media/`。如果自定义了数据库路径或密钥，按实际配置备份，妥善保管凭据。
- **修改端口、数据库或 SMTP**：把[配置模板](backend/.env.example)复制为启动目录下的 `.env`，只启用需要的配置，再重启。不创建该文件仍可按默认值运行。换 MySQL 或升级旧站前先查[部署指南](backend/DEPLOY.md)。

## 更多实拍

| 手机深色模式 | 后台玻璃效果 |
| --- | --- |
| ![手机深色首页](docs/images/selfblog-mobile-dark.webp) | ![后台调节液态玻璃高光、饱和与圆角](docs/images/selfblog-appearance.webp) |

## 开发与文档

[文档导航](docs/README.md) · [贡献与验证流程](CONTRIBUTING.md) · [前端开发](frontend/README.md) · [后端开发](backend/README.md) · [全栈教程](docs/tutorial/README.md)

[Xinghe-0203](https://github.com/Xinghe-0203) · [MIT License](LICENSE)
