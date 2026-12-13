package com.selfblog.service.post.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.selfblog.common.enums.IsDeleted;
import com.selfblog.common.enums.PostStatus;
import com.selfblog.common.exception.BusinessException;
import com.selfblog.config.cache.CaffeineCacheConfig;
import com.selfblog.dto.post.AdminPostQueryRequest;
import com.selfblog.dto.post.PostAdvancedSearchRequest;
import com.selfblog.dto.post.PostCreateRequest;
import com.selfblog.dto.post.PostQueryRequest;
import com.selfblog.dto.post.SaveDraftRequest;
import com.selfblog.entity.*;
import com.selfblog.mapper.*;
import com.selfblog.service.post.BlogPostService;
import com.selfblog.service.content.TopicService;
import com.selfblog.service.content.TrendingService;
import com.selfblog.service.post.BlogTagService;
import com.selfblog.service.post.PostInteractionService;
import com.selfblog.service.post.PostPublishService;
import com.selfblog.service.post.PostQueryService;
import com.selfblog.service.post.PostRevisionService;
import com.selfblog.service.post.PostTrashService;
import com.selfblog.service.social.NotificationService;
import com.selfblog.service.seo.SeoAutoGenerationTrigger;
import com.selfblog.utils.HtmlSanitizer;
import com.selfblog.utils.PostContentFingerprint;
import com.selfblog.vo.post.ArchivePostVO;
import com.selfblog.vo.post.AdjacentPostVO;
import com.selfblog.vo.post.PostDetailResponse;
import com.selfblog.vo.post.PostListResponse;
import com.selfblog.vo.post.RandomPostVO;
import com.selfblog.vo.post.RelatedPostVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 文章服务实现类 — 负责核心 CRUD（创建、更新、删除、审核）
 * 查询和交互方法已委托给 PostQueryService 和 PostInteractionService
 */
@Slf4j
@Service
public class BlogPostServiceImpl extends ServiceImpl<BlogPostMapper, BlogPost> implements BlogPostService {

    @Autowired
    private BlogPostTagMapper blogPostTagMapper;

    @Autowired
    private BlogTagMapper blogTagMapper;

    @Autowired
    private SysUserMapper sysUserMapper;

    @Autowired
    private BlogCommentMapper blogCommentMapper;

    @Autowired
    private BlogLikeMapper blogLikeMapper;

    @Autowired
    private BlogCollectMapper blogCollectMapper;

    @Autowired
    private HtmlSanitizer htmlSanitizer;

    @Autowired
    private BlogDraftMapper blogDraftMapper;

    @Autowired
    private NotificationService notificationService;

    @Autowired
    private TrendingService trendingService;

    @Autowired
    private BlogTagService blogTagService;

    @Autowired
    private TopicService topicService;

    @Autowired
    private TopicMapper topicMapper;

    @Autowired
    private PostQueryService postQueryService;

    @Autowired
    private PostInteractionService postInteractionService;

    /**
     * 发布后自动生成 SEO 的异步触发器（独立 Bean，{@code @Async} 才能生效）。
     * 只在「AI 辅助已启用 + 开启发布后自动生成 + 接口地址与 Key 齐全」时才真正派发。
     */
    @Autowired
    private SeoAutoGenerationTrigger seoAutoGenerationTrigger;

    @Autowired
    private PostPublishService postPublishService;

    @Autowired
    private PostTrashService postTrashService;

    @Autowired
    private PostRevisionService postRevisionService;

    /**
     * 发布后补 SEO 的兜底调用：<b>吞掉一切异常</b>。
     *
     * <p>触发器本身已经做了异步与 try/catch，但这里再包一层是有意的：
     * 「文章保存成功」是主流程，SEO 只是附属产物。哪怕将来有人把触发器改成
     * 同步实现、或线程池拒绝策略抛异常，也不能让作者的文章保存失败。</p>
     */
    private void fireSeoAfterCommit(Long postId) {
        try {
            seoAutoGenerationTrigger.fireAfterCommit(postId);
        } catch (Exception e) {
            log.warn("发布后自动生成 SEO 派发失败，已忽略：postId={}, error={}", postId, e.getClass().getSimpleName());
        }
    }

    private void validatePostRequest(PostCreateRequest request) {
        if (request.getTitle() == null || request.getTitle().trim().isEmpty()) {
            throw new BusinessException(400, "文章标题不能为空");
        }
        if (request.getContent() == null || request.getContent().trim().isEmpty()) {
            throw new BusinessException(400, "文章内容不能为空");
        }
        if (request.getTitle().length() > 200) {
            throw new BusinessException(400, "文章标题不能超过200字符");
        }
        if (request.getContent() != null && request.getContent().length() > 300000) {
            throw new BusinessException(400, "文章内容不能超过30万字符");
        }
    }

    // ==================== 核心 CRUD ====================

