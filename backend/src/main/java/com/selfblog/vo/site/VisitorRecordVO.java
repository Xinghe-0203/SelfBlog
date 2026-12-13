package com.selfblog.vo.site;

import lombok.Data;

import java.time.LocalDateTime;

@Data
public class VisitorRecordVO {
    private Long id;
    private String visitor;
    private String network;
    private String userAgent;
    private String path;
    private String referrer;
    /** 来源域名；直接访问/站内跳转为空 */
    private String referrerHost;
    private LocalDateTime time;
}
