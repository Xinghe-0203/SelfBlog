package com.selfblog.dto.post;

/** 一条可见的文章标签关联；仅用于批量查询，不向 API 额外暴露 postId。 */
public record PostTagRow(Long postId, Long tagId, String name) {}
