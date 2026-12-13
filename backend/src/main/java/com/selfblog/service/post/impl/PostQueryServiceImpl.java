package com.selfblog.service.post.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.selfblog.common.enums.IsDeleted;
import com.selfblog.common.enums.PostStatus;
import com.selfblog.common.exception.BusinessException;
import com.selfblog.config.cache.CaffeineCacheConfig;
import com.selfblog.dto.post.AdminPostQueryRequest;
import com.selfblog.dto.post.PostAdvancedSearchRequest;
import com.selfblog.dto.post.PostQueryRequest;
import com.selfblog.dto.post.PostTagRow;
import com.selfblog.dto.post.SaveDraftRequest;
import com.selfblog.entity.*;
import com.selfblog.mapper.*;
import com.selfblog.service.post.PostQueryService;
import com.selfblog.service.content.TopicService;
import com.selfblog.utils.SqlLikeUtils;
import com.selfblog.vo.post.ArchivePostVO;
import com.selfblog.vo.post.AdjacentPostVO;
import com.selfblog.vo.post.PostDetailResponse;
import com.selfblog.vo.post.PostListResponse;
import com.selfblog.vo.post.RandomPostVO;
import com.selfblog.vo.post.RelatedPostVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 帖子查询服务实现 — 负责帖子查询、搜索、分页
 */
@Slf4j
@Service
public class PostQueryServiceImpl extends ServiceImpl<BlogPostMapper, BlogPost> implements PostQueryService {

    @Value("${DB_TYPE:h2}")
    private String dbType;

    /**
     * 「最新」列表的排序：置顶文章在前，多篇置顶之间后置顶的在前；其余按发布时间倒序，
     * 最后用 id 兜底，让同秒发布的文章分页顺序稳定。
     *
     * <p>为什么用 CASE 表达式而不是直接 {@code ORDER BY pinned_at DESC}：{@code pinned_at} 为 NULL
     * 时的排序位置 SQLite / MySQL（NULL 最小，DESC 时排最后）与 H2（NULL 最大，DESC 时排最前）
     * 正好相反，必须显式归一。为什么写成 {@code last(...)}：LambdaQueryWrapper 只能按实体列排序，
     * 放不进表达式；分页插件的 COUNT 优化会自动剥掉 ORDER BY，不会拖慢总数查询。</p>
     */
    static final String PINNED_FIRST_ORDER =
            " ORDER BY CASE WHEN pinned_at IS NULL THEN 1 ELSE 0 END ASC, pinned_at DESC, create_time DESC, id DESC";

    /**
     * 自身的代理引用：getTagsMapByPostIds / getTagsByPostId 上标了 @Cacheable，
     * 但类内部直接调用属于自调用，不会经过缓存代理，那两个缓存区域永远不会被写入。
     * 走 self 才能让注解真正生效；@Lazy 用来打破自引用造成的循环依赖。
     */
    @Autowired
    @Lazy
    private PostQueryService self;

    @Autowired
    private BlogPostTagMapper blogPostTagMapper;

    @Autowired
    private SysUserMapper sysUserMapper;

    @Autowired
    private BlogDraftMapper blogDraftMapper;

    @Autowired
    private TopicService topicService;

    @Override
    @Transactional(readOnly = true)
    public PostDetailResponse getPostDetail(Long postId) {
        BlogPost post = this.getById(postId);
        if (post == null) {
            throw new BusinessException(404, "文章不存在");
        }
        if (post.getIsDeleted() != null && post.getIsDeleted() == IsDeleted.DELETED.getValue()) {
            throw new BusinessException(404, "文章不存在");
        }

        Long currentUserId = com.selfblog.utils.SecurityUtils.getCurrentUserIdOrNull();
        boolean isAuthor = currentUserId != null && currentUserId.equals(post.getUserId());

        if (post.getStatus() == null || post.getStatus() != PostStatus.PUBLISHED.getValue()) {
            if (!isAuthor) {
                throw new BusinessException(404, "文章不存在");
            }
        }

        return assemblePostDetail(post);
    }

    @Override
    @Transactional(readOnly = true)
    public PostDetailResponse getPublishedPostDetail(Long postId) {
        BlogPost post = getOne(new LambdaQueryWrapper<BlogPost>()
                .eq(BlogPost::getId, postId).eq(BlogPost::getStatus, PostStatus.PUBLISHED.getValue()));
        if (post == null) throw new BusinessException(404, "文章不存在");
        return assemblePostDetail(post);
    }

    @Override
    @Transactional(readOnly = true)
    public IPage<BlogPost> getPublishedMetadata(long page, long size) {
        if (page < 1 || size < 1 || size > 1000 || page > Long.MAX_VALUE / size) throw new IllegalArgumentException("Invalid metadata page");
        return page(new Page<>(page, size), new LambdaQueryWrapper<BlogPost>()
                .select(BlogPost::getId, BlogPost::getTitle, BlogPost::getSummary, BlogPost::getCategory,
                        BlogPost::getCoverUrl, BlogPost::getCreateTime, BlogPost::getUpdateTime)
                .eq(BlogPost::getStatus, PostStatus.PUBLISHED.getValue()).orderByAsc(BlogPost::getId));
    }

