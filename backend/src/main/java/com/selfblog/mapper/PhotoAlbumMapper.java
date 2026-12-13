package com.selfblog.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.selfblog.entity.PhotoAlbum;
import lombok.Getter;
import lombok.Setter;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface PhotoAlbumMapper extends BaseMapper<PhotoAlbum> {

    /** 仅供公开列表读取，不装载密码散列、文件路径、图注或照片明细。 */
    @Getter
    @Setter
    class Summary extends PhotoAlbum {
        private long photoCount;
    }

    // 每个相册只返回一行。计数与首图查询复用 idx_album_photo_order；
    // 指定封面也必须未删除且属于该相册，否则按详情页的稳定顺序回落到第一张。
    @Select("""
            SELECT a.id, a.title, a.description, a.is_private, a.sort_order, a.create_time,
                   (SELECT COUNT(*) FROM album_photo p
                    WHERE p.album_id = a.id AND p.is_deleted = 0) AS photo_count,
                   CASE WHEN a.is_private = 1 THEN NULL ELSE COALESCE(
                       (SELECT c.id FROM album_photo c
                        WHERE c.id = a.cover_photo_id AND c.album_id = a.id AND c.is_deleted = 0),
                       (SELECT f.id FROM album_photo f
                        WHERE f.album_id = a.id AND f.is_deleted = 0
                        ORDER BY f.sort_order, f.create_time, f.id LIMIT 1)
                   ) END AS cover_photo_id
            FROM photo_album a
            WHERE a.is_deleted = 0
            ORDER BY a.sort_order, a.create_time DESC, a.id
            """)
    List<Summary> selectPublicSummaries();
}
