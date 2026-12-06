package com.ruoyi.web.controller.tianwen;

import com.ruoyi.common.annotation.Anonymous;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.tianwen.config.TianwenAiProperties;
import com.ruoyi.tianwen.domain.TianwenH5User;
import com.ruoyi.tianwen.domain.TianwenVipLevel;
import com.ruoyi.tianwen.dto.AuthRequest;
import com.ruoyi.tianwen.dto.UnlockRequest;
import com.ruoyi.tianwen.service.ITianwenRecommendationService;
import com.ruoyi.tianwen.service.ITianwenUserService;
import com.ruoyi.tianwen.service.impl.TianwenAiAnalysisService;
import com.ruoyi.tianwen.service.impl.TianwenHeroPosterService;
import com.ruoyi.tianwen.service.impl.TianwenOpsAlertService;
import com.ruoyi.tianwen.service.impl.TianwenOrderService;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@Anonymous
@RestController
@RequestMapping("/api/h5")
public class TianwenH5Controller {

  private final ITianwenUserService userService;
  private final ITianwenRecommendationService recommendationService;
  private final TianwenOrderService orderService;
  private final TianwenHeroPosterService heroPosterService;
  private final TianwenAiAnalysisService aiAnalysisService;
  private final TianwenAiProperties properties;
  private final TianwenOpsAlertService opsAlertService;

  public TianwenH5Controller(
      ITianwenUserService userService,
      ITianwenRecommendationService recommendationService,
      TianwenOrderService orderService,
      TianwenHeroPosterService heroPosterService,
      TianwenAiAnalysisService aiAnalysisService,
      TianwenAiProperties properties,
      TianwenOpsAlertService opsAlertService) {
    this.userService = userService;
    this.recommendationService = recommendationService;
    this.orderService = orderService;
    this.heroPosterService = heroPosterService;
    this.aiAnalysisService = aiAnalysisService;
    this.properties = properties;
    this.opsAlertService = opsAlertService;
  }

  /**
   * 供 Pulse 21:00 跨项目晚报拉取天问体育当日新增用户、付费订单与待审核提现只读摘要。
   *
   * @param bridgeKey 请求头 {@code x-ops-bridge-key} 共享密钥
   * @param day 可选日期（{@code YYYY-MM-DD}，默认北京时间当日）
   * @return 符合统一运维摘要契约的 JSON 响应或 401 未授权响应
   */
  @GetMapping("/internal/ops-summary")
  public ResponseEntity<Map<String, Object>> internalOpsSummary(
      @RequestHeader(value = "x-ops-bridge-key", required = false) String bridgeKey,
      @RequestParam(value = "day", required = false) String day) {
    if (opsAlertService == null || !opsAlertService.isOpsBridgeAuthorized(bridgeKey)) {
      return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
          .body(Map.of("ok", false, "error", "UNAUTHORIZED"));
    }
    return ResponseEntity.ok()
        .header("Cache-Control", "no-store")
        .body(opsAlertService.buildOpsSummary(day));
  }

  @GetMapping("/me")
  public Map<String, Object> me(HttpServletRequest request) {
    return userService.me(readToken(request));
  }

  /**
   * 首页极速接口： 以前首页要请求： 1. /me 2. /recommendations?model=jiebao 3. /recommendations?model=nami
   *
   * <p>现在首页只请求本接口一次。
   */
  @GetMapping("/home/bootstrap")
  public Map<String, Object> homeBootstrap(
      @RequestParam(defaultValue = "80") Double minRate,
      @RequestParam(defaultValue = "30") Integer limit,
      HttpServletRequest request) {

    long start = System.currentTimeMillis();

    String token = readToken(request);
    TianwenH5User user = userService.currentUser(token);

    Map<String, String> q = new LinkedHashMap<>();
    q.put("min_rate", String.valueOf(minRate == null ? 80D : minRate));
    q.put("limit", String.valueOf(limit == null ? 30 : Math.min(Math.max(limit, 1), 60)));

    Map<String, Object> rec = recommendationService.homeLatest(q, user);
    heroPosterService.attachPosters(rec.get("items"));
    heroPosterService.attachPosters(rec.get("heroItems"));

    Map<String, Object> out = new LinkedHashMap<>();
    out.put("code", 200);
    out.put("user", user == null ? null : publicUser(user));

    // 首页首屏不强制查询签到详情，避免 /me 的额外两次 checkin SQL。
    // 用户进入“我的/签到”页面时再调用 /me。
    out.put("items", rec.get("items"));
    out.put("heroItems", rec.get("heroItems"));
    out.put("count", rec.get("count"));
    out.put("upcomingCount", rec.get("upcomingCount"));
    out.put("hitCount", rec.get("hitCount"));
    out.put("auth", rec.get("auth"));
    out.put("source", rec.get("source"));
    out.put("heroPostersUpdatedAt", heroPosterService.getUpdatedAt());
    out.put("aiBriefing", aiAnalysisService.getPublicDailyBriefing());
    out.put("costMs", System.currentTimeMillis() - start);
    return out;
  }

