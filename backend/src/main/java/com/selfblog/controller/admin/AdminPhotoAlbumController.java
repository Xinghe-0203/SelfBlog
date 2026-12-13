package com.selfblog.controller.admin;

import com.selfblog.common.result.Result;
import com.selfblog.dto.site.AlbumForm;
import com.selfblog.dto.site.PhotoCaptionForm;
import com.selfblog.service.site.PhotoAlbumService;
import com.selfblog.vo.site.PhotoAlbumVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

@RestController
@RequestMapping("/admin/albums")
@PreAuthorize("hasRole('admin')")
@RequiredArgsConstructor
public class AdminPhotoAlbumController {
    private final PhotoAlbumService albumService;

    @GetMapping
    public Result<List<PhotoAlbumVO>> list() {
        return Result.success(albumService.getAdminAlbums());
    }

    @PostMapping
    public Result<Long> create(@Valid @org.springframework.web.bind.annotation.RequestBody AlbumForm form) {
        return Result.success(albumService.createAlbum(form));
    }

    @PutMapping("/{albumId}")
    public Result<Void> update(@PathVariable Long albumId, @Valid @org.springframework.web.bind.annotation.RequestBody AlbumForm form) {
        albumService.updateAlbum(albumId, form);
        return Result.success(null);
    }

    @DeleteMapping("/{albumId}")
    public Result<Void> delete(@PathVariable Long albumId) {
        albumService.deleteAlbum(albumId);
        return Result.success(null);
    }

    @PostMapping("/{albumId}/photos")
    public Result<List<PhotoAlbumVO>> upload(@PathVariable Long albumId, @RequestParam("files") MultipartFile[] files) {
        return Result.success(albumService.uploadPhotos(albumId, files));
    }

    @DeleteMapping("/{albumId}/photos/{photoId}")
    public Result<Void> deletePhoto(@PathVariable Long albumId, @PathVariable Long photoId) {
        albumService.deletePhoto(albumId, photoId);
        return Result.success(null);
    }

    /**
     * 更新单张照片的图注。AI 图片描述（E 块）生成的 alt/caption 经此落库。
     *
     * <p>body 允许为空对象：{@code {"caption": null}} 与 {@code {}} 都表示清除图注。</p>
     */
    @PutMapping("/{albumId}/photos/{photoId}")
    public Result<Void> updatePhotoCaption(@PathVariable Long albumId, @PathVariable Long photoId,
                                           @Valid @RequestBody(required = false) PhotoCaptionForm form) {
        albumService.updatePhotoCaption(albumId, photoId, form == null ? null : form.getCaption());
        return Result.success(null);
    }

    /**
     * 把某张照片设为相册封面。
     */
    @PutMapping("/{albumId}/cover/{photoId}")
    public Result<Void> setCover(@PathVariable Long albumId, @PathVariable Long photoId) {
        albumService.setCover(albumId, photoId);
        return Result.success(null);
    }

    /**
     * 清除自定义封面（回落到第一张照片）。
     */
    @DeleteMapping("/{albumId}/cover")
    public Result<Void> clearCover(@PathVariable Long albumId) {
        albumService.clearCover(albumId);
        return Result.success(null);
    }

    /**
     * 按整份顺序重排照片（body 必须恰好包含该相册全部照片的 ID）。
     */
    @PutMapping("/{albumId}/photos/order")
    public Result<Void> reorderPhotos(@PathVariable Long albumId,
                                      @Valid @RequestBody com.selfblog.dto.site.PhotoOrderForm form) {
        albumService.reorderPhotos(albumId, form.getPhotoIds());
        return Result.success(null);
    }
}
