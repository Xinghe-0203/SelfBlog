import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import { ref, type Ref } from 'vue'
import { pagePreviewKey } from '@/composables/usePageConfig'
import type { PageConfig } from '@/types/page'
import { usePagesStore } from '@/stores/pages'
import Home from '../Home.vue'
import { postApi } from '@/api/post'
import { tagApi } from '@/api/tag'
import {
  resolveSidebarOrder,
  SIDEBAR_ORDER_VALUES,
  useSiteStore,
  type SiteSettings
} from '@/stores/site'
import type { Post, TagWithCount } from '@/types'

vi.mock('@/api/post', () => ({ postApi: { getPostList: vi.fn(), getRandomPost: vi.fn() } }))
vi.mock('@/api/tag', () => ({ tagApi: { getTagsWithCounts: vi.fn() } }))
enableAutoUnmount(afterEach)
const post: Post = {
  id: 1,
  title: '测试文章',
  content: '正文',
  viewCount: 1,
  likeCount: 0,
  commentCount: 0,
  collectCount: 0,
  shareCount: 0,
  status: 1,
  createdAt: '2026-10-16T10:00:00'
}
const page = (posts: Post[]) => ({
  code: 200,
  message: 'ok',
  data: { records: posts, total: 2, pages: 2, size: 9, current: 1 }
})
beforeEach(() => {
  vi.resetAllMocks()
  vi.mocked(postApi.getPostList).mockResolvedValue(page([post]))
  vi.mocked(tagApi.getTagsWithCounts).mockResolvedValue({ code: 200, message: 'ok', data: [] })
})
async function setup(path = '/', settings: Partial<SiteSettings> = {}, preview?: Ref<PageConfig>) {
  const pinia = createPinia()
  setActivePinia(pinia)
  useSiteStore().applySettings({
    siteTitle: 'Brand',
    siteDescription: '我想认真记录的事情',
    authorName: '真实作者',
    authorBio: '来自站点设置的介绍',
    ...settings
  })
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: '/:pathMatch(.*)*', component: { template: '<div />' } }]
  })
  await router.push(path)
  const wrapper = mount(Home, {
    global: {
      plugins: [pinia, router],
      provide: preview ? { [pagePreviewKey as symbol]: { id: 'home', config: preview } } : {}
    }
  })
  await flushPromises()
  return { wrapper, router }
}

