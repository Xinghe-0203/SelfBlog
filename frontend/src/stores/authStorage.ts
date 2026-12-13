import { STORAGE_KEY_PREFIX as prefix } from '@/constants'
import type { User } from '@/types'
import { decodeData, encodeData, safeGetItem, safeRemoveItem, safeSetItem } from '@/utils/crypto'

// 同时存在两套登录时，优先使用本页显式选择的临时会话。
const locations = ['sessionStorage', 'localStorage'] as const
type Location = (typeof locations)[number]

type Session = {
  token: string
  refreshToken: string | null
  user: User
  remember: boolean
}

function clear(location: Location) {
  for (const key of [
    'token',
    'refreshToken',
    'user',
    'remember',
    'token_fingerprint',
    'xsrf_token'
  ]) {
    safeRemoveItem(prefix + key, location)
  }
}

export function sharedToken() {
  return safeGetItem(prefix + 'token')
}

export function clearSessions(expectedToken: string | null) {
  // sessionStorage 仅属于本页，localStorage 可能已经由另一个标签页更新。
  clear('sessionStorage')
  if (expectedToken && sharedToken() === expectedToken) clear('localStorage')
}

export function getToken(key: string): string | null {
  for (const location of locations) {
    const token = decodeData<unknown>(safeGetItem(key, location))
    if (typeof token === 'string' && token) return token
  }
  return null
}

// 保持已有指纹格式，只用于发现本地存储不一致，不代替服务端 JWT 校验。
function fingerprint(token: string) {
  try {
    return btoa(token.slice(0, 20) + token.slice(-20))
  } catch {
    return null
  }
}

export function verifyFingerprint(token: string, location: Location): boolean {
  const key = prefix + 'token_fingerprint'
  const saved = safeGetItem(key, location)
  const current = fingerprint(token)
  if (saved) return saved === current
  if (current) safeSetItem(key, current, location)
  return true
}

export function readSession(): Session | null {
  for (const location of locations) {
    // 每组凭据只能从同一存储恢复，不能把两个登录会话的字段拼在一起。
    const token = decodeData<unknown>(safeGetItem(prefix + 'token', location))
    const user = decodeData<User>(safeGetItem(prefix + 'user', location))
    if (typeof token !== 'string' || !token || !user?.id) continue
    // 旧版会将仅会话登录的刷新指纹误写入 localStorage，升级时移回正确位置。
    const key = prefix + 'token_fingerprint'
    const legacy = safeGetItem(key)
    if (
      location === 'sessionStorage' &&
      !safeGetItem(prefix + 'token') &&
      legacy &&
      legacy === fingerprint(token)
    ) {
      safeSetItem(key, legacy, location)
      safeRemoveItem(key)
    }
    if (!verifyFingerprint(token, location)) continue
    // 兼容旧版遗留的残缺记录。共享 token 是最后写入的字段，有 token 却没有用户不是完整登录。
    if (location === 'sessionStorage' && sharedToken() && !safeGetItem(prefix + 'user')) {
      clear('localStorage')
    }
    const refresh = decodeData<unknown>(safeGetItem(prefix + 'refreshToken', location))
    return {
      token,
      user,
      refreshToken: typeof refresh === 'string' && refresh ? refresh : null,
      remember: location === 'localStorage'
    }
  }
  return null
}

export function writeSession({ token, refreshToken, user, remember }: Session) {
  const location = remember ? 'localStorage' : 'sessionStorage'
  if (remember) clear('sessionStorage')
  // 先移除旧 token，最后写入新 token；中途配额不足时不恢复半套新旧数据。
  for (const key of ['token', 'user', 'refreshToken', 'token_fingerprint', 'remember']) {
    safeRemoveItem(prefix + key, location)
  }
  const encodedToken = encodeData(token)
  const encodedUser = encodeData(user)
  const encodedRefresh = encodeData(refreshToken)
  if (!encodedToken || !encodedUser || (refreshToken && !encodedRefresh)) return null
  if (remember) safeSetItem(prefix + 'remember', 'true', location)
  safeSetItem(prefix + 'user', encodedUser, location)
  if (encodedRefresh) safeSetItem(prefix + 'refreshToken', encodedRefresh, location)
  const marker = fingerprint(token)
  if (marker) safeSetItem(prefix + 'token_fingerprint', marker, location)
  safeSetItem(prefix + 'token', encodedToken, location)
  if (
    safeGetItem(prefix + 'token', location) !== encodedToken ||
    safeGetItem(prefix + 'user', location) !== encodedUser ||
    safeGetItem(prefix + 'refreshToken', location) !== encodedRefresh
  ) {
    // 校验期间另一页可能刚写入新会话，不能把它当作本次写入失败的残留。
    if (!remember || !sharedToken() || sharedToken() === encodedToken) clear(location)
    return null
  }
  return remember ? encodedToken : null
}
