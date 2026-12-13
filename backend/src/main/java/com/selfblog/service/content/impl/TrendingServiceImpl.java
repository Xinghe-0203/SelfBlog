package com.selfblog.service.content.impl;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.selfblog.common.enums.PostStatus;
import com.selfblog.config.cache.CaffeineCacheConfig;
import com.selfblog.dto.post.PostTagRow;
import com.selfblog.entity.*;
import com.selfblog.mapper.*;
import com.selfblog.service.content.TrendingService;
import com.selfblog.vo.content.HotContentVO;
import com.selfblog.vo.content.HotPostVO;
import com.selfblog.vo.content.HotTagVO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 趋势/热门内容服务实现类
 */
@Service
public class TrendingServiceImpl extends ServiceImpl<BlogTrendingMapper, BlogTrending> implements TrendingService {

    @Autowired
    private BlogPostMapper blogPostMapper;

    @Autowired
    private BlogTagMapper blogTagMapper;

    @Autowired
    private BlogPostTagMapper blogPostTagMapper;

    @Autowired
    private CirclePostMapper circlePostMapper;

    @Autowired
    private SysUserMapper sysUserMapper;

    @Autowired
    private TopicMapper topicMapper;

    /**
     * 热度计算公式：score = views*1 + likes*5 + comments*10 + reposts*8
     */
    private static final double VIEW_WEIGHT = 1;
    private static final double LIKE_WEIGHT = 5;
    private static final double COMMENT_WEIGHT = 10;
    private static final double REPOST_WEIGHT = 8;

    /**
     * 热门文章默认获取最近7天的数据
     */
    private static final int TRENDING_DAYS = 7;

    /**
     * C22：热门内容聚合的抓取窗口。两个来源各取这么多条，在内存里合并排序后分页，
     * 因此 total 描述的是「窗口内条数」。窗口必须显式且有硬上限，不能让调用方的
     * pageSize 无限放大单次查询。
     */
    private static final int HOT_CONTENT_FETCH_SIZE = 100;
    private static final int HOT_CONTENT_MAX_FETCH_SIZE = 1000;
    private static final int DEFAULT_HOT_CONTENT_PAGE_SIZE = 10;
    private static final int MAX_HOT_CONTENT_PAGE_SIZE = 100;

    @Override
    @Cacheable(value = CaffeineCacheConfig.TRENDING_CACHE, key = "'hotPosts:' + #pageNum + ':' + #pageSize")
    @Transactional(readOnly = true)
    public IPage<HotPostVO> getHotPosts(int pageNum, int pageSize) {
        LocalDate end = LocalDate.now().plusDays(1);
        return baseMapper.selectHotPosts(new Page<>(pageNum, pageSize), end.minusDays(TRENDING_DAYS), end);
    }

    // 在 LIMIT 前按最终评分选候选；只按点赞数粗排会把高浏览、低点赞的动态挤出窗口。
    private static final String CIRCLE_SCORE_ORDER = "ORDER BY COALESCE(view_count, 0) * " + VIEW_WEIGHT
            + " + COALESCE(like_count, 0) * " + LIKE_WEIGHT
            + " + COALESCE(comment_count, 0) * " + COMMENT_WEIGHT
            + " + COALESCE(repost_count, 0) * " + REPOST_WEIGHT + " DESC, id DESC";

