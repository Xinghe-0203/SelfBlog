/**
 * 文章相关类型定义
 */

import type { ID, PaginationParams } from './common'
import type { Tag } from './tag'

/**
 * 文章状态
 *
 * 与后端 `PostStatus` 对齐：0=待审核（此前前端文案叫「草稿」），1=已发布，2=已驳回（此前叫
 * 「已隐藏」），3=定时发布中。3 是新增值：文章已保存但还没到发布时间，公开列表里看不到，
 * 作者/管理员能看到，也可以「立即发布」取消等待。
 */
export type PostStatus = 0 | 1 | 2 | 3

/** 文章排序方式 */
export type PostSortBy = 'latest' | 'hottest' | 'recommended'

/**
 * 文章基础信息 —— 字段以后端 PostListResponse / PostDetailResponse 为准：
 * 作者信息是 userId/username/nickname/avatar，时间是 createTime/updateTime，
 * 封面是 coverImage。后端没有 author* / createdAt / updatedAt / timeAgo / isLiked
 * 等字段，别给它们留位置。
 */
export interface Post {
  id: number
  title: string
  content: string
  summary?: string
  coverImage?: string
  /**
   * 遗留别名（后端不下发）：views/Home.vue 仍把它当封面兜底读取。
   * 那份兜底删掉后，这个字段一并删除。
   */
  coverUrl?: string
  category?: string
  userId?: number
  avatar?: string
  nickname?: string
  username?: string
  viewCount: number
  likeCount: number
  commentCount: number
  collectCount: number
  /** 后端 PostListResponse 确实下发 shareCount */
  shareCount: number
  status: PostStatus
  tags?: Tag[]
  tagNames?: string[]
  tagIds?: number[]
  /**
   * 遗留别名（后端不下发，一律读 `createTime`）：views/Home.vue 仍兜底读取。
   * 那份兜底删掉后，这个字段一并删除。
   */
  createdAt?: string
  createTime?: string
  updateTime?: string
  /** 置顶时间；有值表示这篇被置顶（「最新」列表里排在最前，多篇置顶按此时间倒序） */
  pinnedAt?: string
  /** 定时发布时间；仅 status=3 时有值 */
  scheduledAt?: string
}

/** 归档条目：公开归档接口返回的精简文章行，按创建时间倒序 */
export interface PostArchiveItem {
  id: number
  title: string
  category: string
  createTime: string
  updateTime: string
  viewCount: number
}

/** 相关阅读条目：公开相关接口返回的精简文章行，按相关度排序（最多 5 条） */
export interface RelatedPostItem {
  id: number
  title: string
  summary: string
  coverUrl: string
  createTime: string
}

/** 创建文章请求 */
export interface CreatePostRequest {
  title: string
  content: string
  summary?: string
  coverImage?: string
  tagIds?: number[]
  tagNames?: string[]
  topicIds?: number[]
  /** 是否置顶（只有管理员生效；不传表示保持现状） */
  pinned?: boolean
  /** 定时发布时间（ISO-8601）；传了就是「定时发布」而不是立即发布 */
  scheduledAt?: string
  topicId?: number
  status?: PostStatus
}

/** 更新文章请求 */
export type UpdatePostRequest = Partial<CreatePostRequest>

/** 文章修订：某次保存之前的内容快照（列表不带 content，单条详情才带） */
export interface PostRevision {
  id: number
  postId: number
  /** 该文章内的第几条修订，越大越新 */
  revisionNo: number
  title: string
  summary?: string
  category?: string
  coverUrl?: string
  topicIds?: number[]
  tagIds?: number[]
  contentHash?: string
  charCount?: number
  createdBy?: number
  createTime?: string
  /** 仅单条详情接口返回正文 */
  content?: string
}

/** 「随便看看」随机一文：只带跳转所需的两个字段 */
export interface RandomPostItem {
  id: number
  title: string
}

/** 回收站条目：已软删除的文章（五个计数是删除前的原值） */
export interface TrashPost {
  id: number
  userId?: number
  title: string
  summary?: string
  coverUrl?: string
  category?: string
  status?: PostStatus
  topicIds?: string
  createTime?: string
  deletedAt?: string
  deletedBy?: number
  viewCount?: number
  likeCount?: number
  commentCount?: number
  collectCount?: number
  shareCount?: number
}

/** 文章列表参数 */
export interface PostListParams extends PaginationParams {
  tagId?: ID
  category?: string
  sortBy?: PostSortBy
  sort?: string
  keyword?: string
  userId?: number
  status?: number
}

/** 文章搜索参数 */
export interface PostSearchParams extends PaginationParams {
  keyword?: string
  tagId?: ID
}

/** 草稿 */
export interface Draft {
  id: number
  draftId?: number
  title: string
  content: string
  summary?: string
  coverImage?: string
  tagIds?: number[]
  tags?: Tag[]
  topicId?: number
  postId?: number
  category?: string
  createTime?: string
  updateTime?: string
  createdAt: string
  updatedAt: string
}

/** 文章媒体 */
export interface PostMedia {
  id: number
  postId: number
  mediaId: number
  mediaType: string
  mediaUrl: string
  sortOrder: number
}