    @Override
    @Transactional(readOnly = true)
    public List<BlogPost> getRecentPublishedMetadata(int limit) {
        return recentPublished(limit, new LambdaQueryWrapper<BlogPost>()
                .select(BlogPost::getId, BlogPost::getTitle, BlogPost::getSummary, BlogPost::getCreateTime));
    }

    @Override
    @Transactional(readOnly = true)
    public List<BlogPost> getRecentPublishedForFeed(int limit) {
        return recentPublished(limit, new LambdaQueryWrapper<BlogPost>()
                .select(BlogPost::getId, BlogPost::getTitle, BlogPost::getSummary, BlogPost::getCreateTime,
                        BlogPost::getContent, BlogPost::getCategory, BlogPost::getUpdateTime));
    }

    // 旧数据允许缺少发布时间；不同数据库的 NULL 排序规则不同，统一放在有时间的文章之后。
    private static final String RECENT_PUBLISHED_ORDER =
            " ORDER BY CASE WHEN create_time IS NULL THEN 1 ELSE 0 END, create_time DESC, id DESC";

    private List<BlogPost> recentPublished(int limit, LambdaQueryWrapper<BlogPost> query) {
        if (limit < 1 || limit > 100) throw new IllegalArgumentException("Invalid recent post limit");
        // 必须先按时间排序再截取，不能复用 sitemap 按 ID 升序的第一页。
        return page(new Page<>(1, limit, false), query.eq(BlogPost::getStatus, PostStatus.PUBLISHED.getValue())
                .last(RECENT_PUBLISHED_ORDER)).getRecords();
    }

    private PostDetailResponse assemblePostDetail(BlogPost post) {
        PostDetailResponse response = new PostDetailResponse();
        response.setId(post.getId());
        response.setUserId(post.getUserId());
        response.setTitle(post.getTitle());
        response.setSummary(post.getSummary());
        response.setContent(post.getContent());
        response.setCategory(post.getCategory());
        response.setViewCount(post.getViewCount() != null ? post.getViewCount() : 0L);
        response.setLikeCount(post.getLikeCount());
        response.setCommentCount(post.getCommentCount());
        response.setCollectCount(post.getCollectCount());
        response.setStatus(post.getStatus());
        response.setCreateTime(post.getCreateTime());
        response.setUpdateTime(post.getUpdateTime());
        response.setPinnedAt(post.getPinnedAt());
        response.setScheduledAt(post.getScheduledAt());
        response.setCoverImage(post.getCoverUrl());

        SysUser user = sysUserMapper.selectOne(authorFields().eq(SysUser::getId, post.getUserId()));
        if (user != null) {
            response.setUsername(user.getUsername());
            response.setNickname(user.getNickname());
            response.setAvatar(user.getAvatar());
        }

        // A revision restore assembles its response before the write commits and evicts
        // shared caches. Read the just-written tags directly, without publishing them early.
        boolean inWriteTransaction = TransactionSynchronizationManager.isActualTransactionActive()
                && !TransactionSynchronizationManager.isCurrentTransactionReadOnly();
        response.setTags(inWriteTransaction ? getTagsByPostId(post.getId()) : self.getTagsByPostId(post.getId()));

        // 话题是可选元数据。不要调用缺失时抛 404 的话题详情服务：内层事务
        // 会把整个文章读取标为 rollback-only，即使在这里捕获也无法正常提交。
        Long topicId = post.getTopicId();
        if (topicId != null) {
            String name = getTopicNames(List.of(post)).get(topicId);
            if (name != null) {
                response.setTopicId(topicId);
                response.setTopicName(name);
            }
        }

        return response;
    }

    @Override
    // 分字段构造键，避免拼接时 null 与字符串 "null" 或含分隔符的筛选条件发生碰撞。
    @Cacheable(value = CaffeineCacheConfig.TRENDING_CACHE,
            key = "{'postList', #request.pageNum, #request.pageSize, #request.category, #request.sort, "
                    + "#request.keyword, #request.userId, #request.tagId}")
    @Transactional(readOnly = true)
    public IPage<PostListResponse> getPostList(PostQueryRequest request) {
        LambdaQueryWrapper<BlogPost> wrapper = publishedCards();
        filterCards(wrapper, request.getKeyword(), request.getCategory(), request.getUserId(), request.getTagId(), false);
        if ("hot".equals(request.getSort())) {
            wrapper.orderByDesc(BlogPost::getViewCount, BlogPost::getId);
        } else if ("essence".equals(request.getSort())) {
            wrapper.orderByDesc(BlogPost::getLikeCount, BlogPost::getId);
        } else {
            wrapper.last(PINNED_FIRST_ORDER);
        }
        return listPage(new Page<>(request.getPageNum(), request.getPageSize()), wrapper);
    }

