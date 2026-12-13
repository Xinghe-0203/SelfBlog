import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import Login from '../Login.vue'
import { userApi } from '@/api/user'
import { toast } from '@/utils/toast'

const { login, push } = vi.hoisted(() => ({ login: vi.fn(), push: vi.fn() }))
vi.mock('@/api/user', () => ({ userApi: { setupRequired: vi.fn() } }))
vi.mock('@/stores/user', () => ({ useUserStore: () => ({ login }) }))
vi.mock('@/stores/site', () => ({
  useSiteStore: () => ({ settings: { siteTitle: '博客' }, adminRoot: '/admin' })
}))
vi.mock('@/utils/toast', () => ({ toast: { success: vi.fn(), error: vi.fn() } }))
vi.mock('vue-router', () => ({ useRouter: () => ({ push }), useRoute: () => ({ query: {} }) }))
vi.mock('@/router/helpers', () => ({ resolveAdminRedirect: () => '/admin/dashboard' }))
enableAutoUnmount(afterEach)

const state = (data: boolean) => ({ code: 200, message: 'ok', data })
const password = 'Example-Password-221'
beforeEach(() => {
  vi.resetAllMocks()
  login.mockResolvedValue({ success: true })
  push.mockResolvedValue(undefined)
})

it('首次设置校验设置码和两次密码，成功后进入后台', async () => {
  vi.mocked(userApi.setupRequired).mockResolvedValue(state(true))
  const page = mount(Login)
  await flushPromises()
  expect(page.text()).toContain('data/.selfblog/setup-code.txt')
  await page.get('#login-password').setValue(password)
  await page.get('form').trigger('submit')
  expect(toast.error).toHaveBeenCalledWith('请复制完整的 32 位设置码')
  const setupCode = 'a'.repeat(32)
  await page.get('#setup-code').setValue(setupCode)
  await page.get('form').trigger('submit')
  expect(toast.error).toHaveBeenCalledWith('两次输入的密码不一致')
  expect(login).not.toHaveBeenCalled()
  await page.get('#confirm-password').setValue(password)
  await page.get('form').trigger('submit')
  await flushPromises()
  expect(login).toHaveBeenCalledWith({ username: 'admin', password, setupCode, remember: false })
  expect(push).toHaveBeenCalledWith('/admin/dashboard')
})

it('已有账号不显示设置码，也不提交设置码', async () => {
  vi.mocked(userApi.setupRequired).mockResolvedValue(state(false))
  const page = mount(Login)
  await flushPromises()
  expect(page.find('#setup-code').exists()).toBe(false)
  await page.get('#login-account').setValue('existing')
  await page.get('#login-password').setValue(password)
  await page.get('form').trigger('submit')
  expect(login).toHaveBeenCalledWith({ username: 'existing', password, remember: false })
})

it('状态加载失败可以重试，未确认前不显示表单', async () => {
  vi.mocked(userApi.setupRequired).mockRejectedValueOnce(new Error()).mockResolvedValue(state(true))
  const page = mount(Login)
  await flushPromises()
  expect(page.find('form').exists()).toBe(false)
  await page.get('button').trigger('click')
  await flushPromises()
  expect(page.find('#setup-code').exists()).toBe(true)
})