describe('home spatial introduction and article list', () => {
  it('offers a path back from a stale page without dropping the selected sort', async () => {
    vi.mocked(postApi.getPostList).mockResolvedValueOnce(page([]))
    const { wrapper, router } = await setup('/?page=8&sort=hot')
    expect(wrapper.text()).not.toContain('还没有发布文章')
    await wrapper.get('.state-panel button').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.query).toEqual({ sort: 'hot' })
    expect(wrapper.findAll('.article-row')).toHaveLength(1)
  })

  it('uses the landscape only without a cover and avoids repeating the first thumbnail', async () => {
    const empty = await setup()
    expect(empty.wrapper.find('.intro-decor').exists()).toBe(true)
    vi.mocked(postApi.getPostList).mockResolvedValue(
      page([{ ...post, coverImage: '/uploads/a.jpg' }])
    )
    const { wrapper } = await setup()
    expect(wrapper.find('.intro-decor').exists()).toBe(false)
    expect(wrapper.findAll('img[src="/uploads/a.jpg"]')).toHaveLength(1)
    const minimal = await setup('/', { homeHeroStyle: 'minimal' })
    expect(minimal.wrapper.get('.row-cover img').attributes('src')).toBe('/uploads/a.jpg')
  })

  it('keeps the newest date when an older post is pinned or a reader changes pages', async () => {
    vi.mocked(postApi.getPostList).mockResolvedValueOnce(
      page([
        { ...post, pinnedAt: '2026-11-16' },
        { ...post, id: 2, createTime: '2026-11-03T08:00:00' }
      ])
    )
    const { wrapper, router } = await setup()
    expect(wrapper.get('.intro-stats').text()).toContain('2026年11月03日')
    await router.push('/?page=2')
    await flushPromises()
    expect(wrapper.get('.intro-stats').text()).toContain('2026年11月03日')
  })

  it('jumps to a random published post and ignores a failed pick', async () => {
    vi.mocked(postApi.getRandomPost).mockResolvedValue({
      code: 200,
      message: 'ok',
      data: { id: 42, title: '随机的一篇' }
    })
    const { wrapper, router } = await setup()

    await wrapper.get('[data-action="random-post"]').trigger('click')
    await flushPromises()
    expect(postApi.getRandomPost).toHaveBeenCalledTimes(1)
    // 路由是 catch-all 占位：能断言 push 的目标路径
    expect(router.currentRoute.value.fullPath).toBe('/post/42')

    // 取不到（例如全站还没有已发布文章）时只提示，不跳转
    vi.mocked(postApi.getRandomPost).mockRejectedValueOnce(new Error('empty'))
    const before = router.currentRoute.value.fullPath
    await wrapper.get('[data-action="random-post"]').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.fullPath).toBe(before)
  })

  it('uses the configured introduction rather than a duplicate brand heading', async () => {
    const { wrapper } = await setup()
    expect(wrapper.get('h1').text()).toBe('我想认真记录的事情')
    expect(wrapper.text()).toContain('真实作者')
    expect(wrapper.text()).toContain('来自站点设置的介绍')
    expect(wrapper.find('.featured-cover').exists()).toBe(false)
    expect(wrapper.findAll('.article-row')).toHaveLength(1)
  })

  it('keeps the first successful batch cover stable across pagination', async () => {
    vi.mocked(postApi.getPostList)
      .mockResolvedValueOnce(page([post, { ...post, id: 2, coverImage: '/uploads/first.jpg' }]))
      .mockResolvedValueOnce(page([{ ...post, coverImage: '/uploads/later.jpg' }]))
    const { wrapper, router } = await setup()
    expect(wrapper.get('.intro-visual img').attributes('src')).toBe('/uploads/first.jpg')
    await router.push('/?page=2')
    await flushPromises()
    expect(wrapper.get('.intro-visual img').attributes('src')).toBe('/uploads/first.jpg')
    expect(postApi.getPostList).toHaveBeenLastCalledWith({
      pageNum: 2,
      pageSize: 9,
      sort: 'latest'
    })
  })

  it('uses a neutral hero after a failed cover without switching on later pages', async () => {
    vi.mocked(postApi.getPostList).mockResolvedValue(
      page([{ ...post, coverImage: '/uploads/broken.jpg' }])
    )
    const { wrapper, router } = await setup()
    // The cover panel paints its own grey backdrop, so a broken image must remove
    // the whole panel rather than leaving a 43%-wide empty rectangle behind.
    expect(wrapper.find('.intro-visual').exists()).toBe(true)
    await wrapper.get('.intro-visual img').trigger('error')
    await flushPromises()
    expect(wrapper.find('.intro-visual').exists()).toBe(false)
    expect(wrapper.find('.intro-visual img').exists()).toBe(false)
    await router.push('/?page=2')
    await flushPromises()
    expect(wrapper.find('.intro-visual').exists()).toBe(false)
  })

  it('allows retry after an initial failure and captures that successful cover', async () => {
    vi.mocked(postApi.getPostList)
      .mockRejectedValueOnce(new Error('offline'))
      .mockResolvedValueOnce(page([{ ...post, coverImage: '/uploads/retry.jpg' }]))
    const { wrapper } = await setup('/?page=2')
    await wrapper.get('[role="alert"] button').trigger('click')
    await flushPromises()
    expect(wrapper.get('.intro-visual img').attributes('src')).toBe('/uploads/retry.jpg')
  })

  it('marks the error panel with the shared state-panel--error modifier', async () => {
    // 与其他页面的错误面板保持同一视觉语义（其余页面均带该修饰类）
    vi.mocked(postApi.getPostList).mockRejectedValue(new Error('offline'))
    const { wrapper } = await setup()
    const alert = wrapper.get('[role="alert"]')
    expect(alert.classes()).toContain('state-panel')
    expect(alert.classes()).toContain('state-panel--error')
  })
})

