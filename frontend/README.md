# SelfBlog 前端开发指南

Vue 3、TypeScript 与 Pinia 负责阅读交互和作者后台，Vite 负责开发与构建。公开页面的首份 HTML 由[后端](../backend/README.md)生成，Vue 挂载后接管页面。生产环境由同一个 JAR 提供 HTML、静态资源和 API，不需要常驻 Node.js 进程。

## 本地联调

先启动后端，另开终端进入 `frontend/`。建议使用与 [CI](../.github/workflows/ci.yml) 一致的 Node.js 24.15.0。仓库启用了 `engine-strict`，遇到 `EBADENGINE` 先核对 `node -v`，不要关闭版本检查。

```sh
npm ci
npm run dev
```

打开 [localhost:3000](http://localhost:3000)。[Vite 配置](vite.config.ts)默认把 `/api` 和 `/uploads` 转发到 `http://localhost:8825`。如需切换后端，在 `frontend/.env.local` 写入以下配置并重启 Vite：

```dotenv
VITE_API_TARGET=http://localhost:9000
```

端口要与后端的 `SERVER_PORT` 一致。`VITE_APP_TITLE` 可设置构建时的标题兜底值。所有 `VITE_*` 配置都应视为公开信息，不要写入模型密钥、令牌或数据库密码。

如果首页能打开但后台地址不对，先检查浏览器中的 `GET /api/site/public`。[main.ts](src/main.ts) 先加载公开设置，再用 `adminPath` 注册后台路由；默认入口是 `/admin`，并非固定路径。

## 按功能定位源码

| 要修改的功能 | 从这里开始 |
| --- | --- |
| 首页、搜索与标签列表 | [Home.vue](src/views/Home.vue) 组织首页，各列表共用 [ArticleList.vue](src/components/post/ArticleList.vue)。检查空列表、无封面、分页与排序切换。 |
| 文章阅读与预览 | [markdown.ts](src/utils/markdown.ts) 解析并净化 Markdown，[useMarkdownEnhance](src/composables/useMarkdownEnhance.ts) 处理代码高亮、复制等交互。 |
| 页面管理 | [页面编辑器](src/views/admin/pages/PageEditor.vue) 管理草稿，[pages store](src/stores/pages.ts) 保存公开版本。页面预览使用真实组件，不把草稿写入公开状态。 |
| 路由与登录 | [router](src/router/) 定义公开及后台路由、导航守卫和预取。前端守卫只控制导航，管理接口仍由服务端授权。 |
| 网络请求 | [api](src/api/) 集中处理请求和错误；[apiCache](src/utils/apiCache.ts) 复用公开查询。改动写接口时同步检查相关列表的缓存失效。 |
| 外观与深色模式 | [site store](src/stores/site.ts) 生成样式变量，[App.vue](src/App.vue) 监听变化，[main.css](src/styles/main.css) 决定样式覆盖顺序。 |

**全站设置和页面内容分开保存。** 字体、皮肤、玻璃效果和侧栏顺序在「网站设置 → 外观」调整。首页侧栏身份、简介、标签标题、归档入口和空状态文案在「页面管理 → 首页 → 内容」编辑。页面草稿要发布后才对访客可见。

## 调整玻璃效果

[Settings.vue](src/views/admin/Settings.vue) 持有表单，[GlassStudio.vue](src/components/admin/GlassStudio.vue) 只更新草稿和预览。「一键应用 Apple 风格」和「恢复默认玻璃参数」都需要再点「保存设置」才会生效。旧站没有新增字段时继续使用经典玻璃。

| 参数 | 经典默认值 | Apple 预设 |
| --- | --- | --- |
| 样式 `glassStyle` | `classic` | `liquid` |
| 卡片不透明度 `surfaceOpacity` | 88% | 76% |
| 背景模糊 `surfaceBlur` | 12 px | 24 px |
| 边缘高光 `glassHighlight` | 38% | 58% |
| 背景饱和度 `glassSaturation` | 135% | 145% |
| 自定义圆角 `glassCornerRadius` | 0，随主题 | 24 px |

排查样式时，在开发者工具中检查 `#selfblog`：

- 只有 `glassMode=on` 且 `glassStyle=liquid` 才会出现 `data-ap-glass="liquid"`。切回经典或关闭玻璃时，应撤掉该属性及高光、饱和度变量。
- 高光支持 0–100%，饱和度支持 100–180%。模糊为 0 时不启用背景滤镜。[liquid.css](src/styles/liquid.css) 在减少透明度、高对比度或强制颜色模式下不叠加液态高光和滤镜。
- 圆角独立于玻璃开关。设置 6–40 px 时出现 `data-ap-corner="custom"` 和 `--ap-corner-radius`；设为 0 则移除覆盖，保留原有主题档位。

新增样式参数时同步检查服务端校验、store 默认值、`App.vue` 监听项和表单保存。首屏脚本只转发允许的背景变量，不要把组件范围内的圆角或高光写到 `<html>`。打印样式保持最后导入。

## 测试与构建

从 `frontend/` 执行与 CI 相同的检查。下列检查不会自动改写源码；`npm run lint` 和 `npm run format` 则会修改文件。

```sh
npm run lint:check
npm run format:check
npm run type-check
npm run test:run
npm run test:deployment
npm run build
```

日常开发可用 `npm test` 监听变更，或只跑外观设置相关测试：

```sh
npm run test:run -- src/stores/__tests__/site.test.ts src/views/admin/__tests__/Settings.test.ts src/__tests__/indexHtml.test.ts
```

- **页面行为**：Vitest 使用 jsdom 和[共享初始化](src/test/setup.ts)。布局、键盘焦点、移动端菜单与深浅色对比度仍需在浏览器中检查。
- **正文一致性**：浏览器使用 Marked 和 DOMPurify，服务端使用 CommonMark 和 Jsoup。修改正文规则时，用[同一份 GFM 样例](../docs/fixtures/gfm-sample.md)检查前端 `markdownGfm.test.ts` 与后端 `SafeMarkdownTest`，再用正式 JAR 检查禁用 JavaScript 的页面。
- **生产构建**：`npm run build` 先做类型检查，再生成 `dist/`。`npm run preview` 只预览构建结果，不能代替后端的权限、HTTP 状态码、订阅源或首屏 HTML 验证。

### 可选的 Vercel 反向代理

[vercel.json](vercel.json) 调用 `npm run build:vercel-proxy` 生成 Build Output v3 路由，所有路径转发至现有后端，不会再发布一份静态前端。设置 `SELFBLOG_BACKEND_ORIGIN` 指向后端，`SITE_BASE_URL` 指向读者访问的公开站点。两者应是不同的 HTTPS 来源，不含路径、凭据或查询参数；后端不能指回代理自身。

`npm run test:deployment` 用 Node 测试代理配置、Docker/Compose 约定和样式导入顺序。它不会实际部署 Vercel 或启动容器。
