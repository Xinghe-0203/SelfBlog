package com.selfblog.vo.site;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

@Data
public class GuestCommentVO {
    private Long id;
    private Long postId;
    private String postTitle;
    private String nickname;
    private String content;
    private Integer status;
    private LocalDateTime createTime;
    /** 父评论ID：null=顶层留言 */
    private Long parentId;
    /** 是否站长的回复（前端显示「作者」徽标） */
    private Integer isAuthor;
    /** 顶层留言下的回复（按时间正序）；回复本身这个字段为空列表 */
    private List<GuestCommentVO> replies;
}
