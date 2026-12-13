package com.selfblog.service.post;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.selfblog.config.cache.CaffeineCacheConfig;
import com.selfblog.dto.post.PostAdvancedSearchRequest;
import com.selfblog.dto.post.PostQueryRequest;
import com.selfblog.mapper.BlogTagMapper;
import com.selfblog.service.content.TopicService;
import com.selfblog.support.SqlCapture;
import com.selfblog.vo.post.PostListResponse;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cache.CacheManager;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 回归：文章列表缓存键必须包含全部过滤维度。
 *
 * getPostList 使用 @Cacheable(trendingCache)，历史上缓存键遗漏
 * keyword/userId/tagId，导致「先查关键词 A 再查关键词 B」拿回同一条缓存。
 * 本测试在真实 Caffeine 缓存（test profile 下 cacheManager 仍生效）上验证：
 * 同分页参数、不同 keyword 必须返回不同的文章集合。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class PostListCacheKeyTest {

    private static final long AUTHOR_ID = 424242L;
    private static final long POST_ALPHA = 889101L;
    private static final long POST_BRAVO = 889102L;

    @Autowired
    PostQueryService queries;
    @Autowired
    BlogTagMapper tagMapper;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired TopicService topics;
    @Autowired CacheManager caches;
    @Autowired SqlSessionFactory factory;
    @Autowired MockMvc mvc;

    @BeforeEach
    @AfterEach
    void clearCaches() {
        for (String name : List.of(CaffeineCacheConfig.TRENDING_CACHE, CaffeineCacheConfig.CATEGORY_CACHE)) {
            var cache = caches.getCache(name);
            if (cache != null) cache.clear();
        }
    }

    @Test
    void absentCategoryDoesNotCollideWithLiteralNullOverHttp() throws Exception {
        insertPost(POST_ALPHA, "分类键冲突", "公开列表");
        mvc.perform(get("/post/list").param("keyword", "分类键冲突"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.records[0].title").value("分类键冲突"));
        mvc.perform(get("/post/list").param("keyword", "分类键冲突").param("category", "null"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.records").isEmpty());
    }

    @Test
    void cardQueriesMatchBodiesWithoutLoadingThemAndKeepTiesStable() {
        insertPost(POST_ALPHA, "甲文章", "仅正文命中");
        insertPost(POST_BRAVO, "乙文章", "仅正文命中");
        jdbc.update("UPDATE blog_post SET create_time = '2026-01-02 00:00:00' WHERE user_id = ?", AUTHOR_ID);
        var capture = SqlCapture.install(factory);
        try {
            for (String sort : List.of("hot", "essence")) {
                var query = request("仅正文命中");
                query.setSort(sort);
                query.setPageSize(1);
                assertEquals(POST_BRAVO, queries.getPostList(query).getRecords().getFirst().getId());
                query.setPageNum(2);
                assertEquals(POST_ALPHA, queries.getPostList(query).getRecords().getFirst().getId());
            }
            for (String sort : List.of("view", "like", "time")) {
                var query = new PostAdvancedSearchRequest();
                query.setKeyword(" 仅正文命中 ");
                query.setSortBy(sort);
                query.setPageSize(1);
                assertEquals(POST_BRAVO, queries.advancedSearch(query).getRecords().getFirst().getId());
            }
            assertEquals(POST_BRAVO, queries.getMyPosts(AUTHOR_ID, 1, 1).getRecords().getFirst().getId());
            var beyond = queries.getMyPosts(AUTHOR_ID, 3, 1);
            assertTrue(beyond.getRecords().isEmpty());
            assertEquals(2, beyond.getTotal());
            var sqls = capture.containing("FROM blog_post ");
            assertFalse(sqls.isEmpty());
            for (String sql : sqls) {
                String select = sql.substring(0, sql.indexOf("FROM blog_post "));
                assertFalse(select.contains("content"), sql);
            }
        } finally {
            capture.uninstall();
        }
    }

    @Test
    void advancedSearchKeepsSummaryMatchingAndFiltersInactiveTagsOverHttp() throws Exception {
        insertPost(POST_ALPHA, "搜索测试甲", null);
        insertPost(POST_BRAVO, "搜索测试乙", null);
        jdbc.update("UPDATE blog_post SET summary = '摘要命中' WHERE user_id = ?", AUTHOR_ID);
        jdbc.update("INSERT INTO blog_tag(id, name, is_deleted) VALUES (889222, '搜索测试', 0)");
        jdbc.update("INSERT INTO blog_post_tag(post_id, tag_id, is_deleted) VALUES (?, 889222, 0)", POST_ALPHA);
        jdbc.update("INSERT INTO blog_post_tag(post_id, tag_id, is_deleted) VALUES (?, 889222, 1)", POST_BRAVO);
        mvc.perform(get("/post/search/advanced").param("keyword", "摘要命中").param("tagId", "889222"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.records.length()").value(1))
                .andExpect(jsonPath("$.data.records[0].title").value("搜索测试甲"));
        assertEquals(0, queries.getPostList(request("摘要命中")).getTotal());
        assertEquals(1, tagMapper.deleteById(889222L));
        mvc.perform(get("/post/search/advanced").param("keyword", "摘要命中").param("tagId", "889222"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.records").isEmpty());
    }

    @Test
    void topicRenameDisableAndDeleteRefreshCachedPostNames() {
        Long topicId = topics.createTopic("初始名称", null);
        insertPost(POST_ALPHA, "话题名称缓存", null);
        jdbc.update("UPDATE blog_post SET topic_ids = ? WHERE id = ?", "[" + topicId + "]", POST_ALPHA);
        var query = request("话题名称缓存");
        assertEquals("初始名称", queries.getPostList(query).getRecords().getFirst().getTopicName());
        topics.updateTopic(topicId, "修改名称", null, null);
        assertEquals("修改名称", queries.getPostList(query).getRecords().getFirst().getTopicName());
        topics.toggleStatus(topicId, 0);
        assertNull(queries.getPostList(query).getRecords().getFirst().getTopicName());
        assertNull(queries.getPublishedPostDetail(POST_ALPHA).getTopicName());
        topics.toggleStatus(topicId, 1);
        assertEquals("修改名称", queries.getPostList(query).getRecords().getFirst().getTopicName());
        topics.deleteTopic(topicId);
        assertNull(queries.getPostList(query).getRecords().getFirst().getTopicName());
    }

    @Test
    void topicSearchSupportsCurrentAndDoubleEncodedArraysWithoutPartialIdMatches() throws Exception {
        insertPost(POST_ALPHA, "话题检索甲", null);
        insertPost(POST_BRAVO, "话题检索乙", null);
        insertPost(POST_BRAVO + 1, "话题检索丙", null);
        insertPost(POST_BRAVO + 2, "话题检索丁", null);
        jdbc.update("UPDATE blog_post SET topic_ids = ? WHERE id = ?", "[889001, 889002]", POST_ALPHA);
        jdbc.update("UPDATE blog_post SET topic_ids = ? WHERE id = ?", "\"[889002]\"", POST_BRAVO);
        jdbc.update("UPDATE blog_post SET topic_ids = ? WHERE id = ?", "[1889002, 8890020]", POST_BRAVO + 1);
        jdbc.update("UPDATE blog_post SET topic_ids = ? WHERE id = ?", "\"已损坏的旧值\"", POST_BRAVO + 2);
        mvc.perform(get("/post/search/advanced").param("keyword", "话题检索").param("topicId", "889002"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.records.length()").value(2))
                .andExpect(jsonPath("$.data.total").value(2));
    }

    @Test
    void samePageDifferentKeywordsMustNotShareCacheEntry() {
        insertPost(POST_ALPHA, "玄猫观察笔记第一篇", "只谈玄猫");
        insertPost(POST_BRAVO, "橘猫饲养手册第一篇", "只谈橘猫");

        PostQueryRequest alpha = request("玄猫");
        PostQueryRequest bravo = request("橘猫");

        IPage<PostListResponse> alphaResult = queries.getPostList(alpha);
        IPage<PostListResponse> bravoResult = queries.getPostList(bravo);

        assertEquals(List.of("玄猫观察笔记第一篇"),
                alphaResult.getRecords().stream().map(PostListResponse::getTitle).toList(),
                "关键词 A 的结果必须只命中 A 文章");
        assertEquals(List.of("橘猫饲养手册第一篇"),
                bravoResult.getRecords().stream().map(PostListResponse::getTitle).toList(),
                "相同分页参数下关键词 B 若复用 A 的缓存即为本回归缺陷");
    }

    @Test
    void samePageDifferentTagIdsMustNotShareCacheEntry() {
        // 两个标签各挂一篇文章：tagId 未入键时第二次查询会复用第一次缓存
        long tagCola = 889201L;
        long tagLime = 889202L;
        insertPost(POST_ALPHA + 10, "青柠汽水评测", null);
        insertPost(POST_BRAVO + 10, "可乐冰镇评测", null);
        jdbc.update("INSERT INTO blog_tag(id, name, is_deleted) VALUES (?, '青柠汽水标签', 0)", tagCola);
        jdbc.update("INSERT INTO blog_tag(id, name, is_deleted) VALUES (?, '可乐标签', 0)", tagLime);
        jdbc.update("INSERT INTO blog_post_tag(post_id, tag_id) VALUES (?, ?)", POST_ALPHA + 10, tagCola);
        jdbc.update("INSERT INTO blog_post_tag(post_id, tag_id) VALUES (?, ?)", POST_BRAVO + 10, tagLime);

        PostQueryRequest first = request(null);
        first.setTagId(tagCola);
        PostQueryRequest second = request(null);
        second.setTagId(tagLime);

        var firstResult = queries.getPostList(first);
        var secondResult = queries.getPostList(second);

        assertEquals(List.of("青柠汽水评测"),
                firstResult.getRecords().stream().map(PostListResponse::getTitle).toList());
        assertEquals(List.of("可乐冰镇评测"),
                secondResult.getRecords().stream().map(PostListResponse::getTitle).toList(),
                "相同分页参数下 tagId 若复用前一个 tag 的缓存即为本回归缺陷");
    }

    private PostQueryRequest request(String keyword) {
        PostQueryRequest request = new PostQueryRequest();
        request.setPageNum(1);
        request.setPageSize(10);
        request.setSort("latest");
        request.setKeyword(keyword);
        return request;
    }

    private void insertPost(long id, String titleWithKeyword, String keywordOnlyBody) {
        jdbc.update("""
                INSERT INTO blog_post(id, user_id, title, summary, content, status, is_deleted, view_count, like_count)
                VALUES (?, ?, ?, '', ?, 1, 0, 3, 0)
                """, id, AUTHOR_ID, titleWithKeyword, keywordOnlyBody == null ? titleWithKeyword : keywordOnlyBody);
    }
}
