package com.selfblog.controller.post;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.selfblog.annotation.RequiresAuth;
import com.selfblog.common.exception.BusinessException;
import com.selfblog.common.result.Result;
import com.selfblog.dto.post.PostAdvancedSearchRequest;
import com.selfblog.dto.post.PostCreateRequest;
import com.selfblog.dto.post.PostQueryRequest;
import com.selfblog.dto.post.SaveDraftRequest;
import com.selfblog.dto.post.SchedulePostRequest;
import com.selfblog.entity.BlogPost;
import com.selfblog.service.post.BlogPostService;
import com.selfblog.service.post.PostPublishService;
import com.selfblog.service.post.PostRevisionService;
import com.selfblog.utils.LogUtils;
import com.selfblog.utils.SecurityUtils;
import com.selfblog.vo.post.ArchivePostVO;
import com.selfblog.vo.post.AdjacentPostVO;
import com.selfblog.vo.post.PostDetailResponse;
import com.selfblog.vo.post.PostListResponse;
import com.selfblog.vo.post.PostRevisionVO;
import com.selfblog.vo.post.RandomPostVO;
import com.selfblog.vo.post.RelatedPostVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 文章管理控制器
 */
@Tag(name = "文章管理", description = "文章相关接口")
@RestController
@RequestMapping("/post")
@Validated
@RequiredArgsConstructor
public class BlogPostController {
    private static final Logger log = LoggerFactory.getLogger(BlogPostController.class);

    private final BlogPostService blogPostService;
    private final PostPublishService postPublishService;
    private final PostRevisionService postRevisionService;

    /**
     * 获取浏览量去重用的访客标识：登录用户用 userId，未登录用「客户端 IP + User-Agent」。
     *
     * <p>IP 必须与限流、审计、访客埋点同源，都走 {@link LogUtils#getClientIp}：
     * 它以真实 TCP 对端为信任起点解析代理头。此前这里直接读 {@code getRemoteAddr()}，
     * 而 {@code ForwardedHeaderFilter} 会用（任何人都能伪造的）转发头改写这个值——
     * 同一篇文章换一个伪造的 IP 就能无限刷浏览量。</p>
     */
    private String getUserIdentifier(HttpServletRequest request) {
        Long userId = SecurityUtils.getCurrentUserIdOrNull();
        if (userId != null) {
            return "user-" + userId;
        }
        String ip = LogUtils.getClientIp(request);
        String userAgent = request.getHeader("User-Agent");
        if (userAgent == null || userAgent.isEmpty()) {
            userAgent = "unknown";
        }
        return "guest-" + ip + "-" + userAgent.hashCode();
    }

    /**
     * 创建文章
     */
    @RequiresAuth
    @Operation(summary = "发布文章")
    @PostMapping
    public Result<Long> createPost(@Valid @RequestBody PostCreateRequest request) {
        Long userId = SecurityUtils.getCurrentUserId();
        boolean isAdmin = SecurityUtils.isCurrentUserAdmin();
        Long postId = blogPostService.createPost(request, userId, isAdmin);
        return Result.success(postId);
    }

    /**
     * 更新文章
     */
    @RequiresAuth
    @Operation(summary = "更新文章")
    @PutMapping("/{id}")
    public Result<Void> updatePost(@PathVariable Long id,
                                    @Valid @RequestBody PostCreateRequest request) {
        Long userId = SecurityUtils.getCurrentUserId();
        request.setId(id);
        boolean isAdmin = SecurityUtils.isCurrentUserAdmin();
        blogPostService.updatePost(request, userId, isAdmin);
        return Result.success(null);
    }

    /**
     * 删除文章
     */
    @RequiresAuth
    @Operation(summary = "删除文章")
    @DeleteMapping("/{id}")
    public Result<Void> deletePost(@PathVariable Long id) {
        Long userId = SecurityUtils.getCurrentUserId();
        boolean isAdmin = SecurityUtils.isCurrentUserAdmin();
        blogPostService.deletePost(id, userId, isAdmin);
        return Result.success(null);
    }

    /**
     * 获取文章详情
     */
    @Operation(summary = "获取文章详情")
    @GetMapping("/{id}")
    public Result<PostDetailResponse> getPostDetail(@PathVariable Long id, HttpServletRequest request) {
        String userKey = getUserIdentifier(request);
        try {
            blogPostService.incrementViewCount(id, userKey);
        } catch (Exception e) {
            log.warn("Failed to increment view count for post {}", id, e);
        }
        PostDetailResponse detail = blogPostService.getPostDetail(id);
        return Result.success(detail);
    }

    /**
     * 获取相邻文章（上一篇 / 下一篇）
     */
    @Operation(summary = "获取相邻文章")
    @GetMapping("/{id}/adjacent")
    public Result<Map<String, AdjacentPostVO>> getAdjacentPosts(@PathVariable Long id) {
        return Result.success(blogPostService.getAdjacentPosts(id));
    }

