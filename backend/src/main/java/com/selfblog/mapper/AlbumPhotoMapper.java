package com.selfblog.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.selfblog.entity.AlbumPhoto;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface AlbumPhotoMapper extends BaseMapper<AlbumPhoto> {

    @Select("SELECT MAX(sort_order) FROM album_photo WHERE album_id = #{albumId} AND is_deleted = 0")
    Integer maxSortOrder(@Param("albumId") Long albumId);
}