  /** 获取公开的每日盘路早报与战绩风向标。 */
  @GetMapping("/ai-briefing")
  public Map<String, Object> aiBriefing() {
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("code", 200);
    out.put("briefing", aiAnalysisService.getPublicDailyBriefing());
    return out;
  }

  /** 直接输出 AI 语音解说音频流（走 /api/h5/* 链路，无需额外改动网关/静态转发规则）。 */
  @GetMapping("/ai-audio/{fileName}")
  public ResponseEntity<Resource> getAiAudio(@PathVariable String fileName) {
    Path file = aiAnalysisService.resolveAudioFile(fileName);
    if (file == null) {
      return ResponseEntity.notFound().build();
    }
    String lower = file.getFileName().toString().toLowerCase();
    MediaType contentType;
    if (lower.endsWith(".mp3")) {
      contentType = MediaType.parseMediaType("audio/mpeg");
    } else if (lower.endsWith(".ogg")) {
      contentType = MediaType.parseMediaType("audio/ogg");
    } else if (lower.endsWith(".m4a")) {
      contentType = MediaType.parseMediaType("audio/mp4");
    } else {
      contentType = MediaType.parseMediaType("audio/wav");
    }
    return ResponseEntity.ok()
        .contentType(contentType)
        .cacheControl(CacheControl.maxAge(7, TimeUnit.DAYS).cachePublic().immutable())
        .body(new FileSystemResource(file));
  }

  /**
   * 免费 6 语种自然语音按需合成接口（优先复用本地 Edge TTS 缓存；未安装时返回 204 交由前端原生语音朗读）。
   *
   * @param type 播报类型（briefing 或 match）
   * @param id 赛事或分析缓存键
   * @param lang 目标语种（zh / en / es / ja / ko / pt）
   * @return 音频流或 204 无内容
   */
  @GetMapping("/ai-tts")
  public ResponseEntity<Resource> getFreeTts(
      @RequestParam(value = "type", defaultValue = "briefing") String type,
      @RequestParam(value = "id", required = false) String id,
      @RequestParam(value = "lang", defaultValue = "zh") String lang) {
    String cleanLang = lang == null ? "zh" : lang.trim().toLowerCase();
    String text = "";
    String cacheKey = "briefing";
    if ("briefing".equalsIgnoreCase(type)) {
      Map<String, Object> b = aiAnalysisService.getPublicDailyBriefing();
      if (b != null) {
        text = extractBriefingSpeech(b, cleanLang);
        cacheKey = "briefing_" + String.valueOf(b.getOrDefault("date", "today"));
      }
    } else if (id != null && !id.trim().isEmpty()) {
      cacheKey = "match_" + id.trim();
      Map<String, Object> detail = recommendationService.detail(id.trim(), Map.of(), null);
      Object itemObj = detail != null ? detail.get("item") : null;
      if (itemObj instanceof Map<?, ?> itemMap) {
        Object aiObj = itemMap.get("aiAnalysis");
        if (aiObj instanceof Map<?, ?> aiMap && !Boolean.TRUE.equals(aiMap.get("locked"))) {
          text = extractMatchSpeech(aiMap, cleanLang);
        }
      }
    }
    if (text.isEmpty()) {
      return ResponseEntity.noContent().build();
    }
    Path file = aiAnalysisService.synthesizeFreeTtsAudio(text, cacheKey, cleanLang);
    if (file == null) {
      return ResponseEntity.noContent().build();
    }
    return ResponseEntity.ok()
        .contentType(MediaType.parseMediaType("audio/mpeg"))
        .cacheControl(CacheControl.maxAge(3, TimeUnit.DAYS).cachePublic())
        .body(new FileSystemResource(file));
  }

