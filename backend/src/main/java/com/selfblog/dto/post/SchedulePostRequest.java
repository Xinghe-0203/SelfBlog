package com.selfblog.dto.post;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 定时发布请求。
 */
@Data
@Schema(description = "定时发布请求")
public class SchedulePostRequest {

    @Schema(description = "定时发布时间。推荐带时区的 ISO-8601（如 2026-12-13T09:00:00+08:00）；"
            + "也接受不带时区的 2026-12-13T09:00 或 2026-12-13 09:00（按服务器时区）",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "2026-12-13T09:00:00+08:00")
    @NotBlank(message = "定时发布时间不能为空")
    @Size(max = 40, message = "定时发布时间格式不正确")
    private String scheduledAt;
}
