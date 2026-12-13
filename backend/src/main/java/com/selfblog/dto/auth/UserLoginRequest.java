package com.selfblog.dto.auth;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.ToString;

@Data
@Schema(description = "用户登录请求")
public class UserLoginRequest {

    @Schema(description = "用户名（与email二选一）")
    private String username;

    @Schema(description = "邮箱（与username二选一）")
    private String email;

    @NotBlank(message = "密码不能为空")
    @Size(min = 8, max = 50, message = "密码长度必须在8-50个字符之间")
    @Schema(description = "密码", requiredMode = RequiredMode.REQUIRED)
    @ToString.Exclude
    private String password;

    @Size(max = 32, message = "设置码过长")
    @Schema(description = "仅在首次设置密码时提交服务器生成的一次性设置码")
    @ToString.Exclude
    private String setupCode;

    @AssertTrue(message = "用户名或邮箱不能为空")
    @Schema(hidden = true)
    public boolean isAccountProvided() {
        return (username != null && !username.trim().isEmpty()) 
            || (email != null && !email.trim().isEmpty());
    }
}
