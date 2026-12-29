package com.ruoyi.tianwen.service.impl;

import com.ruoyi.tianwen.mapper.TianwenAnalyticsMapper;
import com.ruoyi.tianwen.service.ITianwenAnalyticsService;
import jakarta.annotation.PostConstruct;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * 天问AI 战绩 V2 + 数据中心 V2。
 *
 * 统计首条合格赛前主推，综合指标同场去重。
 * 全赢与半赢计中，全输与半输计失，走水仅进入已结算和不败场次。
 */
@Service
public class TianwenAnalyticsServiceImpl
        implements ITianwenAnalyticsService {

    private static final ZoneId LOCAL_ZONE = ZoneId.of("Asia/Shanghai");
    private static final long ANALYTICS_FRESH_MILLIS = 60_000L;
    private static final long ANALYTICS_STALE_MILLIS = 1_800_000L;
    private static final int MAX_ANALYTICS_CACHE_SIZE = 100;
    private final Map<String, CacheEntry> analyticsCache = new ConcurrentHashMap<>();
    private final java.util.Set<String> refreshingKeys = ConcurrentHashMap.newKeySet();
    /** 同键并发请求合并表，防止冷启动或缓存过期瞬间重复穿透数据库。 */
    private final Map<String, CompletableFuture<Map<String,Object>>> inFlightComputations = new ConcurrentHashMap<>();

    private final TianwenAnalyticsMapper analyticsMapper;

    public TianwenAnalyticsServiceImpl(
            TianwenAnalyticsMapper analyticsMapper) {
        this.analyticsMapper = analyticsMapper;
    }

    @PostConstruct
    public void warmupAnalyticsCache() {
        CompletableFuture.runAsync(this::refreshCoreAnalytics);
    }

    @Scheduled(fixedDelay = 180_000L, initialDelay = 20_000L)
    public void scheduledRefreshAnalytics() {
        refreshCoreAnalytics();
    }

    private void refreshCoreAnalytics() {
        for (String days : List.of("7", "30")) {
            for (String sport : List.of("football", "basketball", "all")) {
                safeWarm(() -> performance(Map.of("days", days, "sport", sport, "min_rate", "90")));
            }
            safeWarm(() -> dataOverview(Map.of("days", days, "min_rate", "90")));
            safeWarm(() -> dataTrend(Map.of("days", days, "min_rate", "90")));
            safeWarm(() -> dataModels(Map.of("days", days, "min_rate", "90")));
        }
        safeWarm(() -> dailyReports(Map.of("days", "14")));
    }

    private void safeWarm(Runnable task) {
        try {
            task.run();
        } catch (Exception ignored) {
            // 预热/后台刷新失败不影响主请求或后续预热项
        }
    }

    @Override
    public Map<String,Object> performance(
            Map<String,String> query) {

        QuerySpec spec = parse(query);
        return getOrCompute("performance", spec.db, () -> {
            CompletableFuture<Map<String,Object>> fOverview =
                    CompletableFuture.supplyAsync(() -> safeMap(analyticsMapper.selectOverview(spec.db)));
            CompletableFuture<List<Map<String,Object>>> fDaily =
                    CompletableFuture.supplyAsync(() -> safeList(analyticsMapper.selectDailyTrend(spec.db)));
            CompletableFuture<List<Map<String,Object>>> fMarket =
                    CompletableFuture.supplyAsync(() -> safeList(analyticsMapper.selectMarketStats(spec.db)));
            CompletableFuture<List<Map<String,Object>>> fRate =
                    CompletableFuture.supplyAsync(() -> safeList(analyticsMapper.selectRateBucketStats(spec.db)));
            CompletableFuture<List<Map<String,Object>>> fModel =
                    CompletableFuture.supplyAsync(() -> safeList(analyticsMapper.selectModelStats(modelQuery(spec.db))));

            Map<String,Object> overview = fOverview.join();
            List<Map<String,Object>> daily = fDaily.join();
            List<Map<String,Object>> marketStats = fMarket.join();
            List<Map<String,Object>> rateStats = fRate.join();
            List<Map<String,Object>> modelStats = fModel.join();

            Map<String,Object> out =
                    new LinkedHashMap<>();

            out.put("code", 200);
            out.put("range", spec.range);
            out.put("days", spec.days);
            out.put("filters", spec.filters);

            out.put("overview", overview);
            out.put("daily", daily);

            out.put(
                    "bestMarket",
                    best(marketStats)
            );

            out.put(
                    "bestRateBucket",
                    best(rateStats)
            );

            out.put(
                    "bestModel",
                    best(modelStats)
            );

            out.put("marketStats", marketStats);
            out.put("rateStats", rateStats);
            out.put("modelStats", modelStats);

            return out;
        });
    }

    @Override
    public Map<String,Object> dataOverview(
            Map<String,String> query) {

        QuerySpec spec = parse(query);
        return getOrCompute("dataOverview", spec.db, () -> {
            CompletableFuture<Map<String,Object>> fOverview =
                    CompletableFuture.supplyAsync(() -> safeMap(analyticsMapper.selectOverview(spec.db)));
            CompletableFuture<List<Map<String,Object>>> fRateDist =
                    CompletableFuture.supplyAsync(() -> safeList(analyticsMapper.selectRateDistribution(spec.db)));
            CompletableFuture<List<Map<String,Object>>> fResultDist =
                    CompletableFuture.supplyAsync(() -> safeList(analyticsMapper.selectResultDistribution(spec.db)));
            CompletableFuture<List<Map<String,Object>>> fSportStats =
                    CompletableFuture.supplyAsync(() -> safeList(analyticsMapper.selectSportStats(spec.db)));

            Map<String,Object> out =
                    new LinkedHashMap<>();

            out.put("code", 200);
            out.put("range", spec.range);
            out.put("days", spec.days);
            out.put("filters", spec.filters);
            out.put("overview", fOverview.join());
            out.put("rateDistribution", fRateDist.join());
            out.put("resultDistribution", fResultDist.join());
            out.put("sportStats", fSportStats.join());

            return out;
        });
    }

    @Override
    public Map<String,Object> dataTrend(
            Map<String,String> query) {

        QuerySpec spec = parse(query);
        return getOrCompute("dataTrend", spec.db, () -> {
            Map<String,Object> out =
                    new LinkedHashMap<>();

            out.put("code", 200);
            out.put("range", spec.range);
            out.put("days", spec.days);
            out.put("filters", spec.filters);

            out.put(
                    "daily",
                    safeList(
                            analyticsMapper.selectDailyTrend(
                                    spec.db
                            )
                    )
            );

            return out;
        });
    }

    @Override
    public Map<String,Object> dataModels(
            Map<String,String> query) {

        QuerySpec spec = parse(query);
        return getOrCompute("dataModels", spec.db, () -> {
            List<Map<String,Object>> modelStats =
                    safeList(
                            analyticsMapper.selectModelStats(modelQuery(spec.db))
                    );

            Map<String,Object> out =
                    new LinkedHashMap<>();

            out.put("code", 200);
            out.put("range", spec.range);
            out.put("days", spec.days);
            out.put("filters", spec.filters);
            out.put("items", modelStats);
            out.put("bestModel", best(modelStats));

            return out;
        });
    }

    /**
     * 按自然日倒序查询全站每日预测率汇总日报，包含今日实时、昨日完场与近 N 日明细。
     *
     * @param query 查询参数（days 默认 14）
     * @return 日报结构化结果
     */
    @Override
    public Map<String,Object> dailyReports(
            Map<String,String> query) {

        Map<String,String> normalized = new LinkedHashMap<>(query == null ? Collections.emptyMap() : query);
        normalized.putIfAbsent("days", "14");
        QuerySpec spec = parse(normalized);
        return getOrCompute("dailyReports", spec.db, () -> {
            List<Map<String,Object>> items = safeList(analyticsMapper.selectDailyReportSummary(spec.db));
            String todayStr = LocalDate.now(LOCAL_ZONE).toString();
            String yesterdayStr = LocalDate.now(LOCAL_ZONE).minusDays(1L).toString();
            Map<String,Object> todaySummary = null;
            Map<String,Object> yesterdaySummary = null;
            for (Map<String,Object> row : items) {
                String d = String.valueOf(row.get("stat_date"));
                if (todayStr.equals(d)) {
                    todaySummary = row;
                } else if (yesterdayStr.equals(d)) {
                    yesterdaySummary = row;
                }
            }
            Map<String,Object> out = new LinkedHashMap<>();
            out.put("code", 200);
            out.put("days", spec.days);
            out.put("todayDate", todayStr);
            out.put("yesterdayDate", yesterdayStr);
            out.put("todaySummary", todaySummary);
            out.put("yesterdaySummary", yesterdaySummary);
            out.put("items", items);
            return out;
        });
    }

    /**
     * 最佳维度：
     * 按 hit_rate DESC, settled DESC 选出最佳项（不依赖 SQL 排序，兼容按区间排序的 rateStats）。
     * 为避免“1场1中=100%”误导，优先选择已结算样本>=3。
     * 如果全部不到3场，再退回已结算样本>0 的最佳项。
     */
    private Map<String,Object> best(
            List<Map<String,Object>> rows) {

        if (rows == null || rows.isEmpty()) {
            return null;
        }

        Map<String,Object> bestQualified = null;
        Map<String,Object> bestAny = null;

        for (Map<String,Object> row : rows) {
            if (row == null) {
                continue;
            }
            long settled = number(row.get("settled")) - number(row.get("push_count"));
            if (settled >= 3 && isBetterStat(row, bestQualified)) {
                bestQualified = row;
            }
            if (settled > 0 && isBetterStat(row, bestAny)) {
                bestAny = row;
            }
        }

        if (bestQualified != null) {
            return bestQualified;
        }
        return bestAny;
    }

    private boolean isBetterStat(Map<String,Object> candidate, Map<String,Object> currentBest) {
        if (currentBest == null) {
            return true;
        }
        double candRate = doubleVal(candidate.get("hit_rate"));
        double bestRate = doubleVal(currentBest.get("hit_rate"));
        int rateCmp = Double.compare(candRate, bestRate);
        if (rateCmp != 0) {
            return rateCmp > 0;
        }
        return number(candidate.get("settled")) - number(candidate.get("push_count"))
                > number(currentBest.get("settled")) - number(currentBest.get("push_count"));
    }

    private double doubleVal(Object value) {
        if (value instanceof Number) {
            return ((Number) value).doubleValue();
        }
        try {
            if (value == null) {
                return -1D;
            }
            String s = String.valueOf(value).trim();
            return s.isEmpty() ? -1D : Double.parseDouble(s);
        } catch (Exception e) {
            return -1D;
        }
    }

    private static Map<String,Object> modelQuery(Map<String,Object> query) {
        Map<String,Object> perModel = new LinkedHashMap<>(query);
        perModel.put("byModel", true);
        return perModel;
    }

    private QuerySpec parse(
            Map<String,String> query) {

        Map<String,String> q =
                query == null
                        ? Collections.emptyMap()
                        : query;

        int days =
                positiveInt(
                        q.get("days"),
                        7,
                        1,
                        365
                );

        LocalDate endDate = LocalDate.now(LOCAL_ZONE).plusDays(1);
        LocalDate startDate = endDate.minusDays(days);

        Map<String,Object> db =
                new LinkedHashMap<>();

        db.put(
                "startTime",
                startDate.atStartOfDay()
        );

        db.put(
                "endTime",
                endDate.atStartOfDay()
        );

        db.put(
                "sport",
                normalizeSport(
                        q.get("sport")
                )
        );

        db.put(
                "model",
                normalizeModel(
                        q.get("model")
                )
        );

        db.put(
                "market",
                trim(
                        q.get("market")
                )
        );

        db.put("recommendRole", "primary");

        db.put(
                "minRate",
                decimal(
                        q.get("min_rate")
                )
        );

        db.put(
                "maxRate",
                decimal(
                        q.get("max_rate")
                )
        );

        Map<String,Object> filters =
                new LinkedHashMap<>();

        filters.put(
                "sport",
                db.get("sport")
        );

        filters.put(
                "model",
                db.get("model")
        );

        filters.put(
                "market",
                db.get("market")
        );

        filters.put(
                "recommendRole",
                db.get("recommendRole")
        );

        filters.put(
                "minRate",
                db.get("minRate")
        );

        filters.put(
                "maxRate",
                db.get("maxRate")
        );

        QuerySpec spec =
                new QuerySpec();

        spec.days = days;
        spec.db = db;
        spec.filters = filters;
        spec.range =
                startDate.toString()
                        + " ~ "
                        + LocalDate.now(LOCAL_ZONE);

        return spec;
    }

    private String normalizeSport(
            String value) {

        String v = trim(value).toLowerCase();

        if ("basketball".equals(v)
                || "football".equals(v)) {
            return v;
        }

        return "all";
    }

    private String normalizeModel(
            String value) {

        String v = trim(value).toLowerCase();

        if ("jiebao".equals(v)
                || "nami".equals(v)) {
            return v;
        }

        return "all";
    }

    private String trim(String value) {
        return value == null
                ? ""
                : value.trim();
    }

    private Double decimal(String value) {
        try {
            if (value == null
                    || value.trim().isEmpty()) {
                return null;
            }

            return Double.valueOf(
                    value.trim()
            );
        } catch (Exception e) {
            return null;
        }
    }

    private int positiveInt(
            String value,
            int defaultValue,
            int min,
            int max) {

        int n;

        try {
            n = Integer.parseInt(value);
        } catch (Exception e) {
            n = defaultValue;
        }

        return Math.max(
                min,
                Math.min(max, n)
        );
    }

    private long number(Object value) {
        if (value instanceof Number) {
            return ((Number)value)
                    .longValue();
        }

        try {
            return Long.parseLong(
                    String.valueOf(value)
            );
        } catch (Exception e) {
            return 0L;
        }
    }

    private Map<String,Object> safeMap(
            Map<String,Object> value) {

        return value == null
                ? new LinkedHashMap<>()
                : value;
    }

    private List<Map<String,Object>> safeList(
            List<Map<String,Object>> value) {

        return value == null
                ? new ArrayList<>()
                : value;
    }

    /**
     * 读取或计算战绩分析缓存；命中未过期缓存时支持后台异步刷新，未命中时按查询键合并并发计算。
     *
     * @param method 统计接口方法名
     * @param db 标准化查询参数
     * @param loader 数据库聚合加载函数
     * @return 浅拷贝后的统计结果映射
     */
    private Map<String,Object> getOrCompute(
            String method,
            Map<String,Object> db,
            Supplier<Map<String,Object>> loader) {

        String key = buildCacheKey(method, db);
        long now = System.currentTimeMillis();
        CacheEntry cached = analyticsCache.get(key);
        if (cached != null && cached.staleAt > now) {
            if (cached.freshUntil <= now && refreshingKeys.add(key)) {
                CompletableFuture.runAsync(() -> {
                    try {
                        putAnalyticsCache(key, loader.get(), System.currentTimeMillis());
                    } finally {
                        refreshingKeys.remove(key);
                    }
                });
            }
            return new LinkedHashMap<>(cached.data);
        }

        CompletableFuture<Map<String,Object>> existing = inFlightComputations.get(key);
        if (existing != null) {
            return new LinkedHashMap<>(existing.join());
        }

        CompletableFuture<Map<String,Object>> created = new CompletableFuture<>();
        CompletableFuture<Map<String,Object>> prior = inFlightComputations.putIfAbsent(key, created);
        if (prior != null) {
            return new LinkedHashMap<>(prior.join());
        }

        try {
            Map<String,Object> fresh = loader.get();
            putAnalyticsCache(key, fresh, System.currentTimeMillis());
            created.complete(fresh);
            return new LinkedHashMap<>(fresh);
        } catch (Throwable ex) {
            created.completeExceptionally(ex);
            throw ex;
        } finally {
            inFlightComputations.remove(key, created);
        }
    }

    private void putAnalyticsCache(String key, Map<String,Object> fresh, long now) {
        if (analyticsCache.size() >= MAX_ANALYTICS_CACHE_SIZE) {
            analyticsCache.entrySet().removeIf(e -> e.getValue().staleAt <= now);
            if (analyticsCache.size() >= MAX_ANALYTICS_CACHE_SIZE) {
                analyticsCache.clear();
            }
        }
        analyticsCache.put(key, new CacheEntry(
                now + ANALYTICS_FRESH_MILLIS,
                now + ANALYTICS_STALE_MILLIS,
                fresh));
    }

    private String buildCacheKey(String method, Map<String,Object> db) {
        TreeMap<String, String> sorted = new TreeMap<>();
        if (db != null) {
            for (Map.Entry<String, Object> e : db.entrySet()) {
                sorted.put(e.getKey(), String.valueOf(e.getValue()));
            }
        }
        return method + ":" + sorted;
    }

    private static class CacheEntry {
        final long freshUntil;
        final long staleAt;
        final Map<String,Object> data;

        CacheEntry(long freshUntil, long staleAt, Map<String,Object> data) {
            this.freshUntil = freshUntil;
            this.staleAt = staleAt;
            this.data = data;
        }
    }

    private static class QuerySpec {
        int days;
        String range;
        Map<String,Object> db;
        Map<String,Object> filters;
    }
}
