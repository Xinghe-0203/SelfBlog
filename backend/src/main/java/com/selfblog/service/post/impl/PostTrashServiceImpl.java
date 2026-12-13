package com.selfblog.service.post.impl;

import cn.hutool.json.JSONUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.selfblog.common.enums.IsDeleted;
import com.selfblog.common.enums.PostStatus;
import com.selfblog.common.exception.BusinessException;
import com.selfblog.entity.BlogCollect;
import com.selfblog.entity.BlogComment;
import com.selfblog.entity.BlogLike;
import com.selfblog.entity.BlogPost;
import com.selfblog.entity.BlogPostTag;
import com.selfblog.entity.PostTrashMeta;
import com.selfblog.mapper.BlogCollectMapper;
import com.selfblog.mapper.BlogCommentMapper;
import com.selfblog.mapper.BlogLikeMapper;
import com.selfblog.mapper.BlogPostMapper;
import com.selfblog.mapper.BlogPostTagMapper;
import com.selfblog.mapper.PostTrashMetaMapper;
import com.selfblog.mapper.TopicMapper;
import com.selfblog.service.content.TrendingService;
import com.selfblog.service.post.PostTrashService;
import com.selfblog.utils.SqlLikeUtils;
import com.selfblog.vo.post.TrashPostVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;

import static com.selfblog.config.cache.CaffeineCacheConfig.CATEGORY_CACHE;
import static com.selfblog.config.cache.CaffeineCacheConfig.FEED_CACHE;
import static com.selfblog.config.cache.CaffeineCacheConfig.STATS_CACHE;
import static com.selfblog.config.cache.CaffeineCacheConfig.TRENDING_CACHE;

/**
 * 回收站的实现。
 *
 * <p>两处与 {@code @TableLogic} 有关的坑，都靠 {@code BlogPostMapper} 里的手写语句绕开：</p>
 * <ul>
 *   <li>{@code BlogPost} 带 {@code @TableLogic}，BaseMapper 的查询与更新会自动追加 {@code is_deleted = 0}，
 *       所以「读出一篇已删除的文章」「把 is_deleted 改回 0」都只能用不带该条件的 XML 语句；</li>
 *   <li>评论/点赞/收藏同理：把它们从 {@code is_deleted = 1} 改回 0 的 UPDATE 也必须手写。</li>
 * </ul>
 *
 * <p>与修订历史一样，{@link #recordDeletion} <b>不挂事务注解、不向外抛异常</b>：留底只是为了让将来
 * 能恢复，绝不能因为它写失败（缺表）而让作者删不了文章。</p>
 */
@Slf4j
@Service
public class PostTrashServiceImpl implements PostTrashService {

    /** 彻底删除时要一并清掉的关联表。名字同时是 purgePostChildren 白名单里的键。 */
    static final List<String> CHILD_TABLES = List.of(
            "blog_comment", "blog_like", "blog_collect", "blog_post_tag", "blog_share", "blog_post_media",
            "guest_comment", "anonymous_post_like", "post_seo", "post_revision", "post_trash_meta");

    private static final int MAX_PAGE_SIZE = 100;

    @Autowired
    private BlogPostMapper blogPostMapper;
    @Autowired
    private BlogPostTagMapper blogPostTagMapper;
    @Autowired
    private BlogCommentMapper blogCommentMapper;
    @Autowired
    private BlogLikeMapper blogLikeMapper;
    @Autowired
    private BlogCollectMapper blogCollectMapper;
    @Autowired
    private PostTrashMetaMapper postTrashMetaMapper;
    @Autowired
    private TopicMapper topicMapper;
    @Autowired
    private TrendingService trendingService;

    // ------------------------------------------------------------------
    // 删除时留底
    // ------------------------------------------------------------------

    @Override
    public void recordDeletion(BlogPost post, Long operatorId) {
        if (post == null || post.getId() == null) {
            return;
        }
        try {
            PostTrashMeta meta = new PostTrashMeta();
            meta.setPostId(post.getId());
            meta.setDeletedBy(operatorId);
            meta.setDeletedAt(LocalDateTime.now());
            meta.setViewCount(post.getViewCount() != null ? post.getViewCount() : 0L);
            meta.setLikeCount(zeroIfNull(post.getLikeCount()));
            meta.setCommentCount(zeroIfNull(post.getCommentCount()));
            meta.setCollectCount(zeroIfNull(post.getCollectCount()));
            meta.setShareCount(zeroIfNull(post.getShareCount()));
            meta.setTopicIds(post.getTopicIds());
            meta.setTagIds(toJson(liveTagIds(post.getId())));
            meta.setCommentIds(toJson(liveIds(new LambdaQueryWrapper<BlogComment>()
                    .select(BlogComment::getId).eq(BlogComment::getPostId, post.getId()), blogCommentMapper)));
            meta.setLikeIds(toJson(liveIds(new LambdaQueryWrapper<BlogLike>()
                    .select(BlogLike::getId).eq(BlogLike::getPostId, post.getId()), blogLikeMapper)));
            meta.setCollectIds(toJson(liveIds(new LambdaQueryWrapper<BlogCollect>()
                    .select(BlogCollect::getId).eq(BlogCollect::getPostId, post.getId()), blogCollectMapper)));
            // 主键就是 post_id：同一篇文章「删除 → 恢复 → 再删除」时旧行已随恢复删掉，
            // 这里仍然先删后插，保证任何情况下都不会因为残留行而插不进去
            postTrashMetaMapper.deleteById(post.getId());
            postTrashMetaMapper.insert(meta);
        } catch (RuntimeException e) {
            log.error("写入回收站快照失败（文章照常删除，但恢复时无法还原计数与关联）：postId={}", post.getId(), e);
        }
    }

