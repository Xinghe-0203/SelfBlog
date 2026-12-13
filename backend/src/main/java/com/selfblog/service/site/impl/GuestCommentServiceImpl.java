package com.selfblog.service.site.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.selfblog.common.exception.BusinessException;
import com.selfblog.dto.site.GuestCommentRequest;
import com.selfblog.entity.BlogPost;
import com.selfblog.entity.GuestComment;
import com.selfblog.mapper.BlogPostMapper;
import com.selfblog.mapper.GuestCommentMapper;
import com.selfblog.service.ai.AiCommentModerationTrigger;
import com.selfblog.service.site.GuestCommentService;
import com.selfblog.service.site.SiteSettingsService;
import com.selfblog.utils.HtmlSanitizer;
import com.selfblog.utils.VisitorHashUtils;
import com.selfblog.vo.site.GuestCommentVO;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
public class GuestCommentServiceImpl implements GuestCommentService {

    /** 最短停留秒数：脚本不会真的等 3 秒，真人从打开留言框到写完也不会快到 3 秒。 */
    static final int MIN_ELAPSED_SECONDS = 3;
    /** 同一访客重复提交相同内容的判定窗口（分钟）。 */
    static final int DUPLICATE_WINDOW_MINUTES = 10;
    /** 一条留言允许的链接数上限。 */
    static final int MAX_LINKS = 3;
    /** 站长回复用的固定访客标识：它不是访客，不参与访客统计去重。 */
    static final String AUTHOR_VISITOR_HASH = "site-author";
    /** 留言正文里的链接形态：http(s):// 与裸 www. 都算。 */
    private static final Pattern LINK_PATTERN = Pattern.compile("(?i)https?://|www\\.");

    private final GuestCommentMapper commentMapper;
    private final BlogPostMapper postMapper;
    private final SiteSettingsService settingsService;
    private final HtmlSanitizer htmlSanitizer;
    private final AiCommentModerationTrigger moderationTrigger;

    /**
     * 访客伪名化密钥（S7）。此前是 {@code ${JWT_SECRET:local-visitor-hash}}：既复用 JWT
     * 签名密钥，又在缺失时静默退化成一个人人可见的常量。现在由
     * {@code app.visitor-hash-secret}（默认回落 JWT_SECRET）提供。
     */
    @Value("${app.visitor-hash-secret:}")
    private String hashSecret;

    public GuestCommentServiceImpl(GuestCommentMapper commentMapper, BlogPostMapper postMapper,
                                   SiteSettingsService settingsService, HtmlSanitizer htmlSanitizer,
                                   AiCommentModerationTrigger moderationTrigger) {
        this.commentMapper = commentMapper;
        this.postMapper = postMapper;
        this.settingsService = settingsService;
        this.htmlSanitizer = htmlSanitizer;
        this.moderationTrigger = moderationTrigger;
    }

    @Override
    @Transactional(readOnly = true)
    public IPage<GuestCommentVO> getPublicComments(Long postId, Integer page, Integer pageSize) {
        ensureCommentsEnabled();
        requirePublishedPost(postId);
        int current = normalizePage(page);
        int size = normalizeSize(pageSize);
        Page<GuestComment> queryPage = new Page<>(current, size);
        // 只对「顶层留言」分页：回复跟着父留言走，任何一页都能看到完整的对话。
        // 同一秒可能有多条留言，用唯一 ID 打破时间并列，避免同一批记录跨页重复或遗漏。
        LambdaQueryWrapper<GuestComment> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(GuestComment::getPostId, postId).eq(GuestComment::getStatus, 1)
                .isNull(GuestComment::getParentId)
                .orderByDesc(GuestComment::getCreateTime, GuestComment::getId);
        IPage<GuestComment> result = commentMapper.selectPage(queryPage, wrapper);

        List<Long> parentIds = result.getRecords().stream().map(GuestComment::getId).toList();
        Map<Long, List<GuestComment>> repliesByParent = new HashMap<>();
        if (!parentIds.isEmpty()) {
            commentMapper.selectList(new LambdaQueryWrapper<GuestComment>()
                            .eq(GuestComment::getPostId, postId)
                            .eq(GuestComment::getStatus, 1)
                            .in(GuestComment::getParentId, parentIds)
                            .orderByAsc(GuestComment::getCreateTime, GuestComment::getId))
                    .forEach(reply -> repliesByParent
                            .computeIfAbsent(reply.getParentId(), key -> new ArrayList<>())
                            .add(reply));
        }

        IPage<GuestCommentVO> converted = new Page<>(result.getCurrent(), result.getSize(), result.getTotal());
        converted.setRecords(result.getRecords().stream().map(comment -> {
            GuestCommentVO vo = toView(comment);
            vo.setReplies(repliesByParent.getOrDefault(comment.getId(), List.of()).stream()
                    .map(this::toView).collect(Collectors.toList()));
            return vo;
        }).collect(Collectors.toList()));
        return converted;
    }

