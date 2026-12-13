package com.selfblog.dto.site;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class GuestCommentRequest {
    @NotNull
    private Long postId;
    @NotBlank
    @Size(min = 8, max = 80)
    private String visitorId;
    @NotBlank
    @Size(max = 80)
    private String nickname;
    @NotBlank
    @Size(max = 2000)
    private String content;

    /**
     * 蜜罐字段：表单里有一个真实用户看不见、也不该填的「网址」输入框。
     * 自动化脚本会按字段名无差别填充，填了即视为机器人（静默拒绝）。
     */
    private String website;

    /**
     * 前端打开留言框那一刻的时间戳（epoch 毫秒）。提交间隔小于阈值视为脚本提交。
     * 必填：本站前后端一起发布，缺失说明页面是旧版本，提示用户刷新即可。
     */
    private Long startedAt;
}
