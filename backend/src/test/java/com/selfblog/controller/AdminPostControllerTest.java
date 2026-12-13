package com.selfblog.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.selfblog.controller.admin.AdminPostController;
import com.selfblog.dto.post.AdminPostQueryRequest;
import com.selfblog.service.post.BlogPostService;
import com.selfblog.service.post.PostPublishService;
import com.selfblog.service.post.PostTrashService;
import com.selfblog.utils.JwtUtils;
import com.selfblog.utils.UserContext;
import com.selfblog.vo.post.PostDetailResponse;
import com.selfblog.vo.post.TrashPostVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * AdminPostController 契约测试。
 *
 * <p>路径不写 {@code /api}（测试 profile 的 {@code app.api-prefix} 为空）。
 * 必须 {@code @MockBean JwtUtils}，否则 {@code SecurityConfig} 的过滤器没有 Bean、上下文起不来；
 * 切片里方法级 {@code @PreAuthorize} 是生效的：管理员 200、普通用户 403、匿名 401。</p>
 *
 * <p>列表条目不带正文是 {@code PostQueryServiceImpl} 的职责（见
 * {@code PostQueryServiceAdminListTest}）；这里钉住控制器把它原样透传、
 * 以及查询参数（状态筛选、分页上限）正确到达服务层。</p>
 */
@WebMvcTest(AdminPostController.class)
@DisplayName("AdminPostController")
class AdminPostControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private BlogPostService blogPostService;
    @MockBean
    private PostPublishService postPublishService;
    @MockBean
    private PostTrashService postTrashService;
    @MockBean
    private JwtUtils jwtUtils;

    @Test
    @WithMockUser(roles = "admin")
    @DisplayName("管理员可以读取文章列表；条目原样透传")
    void adminCanListPosts() throws Exception {
        PostDetailResponse item = new PostDetailResponse();
        item.setId(11L);
        item.setTitle("列表条目");
        item.setStatus(1);
        Page<PostDetailResponse> page = new Page<>(2, 5, 12);
        page.setRecords(java.util.List.of(item));
        when(blogPostService.getAdminPostList(any())).thenReturn(page);

        mockMvc.perform(get("/admin/post/list").param("pageNum", "2").param("pageSize", "5").param("status", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(12))
                .andExpect(jsonPath("$.data.current").value(2))
                .andExpect(jsonPath("$.data.records[0].id").value(11))
                .andExpect(jsonPath("$.data.records[0].title").value("列表条目"));

        ArgumentCaptor<AdminPostQueryRequest> captor = ArgumentCaptor.forClass(AdminPostQueryRequest.class);
        verify(blogPostService).getAdminPostList(captor.capture());
        assertEquals(2, captor.getValue().getPageNum());
        assertEquals(5, captor.getValue().getPageSize());
        assertEquals(1, captor.getValue().getStatus());
    }

    @Test
    @WithMockUser(roles = "admin")
    @DisplayName("每页数量超过 100 被参数校验拒绝为 400")
    void pageSizeOverHundredIsRejected() throws Exception {
        mockMvc.perform(get("/admin/post/list").param("pageSize", "101"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @WithMockUser(roles = "user")
    @DisplayName("非管理员一律 403")
    void nonAdminIsForbidden() throws Exception {
        mockMvc.perform(get("/admin/post/list")).andExpect(status().isForbidden());
        mockMvc.perform(get("/admin/post/review-list")).andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("匿名访问后台文章接口被拒绝（403，切片里的匿名用户不触发 401 入口）")
    void anonymousIsRejected() throws Exception {
        mockMvc.perform(get("/admin/post/list")).andExpect(status().isForbidden());
    }

    // ==================== 置顶 / 回收站 ====================
    // 这些接口要读 SecurityUtils.getCurrentUserId()（审计用），所以不能用 @WithMockUser
    // （它的 principal 是字符串，SecurityUtils 认不出来）。这里按生产里的方式放进 UserContext。

    private static final Long ADMIN_ID = 77L;

    private void authenticateAsAdmin() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                new UserContext(ADMIN_ID, "admin"), null,
                List.of(new SimpleGrantedAuthority("ROLE_admin"))));
    }

    @Test
    @DisplayName("置顶/取消置顶：请求体与操作人原样交给服务层")
    void adminCanPinPost() throws Exception {
        authenticateAsAdmin();
        mockMvc.perform(put("/admin/post/11/pin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pinned\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        verify(postPublishService).setPinned(11L, true, ADMIN_ID);
    }

    @Test
    @DisplayName("置顶请求缺 pinned 字段 → 400")
    void pinWithoutFlagIsRejected() throws Exception {
        authenticateAsAdmin();
        mockMvc.perform(put("/admin/post/11/pin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("回收站列表：关键词与分页原样透传")
    void adminCanListTrash() throws Exception {
        authenticateAsAdmin();
        TrashPostVO vo = new TrashPostVO();
        vo.setId(11L);
        vo.setTitle("被删的文章");
        Page<TrashPostVO> page = new Page<>(1, 10, 2);
        page.setRecords(List.of(vo));
        when(postTrashService.listTrash(eq("被删"), eq(1), eq(10))).thenReturn(page);

        mockMvc.perform(get("/admin/post/trash").param("keyword", "被删").param("pageNum", "1").param("pageSize", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.records[0].title").value("被删的文章"));
    }

    @Test
    @DisplayName("回收站恢复与彻底删除都带上操作人")
    void adminCanRestoreAndPurgeTrash() throws Exception {
        authenticateAsAdmin();
        mockMvc.perform(put("/admin/post/trash/11/restore")).andExpect(status().isOk());
        mockMvc.perform(delete("/admin/post/trash/11")).andExpect(status().isOk());

        verify(postTrashService).restore(11L, ADMIN_ID);
        verify(postTrashService).purge(11L, ADMIN_ID);
    }

    @Test
    @DisplayName("普通用户不能置顶、不能看回收站")
    void normalUserCannotPinOrSeeTrash() throws Exception {
        mockMvc.perform(put("/admin/post/11/pin").contentType(MediaType.APPLICATION_JSON).content("{\"pinned\":true}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/admin/post/trash")).andExpect(status().isForbidden());
    }
}
