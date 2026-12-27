package com.ruoyi.web.controller.tianwen;

import com.ruoyi.common.annotation.Anonymous;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.utils.ip.IpUtils;
import com.ruoyi.system.domain.SysNotice;
import com.ruoyi.system.service.ISysNoticeService;
import com.ruoyi.tianwen.config.TianwenAiProperties;
import com.ruoyi.tianwen.domain.TianwenH5User;
import com.ruoyi.tianwen.domain.TianwenVipLevel;
import com.ruoyi.tianwen.dto.AuthRequest;
import com.ruoyi.tianwen.dto.UnlockRequest;
import com.ruoyi.tianwen.service.ITianwenRecommendationService;
import com.ruoyi.tianwen.service.ITianwenUserService;
import com.ruoyi.tianwen.service.impl.TianwenAdminAccountService;
import com.ruoyi.tianwen.service.impl.TianwenAdminCommercialService;
import com.ruoyi.tianwen.service.impl.TianwenAdminSessionHelper;
import com.ruoyi.tianwen.service.impl.TianwenAiAnalysisService;
import com.ruoyi.tianwen.service.impl.TianwenAuditLogService;
import com.ruoyi.tianwen.service.impl.TianwenHeroPosterService;
import com.ruoyi.tianwen.service.impl.TianwenOpsAlertService;
import com.ruoyi.tianwen.service.impl.TianwenOrderService;
import com.ruoyi.tianwen.service.impl.TianwenPassCodeService;
import com.ruoyi.tianwen.service.impl.TianwenPassContext;
import com.ruoyi.tianwen.service.impl.TianwenSportsHubService;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Autowired;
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
  @Autowired(required = false)
  private TianwenAuditLogService auditLogService;
  @Autowired(required = false)
  private TianwenAdminSessionHelper adminSessionHelper;
  @Autowired(required = false)
  private TianwenAdminCommercialService adminCommercialService;
  @Autowired(required = false)
  private TianwenAdminAccountService adminAccountService;
  @Autowired(required = false)
  private TianwenPassCodeService passCodeService;
  @Autowired(required = false)
  private ISysNoticeService sysNoticeService;
  @Autowired(required = false)
  private TianwenSportsHubService sportsHubService;
  private static final long REGISTER_WINDOW_MS = 3600_000L;
  private static final int REGISTER_MAX_PER_IP = 5;
  private static final int MAX_REGISTER_IP_BUCKETS = 2000;
  private final ConcurrentHashMap<String, Deque<Long>> registerIpBuckets = new ConcurrentHashMap<>();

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
   * 极速赛云实时赛事、单场视频/动画直播与完场录像聚合中转接口。
   * 由服务端安全持密钥拉取并短周期缓存，供天问直播中心直连消费。
   *
   * @return 聚合数据包
   */
  @GetMapping("/sports-hub/live-feed")
  public Map<String, Object> sportsHubLiveFeed() {
    if (sportsHubService == null) {
      Map<String, Object> empty = new LinkedHashMap<>();
      empty.put("enabled", false);
      empty.put("aiRooms", java.util.Collections.emptyList());
      empty.put("matches", java.util.Collections.emptyList());
      empty.put("replays", java.util.Collections.emptyList());
      return empty;
    }
    return sportsHubService.getLiveFeedSnapshot();
  }

  /**
   * 转发天问直播间观众弹幕至极速赛云 AI 陪看引擎并获取实时回复。
   *
   * @param body 请求体（含 roomId、nickname、content）
   * @return 互动回复结果
   */
  @PostMapping("/sports-hub/danmaku")
  public Map<String, Object> sportsHubDanmaku(@RequestBody Map<String, Object> body) {
    if (sportsHubService == null) {
      return Map.of("ok", false, "msg", "服务未就绪");
    }
    String roomId = body == null ? "" : String.valueOf(body.getOrDefault("roomId", ""));
    String nickname = body == null ? "天问球迷" : String.valueOf(body.getOrDefault("nickname", "天问球迷"));
    String content = body == null ? "" : String.valueOf(body.getOrDefault("content", ""));
    return sportsHubService.sendDanmaku(roomId, nickname, content);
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
      try {
        Map<String, Object> detail = recommendationService.detail(id.trim(), Map.of(), null);
        Object aiObj = detail != null ? detail.get("aiAnalysis") : null;
        if (aiObj == null && detail != null && detail.get("item") instanceof Map<?, ?> itemMap) {
          aiObj = itemMap.get("aiAnalysis");
        }
        if (aiObj instanceof Map<?, ?> aiMap && !Boolean.TRUE.equals(aiMap.get("locked"))) {
          text = extractMatchSpeech(aiMap, cleanLang);
        }
      } catch (ServiceException ignored) {
        return ResponseEntity.noContent().build();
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

  /**
   * 上传每日焦点赛事轮播海报（支持中英双语 WebP/PNG/JPG，兼容定时任务密钥与管理员 Google SSO 会话）。
   */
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
      @RequestParam(value = "date", required = false) String date,
      HttpServletRequest request) {
    requireAdminKeyOrSso(key, request);
    Map<String, Object> res = heroPosterService.savePoster(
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
    recordAudit("admin", "HERO_POSTER_UPLOAD", resolveAdminActor(request), matchId, request, Map.of("sport", String.valueOf(sport)));
    return res;
  }

  /**
   * 清理过期焦点赛事轮播海报（兼容定时任务密钥与管理员 Google SSO 会话）。
   */
  @PostMapping("/admin/hero-posters/prune")
  public Map<String, Object> pruneHeroPosters(
      @RequestHeader(value = "X-Tianwen-Admin-Key", required = false) String key,
      @RequestParam(value = "keepDays", required = false) Integer keepDays,
      HttpServletRequest request) {
    requireAdminKeyOrSso(key, request);
    Map<String, Object> res = heroPosterService.pruneExpired(keepDays);
    recordAudit("admin", "HERO_POSTER_PRUNE", resolveAdminActor(request), String.valueOf(keepDays), request, null);
    return res;
  }

  /** 拉取全部赛前/滚球/近期完场 AI 分析候选场次（供批量预生成脚本增量比对，兼容管理员 Google SSO 会话）。 */
  @GetMapping("/admin/ai-analysis/candidates")
  public Map<String, Object> aiAnalysisCandidates(
      @RequestHeader(value = "X-Tianwen-Admin-Key", required = false) String key,
      @RequestParam(value = "includeSettledHours", defaultValue = "18") Integer includeSettledHours,
      @RequestParam(value = "limit", defaultValue = "300") Integer limit,
      HttpServletRequest request) {
    requireAdminKeyOrSso(key, request);
    return recommendationService.collectAiAnalysisCandidates(
        includeSettledHours == null ? 18 : includeSettledHours, limit == null ? 300 : limit);
  }

  /** 批量写入或更新单场 AI 深度拆解 JSON（兼容定时任务密钥与管理员 Google SSO 会话）。 */
  @SuppressWarnings("unchecked")
  @PostMapping("/admin/ai-analysis/upsert")
  public Map<String, Object> upsertAiAnalyses(
      @RequestHeader(value = "X-Tianwen-Admin-Key", required = false) String key,
      @RequestBody Map<String, Object> body,
      HttpServletRequest request) {
    requireAdminKeyOrSso(key, request);
    Object itemsObj = body == null ? null : body.get("items");
    java.util.List<Map<String, Object>> items =
        itemsObj instanceof java.util.List<?> list
            ? (java.util.List<Map<String, Object>>) list
            : java.util.List.of();
    boolean force = body != null && Boolean.TRUE.equals(body.get("force"));
    Map<String, Object> res = aiAnalysisService.upsertAnalyses(items, force);
    recordAudit("admin", "AI_BATCH_UPSERT", resolveAdminActor(request), "count=" + items.size(), request, Map.of("force", force));
    return res;
  }

  /** 更新每日盘路早报与战绩风向标（兼容定时任务密钥与管理员 Google SSO 会话）。 */
  @PostMapping("/admin/ai-analysis/briefing")
  public Map<String, Object> upsertAiBriefing(
      @RequestHeader(value = "X-Tianwen-Admin-Key", required = false) String key,
      @RequestBody Map<String, Object> body,
      HttpServletRequest request) {
    requireAdminKeyOrSso(key, request);
    Map<String, Object> res = aiAnalysisService.upsertDailyBriefing(body);
    recordAudit("admin", "AI_BRIEFING_UPDATE", resolveAdminActor(request), "daily-briefing", request, null);
    return res;
  }

  /** 上传每日早报或焦点赛事中英双语语音解说（兼容定时任务密钥与管理员 Google SSO 会话）。 */
  @PostMapping(value = "/admin/ai-analysis/audio", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  public Map<String, Object> uploadAiAudio(
      @RequestHeader(value = "X-Tianwen-Admin-Key", required = false) String key,
      @RequestParam(value = "scope", defaultValue = "daily") String scope,
      @RequestParam(value = "entryKey", required = false) String entryKey,
      @RequestParam(value = "date", required = false) String date,
      @RequestParam(value = "fileZh", required = false) MultipartFile fileZh,
      @RequestParam(value = "fileEn", required = false) MultipartFile fileEn,
      HttpServletRequest request) {
    requireAdminKeyOrSso(key, request);
    Map<String, Object> res = aiAnalysisService.saveAudio(scope, entryKey, date, fileZh, fileEn);
    recordAudit("admin", "AI_AUDIO_UPLOAD", resolveAdminActor(request), entryKey == null ? scope : entryKey, request, null);
    return res;
  }

  /**
   * 清理过期 AI 深度拆解缓存（兼容定时任务密钥与管理员 Google SSO 会话）。
   */
  @PostMapping("/admin/ai-analysis/prune")
  public Map<String, Object> pruneAiAnalyses(
      @RequestHeader(value = "X-Tianwen-Admin-Key", required = false) String key,
      @RequestParam(value = "keepDays", required = false) Integer keepDays,
      HttpServletRequest request) {
    requireAdminKeyOrSso(key, request);
    Map<String, Object> res = aiAnalysisService.pruneExpired(keepDays);
    recordAudit("admin", "AI_ANALYSIS_PRUNE", resolveAdminActor(request), String.valueOf(keepDays), request, null);
    return res;
  }

  /**
   * 提取客户端真实公网 IP，仅当直连对端为回环或受信任内网反向代理时才采信转发请求头，防止伪造 IP 绕过限流。
   *
   * @param request HTTP 请求对象
   * @return 规范化后的客户端 IP 字符串
   */
  private static String resolveClientIp(HttpServletRequest request) {
    if (request == null) {
      return "";
    }
    String remoteAddr = request.getRemoteAddr() == null ? "" : request.getRemoteAddr().trim();
    if (!IpUtils.isTrustedProxy(remoteAddr)) {
      return remoteAddr;
    }
    String cfIp = request.getHeader("CF-Connecting-IP");
    if (cfIp != null && !cfIp.isBlank()) {
      return cfIp.trim();
    }
    String realIp = request.getHeader("X-Real-IP");
    if (realIp != null && !realIp.isBlank()) {
      return realIp.trim();
    }
    String xff = request.getHeader("X-Forwarded-For");
    if (xff != null && !xff.isBlank()) {
      return xff.split(",")[0].trim();
    }
    return remoteAddr;
  }

  /**
   * 校验同一 IP 1 小时内的注册频次是否超出阈值，防止自动化脚本批量刷号。
   *
   * @param clientIp 客户端真实 IP
   * @return 未超限返回 true，超限返回 false
   */
  private boolean allowRegisterByIp(String clientIp) {
    if (clientIp == null || clientIp.isBlank()) {
      return true;
    }
    long now = System.currentTimeMillis();
    if (registerIpBuckets.size() >= MAX_REGISTER_IP_BUCKETS) {
      registerIpBuckets.entrySet().removeIf(entry -> {
        Deque<Long> dq = entry.getValue();
        synchronized (dq) {
          while (!dq.isEmpty() && now - dq.peekFirst() > REGISTER_WINDOW_MS) {
            dq.pollFirst();
          }
          return dq.isEmpty();
        }
      });
    }
    Deque<Long> bucket = registerIpBuckets.computeIfAbsent(clientIp, k -> new ArrayDeque<>());
    synchronized (bucket) {
      while (!bucket.isEmpty() && now - bucket.peekFirst() > REGISTER_WINDOW_MS) {
        bucket.pollFirst();
      }
      if (bucket.size() >= REGISTER_MAX_PER_IP) {
        return false;
      }
      bucket.addLast(now);
      return true;
    }
  }

  private final java.util.concurrent.ConcurrentHashMap<String, java.util.Deque<Long>> loginIpHits =
      new java.util.concurrent.ConcurrentHashMap<>();

  private boolean allowLoginByIp(String clientIp) {
    String key = (clientIp == null || clientIp.isBlank()) ? "unknown" : clientIp.trim();
    long now = System.currentTimeMillis();
    long windowStart = now - 60_000L;
    java.util.Deque<Long> q = loginIpHits.computeIfAbsent(key, k -> new java.util.ArrayDeque<>());
    synchronized (q) {
      while (!q.isEmpty() && q.peekFirst() < windowStart) {
        q.pollFirst();
      }
      if (q.size() >= 20) {
        return false;
      }
      q.addLast(now);
      return true;
    }
  }

  @PostMapping("/auth/register")
  public Map<String, Object> register(@RequestBody(required = false) AuthRequest body, HttpServletRequest request) {
    if (body == null) {
      throw new ServiceException("请求参数不能为空", 400);
    }
    String clientIp = resolveClientIp(request);
    String phone = body.getPhone() == null ? "" : body.getPhone().trim();
    if (!allowRegisterByIp(clientIp)) {
      recordAudit("risk_block", "H5_REGISTER_RATE_LIMITED", phone, phone, request,
          Map.of("reason", "单 IP 1 小时内注册超过 5 次"));
      if (opsAlertService != null) {
        opsAlertService.notifyRegisterBlocked(phone, clientIp, "单 IP 1 小时内注册超过 5 次");
      }
      throw new ServiceException("当前网络注册过于频繁，请稍后再试");
    }
    Map<String, Object> res = userService.register(body.getPhone(), body.getPassword());
    recordAudit("auth", "H5_REGISTER", phone, phone, request, Map.of("phone", phone));
    return res;
  }

  /**
   * 校验 H5 用户登录凭证并签发业务令牌，校验失败时记录安全审计日志。
   *
   * @param body    登录请求体
   * @param request HTTP 请求对象
   * @return 登录令牌与用户信息
   */
  @PostMapping("/auth/login")
  public Map<String, Object> login(@RequestBody(required = false) AuthRequest body, HttpServletRequest request) {
    if (body == null) {
      throw new ServiceException("请求参数不能为空", 400);
    }
    if (!allowLoginByIp(resolveClientIp(request))) {
      throw new ServiceException("登录尝试过于频繁，请稍后再试", 429);
    }
    String phone = body.getPhone() == null ? "" : body.getPhone().trim();
    String password = body.getPassword() == null ? "" : body.getPassword().trim();
    if (phone.isEmpty() || password.isEmpty()) {
      throw new ServiceException("请输入手机号和登录密码", 400);
    }
    try {
      return userService.login(phone, password);
    } catch (RuntimeException ex) {
      recordAudit("auth", "H5_LOGIN_FAILED", phone, phone, request,
          Map.of("reason", ex.getMessage() == null ? "登录校验失败" : ex.getMessage()));
      throw ex;
    }
  }

  /** 修改或首次设置独立登录密码（Google SSO 用户首次设置可免填原密码）。 */
  @PostMapping("/auth/password")
  public Map<String, Object> updatePassword(
      @RequestBody(required = false) Map<String, String> body, HttpServletRequest request) {
    if (body == null) {
      throw new ServiceException("请求参数不能为空", 400);
    }
    String oldPassword = body.getOrDefault("oldPassword", "");
    String newPassword = body.getOrDefault("newPassword", "");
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

  /**
   * 校验由 auth.kitspry.com 签发的 Telegram Mini App 短期免密断言并签发天问体育业务令牌。
   *
   * @param body 请求体，包含 {@code ssoToken}
   * @param request HTTP 请求对象
   * @return 校验通过时返回 {@code { code: 200, token, user }}，否则返回 401
   */
  @PostMapping("/auth/telegram-sso")
  public ResponseEntity<Map<String, Object>> authTelegramSso(
      @RequestBody(required = false) Map<String, Object> body,
      HttpServletRequest request) {
    String ssoToken = body == null ? "" : String.valueOf(body.getOrDefault("ssoToken", "")).trim();
    String origin = resolvePublicOrigin(request);
    SsoClaims claims = verifyKitsprySsoClaims(ssoToken, origin);
    if (claims == null && !"https://sports.kitspry.com".equals(origin)) {
      claims = verifyKitsprySsoClaims(ssoToken, "https://sports.kitspry.com");
    }
    if (claims == null) {
      return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
          .header("Cache-Control", "no-store")
          .body(Map.of("code", 401, "msg", "Telegram 登录凭证无效或已过期"));
    }
    Map<String, Object> res = userService.loginOrRegisterByGoogle(claims.email, claims.name, claims.picture);
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("code", 200);
    out.put("token", res.get("token"));
    out.put("user", res.get("user"));
    return ResponseEntity.ok().header("Cache-Control", "no-store").body(out);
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
    Map<String, Object> res = userService.loginExistingByGoogle(claims.email, claims.name, claims.picture);
    if (res == null) {
      return ResponseEntity.ok().header("Cache-Control", "no-store").body(unauth);
    }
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

  /**
   * 解析期望的请求源站地址，优先使用固定配置源站，仅在直连对端受信任且主机位于允许域名白名单时采信 {@code Origin}。
   *
   * @param request HTTP 请求对象
   * @return 规范化后的受信任源站地址
   */
  private String resolveExpectedOrigin(HttpServletRequest request) {
    String configured = properties == null ? "" : properties.resolvedPublicOrigin();
    if (!configured.isEmpty()) {
      return configured;
    }
    if (request != null && IpUtils.isTrustedProxy(request.getRemoteAddr())) {
      String originHeader = request.getHeader("Origin");
      String safeOrigin = parseAllowedOrigin(originHeader);
      if (!safeOrigin.isEmpty()) {
        return safeOrigin;
      }
    }
    return resolvePublicOrigin(request);
  }

  /**
   * 解析公开访问源站地址，优先使用固定配置源站，并仅在受信任代理且主机命中白名单时采信转发主机头。
   *
   * @param request HTTP 请求对象
   * @return 规范化后的公开访问源站地址
   */
  private String resolvePublicOrigin(HttpServletRequest request) {
    String configured = properties == null ? "" : properties.resolvedPublicOrigin();
    if (!configured.isEmpty()) {
      return configured;
    }
    if (request == null) {
      return "https://sports.kitspry.com";
    }
    boolean trustedProxy = IpUtils.isTrustedProxy(request.getRemoteAddr());
    String host = null;
    if (trustedProxy) {
      host = request.getHeader("X-Forwarded-Host");
      if (host != null && host.contains(",")) {
        host = host.split(",")[0].trim();
      }
    }
    if (host == null || host.isBlank()) {
      host = request.getHeader("Host");
      if (host != null && host.contains(",")) {
        host = host.split(",")[0].trim();
      }
    }
    if (host != null && !host.isBlank()) {
      host = host.trim();
      if (properties == null || properties.isAllowedHost(host)) {
        if (host.startsWith("127.0.0.1") || host.startsWith("localhost")) {
          return "http://" + host;
        }
        String proto = null;
        if (trustedProxy) {
          proto = request.getHeader("X-Forwarded-Proto");
          if (proto != null && proto.contains(",")) {
            proto = proto.split(",")[0].trim();
          }
        }
        String safeProto = ("http".equalsIgnoreCase(proto)) ? "http" : "https";
        return safeProto + "://" + host;
      }
    }
    return "https://sports.kitspry.com";
  }

  private String parseAllowedOrigin(String rawOrigin) {
    if (rawOrigin == null || rawOrigin.isBlank()) {
      return "";
    }
    String trimmed = rawOrigin.trim().replaceAll("/+$", "");
    try {
      java.net.URI uri = java.net.URI.create(trimmed);
      String scheme = uri.getScheme();
      String host = uri.getHost();
      if (scheme == null || host == null) {
        return "";
      }
      if (!"https".equalsIgnoreCase(scheme) && !"http".equalsIgnoreCase(scheme)) {
        return "";
      }
      if (uri.getRawUserInfo() != null) {
        return "";
      }
      int port = uri.getPort();
      String hostWithPort = port > 0 ? (host + ":" + port) : host;
      if (properties != null && !properties.isAllowedHost(hostWithPort)) {
        return "";
      }
      return scheme.toLowerCase(java.util.Locale.ROOT) + "://" + hostWithPort.toLowerCase(java.util.Locale.ROOT);
    } catch (Exception ignored) {
      return "";
    }
  }

  /**
   * 统一认证断言解析结果，包含已校验邮箱、Google 昵称与头像地址。
   */
  public static final class SsoClaims {
    public final String email;
    public final String name;
    public final String picture;

    public SsoClaims(String email, String name, String picture) {
      this.email = email;
      this.name = name;
      this.picture = picture;
    }
  }

  /**
   * 严格按 fail-closed 契约校验 {@code auth.kitspry.com} 下发的 HMAC-SHA256 短期 SSO 断言。
   *
   * <p>强制校验证书签发方 {@code iss == "auth.kitspry.com"}、{@code email_verified == true}、
   * 数值型过期时间 {@code exp > nowSec}，以及在指定 {@code expectedOrigin} 时强制校验 {@code aud} 完全一致。
   *
   * @param ssoToken 原始 {@code sso_token} 字符串（{@code base64url(payload).hmac_sha256_hex}）
   * @param sharedSecret 服务端共享密钥 {@code SSO_SHARED_SECRET}
   * @param expectedOrigin 期望回调源站（非空时强校验 {@code aud} 字段）
   * @return 校验通过时返回包含归一化邮箱、昵称与头像的 {@link SsoClaims}，否则返回 {@code null}
   */
  public static SsoClaims verifyKitsprySsoToken(
      String ssoToken, String sharedSecret, String expectedOrigin) {
    String secret = sharedSecret == null ? "" : sharedSecret.trim();
    if (secret.isEmpty() || ssoToken == null || !ssoToken.contains(".")) {
      return null;
    }
    int idx = ssoToken.lastIndexOf('.');
    if (idx <= 0) {
      return null;
    }
    String bodyB64 = ssoToken.substring(0, idx);
    String sig = ssoToken.substring(idx + 1).trim().toLowerCase(java.util.Locale.ROOT);
    if (sig.isEmpty()) {
      return null;
    }
    try {
      javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
      mac.init(
          new javax.crypto.spec.SecretKeySpec(
              secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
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
      Object expRaw = obj.get("exp");
      if (!(expRaw instanceof Number)) {
        return null;
      }
      long exp = ((Number) expRaw).longValue();
      long nowSec = System.currentTimeMillis() / 1000L;
      if (exp <= nowSec) {
        return null;
      }
      if (expectedOrigin != null && !expectedOrigin.isBlank()) {
        String aud = obj.getString("aud");
        String cleanAud = aud == null ? "" : aud.trim().replaceAll("/+$", "");
        String cleanExp = expectedOrigin.trim().replaceAll("/+$", "");
        if (cleanAud.isEmpty() || !cleanAud.equals(cleanExp)) {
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
          email.trim().toLowerCase(java.util.Locale.ROOT),
          name == null ? "" : name.trim(),
          picture == null ? "" : picture.trim());
    } catch (Exception e) {
      return null;
    }
  }

  /** 校验 auth.kitspry.com HMAC-SHA256 签名并提取邮箱、昵称与头像。 */
  private SsoClaims verifyKitsprySsoClaims(String ssoToken, String expectedOrigin) {
    return verifyKitsprySsoToken(ssoToken, properties.resolvedSsoSharedSecret(), expectedOrigin);
  }

  private static final String ADMIN_SESSION_COOKIE = "tw_admin_session";
  private static final String ADMIN_SESSION_TYP = "tw_admin_session";
  private static final long ADMIN_SESSION_TTL_SEC = 7L * 24 * 60 * 60;
  private static final String ADMIN_FORBIDDEN_MSG = "当前账号暂无访问权限";
  private final ConcurrentHashMap<String, Long> fallbackRevokedTokens = new ConcurrentHashMap<>();

  /**
   * 管理员 Google SSO 会话校验结果枚举。
   */
  private enum AdminSessionState {
    ALLOWED,
    UNAUTHENTICATED,
    FORBIDDEN
  }

  /**
   * 管理员 Google SSO 会话校验快照。
   */
  private static final class AdminSessionResult {
    final AdminSessionState state;
    final SsoClaims claims;

    AdminSessionResult(AdminSessionState state, SsoClaims claims) {
      this.state = state;
      this.claims = claims;
    }
  }

  /**
   * 跳转到统一登录中心发起天问 AI 分析后台管理员 Google 登录。
   *
   * @param returnTo 可选前端回跳目标（启用 {@code direct=1} 且与当前站同源时直接回跳目标地址）
   * @param next 可选站内安全回跳相对路径（经 {@code sso-callback} 写入 HttpOnly 会话后跳转）
   * @param direct 为 {@code 1} 时由前端页面直接接收 {@code sso_token} 并调用 {@code sso-exchange}
   * @param prompt Google 账号选择提示策略（默认 {@code select_account}）
   * @param request HTTP 请求对象
   * @return 302 重定向到 {@code auth.kitspry.com/login}
   */
  @GetMapping("/admin/auth/google")
  public ResponseEntity<Void> adminAuthGoogle(
      @RequestParam(value = "return_to", required = false) String returnTo,
      @RequestParam(value = "next", required = false) String next,
      @RequestParam(value = "direct", required = false) String direct,
      @RequestParam(value = "prompt", required = false) String prompt,
      HttpServletRequest request) {
    String origin = resolvePublicOrigin(request);
    String resolvedPrompt = prompt == null ? "" : prompt.trim();
    if (!"none".equals(resolvedPrompt) && !"login".equals(resolvedPrompt)) {
      resolvedPrompt = "select_account";
    }
    String callbackTarget;
    if ("1".equals(direct) && isSafeSameOriginUrl(returnTo, origin)) {
      callbackTarget = returnTo.trim();
    } else {
      String candidateNext = (next != null && !next.isBlank()) ? next : returnTo;
      String safeNext = sanitizeAdminNextPath(candidateNext, origin);
      callbackTarget = origin + "/api/h5/admin/auth/sso-callback";
      if (!"/tianwen-admin.html".equals(safeNext)) {
        callbackTarget += "?next=" + java.net.URLEncoder.encode(safeNext, StandardCharsets.UTF_8);
      }
    }
    String target = properties.resolvedSsoBaseUrl()
        + "/login?return_to="
        + java.net.URLEncoder.encode(callbackTarget, StandardCharsets.UTF_8)
        + "&prompt="
        + java.net.URLEncoder.encode(resolvedPrompt, StandardCharsets.UTF_8);
    return ResponseEntity.status(HttpStatus.FOUND)
        .header("Location", target)
        .header("Cache-Control", "no-store")
        .build();
  }

  /**
   * 接收统一登录中心管理员回调，校验签名与白名单并签发 HttpOnly 管理员会话 Cookie。
   *
   * <p>非白名单 Google 账号一律返回 HTTP 403「当前账号暂无访问权限」，且绝不写入会话 Cookie。
   *
   * @param ssoToken 统一登录中心颁发的短期断言令牌
   * @param ssoSilent 静默探测未登录标识（{@code 0} 表示未登录）
   * @param next 可选站内回跳路径
   * @param request HTTP 请求对象
   * @return 成功时 302 跳回分析后台并写入 {@code tw_admin_session}，失败返回 401/403 或回跳错误态
   */
  @GetMapping("/admin/auth/sso-callback")
  public ResponseEntity<?> adminAuthSsoCallback(
      @RequestParam(value = "sso_token", required = false) String ssoToken,
      @RequestParam(value = "sso_silent", required = false) String ssoSilent,
      @RequestParam(value = "next", required = false) String next,
      HttpServletRequest request) {
    String origin = resolvePublicOrigin(request);
    String safeNext = sanitizeAdminNextPath(next, origin);
    if ("0".equals(ssoSilent)) {
      return ResponseEntity.status(HttpStatus.FOUND)
          .header("Location", appendQueryParam(safeNext, "sso_silent", "0"))
          .header("Cache-Control", "no-store")
          .build();
    }
    SsoClaims claims = verifyKitsprySsoClaims(ssoToken, origin);
    if (claims == null) {
      if (prefersHtmlResponse(request)) {
        return ResponseEntity.status(HttpStatus.FOUND)
            .header("Location", appendQueryParam(safeNext, "error", "invalid"))
            .header("Cache-Control", "no-store")
            .build();
      }
      return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
          .header("Cache-Control", "no-store")
          .body(Map.of("code", 401, "msg", "Google 登录凭证无效或已过期"));
    }
    if (!properties.isAdminEmailAllowed(claims.email)) {
      recordAudit("risk_block", "ADMIN_SSO_FORBIDDEN", claims.email, claims.email, request,
          Map.of("reason", "非管理员白名单邮箱尝试回调登录"));
      if (prefersHtmlResponse(request)) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
            .header("Cache-Control", "no-store")
            .contentType(new MediaType("text", "html", StandardCharsets.UTF_8))
            .body(renderAdminForbiddenHtml(safeNext));
      }
      return ResponseEntity.status(HttpStatus.FORBIDDEN)
          .header("Cache-Control", "no-store")
          .body(Map.of("code", 403, "msg", ADMIN_FORBIDDEN_MSG));
    }
    if (adminAccountService != null) {
      adminAccountService.syncGoogleSsoAdmin(claims.email, claims.name, resolveClientIp(request));
    }
    String sessionToken = signAdminSessionToken(claims);
    if (sessionToken.isEmpty()) {
      return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
          .header("Cache-Control", "no-store")
          .body(Map.of("code", 500, "msg", "统一认证密钥未配置"));
    }
    recordAudit("auth", "ADMIN_SSO_LOGIN", claims.email, claims.email, request,
        Map.of("name", claims.name == null ? "" : claims.name));
    return ResponseEntity.status(HttpStatus.FOUND)
        .header("Location", safeNext)
        .header("Cache-Control", "no-store")
        .header("Set-Cookie", buildAdminSessionCookie(sessionToken, origin, ADMIN_SESSION_TTL_SEC))
        .build();
  }

  /**
   * 供 UniApp H5/App 分析后台用短期 {@code sso_token} 换取管理员签名 Bearer 令牌及会话 Cookie。
   *
   * @param body 包含 {@code ssoToken}（或 {@code sso_token}）的请求体
   * @param request HTTP 请求对象
   * @return 校验通过返回 200 及 {@code token}/{@code admin}，凭证无效返回 401，非白名单返回 403
   */
  @PostMapping("/admin/auth/sso-exchange")
  public ResponseEntity<Map<String, Object>> adminAuthSsoExchange(
      @RequestBody(required = false) Map<String, Object> body, HttpServletRequest request) {
    String ssoToken = "";
    if (body != null) {
      Object tok = body.get("ssoToken");
      if (tok == null) {
        tok = body.get("sso_token");
      }
      ssoToken = tok == null ? "" : String.valueOf(tok).trim();
    }
    String expectedOrigin = resolveExpectedOrigin(request);
    SsoClaims claims = verifyKitsprySsoClaims(ssoToken, expectedOrigin);
    if (claims == null) {
      return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
          .header("Cache-Control", "no-store")
          .body(Map.of("code", 401, "msg", "Google 登录凭证无效或已过期"));
    }
    if (!properties.isAdminEmailAllowed(claims.email)) {
      recordAudit("risk_block", "ADMIN_SSO_FORBIDDEN", claims.email, claims.email, request,
          Map.of("reason", "非管理员白名单邮箱尝试换票登录"));
      return ResponseEntity.status(HttpStatus.FORBIDDEN)
          .header("Cache-Control", "no-store")
          .body(Map.of("code", 403, "msg", ADMIN_FORBIDDEN_MSG));
    }
    if (adminAccountService != null) {
      adminAccountService.syncGoogleSsoAdmin(claims.email, claims.name, resolveClientIp(request));
    }
    String sessionToken = signAdminSessionToken(claims);
    if (sessionToken.isEmpty()) {
      return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
          .header("Cache-Control", "no-store")
          .body(Map.of("code", 500, "msg", "统一认证密钥未配置"));
    }
    recordAudit("auth", "ADMIN_SSO_LOGIN", claims.email, claims.email, request,
        Map.of("name", claims.name == null ? "" : claims.name));
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("code", 200);
    out.put("token", sessionToken);
    out.put("admin", buildAdminProfile(claims));
    return ResponseEntity.ok()
        .header("Cache-Control", "no-store")
        .header("Set-Cookie", buildAdminSessionCookie(sessionToken, expectedOrigin, ADMIN_SESSION_TTL_SEC))
        .body(out);
  }

  /**
   * 查询当前分析后台管理员登录态，每次请求均实时重验白名单或已审批账号状态与签名。
   *
   * @param request HTTP 请求对象
   * @return 已授权返回 200 及管理员信息，未登录返回 200(authenticated=false)，无权限返回 403
   */
  @GetMapping("/admin/auth/me")
  public ResponseEntity<Map<String, Object>> adminAuthMe(HttpServletRequest request) {
    if (adminSessionHelper != null) {
      TianwenAdminSessionHelper.AdminSession session = adminSessionHelper.resolveSession(request);
      if (session.state == TianwenAdminSessionHelper.SessionState.FORBIDDEN) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
            .header("Cache-Control", "no-store")
            .body(Map.of("code", 403, "authenticated", false, "msg", ADMIN_FORBIDDEN_MSG));
      }
      if (!session.isAllowed()) {
        return ResponseEntity.ok()
            .header("Cache-Control", "no-store")
            .body(Map.of("code", 200, "authenticated", false, "msg", "请先登录管理员账号"));
      }
      Map<String, Object> admin = new LinkedHashMap<>();
      admin.put("username", session.username.isEmpty() ? session.email : session.username);
      admin.put("email", session.email);
      admin.put("name", session.name.isEmpty() ? session.email : session.name);
      admin.put("picture", session.picture);
      admin.put("role", session.role);
      admin.put("source", session.source);
      if (adminAccountService != null) {
        admin.put("pendingCount", adminAccountService.getPendingCount());
      }
      Map<String, Object> out = new LinkedHashMap<>();
      out.put("code", 200);
      out.put("authenticated", true);
      out.put("admin", admin);
      return ResponseEntity.ok().header("Cache-Control", "no-store").body(out);
    }
    AdminSessionResult session = resolveAdminSession(request);
    if (session.state == AdminSessionState.FORBIDDEN) {
      return ResponseEntity.status(HttpStatus.FORBIDDEN)
          .header("Cache-Control", "no-store")
          .body(Map.of("code", 403, "authenticated", false, "msg", ADMIN_FORBIDDEN_MSG));
    }
    if (session.state != AdminSessionState.ALLOWED || session.claims == null) {
      return ResponseEntity.ok()
          .header("Cache-Control", "no-store")
          .body(Map.of("code", 200, "authenticated", false, "msg", "请先登录管理员账号"));
    }
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("code", 200);
    out.put("authenticated", true);
    out.put("admin", buildAdminProfile(session.claims));
    return ResponseEntity.ok().header("Cache-Control", "no-store").body(out);
  }

  /**
   * 管理员账号或邮箱密码登录接口，含同 IP 15 分钟 10 次防爆破限流与审批状态拦截。
   *
   * @param body    请求体（account 或 username, password）
   * @param request HTTP 请求对象
   * @return 登录成功签发 HttpOnly {@code tw_admin_session} Cookie，待审或停用返回 403
   */
  @PostMapping("/admin/auth/login")
  public ResponseEntity<Map<String, Object>> adminAuthPasswordLogin(
      @RequestBody(required = false) Map<String, Object> body, HttpServletRequest request) {
    if (adminAccountService == null || adminSessionHelper == null) {
      return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
          .header("Cache-Control", "no-store")
          .body(Map.of("code", 503, "msg", "账号认证服务未装配"));
    }
    String account = "";
    String password = "";
    if (body != null) {
      Object acc = body.get("account");
      if (acc == null) {
        acc = body.get("username");
      }
      account = acc == null ? "" : String.valueOf(acc).trim();
      Object pwd = body.get("password");
      password = pwd == null ? "" : String.valueOf(pwd);
    }
    TianwenAdminAccountService.LoginOutcome outcome =
        adminAccountService.loginWithPassword(account, password, resolveClientIp(request));
    if (!outcome.isSuccess()) {
      return ResponseEntity.status(outcome.httpStatus())
          .header("Cache-Control", "no-store")
          .body(Map.of("code", outcome.httpStatus(), "msg", outcome.message()));
    }
    String sessionToken = adminSessionHelper.signSessionToken(
        outcome.username(),
        outcome.email(),
        outcome.displayName(),
        "",
        outcome.role(),
        outcome.source(),
        outcome.sessionFingerprint(),
        ADMIN_SESSION_TTL_SEC);
    if (sessionToken.isEmpty()) {
      return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
          .header("Cache-Control", "no-store")
          .body(Map.of("code", 500, "msg", "统一认证密钥未配置"));
    }
    String origin = resolvePublicOrigin(request);
    Map<String, Object> admin = new LinkedHashMap<>();
    admin.put("username", outcome.username());
    admin.put("email", outcome.email().isEmpty() ? outcome.username() : outcome.email());
    admin.put("name", outcome.displayName());
    admin.put("picture", "");
    admin.put("role", outcome.role());
    admin.put("source", outcome.source());
    admin.put("pendingCount", adminAccountService.getPendingCount());
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("code", 200);
    out.put("msg", "登录成功");
    out.put("token", sessionToken);
    out.put("admin", admin);
    return ResponseEntity.ok()
        .header("Cache-Control", "no-store")
        .header("Set-Cookie", buildAdminSessionCookie(sessionToken, origin, ADMIN_SESSION_TTL_SEC))
        .body(out);
  }

  /**
   * 公开提交管理后台账号注册申请（同 IP 每小时限 5 次），默认落库待审批并推送私密运营提醒。
   *
   * @param body    请求体（username, email, displayName, password, applyNote）
   * @param request HTTP 请求对象
   * @return 申请受理结果
   */
  @PostMapping("/admin/auth/register-apply")
  public ResponseEntity<Map<String, Object>> adminAuthRegisterApply(
      @RequestBody(required = false) Map<String, Object> body, HttpServletRequest request) {
    if (adminAccountService == null) {
      return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
          .header("Cache-Control", "no-store")
          .body(Map.of("code", 503, "msg", "账号认证服务未装配"));
    }
    return ResponseEntity.ok()
        .header("Cache-Control", "no-store")
        .body(adminAccountService.registerApply(body, resolveClientIp(request)));
  }

  /**
   * 查询当前登录管理员的个人中心档案信息。
   *
   * @param request HTTP 请求对象
   * @return 个人资料响应
   */
  @GetMapping("/admin/auth/profile")
  public ResponseEntity<Map<String, Object>> adminAuthProfile(HttpServletRequest request) {
    if (adminSessionHelper == null || adminAccountService == null) {
      return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
          .header("Cache-Control", "no-store")
          .body(Map.of("code", 503, "msg", "账号认证服务未装配"));
    }
    TianwenAdminSessionHelper.AdminSession session = adminSessionHelper.resolveSession(request);
    ResponseEntity<Map<String, Object>> denied = adminSessionHelper.buildUnauthorizedResponse(session);
    if (denied != null) {
      return denied;
    }
    return ResponseEntity.ok()
        .header("Cache-Control", "no-store")
        .body(adminAccountService.getProfile(session));
  }

  /**
   * 更新当前登录管理员的显示姓名或设置/修改独立登录密码。
   *
   * @param body    请求体（displayName, oldPassword, newPassword）
   * @param request HTTP 请求对象
   * @return 更新后的个人资料响应
   */
  @PostMapping("/admin/auth/password")
  public ResponseEntity<Map<String, Object>> adminAuthUpdatePassword(
      @RequestBody(required = false) Map<String, Object> body, HttpServletRequest request) {
    if (adminSessionHelper == null || adminAccountService == null) {
      return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
          .header("Cache-Control", "no-store")
          .body(Map.of("code", 503, "msg", "账号认证服务未装配"));
    }
    TianwenAdminSessionHelper.AdminSession session = adminSessionHelper.resolveSession(request);
    ResponseEntity<Map<String, Object>> denied = adminSessionHelper.buildUnauthorizedResponse(session);
    if (denied != null) {
      return denied;
    }
    return ResponseEntity.ok()
        .header("Cache-Control", "no-store")
        .body(adminAccountService.updatePasswordAndProfile(session, body, resolveClientIp(request)));
  }

  /**
   * 查询当前登录管理员本人的近 10 条中文操作记录。
   *
   * @param limit   最大返回条数（默认 10）
   * @param request HTTP 请求对象
   * @return 个人近期中文操作记录列表
   */
  @GetMapping("/admin/auth/my-logs")
  public ResponseEntity<Map<String, Object>> adminAuthMyLogs(
      @RequestParam(value = "limit", defaultValue = "10") int limit,
      HttpServletRequest request) {
    if (adminSessionHelper == null || adminAccountService == null) {
      return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
          .header("Cache-Control", "no-store")
          .body(Map.of("code", 503, "msg", "账号认证服务未装配"));
    }
    TianwenAdminSessionHelper.AdminSession session = adminSessionHelper.resolveSession(request);
    ResponseEntity<Map<String, Object>> denied = adminSessionHelper.buildUnauthorizedResponse(session);
    if (denied != null) {
      return denied;
    }
    return ResponseEntity.ok()
        .header("Cache-Control", "no-store")
        .body(adminAccountService.listMyLogs(session, limit));
  }

  /**
   * 分页查询后台管理员账号与待审批列表（默认 10 条/页）。
   *
   * @param status   状态筛选（ALL / PENDING / ACTIVE / DISABLED）
   * @param q        搜索关键词
   * @param page     页码
   * @param pageSize 每页条数
   * @param request  HTTP 请求对象
   * @return 分页账号数据及各状态统计
   */
  @GetMapping("/admin/accounts")
  public ResponseEntity<Map<String, Object>> adminListAccounts(
      @RequestParam(value = "status", defaultValue = "ALL") String status,
      @RequestParam(value = "q", required = false) String q,
      @RequestParam(value = "page", defaultValue = "1") int page,
      @RequestParam(value = "pageSize", defaultValue = "10") int pageSize,
      HttpServletRequest request) {
    ResponseEntity<Map<String, Object>> denied = verifySuperAdminAccess(request);
    if (denied != null) {
      return denied;
    }
    if (adminAccountService == null) {
      return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
          .header("Cache-Control", "no-store")
          .body(Map.of("code", 503, "msg", "账号管理服务未装配"));
    }
    return ResponseEntity.ok()
        .header("Cache-Control", "no-store")
        .body(adminAccountService.listAccounts(status, q, page, pageSize));
  }

  /**
   * 管理员手动直接新建已启用的后台管理员账号。
   *
   * @param body    请求体（username, email, displayName, password, role）
   * @param request HTTP 请求对象
   * @return 创建结果响应
   */
  @PostMapping("/admin/accounts/create")
  public ResponseEntity<Map<String, Object>> adminCreateAccount(
      @RequestBody(required = false) Map<String, Object> body, HttpServletRequest request) {
    ResponseEntity<Map<String, Object>> denied = verifySuperAdminAccess(request);
    if (denied != null) {
      return denied;
    }
    if (adminAccountService == null) {
      return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
          .header("Cache-Control", "no-store")
          .body(Map.of("code", 503, "msg", "账号管理服务未装配"));
    }
    return ResponseEntity.ok()
        .header("Cache-Control", "no-store")
        .body(adminAccountService.createAccount(body, resolveAdminActor(request), resolveClientIp(request)));
  }

  /**
   * 审批后台账号注册申请（同意开通或驳回）。
   *
   * @param body    请求体（id, action: APPROVE / REJECT, remark）
   * @param request HTTP 请求对象
   * @return 审批结果响应
   */
  @PostMapping("/admin/accounts/review")
  public ResponseEntity<Map<String, Object>> adminReviewAccount(
      @RequestBody(required = false) Map<String, Object> body, HttpServletRequest request) {
    ResponseEntity<Map<String, Object>> denied = verifySuperAdminAccess(request);
    if (denied != null) {
      return denied;
    }
    if (adminAccountService == null) {
      return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
          .header("Cache-Control", "no-store")
          .body(Map.of("code", 503, "msg", "账号管理服务未装配"));
    }
    return ResponseEntity.ok()
        .header("Cache-Control", "no-store")
        .body(adminAccountService.reviewAccount(body, resolveAdminActor(request), resolveClientIp(request)));
  }

  /**
   * 启用或停用后台管理员账号（保护当前登录者本人与白名单主超管）。
   *
   * @param body    请求体（id, status: ACTIVE / DISABLED）
   * @param request HTTP 请求对象
   * @return 状态更新响应
   */
  @PostMapping("/admin/accounts/status")
  public ResponseEntity<Map<String, Object>> adminUpdateAccountStatus(
      @RequestBody(required = false) Map<String, Object> body, HttpServletRequest request) {
    ResponseEntity<Map<String, Object>> denied = verifySuperAdminAccess(request);
    if (denied != null) {
      return denied;
    }
    if (adminSessionHelper == null || adminAccountService == null) {
      return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
          .header("Cache-Control", "no-store")
          .body(Map.of("code", 503, "msg", "账号管理服务未装配"));
    }
    TianwenAdminSessionHelper.AdminSession session = adminSessionHelper.resolveSession(request);
    return ResponseEntity.ok()
        .header("Cache-Control", "no-store")
        .body(adminAccountService.updateAccountStatus(body, session, resolveClientIp(request)));
  }

  /**
   * 管理员为指定后台账号重置登录密码。
   *
   * @param body    请求体（id, newPassword）
   * @param request HTTP 请求对象
   * @return 重置结果响应
   */
  @PostMapping("/admin/accounts/reset-password")
  public ResponseEntity<Map<String, Object>> adminResetAccountPassword(
      @RequestBody(required = false) Map<String, Object> body, HttpServletRequest request) {
    ResponseEntity<Map<String, Object>> denied = verifySuperAdminAccess(request);
    if (denied != null) {
      return denied;
    }
    if (adminAccountService == null) {
      return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
          .header("Cache-Control", "no-store")
          .body(Map.of("code", 503, "msg", "账号管理服务未装配"));
    }
    return ResponseEntity.ok()
        .header("Cache-Control", "no-store")
        .body(adminAccountService.resetAccountPassword(body, resolveAdminActor(request), resolveClientIp(request)));
  }

  /**
   * 注销分析后台管理员会话 Cookie，并立即吊销当前会话令牌防止退出后重放。
   *
   * @param request HTTP 请求对象
   * @return 成功响应并清除 {@code tw_admin_session} Cookie
   */
  @PostMapping("/admin/auth/logout")
  public ResponseEntity<Map<String, Object>> adminAuthLogout(HttpServletRequest request) {
    if (adminSessionHelper != null) {
      adminSessionHelper.revokeToken(request);
    } else {
      String token = readAdminSessionToken(request);
      if (!token.isEmpty()) {
        fallbackRevokedTokens.put(token, System.currentTimeMillis() + (ADMIN_SESSION_TTL_SEC * 1000L));
      }
    }
    String origin = resolvePublicOrigin(request);
    return ResponseEntity.ok()
        .header("Cache-Control", "no-store")
        .header("Set-Cookie", buildAdminSessionCookie("", origin, 0L))
        .body(Map.of("code", 200, "ok", true));
  }

  private Map<String, Object> buildAdminProfile(SsoClaims claims) {
    Map<String, Object> admin = new LinkedHashMap<>();
    admin.put("email", claims.email);
    admin.put("name", claims.name.isEmpty() ? claims.email : claims.name);
    admin.put("picture", claims.picture);
    admin.put("role", "ADMIN");
    return admin;
  }

  private String signAdminSessionToken(SsoClaims claims) {
    if (claims == null || claims.email.isEmpty()) {
      return "";
    }
    if (adminSessionHelper != null) {
      return adminSessionHelper.signSessionToken(
          claims.email,
          claims.email,
          claims.name,
          claims.picture,
          "SUPER_ADMIN",
          "GOOGLE_SSO",
          "",
          ADMIN_SESSION_TTL_SEC);
    }
    String secret = properties.resolvedSsoSharedSecret();
    if (secret.isEmpty()) {
      return "";
    }
    long nowMs = System.currentTimeMillis();
    long now = nowMs / 1000L;
    com.alibaba.fastjson2.JSONObject payload = new com.alibaba.fastjson2.JSONObject();
    payload.put("typ", ADMIN_SESSION_TYP);
    payload.put("email", claims.email);
    payload.put("name", claims.name);
    payload.put("picture", claims.picture);
    payload.put("role", "SUPER_ADMIN");
    payload.put("source", "GOOGLE_SSO");
    payload.put("jti", java.util.UUID.randomUUID().toString().replace("-", ""));
    payload.put("iat", now);
    payload.put("iatMs", nowMs);
    payload.put("exp", now + ADMIN_SESSION_TTL_SEC);
    String bodyB64 =
        java.util.Base64.getUrlEncoder()
            .withoutPadding()
            .encodeToString(payload.toJSONString().getBytes(StandardCharsets.UTF_8));
    try {
      javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
      mac.init(
          new javax.crypto.spec.SecretKeySpec(
              secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
      byte[] rawHmac = mac.doFinal(bodyB64.getBytes(StandardCharsets.UTF_8));
      StringBuilder sb = new StringBuilder(rawHmac.length * 2);
      for (byte b : rawHmac) {
        sb.append(String.format("%02x", b));
      }
      return bodyB64 + "." + sb;
    } catch (Exception e) {
      return "";
    }
  }

  private AdminSessionResult resolveAdminSession(HttpServletRequest request) {
    if (adminSessionHelper != null) {
      TianwenAdminSessionHelper.AdminSession helperSession = adminSessionHelper.resolveSession(request);
      if (helperSession.state == TianwenAdminSessionHelper.SessionState.ALLOWED) {
        return new AdminSessionResult(
            AdminSessionState.ALLOWED,
            new SsoClaims(helperSession.email, helperSession.name, helperSession.picture));
      }
      if (helperSession.state == TianwenAdminSessionHelper.SessionState.FORBIDDEN) {
        return new AdminSessionResult(
            AdminSessionState.FORBIDDEN,
            new SsoClaims(helperSession.email, helperSession.name, helperSession.picture));
      }
      return new AdminSessionResult(AdminSessionState.UNAUTHENTICATED, null);
    }
    String token = readAdminSessionToken(request);
    String secret = properties.resolvedSsoSharedSecret();
    if (token.isEmpty() || secret.isEmpty() || !token.contains(".")) {
      return new AdminSessionResult(AdminSessionState.UNAUTHENTICATED, null);
    }
    Long revokedUntil = fallbackRevokedTokens.get(token);
    if (revokedUntil != null && revokedUntil > System.currentTimeMillis()) {
      return new AdminSessionResult(AdminSessionState.UNAUTHENTICATED, null);
    }
    int idx = token.lastIndexOf('.');
    if (idx <= 0) {
      return new AdminSessionResult(AdminSessionState.UNAUTHENTICATED, null);
    }
    String bodyB64 = token.substring(0, idx);
    String sig = token.substring(idx + 1).trim().toLowerCase(java.util.Locale.ROOT);
    if (sig.isEmpty()) {
      return new AdminSessionResult(AdminSessionState.UNAUTHENTICATED, null);
    }
    try {
      javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
      mac.init(
          new javax.crypto.spec.SecretKeySpec(
              secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
      byte[] rawHmac = mac.doFinal(bodyB64.getBytes(StandardCharsets.UTF_8));
      StringBuilder sb = new StringBuilder(rawHmac.length * 2);
      for (byte b : rawHmac) {
        sb.append(String.format("%02x", b));
      }
      if (!MessageDigest.isEqual(
          sig.getBytes(StandardCharsets.UTF_8), sb.toString().getBytes(StandardCharsets.UTF_8))) {
        return new AdminSessionResult(AdminSessionState.UNAUTHENTICATED, null);
      }
      byte[] jsonBytes = java.util.Base64.getUrlDecoder().decode(bodyB64);
      com.alibaba.fastjson2.JSONObject obj =
          com.alibaba.fastjson2.JSON.parseObject(new String(jsonBytes, StandardCharsets.UTF_8));
      if (obj == null || !ADMIN_SESSION_TYP.equals(obj.getString("typ"))) {
        return new AdminSessionResult(AdminSessionState.UNAUTHENTICATED, null);
      }
      Object expRaw = obj.get("exp");
      if (!(expRaw instanceof Number)) {
        return new AdminSessionResult(AdminSessionState.UNAUTHENTICATED, null);
      }
      long exp = ((Number) expRaw).longValue();
      if (exp <= (System.currentTimeMillis() / 1000L)) {
        return new AdminSessionResult(AdminSessionState.UNAUTHENTICATED, null);
      }
      String email = obj.getString("email");
      if (email == null || email.isBlank()) {
        return new AdminSessionResult(AdminSessionState.UNAUTHENTICATED, null);
      }
      SsoClaims claims =
          new SsoClaims(
              email.trim().toLowerCase(java.util.Locale.ROOT),
              obj.getString("name") == null ? "" : obj.getString("name").trim(),
              obj.getString("picture") == null ? "" : obj.getString("picture").trim());
      String tokenSource = obj.getString("source") == null ? "" : obj.getString("source").trim();
      if (!tokenSource.isEmpty() && !"GOOGLE_SSO".equalsIgnoreCase(tokenSource)) {
        return new AdminSessionResult(AdminSessionState.FORBIDDEN, claims);
      }
      if (!properties.isAdminEmailAllowed(claims.email)) {
        return new AdminSessionResult(AdminSessionState.FORBIDDEN, claims);
      }
      return new AdminSessionResult(AdminSessionState.ALLOWED, claims);
    } catch (Exception e) {
      return new AdminSessionResult(AdminSessionState.UNAUTHENTICATED, null);
    }
  }

  private String readAdminSessionToken(HttpServletRequest request) {
    String custom = request.getHeader("X-Tianwen-Admin-Token");
    if (custom != null && !custom.isBlank()) {
      return custom.trim();
    }
    String auth = request.getHeader("Authorization");
    if (auth != null && !auth.isBlank()) {
      String trimmed = auth.trim();
      if (trimmed.regionMatches(true, 0, "Bearer ", 0, 7)) {
        return trimmed.substring(7).trim();
      }
    }
    jakarta.servlet.http.Cookie[] cookies = request.getCookies();
    if (cookies != null) {
      for (jakarta.servlet.http.Cookie c : cookies) {
        if (ADMIN_SESSION_COOKIE.equals(c.getName()) && c.getValue() != null && !c.getValue().isBlank()) {
          return c.getValue().trim();
        }
      }
    }
    return "";
  }

  private static String buildAdminSessionCookie(String value, String origin, long maxAgeSec) {
    StringBuilder sb = new StringBuilder();
    sb.append(ADMIN_SESSION_COOKIE).append('=').append(value == null ? "" : value);
    sb.append("; Path=/; HttpOnly; SameSite=Lax; Max-Age=").append(Math.max(0L, maxAgeSec));
    if (origin != null && origin.startsWith("https://")) {
      sb.append("; Secure");
    }
    return sb.toString();
  }

  private static boolean isSafeSameOriginUrl(String rawUrl, String origin) {
    if (rawUrl == null || rawUrl.isBlank() || origin == null || origin.isBlank()) {
      return false;
    }
    String trimmed = rawUrl.trim();
    String cleanOrigin = origin.trim().replaceAll("/+$", "");
    return trimmed.equals(cleanOrigin)
        || trimmed.startsWith(cleanOrigin + "/")
        || trimmed.startsWith(cleanOrigin + "?");
  }

  private static String sanitizeAdminNextPath(String rawNext, String origin) {
    if (rawNext == null || rawNext.isBlank()) {
      return "/tianwen-admin.html";
    }
    String trimmed = rawNext.trim();
    if (trimmed.startsWith("/") && !trimmed.startsWith("//") && !trimmed.contains("\r") && !trimmed.contains("\n")) {
      return trimmed;
    }
    if (isSafeSameOriginUrl(trimmed, origin)) {
      String cleanOrigin = origin.trim().replaceAll("/+$", "");
      String rest = trimmed.substring(cleanOrigin.length());
      return rest.isEmpty() ? "/" : rest;
    }
    return "/tianwen-admin.html";
  }

  private static String appendQueryParam(String path, String key, String value) {
    String sep = path.contains("?") ? "&" : "?";
    return path
        + sep
        + java.net.URLEncoder.encode(key, StandardCharsets.UTF_8)
        + "="
        + java.net.URLEncoder.encode(value, StandardCharsets.UTF_8);
  }

  private static boolean prefersHtmlResponse(HttpServletRequest request) {
    String accept = request.getHeader("Accept");
    return accept != null && accept.toLowerCase(java.util.Locale.ROOT).contains("text/html");
  }

  private static String renderAdminForbiddenHtml(String backPath) {
    String safeBack = "/tianwen-admin.html";
    if (backPath != null && backPath.startsWith("/") && !backPath.startsWith("//")) {
      safeBack = backPath.replace("\"", "").replace("<", "").replace(">", "");
    }
    return "<!DOCTYPE html><html lang=\"zh-CN\"><head><meta charset=\"utf-8\"/>"
        + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"/>"
        + "<meta name=\"robots\" content=\"noindex, nofollow\"/>"
        + "<title>天问 AI 分析后台</title>"
        + "<style>body{margin:0;min-height:100dvh;display:flex;align-items:center;justify-content:center;"
        + "padding:24px 16px;background:#FAF8FF;font-family:-apple-system,BlinkMacSystemFont,'PingFang SC',sans-serif;color:#131B2E}"
        + ".card{width:100%;max-width:400px;background:#fff;border:1px solid #E2E7FF;border-radius:20px;padding:34px 28px;text-align:center;"
        + "box-shadow:0 24px 56px -14px rgba(99,91,255,.16)}"
        + "h1{margin:0 0 10px;font-size:20px;font-weight:800}.msg{color:#E11D48;font-size:14px;font-weight:600;margin:0 0 22px}"
        + ".btn{display:inline-flex;align-items:center;justify-content:center;width:100%;height:44px;border-radius:12px;"
        + "background:linear-gradient(135deg,#635BFF 0%,#7928CA 100%);color:#fff;font-size:14px;font-weight:700;text-decoration:none}</style>"
        + "</head><body><main class=\"card\"><h1>天问 AI 分析后台</h1><p class=\"msg\">"
        + ADMIN_FORBIDDEN_MSG
        + "</p><a class=\"btn\" href=\""
        + safeBack
        + "\">切换 Google 账号</a></main></body></html>";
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

  /**
   * 获取赛前预测列表，支持按日期、模型、跨度天数、球类与排序方式筛选。
   *
   * @param date 起始日期（YYYY-MM-DD）
   * @param model 模型标识（jiebao / nami）
   * @param days 跨越天数（1~7）
   * @param sport 球类过滤（all / football / basketball）
   * @param sortBy 排序方式（hot / rate / match_time）
   * @param request HTTP 请求对象
   * @return 赛前预测列表响应
   */
  @GetMapping("/predictions")
  public Map<String, Object> predictions(
      @RequestParam(required = false) String date,
      @RequestParam(defaultValue = "jiebao") String model,
      @RequestParam(defaultValue = "1") Integer days,
      @RequestParam(defaultValue = "all") String sport,
      @RequestParam(name = "sort_by", defaultValue = "hot") String sortBy,
      HttpServletRequest request) {
    TianwenH5User user = userService.currentUser(readToken(request));
    return recommendationService.predictions(date, model, days, sport, sortBy, user);
  }

  @GetMapping("/recommendations/{id}")
  public Map<String, Object> recommendationDetail(
      @PathVariable String id,
      @RequestParam Map<String, String> query,
      HttpServletRequest request) {

    TianwenH5User user = userService.currentUser(readToken(request));
    return recommendationService.detail(id, query, user);
  }

  /**
   * 校验用户输入的免注册看球通行口令（TW-XXXX-XXXX）。
   *
   * @param body 请求体，包含 {@code code} 字段
   * @return 口令有效性与到期时间详情
   */
  @PostMapping("/pass/verify")
  public Map<String, Object> verifyPassCode(@RequestBody(required = false) Map<String, Object> body) {
    if (passCodeService == null) {
      throw new ServiceException("通行口令服务暂未就绪", 503);
    }
    String code = body == null || body.get("code") == null ? "" : String.valueOf(body.get("code"));
    Map<String, Object> res = passCodeService.verifyPassCode(code);
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("code", 200);
    out.putAll(res);
    return out;
  }

  /**
   * 查询当前请求携带的看球通行口令状态（支持请求头 {@code X-Tianwen-Pass} 或查询参数 {@code code}）。
   *
   * @param code 可选口令查询参数
   * @param request HTTP 请求对象
   * @return 口令有效性与剩余时长详情
   */
  @GetMapping("/pass/status")
  public Map<String, Object> passCodeStatus(
      @RequestParam(value = "code", required = false) String code, HttpServletRequest request) {
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("code", 200);
    if (passCodeService == null) {
      out.put("valid", false);
      out.put("msg", "通行口令服务暂未就绪");
      return out;
    }
    String raw = (code != null && !code.isBlank()) ? code : request.getHeader("X-Tianwen-Pass");
    if (raw == null || raw.isBlank()) {
      out.put("valid", false);
      out.put("status", "NONE");
      out.put("msg", "未绑定看球口令");
      return out;
    }
    out.putAll(passCodeService.verifyPassCode(raw));
    return out;
  }

  @PostMapping("/checkin")
  public Map<String, Object> checkin(HttpServletRequest request) {
    return userService.checkin(readToken(request));
  }

  @PostMapping("/unlock")
  public Map<String, Object> unlock(@RequestBody(required = false) UnlockRequest body, HttpServletRequest request) {
    if (body == null) {
      throw new ServiceException("请求参数不能为空", 400);
    }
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
      @RequestBody(required = false) Map<String, Object> body, HttpServletRequest request) {
    if (body == null) {
      throw new ServiceException("请求参数不能为空", 400);
    }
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

  /**
   * 获取指定日期和模型的 AI 分析后台预测汇总列表（仅限管理员 Google SSO 会话）。
   *
   * @param date 可选日期（{@code YYYY-MM-DD}）
   * @param model 模型标识（{@code jiebao} / {@code nami}）
   * @param request HTTP 请求对象
   * @return 200 预测列表，未登录返回 401，非白名单返回 403
   */
  @GetMapping("/admin/predictions")
  public ResponseEntity<Map<String, Object>> adminPredictions(
      @RequestParam(required = false) String date,
      @RequestParam(defaultValue = "jiebao") String model,
      HttpServletRequest request) {
    AdminSessionResult session = resolveAdminSession(request);
    if (session.state == AdminSessionState.FORBIDDEN) {
      return ResponseEntity.status(HttpStatus.FORBIDDEN)
          .body(Map.of("code", 403, "msg", ADMIN_FORBIDDEN_MSG));
    }
    if (session.state != AdminSessionState.ALLOWED) {
      return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
          .body(Map.of("code", 401, "msg", "请先使用管理员 Google 账号登录"));
    }
    return ResponseEntity.ok(recommendationService.adminPredictions(date, model));
  }

  /**
   * 获取单场赛事的 AI 分析详情与泊松拆解（仅限管理员 Google SSO 会话）。
   *
   * @param model 模型标识
   * @param matchId 赛事 ID
   * @param request HTTP 请求对象
   * @return 200 分析详情，未登录返回 401，非白名单返回 403
   */
  @GetMapping("/admin/predictions/{model}/{matchId}")
  public ResponseEntity<Map<String, Object>> adminPredictionDetail(
      @PathVariable String model,
      @PathVariable String matchId,
      HttpServletRequest request) {
    AdminSessionResult session = resolveAdminSession(request);
    if (session.state == AdminSessionState.FORBIDDEN) {
      return ResponseEntity.status(HttpStatus.FORBIDDEN)
          .body(Map.of("code", 403, "msg", ADMIN_FORBIDDEN_MSG));
    }
    if (session.state != AdminSessionState.ALLOWED) {
      return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
          .body(Map.of("code", 401, "msg", "请先使用管理员 Google 账号登录"));
    }
    return ResponseEntity.ok(recommendationService.adminPredictionDetail(model, matchId));
  }

  @GetMapping("/export/predictions")
  public Map<String, Object> exportPredictions(
      @RequestParam(required = false) String date,
      @RequestParam(defaultValue = "jiebao") String model,
      @RequestHeader(value = "X-Tianwen-Export-Key", required = false) String key) {
    String expected = properties.resolvedExportKey();
    if (expected == null || expected.isBlank()) {
      throw new ServiceException("导出密钥未配置");
    }
    if (!sameSecret(expected, key)) {
      throw new ServiceException("导出密钥不正确");
    }
    return recommendationService.exportPredictions(date, model);
  }

  /**
   * 分析后台查询安全审计与用户行为聚合分析数据（强制白名单管理员 Google SSO 校验）。
   *
   * @param days     统计天数窗口（1、7 或 30，默认 7）
   * @param category 可选分类过滤
   * @param q        可选关键词过滤
   * @param request  HTTP 请求对象
   * @return 聚合分析指标、来源排行与明细列表
   */
  @GetMapping("/admin/audit/analytics")
  public ResponseEntity<Map<String, Object>> adminAuditAnalytics(
      @RequestParam(value = "days", defaultValue = "7") int days,
      @RequestParam(value = "category", required = false) String category,
      @RequestParam(value = "q", required = false) String q,
      HttpServletRequest request) {
    if (adminSessionHelper == null) {
      return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
          .body(Map.of("code", 401, "msg", TianwenAdminSessionHelper.ADMIN_UNAUTHENTICATED_MSG));
    }
    TianwenAdminSessionHelper.AdminSession session = adminSessionHelper.resolveSession(request);
    ResponseEntity<Map<String, Object>> denied = adminSessionHelper.buildUnauthorizedResponse(session);
    if (denied != null) {
      return denied;
    }
    if (auditLogService == null) {
      return ResponseEntity.ok(Map.of(
          "code", 200,
          "days", days,
          "kpis", Map.of("riskBlocks", 0, "authEvents", 0, "anomalies", 0, "adminOps", 0, "totalEvents", 0),
          "topSources", java.util.List.of(),
          "byCategory", java.util.List.of(),
          "items", java.util.List.of()
      ));
    }
    return ResponseEntity.ok(auditLogService.buildAnalytics(days, category, q));
  }

  /** 进程级默认年末公告幂等检查标记，避免每次读取系统公告重复全表扫描。 */
  private volatile boolean defaultYearEndNoticeChecked = false;

  /**
   * 清理 RuoYi 默认示例公告，避免旧模板测试公告外露（不再自动植入年末活动弹窗公告）。
   */
  private void ensureDefaultYearEndAnnouncement() {
    if (sysNoticeService == null || defaultYearEndNoticeChecked) {
      return;
    }
    try {
      java.util.List<SysNotice> existing = sysNoticeService.selectNoticeList(new SysNotice());
      if (existing != null) {
        for (SysNotice item : existing) {
          String title = item.getNoticeTitle() == null ? "" : item.getNoticeTitle();
          if (title.contains("若依") || title.toLowerCase(java.util.Locale.ROOT).contains("ruoyi") || title.contains("2018-07-01")) {
            if ("0".equals(item.getStatus())) {
              item.setStatus("1");
              sysNoticeService.updateNotice(item);
            }
          }
        }
      }
      defaultYearEndNoticeChecked = true;
    } catch (Exception ignored) {
      // 首次初始化幂等容错，不阻断接口返回
    }
  }

  /**
   * 将 sys_notice.noticeType 映射为前台展示形态标识（popup / banner / both）。
   */
  private static String resolveAnnouncementDisplayMode(String noticeType) {
    if ("1".equals(noticeType)) return "banner";
    if ("3".equals(noticeType)) return "both";
    return "popup";
  }

  /**
   * 提取公告更新时间毫秒字符串指纹，用于前端弹窗版本更新感知。
   */
  private static String resolveAnnouncementUpdateFingerprint(SysNotice n) {
    java.util.Date t = n.getUpdateTime() != null ? n.getUpdateTime() : n.getCreateTime();
    return t == null ? "" : String.valueOf(t.getTime());
  }

  /**
   * 清洗公告富文本内容中的 HTML 标签与常见实体，返回适合 H5 顶部条与弹窗展示的纯文本。
   *
   * @param raw 数据库原始公告正文（可能包含富文本 HTML 片段）
   * @return 去除标签并规整空白后的纯文本；入参为空时返回空串
   */
  private static String sanitizeAnnouncementPlainText(String raw) {
    if (raw == null || raw.isEmpty()) {
      return "";
    }
    String text = raw
        .replaceAll("(?i)<br\\s*/?>", " ")
        .replaceAll("(?i)</(p|div|li|tr|h[1-6])>", " ")
        .replaceAll("<[^>]+>", "")
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replaceAll("\\s+", " ")
        .trim();
    return text;
  }

  private static final long PUBLIC_ANN_CACHE_TTL_MS = 30_000L;
  private volatile java.util.List<Map<String, Object>> publicAnnCache = java.util.List.of();
  private volatile long publicAnnCacheExpiresAt = 0L;

  /**
   * 公开获取当前启用的天问体育前台系统公告与活动弹窗（复用 RuoYi sys_notice 表，status='0' 为展示中，带 30 秒内存缓存）。
   */
  @GetMapping("/announcements")
  public ResponseEntity<Map<String, Object>> publicAnnouncements() {
    if (sysNoticeService == null) {
      return ResponseEntity.ok(Map.of("code", 200, "items", java.util.List.of()));
    }
    long now = System.currentTimeMillis();
    if (now < publicAnnCacheExpiresAt) {
      return ResponseEntity.ok(Map.of("code", 200, "items", publicAnnCache));
    }
    ensureDefaultYearEndAnnouncement();
    SysNotice query = new SysNotice();
    query.setStatus("0");
    java.util.List<SysNotice> rows = sysNoticeService.selectNoticeList(query);
    java.util.List<Map<String, Object>> items = new java.util.ArrayList<>();
    for (SysNotice n : rows) {
      if (n == null || !"0".equals(n.getStatus())) {
        continue;
      }
      String plainTitle = sanitizeAnnouncementPlainText(n.getNoticeTitle());
      String plainContent = sanitizeAnnouncementPlainText(n.getNoticeContent());
      if (plainTitle.isEmpty() && plainContent.isEmpty()) {
        continue;
      }
      Map<String, Object> row = new LinkedHashMap<>();
      row.put("id", n.getNoticeId());
      row.put("title", plainTitle);
      row.put("content", plainContent);
      row.put("noticeType", n.getNoticeType());
      row.put("displayMode", resolveAnnouncementDisplayMode(n.getNoticeType()));
      row.put("enabled", true);
      row.put("updateTime", resolveAnnouncementUpdateFingerprint(n));
      items.add(row);
    }
    publicAnnCache = java.util.List.copyOf(items);
    publicAnnCacheExpiresAt = now + PUBLIC_ANN_CACHE_TTL_MS;
    return ResponseEntity.ok(Map.of("code", 200, "items", publicAnnCache));
  }

  /**
   * 天问独立管理后台查询全部系统公告列表（含已停用记录）。
   */
  @GetMapping("/admin/announcements")
  public ResponseEntity<Map<String, Object>> adminListAnnouncements(HttpServletRequest request) {
    if (adminSessionHelper == null) {
      return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
          .body(Map.of("code", 401, "msg", TianwenAdminSessionHelper.ADMIN_UNAUTHENTICATED_MSG));
    }
    TianwenAdminSessionHelper.AdminSession session = adminSessionHelper.resolveSession(request);
    ResponseEntity<Map<String, Object>> denied = adminSessionHelper.buildUnauthorizedResponse(session);
    if (denied != null) return denied;
    if (sysNoticeService == null) {
      return ResponseEntity.ok(Map.of("code", 200, "items", java.util.List.of()));
    }
    ensureDefaultYearEndAnnouncement();
    java.util.List<SysNotice> rows = sysNoticeService.selectNoticeList(new SysNotice());
    java.util.List<Map<String, Object>> items = new java.util.ArrayList<>();
    for (SysNotice n : rows) {
      Map<String, Object> row = new LinkedHashMap<>();
      row.put("id", n.getNoticeId());
      row.put("title", n.getNoticeTitle());
      row.put("content", n.getNoticeContent());
      row.put("noticeType", n.getNoticeType());
      row.put("displayMode", resolveAnnouncementDisplayMode(n.getNoticeType()));
      row.put("enabled", "0".equals(n.getStatus()));
      row.put("updateTime", resolveAnnouncementUpdateFingerprint(n));
      row.put("createdAt", formatNoticeDate(n.getCreateTime()));
      row.put("updatedAt", formatNoticeDate(n.getUpdateTime() != null ? n.getUpdateTime() : n.getCreateTime()));
      items.add(row);
    }
    return ResponseEntity.ok(Map.of("code", 200, "items", items));
  }

  /**
   * 将公告实体中的 {@link java.util.Date} 格式化为北京时间 {@code yyyy-MM-dd HH:mm:ss} 字符串。
   *
   * @param date 公告创建或更新时间
   * @return 格式化后的时间字符串，为空时返回破折号
   */
  private static String formatNoticeDate(java.util.Date date) {
    if (date == null) {
      return "—";
    }
    return date.toInstant()
        .atZone(java.time.ZoneId.of("Asia/Shanghai"))
        .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
  }

  /**
   * 天问独立管理后台新增或更新系统公告（status: 0 展示中 / 1 已停用；noticeType: 2 居中弹窗 / 1 顶部条 / 3 联动）。
   */
  @PostMapping("/admin/announcements")
  public ResponseEntity<Map<String, Object>> adminSaveAnnouncement(
      @RequestBody(required = false) Map<String, Object> body,
      HttpServletRequest request) {
    if (adminSessionHelper == null) {
      return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
          .body(Map.of("code", 401, "msg", TianwenAdminSessionHelper.ADMIN_UNAUTHENTICATED_MSG));
    }
    TianwenAdminSessionHelper.AdminSession session = adminSessionHelper.resolveSession(request);
    ResponseEntity<Map<String, Object>> denied = adminSessionHelper.buildUnauthorizedResponse(session);
    if (denied != null) return denied;
    if (sysNoticeService == null) {
      return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("code", 503, "msg", "公告服务未装配"));
    }
    String title = body == null || body.get("title") == null ? "" : String.valueOf(body.get("title")).trim();
    String content = body == null || body.get("content") == null ? "" : String.valueOf(body.get("content")).trim();
    if (title.isEmpty() || content.isEmpty()) {
      return ResponseEntity.badRequest().body(Map.of("code", 400, "msg", "公告标题与正文不能为空"));
    }
    SysNotice rec = new SysNotice();
    if (body != null && body.get("id") != null) {
      try {
        rec.setNoticeId(Long.parseLong(String.valueOf(body.get("id"))));
      } catch (NumberFormatException ignored) {}
    }
    rec.setNoticeTitle(title.length() > 50 ? title.substring(0, 50) : title);
    rec.setNoticeContent(content);
    String nType = body != null && body.get("noticeType") != null ? String.valueOf(body.get("noticeType")).trim() : "2";
    rec.setNoticeType("1".equals(nType) ? "1" : ("3".equals(nType) ? "3" : "2"));
    boolean enabled = body == null || body.get("enabled") == null || Boolean.parseBoolean(String.valueOf(body.get("enabled")));
    rec.setStatus(enabled ? "0" : "1");
    String actor = session != null && session.email != null ? session.email : "admin";
    if (rec.getNoticeId() != null) {
      rec.setUpdateBy(actor);
      sysNoticeService.updateNotice(rec);
    } else {
      rec.setCreateBy(actor);
      sysNoticeService.insertNotice(rec);
    }
    publicAnnCacheExpiresAt = 0L;
    return ResponseEntity.ok(Map.of("code", 200, "msg", "系统公告已保存"));
  }

  /**
   * 天问独立管理后台更新指定系统公告内容、展示形态或启用状态。
   */
  @PutMapping("/admin/announcements/{id}")
  public ResponseEntity<Map<String, Object>> adminToggleAnnouncement(
      @PathVariable("id") Long id,
      @RequestBody(required = false) Map<String, Object> body,
      HttpServletRequest request) {
    if (adminSessionHelper == null) {
      return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
          .body(Map.of("code", 401, "msg", TianwenAdminSessionHelper.ADMIN_UNAUTHENTICATED_MSG));
    }
    TianwenAdminSessionHelper.AdminSession session = adminSessionHelper.resolveSession(request);
    ResponseEntity<Map<String, Object>> denied = adminSessionHelper.buildUnauthorizedResponse(session);
    if (denied != null) return denied;
    if (sysNoticeService == null) {
      return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("code", 503, "msg", "公告服务未装配"));
    }
    SysNotice existing = sysNoticeService.selectNoticeById(id);
    if (existing == null) {
      return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("code", 404, "msg", "公告不存在"));
    }
    if (body != null && body.containsKey("enabled") && body.get("enabled") != null) {
      boolean enabled = Boolean.parseBoolean(String.valueOf(body.get("enabled")));
      existing.setStatus(enabled ? "0" : "1");
    }
    if (body != null && body.get("title") != null) {
      String title = String.valueOf(body.get("title")).trim();
      if (!title.isEmpty()) {
        existing.setNoticeTitle(title.length() > 50 ? title.substring(0, 50) : title);
      }
    }
    if (body != null && body.get("content") != null) {
      String content = String.valueOf(body.get("content")).trim();
      if (!content.isEmpty()) {
        existing.setNoticeContent(content);
      }
    }
    if (body != null && body.get("noticeType") != null) {
      String nType = String.valueOf(body.get("noticeType")).trim();
      existing.setNoticeType("1".equals(nType) ? "1" : ("3".equals(nType) ? "3" : "2"));
    }
    existing.setUpdateBy(session != null && session.email != null ? session.email : "admin");
    sysNoticeService.updateNotice(existing);
    return ResponseEntity.ok(Map.of("code", 200, "msg", "公告状态已更新"));
  }

  /**
   * 天问独立管理后台通知中心轮询接口，聚合订单、提现、用户注册、观赛圈待审与安全审计日志。
   *
   * @param limit   最大返回条数（1 到 100，默认 40）
   * @param request HTTP 请求上下文
   * @return 聚合通知事件列表与分项计数
   */
  @GetMapping("/admin/notifications/poll")
  public ResponseEntity<Map<String, Object>> adminPollNotifications(
      @RequestParam(value = "limit", defaultValue = "40") int limit,
      HttpServletRequest request) {
    if (adminSessionHelper == null) {
      return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
          .body(Map.of("code", 401, "msg", TianwenAdminSessionHelper.ADMIN_UNAUTHENTICATED_MSG));
    }
    TianwenAdminSessionHelper.AdminSession session = adminSessionHelper.resolveSession(request);
    ResponseEntity<Map<String, Object>> denied = adminSessionHelper.buildUnauthorizedResponse(session);
    if (denied != null) return denied;
    if (auditLogService == null) {
      return ResponseEntity.ok(Map.of(
          "code", 200,
          "serverTime", System.currentTimeMillis(),
          "counts", Map.of("total", 0),
          "items", java.util.List.of()));
    }
    return ResponseEntity.ok(auditLogService.pollAdminNotifications(limit));
  }

  /**
   * 天问独立管理后台删除指定系统公告。
   */
  @DeleteMapping("/admin/announcements/{id}")
  public ResponseEntity<Map<String, Object>> adminDeleteAnnouncement(
      @PathVariable("id") Long id,
      HttpServletRequest request) {
    if (adminSessionHelper == null) {
      return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
          .body(Map.of("code", 401, "msg", TianwenAdminSessionHelper.ADMIN_UNAUTHENTICATED_MSG));
    }
    TianwenAdminSessionHelper.AdminSession session = adminSessionHelper.resolveSession(request);
    ResponseEntity<Map<String, Object>> denied = adminSessionHelper.buildUnauthorizedResponse(session);
    if (denied != null) return denied;
    if (sysNoticeService != null) {
      sysNoticeService.deleteNoticeById(id);
      publicAnnCacheExpiresAt = 0L;
    }
    return ResponseEntity.ok(Map.of("code", 200, "msg", "公告已删除"));
  }

  /**
   * 校验敏感管理接口的超管权限，要求当前会话已通过鉴权且角色为 {@code SUPER_ADMIN}。
   *
   * @param request HTTP 请求上下文
   * @return 未登录返回 401，非超管或无权限返回 403；通过校验返回 {@code null}
   */
  private ResponseEntity<Map<String, Object>> verifySuperAdminAccess(HttpServletRequest request) {
    if (adminSessionHelper != null) {
      TianwenAdminSessionHelper.AdminSession session = adminSessionHelper.resolveSession(request);
      ResponseEntity<Map<String, Object>> denied = adminSessionHelper.buildUnauthorizedResponse(session);
      if (denied != null) {
        return denied;
      }
      if (!session.isAllowed() || !"SUPER_ADMIN".equalsIgnoreCase(session.role)) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
            .header("Cache-Control", "no-store")
            .body(Map.of("code", 403, "msg", ADMIN_FORBIDDEN_MSG));
      }
      return null;
    }
    return verifyCommercialAdminAccess(request);
  }

  /**
   * 校验商用管理后台请求的管理员会话，未授权时直接返回 401/403 响应。
   *
   * @param request HTTP 请求上下文
   * @return 未通过鉴权时返回对应的 401/403 响应；已授权时返回 {@code null}
   */
  private ResponseEntity<Map<String, Object>> verifyCommercialAdminAccess(HttpServletRequest request) {
    if (adminSessionHelper != null) {
      TianwenAdminSessionHelper.AdminSession session = adminSessionHelper.resolveSession(request);
      return adminSessionHelper.buildUnauthorizedResponse(session);
    }
    AdminSessionResult fallback = resolveAdminSession(request);
    if (fallback.state == AdminSessionState.FORBIDDEN) {
      return ResponseEntity.status(HttpStatus.FORBIDDEN)
          .header("Cache-Control", "no-store")
          .body(Map.of("code", 403, "msg", ADMIN_FORBIDDEN_MSG));
    }
    if (fallback.state != AdminSessionState.ALLOWED) {
      return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
          .header("Cache-Control", "no-store")
          .body(Map.of("code", 401, "msg", TianwenAdminSessionHelper.ADMIN_UNAUTHENTICATED_MSG));
    }
    return null;
  }

  /**
   * 经营总览接口：聚合注册、VIP、营收、转化漏斗、按日双序列趋势、渠道/套餐分布及赛事命中率多维统计。
   *
   * @param days 趋势统计窗口（7 或 30，默认 7）
   * @param request HTTP 请求对象
   * @return 经营总览 JSON 响应
   */
  @GetMapping("/admin/overview")
  public ResponseEntity<Map<String, Object>> adminOverview(
      @RequestParam(value = "days", defaultValue = "7") int days,
      HttpServletRequest request) {
    ResponseEntity<Map<String, Object>> denied = verifyCommercialAdminAccess(request);
    if (denied != null) {
      return denied;
    }
    if (adminCommercialService == null) {
      return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
          .body(Map.of("code", 503, "msg", "商用管理服务未装配"));
    }
    return ResponseEntity.ok()
        .header("Cache-Control", "no-store")
        .body(adminCommercialService.buildOverview(days));
  }

  /**
   * 注册与会员管理服务端分页查询接口（支持关键词、VIP 状态与注册渠道筛选）。
   *
   * @param q 搜索关键词
   * @param vipStatus VIP 状态筛选
   * @param channel 注册渠道筛选
   * @param page 页码（默认 1）
   * @param pageSize 每页条数（默认 10）
   * @param request HTTP 请求对象
   * @return 分页会员列表
   */
  @GetMapping("/admin/users")
  public ResponseEntity<Map<String, Object>> adminListUsers(
      @RequestParam(value = "q", required = false) String q,
      @RequestParam(value = "vipStatus", required = false) String vipStatus,
      @RequestParam(value = "channel", required = false) String channel,
      @RequestParam(value = "page", defaultValue = "1") int page,
      @RequestParam(value = "pageSize", defaultValue = "10") int pageSize,
      HttpServletRequest request) {
    ResponseEntity<Map<String, Object>> denied = verifyCommercialAdminAccess(request);
    if (denied != null) {
      return denied;
    }
    if (adminCommercialService == null) {
      return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
          .body(Map.of("code", 503, "msg", "商用管理服务未装配"));
    }
    return ResponseEntity.ok()
        .header("Cache-Control", "no-store")
        .body(adminCommercialService.listUsers(q, vipStatus, channel, page, pageSize));
  }

  /**
   * 管理员调整指定用户余额、VIP 等级与天数或封禁状态，同步写入账变与安全审计日志。
   *
   * @param id 目标用户 ID
   * @param body 调整请求体
   * @param request HTTP 请求对象
   * @return 调整结果响应
   */
  @PostMapping("/admin/users/{id}/adjust")
  public ResponseEntity<Map<String, Object>> adminAdjustUser(
      @PathVariable("id") Long id,
      @RequestBody(required = false) Map<String, Object> body,
      HttpServletRequest request) {
    ResponseEntity<Map<String, Object>> denied = verifySuperAdminAccess(request);
    if (denied != null) {
      return denied;
    }
    if (adminCommercialService == null) {
      return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
          .body(Map.of("code", 503, "msg", "商用管理服务未装配"));
    }
    return ResponseEntity.ok()
        .header("Cache-Control", "no-store")
        .body(adminCommercialService.adjustUser(id, body, resolveAdminActor(request), resolveClientIp(request)));
  }

  /**
   * 充值与会员支付订单服务端分页查询接口。
   *
   * @param status 订单状态（ALL / PAID / PENDING / EXPIRED / UNDERPAID）
   * @param planType 套餐类型（all / monthly / quarterly / yearly / wallet_topup / unlock）
   * @param chainKey 公链标识
   * @param coin 币种
   * @param q 搜索关键词
   * @param days 时间窗天数（0 表示全部）
   * @param page 页码（默认 1）
   * @param pageSize 每页条数（默认 10）
   * @param request HTTP 请求对象
   * @return 分页订单列表与汇总统计
   */
  @GetMapping("/admin/pay-orders")
  public ResponseEntity<Map<String, Object>> adminListPayOrders(
      @RequestParam(value = "status", required = false) String status,
      @RequestParam(value = "planType", required = false) String planType,
      @RequestParam(value = "chainKey", required = false) String chainKey,
      @RequestParam(value = "coin", required = false) String coin,
      @RequestParam(value = "q", required = false) String q,
      @RequestParam(value = "days", defaultValue = "0") int days,
      @RequestParam(value = "page", defaultValue = "1") int page,
      @RequestParam(value = "pageSize", defaultValue = "10") int pageSize,
      HttpServletRequest request) {
    ResponseEntity<Map<String, Object>> denied = verifyCommercialAdminAccess(request);
    if (denied != null) {
      return denied;
    }
    if (adminCommercialService == null) {
      return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
          .body(Map.of("code", 503, "msg", "商用管理服务未装配"));
    }
    return ResponseEntity.ok()
        .header("Cache-Control", "no-store")
        .body(adminCommercialService.listPayOrders(status, planType, chainKey, coin, q, days, page, pageSize));
  }

  /**
   * 管理后台分页查询已签发的看球通行口令列表（含自动支付签发与客服人工发码）。
   *
   * @param q 搜索关键词
   * @param status 状态筛选（all / active / expired / revoked）
   * @param page 页码
   * @param pageSize 每页条数
   * @param request HTTP 请求对象
   * @return 分页口令列表
   */
  @GetMapping("/admin/pass-codes")
  public ResponseEntity<Map<String, Object>> adminListPassCodes(
      @RequestParam(value = "q", required = false) String q,
      @RequestParam(value = "status", defaultValue = "all") String status,
      @RequestParam(value = "page", defaultValue = "1") int page,
      @RequestParam(value = "pageSize", defaultValue = "10") int pageSize,
      HttpServletRequest request) {
    ResponseEntity<Map<String, Object>> denied = verifyCommercialAdminAccess(request);
    if (denied != null) {
      return denied;
    }
    if (passCodeService == null) {
      return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
          .body(Map.of("code", 503, "msg", "通行口令服务未装配"));
    }
    return ResponseEntity.ok()
        .header("Cache-Control", "no-store")
        .body(passCodeService.listPassCodes(q, status, page, pageSize));
  }

  /**
   * 管理后台一键生成看球通行口令（TW-XXXX-XXXX），供客服人工收单发码。
   *
   * @param body 请求体（durationHours 默认 72、planCode 默认 pass_72h、note 备注）
   * @param request HTTP 请求对象
   * @return 新生成的口令详情
   */
  @PostMapping("/admin/pass-codes/generate")
  public ResponseEntity<Map<String, Object>> adminGeneratePassCode(
      @RequestBody(required = false) Map<String, Object> body,
      HttpServletRequest request) {
    ResponseEntity<Map<String, Object>> denied = verifySuperAdminAccess(request);
    if (denied != null) {
      return denied;
    }
    if (passCodeService == null) {
      return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
          .body(Map.of("code", 503, "msg", "通行口令服务未装配"));
    }
    int hours = 72;
    String planCode = "pass_72h";
    String note = "客服人工发码";
    if (body != null) {
      Object hObj = body.get("durationHours");
      if (hObj != null && !String.valueOf(hObj).isBlank()) {
        try {
          hours = Integer.parseInt(String.valueOf(hObj).trim());
        } catch (NumberFormatException ignored) {
          hours = 72;
        }
      }
      if (body.get("planCode") != null && !String.valueOf(body.get("planCode")).isBlank()) {
        planCode = String.valueOf(body.get("planCode")).trim();
      }
      if (body.get("note") != null && !String.valueOf(body.get("note")).isBlank()) {
        note = String.valueOf(body.get("note")).trim();
      }
    }
    String actor = resolveAdminActor(request);
    Map<String, Object> issued = passCodeService.issuePassCode(planCode, hours, null, "admin_manual", note, actor);
    if (auditLogService != null) {
      auditLogService.recordEvent(
          "admin",
          "PASS_CODE_GENERATE",
          actor,
          String.valueOf(issued.get("passCode")),
          resolveClientIp(request),
          Map.of("planCode", planCode, "durationHours", hours, "note", note));
    }
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("code", 200);
    out.put("msg", "看球口令已生成");
    out.put("pass", issued);
    return ResponseEntity.ok().header("Cache-Control", "no-store").body(out);
  }

  /**
   * 管理后台作废指定看球通行口令。
   *
   * @param code 口令码
   * @param request HTTP 请求对象
   * @return 操作结果
   */
  @PostMapping("/admin/pass-codes/{code}/revoke")
  public ResponseEntity<Map<String, Object>> adminRevokePassCode(
      @PathVariable("code") String code,
      HttpServletRequest request) {
    ResponseEntity<Map<String, Object>> denied = verifyCommercialAdminAccess(request);
    if (denied != null) {
      return denied;
    }
    if (passCodeService == null) {
      return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
          .body(Map.of("code", 503, "msg", "通行口令服务未装配"));
    }
    String actor = resolveAdminActor(request);
    Map<String, Object> res = passCodeService.revokePassCode(code, actor);
    if (auditLogService != null) {
      auditLogService.recordEvent("admin", "PASS_CODE_REVOKE", actor, code, resolveClientIp(request), Map.of());
    }
    return ResponseEntity.ok().header("Cache-Control", "no-store").body(res);
  }

  /**
   * 链上提现申请单服务端分页查询接口。
   *
   * @param status 提现状态筛选
   * @param q 搜索关键词
   * @param page 页码（默认 1）
   * @param pageSize 每页条数（默认 10）
   * @param request HTTP 请求对象
   * @return 分页提现列表与待审统计
   */
  @GetMapping("/admin/withdraws")
  public ResponseEntity<Map<String, Object>> adminListWithdraws(
      @RequestParam(value = "status", required = false) String status,
      @RequestParam(value = "q", required = false) String q,
      @RequestParam(value = "page", defaultValue = "1") int page,
      @RequestParam(value = "pageSize", defaultValue = "10") int pageSize,
      HttpServletRequest request) {
    ResponseEntity<Map<String, Object>> denied = verifyCommercialAdminAccess(request);
    if (denied != null) {
      return denied;
    }
    if (adminCommercialService == null) {
      return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
          .body(Map.of("code", 503, "msg", "商用管理服务未装配"));
    }
    return ResponseEntity.ok()
        .header("Cache-Control", "no-store")
        .body(adminCommercialService.listWithdraws(status, q, page, pageSize));
  }

  /**
   * 管理员审核提现申请（通过/确认放款/驳回并退回 U 钱包余额），同步记录审计与推送 TG。
   *
   * @param id 提现单主键 ID
   * @param body 请求体（action: APPROVE / PAID / REJECT，可选 txHash、remark）
   * @param request HTTP 请求对象
   * @return 审核结果响应
   */
  @PostMapping("/admin/withdraws/{id}/review")
  public ResponseEntity<Map<String, Object>> adminReviewWithdraw(
      @PathVariable("id") Long id,
      @RequestBody(required = false) Map<String, Object> body,
      HttpServletRequest request) {
    ResponseEntity<Map<String, Object>> denied = verifySuperAdminAccess(request);
    if (denied != null) {
      return denied;
    }
    if (adminCommercialService == null) {
      return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
          .body(Map.of("code", 503, "msg", "商用管理服务未装配"));
    }
    return ResponseEntity.ok()
        .header("Cache-Control", "no-store")
        .body(adminCommercialService.reviewWithdraw(id, body, resolveAdminActor(request), resolveClientIp(request)));
  }

  /**
   * 资金账变流水服务端分页查询接口。
   *
   * @param userId 可选用户 ID
   * @param q 搜索关键词
   * @param days 时间窗天数（0 表示全部）
   * @param page 页码（默认 1）
   * @param pageSize 每页条数（默认 10）
   * @param request HTTP 请求对象
   * @return 分页账变流水
   */
  @GetMapping("/admin/account-logs")
  public ResponseEntity<Map<String, Object>> adminListAccountLogs(
      @RequestParam(value = "userId", required = false) Long userId,
      @RequestParam(value = "q", required = false) String q,
      @RequestParam(value = "days", defaultValue = "0") int days,
      @RequestParam(value = "page", defaultValue = "1") int page,
      @RequestParam(value = "pageSize", defaultValue = "10") int pageSize,
      HttpServletRequest request) {
    ResponseEntity<Map<String, Object>> denied = verifyCommercialAdminAccess(request);
    if (denied != null) {
      return denied;
    }
    if (adminCommercialService == null) {
      return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
          .body(Map.of("code", 503, "msg", "商用管理服务未装配"));
    }
    return ResponseEntity.ok()
        .header("Cache-Control", "no-store")
        .body(adminCommercialService.listAccountLogs(userId, q, days, page, pageSize));
  }

  /**
   * 写入安全审计事件（服务未装配时静默跳过）。
   */
  private void recordAudit(String category, String action, String actor, String targetId,
                           HttpServletRequest request, Map<String, Object> detail) {
    if (auditLogService != null) {
      auditLogService.recordEvent(category, action, actor, targetId, resolveClientIp(request), detail);
    }
  }

  /**
   * 解析当前管理操作主体标识（优先管理员邮箱，其次自动化任务）。
   */
  private String resolveAdminActor(HttpServletRequest request) {
    if (adminSessionHelper != null && request != null) {
      TianwenAdminSessionHelper.AdminSession session = adminSessionHelper.resolveSession(request);
      if (session != null && session.isAllowed()) {
        return session.email;
      }
    }
    return "admin-task";
  }

  private void requireAdminKeyOrSso(String key, HttpServletRequest request) {
    if (key != null && !key.isBlank()) {
      requireAdminKey(key);
      return;
    }
    if (request != null) {
      AdminSessionResult session = resolveAdminSession(request);
      if (session.state == AdminSessionState.ALLOWED) {
        return;
      }
      if (session.state == AdminSessionState.FORBIDDEN) {
        throw new ServiceException(ADMIN_FORBIDDEN_MSG, 403);
      }
    }
    requireAdminKey(key);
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

    boolean whitelisted = user != null && properties != null && properties.isAdminEmailAllowed(user.getPhone());
    TianwenVipLevel rawLevel = whitelisted ? TianwenVipLevel.SUPREME : TianwenVipLevel.of(user.getVipLevel());

    boolean vipActive = whitelisted || isVipActive(user, rawLevel);
    TianwenVipLevel effective = vipActive ? rawLevel : TianwenVipLevel.NORMAL;
    LocalDateTime effectiveExpireAt = whitelisted
        ? LocalDateTime.of(2099, 12, 31, 23, 59, 59)
        : user.getVipExpireAt();

    m.put("vipLevel", effective.getLevel());
    m.put("vipName", effective.getLabel());
    m.put("vipActive", vipActive);
    m.put("vipStartAt", user.getVipStartAt());
    m.put("vipExpireAt", effectiveExpireAt);
    m.put("vipMaxFreeRate", effective.getMaxFreeRate());
    m.put("vipAllAccess", effective.isAllAccess());
    m.put("whitelisted", whitelisted);

    // 便于排查数据库映射/缓存问题
    m.put("rawVipLevel", rawLevel.getLevel());
    m.put("rawVipName", rawLevel.getLabel());

    return m;
  }

  private boolean isVipActive(TianwenH5User user, TianwenVipLevel level) {
    if (user != null && properties != null && properties.isAdminEmailAllowed(user.getPhone())) {
      return true;
    }
    if (user == null || level == null || level == TianwenVipLevel.NORMAL) {
      return false;
    }

    LocalDateTime expireAt = user.getVipExpireAt();
    return expireAt == null || expireAt.isAfter(LocalDateTime.now());
  }
}
