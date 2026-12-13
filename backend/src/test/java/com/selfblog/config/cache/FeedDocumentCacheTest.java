package com.selfblog.config.cache;

import com.selfblog.controller.site.SeoController;
import com.selfblog.service.post.PostQueryService;
import com.selfblog.service.site.SiteSettingsService;
import com.selfblog.service.site.seo.SafeMarkdown;
import com.selfblog.service.site.seo.SiteOrigin;
import com.selfblog.service.site.seo.SitemapService;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class FeedDocumentCacheTest {
    private final FeedDocumentCache cache = new CaffeineCacheConfig().feedCache();

    @Test void directOriginsAndAllFormatsStayIndependent() throws Exception {
        var settings = mock(SiteSettingsService.class);
        var posts = mock(PostQueryService.class);
        var controller = new SeoController(posts, settings, mock(SitemapService.class),
                new SiteOrigin("", settings), new SafeMarkdown(), cache);
        var mvc = MockMvcBuilders.standaloneSetup(controller).build();

        for (String site : List.of("http://one.example", "http://two.example", "http://one.example")) {
            for (String path : List.of("/feed.xml", "/atom.xml", "/feed.json")) {
                mvc.perform(get(site + path)).andExpect(status().isOk())
                        .andExpect(content().string(containsString(site + path)));
            }
        }
        verify(posts, times(6)).getRecentPublishedForFeed(100);
    }

    @Test void coalescesColdRequestsWithoutRevivingAnInvalidatedRender() throws Exception {
        var entered = new CompletableFuture<Void>();
        var release = new CompletableFuture<String>();
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> cache.render("a", "rss", base -> {
                entered.complete(null);
                return release.orTimeout(10, SECONDS).join();
            }));
            entered.get(5, SECONDS);
            var second = pool.submit(() -> cache.render("a", "rss", base -> fail("重复渲染")));
            try {
                // 等待第二个请求确实命中同一占位符，不靠线程调度时间猜测。
                await().atMost(5, SECONDS).until(() -> cache.getNativeCache().stats().hitCount() == 1);
                cache.clear();
                assertEquals("new", cache.render("a", "rss", base -> "new"));
            } finally {
                release.complete("old");
            }
            assertEquals("old", first.get(5, SECONDS));
            assertEquals("old", second.get(5, SECONDS));
            assertEquals("new", cache.get("a:rss", String.class));
        }
    }

    @Test void failedRenderDoesNotPoisonTheNextRequest() {
        var error = new IllegalStateException("render failed");
        assertSame(error, assertThrows(IllegalStateException.class,
                () -> cache.render("a", "rss", base -> { throw error; })));
        assertEquals("retry", cache.render("a", "rss", base -> "retry"));
    }

    @Test void oversizedFeedIsReturnedIntactWithoutDisplacingCachedDocuments() {
        cache.render("a", "rss", base -> "small");
        String large = "x".repeat(8 * 1024 * 1024);
        assertSame(large, cache.render("b", "json", base -> large));
        assertNull(cache.get("b:json"));
        assertEquals("small", cache.get("a:rss", String.class));
    }

    @Test void bothSmallDocumentCountAndAggregatePayloadAreBounded() {
        var nativeCache = cache.getNativeCache();
        for (int i = 0; i < 30; i++) cache.render("site" + i, "rss", base -> "small");
        nativeCache.cleanUp();
        assertEquals(20, nativeCache.estimatedSize());

        cache.clear();
        String body = "文".repeat(1024 * 1024);
        for (int i = 0; i < 12; i++) cache.render("site" + i, "rss", base -> body);
        nativeCache.cleanUp();
        var policy = nativeCache.policy().eviction().orElseThrow();
        assertEquals(16 * 1024 * 1024, policy.getMaximum());
        assertTrue(policy.weightedSize().orElseThrow() <= policy.getMaximum());
        assertTrue(nativeCache.estimatedSize() <= 7); // 8 份 2 MiB 正文再加键已超过预算
    }
}