    // ------------------------------------------------------------------
    // 列表 / 恢复 / 彻底删除
    // ------------------------------------------------------------------

    @Override
    @Transactional(readOnly = true)
    public IPage<TrashPostVO> listTrash(String keyword, Integer page, Integer pageSize) {
        int pageNum = page == null || page < 1 ? 1 : page;
        int size = pageSize == null || pageSize < 1 ? 10 : Math.min(pageSize, MAX_PAGE_SIZE);
        String pattern = keyword == null || keyword.isBlank() ? null : SqlLikeUtils.containsPattern(keyword.trim());
        return blogPostMapper.selectTrashPage(new Page<>(pageNum, size), pattern);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    @CacheEvict(cacheNames = {TRENDING_CACHE, STATS_CACHE, CATEGORY_CACHE, FEED_CACHE}, allEntries = true)
    public void restore(Long postId, Long operatorId) {
        BlogPost post = requireTrashed(postId);
        // 软删除不改 status，所以文章行自己就记着「删除前是什么状态」
        int status = post.getStatus() != null ? post.getStatus() : PostStatus.PUBLISHED.getValue();
        PostTrashMeta meta = postTrashMetaMapper.selectById(postId);
        LocalDateTime now = LocalDateTime.now();

        int restored = blogPostMapper.restoreFromTrash(postId, now, meta != null,
                meta == null ? 0L : meta.getViewCount(),
                meta == null ? 0 : meta.getLikeCount(),
                meta == null ? 0 : meta.getCommentCount(),
                meta == null ? 0 : meta.getCollectCount(),
                meta == null ? 0 : meta.getShareCount());
        if (restored == 0) {
            throw new BusinessException(404, "回收站中没有这篇文章");
        }

        if (meta != null) {
            List<Long> tagIds = parseIds(meta.getTagIds());
            if (!tagIds.isEmpty()) {
                // upsert：把软删的关联行复位，不存在的补插
                blogPostTagMapper.batchInsertPostTags(postId, tagIds);
            }
            revive(blogPostMapper::reviveComments, parseIds(meta.getCommentIds()));
            revive(blogPostMapper::reviveLikes, parseIds(meta.getLikeIds()));
            revive(blogPostMapper::reviveCollects, parseIds(meta.getCollectIds()));
            postTrashMetaMapper.deleteById(postId);
        }

        // 删除时只有「已发布」的文章才减过话题计数，所以恢复时也只有已发布的才加回来
        if (status == PostStatus.PUBLISHED.getValue()) {
            for (Long topicId : new LinkedHashSet<>(BlogPost.parseTopicIds(post.getTopicIds()))) {
                topicMapper.incrementPostCount(topicId);
            }
            trendingService.updatePostTrending(postId);
        }
        log.info("文章从回收站恢复：postId={}, status={}, operatorId={}, 有快照={}", postId, status, operatorId, meta != null);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    @CacheEvict(cacheNames = {TRENDING_CACHE, STATS_CACHE, CATEGORY_CACHE, FEED_CACHE}, allEntries = true)
    public void purge(Long postId, Long operatorId) {
        requireTrashed(postId);
        for (String table : CHILD_TABLES) {
            blogPostMapper.purgePostChildren(table, postId);
        }
        // 文章行最后删，并带上 is_deleted = 1：读完到删除之间如果有人把它恢复了，这里会是 0 行，整个事务回滚
        if (blogPostMapper.purgePostRow(postId) == 0) {
            throw new BusinessException(409, "文章刚刚被恢复或删除，请刷新后重试");
        }
        log.info("文章已彻底删除：postId={}, operatorId={}", postId, operatorId);
    }

    // ------------------------------------------------------------------
    // 内部
    // ------------------------------------------------------------------

    private BlogPost requireTrashed(Long postId) {
        BlogPost post = postId == null ? null : blogPostMapper.selectForMutation(postId, IsDeleted.DELETED.getValue());
        if (post == null || !Objects.equals(post.getIsDeleted(), IsDeleted.DELETED.getValue())) {
            throw new BusinessException(404, "回收站中没有这篇文章");
        }
        return post;
    }

    private interface Revive {
        int apply(List<Long> ids);
    }

    private static void revive(Revive statement, List<Long> ids) {
        if (!ids.isEmpty()) {
            statement.apply(ids);
        }
    }

    private List<Long> liveTagIds(Long postId) {
        // BlogPostTag 带 @TableLogic：selectList 自动只取 is_deleted = 0 的行
        return blogPostTagMapper.selectList(new LambdaQueryWrapper<BlogPostTag>()
                        .select(BlogPostTag::getTagId).eq(BlogPostTag::getPostId, postId))
                .stream().map(BlogPostTag::getTagId).filter(Objects::nonNull).toList();
    }

    /** 取某篇文章下仍然有效（is_deleted = 0）的子行 ID。 */
    private static <T> List<Long> liveIds(LambdaQueryWrapper<T> wrapper,
                                          com.baomidou.mybatisplus.core.mapper.BaseMapper<T> mapper) {
        return mapper.selectObjs(wrapper).stream()
                .filter(Objects::nonNull)
                .map(value -> ((Number) value).longValue())
                .toList();
    }

    private static String toJson(List<Long> ids) {
        return ids.isEmpty() ? null : JSONUtil.toJsonStr(ids);
    }

    private static List<Long> parseIds(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<Long> ids = JSONUtil.toList(json, Long.class);
            return ids == null ? List.of() : ids;
        } catch (RuntimeException e) {
            log.warn("回收站快照里的 ID 列表无法解析，按空处理：{}", json);
            return List.of();
        }
    }

    private static int zeroIfNull(Integer value) {
        return value == null ? 0 : value;
    }
}
