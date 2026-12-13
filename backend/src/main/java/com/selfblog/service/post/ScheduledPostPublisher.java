package com.selfblog.service.post;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 定时发布的后台任务：周期性把到点的文章发布上线。
 *
 * <p>刻意做得很薄——真正的业务在 {@link PostPublishService#publishDueScheduledPosts()}，
 * 这里只负责三件事：按配置的间隔调用它、把异常吃掉并记日志（任务下一轮自然重试）、
 * 以及「确实发布了文章」之后再清缓存。</p>
 *
 * <p><b>为什么缓存不能在方法上驱逐</b>：任务默认每 30 秒跑一次，绝大多数轮次没有任何文章到期；
 * 如果这里标 {@code @CacheEvict}，等于每 30 秒把文章列表/统计/分类/订阅源的缓存全部清空，
 * 缓存等于不存在。所以只有发布了文章才调用 {@link PostCacheEvictor}。</p>
 *
 * <p>测试 profile 里通过 {@code app.scheduled-publish.enabled=false} 关掉它，避免后台线程
 * 在断言之间把测试刚插入的定时文章发布掉、或把别的测试依赖的缓存清空。</p>
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "app.scheduled-publish", name = "enabled", havingValue = "true", matchIfMissing = true)
public class ScheduledPostPublisher {

    private final PostPublishService postPublishService;
    private final PostCacheEvictor postCacheEvictor;

    public ScheduledPostPublisher(PostPublishService postPublishService, PostCacheEvictor postCacheEvictor) {
        this.postPublishService = postPublishService;
        this.postCacheEvictor = postCacheEvictor;
    }

    /**
     * 到点发布。
     *
     * <p>{@code fixedDelay}：等上一轮跑完再计时，不会因为一轮执行得久就把下一轮堆起来。
     * 启动后先等 20 秒再跑第一轮，把启动期的数据库/缓存预热让过去。</p>
     */
    @Scheduled(fixedDelayString = "${app.scheduled-publish.interval-ms:30000}",
            initialDelayString = "${app.scheduled-publish.initial-delay-ms:20000}")
    public void publishDuePosts() {
        int published;
        try {
            published = postPublishService.publishDueScheduledPosts();
        } catch (Exception e) {
            // 单轮失败不改变状态：未发布的文章仍在队列里，下一轮会重试
            log.error("定时发布任务执行失败，下一轮重试：{}", e.getMessage(), e);
            return;
        }
        if (published > 0) {
            postCacheEvictor.evictPostCaches();
            log.info("定时发布任务本轮发布了 {} 篇文章，相关缓存已清空", published);
        }
    }
}