    @Override
    @Transactional(readOnly = true)
    public IPage<PostListResponse> advancedSearch(PostAdvancedSearchRequest request) {
        LambdaQueryWrapper<BlogPost> wrapper = publishedCards();
        String keyword = request.getKeyword() == null ? null : request.getKeyword().trim();
        String category = request.getCategory();
        if (category != null && category.trim().isEmpty()) {
            category = null;
        }
        filterCards(wrapper, keyword, category, request.getUserId(), request.getTagId(), true);
        if (request.getTopicId() != null) {
            filterTopic(wrapper, request.getTopicId());
        }

        String sortBy = request.getSortBy();
        if ("view".equalsIgnoreCase(sortBy)) {
            wrapper.orderByDesc(BlogPost::getViewCount, BlogPost::getId);
        } else if ("like".equalsIgnoreCase(sortBy)) {
            wrapper.orderByDesc(BlogPost::getLikeCount, BlogPost::getId);
        } else {
            wrapper.orderByDesc(BlogPost::getCreateTime, BlogPost::getId);
        }
        return listPage(new Page<>(request.getPageNum(), request.getPageSize()), wrapper);
    }

    /** 兼容标准数字数组与旧版双编码数组（见 BlogPost.parseTopicIds），先过滤再分页。 */
    private void filterTopic(LambdaQueryWrapper<BlogPost> wrapper, Long topicId) {
        if ("sqlite".equalsIgnoreCase(dbType)) {
            // SQLite 列是 TEXT，单条历史脏数据不能让整页 json_each 报 malformed JSON。
            String array = "trim(trim(topic_ids), '\"')";
            wrapper.apply("EXISTS (SELECT 1 FROM json_each(CASE WHEN json_valid(" + array + ") THEN "
                    + array + " ELSE '[]' END) item WHERE item.type = 'integer' AND item.key IS NOT NULL "
                    + "AND item.value = {0})", topicId);
        } else if ("mysql".equalsIgnoreCase(dbType)) {
            wrapper.apply("JSON_CONTAINS(CASE WHEN JSON_VALID(JSON_UNQUOTE(topic_ids)) "
                    + "THEN JSON_UNQUOTE(topic_ids) ELSE '[]' END, CAST({0} AS JSON))", topicId);
        } else {
            // H2 测试库没有 JSON_CONTAINS；以数组元素的边界匹配，不能让 12 命中 112。
            wrapper.apply("REGEXP_LIKE(topic_ids, {0})", "(?:\\[|,)\\s*" + topicId + "\\s*(?:,|\\])");
        }
    }

    /** 列表、搜索、我的文章共用卡片投影。正文只用于匹配，不加载到 JVM。 */
    private LambdaQueryWrapper<BlogPost> publishedCards() {
        return new LambdaQueryWrapper<BlogPost>()
                .select(BlogPost::getId, BlogPost::getUserId, BlogPost::getTitle, BlogPost::getSummary,
                        BlogPost::getCategory, BlogPost::getTopicIds, BlogPost::getViewCount, BlogPost::getLikeCount,
                        BlogPost::getCommentCount, BlogPost::getCollectCount, BlogPost::getShareCount,
                        BlogPost::getCreateTime, BlogPost::getPinnedAt, BlogPost::getCoverUrl)
                .eq(BlogPost::getStatus, PostStatus.PUBLISHED.getValue());
    }

    private void filterCards(LambdaQueryWrapper<BlogPost> wrapper, String keyword, String category,
                             Long userId, Long tagId, boolean includeSummary) {
        if (keyword != null && !keyword.isEmpty()) {
            String pattern = SqlLikeUtils.containsPattern(keyword);
            wrapper.and(w -> {
                w.apply("title LIKE {0}" + SqlLikeUtils.ESCAPE_CLAUSE, pattern)
                        .or().apply("content LIKE {0}" + SqlLikeUtils.ESCAPE_CLAUSE, pattern);
                if (includeSummary) {
                    w.or().apply("summary LIKE {0}" + SqlLikeUtils.ESCAPE_CLAUSE, pattern);
                }
            });
        }
        wrapper.eq(category != null && !category.isEmpty(), BlogPost::getCategory, category)
                .eq(userId != null, BlogPost::getUserId, userId);
        if (tagId != null) {
            // 在分页 SQL 内过滤，不把热门标签的所有文章 id 拉到内存再拼成 IN 参数。
            wrapper.apply("id IN (SELECT pt.post_id FROM blog_post_tag pt "
                    + "JOIN blog_tag t ON t.id = pt.tag_id AND t.is_deleted = 0 "
                    + "WHERE pt.tag_id = {0} AND pt.is_deleted = 0)", tagId);
        }
    }

    private IPage<PostListResponse> listPage(Page<BlogPost> page, LambdaQueryWrapper<BlogPost> wrapper) {
        return assemblePage(this.page(page, wrapper), this::convertToListResponse);
    }

