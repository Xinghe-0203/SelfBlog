package com.selfblog.service.site;

import com.selfblog.dto.site.AlbumForm;
import com.selfblog.vo.site.AlbumAccessVO;
import com.selfblog.vo.site.AlbumImage;
import com.selfblog.vo.site.PhotoAlbumVO;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

public interface PhotoAlbumService {
    List<PhotoAlbumVO> getPublicAlbums();
    List<PhotoAlbumVO> getAdminAlbums();
    PhotoAlbumVO getPublicAlbum(Long albumId, String accessToken);
    AlbumAccessVO unlock(Long albumId, String password);
    Long createAlbum(AlbumForm form);
    void updateAlbum(Long albumId, AlbumForm form);
    void deleteAlbum(Long albumId);
    List<PhotoAlbumVO> uploadPhotos(Long albumId, MultipartFile[] files);
    void deletePhoto(Long albumId, Long photoId);

    /**
     * 更新单张照片的图注（alt 文本）。{@code null} 或空白表示清除。
     *
     * <p>只改 caption，不动文件与排序；照片必须属于该相册，否则 404。</p>
     */
    void updatePhotoCaption(Long albumId, Long photoId, String caption);

    /**
     * 把某张照片设为相册封面。照片必须属于该相册（否则 404）。
     * 未设置封面时，展示逻辑一直回落到「第一张照片」。
     */
    void setCover(Long albumId, Long photoId);

    /** 清除自定义封面，回落到「第一张照片」。 */
    void clearCover(Long albumId);

    /**
     * 按给定顺序重排相册内的照片（{@code photoIds} 必须恰好是该相册<b>全部</b>照片的 ID）。
     *
     * <p>用「整份顺序」而不是「前移/后移单张」：后者需要客户端与服务器对同一份快照做增量，
     * 并发或漏发都会把顺序改成半截；整份顺序是幂等的，前端把当前列表调整后整份提交即可。</p>
     */
    void reorderPhotos(Long albumId, List<Long> photoIds);

    AlbumImage getImage(Long photoId, String accessToken);
}
