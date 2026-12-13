/** Axios 实例：所有业务接口共享请求标识、响应信封、重试与凭据轮换。 */
import axios, { type AxiosError, type AxiosInstance, type InternalAxiosRequestConfig } from 'axios'
import { getActivePinia } from 'pinia'
import { useUserStore } from '@/stores/user'
import { clearSessions, getToken, verifyFingerprint } from '@/stores/authStorage'
import { useLogger } from '@/utils/logger'
import { safeGetItem, safeSetItem } from '@/utils/crypto'
import { STORAGE_KEY_PREFIX, MAX_RETRIES, RETRY_DELAY, RETRYABLE_CODES } from '@/constants'
import { getVisitorId } from '@/utils/visitor'
import { refreshSession } from './sessionRefresh'

const logger = useLogger('API')
const api: AxiosInstance = axios.create({ baseURL: '/api', timeout: 15000 })
const statusMessages: Record<number, string> = {
  400: '请求参数错误',
  401: '请求失败',
  403: '没有访问权限',
  404: '资源不存在',
  429: '操作过于频繁，请稍后再试',
  500: '服务器内部错误，请稍后再试'
}

function randomHex(length: number) {
  return Array.from(crypto.getRandomValues(new Uint8Array(length)))
    .map((b) => b.toString(16).padStart(2, '0'))
    .join('')
}

function xsrfToken(location: 'localStorage' | 'sessionStorage') {
  const key = STORAGE_KEY_PREFIX + 'xsrf_token'
  const saved = safeGetItem(key, location)
  if (saved) return saved
  const token = randomHex(32)
  safeSetItem(key, token, location)
  return token
}

function authStore() {
  const pinia = getActivePinia()
  return pinia ? useUserStore(pinia) : null
}

api.interceptors.request.use((config: InternalAxiosRequestConfig) => {
  const store = authStore()
  if (config._authSession !== undefined && store?.sessionVersion !== config._authSession) {
    throw new axios.CanceledError('Session changed')
  }

  const key = STORAGE_KEY_PREFIX + 'token'
  const token = store ? store.token : getToken(key)
  const persistent = store ? store.remember : Boolean(safeGetItem(key))
  const location = persistent ? 'localStorage' : 'sessionStorage'
  if (token && !verifyFingerprint(token, location)) {
    if (store) store.resetState()
    else clearSessions()
    throw new Error('Token security violation')
  }

  // 不覆盖刷新请求或调用方显式提供的 Authorization，也不代它们发起刷新。
  if (!config.headers.Authorization) {
    config._authSession = store?.sessionVersion
    if (token) config.headers.Authorization = 'Bearer ' + token
  }
  config.headers['X-XSRF-TOKEN'] = xsrfToken(location)
  config.headers['X-Visitor-Id'] = getVisitorId()
  const traceId = crypto.randomUUID?.()?.replace(/-/g, '') || randomHex(16)
  config.headers['X-Trace-Id'] = traceId
  logger.debug('Request', { method: config.method?.toUpperCase(), url: config.url, traceId })
  return config
})

type RequestError = AxiosError<{ message?: string }> & { userMessage?: string }

function retryable(error: RequestError, config: InternalAxiosRequestConfig): boolean {
  // 写操作超时可能已经提交，不自动重复发送。认证失败后的单次重放另行处理。
  if (config._noRetry || !['get', 'head', 'options'].includes(config.method ?? 'get')) return false
  if (error.response || error.code === 'ERR_CANCELED') return false
  return RETRYABLE_CODES.some((code) => code === error.code) || error.message === 'Network Error'
}

async function replayOnce(config: InternalAxiosRequestConfig, error: RequestError) {
  const store = authStore()
  if (
    config._retry ||
    !config.headers.Authorization ||
    config.url === '/user/refresh' ||
    config.url === '/user/login' ||
    !store?.token ||
    config._authSession !== store.sessionVersion
  ) {
    throw error
  }
  config._retry = true
  // 迟到的 401：同一会话可能已经完成轮换，直接使用新令牌，不再消费一次刷新凭据。
  const token =
    config.headers.Authorization === 'Bearer ' + store.token
      ? await refreshSession(api, store)
      : store.token
  config.headers.Authorization = 'Bearer ' + token
  return api(config)
}

api.interceptors.response.use(
  (response) => {
    logger.debug('Response success', { url: response.config.url, status: response.status })
    return response.data
  },
  async (error: RequestError) => {
    const config = error.config
    const status = error.response?.status
    error.userMessage =
      error.response?.data?.message ||
      (status && statusMessages[status]) ||
      error.userMessage ||
      error.message ||
      '请求失败'
    logger.error('Response error', { url: config?.url, status, message: error.userMessage })
    if (!config) throw error

    if (retryable(error, config)) {
      const attempt = (config._networkRetryCount ?? 0) + 1
      if (attempt <= MAX_RETRIES) {
        config._networkRetryCount = attempt
        await new Promise((resolve) => setTimeout(resolve, RETRY_DELAY * attempt))
        return api(config)
      }
    }
    if (status === 401) return replayOnce(config, error)
    throw error
  }
)

export { getToken }
export default api