    private LambdaQueryWrapper<SysUser> authorFields() {
        return new LambdaQueryWrapper<SysUser>()
                .select(SysUser::getId, SysUser::getUsername, SysUser::getNickname, SysUser::getAvatar);
    }

    @FunctionalInterface
    private interface PostRow<T> {
        T convert(BlogPost post, SysUser author, List<PostDetailResponse.TagVO> tags, String topicName);
    }

    /** 各入口仅决定查询字段和行转换器；作者、标签、话题批量加载与分页元数据共用。 */
    private <T> IPage<T> assemblePage(IPage<BlogPost> postPage, PostRow<T> row) {
        List<BlogPost> posts = postPage.getRecords();
        if (posts.isEmpty()) {
            return new Page<>(postPage.getCurrent(), postPage.getSize(), postPage.getTotal());
        }

        List<Long> userIds = posts.stream()
                .map(BlogPost::getUserId)
                .distinct()
                .collect(Collectors.toList());

        List<Long> postIds = posts.stream()
                .map(BlogPost::getId)
                .collect(Collectors.toList());

        Map<Long, SysUser> userMap = sysUserMapper.selectList(authorFields().in(SysUser::getId, userIds)).stream()
                .collect(Collectors.toMap(SysUser::getId, u -> u, (a, b) -> a));

        Map<Long, List<PostDetailResponse.TagVO>> postTagsMap = self.getTagsMapByPostIds(postIds);

        Map<Long, String> topicNameMap = getTopicNames(posts);

        IPage<T> result = new Page<>(postPage.getCurrent(), postPage.getSize(), postPage.getTotal());
        result.setRecords(posts.stream()
                .map(post -> row.convert(post, userMap.get(post.getUserId()),
                        postTagsMap.get(post.getId()), topicNameMap.get(post.getTopicId())))
                .collect(Collectors.toList()));

        return result;
    }

    @Override
    @Transactional(readOnly = true)
    public List<String> getSearchSuggestions(String keyword) {
        if (keyword == null || keyword.trim().isEmpty()) {
            return Collections.emptyList();
        }

        if (keyword.trim().length() > 200) {
            keyword = keyword.trim().substring(0, 200);
        }

        if (keyword.trim().length() < 2) {
            return Collections.emptyList();
        }

        LambdaQueryWrapper<BlogPost> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(BlogPost::getStatus, 1)
                .ne(BlogPost::getIsDeleted, 1)
                .apply("title LIKE {0}" + SqlLikeUtils.ESCAPE_CLAUSE, SqlLikeUtils.containsPattern(keyword.trim()))
                .select(BlogPost::getTitle)
                .orderByDesc(BlogPost::getViewCount, BlogPost::getId);

        List<BlogPost> posts = this.page(new Page<>(1, 10, false), wrapper).getRecords();
        return posts.stream()
                .map(BlogPost::getTitle)
                .collect(Collectors.toList());
    }

    @Override
    @Transactional(readOnly = true)
    public IPage<PostListResponse> getMyPosts(Long userId, Integer page, Integer pageSize) {
        if (page == null || page < 1) page = 1;
        if (pageSize == null || pageSize < 1) pageSize = 10;
        return listPage(new Page<>(page, pageSize), publishedCards()
                .eq(BlogPost::getUserId, userId)
                .orderByDesc(BlogPost::getCreateTime, BlogPost::getId));
    }

    @Override
    @Transactional(readOnly = true)
    public IPage<PostDetailResponse> getAdminPostList(AdminPostQueryRequest request) {
        Page<BlogPost> page = new Page<>(request.getPageNum(), request.getPageSize());

        LambdaQueryWrapper<BlogPost> wrapper = new LambdaQueryWrapper<>();
        // 列表页只展示标题/摘要/状态/计数，从不渲染正文：整列不取，既省数据库 I/O 也省响应体。
        // 单篇正文上限 30 万字符，原来每页把 10 篇全文都读出来再序列化出去。
        wrapper.select(BlogPost.class, field -> !"content".equals(field.getColumn()))
                .ne(BlogPost::getIsDeleted, 1);

        if (request.getKeyword() != null && !request.getKeyword().trim().isEmpty()) {
            String pattern = SqlLikeUtils.containsPattern(request.getKeyword().trim());
            wrapper.and(w -> w.apply("title LIKE {0}" + SqlLikeUtils.ESCAPE_CLAUSE, pattern)
                    .or()
                    .apply("content LIKE {0}" + SqlLikeUtils.ESCAPE_CLAUSE, pattern));
        }
        if (request.getStatus() != null) {
            wrapper.eq(BlogPost::getStatus, request.getStatus());
        }
        if (request.getPinned() != null) {
            if (request.getPinned()) {
                wrapper.isNotNull(BlogPost::getPinnedAt);
            } else {
                wrapper.isNull(BlogPost::getPinnedAt);
            }
        }
        if (request.getUserId() != null) {
            wrapper.eq(BlogPost::getUserId, request.getUserId());
        }
        if (request.getCategory() != null && !request.getCategory().trim().isEmpty()) {
            wrapper.eq(BlogPost::getCategory, request.getCategory().trim());
        }

        wrapper.orderByDesc(BlogPost::getCreateTime, BlogPost::getId);
        return assemblePage(this.page(page, wrapper), this::convertToListItemResponse);
    }

