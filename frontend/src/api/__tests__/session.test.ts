import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { AxiosError, type InternalAxiosRequestConfig } from 'axios'
import { createPinia, setActivePinia } from 'pinia'
import { useUserStore } from '@/stores/user'
import { decodeData, encodeData } from '@/utils/crypto'
import api from '../index'

const router = vi.hoisted(() => ({ push: vi.fn() }))
vi.mock('@/router', () => ({ default: router }))
vi.mock('@/stores/site', () => ({ useSiteStore: () => ({ adminRoot: '/author' }) }))

const adapter = api.defaults.adapter
const author = {
  id: 1,
  role: 'admin' as const,
  username: 'author',
  nickname: '作者',
  email: '',
  avatar: ''
}
const pair = { token: 'replacement', refreshToken: 'next-refresh' }
function response(config: InternalAxiosRequestConfig, data: unknown, status = 200) {
  return {
    config,
    headers: {},
    status,
    statusText: '',
    data: { code: status, message: 'test', data }
  }
}
function failure(config: InternalAxiosRequestConfig, status = 401) {
  return new AxiosError('test', undefined, config, null, response(config, null, status))
}

function deferred() {
  let release!: () => void
  const wait = new Promise<void>((resolve) => {
    release = resolve
  })
  return { wait, release }
}

function signedIn() {
  const store = useUserStore()
  store.user = author
  store.updateTokens('initial', 'initial-refresh')
  return store
}

beforeEach(() => {
  setActivePinia(createPinia())
  localStorage.clear()
  sessionStorage.clear()
  router.push.mockClear()
})
afterEach(() => {
  api.defaults.adapter = adapter
  setActivePinia(undefined)
  localStorage.clear()
  sessionStorage.clear()
})

