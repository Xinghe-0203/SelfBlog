import api from './index'
import { getVisitorId } from '@/utils/visitor'
import type { ApiResponse } from '@/types'
import type { PageResult } from './site'

export interface AnonymousLike {
  liked: boolean
  likeCount: number
}

export interface GuestComment {
  id: number
  postId: number
  postTitle?: string
  nickname: string
  content: string
  status: number
  createTime: string
  /** 父留言ID：空=顶层留言，有值=对某条留言的回复 */
  parentId?: number | null
  /** 是否站长的回复：1=作者回复（前端加作者徽标） */
  isAuthor?: number
  /** 顶层留言下的回复（后端按时间正序挂在父留言上） */
  replies?: GuestComment[]
}

export const publicInteractionApi = {
  getLikeStatus(postId: number): Promise<ApiResponse<AnonymousLike>> {
    return api.get(`/anonymous-likes/posts/${postId}`)
  },
  /**
   * `_noRetry`：点赞是**切换**操作而不是幂等写 —— 网络层重试一次，
   * 「失败」的请求其实已经生效，重放会把刚点的赞再翻回去。
   * 约定见 `constants/index.ts` 的 RETRYABLE_CODES 注释。
   */
  toggleLike(postId: number): Promise<ApiResponse<AnonymousLike>> {
    return api.post(`/anonymous-likes/posts/${postId}`, null, { _noRetry: true })
  },
  getComments(
    postId: number,
    params: { pageNum?: number; pageSize?: number }
  ): Promise<ApiResponse<PageResult<GuestComment>>> {
    return api.get(`/guest-comments/post/${postId}`, { params })
  },
  createComment(data: {
    postId: number
    nickname: string
    content: string
    /** 打开留言框那一刻的时间戳（epoch 毫秒）：后端据此拒绝「打开即提交」的脚本 */
    startedAt: number
    /** 蜜罐字段：真实用户永远留空，自动化脚本会按字段名填充 */
    website?: string
  }): Promise<ApiResponse<number>> {
    return api.post('/guest-comments', { ...data, visitorId: getVisitorId() })
  },
  getAdminComments(params: {
    pageNum?: number
    pageSize?: number
    status?: number
  }): Promise<ApiResponse<PageResult<GuestComment>>> {
    return api.get('/admin/guest-comments', { params })
  },
  updateCommentStatus(id: number, status: number): Promise<ApiResponse> {
    return api.patch(`/admin/guest-comments/${id}/status`, { status })
  },
  deleteComment(id: number): Promise<ApiResponse> {
    return api.delete(`/admin/guest-comments/${id}`)
  },
  /** 站长回复某条顶层留言（作者回复），返回新留言的 id */
  replyToComment(id: number, content: string): Promise<ApiResponse<number>> {
    return api.post(`/admin/guest-comments/${id}/reply`, { content })
  }
}
