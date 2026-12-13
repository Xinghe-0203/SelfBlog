import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, enableAutoUnmount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import { postApi } from '@/api/post'
import { tagApi } from '@/api/tag'
import { useSiteStore } from '@/stores/site'
import Search from '../search/Search.vue'
import TagDetail from '../tag/TagDetail.vue'
import Archives from '../Archives.vue'
import About from '../About.vue'
import NotFound from '../common/NotFound.vue'
import { ref, type Component } from 'vue'
import { pagePreviewKey, type PagePreviewContext } from '@/composables/usePageConfig'
import type { Post, PostArchiveItem } from '@/types'

vi.mock('@/api/post', () => ({
  postApi: { getPostList: vi.fn(), advancedSearch: vi.fn(), getArchives: vi.fn() }
}))
vi.mock('@/api/tag', () => ({ tagApi: { getTagById: vi.fn() } }))
enableAutoUnmount(afterEach)
const post: Post = {
  id: 1,
  title: '一篇笔记',
  content: '正文',
  viewCount: 1,
  likeCount: 0,
  commentCount: 0,
  collectCount: 0,
  shareCount: 0,
  status: 1,
  createdAt: '2026-10-16T10:00:00',
  tags: Array.from({ length: 6 }, (_, id) => ({ id, name: `标签${id}` }))
}
const archiveItem = (overrides: Partial<PostArchiveItem> = {}): PostArchiveItem => ({
  id: 1,
  title: '一篇笔记',
  category: '',
  createTime: '2026-10-16T10:00:00',
  updateTime: '2026-10-16T10:00:00',
  viewCount: 1,
  ...overrides
})
const page = (records: Post[], pages = 1) => ({
  code: 200,
  message: 'ok',
  data: { records, pages, total: records.length, size: 12, current: 1 }
})
beforeEach(() => {
  vi.resetAllMocks()
  vi.mocked(postApi.advancedSearch).mockResolvedValue(page([post]))
  vi.mocked(postApi.getPostList).mockResolvedValue(page([post]))
  vi.mocked(postApi.getArchives).mockResolvedValue({
    code: 200,
    message: 'ok',
    data: [archiveItem()]
  })
  vi.mocked(tagApi.getTagById).mockResolvedValue({
    code: 200,
    message: 'ok',
    data: { id: 1, name: '设计' }
  })
})
async function setup(component: Component, path: string, preview?: PagePreviewContext) {
  const pinia = createPinia()
  setActivePinia(pinia)
  useSiteStore().applySettings({
    authorName: '真实作者',
    authorBio: '真实介绍',
    authorAvatar: '/uploads/avatar.png'
  })
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/tag/:id', component: { template: '<div />' } },
      { path: '/:pathMatch(.*)*', component: { template: '<div />' } }
    ]
  })
  await router.push(path)
  const wrapper = mount(component, {
    global: { plugins: [pinia, router], provide: preview ? { [pagePreviewKey]: preview } : {} }
  })
  await flushPromises()
  return { wrapper, router }
}
describe('public reading pages', () => {
  it('searches a trimmed query and uses the shared article rows', async () => {
    const { wrapper, router } = await setup(Search, '/search')
    await wrapper.get('input[type="search"]').setValue('  Vue  ')
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(router.currentRoute.value.query.q).toBe('Vue')
    expect(wrapper.find('.article-list').exists()).toBe(true)
    expect(wrapper.get('a[href="/post/1"]').text()).toBe('一篇笔记')
  })
  it('marks an empty tag page as noindex while keeping it readable', async () => {
    // 空标签页可访问（作者可能刚建好标签就分享链接），但不该被搜索引擎收录。
    vi.mocked(postApi.advancedSearch).mockResolvedValue(page([], 1))
    await setup(TagDetail, '/tag/1')
    await flushPromises()
    expect(document.head.querySelector('meta[name="robots"]')?.getAttribute('content')).toBe(
      'noindex,follow'
    )
  })

  it('retains every tag link in shared tag results and appends older articles', async () => {
    vi.mocked(postApi.advancedSearch)
      .mockResolvedValueOnce(page([post], 2))
      .mockResolvedValueOnce(page([{ ...post, id: 2, title: '旧文章' }], 2))
    const { wrapper } = await setup(TagDetail, '/tag/1')
    expect(wrapper.findAll('.article-tags a')).toHaveLength(6)
    await wrapper.get('.load-more button').trigger('click')
    await flushPromises()
    expect(wrapper.findAll('.article-row')).toHaveLength(2)
  })
  it('clears the previous tag and its indexing signal before the next load settles', async () => {
    const { wrapper, router } = await setup(TagDetail, '/tag/1')
    let finish!: (value: ReturnType<typeof page>) => void
    vi.mocked(postApi.advancedSearch).mockReturnValueOnce(
      new Promise((resolve) => {
        finish = resolve
      })
    )
    vi.mocked(tagApi.getTagById).mockResolvedValueOnce({
      code: 200,
      message: 'ok',
      data: { id: 2, name: '新标签' }
    })
    await router.push('/tag/2')
    await flushPromises()
    expect(wrapper.get('[role="status"]').text()).toContain('正在加载标签')
    expect(wrapper.find('.article-row').exists()).toBe(false)
    expect(document.head.querySelector('meta[name="robots"]')?.getAttribute('content')).toBe(
      'noindex,follow'
    )
    finish(page([]))
    await flushPromises()
    expect(wrapper.get('h1').text()).toContain('新标签')
    expect(wrapper.text()).toContain('这个标签下还没有文章')
  })

  it('retries the failed append without stale errors, duplicate rows or a skipped page', async () => {
    vi.mocked(postApi.advancedSearch)
      .mockResolvedValueOnce(page([post], 2))
      .mockRejectedValueOnce(new Error('offline'))
      .mockResolvedValueOnce(page([post, { ...post, id: 2, title: '恢复后的文章' }], 2))
    const { wrapper } = await setup(TagDetail, '/tag/1')
    await wrapper.get('.load-more button').trigger('click')
    await flushPromises()
    expect(wrapper.get('[role="alert"]').text()).toContain('重试')
    expect(wrapper.findAll('.article-row')).toHaveLength(1)
    await wrapper.get('.load-more button').trigger('click')
    await flushPromises()
    expect(wrapper.find('[role="alert"]').exists()).toBe(false)
    expect(wrapper.findAll('.article-row')).toHaveLength(2)
    expect(wrapper.text()).toContain('恢复后的文章')
    expect(vi.mocked(postApi.advancedSearch).mock.calls.map(([params]) => params.pageNum)).toEqual([
      1, 2, 2
    ])
  })

  it('uses the preview tag rather than the enclosing route for every page', async () => {
    const tagId = ref('12')
    vi.mocked(postApi.advancedSearch).mockResolvedValueOnce(page([post], 2))
    const { wrapper } = await setup(TagDetail, '/preview', { id: 'tag', tagId, config: ref({}) })
    await wrapper.get('.load-more button').trigger('click')
    await flushPromises()
    expect(postApi.advancedSearch).toHaveBeenLastCalledWith({
      tagId: '12',
      pageNum: 2,
      pageSize: 12
    })
    tagId.value = '45'
    await flushPromises()
    expect(postApi.advancedSearch).toHaveBeenLastCalledWith({
      tagId: '45',
      pageNum: 1,
      pageSize: 12
    })
  })

  it('ignores an old append after another tag has been opened', async () => {
    let rejectOld!: (error: Error) => void
    vi.mocked(postApi.advancedSearch)
      .mockResolvedValueOnce(page([post], 2))
      .mockReturnValueOnce(
        new Promise((_, reject) => {
          rejectOld = reject
        })
      )
      .mockResolvedValueOnce(page([{ ...post, id: 3, title: '第二个标签的文章' }]))
    const { wrapper, router } = await setup(TagDetail, '/tag/1')
    await wrapper.get('.load-more button').trigger('click')
    await router.push('/tag/2')
    await flushPromises()
    rejectOld(new Error('offline'))
    await flushPromises()
    expect(wrapper.get('a[href="/post/3"]').text()).toBe('第二个标签的文章')
    expect(wrapper.find('[role="alert"]').exists()).toBe(false)
    expect(wrapper.find('.load-more').exists()).toBe(false)
  })

  it('retries a missing first tag page after a transient error', async () => {
    vi.mocked(tagApi.getTagById).mockRejectedValueOnce(new Error('offline'))
    const { wrapper } = await setup(TagDetail, '/tag/1')
    await wrapper.get('[role="alert"] button').trigger('click')
    await flushPromises()
    expect(wrapper.get('h1').text()).toContain('设计')
    expect(wrapper.find('[role="alert"]').exists()).toBe(false)
  })

  it('drops the previous pagination on search failure', async () => {
    vi.mocked(postApi.advancedSearch)
      .mockResolvedValueOnce(page([post], 3))
      .mockRejectedValueOnce(new Error('offline'))
    const { wrapper, router } = await setup(Search, '/search?q=first')
    await router.push('/search?q=second')
    await flushPromises()
    expect(wrapper.find('[role="alert"]').exists()).toBe(true)
    expect(wrapper.find('.pagination').exists()).toBe(false)
    await wrapper.get('[role="alert"] button').trigger('click')
    await flushPromises()
    expect(wrapper.get('a[href="/post/1"]').text()).toBe('一篇笔记')
  })

  it('renders every archive month from the single compact endpoint', async () => {
    vi.mocked(postApi.getArchives).mockResolvedValue({
      code: 200,
      message: 'ok',
      data: [
        archiveItem(),
        archiveItem({
          id: 2,
          title: '旧月份',
          category: '手记',
          createTime: '2025-03-01T09:00:00',
          updateTime: '2025-03-01T09:00:00'
        })
      ]
    })
    const { wrapper } = await setup(Archives, '/archives')
    // 后端按创建时间倒序返回，前端保持原序分组：最新月份的分组在前。
    const [firstGroup, secondGroup] = wrapper.findAll('.archive-group')
    expect(firstGroup?.find('a[href="/post/1"]').exists()).toBe(true)
    expect(secondGroup?.find('a[href="/post/2"]').exists()).toBe(true)
    expect(wrapper.findAll('.archive-group')).toHaveLength(2)
    expect(postApi.getArchives).toHaveBeenCalledTimes(1)
    expect(postApi.getPostList).not.toHaveBeenCalled()
  })
  it('keeps archive month and day on the publication calendar at a timezone boundary', async () => {
    vi.mocked(postApi.getArchives).mockResolvedValue({
      code: 200,
      message: 'ok',
      data: [archiveItem({ createTime: '2026-01-01T00:30:00+08:00' })]
    })
    const { wrapper } = await setup(Archives, '/archives')
    expect(wrapper.get('.archive-group h2').text()).toContain('2026年 01月')
    expect(wrapper.get('time').text()).toBe('01月01日')
  })
  it('makes the about page author-first with configured avatar and biography', async () => {
    const { wrapper } = await setup(About, '/about')
    expect(wrapper.get('h1').text()).toBe('真实作者')
    expect(wrapper.get('img').attributes('src')).toBe('/uploads/avatar.png')
    expect(wrapper.text()).toContain('真实介绍')
    expect(wrapper.text()).not.toContain('如何浏览')
  })
  it('offers a named search form on 404 and trims the submitted query', async () => {
    const { wrapper, router } = await setup(NotFound, '/missing')
    await wrapper.get('input[type="search"]').setValue('  笔记  ')
    await wrapper.get('form[role="search"]').trigger('submit')
    await flushPromises()
    expect(router.currentRoute.value.query.q).toBe('笔记')
  })
  it('drops a slow response that lands after a newer search has already rendered', async () => {
    let resolveOld: ((value: ReturnType<typeof page>) => void) | undefined
    const old = new Promise<ReturnType<typeof page>>((resolve) => {
      resolveOld = resolve
    })
    vi.mocked(postApi.advancedSearch)
      .mockReturnValueOnce(old)
      .mockResolvedValueOnce(page([{ ...post, id: 2, title: '新结果' }]))

    const { wrapper, router } = await setup(Search, '/search')
    await router.push('/search?q=old')
    await flushPromises()
    await router.push('/search?q=new')
    await flushPromises()
    expect(wrapper.get('a[href="/post/2"]').text()).toBe('新结果')

    // 先发的旧请求最后才返回：它不许覆盖已经渲染的新结果。
    resolveOld?.(page([{ ...post, id: 3, title: '旧结果' }]))
    await flushPromises()
    expect(wrapper.find('a[href="/post/3"]').exists()).toBe(false)
    expect(wrapper.get('a[href="/post/2"]').text()).toBe('新结果')
  })
})
