/**
 * 管理后台接口
 */

import api from './index'
import { invalidateApiCache } from '@/utils/apiCache'
import type {
  ApiResponse,
  PaginatedResponse,
  AdminPostListParams,
  Post,
  Tag,
  CreateTagRequest,
  UpdateTagRequest,
  TrashPost
} from '@/types'

/**
 * 管理后台接口（文章 / 标签管理）。
 *
 * 用户、举报、审核、评论等管理面不在前端暴露 —— 后端保留这些端点作为
 * 管理员 API 面，前端不提供对应页面。
 */
export const adminApi = {
  /**
   * 获取文章列表
   */
  getPostList(params: AdminPostListParams): Promise<PaginatedResponse<Post>> {
    return api.get('/admin/post/list', { params })
  },

  /**
   * 删除文章（软删除，文章会进回收站，可在回收站里恢复）
   */
  deletePost(postId: number | string): Promise<ApiResponse> {
    return api
      .delete<unknown, ApiResponse>(`/admin/post/${postId}`)
      .finally(() => invalidateApiCache('post:', 'tag:'))
  },

  /**
   * 置顶 / 取消置顶。只有管理员可以改首页「最新」列表的展示顺序。
   */
  pinPost(postId: number | string, pinned: boolean): Promise<ApiResponse> {
    return api
      .put<unknown, ApiResponse>(`/admin/post/${postId}/pin`, { pinned })
      .finally(() => invalidateApiCache('post:'))
  },

  // ==================== 回收站 ====================

  /**
   * 回收站列表（已软删除的文章），按删除时间倒序。
   */
  getTrashList(params: {
    pageNum?: number
    pageSize?: number
    keyword?: string
  }): Promise<PaginatedResponse<TrashPost>> {
    return api.get('/admin/post/trash', { params })
  },

  /**
   * 从回收站恢复文章（互动计数、标签、评论/点赞/收藏原样放回）。
   */
  restoreFromTrash(postId: number | string): Promise<ApiResponse> {
    return api
      .put<unknown, ApiResponse>(`/admin/post/trash/${postId}/restore`)
      .finally(() => invalidateApiCache('post:', 'tag:'))
  },

  /**
   * 彻底删除回收站里的文章：物理删除，不可恢复。
   */
  purgeFromTrash(postId: number | string): Promise<ApiResponse> {
    return api
      .delete<unknown, ApiResponse>(`/admin/post/trash/${postId}`)
      .finally(() => invalidateApiCache('post:'))
  },

  // Tag management
  getTagList(params: { pageNum?: number; pageSize?: number }): Promise<PaginatedResponse<Tag>> {
    return api.get('/admin/tag/list', { params })
  },

  createTag(data: CreateTagRequest): Promise<ApiResponse<Tag>> {
    return api
      .post<unknown, ApiResponse<Tag>>('/admin/tag', data)
      .finally(() => invalidateApiCache('tag:', 'post:list'))
  },

  updateTag(id: number | string, data: UpdateTagRequest): Promise<ApiResponse<Tag>> {
    return api
      .put<unknown, ApiResponse<Tag>>(`/admin/tag/${id}`, data)
      .finally(() => invalidateApiCache('tag:', 'post:list'))
  },

  deleteTag(id: number | string): Promise<ApiResponse> {
    return api
      .delete<unknown, ApiResponse>(`/admin/tag/${id}`)
      .finally(() => invalidateApiCache('tag:', 'post:list'))
  }
}
