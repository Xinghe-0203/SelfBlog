package com.selfblog.service.post.impl;

import com.selfblog.common.exception.BusinessException;
import com.selfblog.config.cache.CaffeineCacheConfig;
import com.selfblog.dto.post.PostCreateRequest;
import com.selfblog.service.post.BlogPostService;
import com.selfblog.service.post.PostRevisionService;
import com.selfblog.vo.post.PostDetailResponse;
import com.selfblog.vo.post.PostRevisionVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cache.CacheManager;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 修订历史的集成测试（真实 H2 + MyBatis + 事务）。
 *
 * <p>抓住四件事：① 每次真正的内容修改都存下「改之前」的样子；② 没有实质变化的保存不产生修订；
 * ③ 只保留最近 {@link PostRevisionService#KEEP_PER_POST} 条；④ 恢复修订本身也可以撤销。</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
@DisplayName("修订历史")
class PostRevisionServiceTest {

    private static final long AUTHOR = 940301L;

    @Autowired
    private PostRevisionService postRevisionService;
    @Autowired
    private BlogPostService blogPostService;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private CacheManager caches;

    @Test
    @DisplayName("修改正文：存下修改前的内容；连续修改各自成一条，新的在前")
    void everyContentChangeSnapshotsThePreviousState() {
        Long postId = createPost("标题", "第一版");
        updateContent(postId, "标题", "第二版");

        List<PostRevisionVO> revisions = postRevisionService.listRevisions(postId);
        assertEquals(1, revisions.size());
        assertEquals(1, revisions.get(0).getRevisionNo());
        assertEquals("第一版", postRevisionService.getRevision(postId, revisions.get(0).getId()).getContent());

        updateContent(postId, "标题", "第三版");
        revisions = postRevisionService.listRevisions(postId);
        assertEquals(2, revisions.size());
        assertEquals(2, revisions.get(0).getRevisionNo(), "新的在前");
        assertEquals("标题", revisions.get(0).getTitle());
        PostRevisionVO newest = postRevisionService.getRevision(postId, revisions.get(0).getId());
        assertEquals("第二版", newest.getContent(), "刚存的这条是「第二版」被改掉时的样子");
        assertNotNull(newest.getContentHash());
        assertTrue(newest.getCharCount() > 0);
    }

    @Test
    @DisplayName("没有实质变化的保存不产生修订（避免「点一次保存多一条」）")
    void unchangedSaveDoesNotCreateRevision() {
        Long postId = createPost("标题", "内容不变");
        updateContent(postId, "标题", "内容不变");
        assertEquals(0, postRevisionService.listRevisions(postId).size());

        // 再改点别的（分类）也算变化
        PostCreateRequest request = request(postId, "标题", "内容不变");
        request.setCategory("新分类");
        blogPostService.updatePost(request, AUTHOR, true);
        assertEquals(1, postRevisionService.listRevisions(postId).size());
    }

    @Test
    @DisplayName("只保留最近 N 条修订，更旧的被淘汰")
    void keepsOnlyTheMostRecentRevisions() {
        Long postId = createPost("标题", "第0版");
        int extra = PostRevisionService.KEEP_PER_POST + 3;
        for (int version = 1; version <= extra; version++) {
            updateContent(postId, "标题", "第" + version + "版");
        }
        List<PostRevisionVO> revisions = postRevisionService.listRevisions(postId);
        assertEquals(PostRevisionService.KEEP_PER_POST, revisions.size());
        assertEquals(extra, revisions.get(0).getRevisionNo(), "编号继续递增，只淘汰最旧的");
        assertEquals(extra - PostRevisionService.KEEP_PER_POST + 1, revisions.get(revisions.size() - 1).getRevisionNo(),
                "留下的最旧一条是第 extra - 30 + 1 号");
    }

    @Test
    @DisplayName("恢复到某条修订：正文回来，且恢复动作本身也进入历史")
    void restoringARevisionIsItselfUndoable() {
        Long postId = createPost("标题", "原始内容");
        updateContent(postId, "标题", "后来的内容");
        long firstRevisionId = postRevisionService.listRevisions(postId).get(0).getId();

        PostDetailResponse restored = blogPostService.restoreRevision(postId, firstRevisionId, AUTHOR, true);
        assertEquals("原始内容", restored.getContent());

        List<PostRevisionVO> revisions = postRevisionService.listRevisions(postId);
        assertEquals(2, revisions.size(), "恢复前应把「后来的内容」也存一条");
        PostRevisionVO newest = postRevisionService.getRevision(postId, revisions.get(0).getId());
        assertEquals("后来的内容", newest.getContent());
    }

    @Test
    @DisplayName("列表不带正文；单条详情带正文；删除后从列表消失")
    void listOmitsContentAndDeleteRemovesRevision() {
        Long postId = createPost("标题", "第一版");
        updateContent(postId, "标题", "第二版");

        PostRevisionVO listed = postRevisionService.listRevisions(postId).get(0);
        assertNull(listed.getContent(), "列表不返回正文（30 条正文可能有几 MB）");
        assertNotNull(postRevisionService.getRevision(postId, listed.getId()).getContent());

        postRevisionService.deleteRevision(postId, listed.getId());
        assertFalse(postRevisionService.listRevisions(postId).stream()
                .anyMatch(item -> item.getId().equals(listed.getId())));
    }

    @Test
    @DisplayName("修订必须属于该文章：跨文章访问按 404 处理")
    void revisionMustBelongToThePost() {
        Long first = createPost("第一篇", "甲");
        Long second = createPost("第二篇", "乙");
        updateContent(first, "第一篇", "甲2");
        long revisionOfFirst = postRevisionService.listRevisions(first).get(0).getId();

        assertThrows404(() -> postRevisionService.getRevision(second, revisionOfFirst));
        assertThrows404(() -> postRevisionService.deleteRevision(second, revisionOfFirst));
        assertThrows404(() -> blogPostService.restoreRevision(second, revisionOfFirst, AUTHOR, true));
    }

    @Test
    @DisplayName("定时/未发布文章同样记录修订（与状态无关）")
    void scheduledPostsAlsoGetRevisions() {
        PostCreateRequest request = new PostCreateRequest();
        request.setTitle("定时稿");
        request.setContent("第一版");
        request.setScheduledAt(java.time.LocalDateTime.now().plusDays(1).toString());
        Long postId = blogPostService.createPost(request, AUTHOR, true);
        assertEquals(1L, jdbc.queryForObject("SELECT COUNT(*) FROM blog_post WHERE id = ? AND status = 3", Long.class, postId));

        updateContent(postId, "定时稿", "第二版");
        assertEquals(1, postRevisionService.listRevisions(postId).size());
    }

    @Test
    @DisplayName("只清空标签也记修订，并可恢复原关联")
    void clearingOnlyTagsCanBeUndone() {
        PostCreateRequest original = request(null, "标题", "正文");
        original.setTagNames(List.of("修订标签"));
        Long id = blogPostService.createPost(original, AUTHOR, true);
        PostCreateRequest clear = request(id, "标题", "正文");
        clear.setTagIds(List.of());
        blogPostService.updatePost(clear, AUTHOR, true);

        List<PostRevisionVO> history = postRevisionService.listRevisions(id);
        assertEquals(1, history.size());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM blog_post_tag WHERE post_id = ? AND is_deleted = 0", Integer.class, id));
        var tags = caches.getCache(CaffeineCacheConfig.CATEGORY_CACHE);
        assertNotNull(tags);
        tags.put("tagsByPost:" + id, List.of()); // A reader has cached the current tag-less version.
        PostDetailResponse restored = blogPostService.restoreRevision(id, history.get(0).getId(), AUTHOR, true);
        assertEquals(List.of("修订标签"), restored.getTags().stream().map(PostDetailResponse.TagVO::getName).toList());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM blog_post_tag WHERE post_id = ? AND is_deleted = 0", Integer.class, id));
    }

    @Test
    @DisplayName("普通编辑省略摘要、分类，保持原字段且不产生多余修订")
    void omittedSummaryAndCategoryArePreserved() {
        PostCreateRequest initial = request(null, "标题", "正文");
        initial.setSummary("原摘要");
        initial.setCategory("原分类");
        long id = blogPostService.createPost(initial, AUTHOR, true);
        PostCreateRequest partial = request(id, "标题", "正文");
        partial.setCategory(null);
        blogPostService.updatePost(partial, AUTHOR, false);
        assertEquals("原摘要", blogPostService.getById(id).getSummary());
        assertEquals("原分类", blogPostService.getById(id).getCategory());
        assertTrue(postRevisionService.listRevisions(id).isEmpty());
    }

    @Test
    @DisplayName("管理员代恢复时按旧稿清空摘要，并把恢复操作归到管理员")
    void restoringNullSummaryPreservesRealOperator() {
        long id = createPost("标题", "正文");
        PostCreateRequest edit = request(id, "标题", "正文");
        edit.setSummary("后来补的摘要");
        blogPostService.updatePost(edit, AUTHOR, true);
        long revision = postRevisionService.listRevisions(id).get(0).getId();
        long admin = AUTHOR + 1;
        blogPostService.restoreRevision(id, revision, admin, true);
        assertNull(jdbc.queryForObject("SELECT summary FROM blog_post WHERE id = ?", String.class, id));
        assertEquals(admin, postRevisionService.listRevisions(id).get(0).getCreatedBy());
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    private void assertThrows404(org.junit.jupiter.api.function.Executable executable) {
        BusinessException error = assertThrows(BusinessException.class, executable);
        assertEquals(404, error.getCode());
    }

    private Long createPost(String title, String content) {
        PostCreateRequest request = request(null, title, content);
        return blogPostService.createPost(request, AUTHOR, true);
    }

    private void updateContent(Long postId, String title, String content) {
        blogPostService.updatePost(request(postId, title, content), AUTHOR, true);
    }

    private static PostCreateRequest request(Long postId, String title, String content) {
        PostCreateRequest request = new PostCreateRequest();
        request.setId(postId);
        request.setTitle(title);
        request.setContent(content);
        request.setCategory("默认分类");
        return request;
    }
}
