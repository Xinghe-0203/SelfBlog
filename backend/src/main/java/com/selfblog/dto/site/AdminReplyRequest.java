package com.selfblog.dto.site;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 站长回复访客留言的请求。
 */
@Data
public class AdminReplyRequest {

    @NotBlank(message = "回复内容不能为空")
    @Size(max = 2000, message = "回复内容不能超过2000个字符")
    private String content;
}
