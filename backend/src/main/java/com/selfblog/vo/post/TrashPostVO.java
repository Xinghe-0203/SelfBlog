package com.selfblog.vo.post;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 回收站条目 VO。
 *
 * <p>字段名与 {@code selectTrashPage} 的列名一一对应（下划线转驼峰），所以那条 SQL 不写别名。</p>
 */
@Data
@Schema(description = "回收站文章条目")
public class TrashPostVO {

    @Schema(description = "文章ID", example = "123")
    private Long id;

    @Schema(description = "作者ID", example = "1")
    private Long userId;

    @Schema(description = "文章标题")
    private String title;

    @Schema(description = "文章摘要")
    private String summary;

    @Schema(description = "封面图片URL")
    private String coverUrl;

    @Schema(description = "文章分类")
    private String category;

    @Schema(description = "删除前的状态：0=待审核，1=已发布，2=已驳回，3=定时发布中", example = "1")
    private Integer status;

    @Schema(description = "话题ID数组（JSON 文本）")
    private String topicIds;

    @Schema(description = "创建时间")
    private LocalDateTime createTime;

    @Schema(description = "删除时间（近似；本功能上线前删除的文章取最后更新时间）")
    private LocalDateTime deletedAt;

    @Schema(description = "执行删除的用户ID")
    private Long deletedBy;

    // 下面五个计数是「删除前」的原值，来自 post_trash_meta 快照；没有快照的老文章为 0。

    @Schema(description = "删除前的阅读量", example = "1000")
    private Long viewCount;

    @Schema(description = "删除前的点赞数", example = "50")
    private Integer likeCount;

    @Schema(description = "删除前的评论数", example = "10")
    private Integer commentCount;

    @Schema(description = "删除前的收藏数", example = "5")
    private Integer collectCount;

    @Schema(description = "删除前的分享数", example = "3")
    private Integer shareCount;
}
