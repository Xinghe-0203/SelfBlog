package com.selfblog.utils;

import com.selfblog.entity.BlogPost;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

/**
 * 文章「可编辑内容」的指纹：标题、正文、摘要、分类、封面、话题、标签七项的 SHA-256。
 *
 * <p>用途是回答一个问题——「这次保存和库里的版本比，有没有实质改动？」没有就不必存一条修订，
 * 否则作者每点一次保存（哪怕什么都没改）都会多出一条一模一样的历史，把真正有用的旧版本挤掉。</p>
 *
 * <p>两处会算这个值，必须算出同一个结果，所以规则刻意做得与存储形态无关：</p>
 * <ul>
 *   <li>七项之间用「长度前缀」分隔，内容里即使出现分隔符也不会串位；</li>
 *   <li>null 与空串视为相同（表单里的空摘要保存后可能是 null，也可能是 ""）；</li>
 *   <li>话题与标签只看 ID 的集合，排序后参与计算：{@code [3, 5]} 与 {@code [5,3]}、
 *       {@code "[3, 5]"} 与 {@code "[3,5]"} 是同一份内容。</li>
 * </ul>
 */
public final class PostContentFingerprint {

    private PostContentFingerprint() {
    }

    /**
     * 计算指纹。
     *
     * @param topicIdsJson 话题 ID 数组的 JSON 文本（可为 null），按 {@link BlogPost#parseTopicIds} 解析
     * @param tagIds       标签 ID 列表（可为 null）
     */
    public static String of(String title, String content, String summary, String category,
                             String coverUrl, String topicIdsJson, List<Long> tagIds) {
        StringBuilder canonical = new StringBuilder();
        append(canonical, title);
        append(canonical, content);
        append(canonical, summary);
        append(canonical, category);
        append(canonical, coverUrl);
        append(canonical, sortedIds(BlogPost.parseTopicIds(topicIdsJson)));
        append(canonical, sortedIds(tagIds));
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(canonical.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            // SHA-256 是 Java 平台必备算法，走到这里说明运行环境本身有问题
            throw new IllegalStateException("当前 JVM 不支持 SHA-256", e);
        }
    }

    /** 追加一段内容：先写长度再写正文，避免 "ab"+"c" 与 "a"+"bc" 得到相同的输入。 */
    private static void append(StringBuilder target, String part) {
        String value = part == null ? "" : part;
        target.append(value.length()).append(':').append(value);
    }

    private static void append(StringBuilder target, List<Long> ids) {
        target.append(ids.size()).append(':');
        for (Long id : ids) {
            target.append(id).append(',');
        }
    }

    private static List<Long> sortedIds(List<Long> ids) {
        List<Long> copy = ids == null ? new ArrayList<>() : new ArrayList<>(ids);
        copy.removeIf(java.util.Objects::isNull);
        copy.sort(Long::compareTo);
        return copy;
    }
}