    /**
     * 热门内容聚合分页。
     *
     * <p>C22 契约：本方法在内存里合并「热门文章 + 热门动态」两个来源，两者都只取一个
     * <b>抓取窗口</b>（{@link #HOT_CONTENT_FETCH_SIZE}，随 pageSize 放大但硬上限
     * {@link #HOT_CONTENT_MAX_FETCH_SIZE}），所以 total 是窗口内条数，不是全库条数。
     * 为保证调用方拿到的分页自洽：pageNum 会被钳制到窗口最后一页，而不是返回一个
     * 「空 records + 非零 total」的幽灵页。</p>
     */
    @Override
    @Cacheable(value = CaffeineCacheConfig.TRENDING_CACHE, key = "'hotContent:' + #pageNum + ':' + #pageSize")
    @Transactional(readOnly = true)
    public IPage<HotContentVO> getHotContent(int pageNum, int pageSize) {
        int safePageSize = pageSize < 1 ? DEFAULT_HOT_CONTENT_PAGE_SIZE : Math.min(pageSize, MAX_HOT_CONTENT_PAGE_SIZE);
        int safePageNum = pageNum < 1 ? 1 : pageNum;
        int fetchSize = Math.min(Math.max(safePageSize * 2, HOT_CONTENT_FETCH_SIZE), HOT_CONTENT_MAX_FETCH_SIZE);

        // 文章快照按自然日，动态沿用最近七天的滚动窗口。两个候选集都不需要全库 COUNT。
        LocalDateTime now = LocalDateTime.now();
        LocalDate end = now.toLocalDate().plusDays(1);
        List<HotContentVO> merged = new ArrayList<>(baseMapper.selectHotArticleCards(
                end.minusDays(TRENDING_DAYS), end, fetchSize));
        for (HotContentVO article : merged) {
            article.setType(0);
            article.setImages(List.of());
            article.setTopics(List.of());
        }
        var circleQuery = new LambdaQueryWrapper<CirclePost>()
                .select(CirclePost::getId, CirclePost::getUserId, CirclePost::getContent, CirclePost::getImageUrls,
                        CirclePost::getTags, CirclePost::getTopicIds, CirclePost::getLikeCount, CirclePost::getCommentCount,
                        CirclePost::getRepostCount, CirclePost::getViewCount, CirclePost::getCreateTime)
                .eq(CirclePost::getStatus, 1)
                .eq(CirclePost::getVisibility, 0)
                .ge(CirclePost::getCreateTime, now.minusDays(TRENDING_DAYS))
                .last(CIRCLE_SCORE_ORDER);
        List<CirclePost> circles = circlePostMapper.selectPage(new Page<>(1, fetchSize, false), circleQuery).getRecords();
        merged.addAll(convertCirclesToHotContent(circles));
        merged.sort(Comparator.comparingDouble(HotContentVO::getScore).reversed());

        // 内存分页：total 只描述窗口，pageNum 钳制到最后一页，避免幽灵页
        int total = merged.size();
        int lastPage = total == 0 ? 1 : (total + safePageSize - 1) / safePageSize;
        int clampedPageNum = Math.min(safePageNum, lastPage);
        int fromIndex = (clampedPageNum - 1) * safePageSize;
        int toIndex = Math.min(fromIndex + safePageSize, total);

        Page<HotContentVO> resultPage = new Page<>(clampedPageNum, safePageSize, total);
        var records = new ArrayList<>(merged.subList(fromIndex, toIndex));
        fillPageDetails(records);
        resultPage.setRecords(records);
        return resultPage;
    }

    /** 只加载实际返回页的作者和文章标签，动态与文章共用一次作者查询。 */
    private void fillPageDetails(List<HotContentVO> records) {
        List<Long> userIds = records.stream().map(HotContentVO::getUserId).filter(Objects::nonNull).distinct().toList();
        Map<Long, SysUser> users = userIds.isEmpty() ? Map.of() : sysUserMapper.selectList(
                new LambdaQueryWrapper<SysUser>()
                        .select(SysUser::getId, SysUser::getUsername, SysUser::getNickname, SysUser::getAvatar)
                        .in(SysUser::getId, userIds)).stream()
                .collect(Collectors.toMap(SysUser::getId, user -> user));
        List<Long> postIds = records.stream().filter(item -> item.getType() == 0).map(HotContentVO::getId).toList();
        Map<Long, List<String>> tags = postIds.isEmpty() ? Map.of() : blogPostTagMapper.selectTagsForPosts(postIds)
                .stream().collect(Collectors.groupingBy(PostTagRow::postId,
                        Collectors.mapping(PostTagRow::name, Collectors.toList())));

        for (HotContentVO item : records) {
            SysUser user = item.getUserId() == null ? null : users.get(item.getUserId());
            if (user != null) {
                item.setUsername(user.getUsername());
                item.setNickname(user.getNickname());
                item.setAvatar(user.getAvatar());
            }
            if (item.getType() == 0) {
                item.setTags(tags.getOrDefault(item.getId(), List.of()));
            }
        }
    }

