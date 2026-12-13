package com.selfblog.service.site.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.selfblog.entity.AlbumPhoto;
import com.selfblog.entity.PhotoAlbum;
import com.selfblog.mapper.AlbumPhotoMapper;
import com.selfblog.mapper.PhotoAlbumMapper;
import com.selfblog.vo.site.PhotoAlbumVO;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 公开列表仅查摘要；管理端需要照片明细，仍然一次性批量加载。 */
@DisplayName("PhotoAlbumServiceImpl（列表页批量照片加载）")
class PhotoAlbumServiceImplBatchTest {

    private static final LocalDateTime T = LocalDateTime.of(2026, 10, 1, 10, 0);

    private PhotoAlbumMapper albumMapper;
    private AlbumPhotoMapper photoMapper;
    private PhotoAlbumServiceImpl service;

    @BeforeAll
    static void initLambdaCache() {
        // 与 PhotoAlbumServiceImplCaptionTest 相同：LambdaQueryWrapper 的列名解析需要
        // MyBatis-Plus TableInfo lambda 缓存，纯 Mockito 单测里要手工初始化。
        MybatisConfiguration configuration = new MybatisConfiguration();
        GlobalConfigUtils.getGlobalConfig(configuration);
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(configuration, "album-batch-test");
        TableInfoHelper.initTableInfo(assistant, AlbumPhoto.class);
        TableInfoHelper.initTableInfo(assistant, PhotoAlbum.class);
    }

    @BeforeEach
    void setUp() {
        albumMapper = mock(PhotoAlbumMapper.class);
        photoMapper = mock(AlbumPhotoMapper.class);
        service = new PhotoAlbumServiceImpl(albumMapper, photoMapper, new BCryptPasswordEncoder());
    }

    private static PhotoAlbumMapper.Summary album(long id, Long coverPhotoId, int sortOrder, int isPrivate) {
        PhotoAlbumMapper.Summary album = new PhotoAlbumMapper.Summary();
        album.setId(id);
        album.setTitle("相册" + id);
        album.setIsPrivate(isPrivate);
        album.setCoverPhotoId(coverPhotoId);
        album.setSortOrder(sortOrder);
        album.setCreateTime(T);
        album.setIsDeleted(0);
        return album;
    }

    private static AlbumPhoto photo(long id, long albumId, int sortOrder) {
        AlbumPhoto photo = new AlbumPhoto();
        photo.setId(id);
        photo.setAlbumId(albumId);
        photo.setFilePath("x.webp");
        photo.setMimeType("image/webp");
        photo.setSortOrder(sortOrder);
        photo.setCreateTime(T);
        photo.setIsDeleted(0);
        return photo;
    }

    @Test
    @DisplayName("公开列表仅发一次摘要查询，无照片明细；私密相册不能暴露封面")
    void publicListUsesOnlySummaries() {
        var covered = album(1L, 3L, 0, 0);
        covered.setPhotoCount(36);
        var secret = album(2L, 5L, 1, 1);
        secret.setPhotoCount(2);
        var empty = album(3L, null, 2, 0);
        when(albumMapper.selectPublicSummaries()).thenReturn(List.of(covered, secret, empty));

        List<PhotoAlbumVO> albums = service.getPublicAlbums();

        assertEquals(3, albums.size());
        assertEquals(36, albums.get(0).getPhotoCount());
        assertEquals("/api/gallery/photos/3/image", albums.get(0).getCoverUrl());
        assertEquals(2, albums.get(1).getPhotoCount());
        assertTrue(albums.get(1).isLocked());
        assertNull(albums.get(1).getCoverUrl());
        assertEquals(0, albums.get(2).getPhotoCount());
        assertNull(albums.get(2).getCoverUrl());
        assertTrue(albums.stream().allMatch(item -> item.getPhotos().isEmpty()));

        verify(albumMapper).selectPublicSummaries();
        verify(photoMapper, never()).selectList(any());
    }

    @Test
    @DisplayName("管理端列表同样只查一次，且照片明细按相册分组返回")
    void adminAlbumsShareTheSameBatchedLoad() {
        PhotoAlbum pub = album(1L, 1L, 0, 0);
        PhotoAlbum secret = album(2L, 2L, 1, 1);
        when(albumMapper.selectList(any())).thenReturn(new ArrayList<>(List.of(pub, secret)));
        when(photoMapper.selectList(any())).thenReturn(new ArrayList<>(List.of(
                photo(1L, 1L, 0), photo(9L, 2L, 0))));

        List<PhotoAlbumVO> albums = service.getAdminAlbums();

        assertEquals(2, albums.size());
        assertEquals(1, albums.get(0).getPhotoCount());
        assertEquals("/api/gallery/photos/1/image", albums.get(0).getCoverUrl());
        assertEquals(1, albums.get(0).getPhotos().size());
        assertEquals(1L, albums.get(0).getPhotos().get(0).getId());

        assertTrue(albums.get(1).isPrivateAlbum());
        assertEquals(1, albums.get(1).getPhotoCount());
        // 管理端 includePhotos=true：照片明细按相册分组，互不串册。
        assertEquals(1, albums.get(1).getPhotos().size());
        assertEquals(9L, albums.get(1).getPhotos().get(0).getId());
        assertTrue(albums.get(1).getCoverUrl().startsWith("/api/gallery/photos/9/image"),
                "管理端封面规则不变：未命中 coverPhotoId 时取排序后第一张；私密相册会带访问令牌参数");
        verify(photoMapper, times(1)).selectList(any());
    }

    @Test
    @DisplayName("锁定相册的详情只查数量，不加载任何照片明细")
    void lockedDetailDoesNotReadPhotoRows() {
        when(albumMapper.selectById(4L)).thenReturn(album(4L, 8L, 0, 1));
        when(photoMapper.selectCount(any())).thenReturn(36L);
        PhotoAlbumVO locked = service.getPublicAlbum(4L, null);
        assertTrue(locked.isLocked());
        assertEquals(36, locked.getPhotoCount());
        assertNull(locked.getCoverUrl());
        assertTrue(locked.getPhotos().isEmpty());
        verify(photoMapper, never()).selectList(any());
    }

    @Test
    @DisplayName("没有任何相册时不再发起照片查询")
    void noAlbumsMeansNoPhotoQuery() {
        when(albumMapper.selectPublicSummaries()).thenReturn(List.of());

        List<PhotoAlbumVO> albums = service.getPublicAlbums();

        assertTrue(albums.isEmpty());
        verify(photoMapper, never()).selectList(any());
    }
}
