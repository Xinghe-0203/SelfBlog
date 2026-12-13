package com.selfblog.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.selfblog.entity.PostTrashMeta;
import org.apache.ibatis.annotations.Mapper;

/**
 * 回收站快照 Mapper。只用 MyBatis-Plus 通用方法，不写 XML。
 */
@Mapper
public interface PostTrashMetaMapper extends BaseMapper<PostTrashMeta> {
}
