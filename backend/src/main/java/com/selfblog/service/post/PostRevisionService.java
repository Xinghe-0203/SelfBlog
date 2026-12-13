package com.selfblog.service.post;

import com.selfblog.entity.BlogPost;
import com.selfblog.entity.PostRevision;
import com.selfblog.vo.post.PostRevisionVO;

import java.util.List;

/**
 * 文章修订历史：每次保存之前，把文章当前的样子存一份。
 *
 * <p>约定：<b>由文章服务在改库之前调用</b> {@link #saveRevisionIfChanged}，与文章更新处在同一个
 * 事务里；但本类的方法都不带 {@code @Transactional}。原因是修订历史只是安全网，绝不能因为它
 * 写不进去（最典型的是 MySQL 老库没有执行 {@code migration-selfblog.sql}、缺表）而让作者存不了文章。
 * 如果这里的方法挂了事务注解，它抛出的异常会在共享事务上打「只能回滚」的标记，
 * 调用方即使捕获了异常，最外层提交时仍然会失败。</p>
 */
public interface PostRevisionService {

    /** 每篇文章最多保留的修订条数；超出后从最旧的开始淘汰。 */
    int KEEP_PER_POST = 30;

    /**
     * 把文章当前的样子存成一条修订——前提是它与即将写入的内容不同。
     *
     * <p><b>不抛业务异常</b>之外的东西由调用方兜底：任何 {@link RuntimeException} 都应被调用方
     * 捕获并记日志，不影响本次保存。</p>
     *
     * @param current          文章当前行（改动之前读出来的）
     * @param currentTagIds    文章当前的标签 ID
     * @param nextFingerprint  即将写入的内容的指纹（{@code PostContentFingerprint.of(...)}）
     * @param operatorId       执行修改的人
     * @return 是否真的存了一条修订；内容没有实质变化时为 false
     */
    boolean saveRevisionIfChanged(BlogPost current, List<Long> currentTagIds,
                                  String nextFingerprint, Long operatorId);

    /**
     * 某篇文章的全部修订，新的在前，不带正文。
     *
     * @param postId 文章ID
     */
    List<PostRevisionVO> listRevisions(Long postId);

    /**
     * 单条修订（带正文）。
     *
     * @param postId     文章ID
     * @param revisionId 修订ID
     * @throws com.selfblog.common.exception.BusinessException 修订不存在或不属于该文章（404）
     */
    PostRevisionVO getRevision(Long postId, Long revisionId);

    /**
     * 读取一条修订的实体，校验它确实属于这篇文章。
     *
     * @throws com.selfblog.common.exception.BusinessException 修订不存在或不属于该文章（404）
     */
    PostRevision requireRevision(Long postId, Long revisionId);

    /**
     * 删除一条修订。
     *
     * @throws com.selfblog.common.exception.BusinessException 修订不存在或不属于该文章（404）
     */
    void deleteRevision(Long postId, Long revisionId);
}