    @Override
    @Transactional(readOnly = true)
    public IPage<PostDetailResponse> getReviewList(String keyword, Integer page, Integer pageSize) {
        if (page == null || page < 1) page = 1;
        if (pageSize == null || pageSize < 1) pageSize = 10;
        Page<BlogPost> pageObj = new Page<>(page, pageSize);

        LambdaQueryWrapper<BlogPost> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(BlogPost::getStatus, PostStatus.PENDING_REVIEW.getValue());

        if (keyword != null && !keyword.trim().isEmpty()) {
            String pattern = SqlLikeUtils.containsPattern(keyword.trim());
            wrapper.and(w -> w.apply("title LIKE {0}" + SqlLikeUtils.ESCAPE_CLAUSE, pattern)
                    .or()
                    .apply("content LIKE {0}" + SqlLikeUtils.ESCAPE_CLAUSE, pattern));
        }

        wrapper.orderByDesc(BlogPost::getCreateTime, BlogPost::getId);
        return assemblePage(this.page(pageObj, wrapper), this::convertToDetailResponse);
    }

    @Override
    @Transactional(readOnly = true)
    public IPage<SaveDraftRequest> getMyDrafts(Long userId, Integer page, Integer pageSize) {
        if (page == null || page < 1) page = 1;
        if (pageSize == null || pageSize < 1) pageSize = 10;
        Page<BlogDraft> pageObj = new Page<>(page, pageSize);

        LambdaQueryWrapper<BlogDraft> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(BlogDraft::getUserId, userId)
                .orderByDesc(BlogDraft::getUpdateTime, BlogDraft::getId);

        IPage<BlogDraft> draftPage = blogDraftMapper.selectPage(pageObj, wrapper);

        IPage<SaveDraftRequest> result = new Page<>(draftPage.getCurrent(), draftPage.getSize(), draftPage.getTotal());
        result.setRecords(draftPage.getRecords().stream()
                .map(this::convertToSaveDraftRequest)
                .collect(Collectors.toList()));

        return result;
    }

    @Override
    @Transactional(readOnly = true)
    public SaveDraftRequest getLatestDraft(Long userId) {
        LambdaQueryWrapper<BlogDraft> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(BlogDraft::getUserId, userId)
                .orderByDesc(BlogDraft::getUpdateTime, BlogDraft::getId)
                .last("LIMIT 1");
        BlogDraft draft = blogDraftMapper.selectOne(wrapper);

        if (draft == null) {
            return null;
        }

        return convertToSaveDraftRequest(draft);
    }

    @Override
    @Transactional(readOnly = true)
    public SaveDraftRequest getDraft(Long draftId, Long userId) {
        BlogDraft draft = blogDraftMapper.selectById(draftId);
        if (draft == null) {
            throw new BusinessException(404, "草稿不存在");
        }
        if (!Objects.equals(userId, draft.getUserId())) {
            throw new BusinessException(403, "无权查看此草稿");
        }

        return convertToSaveDraftRequest(draft);
    }

    /**
     * 标签映射按 postIds 缓存。缓存键必须是参数的纯函数：这里用列表的 toString()。
     * 注意不能再写 `#postIds.![#this].sort().join(',')` —— 投影结果是没有无参 sort() 的
     * java.util.ArrayList，一旦注解真正生效（走 self 代理后）就会抛
     * SpelEvaluationException: Method sort() cannot be found on type java.util.ArrayList，
     * 让所有列表接口 500。入参顺序不同只会多一次缓存未命中，不会返回错误数据。
     */
    @Override
    @Cacheable(value = CaffeineCacheConfig.CATEGORY_CACHE,
            key = "'postTags:' + (#postIds == null ? 'empty' : #postIds.toString())")
    @Transactional(readOnly = true)
    public Map<Long, List<PostDetailResponse.TagVO>> getTagsMapByPostIds(List<Long> postIds) {
        if (postIds == null || postIds.isEmpty()) {
            return Collections.emptyMap();
        }

        return blogPostTagMapper.selectTagsForPosts(postIds).stream()
                .collect(Collectors.groupingBy(PostTagRow::postId,
                        Collectors.mapping(this::toTag, Collectors.toList())));
    }

    @Override
    @Cacheable(value = CaffeineCacheConfig.CATEGORY_CACHE, key = "'tagsByPost:' + #postId")
    @Transactional(readOnly = true)
    public List<PostDetailResponse.TagVO> getTagsByPostId(Long postId) {
        if (postId == null) return List.of();
        return blogPostTagMapper.selectTagsForPosts(List.of(postId)).stream().map(this::toTag).toList();
    }

