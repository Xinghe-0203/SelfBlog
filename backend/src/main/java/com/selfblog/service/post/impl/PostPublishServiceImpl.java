package com.selfblog.service.post.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.selfblog.common.enums.PostStatus;
import com.selfblog.common.exception.BusinessException;
import com.selfblog.entity.BlogPost;
import com.selfblog.mapper.BlogPostMapper;
import com.selfblog.mapper.TopicMapper;
import com.selfblog.service.content.TrendingService;
import com.selfblog.service.post.PostPublishService;
import com.selfblog.service.seo.SeoAutoGenerationTrigger;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;

import static com.selfblog.config.cache.CaffeineCacheConfig.CATEGORY_CACHE;
import static com.selfblog.config.cache.CaffeineCacheConfig.FEED_CACHE;
import static com.selfblog.config.cache.CaffeineCacheConfig.STATS_CACHE;
import static com.selfblog.config.cache.CaffeineCacheConfig.TRENDING_CACHE;

/**
 * 置顶与定时发布的实现。
 *
 * <p><b>定时发布的状态机</b>（{@code status} / {@code scheduled_at} 两列必须一起改）：</p>
 * <pre>
 *   [创建或 schedule] → 3 / 有值  ──到点或 publishNow──→ 1 / NULL
 *   [被驳回、待审核]  → 3 / 有值     （status 0/2 都可以改为定时）
 *   [已发布]          → 拒绝（400）：线上文章不能「悄悄撤回再定时」
 * </pre>
 * <p>真正上线时会把 {@code create_time} 改成发布时刻。这一列在全站的语义是「文章发布时间」
 * （首页排序、归档、订阅源、站点地图、结构化数据都用它），周一写好、周五定时发布的文章
 * 应该出现在周五的位置，而不是埋在周一。</p>
 *
 * <p><b>话题计数</b>只在文章真正上线时才 +1（见 {@link #afterPublish}）。创建定时文章时不计入，
 * 删除未上线的定时文章时也不减——否则 {@code blog_topic.post_count} 会在等待期内虚高。</p>
 */
@Slf4j
@Service
public class PostPublishServiceImpl implements PostPublishService {

    /**
     * 定时至少要提前的分钟数。后台任务每 30 秒轮询一次，留 5 分钟是为了让「排期」这个动作有意义：
     * 否则作者刚设好一个两分钟后的时间，文章几乎立刻就上线，看起来像是「定时没生效」。
     */
    static final int MIN_LEAD_MINUTES = 5;

    /** 允许排期的最远年限，挡住手滑输成 2226 年之类的脏数据。 */
    static final int MAX_LEAD_YEARS = 5;

    /** 一轮最多发布多少篇，避免极端积压时一个事务占用过久；剩下的下一轮继续。 */
    static final int PUBLISH_BATCH_SIZE = 100;

    @Autowired
    private BlogPostMapper blogPostMapper;

    @Autowired
    private TopicMapper topicMapper;

    @Autowired
    private TrendingService trendingService;

    @Autowired
    private SeoAutoGenerationTrigger seoAutoGenerationTrigger;

    // ------------------------------------------------------------------
    // 时间解析
    // ------------------------------------------------------------------

    @Override
    public LocalDateTime resolveScheduledAt(String text) {
        return resolveScheduledAt(text, LocalDateTime.now());
    }