    private List<HotContentVO> convertCirclesToHotContent(List<CirclePost> circles) {
        if (circles.isEmpty()) return Collections.emptyList();

        // 批量查询话题名称
        Map<Long, String> topicNameMap = getTopicNames(circles);

        List<HotContentVO> result = new ArrayList<>();
        for (CirclePost circle : circles) {
            int likes = circle.getLikeCount() != null ? circle.getLikeCount() : 0;
            int comments = circle.getCommentCount() != null ? circle.getCommentCount() : 0;
            int reposts = circle.getRepostCount() != null ? circle.getRepostCount() : 0;
            long views = circle.getViewCount() != null ? circle.getViewCount() : 0L;
            double score = views * VIEW_WEIGHT + likes * LIKE_WEIGHT
                    + comments * COMMENT_WEIGHT + reposts * REPOST_WEIGHT;

            HotContentVO vo = new HotContentVO();
            vo.setId(circle.getId());
            vo.setTitle("");
            vo.setContent(circle.getContent());
            vo.setUserId(circle.getUserId());

            vo.setType(1);
            vo.setLikeCount((long) likes);
            vo.setCommentCount((long) comments);
            vo.setShareCount((long) reposts);
            vo.setViewCount(circle.getViewCount() != null ? circle.getViewCount() : 0L);

            List<String> images = new ArrayList<>();
            if (StrUtil.isNotBlank(circle.getImageUrls())) {
                images = cn.hutool.json.JSONUtil.toList(circle.getImageUrls(), String.class);
            }
            vo.setImages(images);

            List<String> tags = new ArrayList<>();
            if (StrUtil.isNotBlank(circle.getTags())) {
                tags = cn.hutool.json.JSONUtil.toList(circle.getTags(), String.class);
            }
            vo.setTags(tags);

            List<String> topicNames = new ArrayList<>();
            if (circle.getTopicIds() != null) {
                for (Long topicId : circle.getTopicIds()) {
                    String name = topicNameMap.get(topicId);
                    if (name != null) topicNames.add(name);
                }
            }
            vo.setTopics(topicNames);

            vo.setCreateTime(circle.getCreateTime());
            vo.setScore(score);
            result.add(vo);
        }
        return result;
    }

    private Map<Long, String> getTopicNames(List<CirclePost> circles) {
        Set<Long> allTopicIds = new HashSet<>();
        for (CirclePost circle : circles) {
            if (circle.getTopicIds() != null) {
                allTopicIds.addAll(circle.getTopicIds());
            }
        }
        if (allTopicIds.isEmpty()) return Collections.emptyMap();

        return topicMapper.selectList(new LambdaQueryWrapper<Topic>()
                        .select(Topic::getId, Topic::getName)
                        .eq(Topic::getStatus, 1)
                        .in(Topic::getId, allTopicIds)).stream()
                .collect(Collectors.toMap(Topic::getId, Topic::getName, (a, b) -> a));
    }

