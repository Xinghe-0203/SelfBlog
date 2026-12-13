import { ref, shallowRef } from 'vue'
import { useLatestRequest } from '@/composables/useLatestRequest'
import type { PaginatedResponse } from '@/types'

/**
 * 每次调用单独持有页码、结果快照和请求令牌。查询条件由调用方维护；
 * 只有最新一次请求能写回数据、结束加载或触发末页纠正。
 */
export function useAdminPage<T>(
  request: (page: number) => Promise<PaginatedResponse<T>>,
  failureMessage: (error: unknown) => string
) {
  const { begin } = useLatestRequest()
  const records = shallowRef<T[]>([])
  const page = ref(1)
  const pages = ref(1)
  const loading = ref(false)
  const error = ref('')

  async function reload(): Promise<void> {
    const isLatest = begin()
    loading.value = true
    error.value = ''
    try {
      const { data } = await request(page.value)
      if (!isLatest()) return
      pages.value = Math.max(1, data?.pages || 1)
      // 删除、恢复或批量处理后页数可能缩减，以服务端的页数为准。
      if (page.value > pages.value) {
        page.value = pages.value
        if (data?.total) return reload()
      }
      records.value = data?.records || []
    } catch (err) {
      if (!isLatest()) return
      records.value = []
      error.value = failureMessage(err)
    } finally {
      if (isLatest()) loading.value = false
    }
  }

  function changePage(next: number) {
    if (next < 1 || next > pages.value) return
    page.value = next
    return reload()
  }

  return { records, page, pages, loading, error, reload, changePage }
}
