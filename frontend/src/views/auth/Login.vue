<template>
  <div class="auth-page">
    <div class="auth-card">
      <header class="auth-brand">
        <span class="brand-mark" aria-hidden="true">
          <img
            v-if="siteStore.settings.siteLogoUrl"
            class="brand-mark--image"
            :src="siteStore.settings.siteLogoUrl"
            alt=""
          />
          <Icon v-else name="logo" :size="20" />
        </span>
        <span class="brand-text">
          <span class="brand-name">{{ siteStore.settings.siteTitle }}</span>
          <span class="brand-tagline">作者管理入口</span>
        </span>
      </header>

      <div v-if="checking" class="auth-header" role="status">正在检查账号状态…</div>
      <div v-else-if="checkFailed" class="auth-header">
        <p role="alert">无法获取登录状态，请检查网络连接。</p>
        <button class="btn-primary" type="button" @click="checkSetup">重新检查</button>
      </div>

      <form v-else class="auth-form" novalidate @submit.prevent="handleLogin">
        <div class="auth-header">
          <h1>{{ setup ? '设置管理员密码' : '登录后台' }}</h1>
          <p v-if="setup">首次使用，请从服务器启动目录下的文件中复制一次性设置码。</p>
          <p v-else>仅作者管理员可以登录，访客无需登录即可阅读文章。</p>
          <code v-if="setup" class="setup-path">data/.selfblog/setup-code.txt</code>
        </div>
        <div class="form-field">
          <label class="form-label" for="login-account">{{
            setup ? '管理员用户名' : '用户名 / 邮箱'
          }}</label>
          <input
            id="login-account"
            v-model="form.account"
            type="text"
            class="form-input"
            placeholder="请输入用户名或邮箱"
            autocomplete="username"
            required
          />
        </div>

        <div v-if="setup" class="form-field">
          <label class="form-label" for="setup-code">一次性设置码</label>
          <input
            id="setup-code"
            v-model.trim="form.setupCode"
            type="password"
            class="form-input"
            autocomplete="one-time-code"
            placeholder="粘贴文件中的 32 位设置码"
            required
          />
        </div>
        <div class="form-field">
          <label class="form-label" for="login-password">{{ setup ? '新密码' : '密码' }}</label>
          <div class="input-wrap">
            <input
              id="login-password"
              v-model="form.password"
              :type="showPassword ? 'text' : 'password'"
              class="form-input form-input--password"
              :placeholder="setup ? '设置 12 至 50 个字符的密码' : '请输入密码'"
              :autocomplete="setup ? 'new-password' : 'current-password'"
              required
              :minlength="setup ? 12 : 8"
              :aria-describedby="setup ? 'password-hint' : undefined"
            />
            <button
              type="button"
              class="input-toggle"
              :aria-label="showPassword ? '隐藏密码' : '显示密码'"
              :aria-pressed="showPassword"
              @click="showPassword = !showPassword"
            >
              <Icon :name="showPassword ? 'eye-off' : 'eye'" :size="17" />
            </button>
          </div>
          <span v-if="setup" id="password-hint" class="link-subtle"
            >大写字母、小写字母、数字和符号中至少使用三种。</span
          >
        </div>

        <div v-if="setup" class="form-field">
          <label class="form-label" for="confirm-password">确认新密码</label>
          <input
            id="confirm-password"
            v-model="form.confirm"
            :type="showPassword ? 'text' : 'password'"
            class="form-input"
            autocomplete="new-password"
            placeholder="再次输入新密码"
            required
          />
        </div>

        <div v-else class="form-row">
          <label class="check-label">
            <input v-model="form.remember" type="checkbox" class="check-input" />
            <span class="check-text">记住我</span>
          </label>
          <span class="link-subtle">忘记密码请联系站点作者</span>
        </div>

        <button type="submit" class="btn-primary" :disabled="loading" :aria-busy="loading">
          <span v-if="loading" class="btn-loading"
            ><span class="spinner" aria-hidden="true"></span
            >{{ setup ? '设置中…' : '登录中…' }}</span
          >
          <span v-else>{{ setup ? '设置密码并登录' : '登录' }}</span>
        </button>
      </form>
    </div>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, onMounted } from 'vue'