    /** 以给定「当前时间」解析并校验排期时间（测试里用来固定时钟）。 */
    LocalDateTime resolveScheduledAt(String text, LocalDateTime now) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String value = text.trim();
        if (value.length() > 40) {
            throw invalidTime();
        }
        // 「2026-12-13 09:00」与「2026-12-13T09:00」是同一个意思
        if (value.length() > 10 && value.charAt(10) == ' ') {
            value = value.substring(0, 10) + "T" + value.substring(11);
        }
        LocalDateTime parsed;
        try {
            // 优先按带时区解析：前端传 new Date(...).toISOString()，带的是 UTC 的 Z
            parsed = OffsetDateTime.parse(value).atZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime();
        } catch (DateTimeParseException notOffset) {
            try {
                parsed = LocalDateTime.parse(value);
            } catch (DateTimeParseException notLocal) {
                throw invalidTime();
            }
        }
        if (!parsed.isAfter(now.plusMinutes(MIN_LEAD_MINUTES))) {
            throw new BusinessException(400, "定时发布时间至少要比当前时间晚 " + MIN_LEAD_MINUTES + " 分钟");
        }
        if (parsed.isAfter(now.plusYears(MAX_LEAD_YEARS))) {
            throw new BusinessException(400, "定时发布时间不能晚于 " + MAX_LEAD_YEARS + " 年以后");
        }
        return parsed;
    }

    private static BusinessException invalidTime() {
        return new BusinessException(400, "定时发布时间格式无法识别，请使用 2026-12-13T09:00:00+08:00 这样的 ISO-8601 时间");
    }

    // ------------------------------------------------------------------
    // 置顶
    // ------------------------------------------------------------------

    @Override
    @Transactional(rollbackFor = Exception.class)
    @CacheEvict(cacheNames = {TRENDING_CACHE, STATS_CACHE, CATEGORY_CACHE, FEED_CACHE}, allEntries = true)
    public void setPinned(Long postId, boolean pinned, Long operatorId) {
        LocalDateTime now = LocalDateTime.now();
        // BlogPost 带 @TableLogic：这条 UPDATE 自动带 AND is_deleted = 0，回收站里的文章改不到
        int changed = blogPostMapper.update(null, new LambdaUpdateWrapper<BlogPost>()
                .eq(BlogPost::getId, postId)
                .set(BlogPost::getPinnedAt, pinned ? now : null)
                .set(BlogPost::getUpdateTime, now));
        if (changed == 0) {
            throw new BusinessException(404, "文章不存在");
        }
        log.info("文章{}：postId={}, operatorId={}", pinned ? "置顶" : "取消置顶", postId, operatorId);
    }

    // ------------------------------------------------------------------
    // 定时发布
    // ------------------------------------------------------------------

    @Override
    @Transactional(rollbackFor = Exception.class)
    @CacheEvict(cacheNames = {TRENDING_CACHE, STATS_CACHE, CATEGORY_CACHE, FEED_CACHE}, allEntries = true)
    public void schedule(Long postId, LocalDateTime scheduledAt, Long operatorId, boolean isAdmin) {
        if (scheduledAt == null) {
            throw new BusinessException(400, "定时发布时间不能为空");
        }
        BlogPost post = blogPostMapper.selectById(postId);
        if (post == null) {
            throw new BusinessException(404, "文章不存在");
        }
        requireOwnerOrAdmin(post, operatorId, isAdmin);
        if (post.isPublished()) {
            throw new BusinessException(400, "已发布的文章不能改为定时发布");
        }
        LocalDateTime now = LocalDateTime.now();
        int changed = blogPostMapper.update(null, new LambdaUpdateWrapper<BlogPost>()
                .eq(BlogPost::getId, postId)
                // 乐观校验：读出来之后状态没被别人改过（例如管理员刚把它驳回或通过）
                .eq(BlogPost::getStatus, post.getStatus())
                .set(BlogPost::getStatus, PostStatus.SCHEDULED.getValue())
                .set(BlogPost::getScheduledAt, scheduledAt)
                // 之前被驳回的文章重新排期，旧的驳回原因不再成立
                .set(BlogPost::getRejectReason, null)
                .set(BlogPost::getUpdateTime, now));
        if (changed == 0) {
            throw new BusinessException(409, "文章状态刚刚发生变化，请刷新后重试");
        }
        log.info("文章定时发布：postId={}, scheduledAt={}, operatorId={}", postId, scheduledAt, operatorId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    @CacheEvict(cacheNames = {TRENDING_CACHE, STATS_CACHE, CATEGORY_CACHE, FEED_CACHE}, allEntries = true)
    public void publishNow(Long postId, Long operatorId, boolean isAdmin) {
        BlogPost post = blogPostMapper.selectById(postId);
        if (post == null) {
            throw new BusinessException(404, "文章不存在");
        }
        requireOwnerOrAdmin(post, operatorId, isAdmin);
        if (!post.isScheduled()) {
            throw new BusinessException(400, "只有定时发布中的文章才能立即发布");
        }
        LocalDateTime now = LocalDateTime.now();
        if (publishRow(postId, now, false) == 0) {
            throw new BusinessException(409, "文章状态刚刚发生变化，请刷新后重试");
        }
        finishPublished(List.of(postId));
        log.info("定时文章立即发布：postId={}, operatorId={}", postId, operatorId);
    }

    /**
     * 不带 {@code @CacheEvict}：驱逐由调用方在「确实发布了文章」之后决定
     * （见 {@link PostCacheEvictor}），否则后台任务每轮都会把缓存清空。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public int publishDueScheduledPosts() {
        return publishDueScheduledPosts(LocalDateTime.now());
    }

    /** 以给定「当前时间」发布所有到点的定时文章（测试里用来固定时钟）。 */
    int publishDueScheduledPosts(LocalDateTime now) {
        // 候选扫描只取 ID，话题以成功发布时的最新值为准；@TableLogic 自动排除回收站里的文章
        List<BlogPost> due = blogPostMapper.selectPage(new Page<>(1, PUBLISH_BATCH_SIZE, false),
                        new LambdaQueryWrapper<BlogPost>()
                                .select(BlogPost::getId)
                                .eq(BlogPost::getStatus, PostStatus.SCHEDULED.getValue())
                                .le(BlogPost::getScheduledAt, now)
                                .orderByAsc(BlogPost::getScheduledAt)
                                .orderByAsc(BlogPost::getId))
                .getRecords();
        return publishDueCandidates(due.stream().map(BlogPost::getId).toList(), now);
    }

    /** 扫描和写入之间文章可能改期、已被手动发布或删除。只有成功更新的文章才触发上线副作用。 */
    int publishDueCandidates(List<Long> candidates, LocalDateTime now) {
        List<Long> published = candidates.stream().filter(id -> publishRow(id, now, true) > 0).toList();
        if (!published.isEmpty()) {
            finishPublished(published);
            log.info("定时文章自动发布：postIds={}", published);
        }
        return published.size();
    }

    /** 不沿用扫描时的旧话题，也不逐篇查询。此时本事务已持有成功上线的文章行。 */
    private void finishPublished(List<Long> published) {
        blogPostMapper.selectList(new LambdaQueryWrapper<BlogPost>()
                        .select(BlogPost::getId, BlogPost::getTopicIds)
                        .in(BlogPost::getId, published)
                        .orderByAsc(BlogPost::getId))
                .forEach(this::afterPublish);
    }

    // ------------------------------------------------------------------
    // 内部
    // ------------------------------------------------------------------

    /** 把一篇定时中的文章改成已发布；状态不是「定时中」则什么都不做并返回 0。 */
    private int publishRow(Long postId, LocalDateTime now, boolean dueOnly) {
        return blogPostMapper.update(null, new LambdaUpdateWrapper<BlogPost>()
                .eq(BlogPost::getId, postId)
                .eq(BlogPost::getStatus, PostStatus.SCHEDULED.getValue())
                .le(dueOnly, BlogPost::getScheduledAt, now)
                .set(BlogPost::getStatus, PostStatus.PUBLISHED.getValue())
                .set(BlogPost::getScheduledAt, null)
                // 发布时间取真正上线的时刻，让文章出现在时间线的正确位置
                .set(BlogPost::getCreateTime, now)
                .set(BlogPost::getUpdateTime, now));
    }

    /**
     * 文章上线后的收尾：话题计数、热度、SEO。热度更新是事务性的，让它正常传播——
     * 失败就让这次发布整体回滚，下一轮任务重试，而不是留下「已发布但热度没记」的半成品。
     */
    private void afterPublish(BlogPost post) {
        for (Long topicId : new LinkedHashSet<>(BlogPost.parseTopicIds(post.getTopicIds()))) {
            topicMapper.incrementPostCount(topicId);
        }
        trendingService.updatePostTrending(post.getId());
        try {
            seoAutoGenerationTrigger.fireAfterCommit(post.getId());
        } catch (Exception e) {
            log.warn("发布后 SEO 派发失败，已忽略：postId={}, error={}", post.getId(), e.getClass().getSimpleName());
        }
    }

    private static void requireOwnerOrAdmin(BlogPost post, Long operatorId, boolean isAdmin) {
        if (!isAdmin && !Objects.equals(operatorId, post.getUserId())) {
            throw new BusinessException(403, "无权修改此文章");
        }
    }
}
