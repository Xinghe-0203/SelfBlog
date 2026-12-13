package com.selfblog.service.site.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.selfblog.common.exception.BusinessException;
import com.selfblog.service.site.PhotoAlbumService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 回归：相册的磁盘文件与数据库事务保持一致。
 *
 * <p>旧实现把物理删除/写入夹在事务中间：</p>
 * <ul>
 *   <li>删相册/删照片时<b>先删文件再改行</b>——事务回滚后，行还在而文件已经没了，
 *       读者打开相册只会看到「照片文件不存在」；</li>
 *   <li>批量上传在一个事务里，后面某张校验失败会让前面已落盘的文件全部成为孤儿
 *       （行回滚了，字节还在磁盘上，每次失败的批量都白占空间）。</li>
 * </ul>
 *
 * <p>现在：物理删除推迟到事务提交之后，本批新写入的文件在回滚时清理。
 * {@code MediaServiceImpl} 早就是这样做并配有测试（C3/C4），相册服务补齐同一契约。
 * 用真实的 {@link TransactionTemplate} 驱动提交与回滚，断言的是磁盘上的真实文件。
 * 刻意不加 {@code @Transactional}：测试事务会把 {@code afterCommit} 全部吞掉。</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DisplayName("相册文件与数据库事务的一致性")
class PhotoAlbumServiceImplFileLifecycleTest {

    private static final String GALLERY_DIR_NAME = "target/album-file-lifecycle-test";
    private static final Path GALLERY_ROOT = Paths.get(System.getProperty("user.dir")).resolve(GALLERY_DIR_NAME);
    private static final LocalDateTime T = LocalDateTime.of(2026, 12, 12, 9, 0);

    private static final long ALBUM_ID = 881200L;
    private static final long PHOTO_ID = 881201L;

    @DynamicPropertySource
    static void galleryProperties(DynamicPropertyRegistry registry) {
        registry.add("upload.gallery-path", () -> GALLERY_DIR_NAME);
    }

    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper json;
    @Autowired
    PhotoAlbumService albumService;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    PlatformTransactionManager transactionManager;

    private TransactionTemplate template;
    private Path photoFile;

    @BeforeEach
    void seed() throws IOException {
        template = new TransactionTemplate(transactionManager);
        cleanUp();
        deleteTree();

        photoFile = Files.createDirectories(GALLERY_ROOT).resolve("seeded.png");
        Files.write(photoFile, pngBytes());
        jdbc.update("INSERT INTO photo_album(id,title,description,is_private,cover_photo_id,sort_order,create_time,update_time,is_deleted)"
                + " VALUES(?,?,?,0,?,0,?,?,0)", ALBUM_ID, "文件生命周期", "seed", PHOTO_ID, T, T);
        jdbc.update("INSERT INTO album_photo(id,album_id,file_path,mime_type,sort_order,create_time,is_deleted)"
                + " VALUES(?,?,?,?,0,?,0)", PHOTO_ID, ALBUM_ID, photoFile.toAbsolutePath().toString(), "image/png", T);
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM album_photo WHERE album_id = ?", ALBUM_ID);
        jdbc.update("DELETE FROM photo_album WHERE id = ?", ALBUM_ID);
        deleteTree();
    }

    @Test
    @DisplayName("外层事务回滚时，删相册不得删文件：行与文件都必须保留")
    void rolledBackAlbumDeleteKeepsBothTheFileAndTheRows() {
        template.execute(status -> {
            albumService.deleteAlbum(ALBUM_ID);
            status.setRollbackOnly();
            return null;
        });

        assertTrue(Files.exists(photoFile), "事务回滚后文件不得被删除——旧实现在改行之前就把文件删掉了");
        assertEquals(0, isDeletedOf("photo_album", ALBUM_ID), "回滚后相册行必须保持原样");
        assertEquals(0, isDeletedOf("album_photo", PHOTO_ID), "回滚后照片行必须保持原样");
    }

