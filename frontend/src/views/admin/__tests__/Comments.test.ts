import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import { createPinia } from 'pinia'
import Comments from '../Comments.vue'
import { publicInteractionApi } from '@/api/public-interactions'
import { toast } from '@/utils/toast'
import { llmApi } from '@/api/llm'

/**
 * 评论审核页：AI 只给建议，**不改评论状态**。
 * 审核结果挂在本条评论上展示徽章，改状态仍走既有的展示/隐藏/标记垃圾按钮。
 */
vi.mock('@/api/public-interactions', () => ({
  publicInteractionApi: {
    getAdminComments: vi.fn(),
    updateCommentStatus: vi.fn(),
    deleteComment: vi.fn(),
    replyToComment: vi.fn()
  }
}))
vi.mock('@/api/llm', () => ({
  llmApi: { moderationCheck: vi.fn(), moderationScan: vi.fn() }
}))
vi.mock('@/utils/toast', () => ({ toast: { success: vi.fn(), warning: vi.fn(), error: vi.fn() } }))
enableAutoUnmount(afterEach)

const response = <T>(data: T) => ({ code: 200, message: 'ok', data })
const comment = (id: number, content: string, status = 1) => ({
  id,
  postId: 9,
  postTitle: '测试文章',
  nickname: `访客${id}`,
  content,
  status,
  createTime: '2026-10-22 10:00:00'
})

async function setup() {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: '/', component: { template: '<div />' } }]
  })
  await router.push('/')
  const wrapper = mount(Comments, {
    global: {
      plugins: [createPinia(), router],
      stubs: { teleport: true, transition: true, RouterLink: { template: '<a><slot /></a>' } }
    }
  })
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.resetAllMocks()
  vi.mocked(publicInteractionApi.getAdminComments).mockResolvedValue(
    response({
      records: [comment(5, '加微信 xxx 领取资料'), comment(6, '写得很好，学习了')],
      total: 2,
      size: 20,
      current: 1,
      pages: 1
    })
  )
  vi.mocked(publicInteractionApi.updateCommentStatus).mockResolvedValue(response(undefined))
  vi.mocked(publicInteractionApi.deleteComment).mockResolvedValue(response(undefined))
})

afterEach(() => {
  vi.restoreAllMocks()
})

describe('author reply', () => {
  it('posts a reply as the site owner and refreshes the list', async () => {
    vi.mocked(publicInteractionApi.replyToComment).mockResolvedValue(response(99))
    const wrapper = await setup()

    const input = wrapper.findAll('[data-action="reply-input"]')[0]
    await input!.setValue('  谢谢关注，资料已经发你了  ')
    await wrapper.findAll('[data-action="reply-submit"]')[0]!.trigger('click')
    await flushPromises()

    expect(publicInteractionApi.replyToComment).toHaveBeenCalledWith(5, '谢谢关注，资料已经发你了')
    // 刷新列表：回复成功后重新拉取（新回复会作为 isAuthor=1 的独立行出现）
    expect(publicInteractionApi.getAdminComments).toHaveBeenCalledTimes(2)
  })

  it('does not offer a reply box on an existing author reply', async () => {
    vi.mocked(publicInteractionApi.getAdminComments).mockResolvedValue(
      response({
        records: [
          {
            id: 7,
            postId: 9,
            postTitle: '测试文章',
            nickname: '站长',
            content: '回复内容',
            status: 1,
            isAuthor: 1,
            parentId: 5,
            createTime: '2026-10-22 11:00:00'
          }
        ],
        total: 1,
        size: 20,
        current: 1,
        pages: 1
      })
    )
    const wrapper = await setup()

    expect(wrapper.find('[data-action="reply-input"]').exists()).toBe(false)
    expect(wrapper.text()).toContain('作者回复')
  })
})

