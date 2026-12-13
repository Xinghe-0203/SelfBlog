package com.selfblog.utils;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 文章内容指纹的规则测试。两处（保存前与库里的行）都调用它来算指纹，
 * 所以「同样的内容必须算出同样的值、不同的内容必须算出不同的值」是它的全部契约。
 */
@DisplayName("PostContentFingerprint")
class PostContentFingerprintTest {

    @Test
    @DisplayName("null 与空串等价：表单里的空摘要落库后可能是 null 也可能是 \"\"")
    void nullAndEmptyAreEquivalent() {
        assertEquals(
                PostContentFingerprint.of("标题", "正文", null, "分类", null, null, List.of()),
                PostContentFingerprint.of("标题", "正文", "", "分类", "", null, List.of()));
    }

    @Test
    @DisplayName("话题/标签只看集合，顺序与 JSON 写法都不影响结果")
    void collectionsAreOrderAndFormatInsensitive() {
        assertEquals(
                PostContentFingerprint.of("标题", "正文", "摘要", "分类", "/c.png", "[3,5]", List.of(7L, 9L)),
                PostContentFingerprint.of("标题", "正文", "摘要", "分类", "/c.png", "[5, 3]", List.of(9L, 7L)));
    }

    @Test
    @DisplayName("任何一项内容变化都会改变指纹（包括话题增删）")
    void anyContentChangeChangesTheFingerprint() {
        String base = PostContentFingerprint.of("标题", "正文", "摘要", "分类", "/c.png", "[3,5]", List.of(7L));
        assertNotEquals(base, PostContentFingerprint.of("标题2", "正文", "摘要", "分类", "/c.png", "[3,5]", List.of(7L)));
        assertNotEquals(base, PostContentFingerprint.of("标题", "正文2", "摘要", "分类", "/c.png", "[3,5]", List.of(7L)));
        assertNotEquals(base, PostContentFingerprint.of("标题", "正文", "摘要", "分类", "/c.png", "[3,5,6]", List.of(7L)));
        assertNotEquals(base, PostContentFingerprint.of("标题", "正文", "摘要", "分类", "/c.png", "[3,5]", List.of()));
    }

    @Test
    @DisplayName("长度前缀保证不会串位：\"ab\"+\"c\" 与 \"a\"+\"bc\" 不是同一份内容")
    void lengthPrefixPreventsConcatenationCollisions() {
        assertNotEquals(
                PostContentFingerprint.of("ab", "c", null, null, null, null, List.of()),
                PostContentFingerprint.of("a", "bc", null, null, null, null, List.of()));
    }

    @Test
    @DisplayName("输出是稳定的 64 位十六进制 SHA-256")
    void outputIsAStableSha256Hex() {
        String fingerprint = PostContentFingerprint.of("标题", "正文", null, null, null, null, List.of());
        assertTrue(fingerprint.matches("[0-9a-f]{64}"), fingerprint);
        assertEquals(fingerprint, PostContentFingerprint.of("标题", "正文", null, null, null, null, List.of()));
    }
}
