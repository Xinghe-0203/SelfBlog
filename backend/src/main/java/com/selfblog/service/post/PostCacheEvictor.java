package com.selfblog.service.post;

import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Component;

import static com.selfblog.config.cache.CaffeineCacheConfig.CATEGORY_CACHE;
import static com.selfblog.config.cache.CaffeineCacheConfig.FEED_CACHE;
import static com.selfblog.config.cache.CaffeineCacheConfig.STATS_CACHE;
import static com.selfblog.config.cache.CaffeineCacheConfig.TRENDING_CACHE;

/**
 * 文章相关缓存的统一驱逐入口。
 *
 * <p>单独抽成一个 Bean 是给<b>定时发布任务</b>用的：任务每 30 秒跑一次，绝大多数时候没有任何
 * 文章到期。如果直接把 {@code @CacheEvict} 标在任务方法上，就会每 30 秒把四个缓存区全部清空，
 * 缓存等于不存在。所以任务方法本身不驱逐，而是「确实发布了文章」之后再调用这里。</p>
 */
@Component
public class PostCacheEvictor {

    @CacheEvict(value = {TRENDING_CACHE, STATS_CACHE, CATEGORY_CACHE, FEED_CACHE}, allEntries = true)
    public void evictPostCaches() {
        // 方法体为空：全部效果来自注解，调用必须经过 Spring 代理
    }
}
