package com.selfblog.service.post.impl;

import com.selfblog.common.exception.BusinessException;
import com.selfblog.dto.post.PostCreateRequest;
import com.selfblog.service.post.BlogPostService;
import com.selfblog.service.post.PostRevisionService;
import com.selfblog.service.post.PostTrashService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.*;

/** 两个独立的写事务。前一版已写入但尚未提交，后一版不能拿旧文章、旧标签计算差量。 */
@SpringBootTest
@ActiveProfiles("test")
class PostMutationConcurrencyTest {
    private static final long AUTHOR = 940701L;
    @Autowired private BlogPostService posts;
    @Autowired private PostRevisionService revisions;
    @Autowired private PostTrashService trash;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager transactions;

    private final String key = "pub" + UUID.randomUUID().toString().substring(0, 12);
    private long id;
    private long topicA;
    private long topicB;
    private long tag;

    @BeforeEach
    void seed() {
        jdbc.update("INSERT INTO blog_post(user_id,title,content,status,is_deleted) VALUES (?,?,?,1,0)", AUTHOR, key, "原稿");
        id = jdbc.queryForObject("SELECT id FROM blog_post WHERE user_id=? AND title=?", Long.class, AUTHOR, key);
        jdbc.update("INSERT INTO blog_topic(name,post_count,trending_score) VALUES (?,0,0),(?,0,0)", key, key + "b");
        topicA = jdbc.queryForObject("SELECT id FROM blog_topic WHERE name=?", Long.class, key);
        topicB = jdbc.queryForObject("SELECT id FROM blog_topic WHERE name=?", Long.class, key + "b");
        jdbc.update("INSERT INTO blog_tag(name,post_count,is_deleted) VALUES (?,0,0)", key);
        tag = jdbc.queryForObject("SELECT id FROM blog_tag WHERE name=?", Long.class, key);
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM post_revision WHERE post_id=?", id);
        jdbc.update("DELETE FROM blog_post_tag WHERE post_id=?", id);
        jdbc.update("DELETE FROM post_trash_meta WHERE post_id=?", id);
        jdbc.update("DELETE FROM blog_trending WHERE post_id=?", id);
        jdbc.update("DELETE FROM blog_post WHERE id=?", id);
        jdbc.update("DELETE FROM blog_topic WHERE name IN (?,?)", key, key + "b");
        jdbc.update("DELETE FROM blog_tag WHERE name=?", key);
    }

    @Test
    void sameStatusEditsPreserveIntermediateRevisionAndTopicCounts() throws Exception {
        overlapFirstEditWith(() -> posts.updatePost(edit("第二稿", topicB), AUTHOR));
        assertEquals("第二稿", posts.getById(id).getTitle());
        assertEquals(0, topicCount(topicA));
        assertEquals(1, topicCount(topicB));
        var history = revisions.listRevisions(id);
        assertEquals(2, history.size());
        assertEquals("第一稿", history.get(0).getTitle());
        assertEquals(List.of(tag), history.get(0).getTagIds());
        assertEquals(List.of(topicA), history.get(0).getTopicIds());
        assertEquals(key, history.get(1).getTitle());
    }

    @Test
    void deleteUsesLastCommittedTagsAndTopics() throws Exception {
        overlapFirstEditWith(() -> posts.deletePost(id, AUTHOR));
        assertNull(posts.getById(id));
        assertEquals(0, topicCount(topicA));
        trash.restore(id, AUTHOR);
        assertEquals(1, topicCount(topicA));
        assertEquals("第一稿", posts.getById(id).getTitle());
        assertEquals(List.of(tag), jdbc.queryForList(
                "SELECT tag_id FROM blog_post_tag WHERE post_id=? AND is_deleted=0", Long.class, id));
    }

    @Test
    void nonOwnerLeavesPostAndTagsUntouched() {
        var before = posts.getById(id);
        var edit = edit("修改", topicA);
        edit.setTagNames(List.of(key + "new"));
        assertEquals(403, assertThrows(BusinessException.class, () -> posts.updatePost(edit, AUTHOR + 1)).getCode());
        assertEquals(before, posts.getById(id));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM blog_tag WHERE name=?", Integer.class, key + "new"));
        assertTrue(revisions.listRevisions(id).isEmpty());
    }

    private int topicCount(long topic) {
        return jdbc.queryForObject("SELECT post_count FROM blog_topic WHERE id=?", Integer.class, topic);
    }

    private void overlapFirstEditWith(Runnable secondWrite) throws Exception {
        try (var worker = Executors.newSingleThreadExecutor()) {
            var started = new CountDownLatch(1);
            var pending = new TransactionTemplate(transactions).execute(tx -> {
                posts.updatePost(edit("第一稿", topicA), AUTHOR);
                var later = worker.submit(() -> {
                    started.countDown();
                    secondWrite.run();
                });
                assertDoesNotThrow(() -> assertTrue(started.await(5, TimeUnit.SECONDS)));
                // 等待中的写操作此时不应提前成功、被当作冲突，或因 SQLite 升级读锁而失败。
                assertThrows(TimeoutException.class, () -> later.get(300, TimeUnit.MILLISECONDS));
                return later;
            });
            assertNotNull(pending);
            pending.get(10, TimeUnit.SECONDS);
        }
    }

    private PostCreateRequest edit(String title, long topic) {
        var request = new PostCreateRequest();
        request.setId(id);
        request.setTitle(title);
        request.setContent("正文");
        request.setTopicIds(List.of(topic));
        request.setTagIds(List.of(tag));
        return request;
    }
}