    @Override
    @CacheEvict(value = {CaffeineCacheConfig.TRENDING_CACHE, CaffeineCacheConfig.STATS_CACHE, CaffeineCacheConfig.FEED_CACHE}, allEntries = true)
    @Transactional(rollbackFor = Exception.class)
    public Long createPost(PostCreateRequest request, Long userId, boolean isAdmin) {
        validatePostRequest(request);

        // 置顶权限与排期时间都在写库之前校验；任何一项不合法都不留下半篇文章
        if (Boolean.TRUE.equals(request.getPinned()) && !isAdmin) {
            throw new BusinessException(403, "仅管理员可以置顶文章");
        }
        LocalDateTime scheduledAt = postPublishService.resolveScheduledAt(request.getScheduledAt());

        String sanitizedTitle = htmlSanitizer.sanitizeRichText(request.getTitle());
        String sanitizedSummary = htmlSanitizer.sanitizeRichText(request.getSummary());
        String sanitizedContent = htmlSanitizer.sanitizeMarkdown(request.getContent());

        List<Long> tagIds = resolveTagIds(request.getTagIds(), request.getTagNames());
        if (tagIds != null && !tagIds.isEmpty()) {
            validateTagIds(tagIds);
        }

        BlogPost post = new BlogPost();
        post.setUserId(userId);
        post.setTitle(sanitizedTitle);
        post.setSummary(sanitizedSummary);
        post.setContent(sanitizedContent);
        post.setCategory(request.getCategory() != null ? htmlSanitizer.sanitizePlainText(request.getCategory()) : "默认分类");
        post.setViewCount(0L);
        post.setLikeCount(0);
        post.setCommentCount(0);
        post.setCollectCount(0);
        // 传了定时时间就是「定时发布中」而不是立即上线；两列必须一起写（见 PostPublishServiceImpl）
        post.setStatus(scheduledAt != null ? PostStatus.SCHEDULED.getValue() : PostStatus.PUBLISHED.getValue());
        post.setScheduledAt(scheduledAt);
        if (Boolean.TRUE.equals(request.getPinned())) {
            post.setPinnedAt(LocalDateTime.now());
        }
        post.setCoverUrl(request.getCoverImage());
        if (request.getTopicIds() != null && !request.getTopicIds().isEmpty()) {
            post.setTopicIds(cn.hutool.json.JSONUtil.toJsonStr(request.getTopicIds()));
        }

        this.save(post);

        if (tagIds != null && !tagIds.isEmpty()) {
            savePostTags(post.getId(), tagIds);
        }

        // 更新关联话题的计数——只对真正上线的文章。定时发布的文章要等后台任务把它改成已发布时才计入，
        // 否则等待期里 blog_topic.post_count 会虚高（全站统计都按 status = 1 算）。
        if (post.isPublished()) {
            incrementTopicCounts(parseTopicIds(post.getTopicIds()));
        }

        log.info("文章创建成功: postId={}, userId={}, title={}, status={}", post.getId(), userId, post.getTitle(), post.getStatus());

        // 发布即上线：事务提交后再异步补 SEO 元数据（失败静默回落到派生值，不影响本次保存）。
        // 定时文章等真正发布时再补（PostPublishServiceImpl.afterPublish）。
        if (post.isPublished()) {
            fireSeoAfterCommit(post.getId());
        }
        return post.getId();
    }

    @Override
    @CacheEvict(value = {CaffeineCacheConfig.TRENDING_CACHE, CaffeineCacheConfig.STATS_CACHE, CaffeineCacheConfig.FEED_CACHE}, allEntries = true)
    @Transactional(rollbackFor = Exception.class)
    public Long createPost(PostCreateRequest request, Long userId) {
        // 两参重载若只靠三参方法上的注解，内部调用属于自调用，注解不会生效，故此处同样声明驱逐
        return createPost(request, userId, false);
    }

