package com.selfblog.service.post.impl;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.selfblog.common.exception.BusinessException;
import com.selfblog.entity.BlogPost;
import com.selfblog.service.post.BlogPostService;
import com.selfblog.service.post.PostQueryService;
import com.selfblog.service.post.PostTrashService;
import com.selfblog.vo.post.TrashPostVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 回收站的集成测试（真实 H2 + MyBatis + 事务）。
 *
 * <p>覆盖的核心是「删除那一刻被破坏的东西，恢复时全部放回」：五个计数、标签关联、
 * 评论/点赞/收藏的软删标记，以及彻底删除时连关联行一起物理消失。</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
@DisplayName("回收站")
class PostTrashServiceTest {

    private static final long AUTHOR = 940201L;

    @Autowired
    private PostTrashService postTrashService;
    @Autowired
    private BlogPostService blogPostService;
    @Autowired
    private PostQueryService postQueryService;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    @DisplayName("删除后出现在回收站：显示删除前的计数，行上的计数被清零，关联被软删")
    void deletedPostShowsUpInTrashWithOriginalCounters() {
        long postId = seedPublishedPost("要删的文章");
        long tagId = seedTag("标签甲-回收站");
        jdbc.update("INSERT INTO blog_post_tag(post_id, tag_id, is_deleted) VALUES (?, ?, 0)", postId, tagId);
        jdbc.update("INSERT INTO blog_comment(post_id, user_id, content, is_deleted) VALUES (?, 1, '一条评论', 0)", postId);
        jdbc.update("UPDATE blog_post SET view_count = 123, like_count = 4, comment_count = 1,"
                + " collect_count = 2, share_count = 3 WHERE id = ?", postId);

        blogPostService.deletePost(postId, AUTHOR, true);

        IPage<TrashPostVO> page = postTrashService.listTrash(null, 1, 10);
        TrashPostVO item = page.getRecords().stream()
                .filter(row -> row.getId().equals(postId)).findFirst().orElseThrow();
        assertEquals("要删的文章", item.getTitle());
        assertEquals(123L, item.getViewCount(), "列表要显示删除前的阅读量，而不是被清零的 0");
        assertEquals(4, item.getLikeCount());
        assertEquals(1, item.getCommentCount());
        assertEquals(2, item.getCollectCount());
        assertEquals(3, item.getShareCount());
        assertNotNull(item.getDeletedAt());
        assertEquals(AUTHOR, item.getDeletedBy());

        // 文章行本身：已删除、计数清零、新列（置顶/定时）与状态保持
        assertEquals(1, jdbc.queryForObject("SELECT is_deleted FROM blog_post WHERE id = ?", Integer.class, postId));
        assertEquals(0L, jdbc.queryForObject("SELECT view_count FROM blog_post WHERE id = ?", Long.class, postId));
        // 子行全部软删
        assertEquals(1, jdbc.queryForObject("SELECT is_deleted FROM blog_comment WHERE post_id = ?", Integer.class, postId));
        assertEquals(1, jdbc.queryForObject("SELECT is_deleted FROM blog_post_tag WHERE post_id = ?", Integer.class, postId));
    }

    @Test
    @DisplayName("恢复：状态/计数/标签/评论全部回来，快照行删除，公开接口可访问")
    void restoreBringsBackEverything() {
        long postId = seedPublishedPost("要恢复的文章");
        long tagId = seedTag("标签乙-回收站");
        jdbc.update("INSERT INTO blog_post_tag(post_id, tag_id, is_deleted) VALUES (?, ?, 0)", postId, tagId);
        jdbc.update("INSERT INTO blog_comment(post_id, user_id, content, is_deleted) VALUES (?, 1, '读者评论', 0)", postId);
        jdbc.update("UPDATE blog_post SET view_count = 50, like_count = 2, comment_count = 1,"
                + " collect_count = 0, share_count = 1, pinned_at = ? WHERE id = ?",
                java.time.LocalDateTime.now(), postId);

        blogPostService.deletePost(postId, AUTHOR, true);
        postTrashService.restore(postId, AUTHOR);

        BlogPost post = blogPostService.getById(postId);
        assertNotNull(post);
        assertEquals(1, post.getStatus());
        assertNull(post.getPinnedAt(), "恢复后一律不置顶，避免删过的文章突然跳回列表顶部");
        assertEquals(50L, post.getViewCount());
        assertEquals(2, post.getLikeCount());
        assertEquals(1, post.getCommentCount());
        assertEquals(1, post.getShareCount());
        assertEquals(0, jdbc.queryForObject("SELECT is_deleted FROM blog_comment WHERE post_id = ?", Integer.class, postId));
        assertEquals(0, jdbc.queryForObject("SELECT is_deleted FROM blog_post_tag WHERE post_id = ?", Integer.class, postId));
        assertEquals(0L, jdbc.queryForObject("SELECT COUNT(*) FROM post_trash_meta WHERE post_id = ?", Long.class, postId),
                "恢复成功后快照行应删除，同一篇文章可以再次删除");
        assertNotNull(postQueryService.getPublishedPostDetail(postId), "恢复后公开详情应可读");
    }

