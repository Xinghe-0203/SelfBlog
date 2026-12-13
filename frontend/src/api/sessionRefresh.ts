import axios, { type AxiosInstance } from 'axios'
import type { useUserStore } from '@/stores/user'
import type { ApiResponse, LoginResponse } from '@/types'

type AuthStore = ReturnType<typeof useUserStore>
type TokenPair = Pick<LoginResponse, 'token' | 'refreshToken'>
const pending = new WeakMap<AuthStore, { version: number; promise: Promise<string> }>()

async function signOutExpired(store: AuthStore) {
  store.resetState()
  const version = store.sessionVersion
  const { useSiteStore } = await import('@/stores/site')
  const adminRoot = useSiteStore().adminRoot
  if (window.location.pathname === adminRoot) return
  try {
    const { default: router } = await import('@/router')
    if (store.sessionVersion !== version) return
    const redirect = window.location.pathname + window.location.search
    await router.push({ path: adminRoot, query: { redirect } })
  } catch {
    if (store.sessionVersion === version) window.location.href = adminRoot
  }
}

async function rotate(api: AxiosInstance, store: AuthStore, version: number): Promise<string> {
  const { token, refreshToken } = store
  const current = () =>
    version === store.sessionVersion &&
    token === store.token &&
    refreshToken === store.refreshToken &&
    store.checkSharedSession()
  if (!refreshToken) {
    await signOutExpired(store)
    throw new Error('No refresh token')
  }

  let pair: TokenPair
  try {
    // 响应拦截器已解开 AxiosResponse；一次性刷新凭据不能做网络重试。
    const response = await api.post<unknown, ApiResponse<TokenPair>>('/user/refresh', null, {
      headers: { Authorization: 'Bearer ' + refreshToken },
      _noRetry: true,
      _authSession: version
    })
    pair = response.data
  } catch (error) {
    const status = axios.isAxiosError(error) ? error.response?.status : undefined
    // 超时或临时服务不可用不等于凭据失效。
    if (current() && (status === 401 || status === 403)) await signOutExpired(store)
    throw error
  }
  if (!current()) throw new axios.CanceledError('Session changed')
  if (
    typeof pair?.token !== 'string' ||
    !pair.token ||
    typeof pair.refreshToken !== 'string' ||
    !pair.refreshToken
  ) {
    throw new Error('Invalid refresh response')
  }
  store.updateTokens(pair.token, pair.refreshToken)
  return pair.token
}

// 同一 Pinia、同一代次只轮换一次。旧请求的 finally 不能移除新会话的刷新任务。
export function refreshSession(api: AxiosInstance, store: AuthStore): Promise<string> {
  const version = store.sessionVersion
  const active = pending.get(store)
  if (active?.version === version) return active.promise
  const promise = rotate(api, store, version).finally(() => {
    if (pending.get(store)?.promise === promise) pending.delete(store)
  })
  pending.set(store, { version, promise })
  return promise
}
