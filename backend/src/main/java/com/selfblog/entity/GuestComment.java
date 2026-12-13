package com.selfblog.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("guest_comment")
public class GuestComment {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long postId;
    private String visitorHash;
    private String nickname;
    private String content;
    private Integer status;
    /** 父评论ID：null=顶层留言，有值=对某条留言的回复（只允许一层）。 */
    private Long parentId;
    /** 是否站长的回复：1=作者回复（昵称取后台「作者名」，前端显示作者徽标）。 */
    private Integer isAuthor;
    private LocalDateTime createTime;
}
