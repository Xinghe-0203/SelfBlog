package com.selfblog.service.post;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.selfblog.dto.post.AdminPostQueryRequest;
import com.selfblog.support.SqlCapture;
import com.selfblog.vo.post.PostDetailResponse;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 回归：后台文章列表不读取、不返回正文。
 *
 * <p>{@code GET /admin/post/list} 原先把每篇文章的全文都查出来再序列化出去——单篇正文上限
 * 30 万字符，一页 10 篇就是最坏 300 万字符的数据库读取与响应体，而后台列表页从不渲染正文。
 * 现在查询本身不取 {@code content} 列，响应里也没有这个字段。</p>
 *
 * <p>两层证据都要有：① 捕获真实 SQL，证明 {@code content} 根本没被 SELECT；② 断言响应对象上
 * 正文为空、其余字段完好。</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
@DisplayName("后台文章列表：不读取、不返回正文")
class PostQueryServiceAdminListTest {

    private static final long AUTHOR_ID = 930100L;

    @Autowired
    private PostQueryService postQueryService;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private SqlSessionFactory sqlSessionFactory;

    private SqlCapture sqlCapture;

    @BeforeEach
    void seed() {
        sqlCapture = SqlCapture.install(sqlSessionFactory);
        seed("甲", "正文甲".repeat(5000), 1);
        seed("乙", "正文乙", 1);
        seed("丙（未发布）", "正文丙", 0);
    }

    @AfterEach
    void uninstallCapture() {
        sqlCapture.uninstall();
    }

    @Test
    @DisplayName("列表查询的 SELECT 列表里没有 content 列")
    void listQueryDoesNotSelectTheContentColumn() {
        sqlCapture.reset();
        postQueryService.getAdminPostList(query());

        List<String> postQueries = sqlCapture.containingAll("FROM blog_post", "WHERE");
        assertFalse(postQueries.isEmpty(), "必须真的查过 blog_post，否则本断言没有意义：" + sqlCapture.statements());
        assertTrue(postQueries.stream().allMatch(sql -> !selectsContent(sql)),
                "列表查询不得读取 content 列，实际 SQL：" + postQueries);
    }

    @Test
    @DisplayName("列表条目不带正文，其余字段完好")
    void listItemsCarryNoContentButKeepOtherFields() {
        IPage<PostDetailResponse> page = postQueryService.getAdminPostList(query());

        assertEquals(3, page.getTotal());
        for (PostDetailResponse item : page.getRecords()) {
            assertNull(item.getContent(), "列表条目不应带正文：" + item.getTitle());
            assertNotNull(item.getTitle());
            assertEquals("摘要", item.getSummary());
            assertEquals(7L, item.getViewCount().longValue());
            assertNotNull(item.getStatus());
            assertNotNull(item.getCreateTime());
        }
    }

    @Test
    @DisplayName("状态筛选与关键词筛选照常生效")
    void statusAndKeywordFiltersStillWork() {
        AdminPostQueryRequest published = query();
        published.setStatus(1);
        assertEquals(2, postQueryService.getAdminPostList(published).getTotal());

        AdminPostQueryRequest keyword = query();
        keyword.setKeyword("正文甲");
        assertEquals(1, postQueryService.getAdminPostList(keyword).getTotal(), "按正文关键词搜索仍然可用（LIKE 匹配不依赖取回该列）");
    }

    @Test
    @DisplayName("单篇详情仍然返回全文（列表瘦身不得波及详情）")
    void singlePostDetailStillCarriesTheFullContent() {
        Long publishedId = jdbc.queryForObject(
                "SELECT MAX(id) FROM blog_post WHERE user_id = ? AND status = 1 AND title = ?", Long.class, AUTHOR_ID, "乙");
        var detail = postQueryService.getPostDetail(publishedId);
        assertEquals("正文乙", detail.getContent());
    }

    @Test
    void adminAndReviewPaginationHaveStableTiesAndPreserveOutOfRangeTotals() {
        seed("并列待审核甲", "甲正文", 0);
        seed("并列待审核乙", "乙正文", 0);
        jdbc.update("UPDATE blog_post SET create_time = '2026-01-01 12:00:00' WHERE user_id = ?", AUTHOR_ID);
        AdminPostQueryRequest admin = query();
        admin.setPageSize(1);
        admin.setKeyword("并列待审核");
        assertEquals("并列待审核乙", postQueryService.getAdminPostList(admin).getRecords().getFirst().getTitle());
        var first = postQueryService.getReviewList("并列待审核", 1, 1);
        assertEquals("并列待审核乙", first.getRecords().getFirst().getTitle());
        assertEquals("乙正文", first.getRecords().getFirst().getContent());
        assertEquals(2, postQueryService.getReviewList("并列待审核", 3, 1).getTotal());
        assertTrue(sqlCapture.containing("FROM sys_user ").stream()
                .noneMatch(sql -> sql.contains("password")), "列表只需要作者展示字段");
    }

    @Test
    void latestDraftAndDraftPageAgreeWhenSavedInTheSameSecond() {
        for (long id : List.of(930111L, 930112L)) {
            jdbc.update("INSERT INTO blog_draft(id,user_id,title,content,update_time,is_deleted)"
                    + " VALUES(?,?,?,?,'2026-01-01 12:00:00',0)", id, AUTHOR_ID, "草稿" + id, "内容");
        }
        assertEquals(930112L, postQueryService.getLatestDraft(AUTHOR_ID).getDraftId());
        assertEquals(930112L, postQueryService.getMyDrafts(AUTHOR_ID, 1, 1).getRecords().getFirst().getDraftId());
        assertEquals(930111L, postQueryService.getMyDrafts(AUTHOR_ID, 2, 1).getRecords().getFirst().getDraftId());
    }

    private static AdminPostQueryRequest query() {
        AdminPostQueryRequest request = new AdminPostQueryRequest();
        request.setUserId(AUTHOR_ID);
        return request;
    }

    private void seed(String title, String content, int status) {
        jdbc.update("INSERT INTO blog_post(user_id,title,summary,content,status,view_count,is_deleted)"
                + " VALUES(?,?,?,?,?,7,0)", AUTHOR_ID, title, "摘要", content, status);
    }

    /** SELECT 与 FROM 之间出现了独立的 content 列（不是 content_xxx 之类的列名）。 */
    private static boolean selectsContent(String sql) {
        int from = sql.indexOf("FROM blog_post");
        String projection = from > 0 ? sql.substring(0, from) : "";
        return projection.matches("(?is).*\\bcontent\\b.*");
    }
}
