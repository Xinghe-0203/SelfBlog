package com.selfblog.controller.site;

import com.selfblog.config.cache.FeedDocumentCache;
import com.selfblog.entity.BlogPost;
import com.selfblog.service.post.PostQueryService;
import com.selfblog.service.site.SiteSettingsService;
import com.selfblog.service.site.seo.SafeMarkdown;
import com.selfblog.service.site.seo.SiteOrigin;
import com.selfblog.service.site.seo.SitemapService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.ResponseBody;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * 站点订阅源与发现文档。
 *
 * <p>刻意使用 {@link Controller} 而非 {@code @RestController}，避免被自动加上 /api 前缀：
 * 订阅器与爬虫只会访问根路径下的 /feed.xml、/atom.xml、/sitemap*.xml、/robots.txt。
 *
 * <p>对外地址统一走 {@link SiteOrigin}：显式配置 SITE_BASE_URL 后不再受伪造 Host /
 * 转发头影响。sitemap 委托给分片服务，订阅源保留各自最近 100 篇的上限。
 *
 * <p>全文订阅源一次查询已发布的正文和元数据，不逐篇加载作者或标签。
 * 正文与阅读页共用 {@link SafeMarkdown#render}，结果按「站点源 + 格式」
 * 缓存在 {@link FeedDocumentCache}，文章或站点设置变化后失效。
 */
@Controller
public class SeoController {

    /** 订阅源最多收录的文章数（站点地图不受此限制）。 */
    private static final int FEED_ITEMS = 100;

    private static final DateTimeFormatter RSS_DATE =
            DateTimeFormatter.ofPattern("EEE, dd MMM yyyy HH:mm:ss Z", java.util.Locale.ENGLISH);
    private static final DateTimeFormatter ISO_DATE = DateTimeFormatter.ISO_OFFSET_DATE_TIME;

    private final PostQueryService postQueryService;
    private final SiteSettingsService siteSettingsService;
    private final SitemapService sitemaps;
    private final SiteOrigin origin;
    private final SafeMarkdown markdown;
    private final FeedDocumentCache feeds;

    public SeoController(PostQueryService postQueryService,
                         SiteSettingsService siteSettingsService,
                         SitemapService sitemaps,
                         SiteOrigin origin,
                         SafeMarkdown markdown,
                         FeedDocumentCache feeds) {
        this.postQueryService = postQueryService;
        this.siteSettingsService = siteSettingsService;
        this.sitemaps = sitemaps;
        this.origin = origin;
        this.markdown = markdown;
        this.feeds = feeds;
    }

    // ------------------------------------------------------------------
    // RSS 2.0
    // ------------------------------------------------------------------

    @GetMapping(value = "/feed.xml", produces = "application/rss+xml;charset=UTF-8")
    @ResponseBody
    public String rss(HttpServletRequest request) {
        return feeds.render(origin.resolve(request), "rss", this::renderRss);
    }

    private String renderRss(String base) {
        Map<String, String> settings = siteSettingsService.getPublicSettings();
        String title = setting(settings, "siteTitle", "个人博客");
        String description = setting(settings, "siteDescription", "");
        List<BlogPost> posts = postQueryService.getRecentPublishedForFeed(FEED_ITEMS);

        StringBuilder sb = new StringBuilder(4096);
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<rss version=\"2.0\" xmlns:atom=\"http://www.w3.org/2005/Atom\"")
          .append(" xmlns:content=\"http://purl.org/rss/1.0/modules/content/\">\n");
        sb.append("  <channel>\n");
        sb.append("    <title>").append(escape(title)).append("</title>\n");
        sb.append("    <link>").append(escape(base)).append("</link>\n");
        sb.append("    <description>").append(escape(description)).append("</description>\n");
        sb.append("    <language>zh-CN</language>\n");
        sb.append("    <atom:link href=\"").append(escape(base)).append("/feed.xml\" rel=\"self\" type=\"application/rss+xml\"/>\n");
        LocalDateTime updated = latestChange(posts);
        if (updated != null) {
            sb.append("    <lastBuildDate>")
              .append(RSS_DATE.format(updated.atZone(ZoneId.systemDefault())))
              .append("</lastBuildDate>\n");
        }
        for (BlogPost post : posts) {
            String bodyHtml = markdown.render(post.getContent());
            String url = base + "/post/" + post.getId();
            sb.append("    <item>\n");
            sb.append("      <title>").append(escape(post.getTitle())).append("</title>\n");
            sb.append("      <link>").append(escape(url)).append("</link>\n");
            sb.append("      <guid isPermaLink=\"true\">").append(escape(url)).append("</guid>\n");
            if (post.getSummary() != null && !post.getSummary().isBlank()) {
                sb.append("      <description>").append(escape(post.getSummary())).append("</description>\n");
            }
            sb.append("      <content:encoded>").append(cdata(bodyHtml)).append("</content:encoded>\n");
            if (post.getCategory() != null && !post.getCategory().isBlank()) {
                sb.append("      <category>").append(escape(post.getCategory())).append("</category>\n");
            }
            if (post.getCreateTime() != null) {
                sb.append("      <pubDate>")
                  .append(RSS_DATE.format(post.getCreateTime().atZone(ZoneId.systemDefault())))
                  .append("</pubDate>\n");
            }
            sb.append("    </item>\n");
        }
        sb.append("  </channel>\n</rss>\n");
        return sb.toString();
    }

    // ------------------------------------------------------------------
    // Atom 1.0
    // ------------------------------------------------------------------

    @GetMapping(value = "/atom.xml", produces = "application/atom+xml;charset=UTF-8")
    @ResponseBody
    public String atom(HttpServletRequest request) {
        return feeds.render(origin.resolve(request), "atom", this::renderAtom);
    }

    private String renderAtom(String base) {
        Map<String, String> settings = siteSettingsService.getPublicSettings();
        String title = setting(settings, "siteTitle", "个人博客");
        String author = setting(settings, "authorName", "");
        List<BlogPost> posts = postQueryService.getRecentPublishedForFeed(FEED_ITEMS);

        LocalDateTime updated = latestChange(posts);
        if (updated == null) updated = LocalDateTime.now();

        StringBuilder sb = new StringBuilder(4096);
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<feed xmlns=\"http://www.w3.org/2005/Atom\">\n");
        sb.append("  <title>").append(escape(title)).append("</title>\n");
        sb.append("  <link href=\"").append(escape(base)).append("/\"/>\n");
        sb.append("  <link href=\"").append(escape(base)).append("/atom.xml\" rel=\"self\"/>\n");
        sb.append("  <id>").append(escape(base)).append("/</id>\n");
        sb.append("  <updated>").append(ISO_DATE.format(updated.atZone(ZoneId.systemDefault()).truncatedTo(ChronoUnit.SECONDS))).append("</updated>\n");
        if (!author.isBlank()) {
            sb.append("  <author><name>").append(escape(author)).append("</name></author>\n");
        }
        for (BlogPost post : posts) {
            String bodyHtml = markdown.render(post.getContent());
            String url = base + "/post/" + post.getId();
            sb.append("  <entry>\n");
            sb.append("    <title>").append(escape(post.getTitle())).append("</title>\n");
            sb.append("    <link href=\"").append(escape(url)).append("\"/>\n");
            sb.append("    <id>").append(escape(url)).append("</id>\n");
            if (post.getCreateTime() != null) {
                sb.append("    <published>")
                  .append(ISO_DATE.format(post.getCreateTime().atZone(ZoneId.systemDefault()).truncatedTo(ChronoUnit.SECONDS)))
                  .append("</published>\n");
            }
            LocalDateTime upd = post.getUpdateTime() != null ? post.getUpdateTime() : post.getCreateTime();
            if (upd != null) {
                sb.append("    <updated>")
                  .append(ISO_DATE.format(upd.atZone(ZoneId.systemDefault()).truncatedTo(ChronoUnit.SECONDS)))
                  .append("</updated>\n");
            }
            if (post.getSummary() != null && !post.getSummary().isBlank()) {
                sb.append("    <summary>").append(escape(post.getSummary())).append("</summary>\n");
            }
            sb.append("    <content type=\"html\">").append(escape(bodyHtml)).append("</content>\n");
            sb.append("  </entry>\n");
        }
        sb.append("</feed>\n");
        return sb.toString();
    }

    // ------------------------------------------------------------------
    // JSON Feed 1.1（https://jsonfeed.org/version/1.1）
    // ------------------------------------------------------------------

    /**
     * JSON Feed：给支持它的阅读器（以及需要结构化数据的脚本）一份不需要解析 XML 的订阅源。
     *
     * <p>条目与 RSS/Atom 完全同源（同一份已发布元数据 + 同一个渲染入口），只是编码成 JSON；
     * {@code content_html} 与 RSS 的 {@code content:encoded} 是同一段 HTML。</p>
     */
    @GetMapping(value = "/feed.json", produces = "application/feed+json;charset=UTF-8")
    @ResponseBody
    public String jsonFeed(HttpServletRequest request) {
        return feeds.render(origin.resolve(request), "json", this::renderJson);
    }

    private String renderJson(String base) {
        Map<String, String> settings = siteSettingsService.getPublicSettings();
        String title = setting(settings, "siteTitle", "个人博客");
        String description = setting(settings, "siteDescription", "");
        String author = setting(settings, "authorName", "");
        List<BlogPost> posts = postQueryService.getRecentPublishedForFeed(FEED_ITEMS);

        cn.hutool.json.JSONObject feed = cn.hutool.json.JSONUtil.createObj()
                .set("version", "https://jsonfeed.org/version/1.1")
                .set("title", title)
                .set("home_page_url", base + "/")
                .set("feed_url", base + "/feed.json")
                .set("description", description)
                .set("language", "zh-CN");
        if (!author.isBlank()) {
            feed.set("authors", List.of(Map.of("name", author)));
        }

        cn.hutool.json.JSONArray items = cn.hutool.json.JSONUtil.createArray();
        for (BlogPost post : posts) {
            String bodyHtml = markdown.render(post.getContent());
            String url = base + "/post/" + post.getId();
            cn.hutool.json.JSONObject item = cn.hutool.json.JSONUtil.createObj()
                    .set("id", url)
                    .set("url", url)
                    .set("title", post.getTitle());
            if (post.getSummary() != null && !post.getSummary().isBlank()) {
                item.set("summary", post.getSummary());
            }
            item.set("content_html", bodyHtml);
            if (post.getCreateTime() != null) {
                item.set("date_published", ISO_DATE.format(
                        post.getCreateTime().atZone(ZoneId.systemDefault()).truncatedTo(ChronoUnit.SECONDS)));
            }
            LocalDateTime updated = post.getUpdateTime() != null ? post.getUpdateTime() : post.getCreateTime();
            if (updated != null) {
                item.set("date_modified", ISO_DATE.format(
                        updated.atZone(ZoneId.systemDefault()).truncatedTo(ChronoUnit.SECONDS)));
            }
            if (post.getCategory() != null && !post.getCategory().isBlank()) {
                item.set("tags", List.of(post.getCategory()));
            }
            items.add(item);
        }
        feed.set("items", items);
        return cn.hutool.json.JSONUtil.toJsonPrettyStr(feed);
    }

    // ------------------------------------------------------------------
    // sitemap：index + 分片
    // ------------------------------------------------------------------

    @GetMapping(value = "/sitemap.xml", produces = MediaType.APPLICATION_XML_VALUE + ";charset=UTF-8")
    @ResponseBody
    public String sitemapIndex(HttpServletRequest request) {
        return sitemaps.index(origin.resolve(request));
    }

    @GetMapping(value = "/sitemap-site.xml", produces = MediaType.APPLICATION_XML_VALUE + ";charset=UTF-8")
    @ResponseBody
    public String sitemapSite(HttpServletRequest request) {
        return sitemaps.shard("site", 1, origin.resolve(request));
    }

    @GetMapping(value = "/sitemap-{kind:[a-z]{2,10}}-{part:\\d{1,5}}.xml",
            produces = MediaType.APPLICATION_XML_VALUE + ";charset=UTF-8")
    @ResponseBody
    public String sitemapShard(@PathVariable String kind, @PathVariable String part, HttpServletRequest request) {
        int number;
        try {
            number = Integer.parseInt(part);
        } catch (NumberFormatException e) {
            throw new com.selfblog.common.exception.BusinessException(404, "站点地图分片不存在");
        }
        return sitemaps.shard(kind, number, origin.resolve(request));
    }

    // ------------------------------------------------------------------
    // robots.txt
    // ------------------------------------------------------------------

    /**
     * 动态生成而不是放静态文件：Sitemap 指令必须是绝对地址，且后台入口由站点设置决定；
     * 写死 /admin 会在作者修改入口后留下错误的抓取规则。
     */
    @GetMapping(value = "/robots.txt", produces = "text/plain;charset=UTF-8")
    @ResponseBody
    public String robots(HttpServletRequest request) {
        String base = origin.resolve(request);
        String adminPath = setting(siteSettingsService.getPublicSettings(), "adminPath", "admin");
        return """
                User-agent: *
                Allow: /
                # 后台入口由站点设置决定，不允许收录；这不是鉴权替代
                Disallow: /%s
                Disallow: /api/
                Disallow: /search

                Sitemap: %s/sitemap.xml
                """.formatted(adminPath, base);
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    /** 编辑较早发布的文章也会改变订阅源，但不改变订阅条目的发布时间排序。 */
    private static LocalDateTime latestChange(List<BlogPost> posts) {
        return posts.stream().flatMap(post -> Stream.of(post.getCreateTime(), post.getUpdateTime()))
                .filter(Objects::nonNull).max(Comparator.naturalOrder()).orElse(null);
    }

    private static String setting(Map<String, String> settings, String key, String fallback) {
        String value = settings.get(key);
        return value == null || value.isBlank() ? fallback : value;
    }

    /**
     * CDATA 载荷安全化：载荷里出现字面 {@code ]]>} 时必须拆成 {@code ]]]]><![CDATA[>}，
     * 否则它会提前终止 CDATA 让整个 XML 解析失败。SafeMarkdown 目前总会转义 {@code >}，
     * 这里是对渲染器未来行为的防御，拆分对 DOM 读取方完全透明（解析后仍是原文）。
     */
    static String cdata(String payload) {
        return "<![CDATA[" + payload.replace("]]>", "]]]]><![CDATA[>") + "]]>";
    }

    /** XML 文本与属性值转义。 */
    private static String escape(String raw) {
        if (raw == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(raw.length() + 16);
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            switch (c) {
                case '&' -> out.append("&amp;");
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '"' -> out.append("&quot;");
                case '\'' -> out.append("&apos;");
                default -> {
                    // 丢弃 XML 1.0 不允许的控制字符，避免订阅器解析失败
                    if (c >= 0x20 || c == '\t' || c == '\n' || c == '\r') {
                        out.append(c);
                    }
                }
            }
        }
        return out.toString();
    }
}