    /**
     * 获取相关文章推荐（详情页「相关阅读」，公开只读，不增加阅读量）
     */
    @Operation(summary = "获取相关文章推荐")
    @GetMapping("/{id}/related")
    public Result<List<RelatedPostVO>> getRelatedPosts(@PathVariable Long id) {
        return Result.success(blogPostService.getRelatedPosts(id));
    }

    /**
     * 随机取一篇已发布文章（「随便看看」入口，公开只读）。
     */
    @Operation(summary = "随机一文")
    @GetMapping("/random")
    public Result<RandomPostVO> getRandomPost() {
        return Result.success(blogPostService.getRandomPublishedPost());
    }

    /**
     * 获取全站归档（精简字段，已发布文章按创建时间倒序）。
     *
     * <p>注意：字面量路径 {@code /post/archives} 与 {@code /post/{id}} 的 GET 映射并存。
     * Spring MVC 的模式比较器认为字面量段落比路径变量更具体，因此 {@code GET /post/archives}
     * 总是优先命中本方法，不会落到 {@code getPostDetail} 被当成 id 解析；确认无冲突。
     * SecurityConfig 对该路径有同名的显式 permitAll 规则。</p>
     */
    @Operation(summary = "获取全站归档")
    @GetMapping("/archives")
    public Result<List<ArchivePostVO>> getArchives() {
        return Result.success(blogPostService.getArchives());
    }

    /**
     * 获取文章列表（分页）
     */
    @Operation(summary = "获取文章列表")
    @GetMapping("/list")
    public Result<IPage<PostListResponse>> getPostList(@Valid PostQueryRequest request) {
        IPage<PostListResponse> list = blogPostService.getPostList(request);
        return Result.success(list);
    }

    /**
     * 增加阅读量
     */
    @Operation(summary = "增加阅读量")
    @PutMapping("/{id}/view")
    public Result<Void> incrementViewCount(@PathVariable Long id, HttpServletRequest request) {
        String userKey = getUserIdentifier(request);
        blogPostService.incrementViewCount(id, userKey);
        return Result.success(null);
    }

    /**
     * 保存草稿
     */
    @RequiresAuth
    @Operation(summary = "保存草稿")
    @PostMapping("/draft")
    public Result<Long> saveDraft(@Valid @RequestBody SaveDraftRequest request) {
        Long userId = SecurityUtils.getCurrentUserId();
        Long draftId = blogPostService.saveDraft(userId, request);
        return Result.success(draftId);
    }

    /**
     * 获取我的最新草稿
     */
    @RequiresAuth
    @Operation(summary = "获取我的最新草稿")
    @GetMapping("/draft/latest")
    public Result<SaveDraftRequest> getLatestDraft() {
        Long userId = SecurityUtils.getCurrentUserId();
        SaveDraftRequest draft = blogPostService.getLatestDraft(userId);
        return Result.success(draft);
    }

    /**
     * 删除草稿
     */
    @RequiresAuth
    @Operation(summary = "删除草稿")
    @DeleteMapping("/draft/{draftId}")
    public Result<Void> deleteDraft(@PathVariable Long draftId) {
        Long userId = SecurityUtils.getCurrentUserId();
        boolean isAdmin = SecurityUtils.isCurrentUserAdmin();
        blogPostService.deleteDraft(draftId, userId, isAdmin);
        return Result.success(null);
    }

    /**
     * 获取指定草稿
     */
    @RequiresAuth
    @Operation(summary = "获取指定草稿")
    @GetMapping("/draft/{draftId}")
    public Result<SaveDraftRequest> getDraft(@PathVariable Long draftId) {
        Long userId = SecurityUtils.getCurrentUserId();
        SaveDraftRequest draft = blogPostService.getDraft(draftId, userId);
        return Result.success(draft);
    }

    /**
     * 获取我的草稿列表
     */
    @RequiresAuth
    @Operation(summary = "获取我的草稿列表")
    @GetMapping("/draft/my")
    public Result<IPage<SaveDraftRequest>> getMyDrafts(
            @RequestParam(defaultValue = "1", name = "pageNum") @Min(1) Integer page,
            @RequestParam(defaultValue = "10") @Min(1) @Max(100) Integer pageSize) {
        Long userId = SecurityUtils.getCurrentUserId();
        IPage<SaveDraftRequest> result = blogPostService.getMyDrafts(userId, page, pageSize);
        return Result.success(result);
    }

