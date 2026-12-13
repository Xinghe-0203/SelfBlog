package com.selfblog.dto.site;

import lombok.Data;

/**
 * 「Top 来源」一行：来源域名与近 30 天的访问次数。
 */
@Data
public class VisitorHostCount {
    private String host;
    private Long views;
}
