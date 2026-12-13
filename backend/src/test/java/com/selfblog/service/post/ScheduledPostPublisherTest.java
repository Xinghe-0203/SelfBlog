package com.selfblog.service.post;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 定时发布任务的外壳行为：异常吞掉、只在真的发布了文章时清缓存。
 *
 * <p>为什么要单独钉住「没发布就不清缓存」：任务每 30 秒跑一次，若每轮无条件驱逐，
 * 四个缓存区等于不存在。这是最容易在后续重构里被误改的一条。</p>
 */
@DisplayName("ScheduledPostPublisher")
class ScheduledPostPublisherTest {

    private final PostPublishService postPublishService = Mockito.mock(PostPublishService.class);
    private final PostCacheEvictor postCacheEvictor = Mockito.mock(PostCacheEvictor.class);
    private final ScheduledPostPublisher publisher = new ScheduledPostPublisher(postPublishService, postCacheEvictor);

    @Test
    @DisplayName("本轮没有文章到期：不清缓存")
    void doesNotEvictWhenNothingWasPublished() {
        when(postPublishService.publishDueScheduledPosts()).thenReturn(0);

        publisher.publishDuePosts();

        verify(postCacheEvictor, never()).evictPostCaches();
    }

    @Test
    @DisplayName("发布了文章：清缓存")
    void evictsAfterPublishing() {
        when(postPublishService.publishDueScheduledPosts()).thenReturn(2);

        publisher.publishDuePosts();

        verify(postCacheEvictor).evictPostCaches();
    }

    @Test
    @DisplayName("发布过程抛异常：任务自己不抛（下一轮自然重试），也不误清缓存")
    void swallowsFailuresAndRetriesOnTheNextRound() {
        when(postPublishService.publishDueScheduledPosts()).thenThrow(new IllegalStateException("数据库暂时不可用"));

        assertDoesNotThrow(() -> publisher.publishDuePosts());

        verify(postCacheEvictor, never()).evictPostCaches();
    }
}
