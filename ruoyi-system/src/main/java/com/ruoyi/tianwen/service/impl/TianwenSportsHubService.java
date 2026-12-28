package com.ruoyi.tianwen.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 极速赛云开放平台服务端对接服务。
 * 负责在服务端安全持有应用密钥拉取全球实时足篮赛事、单场直播流、2D 战术动画、高清演播专线与完场加密录像，
 * 并通过短周期内存缓存输出给天问前台直播中心，避免在客户端暴露任何接口密钥。
 */
@Service
public class TianwenSportsHubService {

  private static final Logger log = LoggerFactory.getLogger(TianwenSportsHubService.class);
  private static final long CACHE_TTL_MS = 20_000L;

  private final ObjectMapper objectMapper = new ObjectMapper();
  private final HttpClient httpClient =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
  private final ExecutorService refreshExecutor = Executors.newFixedThreadPool(4);
  private final AtomicBoolean refreshing = new AtomicBoolean(false);

  private volatile Map<String, Object> cachedFeed;
  private volatile long cachedAtMs = 0L;

  /**
   * 获取极速赛云实时赛事、直播频道与录像回放聚合数据包（采用非阻塞 SWR 后台并行刷新）。
   * 命中过期缓存时立即返回旧快照并在后台异步并行拉取；冷启动未命中时并行拉取三路数据避免串行等待。
   *
   * @return 聚合后的直播中心数据包
   */
  public Map<String, Object> getLiveFeedSnapshot() {
    long now = System.currentTimeMillis();
    Map<String, Object> snapshot = cachedFeed;
    if (snapshot != null && (now - cachedAtMs) < CACHE_TTL_MS) {
      return snapshot;
    }

    String base = readEnv("SPORTS_HUB_OPEN_BASE", "https://live.kitspry.com").replaceAll("/+$", "");
    String appId = readEnv("SPORTS_HUB_APP_ID", "");
    String appSecret = readEnv("SPORTS_HUB_APP_SECRET", "");

    if (appId.isEmpty() || appSecret.isEmpty()) {
      Map<String, Object> disabled = new LinkedHashMap<>();
      disabled.put("enabled", false);
      disabled.put("aiRooms", Collections.emptyList());
      disabled.put("matches", Collections.emptyList());
      disabled.put("replays", Collections.emptyList());
      disabled.put("updatedAt", now);
      return disabled;
    }

    if (snapshot != null) {
      triggerAsyncRefresh(base, appId, appSecret);
      return snapshot;
    }
    return refreshFeedParallel(base, appId, appSecret);
  }

  /**
   * 在后台线程发起单次去重并行刷新，避免并发请求重复击穿上游接口。
   */
  private void triggerAsyncRefresh(String base, String appId, String appSecret) {
    if (!refreshing.compareAndSet(false, true)) {
      return;
    }
    refreshExecutor.submit(() -> {
      try {
        refreshFeedParallel(base, appId, appSecret);
      } finally {
        refreshing.set(false);
      }
    });
  }

  /**
   * 使用 CompletableFuture.allOf 并行拉取 AI 陪看间、全球赛事与录像回放三路数据并原子刷新缓存。
   */
  private Map<String, Object> refreshFeedParallel(String base, String appId, String appSecret) {
    long now = System.currentTimeMillis();
    CompletableFuture<List<Map<String, Object>>> roomsFuture =
        CompletableFuture.supplyAsync(() -> fetchAiRooms(base, appId, appSecret), refreshExecutor);
    CompletableFuture<List<Map<String, Object>>> matchesFuture =
        CompletableFuture.supplyAsync(() -> fetchGlobalMatches(base, appId, appSecret), refreshExecutor);
    CompletableFuture<List<Map<String, Object>>> replaysFuture =
        CompletableFuture.supplyAsync(() -> fetchVodReplays(base, appId, appSecret), refreshExecutor);

    CompletableFuture.allOf(roomsFuture, matchesFuture, replaysFuture).join();

    List<Map<String, Object>> aiRooms = roomsFuture.getNow(Collections.emptyList());
    List<Map<String, Object>> matches = matchesFuture.getNow(Collections.emptyList());
    List<Map<String, Object>> replays = replaysFuture.getNow(Collections.emptyList());

    Map<String, Object> result = new LinkedHashMap<>();
    result.put("enabled", true);
    result.put("aiRooms", aiRooms);
    result.put("matches", matches);
    result.put("replays", replays);
    result.put("updatedAt", now);

    if (!aiRooms.isEmpty() || !matches.isEmpty() || !replays.isEmpty()) {
      cachedFeed = result;
      cachedAtMs = now;
    } else if (cachedFeed != null) {
      return cachedFeed;
    }
    return result;
  }

