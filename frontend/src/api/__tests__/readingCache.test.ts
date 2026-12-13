import { afterEach, describe, expect, it, vi } from 'vitest'
import { clearApiCache } from '@/utils/apiCache'
import { adminApi } from '../admin'
import { postApi } from '../post'
import { tagApi } from '../tag'

const api = vi.hoisted(() => ({
  get: vi.fn().mockResolvedValue({ code: 200 }),
  put: vi.fn().mockResolvedValue({ code: 200 }),
  delete: vi.fn().mockResolvedValue({ code: 200 })
}))
vi.mock('../index', () => ({ default: api }))

afterEach(() => {
  clearApiCache()
  vi.clearAllMocks()
})

describe('public reading cache', () => {
  it('distinguishes embedded delimiters but ignores parameter insertion order', async () => {
    await postApi.getPostList({ category: 'a|b', keyword: 'c' })
    await postApi.getPostList({ category: 'a', keyword: 'b|c' })
    await postApi.getPostList({ keyword: 'c', category: 'a|b' })
    expect(api.get).toHaveBeenCalledTimes(2)
  })

  it('refreshes tag names and article cards after a rename without evicting archives', async () => {
    const read = () =>
      Promise.all([tagApi.getTagList(), postApi.getPostList({}), postApi.getArchives()])
    await read()
    await adminApi.updateTag(12, { name: '更新标签' })
    await read()
    expect(api.get.mock.calls.map(([url]) => url)).toEqual([
      '/tag/list',
      '/post/list',
      '/post/archives',
      '/tag/list',
      '/post/list'
    ])
  })

  it('refreshes published counts after deletion and restoration', async () => {
    await tagApi.getTagsWithCounts()
    await adminApi.deletePost(12)
    await tagApi.getTagsWithCounts()
    await adminApi.restoreFromTrash(12)
    await tagApi.getTagsWithCounts()
    expect(api.get).toHaveBeenCalledTimes(3)
  })
})