    @Test
    @DisplayName("提交前文件仍在，提交之后行与文件一起消失")
    void committedAlbumDeleteRemovesFilesOnlyAfterCommit() {
        template.execute(status -> {
            albumService.deleteAlbum(ALBUM_ID);
            assertTrue(Files.exists(photoFile), "事务尚未提交，文件必须还在磁盘上");
            return null;
        });

        assertEquals(1, isDeletedOf("photo_album", ALBUM_ID), "提交后相册行必须逻辑删除");
        assertEquals(1, isDeletedOf("album_photo", PHOTO_ID), "提交后照片行必须逻辑删除");
        assertFalse(Files.exists(photoFile), "提交后磁盘文件必须被清理");
    }

    @Test
    @DisplayName("删照片同样等到提交后才删文件；回滚则两者都保留")
    void photoDeletionFollowsTheTransactionOutcome() {
        template.execute(status -> {
            albumService.deletePhoto(ALBUM_ID, PHOTO_ID);
            status.setRollbackOnly();
            return null;
        });
        assertTrue(Files.exists(photoFile), "回滚后文件必须保留");
        assertEquals(0, isDeletedOf("album_photo", PHOTO_ID));

        template.execute(status -> {
            albumService.deletePhoto(ALBUM_ID, PHOTO_ID);
            return null;
        });
        assertFalse(Files.exists(photoFile), "提交后文件必须被清理");
        assertEquals(1, isDeletedOf("album_photo", PHOTO_ID));
    }

    @Test
    @DisplayName("批量上传中途失败：本批已落盘的文件不得成为孤儿，行也不得残留")
    void failedBatchUploadLeavesNoOrphanFiles() {
        MockMultipartFile good = new MockMultipartFile("files", "ok.png", "image/png", pngBytes());
        MockMultipartFile bad = new MockMultipartFile(
                "files", "bad.png", "image/png", "this-is-not-a-png-at-all".getBytes());

        BusinessException exception = assertThrows(BusinessException.class,
                () -> albumService.uploadPhotos(ALBUM_ID, new MockMultipartFile[]{good, bad}));

        assertEquals(400, exception.getCode());
        assertEquals(1, galleryFileCount(), "失败批次里第一张已经落盘，回滚后必须被回收；只剩种子文件");
        assertEquals(1, activePhotoCount(), "不得残留本批的照片行；只剩种子行");
    }

    @Test
    @DisplayName("批量上传全部成功：每张都保留")
    void successfulBatchKeepsEveryFile() {
        MockMultipartFile first = new MockMultipartFile("files", "a.png", "image/png", pngBytes());
        MockMultipartFile second = new MockMultipartFile("files", "b.png", "image/png", pngBytes());

        var result = albumService.uploadPhotos(ALBUM_ID, new MockMultipartFile[]{first, second});

        assertEquals(1, result.size());
        assertEquals(3, galleryFileCount(), "种子 1 张 + 本批 2 张");
        assertEquals(3, activePhotoCount());
    }

    @Test
    @DisplayName("设置封面：只接受属于该相册的照片；清除后回落到第一张")
    void coverSelectionAndFallback() {
        long second = seedPhotoRow(881202L, 1);
        albumService.setCover(ALBUM_ID, second);
        assertEquals(second, jdbc.queryForObject(
                "SELECT cover_photo_id FROM photo_album WHERE id = ?", Long.class, ALBUM_ID));

        // 别的相册的照片 → 404（不能把 A 相册的照片设成 B 相册封面）
        long otherAlbum = 881210L;
        jdbc.update("INSERT INTO photo_album(id,title,is_private,sort_order,create_time,update_time,is_deleted)"
                + " VALUES(?,?,0,0,?,?,0)", otherAlbum, "别的相册", T, T);
        long foreignPhoto = seedPhotoRow(otherAlbum, 0, 881211L);
        try {
            assertEquals(404, assertThrows(BusinessException.class,
                    () -> albumService.setCover(ALBUM_ID, foreignPhoto)).getCode());
        } finally {
            jdbc.update("DELETE FROM album_photo WHERE album_id = ?", otherAlbum);
            jdbc.update("DELETE FROM photo_album WHERE id = ?", otherAlbum);
        }

        albumService.clearCover(ALBUM_ID);
        assertNull(jdbc.queryForObject(
                "SELECT cover_photo_id FROM photo_album WHERE id = ?", Long.class, ALBUM_ID));
        var album = albumService.getAdminAlbums().stream()
                .filter(item -> item.getId().equals(ALBUM_ID)).findFirst().orElseThrow();
        assertNotNull(album.getCoverUrl(), "清除封面后要回落到第一张照片，而不是没有封面");
        assertTrue(album.getCoverUrl().contains("/api/gallery/photos/" + PHOTO_ID + "/image"));
    }