describe('request session lifecycle', () => {
  it('shares one rotation, handles late 401s and preserves session-only login', async () => {
    const store = signedIn()
    let refreshes = 0
    const late = deferred()
    api.defaults.adapter = async (config) => {
      if (config.url === '/user/refresh') {
        refreshes++
        expect(config.headers.Authorization).toBe('Bearer initial-refresh')
        expect(config._noRetry).toBe(true)
        return response(config, pair)
      }
      if (config.headers.Authorization === 'Bearer initial') {
        if (config.url === '/late') await late.wait
        throw failure(config)
      }
      expect(config.headers.Authorization).toBe('Bearer replacement')
      return response(config, config.url)
    }
    const delayed = api.get('/late')
    const results = await Promise.all([api.get('/first'), api.get('/second')])
    late.release()
    expect((await delayed).data).toBe('/late')
    expect(results.map((result) => result.data)).toEqual(['/first', '/second'])
    expect(refreshes).toBe(1)
    expect(store.token).toBe(pair.token)
    expect(localStorage.getItem('edu_token_fingerprint')).toBeNull()
    expect(sessionStorage.getItem('edu_token_fingerprint')).toBeTruthy()
    expect(decodeData(sessionStorage.getItem('edu_refreshToken'))).toBe(pair.refreshToken)
  })

  it('limits each waiting request to a single 401 replay', async () => {
    signedIn()
    let refreshes = 0
    let requests = 0
    api.defaults.adapter = async (config) => {
      if (config.url === '/user/refresh') {
        refreshes++
        return response(config, pair)
      }
      requests++
      throw failure(config)
    }
    const results = await Promise.allSettled([api.get('/a'), api.get('/b')])
    expect(results.map((item) => item.status)).toEqual(['rejected', 'rejected'])
    expect(refreshes).toBe(1)
    expect(requests).toBe(4)
  })

  it.each([200, 401])('ignores old refresh responses after re-login (HTTP %i)', async (status) => {
    const store = signedIn()
    const started = deferred()
    const complete = deferred()
    let requests = 0
    api.defaults.adapter = async (config) => {
      if (config.url === '/user/refresh') {
        started.release()
        await complete.wait
        if (status !== 200) throw failure(config)
        return response(config, pair)
      }
      if (config.url === '/user/login') {
        return response(config, {
          ...author,
          token: 'second-login',
          refreshToken: 'second-refresh'
        })
      }
      requests++
      throw failure(config)
    }
    const pending = api.get('/old-request').catch((error: unknown) => error)
    await started.wait
    store.resetState()
    expect(
      (await store.login({ username: 'author', password: 'sample', remember: true })).success
    ).toBe(true)
    complete.release()
    await pending
    expect(store.token).toBe('second-login')
    expect(decodeData(localStorage.getItem('edu_refreshToken'))).toBe('second-refresh')
    expect(sessionStorage.getItem('edu_token_fingerprint')).toBeNull()
    expect(router.push).not.toHaveBeenCalled()
    expect(requests).toBe(1)
  })

  it.each([401, 503])(
    'handles definitive and transient refresh failures separately (HTTP %i)',
    async (status) => {
      const store = signedIn()
      api.defaults.adapter = async (config) => {
        throw failure(config, config.url === '/user/refresh' ? status : 401)
      }
      await Promise.allSettled([api.get('/first'), api.get('/second')])
      expect(store.isLoggedIn).toBe(status === 503)
      expect(router.push).toHaveBeenCalledTimes(status === 401 ? 1 : 0)
      if (status === 401)
        expect(router.push).toHaveBeenCalledWith({ path: '/author', query: { redirect: '/' } })
    }
  )

  function rememberedTabs() {
    const first = useUserStore(createPinia())
    first.remember = true
    first.user = author
    first.updateTokens('initial', 'initial-refresh')
    const tab = createPinia()
    const second = useUserStore(tab)
    second.restoreFromStorage()
    expect(second.token).toBe('initial')
    return { first, second, tab }
  }

  it('cancels a stale tab write without clearing the other tab or borrowing its credentials', async () => {
    const { first, second, tab } = rememberedTabs()
    first.updateTokens(pair.token, pair.refreshToken)
    setActivePinia(tab)
    const send = vi.fn(async (config: InternalAxiosRequestConfig) => response(config, null))
    api.defaults.adapter = send
    await expect(api.put('/post/1', {})).rejects.toMatchObject({ code: 'ERR_CANCELED' })
    expect(send).not.toHaveBeenCalled()
    expect(second.isLoggedIn).toBe(false)
    second.restoreFromStorage()
    expect(second.token).toBe(pair.token)
    expect(second.refreshToken).toBe(pair.refreshToken)
  })

  it.each([200, 401])(
    'ignores a late refresh after another tab rotated (HTTP %i)',
    async (status) => {
      const { first, second, tab } = rememberedTabs()
      const started = deferred()
      const finish = deferred()
      api.defaults.adapter = async (config) => {
        if (config.url !== '/user/refresh') throw failure(config)
        started.release()
        await finish.wait
        if (status === 401) throw failure(config)
        return response(config, { token: 'stale-token', refreshToken: 'stale-refresh' })
      }
      const pending = api.get('/stale').catch((error: unknown) => error)
      await started.wait
      first.updateTokens(pair.token, pair.refreshToken)
      setActivePinia(tab)
      finish.release()
      await pending
      expect(second.isLoggedIn).toBe(false)
      expect(router.push).not.toHaveBeenCalled()
      expect(decodeData(localStorage.getItem('edu_token'))).toBe(pair.token)
      expect(decodeData(localStorage.getItem('edu_refreshToken'))).toBe(pair.refreshToken)
    }
  )

  it('does not restore a remembered login after another tab signed out', async () => {
    const { first, second, tab } = rememberedTabs()
    first.resetState()
    setActivePinia(tab)
    const send = vi.fn(async (config: InternalAxiosRequestConfig) => response(config, null))
    api.defaults.adapter = send
    await expect(api.get('/admin/posts')).rejects.toMatchObject({ code: 'ERR_CANCELED' })
    expect(send).not.toHaveBeenCalled()
    expect(second.isLoggedIn).toBe(false)
    expect(localStorage.length).toBe(0)
  })

  it('keeps a separate remembered login when a session-only tab rotates and resets', () => {
    const temporary = signedIn()
    // 只共享 localStorage；另一个标签页的 sessionStorage 不参与本页的重置。
    localStorage.setItem('edu_token', encodeData('remembered')!)
    localStorage.setItem('edu_refreshToken', encodeData('remembered-refresh')!)
    temporary.updateTokens(pair.token, pair.refreshToken)
    expect(decodeData(sessionStorage.getItem('edu_token'))).toBe(pair.token)
    temporary.resetState()
    expect(decodeData(localStorage.getItem('edu_token'))).toBe('remembered')
    expect(decodeData(localStorage.getItem('edu_refreshToken'))).toBe('remembered-refresh')
  })

  it('prefers the tab login on reload without clearing a remembered login on sign-out', async () => {
    const { second, tab } = rememberedTabs()
    setActivePinia(tab)
    api.defaults.adapter = async (config) => {
      if (config.url === '/user/login') return response(config, { ...author, ...pair })
      return response(config, null)
    }
    expect(
      (await second.login({ username: 'author', password: 'sample', remember: false })).success
    ).toBe(true)
    expect(decodeData(localStorage.getItem('edu_token'))).toBe('initial')
    const reloaded = useUserStore(createPinia())
    reloaded.restoreFromStorage()
    expect(reloaded.remember).toBe(false)
    expect(reloaded.token).toBe(pair.token)
    expect(reloaded.refreshToken).toBe(pair.refreshToken)
    await reloaded.logout()
    expect(sessionStorage.length).toBe(0)
    expect(decodeData(localStorage.getItem('edu_token'))).toBe('initial')
    expect(decodeData(localStorage.getItem('edu_refreshToken'))).toBe('initial-refresh')
  })

  it('does not adopt the shared credentials if a temporary tab was open first', () => {
    signedIn()
    localStorage.setItem('edu_token', encodeData('separate')!)
    localStorage.setItem('edu_user', encodeData(author)!)
    const reloaded = useUserStore(createPinia())
    reloaded.restoreFromStorage()
    expect(reloaded.token).toBe('initial')
    expect(reloaded.remember).toBe(false)
    reloaded.resetState()
    expect(decodeData(localStorage.getItem('edu_token'))).toBe('separate')
  })

  it('does not automatically resubmit a write after a timeout', async () => {
    let requests = 0
    api.defaults.adapter = async (config) => {
      requests++
      throw new AxiosError('timeout', 'ECONNABORTED', config)
    }
    await expect(api.post('/post', {})).rejects.toThrow('timeout')
    expect(requests).toBe(1)
  })

  it('restores only complete credentials from the same storage and clears both on reset', () => {
    localStorage.setItem('edu_token', encodeData('incomplete')!)
    localStorage.setItem('edu_refreshToken', encodeData('other-refresh')!)
    sessionStorage.setItem('edu_token', encodeData('session')!)
    sessionStorage.setItem('edu_user', encodeData(author)!)
    const store = useUserStore()
    store.restoreFromStorage()
    expect(store.token).toBe('session')
    expect(store.remember).toBe(false)
    expect(store.refreshToken).toBeNull()
    store.resetState()
    expect(localStorage.length).toBe(0)
    expect(sessionStorage.length).toBe(0)
  })

  it('migrates a legacy session-only refresh fingerprint without persisting its credentials', () => {
    const store = signedIn()
    const marker = sessionStorage.getItem('edu_token_fingerprint')!
    localStorage.setItem('edu_token_fingerprint', marker)
    sessionStorage.setItem('edu_token_fingerprint', 'legacy-marker')
    store.restoreFromStorage()
    expect(store.token).toBe('initial')
    expect(sessionStorage.getItem('edu_token_fingerprint')).toBe(marker)
    expect(localStorage.length).toBe(0)
  })

  it('a delayed login cannot restore a session after reset', async () => {
    const store = useUserStore()
    const started = deferred()
    const finish = deferred()
    api.defaults.adapter = async (config) => {
      started.release()
      await finish.wait
      return response(config, { ...author, ...pair })
    }
    const pending = store.login({ username: 'author', password: 'example' })
    await started.wait
    store.resetState()
    finish.release()
    expect((await pending).success).toBe(false)
    expect(store.isLoggedIn).toBe(false)
    expect(store.loading).toBe(false)
    expect(sessionStorage.getItem('edu_token')).toBeNull()
  })

  it('an old logout cannot clear a newer login', async () => {
    const store = signedIn()
    const started = deferred()
    const finish = deferred()
    api.defaults.adapter = async (config) => {
      if (config.url === '/user/logout') {
        started.release()
        await finish.wait
        return response(config, null)
      }
      return response(config, { ...author, ...pair })
    }
    const pending = store.logout()
    await started.wait
    expect((await store.login({ username: 'author', password: 'example' })).success).toBe(true)
    finish.release()
    await pending
    expect(store.token).toBe(pair.token)
    expect(store.refreshToken).toBe(pair.refreshToken)
  })
})
