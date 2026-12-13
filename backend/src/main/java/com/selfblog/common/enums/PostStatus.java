package com.selfblog.common.enums;

/**
 * 文章状态枚举
 * 0=待审核, 1=已发布, 2=已驳回, 3=定时发布中
 *
 * <p>{@link #SCHEDULED} 单独占一个值，而不是借用「待审核」：待审核的含义是「等人来审」，
 * 定时文章出现在待审列表里会被管理员误点「通过」而提前发布，也会让审核通过数虚高。
 * 全站所有「只给读者看」的查询都以 {@code status = 1} 为准，所以定时中的文章天然不可见，
 * 不需要再逐处加排除条件。</p>
 */
public enum PostStatus {
    PENDING_REVIEW(0, "待审核"),
    PUBLISHED(1, "已发布"),
    REJECTED(2, "已驳回"),
    SCHEDULED(3, "定时发布中");

    private final int value;
    private final String description;

    PostStatus(int value, String description) {
        this.value = value;
        this.description = description;
    }

    public int getValue() {
        return value;
    }

    public String getDescription() {
        return description;
    }

    public static PostStatus fromValue(int value) {
        for (PostStatus status : values()) {
            if (status.value == value) {
                return status;
            }
        }
        return null;
    }

    public boolean isPublished() {
        return this == PUBLISHED;
    }

    public boolean isPendingReview() {
        return this == PENDING_REVIEW;
    }

    public boolean isRejected() {
        return this == REJECTED;
    }

    public boolean isScheduled() {
        return this == SCHEDULED;
    }
}