describe('resolveSidebarOrder', () => {
  it('passes the default order and every whitelisted permutation through unchanged', () => {
    // 默认值 = 现有模板顺序；六个合法排列逐一原样返回。
    expect(resolveSidebarOrder('author-tags-archive')).toBe('author-tags-archive')
    for (const order of SIDEBAR_ORDER_VALUES) {
      expect(resolveSidebarOrder(order)).toBe(order)
    }
  })

  it('falls back to the current template order on junk, empty or missing input', () => {
    expect(resolveSidebarOrder('author-tags')).toBe('author-tags-archive')
    expect(resolveSidebarOrder('author/tags/archive')).toBe('author-tags-archive')
    expect(resolveSidebarOrder('')).toBe('author-tags-archive')
    expect(resolveSidebarOrder(undefined)).toBe('author-tags-archive')
    // 与 pickEnum 同一条归一化规则：前后空白不影响判定
    expect(resolveSidebarOrder(' archive-tags-author ')).toBe('archive-tags-author')
  })
})

describe('home article sorting', () => {
  it('requests just one page when both sort and page change, including history navigation', async () => {
    const { router, wrapper } = await setup('/?page=2')
    await wrapper.findAll('.sort-switch button')[1]?.trigger('click')
    await flushPromises()
    expect(postApi.getPostList).toHaveBeenCalledTimes(2)
    expect(postApi.getPostList).toHaveBeenLastCalledWith({ pageNum: 1, pageSize: 9, sort: 'hot' })
    await router.push('/?page=2')
    await flushPromises()
    expect(postApi.getPostList).toHaveBeenCalledTimes(3)
    expect(postApi.getPostList).toHaveBeenLastCalledWith({
      pageNum: 2,
      pageSize: 9,
      sort: 'latest'
    })
  })

  it('switches the list to the chosen sort and keeps it in the URL', async () => {
    const { wrapper, router } = await setup()
    expect(postApi.getPostList).toHaveBeenLastCalledWith({
      pageNum: 1,
      pageSize: 9,
      sort: 'latest'
    })

    await wrapper.findAll('.sort-switch button')[1]?.trigger('click')
    await flushPromises()

    expect(router.currentRoute.value.query.sort).toBe('hot')
    expect(postApi.getPostList).toHaveBeenLastCalledWith({
      pageNum: 1,
      pageSize: 9,
      sort: 'hot'
    })
    // 当前档在 DOM 上标出来（aria-checked 供读屏念出「已选中」）。
    const radios = wrapper.findAll('.sort-switch button')
    expect(radios[1]?.attributes('aria-checked')).toBe('true')
    expect(radios[0]?.attributes('aria-checked')).toBe('false')
  })

  it('keeps only the selected option in the tab order and supports arrow keys', async () => {
    const { wrapper, router } = await setup()
    const buttons = wrapper.findAll('.sort-switch button')
    // roving tabindex：未选中的两枚不进 Tab 序
    expect(buttons[0]?.attributes('tabindex')).toBe('0')
    expect(buttons[1]?.attributes('tabindex')).toBe('-1')
    expect(buttons[2]?.attributes('tabindex')).toBe('-1')

    await wrapper.get('.sort-switch').trigger('keydown', { key: 'ArrowRight' })
    await flushPromises()
    expect(router.currentRoute.value.query.sort).toBe('hot')
    expect(wrapper.findAll('.sort-switch button')[1]?.attributes('aria-checked')).toBe('true')

    // 循环：从末项再往右回到首项
    await wrapper.get('.sort-switch').trigger('keydown', { key: 'End' })
    await flushPromises()
    expect(router.currentRoute.value.query.sort).toBe('essence')
    await wrapper.get('.sort-switch').trigger('keydown', { key: 'ArrowRight' })
    await flushPromises()
    expect(router.currentRoute.value.query.sort).toBeUndefined()
  })

  it('falls back to the newest-first order on an unsupported sort value', async () => {
    const { wrapper } = await setup('/?sort=nonsense')
    await flushPromises()
    expect(postApi.getPostList).toHaveBeenLastCalledWith({
      pageNum: 1,
      pageSize: 9,
      sort: 'latest'
    })
    expect(wrapper.findAll('.sort-switch button')[0]?.attributes('aria-checked')).toBe('true')
  })
})

