package com.selfblog.dto.site;

import jakarta.validation.constraints.NotEmpty;
import lombok.Data;

import java.util.List;

/**
 * 相册照片排序请求：整份顺序（恰好包含该相册全部照片的 ID）。
 */
@Data
public class PhotoOrderForm {

    @NotEmpty(message = "照片顺序不能为空")
    private List<Long> photoIds;
}