    @Test
    @DisplayName("重排照片：整份顺序落库；漏项或多项一律 400")
    void reorderWritesTheWholeOrderAndRejectsPartialLists() {
        long second = seedPhotoRow(881203L, 5);
        long third = seedPhotoRow(881204L, 6);

        albumService.reorderPhotos(ALBUM_ID, List.of(third, PHOTO_ID, second));

        assertEquals(1, sortOrderOf(third));
        assertEquals(2, sortOrderOf(PHOTO_ID));
        assertEquals(3, sortOrderOf(second));
        var album = albumService.getAdminAlbums().stream()
                .filter(item -> item.getId().equals(ALBUM_ID)).findFirst().orElseThrow();
        assertEquals(List.of(third, PHOTO_ID, second),
                album.getPhotos().stream().map(item -> item.getId()).toList(),
                "展示顺序必须与提交的顺序一致");

        assertEquals(400, assertThrows(BusinessException.class,
                () -> albumService.reorderPhotos(ALBUM_ID, List.of(third))).getCode(),
                "漏项必须拒绝（半截顺序会把相册顺序改成别的样子）");
        assertEquals(400, assertThrows(BusinessException.class,
                () -> albumService.reorderPhotos(ALBUM_ID, List.of(third, PHOTO_ID, second, 999999L))).getCode(),
                "多项必须拒绝");
    }

    @Test
    @DisplayName("清除封面后再上传：沿用第一张，且在有空档的已有顺序之后追加")
    void uploadAppendsWithoutChangingAutomaticCover() throws Exception {
        long second = seedPhotoRow(881230L, 9);
        albumService.clearCover(ALBUM_ID);
        var response = mvc.perform(multipart("/admin/albums/{id}/photos", ALBUM_ID)
                        .file(new MockMultipartFile("files", "new.png", "image/png", pngBytes()))
                        .with(user("editor").roles("admin")))
                .andExpect(status().isOk()).andReturn().getResponse();
        JsonNode album = json.readTree(response.getContentAsByteArray()).path("data").get(0);
        assertEquals(second, album.path("photos").get(1).path("id").asLong());
        assertEquals(10, album.path("photos").get(2).path("sortOrder").asInt());
        assertEquals("/api/gallery/photos/" + PHOTO_ID + "/image", album.path("coverUrl").asText());
        assertNull(jdbc.queryForObject("SELECT cover_photo_id FROM photo_album WHERE id = ?", Long.class, ALBUM_ID));
    }

    @Test
    @DisplayName("删除最后一张照片，数据库不能保留已删除封面的引用")
    void lastPhotoDeletionClearsStoredCover() {
        albumService.deletePhoto(ALBUM_ID, PHOTO_ID);
        assertNull(jdbc.queryForObject("SELECT cover_photo_id FROM photo_album WHERE id = ?", Long.class, ALBUM_ID));
    }

    @Test
    @DisplayName("密码相册仅管理端上传结果提供可用图片，访客列表及详情均只返回计数")
    void privateAlbumKeepsPublicResponsesLockedAndAdminUploadUsable() throws Exception {
        jdbc.update("UPDATE photo_album SET is_private = 1 WHERE id = ?", ALBUM_ID);
        var uploaded = mvc.perform(multipart("/admin/albums/{id}/photos", ALBUM_ID)
                        .file(new MockMultipartFile("files", "new.png", "image/png", pngBytes()))
                        .with(user("editor").roles("admin")))
                .andExpect(status().isOk()).andReturn().getResponse();
        JsonNode album = json.readTree(uploaded.getContentAsByteArray()).path("data").get(0);
        String image = album.path("photos").get(1).path("imageUrl").asText();
        assertTrue(image.contains("?token="), "上传返回值应与管理员列表一样可直接预览");
        mvc.perform(get(image.substring("/api".length())))
                .andExpect(status().isOk()).andExpect(content().bytes(pngBytes()));
        JsonNode detail = json.readTree(mvc.perform(get("/gallery/albums/{id}", ALBUM_ID))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray()).path("data");
        for (JsonNode locked : List.of(publicSummary(), detail)) {
            assertTrue(locked.path("locked").asBoolean());
            assertEquals(2, locked.path("photoCount").asInt());
            assertFalse(locked.hasNonNull("coverUrl"));
            assertTrue(locked.path("photos").isArray() && locked.path("photos").isEmpty());
        }
    }

