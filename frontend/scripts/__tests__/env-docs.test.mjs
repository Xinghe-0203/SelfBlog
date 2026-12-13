import { before, test } from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import { join } from 'node:path'

/**
 * `.env` 是部署时唯一需要人手的文件，里面的格式错误都很难自查：
 *
 * - 值被加了引号 → 引号会一起变成密钥的一部分（JWT 校验通过但登录永远失败）
 * - 写了 `export` → Java Properties 会把它当成键名的一部分
 * - 行内注释 → `# 注释` 会被当成值
 * - `.env` 优先于真实环境变量 → 容器里改平台变量却不生效
 *
 * 这里不解析语义，只做「格式与键名」的静态断言：它挡住的是**排版/习惯**类错误，
 * 这些错误在本地不会暴露，只会在部署后的服务器上以「密码不对」「配置不生效」出现。
 */
// 本文件在 frontend/scripts/__tests__/ 下 → 仓库根要往上三层。
const root = join(import.meta.dirname, '..', '..', '..')
const backendEnvPath = join(root, 'backend', '.env.example')
const frontendEnvPath = join(root, 'frontend', '.env.example')

/** 把 CRLF/CR 归一化后按行切开。 */
function splitLines(source) {
  return source.replaceAll('\r\n', '\n').replaceAll('\r', '\n').split('\n')
}

/** 取出所有生效行（忽略空行与 `#` 注释行）。 */
function effectiveLines(source) {
  return splitLines(source).filter((line) => line.trim() !== '' && !line.trimStart().startsWith('#'))
}

let backendEnv = ''
let frontendEnv = ''

before(async () => {
  backendEnv = await readFile(backendEnvPath, 'utf8')
  frontendEnv = await readFile(frontendEnvPath, 'utf8')
})

test('.env.example 的每一行都是 KEY=VALUE，没有引号 / export / 行内注释', () => {
  for (const [name, source] of [
    ['backend/.env.example', backendEnv],
    ['frontend/.env.example', frontendEnv]
  ]) {
    for (const line of effectiveLines(source)) {
      assert.match(line, /^[A-Z0-9_]+=/, `${name} 的这行不是 KEY=VALUE 形式：${line}`)
      assert.doesNotMatch(line, /^export\s/, `${name} 里不允许写 export：${line}`)
      assert.doesNotMatch(line, /\s#/, `${name} 里不允许行内注释（会被当成值的一部分）：${line}`)
      const value = line.slice(line.indexOf('=') + 1)
      assert.doesNotMatch(
        value,
        /^["']|["']$/,
        `${name} 里不要给值加引号（Java Properties 会把引号算进值里）：${line}`
      )
    }
  }
})

test('默认启动无需 .env，凭据可以显式覆盖', () => {
  assert.deepEqual(effectiveLines(backendEnv), [])
  for (const key of ['JWT_SECRET', 'ADMIN_PASSWORD', 'DB_TYPE', 'DB_URL_SQLITE', 'SERVER_PORT']) {
    assert.match(backendEnv, new RegExp(`^# ${key}=`, 'm'))
  }
  // .env 优先于真实环境变量这条坑必须写在文件里，否则容器部署会反复踩。
  assert.match(backendEnv, /优先级高于/, '必须说明 .env 会覆盖平台注入的环境变量')
})

test('frontend/.env.example 只列出开发代理与可选的标题兜底', () => {
  assert.match(frontendEnv, /本地开发/)
  assert.deepEqual(effectiveLines(frontendEnv), ['VITE_API_TARGET=http://localhost:8825'])
  assert.match(frontendEnv, /^# VITE_APP_TITLE=/m)
  assert.doesNotMatch(frontendEnv, /VITE_API_BASE_URL|VITE_APP_VERSION/)
})

/**
 * release/ 下的 fat JAR 不再入库（单个 ~68MB，会让 Git 历史膨胀）。
 * 直接断言规则文本：`git check-ignore` 在 Windows 上对已忽略路径也可能返回非 0
 * （分隔符与大小写归一化差异），会让这条契约测试假红。
 */
test('.gitignore 明确忽略 fat JAR 与前端产物', async () => {
  const rootIgnore = await readFile(join(root, '.gitignore'), 'utf8')
  const frontendIgnore = await readFile(join(root, 'frontend', '.gitignore'), 'utf8')
  const rules = (source) => effectiveLines(source).map((line) => line.trim())

  assert.ok(
    rules(rootIgnore).some((line) => line.startsWith('release/*.jar')),
    '根 .gitignore 必须忽略 release/*.jar（单个 68MB，不能进版本库）'
  )
  assert.ok(
    rules(frontendIgnore).includes('dist/'),
    'frontend/.gitignore 必须忽略 dist/（前端产物由构建生成）'
  )
})