  /**
   * 转发观众弹幕至极速赛云 AI 陪看间并获取 AI 主播实时语音与文字回复。
   *
   * @param roomId AI 陪看间编号
   * @param nickname 观众昵称
   * @param content 弹幕内容
   * @return 互动回复结果
   */
  public Map<String, Object> sendDanmaku(String roomId, String nickname, String content) {
    String base = readEnv("SPORTS_HUB_OPEN_BASE", "https://live.kitspry.com").replaceAll("/+$", "");
    String appId = readEnv("SPORTS_HUB_APP_ID", "");
    String appSecret = readEnv("SPORTS_HUB_APP_SECRET", "");
    if (appId.isEmpty() || appSecret.isEmpty() || roomId == null || roomId.isBlank() || content == null || content.isBlank()) {
      return Map.of("ok", false, "msg", "AI 陪看服务未配置或参数为空");
    }
    try {
      Map<String, Object> payload = new LinkedHashMap<>();
      payload.put("room_id", roomId.trim());
      payload.put("nickname", nickname == null || nickname.isBlank() ? "天问球迷" : nickname.trim());
      payload.put("content", content.trim());
      String bodyJson = objectMapper.writeValueAsString(payload);
      HttpRequest req =
          HttpRequest.newBuilder()
              .uri(URI.create(base + "/open/api/v1/ai-live/rooms/danmaku"))
              .timeout(Duration.ofSeconds(8))
              .header("x-app-id", appId)
              .header("x-app-secret", appSecret)
              .header("Content-Type", "application/json")
              .POST(HttpRequest.BodyPublishers.ofString(bodyJson))
              .build();
      HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
      if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
        JsonNode root = objectMapper.readTree(resp.body());
        if (root.path("code").asInt(-1) == 0) {
          return Map.of("ok", true, "data", objectMapper.convertValue(root.path("data"), Map.class));
        }
      }
    } catch (Exception ex) {
      log.warn("Failed to send danmaku to sports hub: {}", ex.getMessage());
    }
    return Map.of("ok", false, "msg", "弹幕发送暂时繁忙，请稍后再试");
  }

  /**
   * 拉取 24 小时在线 AI 陪看直播间列表。
   *
   * @param base 中台接口基址
   * @param appId 应用标识
   * @param appSecret 应用密钥
   * @return 标准化 AI 直播间数组
   */
  private List<Map<String, Object>> fetchAiRooms(String base, String appId, String appSecret) {
    JsonNode root = getJson(base + "/open/api/v1/ai-live/rooms", appId, appSecret);
    if (root == null || root.path("code").asInt(-1) != 0) {
      return Collections.emptyList();
    }
    JsonNode arr = root.path("data").path("list");
    if (!arr.isArray()) {
      return Collections.emptyList();
    }
    List<Map<String, Object>> out = new ArrayList<>();
    for (JsonNode r : arr) {
      Map<String, Object> item = new LinkedHashMap<>();
      item.put("roomId", r.path("roomId").asText(""));
      item.put("mode", r.path("mode").asText("live_match"));
      item.put("anchorName", r.path("anchorName").asText(""));
      item.put("title", r.path("title").asText(""));
      item.put("embedUrl", r.path("embedUrl").asText(""));
      item.put("mediaStreamUrl", r.path("mediaStreamUrl").asText(""));
      out.add(item);
    }
    return out;
  }

  /**
   * 拉取全球足篮实时与焦点赛程（含单场直播流及 2D 球场动画嵌入地址）。
   *
   * @param base 中台接口基址
   * @param appId 应用标识
   * @param appSecret 应用密钥
   * @return 标准化赛事数组
   */
  private List<Map<String, Object>> fetchGlobalMatches(String base, String appId, String appSecret) {
    JsonNode root = getJson(base + "/open/api/v1/matches/global?sport=all&status=all&page=1&per_page=8", appId, appSecret);
    if (root == null || root.path("code").asInt(-1) != 0) {
      return Collections.emptyList();
    }
    JsonNode arr = root.path("data").path("list");
    if (!arr.isArray()) {
      return Collections.emptyList();
    }
    List<Map<String, Object>> out = new ArrayList<>();
    for (JsonNode n : arr) {
      Map<String, Object> row = new LinkedHashMap<>();
      row.put("matchId", n.path("matchId").asText(""));
      row.put("sport", n.path("sport").asText("football"));
      row.put("statusState", n.path("statusState").asText("upcoming"));
      row.put("displayClock", n.path("displayClock").asText(""));
      row.put("kickoffAt", n.path("kickoffAt").asText(""));
      row.put("leagueZh", n.path("league").path("nameZh").asText(""));
      row.put("leagueEn", n.path("league").path("nameEn").asText(""));
      row.put("homeZh", n.path("homeTeam").path("nameZh").asText(""));
      row.put("homeEn", n.path("homeTeam").path("nameEn").asText(""));
      row.put("homeLogo", n.path("homeTeam").path("logo").asText(""));
      row.put("homeScore", n.path("homeTeam").path("score").isNull() ? null : n.path("homeTeam").path("score").asInt());
      row.put("awayZh", n.path("awayTeam").path("nameZh").asText(""));
      row.put("awayEn", n.path("awayTeam").path("nameEn").asText(""));
      row.put("awayLogo", n.path("awayTeam").path("logo").asText(""));
      row.put("awayScore", n.path("awayTeam").path("score").isNull() ? null : n.path("awayTeam").path("score").asInt());
      row.put("hasLiveStream", n.path("hasLiveStream").asBoolean(false));
      row.put("liveStreamUrl", n.path("liveStreamUrl").asText(""));
      row.put("animationEmbedUrl", n.path("animationEmbedUrl").asText(""));
      out.add(row);
    }
    return out;
  }

  /**
   * 拉取高清体育专线直播频道列表。
   *
   * @param base 中台接口基址
   * @param appId 应用标识
   * @param appSecret 应用密钥
   * @return 标准化频道数组
   */
  private List<Map<String, Object>> fetchLiveChannels(String base, String appId, String appSecret) {
    JsonNode root = getJson(base + "/open/api/v1/media/live-streams?sport=all", appId, appSecret);
    if (root == null || root.path("code").asInt(-1) != 0) {
      return Collections.emptyList();
    }
    JsonNode arr = root.path("data").path("channels");
    if (!arr.isArray()) {
      return Collections.emptyList();
    }
    List<Map<String, Object>> out = new ArrayList<>();
    for (JsonNode c : arr) {
      String signedUrl = c.path("signedM3u8Url").asText("");
      if (signedUrl.isEmpty()) continue;
      Map<String, Object> item = new LinkedHashMap<>();
      item.put("id", c.path("lineCode").asText(""));
      item.put("name", c.path("name").asText(""));
      item.put("nameEn", c.path("nameEn").asText(""));
      item.put("sport", c.path("sport").asText("other"));
      item.put("quality", c.path("quality").asText("HD"));
      item.put("playUrl", signedUrl);
      item.put("fallbackUrl", signedUrl);
      out.add(item);
    }
    return out;
  }

  /**
   * 拉取完场加密赛事录像与集锦点播列表。
   *
   * @param base 中台接口基址
   * @param appId 应用标识
   * @param appSecret 应用密钥
   * @return 标准化录像数组
   */
  private List<Map<String, Object>> fetchVodReplays(String base, String appId, String appSecret) {
    JsonNode root = getJson(base + "/open/api/v1/vod/replays?page=1&per_page=6", appId, appSecret);
    if (root == null || root.path("code").asInt(-1) != 0) {
      return Collections.emptyList();
    }
    JsonNode arr = root.path("data").path("items");
    if (!arr.isArray()) {
      return Collections.emptyList();
    }
    List<Map<String, Object>> out = new ArrayList<>();
    for (JsonNode v : arr) {
      Map<String, Object> item = new LinkedHashMap<>();
      item.put("vodId", v.path("vodId").asText(""));
      item.put("sport", v.path("sport").asText("football"));
      item.put("leagueZh", v.path("leagueZh").asText(""));
      item.put("homeZh", v.path("homeZh").asText(""));
      item.put("awayZh", v.path("awayZh").asText(""));
      item.put("finalHomeScore", v.path("finalHomeScore").isNull() ? null : v.path("finalHomeScore").asInt());
      item.put("finalAwayScore", v.path("finalAwayScore").isNull() ? null : v.path("finalAwayScore").asInt());
      item.put("durationSec", v.path("durationSec").asInt(0));
      item.put("signedPlayUrl", v.path("signedPlayUrl").asText(""));
      item.put("embedPlayerUrl", v.path("embedPlayerUrl").asText(""));
      out.add(item);
    }
    return out;
  }

  /**
   * 携带服务端应用凭证发起开放平台 GET 请求。
   *
   * @param url 完整目标 URL
   * @param appId 应用标识
   * @param appSecret 应用密钥
   * @return 解析后的 JSON 节点，失败时返回 null
   */
  private JsonNode getJson(String url, String appId, String appSecret) {
    try {
      HttpRequest req =
          HttpRequest.newBuilder()
              .uri(URI.create(url))
              .timeout(Duration.ofSeconds(6))
              .header("x-app-id", appId)
              .header("x-app-secret", appSecret)
              .header("Accept", "application/json")
              .GET()
              .build();
      HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
      if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
        return objectMapper.readTree(resp.body());
      }
    } catch (Exception ex) {
      log.warn("Failed to query sports hub endpoint {}: {}", url, ex.getMessage());
    }
    return null;
  }

  private String readEnv(String key, String fallback) {
    String val = System.getenv(key);
    if (val == null || val.isBlank()) {
      val = System.getProperty(key);
    }
    return (val == null || val.isBlank()) ? fallback : val.trim();
  }
}