    @Override
    @Transactional(readOnly = true)
    @Cacheable(value = CaffeineCacheConfig.TRENDING_CACHE, key = "'hotTags'")
    public IPage<HotTagVO> getHotTags() {
        // 与标签索引共用文章写入时会失效的缓存区，避免删除或发布文章后沿用旧计数。
        int limit = 20;
        List<HotTagVO> tags = blogTagMapper.selectHotTags(limit);
        Page<HotTagVO> result = new Page<>(1, limit, tags.size());
        result.setRecords(tags);
        return result;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    @CacheEvict(value = CaffeineCacheConfig.TRENDING_CACHE, allEntries = true)
    public void updatePostTrending(Long postId) {
        BlogPost post = blogPostMapper.selectOne(publishedTrendingCounters().eq(BlogPost::getId, postId));
        if (post != null) {
            // 每日唯一键保证幂等，无需先读当天的记录。
            baseMapper.upsert(buildTrending(post, LocalDate.now()));
        }
    }

    /** 单篇刷新与定时重算都只需四项计数；@TableLogic 自动排除回收站。 */
    private static LambdaQueryWrapper<BlogPost> publishedTrendingCounters() {
        return new LambdaQueryWrapper<BlogPost>()
                .select(BlogPost::getId, BlogPost::getViewCount, BlogPost::getLikeCount,
                        BlogPost::getCommentCount, BlogPost::getShareCount)
                .eq(BlogPost::getStatus, PostStatus.PUBLISHED.getValue());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    @CacheEvict(value = {CaffeineCacheConfig.TRENDING_CACHE, CaffeineCacheConfig.HOT_TAGS_CACHE}, allEntries = true)
    @Scheduled(cron = "0 0 0 * * ?", zone = "Asia/Shanghai") // 每天凌晨执行
    public void scheduledUpdateAllTrending() {
        LocalDate today = LocalDate.now();
        // 从大到小按主键续读，不做 COUNT 或深翻页，也不追逐任务启动后新增的自增 ID。
        Long beforeId = null;
        while (true) {
            List<BlogPost> posts = blogPostMapper.selectPage(new Page<>(1, TRENDING_SCAN_SIZE, false),
                            publishedTrendingCounters()
                                    .lt(beforeId != null, BlogPost::getId, beforeId)
                                    .orderByDesc(BlogPost::getId))
                    .getRecords();
            if (posts.isEmpty()) {
                break;
            }

            flushTrendingBatch(posts.stream().map(post -> buildTrending(post, today)).toList());
            if (posts.size() < TRENDING_SCAN_SIZE) {
                break;
            }
            beforeId = posts.getLast().getId();
        }

        // 更新话题热度分数与动态数（基于关联的已发布文章和校友圈动态）
        // 说明：这两条是全表重算，但只在每天凌晨 00:00 执行一次，且 topicMapper 的语句本身
        // 是单条 UPDATE ... SET col = (相关子查询)，不存在 Java 侧循环，因此保留不降频。
        topicMapper.recalculateAllTrendingScore();
        topicMapper.recalculateAllPostCount();
        log.debug("定时任务: 更新所有话题的热度分数与动态数完成");
    }

    private static final int TRENDING_SCAN_SIZE = 1000;

    /** 单次批量 upsert 的最大行数：控制 SQL 长度与绑定变量数（SQLite 默认变量上限 999/32766）。 */
    private static final int TRENDING_BATCH_SIZE = 500;

    /**
     * 把整批趋势记录按 {@link #TRENDING_BATCH_SIZE} 分块写入，语义与逐条 upsert 等价
     * （同一篇文章同一天只保留一行；命中唯一键时复位 is_deleted）。
     */
    private void flushTrendingBatch(List<BlogTrending> trendings) {
        for (int from = 0; from < trendings.size(); from += TRENDING_BATCH_SIZE) {
            int to = Math.min(from + TRENDING_BATCH_SIZE, trendings.size());
            baseMapper.upsertBatch(trendings.subList(from, to));
        }
    }

    /**
     * 由文章快照构造当天的趋势记录（不做任何 IO）。
     */
    private BlogTrending buildTrending(BlogPost post, LocalDate today) {
        // 计算热度评分（使用 null-safe 取值）
        double score = (post.getViewCount() != null ? post.getViewCount().doubleValue() : 0) * VIEW_WEIGHT
                + (post.getLikeCount() != null ? post.getLikeCount() : 0) * LIKE_WEIGHT
                + (post.getCommentCount() != null ? post.getCommentCount() : 0) * COMMENT_WEIGHT
                + (post.getShareCount() != null ? post.getShareCount() : 0) * REPOST_WEIGHT;

        BlogTrending trending = new BlogTrending();
        trending.setPostId(post.getId());
        trending.setScore(score);
        trending.setViewCount(post.getViewCount() != null ? post.getViewCount().intValue() : 0);
        // MySQL/SQLite 的 like_count/comment_count 是 NOT NULL：这里必须显式落 0，不能绑定 null
        trending.setLikeCount(post.getLikeCount() != null ? post.getLikeCount() : 0);
        trending.setCommentCount(post.getCommentCount() != null ? post.getCommentCount() : 0);
        trending.setStatDate(today);
        return trending;
    }
}