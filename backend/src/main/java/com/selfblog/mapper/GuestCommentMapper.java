package com.selfblog.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.selfblog.entity.GuestComment;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface GuestCommentMapper extends BaseMapper<GuestComment> {

    /** 回复和删除先锁同一条留言，避免检查后又插入回复；SQLite 由事务串行化写操作。 */
    GuestComment selectForThreadChange(@Param("id") Long id);

    /** 创建时间由数据库生成，去重窗口也用库时钟，避免 SQLite 文本时间的空格与 JDBC 的 T 比较错序。 */
    long countRecentDuplicates(@Param("visitorHash") String visitorHash, @Param("content") String content,
                               @Param("minutes") int minutes);
}