    @Override
    @CacheEvict(value = {CaffeineCacheConfig.TRENDING_CACHE, CaffeineCacheConfig.STATS_CACHE, CaffeineCacheConfig.CATEGORY_CACHE, CaffeineCacheConfig.FEED_CACHE}, allEntries = true)
    @Transactional(rollbackFor = Exception.class)
    public void updatePost(PostCreateRequest request, Long userId, boolean isAdmin) {
        if (request.getId() == null) {
            throw new BusinessException(400, "文章ID不能为空");
        }
        validatePostRequest(request);

        if (userId == null) {
            throw new BusinessException(401, "用户未登录");
        }
        if (request.getPinned() != null && !isAdmin) {
            throw new BusinessException(403, "仅管理员可以置顶文章");
        }

        String sanitizedTitle = htmlSanitizer.sanitizeRichText(request.getTitle());
        String sanitizedSummary = htmlSanitizer.sanitizeRichText(request.getSummary());
        String sanitizedContent = htmlSanitizer.sanitizeMarkdown(request.getContent());

        // 是否提交了标签载荷：null 表示“本次不修改标签”，空列表表示“清空全部标签”。
        // 必须与“没提交”区分开——旧实现无条件先删 blog_post_tag 再判断 tagIds 是否为空，
        // 于是任何省略标签的局部更新（例如只改标题）都会静默清掉该文章的全部标签。
        boolean tagPayloadPresent = request.getTagIds() != null || request.getTagNames() != null;

        List<Long> tagIds = resolveTagIds(request.getTagIds(), request.getTagNames());
        if (tagIds != null && !tagIds.isEmpty()) {
            validateTagIds(tagIds);
        }

        BlogPost post = this.getById(request.getId());
        if (post == null) {
            throw new BusinessException(404, "文章不存在");
        }
        if (!Objects.equals(userId, post.getUserId()) && !isAdmin) {
            throw new BusinessException(403, "无权修改此文章");
        }
        // 线上文章不能「悄悄撤回再定时」：定时只对尚未上线的文章有意义
        LocalDateTime scheduledAt = postPublishService.resolveScheduledAt(request.getScheduledAt());
        if (scheduledAt != null && post.isPublished()) {
            throw new BusinessException(400, "已发布的文章不能改为定时发布");
        }
        boolean wasPublished = post.isPublished();

        // ---- 修订历史：在改动任何东西之前，把文章现在的样子存一份 ----
        // 指纹按「这次保存最终会写进去的值」计算：分类没传就保持原值，标签没传就保持原关联。
        List<Long> currentTagIds = postTagIds(post.getId());
        List<Long> nextTagIds = tagPayloadPresent && tagIds != null ? tagIds : currentTagIds;
        String nextCategory = request.getCategory() != null
                ? htmlSanitizer.sanitizePlainText(request.getCategory()) : post.getCategory();
        String nextTopicIdsJson = request.getTopicIds() != null && !request.getTopicIds().isEmpty()
                ? cn.hutool.json.JSONUtil.toJsonStr(request.getTopicIds()) : null;
        saveRevisionQuietly(post, currentTagIds, PostContentFingerprint.of(sanitizedTitle, sanitizedContent,
                sanitizedSummary, nextCategory, request.getCoverImage(), nextTopicIdsJson, nextTagIds), userId);

        // 先留存旧值（下面会就地覆盖实体字段），供「清空列」判断使用
        String oldTopicIdsJson = post.getTopicIds();
        String oldCoverUrl = post.getCoverUrl();

        post.setTitle(sanitizedTitle);
        post.setSummary(sanitizedSummary);
        post.setContent(sanitizedContent);
        if (request.getCategory() != null) {
            post.setCategory(htmlSanitizer.sanitizePlainText(request.getCategory()));
        }
        post.setCoverUrl(request.getCoverImage());

        // 置顶：pinned 为 null 表示保持现状
        if (Boolean.TRUE.equals(request.getPinned()) && post.getPinnedAt() == null) {
            post.setPinnedAt(LocalDateTime.now());
        }
        // 重新排期（或把待审核/已驳回的文章改成定时）。已经在定时的文章没传时间就保持原排期
        if (scheduledAt != null) {
            post.setStatus(PostStatus.SCHEDULED.getValue());
            post.setScheduledAt(scheduledAt);
        }

        // 计算话题变更并更新计数
        Set<Long> oldTopicIds = parseTopicIds(oldTopicIdsJson);
        Set<Long> newTopicIds;
        if (request.getTopicIds() != null && !request.getTopicIds().isEmpty()) {
            post.setTopicIds(cn.hutool.json.JSONUtil.toJsonStr(request.getTopicIds()));
            newTopicIds = new java.util.HashSet<>(request.getTopicIds());
        } else {
            post.setTopicIds(null);
            newTopicIds = java.util.Collections.emptySet();
        }
        // 话题计数只对已上线的文章维护：未上线的文章从未被计入（上线时由 afterPublish 一次性计入）
        if (wasPublished) {
            // 减少被移除的话题计数
            for (Long tid : oldTopicIds) {
                if (!newTopicIds.contains(tid)) {
                    topicMapper.decrementPostCount(tid);
                }
            }
            // 增加新增的话题计数
            for (Long tid : newTopicIds) {
                if (!oldTopicIds.contains(tid)) {
                    topicMapper.incrementPostCount(tid);
                }
            }
        }

        if (post.getStatus() == null) {
            post.setStatus(PostStatus.PUBLISHED.getValue());
        }

        this.updateById(post);

        // 「清空」路径（话题/封面/置顶/驳回原因）：updateById 的默认字段策略是 NOT_NULL，null 字段会被
        // 从 SET 子句里整个剔除——旧实现 topic_ids 已在实体上置 null，计数也已经减掉了，
        // 但落库时 topic_ids 列被剔除，旧话题数组仍挂在行上，计数与数据从此漂移。
        // cover_url 同理：新封面为 null 时「清除封面」静默失效。
        // 这里用 update(null, wrapper) 显式 .set(...) 把列真的写成 NULL（参考 SeoMetadataService.save）。
        // update(null, wrapper) 没有实体可供 MetaObjectHandler 填充 updateTime，必须手动写。
        // 非空更新仍走上面的 updateById：仅当确有列要清成 NULL 时才追加这条定向 UPDATE，
        // 两语句同处一个事务，语义与非空路径完全等价。
        boolean topicsCleared = newTopicIds.isEmpty()
                && oldTopicIdsJson != null && !oldTopicIdsJson.isEmpty();
        boolean coverCleared = request.getCoverImage() == null && oldCoverUrl != null;
        boolean pinCleared = Boolean.FALSE.equals(request.getPinned()) && post.getPinnedAt() != null;
        boolean rejectReasonCleared = scheduledAt != null && post.getRejectReason() != null;
        if (topicsCleared || coverCleared || pinCleared || rejectReasonCleared) {
            LambdaUpdateWrapper<BlogPost> clear = new LambdaUpdateWrapper<BlogPost>()
                    .eq(BlogPost::getId, post.getId());
            if (topicsCleared) {
                clear.set(BlogPost::getTopicIds, null);
            }
            if (coverCleared) {
                clear.set(BlogPost::getCoverUrl, null);
            }
            if (pinCleared) {
                clear.set(BlogPost::getPinnedAt, null);
            }
            if (rejectReasonCleared) {
                // 被驳回的文章改成定时发布后，旧的驳回原因不再成立
                clear.set(BlogPost::getRejectReason, null);
            }
            clear.set(BlogPost::getUpdateTime, LocalDateTime.now());
            this.update(null, clear);
        }

        if (tagPayloadPresent) {
            // 只有请求确实带了标签载荷才重建关联：null = 保持原标签不变，[] = 清空。
            LambdaQueryWrapper<BlogPostTag> wrapper = new LambdaQueryWrapper<>();
            wrapper.eq(BlogPostTag::getPostId, post.getId());
            blogPostTagMapper.delete(wrapper);

            if (tagIds != null && !tagIds.isEmpty()) {
                savePostTags(post.getId(), tagIds);
            }
        }

        // 仅对已发布文章补 SEO；事务提交后异步执行，失败静默回落，不影响保存结果。
        if (PostStatus.PUBLISHED.getValue() == post.getStatus()) {
            fireSeoAfterCommit(post.getId());
        }
    }

