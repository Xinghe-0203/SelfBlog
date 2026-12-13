package com.selfblog.service.site.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.selfblog.common.exception.BusinessException;
import com.selfblog.config.cache.CaffeineCacheConfig;
import com.selfblog.entity.SiteSetting;
import com.selfblog.mapper.SiteSettingMapper;
import com.selfblog.service.site.SiteSettingsService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Service
public class SiteSettingsServiceImpl implements SiteSettingsService {
    private static final Set<String> ALLOWED_KEYS = Set.of(
            "siteTitle", "siteDescription", "authorName", "authorBio", "authorAvatar",
            "adminPath", "commentsEnabled", "visitorTrackingEnabled", "musicEnabled",
            "musicUrl", "musicTitle", "themeSkin", "themePrimaryColor", "footerText",
            "faviconUrl", "siteLogoUrl", "siteBaseUrl",
            "backgroundType", "backgroundColor", "backgroundGradientFrom", "backgroundGradientTo",
            "backgroundImageUrl", "backgroundOverlay", "backgroundFixed",
            "surfaceOpacity", "surfaceBlur",
            // 玻璃感总开关：on = 卡片半透明 + 背景模糊，off = 回到纯色不透明卡片。
            "glassMode", "glassStyle", "glassHighlight", "glassSaturation", "glassCornerRadius",
            "llmEnabled", "llmBaseUrl", "llmApiKey", "llmModel", "llmTimeoutSeconds", "llmAutoOnPublish",
            "llmProvider", "llmThinking", "llmReasoningEffort", "llmMaxTokens", "llmCommentModeration",
            // 外观深度自定义（v2.0.29）：排版 / 布局 / 呈现 / 动效四个维度。
            // 默认值全部等于「改造前的观感」，因此老站点升级后零视觉回归。
            "fontFamily", "baseFontSize", "bodyLineHeight", "readerWidth", "paragraphSpacing",
            "radiusScale", "shadowDepth", "layoutDensity",
            "homeHeroStyle", "postCoverStyle", "motionIntensity",
            // 外观深度自定义（v2.0.30）：阅读与内容呈现。默认档同样等于改造前观感
            // （阅读进度条常开、引用块/文章行/正文图片/表格保持原样式）。
            "readingProgress", "blockquoteStyle", "postRowStyle", "contentImageStyle", "tableStyle",
            // 外观深度自定义（v2.0.30 第二批）：首页侧栏排序 + 阅读目录显隐。
            // 都是模板/逻辑驱动（非 CSS 钩子），默认档等于现有渲染。
            "homeSidebarOrder", "tocStyle",
            // 外观深度自定义（v2.0.30 第三批）：正文链接样式 + 阅读页摘要卡。
            // linkStyle 是 CSS 钩子；summaryCallout 是模板开关（默认关，不改变既有渲染）。
            "linkStyle", "summaryCallout",
            // v2.0.30 第四批（借鉴 Hexo/Halo）：文章尾部版权声明行，空 = 不渲染。
            "postLicense"
    );

    /**
     * 密钥型设置的读取哨兵：管理端拿到它表示「已保存但不回显」。
     *
     * <p>写入时收到这个字面值等于「保留原值」，因此前端可以安全地把整张设置表单
     * 原样回传而不会把作者的密钥冲掉。用 8 个 U+2022 而不是星号：星号可能是
     * 真实密钥的一部分，圆点是「不可见占位」的通用约定。</p>
     */
    public static final String SECRET_MASK = "\u2022\u2022\u2022\u2022\u2022\u2022\u2022\u2022";

    /** 需要掩码的键。只有这一组在管理端读取时被替换。 */
    private static final Set<String> SECRET_SETTING_KEYS = Set.of("llmApiKey");

