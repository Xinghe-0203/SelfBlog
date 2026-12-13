package com.selfblog.service.post.impl;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.selfblog.common.exception.BusinessException;
import com.selfblog.dto.post.PostCreateRequest;
import com.selfblog.dto.post.PostQueryRequest;
import com.selfblog.entity.BlogPost;
import com.selfblog.service.post.BlogPostService;
import com.selfblog.service.post.PostPublishService;
import com.selfblog.service.post.PostQueryService;
import com.selfblog.service.post.PostTrashService;
import com.selfblog.vo.post.PostListResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 置顶与定时发布的集成测试（真实 H2 + MyBatis + 事务）。
 *
 * <p>测试里关掉了后台定时任务（{@code app.scheduled-publish.enabled=false}），
 * 到点发布由本类直接以固定时钟调用，避免「断言之间后台线程把文章发了」。</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
@DisplayName("置顶与定时发布")
class PostPublishServiceTest {

    private static final long AUTHOR = 940101L;
    /** afterPublish 会给这个话题计数 +1。 */
    private static final long TOPIC = 940001L;

    @Autowired
    private PostPublishService postPublishService;
    @Autowired
    private BlogPostService blogPostService;
    @Autowired
    private PostQueryService postQueryService;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PostTrashService postTrashService;

    // ------------------------------------------------------------------
    // 置顶
    // ------------------------------------------------------------------

    @Test
    @DisplayName("置顶的文章排在「最新」列表最前；取消置顶后回到时间序")
    void pinnedPostComesFirstInLatestList() {
        seedPost("最新的一篇", LocalDateTime.of(2026, 12, 10, 12, 0));
        seedPost("中间的一篇", LocalDateTime.of(2026, 12, 8, 12, 0));
        long oldest = seedPost("最老的一篇", LocalDateTime.of(2026, 12, 1, 12, 0));

        assertEquals("最新的一篇", firstTitleOfLatestList());

        postPublishService.setPinned(oldest, true, AUTHOR);
        assertNotNull(jdbc.queryForObject("SELECT pinned_at FROM blog_post WHERE id = ?", LocalDateTime.class, oldest));
        assertEquals("最老的一篇", firstTitleOfLatestList(), "置顶文章必须排在最前");

        postPublishService.setPinned(oldest, false, AUTHOR);
        assertNull(jdbc.queryForObject("SELECT pinned_at FROM blog_post WHERE id = ?", LocalDateTime.class, oldest));
        assertEquals("最新的一篇", firstTitleOfLatestList(), "取消置顶后应按发布时间倒序");
    }

    @Test
    @DisplayName("置顶不存在的文章 → 404")
    void pinMissingPostIs404() {
        BusinessException error = assertThrows(BusinessException.class,
                () -> postPublishService.setPinned(999999L, true, AUTHOR));
        assertEquals(404, error.getCode());
    }

    // ------------------------------------------------------------------
    // 创建即定时 / 更新改排期
    // ------------------------------------------------------------------

    @Test
    @DisplayName("创建时带 scheduledAt：文章进入定时状态，公开列表看不到")
    void createWithScheduledAtEntersScheduledState() {
        PostCreateRequest request = new PostCreateRequest();
        request.setTitle("明天的文章");
        request.setContent("正文");
        request.setScheduledAt(LocalDateTime.now().plusHours(2).toString());
        Long id = blogPostService.createPost(request, AUTHOR, true);

        Integer status = jdbc.queryForObject("SELECT status FROM blog_post WHERE id = ?", Integer.class, id);
        assertEquals(3, status);
        assertNotNull(jdbc.queryForObject("SELECT scheduled_at FROM blog_post WHERE id = ?", LocalDateTime.class, id));

        assertFalse(publicListTitles().contains("明天的文章"), "定时中的文章不能出现在公开列表");
    }

    @Test
    @DisplayName("更新已发布文章时传 scheduledAt → 400（线上文章不能悄悄撤回再定时）")
    void cannotScheduleAnAlreadyPublishedPost() {
        long id = seedPost("已发布", LocalDateTime.of(2026, 12, 1, 12, 0));
        PostCreateRequest update = new PostCreateRequest();
        update.setId(id);
        update.setTitle("已发布");
        update.setContent("正文");
        update.setScheduledAt(LocalDateTime.now().plusHours(1).toString());

        BusinessException error = assertThrows(BusinessException.class,
                () -> blogPostService.updatePost(update, AUTHOR, true));
        assertEquals(400, error.getCode());
    }

    @Test
    @DisplayName("把被驳回的文章改为定时发布：状态变 3，旧驳回原因被清空")
    void scheduleRejectedPostClearsRejectReason() {
        long id = seedPost("被驳回的", LocalDateTime.of(2026, 12, 1, 12, 0));
        jdbc.update("UPDATE blog_post SET status = 2, reject_reason = '内容不合规' WHERE id = ?", id);

        postPublishService.schedule(id, LocalDateTime.now().plusDays(1), AUTHOR, true);

        assertEquals(3, jdbc.queryForObject("SELECT status FROM blog_post WHERE id = ?", Integer.class, id));
        assertNull(jdbc.queryForObject("SELECT reject_reason FROM blog_post WHERE id = ?", String.class, id));
    }