    @Override
    @CacheEvict(value = {CaffeineCacheConfig.TRENDING_CACHE, CaffeineCacheConfig.STATS_CACHE, CaffeineCacheConfig.CATEGORY_CACHE, CaffeineCacheConfig.FEED_CACHE}, allEntries = true)
    @Transactional(rollbackFor = Exception.class)
    public void updatePost(PostCreateRequest request, Long userId) {
        // 两参重载若只靠三参方法上的注解，内部调用属于自调用，注解不会生效，故此处同样声明驱逐
        updatePost(request, userId, false);
    }

    @Override
    @CacheEvict(value = {CaffeineCacheConfig.TRENDING_CACHE, CaffeineCacheConfig.STATS_CACHE, CaffeineCacheConfig.CATEGORY_CACHE, CaffeineCacheConfig.FEED_CACHE}, allEntries = true)
    @Transactional(rollbackFor = Exception.class)
    public void deletePost(Long postId, Long userId, boolean isAdmin) {
        BlogPost post = this.getById(postId);
        if (post == null) {
            throw new BusinessException(404, "文章不存在");
        }
        if (post.getIsDeleted() != null && post.getIsDeleted() == IsDeleted.DELETED.getValue()) {
            throw new BusinessException(404, "文章不存在");
        }
        if (!Objects.equals(userId, post.getUserId()) && !isAdmin) {
            throw new BusinessException(403, "无权删除此文章");
        }
        softDeletePost(post, userId);
        log.info("文章删除成功: postId={}, userId={}, title={}", postId, userId, post.getTitle());
    }

    /**
     * 作者删除与管理员删除共用的软删除流程，顺序不能变：
     * <ol>
     *   <li>回收站留底（读的还是删除瞬间的原值）；</li>
     *   <li>清零五个计数，再软删除文章行；</li>
     *   <li>级联软删子表行；</li>
     *   <li>回减话题计数（仅已上线的文章曾被计入）。</li>
     * </ol>
     */
    private void softDeletePost(BlogPost post, Long operatorId) {
        postTrashService.recordDeletion(post, operatorId);

        // 先重置计数再软删除：MyBatis-Plus 的逻辑删除会给 UPDATE 追加 AND is_deleted = 0，
        // 软删除之后再更新这些列会匹配 0 行（静默失效）。文章即将删除，五个计数一并清零。
        this.update().set("like_count", 0).set("collect_count", 0)
                .set("comment_count", 0).set("share_count", 0).set("view_count", 0)
                .eq("id", post.getId()).update();

        this.removeById(post.getId());

        cascadeSoftDeletePostChildren(post.getId());

        // 更新关联话题的计数
        if (post.isPublished() && post.getTopicIds() != null && !post.getTopicIds().isEmpty()) {
            for (Long topicId : parseTopicIds(post.getTopicIds())) {
                topicMapper.decrementPostCount(topicId);
            }
        }
    }

    /**
     * 级联软删除文章的子表行：标签关联、评论、点赞、收藏。
     *
     * <p>作者删除与管理员删除必须走同一条级联：旧实现只有 {@code adminDeletePost} 清理
     * {@code blog_comment}，作者自删的文章会留下指向已删除文章的活跃评论行，
     * 统计类查询会一直把它们算进去（F-14）。
     */
    private void cascadeSoftDeletePostChildren(Long postId) {
        LambdaQueryWrapper<BlogPostTag> tagWrapper = new LambdaQueryWrapper<>();
        tagWrapper.eq(BlogPostTag::getPostId, postId);
        blogPostTagMapper.delete(tagWrapper);

        blogCommentMapper.update(null, new LambdaUpdateWrapper<BlogComment>()
                .eq(BlogComment::getPostId, postId)
                .set(BlogComment::getIsDeleted, 1));

        blogLikeMapper.update(null, new LambdaUpdateWrapper<BlogLike>()
                .eq(BlogLike::getPostId, postId)
                .set(BlogLike::getIsDeleted, 1));

        blogCollectMapper.update(null, new LambdaUpdateWrapper<BlogCollect>()
                .eq(BlogCollect::getPostId, postId)
                .set(BlogCollect::getIsDeleted, 1));
    }

