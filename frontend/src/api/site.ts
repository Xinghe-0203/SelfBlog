import api from './index'
import type { ApiResponse, PaginatedData } from '@/types'
import type { SiteSettings } from '@/stores/site'
import { getVisitorId } from '@/utils/visitor'
import type { AxiosProgressEvent } from 'axios'

export interface VisitorSummary {
  totalVisitors: number
  todayVisitors: number
  totalPageViews: number
  todayPageViews: number
  articleViews: number
  daily: Array<{ date: string; visitors: number; pageViews: number }>
  topPages: Array<{ path: string; views: number }>
  /** 近 30 天的来源域名 Top 8（外部来源；直接访问/站内跳转不计） */
  topSources: Array<{ host: string; views: number }>
}

export interface VisitorRecord {
  id: number
  visitor: string
  network: string
  /** 来源域名；直接访问/站内跳转为空 */
  referrerHost?: string
  userAgent: string
  path: string
  referrer?: string
  time: string
}

/** 与 `PaginatedData`（types/common.ts）同一形状：后端分页统一是 { records, total, size, current, pages }。 */
export type PageResult<T> = PaginatedData<T>

export type SiteAssetKind = 'logo' | 'favicon' | 'avatar' | 'music' | 'background'

export interface SiteAssetUpload {
  url: string
  kind: SiteAssetKind
  size: number
  originalName: string
}

export const siteApi = {
  getPublicSettings(): Promise<ApiResponse<SiteSettings>> {
    return api.get('/site/public')
  },
  getSettings(): Promise<ApiResponse<SiteSettings>> {
    return api.get('/admin/site-settings')
  },
  updateSettings(data: Partial<SiteSettings>): Promise<ApiResponse<SiteSettings>> {
    return api.put('/admin/site-settings', data)
  },
  /**
   * 上传站点品牌资源（头像 / logo / favicon / 音乐 / 页面背景图）。
   * 与 /media/upload 不同：这条通道原样落盘，不会把图片重编码成 jpg。
   */
  uploadSiteAsset(
    kind: SiteAssetKind,
    file: File,
    onProgress?: (event: AxiosProgressEvent) => void
  ): Promise<ApiResponse<SiteAssetUpload>> {
    const formData = new FormData()
    formData.append('file', file)
    formData.append('kind', kind)
    return api.post('/admin/site-assets', formData, {
      headers: { 'Content-Type': 'multipart/form-data' },
      timeout: 120000,
      onUploadProgress: onProgress
    })
  },
  trackVisitor(path: string, referrer = ''): Promise<ApiResponse> {
    return api.post('/visitor/track', { visitorId: getVisitorId(), path, referrer })
  },
  getVisitorSummary(): Promise<ApiResponse<VisitorSummary>> {
    return api.get('/admin/visitors/summary')
  },
  getVisitorRecords(params: {
    pageNum?: number
    pageSize?: number
  }): Promise<ApiResponse<PageResult<VisitorRecord>>> {
    return api.get('/admin/visitors', { params })
  }
}