    /**
     * 文章高级搜索（公开接口）
     */
    @Operation(summary = "文章高级搜索")
    @GetMapping("/search/advanced")
    public Result<IPage<PostListResponse>> advancedSearch(@Valid PostAdvancedSearchRequest request) {
        IPage<PostListResponse> result = blogPostService.advancedSearch(request);
        return Result.success(result);
    }

    /**
     * 获取搜索建议（标题自动补全）
     */
    @Operation(summary = "获取搜索建议")
    @GetMapping("/search/suggest")
    public Result<List<String>> getSearchSuggestions(@RequestParam(required = false) String keyword) {
        // 搜索建议是公开功能，不需要登录
        List<String> suggestions = blogPostService.getSearchSuggestions(keyword);
        return Result.success(suggestions);
    }

    /**
     * 获取我的文章列表
     */
    @RequiresAuth
    @Operation(summary = "获取我的文章列表")
    @GetMapping("/my")
    public Result<IPage<PostListResponse>> getMyPosts(
            @RequestParam(defaultValue = "1", name = "pageNum") @Min(1) Integer page,
            @RequestParam(defaultValue = "10") @Min(1) @Max(100) Integer pageSize) {
        Long userId = SecurityUtils.getCurrentUserId();
        IPage<PostListResponse> result = blogPostService.getMyPosts(userId, page, pageSize);
        return Result.success(result);
    }

    // ==================== 定时发布 ====================

    /**
     * 把文章改为定时发布（作者本人或管理员）。
     *
     * <p>已发布的文章会被服务层拒绝：定时只对尚未上线的文章有意义。</p>
     */
    @RequiresAuth
    @Operation(summary = "定时发布")
    @PutMapping("/{id}/schedule")
    public Result<Void> schedulePost(@PathVariable Long id, @Valid @RequestBody SchedulePostRequest request) {
        postPublishService.schedule(id, postPublishService.resolveScheduledAt(request.getScheduledAt()),
                SecurityUtils.getCurrentUserId(), SecurityUtils.isCurrentUserAdmin());
        return Result.success(null);
    }

    /**
     * 立即发布一篇定时中的文章，不再等到预定时间。
     */
    @RequiresAuth
    @Operation(summary = "立即发布定时文章")
    @PutMapping("/{id}/publish-now")
    public Result<Void> publishNow(@PathVariable Long id) {
        postPublishService.publishNow(id, SecurityUtils.getCurrentUserId(), SecurityUtils.isCurrentUserAdmin());
        return Result.success(null);
    }

    // ==================== 修订历史 ====================

    /**
     * 文章的修订历史（新的在前，不带正文）。
     */
    @RequiresAuth
    @Operation(summary = "获取修订历史")
    @GetMapping("/{id}/revisions")
    public Result<List<PostRevisionVO>> listRevisions(@PathVariable Long id) {
        requireRevisionAccess(id);
        return Result.success(postRevisionService.listRevisions(id));
    }

    /**
     * 单条修订（带正文，用于对比与预览）。
     */
    @RequiresAuth
    @Operation(summary = "获取单条修订")
    @GetMapping("/{id}/revisions/{revisionId}")
    public Result<PostRevisionVO> getRevision(@PathVariable Long id, @PathVariable Long revisionId) {
        requireRevisionAccess(id);
        return Result.success(postRevisionService.getRevision(id, revisionId));
    }

    /**
     * 把文章恢复到某一条修订。
     */
    @RequiresAuth
    @Operation(summary = "恢复到某条修订")
    @PutMapping("/{id}/revisions/{revisionId}/restore")
    public Result<PostDetailResponse> restoreRevision(@PathVariable Long id, @PathVariable Long revisionId) {
        PostDetailResponse detail = blogPostService.restoreRevision(id, revisionId,
                SecurityUtils.getCurrentUserId(), SecurityUtils.isCurrentUserAdmin());
        return Result.success(detail);
    }

    /**
     * 删除一条修订。
     */
    @RequiresAuth
    @Operation(summary = "删除修订")
    @DeleteMapping("/{id}/revisions/{revisionId}")
    public Result<Void> deleteRevision(@PathVariable Long id, @PathVariable Long revisionId) {
        requireRevisionAccess(id);
        postRevisionService.deleteRevision(id, revisionId);
        return Result.success(null);
    }

    /**
     * 修订历史只给文章作者本人或管理员看：别人的文章（多作者模式下）的修订里可能含未发布正文。
     */
    private void requireRevisionAccess(Long postId) {
        BlogPost post = blogPostService.getById(postId);
        if (post == null) {
            throw new BusinessException(404, "文章不存在");
        }
        if (SecurityUtils.isCurrentUserAdmin()) {
            return;
        }
        Long userId = SecurityUtils.getCurrentUserId();
        if (userId == null || !userId.equals(post.getUserId())) {
            throw new BusinessException(403, "无权查看此文章的修订历史");
        }
    }
}