    // ------------------------------------------------------------------
    // 到点发布与立即发布
    // ------------------------------------------------------------------

    @Test
    @DisplayName("到点发布：状态变已发布、清空定时列、发布时间改成上线时刻、话题计数 +1、热度刷新")
    void dueScheduledPostsArePublished() {
        jdbc.update("INSERT INTO blog_topic(id, name, post_count, trending_score) VALUES (?, '话题', 0, 0)", TOPIC);
        long dueId = seedScheduledPost("到期的一篇", LocalDateTime.now().minusMinutes(5), "[" + TOPIC + "]");
        long futureId = seedScheduledPost("还没到期", LocalDateTime.now().plusDays(3), null);

        int published = postPublishService.publishDueScheduledPosts();

        assertEquals(1, published, "只发布到期的文章");
        BlogPost due = blogPostService.getById(dueId);
        assertEquals(1, due.getStatus());
        assertNull(due.getScheduledAt());
        assertTrue(due.getCreateTime().isAfter(LocalDateTime.now().minusMinutes(2)), "发布时间应改成上线时刻：" + due.getCreateTime());
        assertEquals(1, jdbc.queryForObject("SELECT post_count FROM blog_topic WHERE id = ?", Integer.class, TOPIC),
                "上线时话题计数 +1");
        assertEquals(1L, jdbc.queryForObject("SELECT COUNT(*) FROM blog_trending WHERE post_id = ?", Long.class, dueId),
                "上线时写入当日热度");

        BlogPost future = blogPostService.getById(futureId);
        assertEquals(3, future.getStatus(), "未到期的文章必须留在队列里");
        assertNotNull(future.getScheduledAt());
        assertEquals("到期的一篇", firstTitleOfLatestList(), "刚上线的文章排在最新列表最前");
    }

    @Test
    @DisplayName("候选扫描后改期：旧批次不抢发；手动发布仍可提前且每个话题只计一次")
    void postponedCandidateIsSkippedAtWriteTime() {
        jdbc.update("INSERT INTO blog_topic(id, name, post_count, trending_score) VALUES (?, '改期话题', 0, 0)", TOPIC);
        LocalDateTime cutoff = LocalDateTime.now();
        long id = seedScheduledPost("已改期", cutoff.minusHours(1), "[" + TOPIC + "," + TOPIC + "]");
        List<Long> staleCandidates = List.of(id);
        postPublishService.schedule(id, cutoff.plusDays(1), AUTHOR, true);

        PostPublishServiceImpl publisher = org.springframework.test.util.AopTestUtils.getUltimateTargetObject(postPublishService);
        assertEquals(0, publisher.publishDueCandidates(staleCandidates, cutoff));
        assertEquals(3, jdbc.queryForObject("SELECT status FROM blog_post WHERE id = ?", Integer.class, id));
        assertEquals(0, jdbc.queryForObject("SELECT post_count FROM blog_topic WHERE id = ?", Integer.class, TOPIC));

        postPublishService.publishNow(id, AUTHOR, true);
        assertEquals(0, publisher.publishDueCandidates(staleCandidates, cutoff.plusDays(2)));
        assertEquals(1, jdbc.queryForObject("SELECT post_count FROM blog_topic WHERE id = ?", Integer.class, TOPIC));
    }

    @Test
    @DisplayName("旧稿审核上线清空驳回原因；删除、恢复只扣回或加回一次话题数")
    void approvalAndTrashShareTopicAccounting() {
        jdbc.update("INSERT INTO blog_topic(id, name, post_count, trending_score) VALUES (?, '待审话题', 0, 0)", TOPIC);
        long id = seedPost("待审", LocalDateTime.now());
        jdbc.update("UPDATE blog_post SET status = 0, reject_reason = '旧原因', topic_ids = ? WHERE id = ?",
                "[" + TOPIC + "," + TOPIC + "]", id);
        blogPostService.approvePost(id, AUTHOR);
        assertNull(jdbc.queryForObject("SELECT reject_reason FROM blog_post WHERE id = ?", String.class, id));
        assertEquals(1, jdbc.queryForObject("SELECT post_count FROM blog_topic WHERE id = ?", Integer.class, TOPIC));
        blogPostService.deletePost(id, AUTHOR);
        assertEquals(0, jdbc.queryForObject("SELECT post_count FROM blog_topic WHERE id = ?", Integer.class, TOPIC));
        postTrashService.restore(id, AUTHOR);
        assertEquals(1, jdbc.queryForObject("SELECT post_count FROM blog_topic WHERE id = ?", Integer.class, TOPIC));
    }

