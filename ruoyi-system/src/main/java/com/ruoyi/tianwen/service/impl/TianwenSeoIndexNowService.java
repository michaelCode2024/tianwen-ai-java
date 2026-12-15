package com.ruoyi.tianwen.service.impl;

import com.alibaba.fastjson2.JSON;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * SEO IndexNow 赛前主动推送服务。
 *
 * <p>每 30 分钟自动扫描未来 48 小时内新生成的赛前赛事分析页（6 语种 /match/{id}/ 与核心聚合页），
 * 去重后批量推送至 IndexNow（Bing / Yandex / Seznam / Naver 共享索引协议），抢占赛前搜索高峰。
 */
@Service
public class TianwenSeoIndexNowService {

    private static final Logger log = LoggerFactory.getLogger(TianwenSeoIndexNowService.class);
    private static final List<String> EXTRA_LANGS = List.of("zh", "es", "ja", "ko", "pt");
    private static final long DEDUP_TTL_MS = 24L * 3600L * 1000L;
    private static final int MAX_URLS_PER_BATCH = 200;

    private final HttpClient httpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10))
        .build();

    private final Map<String, Long> recentlyPushed = new ConcurrentHashMap<>();

    @Autowired(required = false)
    private JdbcTemplate jdbcTemplate;

    @Value("${tianwen.seo.indexnow-enabled:false}")
    private boolean enabled = false;

    @Value("${tianwen.seo.indexnow-key:}")
    private String indexNowKey = "";

    @Value("${tianwen.seo.site-base-url:https://sports.kitspry.com}")
    private String siteBaseUrl = "https://sports.kitspry.com";

    @Value("${tianwen.seo.indexnow-endpoint:https://api.indexnow.org/indexnow}")
    private String endpoint = "https://api.indexnow.org/indexnow";

    public String getIndexNowKey() {
        return indexNowKey == null ? "" : indexNowKey.trim();
    }

    /**
     * 根据赛前推荐 ID 列表构建 6 语种单场 SEO URL 与核心聚合页 URL。
     */
    public List<String> buildUpcomingUrls(Collection<String> recIds) {
        String base = normalizedBaseUrl();
        Set<String> urls = new LinkedHashSet<>();
        urls.add(base + "/predictions/");
        urls.add(base + "/zh/predictions/");
        urls.add(base + "/predictions/track-record/");

        if (recIds != null) {
            for (String rawId : recIds) {
                String id = rawId == null ? "" : rawId.trim();
                if (id.isEmpty()) {
                    continue;
                }
                urls.add(base + "/match/" + id + "/");
                for (String lang : EXTRA_LANGS) {
                    urls.add(base + "/" + lang + "/match/" + id + "/");
                }
                if (urls.size() >= MAX_URLS_PER_BATCH) {
                    break;
                }
            }
        }
        return new ArrayList<>(urls);
    }

    /**
     * 定时扫描未来 48 小时赛前赛事并推送至 IndexNow（每 30 分钟执行一次）。
     */
    @Scheduled(fixedDelay = 1800000L, initialDelay = 120000L)
    public Map<String, Object> pushUpcomingMatchesScheduled() {
        Map<String, Object> result = new LinkedHashMap<>();
        String key = getIndexNowKey();
        if (!enabled || key.isEmpty()) {
            result.put("pushed", false);
            result.put("reason", "indexnow_disabled_or_missing_key");
            return result;
        }
        if (jdbcTemplate == null) {
            result.put("pushed", false);
            result.put("reason", "datasource_unavailable");
            return result;
        }

        List<String> recIds = jdbcTemplate.query(
            "SELECT CAST(id AS CHAR) FROM football_ai_recommend_record "
                + "WHERE IFNULL(is_latest, 1) = 1 "
                + "AND result_status = 0 "
                + "AND match_time >= NOW() "
                + "AND match_time <= DATE_ADD(NOW(), INTERVAL 48 HOUR) "
                + "ORDER BY IFNULL(rate, 0) DESC, match_time ASC LIMIT 30",
            (rs, rowNum) -> rs.getString(1)
        );
        List<String> candidates = buildUpcomingUrls(recIds);
        return submitUrls(candidates);
    }

    /**
     * 过滤 24 小时内已推送的 URL 并批量提交到 IndexNow。
     */
    public Map<String, Object> submitUrls(List<String> urls) {
        Map<String, Object> result = new LinkedHashMap<>();
        String key = getIndexNowKey();
        if (key.isEmpty()) {
            result.put("pushed", false);
            result.put("reason", "missing_key");
            return result;
        }
        long now = System.currentTimeMillis();
        recentlyPushed.entrySet().removeIf(e -> now - e.getValue() > DEDUP_TTL_MS);

        List<String> fresh = new ArrayList<>();
        for (String url : urls == null ? Collections.<String>emptyList() : urls) {
            if (url != null && !url.isBlank() && !recentlyPushed.containsKey(url)) {
                fresh.add(url);
            }
            if (fresh.size() >= MAX_URLS_PER_BATCH) {
                break;
            }
        }
        if (fresh.isEmpty()) {
            result.put("pushed", false);
            result.put("count", 0);
            result.put("reason", "all_recently_pushed");
            return result;
        }

        String base = normalizedBaseUrl();
        String host = URI.create(base).getHost();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("host", host);
        payload.put("key", key);
        payload.put("keyLocation", base + "/indexnow-key.txt");
        payload.put("urlList", fresh);

        try {
            HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(endpoint))
                .timeout(Duration.ofSeconds(15))
                .header("Content-Type", "application/json; charset=utf-8")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.toJSONString(payload)))
                .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            int status = resp.statusCode();
            boolean ok = status >= 200 && status < 300;
            if (ok) {
                for (String url : fresh) {
                    recentlyPushed.put(url, now);
                }
                log.info("SEO IndexNow 赛前推送成功: count={}, status={}", fresh.size(), status);
            } else {
                log.warn("SEO IndexNow 推送返回非 2xx: status={}, body={}", status, resp.body());
            }
            result.put("pushed", ok);
            result.put("status", status);
            result.put("count", fresh.size());
            return result;
        } catch (Exception ex) {
            log.warn("SEO IndexNow 推送异常: {}", ex.getMessage());
            result.put("pushed", false);
            result.put("count", fresh.size());
            result.put("error", ex.getMessage());
            return result;
        }
    }

    private String normalizedBaseUrl() {
        String raw = (siteBaseUrl == null || siteBaseUrl.trim().isEmpty())
            ? "https://sports.kitspry.com"
            : siteBaseUrl.trim();
        return raw.replaceAll("/+$", "");
    }
}
