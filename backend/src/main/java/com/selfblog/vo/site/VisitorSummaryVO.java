package com.selfblog.vo.site;

import lombok.Data;

import java.util.List;

@Data
public class VisitorSummaryVO {
    private long totalVisitors;
    private long todayVisitors;
    private long totalPageViews;
    private long todayPageViews;
    private long articleViews;
    private List<Daily> daily;
    private List<TopPage> topPages;
    /** 近 30 天的来源域名 Top 8（只统计外部来源；直接访问/站内跳转不计） */
    private List<TopSource> topSources;

    @Data
    public static class Daily {
        private String date;
        private long visitors;
        private long pageViews;
    }

    @Data
    public static class TopPage {
        private String path;
        private long views;
    }

    @Data
    public static class TopSource {
        private String host;
        private long views;
    }
}
