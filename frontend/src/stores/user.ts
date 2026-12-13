/**
 * 用户状态管理
 */

import { defineStore } from 'pinia'
import { ref, computed } from 'vue'
import { userApi } from '@/api/user'
import { useLogger } from '@/utils/logger'
import { clearSessions, readSession, sharedToken, writeSession } from './authStorage'
import { safeGetItem } from '@/utils/crypto'
import { STORAGE_KEY_PREFIX } from '@/constants'
import type { User, LoginRequest, ChangePasswordRequest } from '@/types'

const logger = useLogger('UserStore')

// ============================================================
// Auth Store - 认证状态 (登录/登出/Token)
// ============================================================

export const useAuthStore = defineStore('auth', () => {
  // 状态
  const token = ref<string | null>(null)
  const refreshToken = ref<string | null>(null)
  const user = ref<User | null>(null)
  const remember = ref(safeGetItem(STORAGE_KEY_PREFIX + 'remember') === 'true')
  const loading = ref(false)
  // 新登录/登出开启新的会话代次；同一会话轮换令牌不改变代次。
  const sessionVersion = ref(0)
  let loginAttempt = 0
  // 记录本页实际恢复/写入的共享凭据，不根据其他标签的新值切换当前请求身份。
  let sharedSnapshot: string | null = null

  // 计算属性
  const isLoggedIn = computed(() => !!token.value && !!user.value)
  const isAdmin = computed(() => user.value?.role === 'admin')
  const userId = computed(() => user.value?.id)
  const username = computed(() => user.value?.username)
  const avatar = computed(() => user.value?.avatar)
  const nickname = computed(() => user.value?.nickname || user.value?.username)

  function checkSharedSession(): boolean {
    if (!remember.value || !token.value || sharedToken() === sharedSnapshot) return true
    resetState()
    return false
  }

  function saveToStorage(newLogin = false): void {
    if (!token.value || !user.value || (!newLogin && !checkSharedSession())) return
    sharedSnapshot = writeSession({
      token: token.value,
      refreshToken: refreshToken.value,
      user: user.value,
      remember: remember.value
    })
  }

  function restoreFromStorage(): void {
    const snapshot = sharedToken()
    const session = readSession()
    sharedSnapshot = session?.remember ? snapshot : null
    if (!session) {
      resetState()
      return
    }
    sessionVersion.value++
    token.value = session.token
    user.value = session.user
    refreshToken.value = session.refreshToken
    remember.value = session.remember
  }

  function clearStorage(): void {
    clearSessions(sharedSnapshot)
    sharedSnapshot = null
  }

  function resetState(): void {
    loginAttempt++
    loading.value = false
    sessionVersion.value++
    user.value = null
    token.value = null
    refreshToken.value = null
    remember.value = false
    clearStorage()
  }

  // 验证Token是否有效
  async function validateToken(): Promise<boolean> {
    if (!token.value) {
      return false
    }

    try {
      const parts = token.value.split('.')
      if (parts.length === 3) {
        const payload = JSON.parse(atob(parts[1]!.replace(/-/g, '+').replace(/_/g, '/')))
        if (payload.exp && payload.exp * 1000 < Date.now()) {
          logger.warn('Token expired', { exp: new Date(payload.exp * 1000).toISOString() })
          return false
        }
        if (payload.exp && payload.exp * 1000 - Date.now() < 5 * 60 * 1000) {
          logger.info('Token expiring soon, will refresh on next request')
        }
        return true
      }
      return true
    } catch (error) {
      logger.warn('Token validation failed', { error: (error as Error).message })
      return false
    }
  }

  // 用户登录
  async function login(credentials: LoginRequest): Promise<{ success: boolean; message?: string }> {
    const attempt = ++loginAttempt
    loading.value = true
    try {
      const response = await userApi.login(credentials)
      if (attempt !== loginAttempt) return { success: false, message: '登录请求已取消' }
      // 拦截器已经解过一层信封：`response` 就是 ApiResponse，`data` 即登录载荷（LoginResponse）。
      const loginData = response.data

      const {
        token: newToken,
        refreshToken: newRefreshToken,
        id,
        username: loginUsername,
        nickname: loginNickname,
        avatar: loginAvatar,
        email,
        role
      } = loginData

      if (!newToken || !id) {
        logger.error('Invalid login response structure')
        return { success: false, message: '登录失败，服务器响应异常' }
      }

      sessionVersion.value++
      token.value = newToken
      refreshToken.value = newRefreshToken
      user.value = {
        id,
        username: loginUsername,
        nickname: loginNickname,
        avatar: loginAvatar,
        email,
        role
      }

      remember.value = Boolean(credentials.remember)
      saveToStorage(true)
      logger.info('Login successful', { userId: id, username: user.value.username })

      return { success: true }
    } catch (error) {
      logger.error('Login failed', { error: (error as Error).message })
      return {
        success: false,
        message:
          (error as { response?: { data?: { message?: string } } }).response?.data?.message ||
          '登录失败'
      }
    } finally {
      if (attempt === loginAttempt) loading.value = false
    }
  }

  // 用户登出
  async function logout(): Promise<void> {
    loginAttempt++
    loading.value = false
    const version = sessionVersion.value
    const userId = user.value?.id
    try {
      await userApi.logout()
    } catch (e) {
      logger.warn('Backend logout failed', { error: (e as Error).message })
    }
    if (version === sessionVersion.value) resetState()
    logger.info('User logged out', { userId })
  }

  // 更新Token和刷新Token
  function updateTokens(newToken: string, newRefreshToken: string): void {
    token.value = newToken
    refreshToken.value = newRefreshToken
    saveToStorage()
  }

  /**
   * 修改密码
   */
  async function changePassword(
    passwordData: ChangePasswordRequest
  ): Promise<{ success: boolean; message?: string }> {
    loading.value = true
    try {
      await userApi.changePassword(passwordData)
      return { success: true }
    } catch (error) {
      logger.error('Failed to change password', { error: (error as Error).message })
      return {
        success: false,
        message:
          (error as { response?: { data?: { message?: string } } }).response?.data?.message ||
          '修改密码失败'
      }
    } finally {
      loading.value = false
    }
  }

  return {
    token,
    sessionVersion,
    refreshToken,
    user,
    remember,
    loading,

    isLoggedIn,
    isAdmin,
    userId,
    username,
    avatar,
    nickname,

    saveToStorage,
    clearStorage,
    checkSharedSession,
    restoreFromStorage,
    resetState,
    validateToken,
    login,
    logout,
    updateTokens,
    changePassword
  }
})

// ============================================================
// User Store - 兼容别名 (与 useAuthStore 相同)
// ============================================================

export const useUserStore = useAuthStore
