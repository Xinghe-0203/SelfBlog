import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import Visitors from '../Visitors.vue'
import { siteApi } from '@/api/site'

/**
 * 访客看板：最近 30 天的「来源网站」面板只展示外部来源域名（后端已把站内跳转与
 * 直接访问过滤成 null），这里钉住前端把它原样渲染、没有数据时给空状态。
 */
vi.mock('@/api/site', () => ({
  siteApi: { getVisitorSummary: vi.fn(), getVisitorRecords: vi.fn() }
}))
vi.mock('@/utils/toast', () => ({
  toast: { success: vi.fn(), warning: vi.fn(), error: vi.fn(), info: vi.fn() }
}))
enableAutoUnmount(afterEach)

const response = <T>(data: T) => ({ code: 200, message: 'ok', data })

function summaryWithSources(sources: Array<{ host: string; views: number }>) {
  return {
    totalVisitors: 10,
    todayVisitors: 2,
    totalPageViews: 30,
    todayPageViews: 5,
    articleViews: 12,
    daily: [],
    topPages: [],
    topSources: sources
  }
}

async function setup(sources: Array<{ host: string; views: number }>) {
  vi.mocked(siteApi.getVisitorSummary).mockResolvedValue(response(summaryWithSources(sources)))
  vi.mocked(siteApi.getVisitorRecords).mockResolvedValue(
    response({ records: [], total: 0, size: 20, current: 1, pages: 0 })
  )
  const wrapper = mount(Visitors, {
    global: { stubs: { teleport: true, transition: true } }
  })
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.resetAllMocks()
})

afterEach(() => {
  vi.restoreAllMocks()
})

describe('visitor sources panel', () => {
  it('renders the external hosts returned by the dashboard summary', async () => {
    const wrapper = await setup([
      { host: 'news.example.com', views: 7 },
      { host: 'www.blog.example.com', views: 2 }
    ])

    const sources = wrapper.get('[data-sources]')
    expect(sources.text()).toContain('news.example.com')
    expect(sources.text()).toContain('7')
    expect(sources.text()).toContain('www.blog.example.com')
    expect(sources.text()).toContain('2')
  })

  it('shows the empty state when there is no external referrer yet', async () => {
    const wrapper = await setup([])
    expect(wrapper.text()).toContain('暂无外部来源')
    expect(wrapper.find('[data-sources]').exists()).toBe(false)
  })
})

describe('访客分页', () => {
  it('翻页只加载记录，手动刷新才更新汇总', async () => {
    const wrapper = await setup([])
    const row = {
      id: 1,
      visitor: 'visitor',
      network: 'network',
      userAgent: 'browser',
      path: '/first',
      time: '2026-11-11 12:00:00'
    }
    const records = vi.mocked(siteApi.getVisitorRecords)
    records
      .mockResolvedValueOnce(
        response({ records: [row], total: 21, size: 20, current: 1, pages: 2 })
      )
      .mockResolvedValueOnce(
        response({
          records: [{ ...row, id: 2, path: '/second' }],
          total: 21,
          size: 20,
          current: 2,
          pages: 2
        })
      )
    await wrapper.get('.refresh').trigger('click')
    await flushPromises()
    expect(siteApi.getVisitorSummary).toHaveBeenCalledTimes(2)
    await wrapper.get('.pagination button:last-child').trigger('click')
    await flushPromises()
    expect(siteApi.getVisitorSummary).toHaveBeenCalledTimes(2)
    expect(records).toHaveBeenLastCalledWith({ pageNum: 2, pageSize: 20 })
    expect(wrapper.get('.path').text()).toBe('/second')
  })

  it('记录请求失败仍展示新汇总，重试成功清除提示', async () => {
    const wrapper = await setup([])
    vi.mocked(siteApi.getVisitorSummary).mockResolvedValueOnce(
      response(summaryWithSources([{ host: 'updated.example', views: 2 }]))
    )
    vi.mocked(siteApi.getVisitorRecords).mockRejectedValueOnce(new Error('offline'))
    await wrapper.get('.refresh').trigger('click')
    await flushPromises()
    expect(wrapper.get('[role="alert"]').text()).toContain('访客记录')
    expect(wrapper.get('[data-sources]').text()).toContain('updated.example')
    await wrapper.get('.refresh').trigger('click')
    await flushPromises()
    expect(wrapper.find('[role="alert"]').exists()).toBe(false)
  })
})