  @SuppressWarnings("unchecked")
  private static String extractBriefingSpeech(Map<String, Object> b, String lang) {
    if (!"zh".equals(lang) && !"en".equals(lang) && b.get("i18n") instanceof Map<?, ?> i18n) {
      Object sub = i18n.get(lang);
      if (sub instanceof Map<?, ?> m) {
        String h = String.valueOf(m.get("headline") == null ? "" : m.get("headline")).trim();
        String s = String.valueOf(m.get("summary") == null ? "" : m.get("summary")).trim();
        if (!s.isEmpty()) return h.isEmpty() ? s : (h + ". " + s);
      }
    }
    String h = String.valueOf(b.get("zh".equals(lang) ? "headlineZh" : "headlineEn") == null ? "" : b.get("zh".equals(lang) ? "headlineZh" : "headlineEn")).trim();
    String s = String.valueOf(b.get("zh".equals(lang) ? "summaryZh" : "summaryEn") == null ? "" : b.get("zh".equals(lang) ? "summaryZh" : "summaryEn")).trim();
    return h.isEmpty() ? s : (h + "。" + s);
  }

  @SuppressWarnings("unchecked")
  private static String extractMatchSpeech(Map<?, ?> ai, String lang) {
    if (!"zh".equals(lang) && !"en".equals(lang) && ai.get("i18n") instanceof Map<?, ?> i18n) {
      Object sub = i18n.get(lang);
      if (sub instanceof Map<?, ?> m) {
        String h = String.valueOf(m.get("headline") == null ? "" : m.get("headline")).trim();
        String s = String.valueOf(m.get("summary") == null ? "" : m.get("summary")).trim();
        if (!s.isEmpty()) return h.isEmpty() ? s : (h + ". " + s);
      }
    }
    String h = String.valueOf(ai.get("zh".equals(lang) ? "headlineZh" : "headlineEn") == null ? "" : ai.get("zh".equals(lang) ? "headlineZh" : "headlineEn")).trim();
    String s = String.valueOf(ai.get("zh".equals(lang) ? "summaryZh" : "summaryEn") == null ? "" : ai.get("zh".equals(lang) ? "summaryZh" : "summaryEn")).trim();
    return h.isEmpty() ? s : (h + "。" + s);
  }

  /** 查询当前已发布的每日焦点赛事轮播海报清单（供客户端排查及每日生图脚本去重）。 */
  @GetMapping("/hero-posters")
  public Map<String, Object> listHeroPosters() {
    return heroPosterService.listActivePosters();
  }

  /** 直接输出每日焦点赛事海报图片（走 /api/h5/* 链路，无需额外改动网关/静态转发规则）。 */
  @GetMapping("/hero-posters/{fileName}")
  public ResponseEntity<Resource> getHeroPoster(@PathVariable String fileName) {
    Path file = heroPosterService.resolvePosterFile(fileName);
    if (file == null) {
      return ResponseEntity.notFound().build();
    }
    String lower = file.getFileName().toString().toLowerCase();
    MediaType contentType;
    if (lower.endsWith(".webp")) {
      contentType = MediaType.parseMediaType("image/webp");
    } else if (lower.endsWith(".png")) {
      contentType = MediaType.IMAGE_PNG;
    } else {
      contentType = MediaType.IMAGE_JPEG;
    }
    return ResponseEntity.ok()
        .contentType(contentType)
        .cacheControl(CacheControl.maxAge(7, TimeUnit.DAYS).cachePublic().immutable())
        .body(new FileSystemResource(file));
  }

