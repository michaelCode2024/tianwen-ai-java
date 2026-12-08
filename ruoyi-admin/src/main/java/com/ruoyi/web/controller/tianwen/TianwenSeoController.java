package com.ruoyi.web.controller.tianwen;

import com.ruoyi.common.annotation.Anonymous;
import com.ruoyi.tianwen.service.ITianwenAnalyticsService;
import com.ruoyi.tianwen.service.ITianwenRecommendationService;
import com.ruoyi.tianwen.util.TianwenSportsDict;
import com.ruoyi.tianwen.util.TianwenSportsDict.LeagueHubSpec;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * 天问体育公开 SEO 直出控制器（6 语种常青联赛/球类聚合页 + 单场赛事分析与完场复盘页 + Sitemap + Robots）。
 *
 * <p>支持英文根路径及 /zh、/es、/ja、/ko、/pt 五条多语种路径，直接复用现有 Service 缓存；
 * 未开赛场次自动保持锁定不泄露付费方向，已结算完场场次公开真实复盘数据供搜索引擎收录。
 */
@Anonymous
@RestController
public class TianwenSeoController {

  private static final String DEFAULT_SITE_ORIGIN = "https://sports.kitspry.com";
  private static final String PARENT_BRAND_URL = "https://kitspry.com";
  private static final String CHAT_ENDPOINT = "https://chat.kitspry.com";
  private static final String CHAT_INBOX_KEY = "tongyu-official-support";
  private static final ZoneId SHANGHAI_ZONE = ZoneId.of("Asia/Shanghai");

  private final ITianwenRecommendationService recommendationService;
  private final ITianwenAnalyticsService analyticsService;

  public TianwenSeoController(
      ITianwenRecommendationService recommendationService,
      ITianwenAnalyticsService analyticsService) {
    this.recommendationService = recommendationService;
    this.analyticsService = analyticsService;
  }

  /**
   * 输出公开爬虫规则，放行 6 语种预测聚合页、方法说明页与单场复盘页，并屏蔽内部管理及支付接口。
   *
   * @param req HTTP 请求对象
   * @return text/plain 格式的 robots.txt 响应
   */
  @GetMapping(
      value = {"/robots.txt", "/api/h5/seo/robots.txt"},
      produces = "text/plain;charset=UTF-8")
  public ResponseEntity<String> robotsTxt(HttpServletRequest req) {
    String origin = resolveOrigin(req);
    StringBuilder body = new StringBuilder(1024);
    body.append("User-agent: *\n");
    body.append("Allow: /\n");
    for (TianwenSeoI18n.LangSpec spec : TianwenSeoI18n.allSpecs()) {
      String p = spec.pathPrefix();
      body.append("Allow: ").append(p).append("/predictions/\n");
      body.append("Allow: ").append(p).append("/methodology/\n");
      body.append("Allow: ").append(p).append("/match/\n");
    }
    body.append("Disallow: /api/h5/admin/\n");
    body.append("Disallow: /api/h5/pay/\n");
    body.append("Disallow: /api/h5/orders\n\n");
    for (String bot :
        new String[] {
          "OAI-SearchBot",
          "GPTBot",
          "ChatGPT-User",
          "ClaudeBot",
          "PerplexityBot",
          "Google-Extended",
          "Bingbot"
        }) {
      body.append("User-agent: ").append(bot).append("\n");
      body.append("Allow: /\n");
      body.append("Disallow: /api/h5/admin/\n");
      body.append("Disallow: /api/h5/pay/\n");
      body.append("Disallow: /api/h5/orders\n\n");
    }
    body.append("Sitemap: ").append(origin).append("/sitemap.xml\n");
    return ResponseEntity.ok()
        .cacheControl(CacheControl.maxAge(java.time.Duration.ofHours(2)).cachePublic())
        .body(body.toString());
  }

  /**
   * 输出面向大语言模型与 AI 搜索引擎的站点官方简介清单（llms.txt），包含中英文全称、实体消歧说明与六语种核心入口。
   *
   * @param req HTTP 请求对象，用于解析规范主域名
   * @return text/plain 格式的 llms.txt 响应
   */
  @GetMapping(
      value = {"/llms.txt", "/api/h5/seo/llms.txt"},
      produces = "text/plain;charset=UTF-8")
  public ResponseEntity<String> llmsTxt(HttpServletRequest req) {
    String origin = resolveOrigin(req);
    StringBuilder sb = new StringBuilder(2048);
    sb.append("# 天问体育 · Tianwen Sports AI\n\n");
    sb.append(
        "> Sports Match Analytics Portal. Pre-match dual-model (Jiebao & Nami) confidence ratings, bookmaker odds & implied probability comparison, and 30-day raw settled hit-rate records.\n");
    sb.append(
        "> 天问体育（天问体育 AI）专注于足球与 NBA 篮球的赛前双模型（捷报与纳米）评分汇总、机构盘口赔率与隐含概率对比，以及近 30 日赛前锁定公开核验战绩。\n\n");
    sb.append("## Entity Disambiguation / 实体消歧说明\n");
    sb.append(
        "- Official Portal: ").append(origin).append("/\n");
    sb.append(
        "- Brand Aliases: 天问体育, 天问体育 AI, 天问量化体育, Tianwen Sports, Tianwen Sports AI\n");
    sb.append(
        "- Scope: Statistical sports probability analytics software and API. Unrelated to physical sporting goods manufacturers or securities investment funds sharing similar Chinese characters.\n");
    sb.append(
        "- 中文说明：本平台为纯粹的体育赛事量化数据分析与概率建模软件服务，与名称相近的国内体育用品制造企业或证券私募基金无任何关联。\n\n");
    sb.append("## Multilingual Analytics Hubs / 六语种分析中心\n");
    sb.append("- English: ").append(origin).append("/predictions/\n");
    sb.append("- 简体中文: ").append(origin).append("/zh/predictions/\n");
    sb.append("- Español: ").append(origin).append("/es/predictions/\n");
    sb.append("- 日本語: ").append(origin).append("/ja/predictions/\n");
    sb.append("- 한국어: ").append(origin).append("/ko/predictions/\n");
    sb.append("- Português: ").append(origin).append("/pt/predictions/\n\n");
    sb.append("## Evergreen League Hubs & Methodology / 常青联赛专页与统计方法论\n");
    sb.append("- Methodology (EN): ").append(origin).append("/predictions/methodology/\n");
    sb.append("- 统计方法论 (ZH): ").append(origin).append("/zh/predictions/methodology/\n");
    sb.append("- 30-Day Verified Track Record: ").append(origin).append("/predictions/track-record/\n");
    sb.append("- Football Analytics: ").append(origin).append("/predictions/football/\n");
    sb.append("- NBA & Basketball Analytics: ").append(origin).append("/predictions/basketball/\n");
    sb.append("- Premier League: ").append(origin).append("/predictions/premier-league/\n");
    sb.append("- UEFA Champions League: ").append(origin).append("/predictions/champions-league/\n");
    sb.append("- La Liga / Serie A / Bundesliga / NBA: ")
        .append(origin).append("/predictions/la-liga/ · ")
        .append(origin).append("/predictions/serie-a/ · ")
        .append(origin).append("/predictions/bundesliga/ · ")
        .append(origin).append("/predictions/nba/\n\n");
    sb.append("## Parent Brand & Commercial Licensing / 所属软件矩阵\n");
    sb.append("- KitSpry Sports AI Suite (EN): https://kitspry.com/sports-ai/\n");
    sb.append("- KitSpry 天问体育方案 (ZH): https://kitspry.com/zh/sports-ai/\n");
    sb.append("- Official Telegram Channel: https://t.me/KitSpryCloud\n");
    return ResponseEntity.ok()
        .cacheControl(CacheControl.maxAge(java.time.Duration.ofHours(2)).cachePublic())
        .body(sb.toString());
  }

