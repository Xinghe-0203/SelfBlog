package com.selfblog.config.cache;

import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.cache.caffeine.CaffeineCache;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/**
 * 三种全文订阅共用这个 Spring 缓存，文章和设置写路径原有的 allEntries 驱逐也清除在建结果。
 * 缓存只原子登记占位符；数据库查询和 Markdown 渲染留在首个请求线程，且不持有缓存锁。
 */
public final class FeedDocumentCache extends CaffeineCache {
    private static final int BUDGET = 16 * 1024 * 1024;
    private static final int MIN_WEIGHT = BUDGET / 20; // 保留最多 20 份小文档的上限

    FeedDocumentCache() {
        super(CaffeineCacheConfig.FEED_CACHE, Caffeine.newBuilder()
                .maximumWeight(BUDGET)
                .weigher(FeedDocumentCache::weight)
                .expireAfterWrite(5, TimeUnit.MINUTES)
                .recordStats()
                .buildAsync(), false);
    }

    /** 按 UTF-16 估算字符串有效载荷，不分配编码副本；并非 JVM 堆占用测量。 */
    private static int weight(Object key, Object value) {
        long chars = (long) ((String) key).length() + ((String) value).length();
        return Math.clamp(chars * Character.BYTES, MIN_WEIGHT, Integer.MAX_VALUE);
    }

    public String render(String origin, String format, Function<String, String> renderer) {
        String key = origin + ":" + format;
        CompletableFuture<Object> pending = new CompletableFuture<>();
        var shared = getAsyncCache().get(key, (ignored, executor) -> pending);
        if (shared != pending) {
            try {
                return (String) shared.join();
            } catch (CompletionException failure) {
                if (failure.getCause() instanceof RuntimeException cause) throw cause;
                if (failure.getCause() instanceof Error cause) throw cause;
                throw failure;
            }
        }

        try {
            String document = renderer.apply(origin);
            if (weight(key, document) > BUDGET) {
                // 不驱逐其他文档；只移除本次占位符，不能误删失效后同键的新结果。
                getAsyncCache().asMap().remove(key, pending);
            }
            // 不再 put：如果渲染过程中发生清空，旧结果只返回给已经在等待的请求。
            pending.complete(document);
            return document;
        } catch (RuntimeException | Error failure) {
            pending.completeExceptionally(failure);
            throw failure;
        }
    }
}
