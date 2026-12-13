package com.selfblog.service.post;

import java.time.LocalDateTime;

/**
 * 文章的发布形态：置顶、定时发布、到点自动上线。
 *
 * <p>与 {@link BlogPostService} 分开，是因为这几件事只涉及状态位与时间列，
 * 不碰正文，也不需要拖着整个文章服务的依赖。</p>
 */
public interface PostPublishService {

    /**
     * 把请求里的时间文本解析成服务器本地时间，并校验它落在允许排期的区间内。
     *
     * @param text 时间文本；空白表示「不定时」，返回 null
     * @return 解析后的本地时间；输入为空时为 null
     * @throws com.selfblog.common.exception.BusinessException 格式无法识别（400）或不在允许区间内（400）
     */
    LocalDateTime resolveScheduledAt(String text);

    /**
     * 置顶 / 取消置顶（仅管理员调用，权限在控制器层校验）。
     *
     * @param postId    文章ID
     * @param pinned    true=置顶，false=取消置顶
     * @param operatorId 操作人ID
     */
    void setPinned(Long postId, boolean pinned, Long operatorId);

    /**
     * 把一篇尚未发布的文章改为定时发布。已发布的文章会被拒绝：把线上文章悄悄撤回再定时，
     * 不是「改个时间」那么简单。
     *
     * @param postId      文章ID
     * @param scheduledAt 定时发布时间（已校验）
     * @param operatorId  操作人ID
     * @param isAdmin     操作人是否管理员（非管理员只能改自己的文章）
     */
    void schedule(Long postId, LocalDateTime scheduledAt, Long operatorId, boolean isAdmin);

    /**
     * 立即发布一篇定时中的文章（不再等到预定时间）。
     *
     * @param postId     文章ID
     * @param operatorId 操作人ID
     * @param isAdmin    操作人是否管理员
     */
    void publishNow(Long postId, Long operatorId, boolean isAdmin);

    /**
     * 把所有到点的定时文章发布上线。由后台任务周期性调用；也可以在测试里直接调用。
     *
     * @return 本次发布的文章数
     */
    int publishDueScheduledPosts();
}
