package com.selfblog.service.post.impl;

import cn.hutool.json.JSONUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.selfblog.common.exception.BusinessException;
import com.selfblog.entity.BlogPost;
import com.selfblog.entity.PostRevision;
import com.selfblog.mapper.PostRevisionMapper;
import com.selfblog.service.post.PostRevisionService;
import com.selfblog.utils.PostContentFingerprint;
import com.selfblog.vo.post.PostRevisionVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * 修订历史的实现。类上与方法上都<b>刻意不加</b> {@code @Transactional}，原因见接口注释。
 */
@Slf4j
@Service
public class PostRevisionServiceImpl implements PostRevisionService {

    /** 修订号唯一键冲突时的重试次数。冲突只可能来自同一篇文章的两次并发保存。 */
    private static final int INSERT_ATTEMPTS = 3;

    @Autowired
    private PostRevisionMapper postRevisionMapper;

    @Override
    public boolean saveRevisionIfChanged(BlogPost current, List<Long> currentTagIds,
                                         String nextFingerprint, Long operatorId) {
        String currentFingerprint = PostContentFingerprint.of(current.getTitle(), current.getContent(),
                current.getSummary(), current.getCategory(), current.getCoverUrl(), current.getTopicIds(),
                currentTagIds);
        if (currentFingerprint.equals(nextFingerprint)) {
            return false;
        }
        PostRevision revision = new PostRevision();
        revision.setPostId(current.getId());
        revision.setTitle(current.getTitle());
        revision.setContent(current.getContent());
        revision.setSummary(current.getSummary());
        revision.setCategory(current.getCategory());
        revision.setCoverUrl(current.getCoverUrl());
        revision.setTopicIds(current.getTopicIds());
        revision.setTagIds(currentTagIds == null || currentTagIds.isEmpty() ? null : JSONUtil.toJsonStr(currentTagIds));
        revision.setContentHash(currentFingerprint);
        revision.setCharCount(current.getContent() == null ? 0 : current.getContent().length());
        revision.setCreatedBy(operatorId);

        int insertedNo = insertWithRetry(revision);
        // 只保留最近 KEEP_PER_POST 条：第 insertedNo 条留下来后，编号 <= insertedNo - KEEP 的都可以删
        int keepFrom = insertedNo - KEEP_PER_POST;
        if (keepFrom > 0) {
            postRevisionMapper.delete(new LambdaQueryWrapper<PostRevision>()
                    .eq(PostRevision::getPostId, current.getId())
                    .le(PostRevision::getRevisionNo, keepFrom));
        }
        return true;
    }

    @Override
    public List<PostRevisionVO> listRevisions(Long postId) {
        // 列表不取 content：单条正文上限 30 万字符，30 条全读出来就是几 MB
        return postRevisionMapper.selectList(new LambdaQueryWrapper<PostRevision>()
                        .select(PostRevision.class, field -> !"content".equals(field.getColumn()))
                        .eq(PostRevision::getPostId, postId)
                        .orderByDesc(PostRevision::getRevisionNo))
                .stream().map(this::toVO).toList();
    }

    @Override
    public PostRevisionVO getRevision(Long postId, Long revisionId) {
        return toVO(requireRevision(postId, revisionId));
    }

    @Override
    public PostRevision requireRevision(Long postId, Long revisionId) {
        PostRevision revision = revisionId == null ? null : postRevisionMapper.selectById(revisionId);
        if (revision == null || !Objects.equals(revision.getPostId(), postId)) {
            throw new BusinessException(404, "修订记录不存在");
        }
        return revision;
    }

    @Override
    public void deleteRevision(Long postId, Long revisionId) {
        PostRevision revision = requireRevision(postId, revisionId);
        postRevisionMapper.deleteById(revision.getId());
        log.info("删除修订记录：postId={}, revisionId={}, revisionNo={}", postId, revisionId, revision.getRevisionNo());
    }

    /**
     * 插入修订，修订号取「当前最大号 + 1」。同一篇文章的两次保存如果几乎同时到达，会算出同一个号，
     * 第二个插入撞上唯一键；这时重新取号再试即可。其它原因的失败原样抛出。
     *
     * @return 最终写入的修订号
     */
    private int insertWithRetry(PostRevision revision) {
        RuntimeException lastFailure = null;
        for (int attempt = 1; attempt <= INSERT_ATTEMPTS; attempt++) {
            Integer max = postRevisionMapper.selectMaxRevisionNo(revision.getPostId());
            revision.setRevisionNo(max == null ? 1 : max + 1);
            try {
                postRevisionMapper.insert(revision);
                return revision.getRevisionNo();
            } catch (RuntimeException e) {
                lastFailure = e;
                if (!isUniqueViolation(e)) {
                    throw e;
                }
                log.warn("修订号冲突，重试：postId={}, attempt={}", revision.getPostId(), attempt);
            }
        }
        throw lastFailure;
    }

    /**
     * 是否唯一键冲突。三种数据库报出来的异常类型并不统一：MySQL 经 Spring 翻译是
     * {@link DuplicateKeyException}，SQLite 的 SQLState 是 {@code SQLITE_CONSTRAINT} 这种非标准值，
     * 所以除了标准判断之外再看一眼报错文本。
     */
    static boolean isUniqueViolation(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof DuplicateKeyException) {
                return true;
            }
            if (cause instanceof SQLException sql) {
                String state = sql.getSQLState();
                if (state != null && state.startsWith("23")) {
                    return true;
                }
                String message = sql.getMessage();
                if (message != null) {
                    String lower = message.toLowerCase(Locale.ROOT);
                    if (lower.contains("unique") || lower.contains("duplicate")) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private PostRevisionVO toVO(PostRevision revision) {
        PostRevisionVO vo = new PostRevisionVO();
        vo.setId(revision.getId());
        vo.setPostId(revision.getPostId());
        vo.setRevisionNo(revision.getRevisionNo());
        vo.setTitle(revision.getTitle());
        vo.setSummary(revision.getSummary());
        vo.setCategory(revision.getCategory());
        vo.setCoverUrl(revision.getCoverUrl());
        vo.setTopicIds(BlogPost.parseTopicIds(revision.getTopicIds()));
        vo.setTagIds(parseIds(revision.getTagIds()));
        vo.setContentHash(revision.getContentHash());
        vo.setCharCount(revision.getCharCount());
        vo.setCreatedBy(revision.getCreatedBy());
        vo.setCreateTime(revision.getCreateTime());
        vo.setContent(revision.getContent());
        return vo;
    }

    private static List<Long> parseIds(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<Long> ids = JSONUtil.toList(json, Long.class);
            return ids == null ? List.of() : ids;
        } catch (RuntimeException e) {
            return List.of();
        }
    }
}