import { userApi } from '@/api/user'
import { useRouter, useRoute } from 'vue-router'
import { useUserStore } from '../../stores/user'
import { useSiteStore } from '../../stores/site'
import { useLogger } from '../../utils/logger'
import { toast } from '../../utils/toast'
import Icon from '@/components/common/Icon.vue'
import { resolveAdminRedirect } from '@/router/helpers'
import type { LoginRequest } from '../../types/user'

const router = useRouter()
const route = useRoute()
const userStore = useUserStore()
const siteStore = useSiteStore()
const logger = useLogger('Login')

const loading = ref(false)
const showPassword = ref(false)
const setup = ref(false)
const checking = ref(true)
const checkFailed = ref(false)

const form = reactive({
  account: '',
  setupCode: '',
  confirm: '',
  password: '',
  remember: false
})

async function checkSetup() {
  checking.value = true
  checkFailed.value = false
  try {
    const result = await userApi.setupRequired()
    if (typeof result.data !== 'boolean') throw new Error('账号状态无效')
    setup.value = result.data
    if (setup.value) form.account = 'admin'
  } catch {
    checkFailed.value = true
  } finally {
    checking.value = false
  }
}

onMounted(checkSetup)

const isEmail = (str: string) => {
  return /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(str)
}

const handleLogin = async () => {
  if (loading.value || checking.value || checkFailed.value) return
  if (!form.account || !form.password) {
    toast.error('请输入用户名/邮箱和密码')
    return
  }

  const accountTrimmed = form.account.trim()
  const accountIsEmail = isEmail(accountTrimmed)

  if (!accountIsEmail && (accountTrimmed.length < 3 || accountTrimmed.length > 20)) {
    toast.error('用户名长度应为3-20个字符')
    return
  }

  if (setup.value && !/^[0-9a-f]{32}$/.test(form.setupCode)) {
    toast.error('请复制完整的 32 位设置码')
    return
  }
  if (form.password.length < (setup.value ? 12 : 8) || form.password.length > 50) {
    toast.error(setup.value ? '新密码应为 12 至 50 个字符' : '密码应为 8 至 50 个字符')
    return
  }
  if (setup.value && form.password !== form.confirm) {
    toast.error('两次输入的密码不一致')
    return
  }

  loading.value = true

  try {
    const loginData: LoginRequest = {
      username: '',
      password: form.password,
      remember: form.remember
    }

    if (setup.value) loginData.setupCode = form.setupCode
    if (accountIsEmail) {
      loginData.email = accountTrimmed
    } else {
      loginData.username = accountTrimmed
    }

    const result = await userStore.login(loginData)

    if (result.success) {
      if (setup.value) toast.success('管理员密码已设置')
      logger.info('Login successful')
      // 只放行已注册的后台路由：`?redirect=` 来自 URL，不能只看前缀
      const safeRedirect = resolveAdminRedirect(
        router,
        siteStore.adminRoot,
        route.query.redirect,
        `${siteStore.adminRoot}/dashboard`
      )
      await router.push(safeRedirect).catch(() => undefined)
    } else {
      logger.warn('Login failed', { message: result.message })
      toast.error(result.message || '登录失败')
    }
  } catch (error) {
    logger.error('Login error', { error: (error as Error).message })
    toast.error('登录失败，请稍后重试')
  } finally {
    loading.value = false
  }
}
</script>

<style scoped>
.auth-page {
  display: flex;
  align-items: center;
  justify-content: center;
  min-height: 100dvh;
  padding: 24px;
  background: var(--bg-primary);
}

.auth-card {
  width: 100%;
  max-width: 380px;
  padding: 28px;
  border: 1px solid var(--border-light);
  border-radius: var(--radius-2xl);
  background: var(--surface-primary);
  box-shadow: var(--shadow-sm);
}

.auth-brand {
  display: flex;
  align-items: center;
  gap: 10px;
  padding-bottom: 20px;
  border-bottom: 1px solid var(--border-light);
}