describe('home sidebar ordering', () => {
  it('previews home-only copy as plain text and leaves the published store untouched', async () => {
    vi.mocked(tagApi.getTagsWithCounts).mockResolvedValue({
      code: 200,
      message: 'ok',
      data: [{ id: 2, name: '写作', postCount: 1 }]
    })
    const preview = ref<PageConfig>({
      text: {
        authorRole: '主理人',
        authorBio: '<b>写作笔记</b>',
        aboutLabel: '我的故事',
        tagsTitle: '主题',
        allTagsLabel: '更多主题',
        archiveLabel: '旧日手记'
      }
    })
    const { wrapper } = await setup('/', {}, preview)
    expect(wrapper.get('.author-role').text()).toBe('主理人')
    expect(wrapper.get('.author-card > p').text()).toBe('<b>写作笔记</b>')
    expect(wrapper.find('.author-card b').exists()).toBe(false)
    expect(wrapper.get('.intro-description').text()).toBe('来自站点设置的介绍')
    expect(wrapper.get('a[href="/about"]').text()).toBe('我的故事')
    expect(wrapper.get('.sidebar-tags').element.previousElementSibling?.textContent).toContain(
      '主题'
    )
    expect(wrapper.get('a[href="/tags"]').text()).toBe('更多主题')
    expect(wrapper.get('a[href="/archives"]').text()).toBe('旧日手记')
    preview.value = { text: { authorBio: '', aboutLabel: ' ' } }
    await flushPromises()
    expect(wrapper.find('.author-card > p').exists()).toBe(false)
    expect(wrapper.get('a[href="/about"]').text()).toBe('关于作者')
    expect(usePagesStore().pages.home).toBeUndefined()
  })

  it('updates a published empty-state message without replacing the about route', async () => {
    vi.mocked(postApi.getPostList).mockResolvedValueOnce(page([]))
    const { wrapper } = await setup()
    expect(wrapper.get('.state-panel p').text()).toBe('这里还没有发布文章。')
    usePagesStore().pages.home = {
      id: 'home',
      config: { text: { empty: '第一篇还在写。', aboutLabel: '认识我' } }
    }
    await flushPromises()
    expect(wrapper.get('.state-panel p').text()).toBe('第一篇还在写。')
    expect(wrapper.get('.state-panel a[href="/about"]').text()).toBe('认识我')
  })

  it('counts all published tags, limits the sidebar to twelve and skips empty tags', async () => {
    const tags = Array.from({ length: 14 }, (_, id) => ({ id, name: '主题' + id, postCount: id }))
    vi.mocked(tagApi.getTagsWithCounts).mockResolvedValue({ code: 200, message: 'ok', data: tags })
    const { wrapper } = await setup()
    const counts = wrapper.findAllComponents({ name: 'CountUp' })
    expect(counts[1]?.props('value')).toBe(13)
    expect(wrapper.findAll('.sidebar-tags a')).toHaveLength(12)
    expect(wrapper.find('a[href="/tag/0"]').exists()).toBe(false)
  })

  const withTags: TagWithCount[] = [
    { id: 3, name: '前端', postCount: 4 },
    { id: 4, name: '随笔', postCount: 3 }
  ]
  type HomeWrapper = Awaited<ReturnType<typeof setup>>['wrapper']

  /** 侧栏里渲染出来的模块，按 DOM 顺序给出 id（author / tags / archive）。 */
  function blockOrder(wrapper: HomeWrapper): string[] {
    return wrapper.findAll('.home-sidebar > *').map((node) => {
      if (node.classes().includes('author-card')) return 'author'
      if (node.classes().includes('archive-callout')) return 'archive'
      return 'tags'
    })
  }

  it('keeps the default template order (author, tags, archive)', async () => {
    vi.mocked(tagApi.getTagsWithCounts).mockResolvedValue({
      code: 200,
      message: 'ok',
      data: withTags
    })
    const { wrapper } = await setup()
    expect(blockOrder(wrapper)).toEqual(['author', 'tags', 'archive'])
  })

  it('reorders the same three blocks when a non-default order is configured', async () => {
    vi.mocked(tagApi.getTagsWithCounts).mockResolvedValue({
      code: 200,
      message: 'ok',
      data: withTags
    })
    const { wrapper } = await setup('/', { homeSidebarOrder: 'archive-tags-author' })
    expect(blockOrder(wrapper)).toEqual(['archive', 'tags', 'author'])
  })

  it('still honours each block visibility condition in any order', async () => {
    // 默认 mock 的标签列表为空：即使 tags 排在最前，空标签块也不渲染，
    // 其余两块按配置顺序出现（showModule 条件原样生效）。
    const { wrapper } = await setup('/', { homeSidebarOrder: 'tags-archive-author' })
    expect(blockOrder(wrapper)).toEqual(['archive', 'author'])
  })
})
