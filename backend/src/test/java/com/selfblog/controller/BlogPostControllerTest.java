package com.selfblog.controller;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.selfblog.controller.post.BlogPostController;
import com.selfblog.dto.post.PostCreateRequest;
import com.selfblog.dto.post.PostQueryRequest;
import com.selfblog.entity.BlogPost;
import com.selfblog.service.post.BlogPostService;
import com.selfblog.service.post.PostPublishService;
import com.selfblog.service.post.PostRevisionService;
import com.selfblog.utils.JwtUtils;
import com.selfblog.utils.UserContext;
import com.selfblog.vo.post.ArchivePostVO;
import com.selfblog.vo.post.PostDetailResponse;
import com.selfblog.vo.post.PostListResponse;
import com.selfblog.vo.post.PostRevisionVO;
import com.selfblog.vo.post.RandomPostVO;
import com.selfblog.vo.post.RelatedPostVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * BlogPostController 单元测试
 */
@WebMvcTest(BlogPostController.class)
class BlogPostControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private BlogPostService blogPostService;
    @MockBean
    private PostPublishService postPublishService;
    @MockBean
    private PostRevisionService postRevisionService;

    @MockBean
    private JwtUtils jwtUtils;

    private PostCreateRequest validPostRequest;
    private PostQueryRequest queryRequest;

    @BeforeEach
    void setUp() {
        validPostRequest = new PostCreateRequest();
        validPostRequest.setTitle("Test Title");
        validPostRequest.setContent("Test Content");
        validPostRequest.setCategory("Test Category");

        queryRequest = new PostQueryRequest();
        queryRequest.setPageNum(1);
        queryRequest.setPageSize(10);

        // Clear security context before each test
        SecurityContextHolder.clearContext();
    }

    private void setUpSecurityContext(Long userId, boolean isAdmin) {
        UserContext userContext = new UserContext(userId, isAdmin ? "admin" : "user");
        UsernamePasswordAuthenticationToken authentication =
                new UsernamePasswordAuthenticationToken(userContext, null, Collections.emptyList());
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    @Test
    @DisplayName("createPost_Success_ReturnsPostId")
    void createPost_Success_ReturnsPostId() throws Exception {
        // Given
        setUpSecurityContext(1L, false);
        when(blogPostService.createPost(any(PostCreateRequest.class), eq(1L), eq(false)))
                .thenReturn(100L);

        // When & Then
        mockMvc.perform(post("/post")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Test Title\",\"content\":\"Test Content\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data").value(100L));
    }

    @Test
    @DisplayName("createPost_NotLoggedIn_Returns401")
    void createPost_NotLoggedIn_Returns401() throws Exception {
        // Given - SecurityContext is empty (not logged in)

        // When & Then
        mockMvc.perform(post("/post")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Test Title\",\"content\":\"Test Content\"}"))
                .andExpect(status().is(401));
    }

    @Test
    @DisplayName("createPost_EmptyTitle_Returns400")
    void createPost_EmptyTitle_Returns400() throws Exception {
        // Given
        setUpSecurityContext(1L, false);

        // When & Then
        mockMvc.perform(post("/post")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"\",\"content\":\"Test Content\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("createPost_OverlongCategoryOrCover_Returns400InsteadOfDatabaseFailure")
    void createPost_OverlongCategoryOrCover_Returns400InsteadOfDatabaseFailure() throws Exception {
        // blog_post.category 是 VARCHAR(50)、cover_url 是 VARCHAR(500)：
        // DTO 必须在这里挡住，否则 MySQL/H2 会以数据库错误返回 500（SQLite 甚至静默存下）。
        setUpSecurityContext(1L, false);
        String longCategory = "x".repeat(51);
        String longCover = "https://cdn.example.com/" + "a".repeat(500) + ".jpg";

        mockMvc.perform(post("/post")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"标题\",\"content\":\"正文\",\"category\":\"" + longCategory + "\"}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/post")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"标题\",\"content\":\"正文\",\"coverImage\":\"" + longCover + "\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("updatePost_Success_Returns200")
    void updatePost_Success_Returns200() throws Exception {
        // Given
        setUpSecurityContext(1L, false);
        doNothing().when(blogPostService).updatePost(any(PostCreateRequest.class), eq(1L), eq(false));

        // When & Then
        mockMvc.perform(put("/post/100")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Updated Title\",\"content\":\"Updated Content\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    @Test
    @DisplayName("updatePost_NotLoggedIn_Returns401")
    void updatePost_NotLoggedIn_Returns401() throws Exception {
        // Given - SecurityContext is empty

        // When & Then
        mockMvc.perform(put("/post/100")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Updated Title\",\"content\":\"Updated Content\"}"))
                .andExpect(status().is(401));
    }

    @Test
    @DisplayName("deletePost_Success_Returns200")
    void deletePost_Success_Returns200() throws Exception {
        // Given
        setUpSecurityContext(1L, false);
        doNothing().when(blogPostService).deletePost(eq(100L), eq(1L), eq(false));

        // When & Then
        mockMvc.perform(delete("/post/100"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    @Test
    @DisplayName("deletePost_NotLoggedIn_Returns401")
    void deletePost_NotLoggedIn_Returns401() throws Exception {
        // Given - SecurityContext is empty

        // When & Then
        mockMvc.perform(delete("/post/100"))
                .andExpect(status().is(401));
    }

    @Test
    @DisplayName("getPostDetail_Success_ReturnsPostDetail")
    void getPostDetail_Success_ReturnsPostDetail() throws Exception {
        // Given
        PostDetailResponse response = new PostDetailResponse();
        response.setId(100L);
        response.setTitle("Test Post");
        when(blogPostService.getPostDetail(100L)).thenReturn(response);

        // When & Then
        mockMvc.perform(get("/post/100"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.id").value(100));
    }

    @Test
    @DisplayName("getRelatedPosts_Success_ReturnsList")
    void getRelatedPosts_Success_ReturnsList() throws Exception {
        RelatedPostVO vo = new RelatedPostVO();
        vo.setId(200L);
        vo.setTitle("Related Post");
        vo.setSummary("");
        when(blogPostService.getRelatedPosts(100L)).thenReturn(List.of(vo));

        mockMvc.perform(get("/post/100/related"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[0].id").value(200))
                .andExpect(jsonPath("$.data[0].title").value("Related Post"));
    }

    @Test
    @DisplayName("getArchives_LiteralPathBeatsIdVariable_NeverRoutedToDetail")
    void getArchives_LiteralPathBeatsIdVariable_NeverRoutedToDetail() throws Exception {
        // 字面量 /post/archives 与 /post/{id} 并存：MVC 模式比较认为字面量段落更具体，
        // 归档请求必须命中 getArchives，绝不能落到 getPostDetail 被当成 id 解析
        ArchivePostVO vo = new ArchivePostVO();
        vo.setId(300L);
        vo.setTitle("Archived Post");
        vo.setCategory("随笔");
        vo.setViewCount(7L);
        when(blogPostService.getArchives()).thenReturn(List.of(vo));

        mockMvc.perform(get("/post/archives"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[0].id").value(300))
                .andExpect(jsonPath("$.data[0].title").value("Archived Post"))
                .andExpect(jsonPath("$.data[0].category").value("随笔"))
                .andExpect(jsonPath("$.data[0].viewCount").value(7));

        verify(blogPostService, never()).getPostDetail(any());
        verify(blogPostService, never()).incrementViewCount(any(), any());
    }

    @Test
    @DisplayName("getPostList_Success_ReturnsPage")
    void getPostList_Success_ReturnsPage() throws Exception {
        // Given
        IPage<PostListResponse> page = new Page<>(1, 10);
        page.setRecords(Collections.emptyList());
        page.setTotal(0);
        when(blogPostService.getPostList(any(PostQueryRequest.class))).thenReturn(page);

        // When & Then
        mockMvc.perform(get("/post/list")
                        .param("pageNum", "1")
                        .param("pageSize", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    @Test
    @DisplayName("getPostList_WithKeyword_Success_ReturnsFilteredResults")
    void getPostList_WithKeyword_Success_ReturnsFilteredResults() throws Exception {
        // Given
        IPage<PostListResponse> page = new Page<>(1, 10);
        page.setRecords(Collections.emptyList());
        page.setTotal(0);
        when(blogPostService.getPostList(any(PostQueryRequest.class))).thenReturn(page);

        // When & Then
        mockMvc.perform(get("/post/list")
                        .param("pageNum", "1")
                        .param("pageSize", "10")
                        .param("keyword", "test"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    @Test
    @DisplayName("getMyPosts_NotLoggedIn_Returns401")
    void getMyPosts_NotLoggedIn_Returns401() throws Exception {
        // Given - SecurityContext is empty

        // When & Then
        mockMvc.perform(get("/post/my")
                        .param("pageNum", "1")
                        .param("pageSize", "10"))
                .andExpect(status().is(401));
    }

    @Test
    @DisplayName("getMyPosts_Success_Returns200")
    void getMyPosts_Success_Returns200() throws Exception {
        // Given
        setUpSecurityContext(1L, false);
        IPage<PostListResponse> page = new Page<>(1, 10);
        page.setRecords(Collections.emptyList());
        page.setTotal(0);
        when(blogPostService.getMyPosts(eq(1L), anyInt(), anyInt())).thenReturn(page);

        // When & Then
        mockMvc.perform(get("/post/my")
                        .param("pageNum", "1")
                        .param("pageSize", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    @Test
    @DisplayName("saveDraft_NotLoggedIn_Returns401")
    void saveDraft_NotLoggedIn_Returns401() throws Exception {
        // Given - SecurityContext is empty

        // When & Then
        mockMvc.perform(post("/post/draft")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Draft Title\"}"))
                .andExpect(status().is(401));
    }

    @Test
    @DisplayName("saveDraft_Success_ReturnsDraftId")
    void saveDraft_Success_ReturnsDraftId() throws Exception {
        // Given
        setUpSecurityContext(1L, false);
        when(blogPostService.saveDraft(eq(1L), any())).thenReturn(200L);

        // When & Then
        mockMvc.perform(post("/post/draft")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Draft Title\",\"content\":\"Draft Content\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data").value(200L));
    }

    @Test
    @DisplayName("saveDraft_分类或封面超宽_Returns400（对齐 blog_draft 列宽）")
    void saveDraft_OversizeCategoryOrCover_Returns400() throws Exception {
        // 回归：SaveDraftRequest 此前缺 @Size 上限，51 字符分类 / 501 字符封面会
        // 一路走到数据库再抛 500。上限与 PostCreateRequest 一致（50/500）。
        setUpSecurityContext(1L, false);

        String longCategory = "分".repeat(51);
        mockMvc.perform(post("/post/draft")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Draft\",\"content\":\"C\",\"category\":\"" + longCategory + "\"}"))
                .andExpect(status().is(400))
                .andExpect(jsonPath("$.message").value("文章分类不能超过50字符"));

        String longCover = "/uploads/" + "a".repeat(492); // 共 501 字符
        mockMvc.perform(post("/post/draft")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Draft\",\"content\":\"C\",\"coverImage\":\"" + longCover + "\"}"))
                .andExpect(status().is(400))
                .andExpect(jsonPath("$.message").value("封面图片地址不能超过500字符"));
    }

    // ==================== 定时发布 ====================

    @Test
    @DisplayName("schedulePost_Success：解析出的时间与操作人原样交给服务层")
    void schedulePost_Success_DelegatesResolvedTime() throws Exception {
        setUpSecurityContext(1L, false);
        LocalDateTime target = LocalDateTime.of(2026, 12, 13, 9, 0);
        when(postPublishService.resolveScheduledAt("2026-12-13T09:00:00+08:00")).thenReturn(target);
        doNothing().when(postPublishService).schedule(eq(100L), eq(target), eq(1L), eq(false));

        mockMvc.perform(put("/post/100/schedule")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scheduledAt\":\"2026-12-13T09:00:00+08:00\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        verify(postPublishService).schedule(100L, target, 1L, false);
    }

    @Test
    @DisplayName("schedulePost_空时间_Returns400")
    void schedulePost_BlankTime_Returns400() throws Exception {
        setUpSecurityContext(1L, false);
        mockMvc.perform(put("/post/100/schedule")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scheduledAt\":\"\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("schedulePost_NotLoggedIn_Returns401")
    void schedulePost_NotLoggedIn_Returns401() throws Exception {
        mockMvc.perform(put("/post/100/schedule")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scheduledAt\":\"2026-12-13T09:00:00+08:00\"}"))
                .andExpect(status().is(401));
    }

    @Test
    @DisplayName("publishNow_Success：立即发布委托给服务层")
    void publishNow_Success() throws Exception {
        setUpSecurityContext(1L, false);
        doNothing().when(postPublishService).publishNow(eq(100L), eq(1L), eq(false));

        mockMvc.perform(put("/post/100/publish-now"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        verify(postPublishService).publishNow(100L, 1L, false);
    }

    @Test
    @DisplayName("publishNow_NotLoggedIn_Returns401")
    void publishNow_NotLoggedIn_Returns401() throws Exception {
        mockMvc.perform(put("/post/100/publish-now")).andExpect(status().is(401));
    }

    // ==================== 修订历史 ====================

    @Test
    @DisplayName("listRevisions_作者本人可见")
    void listRevisions_AuthorCanList() throws Exception {
        setUpSecurityContext(1L, false);
        BlogPost post = new BlogPost();
        post.setId(100L);
        post.setUserId(1L);
        when(blogPostService.getById(100L)).thenReturn(post);
        PostRevisionVO vo = new PostRevisionVO();
        vo.setId(5L);
        vo.setRevisionNo(3);
        vo.setTitle("旧标题");
        when(postRevisionService.listRevisions(100L)).thenReturn(List.of(vo));

        mockMvc.perform(get("/post/100/revisions"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].revisionNo").value(3))
                .andExpect(jsonPath("$.data[0].title").value("旧标题"));
    }

    @Test
    @DisplayName("listRevisions_非作者的普通用户_Returns403")
    void listRevisions_NonAuthorIsForbidden() throws Exception {
        setUpSecurityContext(1L, false); // 当前用户 1，作者是 2
        BlogPost post = new BlogPost();
        post.setId(100L);
        post.setUserId(2L);
        when(blogPostService.getById(100L)).thenReturn(post);

        mockMvc.perform(get("/post/100/revisions"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权查看此文章的修订历史"));

        verify(postRevisionService, never()).listRevisions(any());
    }

    @Test
    @DisplayName("listRevisions_管理员可见别人的文章")
    void listRevisions_AdminCanListOthers() throws Exception {
        setUpSecurityContext(9L, true);
        BlogPost post = new BlogPost();
        post.setId(100L);
        post.setUserId(2L);
        when(blogPostService.getById(100L)).thenReturn(post);
        when(postRevisionService.listRevisions(100L)).thenReturn(List.of());

        mockMvc.perform(get("/post/100/revisions"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));
    }

    @Test
    @DisplayName("getRandomPost：公开随机一文，返回 id 与标题")
    void getRandomPost_ReturnsPickedPost() throws Exception {
        RandomPostVO vo = new RandomPostVO();
        vo.setId(42L);
        vo.setTitle("随便看看的一篇");
        when(blogPostService.getRandomPublishedPost()).thenReturn(vo);

        mockMvc.perform(get("/post/random"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(42))
                .andExpect(jsonPath("$.data.title").value("随便看看的一篇"));
    }

    @Test
    @DisplayName("restoreRevision_委托给文章服务并返回恢复后的详情")
    void restoreRevision_Delegates() throws Exception {
        setUpSecurityContext(1L, false);
        PostDetailResponse detail = new PostDetailResponse();
        detail.setId(100L);
        detail.setTitle("恢复后的标题");
        when(blogPostService.restoreRevision(eq(100L), eq(5L), eq(1L), eq(false))).thenReturn(detail);

        mockMvc.perform(put("/post/100/revisions/5/restore"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.title").value("恢复后的标题"));
    }

    @Test
    @DisplayName("deleteRevision_非作者的普通用户_Returns403（不触达服务层）")
    void deleteRevision_NonAuthorIsForbidden() throws Exception {
        setUpSecurityContext(1L, false);
        BlogPost post = new BlogPost();
        post.setId(100L);
        post.setUserId(2L);
        when(blogPostService.getById(100L)).thenReturn(post);

        mockMvc.perform(delete("/post/100/revisions/5"))
                .andExpect(status().isForbidden());
        verify(postRevisionService, never()).deleteRevision(any(), any());
    }
}