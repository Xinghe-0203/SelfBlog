package com.selfblog.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 文章修订历史（post_revision）的一行：某篇文章<b>被修改之前</b>的样子。
 *
 * <p>每次保存文章，先把当前状态存成一条修订，再写入新内容；所以「历史上出现过的每个版本」
 * 都能找回，包括最初的那一版（它会在第一次修改时被存下来）。每篇文章只保留最近
 * {@code PostRevisionService.KEEP_PER_POST} 条。</p>
 *
 * <p>本表<b>刻意不带</b> {@code @TableLogic}：淘汰旧修订必须是真的删除，否则「只保留最近 N 条」
 * 只是在逻辑上成立，表会无限长大。</p>
 */
@Data
@TableName("post_revision")
public class PostRevision implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long postId;

    /** 这篇文章的第几条修订，从 1 开始递增；只用于展示与保序，不是全局编号。 */
    private Integer revisionNo;

    private String title;

    private String content;

    private String summary;

    private String category;

    private String coverUrl;

    /** 话题 ID 数组文本，与 {@link BlogPost#getTopicIds()} 同一格式。 */
    private String topicIds;

    /** 标签 ID 数组文本。文章表本身不存标签（在 blog_post_tag 关联表里），这里冗余一份。 */
    private String tagIds;

    /** 正文等可编辑内容的 SHA-256，用来识别「这次保存没有任何实质改动」。 */
    private String contentHash;

    private Integer charCount;

    /** 执行这次修改的人。 */
    private Long createdBy;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