    @Test
    @DisplayName("公开摘要与详情的封面、计数一致，忽略删除照片并对相同排序、时间按 ID 排序")
    void publicSummaryMatchesDetailAndFallsBackWhenTheChosenCoverIsGone() throws Exception {
        long second = seedPhotoRow(881240L, 2);
        long third = seedPhotoRow(881241L, 2);
        albumService.setCover(ALBUM_ID, third);
        assertEquals(3, publicSummary().path("photoCount").asInt());
        assertEquals("/api/gallery/photos/" + third + "/image", publicSummary().path("coverUrl").asText());
        jdbc.update("UPDATE album_photo SET is_deleted = 1 WHERE id = ?", PHOTO_ID);
        jdbc.update("UPDATE photo_album SET cover_photo_id = ? WHERE id = ?", PHOTO_ID, ALBUM_ID);
        var summary = publicSummary();
        assertEquals(2, summary.path("photoCount").asInt());
        assertEquals("/api/gallery/photos/" + second + "/image", summary.path("coverUrl").asText());
        assertEquals(albumService.getPublicAlbum(ALBUM_ID, null).getCoverUrl(), summary.path("coverUrl").asText());
        assertTrue(summary.path("photos").isArray() && summary.path("photos").isEmpty());
        jdbc.update("UPDATE album_photo SET is_deleted = 1 WHERE album_id = ?", ALBUM_ID);
        assertEquals(0, publicSummary().path("photoCount").asInt());
        assertFalse(publicSummary().hasNonNull("coverUrl"));
    }

    private JsonNode publicSummary() throws Exception {
        var response = mvc.perform(get("/gallery/albums")).andExpect(status().isOk()).andReturn().getResponse();
        for (JsonNode album : json.readTree(response.getContentAsByteArray()).path("data")) {
            if (album.path("id").asLong() == ALBUM_ID) return album;
        }
        throw new AssertionError("公开相册列表缺少种子相册");
    }

    // ------------------------------------------------------------------

    private long seedPhotoRow(long id, int sortOrder) {
        return seedPhotoRow(ALBUM_ID, sortOrder, id);
    }

    private long seedPhotoRow(long albumId, int sortOrder, long id) {
        jdbc.update("INSERT INTO album_photo(id,album_id,file_path,mime_type,sort_order,create_time,is_deleted)"
                + " VALUES(?,?,?,?,?,?,0)",
                id, albumId, photoFile.toAbsolutePath().toString(), "image/png", sortOrder, T);
        return id;
    }

    private int sortOrderOf(long photoId) {
        Integer value = jdbc.queryForObject(
                "SELECT sort_order FROM album_photo WHERE id = ?", Integer.class, photoId);
        return value == null ? -1 : value;
    }

    private int isDeletedOf(String table, long id) {
        Integer value = jdbc.queryForObject("SELECT is_deleted FROM " + table + " WHERE id = ?", Integer.class, id);
        return value == null ? -1 : value;
    }

    private int activePhotoCount() {
        Integer value = jdbc.queryForObject(
                "SELECT COUNT(*) FROM album_photo WHERE album_id = ? AND is_deleted = 0", Integer.class, ALBUM_ID);
        return value == null ? -1 : value;
    }

    private long galleryFileCount() {
        try (Stream<Path> walk = Files.walk(GALLERY_ROOT)) {
            return walk.filter(Files::isRegularFile).count();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static byte[] pngBytes() {
        BufferedImage image = new BufferedImage(32, 24, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            ImageIO.write(image, "png", out);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        byte[] bytes = out.toByteArray();
        assertNotNull(bytes);
        assertTrue(bytes.length > 12);
        return bytes;
    }

    private static void deleteTree() {
        if (Files.notExists(GALLERY_ROOT)) return;
        try (Stream<Path> walk = Files.walk(GALLERY_ROOT)) {
            List<Path> paths = walk.sorted((a, b) -> b.getNameCount() - a.getNameCount()).toList();
            for (Path path : paths) {
                Files.deleteIfExists(path);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