    @Test
    @DisplayName("删除 → 恢复 → 再删除：快照不会因主键冲突而丢失")
    void deleteRestoreDeleteAgainKeepsSnapshot() {
        long postId = seedPublishedPost("反复删的文章");
        jdbc.update("UPDATE blog_post SET view_count = 9 WHERE id = ?", postId);

        blogPostService.deletePost(postId, AUTHOR, true);
        postTrashService.restore(postId, AUTHOR);
        blogPostService.deletePost(postId, AUTHOR, true);

        TrashPostVO item = postTrashService.listTrash(null, 1, 10).getRecords().stream()
                .filter(row -> row.getId().equals(postId)).findFirst().orElseThrow();
        assertEquals(9L, item.getViewCount());
    }

    @Test
    @DisplayName("彻底删除：文章与全部关联行物理消失，且不影响别的文章")
    void purgeRemovesPostAndAllChildren() {
        long postId = seedPublishedPost("要彻底删的");
        long otherId = seedPublishedPost("留着不动的");
        jdbc.update("INSERT INTO blog_comment(post_id, user_id, content, is_deleted) VALUES (?, 1, '评论', 0)", postId);
        jdbc.update("INSERT INTO post_revision(post_id, revision_no, title, content, content_hash)"
                + " VALUES (?, 1, '旧标题', '旧正文', ?)", postId, "hash".repeat(16));
        jdbc.update("INSERT INTO guest_comment(post_id, visitor_hash, nickname, content) VALUES (?, 'vh', '路人', '访客评论')", postId);

        blogPostService.deletePost(postId, AUTHOR, true);
        postTrashService.purge(postId, AUTHOR);

        assertEquals(0L, jdbc.queryForObject("SELECT COUNT(*) FROM blog_post WHERE id = ?", Long.class, postId));
        assertEquals(0L, jdbc.queryForObject("SELECT COUNT(*) FROM blog_comment WHERE post_id = ?", Long.class, postId));
        assertEquals(0L, jdbc.queryForObject("SELECT COUNT(*) FROM post_revision WHERE post_id = ?", Long.class, postId));
        assertEquals(0L, jdbc.queryForObject("SELECT COUNT(*) FROM guest_comment WHERE post_id = ?", Long.class, postId));
        assertEquals(0L, jdbc.queryForObject("SELECT COUNT(*) FROM post_trash_meta WHERE post_id = ?", Long.class, postId));
        // 别的文章不受影响
        assertEquals(1L, jdbc.queryForObject("SELECT COUNT(*) FROM blog_post WHERE id = ?", Long.class, otherId));
    }

    @Test
    @DisplayName("恢复/彻底删除只对回收站里的文章生效（404）")
    void restoreAndPurgeRequireATrashedPost() {
        long liveId = seedPublishedPost("没删的文章");
        assertThrows404(() -> postTrashService.restore(liveId, AUTHOR));
        assertThrows404(() -> postTrashService.purge(liveId, AUTHOR));
        assertThrows404(() -> postTrashService.restore(999999L, AUTHOR));
        assertThrows404(() -> postTrashService.purge(999999L, AUTHOR));
    }

    @Test
    @DisplayName("本功能上线前就删掉的文章（没有快照）也能恢复，只是计数保持被清零后的值")
    void legacyDeletedPostWithoutSnapshotCanStillBeRestored() {
        jdbc.update("INSERT INTO blog_post(user_id, title, content, status, view_count, is_deleted)"
                + " VALUES (?, '老早删的', '正文', 1, 0, 1)", AUTHOR);
        long postId = jdbc.queryForObject("SELECT MAX(id) FROM blog_post WHERE user_id = ?", Long.class, AUTHOR);

        postTrashService.restore(postId, AUTHOR);

        assertEquals(0, jdbc.queryForObject("SELECT is_deleted FROM blog_post WHERE id = ?", Integer.class, postId));
        assertTrue(postTrashService.listTrash(null, 1, 10).getRecords().stream()
                .noneMatch(row -> row.getId().equals(postId)));
    }

    @Test
    @DisplayName("管理员删除同样留底（不能只覆盖作者自删那条路径）")
    void adminDeleteAlsoRecordsSnapshot() {
        long postId = seedPublishedPost("管理员删的");
        jdbc.update("UPDATE blog_post SET view_count = 77 WHERE id = ?", postId);

        blogPostService.adminDeletePost(postId, 940299L);

        TrashPostVO item = postTrashService.listTrash(null, 1, 10).getRecords().stream()
                .filter(row -> row.getId().equals(postId)).findFirst().orElseThrow();
        assertEquals(77L, item.getViewCount());
        assertEquals(940299L, item.getDeletedBy());
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    private void assertThrows404(org.junit.jupiter.api.function.Executable executable) {
        BusinessException error = assertThrows(BusinessException.class, executable);
        assertEquals(404, error.getCode());
    }

    private long seedPublishedPost(String title) {
        jdbc.update("INSERT INTO blog_post(user_id, title, content, status, view_count, is_deleted)"
                + " VALUES (?, ?, '正文', 1, 0, 0)", AUTHOR, title);
        return jdbc.queryForObject("SELECT MAX(id) FROM blog_post WHERE user_id = ? AND title = ?",
                Long.class, AUTHOR, title);
    }

    private long seedTag(String name) {
        jdbc.update("INSERT INTO blog_tag(name, post_count, is_deleted) VALUES (?, 0, 0)", name);
        return jdbc.queryForObject("SELECT MAX(id) FROM blog_tag WHERE name = ?", Long.class, name);
    }
}