    @Override
    @CacheEvict(value = {CaffeineCacheConfig.TRENDING_CACHE, CaffeineCacheConfig.STATS_CACHE, CaffeineCacheConfig.CATEGORY_CACHE, CaffeineCacheConfig.FEED_CACHE}, allEntries = true)
    @Transactional(rollbackFor = Exception.class)
    public void deletePost(Long postId, Long userId) {
        // 两参重载若只靠三参方法上的注解，内部调用属于自调用，注解不会生效，故此处同样声明驱逐
        deletePost(postId, userId, false);
    }

    // ==================== 草稿管理 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long saveDraft(Long userId, SaveDraftRequest request) {
        String sanitizedTitle = request.getTitle() != null ? htmlSanitizer.sanitizeRichText(request.getTitle()) : null;
        String sanitizedSummary = request.getSummary() != null ? htmlSanitizer.sanitizeRichText(request.getSummary()) : null;
        String sanitizedContent = request.getContent() != null ? htmlSanitizer.sanitizeMarkdown(request.getContent()) : null;
        String sanitizedCategory = request.getCategory() != null ? htmlSanitizer.sanitizePlainText(request.getCategory()) : null;
        String sanitizedCoverImage = request.getCoverImage() != null ? htmlSanitizer.sanitizePlainText(request.getCoverImage()) : null;

        List<Long> mergedTagIds = resolveTagIds(request.getTagIds(), request.getTagNames());
        if (mergedTagIds != null && !mergedTagIds.isEmpty()) {
            validateTagIds(mergedTagIds);
        }

        String tagIdsStr = null;
        if (mergedTagIds != null && !mergedTagIds.isEmpty()) {
            tagIdsStr = mergedTagIds.stream()
                    .map(String::valueOf)
                    .collect(Collectors.joining(","));
        }

        if (request.getDraftId() != null) {
            BlogDraft targetDraft = blogDraftMapper.selectById(request.getDraftId());
            if (targetDraft == null) {
                throw new BusinessException(404, "草稿不存在");
            }
            if (!Objects.equals(userId, targetDraft.getUserId())) {
                throw new BusinessException(403, "无权修改此草稿");
            }
            boolean clearSummary = sanitizedSummary == null && targetDraft.getSummary() != null;
            boolean clearCover = sanitizedCoverImage == null && targetDraft.getCoverImage() != null;
            targetDraft.setTitle(sanitizedTitle);
            targetDraft.setContent(sanitizedContent);
            targetDraft.setSummary(sanitizedSummary);
            targetDraft.setCategory(sanitizedCategory);
            targetDraft.setTagIds(tagIdsStr);
            targetDraft.setCoverImage(sanitizedCoverImage);
            targetDraft.setPostId(request.getPostId());
            targetDraft.setTopicId(request.getTopicId());
            blogDraftMapper.updateById(targetDraft);
            clearDraftNullableColumns(targetDraft.getId(), clearSummary, clearCover);
            return targetDraft.getId();
        }

        if (request.getPostId() != null) {
            LambdaQueryWrapper<BlogDraft> postWrapper = new LambdaQueryWrapper<>();
            postWrapper.eq(BlogDraft::getUserId, userId)
                    .eq(BlogDraft::getPostId, request.getPostId());
            BlogDraft existingByPost = blogDraftMapper.selectOne(postWrapper);
            if (existingByPost != null) {
                boolean clearSummary = sanitizedSummary == null && existingByPost.getSummary() != null;
                boolean clearCover = sanitizedCoverImage == null && existingByPost.getCoverImage() != null;
                existingByPost.setTitle(sanitizedTitle);
                existingByPost.setContent(sanitizedContent);
                existingByPost.setSummary(sanitizedSummary);
                existingByPost.setCategory(sanitizedCategory);
                existingByPost.setTagIds(tagIdsStr);
                existingByPost.setCoverImage(sanitizedCoverImage);
                existingByPost.setPostId(request.getPostId());
                existingByPost.setTopicId(request.getTopicId());
                blogDraftMapper.updateById(existingByPost);
                clearDraftNullableColumns(existingByPost.getId(), clearSummary, clearCover);
                return existingByPost.getId();
            }
        }

