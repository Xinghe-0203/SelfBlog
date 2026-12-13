package com.selfblog.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 回收站快照（post_trash_meta）。
 *
 * <p>文章软删除的那一刻会发生三件「不可逆」的事：五个互动计数被清零、标签关联与
 * 评论/点赞/收藏被软删、话题计数被减掉。其中前两件的原值只在这里留了一份底，
 * 所以这张表就是「恢复文章」能否原样恢复的全部依据。</p>
 *
 * <p>本表<b>刻意不带</b> {@code @TableLogic}：它不是业务数据，随文章一起物理删除
 * （恢复成功或彻底删除时删行），不参与任何逻辑删除过滤。</p>
 *
 * <p>{@code *_ids} 四列都是 JSON 数组文本（如 {@code [12,15]}），沿用 hutool 生成、
 * {@code JSONUtil.toList} 解析的既有做法。</p>
 */
@Data
@TableName("post_trash_meta")
public class PostTrashMeta implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 文章 ID；一篇文章最多一行，主键即可保证幂等。 */
    @TableId(type = IdType.INPUT)
    private Long postId;

    /** 执行删除的人。 */
    private Long deletedBy;

    /** 删除时间。回收站列表按它倒序。 */
    private LocalDateTime deletedAt;

    private Long viewCount;
    private Integer likeCount;
    private Integer commentCount;
    private Integer collectCount;
    private Integer shareCount;

    /** 删除时的话题 ID 数组（文章行自己还留着 topic_ids，这里只是冗余，便于排查）。 */
    private String topicIds;

    /** 删除时仍然有效的标签关联的标签 ID。 */
    private String tagIds;

    /** 删除时仍然有效的评论行 ID；恢复时只复活这些，用户此前自己删掉的评论不会被带回来。 */
    private String commentIds;

    private String likeIds;

    private String collectIds;
}