    private PostDetailResponse.TagVO toTag(PostTagRow row) {
        PostDetailResponse.TagVO tag = new PostDetailResponse.TagVO();
        tag.setId(row.tagId());
        tag.setName(row.name());
        return tag;
    }

    // ==================== Private helper methods ====================

    private Map<Long, String> getTopicNames(List<BlogPost> posts) {
        // 卡片和详情只展示首个话题。即使文章关联多个话题，也只查一页实际需要的 id。
        List<Long> ids = posts.stream().map(BlogPost::getTopicId).filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return Collections.emptyMap();
        }
        return topicService.list(new LambdaQueryWrapper<Topic>()
                        .select(Topic::getId, Topic::getName)
                        .eq(Topic::getStatus, 1)
                        .in(Topic::getId, ids)).stream()
                .collect(Collectors.toMap(Topic::getId, Topic::getName));
    }

    private void setCommonPostFields(PostListResponse response, BlogPost post, SysUser user, List<PostDetailResponse.TagVO> tags, String topicName) {
        response.setId(post.getId());
        response.setUserId(post.getUserId());
        response.setTitle(post.getTitle());
        response.setSummary(post.getSummary());
        response.setCategory(post.getCategory());
        response.setViewCount(post.getViewCount() != null ? post.getViewCount() : 0L);
        response.setLikeCount(post.getLikeCount());
        response.setCommentCount(post.getCommentCount());
        response.setCollectCount(post.getCollectCount());
        response.setShareCount(post.getShareCount());
        response.setCreateTime(post.getCreateTime());
        response.setPinnedAt(post.getPinnedAt());
        response.setCoverImage(post.getCoverUrl());
        response.setTopicId(post.getTopicId());
        response.setTopicName(topicName);

        if (user != null) {
            response.setUsername(user.getUsername());
            response.setNickname(user.getNickname());
            response.setAvatar(user.getAvatar());
        }

        if (tags != null) {
            response.setTags(tags.stream()
                    .map(tag -> {
                        PostListResponse.TagVO tagVO = new PostListResponse.TagVO();
                        tagVO.setId(tag.getId());
                        tagVO.setName(tag.getName());
                        return tagVO;
                    })
                    .collect(Collectors.toList()));
        } else {
            response.setTags(Collections.emptyList());
        }
    }

    private PostListResponse convertToListResponse(BlogPost post, SysUser user, List<PostDetailResponse.TagVO> tags, String topicName) {
        PostListResponse response = new PostListResponse();
        setCommonPostFields(response, post, user, tags, topicName);
        return response;
    }

    private void setCommonPostFields(PostDetailResponse response, BlogPost post, SysUser user, List<PostDetailResponse.TagVO> tags, String topicName) {
        response.setId(post.getId());
        response.setUserId(post.getUserId());
        response.setTitle(post.getTitle());
        response.setSummary(post.getSummary());
        response.setCategory(post.getCategory());
        response.setViewCount(post.getViewCount() != null ? post.getViewCount() : 0L);
        response.setLikeCount(post.getLikeCount());
        response.setCommentCount(post.getCommentCount());
        response.setCollectCount(post.getCollectCount());
        response.setStatus(post.getStatus());
        response.setReviewerId(post.getReviewerId());
        response.setReviewTime(post.getReviewTime());
        response.setRejectReason(post.getRejectReason());
        response.setCreateTime(post.getCreateTime());
        response.setUpdateTime(post.getUpdateTime());
        response.setPinnedAt(post.getPinnedAt());
        response.setScheduledAt(post.getScheduledAt());
        response.setCoverImage(post.getCoverUrl());
        response.setTopicId(post.getTopicId());
        response.setTopicName(topicName);

        if (user != null) {
            response.setUsername(user.getUsername());
            response.setNickname(user.getNickname());
            response.setAvatar(user.getAvatar());
        }

        response.setTags(tags != null ? tags : Collections.emptyList());
    }

    private PostDetailResponse convertToDetailResponse(BlogPost post, SysUser user, List<PostDetailResponse.TagVO> tags, String topicName) {
        PostDetailResponse response = new PostDetailResponse();
        setCommonPostFields(response, post, user, tags, topicName);
        response.setContent(post.getContent());
        return response;
    }

    /**
     * 后台文章列表条目：与详情响应同一类型，但<b>不带正文</b>（content 保持 null，
     * 序列化时被 non_null 策略省略）。列表页从不渲染正文；要读全文请走单篇详情接口。
     */
    private PostDetailResponse convertToListItemResponse(BlogPost post, SysUser user, List<PostDetailResponse.TagVO> tags, String topicName) {
        PostDetailResponse response = new PostDetailResponse();
        setCommonPostFields(response, post, user, tags, topicName);
        return response;
    }

    private SaveDraftRequest convertToSaveDraftRequest(BlogDraft draft) {
        SaveDraftRequest request = new SaveDraftRequest();
        request.setDraftId(draft.getId());
        request.setTitle(draft.getTitle());
        request.setContent(draft.getContent());
        request.setSummary(draft.getSummary());
        request.setCategory(draft.getCategory());
        request.setPostId(draft.getPostId());
        request.setTopicId(draft.getTopicId());

        if (draft.getTagIds() != null && !draft.getTagIds().isEmpty()) {
            try {
                String[] tagIdStrs = draft.getTagIds().split(",");
                request.setTagIds(java.util.Arrays.stream(tagIdStrs)
                        .map(String::trim)
                        .filter(s -> !s.isEmpty())
                        .map(Long::parseLong)
                        .collect(Collectors.toList()));
            } catch (NumberFormatException e) {
                log.warn("草稿 tagIds 格式错误: draftId={}, tagIds={}", draft.getId(), draft.getTagIds());
            }
        }

        request.setCoverImage(draft.getCoverImage());

        return request;
    }

    @Override
    @Transactional(readOnly = true)
    public Map<String, AdjacentPostVO> getAdjacentPosts(Long postId) {
        BlogPost current = getOne(new LambdaQueryWrapper<BlogPost>()
                .select(BlogPost::getId, BlogPost::getCreateTime)
                .eq(BlogPost::getId, postId));
        if (current == null || current.getCreateTime() == null) {
            return Collections.emptyMap();
        }

        LocalDateTime created = current.getCreateTime();
        Map<String, AdjacentPostVO> result = new HashMap<>(4);
        // 阅读顺序按发布时间：prev = 更早的一篇，next = 更新的一篇
        result.put("prev", findAdjacent(created, current.getId(), false));
        result.put("next", findAdjacent(created, current.getId(), true));
        return result;
    }

    /**
     * 取相邻的一篇已发布文章。
     *
     * @param newer true 取更新的一篇（时间更晚，取其中最早的），false 取更早的一篇（取其中最晚的）
     */
    private AdjacentPostVO findAdjacent(LocalDateTime created, Long currentId, boolean newer) {
        LambdaQueryWrapper<BlogPost> wrapper = new LambdaQueryWrapper<BlogPost>()
                .select(BlogPost::getId, BlogPost::getTitle)
                .eq(BlogPost::getStatus, PostStatus.PUBLISHED.getValue())
                .ne(BlogPost::getId, currentId);

        // 发布时间相同时用 id 兜底，避免漏掉文章或重复指回自己
        if (newer) {
            wrapper.and(w -> w.gt(BlogPost::getCreateTime, created)
                            .or(inner -> inner.eq(BlogPost::getCreateTime, created)
                                            .gt(BlogPost::getId, currentId)))
                    .orderByAsc(BlogPost::getCreateTime)
                    .orderByAsc(BlogPost::getId);
        } else {
            wrapper.and(w -> w.lt(BlogPost::getCreateTime, created)
                            .or(inner -> inner.eq(BlogPost::getCreateTime, created)
                                            .lt(BlogPost::getId, currentId)))
                    .orderByDesc(BlogPost::getCreateTime)
                    .orderByDesc(BlogPost::getId);
        }

        // 分页取第一条（不查总数），避免依赖 MySQL 专有的 LIMIT 写法
        Page<BlogPost> page = page(new Page<>(1, 1, false), wrapper);
        if (page.getRecords().isEmpty()) {
            return null;
        }
        BlogPost adjacent = page.getRecords().get(0);
        AdjacentPostVO vo = new AdjacentPostVO();
        vo.setId(adjacent.getId());
        vo.setTitle(adjacent.getTitle());
        return vo;
    }

    /** 相关文章推荐的目标篇数。 */
    private static final int RELATED_POST_LIMIT = 5;

    /** 归档条目的安全上限：个人博客量级不分页，超出部分宁可截断也不拖垮归档页。 */
    private static final int ARCHIVES_SAFETY_CAP = 2000;

    /** 相关文章摘要的展示上限（字符），超出截断。 */
    private static final int RELATED_SUMMARY_LIMIT = 100;

    @Override
    @Transactional(readOnly = true)
    public List<RelatedPostVO> getRelatedPosts(Long postId) {
        BlogPost current = getOne(new LambdaQueryWrapper<BlogPost>()
                .select(BlogPost::getId, BlogPost::getStatus)
                .eq(BlogPost::getId, postId));
        if (current == null) {
            // 与 getPostDetail 同一套 404 语义
            throw new BusinessException(404, "文章不存在");
        }
        // 未发布（草稿/待审/驳回）：公开页只对已发布文章调用；作者预览草稿时拿到空推荐
        if (current.getStatus() == null || current.getStatus() != PostStatus.PUBLISHED.getValue()) {
            return Collections.emptyList();
        }

        // 只取排名靠前的公开文章，不把所有共用标签的文章及正文读回内存。
        List<RelatedPostVO> result = new ArrayList<>(RELATED_POST_LIMIT);
        List<Long> pickedIds = new ArrayList<>(RELATED_POST_LIMIT);
        for (BlogPost candidate : blogPostTagMapper.selectRelatedPosts(postId, RELATED_POST_LIMIT)) {
            result.add(toRelatedPostVO(candidate));
            pickedIds.add(candidate.getId());
        }

        // 不足 5 篇：用最新已发布文章补齐（排除当前篇与已入选的）
        if (result.size() < RELATED_POST_LIMIT) {
            List<Long> excluded = new ArrayList<>(pickedIds);
            excluded.add(postId); // notIn 列表永不空（至少含当前篇），不会生成非法 SQL
            int need = RELATED_POST_LIMIT - result.size();
            List<BlogPost> filler = page(new Page<>(1, need, false), new LambdaQueryWrapper<BlogPost>()
                            .select(BlogPost::getId, BlogPost::getTitle, BlogPost::getSummary,
                                    BlogPost::getCoverUrl, BlogPost::getCreateTime)
                            .eq(BlogPost::getStatus, PostStatus.PUBLISHED.getValue())
                            .notIn(BlogPost::getId, excluded)
                            .orderByDesc(BlogPost::getCreateTime)
                            .orderByDesc(BlogPost::getId))
                    .getRecords();
            for (BlogPost post : filler) {
                result.add(toRelatedPostVO(post));
            }
        }
        return result;
    }

    private RelatedPostVO toRelatedPostVO(BlogPost post) {
        RelatedPostVO vo = new RelatedPostVO();
        vo.setId(post.getId());
        vo.setTitle(post.getTitle());
        String summary = post.getSummary() == null ? "" : post.getSummary().trim();
        vo.setSummary(summary.length() > RELATED_SUMMARY_LIMIT
                ? summary.substring(0, RELATED_SUMMARY_LIMIT) : summary);
        vo.setCoverUrl(post.getCoverUrl());
        vo.setCreateTime(post.getCreateTime());
        return vo;
    }

    @Override
    @Transactional(readOnly = true)
    public RandomPostVO getRandomPublishedPost() {
        long total = this.count(new LambdaQueryWrapper<BlogPost>()
                .eq(BlogPost::getStatus, PostStatus.PUBLISHED.getValue()));
        if (total <= 0) {
            throw new BusinessException(404, "还没有已发布的文章");
        }
        // 随机 offset 而不是 ORDER BY RAND()：MySQL 的 RAND()、SQLite 的 RANDOM()、H2 的 RAND()
        // 是三个不同的函数，写进共享语句就无法一份 SQL 跑三种数据库。总数 + 随机页号是等价的
        // 抽样，而且能复用同一份分页语句（排序固定为「最新 → id」，保证每篇都可达）。
        int offset = java.util.concurrent.ThreadLocalRandom.current()
                .nextInt((int) Math.min(total, Integer.MAX_VALUE));
        List<BlogPost> picked = page(new Page<>(offset + 1, 1, false), new LambdaQueryWrapper<BlogPost>()
                        .select(BlogPost::getId, BlogPost::getTitle)
                        .eq(BlogPost::getStatus, PostStatus.PUBLISHED.getValue())
                        .orderByDesc(BlogPost::getCreateTime)
                        .orderByDesc(BlogPost::getId))
                .getRecords();
        if (picked.isEmpty()) {
            throw new BusinessException(404, "还没有已发布的文章");
        }
        RandomPostVO vo = new RandomPostVO();
        vo.setId(picked.get(0).getId());
        vo.setTitle(picked.get(0).getTitle());
        return vo;
    }

    @Override
    @Transactional(readOnly = true)
    public List<ArchivePostVO> getArchives() {
        // 只投影归档页需要的 6 列，绝不拉取 content；status=1 + @TableLogic 双重过滤
        List<BlogPost> posts = page(new Page<>(1, ARCHIVES_SAFETY_CAP, false),
                        new LambdaQueryWrapper<BlogPost>()
                                .select(BlogPost::getId, BlogPost::getTitle, BlogPost::getCategory,
                                        BlogPost::getCreateTime, BlogPost::getUpdateTime, BlogPost::getViewCount)
                                .eq(BlogPost::getStatus, PostStatus.PUBLISHED.getValue())
                                .orderByDesc(BlogPost::getCreateTime)
                                .orderByDesc(BlogPost::getId))
                .getRecords();
        return posts.stream()
                .map(post -> {
                    ArchivePostVO vo = new ArchivePostVO();
                    vo.setId(post.getId());
                    vo.setTitle(post.getTitle());
                    vo.setCategory(post.getCategory());
                    vo.setCreateTime(post.getCreateTime());
                    vo.setUpdateTime(post.getUpdateTime());
                    vo.setViewCount(post.getViewCount() != null ? post.getViewCount() : 0L);
                    return vo;
                })
                .collect(Collectors.toList());
    }
}