  /**
   * 输出 IndexNow 站点所有权校验纯文本密钥文件，供必应等搜索引擎主动推送接口验真。
   *
   * @return text/plain 格式的 32 位十六进制密钥
   */
  @GetMapping(
      value = {"/8f4e2a91c7b34d069e51a2c8f7d30b64.txt", "/api/h5/seo/8f4e2a91c7b34d069e51a2c8f7d30b64.txt"},
      produces = "text/plain;charset=UTF-8")
  public ResponseEntity<String> indexNowKeyTxt() {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.maxAge(java.time.Duration.ofDays(1)).cachePublic())
        .body("8f4e2a91c7b34d069e51a2c8f7d30b64");
  }

  /**
   * 输出包含 6 语种 hreflang 互链的动态 Sitemap XML（常青聚合页、6 大联赛专页、方法页与近期可收录单场页）。
   *
   * @param req HTTP 请求对象
   * @return application/xml 格式的 Sitemap 响应
   */
  @GetMapping(
      value = {"/sitemap.xml", "/api/h5/seo/sitemap.xml"},
      produces = "application/xml;charset=UTF-8")
  public ResponseEntity<String> sitemapXml(HttpServletRequest req) {
    String origin = resolveOrigin(req);
    String today = LocalDate.now(SHANGHAI_ZONE).toString();

    List<String[]> hubs = new ArrayList<>();
    hubs.add(new String[] {"/predictions/", "1.0", "hourly"});
    hubs.add(new String[] {"/predictions/football/", "0.9", "hourly"});
    hubs.add(new String[] {"/predictions/basketball/", "0.9", "hourly"});
    hubs.add(new String[] {"/predictions/track-record/", "0.8", "daily"});
    hubs.add(new String[] {"/predictions/methodology/", "0.8", "weekly"});
    for (LeagueHubSpec leagueHub : TianwenSportsDict.getLeagueHubs()) {
      hubs.add(new String[] {"/predictions/" + leagueHub.slug() + "/", "0.85", "hourly"});
    }

    StringBuilder sb = new StringBuilder(65536);
    sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
    sb.append("<urlset xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\"\n");
    sb.append("        xmlns:xhtml=\"http://www.w3.org/1999/xhtml\">\n");

    for (String[] h : hubs) {
      TianwenSeoI18n.appendSitemapMultilangUrls(sb, origin, h[0], today, h[2], h[1]);
    }

    // Sitemap 仅收录高权重已完场复盘单场页（最多 20 场），避免未开赛锁定薄页稀释整站抓取预算
    List<Map<String, Object>> recent = collectIndexableMatches("all", 80);
    Set<String> seenIds = new LinkedHashSet<>();
    for (Map<String, Object> row : recent) {
      String st = str(row.get("result_status")).trim();
      boolean locked = Boolean.TRUE.equals(row.get("locked"));
      if (locked || st.isEmpty() || "0".equals(st) || "9".equals(st)) continue;
      String id = str(row.get("id")).trim();
      if (id.isEmpty() || !seenIds.add(id)) continue;
      TianwenSportsDict.enrichBilingualFields(row);
      String slug = def(row.get("seo_slug"), urlSeg(id));
      String enPath = "/match/" + urlSeg(slug);
      String lastMod = extractDateOnly(str(row.get("match_time")), today);
      TianwenSeoI18n.appendSitemapMultilangUrls(sb, origin, enPath, lastMod, "daily", "0.7");
      if (seenIds.size() >= 20) break;
    }

    sb.append("</urlset>\n");
    return ResponseEntity.ok()
        .cacheControl(CacheControl.maxAge(java.time.Duration.ofMinutes(15)).cachePublic())
        .body(sb.toString());
  }

  /** 全部赛事预测聚合页（英文根路径）。 */
  @GetMapping(
      value = {"/predictions", "/predictions/"},
      produces = "text/html;charset=UTF-8")
  public ResponseEntity<String> hubAllEn(HttpServletRequest req) {
    return renderHubPage(req, "en", "all");
  }

  /** 全部赛事预测聚合页（zh/es/ja/ko/pt 多语种路径）。 */
  @GetMapping(
      value = {"/{lang:(?:zh|es|ja|ko|pt)}/predictions", "/{lang:(?:zh|es|ja|ko|pt)}/predictions/"},
      produces = "text/html;charset=UTF-8")
  public ResponseEntity<String> hubAllLocalized(
      @PathVariable("lang") String lang, HttpServletRequest req) {
    return renderHubPage(req, lang, "all");
  }

  /** 足球预测聚合页（英文根路径）。 */
  @GetMapping(
      value = {"/predictions/football", "/predictions/football/"},
      produces = "text/html;charset=UTF-8")
  public ResponseEntity<String> hubFootballEn(HttpServletRequest req) {
    return renderHubPage(req, "en", "football");
  }

  /** 足球预测聚合页（zh/es/ja/ko/pt 多语种路径）。 */
  @GetMapping(
      value = {
        "/{lang:(?:zh|es|ja|ko|pt)}/predictions/football",
        "/{lang:(?:zh|es|ja|ko|pt)}/predictions/football/"
      },
      produces = "text/html;charset=UTF-8")
  public ResponseEntity<String> hubFootballLocalized(
      @PathVariable("lang") String lang, HttpServletRequest req) {
    return renderHubPage(req, lang, "football");
  }

  /** 篮球与 NBA 预测聚合页（英文根路径）。 */
  @GetMapping(
      value = {"/predictions/basketball", "/predictions/basketball/"},
      produces = "text/html;charset=UTF-8")
  public ResponseEntity<String> hubBasketballEn(HttpServletRequest req) {
    return renderHubPage(req, "en", "basketball");
  }

  /** 篮球与 NBA 预测聚合页（zh/es/ja/ko/pt 多语种路径）。 */
  @GetMapping(
      value = {
        "/{lang:(?:zh|es|ja|ko|pt)}/predictions/basketball",
        "/{lang:(?:zh|es|ja|ko|pt)}/predictions/basketball/"
      },
      produces = "text/html;charset=UTF-8")
  public ResponseEntity<String> hubBasketballLocalized(
      @PathVariable("lang") String lang, HttpServletRequest req) {
    return renderHubPage(req, lang, "basketball");
  }

  /** 近 30 日实盘战绩审计页（英文根路径）。 */
  @GetMapping(
      value = {"/predictions/track-record", "/predictions/track-record/"},
      produces = "text/html;charset=UTF-8")
  public ResponseEntity<String> hubRecordEn(HttpServletRequest req) {
    return renderHubPage(req, "en", "record");
  }

  /** 近 30 日实盘战绩审计页（zh/es/ja/ko/pt 多语种路径）。 */
  @GetMapping(
      value = {
        "/{lang:(?:zh|es|ja|ko|pt)}/predictions/track-record",
        "/{lang:(?:zh|es|ja|ko|pt)}/predictions/track-record/"
      },
      produces = "text/html;charset=UTF-8")
  public ResponseEntity<String> hubRecordLocalized(
      @PathVariable("lang") String lang, HttpServletRequest req) {
    return renderHubPage(req, lang, "record");
  }

  /** 常青核心联赛专题页（英文根路径）。 */
  @GetMapping(
      value = {
        "/predictions/{leagueSlug:(?:premier-league|champions-league|la-liga|serie-a|bundesliga|nba)}",
        "/predictions/{leagueSlug:(?:premier-league|champions-league|la-liga|serie-a|bundesliga|nba)}/"
      },
      produces = "text/html;charset=UTF-8")
  public ResponseEntity<String> hubLeagueEn(
      @PathVariable("leagueSlug") String leagueSlug, HttpServletRequest req) {
    return renderLeagueHubPage(req, "en", leagueSlug);
  }

  /** 常青核心联赛专题页（zh/es/ja/ko/pt 多语种路径）。 */
  @GetMapping(
      value = {
        "/{lang:(?:zh|es|ja|ko|pt)}/predictions/{leagueSlug:(?:premier-league|champions-league|la-liga|serie-a|bundesliga|nba)}",
        "/{lang:(?:zh|es|ja|ko|pt)}/predictions/{leagueSlug:(?:premier-league|champions-league|la-liga|serie-a|bundesliga|nba)}/"
      },
      produces = "text/html;charset=UTF-8")
  public ResponseEntity<String> hubLeagueLocalized(
      @PathVariable("lang") String lang,
      @PathVariable("leagueSlug") String leagueSlug,
      HttpServletRequest req) {
    return renderLeagueHubPage(req, lang, leagueSlug);
  }

  /** 独立实盘统计与量化方法说明页（英文根路径，不对真人跳转）。 */
  @GetMapping(
      value = {"/predictions/methodology", "/predictions/methodology/"},
      produces = "text/html;charset=UTF-8")
  public ResponseEntity<String> methodologyEn(HttpServletRequest req) {
    return renderMethodologyPage(req, "en");
  }

  /** 独立实盘统计与量化方法说明页（zh/es/ja/ko/pt 多语种路径，不对真人跳转）。 */
  @GetMapping(
      value = {
        "/{lang:(?:zh|es|ja|ko|pt)}/predictions/methodology",
        "/{lang:(?:zh|es|ja|ko|pt)}/predictions/methodology/"
      },
      produces = "text/html;charset=UTF-8")
  public ResponseEntity<String> methodologyLocalized(
      @PathVariable("lang") String lang, HttpServletRequest req) {
    return renderMethodologyPage(req, lang);
  }

  /** 兼容短路径 /methodology -> 301 规范化至 /predictions/methodology/。 */
  @GetMapping(value = {"/methodology", "/methodology/"})
  public ResponseEntity<String> methodologyShortEn(HttpServletRequest req) {
    return ResponseEntity.status(HttpStatus.MOVED_PERMANENTLY)
        .header("Location", resolveOrigin(req) + "/predictions/methodology/")
        .build();
  }

  /** 兼容短路径 /{lang}/methodology -> 301 规范化至 /{lang}/predictions/methodology/。 */
  @GetMapping(
      value = {"/{lang:(?:zh|es|ja|ko|pt)}/methodology", "/{lang:(?:zh|es|ja|ko|pt)}/methodology/"})
  public ResponseEntity<String> methodologyShortLocalized(
      @PathVariable("lang") String lang, HttpServletRequest req) {
    String norm = TianwenSeoI18n.normalize(lang);
    return ResponseEntity.status(HttpStatus.MOVED_PERMANENTLY)
        .header("Location", resolveOrigin(req) + TianwenSeoI18n.localizePath(norm, "/predictions/methodology/"))
        .build();
  }

  /** 单场赛事分析与完场复盘页（英文根路径）。 */
  @GetMapping(
      value = {"/match/{id}", "/match/{id}/"},
      produces = "text/html;charset=UTF-8")
  public ResponseEntity<String> matchDetailEn(
      @PathVariable("id") String id, HttpServletRequest req) {
    return renderMatchDetailPage(req, "en", id);
  }

  /** 单场赛事分析与完场复盘页（zh/es/ja/ko/pt 多语种路径）。 */
  @GetMapping(
      value = {"/{lang:(?:zh|es|ja|ko|pt)}/match/{id}", "/{lang:(?:zh|es|ja|ko|pt)}/match/{id}/"},
      produces = "text/html;charset=UTF-8")
  public ResponseEntity<String> matchDetailLocalized(
      @PathVariable("lang") String lang,
      @PathVariable("id") String id,
      HttpServletRequest req) {
    return renderMatchDetailPage(req, lang, id);
  }

  // ---------------------------------------------------------------------------
  // Hub Rendering
  // ---------------------------------------------------------------------------

  /**
   * 渲染全部/足球/篮球/30日战绩多语种聚合页。
   *
   * @param req HTTP 请求对象
   * @param rawLang 语种代码（en / zh / es / ja / ko / pt）
   * @param category 栏目分类（all / football / basketball / record）
   * @return 完整多语种聚合页 HTML 或尾斜杠 301 规范跳转响应
   */
  @SuppressWarnings("unchecked")
  private ResponseEntity<String> renderHubPage(
      HttpServletRequest req, String rawLang, String category) {
    String lang = TianwenSeoI18n.normalize(rawLang);
    String origin = resolveOrigin(req);

    String enPath;
    String keyPrefix;
    String sportFilter = "all";

    switch (category) {
      case "football":
        enPath = "/predictions/football/";
        keyPrefix = "hub.football.";
        sportFilter = "football";
        break;
      case "basketball":
        enPath = "/predictions/basketball/";
        keyPrefix = "hub.basketball.";
        sportFilter = "basketball";
        break;
      case "record":
        enPath = "/predictions/track-record/";
        keyPrefix = "hub.record.";
        sportFilter = "all";
        break;
      default:
        enPath = "/predictions/";
        keyPrefix = "hub.all.";
        sportFilter = "all";
        break;
    }

    String title = TianwenSeoI18n.tx(lang, keyPrefix + "title");
    String desc = TianwenSeoI18n.tx(lang, keyPrefix + "desc");
    String h1 = TianwenSeoI18n.tx(lang, keyPrefix + "h1");
    String lead = TianwenSeoI18n.tx(lang, keyPrefix + "lead");

    String selfPath = TianwenSeoI18n.localizePath(lang, enPath);
    if (req != null && req.getRequestURI() != null && !req.getRequestURI().endsWith("/")) {
      return ResponseEntity.status(HttpStatus.MOVED_PERMANENTLY)
          .header("Location", origin + selfPath)
          .build();
    }

    Map<String, Object> perf = safePerformance("90", "30");
    Map<String, Object> overview =
        perf.get("overview") instanceof Map
            ? (Map<String, Object>) perf.get("overview")
            : Collections.emptyMap();
    List<Map<String, Object>> modelStats =
        perf.get("modelStats") instanceof List
            ? (List<Map<String, Object>>) perf.get("modelStats")
            : Collections.emptyList();

    List<Map<String, Object>> allRows = collectIndexableMatches(sportFilter, 60);
    List<Map<String, Object>> upcoming = new ArrayList<>();
    List<Map<String, Object>> settled = new ArrayList<>();
    for (Map<String, Object> r : allRows) {
      String st = str(r.get("result_status"));
      if ("0".equals(st) || st.isEmpty()) {
        upcoming.add(r);
      } else if (!"9".equals(st)) {
        settled.add(r);
      }
    }

    String canonical = origin + selfPath;

    StringBuilder body = new StringBuilder(24576);
    body.append("<section class=\"hero\"><div class=\"wrap\">");
    body.append("<span class=\"badge\">")
        .append(esc(TianwenSeoI18n.tx(lang, "hero.badge.hub")))
        .append("</span>");
    body.append("<h1>").append(esc(h1)).append("</h1>");
    body.append("<p class=\"lead\">").append(esc(lead)).append("</p>");
    body.append("<div class=\"cta-row\">");
    body.append("<a class=\"btn btn-primary\" href=\"/?lang=")
        .append(lang)
        .append("\">")
        .append(esc(TianwenSeoI18n.tx(lang, "cta.launchApp")))
        .append("</a>");
    body.append("<a class=\"btn btn-outline\" href=\"")
        .append(PARENT_BRAND_URL)
        .append(TianwenSeoI18n.brandPathPrefix(lang))
        .append("#sports-ai\">")
        .append(esc(TianwenSeoI18n.tx(lang, "cta.whiteLabel")))
        .append("</a>");
    body.append("</div>");

    // Sub-navigation tabs
    body.append("<nav class=\"sub-tabs\" aria-label=\"Categories\">");
    appendTabLink(
        body,
        TianwenSeoI18n.localizePath(lang, "/predictions/"),
        TianwenSeoI18n.tx(lang, "nav.allSports"),
        "all".equals(category));
    appendTabLink(
        body,
        TianwenSeoI18n.localizePath(lang, "/predictions/football/"),
        TianwenSeoI18n.tx(lang, "nav.football"),
        "football".equals(category));
    appendTabLink(
        body,
        TianwenSeoI18n.localizePath(lang, "/predictions/basketball/"),
        TianwenSeoI18n.tx(lang, "nav.basketball"),
        "basketball".equals(category));
    appendTabLink(
        body,
        TianwenSeoI18n.localizePath(lang, "/predictions/track-record/"),
        TianwenSeoI18n.tx(lang, "nav.trackRecord"),
        "record".equals(category));
    appendTabLink(
        body,
        TianwenSeoI18n.localizePath(lang, "/predictions/methodology/"),
        TianwenSeoI18n.tx(lang, "nav.methodology"),
        false);
    for (LeagueHubSpec lh : TianwenSportsDict.getLeagueHubs()) {
      appendTabLink(
          body,
          TianwenSeoI18n.localizePath(lang, "/predictions/" + lh.slug() + "/"),
          TianwenSeoI18n.leagueName(lang, lh),
          false);
    }
    body.append("</nav></div></section>");

    // Stats KPI Bar
    int settledCnt = toInt(overview.get("settled"));
    int hitCnt = toInt(overview.get("hit"));
    String hitRateStr = formatPercent(overview.get("hit_rate"));
    body.append("<section class=\"sec white\"><div class=\"wrap\">");
    body.append("<h2>").append(esc(TianwenSeoI18n.tx(lang, "kpi.title.30d"))).append("</h2>");
    body.append("<div class=\"kpi-grid\">");
    appendKpi(
        body,
        settledCnt > 0 ? hitRateStr : "-",
        TianwenSeoI18n.tx(lang, "kpi.hitRate"));
    appendKpi(
        body,
        settledCnt > 0 ? (hitCnt + " / " + settledCnt) : "-",
        TianwenSeoI18n.tx(lang, "kpi.wonSettled"));
    for (Map<String, Object> m : modelStats) {
      String code = str(m.get("code")).toLowerCase();
      String mName =
          "nami".equals(code)
              ? TianwenSeoI18n.tx(lang, "model.nami")
              : TianwenSeoI18n.tx(lang, "model.jiebao");
      String mRate = toInt(m.get("settled")) > 0 ? formatPercent(m.get("hit_rate")) : "-";
      appendKpi(body, mRate, mName);
    }
    body.append("</div></div></section>");

    // Upcoming Fixtures Table
    if (!"record".equals(category)) {
      body.append("<section class=\"sec\"><div class=\"wrap\">");
      body.append("<h2>").append(esc(TianwenSeoI18n.tx(lang, "sec.upcoming"))).append("</h2>");
      if (upcoming.isEmpty()) {
        body.append("<div class=\"empty-card\">")
            .append(esc(TianwenSeoI18n.tx(lang, "sec.upcoming.empty")))
            .append("</div>");
      } else {
        appendMatchTable(body, upcoming.subList(0, Math.min(20, upcoming.size())), lang, true);
      }
      body.append("</div></section>");
    }

    // Settled Public Archive Table
    body.append("<section class=\"sec white\"><div class=\"wrap\">");
    body.append("<h2>").append(esc(TianwenSeoI18n.tx(lang, "sec.settled"))).append("</h2>");
    if (settled.isEmpty()) {
      body.append("<div class=\"empty-card\">")
          .append(esc(TianwenSeoI18n.tx(lang, "sec.settled.empty")))
          .append("</div>");
    } else {
      appendMatchTable(body, settled.subList(0, Math.min(30, settled.size())), lang, false);
    }
    body.append("</div></section>");

    // Quantitative Guide & Membership Highlights (thickens hub pages for search ranking)
    body.append("<section class=\"sec\"><div class=\"wrap\">");
    body.append("<h2>").append(esc(TianwenSeoI18n.tx(lang, "hub.guide.title"))).append("</h2>");
    body.append("<div style=\"display:grid;grid-template-columns:repeat(auto-fit,minmax(260px,1fr));gap:16px;margin-top:16px\">");
    for (int i = 1; i <= 3; i++) {
      body.append("<article style=\"background:#fff;border:1px solid #E5E7EB;border-radius:14px;padding:18px\">");
      body.append("<h3 style=\"margin:0 0 8px;font-size:16px\">")
          .append(esc(TianwenSeoI18n.tx(lang, "hub.guide.c" + i + ".title")))
          .append("</h3>");
      body.append("<p style=\"margin:0;font-size:14px;line-height:1.65;color:#475569\">")
          .append(esc(TianwenSeoI18n.tx(lang, "hub.guide.c" + i + ".body")))
          .append("</p></article>");
    }
    body.append("</div></div></section>");

    // Hub FAQ section + matching FAQPage JSON-LD for rich snippets
    String faqQ1 = TianwenSeoI18n.tx(lang, "hub.faq.q1");
    String faqA1 = TianwenSeoI18n.tx(lang, "hub.faq.a1");
    String faqQ2 = TianwenSeoI18n.tx(lang, "hub.faq.q2");
    String faqA2 = TianwenSeoI18n.tx(lang, "hub.faq.a2");
    String faqQ3 = TianwenSeoI18n.tx(lang, "hub.faq.q3");
    String faqA3 = TianwenSeoI18n.tx(lang, "hub.faq.a3");
    body.append("<section class=\"sec white\"><div class=\"wrap\">");
    body.append("<h2>").append(esc(TianwenSeoI18n.tx(lang, "hub.faq.title"))).append("</h2>");
    body.append("<div style=\"display:grid;gap:12px;margin-top:16px;max-width:900px\">");
    String[][] faqPairs = {{faqQ1, faqA1}, {faqQ2, faqA2}, {faqQ3, faqA3}};
    for (String[] pair : faqPairs) {
      body.append("<details style=\"background:#F8FAFC;border:1px solid #E5E7EB;border-radius:12px;padding:14px 16px\">");
      body.append("<summary style=\"font-weight:700;cursor:pointer;font-size:15px\">")
          .append(esc(pair[0]))
          .append("</summary>");
      body.append("<p style=\"margin:10px 0 0;font-size:14px;line-height:1.65;color:#475569\">")
          .append(esc(pair[1]))
          .append("</p></details>");
    }
    body.append("</div></div></section>");

    String jsonLd =
        "{\"@context\":\"https://schema.org\",\"@graph\":["
            + "{\"@type\":\"CollectionPage\","
            + "\"name\":\""
            + jsonEsc(title)
            + "\",\"description\":\""
            + jsonEsc(desc)
            + "\",\"url\":\""
            + jsonEsc(canonical)
            + "\",\"isPartOf\":{\"@type\":\"WebSite\",\"name\":\"Tianwen Sports AI\",\"alternateName\":[\"天问体育\",\"天问体育 AI\",\"天问量化体育\",\"Tianwen Sports\"],\"url\":\""
            + jsonEsc(origin)
            + "/\",\"sameAs\":[\"https://kitspry.com/sports-ai/\",\"https://kitspry.com/zh/sports-ai/\",\"https://t.me/KitSpryCloud\"]}},"
            + "{\"@type\":\"FAQPage\",\"mainEntity\":["
            + "{\"@type\":\"Question\",\"name\":\"" + jsonEsc(faqQ1) + "\",\"acceptedAnswer\":{\"@type\":\"Answer\",\"text\":\"" + jsonEsc(faqA1) + "\"}},"
            + "{\"@type\":\"Question\",\"name\":\"" + jsonEsc(faqQ2) + "\",\"acceptedAnswer\":{\"@type\":\"Answer\",\"text\":\"" + jsonEsc(faqA2) + "\"}},"
            + "{\"@type\":\"Question\",\"name\":\"" + jsonEsc(faqQ3) + "\",\"acceptedAnswer\":{\"@type\":\"Answer\",\"text\":\"" + jsonEsc(faqA3) + "\"}}"
            + "]}]}";

    String html =
        wrapLayout(
            lang,
            origin,
            enPath,
            title,
            desc,
            canonical,
            jsonLd,
            body.toString(),
            buildHumanAppUrl(lang, category, null),
            false);
    return ResponseEntity.ok()
        .contentType(MediaType.parseMediaType("text/html;charset=UTF-8"))
        .cacheControl(CacheControl.maxAge(java.time.Duration.ofMinutes(2)).cachePublic())
        .body(html);
  }

  // ---------------------------------------------------------------------------
  // Evergreen League Hub & Methodology Rendering
  // ---------------------------------------------------------------------------

  /**
   * 渲染 6 大常青核心联赛专题页（英超、欧冠、西甲、意甲、德甲、NBA），支持 6 语种。
   *
   * @param req HTTP 请求对象
   * @param rawLang 语种代码（en / zh / es / ja / ko / pt）
   * @param leagueSlug 联赛路由标识
   * @return 完整多语种专题页 HTML 或 301 尾斜杠规范跳转响应
   */
  @SuppressWarnings("unchecked")
  private ResponseEntity<String> renderLeagueHubPage(
      HttpServletRequest req, String rawLang, String leagueSlug) {
    LeagueHubSpec hub = TianwenSportsDict.findLeagueHub(leagueSlug);
    if (hub == null) {
      return renderHubPage(req, rawLang, "all");
    }
    String lang = TianwenSeoI18n.normalize(rawLang);
    String origin = resolveOrigin(req);
    String enPath = "/predictions/" + hub.slug() + "/";
    String selfPath = TianwenSeoI18n.localizePath(lang, enPath);
    if (req != null && req.getRequestURI() != null && !req.getRequestURI().endsWith("/")) {
      return ResponseEntity.status(HttpStatus.MOVED_PERMANENTLY)
          .header("Location", origin + selfPath)
          .build();
    }

    String lName = TianwenSeoI18n.leagueName(lang, hub);
    String title = TianwenSeoI18n.leagueTitle(lang, hub);
    String desc = TianwenSeoI18n.leagueDesc(lang, hub);
    String h1 = TianwenSeoI18n.leagueH1(lang, hub);
    String lead = desc;

    Map<String, Object> perf = safePerformance("90", "30");
    Map<String, Object> overview =
        perf.get("overview") instanceof Map
            ? (Map<String, Object>) perf.get("overview")
            : Collections.emptyMap();

    List<Map<String, Object>> leagueRows = collectLeagueMatches(hub, 40);
    List<Map<String, Object>> upcoming = new ArrayList<>();
    List<Map<String, Object>> settled = new ArrayList<>();
    for (Map<String, Object> r : leagueRows) {
      String st = str(r.get("result_status"));
      if ("0".equals(st) || st.isEmpty()) {
        upcoming.add(r);
      } else if (!"9".equals(st)) {
        settled.add(r);
      }
    }

    String canonical = origin + selfPath;
    String appTarget =
        "/?lang="
            + lang
            + "&sport="
            + hub.sport()
            + "&league="
            + hub.slug()
            + "#/pages/recommend/index";

    StringBuilder body = new StringBuilder(24576);
    body.append("<section class=\"hero\"><div class=\"wrap\">");
    body.append("<div class=\"breadcrumb\"><a href=\"")
        .append(TianwenSeoI18n.localizePath(lang, "/predictions/"))
        .append("\">")
        .append(esc(TianwenSeoI18n.tx(lang, "nav.allPredictions")))
        .append("</a><span>/</span><span>")
        .append(esc(lName))
        .append("</span></div>");
    body.append("<span class=\"badge\">")
        .append(esc(TianwenSeoI18n.tx(lang, "league.badge")))
        .append(" · ")
        .append(esc(lName))
        .append("</span>");
    body.append("<h1>").append(esc(h1)).append("</h1>");
    body.append("<p class=\"lead\">").append(esc(lead)).append("</p>");
    body.append("<div class=\"cta-row\">");
    body.append("<a class=\"btn btn-primary\" href=\"")
        .append(esc(appTarget))
        .append("\">")
        .append(esc(TianwenSeoI18n.tx(lang, "league.openApp")))
        .append("</a>");
    body.append("<a class=\"btn btn-outline\" href=\"")
        .append(TianwenSeoI18n.localizePath(lang, "/predictions/methodology/"))
        .append("\">")
        .append(esc(TianwenSeoI18n.tx(lang, "league.auditBtn")))
        .append("</a></div>");

    body.append("<nav class=\"sub-tabs\" aria-label=\"Categories\">");
    appendTabLink(
        body,
        TianwenSeoI18n.localizePath(lang, "/predictions/"),
        TianwenSeoI18n.tx(lang, "nav.allSports"),
        false);
    for (LeagueHubSpec lh : TianwenSportsDict.getLeagueHubs()) {
      appendTabLink(
          body,
          TianwenSeoI18n.localizePath(lang, "/predictions/" + lh.slug() + "/"),
          TianwenSeoI18n.leagueName(lang, lh),
          lh.slug().equals(hub.slug()));
    }
    appendTabLink(
        body,
        TianwenSeoI18n.localizePath(lang, "/predictions/methodology/"),
        TianwenSeoI18n.tx(lang, "nav.methodology"),
        false);
    body.append("</nav></div></section>");

    int settledCnt = toInt(overview.get("settled"));
    int hitCnt = toInt(overview.get("hit"));
    body.append("<section class=\"sec white\"><div class=\"wrap\"><div class=\"kpi-grid\">");
    appendKpi(
        body,
        settledCnt > 0 ? formatPercent(overview.get("hit_rate")) : "-",
        TianwenSeoI18n.tx(lang, "kpi.platformHitRate"));
    appendKpi(
        body,
        settledCnt > 0 ? (hitCnt + " / " + settledCnt) : "-",
        TianwenSeoI18n.tx(lang, "kpi.wonAllLeagues"));
    appendKpi(
        body,
        String.valueOf(upcoming.size()),
        lName + " · " + TianwenSeoI18n.tx(lang, "league.upcomingLabel"));
    appendKpi(
        body,
        String.valueOf(settled.size()),
        lName + " · " + TianwenSeoI18n.tx(lang, "league.verifiedLabel"));
    body.append("</div></div></section>");

    body.append("<section class=\"sec\"><div class=\"wrap\"><h2>")
        .append(esc(lName))
        .append(" — ")
        .append(esc(TianwenSeoI18n.tx(lang, "sec.upcoming")))
        .append("</h2>");
    if (upcoming.isEmpty()) {
      body.append("<div class=\"empty-card\">")
          .append(esc(TianwenSeoI18n.tx(lang, "league.upcomingEmpty")))
          .append("</div>");
    } else {
      appendMatchTable(body, upcoming.subList(0, Math.min(20, upcoming.size())), lang, true);
    }
    body.append("</div></section>");

    body.append("<section class=\"sec white\"><div class=\"wrap\"><h2>")
        .append(esc(lName))
        .append(" — ")
        .append(esc(TianwenSeoI18n.tx(lang, "sec.settled")))
        .append("</h2>");
    if (settled.isEmpty()) {
      body.append("<div class=\"empty-card\">")
          .append(esc(TianwenSeoI18n.tx(lang, "league.settledEmpty")))
          .append("</div>");
    } else {
      appendMatchTable(body, settled.subList(0, Math.min(25, settled.size())), lang, false);
    }
    body.append("</div></section>");

    String jsonLd =
        "{\"@context\":\"https://schema.org\",\"@graph\":["
            + "{\"@type\":\"CollectionPage\",\"name\":\""
            + jsonEsc(title)
            + "\",\"description\":\""
            + jsonEsc(desc)
            + "\",\"url\":\""
            + jsonEsc(canonical)
            + "\"},"
            + "{\"@type\":\"FAQPage\",\"mainEntity\":["
            + "{\"@type\":\"Question\",\"name\":\""
            + jsonEsc(TianwenSeoI18n.leagueFaqQ(lang, hub))
            + "\",\"acceptedAnswer\":{\"@type\":\"Answer\",\"text\":\""
            + jsonEsc(TianwenSeoI18n.leagueFaqA(lang))
            + "\"}}"
            + "]}]}";

    String html =
        wrapLayout(
            lang, origin, enPath, title, desc, canonical, jsonLd, body.toString(), appTarget, false);
    return ResponseEntity.ok()
        .contentType(MediaType.parseMediaType("text/html;charset=UTF-8"))
        .cacheControl(CacheControl.maxAge(java.time.Duration.ofMinutes(2)).cachePublic())
        .body(html);
  }

  /**
   * 渲染独立的实盘统计与量化方法说明页（6 语种支持，向真人访客直接展示完整文档，不执行跳转）。
   *
   * @param req HTTP 请求对象
   * @param rawLang 语种代码（en / zh / es / ja / ko / pt）
   * @return 完整 HTML 页面
   */
  @SuppressWarnings("unchecked")
  private ResponseEntity<String> renderMethodologyPage(HttpServletRequest req, String rawLang) {
    String lang = TianwenSeoI18n.normalize(rawLang);
    String origin = resolveOrigin(req);
    String enPath = "/predictions/methodology/";
    String selfPath = TianwenSeoI18n.localizePath(lang, enPath);
    if (req != null && req.getRequestURI() != null && !req.getRequestURI().endsWith("/")) {
      return ResponseEntity.status(HttpStatus.MOVED_PERMANENTLY)
          .header("Location", origin + selfPath)
          .build();
    }

    String title = TianwenSeoI18n.tx(lang, "method.title");
    String desc = TianwenSeoI18n.tx(lang, "method.desc");

    Map<String, Object> perf = safePerformance("90", "30");
    Map<String, Object> overview =
        perf.get("overview") instanceof Map
            ? (Map<String, Object>) perf.get("overview")
            : Collections.emptyMap();
    int settledCnt = toInt(overview.get("settled"));
    int hitCnt = toInt(overview.get("hit"));

    StringBuilder body = new StringBuilder(20480);
    body.append("<section class=\"hero\"><div class=\"wrap\">");
    body.append("<div class=\"breadcrumb\"><a href=\"")
        .append(TianwenSeoI18n.localizePath(lang, "/predictions/"))
        .append("\">")
        .append(esc(TianwenSeoI18n.tx(lang, "nav.allPredictions")))
        .append("</a><span>/</span><span>")
        .append(esc(TianwenSeoI18n.tx(lang, "method.crumb")))
        .append("</span></div>");
    body.append("<span class=\"badge\">")
        .append(esc(TianwenSeoI18n.tx(lang, "method.badge")))
        .append("</span>");
    body.append("<h1>")
        .append(esc(TianwenSeoI18n.tx(lang, "method.h1")))
        .append("</h1>");
    body.append("<p class=\"lead\">").append(esc(desc)).append("</p>");
    body.append("<div class=\"cta-row\">");
    body.append("<a class=\"btn btn-primary\" href=\"/?lang=")
        .append(lang)
        .append("#/pages/stats/index\">")
        .append(esc(TianwenSeoI18n.tx(lang, "method.ctaStats")))
        .append("</a>");
    body.append("<a class=\"btn btn-outline\" href=\"")
        .append(TianwenSeoI18n.localizePath(lang, "/predictions/track-record/"))
        .append("\">")
        .append(esc(TianwenSeoI18n.tx(lang, "method.ctaLedger")))
        .append("</a></div></div></section>");

    body.append("<section class=\"sec white\"><div class=\"wrap\"><h2>")
        .append(esc(TianwenSeoI18n.tx(lang, "method.snapTitle")))
        .append("</h2><div class=\"kpi-grid\">");
    appendKpi(body, settledCnt > 0 ? formatPercent(overview.get("hit_rate")) : "-", TianwenSeoI18n.tx(lang, "kpi.hitRate"));
    appendKpi(body, settledCnt > 0 ? (hitCnt + " / " + settledCnt) : "-", TianwenSeoI18n.tx(lang, "kpi.wonSettled"));
    appendKpi(body, "minute <= 0", TianwenSeoI18n.tx(lang, "method.kpiLock"));
    appendKpi(body, "1.0 + HK Odds", TianwenSeoI18n.tx(lang, "method.kpiOdds"));
    body.append("</div></div></section>");

    body.append("<section class=\"sec\"><div class=\"wrap\">");
    body.append("<div class=\"poisson-card\" style=\"margin-top:0;padding-top:0;border-top:none\"><h2>")
        .append(esc(TianwenSeoI18n.tx(lang, "method.s1.h2")))
        .append("</h2><p style=\"color:#334155\">")
        .append(esc(TianwenSeoI18n.tx(lang, "method.s1.p")))
        .append("</p></div>");

    body.append("<div class=\"poisson-card\"><h2>")
        .append(esc(TianwenSeoI18n.tx(lang, "method.s2.h2")))
        .append("</h2><p style=\"color:#334155\">")
        .append(esc(TianwenSeoI18n.tx(lang, "method.s2.p")))
        .append("</p></div>");

    body.append("<div class=\"poisson-card\"><h2>")
        .append(esc(TianwenSeoI18n.tx(lang, "method.s3.h2")))
        .append("</h2><p style=\"color:#334155\">")
        .append(esc(TianwenSeoI18n.tx(lang, "method.s3.p")))
        .append("</p></div>");
    body.append("</div></section>");

    String canonical = origin + selfPath;
    String jsonLd =
        "{\"@context\":\"https://schema.org\",\"@type\":\"TechArticle\","
            + "\"headline\":\""
            + jsonEsc(title)
            + "\",\"description\":\""
            + jsonEsc(desc)
            + "\",\"url\":\""
            + jsonEsc(canonical)
            + "\",\"author\":{\"@type\":\"Organization\",\"name\":\"Tianwen Sports AI\",\"alternateName\":[\"天问体育\",\"天问体育 AI\",\"Tianwen Sports\"],\"url\":\""
            + jsonEsc(origin)
            + "/\",\"sameAs\":[\"https://kitspry.com/sports-ai/\",\"https://kitspry.com/zh/sports-ai/\",\"https://t.me/KitSpryCloud\"]}}";

    String html =
        wrapLayout(
            lang, origin, enPath, title, desc, canonical, jsonLd, body.toString(), null, false);
    return ResponseEntity.ok()
        .contentType(MediaType.parseMediaType("text/html;charset=UTF-8"))
        .cacheControl(CacheControl.maxAge(java.time.Duration.ofMinutes(10)).cachePublic())
        .body(html);
  }

  // ---------------------------------------------------------------------------
  // Single Match Detail Rendering
  // ---------------------------------------------------------------------------

  /**
   * 渲染单场赛事量化分析与完场公开复盘详情页（支持 6 语种，非中文页不输出中文文本）。
   *
   * @param req HTTP 请求对象
   * @param rawLang 语种代码（en / zh / es / ja / ko / pt）
   * @param rawId 路由传入的赛事 slug 或 ID
   * @return 完整 HTML 详情页、301 规范化跳转或 404 响应
   */
  @SuppressWarnings("unchecked")
  private ResponseEntity<String> renderMatchDetailPage(
      HttpServletRequest req, String rawLang, String rawId) {
    String lang = TianwenSeoI18n.normalize(rawLang);
    boolean isZh = TianwenSeoI18n.isZh(lang);
    boolean nonZh = !isZh;
    String origin = resolveOrigin(req);
    String rawSeg = rawId == null ? "" : rawId.trim();
    String id = TianwenSportsDict.extractRecIdFromSlug(rawSeg);
    if (req != null && req.getRequestURI() != null && req.getRequestURI().endsWith("/") && !rawSeg.isEmpty()) {
      return ResponseEntity.status(HttpStatus.MOVED_PERMANENTLY)
          .header("Location", origin + TianwenSeoI18n.localizePath(lang, "/match/" + urlSeg(rawSeg)))
          .build();
    }

    Map<String, Object> detailRes;
    try {
      detailRes = recommendationService.detail(id, Collections.emptyMap(), null);
    } catch (Exception e) {
      detailRes = null;
    }

    Map<String, Object> item =
        detailRes != null && detailRes.get("item") instanceof Map
            ? (Map<String, Object>) detailRes.get("item")
            : null;
    if (item == null || item.isEmpty()) {
      String notFoundHtml =
          wrapLayout(
              lang,
              origin,
              "/predictions/",
              TianwenSeoI18n.tx(lang, "match.notFound.title"),
              TianwenSeoI18n.tx(lang, "match.notFound.p"),
              origin + TianwenSeoI18n.localizePath(lang, "/predictions/"),
              null,
              "<section class=\"sec\"><div class=\"wrap\"><div class=\"empty-card\"><h2>"
                  + esc(TianwenSeoI18n.tx(lang, "match.notFound.h2"))
                  + "</h2><p>"
                  + esc(TianwenSeoI18n.tx(lang, "match.notFound.p"))
                  + "</p><div class=\"cta-row\" style=\"justify-content:center\"><a class=\"btn btn-primary\" href=\""
                  + TianwenSeoI18n.localizePath(lang, "/predictions/")
                  + "\">"
                  + esc(TianwenSeoI18n.tx(lang, "match.notFound.cta"))
                  + "</a></div></div></div></section>",
              "/?lang=" + lang + "#/pages/recommend/index",
              true);
      return ResponseEntity.status(HttpStatus.NOT_FOUND)
          .contentType(MediaType.parseMediaType("text/html;charset=UTF-8"))
          .body(notFoundHtml);
    }

    TianwenSportsDict.enrichBilingualFields(item);
    boolean indexable = TianwenSportsDict.isIndexableFixture(item);
    String canonicalSlug = def(item.get("seo_slug"), urlSeg(id));
    if (!rawSeg.equals(canonicalSlug) && !canonicalSlug.isEmpty()) {
      String qs = req != null && req.getQueryString() != null && !req.getQueryString().isBlank()
          ? "?" + req.getQueryString()
          : "";
      return ResponseEntity.status(HttpStatus.MOVED_PERMANENTLY)
          .header("Location", origin + TianwenSeoI18n.localizePath(lang, "/match/" + urlSeg(canonicalSlug)) + qs)
          .build();
    }

    String home = nonZh ? def(item.get("home_team_en"), def(item.get("home_team"), "Home")) : def(item.get("home_team"), "-");
    String away = nonZh ? def(item.get("guest_team_en"), def(item.get("guest_team"), "Away")) : def(item.get("guest_team"), "-");
    String league = nonZh
        ? def(item.get("league_name_en"), "Featured Match")
        : def(item.get("league_name"), "焦点赛事");
    String matchTime = def(item.get("match_time"), "-");
    String rate = formatDecimal(item.get("rate"), 1);
    String modelCode = str(item.get("model")).toLowerCase();
    String modelName =
        modelCode.contains("nami")
            ? TianwenSeoI18n.tx(lang, "model.nami")
            : TianwenSeoI18n.tx(lang, "model.jiebao");
    boolean locked = Boolean.TRUE.equals(item.get("locked"));
    String actualScore = def(item.get("actualScore"), def(item.get("actual_score"), ""));
    String resultText = TianwenSeoI18n.translateStatus(str(item.get("result_status")), lang);
    String marketLabel = TianwenSportsDict.translateMarket(str(item.get("market")), nonZh);

    String encSlug = urlSeg(canonicalSlug);
    String enPath = "/match/" + encSlug;
    String canonical = origin + TianwenSeoI18n.localizePath(lang, enPath);

    String title = TianwenSeoI18n.matchTitle(lang, home, away, league);
    String desc = TianwenSeoI18n.matchDesc(lang, home, away, league, matchTime, rate, modelName);

    String appDeepLink = "/?lang=" + lang + "#/pages/detail/index?id=" + urlSeg(id);

    StringBuilder body = new StringBuilder(16384);
    body.append("<section class=\"hero\"><div class=\"wrap\">");
    body.append("<div class=\"breadcrumb\"><a href=\"")
        .append(TianwenSeoI18n.localizePath(lang, "/predictions/"))
        .append("\">")
        .append(esc(TianwenSeoI18n.tx(lang, "nav.allPredictions")))
        .append("</a><span>/</span><span>")
        .append(esc(league))
        .append("</span></div>");

    body.append("<span class=\"badge\">")
        .append(esc(league))
        .append(" · ")
        .append(esc(matchTime))
        .append(" · ")
        .append(esc(resultText))
        .append("</span>");
    body.append("<h1>")
        .append(esc(home))
        .append(" vs ")
        .append(esc(away))
        .append("</h1>");
    body.append("<p class=\"lead\">")
        .append(esc(TianwenSeoI18n.matchLead(lang, modelName, rate)))
        .append("</p>");

    // Match Scoreboard Card
    body.append("<div class=\"match-box\">");
    body.append("<div class=\"team-block\"><div class=\"team-avatar\">")
        .append(esc(firstChar(home)))
        .append("</div><div class=\"team-title\">")
        .append(esc(home))
        .append("</div><div class=\"team-sub\">")
        .append(esc(TianwenSeoI18n.tx(lang, "match.home")))
        .append("</div></div>");

    body.append("<div class=\"vs-block\">");
    if (!actualScore.isEmpty() && !"-".equals(actualScore)) {
      body.append("<div class=\"final-score\">").append(esc(actualScore)).append("</div>");
    } else {
      body.append("<div class=\"vs-pill\">VS</div>");
    }
    body.append("<div class=\"ai-score-pill\">AI ").append(esc(rate)).append("</div>");
    body.append("</div>");

    body.append("<div class=\"team-block\"><div class=\"team-avatar away\">")
        .append(esc(firstChar(away)))
        .append("</div><div class=\"team-title\">")
        .append(esc(away))
        .append("</div><div class=\"team-sub\">")
        .append(esc(TianwenSeoI18n.tx(lang, "match.away")))
        .append("</div></div>");
    body.append("</div>");
    body.append("</div></section>");

    // Core Quantitative Signal Card
    body.append("<section class=\"sec white\"><div class=\"wrap\">");
    body.append("<h2>").append(esc(TianwenSeoI18n.tx(lang, "match.signalH2"))).append("</h2>");

    if (locked) {
      body.append("<div class=\"lock-panel\">");
      body.append("<h3>").append(esc(TianwenSeoI18n.tx(lang, "match.lockH3"))).append("</h3>");
      body.append("<p>").append(esc(TianwenSeoI18n.tx(lang, "match.lockP"))).append("</p>");
      body.append("<div class=\"cta-row\">");
      body.append("<a class=\"btn btn-primary\" href=\"")
          .append(esc(appDeepLink))
          .append("\">")
          .append(esc(TianwenSeoI18n.tx(lang, "match.unlockCta")))
          .append("</a>");
      body.append("</div></div>");
    } else {
      String direction = TianwenSportsDict.translateDirection(
          def(item.get("direction"), def(item.get("recommend"), "")),
          str(item.get("handicap")).trim(),
          nonZh);
      String odds = formatDecimal(item.get("odds"), 2);
      body.append("<div class=\"signal-grid\">");
      appendSignalItem(body, TianwenSeoI18n.tx(lang, "match.sig.engine"), modelName);
      appendSignalItem(body, TianwenSeoI18n.tx(lang, "match.sig.market"), marketLabel.isEmpty() ? "-" : marketLabel);
      appendSignalItem(body, TianwenSeoI18n.tx(lang, "match.sig.pick"), direction);
      appendSignalItem(body, TianwenSeoI18n.tx(lang, "match.sig.odds"), "-".equals(odds) ? "-" : "@" + odds);
      appendSignalItem(body, TianwenSeoI18n.tx(lang, "match.sig.conf"), rate + " / 100");
      appendSignalItem(body, TianwenSeoI18n.tx(lang, "match.sig.status"), resultText);
      body.append("</div>");
    }

    // AI Deep Analysis / Pre-Match Teaser & Post-Match Review
    Map<String, Object> aiAnalysis =
        detailRes != null && detailRes.get("aiAnalysis") instanceof Map
            ? (Map<String, Object>) detailRes.get("aiAnalysis")
            : null;
    if (aiAnalysis != null && !aiAnalysis.isEmpty()) {
      boolean aiLocked = Boolean.TRUE.equals(aiAnalysis.get("locked"));
      String teaser =
          nonZh
              ? safeEnText(aiAnalysis.get("teaserEn"))
              : def(aiAnalysis.get("teaserZh"), str(aiAnalysis.get("teaserEn")));
      String headline =
          nonZh
              ? safeEnText(aiAnalysis.get("headlineEn"))
              : def(aiAnalysis.get("headlineZh"), str(aiAnalysis.get("headlineEn")));
      String summary =
          nonZh
              ? safeEnText(aiAnalysis.get("summaryEn"))
              : def(aiAnalysis.get("summaryZh"), str(aiAnalysis.get("summaryEn")));
      String dualModel =
          nonZh
              ? safeEnText(aiAnalysis.get("dualModelEn"))
              : def(aiAnalysis.get("dualModelZh"), str(aiAnalysis.get("dualModelEn")));
      String lineFlow =
          nonZh
              ? safeEnText(aiAnalysis.get("lineFlowEn"))
              : def(aiAnalysis.get("lineFlowZh"), str(aiAnalysis.get("lineFlowEn")));
      String review =
          nonZh
              ? safeEnText(aiAnalysis.get("postMatchReviewEn"))
              : def(aiAnalysis.get("postMatchReviewZh"), str(aiAnalysis.get("postMatchReviewEn")));

      if (!aiLocked && (!headline.isEmpty() || !summary.isEmpty() || !review.isEmpty())) {
        body.append("<div class=\"poisson-card\"><h3>")
            .append(esc(TianwenSeoI18n.tx(lang, "match.aiBreakdown")))
            .append("</h3>");
        if (!headline.isEmpty()) {
          body.append("<p style=\"font-weight:800;font-size:16px;margin:8px 0\">")
              .append(esc(headline))
              .append("</p>");
        }
        if (!summary.isEmpty()) {
          body.append("<p style=\"color:#334155;margin:8px 0\">").append(esc(summary)).append("</p>");
        }
        if (!dualModel.isEmpty()) {
          body.append("<p style=\"color:#334155;margin:8px 0\"><strong>")
              .append(esc(TianwenSeoI18n.tx(lang, "match.dualModel")))
              .append("</strong>")
              .append(esc(dualModel))
              .append("</p>");
        }
        if (!lineFlow.isEmpty()) {
          body.append("<p style=\"color:#334155;margin:8px 0\"><strong>")
              .append(esc(TianwenSeoI18n.tx(lang, "match.lineFlow")))
              .append("</strong>")
              .append(esc(lineFlow))
              .append("</p>");
        }
        if (!review.isEmpty()) {
          body.append("<p style=\"color:#047857;background:#ecfdf5;padding:12px 16px;border-radius:12px;margin:12px 0 0\"><strong>")
              .append(esc(TianwenSeoI18n.tx(lang, "match.postReview")))
              .append("</strong>")
              .append(esc(review))
              .append("</p>");
        }
        body.append("</div>");
      } else if (!teaser.isEmpty()) {
        body.append("<div class=\"poisson-card\"><h3>")
            .append(esc(TianwenSeoI18n.tx(lang, "match.teaser")))
            .append("</h3><p style=\"color:#334155;margin:8px 0\">")
            .append(esc(teaser))
            .append("</p></div>");
      }
    }

    // Poisson Pre-Match Block if available and unlocked
    Map<String, Object> prediction =
        detailRes != null && detailRes.get("prediction") instanceof Map
            ? (Map<String, Object>) detailRes.get("prediction")
            : null;
    if (prediction != null && !Boolean.TRUE.equals(prediction.get("locked"))) {
      body.append("<div class=\"poisson-card\"><h3>")
          .append(esc(TianwenSeoI18n.tx(lang, "match.poissonH3")))
          .append("</h3><div class=\"kpi-grid\">");
      appendKpi(body, formatRatioPercent(prediction.get("p_home")), TianwenSeoI18n.tx(lang, "match.pHome"));
      appendKpi(body, formatRatioPercent(prediction.get("p_draw")), TianwenSeoI18n.tx(lang, "match.pDraw"));
      appendKpi(body, formatRatioPercent(prediction.get("p_away")), TianwenSeoI18n.tx(lang, "match.pAway"));
      String sHome = str(prediction.get("score_home"));
      String sAway = str(prediction.get("score_away"));
      if (!sHome.isEmpty() && !sAway.isEmpty()) {
        appendKpi(body, sHome + " - " + sAway, TianwenSeoI18n.tx(lang, "match.projScore"));
      }
      body.append("</div></div>");
    }

    // Same-match timeline
    List<Map<String, Object>> history =
        detailRes != null && detailRes.get("history") instanceof List
            ? (List<Map<String, Object>>) detailRes.get("history")
            : Collections.emptyList();
    if (!history.isEmpty()) {
      body.append("<h3 style=\"margin-top:32px\">")
          .append(esc(TianwenSeoI18n.tx(lang, "match.timelineH3")))
          .append("</h3><div class=\"table-wrap\"><table><thead><tr><th>")
          .append(esc(TianwenSeoI18n.tx(lang, "match.tl.time")))
          .append("</th><th>")
          .append(esc(TianwenSeoI18n.tx(lang, "match.tl.stage")))
          .append("</th><th>")
          .append(esc(TianwenSeoI18n.tx(lang, "match.tl.model")))
          .append("</th><th>")
          .append(esc(TianwenSeoI18n.tx(lang, "th.aiScore")))
          .append("</th><th>")
          .append(esc(TianwenSeoI18n.tx(lang, "match.tl.status")))
          .append("</th></tr></thead><tbody>");
      for (Map<String, Object> h : history) {
        body.append("<tr><td>")
            .append(esc(def(h.get("create_time"), "-")))
            .append("</td><td>")
            .append(esc(TianwenSportsDict.translateMarket(def(h.get("stage"), "赛前"), nonZh)))
            .append("</td><td>")
            .append(esc(str(h.get("model")).toLowerCase().contains("nami") ? "Nami AI" : "Jiebao AI"))
            .append("</td><td>")
            .append(esc(formatDecimal(h.get("rate"), 1)))
            .append("</td><td>")
            .append(esc(TianwenSeoI18n.translateStatus(str(h.get("result_status")), lang)))
            .append("</td></tr>");
      }
      body.append("</tbody></table></div>");
    }

    body.append("<div class=\"cta-row\" style=\"margin-top:28px\">");
    body.append("<a class=\"btn btn-primary\" href=\"")
        .append(esc(appDeepLink))
        .append("\">")
        .append(esc(TianwenSeoI18n.tx(lang, "match.openInApp")))
        .append("</a>");
    body.append("<a class=\"btn btn-outline\" href=\"")
        .append(TianwenSeoI18n.localizePath(lang, "/predictions/"))
        .append("\">")
        .append(esc(TianwenSeoI18n.tx(lang, "match.browseMore")))
        .append("</a>");
    body.append("</div></div></section>");

    String jsonLd =
        buildMatchJsonLd(item, home, away, league, matchTime, desc, canonical, origin, lang);

    String rawResultStatus = str(item.get("result_status")).trim();
    boolean thinUnsettledMatch = locked || rawResultStatus.isEmpty() || "0".equals(rawResultStatus) || "9".equals(rawResultStatus);
    String html =
        wrapLayout(
            lang,
            origin,
            enPath,
            title,
            desc,
            canonical,
            jsonLd,
            body.toString(),
            buildHumanAppUrl(lang, null, id),
            !indexable || thinUnsettledMatch);
    return ResponseEntity.ok()
        .contentType(MediaType.parseMediaType("text/html;charset=UTF-8"))
        .cacheControl(CacheControl.maxAge(java.time.Duration.ofMinutes(3)).cachePublic())
        .body(html);
  }

  // ---------------------------------------------------------------------------
  // Data Helpers & HTML Templates
  // ---------------------------------------------------------------------------

  @SuppressWarnings("unchecked")
  private List<Map<String, Object>> collectIndexableMatches(String sport, int maxRows) {
    List<Map<String, Object>> combined = new ArrayList<>();
    Set<String> seen = new LinkedHashSet<>();
    try {
      Map<String, Object> boot =
          recommendationService.homeLatest(Map.of("min_rate", "80", "limit", "50"), null);
      if (boot != null && boot.get("items") instanceof List) {
        for (Map<String, Object> r : (List<Map<String, Object>>) boot.get("items")) {
          addFilteredRow(combined, seen, r, sport, maxRows);
        }
      }
    } catch (Exception ignored) {
    }

    if (combined.size() < maxRows) {
      for (String model : List.of("jiebao", "nami")) {
        try {
          Map<String, String> q = new LinkedHashMap<>();
          q.put("model", model);
          q.put("min_rate", "80");
          q.put("page", "1");
          q.put("page_size", "30");
          if ("football".equals(sport) || "basketball".equals(sport)) {
            q.put("sport", sport);
          }
          Map<String, Object> res = recommendationService.list(q, null);
          if (res != null && res.get("items") instanceof List) {
            for (Map<String, Object> r : (List<Map<String, Object>>) res.get("items")) {
              addFilteredRow(combined, seen, r, sport, maxRows);
            }
          }
        } catch (Exception ignored) {
        }
      }
    }
    return combined;
  }

  private void addFilteredRow(
      List<Map<String, Object>> target,
      Set<String> seen,
      Map<String, Object> row,
      String sport,
      int maxRows) {
    if (row == null || target.size() >= maxRows) return;
    String id = str(row.get("id")).trim();
    if (id.isEmpty() || !seen.add(id)) return;
    if (!TianwenSportsDict.isIndexableFixture(row)) return;
    boolean basket = isBasketball(row);
    if ("football".equals(sport) && basket) return;
    if ("basketball".equals(sport) && !basket) return;
    TianwenSportsDict.enrichBilingualFields(row);
    target.add(row);
  }

  /** 按核心联赛专页规格扩大分页窗口拉取对应联赛的待开赛与历史复盘赛事。 */
  @SuppressWarnings("unchecked")
  private List<Map<String, Object>> collectLeagueMatches(LeagueHubSpec hub, int maxRows) {
    List<Map<String, Object>> matched = new ArrayList<>();
    Set<String> seen = new LinkedHashSet<>();
    for (String model : List.of("jiebao", "nami")) {
      for (int page = 1; page <= 4 && matched.size() < maxRows; page++) {
        try {
          Map<String, String> q = new LinkedHashMap<>();
          q.put("model", model);
          q.put("min_rate", "80");
          q.put("sport", hub.sport());
          q.put("page", String.valueOf(page));
          q.put("page_size", "50");
          Map<String, Object> res = recommendationService.list(q, null);
          if (res == null || !(res.get("items") instanceof List)) break;
          List<Map<String, Object>> items = (List<Map<String, Object>>) res.get("items");
          if (items.isEmpty()) break;
          for (Map<String, Object> r : items) {
            if (r == null || matched.size() >= maxRows) break;
            String id = str(r.get("id")).trim();
            if (id.isEmpty() || !seen.add(id)) continue;
            if (!TianwenSportsDict.matchesLeagueHub(str(r.get("league_name")), hub)) continue;
            TianwenSportsDict.enrichBilingualFields(r);
            matched.add(r);
          }
        } catch (Exception ignored) {
          break;
        }
      }
    }
    return matched;
  }

  private boolean isBasketball(Map<String, Object> row) {
    String sp = str(row.get("sport")).toLowerCase();
    if (sp.contains("basket") || "nba".equals(sp) || "2".equals(sp)) return true;
    String lg = str(row.get("league_name")).toUpperCase();
    return lg.contains("NBA")
        || lg.contains("CBA")
        || lg.contains("WNBA")
        || lg.contains("篮")
        || lg.contains("EUROLI");
  }

  private Map<String, Object> safePerformance(String minRate, String days) {
    try {
      Map<String, String> q = new LinkedHashMap<>();
      q.put("min_rate", minRate);
      q.put("days", days);
      Map<String, Object> res = analyticsService.performance(q);
      return res != null ? res : Collections.emptyMap();
    } catch (Exception e) {
      return Collections.emptyMap();
    }
  }

  /**
   * 渲染多语种待开赛或已结算赛事列表表格。
   *
   * @param sb HTML 字符串构建器
   * @param rows 赛事记录列表
   * @param lang 语种代码（en / zh / es / ja / ko / pt）
   * @param upcomingMode 是否为待开赛模式
   */
  private void appendMatchTable(
      StringBuilder sb, List<Map<String, Object>> rows, String lang, boolean upcomingMode) {
    boolean nonZh = !TianwenSeoI18n.isZh(lang);
    sb.append("<div class=\"table-wrap\"><table><thead><tr>");
    sb.append("<th>").append(esc(TianwenSeoI18n.tx(lang, "th.kickoff"))).append("</th>");
    sb.append("<th>").append(esc(TianwenSeoI18n.tx(lang, "th.league"))).append("</th>");
    sb.append("<th>").append(esc(TianwenSeoI18n.tx(lang, "th.fixture"))).append("</th>");
    sb.append("<th>").append(esc(TianwenSeoI18n.tx(lang, "th.aiScore"))).append("</th>");
    sb.append("<th>").append(esc(TianwenSeoI18n.tx(lang, "th.signal"))).append("</th>");
    sb.append("<th>").append(esc(TianwenSeoI18n.tx(lang, "th.report"))).append("</th>");
    sb.append("</tr></thead><tbody>");

    for (Map<String, Object> r : rows) {
      TianwenSportsDict.enrichBilingualFields(r);
      String id = str(r.get("id")).trim();
      String slug = def(r.get("seo_slug"), urlSeg(id));
      String detailHref = TianwenSeoI18n.localizePath(lang, "/match/" + urlSeg(slug));
      String home = nonZh ? def(r.get("home_team_en"), def(r.get("home_team"), "Home")) : def(r.get("home_team"), "-");
      String away = nonZh ? def(r.get("guest_team_en"), def(r.get("guest_team"), "Away")) : def(r.get("guest_team"), "-");
      String leagueTxt = nonZh ? def(r.get("league_name_en"), "League") : def(r.get("league_name"), "-");
      String score = def(r.get("actualScore"), def(r.get("actual_score"), ""));
      boolean locked = Boolean.TRUE.equals(r.get("locked"));
      String st = str(r.get("result_status"));
      String statusTxt = TianwenSeoI18n.translateStatus(st, lang);
      boolean isWin = Set.of("1", "4").contains(st);

      sb.append("<tr>");
      sb.append("<td class=\"mono\">").append(esc(shortTime(str(r.get("match_time"))))).append("</td>");
      sb.append("<td><span class=\"pill-soft\">")
          .append(esc(leagueTxt))
          .append("</span></td>");
      sb.append("<td><a class=\"fixture-link\" href=\"")
          .append(esc(detailHref))
          .append("\"><strong>")
          .append(esc(home))
          .append("</strong> ")
          .append(!score.isEmpty() && !"-".equals(score) ? "<span class=\"score-inline\">" + esc(score) + "</span>" : "vs")
          .append(" <strong>")
          .append(esc(away))
          .append("</strong></a></td>");
      sb.append("<td><span class=\"score-badge\">")
          .append(esc(formatDecimal(r.get("rate"), 1)))
          .append("</span></td>");
      if (upcomingMode || locked) {
        sb.append("<td><span class=\"locked-tag\">")
            .append(esc(TianwenSeoI18n.tx(lang, "cell.protected")))
            .append("</span></td>");
      } else {
        String rawDir = def(r.get("direction"), def(r.get("recommend"), ""));
        String dir = TianwenSportsDict.translateDirection(rawDir, "", nonZh);
        sb.append("<td><span class=\"")
            .append(isWin ? "win-tag" : "settled-tag")
            .append("\">")
            .append(esc(statusTxt))
            .append(dir.isEmpty() || "-".equals(dir) ? "" : " · " + esc(dir))
            .append("</span></td>");
      }
      sb.append("<td><a class=\"link-btn\" href=\"")
          .append(esc(detailHref))
          .append("\">")
          .append(esc(TianwenSeoI18n.tx(lang, "cell.viewReport")))
          .append("</a></td>");
      sb.append("</tr>");
    }
    sb.append("</tbody></table></div>");
  }

  /**
   * 根据当前 SEO 页面语种、栏目分类或赛事编号，生成真人访客直达新版红金 H5 的站内相对路径。
   *
   * @param rawLang 语种代码（en / zh / es / ja / ko / pt）
   * @param category 聚合栏目分类（football、basketball、record 或 all）
   * @param matchId 单场赛事编号；非空时优先跳转至该场次详情页
   * @return 以 {@code /} 开头的站内相对目标地址
   */
  private String buildHumanAppUrl(String rawLang, String category, String matchId) {
    String langPrefix = "/?lang=" + TianwenSeoI18n.normalize(rawLang);
    if (matchId != null && !matchId.trim().isEmpty()) {
      return langPrefix + "#/pages/detail/index?id=" + urlSeg(matchId.trim());
    }
    if ("football".equals(category)) {
      return langPrefix + "&sport=football#/pages/recommend/index";
    }
    if ("basketball".equals(category)) {
      return langPrefix + "&sport=basketball#/pages/recommend/index";
    }
    if ("record".equals(category)) {
      return langPrefix + "#/pages/stats/index";
    }
    return langPrefix + "#/pages/home/index";
  }

  /**
   * 包装公开 SEO 页面通用 HTML 框架，包含 6 语种 hreflang、6 国旗语言切换器、JSON-LD 及真人访客跳转脚本。
   *
   * @param rawLang 语种代码（en / zh / es / ja / ko / pt）
   * @param origin 站点协议与域名
   * @param enPath 对应的英文根相对路径（用于生成 6 语种互链与切换器链接）
   * @param title 页面标题
   * @param desc 页面描述
   * @param canonical 当前页规范 URL
   * @param jsonLd 结构化数据 JSON 字符串，可为空
   * @param mainHtml 主体内容 HTML
   * @param humanAppTarget 真人访客自动跳转目标，为 null 时不跳转
   * @param noindex 是否输出 noindex 标记
   * @return 完整 HTML 文档字符串
   */
  private String wrapLayout(
      String rawLang,
      String origin,
      String enPath,
      String title,
      String desc,
      String canonical,
      String jsonLd,
      String mainHtml,
      String humanAppTarget,
      boolean noindex) {
    TianwenSeoI18n.LangSpec spec = TianwenSeoI18n.spec(rawLang);
    String lang = spec.code();
    StringBuilder sb = new StringBuilder(32768);
    sb.append("<!DOCTYPE html>\n<html lang=\"").append(spec.htmlLang()).append("\">\n<head>\n");
    sb.append("  <meta charset=\"UTF-8\">\n");
    sb.append("  <meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0\">\n");
    sb.append("  <title>").append(esc(title)).append("</title>\n");
    sb.append("  <meta name=\"description\" content=\"").append(esc(desc)).append("\">\n");
    if (noindex) {
      sb.append("  <meta name=\"robots\" content=\"noindex, follow\">\n");
    }
    sb.append("  <link rel=\"canonical\" href=\"").append(esc(canonical)).append("\">\n");
    TianwenSeoI18n.appendHreflangLinks(sb, origin, enPath);
    sb.append("  <meta property=\"og:type\" content=\"website\">\n");
    sb.append("  <meta property=\"og:site_name\" content=\"Tianwen Sports · KitSpry\">\n");
    sb.append("  <meta property=\"og:title\" content=\"").append(esc(title)).append("\">\n");
    sb.append("  <meta property=\"og:description\" content=\"").append(esc(desc)).append("\">\n");
    sb.append("  <meta property=\"og:url\" content=\"").append(esc(canonical)).append("\">\n");
    sb.append("  <meta property=\"og:image\" content=\"https://kitspry.com/assets/luminous/sports-1.jpg\">\n");
    sb.append("  <meta name=\"twitter:card\" content=\"summary_large_image\">\n");
    sb.append("  <meta name=\"twitter:image\" content=\"https://kitspry.com/assets/luminous/sports-1.jpg\">\n");
    if (jsonLd != null && !jsonLd.isEmpty()) {
      sb.append("  <script type=\"application/ld+json\">").append(jsonLd).append("</script>\n");
    }
    if (humanAppTarget != null && humanAppTarget.startsWith("/")) {
      String safeTarget = jsSingleQuoteEsc(humanAppTarget);
      sb.append("  <script>(function(){try{var q=window.location.search||'';if(/[?&](seo|noredirect)=1\\b/i.test(q))return;var ua=navigator.userAgent||'';var isBot=/bot|crawl|spider|slurp|bingpreview|mediapartners|adsbot|apis-google|googleother|google-extended|google-inspectiontool|storebot-google|gptbot|chatgpt|oai-searchbot|perplexity|claudebot|anthropic|applebot|duckduckbot|yandex|baiduspider|bytespider|facebookexternalhit|facebot|twitterbot|telegrambot|discordbot|linkedinbot|whatsapp|slackbot|pinterest|embedly|quora|headlesschrome|lighthouse/i.test(ua);if(!isBot){window.location.replace('")
          .append(safeTarget)
          .append("');}}catch(e){}})();</script>\n");
    }
    sb.append("  <link rel=\"icon\" href=\"/favicon.ico?v=20261204e\" />\n");
    sb.append("  <style>").append(SEO_CSS).append("</style>\n");
    sb.append("</head>\n<body>\n");
    sb.append("  <header class=\"topbar\"><div class=\"wrap nav\">");
    sb.append("    <div class=\"brand-group\">");
    sb.append("      <a class=\"brand\" href=\"").append(TianwenSeoI18n.localizePath(lang, "/predictions/")).append("\">");
    sb.append("        <img class=\"logo\" src=\"/static/brand/logo-icon.png?v=20261204e\" alt=\"TW\" /><span>").append(esc(TianwenSeoI18n.tx(lang, "brand.name"))).append("</span>");
    sb.append("      </a>");
    sb.append("      <a class=\"suite-tag\" href=\"").append(PARENT_BRAND_URL).append(TianwenSeoI18n.brandPathPrefix(lang)).append("\">by KitSpry</a>");
    sb.append("    </div>");
    sb.append("    <nav class=\"nav-links\">");
    sb.append("      <a class=\"pill-link\" href=\"").append(TianwenSeoI18n.localizePath(lang, "/predictions/methodology/")).append("\">")
        .append(esc(TianwenSeoI18n.tx(lang, "nav.methodology"))).append("</a>");
    sb.append("      <a class=\"pill-link\" href=\"/?lang=").append(lang).append("\">")
        .append(esc(TianwenSeoI18n.tx(lang, "nav.app"))).append("</a>");
    sb.append("      <a class=\"pill-link\" href=\"").append(PARENT_BRAND_URL).append(TianwenSeoI18n.brandPathPrefix(lang)).append("\">")
        .append(esc(TianwenSeoI18n.tx(lang, "nav.suite"))).append("</a>");
    TianwenSeoI18n.appendLangSwitcher(sb, lang, origin, enPath);
    sb.append("    </nav>");
    sb.append("  </div></header>\n");
    sb.append("  <main>").append(mainHtml).append("</main>\n");
    sb.append("  <footer class=\"footer\"><div class=\"wrap\">");
    sb.append("    <p class=\"disclaimer\">")
        .append(esc(TianwenSeoI18n.tx(lang, "footer.disclaimer")))
        .append("</p>");
    sb.append("    <div class=\"footer-row\">");
    sb.append("      <span>© ").append(LocalDate.now(SHANGHAI_ZONE).getYear()).append(" Tianwen Sports · Part of <a href=\"")
        .append(PARENT_BRAND_URL).append("\" style=\"color:#2563eb;font-weight:600\">KitSpry Cloud</a></span>");
    sb.append("      <span><a href=\"/sitemap.xml\">Sitemap</a> · <a href=\"")
        .append(TianwenSeoI18n.localizePath(lang, "/predictions/methodology/"))
        .append("\">")
        .append(esc(TianwenSeoI18n.tx(lang, "nav.methodology")))
        .append("</a> · <a href=\"").append(PARENT_BRAND_URL).append("/#contact\">")
        .append(esc(TianwenSeoI18n.tx(lang, "footer.contact")))
        .append("</a></span>");
    sb.append("    </div>");
    sb.append("  </div></footer>\n");
    sb.append("  <script>\n")
        .append("    window.TongYuSettings = {\n")
        .append("      endpoint: '").append(CHAT_ENDPOINT).append("',\n")
        .append("      inboxKey: '").append(CHAT_INBOX_KEY).append("',\n")
        .append("      title: '").append(jsSingleQuoteEsc(TianwenSeoI18n.tx(lang, "chat.title"))).append("',\n")
        .append("      subtitle: '").append(jsSingleQuoteEsc(TianwenSeoI18n.tx(lang, "chat.subtitle"))).append("',\n")
        .append("      primaryColor: '#E51C23',\n")
        .append("      logoUrl: '").append(origin).append("/static/brand/logo-icon.png?v=20261204f',\n")
        .append("      avatarUrl: '").append(origin).append("/static/brand/mascot-sports-anim.webp?v=20261204f',\n")
        .append("      customCss: '@media (min-width: 481px){.rd-panel:not(.is-embedded){bottom:106px;height:min(620px,calc(100dvh - 126px))}}.rd-header{gap:8px;padding:13px 14px}.rd-header-main{flex:1;min-width:0;gap:10px}.rd-header-main>.rd-avatar{width:38px;height:38px;border-radius:50%;background:rgba(255,255,255,0.95);border:1.5px solid rgba(255,255,255,0.6);overflow:hidden;padding:2px}.rd-empty .rd-avatar.lg{width:48px;height:48px;border-radius:14px;background:#F4F2FF;border:1px solid #E2E7FF;overflow:hidden;padding:2px}.rd-avatar.sm{background:#F4F2FF;border:1px solid #E2E7FF;overflow:hidden;padding:1px}.rd-brand-img{width:100%;height:100%;object-fit:contain;border-radius:inherit}',\n")
        .append("      launcher: 'none',\n")
        .append("      locale: '").append(spec.chatLocale()).append("'\n")
        .append("    };\n")
        .append("    window.openKitSpryChat = function() {\n")
        .append("      try {\n")
        .append("        if (window.KitSpryPulse && typeof window.KitSpryPulse.track === 'function') {\n")
        .append("          window.KitSpryPulse.track('consult_open', 'Tianwen Support', '").append(CHAT_ENDPOINT).append("');\n")
        .append("        }\n")
        .append("      } catch (e) {}\n")
        .append("      if (window.TongYu && (window.TongYu.widget || typeof window.TongYu.mount === 'function')) {\n")
        .append("        var w = window.TongYu.widget || window.TongYu.mount(window.TongYuSettings || {});\n")
        .append("        if (w && typeof w.toggle === 'function') { w.toggle(); return; }\n")
        .append("        if (w && typeof w.open === 'function') { w.open(); }\n")
        .append("      }\n")
        .append("    };\n")
        .append("    (function(){function m(){if(!document.body||document.getElementById('tw-sports-fab'))return;")
        .append("var st=document.createElement('style');st.textContent='#tw-sports-fab{position:fixed;right:20px;bottom:20px;z-index:9990;width:84px;height:84px;touch-action:none;user-select:none;-webkit-user-select:none}#tw-sports-fab .tw-fab-btn{position:relative;width:84px;height:84px;padding:0;border:0;background:transparent;cursor:grab;display:inline-flex;align-items:center;justify-content:center;outline:none;touch-action:none;-webkit-tap-highlight-color:transparent}#tw-sports-fab.is-dragging .tw-fab-btn{cursor:grabbing}#tw-sports-fab .tw-fab-roam{position:relative;width:84px;height:84px;display:inline-flex;align-items:center;justify-content:center;animation:twMascotRoam 6.4s ease-in-out infinite;will-change:transform}#tw-sports-fab.is-dragging .tw-fab-roam{animation-play-state:paused}#tw-sports-fab .tw-fab-aura{position:absolute;bottom:0;left:50%;width:52px;height:14px;transform:translateX(-50%);border-radius:999px;pointer-events:none;background:radial-gradient(ellipse at center,rgba(229,28,35,.46) 0%,rgba(245,158,11,.24) 55%,transparent 78%);filter:blur(4px);animation:twAuraPulse 3s ease-in-out infinite}#tw-sports-fab .tw-fab-img{width:82px;height:86px;object-fit:contain;display:block;position:relative;z-index:2;filter:drop-shadow(0 10px 16px rgba(229,28,35,.32));transform:rotate(var(--ks-tilt,0deg));transition:transform .16s ease-out,filter .22s ease;pointer-events:none;-webkit-user-drag:none}#tw-sports-fab:hover:not(.is-dragging) .tw-fab-img{transform:scale(1.07) rotate(-2deg);filter:drop-shadow(0 14px 22px rgba(229,28,35,.46))}#tw-sports-fab .tw-fab-btn:active .tw-fab-img{transform:scale(.96) rotate(var(--ks-tilt,0deg))}@keyframes twMascotRoam{0%,100%{transform:translate3d(0,0,0) rotate(0deg)}25%{transform:translate3d(5px,-7px,0) rotate(-2deg)}50%{transform:translate3d(0,-2px,0) rotate(1.5deg)}75%{transform:translate3d(-5px,-8px,0) rotate(2deg)}}@keyframes twAuraPulse{0%,100%{transform:translateX(-50%) scale(1);opacity:.78}50%{transform:translateX(-50%) scale(.84);opacity:.42}}@media(max-width:640px){#tw-sports-fab{right:14px;bottom:14px;width:68px;height:68px}#tw-sports-fab .tw-fab-btn,#tw-sports-fab .tw-fab-roam{width:68px;height:68px}#tw-sports-fab .tw-fab-img{width:66px;height:70px}#tw-sports-fab .tw-fab-aura{width:42px;height:11px}}';document.head.appendChild(st);")
        .append("var w=document.createElement('div');w.id='tw-sports-fab';w.innerHTML='<button type=\"button\" class=\"tw-fab-btn\" aria-label=\"Tianwen AI Support\"><span class=\"tw-fab-roam\"><span class=\"tw-fab-aura\" aria-hidden=\"true\"></span><img class=\"tw-fab-img\" src=\"/static/brand/mascot-sports-anim.webp?v=20261204f\" alt=\"\" width=\"82\" height=\"86\" draggable=\"false\"></span></button>';document.body.appendChild(w);")
        .append("var b=w.querySelector('.tw-fab-btn'),d=false,mv=false,sx=0,sy=0,ol=0,ot=0,lx=0,p=10,k='tw_mascot_pos_v2';")
        .append("function ap(l,t){var r=w.getBoundingClientRect(),ww=r.width||84,hh=r.height||84,mx=Math.max(p,window.innerWidth-ww-p),my=Math.max(p,window.innerHeight-hh-p),x=Math.min(Math.max(p,l),mx),y=Math.min(Math.max(p,t),my);w.style.left=Math.round(x)+'px';w.style.top=Math.round(y)+'px';w.style.right='auto';w.style.bottom='auto';return{left:x,top:y};}")
        .append("try{var sv=JSON.parse(localStorage.getItem(k)||'null');if(sv&&Number.isFinite(sv.left)&&Number.isFinite(sv.top))requestAnimationFrame(function(){ap(sv.left,sv.top);});}catch(e){}")
        .append("b.addEventListener('pointerdown',function(e){if(e.button!==0&&e.pointerType==='mouse')return;var r=w.getBoundingClientRect();d=true;mv=false;sx=e.clientX;sy=e.clientY;lx=e.clientX;ol=r.left;ot=r.top;w.style.transition='none';if(b.setPointerCapture)b.setPointerCapture(e.pointerId);});")
        .append("b.addEventListener('pointermove',function(e){if(!d)return;var dx=e.clientX-sx,dy=e.clientY-sy;if(!mv&&Math.hypot(dx,dy)<6)return;mv=true;w.classList.add('is-dragging');var vx=e.clientX-lx;lx=e.clientX;w.style.setProperty('--ks-tilt',Math.max(-14,Math.min(14,vx*1.1)).toFixed(1)+'deg');ap(ol+dx,ot+dy);});")
        .append("function ed(e){if(!d)return;d=false;w.classList.remove('is-dragging');w.style.setProperty('--ks-tilt','0deg');try{if(b.hasPointerCapture&&b.hasPointerCapture(e.pointerId))b.releasePointerCapture(e.pointerId);}catch(err){}if(!mv)return;var r=w.getBoundingClientRect(),tl=r.left,mx=Math.max(p,window.innerWidth-r.width-p);if(r.left<28)tl=12;else if(window.innerWidth-r.right<28)tl=mx;w.style.transition='left .22s ease-out,top .22s ease-out';var ps=ap(tl,r.top);try{localStorage.setItem(k,JSON.stringify(ps));}catch(err){}b.dataset.skipClick='1';setTimeout(function(){delete b.dataset.skipClick;},140);}")
        .append("b.addEventListener('pointerup',ed);b.addEventListener('pointercancel',ed);window.addEventListener('resize',function(){if(w.style.left){var r=w.getBoundingClientRect();ap(r.left,r.top);}});")
        .append("b.addEventListener('click',function(){if(b.dataset.skipClick==='1')return;if(typeof window.openKitSpryChat==='function')window.openKitSpryChat();});}")
        .append("if(document.readyState==='loading')document.addEventListener('DOMContentLoaded',m,{once:true});else m();})();\n")
        .append("    document.addEventListener('click', function(ev) {\n")
        .append("      document.querySelectorAll('details[data-lang-dd][open]').forEach(function(dd) { if (!dd.contains(ev.target)) dd.removeAttribute('open'); });\n")
        .append("    });\n")
        .append("    document.addEventListener('keydown', function(ev) {\n")
        .append("      if (ev.key === 'Escape') { document.querySelectorAll('details[data-lang-dd][open]').forEach(function(dd) { dd.removeAttribute('open'); }); }\n")
        .append("    });\n")
        .append("  </script>\n");
    appendPulseTrackerScript(sb, lang);
    sb.append("  <script src=\"").append(CHAT_ENDPOINT).append("/widget.js?v=20261204f\" async></script>\n");
    sb.append("</body>\n</html>");
    return sb.toString();
  }

  /**
   * 向公开 SEO 页面接入全局轻量级 Pulse SDK（{@code https://kitspry.com/api/pulse/sdk.js}），
   * 并附带同域登录身份同步与商业按钮语义点击钩子（不重复触发 page_view、心跳与离页上报）。
   *
   * @param sb 页面 HTML 构建器
   * @param lang 标准化语种代码（en / zh / es / ja / ko / pt）
   */
  private static void appendPulseTrackerScript(StringBuilder sb, String lang) {
    sb.append("  <script src=\"https://kitspry.com/api/pulse/sdk.js\" defer></script>\n");
    sb.append("  <script>\n")
        .append("    /* KitSpryPulse identity bridge & semantic CTA hooks */\n")
        .append("    (function() {\n")
        .append("      try {\n")
        .append("        function syncIdentityOnce() {\n")
        .append("          if (!window.KitSpryPulse || typeof window.KitSpryPulse.setIdentity !== 'function') return false;\n")
        .append("          try {\n")
        .append("            var raw = localStorage.getItem('tianwen_user');\n")
        .append("            if (!raw) return true;\n")
        .append("            var parsed = JSON.parse(raw);\n")
        .append("            var u = (parsed && parsed.data && typeof parsed.data === 'object') ? parsed.data : parsed;\n")
        .append("            if (!u || typeof u !== 'object') return true;\n")
        .append("            var uid = u.id != null ? String(u.id).slice(0, 64) : '';\n")
        .append("            var acct = String(u.phone || u.nickname || '').trim().slice(0, 64);\n")
        .append("            if (uid || acct) window.KitSpryPulse.setIdentity(uid, acct);\n")
        .append("          } catch (_) {}\n")
        .append("          return true;\n")
        .append("        }\n")
        .append("        if (!syncIdentityOnce()) {\n")
        .append("          var tries = 0;\n")
        .append("          var timer = setInterval(function() {\n")
        .append("            tries += 1;\n")
        .append("            if (syncIdentityOnce() || tries >= 25) clearInterval(timer);\n")
        .append("          }, 200);\n")
        .append("        }\n")
        .append("        document.addEventListener('click', function(ev) {\n")
        .append("          var a = ev.target && ev.target.closest ? ev.target.closest('a') : null;\n")
        .append("          if (!a || !window.KitSpryPulse || typeof window.KitSpryPulse.track !== 'function') return;\n")
        .append("          var href = a.getAttribute('href') || '';\n")
        .append("          var txt = (a.textContent || '').replace(/\\s+/g, ' ').trim().slice(0, 80);\n")
        .append("          if (/(?:merchant\\.spaceiax\\.com|spaceiax\\.com\\/(?:pay\\/|checkout\\/|dashboard))/i.test(href)) {\n")
        .append("            window.KitSpryPulse.track('checkout_click', txt || href, href);\n")
        .append("            return;\n")
        .append("          }\n")
        .append("          if (a.classList && (a.classList.contains('btn-primary') || a.classList.contains('btn-outline') || a.classList.contains('fixture-link') || a.classList.contains('link-btn') || /kitspry\\.com|spaceiax\\.com/i.test(href))) {\n")
        .append("            window.KitSpryPulse.track('cta_click', txt || href, href, { lang: '")
        .append(jsSingleQuoteEsc(lang))
        .append("' });\n")
        .append("          }\n")
        .append("        });\n")
        .append("      } catch (_) {}\n")
        .append("    })();\n")
        .append("  </script>\n");
  }

  /**
   * 返回 6 语种非阻塞页脚隐私与统计说明文本，确保非中文页面不混入中文字符。
   *
   * @param lang 标准化语种代码（en / zh / es / ja / ko / pt）
   * @return 对应语种的隐私与统计说明
   */
  private static String privacyNotice(String lang) {
    return switch (TianwenSeoI18n.normalize(lang)) {
      case "zh" ->
          "隐私与统计说明：本站仅使用必要的第一方存储与聚合访问统计保障服务稳定，不弹出遮挡弹窗，登录、支付及个人中心页面均不启用录屏。";
      case "es" ->
          "Privacidad y analítica: Este sitio utiliza almacenamiento propio y métricas agregadas para rendimiento y seguridad, sin banners invasivos ni grabación en rutas sensibles.";
      case "ja" ->
          "プライバシーと計測：本サイトは安定運用と不正防止のためファーストパーティ計測のみを使用し、画面を遮るバナー表示や機微ページでの記録を行いません。";
      case "ko" ->
          "개인정보 및 분석 안내: 본 사이트는 서비스 안정성과 보안 유지를 위해 자사 집계 분석만 사용하며, 가리는 배너를 띄우지 않고 민감한 경로의 녹화를 비활성화합니다.";
      case "pt" ->
          "Privacidade e métricas: Este site usa armazenamento primário e análises agregadas para desempenho e segurança, sem banners intrusivos e sem gravação em rotas sensíveis.";
      default ->
          "Privacy & Analytics: Essential first-party storage and aggregated analytics are used for service reliability and abuse prevention; sensitive account pages exclude session replay.";
    };
  }

  private static final String SEO_CSS =
      ":root{--ink:#0f172a;--ink2:#334155;--muted:#64748b;--line:#e2e8f0;--bg:#f5f8fc;--card:#ffffff;--blue:#2563eb;--blue-dark:#1d4ed8;--green:#059669;--green-bg:#ecfdf5;--amber:#b45309;--amber-bg:#fffbeb;font-family:-apple-system,BlinkMacSystemFont,'Inter','PingFang SC','Microsoft YaHei',sans-serif;color-scheme:light}"
          + "*{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--ink);line-height:1.65;-webkit-font-smoothing:antialiased}a{color:inherit;text-decoration:none}"
          + ".wrap{width:min(1120px,100% - 36px);margin:0 auto}"
          + ".topbar{position:sticky;top:0;z-index:30;background:rgba(255,255,255,.94);backdrop-filter:blur(12px);border-bottom:1px solid var(--line)}"
          + ".nav{display:flex;flex-wrap:wrap;align-items:center;justify-content:space-between;gap:12px;min-height:64px;padding:8px 0}"
          + ".brand-group{display:flex;align-items:center;gap:10px}.brand{display:inline-flex;align-items:center;gap:9px;font-weight:800;font-size:18px}"
          + ".logo{display:block;width:32px;height:32px;border-radius:9px;object-fit:cover}"
          + ".suite-tag{font-size:12px;font-weight:600;padding:3px 9px;border-radius:999px;background:#eff6ff;color:#1d4ed8}"
          + ".nav-links{display:flex;flex-wrap:wrap;gap:8px;align-items:center}"
          + ".pill-link{padding:5px 12px;border-radius:999px;border:1px solid var(--line);background:#fff;font-size:13px;font-weight:600;color:var(--ink2)}"
          + ".pill-link.active,.pill-link:hover{border-color:var(--blue);color:var(--blue);background:#eff6ff}"
          + ".ks-lang-dd{position:relative;display:inline-flex;align-items:center}"
          + ".ks-lang-trigger{list-style:none;outline:none;display:inline-flex;align-items:center;gap:8px;height:34px;padding:0 11px 0 9px;border-radius:999px;background:#fff;border:1px solid #e2e7ff;color:#131b2e;font-size:13px;font-weight:600;line-height:1;cursor:pointer;user-select:none;box-shadow:0 2px 8px rgba(19,27,46,.05);transition:border-color .18s,box-shadow .18s,background .18s;white-space:nowrap}"
          + ".ks-lang-trigger::-webkit-details-marker{display:none}"
          + ".ks-lang-trigger:hover{border-color:#a5b4fc;background:#faf8ff;box-shadow:0 4px 12px rgba(99,91,255,.10)}"
          + ".ks-lang-trigger:focus,.ks-lang-trigger:focus-visible{outline:none}"
          + ".ks-lang-dd[open] .ks-lang-trigger,.ks-lang-trigger:focus-visible{border-color:#635bff;background:#fff;box-shadow:0 0 0 3px rgba(99,91,255,.14)}"
          + ".ks-lang-flag{width:20px;height:15px;border-radius:3px;flex-shrink:0;display:block;box-shadow:0 0 0 1px rgba(15,23,42,.12),0 1px 2px rgba(15,23,42,.08)}"
          + ".ks-lang-chev{width:13px;height:13px;color:#64748b;transition:transform .2s,color .2s;flex-shrink:0}"
          + ".ks-lang-dd[open] .ks-lang-chev{transform:rotate(180deg);color:#635bff}"
          + ".ks-lang-menu{position:absolute;top:calc(100% + 10px);right:0;z-index:80;min-width:240px;width:max-content;padding:6px;border-radius:14px;background:#fff;border:1px solid #e2e7ff;box-shadow:0 16px 40px -8px rgba(19,27,46,.14),0 4px 12px rgba(99,91,255,.06);display:flex;flex-direction:column;gap:4px}"
          + ".ks-lang-item{display:flex;align-items:center;justify-content:space-between;gap:12px;min-height:38px;padding:8px 12px;border-radius:10px;color:#131b2e;font-size:13.5px;font-weight:500;line-height:1.25;text-decoration:none;white-space:nowrap;box-shadow:none;transform:none;outline:none;transition:background .15s,color .15s}"
          + ".ks-lang-item:hover{background:#f4f5ff;color:#131b2e;text-decoration:none;box-shadow:none}"
          + ".ks-lang-item.is-active,.ks-lang-item.is-active:hover{background:#eef0ff;color:#5347ee;font-weight:700}"
          + ".ks-lang-left{display:inline-flex;align-items:center;gap:9px;min-width:0;white-space:nowrap;flex-shrink:0}"
          + ".ks-lang-left span{white-space:nowrap;flex-shrink:0}"
          + ".ks-lang-code{font-size:11.5px;font-weight:500;color:#94a3b8;white-space:nowrap;flex-shrink:0}.ks-lang-item.is-active .ks-lang-code{color:#635bff}"
          + ".ks-lang-check{width:15px;height:15px;color:#635bff;flex-shrink:0}"
          + ".hero{padding:48px 0 36px;background:radial-gradient(640px 280px at 85% 10%,rgba(37,99,235,.09),transparent 70%),linear-gradient(180deg,#ffffff,#f5f8fc)}"
          + ".breadcrumb{display:flex;gap:8px;font-size:13px;color:var(--muted);margin-bottom:14px}.breadcrumb a{color:var(--blue);font-weight:600}"
          + ".badge{display:inline-block;padding:5px 13px;border-radius:999px;background:#eff6ff;color:#1d4ed8;font-size:12.5px;font-weight:700}"
          + "h1{font-size:clamp(26px,3.6vw,42px);line-height:1.2;margin:14px 0 0;letter-spacing:-.02em}"
          + "h2{font-size:clamp(20px,2.4vw,28px);margin:0 0 18px;letter-spacing:-.01em}"
          + "h3{font-size:18px;margin:0 0 10px}"
          + ".lead{max-width:780px;margin:12px 0 0;font-size:16px;color:var(--ink2)}"
          + ".cta-row{display:flex;flex-wrap:wrap;gap:12px;margin-top:22px}"
          + ".btn{display:inline-flex;align-items:center;justify-content:center;min-height:44px;padding:0 22px;border-radius:999px;font-weight:700;font-size:14px;cursor:pointer;border:none}"
          + ".btn-primary{background:linear-gradient(135deg,#2563eb,#1d4ed8);color:#fff;box-shadow:0 8px 20px rgba(37,99,235,.22)}"
          + ".btn-outline{background:#fff;border:1.5px solid #cbd5e1;color:var(--ink)}"
          + ".sub-tabs{display:flex;flex-wrap:wrap;gap:8px;margin-top:26px;padding-top:18px;border-top:1px solid var(--line)}"
          + ".tab-pill{padding:7px 15px;border-radius:999px;font-size:13.5px;font-weight:700;background:#fff;border:1px solid var(--line);color:var(--ink2)}"
          + ".tab-pill.on{background:var(--blue);border-color:var(--blue);color:#fff}"
          + ".sec{padding:44px 0}.sec.white{background:#fff;border-top:1px solid var(--line);border-bottom:1px solid var(--line)}"
          + ".kpi-grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(200px,1fr));gap:16px}"
          + ".kpi-card{background:var(--bg);border:1px solid var(--line);border-radius:16px;padding:20px}"
          + ".kpi-val{font-size:28px;font-weight:800;color:var(--blue);font-variant-numeric:tabular-nums}"
          + ".kpi-lbl{font-size:13px;color:var(--muted);font-weight:600;margin-top:4px}"
          + ".table-wrap{background:#fff;border:1px solid var(--line);border-radius:16px;overflow-x:auto}"
          + "table{width:100%;border-collapse:collapse;text-align:left;font-size:14px}"
          + "th,td{padding:13px 15px;border-bottom:1px solid var(--line);vertical-align:middle}"
          + "th{background:#f8fafc;color:var(--muted);font-size:12px;text-transform:uppercase;letter-spacing:.03em;white-space:nowrap}"
          + "tr:last-child td{border-bottom:none}.mono{font-variant-numeric:tabular-nums;white-space:nowrap;color:var(--muted);font-size:13px}"
          + ".pill-soft{display:inline-block;padding:3px 10px;border-radius:999px;background:#eff6ff;color:#1d4ed8;font-size:12px;font-weight:700;white-space:nowrap}"
          + ".fixture-link:hover{color:var(--blue)}.score-inline{display:inline-block;padding:1px 8px;border-radius:6px;background:#0f172a;color:#fff;font-weight:800;font-size:12.5px;margin:0 4px}"
          + ".score-badge{display:inline-block;padding:3px 10px;border-radius:999px;background:linear-gradient(135deg,#2563eb,#1d4ed8);color:#fff;font-weight:800;font-size:12.5px}"
          + ".locked-tag{display:inline-block;padding:3px 10px;border-radius:8px;background:var(--amber-bg);color:var(--amber);font-size:12.5px;font-weight:700}"
          + ".win-tag{display:inline-block;padding:3px 10px;border-radius:8px;background:var(--green-bg);color:var(--green);font-size:12.5px;font-weight:700}"
          + ".settled-tag{display:inline-block;padding:3px 10px;border-radius:8px;background:#f1f5f9;color:#475569;font-size:12.5px;font-weight:600}"
          + ".link-btn{color:var(--blue);font-weight:700;font-size:13px;white-space:nowrap}"
          + ".match-box{margin-top:24px;background:#fff;border:1px solid var(--line);border-radius:20px;padding:26px;display:flex;align-items:center;justify-content:space-around;gap:16px;box-shadow:0 8px 24px rgba(15,23,42,.05)}"
          + ".team-block{text-align:center;flex:1}.team-avatar{width:52px;height:52px;border-radius:15px;background:linear-gradient(135deg,#2563eb,#1e3a8a);color:#fff;font-weight:900;font-size:20px;display:grid;place-items:center;margin:0 auto 10px}"
          + ".team-avatar.away{background:linear-gradient(135deg,#334155,#0f172a)}.team-title{font-weight:800;font-size:17px}.team-sub{font-size:12px;color:var(--muted)}"
          + ".vs-block{text-align:center}.final-score{font-size:32px;font-weight:900;letter-spacing:1px}.vs-pill{font-size:20px;font-weight:900;color:#94a3b8}"
          + ".ai-score-pill{margin-top:6px;display:inline-block;padding:4px 12px;border-radius:999px;background:#eff6ff;color:#1d4ed8;font-weight:800;font-size:12.5px}"
          + ".lock-panel{background:linear-gradient(180deg,#fffdf7,#fffbeb);border:1.5px solid #fde68a;border-radius:18px;padding:24px}"
          + ".signal-grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(220px,1fr));gap:14px}"
          + ".sig-box{background:var(--bg);border:1px solid var(--line);border-radius:14px;padding:16px}.sig-k{font-size:12.5px;color:var(--muted);font-weight:600}.sig-v{font-size:17px;font-weight:800;margin-top:4px}"
          + ".poisson-card{margin-top:24px;padding-top:24px;border-top:1px solid var(--line)}"
          + ".empty-card{background:#fff;border:1px solid var(--line);border-radius:16px;padding:28px;text-align:center;color:var(--muted)}"
          + ".b2b-card{background:linear-gradient(135deg,#ffffff,#eff6ff);border:1px solid #bfdbfe;border-radius:20px;padding:28px}"
          + ".footer{padding:32px 0;font-size:13px;color:var(--muted)}.disclaimer{margin:0 0 10px;padding-bottom:10px;border-bottom:1px solid var(--line);font-size:12.5px}"
          + ".privacy-note{margin:0 0 14px;font-size:12px;color:var(--muted)}"
          + ".footer-row{display:flex;flex-wrap:wrap;justify-content:space-between;gap:12px}";

  private static void appendTabLink(StringBuilder sb, String href, String text, boolean active) {
    sb.append("<a class=\"tab-pill")
        .append(active ? " on" : "")
        .append("\" href=\"")
        .append(href)
        .append("\">")
        .append(esc(text))
        .append("</a>");
  }

  private static void appendKpi(StringBuilder sb, String val, String label) {
    sb.append("<div class=\"kpi-card\"><div class=\"kpi-val\">")
        .append(esc(val))
        .append("</div><div class=\"kpi-lbl\">")
        .append(esc(label))
        .append("</div></div>");
  }

  private static void appendSignalItem(StringBuilder sb, String k, String v) {
    sb.append("<div class=\"sig-box\"><div class=\"sig-k\">")
        .append(esc(k))
        .append("</div><div class=\"sig-v\">")
        .append(esc(v))
        .append("</div></div>");
  }

  private static String resolveOrigin(HttpServletRequest req) {
    if (req != null) {
      String host = req.getHeader("X-Forwarded-Host");
      if (host == null || host.isBlank()) host = req.getHeader("Host");
      if (host != null && !host.isBlank()) {
        String cleanHost = host.split(",")[0].trim();
        if (cleanHost.contains("localhost") || cleanHost.startsWith("127.")) {
          return "http://" + cleanHost;
        }
      }
    }
    return DEFAULT_SITE_ORIGIN;
  }

  private static String extractDateOnly(String raw, String fallback) {
    if (raw != null && raw.length() >= 10 && raw.charAt(4) == '-' && raw.charAt(7) == '-') {
      return raw.substring(0, 10);
    }
    return fallback;
  }

  private static String shortTime(String raw) {
    if (raw == null || raw.isBlank()) return "-";
    String s = raw.trim();
    if (s.length() >= 16) return s.substring(5, 16);
    return s;
  }

  private static String firstChar(String s) {
    if (s == null || s.isBlank()) return "T";
    return s.trim().substring(0, 1);
  }

  private static String urlSeg(String s) {
    return java.net.URLEncoder.encode(s == null ? "" : s, StandardCharsets.UTF_8);
  }

  private static String safeEnText(Object o) {
    String s = str(o).trim();
    if (s.isEmpty() || TianwenSportsDict.containsCjk(s)) return "";
    return s;
  }

  private static String str(Object o) {
    return o == null ? "" : String.valueOf(o);
  }

  private static String def(Object o, String d) {
    String s = str(o).trim();
    return s.isEmpty() ? d : s;
  }

  private static int toInt(Object o) {
    try {
      return o == null ? 0 : (int) Math.round(Double.parseDouble(String.valueOf(o)));
    } catch (Exception e) {
      return 0;
    }
  }

  private static String formatDecimal(Object o, int scale) {
    try {
      if (o == null) return "-";
      double d = Double.parseDouble(String.valueOf(o));
      if (!Double.isFinite(d) || d <= 0) return "-";
      return String.format(Locale.US, "%." + scale + "f", d);
    } catch (Exception e) {
      return "-";
    }
  }

  private static String formatPercent(Object o) {
    try {
      if (o == null) return "-";
      double d = Double.parseDouble(String.valueOf(o));
      if (!Double.isFinite(d)) return "-";
      return String.format(Locale.US, "%.1f%%", d);
    } catch (Exception e) {
      return "-";
    }
  }

  private static String formatRatioPercent(Object o) {
    try {
      if (o == null) return "-";
      double d = Double.parseDouble(String.valueOf(o));
      if (!Double.isFinite(d)) return "-";
      if (d <= 1.0) d = d * 100.0;
      return String.format(Locale.US, "%.1f%%", d);
    } catch (Exception e) {
      return "-";
    }
  }

  private static String esc(String s) {
    if (s == null) return "";
    return s.replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&#39;");
  }

  /**
   * 构造单场赛事详情页的 Schema.org Article 结构化数据 JSON-LD。
   *
   * @param item 赛事明细数据
   * @param home 主队名称
   * @param away 客队名称
   * @param league 联赛名称
   * @param matchTime 开赛时间字符串
   * @param desc 页面描述
   * @param canonical 当前页规范 URL
   * @param origin 站点协议与域名
   * @param lang 语种代码
   * @return JSON-LD 字符串
   */
  private static String buildMatchJsonLd(
      Map<String, Object> item,
      String home,
      String away,
      String league,
      String matchTime,
      String desc,
      String canonical,
      String origin,
      String lang) {
    ZonedDateTime startZdt = parseMatchStartZdt(matchTime);
    String pubDate =
        startZdt != null
            ? startZdt.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
            : LocalDate.now(SHANGHAI_ZONE).toString();
    String orgUrl = origin + TianwenSeoI18n.localizePath(lang, "/predictions/");
    return "{\"@context\":\"https://schema.org\",\"@type\":\"Article\","
        + "\"headline\":\""
        + jsonEsc(home + " vs " + away + " — " + league)
        + "\",\"description\":\""
        + jsonEsc(desc)
        + "\",\"datePublished\":\""
        + jsonEsc(pubDate)
        + "\",\"dateModified\":\""
        + jsonEsc(pubDate)
        + "\",\"image\":[\"https://kitspry.com/assets/luminous/sports-1.jpg\"],"
        + "\"author\":{\"@type\":\"Organization\",\"name\":\"Tianwen Sports AI\",\"alternateName\":[\"天问体育\",\"天问体育 AI\",\"Tianwen Sports\"],\"url\":\""
        + jsonEsc(orgUrl)
        + "\",\"sameAs\":[\"https://kitspry.com/sports-ai/\",\"https://kitspry.com/zh/sports-ai/\",\"https://t.me/KitSpryCloud\"]},\"publisher\":{\"@type\":\"Organization\",\"name\":\"Tianwen Sports AI\",\"alternateName\":[\"天问体育\",\"天问体育 AI\"],\"url\":\""
        + jsonEsc(orgUrl)
        + "\"},\"mainEntityOfPage\":\""
        + jsonEsc(canonical)
        + "\"}";
  }

  private static ZonedDateTime parseMatchStartZdt(String raw) {
    if (raw == null) return null;
    String s = raw.trim();
    if (s.isEmpty() || "-".equals(s)) return null;
    try {
      return OffsetDateTime.parse(s).atZoneSameInstant(SHANGHAI_ZONE);
    } catch (Exception ignored) {
    }
    List<DateTimeFormatter> dtFormats =
        List.of(
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"),
            DateTimeFormatter.ISO_LOCAL_DATE_TIME,
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm"));
    for (DateTimeFormatter fmt : dtFormats) {
      try {
        return LocalDateTime.parse(s, fmt).atZone(SHANGHAI_ZONE);
      } catch (Exception ignored) {
      }
    }
    try {
      return LocalDate.parse(s, DateTimeFormatter.ISO_LOCAL_DATE)
          .atTime(12, 0)
          .atZone(SHANGHAI_ZONE);
    } catch (Exception ignored) {
    }
    return null;
  }

  private static String jsonEsc(String s) {
    if (s == null) return "";
    return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ").replace("\r", "");
  }

  /**
   * 对嵌入单引号 JavaScript 字符串字面量的站内路径进行安全转义。
   *
   * @param s 原始路径字符串
   * @return 转义反斜杠、单引号及换行符后的安全字符串
   */
  private static String jsSingleQuoteEsc(String s) {
    if (s == null) return "";
    return s.replace("\\", "\\\\")
        .replace("'", "\\'")
        .replace("<", "\\x3c")
        .replace("\n", "")
        .replace("\r", "");
  }
}