    /**
     * LLM 相关设置键。整组都不进公开设置 —— 不只是密钥，连模型名与接口地址
     * 也不该让匿名访客读到（那等于泄露后端的出网目标）。
     */
    private static final Set<String> LLM_SETTING_KEYS = Set.of(
            "llmEnabled", "llmBaseUrl", "llmApiKey", "llmModel", "llmTimeoutSeconds", "llmAutoOnPublish",
            "llmProvider", "llmThinking", "llmReasoningEffort", "llmMaxTokens", "llmCommentModeration"
    );
    /** 背景图可选的取色模式。 */
    private static final Set<String> BACKGROUND_TYPES = Set.of("solid", "gradient", "image");
    /** 玻璃感总开关取值。 */
    private static final Set<String> GLASS_MODES = Set.of("on", "off");
    /** 可选皮肤；前端 skins.css 提供对应的 CSS。 */
    private static final Set<String> THEME_SKINS = Set.of("ocean", "forest", "lavender", "sunset", "midnight", "ink", "dusk", "sand");
    private static final Set<String> RESERVED_PATHS = Set.of(
            "api", "assets", "uploads", "post", "archives", "about", "search", "gallery",
            "tag", "pages", "login", "password-reset", "favicon.ico", "robots.txt"
    );

    private final SiteSettingMapper settingMapper;

    /**
     * 自身代理：内部调用必须走它，否则会绕过 Spring 的缓存代理（自调用不经过代理）。
     * `@Lazy` 用于打破自引用循环：Bean 在构造期尚未完成注册，直接注入自身会失败。
     */
    private final SiteSettingsService self;

    @Value("${ADMIN_PATH:admin}")
    private String configuredAdminPath;

    public SiteSettingsServiceImpl(SiteSettingMapper settingMapper, @Lazy SiteSettingsService self) {
        this.settingMapper = settingMapper;
        this.self = self;
    }

    @Override
    @Cacheable(value = CaffeineCacheConfig.SITE_SETTINGS_CACHE, key = "'all'")
    @Transactional(readOnly = true)
    public Map<String, String> getSettings() {
        return loadSettings();
    }

    /**
     * 真实查库读取（不带缓存）。{@code getSettings()} 经缓存代理调用它，
     * 写入路径也直接用它取返回值——写入方法体内的 {@code self.getSettings()} 会命中
     * 上一次写入留下的旧快照（{@code @CacheEvict} 默认在方法返回**之后**才执行），
     * 导致「清空某项设置」的返回值仍是旧值。
     */
    private Map<String, String> loadSettings() {
        Map<String, String> settings = defaults();
        for (SiteSetting row : settingMapper.selectList(null)) {
            if (ALLOWED_KEYS.contains(row.getSettingKey()) && row.getSettingValue() != null) {
                settings.put(row.getSettingKey(), row.getSettingValue());
            }
        }
        return settings;
    }

    @Override
    @Transactional(readOnly = true)
    public Map<String, String> getPublicSettings() {
        // 必须经 self 调用：直接写 getSettings() 是自调用，不经过缓存代理，
        // 会让这个公开热路径每次都真的查库。
        //
        // 过滤必须在**副本**上做：getSettings() 返回的是缓存里的同一个 Map 实例，
        // 就地 remove 会把缓存也改脏（密钥就真的从后台消失了）。
        Map<String, String> settings = new LinkedHashMap<>(self.getSettings());
        settings.keySet().removeAll(LLM_SETTING_KEYS);
        return settings;
    }

    @Override
    @Transactional(readOnly = true)
    public Map<String, String> getAdminSettings() {
        return getAdminSettings(self.getSettings());
    }

    /** 在副本上把密钥替换成掩码；入参可以是缓存里的 Map 实例，绝不修改它。 */
    private Map<String, String> getAdminSettings(Map<String, String> source) {
        Map<String, String> settings = new LinkedHashMap<>(source);
        for (String key : SECRET_SETTING_KEYS) {
            // 未配置 → 空串；已配置 → 掩码。绝不返回真实密钥。
            String stored = settings.get(key);
            settings.put(key, stored == null || stored.isBlank() ? "" : SECRET_MASK);
        }
        return settings;
    }

