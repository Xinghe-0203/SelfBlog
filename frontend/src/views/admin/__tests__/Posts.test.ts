import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import { adminApi } from '@/api/admin'
import { toast } from '@/utils/toast'
import type { ApiResponse, PaginatedResponse, Post } from '@/types'
import Posts from '../Posts.vue'

vi.mock('@/api/admin', () => ({
  adminApi: {
    getPostList: vi.fn(),
    getTrashList: vi.fn(),
    deletePost: vi.fn(),
    pinPost: vi.fn(),
    restoreFromTrash: vi.fn(),
    purgeFromTrash: vi.fn()
  }
}))
vi.mock('@/utils/toast', () => ({ toast: { success: vi.fn(), error: vi.fn() } }))
enableAutoUnmount(afterEach)

const post: Post = {
  id: 7,
  title: '已发布文章',
  content: '正文',
  status: 1,
  viewCount: 0,
  likeCount: 0,
  shareCount: 0,
  commentCount: 0,
  collectCount: 0
}
const deleted = { id: 9, title: '回收中的文章' }
const ok = { code: 200, message: 'ok', data: undefined }
function page<T>(records: T[], current = 1, total = records.length): PaginatedResponse<T> {
  return { ...ok, data: { records, total, current, size: 20, pages: Math.ceil(total / 20) } }
}

async function setup() {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: '/:pathMatch(.*)*', component: Posts }]
  })
  await router.push('/')
  const wrapper = mount(Posts, {
    global: { plugins: [createPinia(), router], stubs: { teleport: true, transition: true } }
  })
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.resetAllMocks()
  vi.mocked(adminApi.getPostList).mockResolvedValue(page([post]))
  vi.mocked(adminApi.getTrashList).mockResolvedValue(page([deleted]))
})