  /** 管理员密钥鉴权上传每日生成的赛事成品轮播海报（支持中英双语 WebP/PNG/JPG）。 */
  @PostMapping(value = "/admin/hero-posters/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  public Map<String, Object> uploadHeroPoster(
      @RequestHeader(value = "X-Tianwen-Admin-Key", required = false) String key,
      @RequestParam("fileZh") MultipartFile fileZh,
      @RequestParam(value = "fileEn", required = false) MultipartFile fileEn,
      @RequestParam(value = "matchId", required = false) String matchId,
      @RequestParam(value = "recommendationId", required = false) String recommendationId,
      @RequestParam(value = "sport", required = false) String sport,
      @RequestParam(value = "leagueName", required = false) String leagueName,
      @RequestParam(value = "homeTeam", required = false) String homeTeam,
      @RequestParam(value = "guestTeam", required = false) String guestTeam,
      @RequestParam(value = "matchTime", required = false) String matchTime,
      @RequestParam(value = "rate", required = false) Double rate,
      @RequestParam(value = "source", required = false) String source,
      @RequestParam(value = "date", required = false) String date) {
    requireAdminKey(key);
    return heroPosterService.savePoster(
        fileZh,
        fileEn,
        matchId,
        recommendationId,
        sport,
        leagueName,
        homeTeam,
        guestTeam,
        matchTime,
        rate,
        source,
        date);
  }

  @PostMapping("/admin/hero-posters/prune")
  public Map<String, Object> pruneHeroPosters(
      @RequestHeader(value = "X-Tianwen-Admin-Key", required = false) String key,
      @RequestParam(value = "keepDays", required = false) Integer keepDays) {
    requireAdminKey(key);
    return heroPosterService.pruneExpired(keepDays);
  }

  /** 拉取全部赛前/滚球/近期完场 AI 分析候选场次（供批量预生成脚本增量比对）。 */
  @GetMapping("/admin/ai-analysis/candidates")
  public Map<String, Object> aiAnalysisCandidates(
      @RequestHeader(value = "X-Tianwen-Admin-Key", required = false) String key,
      @RequestParam(value = "includeSettledHours", defaultValue = "18") Integer includeSettledHours,
      @RequestParam(value = "limit", defaultValue = "300") Integer limit) {
    requireAdminKey(key);
    return recommendationService.collectAiAnalysisCandidates(
        includeSettledHours == null ? 18 : includeSettledHours, limit == null ? 300 : limit);
  }

  /** 批量写入或更新单场 AI 深度拆解 JSON。 */
  @SuppressWarnings("unchecked")
  @PostMapping("/admin/ai-analysis/upsert")
  public Map<String, Object> upsertAiAnalyses(
      @RequestHeader(value = "X-Tianwen-Admin-Key", required = false) String key,
      @RequestBody Map<String, Object> body) {
    requireAdminKey(key);
    Object itemsObj = body == null ? null : body.get("items");
    java.util.List<Map<String, Object>> items =
        itemsObj instanceof java.util.List<?> list
            ? (java.util.List<Map<String, Object>>) list
            : java.util.List.of();
    boolean force = body != null && Boolean.TRUE.equals(body.get("force"));
    return aiAnalysisService.upsertAnalyses(items, force);
  }

  /** 更新每日盘路早报与战绩风向标。 */
  @PostMapping("/admin/ai-analysis/briefing")
  public Map<String, Object> upsertAiBriefing(
      @RequestHeader(value = "X-Tianwen-Admin-Key", required = false) String key,
      @RequestBody Map<String, Object> body) {
    requireAdminKey(key);
    return aiAnalysisService.upsertDailyBriefing(body);
  }