        BlogDraft draft = new BlogDraft();
        draft.setUserId(userId);
        draft.setTitle(sanitizedTitle);
        draft.setContent(sanitizedContent);
        draft.setSummary(sanitizedSummary);
        draft.setCategory(sanitizedCategory);
        draft.setTagIds(tagIdsStr);
        draft.setCoverImage(sanitizedCoverImage);
        draft.setPostId(request.getPostId());
        draft.setTopicId(request.getTopicId());
        blogDraftMapper.insert(draft);
        return draft.getId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteDraft(Long draftId, Long userId, boolean isAdmin) {
        BlogDraft draft = blogDraftMapper.selectById(draftId);
        if (draft == null) {
            throw new BusinessException(404, "草稿不存在");
        }
        if (!Objects.equals(userId, draft.getUserId()) && !isAdmin) {
            throw new BusinessException(403, "无权删除此草稿");
        }

        blogDraftMapper.deleteById(draftId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteDraft(Long draftId, Long userId) {
        // 草稿不参与任何具名缓存，三参重载也没有 @CacheEvict，这里无需重复声明
        deleteDraft(draftId, userId, false);
    }

    /**
     * 草稿的 summary / coverImage 允许被「清空」，但 {@code updateById(entity)} 的默认字段
     * 策略是 NOT_NULL，null 字段会被从 SET 子句里剔除，「清空摘要/封面」会静默失效。
     * 这里对确需清空的列用 {@code update(null, wrapper)} 显式 {@code .set(...)} 落 NULL
     * （参考 {@code SeoMetadataService.save}）；{@code update(null, wrapper)} 没有实体可供
     * MetaObjectHandler 填充 updateTime，必须手动写。
     *
     * <p><b>决策记录：只处理 summary / coverImage 两列。</b>草稿编辑器（PostEdit.vue）
     * 保存时总是提交全部字段（清掉摘要/封面后发的是 {@code ""} 而不是缺省字段），因此
     * 字段为 {@code null} 只会来自直接调 API 的客户端，按「本次就要清空」处理是安全的；
     * title（有非空校验）、content、category、tagIds 维持既有「null 即不改」的语义不变，
     * 避免局部更新被误伤。两条 update 分支（按 draftId / 按 postId）共用本方法。</p>
     */
    private void clearDraftNullableColumns(Long draftId, boolean clearSummary, boolean clearCover) {
        if (!clearSummary && !clearCover) {
            return;
        }
        LambdaUpdateWrapper<BlogDraft> clear = new LambdaUpdateWrapper<BlogDraft>()
                .eq(BlogDraft::getId, draftId);
        if (clearSummary) {
            clear.set(BlogDraft::getSummary, null);
        }
        if (clearCover) {
            clear.set(BlogDraft::getCoverImage, null);
        }
        clear.set(BlogDraft::getUpdateTime, LocalDateTime.now());
        blogDraftMapper.update(null, clear);
    }

    // ==================== 管理员操作 ====================

    @Override
    @CacheEvict(value = {CaffeineCacheConfig.TRENDING_CACHE, CaffeineCacheConfig.STATS_CACHE, CaffeineCacheConfig.CATEGORY_CACHE, CaffeineCacheConfig.FEED_CACHE}, allEntries = true)
    @Transactional(rollbackFor = Exception.class)
    public void adminDeletePost(Long postId, Long adminId) {
        BlogPost post = this.getById(postId);
        if (post == null) {
            throw new BusinessException(404, "文章不存在");
        }
        if (post.getIsDeleted() != null && post.getIsDeleted() == IsDeleted.DELETED.getValue()) {
            throw new BusinessException(404, "文章不存在");
        }

        // 与作者自删走同一条流程：此前两边各写一份，回收站留底这种新逻辑很容易只加在其中一边
        softDeletePost(post, adminId);

        log.info("管理员删除文章: postId={}, adminId={}, title={}", postId, adminId, post.getTitle());
    }

    @Override
    @CacheEvict(value = {CaffeineCacheConfig.TRENDING_CACHE, CaffeineCacheConfig.STATS_CACHE, CaffeineCacheConfig.CATEGORY_CACHE, CaffeineCacheConfig.FEED_CACHE}, allEntries = true)
    @Transactional(rollbackFor = Exception.class)
    public void approvePost(Long postId, Long reviewerId) {
        BlogPost post = this.getById(postId);
        if (post == null) {
            throw new BusinessException(404, "文章不存在");
        }
        if (post.getIsDeleted() != null && post.getIsDeleted() == IsDeleted.DELETED.getValue()) {
            throw new BusinessException(404, "文章不存在");
        }
        if (post.getStatus() != 0) {
            throw new BusinessException(400, "文章不在待审核状态，无法审核");
        }

        post.setStatus(PostStatus.PUBLISHED.getValue());
        post.setReviewerId(reviewerId);
        post.setReviewTime(LocalDateTime.now());
        post.setRejectReason(null);
        this.updateById(post);

        trendingService.updatePostTrending(postId);

        String approveTitle = "文章审核通过";
        String approveContent = "您的文章《" + post.getTitle() + "》已通过审核，现已正式发布";
        notificationService.sendNotification("AUDIT", approveTitle, approveContent, reviewerId, post.getUserId(), "POST", post.getId());

        log.info("文章审核通过: postId={}, reviewerId={}, title={}", postId, reviewerId, post.getTitle());

        // 审核通过 = 正式发布，同样补一次 SEO；事务提交后异步执行。
        fireSeoAfterCommit(post.getId());
    }

    @Override
    @CacheEvict(value = {CaffeineCacheConfig.TRENDING_CACHE, CaffeineCacheConfig.STATS_CACHE, CaffeineCacheConfig.CATEGORY_CACHE, CaffeineCacheConfig.FEED_CACHE}, allEntries = true)
    @Transactional(rollbackFor = Exception.class)
    public void rejectPost(Long postId, Long reviewerId, String reason) {
        if (reason == null || reason.trim().isEmpty()) {
            throw new BusinessException(400, "驳回原因不能为空");
        }
        if (reason.length() > 500) {
            throw new BusinessException(400, "驳回原因不能超过500字符");
        }

        BlogPost post = this.getById(postId);
        if (post == null) {
            throw new BusinessException(404, "文章不存在");
        }
        if (post.getIsDeleted() != null && post.getIsDeleted() == IsDeleted.DELETED.getValue()) {
            throw new BusinessException(404, "文章不存在");
        }
        if (post.getStatus() != 0) {
            throw new BusinessException(400, "文章不在待审核状态，无法驳回");
        }

        post.setStatus(PostStatus.REJECTED.getValue());
        post.setReviewerId(reviewerId);
        post.setReviewTime(LocalDateTime.now());
        post.setRejectReason(htmlSanitizer.sanitizePlainText(reason));
        this.updateById(post);

        String rejectTitle = "文章审核驳回";
        String rejectContent = "您的文章《" + post.getTitle() + "》未通过审核，驳回原因：" + reason;
        notificationService.sendNotification("AUDIT", rejectTitle, rejectContent, reviewerId, post.getUserId(), "POST", post.getId());

        log.info("文章审核驳回: postId={}, reviewerId={}, reason={}, title={}", postId, reviewerId, reason, post.getTitle());
    }

    // ==================== 修订历史 ====================

    @Override
    @CacheEvict(value = {CaffeineCacheConfig.TRENDING_CACHE, CaffeineCacheConfig.STATS_CACHE,
            CaffeineCacheConfig.CATEGORY_CACHE, CaffeineCacheConfig.FEED_CACHE}, allEntries = true)
    @Transactional(rollbackFor = Exception.class)
    public PostDetailResponse restoreRevision(Long postId, Long revisionId, Long userId, boolean isAdmin) {
        PostRevision revision = postRevisionService.requireRevision(postId, revisionId);
        BlogPost post = this.getById(postId);
        if (post == null) {
            throw new BusinessException(404, "文章不存在");
        }
        if (!Objects.equals(userId, post.getUserId()) && !isAdmin) {
            throw new BusinessException(403, "无权修改此文章");
        }

        PostCreateRequest request = new PostCreateRequest();
        request.setId(postId);
        request.setTitle(revision.getTitle());
        request.setContent(revision.getContent());
        request.setSummary(revision.getSummary());
        request.setCategory(revision.getCategory());
        request.setCoverImage(revision.getCoverUrl());
        request.setTopicIds(BlogPost.parseTopicIds(revision.getTopicIds()));
        // 修订之后被删掉的标签不再还原（关联一个不存在的标签会让标签页指向空内容）
        request.setTagIds(existingTagIds(revision.getTagIds()));

        // 以文章作者的身份走正常更新流程：它会先给「当前状态」再存一条修订（所以这次恢复本身也可以撤销），
        // 再重建标签/话题关联。这里是类内自调用，不经过代理——事务与缓存驱逐由本方法自己的注解负责。
        updatePost(request, post.getUserId(), true);
        log.info("文章恢复到修订：postId={}, revisionId={}, revisionNo={}, operatorId={}",
                postId, revisionId, revision.getRevisionNo(), userId);
        return postQueryService.getPostDetail(postId);
    }

    /**
     * 保存修订历史，<b>吞掉一切异常</b>。
     *
     * <p>修订历史只是「改坏了还能找回来」的安全网。它写不进去最常见的场景是 MySQL 老库升级时
     * 没有执行 {@code migration-selfblog.sql}（缺表），此时文章保存必须照常成功。
     * 快照方法本身不带事务注解，因此这里的异常不会把外层事务标记成只能回滚。</p>
     */
    private void saveRevisionQuietly(BlogPost post, List<Long> currentTagIds, String nextFingerprint, Long operatorId) {
        try {
            postRevisionService.saveRevisionIfChanged(post, currentTagIds, nextFingerprint, operatorId);
        } catch (RuntimeException e) {
            log.error("保存修订历史失败（不影响本次保存）：postId={}", post.getId(), e);
        }
    }

    /** 文章当前的标签 ID。 */
    private List<Long> postTagIds(Long postId) {
        return blogPostTagMapper.selectList(new LambdaQueryWrapper<BlogPostTag>()
                        .select(BlogPostTag::getTagId)
                        .eq(BlogPostTag::getPostId, postId))
                .stream().map(BlogPostTag::getTagId).filter(Objects::nonNull).toList();
    }

    /** 从修订里记录的标签 JSON 中筛出仍然存在的标签 ID。 */
    private List<Long> existingTagIds(String tagIdsJson) {
        List<Long> recorded = BlogPost.parseTopicIds(tagIdsJson);
        if (recorded.isEmpty()) {
            return List.of();
        }
        return blogTagMapper.selectBatchIds(recorded).stream().map(BlogTag::getId).toList();
    }

    private void incrementTopicCounts(Set<Long> topicIds) {
        for (Long topicId : topicIds) {
            topicMapper.incrementPostCount(topicId);
        }
    }

    // ==================== 委托方法 — 查询 ====================

    @Override
    @Transactional(readOnly = true)
    public PostDetailResponse getPostDetail(Long postId) {
        return postQueryService.getPostDetail(postId);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<String, AdjacentPostVO> getAdjacentPosts(Long postId) {
        return postQueryService.getAdjacentPosts(postId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<RelatedPostVO> getRelatedPosts(Long postId) {
        return postQueryService.getRelatedPosts(postId);
    }

    @Override
    @Transactional(readOnly = true)
    public RandomPostVO getRandomPublishedPost() {
        return postQueryService.getRandomPublishedPost();
    }

    @Override
    @Transactional(readOnly = true)
    public List<ArchivePostVO> getArchives() {
        return postQueryService.getArchives();
    }

    @Override
    @Transactional(readOnly = true)
    public IPage<PostListResponse> getPostList(PostQueryRequest request) {
        return postQueryService.getPostList(request);
    }

    @Override
    @Transactional(readOnly = true)
    public IPage<PostListResponse> advancedSearch(PostAdvancedSearchRequest request) {
        return postQueryService.advancedSearch(request);
    }

    @Override
    @Transactional(readOnly = true)
    public List<String> getSearchSuggestions(String keyword) {
        return postQueryService.getSearchSuggestions(keyword);
    }

    @Override
    @Transactional(readOnly = true)
    public IPage<PostListResponse> getMyPosts(Long userId, Integer page, Integer pageSize) {
        return postQueryService.getMyPosts(userId, page, pageSize);
    }

    @Override
    @Transactional(readOnly = true)
    public IPage<PostDetailResponse> getAdminPostList(AdminPostQueryRequest request) {
        return postQueryService.getAdminPostList(request);
    }

    @Override
    @Transactional(readOnly = true)
    public IPage<PostDetailResponse> getReviewList(String keyword, Integer page, Integer pageSize) {
        return postQueryService.getReviewList(keyword, page, pageSize);
    }

    @Override
    @Transactional(readOnly = true)
    public IPage<SaveDraftRequest> getMyDrafts(Long userId, Integer page, Integer pageSize) {
        return postQueryService.getMyDrafts(userId, page, pageSize);
    }

    @Override
    @Transactional(readOnly = true)
    public SaveDraftRequest getLatestDraft(Long userId) {
        return postQueryService.getLatestDraft(userId);
    }

    @Override
    @Transactional(readOnly = true)
    public SaveDraftRequest getDraft(Long draftId, Long userId) {
        return postQueryService.getDraft(draftId, userId);
    }

    // ==================== 委托方法 — 交互 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void incrementViewCount(Long postId, String userKey) {
        postInteractionService.incrementViewCount(postId, userKey);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void incrementViewCount(Long postId) {
        postInteractionService.incrementViewCount(postId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void incrementLikeCount(Long postId) {
        postInteractionService.incrementLikeCount(postId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void decrementLikeCount(Long postId) {
        postInteractionService.decrementLikeCount(postId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void incrementCommentCount(Long postId) {
        postInteractionService.incrementCommentCount(postId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void decrementCommentCount(Long postId, int count) {
        postInteractionService.decrementCommentCount(postId, count);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void syncCommentCount(Long postId) {
        postInteractionService.syncCommentCount(postId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void incrementCollectCount(Long postId) {
        postInteractionService.incrementCollectCount(postId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void decrementCollectCount(Long postId) {
        postInteractionService.decrementCollectCount(postId);
    }

    // ==================== 私有工具方法 ====================

    /**
     * 解析话题 ID：统一走 {@link BlogPost#parseTopicIds(String)}——它同时容忍现行规范
     * 数组文本与旧版双重编码（{@code "[884002]"}）遗留行。否则 createPost 旧实现
     * 写下的文章在编辑/删除时解析不出旧话题，post_count/trending_score 永不回减。
     */
    private Set<Long> parseTopicIds(String topicIdsJson) {
        return new java.util.HashSet<>(BlogPost.parseTopicIds(topicIdsJson));
    }

    private void savePostTags(Long postId, List<Long> tagIds) {
        if (tagIds == null || tagIds.isEmpty()) {
            return;
        }
        blogPostTagMapper.batchInsertPostTags(postId, tagIds);
    }

    private void validateTagIds(List<Long> tagIds) {
        if (tagIds == null || tagIds.isEmpty()) {
            return;
        }
        List<BlogTag> existingTags = blogTagMapper.selectBatchIds(tagIds);
        if (existingTags.size() != tagIds.size()) {
            throw new BusinessException(400, "部分标签ID不存在");
        }
    }

    /**
     * 解析文章标签：tagIds 与 tagNames 是并集，而不是二选一。
     *
     * <p>编辑器会同时提交两个字段（已有标签带 id，新输入的标签只有名字）。
     * 旧实现只要 tagIds 非空就完全忽略 tagNames，导致“已有标签 + 新标签”混用时
     * 新标签被静默丢弃。这里统一按名字 getOrCreate 后与 id 去重合并。
     */
    private List<Long> resolveTagIds(List<Long> tagIds, List<String> tagNames) {
        Set<Long> resolved = new LinkedHashSet<>();
        if (tagIds != null) {
            for (Long id : tagIds) {
                if (id != null) {
                    resolved.add(id);
                }
            }
        }
        if (tagNames != null) {
            for (String name : tagNames) {
                Long id = blogTagService.getOrCreateTag(name);
                if (id != null) {
                    resolved.add(id);
                }
            }
        }
        return resolved.isEmpty() ? null : List.copyOf(resolved);
    }
}
