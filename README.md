# SelfBlog

[![CI](https://github.com/Xinghe-0203/SelfBlog/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/Xinghe-0203/SelfBlog/actions/workflows/ci.yml)
[![License](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)

**自己托管的单作者博客。** 用 Markdown 写文章，给旅途建相册，审核和回复读者留言。读者不用注册，可以直接阅读、搜索，或通过 RSS 订阅。

Vue 3 页面和 Spring Boot API 打进同一个 JAR。默认使用 SQLite，运行只需 Java 21，不必先装数据库、配置模型服务或创建 `.env`。

[快速开始](#快速开始) · [文档导航](docs/README.md) · [外观与首页](docs/appearance.md) · [部署与备份](backend/DEPLOY.md) · [参与开发](CONTRIBUTING.md) · [更新日志](CHANGELOG.md)

## 快速开始

**已有 `selfblog.jar`？** 把它放进一个固定、可写的目录，运行 `java -jar selfblog.jar`，然后直接[设置管理员密码](#首次登录)。换目录启动可能会创建另一套空数据库。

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

## 开发与文档

[文档导航](docs/README.md) · [贡献与验证流程](CONTRIBUTING.md) · [前端开发](frontend/README.md) · [后端开发](backend/README.md) · [全栈教程](docs/tutorial/README.md)

[Xinghe-0203](https://github.com/Xinghe-0203) · [MIT License](LICENSE)