    @Override
    @CacheEvict(value = {CaffeineCacheConfig.SITE_SETTINGS_CACHE, CaffeineCacheConfig.FEED_CACHE}, allEntries = true)
    @Transactional(rollbackFor = Exception.class)
    public Map<String, String> updateSettings(Map<String, ?> changes) {
        if (changes == null || changes.isEmpty()) {
            throw new BusinessException(400, "请至少修改一项设置");
        }
        for (Map.Entry<String, ?> entry : changes.entrySet()) {
            String key = entry.getKey();
            if (!ALLOWED_KEYS.contains(key) || entry.getValue() == null) {
                throw new BusinessException(400, "包含不支持的设置项");
            }
            String value = String.valueOf(entry.getValue()).trim();
            if (SECRET_SETTING_KEYS.contains(key) && SECRET_MASK.equals(value)) {
                // 前端把掩码原样回传 = 用户没有改这一项，保留库里已存的密钥。
                // 少了这一条，后台任何一次「保存设置」都会静默清空作者的密钥。
                continue;
            }
            validateValue(key, value);
            SiteSetting row = settingMapper.selectById(key);
            if (row == null) {
                row = new SiteSetting();
                row.setSettingKey(key);
                row.setSettingValue(value);
                settingMapper.insert(row);
            } else {
                row.setSettingValue(value);
                settingMapper.updateById(row);
            }
        }
        // 直接读库返回最新值：此处不能走 self.getSettings()，那是缓存代理，
        // 而 @CacheEvict 要等方法返回后才执行，写后立刻读会拿到旧快照。
        return getAdminSettings(loadSettings());
    }

    @Override
    public boolean isCommentsEnabled() {
        return Boolean.parseBoolean(self.getSettings().get("commentsEnabled"));
    }

    @Override
    public boolean isVisitorTrackingEnabled() {
        // 每个访客埋点都会走到这里，必须命中缓存而不是每次查库。
        return Boolean.parseBoolean(self.getSettings().get("visitorTrackingEnabled"));
    }

