import api from './index'
import type { ApiResponse } from '@/types'

export interface AlbumPhoto {
  id: number
  imageUrl: string
  caption?: string
  sortOrder: number
}

export interface PhotoAlbum {
  id: number
  title: string
  description?: string
  privateAlbum: boolean
  locked: boolean
  coverUrl?: string
  photoCount: number
  sortOrder: number
  createTime: string
  photos?: AlbumPhoto[]
}

export interface AlbumForm {
  title: string
  description: string
  privateAlbum: boolean
  password: string
  sortOrder: number
}

export const galleryApi = {
  getAlbums(): Promise<ApiResponse<PhotoAlbum[]>> {
    return api.get('/gallery/albums')
  },
  getAlbum(id: number, token?: string): Promise<ApiResponse<PhotoAlbum>> {
    return api.get(`/gallery/albums/${id}`, { params: token ? { token } : undefined })
  },
  unlock(id: number, password: string): Promise<ApiResponse<{ accessToken: string }>> {
    return api.post(`/gallery/albums/${id}/unlock`, { password })
  },
  getAdminAlbums(): Promise<ApiResponse<PhotoAlbum[]>> {
    return api.get('/admin/albums')
  },
  createAlbum(data: AlbumForm): Promise<ApiResponse<number>> {
    return api.post('/admin/albums', data)
  },
  updateAlbum(id: number, data: AlbumForm): Promise<ApiResponse> {
    return api.put(`/admin/albums/${id}`, data)
  },
  deleteAlbum(id: number): Promise<ApiResponse> {
    return api.delete(`/admin/albums/${id}`)
  },
  uploadPhotos(id: number, files: File[]): Promise<ApiResponse<PhotoAlbum[]>> {
    const body = new FormData()
    files.forEach((file) => body.append('files', file))
    return api.post(`/admin/albums/${id}/photos`, body, {
      headers: { 'Content-Type': 'multipart/form-data' }
    })
  },
  deletePhoto(albumId: number, photoId: number): Promise<ApiResponse> {
    return api.delete(`/admin/albums/${albumId}/photos/${photoId}`)
  },
  /**
   * 更新单张照片的图注（alt 文本）。传 `null` 或空串表示清除。
   *
   * <p>E 块（AI 图片描述）生成的 caption 经此落库——在此之前 `album_photo.caption`
   * 列虽存在却没有任何写入路径，生成结果只能停在浏览器草稿里。</p>
   */
  updatePhotoCaption(
    albumId: number,
    photoId: number,
    caption: string | null
  ): Promise<ApiResponse> {
    return api.put(`/admin/albums/${albumId}/photos/${photoId}`, { caption })
  },

  /** 把某张照片设为相册封面。 */
  setCover(albumId: number, photoId: number): Promise<ApiResponse> {
    return api.put(`/admin/albums/${albumId}/cover/${photoId}`)
  },

  /** 清除自定义封面，展示回落到第一张照片。 */
  clearCover(albumId: number): Promise<ApiResponse> {
    return api.delete(`/admin/albums/${albumId}/cover`)
  },

  /**
   * 重排相册照片：提交**整份顺序**（必须恰好包含该相册全部照片的 ID）。
   * 整份提交是幂等的；前移/后移只是前端把当前列表调整好再整份交给后端。
   */
  reorderPhotos(albumId: number, photoIds: number[]): Promise<ApiResponse> {
    return api.put(`/admin/albums/${albumId}/photos/order`, { photoIds })
  }
}