    /**
     * 站长回复一条顶层留言（作者回复）。
     *
     * <p>昵称取后台「作者名」（没配置时用「站长」），{@code is_author = 1} 让前端加作者徽标；
     * {@code visitor_hash} 写成固定值 {@code site-author}——它不是访客，不参与访客统计去重。
     * 只允许回复顶层留言：对回复再回复会把讨论拉成多级树，公开列表的分页语义会失控。</p>
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long replyToComment(Long parentId, String content) {
        GuestComment parent = commentMapper.selectForThreadChange(parentId);
        if (parent == null) {
            throw new BusinessException(404, "评论不存在");
        }
        if (parent.getParentId() != null) {
            throw new BusinessException(400, "这条是回复，请直接回复它的父留言");
        }
        if (parent.getStatus() == null || parent.getStatus() != 1) {
            throw new BusinessException(400, "只能回复已公开的留言");
        }
        String replyContent = htmlSanitizer.sanitizePlainText(content == null ? "" : content.trim());
        if (replyContent.isBlank() || replyContent.length() > 2000) {
            throw new BusinessException(400, "回复内容不能为空且不能超过2000个字符");
        }
        GuestComment reply = new GuestComment();
        reply.setPostId(parent.getPostId());
        reply.setParentId(parentId);
        reply.setIsAuthor(1);
        reply.setNickname(authorNickname());
        reply.setVisitorHash(AUTHOR_VISITOR_HASH);
        reply.setContent(replyContent);
        reply.setStatus(1);
        commentMapper.insert(reply);
        return reply.getId();
    }

    /**
     * 创建访客留言。
     *
     * <p><b>C15（已决策，非缺陷）</b>：访客留言<b>故意不计入</b> {@code blog_post.comment_count}。
     * 该字段属于历史社区（登录用户评论 {@code blog_comment}）的计数器，由
     * {@code BlogCommentServiceImpl} 维护；访客留言是独立表 {@code guest_comment}，
     * 有自己的公开列表接口 {@code /guest-comments/post/{postId}} 与分页 total，
     * 因此不需要也不应该去改动 {@code blog_post.comment_count}——两套计数混用会让
     * 历史评论的增减与访客留言的增减互相干扰（同一条计数被两个来源做相对加减，
     * 一旦任一方漂移就无法再对齐）。若前端要展示「留言数」，请直接用
     * {@link #getPublicComments(Long, Integer, Integer)} 返回的 total，不要读 {@code comment_count}。</p>
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long createComment(GuestCommentRequest request) {
        ensureCommentsEnabled();
        requirePublishedPost(request.getPostId());
        String nickname = htmlSanitizer.sanitizePlainText(request.getNickname().trim());
        String content = htmlSanitizer.sanitizePlainText(request.getContent().trim());
        if (nickname.isBlank() || nickname.length() > 80) throw new BusinessException(400, "昵称不能为空且不能超过80个字符");
        if (content.isBlank() || content.length() > 2000) throw new BusinessException(400, "评论内容不能为空且不能超过2000个字符");
        String visitorId = request.getVisitorId().trim();
        if (!visitorId.matches("[A-Za-z0-9_-]{8,80}")) throw new BusinessException(400, "访客标识无效");
        String visitorHash = VisitorHashUtils.hash(visitorId, hashSecret);
        rejectBots(request, visitorHash, content);

        GuestComment comment = new GuestComment();
        comment.setPostId(request.getPostId());
        comment.setVisitorHash(visitorHash);
        comment.setNickname(nickname);
        comment.setContent(content);
        comment.setStatus(1);
        comment.setIsAuthor(0);
        commentMapper.insert(comment);
        // C：总开关打开且模型可用时，等事务提交后异步审核一次；任何异常都不影响本次留言
        moderationTrigger.fireAfterCommit(comment.getId());
        return comment.getId();
    }

    @Override
    @Transactional(readOnly = true)
    public IPage<GuestCommentVO> getAdminComments(Integer page, Integer pageSize, Integer status) {
        int current = normalizePage(page);
        int size = normalizeSize(pageSize);
        Page<GuestComment> queryPage = new Page<>(current, size);
        LambdaQueryWrapper<GuestComment> wrapper = new LambdaQueryWrapper<>();
        if (status != null) wrapper.eq(GuestComment::getStatus, status);
        wrapper.orderByDesc(GuestComment::getCreateTime, GuestComment::getId);
        IPage<GuestComment> result = commentMapper.selectPage(queryPage, wrapper);
        List<Long> postIds = result.getRecords().stream().map(GuestComment::getPostId).distinct().toList();
        var posts = postIds.isEmpty() ? List.<BlogPost>of() : postMapper.selectBatchIds(postIds);
        return convertPage(result, posts);
    }

    /**
     * 审核/隐藏访客留言。
     *
     * <p>C15：同样不触碰 {@code blog_post.comment_count}——状态变化只影响
     * {@link #getPublicComments(Long, Integer, Integer)} 的过滤结果，计数由该查询的 total 表达。</p>
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateStatus(Long id, Integer status) {
        if (status == null || status < 0 || status > 2) throw new BusinessException(400, "评论状态无效");
        GuestComment comment = commentMapper.selectById(id);
        if (comment == null) throw new BusinessException(404, "评论不存在");
        comment.setStatus(status);
        commentMapper.updateById(comment);
    }

    /**
     * 删除访客留言。
     *
     * <p>C15：删除同样不递减 {@code blog_post.comment_count}，理由见
     * {@link #createComment(GuestCommentRequest)} 的类注释。</p>
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        if (commentMapper.selectForThreadChange(id) == null) throw new BusinessException(404, "评论不存在");
        // 后台只确认删除单条，不能连带删除站长回复，也不能留下找不到父留言的回复。
        if (commentMapper.exists(new LambdaQueryWrapper<GuestComment>().eq(GuestComment::getParentId, id))) {
            throw new BusinessException(409, "留言 #" + id + " 仍有回复，请先删除回复，或改为隐藏留言");
        }
        if (commentMapper.deleteById(id) == 0) throw new BusinessException(404, "评论不存在");
    }

    private IPage<GuestCommentVO> convertPage(IPage<GuestComment> source, List<BlogPost> posts) {
        var postTitles = posts.stream().collect(Collectors.toMap(BlogPost::getId, BlogPost::getTitle, (a, b) -> a));
        IPage<GuestCommentVO> converted = new Page<>(source.getCurrent(), source.getSize(), source.getTotal());
        converted.setRecords(source.getRecords().stream().map(comment -> {
            GuestCommentVO vo = toView(comment);
            vo.setPostTitle(postTitles.get(comment.getPostId()));
            return vo;
        }).collect(Collectors.toList()));
        return converted;
    }

    private GuestCommentVO toView(GuestComment comment) {
        GuestCommentVO vo = new GuestCommentVO();
        vo.setId(comment.getId());
        vo.setPostId(comment.getPostId());
        vo.setNickname(comment.getNickname());
        vo.setContent(comment.getContent());
        vo.setStatus(comment.getStatus());
        vo.setCreateTime(comment.getCreateTime());
        vo.setParentId(comment.getParentId());
        vo.setIsAuthor(comment.getIsAuthor());
        vo.setReplies(List.of());
        return vo;
    }

    /**
     * 反垃圾闸门。任何一项命中都按「提交被拒绝」处理，不落库。
     *
     * <p>四道都是无外部依赖的本地判定（不引入 IP 黑名单库、不依赖 Redis）：</p>
     * <ol>
     *   <li><b>蜜罐</b>：表单里藏一个真实用户看不见的「网址」输入框，脚本会无差别填充；</li>
     *   <li><b>最短停留</b>：从打开留言框到提交至少 {@value #MIN_ELAPSED_SECONDS} 秒，
     *       脚本不会真的等；时间戳缺失或在未来说明页面是旧版本或伪造，直接拒绝；</li>
     *   <li><b>重复内容</b>：同一访客在 {@value #DUPLICATE_WINDOW_MINUTES} 分钟内提交完全相同的内容；</li>
     *   <li><b>链接数</b>：一条留言最多 {@value #MAX_LINKS} 个链接（引流垃圾的典型特征）。</li>
     * </ol>
     * <p>AI 审核（{@code AiCommentModerationTrigger}）仍然在落库后异步跑一遍，两者互补：
     * 这里挡掉的是纯机器行为，AI 判的是语义。</p>
     */
    private void rejectBots(GuestCommentRequest request, String visitorHash, String content) {
        if (request.getWebsite() != null && !request.getWebsite().isBlank()) {
            throw new BusinessException(400, "提交被拒绝");
        }
        Long startedAt = request.getStartedAt();
        if (startedAt == null) {
            throw new BusinessException(400, "提交信息不完整，请刷新页面后重试");
        }
        long elapsedMillis = System.currentTimeMillis() - startedAt;
        if (elapsedMillis < 0) {
            throw new BusinessException(400, "提交信息不完整，请刷新页面后重试");
        }
        if (elapsedMillis < MIN_ELAPSED_SECONDS * 1000L) {
            throw new BusinessException(400, "提交太快了，请确认是本人操作后再试");
        }
        long duplicates = commentMapper.countRecentDuplicates(visitorHash, content, DUPLICATE_WINDOW_MINUTES);
        if (duplicates > 0) {
            throw new BusinessException(400, "不要重复提交相同内容");
        }
        if (countLinks(content) > MAX_LINKS) {
            throw new BusinessException(400, "留言里最多包含 " + MAX_LINKS + " 个链接");
        }
    }