    private Map<String, String> defaults() {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("siteTitle", "个人博客");
        values.put("siteDescription", "记录技术、生活与一路上的新发现。");
        values.put("authorName", "站长");
        values.put("authorBio", "欢迎来到我的个人博客。");
        values.put("authorAvatar", "");
        values.put("faviconUrl", "");
        values.put("siteLogoUrl", "");
        values.put("siteBaseUrl", "");
        values.put("adminPath", normalizeAdminPath(configuredAdminPath));
        values.put("commentsEnabled", "true");
        values.put("visitorTrackingEnabled", "true");
        values.put("musicEnabled", "false");
        values.put("musicUrl", "");
        values.put("musicTitle", "背景音乐");
        values.put("themeSkin", "ocean");
        values.put("themePrimaryColor", "#165DFF");
        values.put("footerText", "用文字记录生活，用好奇探索世界。");
        // 外观定制：默认是「淡渐变背景 + 半透明玻璃卡片」，玻璃感总开关默认打开。
        values.put("backgroundType", "gradient");
        values.put("backgroundColor", "#f5f6f8");
        values.put("backgroundGradientFrom", "#f4f7fc");
        values.put("backgroundGradientTo", "#e9eef7");
        values.put("backgroundImageUrl", "");
        values.put("backgroundOverlay", "0");
        values.put("backgroundFixed", "true");
        values.put("surfaceOpacity", "88");
        values.put("surfaceBlur", "12");
        values.put("glassMode", "on");
        // 液态玻璃单独启用；旧站即使已经开启玻璃感，升级后也继续使用原来的样式。
        values.put("glassStyle", "classic");
        values.put("glassHighlight", "38");
        values.put("glassSaturation", "135");
        values.put("glassCornerRadius", "0");
        // 外观深度自定义：默认值刻意等于改造前的硬编码取值（16px / 1.75 / 760px / 1em 段距、
        // 默认圆角与阴影、标准密度、完整 hero 与文章封面、默认动效），保证升级零回归。
        values.put("fontFamily", "system");
        values.put("baseFontSize", "16");
        values.put("bodyLineHeight", "1.75");
        values.put("readerWidth", "760");
        values.put("paragraphSpacing", "1");
        values.put("radiusScale", "default");
        values.put("shadowDepth", "default");
        values.put("layoutDensity", "default");
        values.put("homeHeroStyle", "default");
        values.put("postCoverStyle", "default");
        values.put("motionIntensity", "default");
        // v2.0.30 阅读与内容呈现：默认档 = 改造前行为（进度条显示、引用块/文章行/
        // 正文图片/表格保持原样式），保证升级零回归。
        values.put("readingProgress", "on");
        values.put("blockquoteStyle", "default");
        values.put("postRowStyle", "default");
        values.put("contentImageStyle", "default");
        values.put("tableStyle", "default");
        // v2.0.30 第二批：默认 = 现有模板顺序与目录常显，保证升级零回归。
        values.put("homeSidebarOrder", "author-tags-archive");
        values.put("tocStyle", "default");
        // v2.0.30 第三批：链接样式默认 = 现有 CSS；摘要卡默认关（新元素，作者显式开启）。
        values.put("linkStyle", "default");
        values.put("summaryCallout", "off");
        // v2.0.30 第四批：默认无版权行 = 改造前行为。
        values.put("postLicense", "");
        // LLM（SEO 自动生成）：默认全关，作者在后台显式打开并填入密钥后才生效。
        values.put("llmEnabled", "false");
        values.put("llmBaseUrl", "");
        values.put("llmApiKey", "");
        values.put("llmModel", "");
        values.put("llmTimeoutSeconds", "30");
        values.put("llmAutoOnPublish", "false");
        // 服务商维度（A）：DeepSeek 是推荐路径，思考模式默认关闭 —— SEO/摘要/标签这类
        // 结构化任务开思考只会白烧输出 token 与延迟。
        values.put("llmProvider", "deepseek");
        values.put("llmThinking", "disabled");
        values.put("llmReasoningEffort", "low");
        values.put("llmMaxTokens", "0");
        // 访客评论自动审核（C）：默认关闭，作者显式打开后新留言才会过模型。
        values.put("llmCommentModeration", "false");
        return values;
    }

    private String normalizeAdminPath(String value) {
        String path = value == null ? "admin" : value.trim().replaceAll("^/+|/+$", "");
        return path.matches("[A-Za-z0-9][A-Za-z0-9_-]{1,39}") ? path : "admin";
    }

    /**
     * 数值型设置的统一校验：必须是纯十进制整数（不接受小数、正号、前后缀），且落在闭区间内。
     * 范围与文案由调用方给出，便于每个键报自己的错。
     */
    private void requireIntegerInRange(String value, int min, int max, String message) {
        if (!value.matches("-?\\d{1,9}")) throw new BusinessException(400, message);
        int number;
        try {
            number = Integer.parseInt(value);
        } catch (NumberFormatException e) {
            throw new BusinessException(400, message);
        }
        if (number < min || number > max) throw new BusinessException(400, message);
    }

    /**
     * 小数型设置的统一校验（行高、段落间距这类无单位的倍数）。
     *
     * <p>只接受 {@code 1} / {@code 1.75} 这类普通十进制写法：拒绝科学计数法（{@code 1e1}）、
     * 前导正号、{@code .5} 这种省略整数位的写法 —— 这些值前端会直接拼进 CSS，
     * 校验与消费两侧必须对同一份文法达成一致。比较用 {@code double} 是安全的：
     * 这里只做区间判断，不需要精确算术。</p>
     */
    private void requireDecimalInRange(String value, double min, double max, String message) {
        if (!value.matches("-?\\d{1,3}(\\.\\d{1,3})?")) throw new BusinessException(400, message);
        double number;
        try {
            number = Double.parseDouble(value);
        } catch (NumberFormatException e) {
            throw new BusinessException(400, message);
        }
        if (number < min || number > max) throw new BusinessException(400, message);
    }

