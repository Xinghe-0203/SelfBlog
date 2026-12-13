package com.selfblog.vo.post;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 文章修订 VO。列表接口不带 {@code content}（序列化时省略），单条详情接口才返回正文。
 */
@Data
@Schema(description = "文章修订")
public class PostRevisionVO {

    @Schema(description = "修订ID", example = "42")
    private Long id;

    @Schema(description = "所属文章ID", example = "123")
    private Long postId;

    @Schema(description = "这是该文章的第几条修订（从 1 开始，越大越新）", example = "3")
    private Integer revisionNo;

    @Schema(description = "修订保存时的标题")
    private String title;

    @Schema(description = "修订保存时的摘要")
    private String summary;

    @Schema(description = "修订保存时的分类")
    private String category;

    @Schema(description = "修订保存时的封面图片URL")
    private String coverUrl;

    @Schema(description = "修订保存时的话题ID")
    private List<Long> topicIds;

    @Schema(description = "修订保存时的标签ID")
    private List<Long> tagIds;

    @Schema(description = "正文等可编辑内容的 SHA-256（前端用它判断两个版本是否完全相同）")
    private String contentHash;

    @Schema(description = "正文字符数", example = "2400")
    private Integer charCount;

    @Schema(description = "执行这次修改的用户ID")
    private Long createdBy;

    @Schema(description = "修订时间（即这次保存发生的时刻）")
    private LocalDateTime createTime;

    @Schema(description = "修订保存时的正文；仅单条详情接口返回")
    private String content;
}
