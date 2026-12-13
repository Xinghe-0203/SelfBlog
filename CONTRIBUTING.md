# 参与 SelfBlog 开发

SelfBlog 包含两个工程：`backend/` 为 Java 21 + Spring Boot，`frontend/` 为 Vue + TypeScript。仓库根目录没有 Maven 或 npm 构建清单。运行站点和首次登录见[快速开始](README.md#快速开始)，公网部署见[部署指南](backend/DEPLOY.md)。

## 开工前

1. 从最新目标分支创建一个主题分支，先用 `git status --short` 确认工作区。
2. 根据改动阅读[后端](backend/README.md)或[前端](frontend/README.md)说明。跨层改动同时核对 UI、接口和数据库约定。
3. 把功能、测试和相应文档一起更新。不要提交运行数据库、真实密钥、个人数据、构建产物或测试截图中的账号。

## 本地检查

在仓库根目录运行后端测试。Windows 上可把 `python3` 换成 `py -3`；使用 JDK 21 和 Python 3.9 或以上：

```sh
python3 -B scripts/test_backend_runner.py
python3 scripts/test_backend.py h2
python3 scripts/test_backend.py sqlite
```

MySQL 测试只连接显式配置的本地测试库。不要用现有站点数据库；参照[后端说明](backend/README.md)和 [CI 的 MySQL job](.github/workflows/ci.yml)。只跑一部分时可用 `--shard 1/3`，完整分片必须全部执行。手动调用 Maven 测试时用 `-Dskip.frontend=true` 禁止后端测试重建前端。

前端使用满足 `frontend/package.json` 的 Node，CI 使用 24.15.0。以下从仓库根目录开始：

```sh
cd frontend
npm ci
npm run lint:check
npm run format:check
npm run type-check
npm run test:run
npm run test:deployment
npm run build
```

改动公开页面或后台流程时，再通过实际入口验收，例如管理员首次登录、外观保存后回读、页面草稿不对外、窄屏菜单和键盘操作。后台写操作只用隔离测试站点。

## 提交与评审

- 提交写明为什么改、影响什么，避免把无关格式化混进来。会改变行为的改动补回归测试；面向用户的变更写入 [CHANGELOG](CHANGELOG.md) 的未发布部分。
- 检查 `git diff --check`。在评审说明中列出实际通过的检查，以及未验证的平台或部署路径。
- [CI](.github/workflows/ci.yml) 会在 PR 检查 H2、SQLite、MySQL、前端和 Docker；只推送独立分支不会自动运行主分支推送触发的检查。