    private void validateValue(String key, String value) {
        if (value.length() > 1000) {
            throw new BusinessException(400, "设置内容不能超过1000个字符");
        }
        switch (key) {
            case "siteTitle", "authorName", "musicTitle" -> {
                if (value.isBlank() || value.length() > 80) throw new BusinessException(400, "名称不能为空且不能超过80个字符");
            }
            case "adminPath" -> {
                String path = normalizeAdminPath(value);
                if (!path.equals(value) || RESERVED_PATHS.contains(path.toLowerCase(Locale.ROOT))) {
                    throw new BusinessException(400, "后台路径需为2-40位字母、数字、短横线或下划线，且不能与公开页面冲突");
                }
            }
            case "commentsEnabled", "visitorTrackingEnabled", "musicEnabled" -> {
                if (!"true".equalsIgnoreCase(value) && !"false".equalsIgnoreCase(value)) throw new BusinessException(400, "开关值必须为 true 或 false");
            }
            case "themeSkin" -> {
                if (!THEME_SKINS.contains(value)) throw new BusinessException(400, "请选择有效的页面皮肤");
            }
            case "themePrimaryColor" -> {
                if (!value.matches("#[0-9a-fA-F]{6}")) throw new BusinessException(400, "主题色需使用 #RRGGBB 格式");
            }
            case "musicUrl", "authorAvatar", "faviconUrl", "siteLogoUrl" -> {
                if (!value.isBlank() && !(value.startsWith("https://") || value.startsWith("http://") || value.startsWith("/uploads/"))) {
                    throw new BusinessException(400, "请填写 http(s) 地址或站内 /uploads/ 文件路径");
                }
            }
            case "siteBaseUrl" -> {
                // 留空 = 未设置，回落到 SITE_BASE_URL/请求地址；填写时必须是站点 origin。
                if (value.isBlank()) return;
                try {
                    com.selfblog.service.site.seo.SiteOrigin.normalize(value);
                } catch (IllegalArgumentException e) {
                    throw new BusinessException(400, "网站域名需为 http(s) 站点地址（如 https://blog.example.com），不要包含路径、参数或账号密码");
                }
            }
            case "backgroundType" -> {
                if (!BACKGROUND_TYPES.contains(value)) throw new BusinessException(400, "背景类型必须为 solid、gradient 或 image");
            }
            case "backgroundColor", "backgroundGradientFrom", "backgroundGradientTo" -> {
                if (!value.matches("#[0-9a-fA-F]{6}")) throw new BusinessException(400, "背景色需使用 #RRGGBB 格式");
            }
            case "backgroundImageUrl" -> {
                // 留空 = 未设置背景图（配合 backgroundType=solid/gradient 使用）。
                if (value.isEmpty()) return;
                // 这个值会被前端原样拼进 CSS url("…")，引号/括号/反斜杠能闭合或转义该字符串，
                // 空白则可用于截断声明 —— 都属于 CSS 注入面，一律拒绝。
                if (!(value.startsWith("https://") || value.startsWith("http://") || value.startsWith("/uploads/"))) {
                    throw new BusinessException(400, "背景图请填写 http(s) 地址或站内 /uploads/ 文件路径");
                }
                for (int i = 0; i < value.length(); i++) {
                    char c = value.charAt(i);
                    if (Character.isWhitespace(c) || c == '\u00A0' || c == '"' || c == '\'' || c == '(' || c == ')' || c == '\\') {
                        throw new BusinessException(400, "背景图地址不能包含空白、引号、括号或反斜杠");
                    }
                }
            }
            case "backgroundOverlay" -> requireIntegerInRange(value, 0, 90, "背景遮罩需为 0-90 之间的整数");
            case "backgroundFixed" -> {
                if (!"true".equalsIgnoreCase(value) && !"false".equalsIgnoreCase(value)) throw new BusinessException(400, "背景固定开关值必须为 true 或 false");
            }
            case "surfaceOpacity" -> requireIntegerInRange(value, 60, 100, "卡片不透明度需为 60-100 之间的整数");
            case "surfaceBlur" -> requireIntegerInRange(value, 0, 40, "卡片模糊半径需为 0-40 之间的整数");
            case "glassMode" -> {
                if (!GLASS_MODES.contains(value)) throw new BusinessException(400, "请选择有效的玻璃感模式");
            }
            case "glassStyle" -> {
                if (!Set.of("classic", "liquid").contains(value)) throw new BusinessException(400, "请选择有效的玻璃样式");
            }
            case "glassHighlight" -> requireIntegerInRange(value, 0, 100, "高光强度需为 0-100 之间的整数");
            case "glassSaturation" -> requireIntegerInRange(value, 100, 180, "玻璃饱和度需为 100-180 之间的整数");
            case "glassCornerRadius" -> {
                // 0 表示使用原来的圆角预设；自定义圆角与玻璃开关独立。
                if (!"0".equals(value)) requireIntegerInRange(value, 6, 40, "自定义圆角需为 0 或 6-40 之间的整数（px）");
            }
            case "fontFamily" -> {
                if (!Set.of("system", "sans", "serif", "mono").contains(value)) {
                    throw new BusinessException(400, "字体族必须为 system、sans、serif 或 mono");
                }
            }
            case "baseFontSize" -> requireIntegerInRange(value, 14, 19, "正文字号需为 14-19 之间的整数（px）");
            case "bodyLineHeight" -> requireDecimalInRange(value, 1.5, 2.2, "正文行高需为 1.5-2.2 之间的数值");
            case "readerWidth" -> requireIntegerInRange(value, 640, 960, "阅读栏宽需为 640-960 之间的整数（px）");
            case "paragraphSpacing" -> requireDecimalInRange(value, 0, 2, "段落间距需为 0-2 之间的数值（em）");
            case "radiusScale" -> {
                if (!Set.of("none", "sharp", "default", "soft", "round").contains(value)) {
                    throw new BusinessException(400, "圆角风格必须为 none、sharp、default、soft 或 round");
                }
            }
            case "shadowDepth" -> {
                if (!Set.of("flat", "default", "deep").contains(value)) {
                    throw new BusinessException(400, "阴影层次必须为 flat、default 或 deep");
                }
            }
            case "layoutDensity" -> {
                if (!Set.of("compact", "default", "comfortable").contains(value)) {
                    throw new BusinessException(400, "布局密度必须为 compact、default 或 comfortable");
                }
            }
            case "homeHeroStyle" -> {
                if (!Set.of("default", "compact", "minimal", "off").contains(value)) {
                    throw new BusinessException(400, "首页头图样式必须为 default、compact、minimal 或 off");
                }
            }
            case "postCoverStyle" -> {
                if (!Set.of("default", "wide", "hidden").contains(value)) {
                    throw new BusinessException(400, "文章封面样式必须为 default、wide 或 hidden");
                }
            }
            case "motionIntensity" -> {
                if (!Set.of("off", "subtle", "default", "lively").contains(value)) {
                    throw new BusinessException(400, "动效强度必须为 off、subtle、default 或 lively");
                }
            }
            case "readingProgress" -> {
                if (!Set.of("on", "off").contains(value)) {
                    throw new BusinessException(400, "阅读进度条必须为 on 或 off");
                }
            }
            case "blockquoteStyle" -> {
                if (!Set.of("default", "accent", "minimal", "card").contains(value)) {
                    throw new BusinessException(400, "引用块样式必须为 default、accent、minimal 或 card");
                }
            }
            case "postRowStyle" -> {
                if (!Set.of("default", "compact", "card").contains(value)) {
                    throw new BusinessException(400, "文章行样式必须为 default、compact 或 card");
                }
            }
            case "contentImageStyle" -> {
                if (!Set.of("default", "framed", "flat").contains(value)) {
                    throw new BusinessException(400, "正文图片样式必须为 default、framed 或 flat");
                }
            }
            case "tableStyle" -> {
                if (!Set.of("default", "striped", "minimal").contains(value)) {
                    throw new BusinessException(400, "表格样式必须为 default、striped 或 minimal");
                }
            }
            case "homeSidebarOrder" -> {
                // 三个侧栏模块（作者卡/标签块/归档入口）的全排列之一，写成可读的连字符串；
                // 前端按此顺序渲染，默认值就是现有模板顺序。
                if (!Set.of("author-tags-archive", "author-archive-tags", "tags-author-archive",
                        "tags-archive-author", "archive-author-tags", "archive-tags-author").contains(value)) {
                    throw new BusinessException(400, "首页侧栏顺序需为 author/tags/archive 三模块的排列");
                }
            }
            case "tocStyle" -> {
                if (!Set.of("default", "hidden").contains(value)) {
                    throw new BusinessException(400, "目录样式必须为 default 或 hidden");
                }
            }
            case "linkStyle" -> {
                if (!Set.of("default", "dotted", "flat").contains(value)) {
                    throw new BusinessException(400, "链接样式必须为 default、dotted 或 flat");
                }
            }
            case "summaryCallout" -> {
                if (!Set.of("on", "off").contains(value)) {
                    throw new BusinessException(400, "阅读页摘要卡必须为 on 或 off");
                }
            }
            case "postLicense" -> {
                // 留空 = 不渲染版权行；非空按纯文本渲染（前端插值，不做 HTML），限长防滥用。
                if (value.length() > 200) {
                    throw new BusinessException(400, "版权声明不能超过200个字符");
                }
            }
            case "llmEnabled", "llmAutoOnPublish" -> {
                if (!"true".equalsIgnoreCase(value) && !"false".equalsIgnoreCase(value)) throw new BusinessException(400, "开关值必须为 true 或 false");
            }
            case "llmBaseUrl" -> {
                // 留空 = 未配置（此时 llmConfigured=false，生成接口返回 400）。
                if (value.isBlank()) return;
                if (value.length() > 500) throw new BusinessException(400, "模型接口地址不能超过500个字符");
                if (!(value.startsWith("https://") || value.startsWith("http://"))) {
                    throw new BusinessException(400, "模型接口地址需以 http(s) 开头，例如 https://api.openai.com/v1");
                }
                // 只做格式校验，不在这里改值：存储保留用户原样输入（含可能的尾部斜杠），
                // 由 SeoLlmConfigProvider 在读取时归一化，避免写入路径与读取路径不一致。
                for (int i = 0; i < value.length(); i++) {
                    char c = value.charAt(i);
                    if (Character.isWhitespace(c) || Character.isISOControl(c)) {
                        throw new BusinessException(400, "模型接口地址不能包含空白或控制字符");
                    }
                }
            }
            case "llmApiKey" -> {
                // 允许为空（= 清除密钥）；不校验格式，各家 key 形态不同。
                if (value.length() > 500) throw new BusinessException(400, "API Key 不能超过500个字符");
            }
            case "llmModel" -> {
                if (value.length() > 100) throw new BusinessException(400, "模型名不能超过100个字符");
            }
            case "llmTimeoutSeconds" -> requireIntegerInRange(value, 5, 120, "模型超时时间需为 5-120 之间的整数秒");
            case "llmProvider" -> {
                if (!Set.of("deepseek", "custom").contains(value)) throw new BusinessException(400, "服务商必须为 deepseek 或 custom");
            }
            case "llmThinking" -> {
                if (!Set.of("enabled", "disabled").contains(value)) throw new BusinessException(400, "思考模式必须为 enabled 或 disabled");
            }
            case "llmReasoningEffort" -> {
                if (!Set.of("low", "high", "max").contains(value)) throw new BusinessException(400, "思考强度必须为 low、high 或 max");
            }
            case "llmMaxTokens" -> requireIntegerInRange(value, 0, 131072, "输出上限需为 0-131072 之间的整数（0 表示不限制）");
            case "llmCommentModeration" -> {
                if (!"true".equalsIgnoreCase(value) && !"false".equalsIgnoreCase(value)) throw new BusinessException(400, "开关值必须为 true 或 false");
            }
            default -> { }
        }
    }
}
