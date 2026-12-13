package com.selfblog.service.site;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.selfblog.dto.site.GuestCommentRequest;
import com.selfblog.vo.site.GuestCommentVO;

public interface GuestCommentService {
    IPage<GuestCommentVO> getPublicComments(Long postId, Integer page, Integer pageSize);
    Long createComment(GuestCommentRequest request);

    /**
     * 站长回复一条顶层留言（作者回复）。只允许回复顶层留言；回复的显示昵称取后台「作者名」。
     *
     * @param parentId 父留言ID（必须是顶层留言）
     * @param content  回复内容
     * @return 回复的留言ID
     */
    Long replyToComment(Long parentId, String content);

    IPage<GuestCommentVO> getAdminComments(Integer page, Integer pageSize, Integer status);
    void updateStatus(Long id, Integer status);
    void delete(Long id);
}
