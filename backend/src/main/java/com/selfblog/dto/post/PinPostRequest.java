package com.selfblog.dto.post;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 置顶 / 取消置顶请求。
 */
@Data
@Schema(description = "置顶请求")
public class PinPostRequest {

    @Schema(description = "true=置顶，false=取消置顶", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull(message = "pinned 不能为空")
    private Boolean pinned;
}