describe('文章管理与回收站', () => {
  it('翻页、切换和操作后重载沿用各自提交的关键词，而不是输入框草稿', async () => {
    const posts = vi.mocked(adminApi.getPostList)
    posts.mockResolvedValue(page([post], 1, 21))
    const wrapper = await setup()
    await wrapper.get('input').setValue('  已发布  ')
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    await wrapper.get('input').setValue('未提交')
    await wrapper.get('.pagination button:last-child').trigger('click')
    await flushPromises()
    expect(posts).toHaveBeenLastCalledWith({
      pageNum: 2,
      pageSize: 20,
      keyword: '已发布',
      status: undefined
    })
    await wrapper.get('.ghost-btn').trigger('click')
    await flushPromises()
    await wrapper.get('input').setValue('回收')
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(adminApi.getTrashList).toHaveBeenLastCalledWith({
      pageNum: 1,
      pageSize: 20,
      keyword: '回收'
    })
    await wrapper.get('.ghost-btn').trigger('click')
    await flushPromises()
    expect(posts).toHaveBeenLastCalledWith({
      pageNum: 2,
      pageSize: 20,
      keyword: '已发布',
      status: undefined
    })
    await wrapper.get('select').setValue('0')
    await flushPromises()
    expect(posts).toHaveBeenLastCalledWith({
      pageNum: 1,
      pageSize: 20,
      keyword: '已发布',
      status: '0'
    })
  })

  it('操作后页数缩减时回到有效末页，避免显示空列表', async () => {
    const posts = vi.mocked(adminApi.getPostList)
    posts
      .mockResolvedValueOnce(page([post], 1, 41))
      .mockResolvedValueOnce(page([post], 2, 41))
      .mockResolvedValueOnce(page([], 2, 19))
      .mockResolvedValueOnce(page([{ ...post, id: 8, title: '余下的文章' }], 1, 19))
    vi.mocked(adminApi.deletePost).mockResolvedValue(ok)
    const wrapper = await setup()
    await wrapper.get('.pagination button:last-child').trigger('click')
    await flushPromises()
    await wrapper.get('.row-actions button:last-child').trigger('click')
    expect(wrapper.text()).toContain('文章会进入回收站')
    await wrapper.get('.btn-primary').trigger('click')
    await flushPromises()
    expect(adminApi.deletePost).toHaveBeenCalledWith(7)
    expect(posts).toHaveBeenCalledTimes(4)
    expect(posts).toHaveBeenLastCalledWith(expect.objectContaining({ pageNum: 1 }))
    expect(wrapper.get('.title-cell').text()).toContain('余下的文章')
    expect(wrapper.find('.pagination').exists()).toBe(false)
  })

  it('取消不提交，删除期间禁用重复提交，切到回收站后刷新当前视图', async () => {
    let complete!: (result: ApiResponse) => void
    vi.mocked(adminApi.deletePost).mockImplementation(
      () =>
        new Promise((resolve) => {
          complete = resolve
        })
    )
    vi.mocked(adminApi.getTrashList)
      .mockResolvedValueOnce(page([]))
      .mockResolvedValueOnce(page([post]))
    const wrapper = await setup()
    const remove = wrapper.get('.row-actions button:last-child')
    await remove.trigger('click')
    await wrapper.get('.btn-secondary').trigger('click')
    await flushPromises()
    expect(adminApi.deletePost).not.toHaveBeenCalled()
    await remove.trigger('click')
    await wrapper.get('.btn-primary').trigger('click')
    await flushPromises()
    expect(remove.attributes('disabled')).toBeDefined()
    expect(wrapper.get('.pin-action').attributes('disabled')).toBeDefined()
    await wrapper.get('.ghost-btn').trigger('click')
    await flushPromises()
    complete(ok)
    await flushPromises()
    expect(adminApi.deletePost).toHaveBeenCalledTimes(1)
    expect(adminApi.getTrashList).toHaveBeenCalledTimes(2)
    expect(wrapper.get('.trash-title').text()).toBe(post.title)
    expect(wrapper.get('.restore-action').attributes('disabled')).toBeUndefined()
  })

  it('彻底删除失败后释放锁，仍可选择恢复，两个操作不混用', async () => {
    vi.mocked(adminApi.purgeFromTrash).mockRejectedValue(new Error('offline'))
    vi.mocked(adminApi.restoreFromTrash).mockResolvedValue(ok)
    const wrapper = await setup()
    await wrapper.get('.ghost-btn').trigger('click')
    await flushPromises()
    await wrapper.get('.row-actions button:last-child').trigger('click')
    expect(wrapper.text()).toContain('无法恢复')
    await wrapper.get('.btn-primary').trigger('click')
    await flushPromises()
    expect(adminApi.purgeFromTrash).toHaveBeenCalledWith(9)
    expect(toast.error).toHaveBeenCalledWith('彻底删除失败，请稍后重试')
    await wrapper.get('.restore-action').trigger('click')
    await wrapper.get('.btn-primary').trigger('click')
    await flushPromises()
    expect(adminApi.restoreFromTrash).toHaveBeenCalledWith(9)
    expect(toast.success).toHaveBeenCalledWith('文章已恢复')
    expect(adminApi.deletePost).not.toHaveBeenCalled()
  })

  it('旧请求失败不能覆盖新筛选，也不能提前结束加载', async () => {
    let fail!: () => void
    let complete!: (result: PaginatedResponse<Post>) => void
    vi.mocked(adminApi.getPostList)
      .mockImplementationOnce(
        () =>
          new Promise((_, reject) => {
            fail = () => reject(new Error('old'))
          })
      )
      .mockImplementationOnce(
        () =>
          new Promise((resolve) => {
            complete = resolve
          })
      )
    const wrapper = await setup()
    await wrapper.get('select').setValue('1')
    fail()
    await flushPromises()
    expect(wrapper.get('[role="status"]').text()).toContain('正在加载')
    complete(page([post]))
    await flushPromises()
    expect(wrapper.find('[role="alert"]').exists()).toBe(false)
    expect(wrapper.get('.title-cell').text()).toContain(post.title)
  })
})
