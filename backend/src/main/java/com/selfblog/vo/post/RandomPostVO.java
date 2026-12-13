package com.selfblog.vo.post;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 「随机一文」的返回体：只给跳转需要的两个字段。
 */
@Data
@Schema(description = "随机文章")
public class RandomPostVO {

    @Schema(description = "文章ID", example = "123")
    private Long id;

    @Schema(description = "文章标题")
    private String title;
}
