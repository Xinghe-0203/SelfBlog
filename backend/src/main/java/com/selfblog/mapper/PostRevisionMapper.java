package com.selfblog.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.selfblog.entity.PostRevision;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 文章修订历史 Mapper。
 */
@Mapper
public interface PostRevisionMapper extends BaseMapper<PostRevision> {

    /**
     * 某篇文章当前最大的修订号；一条修订都没有时返回 {@code null}。
     *
     * @param postId 文章ID
     * @return 最大修订号，或 null
     */
    Integer selectMaxRevisionNo(@Param("postId") Long postId);
}