    /** 留言正文里的链接数（http/https 与裸 www. 都算）。 */
    static int countLinks(String content) {
        Matcher matcher = LINK_PATTERN.matcher(content == null ? "" : content);
        int count = 0;
        while (matcher.find()) {
            count++;
        }
        return count;
    }

    /** 站长在评论里显示的昵称：后台「作者名」，没配置时用「站长」。 */
    private String authorNickname() {
        String name = settingsService.getSettings().get("authorName");
        if (name == null || name.isBlank()) {
            name = "站长";
        }
        return name.length() > 80 ? name.substring(0, 80) : name;
    }

    private BlogPost requirePublishedPost(Long postId) {
        BlogPost post = postMapper.selectById(postId);
        if (post == null || post.getStatus() == null || post.getStatus() != 1
                || (post.getIsDeleted() != null && post.getIsDeleted() == 1)) {
            throw new BusinessException(404, "文章不存在");
        }
        return post;
    }

    private void ensureCommentsEnabled() {
        if (!settingsService.isCommentsEnabled()) throw new BusinessException(403, "站长暂时关闭了评论功能");
    }

    private int normalizePage(Integer page) { return page == null || page < 1 ? 1 : page; }
    private int normalizeSize(Integer size) { return size == null || size < 1 ? 20 : Math.min(size, 100); }
}