    @Test
    @DisplayName("publishNow：不等预定时间立即上线")
    void publishNowPublishesImmediately() {
        long id = seedScheduledPost("想马上发", LocalDateTime.now().plusDays(2), null);

        postPublishService.publishNow(id, AUTHOR, true);

        BlogPost post = blogPostService.getById(id);
        assertEquals(1, post.getStatus());
        assertNull(post.getScheduledAt());
    }

    @Test
    @DisplayName("publishNow 对非定时文章 → 400；对他人的文章（非管理员）→ 403")
    void publishNowValidatesStateAndOwner() {
        long publishedId = seedPost("已发布", LocalDateTime.of(2026, 12, 1, 12, 0));
        BusinessException wrongState = assertThrows(BusinessException.class,
                () -> postPublishService.publishNow(publishedId, AUTHOR, true));
        assertEquals(400, wrongState.getCode());

        long scheduledId = seedScheduledPost("别人的定时文章", LocalDateTime.now().plusHours(1), null);
        BusinessException forbidden = assertThrows(BusinessException.class,
                () -> postPublishService.publishNow(scheduledId, 123456L, false));
        assertEquals(403, forbidden.getCode());
    }

    // ------------------------------------------------------------------
    // 时间解析
    // ------------------------------------------------------------------

    @Test
    @DisplayName("时间文本：ISO 带时区 / 不带时区 / 空格分隔都接受；空白的表示不定时")
    void resolvesSupportedTimeFormats() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 1, 12, 0);
        // 带时区的时间按服务器时区归一，断言必须与实现用同一套换算，否则测试结果会随运行机器时区漂移
        LocalDateTime offsetTime = java.time.OffsetDateTime.parse("2027-06-01T09:00:00+08:00")
                .atZoneSameInstant(java.time.ZoneId.systemDefault()).toLocalDateTime();

        PostPublishServiceImpl service = new PostPublishServiceImpl();
        assertNull(service.resolveScheduledAt("  ", now));
        assertEquals(offsetTime, service.resolveScheduledAt("2027-06-01T09:00:00+08:00", now));
        assertEquals(LocalDateTime.of(2027, 6, 1, 9, 0, 30),
                service.resolveScheduledAt("2027-06-01T09:00:30", now));
        assertEquals(LocalDateTime.of(2027, 6, 1, 9, 0),
                service.resolveScheduledAt("2027-06-01 09:00", now));
        assertEquals(LocalDateTime.of(2027, 6, 1, 9, 0),
                service.resolveScheduledAt("2027-06-01T09:00", now));
    }

    @Test
    @DisplayName("时间文本：太近、太远、无法识别都拒绝为 400")
    void rejectsOutOfRangeOrUnparseableTimes() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 1, 12, 0);
        PostPublishServiceImpl service = new PostPublishServiceImpl();

        for (String bad : List.of("2026-12-01T12:01", "2026-12-01T11:59", "不是时间", "2226-01-01T00:00")) {
            BusinessException error = assertThrows(BusinessException.class,
                    () -> service.resolveScheduledAt(bad, now), "应拒绝：" + bad);
            assertEquals(400, error.getCode());
        }
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    private String firstTitleOfLatestList() {
        PostQueryRequest request = new PostQueryRequest();
        request.setUserId(AUTHOR);
        request.setPageNum(1);
        request.setPageSize(10);
        request.setSort("latest");
        IPage<PostListResponse> page = postQueryService.getPostList(request);
        return page.getRecords().isEmpty() ? null : page.getRecords().get(0).getTitle();
    }

    private List<String> publicListTitles() {
        PostQueryRequest request = new PostQueryRequest();
        request.setUserId(AUTHOR);
        request.setPageNum(1);
        request.setPageSize(10);
        return postQueryService.getPostList(request).getRecords().stream()
                .map(PostListResponse::getTitle).toList();
    }

    /** 直接插一篇文章，用给定发布时间，模拟历史数据。 */
    private long seedPost(String title, LocalDateTime createTime) {
        jdbc.update("INSERT INTO blog_post(user_id, title, content, status, view_count, is_deleted, create_time, update_time)"
                        + " VALUES (?, ?, '正文', 1, 0, 0, ?, ?)",
                AUTHOR, title, createTime, createTime);
        return jdbc.queryForObject("SELECT MAX(id) FROM blog_post WHERE user_id = ? AND title = ?",
                Long.class, AUTHOR, title);
    }

    private long seedScheduledPost(String title, LocalDateTime scheduledAt, String topicIdsJson) {
        jdbc.update("INSERT INTO blog_post(user_id, title, content, status, view_count, is_deleted, scheduled_at, topic_ids,"
                        + " create_time, update_time) VALUES (?, ?, '正文', 3, 0, 0, ?, ?, ?, ?)",
                AUTHOR, title, scheduledAt, topicIdsJson, LocalDateTime.now().minusDays(1), LocalDateTime.now().minusDays(1));
        return jdbc.queryForObject("SELECT MAX(id) FROM blog_post WHERE user_id = ? AND title = ?",
                Long.class, AUTHOR, title);
    }
}
