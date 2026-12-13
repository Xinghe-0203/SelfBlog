package com.selfblog.service.content.impl;

import com.selfblog.mapper.TopicMapper;
import com.selfblog.service.content.TrendingService;
import com.selfblog.support.SqlCapture;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class TrendingRefreshTest {

    @Autowired TrendingService trending;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;
    @Autowired SqlSessionFactory factory;
    @SpyBean TopicMapper topics;
    private SqlCapture capture;

    @BeforeEach
    void prepare() {
        // 话题重算依赖 MySQL / SQLite JSON 函数；H2 仅替代这两个无对应方言的调用。
        if (factory.getConfiguration().getDatabaseId() == null) {
            doNothing().when(topics).recalculateAllTrendingScore();
            doNothing().when(topics).recalculateAllPostCount();
        }
        jdbc.update("DELETE FROM blog_trending");
        jdbc.update("DELETE FROM blog_post");
        capture = SqlCapture.install(factory);
    }

    @AfterEach
    void releaseCapture() {
        capture.uninstall();
    }

    @Test
    @WithMockUser(roles = "admin")
    void manualRefreshReadsOnlyPublishedCountersAndAppliesAllWeights() throws Exception {
        seedPosts();
        mvc.perform(put("/trending/10")).andExpect(status().isOk());
        for (long id : List.of(11L, 12L, 13L, 14L, 15L)) {
            trending.updatePostTrending(id);
        }

        assertEquals(List.of(10L), jdbc.queryForList("SELECT post_id FROM blog_trending", Long.class));
        assertEquals(73.0, jdbc.queryForObject("SELECT score FROM blog_trending", Double.class));
        postReads(6);
    }

    @Test
    void scheduledRefreshTraversesSparseIdsWithoutCountingOrLoadingBodies() {
        seedPosts();
        // 1001 篇已发布：跨越读取边界 (1000) 和批量写入边界 (500)。
        jdbc.batchUpdate("""
                INSERT INTO blog_post (id, user_id, title, content, status, view_count, like_count, comment_count, share_count)
                VALUES (?, 1, '测试', '正文', 1, ?, NULL, NULL, NULL)
                """, IntStream.rangeClosed(1, 1000).mapToObj(i -> new Object[]{100 + i * 2, i}).toList());

        trending.scheduledUpdateAllTrending();

        assertEquals(1001, jdbc.queryForObject("SELECT COUNT(*) FROM blog_trending", Integer.class));
        assertEquals(1000, jdbc.queryForObject("""
                SELECT COUNT(*) FROM blog_trending WHERE post_id > 100 AND post_id = 100 + 2 * view_count
                  AND score = view_count AND like_count = 0 AND comment_count = 0
                """, Integer.class));
        assertEquals(73.0, jdbc.queryForObject("SELECT score FROM blog_trending WHERE post_id = 10", Double.class));
        assertEquals(3, capture.containing("INTO blog_trending").size());

        var reads = postReads(2);
        for (String sql : reads) {
            assertTrue(sql.contains("ORDER BY id DESC LIMIT ?"), sql);
        }
        assertTrue(reads.getLast().contains("id < ?"), reads.toString());
        verify(topics).recalculateAllTrendingScore();
        verify(topics).recalculateAllPostCount();
    }

    @Test
    void emptyScheduleStillRecalculatesTopicsWithoutWritingAnEmptyBatch() {
        trending.scheduledUpdateAllTrending();
        postReads(1);
        assertTrue(capture.containing("INTO blog_trending").isEmpty());
        verify(topics).recalculateAllTrendingScore();
        verify(topics).recalculateAllPostCount();
    }

    private List<String> postReads(int expected) {
        List<String> reads = capture.containing("FROM blog_post ").stream()
                .filter(sql -> sql.startsWith("SELECT ")).toList();
        assertEquals(expected, reads.size(), reads.toString());
        for (String sql : reads) {
            String projection = sql.substring("SELECT ".length(), sql.indexOf(" FROM blog_post"));
            assertEquals(Set.of("id", "view_count", "like_count", "comment_count", "share_count"),
                    Set.of(projection.split(",\\s*")), sql);
        }
        return reads;
    }

    private void seedPosts() {
        jdbc.update("""
                INSERT INTO blog_post (id, user_id, title, content, status, is_deleted, view_count, like_count, comment_count, share_count)
                VALUES (10, 1, '已发布', '正文', 1, 0, 1, 2, 3, 4),
                       (11, 1, '待审核', '正文', 0, 0, 1, 2, 3, 4),
                       (12, 1, '已驳回', '正文', 2, 0, 1, 2, 3, 4),
                       (13, 1, '定时', '正文', 3, 0, 1, 2, 3, 4),
                       (14, 1, '回收站', '正文', 1, 1, 1, 2, 3, 4)
                """);
    }
}
