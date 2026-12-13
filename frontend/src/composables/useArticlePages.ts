import { computed, onScopeDispose, ref } from 'vue'
import type { PaginatedResponse, Post } from '@/types'
import { useLatestRequest } from './useLatestRequest'

type ArticlePage = PaginatedResponse<Post>

/**
 * 首页、搜索、标签共用分页状态。路由替换和追加必须共用同一令牌：
 * 切换路由时，旧页的成功、失败、结束回调都不能改写新页。
 */
export function useArticlePages() {
  const posts = ref<Post[]>([])
  const loading = ref(false)
  const error = ref('')
  const currentPage = ref(1)
  const totalPages = ref(1)
  const total = ref(0)
  const hasMore = computed(() => currentPage.value < totalPages.value)
  const { begin } = useLatestRequest()
  onScopeDispose(begin)

  function clearPage() {
    posts.value = []
    currentPage.value = 1
    totalPages.value = 1
    total.value = 0
  }

  /** 清空搜索等无请求的切换也要让旧请求过期。 */
  function reset() {
    begin()
    clearPage()
    error.value = ''
    loading.value = false
  }

  async function load<T extends ArticlePage>(
    page: number,
    fetchPage: (page: number) => Promise<T>,
    options: { failure: string; append?: boolean; onLoaded?: (response: T) => void }
  ) {
    if (options.append && (loading.value || !hasMore.value || page !== currentPage.value + 1))
      return
    const isLatest = begin()
    if (!options.append) clearPage()
    loading.value = true
    error.value = ''
    try {
      const response = await fetchPage(page)
      if (!isLatest()) return
      const data = response.data
      const records = data?.records ?? []
      if (options.append && data?.total !== 0) {
        // 翻页期间发布新文章会让上一页末尾再次出现在本页。
        const existing = new Set(posts.value.map((post) => post.id))
        const additions = records.filter((post) => {
          if (existing.has(post.id)) return false
          existing.add(post.id)
          return true
        })
        posts.value = [...posts.value, ...additions]
      } else {
        posts.value = records
      }
      currentPage.value = page
      totalPages.value = Math.max(1, data?.pages ?? 1)
      total.value = data?.total ?? posts.value.length
      options.onLoaded?.(response)
    } catch {
      // 追加失败不推进页码，保留已读文章供原页重试。
      if (isLatest()) error.value = options.failure
    } finally {
      if (isLatest()) loading.value = false
    }
  }

  return { posts, loading, error, currentPage, totalPages, total, hasMore, load, reset }
}