  /** 上传每日早报或焦点赛事中英双语语音解说。 */
  @PostMapping(value = "/admin/ai-analysis/audio", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  public Map<String, Object> uploadAiAudio(
      @RequestHeader(value = "X-Tianwen-Admin-Key", required = false) String key,
      @RequestParam(value = "scope", defaultValue = "daily") String scope,
      @RequestParam(value = "entryKey", required = false) String entryKey,
      @RequestParam(value = "date", required = false) String date,
      @RequestParam(value = "fileZh", required = false) MultipartFile fileZh,
      @RequestParam(value = "fileEn", required = false) MultipartFile fileEn) {
    requireAdminKey(key);
    return aiAnalysisService.saveAudio(scope, entryKey, date, fileZh, fileEn);
  }

  @PostMapping("/admin/ai-analysis/prune")
  public Map<String, Object> pruneAiAnalyses(
      @RequestHeader(value = "X-Tianwen-Admin-Key", required = false) String key,
      @RequestParam(value = "keepDays", required = false) Integer keepDays) {
    requireAdminKey(key);
    return aiAnalysisService.pruneExpired(keepDays);
  }

  @PostMapping("/auth/register")
  public Map<String, Object> register(@RequestBody AuthRequest body) {
    return userService.register(body.getPhone(), body.getPassword());
  }

  @PostMapping("/auth/login")
  public Map<String, Object> login(@RequestBody AuthRequest body) {
    return userService.login(body.getPhone(), body.getPassword());
  }

  /** 修改或首次设置独立登录密码（Google SSO 用户首次设置可免填原密码）。 */
  @PostMapping("/auth/password")
  public Map<String, Object> updatePassword(
      @RequestBody Map<String, String> body, HttpServletRequest request) {
    String oldPassword = body == null ? "" : body.getOrDefault("oldPassword", "");
    String newPassword = body == null ? "" : body.getOrDefault("newPassword", "");
    return userService.updatePassword(readToken(request), oldPassword, newPassword);
  }

  /** 跳转到统一登录中心；手动点击登录默认携带 select_account 弹出账号选择器。 */
  @GetMapping("/auth/google")
  public ResponseEntity<Void> authGoogle(
      @RequestParam(value = "prompt", required = false) String prompt,
      HttpServletRequest request) {
    String origin = resolvePublicOrigin(request);
    String cb = origin + "/api/h5/auth/sso-callback";
    String resolvedPrompt = prompt == null ? "" : prompt.trim();
    if (!"none".equals(resolvedPrompt) && !"login".equals(resolvedPrompt)) {
      resolvedPrompt = "select_account";
    }
    StringBuilder target = new StringBuilder(properties.resolvedSsoBaseUrl())
        .append("/login?return_to=")
        .append(java.net.URLEncoder.encode(cb, StandardCharsets.UTF_8))
        .append("&prompt=")
        .append(java.net.URLEncoder.encode(resolvedPrompt, StandardCharsets.UTF_8));
    return ResponseEntity.status(302)
        .header("Location", target.toString())
        .header("Cache-Control", "no-store")
        .build();
  }

  /** 接收统一登录中心回调，处理静默探测未登录状态并同步写入 Google 昵称与头像。 */
  @GetMapping("/auth/sso-callback")
  public ResponseEntity<Void> authSsoCallback(
      @RequestParam(value = "sso_token", required = false) String ssoToken,
      @RequestParam(value = "sso_silent", required = false) String ssoSilent,
      HttpServletRequest request) {
    String origin = resolvePublicOrigin(request);
    if ("0".equals(ssoSilent)) {
      return ResponseEntity.status(302)
          .header("Location", origin + "/#/pages/login/index?sso_silent=0")
          .header("Cache-Control", "no-store")
          .build();
    }
    SsoClaims claims = verifyKitsprySsoClaims(ssoToken, origin);
    if (claims == null) {
      return ResponseEntity.status(302)
          .header("Location", origin + "/#/pages/login/index?sso_error=invalid")
          .header("Cache-Control", "no-store")
          .build();
    }
    Map<String, Object> res = userService.loginOrRegisterByGoogle(claims.email, claims.name, claims.picture);
    String tok = String.valueOf(res.getOrDefault("token", ""));
    String loc = origin + "/#/pages/login/index?tw_sso_tok="
        + java.net.URLEncoder.encode(tok, StandardCharsets.UTF_8);
    return ResponseEntity.status(302)
        .header("Location", loc)
        .header("Cache-Control", "no-store")
        .build();
  }

  /** 校验共享根域 ks_sso_session Cookie，命中时直接签发本地业务令牌与用户资料实现免跳转自动登录。 */
  @GetMapping("/auth/sso-auto")
  public ResponseEntity<Map<String, Object>> authSsoAuto(HttpServletRequest request) {
    Map<String, Object> unauth = new LinkedHashMap<>();
    unauth.put("code", 200);
    unauth.put("authenticated", false);
    jakarta.servlet.http.Cookie[] cookies = request.getCookies();
    String sessionCookie = null;
    if (cookies != null) {
      for (jakarta.servlet.http.Cookie c : cookies) {
        if ("ks_sso_session".equals(c.getName()) && c.getValue() != null && !c.getValue().isBlank()) {
          sessionCookie = c.getValue().trim();
          break;
        }
      }
    }
    if (sessionCookie == null) {
      return ResponseEntity.ok().header("Cache-Control", "no-store").body(unauth);
    }
    SsoClaims claims = verifyKitsprySsoClaims(sessionCookie, null);
    if (claims == null) {
      return ResponseEntity.ok().header("Cache-Control", "no-store").body(unauth);
    }
    Map<String, Object> res = userService.loginOrRegisterByGoogle(claims.email, claims.name, claims.picture);
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("code", 200);
    out.put("authenticated", true);
    out.put("token", res.get("token"));
    out.put("user", res.get("user"));
    return ResponseEntity.ok().header("Cache-Control", "no-store").body(out);
  }

  /** 跳转到统一登录中心注销共享会话，随后返回天问登录页。 */
  @GetMapping("/auth/sso-logout")
  public ResponseEntity<Void> authSsoLogout(HttpServletRequest request) {
    String origin = resolvePublicOrigin(request);
    String returnTo = origin + "/#/pages/login/index?sso_logged_out=1";
    String target = properties.resolvedSsoBaseUrl()
        + "/logout?return_to="
        + java.net.URLEncoder.encode(returnTo, StandardCharsets.UTF_8);
    return ResponseEntity.status(302)
        .header("Location", target)
        .header("Cache-Control", "no-store")
        .build();
  }

  private String resolvePublicOrigin(HttpServletRequest request) {
    String host = request.getHeader("X-Forwarded-Host");
    if (host == null || host.isBlank()) {
      host = request.getHeader("Host");
    }
    if (host != null && host.contains(",")) {
      host = host.split(",")[0].trim();
    }
    String proto = request.getHeader("X-Forwarded-Proto");
    if (proto != null && proto.contains(",")) {
      proto = proto.split(",")[0].trim();
    }
    if (host != null && !host.isBlank()) {
      host = host.trim();
      if (host.startsWith("127.0.0.1") || host.startsWith("localhost")) {
        return "http://" + host;
      }
      return ((proto == null || proto.isBlank()) ? "https" : proto.trim()) + "://" + host;
    }
    return "https://sports.kitspry.com";
  }

  /** 统一认证断言解析结果，包含已校验邮箱、Google 昵称与头像地址。 */
  private static final class SsoClaims {
    final String email;
    final String name;
    final String picture;

    SsoClaims(String email, String name, String picture) {
      this.email = email;
      this.name = name;
      this.picture = picture;
    }
  }

  /** 校验 auth.kitspry.com HMAC-SHA256 签名并提取邮箱、昵称与头像。 */
  private SsoClaims verifyKitsprySsoClaims(String ssoToken, String expectedOrigin) {
    String secret = properties.resolvedSsoSharedSecret();
    if (secret.isEmpty() || ssoToken == null || !ssoToken.contains(".")) {
      return null;
    }
    int idx = ssoToken.lastIndexOf('.');
    if (idx <= 0) {
      return null;
    }
    String bodyB64 = ssoToken.substring(0, idx);
    String sig = ssoToken.substring(idx + 1);
    try {
      javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
      mac.init(new javax.crypto.spec.SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
      byte[] rawHmac = mac.doFinal(bodyB64.getBytes(StandardCharsets.UTF_8));
      StringBuilder sb = new StringBuilder(rawHmac.length * 2);
      for (byte b : rawHmac) {
        sb.append(String.format("%02x", b));
      }
      if (!MessageDigest.isEqual(
          sig.getBytes(StandardCharsets.UTF_8), sb.toString().getBytes(StandardCharsets.UTF_8))) {
        return null;
      }
      byte[] jsonBytes = java.util.Base64.getUrlDecoder().decode(bodyB64);
      com.alibaba.fastjson2.JSONObject obj =
          com.alibaba.fastjson2.JSON.parseObject(new String(jsonBytes, StandardCharsets.UTF_8));
      if (obj == null
          || !"auth.kitspry.com".equals(obj.getString("iss"))
          || !Boolean.TRUE.equals(obj.getBoolean("email_verified"))) {
        return null;
      }
      long exp = obj.getLongValue("exp", 0L);
      if (exp < (System.currentTimeMillis() / 1000L)) {
        return null;
      }
      String aud = obj.getString("aud");
      if (expectedOrigin != null && !expectedOrigin.isBlank()) {
        String cleanAud = aud == null ? "" : aud.replaceAll("/+$", "");
        String cleanExp = expectedOrigin.replaceAll("/+$", "");
        if (!cleanAud.equals(cleanExp)) {
          return null;
        }
      }
      String email = obj.getString("email");
      if (email == null || email.isBlank()) {
        return null;
      }
      String name = obj.getString("name");
      String picture = obj.getString("picture");
      return new SsoClaims(
          email.trim().toLowerCase(),
          name == null ? "" : name.trim(),
          picture == null ? "" : picture.trim());
    } catch (Exception e) {
      return null;
    }
  }

  @GetMapping("/recommendations/stats")
  public Map<String, Object> recommendationStats(@RequestParam Map<String, String> query) {
    return recommendationService.stats(query);
  }

  @GetMapping("/recommendations")
  public Map<String, Object> recommendations(
      @RequestParam Map<String, String> query, HttpServletRequest request) {

    TianwenH5User user = userService.currentUser(readToken(request));
    return recommendationService.list(query, user);
  }

  @GetMapping("/home/recommendations")
  public Map<String, Object> homeRecommendations(
      @RequestParam Map<String, String> query, HttpServletRequest request) {

    TianwenH5User user = userService.currentUser(readToken(request));
    return recommendationService.homeLatest(query, user);
  }

  @GetMapping("/predictions")
  public Map<String, Object> predictions(
      @RequestParam(required = false) String date,
      @RequestParam(defaultValue = "jiebao") String model,
      @RequestParam(defaultValue = "1") Integer days,
      HttpServletRequest request) {
    TianwenH5User user = userService.currentUser(readToken(request));
    return recommendationService.predictions(date, model, days, user);
  }

  @GetMapping("/recommendations/{id}")
  public Map<String, Object> recommendationDetail(
      @PathVariable String id,
      @RequestParam Map<String, String> query,
      HttpServletRequest request) {

    TianwenH5User user = userService.currentUser(readToken(request));
    return recommendationService.detail(id, query, user);
  }

  @PostMapping("/checkin")
  public Map<String, Object> checkin(HttpServletRequest request) {
    return userService.checkin(readToken(request));
  }

  @PostMapping("/unlock")
  public Map<String, Object> unlock(@RequestBody UnlockRequest body, HttpServletRequest request) {

    return userService.unlock(readToken(request), body.getRecommendationId(), body.getUnlockType());
  }

  /** 查询当前用户的已解锁赛事历史记录列表。 */
  @GetMapping("/unlocks")
  public Map<String, Object> unlocks(
      @RequestParam(defaultValue = "30") Integer limit, HttpServletRequest request) {
    return userService.unlockedHistory(readToken(request), limit == null ? 30 : limit);
  }

  @PostMapping("/orders")
  public Map<String, Object> createOrder(
      @RequestBody Map<String, Object> body, HttpServletRequest request) {
    return orderService.create(userService.currentUser(readToken(request)), body);
  }

  @GetMapping("/orders")
  public Map<String, Object> orders(HttpServletRequest request) {
    return orderService.list(userService.currentUser(readToken(request)));
  }

  @GetMapping("/orders/{orderNo}")
  public Map<String, Object> order(@PathVariable String orderNo, HttpServletRequest request) {
    return orderService.detail(userService.currentUser(readToken(request)), orderNo);
  }

  @PostMapping("/orders/{orderNo}/notify")
  public Map<String, Object> confirmOrder(
      @PathVariable String orderNo,
      @RequestHeader(value = "X-Tianwen-Notify-Secret", required = false) String secret,
      @RequestBody(required = false) Map<String, Object> body) {
    String channel = body == null ? "callback" : String.valueOf(body.getOrDefault("channel", "callback"));
    return orderService.confirmPaid(orderNo, secret, channel);
  }

  @GetMapping("/admin/predictions")
  public Map<String, Object> adminPredictions(
      @RequestParam(required = false) String date,
      @RequestParam(defaultValue = "jiebao") String model,
      @RequestHeader(value = "X-Tianwen-Admin-Key", required = false) String key) {
    requireAdminKey(key);
    return recommendationService.adminPredictions(date, model);
  }

  @GetMapping("/admin/predictions/{model}/{matchId}")
  public Map<String, Object> adminPredictionDetail(
      @PathVariable String model,
      @PathVariable String matchId,
      @RequestHeader(value = "X-Tianwen-Admin-Key", required = false) String key) {
    requireAdminKey(key);
    return recommendationService.adminPredictionDetail(model, matchId);
  }

  @GetMapping("/export/predictions")
  public Map<String, Object> exportPredictions(
      @RequestParam(required = false) String date,
      @RequestParam(defaultValue = "jiebao") String model,
      @RequestHeader(value = "X-Tianwen-Export-Key", required = false) String key) {
    String expected = properties.getExportKey();
    if (expected == null || expected.isBlank()) {
      throw new ServiceException("导出密钥未配置");
    }
    if (!sameSecret(expected, key)) {
      throw new ServiceException("导出密钥不正确");
    }
    return recommendationService.exportPredictions(date, model);
  }

  private void requireAdminKey(String key) {
    String expected = properties.resolvedAdminKey();
    if (expected == null || expected.isBlank()) {
      throw new ServiceException("管理密钥未配置");
    }
    if (!sameSecret(expected, key)) {
      throw new ServiceException("管理密钥不正确");
    }
  }

  private static boolean sameSecret(String expected, String actual) {
    String left = expected == null ? "" : expected.trim();
    String right = actual == null ? "" : actual.trim();
    if (left.isEmpty()) {
      return false;
    }
    return MessageDigest.isEqual(
        left.getBytes(StandardCharsets.UTF_8), right.getBytes(StandardCharsets.UTF_8));
  }

  private String readToken(HttpServletRequest request) {
    String token = request.getHeader("X-Tianwen-Token");
    if (token != null && !token.trim().isEmpty()) {
      return token.trim();
    }

    String authorization = request.getHeader("Authorization");
    if (authorization == null || authorization.trim().isEmpty()) {
      return "";
    }

    authorization = authorization.trim();
    if (authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
      return authorization.substring(7).trim();
    }

    return authorization;
  }

  private Map<String, Object> publicUser(TianwenH5User user) {
    if (user == null) {
      return null;
    }

    Map<String, Object> m = new LinkedHashMap<>();
    m.put("id", user.getId());
    m.put("phone", user.getPhone());
    m.put("nickname", user.getNickname() == null ? "" : user.getNickname().trim());
    m.put("avatar", user.getAvatar() == null ? "" : user.getAvatar().trim());
    m.put("balance", user.getBalance());
    m.put(
        "freeViewsRemaining",
        user.getFreeViewsRemaining() == null ? 0 : user.getFreeViewsRemaining());
    m.put("deductPoints", user.getDeductPoints() == null ? 0 : user.getDeductPoints());
    m.put("passwordAutoGenerated", Integer.valueOf(1).equals(user.getPasswordAutoGenerated()));
    m.put(
        "createdAt",
        user.getCreatedAt() == null
            ? null
            : user.getCreatedAt().format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));

    TianwenVipLevel rawLevel = TianwenVipLevel.of(user.getVipLevel());

    boolean vipActive = isVipActive(user, rawLevel);
    TianwenVipLevel effective = vipActive ? rawLevel : TianwenVipLevel.NORMAL;

    m.put("vipLevel", effective.getLevel());
    m.put("vipName", effective.getLabel());
    m.put("vipActive", vipActive);
    m.put("vipStartAt", user.getVipStartAt());
    m.put("vipExpireAt", user.getVipExpireAt());
    m.put("vipMaxFreeRate", effective.getMaxFreeRate());
    m.put("vipAllAccess", effective.isAllAccess());

    // 便于排查数据库映射/缓存问题
    m.put("rawVipLevel", rawLevel.getLevel());
    m.put("rawVipName", rawLevel.getLabel());

    return m;
  }

  private boolean isVipActive(TianwenH5User user, TianwenVipLevel level) {

    if (user == null || level == null || level == TianwenVipLevel.NORMAL) {
      return false;
    }

    LocalDateTime expireAt = user.getVipExpireAt();
    return expireAt == null || expireAt.isAfter(LocalDateTime.now());
  }
}