describe('comment management', () => {
  it('shows the reason for keeping a parent comment without removing it from the list', async () => {
    const message = '留言 #5 仍有回复，请先删除回复，或改为隐藏留言'
    vi.mocked(publicInteractionApi.deleteComment).mockRejectedValue({
      response: { status: 409, data: { message } }
    })
    const wrapper = await setup()
    await wrapper.get('.danger').trigger('click')
    await wrapper.get('.btn-primary').trigger('click')
    await flushPromises()

    expect(publicInteractionApi.deleteComment).toHaveBeenCalledWith(5)
    expect(toast.error).toHaveBeenCalledWith(message)
    expect(wrapper.findAll('.comment-card')).toHaveLength(2)
  })

  it('resets pagination on filter changes and ignores stale responses', async () => {
    const api = vi.mocked(publicInteractionApi.getAdminComments)
    const first = response({
      records: [comment(5, '旧列表')],
      total: 21,
      size: 20,
      current: 1,
      pages: 2
    })
    const hidden = response({
      records: [comment(8, '已隐藏留言', 0)],
      total: 1,
      size: 20,
      current: 1,
      pages: 1
    })
    let finishPageTwo!: (result: typeof first) => void
    api
      .mockResolvedValueOnce(first)
      .mockImplementationOnce(
        () =>
          new Promise((resolve) => {
            finishPageTwo = resolve
          })
      )
      .mockResolvedValueOnce(hidden)
    const wrapper = await setup()
    await wrapper.get('.pagination button:last-child').trigger('click')
    await wrapper.get('select').setValue('0')
    await flushPromises()
    expect(api).toHaveBeenLastCalledWith({ pageNum: 1, pageSize: 20, status: 0 })
    finishPageTwo(first)
    await flushPromises()
    expect(wrapper.get('.comment-content').text()).toBe('已隐藏留言')
    expect(wrapper.find('[data-action="reply-input"]').exists()).toBe(false)
  })

  it('returns to the last available page after hiding the final matching comment', async () => {
    const api = vi.mocked(publicInteractionApi.getAdminComments)
    const first = response({
      records: [comment(5, '第一页')],
      total: 21,
      size: 20,
      current: 1,
      pages: 2
    })
    const wrapper = await setup()
    api
      .mockResolvedValueOnce(first)
      .mockResolvedValueOnce(
        response({ ...first.data, records: [comment(9, '第二页')], current: 2 })
      )
      .mockResolvedValueOnce(response({ records: [], total: 20, size: 20, current: 2, pages: 1 }))
      .mockResolvedValueOnce(response({ ...first.data, total: 20, pages: 1 }))
    await wrapper.get('select').setValue('1')
    await flushPromises()
    await wrapper.get('.pagination button:last-child').trigger('click')
    await flushPromises()
    await wrapper
      .findAll('button')
      .find((button) => button.text() === '隐藏')!
      .trigger('click')
    await flushPromises()
    expect(publicInteractionApi.updateCommentStatus).toHaveBeenCalledWith(9, 0)
    expect(api).toHaveBeenLastCalledWith({ pageNum: 1, pageSize: 20, status: 1 })
    expect(wrapper.get('.comment-content').text()).toBe('第一页')
    expect(wrapper.get('.pagination span').text()).toBe('1 / 1')
  })
})

describe('comment AI moderation', () => {
  it('renders a verdict badge with reason and categories for a checked comment', async () => {
    vi.mocked(llmApi.moderationCheck).mockResolvedValue(
      response({
        verdict: 'block',
        reason: '疑似导流广告',
        categories: ['ad'],
        model: 'deepseek-flash',
        latencyMs: 640
      })
    )
    const wrapper = await setup()
    expect(wrapper.findAll('.comment-card')).toHaveLength(2)
    expect(wrapper.find('[data-verdict-row]').exists()).toBe(false)

    await wrapper.get('[data-action="ai-check"]').trigger('click')
    await flushPromises()

    // 只审核了第一条，所以只有一个徽章。
    expect(llmApi.moderationCheck).toHaveBeenCalledWith({ commentId: 5, kind: 'guest' })
    expect(wrapper.findAll('[data-verdict-row]')).toHaveLength(1)
    expect(wrapper.get('.verdict-badge').attributes('data-verdict')).toBe('block')
    expect(wrapper.get('.verdict-badge').text()).toBe('建议拦截')
    expect(wrapper.get('.verdict-reason').text()).toBe('疑似导流广告')
    expect(wrapper.get('.verdict-category').text()).toBe('广告')
    // 审核不改状态：既有的「展示中」徽章仍在，且没有发状态更新请求。
    expect(wrapper.get('.status').text()).toBe('展示中')
    expect(publicInteractionApi.updateCommentStatus).not.toHaveBeenCalled()
  })

  it('marks only flagged items from a batch scan and reports the counts', async () => {
    vi.mocked(llmApi.moderationScan).mockResolvedValue(
      response({
        scanned: 20,
        flagged: 1,
        items: [
          {
            commentId: 6,
            kind: 'guest',
            nickname: '访客6',
            excerpt: '写得很好',
            verdict: 'flag',
            reason: '疑似刷屏',
            categories: ['spam']
          }
        ]
      })
    )
    const wrapper = await setup()

    await wrapper.get('[data-action="ai-scan"]').trigger('click')
    await flushPromises()

    expect(llmApi.moderationScan).toHaveBeenCalledWith({ limit: 20 })
    expect(wrapper.get('[data-scan-notice]').text()).toBe(
      '已扫描 20 条评论，其中 1 条需要人工确认。'
    )
    expect(wrapper.findAll('[data-verdict-row]')).toHaveLength(1)
    // 徽章挂在被标记的第 2 条评论上（items 只含 flagged）。
    expect(wrapper.findAll('.comment-card')[1]?.find('.verdict-badge').text()).toBe('建议复核')
  })

  it('shows the backend message when a single moderation check fails', async () => {
    vi.mocked(llmApi.moderationCheck).mockRejectedValue({
      response: { data: { message: '尚未配置可用的模型接口，请先在设置中填写' } }
    })
    const { toast } = await import('@/utils/toast')
    const wrapper = await setup()

    await wrapper.get('[data-action="ai-check"]').trigger('click')
    await flushPromises()

    expect(toast.error).toHaveBeenCalledWith('尚未配置可用的模型接口，请先在设置中填写')
    expect(wrapper.find('[data-verdict-row]').exists()).toBe(false)
  })
})
