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
 * 天问体育公开 SEO 直出控制器（双语常青联赛/球类聚合页 + 单场赛事分析与完场复盘页 + Sitemap + Robots）。
 *
 * <p>直接复用现有 Service 缓存，未开赛场次自动保持锁定不泄露付费方向，已结算完场场次公开真实复盘数据供搜索引擎收录。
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

  @GetMapping(
      value = {"/robots.txt", "/api/h5/seo/robots.txt"},
      produces = "text/plain;charset=UTF-8")
  public ResponseEntity<String> robotsTxt(HttpServletRequest req) {
    String origin = resolveOrigin(req);
    String body =
        "User-agent: *\n"
            + "Allow: /\n"
            + "Allow: /predictions/\n"
            + "Allow: /zh/predictions/\n"
            + "Allow: /methodology/\n"
            + "Allow: /zh/methodology/\n"
            + "Allow: /match/\n"
            + "Allow: /zh/match/\n"
            + "Disallow: /api/h5/admin/\n"
            + "Disallow: /api/h5/pay/\n"
            + "Disallow: /api/h5/orders\n\n"
            + "Sitemap: "
            + origin
            + "/sitemap.xml\n";
    return ResponseEntity.ok()
        .cacheControl(CacheControl.maxAge(java.time.Duration.ofHours(2)).cachePublic())
        .body(body);
  }

  @GetMapping(
      value = {"/sitemap.xml", "/api/h5/seo/sitemap.xml"},
      produces = "application/xml;charset=UTF-8")
  public ResponseEntity<String> sitemapXml(HttpServletRequest req) {
    String origin = resolveOrigin(req);
    String today = LocalDate.now(SHANGHAI_ZONE).toString();

    List<String[]> hubs = new ArrayList<>();
    hubs.add(new String[] {"/predictions/", "/zh/predictions/", "1.0", "hourly"});
    hubs.add(new String[] {"/predictions/football/", "/zh/predictions/football/", "0.9", "hourly"});
    hubs.add(new String[] {"/predictions/basketball/", "/zh/predictions/basketball/", "0.9", "hourly"});
    hubs.add(new String[] {"/predictions/track-record/", "/zh/predictions/track-record/", "0.8", "daily"});
    hubs.add(new String[] {"/predictions/methodology/", "/zh/predictions/methodology/", "0.8", "weekly"});
    for (LeagueHubSpec leagueHub : TianwenSportsDict.getLeagueHubs()) {
      hubs.add(
          new String[] {
            "/predictions/" + leagueHub.slug() + "/",
            "/zh/predictions/" + leagueHub.slug() + "/",
            "0.85",
            "hourly"
          });
    }

    StringBuilder sb = new StringBuilder(16384);
    sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
    sb.append("<urlset xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\"\n");
    sb.append("        xmlns:xhtml=\"http://www.w3.org/1999/xhtml\">\n");

    for (String[] h : hubs) {
      appendBilingualUrl(sb, origin, h[0], h[1], today, h[3], h[2]);
      appendBilingualUrl(sb, origin, h[1], h[0], today, h[3], h[2]);
    }

    List<Map<String, Object>> recent = collectIndexableMatches("all", 80);
    Set<String> seenIds = new LinkedHashSet<>();
    for (Map<String, Object> row : recent) {
      String id = str(row.get("id")).trim();
      if (id.isEmpty() || !seenIds.add(id)) continue;
      TianwenSportsDict.enrichBilingualFields(row);
      String slug = def(row.get("seo_slug"), urlSeg(id));
      String encSlug = urlSeg(slug);
      String enPath = "/match/" + encSlug;
      String zhPath = "/zh/match/" + encSlug;
      String lastMod = extractDateOnly(str(row.get("match_time")), today);
      appendBilingualUrl(sb, origin, enPath, zhPath, lastMod, "daily", "0.7");
      appendBilingualUrl(sb, origin, zhPath, enPath, lastMod, "daily", "0.7");
    }

    sb.append("</urlset>\n");
    return ResponseEntity.ok()
        .cacheControl(CacheControl.maxAge(java.time.Duration.ofMinutes(15)).cachePublic())
        .body(sb.toString());
  }

  @GetMapping(
      value = {"/predictions", "/predictions/"},
      produces = "text/html;charset=UTF-8")
  public ResponseEntity<String> hubAllEn(HttpServletRequest req) {
    return renderHubPage(req, "en", "all");
  }

  @GetMapping(
      value = {"/zh/predictions", "/zh/predictions/"},
      produces = "text/html;charset=UTF-8")
  public ResponseEntity<String> hubAllZh(HttpServletRequest req) {
    return renderHubPage(req, "zh", "all");
  }

  @GetMapping(
      value = {"/predictions/football", "/predictions/football/"},
      produces = "text/html;charset=UTF-8")
  public ResponseEntity<String> hubFootballEn(HttpServletRequest req) {
    return renderHubPage(req, "en", "football");
  }

  @GetMapping(
      value = {"/zh/predictions/football", "/zh/predictions/football/"},
      produces = "text/html;charset=UTF-8")
  public ResponseEntity<String> hubFootballZh(HttpServletRequest req) {
    return renderHubPage(req, "zh", "football");
  }

  @GetMapping(
      value = {"/predictions/basketball", "/predictions/basketball/"},
      produces = "text/html;charset=UTF-8")
  public ResponseEntity<String> hubBasketballEn(HttpServletRequest req) {
    return renderHubPage(req, "en", "basketball");
  }

  @GetMapping(
      value = {"/zh/predictions/basketball", "/zh/predictions/basketball/"},
      produces = "text/html;charset=UTF-8")
  public ResponseEntity<String> hubBasketballZh(HttpServletRequest req) {
    return renderHubPage(req, "zh", "basketball");
  }

  @GetMapping(
      value = {"/predictions/track-record", "/predictions/track-record/"},
      produces = "text/html;charset=UTF-8")
  public ResponseEntity<String> hubRecordEn(HttpServletRequest req) {
    return renderHubPage(req, "en", "record");
  }

  @GetMapping(
      value = {"/zh/predictions/track-record", "/zh/predictions/track-record/"},
      produces = "text/html;charset=UTF-8")
  public ResponseEntity<String> hubRecordZh(HttpServletRequest req) {
    return renderHubPage(req, "zh", "record");
  }

  /** 常青核心联赛专题页（英文）。 */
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

  /** 常青核心联赛专题页（中文）。 */
  @GetMapping(
      value = {
        "/zh/predictions/{leagueSlug:(?:premier-league|champions-league|la-liga|serie-a|bundesliga|nba)}",
        "/zh/predictions/{leagueSlug:(?:premier-league|champions-league|la-liga|serie-a|bundesliga|nba)}/"
      },
      produces = "text/html;charset=UTF-8")
  public ResponseEntity<String> hubLeagueZh(
      @PathVariable("leagueSlug") String leagueSlug, HttpServletRequest req) {
    return renderLeagueHubPage(req, "zh", leagueSlug);
  }

  /** 独立实盘统计与量化方法说明页（英文，不对真人跳转）。 */
  @GetMapping(
      value = {"/predictions/methodology", "/predictions/methodology/"},
      produces = "text/html;charset=UTF-8")
  public ResponseEntity<String> methodologyEn(HttpServletRequest req) {
    return renderMethodologyPage(req, "en");
  }

  /** 独立实盘统计与量化方法说明页（中文，不对真人跳转）。 */
  @GetMapping(
      value = {"/zh/predictions/methodology", "/zh/predictions/methodology/"},
      produces = "text/html;charset=UTF-8")
  public ResponseEntity<String> methodologyZh(HttpServletRequest req) {
    return renderMethodologyPage(req, "zh");
  }

  /** 兼容短路径 /methodology -> 301 规范化至 /predictions/methodology/。 */
  @GetMapping(value = {"/methodology", "/methodology/"})
  public ResponseEntity<String> methodologyShortEn(HttpServletRequest req) {
    return ResponseEntity.status(HttpStatus.MOVED_PERMANENTLY)
        .header("Location", resolveOrigin(req) + "/predictions/methodology/")
        .build();
  }

  /** 兼容短路径 /zh/methodology -> 301 规范化至 /zh/predictions/methodology/。 */
  @GetMapping(value = {"/zh/methodology", "/zh/methodology/"})
  public ResponseEntity<String> methodologyShortZh(HttpServletRequest req) {
    return ResponseEntity.status(HttpStatus.MOVED_PERMANENTLY)
        .header("Location", resolveOrigin(req) + "/zh/predictions/methodology/")
        .build();
  }

  @GetMapping(
      value = {"/match/{id}", "/match/{id}/"},
      produces = "text/html;charset=UTF-8")
  public ResponseEntity<String> matchDetailEn(
      @PathVariable("id") String id, HttpServletRequest req) {
    return renderMatchDetailPage(req, "en", id);
  }

  @GetMapping(
      value = {"/zh/match/{id}", "/zh/match/{id}/"},
      produces = "text/html;charset=UTF-8")
  public ResponseEntity<String> matchDetailZh(
      @PathVariable("id") String id, HttpServletRequest req) {
    return renderMatchDetailPage(req, "zh", id);
  }

  // ---------------------------------------------------------------------------
  // Hub Rendering
  // ---------------------------------------------------------------------------

  @SuppressWarnings("unchecked")
  private ResponseEntity<String> renderHubPage(
      HttpServletRequest req, String lang, String category) {
    boolean en = "en".equals(lang);
    String origin = resolveOrigin(req);

    String enPath;
    String zhPath;
    String title;
    String desc;
    String h1;
    String lead;
    String sportFilter = "all";

    switch (category) {
      case "football":
        enPath = "/predictions/football/";
        zhPath = "/zh/predictions/football/";
        sportFilter = "football";
        title =
            en
                ? "Football AI Predictions & Poisson Match Analytics | Tianwen Sports"
                : "今日足球 AI 预测 · 泊松赛前数据分析与实盘复盘 | 天问体育";
        desc =
            en
                ? "Daily quantitative football match projections powered by dual AI models (Jiebao & Nami), featuring confidence ratings, Poisson goal probabilities, and verified settled records."
                : "聚合英超、欧冠、西甲、意甲等全球足球赛事双引擎 AI 量化评分、泊松比分参考与已完场透明复盘账本。";
        h1 = en ? "Football Quantitative AI Projections" : "足球赛事 AI 量化预测与实盘复盘";
        lead =
            en
                ? "Dual-engine pre-match fundamentals (Jiebao AI) and market momentum tracking (Nami AI). Upcoming high-confidence signals are updated hourly; settled fixtures are unlocked openly for full verification."
                : "融合捷报基本面模型与纳米高频盘赔动量模型。未开赛高分场次实时更新，已完场赛事自动公开赛前推荐方向与真实命中结果。";
        break;
      case "basketball":
        enPath = "/predictions/basketball/";
        zhPath = "/zh/predictions/basketball/";
        sportFilter = "basketball";
        title =
            en
                ? "NBA & Basketball AI Predictions & Quantitative Picks | Tianwen Sports"
                : "今日篮球与 NBA 赛事 AI 预测 · 量化评分与历史战绩 | 天问体育";
        desc =
            en
                ? "Quantitative NBA and global basketball pre-match projections, spread & totals confidence ratings, and transparent post-game verification."
                : "覆盖 NBA 及主流篮球联赛的赛前量化置信度评分、让分与大小分模型推演及完场公开核验记录。";
        h1 = en ? "NBA & Basketball Quantitative Analytics" : "篮球与 NBA 赛事 AI 量化分析";
        lead =
            en
                ? "Standardized 0–100 AI confidence scoring across moneyline, spread, and totals markets, backed by auditable historical settlement data."
                : "提供统一的 0–100 分 AI 置信度评级，覆盖胜负、让分与大小分多维信号，历史结算全量公开可查。";
        break;
      case "record":
        enPath = "/predictions/track-record/";
        zhPath = "/zh/predictions/track-record/";
        sportFilter = "all";
        title =
            en
                ? "30-Day Verified AI Sports Track Record & Model Audit | Tianwen Sports"
                : "近 30 日 AI 实盘核验战绩与双模型准确率审计 | 天问体育";
        desc =
            en
                ? "Transparent 30-day win/loss/push audit of Tianwen Sports 90+ rated pre-match AI signals across Football and Basketball."
                : "公开透明统计天问体育近 30 日高分（90分+）足篮推荐全赢、半赢、走水与未中明细，不删改任何历史记录。";
        h1 = en ? "30-Day Verified Model Track Record" : "近 30 日实盘核验战绩与模型审计";
        lead =
            en
                ? "Every pre-match and live quantitative signal is timestamped prior to settlement. Review settled outcomes openly below."
                : "所有推荐信号均在赛前或盘中实时入库锁定时间戳，完场后自动对比真实赛果公开核验。";
        break;
      default:
        enPath = "/predictions/";
        zhPath = "/zh/predictions/";
        sportFilter = "all";
        title =
            en
                ? "Tianwen Sports AI — Football & NBA Quantitative Match Analytics"
                : "天问体育 AI — 足球与篮球双模型赛事量化分析平台";
        desc =
            en
                ? "Quantitative sports analytics platform combining Poisson score modeling, market line velocity, and transparent 30-day verified track records for Football & Basketball."
                : "面向足球与篮球赛事的 AI 双引擎量化分析平台，提供 0–100 置信度评分、泊松比分推演与近 30 日透明实盘核验账本。";
        h1 =
            en
                ? "Quantitative Sports Intelligence & Verified Match Ledger"
                : "足篮双引擎 AI 赛事量化分析与公开核验账本";
        lead =
            en
                ? "Powered by Jiebao & Nami quantitative engines on KitSpry Cloud. Browse upcoming fixtures, inspect openly unlocked settled match reports, or launch the interactive mobile web app."
                : "搭载捷报与纳米双量化模型引擎。下方实时同步待开赛高分赛程与已完场公开复盘明细，亦可一键进入交互式 H5 端或洽谈白标部署合作。";
        break;
    }

    String selfPath = en ? enPath : zhPath;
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

    String canonical = origin + (en ? enPath : zhPath);
    String altEn = origin + enPath;
    String altZh = origin + zhPath;

    StringBuilder body = new StringBuilder(24576);
    body.append("<section class=\"hero\"><div class=\"wrap\">");
    body.append("<span class=\"badge\">")
        .append(
            en
                ? "Dual Quantitative Engines · Real-Time Match Ledger"
                : "捷报 + 纳米双量化引擎 · 赛前锁定透明核验")
        .append("</span>");
    body.append("<h1>").append(esc(h1)).append("</h1>");
    body.append("<p class=\"lead\">").append(esc(lead)).append("</p>");
    body.append("<div class=\"cta-row\">");
    body.append("<a class=\"btn btn-primary\" href=\"")
        .append(en ? "/?lang=en" : "/?lang=zh")
        .append("\">")
        .append(en ? "Launch Interactive Web App ›" : "打开天问交互式 H5 主应用 ›")
        .append("</a>");
    body.append("<a class=\"btn btn-outline\" href=\"")
        .append(PARENT_BRAND_URL)
        .append(en ? "/#sports-ai" : "/zh/#sports-ai")
        .append("\">")
        .append(en ? "White-Label & API Licensing" : "系统私有化部署 / 渠道白标合作")
        .append("</a>");
    body.append("</div>");

    // Sub-navigation tabs
    body.append("<nav class=\"sub-tabs\" aria-label=\"Categories\">");
    appendTabLink(
        body,
        en ? "/predictions/" : "/zh/predictions/",
        en ? "All Sports" : "全部赛事",
        "all".equals(category));
    appendTabLink(
        body,
        en ? "/predictions/football/" : "/zh/predictions/football/",
        en ? "Football" : "足球预测",
        "football".equals(category));
    appendTabLink(
        body,
        en ? "/predictions/basketball/" : "/zh/predictions/basketball/",
        en ? "Basketball / NBA" : "篮球 / NBA",
        "basketball".equals(category));
    appendTabLink(
        body,
        en ? "/predictions/track-record/" : "/zh/predictions/track-record/",
        en ? "30D Track Record" : "30日核验战绩",
        "record".equals(category));
    appendTabLink(
        body,
        en ? "/predictions/methodology/" : "/zh/predictions/methodology/",
        en ? "Methodology" : "统计方法",
        false);
    for (LeagueHubSpec lh : TianwenSportsDict.getLeagueHubs()) {
      appendTabLink(
          body,
          (en ? "/predictions/" : "/zh/predictions/") + lh.slug() + "/",
          en ? lh.enName() : lh.zhName(),
          false);
    }
    body.append("</nav></div></section>");

    // Stats KPI Bar
    int settledCnt = toInt(overview.get("settled"));
    int hitCnt = toInt(overview.get("hit"));
    String hitRateStr = formatPercent(overview.get("hit_rate"));
    body.append("<section class=\"sec white\"><div class=\"wrap\">");
    body.append("<h2>")
        .append(en ? "30-Day Verified High-Confidence Summary (90+ AI Score)" : "近 30 日高分模型核验总览（AI 指数 ≥ 90）")
        .append("</h2>");
    body.append("<div class=\"kpi-grid\">");
    appendKpi(
        body,
        settledCnt > 0 ? hitRateStr : "-",
        en ? "30D Verified Hit Rate" : "近30日高分命中率");
    appendKpi(
        body,
        settledCnt > 0 ? (hitCnt + " / " + settledCnt) : "-",
        en ? "Won / Settled Fixtures" : "命中场次 / 已结算总场次");
    for (Map<String, Object> m : modelStats) {
      String code = str(m.get("code")).toLowerCase();
      String mName =
          "nami".equals(code)
              ? (en ? "Nami Momentum AI" : "纳米动量模型")
              : (en ? "Jiebao Fundamental AI" : "捷报基本面模型");
      String mRate = toInt(m.get("settled")) > 0 ? formatPercent(m.get("hit_rate")) : "-";
      appendKpi(body, mRate, mName);
    }
    body.append("</div></div></section>");

    // Upcoming Fixtures Table
    if (!"record".equals(category)) {
      body.append("<section class=\"sec\"><div class=\"wrap\">");
      body.append("<h2>")
          .append(en ? "Upcoming Quantitative Fixtures" : "待开赛焦点量化赛程")
          .append("</h2>");
      if (upcoming.isEmpty()) {
        body.append("<div class=\"empty-card\">")
            .append(
                en
                    ? "New pre-match model projections are being synchronized. Check settled verification reports below or open the live app."
                    : "最新一轮赛前模型数据正在同步中，可先查阅下方已完场公开复盘或进入 H5 查看即时列表。")
            .append("</div>");
      } else {
        appendMatchTable(body, upcoming.subList(0, Math.min(20, upcoming.size())), en, true);
      }
      body.append("</div></section>");
    }

    // Settled Public Archive Table
    body.append("<section class=\"sec white\"><div class=\"wrap\">");
    body.append("<h2>")
        .append(
            en
                ? "Recently Settled & Openly Verified Match Reports"
                : "近期已完场公开复盘档案（免费解锁核验）")
        .append("</h2>");
    if (settled.isEmpty()) {
      body.append("<div class=\"empty-card\">")
          .append(en ? "No settled match records in current filter." : "当前筛选暂无已结算复盘记录。")
          .append("</div>");
    } else {
      appendMatchTable(body, settled.subList(0, Math.min(30, settled.size())), en, false);
    }
    body.append("</div></section>");

    // B2B Partnership Banner
    appendB2bSection(body, en);

    String jsonLd =
        "{\"@context\":\"https://schema.org\",\"@type\":\"CollectionPage\","
            + "\"name\":\""
            + jsonEsc(title)
            + "\",\"description\":\""
            + jsonEsc(desc)
            + "\",\"url\":\""
            + jsonEsc(canonical)
            + "\",\"isPartOf\":{\"@type\":\"WebSite\",\"name\":\"Tianwen Sports AI\",\"url\":\""
            + jsonEsc(origin)
            + "/\"}}";

    String html =
        wrapLayout(
            en,
            title,
            desc,
            canonical,
            altEn,
            altZh,
            jsonLd,
            body.toString(),
            buildHumanAppUrl(en, category, null));
    return ResponseEntity.ok()
        .contentType(MediaType.parseMediaType("text/html;charset=UTF-8"))
        .cacheControl(CacheControl.maxAge(java.time.Duration.ofMinutes(2)).cachePublic())
        .body(html);
  }

  // ---------------------------------------------------------------------------
  // Evergreen League Hub & Methodology Rendering
  // ---------------------------------------------------------------------------

  /**
   * 渲染 6 大常青核心联赛专题页（英超、欧冠、西甲、意甲、德甲、NBA）。
   *
   * @param req HTTP 请求对象
   * @param lang 语种（en 或 zh）
   * @param leagueSlug 联赛路由标识
   * @return 完整双语专题页 HTML 或 301 尾斜杠规范跳转响应
   */
  @SuppressWarnings("unchecked")
  private ResponseEntity<String> renderLeagueHubPage(
      HttpServletRequest req, String lang, String leagueSlug) {
    LeagueHubSpec hub = TianwenSportsDict.findLeagueHub(leagueSlug);
    if (hub == null) {
      return renderHubPage(req, lang, "all");
    }
    boolean en = "en".equals(lang);
    String origin = resolveOrigin(req);
    String enPath = "/predictions/" + hub.slug() + "/";
    String zhPath = "/zh/predictions/" + hub.slug() + "/";
    String selfPath = en ? enPath : zhPath;
    if (req != null && req.getRequestURI() != null && !req.getRequestURI().endsWith("/")) {
      return ResponseEntity.status(HttpStatus.MOVED_PERMANENTLY)
          .header("Location", origin + selfPath)
          .build();
    }

    String title = en ? hub.enTitle() : hub.zhTitle();
    String desc = en ? hub.enDesc() : hub.zhDesc();
    String h1 =
        en
            ? (hub.enName() + " AI Predictions & Match Probabilities")
            : (hub.zhName() + "赛事 AI 量化预测与实盘复盘");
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
    String altEn = origin + enPath;
    String altZh = origin + zhPath;
    String appTarget =
        (en ? "/?lang=en" : "/?lang=zh")
            + "&sport="
            + hub.sport()
            + "&league="
            + hub.slug()
            + "#/pages/recommend/index";

    StringBuilder body = new StringBuilder(24576);
    body.append("<section class=\"hero\"><div class=\"wrap\">");
    body.append("<div class=\"breadcrumb\"><a href=\"")
        .append(en ? "/predictions/" : "/zh/predictions/")
        .append("\">")
        .append(en ? "All Predictions" : "赛事预测汇总")
        .append("</a><span>/</span><span>")
        .append(esc(en ? hub.enName() : hub.zhName()))
        .append("</span></div>");
    body.append("<span class=\"badge\">")
        .append(
            en
                ? ("Evergreen League Hub · " + esc(hub.enName()))
                : ("常青联赛专页 · " + esc(hub.zhName())))
        .append("</span>");
    body.append("<h1>").append(esc(h1)).append("</h1>");
    body.append("<p class=\"lead\">").append(esc(lead)).append("</p>");
    body.append("<div class=\"cta-row\">");
    body.append("<a class=\"btn btn-primary\" href=\"")
        .append(esc(appTarget))
        .append("\">")
        .append(
            en
                ? ("Open " + esc(hub.enName()) + " Picks in Web App ›")
                : ("在天问 H5 查看" + esc(hub.zhName()) + "实时推荐 ›"))
        .append("</a>");
    body.append("<a class=\"btn btn-outline\" href=\"")
        .append(en ? "/predictions/methodology/" : "/zh/predictions/methodology/")
        .append("\">")
        .append(en ? "Audit & Model Methodology" : "查看实盘统计方法说明")
        .append("</a></div>");

    body.append("<nav class=\"sub-tabs\" aria-label=\"Categories\">");
    appendTabLink(body, en ? "/predictions/" : "/zh/predictions/", en ? "All Sports" : "全部赛事", false);
    for (LeagueHubSpec lh : TianwenSportsDict.getLeagueHubs()) {
      appendTabLink(
          body,
          (en ? "/predictions/" : "/zh/predictions/") + lh.slug() + "/",
          en ? lh.enName() : lh.zhName(),
          lh.slug().equals(hub.slug()));
    }
    appendTabLink(
        body,
        en ? "/predictions/methodology/" : "/zh/predictions/methodology/",
        en ? "Methodology" : "统计方法",
        false);
    body.append("</nav></div></section>");

    int settledCnt = toInt(overview.get("settled"));
    int hitCnt = toInt(overview.get("hit"));
    body.append("<section class=\"sec white\"><div class=\"wrap\"><div class=\"kpi-grid\">");
    appendKpi(
        body,
        settledCnt > 0 ? formatPercent(overview.get("hit_rate")) : "-",
        en ? "30D Platform 90+ Hit Rate" : "平台近30日高分命中率");
    appendKpi(
        body,
        settledCnt > 0 ? (hitCnt + " / " + settledCnt) : "-",
        en ? "Won / Settled (All Leagues)" : "全网已结算命中场次");
    appendKpi(
        body,
        String.valueOf(upcoming.size()),
        en ? (hub.enName() + " Upcoming") : (hub.zhName() + " 待开赛"));
    appendKpi(
        body,
        String.valueOf(settled.size()),
        en ? (hub.enName() + " Verified Reports") : (hub.zhName() + " 公开复盘"));
    body.append("</div></div></section>");

    body.append("<section class=\"sec\"><div class=\"wrap\"><h2>")
        .append(
            en
                ? ("Upcoming " + esc(hub.enName()) + " Fixtures")
                : ("待开赛 " + esc(hub.zhName()) + " 量化赛程"))
        .append("</h2>");
    if (upcoming.isEmpty()) {
      body.append("<div class=\"empty-card\">")
          .append(
              en
                  ? ("No upcoming "
                      + esc(hub.enName())
                      + " fixtures are queued in the current window. Review verified historical results below or launch the live app.")
                  : ("当前窗口暂无待开赛 " + esc(hub.zhName()) + " 场次，可先查阅下方公开历史复盘或进入 H5 应用刷新最新赛程。"))
          .append("</div>");
    } else {
      appendMatchTable(body, upcoming.subList(0, Math.min(20, upcoming.size())), en, true);
    }
    body.append("</div></section>");

    body.append("<section class=\"sec white\"><div class=\"wrap\"><h2>")
        .append(
            en
                ? ("Recently Settled " + esc(hub.enName()) + " Verification Ledger")
                : ("近期 " + esc(hub.zhName()) + " 公开完场复盘"))
        .append("</h2>");
    if (settled.isEmpty()) {
      body.append("<div class=\"empty-card\">")
          .append(
              en
                  ? "Historical match archives refresh automatically as fixtures settle."
                  : "赛果结算后将自动归档至本专页。")
          .append("</div>");
    } else {
      appendMatchTable(body, settled.subList(0, Math.min(25, settled.size())), en, false);
    }
    body.append("</div></section>");

    appendB2bSection(body, en);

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
            + jsonEsc(
                en
                    ? ("How are " + hub.enName() + " AI predictions generated?")
                    : (hub.zhName() + " AI 量化评分是如何生成的？"))
            + "\",\"acceptedAnswer\":{\"@type\":\"Answer\",\"text\":\""
            + jsonEsc(
                en
                    ? "Each fixture combines Jiebao fundamental Poisson modeling and Nami market-line velocity into a 0-100 confidence rating prior to kickoff."
                    : "每场赛前综合捷报泊松基本面推演与纳米高频盘赔动量，生成 0-100 分量化置信度评级并在开赛前锁定时间戳。")
            + "\"}}"
            + "]}]}";

    String html =
        wrapLayout(
            en, title, desc, canonical, altEn, altZh, jsonLd, body.toString(), appTarget, false);
    return ResponseEntity.ok()
        .contentType(MediaType.parseMediaType("text/html;charset=UTF-8"))
        .cacheControl(CacheControl.maxAge(java.time.Duration.ofMinutes(2)).cachePublic())
        .body(html);
  }

  /**
   * 渲染独立的实盘统计与量化方法说明页（向真人访客直接展示完整文档，不执行跳转）。
   *
   * @param req HTTP 请求对象
   * @param lang 语种（en 或 zh）
   * @return 完整 HTML 页面
   */
  @SuppressWarnings("unchecked")
  private ResponseEntity<String> renderMethodologyPage(HttpServletRequest req, String lang) {
    boolean en = "en".equals(lang);
    String origin = resolveOrigin(req);
    String enPath = "/predictions/methodology/";
    String zhPath = "/zh/predictions/methodology/";
    String selfPath = en ? enPath : zhPath;
    if (req != null && req.getRequestURI() != null && !req.getRequestURI().endsWith("/")) {
      return ResponseEntity.status(HttpStatus.MOVED_PERMANENTLY)
          .header("Location", origin + selfPath)
          .build();
    }

    String title =
        en
            ? "Quantitative Methodology & Track Record Audit | Tianwen Sports"
            : "实盘战绩统计口径与双引擎量化方法说明 | 天问体育";
    String desc =
        en
            ? "How Tianwen Sports calculates 0-100 AI confidence scores, locks pre-match timestamps (minute <= 0), converts Hong Kong odds, and audits 30-day win/push/loss records."
            : "公开说明天问体育 0-100 AI 指数计算框架、赛前时间戳锁定（recommend_minute <= 0）、亚盘/港盘赔率换算规则及近 30 日实盘全赢/半赢/走水/未中审计口径。";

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
        .append(en ? "/predictions/" : "/zh/predictions/")
        .append("\">")
        .append(en ? "All Predictions" : "赛事预测汇总")
        .append("</a><span>/</span><span>")
        .append(en ? "Methodology & Audit" : "实盘统计方法")
        .append("</span></div>");
    body.append("<span class=\"badge\">")
        .append(en ? "Open Quantitative Audit Specification" : "公开量化审计与统计口径规范")
        .append("</span>");
    body.append("<h1>")
        .append(en ? "Track Record Audit & Quantitative Methodology" : "天问体育 AI 量化模型与实盘战绩统计方法说明")
        .append("</h1>");
    body.append("<p class=\"lead\">").append(esc(desc)).append("</p>");
    body.append("<div class=\"cta-row\">");
    body.append("<a class=\"btn btn-primary\" href=\"")
        .append(en ? "/?lang=en#/pages/stats/index" : "/?lang=zh#/pages/stats/index")
        .append("\">")
        .append(en ? "Open Live 30-Day Stats in App ›" : "进入 H5 查看近30日实时战绩榜 ›")
        .append("</a>");
    body.append("<a class=\"btn btn-outline\" href=\"")
        .append(en ? "/predictions/track-record/" : "/zh/predictions/track-record/")
        .append("\">")
        .append(en ? "Browse Verified Match Ledger" : "查看公开完场复盘账本")
        .append("</a></div></div></section>");

    body.append("<section class=\"sec white\"><div class=\"wrap\"><h2>")
        .append(en ? "Live 30-Day Audit Snapshot (90+ AI Score)" : "当前 30 日高分实盘审计快照（AI ≥ 90）")
        .append("</h2><div class=\"kpi-grid\">");
    appendKpi(body, settledCnt > 0 ? formatPercent(overview.get("hit_rate")) : "-", en ? "30D Verified Hit Rate" : "近30日核验命中率");
    appendKpi(body, settledCnt > 0 ? (hitCnt + " / " + settledCnt) : "-", en ? "Won / Settled Fixtures" : "命中 / 已结算总场次");
    appendKpi(body, "minute <= 0", en ? "Pre-Match Timestamp Lock" : "赛前入库锁定门禁");
    appendKpi(body, "1.0 + HK Odds", en ? "Decimal Odds Standardization" : "港盘转欧赔标准公式");
    body.append("</div></div></section>");

    body.append("<section class=\"sec\"><div class=\"wrap\">");
    body.append("<div class=\"poisson-card\" style=\"margin-top:0;padding-top:0;border-top:none\"><h2>")
        .append(en ? "1. Dual-Engine Modeling & Bayesian Calibration" : "一、双量化引擎建模与贝叶斯收缩校准")
        .append("</h2><p style=\"color:#334155\">")
        .append(
            en
                ? "Jiebao AI evaluates team xG baselines, Poisson goal distributions, rest intervals, and home/away splits. Nami AI tracks multi-bookmaker line velocity and implied probability drift. Small-sample historical buckets are shrunk toward market-implied baselines via (decided * emp_prob + 30 * baseline) / (decided + 30) to prevent overfitting."
                : "「捷报模型」侧重球队 xG 基本面、泊松分布进球期望、赛程体能与主客场攻防差；「纳米模型」实时追踪多家机构盘赔移动速度与隐含概率偏离。针对样本量较小的评分区间，系统统一采用贝叶斯收缩公式 (decided * emp_prob + 30 * baseline) / (decided + 30) 向市场隐含基准回归，避免小样本虚高。")
        .append("</p></div>");

    body.append("<div class=\"poisson-card\"><h2>")
        .append(en ? "2. Pre-Match Lock & Anti-Retroactive Integrity" : "二、赛前锁定与防事后篡改机制")
        .append("</h2><p style=\"color:#334155\">")
        .append(
            en
                ? "Every public pre-match track record audit strictly filters is_latest = 1, primary recommendation role, and recommend_minute <= 0. Once a fixture kicks off, the locked pick direction, handicap line, and reference odds cannot be edited or deleted, and settlement outcomes (Full Win, Half Win, Push, Half Loss, Full Loss) are written automatically from official final scores."
                : "公开战绩审计严格限定主推版本（is_latest = 1 且 recommend_minute <= 0）。比赛开球后，赛前锁定的推荐方向、盘口与参考水位均不可事后改写或删除；终场哨响后由结算任务按官方完场比分自动写入全赢、半赢、走水、半输、全输状态并开放复盘。")
        .append("</p></div>");

    body.append("<div class=\"poisson-card\"><h2>")
        .append(en ? "3. Handicap Sign & Settlement Definitions" : "三、盘口视角与结算口径说明")
        .append("</h2><p style=\"color:#334155\">")
        .append(
            en
                ? "All Asian Handicap lines are stored from the Home team perspective (+0.5 means Home +0.5; -0.5 means Home -0.5). 1X2 markets use decimal odds directly, while Asian Handicap and Over/Under Hong Kong odds convert to decimal via 1.0 + odds. Void or postponed matches (status 9) are excluded from win-rate denominators."
                : "所有亚盘盘口均以主队视角存储（如 -0.5 代表主让半球，+0.5 代表主受让半球）。欧赔直接采用十进制小数赔率，亚盘与大小球香港盘通过 1.0 + odds 换算为标准十进制赔率。推迟或作废赛事（状态码 9）不计入胜率分母。")
        .append("</p></div>");
    body.append("</div></section>");

    appendB2bSection(body, en);

    String canonical = origin + selfPath;
    String altEn = origin + enPath;
    String altZh = origin + zhPath;
    String jsonLd =
        "{\"@context\":\"https://schema.org\",\"@type\":\"TechArticle\","
            + "\"headline\":\""
            + jsonEsc(title)
            + "\",\"description\":\""
            + jsonEsc(desc)
            + "\",\"url\":\""
            + jsonEsc(canonical)
            + "\",\"author\":{\"@type\":\"Organization\",\"name\":\"Tianwen Sports AI\"}}";

    String html =
        wrapLayout(
            en, title, desc, canonical, altEn, altZh, jsonLd, body.toString(), null, false);
    return ResponseEntity.ok()
        .contentType(MediaType.parseMediaType("text/html;charset=UTF-8"))
        .cacheControl(CacheControl.maxAge(java.time.Duration.ofMinutes(10)).cachePublic())
        .body(html);
  }

  // ---------------------------------------------------------------------------
  // Single Match Detail Rendering
  // ---------------------------------------------------------------------------

  @SuppressWarnings("unchecked")
  private ResponseEntity<String> renderMatchDetailPage(
      HttpServletRequest req, String lang, String rawId) {
    boolean en = "en".equals(lang);
    String origin = resolveOrigin(req);
    String rawSeg = rawId == null ? "" : rawId.trim();
    String id = TianwenSportsDict.extractRecIdFromSlug(rawSeg);
    if (req != null && req.getRequestURI() != null && req.getRequestURI().endsWith("/") && !rawSeg.isEmpty()) {
      return ResponseEntity.status(HttpStatus.MOVED_PERMANENTLY)
          .header("Location", origin + (en ? "/match/" : "/zh/match/") + urlSeg(rawSeg))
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
              en,
              en ? "Match Report Not Found | Tianwen Sports" : "未找到该场赛事分析 | 天问体育",
              en ? "Match report not found." : "未找到对应赛事分析记录。",
              origin + (en ? "/predictions/" : "/zh/predictions/"),
              origin + "/predictions/",
              origin + "/zh/predictions/",
              null,
              "<section class=\"sec\"><div class=\"wrap\"><div class=\"empty-card\"><h2>"
                  + (en ? "Fixture Report Not Found" : "未找到该场赛事记录")
                  + "</h2><p>"
                  + (en
                      ? "This fixture ID may have expired or been superseded."
                      : "该场次编号可能已过期或合并更新。")
                  + "</p><div class=\"cta-row\" style=\"justify-content:center\"><a class=\"btn btn-primary\" href=\""
                  + (en ? "/predictions/" : "/zh/predictions/")
                  + "\">"
                  + (en ? "Back to All Predictions" : "返回赛事预测汇总")
                  + "</a></div></div></div></section>",
              (en ? "/?lang=en" : "/?lang=zh") + "#/pages/recommend/index",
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
          .header("Location", origin + (en ? "/match/" : "/zh/match/") + urlSeg(canonicalSlug) + qs)
          .build();
    }

    String home = en ? def(item.get("home_team_en"), def(item.get("home_team"), "Home")) : def(item.get("home_team"), "-");
    String away = en ? def(item.get("guest_team_en"), def(item.get("guest_team"), "Away")) : def(item.get("guest_team"), "-");
    String league = en
        ? def(item.get("league_name_en"), "Featured Match")
        : def(item.get("league_name"), "焦点赛事");
    String matchTime = def(item.get("match_time"), "-");
    String rate = formatDecimal(item.get("rate"), 1);
    String modelCode = str(item.get("model")).toLowerCase();
    String modelName =
        modelCode.contains("nami")
            ? (en ? "Nami Momentum AI" : "纳米动量模型")
            : (en ? "Jiebao Fundamental AI" : "捷报基本面模型");
    boolean locked = Boolean.TRUE.equals(item.get("locked"));
    String actualScore = def(item.get("actualScore"), def(item.get("actual_score"), ""));
    String resultText = translateStatus(str(item.get("result_status")), en);
    String marketLabel = TianwenSportsDict.translateMarket(str(item.get("market")), en);

    String encSlug = urlSeg(canonicalSlug);
    String enPath = "/match/" + encSlug;
    String zhPath = "/zh/match/" + encSlug;
    String canonical = origin + (en ? enPath : zhPath);
    String altEn = origin + enPath;
    String altZh = origin + zhPath;

    String title =
        en
            ? (home
                + " vs "
                + away
                + " — "
                + league
                + " AI Match Analysis & Projection | Tianwen Sports")
            : (home + " vs " + away + " · " + league + " AI赛前量化分析与复盘 | 天问体育");
    String desc =
        en
            ? (league
                + " fixture "
                + home
                + " vs "
                + away
                + " ("
                + matchTime
                + "): AI confidence score "
                + rate
                + "/100 by "
                + modelName
                + ". View Poisson probabilities, line history, and verified outcome.")
            : (league
                + " "
                + home
                + " 对阵 "
                + away
                + "（"
                + matchTime
                + "），"
                + modelName
                + " AI 置信度评分 "
                + rate
                + " 分，查看泊松比分推演、盘口演进与完场实盘核验。");

    String appDeepLink =
        (en ? "/?lang=en" : "/?lang=zh") + "#/pages/detail/index?id=" + urlSeg(id);

    StringBuilder body = new StringBuilder(16384);
    body.append("<section class=\"hero\"><div class=\"wrap\">");
    body.append("<div class=\"breadcrumb\"><a href=\"")
        .append(en ? "/predictions/" : "/zh/predictions/")
        .append("\">")
        .append(en ? "All Predictions" : "赛事分析汇总")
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
        .append(
            en
                ? ("Quantitative fixture report generated by "
                    + esc(modelName)
                    + " with an AI confidence rating of "
                    + esc(rate)
                    + " / 100.")
                : ("本场分析由「"
                    + esc(modelName)
                    + "」量化生成，综合 AI 置信度指数 "
                    + esc(rate)
                    + " 分。"))
        .append("</p>");

    // Match Scoreboard Card
    body.append("<div class=\"match-box\">");
    body.append("<div class=\"team-block\"><div class=\"team-avatar\">")
        .append(esc(firstChar(home)))
        .append("</div><div class=\"team-title\">")
        .append(esc(home))
        .append("</div><div class=\"team-sub\">")
        .append(en ? "Home" : "主队")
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
        .append(en ? "Away" : "客队")
        .append("</div></div>");
    body.append("</div>");
    body.append("</div></section>");

    // Core Quantitative Signal Card
    body.append("<section class=\"sec white\"><div class=\"wrap\">");
    body.append("<h2>")
        .append(en ? "Quantitative Model Signal & Verification" : "AI 模型结论与实盘核验")
        .append("</h2>");

    if (locked) {
      body.append("<div class=\"lock-panel\">");
      body.append("<h3>")
          .append(
              en
                  ? "Pre-Match Pick Direction & Score Projection Protected"
                  : "本场赛前高分方向与泊松参考比分保护中")
          .append("</h3>");
      body.append("<p>")
          .append(
              en
                  ? "To protect active subscriber value before kickoff, full handicap direction, odds, Kelly edge, and Poisson score projections are unlocked inside the interactive Tianwen Web App. Once settled, full verification is published openly on this page."
                  : "为保障会员与单场解锁权益，开赛前的具体推荐方向、盘口赔率、凯利指数与泊松参考比分请在天问 H5 主应用内查看（新用户注册即赠免费查看次数）；比赛完场结算后本页将自动免费公开完整复盘。")
          .append("</p>");
      body.append("<div class=\"cta-row\">");
      body.append("<a class=\"btn btn-primary\" href=\"")
          .append(esc(appDeepLink))
          .append("\">")
          .append(en ? "Unlock Full Analysis in Web App ›" : "进入天问 H5 解锁本场预测 ›")
          .append("</a>");
      body.append("</div></div>");
    } else {
      String direction = TianwenSportsDict.translateDirection(
          def(item.get("direction"), def(item.get("recommend"), "")),
          str(item.get("handicap")).trim(),
          en);
      String odds = formatDecimal(item.get("odds"), 2);
      body.append("<div class=\"signal-grid\">");
      appendSignalItem(body, en ? "Model Engine" : "分析模型", modelName);
      appendSignalItem(body, en ? "Market Type" : "玩法类型", marketLabel.isEmpty() ? "-" : marketLabel);
      appendSignalItem(
          body,
          en ? "AI Pick Direction" : "AI 推荐方向",
          direction);
      appendSignalItem(body, en ? "Reference Odds" : "参考水位", "-".equals(odds) ? "-" : "@" + odds);
      appendSignalItem(body, en ? "AI Confidence" : "AI 置信度指数", rate + " / 100");
      appendSignalItem(body, en ? "Settlement Status" : "实盘结算状态", resultText);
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
          en
              ? safeEnText(aiAnalysis.get("teaserEn"))
              : def(aiAnalysis.get("teaserZh"), str(aiAnalysis.get("teaserEn")));
      String headline =
          en
              ? safeEnText(aiAnalysis.get("headlineEn"))
              : def(aiAnalysis.get("headlineZh"), str(aiAnalysis.get("headlineEn")));
      String summary =
          en
              ? safeEnText(aiAnalysis.get("summaryEn"))
              : def(aiAnalysis.get("summaryZh"), str(aiAnalysis.get("summaryEn")));
      String dualModel =
          en
              ? safeEnText(aiAnalysis.get("dualModelEn"))
              : def(aiAnalysis.get("dualModelZh"), str(aiAnalysis.get("dualModelEn")));
      String lineFlow =
          en
              ? safeEnText(aiAnalysis.get("lineFlowEn"))
              : def(aiAnalysis.get("lineFlowZh"), str(aiAnalysis.get("lineFlowEn")));
      String review =
          en
              ? safeEnText(aiAnalysis.get("postMatchReviewEn"))
              : def(aiAnalysis.get("postMatchReviewZh"), str(aiAnalysis.get("postMatchReviewEn")));

      if (!aiLocked && (!headline.isEmpty() || !summary.isEmpty() || !review.isEmpty())) {
        body.append("<div class=\"poisson-card\"><h3>")
            .append(en ? "AI Quantitative Match Breakdown" : "AI 深度基本面与盘路推演复盘")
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
              .append(en ? "Dual-Model Consensus: " : "双模型共振研判：")
              .append("</strong>")
              .append(esc(dualModel))
              .append("</p>");
        }
        if (!lineFlow.isEmpty()) {
          body.append("<p style=\"color:#334155;margin:8px 0\"><strong>")
              .append(en ? "Market Line Dynamics: " : "盘赔资金轨迹：")
              .append("</strong>")
              .append(esc(lineFlow))
              .append("</p>");
        }
        if (!review.isEmpty()) {
          body.append("<p style=\"color:#047857;background:#ecfdf5;padding:12px 16px;border-radius:12px;margin:12px 0 0\"><strong>")
              .append(en ? "Post-Match Verification: " : "赛后实盘复盘：")
              .append("</strong>")
              .append(esc(review))
              .append("</p>");
        }
        body.append("</div>");
      } else if (!teaser.isEmpty()) {
        body.append("<div class=\"poisson-card\"><h3>")
            .append(en ? "Pre-Match Tactical Preview" : "赛前量化前瞻速览")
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
          .append(en ? "Poisson Pre-Match Probability Distribution" : "泊松分布赛前胜平负概率推演")
          .append("</h3><div class=\"kpi-grid\">");
      appendKpi(body, formatRatioPercent(prediction.get("p_home")), en ? "Home Win Prob" : "主胜概率");
      appendKpi(body, formatRatioPercent(prediction.get("p_draw")), en ? "Draw Prob" : "平局概率");
      appendKpi(body, formatRatioPercent(prediction.get("p_away")), en ? "Away Win Prob" : "客胜概率");
      String sHome = str(prediction.get("score_home"));
      String sAway = str(prediction.get("score_away"));
      if (!sHome.isEmpty() && !sAway.isEmpty()) {
        appendKpi(body, sHome + " - " + sAway, en ? "Projected Score" : "泊松参考比分");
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
          .append(en ? "Same-Match Signal Timeline" : "同场历史信号演进轨迹")
          .append("</h3><div class=\"table-wrap\"><table><thead><tr><th>")
          .append(en ? "Timestamp" : "生成时间")
          .append("</th><th>")
          .append(en ? "Stage" : "阶段")
          .append("</th><th>")
          .append(en ? "Model" : "模型")
          .append("</th><th>")
          .append(en ? "AI Score" : "AI指数")
          .append("</th><th>")
          .append(en ? "Status" : "状态")
          .append("</th></tr></thead><tbody>");
      for (Map<String, Object> h : history) {
        body.append("<tr><td>")
            .append(esc(def(h.get("create_time"), "-")))
            .append("</td><td>")
            .append(esc(TianwenSportsDict.translateMarket(def(h.get("stage"), "赛前"), en)))
            .append("</td><td>")
            .append(esc(str(h.get("model")).toLowerCase().contains("nami") ? "Nami AI" : "Jiebao AI"))
            .append("</td><td>")
            .append(esc(formatDecimal(h.get("rate"), 1)))
            .append("</td><td>")
            .append(esc(translateStatus(str(h.get("result_status")), en)))
            .append("</td></tr>");
      }
      body.append("</tbody></table></div>");
    }

    body.append("<div class=\"cta-row\" style=\"margin-top:28px\">");
    body.append("<a class=\"btn btn-primary\" href=\"")
        .append(esc(appDeepLink))
        .append("\">")
        .append(en ? "Open Match in Interactive H5 App ›" : "在交互式 H5 中打开本场详情 ›")
        .append("</a>");
    body.append("<a class=\"btn btn-outline\" href=\"")
        .append(en ? "/predictions/" : "/zh/predictions/")
        .append("\">")
        .append(en ? "Browse More Fixtures" : "查看更多赛事预测")
        .append("</a>");
    body.append("</div></div></section>");

    appendB2bSection(body, en);

    String jsonLd =
        buildMatchJsonLd(item, home, away, league, matchTime, desc, canonical, origin, en);

    String html =
        wrapLayout(
            en,
            title,
            desc,
            canonical,
            altEn,
            altZh,
            jsonLd,
            body.toString(),
            buildHumanAppUrl(en, null, id),
            !indexable);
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

  private void appendMatchTable(
      StringBuilder sb, List<Map<String, Object>> rows, boolean en, boolean upcomingMode) {
    sb.append("<div class=\"table-wrap\"><table><thead><tr>");
    sb.append("<th>").append(en ? "Kickoff" : "比赛时间").append("</th>");
    sb.append("<th>").append(en ? "League" : "联赛").append("</th>");
    sb.append("<th>").append(en ? "Fixture" : "对阵双方").append("</th>");
    sb.append("<th>").append(en ? "AI Score" : "AI指数").append("</th>");
    sb.append("<th>").append(en ? "Signal / Outcome" : "模型信号 / 结果").append("</th>");
    sb.append("<th>").append(en ? "Report" : "分析详情").append("</th>");
    sb.append("</tr></thead><tbody>");

    for (Map<String, Object> r : rows) {
      TianwenSportsDict.enrichBilingualFields(r);
      String id = str(r.get("id")).trim();
      String slug = def(r.get("seo_slug"), urlSeg(id));
      String detailHref = (en ? "/match/" : "/zh/match/") + urlSeg(slug);
      String home = en ? def(r.get("home_team_en"), def(r.get("home_team"), "Home")) : def(r.get("home_team"), "-");
      String away = en ? def(r.get("guest_team_en"), def(r.get("guest_team"), "Away")) : def(r.get("guest_team"), "-");
      String leagueTxt = en ? def(r.get("league_name_en"), "League") : def(r.get("league_name"), "-");
      String score = def(r.get("actualScore"), def(r.get("actual_score"), ""));
      boolean locked = Boolean.TRUE.equals(r.get("locked"));
      String st = str(r.get("result_status"));
      String statusTxt = translateStatus(st, en);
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
            .append(en ? "Pre-Match Protected" : "赛前方向保护中")
            .append("</span></td>");
      } else {
        String rawDir = def(r.get("direction"), def(r.get("recommend"), ""));
        String dir = TianwenSportsDict.translateDirection(rawDir, "", en);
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
          .append(en ? "View Report ›" : "查看详情 ›")
          .append("</a></td>");
      sb.append("</tr>");
    }
    sb.append("</tbody></table></div>");
  }

  private void appendB2bSection(StringBuilder sb, boolean en) {
    sb.append("<section class=\"sec b2b-sec\"><div class=\"wrap\"><div class=\"b2b-card\">");
    sb.append("<div><span class=\"badge\">KitSpry Cloud · Managed B2B Deployment</span>");
    sb.append("<h2 style=\"margin-top:10px\">")
        .append(
            en
                ? "Launch Your Own Branded Sports Analytics Portal or Live Support"
                : "需要同款 AI 体育预测系统或私有化在线客服？支持按年托管与代部署合作")
        .append("</h2>");
    sb.append("<p style=\"color:#475569;margin:8px 0 0;max-width:720px\">")
        .append(
            en
                ? "Part of the KitSpry Software Suite. We deploy turnkey white-label sports analytics platforms, Go/Flutter AI live-chat systems (KeenChat), and non-custodial multi-chain payment gateways on annual managed plans."
                : "天问体育隶属 KitSpry 企业软件矩阵。我们面向海外频道主、体育社群与跨境团队提供白标独立站代部署、通语 AI 客服系统及多链免托管收银系统年度技术托管合作，免开发维护，开箱即用。")
        .append("</p></div>");
    sb.append("<div class=\"cta-row\" style=\"margin-top:18px\">");
    sb.append("<a class=\"btn btn-primary\" href=\"")
        .append(PARENT_BRAND_URL)
        .append(en ? "/" : "/zh/")
        .append("\">")
        .append(en ? "Explore KitSpry Product Suite ›" : "查看 KitSpry 全部可合作产品官网 ›")
        .append("</a>");
    sb.append("<button type=\"button\" class=\"btn btn-outline\" onclick=\"window.openKitSpryChat && window.openKitSpryChat()\">")
        .append(en ? "Chat with Partnership Advisor" : "在线咨询代部署与年费合作")
        .append("</button>");
    sb.append("</div></div></div></section>");
  }

  /**
   * 根据当前 SEO 页面语种、栏目分类或赛事编号，生成真人访客直达新版红金 H5 的站内相对路径。
   *
   * @param en 是否为英文页面
   * @param category 聚合栏目分类（football、basketball、record 或 all）
   * @param matchId 单场赛事编号；非空时优先跳转至该场次详情页
   * @return 以 {@code /} 开头的站内相对目标地址
   */
  private String buildHumanAppUrl(boolean en, String category, String matchId) {
    String langPrefix = en ? "/?lang=en" : "/?lang=zh";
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

  private String wrapLayout(
      boolean en,
      String title,
      String desc,
      String canonical,
      String altEn,
      String altZh,
      String jsonLd,
      String mainHtml) {
    return wrapLayout(en, title, desc, canonical, altEn, altZh, jsonLd, mainHtml, null);
  }

  private String wrapLayout(
      boolean en,
      String title,
      String desc,
      String canonical,
      String altEn,
      String altZh,
      String jsonLd,
      String mainHtml,
      String humanAppTarget) {
    return wrapLayout(
        en, title, desc, canonical, altEn, altZh, jsonLd, mainHtml, humanAppTarget, false);
  }

  private String wrapLayout(
      boolean en,
      String title,
      String desc,
      String canonical,
      String altEn,
      String altZh,
      String jsonLd,
      String mainHtml,
      String humanAppTarget,
      boolean noindex) {
    String htmlLang = en ? "en" : "zh-CN";
    StringBuilder sb = new StringBuilder(32768);
    sb.append("<!DOCTYPE html>\n<html lang=\"").append(htmlLang).append("\">\n<head>\n");
    sb.append("  <meta charset=\"UTF-8\">\n");
    sb.append("  <meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0\">\n");
    sb.append("  <title>").append(esc(title)).append("</title>\n");
    sb.append("  <meta name=\"description\" content=\"").append(esc(desc)).append("\">\n");
    if (noindex) {
      sb.append("  <meta name=\"robots\" content=\"noindex, follow\">\n");
    }
    sb.append("  <link rel=\"canonical\" href=\"").append(esc(canonical)).append("\">\n");
    sb.append("  <link rel=\"alternate\" hreflang=\"en\" href=\"").append(esc(altEn)).append("\">\n");
    sb.append("  <link rel=\"alternate\" hreflang=\"zh-CN\" href=\"").append(esc(altZh)).append("\">\n");
    sb.append("  <link rel=\"alternate\" hreflang=\"x-default\" href=\"").append(esc(altEn)).append("\">\n");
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
    sb.append("  <style>").append(SEO_CSS).append("</style>\n");
    sb.append("</head>\n<body>\n");
    sb.append("  <header class=\"topbar\"><div class=\"wrap nav\">");
    sb.append("    <div class=\"brand-group\">");
    sb.append("      <a class=\"brand\" href=\"").append(en ? "/predictions/" : "/zh/predictions/").append("\">");
    sb.append("        <span class=\"logo\">TW</span><span>").append(en ? "Tianwen Sports AI" : "天问体育 AI").append("</span>");
    sb.append("      </a>");
    sb.append("      <a class=\"suite-tag\" href=\"").append(PARENT_BRAND_URL).append(en ? "/" : "/zh/").append("\">by KitSpry</a>");
    sb.append("    </div>");
    sb.append("    <nav class=\"nav-links\">");
    sb.append("      <a class=\"pill-link\" href=\"").append(en ? "/predictions/methodology/" : "/zh/predictions/methodology/").append("\">")
        .append(en ? "Methodology" : "统计方法").append("</a>");
    sb.append("      <a class=\"pill-link\" href=\"").append(en ? "/?lang=en" : "/?lang=zh").append("\">")
        .append(en ? "Interactive App" : "进入 H5 应用").append("</a>");
    sb.append("      <a class=\"pill-link\" href=\"").append(PARENT_BRAND_URL).append(en ? "/" : "/zh/").append("\">")
        .append(en ? "KitSpry Suite" : "企业产品官网").append("</a>");
    sb.append("      <details class=\"ks-lang-dd\" data-lang-dd>");
    sb.append("<summary class=\"ks-lang-trigger\" aria-label=\"").append(en ? "Switch language" : "切换界面语言").append("\">");
    sb.append("<svg class=\"ks-lang-globe\" viewBox=\"0 0 24 24\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"1.9\" stroke-linecap=\"round\" stroke-linejoin=\"round\" aria-hidden=\"true\"><circle cx=\"12\" cy=\"12\" r=\"9.5\"/><path d=\"M2.5 12h19\"/><path d=\"M12 2.5a14.5 14.5 0 0 1 0 19 14.5 14.5 0 0 1 0-19Z\"/></svg>");
    sb.append("<span>").append(en ? "English" : "中文 (简体)").append("</span>");
    sb.append("<svg class=\"ks-lang-chev\" viewBox=\"0 0 20 20\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2\" stroke-linecap=\"round\" stroke-linejoin=\"round\" aria-hidden=\"true\"><path d=\"M5.5 7.5 10 12l4.5-4.5\"/></svg>");
    sb.append("</summary>");
    sb.append("<div class=\"ks-lang-menu\" role=\"menu\">");
    sb.append("<a class=\"ks-lang-item").append(!en ? " is-active" : "").append("\" role=\"menuitemradio\" aria-checked=\"").append(!en ? "true" : "false").append("\" href=\"").append(esc(altZh)).append("\">");
    sb.append("<span class=\"ks-lang-left\"><span>简体中文</span><span class=\"ks-lang-code\">ZH</span></span>");
    if (!en) {
      sb.append("<svg class=\"ks-lang-check\" viewBox=\"0 0 20 20\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2.2\" stroke-linecap=\"round\" stroke-linejoin=\"round\" aria-hidden=\"true\"><path d=\"M4.5 10.5 8.2 14.2 15.5 6.8\"/></svg>");
    }
    sb.append("</a>");
    sb.append("<a class=\"ks-lang-item").append(en ? " is-active" : "").append("\" role=\"menuitemradio\" aria-checked=\"").append(en ? "true" : "false").append("\" href=\"").append(esc(altEn)).append("\">");
    sb.append("<span class=\"ks-lang-left\"><span>English</span><span class=\"ks-lang-code\">EN</span></span>");
    if (en) {
      sb.append("<svg class=\"ks-lang-check\" viewBox=\"0 0 20 20\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2.2\" stroke-linecap=\"round\" stroke-linejoin=\"round\" aria-hidden=\"true\"><path d=\"M4.5 10.5 8.2 14.2 15.5 6.8\"/></svg>");
    }
    sb.append("</a></div></details>");
    sb.append("    </nav>");
    sb.append("  </div></header>\n");
    sb.append("  <main>").append(mainHtml).append("</main>\n");
    sb.append("  <footer class=\"footer\"><div class=\"wrap\">");
    sb.append("    <p class=\"disclaimer\">")
        .append(
            en
                ? "Disclaimer: For statistical & informational purposes only. No guaranteed outcomes. Tianwen Sports AI provides quantitative match modeling and historical performance auditing without wagering services."
                : "免责声明：本平台全部数据与模型评分仅作为客观体育统计与量化信息参考（For statistical & informational purposes only. No guaranteed outcomes.），不提供任何代投与博彩服务。")
        .append("</p>");
    sb.append("    <div class=\"footer-row\">");
    sb.append("      <span>© ").append(LocalDate.now(SHANGHAI_ZONE).getYear()).append(" Tianwen Sports · Part of <a href=\"")
        .append(PARENT_BRAND_URL).append("\" style=\"color:#2563eb;font-weight:600\">KitSpry Cloud</a></span>");
    sb.append("      <span><a href=\"/sitemap.xml\">Sitemap</a> · <a href=\"")
        .append(en ? "/predictions/methodology/" : "/zh/predictions/methodology/")
        .append("\">")
        .append(en ? "Methodology" : "统计方法")
        .append("</a> · <a href=\"").append(PARENT_BRAND_URL).append("/#contact\">Contact & B2B</a></span>");
    sb.append("    </div>");
    sb.append("  </div></footer>\n");
    sb.append("  <script>\n")
        .append("    window.TongYuSettings = {\n")
        .append("      endpoint: '").append(CHAT_ENDPOINT).append("',\n")
        .append("      inboxKey: '").append(CHAT_INBOX_KEY).append("',\n")
        .append("      title: '").append(en ? "Tianwen & KitSpry Support" : "天问体育 & 商务合作客服").append("',\n")
        .append("      subtitle: '").append(en ? "AI instant reply · Direct human handoff" : "AI 实时解答 · 支持转接人工顾问").append("',\n")
        .append("      primaryColor: '#2563EB',\n")
        .append("      locale: '").append(en ? "en" : "zh-CN").append("'\n")
        .append("    };\n")
        .append("    window.openKitSpryChat = function() {\n")
        .append("      if (window.TongYu && window.TongYu.widget) { window.TongYu.widget.open(); }\n")
        .append("    };\n")
        .append("    document.addEventListener('click', function(ev) {\n")
        .append("      document.querySelectorAll('details[data-lang-dd][open]').forEach(function(dd) { if (!dd.contains(ev.target)) dd.removeAttribute('open'); });\n")
        .append("    });\n")
        .append("    document.addEventListener('keydown', function(ev) {\n")
        .append("      if (ev.key === 'Escape') { document.querySelectorAll('details[data-lang-dd][open]').forEach(function(dd) { dd.removeAttribute('open'); }); }\n")
        .append("    });\n")
        .append("  </script>\n")
        .append("  <script src=\"").append(CHAT_ENDPOINT).append("/widget.js\" async></script>\n");
    sb.append("</body>\n</html>");
    return sb.toString();
  }

  private static final String SEO_CSS =
      ":root{--ink:#0f172a;--ink2:#334155;--muted:#64748b;--line:#e2e8f0;--bg:#f5f8fc;--card:#ffffff;--blue:#2563eb;--blue-dark:#1d4ed8;--green:#059669;--green-bg:#ecfdf5;--amber:#b45309;--amber-bg:#fffbeb;font-family:-apple-system,BlinkMacSystemFont,'Inter','PingFang SC','Microsoft YaHei',sans-serif;color-scheme:light}"
          + "*{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--ink);line-height:1.65;-webkit-font-smoothing:antialiased}a{color:inherit;text-decoration:none}"
          + ".wrap{width:min(1120px,100% - 36px);margin:0 auto}"
          + ".topbar{position:sticky;top:0;z-index:30;background:rgba(255,255,255,.94);backdrop-filter:blur(12px);border-bottom:1px solid var(--line)}"
          + ".nav{display:flex;flex-wrap:wrap;align-items:center;justify-content:space-between;gap:12px;min-height:64px;padding:8px 0}"
          + ".brand-group{display:flex;align-items:center;gap:10px}.brand{display:inline-flex;align-items:center;gap:9px;font-weight:800;font-size:18px}"
          + ".logo{display:inline-grid;place-items:center;width:32px;height:32px;border-radius:9px;background:linear-gradient(135deg,#2563eb,#1d4ed8);color:#fff;font-size:13px;font-weight:900}"
          + ".suite-tag{font-size:12px;font-weight:600;padding:3px 9px;border-radius:999px;background:#eff6ff;color:#1d4ed8}"
          + ".nav-links{display:flex;flex-wrap:wrap;gap:8px;align-items:center}"
          + ".pill-link{padding:5px 12px;border-radius:999px;border:1px solid var(--line);background:#fff;font-size:13px;font-weight:600;color:var(--ink2)}"
          + ".pill-link.active,.pill-link:hover{border-color:var(--blue);color:var(--blue);background:#eff6ff}"
          + ".ks-lang-dd{position:relative;display:inline-block}"
          + ".ks-lang-trigger{list-style:none;display:inline-flex;align-items:center;gap:7px;height:34px;padding:0 11px 0 9px;border-radius:999px;background:#fff;border:1px solid #e2e7ff;color:#131b2e;font-size:13px;font-weight:600;cursor:pointer;user-select:none;box-shadow:0 2px 8px rgba(19,27,46,.05);transition:border-color .18s,box-shadow .18s,background .18s;white-space:nowrap}"
          + ".ks-lang-trigger::-webkit-details-marker{display:none}"
          + ".ks-lang-trigger:hover{border-color:#93b4fd;background:#faf8ff;box-shadow:0 4px 12px rgba(37,99,235,.10)}"
          + ".ks-lang-dd[open] .ks-lang-trigger{border-color:#2563eb;box-shadow:0 0 0 3px rgba(37,99,235,.12)}"
          + ".ks-lang-globe{width:15px;height:15px;color:#2563eb;flex-shrink:0}"
          + ".ks-lang-chev{width:13px;height:13px;color:#64748b;transition:transform .2s;flex-shrink:0}"
          + ".ks-lang-dd[open] .ks-lang-chev{transform:rotate(180deg);color:#2563eb}"
          + ".ks-lang-menu{position:absolute;top:calc(100% + 8px);right:0;z-index:80;min-width:190px;padding:6px;border-radius:14px;background:#fff;border:1px solid #e2e7ff;box-shadow:0 14px 36px rgba(19,27,46,.12),0 2px 6px rgba(19,27,46,.04);display:flex;flex-direction:column;gap:2px}"
          + ".ks-lang-item{display:flex;align-items:center;justify-content:space-between;gap:12px;padding:9px 12px;border-radius:10px;color:#131b2e;font-size:13.5px;font-weight:500;transition:background .15s,color .15s}"
          + ".ks-lang-item:hover{background:#f4f6ff}.ks-lang-item.is-active{background:#eef2ff;color:#1d4ed8;font-weight:700}"
          + ".ks-lang-left{display:inline-flex;align-items:center;gap:8px}"
          + ".ks-lang-code{font-size:11px;font-weight:600;letter-spacing:.04em;color:#94a3b8}.ks-lang-item.is-active .ks-lang-code{color:#3b82f6}"
          + ".ks-lang-check{width:15px;height:15px;color:#2563eb;flex-shrink:0}"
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
          + ".footer{padding:32px 0;font-size:13px;color:var(--muted)}.disclaimer{margin:0 0 14px;padding-bottom:14px;border-bottom:1px solid var(--line);font-size:12.5px}"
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

  private static void appendBilingualUrl(
      StringBuilder sb,
      String origin,
      String locPath,
      String altPath,
      String lastMod,
      String freq,
      String priority) {
    boolean isZh = locPath.startsWith("/zh/");
    String enHref = origin + (isZh ? altPath : locPath);
    String zhHref = origin + (isZh ? locPath : altPath);
    sb.append("  <url>\n");
    sb.append("    <loc>").append(esc(origin + locPath)).append("</loc>\n");
    sb.append("    <lastmod>").append(esc(lastMod)).append("</lastmod>\n");
    sb.append("    <changefreq>").append(freq).append("</changefreq>\n");
    sb.append("    <priority>").append(priority).append("</priority>\n");
    sb.append("    <xhtml:link rel=\"alternate\" hreflang=\"en\" href=\"")
        .append(esc(enHref))
        .append("\"/>\n");
    sb.append("    <xhtml:link rel=\"alternate\" hreflang=\"zh-CN\" href=\"")
        .append(esc(zhHref))
        .append("\"/>\n");
    sb.append("    <xhtml:link rel=\"alternate\" hreflang=\"x-default\" href=\"")
        .append(esc(enHref))
        .append("\"/>\n");
    sb.append("  </url>\n");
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

  private static String translateStatus(String st, boolean en) {
    switch (st) {
      case "1":
        return en ? "Won" : "命中";
      case "4":
        return en ? "Half Win" : "半赢";
      case "3":
        return en ? "Push" : "走水";
      case "2":
        return en ? "Loss" : "未中";
      case "5":
        return en ? "Half Loss" : "半输";
      case "9":
        return en ? "Void" : "作废";
      default:
        return en ? "Upcoming" : "待开赛";
    }
  }

  private static String translateMarket(String m, boolean en) {
    if (!en) return m;
    switch (m) {
      case "亚盘":
      case "让球":
        return "Asian Handicap";
      case "大小球":
        return "Over/Under";
      case "欧赔":
      case "胜平负":
        return "1X2 Moneyline";
      case "让分":
        return "Spread";
      case "大小分":
        return "Totals";
      default:
        return m;
    }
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

  private static String buildMatchJsonLd(
      Map<String, Object> item,
      String home,
      String away,
      String league,
      String matchTime,
      String desc,
      String canonical,
      String origin,
      boolean en) {
    ZonedDateTime startZdt = parseMatchStartZdt(matchTime);
    String pubDate =
        startZdt != null
            ? startZdt.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
            : LocalDate.now(SHANGHAI_ZONE).toString();
    String orgUrl = origin + (en ? "/predictions/" : "/zh/predictions/");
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
        + "\"author\":{\"@type\":\"Organization\",\"name\":\"Tianwen Sports AI\",\"url\":\""
        + jsonEsc(orgUrl)
        + "\"},\"publisher\":{\"@type\":\"Organization\",\"name\":\"Tianwen Sports AI\",\"url\":\""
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
