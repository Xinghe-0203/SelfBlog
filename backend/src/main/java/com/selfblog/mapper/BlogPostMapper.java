package com.selfblog.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.selfblog.entity.BlogPost;
import com.selfblog.vo.post.TrashPostVO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 文章 Mapper 接口
 * 【数据库兼容】MySQL/SQLite - 自定义 SQL 已移至 BlogPostMapper.xml
 */
@Mapper
public interface BlogPostMapper extends BaseMapper<BlogPost> {

    Long countDistinctAuthorsSince(@Param("since") LocalDateTime since);

    void incrementViewCount(@Param("id") Long id);

    void incrementLikeCount(@Param("id") Long id);

    void decrementLikeCount(@Param("id") Long id);

    void incrementCommentCount(@Param("id") Long id);

    /**
     * 相对减法（C8 之前的形状）。带 {@code comment_count >= #{count}} 守卫，计数一旦漂低就静默
     * 不生效、越漂越高，无法自愈；删除评论的路径已改用 {@link #syncCommentCount}。
     *
     * @param id 文章ID
     * @param count 减少数量
     * @deprecated 使用 {@link #syncCommentCount(Long, int)} 写入绝对值
     */
    @Deprecated
    void decrementCommentCount(@Param("id") Long id, @Param("count") int count);

    /**
     * 把 {@code blog_post.comment_count} 直接写成绝对值（C8）。
     *
     * <p>相对减法只能"记账"，一旦历史数据已经漂移（重复删除、并发删除、早期缺守卫的写入），
     * 减多少都无法回到真实值。这里用真实行数覆盖，计数可以自我纠正。</p>
     *
     * @param id 文章ID
     * @param count 当前真实评论数（来自 {@code SELECT COUNT(*)}）
     */
    @Update("UPDATE blog_post SET comment_count = #{count} WHERE id = #{id} AND is_deleted = 0")
    void syncCommentCount(@Param("id") Long id, @Param("count") int count);

    void incrementCollectCount(@Param("id") Long id);

    void decrementCollectCount(@Param("id") Long id);

    void incrementShareCount(@Param("id") Long id);

    List<Map<String, Object>> countPostsGroupByDate(@Param("since") LocalDateTime since);

    /**
     * 访客看板的「文章总浏览量」：直接 SUM 聚合，替代「全量已发布文章行拉到内存求和」。
     * 过滤条件与旧实现逐项一致（is_deleted=0 + status=1）；COALESCE 保证零行时返回 0
     * 而不是 NULL。语句在 BlogPostMapper.xml（无 databaseId 的可移植共享语句）。
     */
    Long sumPublishedPostViews();

    /**
     * 仅在写事务中调用，并且必须早于标签、修订、回收站等普通查询，避免 MySQL 提前建立旧读视图。
     * 只匹配期望的逻辑删除状态；普通编辑传 0，恢复或彻底删除传 1。
     */
    BlogPost selectForMutation(@Param("id") Long id, @Param("deleted") int deleted);

    // ==================== 回收站 ====================
    // BlogPost 带 @TableLogic，BaseMapper 的所有查询/更新都会自动追加 is_deleted = 0，
    // 所以「读取或改动已删除文章」只能走下面这些手写语句。

    /**
     * 把文章从回收站放回正常列表。只对 {@code is_deleted = 1} 的行生效。
     *
     * <p>恢复后一律<b>不置顶</b>：作者删文时多半已经忘了它曾置顶，恢复后直接跳回列表顶部会很突兀。</p>
     *
     * @param restoreCounts 是否还原互动计数（没有快照的老文章只能保留删除时被清零的 0）
     * @return 影响行数；0 表示文章已不在回收站（并发下被别人恢复或彻底删除了）
     */
    int restoreFromTrash(@Param("id") Long id,
                         @Param("restoreTime") LocalDateTime restoreTime,
                         @Param("restoreCounts") boolean restoreCounts,
                         @Param("viewCount") long viewCount,
                         @Param("likeCount") int likeCount,
                         @Param("commentCount") int commentCount,
                         @Param("collectCount") int collectCount,
                         @Param("shareCount") int shareCount);

    /**
     * 回收站列表（分页）。按删除时间倒序；互动计数优先显示快照里的原值。
     *
     * @param page 分页参数
     * @param keyword 标题关键词的 LIKE 模式（已经过 {@code SqlLikeUtils} 转义），为 null 表示不筛选
     * @return 回收站条目页
     */
    IPage<TrashPostVO> selectTrashPage(
            IPage<TrashPostVO> page,
            @Param("keyword") String keyword);

    /**
     * 恢复文章时把删除瞬间仍然有效的子行复活：只认快照里记下的 ID，
     * 用户在删文之前自己删掉的评论/点赞/收藏不会被带回来。
     *
     * @param ids 快照里记录的行 ID，不能为空（调用方保证）
     * @return 影响行数
     */
    int reviveComments(@Param("ids") List<Long> ids);

    int reviveLikes(@Param("ids") List<Long> ids);

    int reviveCollects(@Param("ids") List<Long> ids);

    /**
     * 物理删除文章的某张关联表里属于它的行（彻底删除用）。
     * {@code table} 只能是 XML 里白名单枚举出来的表名之一，传别的名字会生成非法 SQL 而报错。
     *
     * @param table 关联表名（见 XML 中的 {@code <choose>} 白名单）
     * @param postId 文章ID
     * @return 影响行数
     */
    int purgePostChildren(@Param("table") String table, @Param("postId") Long postId);

    /**
     * 物理删除文章行本身，只对 {@code is_deleted = 1} 的行生效（必须先进回收站才能彻底删除）。
     *
     * @return 影响行数；0 表示文章不存在或不在回收站
     */
    int purgePostRow(@Param("id") Long id);
}