.brand-mark {
  display: grid;
  flex: 0 0 34px;
  place-items: center;
  width: 34px;
  height: 34px;
  overflow: hidden;
  border-radius: var(--radius);
  background: var(--accent-light);
  color: var(--accent);
}

.brand-mark--image {
  width: 100%;
  height: 100%;
  object-fit: cover;
  background: transparent;
}

.brand-text {
  display: grid;
  gap: 2px;
  min-width: 0;
}

.brand-name {
  overflow: hidden;
  color: var(--text-primary);
  font-size: var(--text-sm);
  font-weight: 600;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.brand-tagline {
  color: var(--text-muted);
  font-size: var(--text-2xs);
}

.auth-header {
  margin-block: 24px 4px;
}

.setup-path {
  display: block;
  margin-top: 10px;
  padding: 8px 10px;
  border-radius: var(--radius);
  background: var(--accent-light);
  color: var(--accent);
  font-size: var(--text-xs);
  overflow-wrap: anywhere;
  user-select: all;
}

.auth-header h1 {
  margin-bottom: 8px;
  font-size: var(--text-2xl);
}

.auth-header p {
  margin: 0;
  color: var(--text-secondary);
  font-size: var(--text-sm);
  line-height: 1.7;
}

.auth-form {
  display: grid;
  gap: 18px;
}

.form-field {
  display: grid;
  gap: 7px;
}

.form-label {
  color: var(--text-secondary);
  font-size: var(--text-sm);
}

.input-wrap {
  position: relative;
}

.form-input {
  width: 100%;
  height: 44px;
  padding-inline: 12px;
  border: 1px solid var(--border-light);
  border-radius: var(--radius);
  background: var(--surface-primary);
  color: var(--text-primary);
  font-size: var(--text-base);
}

.form-input--password {
  padding-right: 48px;
}

.form-input::placeholder {
  color: var(--text-muted);
  font-size: var(--text-sm);
}

.form-input:hover {
  border-color: var(--text-muted);
}

.form-input:focus-visible {
  border-color: var(--accent);
  outline: 2px solid var(--accent-light);
  outline-offset: 1px;
}

.input-toggle {
  position: absolute;
  right: 2px;
  top: 50%;
  display: grid;
  place-items: center;
  width: 42px;
  height: 40px;
  transform: translateY(-50%);
  border-radius: var(--radius);
  color: var(--text-muted);
}

.input-toggle:hover {
  color: var(--text-primary);
}

.form-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

/* 原生 checkbox：accent-color 直接上色，不再自绘 16px 的小盒子。
   18px 的盒 + label 的 3px 内边距凑出 ≥24px 的点击目标；
   负外边距把多出来的内边距抵消掉，行高观感不变。 */
.check-label {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 3px;
  margin: -3px;
  cursor: pointer;
  user-select: none;
}

.check-input {
  flex: 0 0 auto;
  width: 18px;
  height: 18px;
  margin: 0;
  accent-color: var(--accent);
  cursor: pointer;
}

.check-text {
  color: var(--text-secondary);
  font-size: var(--text-sm);
}

.link-subtle {
  color: var(--text-muted);
  font-size: var(--text-xs);
}

.btn-primary {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  width: 100%;
  min-height: 46px;
  border-radius: var(--radius);
  background: var(--contrast-bg);
  color: var(--contrast-fg);
  font-size: var(--text-base);
  font-weight: 600;
}

.btn-primary:hover:not(:disabled) {
  background: var(--contrast-bg-hover);
}

.btn-primary:disabled {
  opacity: 0.6;
  cursor: not-allowed;
}

.btn-loading {
  display: flex;
  align-items: center;
  gap: 8px;
}

.spinner {
  width: 15px;
  height: 15px;
  border: 2px solid color-mix(in srgb, currentColor 30%, transparent);
  border-top-color: currentColor;
  border-radius: 50%;
  animation: spin 0.65s linear infinite;
}

@keyframes spin {
  to {
    transform: rotate(360deg);
  }
}

@media (max-width: 480px) {
  .auth-page {
    padding: 16px;
  }

  .auth-card {
    padding: 22px;
  }
}
</style>
