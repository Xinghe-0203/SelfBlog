package com.selfblog.controller;

import com.selfblog.config.cache.CaffeineCacheConfig;
import com.selfblog.support.SqlCapture;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cache.CacheManager;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 从 HTTP 入口检查冷缓存下的实际查询数，并用同一份数据验证三种数据库的结果。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class ReadQueryBudgetTest {
    @Autowired MockMvc mvc;
    @Autowired CacheManager caches;
    @Autowired JdbcTemplate jdbc;
    @Autowired SqlSessionFactory factory;
    private SqlCapture sql;

    @BeforeEach
    void setup() {
        clearCaches();
        sql = SqlCapture.install(factory);
    }

    @AfterEach
    void teardown() {
        sql.uninstall();
        clearCaches();
    }

    private void clearCaches() {
        for (String name : List.of(CaffeineCacheConfig.TRENDING_CACHE, CaffeineCacheConfig.CATEGORY_CACHE,
                CaffeineCacheConfig.HOT_TAGS_CACHE, CaffeineCacheConfig.VISITOR_SUMMARY_CACHE)) {
            var cache = caches.getCache(name);
            if (cache != null) cache.clear();
        }
    }

    private void seedTags() {
        jdbc.update("""
                INSERT INTO blog_post(id, user_id, title, content, status, is_deleted, view_count)
                VALUES (928001, 1, '合并标签甲', 'x', 1, 0, 3), (928002, 1, '合并标签乙', 'x', 1, 0, 2),
                       (928003, 1, '合并标签丙', 'x', 1, 0, 1)
                """);
        jdbc.update("""
                INSERT INTO blog_tag(id, name, is_deleted)
                VALUES (928011, '共用标签', 0), (928012, '仅甲有效', 0), (928013, '删除标签', 1)
                """);
        jdbc.update("""
                INSERT INTO blog_post_tag(post_id, tag_id, is_deleted)
                VALUES (928001, 928012, 0), (928001, 928011, 0), (928001, 928013, 0),
                       (928002, 928011, 0), (928002, 928012, 1)
                """);
    }

    private void assertOneTagQuery() {
        var lookups = sql.statements().stream()
                .filter(q -> q.contains("FROM blog_post_tag ") || q.contains("FROM blog_tag ")).toList();
        assertEquals(1, lookups.size(), lookups::toString);
    }

    @Test
    void listLoadsAllVisibleTagsOnceWithoutChangingPagination() throws Exception {
        seedTags();
        mvc.perform(get("/post/list").param("keyword", "合并标签").param("sort", "hot"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(3))
                .andExpect(jsonPath("$.data.records.length()").value(3))
                .andExpect(jsonPath("$.data.records[0].tags.length()").value(2))
                .andExpect(jsonPath("$.data.records[1].tags.length()").value(1))
                .andExpect(jsonPath("$.data.records[1].tags[0].name").value("共用标签"))
                .andExpect(jsonPath("$.data.records[2].tags").isEmpty());
        assertOneTagQuery();
    }

    @Test
    void detailLoadsOnlyVisibleTagsOnce() throws Exception {
        seedTags();
        mvc.perform(get("/post/928001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tags.length()").value(2))
                .andExpect(jsonPath("$.data.tags[0].id").value(928011))
                .andExpect(jsonPath("$.data.tags[1].name").value("仅甲有效"));
        assertOneTagQuery();
    }

    @Test
    void popularTagsRankTheEntirePublishedSetBeforeLimiting() throws Exception {
        jdbc.update("DELETE FROM blog_post_tag");
        seedTags();
        jdbc.update("UPDATE blog_post SET status = 3 WHERE id = 928003");
        jdbc.update("INSERT INTO blog_post_tag (post_id, tag_id, is_deleted) VALUES (928003, 928011, 0)");
        for (int i = 0; i < 101; i++) {
            jdbc.update("INSERT INTO blog_tag (id, name, is_deleted) VALUES (?, ?, 0)", 928100 + i, "新标签" + i);
            jdbc.update("INSERT INTO blog_post_tag (post_id, tag_id, is_deleted) VALUES (928003, ?, 0)", 928100 + i);
        }
        mvc.perform(get("/trending/hot-tags"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.records[0].name").value("共用标签"))
                .andExpect(jsonPath("$.data.records[0].postCount").value(2))
                .andExpect(jsonPath("$.data.records[1].name").value("仅甲有效"))
                .andExpect(jsonPath("$.data.records[1].postCount").value(1));
        assertOneTagQuery();
    }

    private void seedTrending() {
        jdbc.update("DELETE FROM blog_trending");
        jdbc.update("DELETE FROM blog_circle_post");
        seedTags();
        jdbc.update("UPDATE blog_post SET summary = '公开摘要', cover_url = '/cover.jpg' WHERE id = 928001");
        jdbc.update("""
                INSERT INTO blog_trending (post_id, score, view_count, like_count, comment_count, date, is_deleted)
                VALUES (928001, 42, 21, 4, 1, ?, 0), (928002, 18, 8, 2, 0, ?, 0)
                """, LocalDate.now(), LocalDate.now());
    }

    @Test
    void hotPostsKeepTheirTotalPastTheLastPageAndSkipTheBodyLookup() throws Exception {
        seedTrending();
        mvc.perform(get("/trending/posts").param("pageSize", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.records[0].summary").value("公开摘要"))
                .andExpect(jsonPath("$.data.records[0].viewCount").value(21))
                .andExpect(jsonPath("$.data.records[0].coverImage").value("/cover.jpg"));
        assertTrue(sql.containing("FROM blog_post ").isEmpty(), sql.statements()::toString);
        mvc.perform(get("/trending/posts").param("pageSize", "1").param("pageNum", "3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.records").isEmpty())
                .andExpect(jsonPath("$.data.total").value(2));
    }

    @Test
    void mixedWindowOnlyHydratesVisibleTagsAndSkipsUnusedCounts() throws Exception {
        seedTrending();
        mvc.perform(get("/trending/content").param("pageSize", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.records[0].content").value("公开摘要"))
                .andExpect(jsonPath("$.data.records[0].tags.length()").value(2))
                .andExpect(jsonPath("$.data.records[0].tags[1]").value("仅甲有效"))
                .andExpect(jsonPath("$.data.records[0].viewCount").value(21));
        assertTrue(sql.containing("FROM blog_post ").isEmpty(), sql.statements()::toString);
        assertTrue(sql.containing("COUNT(").isEmpty(), sql.statements()::toString);
        assertTrue(sql.containingAll("FROM sys_user ", "password").isEmpty(), sql.statements()::toString);
        assertOneTagQuery();
        assertEquals(1, sql.containing("FROM blog_post_tag ").getFirst().chars().filter(c -> c == '?').count());
    }

    @Test
    void mixedWindowRanksByScoreBeforeTruncation() throws Exception {
        seedTrending();
        for (int i = 0; i < 100; i++) {
            circle(928300 + i, 1, 0, 0);
        }
        circle(928400, 0, 1000, 0);
        circle(928401, 0, 2000, 2);
        mvc.perform(get("/trending/content").param("pageSize", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(102))
                .andExpect(jsonPath("$.data.records[0].type").value(1))
                .andExpect(jsonPath("$.data.records[0].id").value(928400))
                .andExpect(jsonPath("$.data.records[0].score").value(1000.0));
        assertTrue(sql.containing("FROM blog_post_tag ").isEmpty());
    }

    private void circle(int id, int likes, int views, int visibility) {
        jdbc.update("""
                INSERT INTO blog_circle_post (id, user_id, content, like_count, view_count, visibility, status, is_deleted)
                VALUES (?, 1, '窗口排序', ?, ?, ?, 1, 0)
                """, id, likes, views, visibility);
    }

    @Test
    @WithMockUser(roles = "admin")
    void summaryReusesTodaysBucketWithoutQueryingTheSameWindowAgain() throws Exception {
        jdbc.update("DELETE FROM visitor_event");
        var today = LocalDate.now();
        event(1, "repeat", "/a", today.atTime(9, 0));
        event(2, "repeat", "/b", today.atTime(9, 0));
        event(3, "another", "/a", today.atTime(10, 0));
        event(4, "repeat", "/c", today.minusDays(1).atTime(12, 0));
        mvc.perform(get("/admin/visitors/summary"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalVisitors").value(2))
                .andExpect(jsonPath("$.data.totalPageViews").value(4))
                .andExpect(jsonPath("$.data.todayVisitors").value(2))
                .andExpect(jsonPath("$.data.todayPageViews").value(3))
                .andExpect(jsonPath("$.data.daily[13].visitors").value(2))
                .andExpect(jsonPath("$.data.daily[13].pageViews").value(3));
        var reads = sql.containing("FROM visitor_event");
        assertEquals(5, reads.size(), reads::toString);
    }

    @Test
    @WithMockUser(roles = "admin")
    void dateBoundariesIncludeSqliteSpaceSeparatedTimesAlongsideIsoValues() throws Exception {
        jdbc.update("DELETE FROM visitor_event");
        var today = LocalDate.now();
        event(1, "first", "/edge", today.minusDays(13) + " 00:00:00");
        event(2, "second", "/edge", today.minusDays(13).atTime(12, 0));
        event(3, "third", "/edge", today.minusDays(30) + " 00:00:00");
        event(4, "excluded", "/edge", today.minusDays(31).atTime(23, 59));
        mvc.perform(get("/admin/visitors/summary"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.daily[0].pageViews").value(2))
                .andExpect(jsonPath("$.data.topPages[0].views").value(3))
                .andExpect(jsonPath("$.data.topSources[0].views").value(3))
                .andExpect(jsonPath("$.data.todayVisitors").value(0))
                .andExpect(jsonPath("$.data.todayPageViews").value(0));
    }

    @Test
    @WithMockUser(roles = "admin")
    void sameSecondRecordsPageByDescendingIdAndTolerateShortLegacyHashes() throws Exception {
        jdbc.update("DELETE FROM visitor_event");
        var instant = LocalDate.now().atTime(9, 0);
        event(1, "short", "/first", instant);
        event(2, "abcdefghijklmnop", "/second", instant);
        mvc.perform(get("/admin/visitors").param("pageSize", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.records[0].path").value("/second"))
                .andExpect(jsonPath("$.data.records[0].visitor").value("abcdefghijkl"));
        mvc.perform(get("/admin/visitors").param("pageSize", "1").param("pageNum", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.records[0].path").value("/first"))
                .andExpect(jsonPath("$.data.records[0].network").value(""));
    }

    private void event(int id, String hash, String path, Object time) {
        jdbc.update("""
                INSERT INTO visitor_event (id, visitor_hash, ip_hash, page_path, referrer_host, create_time)
                VALUES (?, ?, ?, ?, 'source.example', ?)
                """, id, hash, hash, path, time);
    }
}
