package com.selfblog.service.post;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.selfblog.entity.BlogPost;
import com.selfblog.vo.post.TrashPostVO;

/**
 * 回收站。
 *
 * <p>文章的「删除」一直是逻辑删除（{@code is_deleted = 1}），行还在，但此前没有任何入口能把它找回来；
 * 更麻烦的是删除那一刻还会把五个互动计数清零、把标签关联和评论/点赞/收藏软删掉。
 * 回收站做两件事：</p>
 * <ol>
 *   <li><b>删除时留底</b>（{@link #recordDeletion}）：把上面这些「原值」记进 {@code post_trash_meta}；</li>
 *   <li><b>恢复</b>（{@link #restore}）：把文章放回原状态，计数、标签关联、评论/点赞/收藏原样放回。</li>
 * </ol>
 * <p>另有<b>彻底删除</b>（{@link #purge}）：物理删除文章及其全部关联行，只对已经在回收站里的文章生效。</p>
 */
public interface PostTrashService {

    /**
     * 文章软删除时留底。<b>必须在</b>调用方清零计数、软删关联行之前调用，读到的才是原值。
     * 本方法不抛异常：留底失败只记错误日志，删除照常进行（恢复时拿不到计数与关联而已）。
     *
     * @param post       删除之前读出来的文章行
     * @param operatorId 执行删除的人
     */
    void recordDeletion(BlogPost post, Long operatorId);

    /**
     * 回收站列表，按删除时间倒序。
     *
     * @param keyword  标题关键词，可空
     * @param page     页码
     * @param pageSize 每页条数
     */
    IPage<TrashPostVO> listTrash(String keyword, Integer page, Integer pageSize);

    /**
     * 把文章从回收站恢复到删除前的状态。
     *
     * @param postId     文章ID
     * @param operatorId 操作人
     * @throws com.selfblog.common.exception.BusinessException 文章不在回收站里（404）
     */
    void restore(Long postId, Long operatorId);

    /**
     * 物理删除一篇已在回收站里的文章及其全部关联数据。不可恢复。
     *
     * @param postId     文章ID
     * @param operatorId 操作人
     * @throws com.selfblog.common.exception.BusinessException 文章不在回收站里（404）
     */
    void purge(Long postId, Long operatorId);
}
