package com.ruoyi.tianwen.service.impl;

import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.tianwen.domain.TianwenVipLevel;
import com.ruoyi.tianwen.service.ITianwenUserService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 天问体育独立管理后台商用运营服务。
 *
 * <p>基于真实业务表（{@code tw_h5_user}、{@code tw_h5_pay_order}、{@code tw_h5_order}、
 * {@code tw_h5_withdraw_order}、{@code tw_h5_account_log}、{@code football_ai_recommend_record}）
 * 提供经营总览统计、注册与会员服务端分页及调账、充值订单管理、链上提现审核与资金账变流水查询。
 */
@Service
public class TianwenAdminCommercialService {

    private static final Logger log = LoggerFactory.getLogger(TianwenAdminCommercialService.class);
    private static final ZoneId SHANGHAI_ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter BJ_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final long OVERVIEW_CACHE_TTL_MS = 30_000L;

    /** 守护弹性查询线程池，用于将跨网管理后台的独立统计与分页 SQL 并行派发（空闲 60s 自动回收，杜绝嵌套等待饥饿）。 */
    private static final AtomicInteger QUERY_THREAD_SEQ = new AtomicInteger(1);
    private final ExecutorService queryPool = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "tw-admin-query-" + QUERY_THREAD_SEQ.getAndIncrement());
        t.setDaemon(true);
        return t;
    });

    /** 经营总览 30 秒内存短缓存（按窗口天数分桶），调账或审核后主动失效。 */
    private final ConcurrentHashMap<Integer, CachedOverview> overviewCache = new ConcurrentHashMap<>();

    private record CachedOverview(Map<String, Object> payload, long cachedAtMs) {
    }

    /** 主动失效经营总览短缓存，确保后台写操作后总览指标立即反映最新状态。 */
    public void invalidateOverviewCache() {
        overviewCache.clear();
    }

    private <T> CompletableFuture<T> supplyAsync(Supplier<T> supplier, T fallback) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return supplier.get();
            } catch (Exception e) {
                log.debug("商用后台并行查询降级返回默认值: {}", e.getMessage());
                return fallback;
            }
        }, queryPool);
    }

    private final JdbcTemplate jdbcTemplate;
    private final ITianwenUserService userService;
    private final TianwenAuditLogService auditLogService;
    private final TianwenOpsAlertService opsAlertService;

    /**
     * 构造天问商用后台管理服务。
     *
     * @param jdbcTemplate 数据源 JDBC 模板
     * @param userService H5 用户服务（用于调账/封禁后驱逐会话缓存）
     * @param auditLogService 安全审计日志服务（可选）
     * @param opsAlertService Telegram 运营通知服务（可选）
     */
    @Autowired
    public TianwenAdminCommercialService(
            JdbcTemplate jdbcTemplate,
            @Autowired(required = false) ITianwenUserService userService,
            @Autowired(required = false) TianwenAuditLogService auditLogService,
            @Autowired(required = false) TianwenOpsAlertService opsAlertService) {
        this.jdbcTemplate = jdbcTemplate;
        this.userService = userService;
        this.auditLogService = auditLogService;
        this.opsAlertService = opsAlertService;
    }

    /**
     * 聚合经营总览核心 KPI、双序列趋势、注册渠道分布、套餐档位销量及赛事命中率多维统计。
     *
     * @param days 趋势统计窗口天数（仅允许 7 或 30，默认 7）
     * @return 经营总览 JSON 响应映射
     */
    public Map<String, Object> buildOverview(int days) {
        int safeDays = days >= 30 ? 30 : 7;
        long nowMs = System.currentTimeMillis();
        CachedOverview cached = overviewCache.get(safeDays);
        if (cached != null && (nowMs - cached.cachedAtMs()) < OVERVIEW_CACHE_TTL_MS) {
            return cached.payload();
        }

        LocalDate today = LocalDate.now(SHANGHAI_ZONE);
        String todayStart = today.toString() + " 00:00:00";
        String start7d = today.minusDays(6).toString() + " 00:00:00";
        String start30d = today.minusDays(29).toString() + " 00:00:00";
        String windowStart = today.minusDays(safeDays - 1L).toString() + " 00:00:00";

        // 将同表多条串行统计合并为单条聚合 SQL，并与其余独立查询并行执行以压低跨网 RTT
        CompletableFuture<Map<String, Object>> userAggF = supplyAsync(() -> {
            List<Map<String, Object>> rows = queryList(
                    "SELECT COUNT(1) AS total_users, "
                            + "SUM(CASE WHEN created_at >= ? THEN 1 ELSE 0 END) AS today_new, "
                            + "SUM(CASE WHEN created_at >= ? THEN 1 ELSE 0 END) AS new_7d, "
                            + "SUM(CASE WHEN created_at >= ? THEN 1 ELSE 0 END) AS new_30d, "
                            + "SUM(CASE WHEN vip_level > 0 AND (vip_expire_at IS NULL OR vip_expire_at > NOW()) THEN 1 ELSE 0 END) AS active_vip, "
                            + "SUM(CASE WHEN LOWER(phone) LIKE 'tg_%' OR LOWER(phone) LIKE '%telegram%' THEN 1 ELSE 0 END) AS tg_cnt, "
                            + "SUM(CASE WHEN phone LIKE '%@%' AND LOWER(phone) NOT LIKE 'tg_%' AND LOWER(phone) NOT LIKE '%telegram%' THEN 1 ELSE 0 END) AS google_cnt "
                            + "FROM tw_h5_user",
                    todayStart, start7d, start30d);
            return rows.isEmpty() ? Map.of() : rows.get(0);
        }, Map.of());

        CompletableFuture<Long> paidVipF = supplyAsync(() -> queryLong(
                "SELECT COUNT(1) FROM tw_h5_user u "
                        + "WHERE u.vip_level > 0 AND (u.vip_expire_at IS NULL OR u.vip_expire_at > NOW()) "
                        + "AND (EXISTS (SELECT 1 FROM tw_h5_pay_order p WHERE p.user_id = u.id AND p.status = 'PAID') "
                        + "OR EXISTS (SELECT 1 FROM tw_h5_order o WHERE o.user_id = u.id AND LOWER(o.status) = 'paid'))"),
                0L);

        CompletableFuture<Map<String, Object>> payAggF = supplyAsync(() -> {
            List<Map<String, Object>> rows = queryList(
                    "SELECT "
                            + "COALESCE(SUM(CASE WHEN COALESCE(paid_at, updated_at, created_at) >= ? "
                            + "  THEN COALESCE(NULLIF(CAST(actual_amount AS DECIMAL(18,4)), 0), usd_amount, 0) ELSE 0 END), 0) AS today_usdt, "
                            + "COALESCE(SUM(COALESCE(NULLIF(CAST(actual_amount AS DECIMAL(18,4)), 0), usd_amount, 0)), 0) AS total_usdt, "
                            + "COALESCE(SUM(CASE WHEN COALESCE(paid_at, updated_at, created_at) >= ? "
                            + "  THEN COALESCE(NULLIF(CAST(actual_amount AS DECIMAL(18,4)), 0), usd_amount, 0) ELSE 0 END), 0) AS window_usdt, "
                            + "SUM(CASE WHEN COALESCE(paid_at, updated_at, created_at) >= ? THEN 1 ELSE 0 END) AS today_orders, "
                            + "COUNT(1) AS total_orders "
                            + "FROM tw_h5_pay_order WHERE status = 'PAID'",
                    todayStart, windowStart, todayStart);
            return rows.isEmpty() ? Map.of() : rows.get(0);
        }, Map.of());

        CompletableFuture<Map<String, Object>> wdAggF = supplyAsync(() -> {
            List<Map<String, Object>> rows = queryList(
                    "SELECT COUNT(1) AS pending_cnt, COALESCE(SUM(amount), 0) AS pending_amt "
                            + "FROM tw_h5_withdraw_order WHERE status = 'PENDING_AUDIT'");
            return rows.isEmpty() ? Map.of() : rows.get(0);
        }, Map.of());

        CompletableFuture<Long> orderedUsersF = supplyAsync(() -> queryLong(
                "SELECT COUNT(DISTINCT user_id) FROM ("
                        + "SELECT user_id FROM tw_h5_pay_order "
                        + "UNION SELECT user_id FROM tw_h5_order"
                        + ") t"),
                0L);

        CompletableFuture<Long> paidUsersF = supplyAsync(() -> queryLong(
                "SELECT COUNT(DISTINCT user_id) FROM ("
                        + "SELECT user_id FROM tw_h5_pay_order WHERE status = 'PAID' "
                        + "UNION SELECT user_id FROM tw_h5_order WHERE LOWER(status) = 'paid'"
                        + ") t"),
                0L);

        CompletableFuture<List<Map<String, Object>>> dailyTrendF = supplyAsync(
                () -> buildDailyTrend(today, safeDays), List.of());
        CompletableFuture<List<Map<String, Object>>> planDistF = supplyAsync(
                this::buildPlanDistribution, List.of());
        CompletableFuture<Map<String, Object>> matchAnalyticsF = supplyAsync(
                () -> buildMatchAnalytics(safeDays), Map.of());

        CompletableFuture.allOf(
                userAggF, paidVipF, payAggF, wdAggF, orderedUsersF, paidUsersF,
                dailyTrendF, planDistF, matchAnalyticsF).join();

        Map<String, Object> userAgg = userAggF.join();
        long totalUsers = toLong(userAgg.get("total_users"), 0L);
        long todayNewUsers = toLong(userAgg.get("today_new"), 0L);
        long newUsers7d = toLong(userAgg.get("new_7d"), 0L);
        long newUsers30d = toLong(userAgg.get("new_30d"), 0L);
        long activeVipUsers = toLong(userAgg.get("active_vip"), 0L);
        long tgCnt = toLong(userAgg.get("tg_cnt"), 0L);
        long googleCnt = toLong(userAgg.get("google_cnt"), 0L);
        long phoneCnt = Math.max(0L, totalUsers - tgCnt - googleCnt);

        long paidVipUsers = paidVipF.join();
        long trialVipUsers = Math.max(0L, activeVipUsers - paidVipUsers);

        Map<String, Object> payAgg = payAggF.join();
        BigDecimal todayPaidUsdt = toDecimal(payAgg.get("today_usdt"));
        BigDecimal totalPaidUsdt = toDecimal(payAgg.get("total_usdt"));
        BigDecimal windowPaidUsdt = toDecimal(payAgg.get("window_usdt"));
        long todayPaidOrders = toLong(payAgg.get("today_orders"), 0L);
        long totalPaidOrders = toLong(payAgg.get("total_orders"), 0L);

        Map<String, Object> wdAgg = wdAggF.join();
        long pendingWithdraws = toLong(wdAgg.get("pending_cnt"), 0L);
        BigDecimal pendingWithdrawAmount = toDecimal(wdAgg.get("pending_amt"));

        long orderedUsers = orderedUsersF.join();
        long paidUsers = paidUsersF.join();

        Map<String, Object> funnel = new LinkedHashMap<>();
        funnel.put("registeredUsers", totalUsers);
        funnel.put("orderedUsers", orderedUsers);
        funnel.put("paidUsers", paidUsers);
        funnel.put("orderRate", pct(orderedUsers, totalUsers));
        funnel.put("payRate", pct(paidUsers, orderedUsers));
        funnel.put("overallRate", pct(paidUsers, totalUsers));

        Map<String, Object> kpis = new LinkedHashMap<>();
        kpis.put("totalUsers", totalUsers);
        kpis.put("todayNewUsers", todayNewUsers);
        kpis.put("newUsers7d", newUsers7d);
        kpis.put("newUsers30d", newUsers30d);
        kpis.put("activeVipUsers", activeVipUsers);
        kpis.put("paidVipUsers", paidVipUsers);
        kpis.put("trialVipUsers", trialVipUsers);
        kpis.put("todayPaidUsdt", formatMoney(todayPaidUsdt));
        kpis.put("totalPaidUsdt", formatMoney(totalPaidUsdt));
        kpis.put("windowPaidUsdt", formatMoney(windowPaidUsdt));
        kpis.put("todayPaidOrders", todayPaidOrders);
        kpis.put("totalPaidOrders", totalPaidOrders);
        kpis.put("pendingWithdraws", pendingWithdraws);
        kpis.put("pendingWithdrawAmount", formatMoney(pendingWithdrawAmount));

        List<Map<String, Object>> channelDistribution = new ArrayList<>(3);
        channelDistribution.add(channelRow("google", "Google 登录", googleCnt, totalUsers));
        channelDistribution.add(channelRow("telegram", "Telegram 登录", tgCnt, totalUsers));
        channelDistribution.add(channelRow("phone", "手机号注册", phoneCnt, totalUsers));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put("days", safeDays);
        out.put("serverTime", LocalDateTime.now(SHANGHAI_ZONE).format(BJ_FMT));
        out.put("kpis", kpis);
        out.put("funnel", funnel);
        out.put("dailyTrend", dailyTrendF.join());
        out.put("channelDistribution", channelDistribution);
        out.put("planDistribution", planDistF.join());
        out.put("matchAnalytics", matchAnalyticsF.join());
        overviewCache.put(safeDays, new CachedOverview(out, System.currentTimeMillis()));
        return out;
    }

    /**
     * 服务端分页查询注册与会员列表，支持关键词、VIP 状态与注册渠道多维筛选。
     *
     * @param q 搜索关键词（用户 ID / 账号 / 昵称）
     * @param vipStatus VIP 状态筛选（all / paid_vip / trial / vip / normal / banned）
     * @param channel 注册渠道筛选（all / google / telegram / phone）
     * @param page 页码（从 1 开始）
     * @param pageSize 每页条数（1–100，默认 10）
     * @return 分页结果与汇总计数
     */
    public Map<String, Object> listUsers(String q, String vipStatus, String channel, int page, int pageSize) {
        int safePage = Math.max(1, page);
        int safeSize = Math.min(Math.max(1, pageSize), 100);
        int offset = (safePage - 1) * safeSize;

        StringBuilder where = new StringBuilder(" WHERE 1=1 ");
        List<Object> params = new ArrayList<>();

        String kw = trim(q);
        if (!kw.isEmpty()) {
            if (kw.matches("^\\d+$")) {
                where.append(" AND (u.id = ? OR u.phone LIKE ? OR u.nickname LIKE ?) ");
                params.add(Long.parseLong(kw));
                params.add("%" + kw + "%");
                params.add("%" + kw + "%");
            } else {
                where.append(" AND (u.phone LIKE ? OR u.nickname LIKE ?) ");
                params.add("%" + kw + "%");
                params.add("%" + kw + "%");
            }
        }

        String vs = trim(vipStatus).toLowerCase(Locale.ROOT);
        if ("paid_vip".equals(vs)) {
            where.append(" AND u.vip_level > 0 AND (u.vip_expire_at IS NULL OR u.vip_expire_at > NOW()) "
                    + "AND (EXISTS (SELECT 1 FROM tw_h5_pay_order p WHERE p.user_id = u.id AND p.status = 'PAID') "
                    + "OR EXISTS (SELECT 1 FROM tw_h5_order o WHERE o.user_id = u.id AND LOWER(o.status) = 'paid')) ");
        } else if ("trial".equals(vs)) {
            where.append(" AND u.vip_level > 0 AND (u.vip_expire_at IS NULL OR u.vip_expire_at > NOW()) "
                    + "AND NOT EXISTS (SELECT 1 FROM tw_h5_pay_order p WHERE p.user_id = u.id AND p.status = 'PAID') "
                    + "AND NOT EXISTS (SELECT 1 FROM tw_h5_order o WHERE o.user_id = u.id AND LOWER(o.status) = 'paid') ");
        } else if ("vip".equals(vs)) {
            where.append(" AND u.vip_level > 0 AND (u.vip_expire_at IS NULL OR u.vip_expire_at > NOW()) ");
        } else if ("normal".equals(vs)) {
            where.append(" AND (u.vip_level IS NULL OR u.vip_level = 0 OR (u.vip_expire_at IS NOT NULL AND u.vip_expire_at <= NOW())) ");
        } else if ("banned".equals(vs)) {
            where.append(" AND COALESCE(u.status, 0) = 1 ");
        }

        String ch = trim(channel).toLowerCase(Locale.ROOT);
        if ("telegram".equals(ch)) {
            where.append(" AND (LOWER(u.phone) LIKE 'tg_%' OR LOWER(u.phone) LIKE '%telegram%') ");
        } else if ("google".equals(ch)) {
            where.append(" AND u.phone LIKE '%@%' AND LOWER(u.phone) NOT LIKE 'tg_%' AND LOWER(u.phone) NOT LIKE '%telegram%' ");
        } else if ("phone".equals(ch)) {
            where.append(" AND u.phone NOT LIKE '%@%' ");
        }

        String countSql = "SELECT COUNT(1) FROM tw_h5_user u" + where;
        String sql = "SELECT u.id, u.phone, u.nickname, u.avatar, u.balance, u.free_views_remaining, "
                + "COALESCE(u.deduct_points, 0) AS deduct_points, u.vip_level, u.vip_start_at, u.vip_expire_at, "
                + "COALESCE(u.status, 0) AS status, u.created_at, u.updated_at "
                + "FROM tw_h5_user u" + where + " ORDER BY u.id DESC LIMIT ? OFFSET ?";
        Object[] countArgs = params.toArray();
        List<Object> listParams = new ArrayList<>(params);
        listParams.add(safeSize);
        listParams.add(offset);
        Object[] listArgs = listParams.toArray();

        CompletableFuture<Long> totalF = supplyAsync(() -> queryLong(countSql, countArgs), 0L);
        CompletableFuture<List<Map<String, Object>>> rowsF = supplyAsync(() -> queryList(sql, listArgs), List.of());
        CompletableFuture.allOf(totalF, rowsF).join();
        long total = totalF.join();
        List<Map<String, Object>> rows = rowsF.join();
        Map<Long, long[]> paidCountMap = new LinkedHashMap<>();
        Map<Long, BigDecimal> paidAmountMap = new LinkedHashMap<>();
        if (!rows.isEmpty()) {
            StringBuilder inClause = new StringBuilder();
            List<Object> idParams = new ArrayList<>(rows.size());
            for (int i = 0; i < rows.size(); i++) {
                long uid = toLong(rows.get(i).get("id"), 0L);
                if (i > 0) {
                    inClause.append(",");
                }
                inClause.append("?");
                idParams.add(uid);
            }
            String aggSql = "SELECT user_id, COUNT(1) AS paid_order_count, "
                    + "COALESCE(SUM(COALESCE(NULLIF(CAST(actual_amount AS DECIMAL(18,4)), 0), usd_amount, 0)), 0) AS total_paid_usdt "
                    + "FROM tw_h5_pay_order WHERE status = 'PAID' AND user_id IN (" + inClause + ") GROUP BY user_id";
            for (Map<String, Object> aggRow : queryList(aggSql, idParams.toArray())) {
                long uid = toLong(aggRow.get("user_id"), 0L);
                paidCountMap.put(uid, new long[] { toLong(aggRow.get("paid_order_count"), 0L) });
                paidAmountMap.put(uid, toDecimal(aggRow.get("total_paid_usdt")));
            }
        }

        List<Map<String, Object>> items = new ArrayList<>();
        LocalDateTime now = LocalDateTime.now();
        for (Map<String, Object> r : rows) {
            long uid = toLong(r.get("id"), 0L);
            String phone = str(r.get("phone"));
            String chCode = detectChannelCode(phone);
            int vipLevel = toInt(r.get("vip_level"), 0);
            LocalDateTime expireAt = toLocalDateTime(r.get("vip_expire_at"));
            boolean vipActive = vipLevel > 0 && (expireAt == null || expireAt.isAfter(now));
            long paidOrderCount = paidCountMap.containsKey(uid) ? paidCountMap.get(uid)[0] : 0L;
            BigDecimal totalPaidUsdt = paidAmountMap.getOrDefault(uid, BigDecimal.ZERO);
            boolean isPaidVip = vipActive && paidOrderCount > 0;
            boolean isTrialVip = vipActive && paidOrderCount == 0;
            boolean banned = toInt(r.get("status"), 0) == 1;

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", uid);
            item.put("phone", phone);
            item.put("nickname", str(r.get("nickname")));
            item.put("avatar", str(r.get("avatar")));
            item.put("channel", chCode);
            item.put("channelLabel", channelLabel(chCode));
            item.put("balance", formatMoney(toDecimal(r.get("balance"))));
            item.put("freeViewsRemaining", toInt(r.get("free_views_remaining"), 0));
            item.put("deductPoints", toInt(r.get("deduct_points"), 0));
            item.put("vipLevel", vipLevel);
            item.put("vipName", TianwenVipLevel.of(vipLevel).getLabel());
            item.put("vipActive", vipActive);
            item.put("isPaidVip", isPaidVip);
            item.put("isTrialVip", isTrialVip);
            item.put("vipStartAt", formatTime(r.get("vip_start_at")));
            item.put("vipExpireAt", formatTime(r.get("vip_expire_at")));
            item.put("status", banned ? 1 : 0);
            item.put("banned", banned);
            item.put("paidOrderCount", paidOrderCount);
            item.put("totalPaidUsdt", formatMoney(totalPaidUsdt));
            item.put("createdAt", formatTime(r.get("created_at")));
            item.put("updatedAt", formatTime(r.get("updated_at")));
            items.add(item);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put("items", items);
        out.put("total", total);
        out.put("page", safePage);
        out.put("pageSize", safeSize);
        return out;
    }

    /**
     * 管理员调整指定用户的 U 钱包余额、VIP 等级与有效期或封禁状态，并落库资金账变与安全审计日志。
     *
     * @param userId 目标用户 ID
     * @param body 调整请求体（balanceDelta / freeViewsDelta / vipLevel / vipDays / banned / remark）
     * @param adminActor 操作管理员邮箱
     * @param clientIp 客户端 IP
     * @return 更新后的用户快照响应
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> adjustUser(Long userId, Map<String, Object> body, String adminActor, String clientIp) {
        if (userId == null || userId <= 0) {
            throw new ServiceException("用户 ID 无效");
        }
        List<Map<String, Object>> found = queryList(
                "SELECT id, phone, nickname, balance, free_views_remaining, vip_level, vip_start_at, vip_expire_at, "
                        + "COALESCE(status, 0) AS status FROM tw_h5_user WHERE id = ? LIMIT 1",
                userId);
        if (found.isEmpty()) {
            throw new ServiceException("目标用户不存在");
        }
        Map<String, Object> user = found.get(0);
        BigDecimal curBalance = toDecimal(user.get("balance"));
        int curFreeViews = toInt(user.get("free_views_remaining"), 0);
        int curVipLevel = toInt(user.get("vip_level"), 0);
        LocalDateTime curVipStart = toLocalDateTime(user.get("vip_start_at"));
        LocalDateTime curVipExpire = toLocalDateTime(user.get("vip_expire_at"));
        int curStatus = toInt(user.get("status"), 0);

        BigDecimal balanceDelta = body != null && body.get("balanceDelta") != null && !str(body.get("balanceDelta")).isEmpty()
                ? parseDecimalStrict(body.get("balanceDelta"), "余额变动金额格式不正确")
                : BigDecimal.ZERO;
        int freeViewsDelta = body != null && body.get("freeViewsDelta") != null && !str(body.get("freeViewsDelta")).isEmpty()
                ? toInt(body.get("freeViewsDelta"), 0)
                : 0;
        Integer targetVipLevel = body != null && body.get("vipLevel") != null && !str(body.get("vipLevel")).isEmpty()
                ? Math.max(0, Math.min(3, toInt(body.get("vipLevel"), curVipLevel)))
                : null;
        int vipDays = body != null && body.get("vipDays") != null && !str(body.get("vipDays")).isEmpty()
                ? toInt(body.get("vipDays"), 0)
                : 0;
        Boolean targetBanned = body != null && body.get("banned") != null && !str(body.get("banned")).isEmpty()
                ? parseBoolean(body.get("banned"))
                : null;
        String remark = body == null ? "" : trim(str(body.get("remark")));
        if (remark.isEmpty()) {
            remark = "管理员后台调整";
        }
        if (remark.length() > 200) {
            remark = remark.substring(0, 200);
        }

        BigDecimal nextBalance = curBalance.add(balanceDelta).setScale(2, RoundingMode.HALF_UP);
        if (nextBalance.compareTo(BigDecimal.ZERO) < 0) {
            throw new ServiceException("调整后余额不能小于 0");
        }
        int nextFreeViews = Math.max(0, curFreeViews + freeViewsDelta);

        int nextVipLevel = targetVipLevel != null ? targetVipLevel : curVipLevel;
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime nextVipStart = curVipStart;
        LocalDateTime nextVipExpire = curVipExpire;

        if (targetVipLevel != null && targetVipLevel == 0 && vipDays <= 0) {
            nextVipLevel = 0;
            nextVipExpire = now.minusSeconds(1);
        } else if (vipDays != 0) {
            if (nextVipLevel <= 0) {
                nextVipLevel = 3;
            }
            if (nextVipStart == null) {
                nextVipStart = now;
            }
            LocalDateTime base = (curVipExpire != null && curVipExpire.isAfter(now)) ? curVipExpire : now;
            nextVipExpire = base.plusDays(vipDays);
        } else if (targetVipLevel != null && targetVipLevel > 0 && (nextVipExpire == null || nextVipExpire.isBefore(now))) {
            nextVipStart = nextVipStart == null ? now : nextVipStart;
            nextVipExpire = now.plusDays(30);
        }

        int nextStatus = targetBanned != null ? (targetBanned ? 1 : 0) : curStatus;

        jdbcTemplate.update(
                "UPDATE tw_h5_user SET balance = ?, free_views_remaining = ?, vip_level = ?, "
                        + "vip_start_at = ?, vip_expire_at = ?, status = ?, updated_at = NOW() WHERE id = ?",
                nextBalance,
                nextFreeViews,
                nextVipLevel,
                nextVipStart == null ? null : Timestamp.valueOf(nextVipStart),
                nextVipExpire == null ? null : Timestamp.valueOf(nextVipExpire),
                nextStatus,
                userId);

        if (balanceDelta.compareTo(BigDecimal.ZERO) != 0 || freeViewsDelta != 0) {
            jdbcTemplate.update(
                    "INSERT INTO tw_h5_account_log(user_id, balance_delta, free_views_delta, balance_after, "
                            + "free_views_after, remark, admin_username, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, NOW())",
                    userId,
                    balanceDelta.setScale(2, RoundingMode.HALF_UP),
                    freeViewsDelta,
                    nextBalance,
                    nextFreeViews,
                    remark,
                    adminActor == null || adminActor.isBlank() ? "admin" : adminActor);
        }

        if (userService != null) {
            userService.evictUserCacheById(userId);
        }
        invalidateOverviewCache();

        Map<String, Object> auditDetail = new LinkedHashMap<>();
        auditDetail.put("phone", str(user.get("phone")));
        auditDetail.put("balanceDelta", formatMoney(balanceDelta));
        auditDetail.put("balanceAfter", formatMoney(nextBalance));
        auditDetail.put("vipLevel", nextVipLevel);
        auditDetail.put("vipDays", vipDays);
        auditDetail.put("banned", nextStatus == 1);
        auditDetail.put("remark", remark);
        if (auditLogService != null) {
            auditLogService.recordEvent(
                    "admin",
                    "ADMIN_USER_ADJUST",
                    adminActor == null ? "admin" : adminActor,
                    "#" + userId,
                    clientIp,
                    auditDetail);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put("msg", "用户信息已更新");
        out.put("userId", userId);
        out.put("balance", formatMoney(nextBalance));
        out.put("vipLevel", nextVipLevel);
        out.put("vipExpireAt", nextVipExpire == null ? "—" : nextVipExpire.format(BJ_FMT));
        out.put("banned", nextStatus == 1);
        return out;
    }

    /**
     * 服务端分页查询链上充值与会员支付订单，支持状态、套餐类型、公链、币种、关键词与时间窗筛选。
     *
     * @param status 订单状态（ALL / PAID / PENDING / EXPIRED / UNDERPAID）
     * @param planType 套餐或订单类型（all / monthly / quarterly / yearly / wallet_topup / unlock）
     * @param chainKey 公链标识（可选）
     * @param coin 币种（可选，USDT / USDC）
     * @param q 关键词（订单号 / 网关单号 / 交易哈希 / 用户 ID / 账号 / 标题）
     * @param days 时间窗天数（0 表示全部）
     * @param page 页码
     * @param pageSize 每页条数
     * @return 分页订单与汇总统计
     */
    public Map<String, Object> listPayOrders(
            String status,
            String planType,
            String chainKey,
            String coin,
            String q,
            int days,
            int page,
            int pageSize) {
        int safePage = Math.max(1, page);
        int safeSize = Math.min(Math.max(1, pageSize), 100);
        int offset = (safePage - 1) * safeSize;

        StringBuilder where = new StringBuilder(" WHERE 1=1 ");
        List<Object> params = new ArrayList<>();

        String st = trim(status).toUpperCase(Locale.ROOT);
        if (!st.isEmpty() && !"ALL".equals(st)) {
            where.append(" AND UPPER(p.status) = ? ");
            params.add(st);
        }

        String pt = trim(planType).toLowerCase(Locale.ROOT);
        if (!pt.isEmpty() && !"all".equals(pt)) {
            if ("wallet_topup".equals(pt) || "topup".equals(pt)) {
                where.append(" AND (LOWER(p.order_type) = 'wallet_topup' OR LOWER(p.plan_code) LIKE 'topup%') ");
            } else if ("unlock".equals(pt)) {
                where.append(" AND (LOWER(p.order_type) = 'unlock' OR LOWER(p.plan_code) = 'unlock') ");
            } else {
                where.append(" AND LOWER(p.plan_code) = ? ");
                params.add(pt);
            }
        }

        String ch = trim(chainKey).toLowerCase(Locale.ROOT);
        if (!ch.isEmpty() && !"all".equals(ch)) {
            where.append(" AND LOWER(p.chain_key) = ? ");
            params.add(ch);
        }

        String cn = trim(coin).toUpperCase(Locale.ROOT);
        if (!cn.isEmpty() && !"ALL".equals(cn)) {
            where.append(" AND UPPER(p.coin) = ? ");
            params.add(cn);
        }

        if (days > 0) {
            int safeDays = Math.min(days, 365);
            String cutoff = LocalDate.now(SHANGHAI_ZONE).minusDays(safeDays - 1L).toString() + " 00:00:00";
            where.append(" AND p.created_at >= ? ");
            params.add(cutoff);
        }

        String kw = trim(q);
        if (!kw.isEmpty()) {
            where.append(" AND (p.mch_order_no LIKE ? OR p.gateway_order_no LIKE ? OR p.tx_hash LIKE ? "
                    + "OR p.title LIKE ? OR u.phone LIKE ? OR CAST(p.user_id AS CHAR) = ?) ");
            params.add("%" + kw + "%");
            params.add("%" + kw + "%");
            params.add("%" + kw + "%");
            params.add("%" + kw + "%");
            params.add("%" + kw + "%");
            params.add(kw);
        }

        String countSql = "SELECT COUNT(1) FROM tw_h5_pay_order p LEFT JOIN tw_h5_user u ON u.id = p.user_id" + where;
        String sql = "SELECT p.id, p.mch_order_no, p.gateway_order_no, p.user_id, u.phone AS user_phone, "
                + "u.nickname AS user_nickname, p.order_type, p.plan_code, p.title, p.vip_level, p.vip_days, "
                + "p.usd_amount, p.expected_amount, p.actual_amount, p.chain_key, p.coin, p.tx_hash, "
                + "p.status, p.fulfilled, p.paid_at, p.created_at, p.updated_at "
                + "FROM tw_h5_pay_order p LEFT JOIN tw_h5_user u ON u.id = p.user_id"
                + where + " ORDER BY p.id DESC LIMIT ? OFFSET ?";
        String sumSql = "SELECT "
                + "SUM(CASE WHEN UPPER(p.status) = 'PAID' THEN 1 ELSE 0 END) AS paid_cnt, "
                + "SUM(CASE WHEN UPPER(p.status) IN ('PENDING', 'UNDERPAID') THEN 1 ELSE 0 END) AS pending_cnt, "
                + "SUM(CASE WHEN UPPER(p.status) = 'EXPIRED' THEN 1 ELSE 0 END) AS expired_cnt, "
                + "COALESCE(SUM(CASE WHEN UPPER(p.status) = 'PAID' "
                + " THEN COALESCE(NULLIF(CAST(p.actual_amount AS DECIMAL(18,4)), 0), p.usd_amount, 0) ELSE 0 END), 0) AS paid_usdt "
                + "FROM tw_h5_pay_order p LEFT JOIN tw_h5_user u ON u.id = p.user_id" + where;
        Object[] filterArgs = params.toArray();
        List<Object> listParams = new ArrayList<>(params);
        listParams.add(safeSize);
        listParams.add(offset);
        Object[] listArgs = listParams.toArray();

        CompletableFuture<Long> totalF = supplyAsync(() -> queryLong(countSql, filterArgs), 0L);
        CompletableFuture<List<Map<String, Object>>> rowsF = supplyAsync(() -> queryList(sql, listArgs), List.of());
        CompletableFuture<List<Map<String, Object>>> sumF = supplyAsync(() -> queryList(sumSql, filterArgs), List.of());
        CompletableFuture.allOf(totalF, rowsF, sumF).join();

        long total = totalF.join();
        List<Map<String, Object>> rows = rowsF.join();
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", toLong(r.get("id"), 0L));
            item.put("mchOrderNo", str(r.get("mch_order_no")));
            item.put("gatewayOrderNo", str(r.get("gateway_order_no")));
            item.put("userId", toLong(r.get("user_id"), 0L));
            item.put("userPhone", str(r.get("user_phone")));
            item.put("userNickname", str(r.get("user_nickname")));
            item.put("orderType", str(r.get("order_type")));
            item.put("planCode", str(r.get("plan_code")));
            item.put("planLabel", planLabel(str(r.get("order_type")), str(r.get("plan_code")), str(r.get("title"))));
            item.put("title", str(r.get("title")));
            item.put("usdAmount", formatMoney(toDecimal(r.get("usd_amount"))));
            item.put("expectedAmount", str(r.get("expected_amount")));
            item.put("actualAmount", str(r.get("actual_amount")));
            item.put("chainKey", str(r.get("chain_key")));
            item.put("coin", str(r.get("coin")));
            item.put("txHash", str(r.get("tx_hash")));
            item.put("status", str(r.get("status")).toUpperCase(Locale.ROOT));
            item.put("fulfilled", toInt(r.get("fulfilled"), 0) == 1);
            item.put("createdAt", formatTime(r.get("created_at")));
            item.put("paidAt", formatTime(r.get("paid_at")));
            item.put("updatedAt", formatTime(r.get("updated_at")));
            items.add(item);
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        List<Map<String, Object>> sumRows = sumF.join();
        if (!sumRows.isEmpty()) {
            Map<String, Object> sr = sumRows.get(0);
            summary.put("paidCount", toLong(sr.get("paid_cnt"), 0L));
            summary.put("pendingCount", toLong(sr.get("pending_cnt"), 0L));
            summary.put("expiredCount", toLong(sr.get("expired_cnt"), 0L));
            summary.put("paidUsdt", formatMoney(toDecimal(sr.get("paid_usdt"))));
        } else {
            summary.put("paidCount", 0L);
            summary.put("pendingCount", 0L);
            summary.put("expiredCount", 0L);
            summary.put("paidUsdt", "0.00");
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put("items", items);
        out.put("total", total);
        out.put("page", safePage);
        out.put("pageSize", safeSize);
        out.put("summary", summary);
        return out;
    }

    /**
     * 服务端分页查询链上提现申请单，支持状态筛选与关键词搜索。
     *
     * @param status 提现状态（ALL / PENDING_AUDIT / APPROVED / PAID / REJECTED）
     * @param q 搜索关键词（提现单号 / 收款地址 / 交易哈希 / 用户 ID / 账号）
     * @param page 页码
     * @param pageSize 每页条数
     * @return 分页提现列表与待审统计
     */
    public Map<String, Object> listWithdraws(String status, String q, int page, int pageSize) {
        int safePage = Math.max(1, page);
        int safeSize = Math.min(Math.max(1, pageSize), 100);
        int offset = (safePage - 1) * safeSize;

        StringBuilder where = new StringBuilder(" WHERE 1=1 ");
        List<Object> params = new ArrayList<>();

        String st = trim(status).toUpperCase(Locale.ROOT);
        if (!st.isEmpty() && !"ALL".equals(st)) {
            where.append(" AND UPPER(w.status) = ? ");
            params.add(st);
        }

        String kw = trim(q);
        if (!kw.isEmpty()) {
            where.append(" AND (w.withdraw_no LIKE ? OR w.to_address LIKE ? OR w.tx_hash LIKE ? "
                    + "OR u.phone LIKE ? OR CAST(w.user_id AS CHAR) = ?) ");
            params.add("%" + kw + "%");
            params.add("%" + kw + "%");
            params.add("%" + kw + "%");
            params.add("%" + kw + "%");
            params.add(kw);
        }

        String countSql = "SELECT COUNT(1) FROM tw_h5_withdraw_order w LEFT JOIN tw_h5_user u ON u.id = w.user_id" + where;
        String sql = "SELECT w.id, w.withdraw_no, w.user_id, u.phone AS user_phone, u.nickname AS user_nickname, "
                + "w.chain_key, w.coin, w.to_address, w.amount, w.fee, w.net_amount, w.status, w.tx_hash, "
                + "w.remark, w.created_at, w.updated_at "
                + "FROM tw_h5_withdraw_order w LEFT JOIN tw_h5_user u ON u.id = w.user_id"
                + where + " ORDER BY CASE WHEN w.status = 'PENDING_AUDIT' THEN 0 ELSE 1 END ASC, w.id DESC "
                + "LIMIT ? OFFSET ?";
        String sumSql = "SELECT "
                + "SUM(CASE WHEN status = 'PENDING_AUDIT' THEN 1 ELSE 0 END) AS pending_cnt, "
                + "COALESCE(SUM(CASE WHEN status = 'PENDING_AUDIT' THEN amount ELSE 0 END), 0) AS pending_amt, "
                + "SUM(CASE WHEN status IN ('PAID', 'APPROVED') THEN 1 ELSE 0 END) AS paid_cnt, "
                + "COALESCE(SUM(CASE WHEN status IN ('PAID', 'APPROVED') THEN net_amount ELSE 0 END), 0) AS paid_amt "
                + "FROM tw_h5_withdraw_order";
        Object[] countArgs = params.toArray();
        List<Object> listParams = new ArrayList<>(params);
        listParams.add(safeSize);
        listParams.add(offset);
        Object[] listArgs = listParams.toArray();

        CompletableFuture<Long> totalF = supplyAsync(() -> queryLong(countSql, countArgs), 0L);
        CompletableFuture<List<Map<String, Object>>> rowsF = supplyAsync(() -> queryList(sql, listArgs), List.of());
        CompletableFuture<List<Map<String, Object>>> sumF = supplyAsync(() -> queryList(sumSql), List.of());
        CompletableFuture.allOf(totalF, rowsF, sumF).join();

        long total = totalF.join();
        List<Map<String, Object>> rows = rowsF.join();
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", toLong(r.get("id"), 0L));
            item.put("withdrawNo", str(r.get("withdraw_no")));
            item.put("userId", toLong(r.get("user_id"), 0L));
            item.put("userPhone", str(r.get("user_phone")));
            item.put("userNickname", str(r.get("user_nickname")));
            item.put("chainKey", str(r.get("chain_key")));
            item.put("coin", str(r.get("coin")));
            item.put("toAddress", str(r.get("to_address")));
            item.put("amount", formatMoney(toDecimal(r.get("amount"))));
            item.put("fee", formatMoney(toDecimal(r.get("fee"))));
            item.put("netAmount", formatMoney(toDecimal(r.get("net_amount"))));
            item.put("status", str(r.get("status")).toUpperCase(Locale.ROOT));
            item.put("txHash", str(r.get("tx_hash")));
            item.put("remark", str(r.get("remark")));
            item.put("createdAt", formatTime(r.get("created_at")));
            item.put("updatedAt", formatTime(r.get("updated_at")));
            items.add(item);
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        List<Map<String, Object>> sumRows = sumF.join();
        if (!sumRows.isEmpty()) {
            Map<String, Object> sr = sumRows.get(0);
            summary.put("pendingCount", toLong(sr.get("pending_cnt"), 0L));
            summary.put("pendingAmount", formatMoney(toDecimal(sr.get("pending_amt"))));
            summary.put("paidCount", toLong(sr.get("paid_cnt"), 0L));
            summary.put("paidAmount", formatMoney(toDecimal(sr.get("paid_amt"))));
        } else {
            summary.put("pendingCount", 0L);
            summary.put("pendingAmount", "0.00");
            summary.put("paidCount", 0L);
            summary.put("paidAmount", "0.00");
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put("items", items);
        out.put("total", total);
        out.put("page", safePage);
        out.put("pageSize", safeSize);
        out.put("summary", summary);
        return out;
    }

    /**
     * 管理员审核指定提现单（通过/确认放款/驳回并原子退回用户 U 钱包余额），记录审计并异步推送 TG。
     *
     * @param withdrawId 提现单主键 ID
     * @param body 请求体（action: APPROVE / PAID / REJECT，可选 txHash、remark）
     * @param adminActor 审核管理员邮箱
     * @param clientIp 客户端 IP
     * @return 审核结果响应
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> reviewWithdraw(Long withdrawId, Map<String, Object> body, String adminActor, String clientIp) {
        if (withdrawId == null || withdrawId <= 0) {
            throw new ServiceException("提现单 ID 无效");
        }
        String action = body == null ? "" : trim(str(body.get("action"))).toUpperCase(Locale.ROOT);
        if (!"APPROVE".equals(action) && !"PAID".equals(action) && !"REJECT".equals(action)) {
            throw new ServiceException("审核动作仅支持 APPROVE、PAID 或 REJECT");
        }
        String txHash = body == null ? "" : trim(str(body.get("txHash")));
        String remark = body == null ? "" : trim(str(body.get("remark")));
        if (remark.length() > 220) {
            remark = remark.substring(0, 220);
        }

        List<Map<String, Object>> rows = queryList(
                "SELECT w.id, w.withdraw_no, w.user_id, w.chain_key, w.coin, w.amount, w.net_amount, w.status, u.phone AS user_phone "
                        + "FROM tw_h5_withdraw_order w LEFT JOIN tw_h5_user u ON u.id = w.user_id WHERE w.id = ? LIMIT 1",
                withdrawId);
        if (rows.isEmpty()) {
            throw new ServiceException("提现申请单不存在");
        }
        Map<String, Object> order = rows.get(0);
        String curStatus = str(order.get("status")).toUpperCase(Locale.ROOT);
        String withdrawNo = str(order.get("withdraw_no"));
        Long userId = toLong(order.get("user_id"), 0L);
        String userPhone = str(order.get("user_phone"));
        BigDecimal amount = toDecimal(order.get("amount"));
        String coin = str(order.get("coin")).isEmpty() ? "USDT" : str(order.get("coin"));
        String chainKey = str(order.get("chain_key"));

        String nextStatus;
        if ("REJECT".equals(action)) {
            if (!"PENDING_AUDIT".equals(curStatus)) {
                throw new ServiceException("仅待审核状态的提现单可执行驳回操作");
            }
            nextStatus = "REJECTED";
            String finalRemark = remark.isEmpty() ? "管理员审核驳回并退回余额" : remark;
            int updated = jdbcTemplate.update(
                    "UPDATE tw_h5_withdraw_order SET status = 'REJECTED', remark = ?, updated_at = NOW() "
                            + "WHERE id = ? AND status = 'PENDING_AUDIT'",
                    finalRemark, withdrawId);
            if (updated <= 0) {
                throw new ServiceException("该提现单已被其他管理员处理，请刷新重试");
            }
            jdbcTemplate.update(
                    "UPDATE tw_h5_user SET balance = COALESCE(balance, 0) + ?, updated_at = NOW() WHERE id = ?",
                    amount, userId);
            List<Map<String, Object>> afterRows = queryList(
                    "SELECT balance, free_views_remaining FROM tw_h5_user WHERE id = ? LIMIT 1", userId);
            BigDecimal balanceAfter = afterRows.isEmpty() ? amount : toDecimal(afterRows.get(0).get("balance"));
            int freeViewsAfter = afterRows.isEmpty() ? 0 : toInt(afterRows.get(0).get("free_views_remaining"), 0);
            jdbcTemplate.update(
                    "INSERT INTO tw_h5_account_log(user_id, balance_delta, free_views_delta, balance_after, "
                            + "free_views_after, remark, admin_username, created_at) VALUES (?, ?, 0, ?, ?, ?, ?, NOW())",
                    userId,
                    amount.setScale(2, RoundingMode.HALF_UP),
                    balanceAfter.setScale(2, RoundingMode.HALF_UP),
                    freeViewsAfter,
                    "提现驳回退回余额：" + withdrawNo + (remark.isEmpty() ? "" : "（" + remark + "）"),
                    adminActor == null || adminActor.isBlank() ? "admin" : adminActor);
            if (userService != null) {
                userService.evictUserCacheById(userId);
            }
        } else {
            if (!"PENDING_AUDIT".equals(curStatus) && !"APPROVED".equals(curStatus)) {
                throw new ServiceException("当前状态不可执行通过或放款操作");
            }
            nextStatus = ("PAID".equals(action) || !txHash.isEmpty()) ? "PAID" : "APPROVED";
            String finalRemark = remark.isEmpty()
                    ? ("PAID".equals(nextStatus) ? "管理员已确认放款" : "管理员审核通过")
                    : remark;
            int updated = jdbcTemplate.update(
                    "UPDATE tw_h5_withdraw_order SET status = ?, tx_hash = COALESCE(NULLIF(?, ''), tx_hash), "
                            + "remark = ?, updated_at = NOW() WHERE id = ? AND status IN ('PENDING_AUDIT', 'APPROVED')",
                    nextStatus, txHash, finalRemark, withdrawId);
            if (updated <= 0) {
                throw new ServiceException("该提现单已被其他管理员处理，请刷新重试");
            }
        }

        Map<String, Object> auditDetail = new LinkedHashMap<>();
        auditDetail.put("withdrawNo", withdrawNo);
        auditDetail.put("userId", userId);
        auditDetail.put("amount", formatMoney(amount));
        auditDetail.put("nextStatus", nextStatus);
        auditDetail.put("txHash", txHash);
        auditDetail.put("remark", remark);
        if (auditLogService != null) {
            auditLogService.recordEvent(
                    "admin",
                    "ADMIN_WITHDRAW_REVIEW",
                    adminActor == null ? "admin" : adminActor,
                    withdrawNo,
                    clientIp,
                    auditDetail);
        }
        if (opsAlertService != null) {
            opsAlertService.notifyWithdrawReviewed(
                    withdrawNo, userId, userPhone, amount, coin, chainKey, nextStatus, adminActor, txHash, remark);
        }
        invalidateOverviewCache();

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put("msg", "REJECTED".equals(nextStatus) ? "已驳回提现并退回 U 钱包余额" : "提现审核状态已更新");
        out.put("withdrawNo", withdrawNo);
        out.put("status", nextStatus);
        return out;
    }

    /**
     * 服务端分页查询资金与权益账变流水。
     *
     * @param userId 可选用户 ID 筛选
     * @param q 搜索关键词（用户账号 / 操作人 / 备注）
     * @param days 时间窗天数（0 表示全部）
     * @param page 页码
     * @param pageSize 每页条数
     * @return 分页账变流水
     */
    public Map<String, Object> listAccountLogs(Long userId, String q, int days, int page, int pageSize) {
        int safePage = Math.max(1, page);
        int safeSize = Math.min(Math.max(1, pageSize), 100);
        int offset = (safePage - 1) * safeSize;

        StringBuilder where = new StringBuilder(" WHERE 1=1 ");
        List<Object> params = new ArrayList<>();

        if (userId != null && userId > 0) {
            where.append(" AND a.user_id = ? ");
            params.add(userId);
        }
        if (days > 0) {
            int safeDays = Math.min(days, 365);
            String cutoff = LocalDate.now(SHANGHAI_ZONE).minusDays(safeDays - 1L).toString() + " 00:00:00";
            where.append(" AND a.created_at >= ? ");
            params.add(cutoff);
        }
        String kw = trim(q);
        if (!kw.isEmpty()) {
            where.append(" AND (a.remark LIKE ? OR a.admin_username LIKE ? OR u.phone LIKE ? OR CAST(a.user_id AS CHAR) = ?) ");
            params.add("%" + kw + "%");
            params.add("%" + kw + "%");
            params.add("%" + kw + "%");
            params.add(kw);
        }

        String countSql = "SELECT COUNT(1) FROM tw_h5_account_log a LEFT JOIN tw_h5_user u ON u.id = a.user_id" + where;
        String sql = "SELECT a.id, a.user_id, u.phone AS user_phone, u.nickname AS user_nickname, "
                + "a.balance_delta, a.free_views_delta, a.balance_after, a.free_views_after, "
                + "a.remark, a.admin_username, a.created_at "
                + "FROM tw_h5_account_log a LEFT JOIN tw_h5_user u ON u.id = a.user_id"
                + where + " ORDER BY a.id DESC LIMIT ? OFFSET ?";
        Object[] countArgs = params.toArray();
        List<Object> listParams = new ArrayList<>(params);
        listParams.add(safeSize);
        listParams.add(offset);
        Object[] listArgs = listParams.toArray();

        CompletableFuture<Long> totalF = supplyAsync(() -> queryLong(countSql, countArgs), 0L);
        CompletableFuture<List<Map<String, Object>>> rowsF = supplyAsync(() -> queryList(sql, listArgs), List.of());
        CompletableFuture.allOf(totalF, rowsF).join();
        long total = totalF.join();
        List<Map<String, Object>> rows = rowsF.join();
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", toLong(r.get("id"), 0L));
            item.put("userId", toLong(r.get("user_id"), 0L));
            item.put("userPhone", str(r.get("user_phone")));
            item.put("userNickname", str(r.get("user_nickname")));
            item.put("balanceDelta", formatMoney(toDecimal(r.get("balance_delta"))));
            item.put("freeViewsDelta", toInt(r.get("free_views_delta"), 0));
            item.put("balanceAfter", formatMoney(toDecimal(r.get("balance_after"))));
            item.put("freeViewsAfter", toInt(r.get("free_views_after"), 0));
            item.put("remark", str(r.get("remark")));
            item.put("adminUsername", str(r.get("admin_username")));
            item.put("createdAt", formatTime(r.get("created_at")));
            items.add(item);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put("items", items);
        out.put("total", total);
        out.put("page", safePage);
        out.put("pageSize", safeSize);
        return out;
    }

    private List<Map<String, Object>> buildDailyTrend(LocalDate today, int days) {
        String startStr = today.minusDays(days - 1L).toString() + " 00:00:00";
        CompletableFuture<List<Map<String, Object>>> regF = supplyAsync(() -> queryList(
                "SELECT DATE_FORMAT(created_at, '%Y-%m-%d') AS d, COUNT(1) AS cnt "
                        + "FROM tw_h5_user WHERE created_at >= ? GROUP BY d",
                startStr), List.of());
        CompletableFuture<List<Map<String, Object>>> payF = supplyAsync(() -> queryList(
                "SELECT DATE_FORMAT(COALESCE(paid_at, updated_at, created_at), '%Y-%m-%d') AS d, "
                        + "COUNT(1) AS cnt, "
                        + "COALESCE(SUM(COALESCE(NULLIF(CAST(actual_amount AS DECIMAL(18,4)), 0), usd_amount, 0)), 0) AS amt "
                        + "FROM tw_h5_pay_order WHERE status = 'PAID' "
                        + "AND COALESCE(paid_at, updated_at, created_at) >= ? GROUP BY d",
                startStr), List.of());
        CompletableFuture.allOf(regF, payF).join();

        Map<String, Long> regByDay = new LinkedHashMap<>();
        for (Map<String, Object> r : regF.join()) {
            regByDay.put(str(r.get("d")), toLong(r.get("cnt"), 0L));
        }

        Map<String, BigDecimal> revByDay = new LinkedHashMap<>();
        Map<String, Long> ordByDay = new LinkedHashMap<>();
        for (Map<String, Object> r : payF.join()) {
            String d = str(r.get("d"));
            ordByDay.put(d, toLong(r.get("cnt"), 0L));
            revByDay.put(d, toDecimal(r.get("amt")));
        }

        List<Map<String, Object>> series = new ArrayList<>();
        for (int i = days - 1; i >= 0; i--) {
            String d = today.minusDays(i).toString();
            Map<String, Object> pt = new LinkedHashMap<>();
            pt.put("day", d);
            pt.put("label", d.substring(5));
            pt.put("newUsers", regByDay.getOrDefault(d, 0L));
            pt.put("paidOrders", ordByDay.getOrDefault(d, 0L));
            pt.put("paidUsdt", formatMoney(revByDay.getOrDefault(d, BigDecimal.ZERO)));
            pt.put("paidUsdtNum", revByDay.getOrDefault(d, BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP).doubleValue());
            series.add(pt);
        }
        return series;
    }

    private List<Map<String, Object>> buildChannelDistribution(long totalUsers) {
        long tgCnt = queryLong(
                "SELECT COUNT(1) FROM tw_h5_user WHERE LOWER(phone) LIKE 'tg_%' OR LOWER(phone) LIKE '%telegram%'");
        long googleCnt = queryLong(
                "SELECT COUNT(1) FROM tw_h5_user WHERE phone LIKE '%@%' AND LOWER(phone) NOT LIKE 'tg_%' AND LOWER(phone) NOT LIKE '%telegram%'");
        long phoneCnt = Math.max(0L, totalUsers - tgCnt - googleCnt);

        List<Map<String, Object>> list = new ArrayList<>();
        list.add(channelRow("google", "Google 登录", googleCnt, totalUsers));
        list.add(channelRow("telegram", "Telegram 登录", tgCnt, totalUsers));
        list.add(channelRow("phone", "手机号注册", phoneCnt, totalUsers));
        return list;
    }

    private Map<String, Object> channelRow(String code, String label, long count, long total) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("channel", code);
        m.put("label", label);
        m.put("count", count);
        m.put("ratio", pct(count, total));
        return m;
    }

    private List<Map<String, Object>> buildPlanDistribution() {
        List<Map<String, Object>> rows = queryList(
                "SELECT CASE "
                        + "WHEN LOWER(order_type) = 'wallet_topup' OR LOWER(plan_code) LIKE 'topup%' THEN 'wallet_topup' "
                        + "WHEN LOWER(plan_code) = 'monthly' THEN 'monthly' "
                        + "WHEN LOWER(plan_code) = 'quarterly' THEN 'quarterly' "
                        + "WHEN LOWER(plan_code) = 'yearly' THEN 'yearly' "
                        + "ELSE 'other' END AS bucket, "
                        + "COUNT(1) AS cnt, "
                        + "COALESCE(SUM(COALESCE(NULLIF(CAST(actual_amount AS DECIMAL(18,4)), 0), usd_amount, 0)), 0) AS amt "
                        + "FROM tw_h5_pay_order WHERE status = 'PAID' GROUP BY bucket");

        Map<String, Long> cntMap = new LinkedHashMap<>();
        Map<String, BigDecimal> amtMap = new LinkedHashMap<>();
        long totalOrders = 0L;
        for (Map<String, Object> r : rows) {
            String bucket = str(r.get("bucket"));
            long cnt = toLong(r.get("cnt"), 0L);
            cntMap.put(bucket, cnt);
            amtMap.put(bucket, toDecimal(r.get("amt")));
            totalOrders += cnt;
        }

        String[][] specs = {
                {"monthly", "月卡 · 9.9U"},
                {"quarterly", "季卡 · 19.9U"},
                {"yearly", "年卡 · 39.9U"},
                {"wallet_topup", "U 钱包储值"},
                {"other", "其他 / 单场解锁"}
        };
        List<Map<String, Object>> out = new ArrayList<>();
        for (String[] sp : specs) {
            long cnt = cntMap.getOrDefault(sp[0], 0L);
            BigDecimal amt = amtMap.getOrDefault(sp[0], BigDecimal.ZERO);
            if ("other".equals(sp[0]) && cnt == 0L) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("planCode", sp[0]);
            item.put("label", sp[1]);
            item.put("count", cnt);
            item.put("amountUsdt", formatMoney(amt));
            item.put("ratio", pct(cnt, totalOrders));
            out.add(item);
        }
        return out;
    }

    /**
     * 汇总赛事按联赛胜率排行、高置信度分档命中率与按日命中率趋势。
     *
     * @param days 统计天数窗
     * @return 包含 leagueRanking、confidenceTiers 与 dailyHitTrend 的映射
     */
    public Map<String, Object> buildMatchAnalytics(int days) {
        int safeDays = Math.max(7, Math.min(days, 90));
        String startStr = LocalDate.now(SHANGHAI_ZONE).minusDays(safeDays - 1L).toString() + " 00:00:00";

        CompletableFuture<List<Map<String, Object>>> leagueF = supplyAsync(() -> queryList(
                "SELECT league_name, "
                        + "SUM(CASE WHEN result_status IN (1,2,3,4,5) THEN 1 ELSE 0 END) AS settled, "
                        + "SUM(CASE WHEN result_status IN (1,3,4) THEN 1 ELSE 0 END) AS hit, "
                        + "SUM(CASE WHEN result_status IN (2,5) THEN 1 ELSE 0 END) AS miss, "
                        + "SUM(CASE WHEN result_status = 3 THEN 1 ELSE 0 END) AS push_cnt "
                        + "FROM football_ai_recommend_record "
                        + "WHERE is_latest = 1 AND result_status != 9 "
                        + "AND (recommend_role = 'primary' OR recommend_role IS NULL) "
                        + "AND match_time >= ? AND league_name IS NOT NULL AND league_name != '' "
                        + "GROUP BY league_name HAVING settled >= 2 "
                        + "ORDER BY (hit / NULLIF(settled, 0)) DESC, settled DESC LIMIT 12",
                startStr), List.of());

        CompletableFuture<List<Map<String, Object>>> tierF = supplyAsync(() -> queryList(
                "SELECT CASE "
                        + "WHEN rate >= 95 THEN '95+' "
                        + "WHEN rate >= 90 THEN '90-94' "
                        + "WHEN rate >= 85 THEN '85-89' "
                        + "WHEN rate >= 80 THEN '80-84' "
                        + "ELSE '<80' END AS tier, "
                        + "SUM(CASE WHEN result_status IN (1,2,3,4,5) THEN 1 ELSE 0 END) AS settled, "
                        + "SUM(CASE WHEN result_status IN (1,3,4) THEN 1 ELSE 0 END) AS hit, "
                        + "SUM(CASE WHEN result_status IN (2,5) THEN 1 ELSE 0 END) AS miss, "
                        + "SUM(CASE WHEN result_status = 3 THEN 1 ELSE 0 END) AS push_cnt "
                        + "FROM football_ai_recommend_record "
                        + "WHERE is_latest = 1 AND result_status != 9 "
                        + "AND (recommend_role = 'primary' OR recommend_role IS NULL) "
                        + "AND match_time >= ? GROUP BY tier",
                startStr), List.of());

        CompletableFuture<List<Map<String, Object>>> dayF = supplyAsync(() -> queryList(
                "SELECT DATE_FORMAT(match_time, '%Y-%m-%d') AS d, "
                        + "SUM(CASE WHEN result_status IN (1,2,3,4,5) THEN 1 ELSE 0 END) AS settled, "
                        + "SUM(CASE WHEN result_status IN (1,3,4) THEN 1 ELSE 0 END) AS hit, "
                        + "SUM(CASE WHEN rate >= 90 AND result_status IN (1,2,3,4,5) THEN 1 ELSE 0 END) AS h90_settled, "
                        + "SUM(CASE WHEN rate >= 90 AND result_status IN (1,3,4) THEN 1 ELSE 0 END) AS h90_hit "
                        + "FROM football_ai_recommend_record "
                        + "WHERE is_latest = 1 AND result_status != 9 "
                        + "AND (recommend_role = 'primary' OR recommend_role IS NULL) "
                        + "AND match_time >= ? GROUP BY d ORDER BY d ASC",
                startStr), List.of());

        CompletableFuture.allOf(leagueF, tierF, dayF).join();

        List<Map<String, Object>> leagueRows = leagueF.join();
        List<Map<String, Object>> leagueRanking = new ArrayList<>();
        for (Map<String, Object> r : leagueRows) {
            long settled = toLong(r.get("settled"), 0L);
            long hit = toLong(r.get("hit"), 0L);
            long miss = toLong(r.get("miss"), 0L);
            long push = toLong(r.get("push_cnt"), 0L);
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("leagueName", str(r.get("league_name")));
            item.put("settled", settled);
            item.put("hit", hit);
            item.put("miss", miss);
            item.put("push", push);
            item.put("hitRate", pct(hit, settled));
            leagueRanking.add(item);
        }

        List<Map<String, Object>> tierRows = tierF.join();
        Map<String, Map<String, Object>> tierIndex = new LinkedHashMap<>();
        for (Map<String, Object> r : tierRows) {
            tierIndex.put(str(r.get("tier")), r);
        }
        String[][] tierOrder = {
                {"95+", "95+ 极高置信度"},
                {"90-94", "90–94 高置信度"},
                {"85-89", "85–89 精选档"},
                {"80-84", "80–84 常规档"},
                {"<80", "80 以下参考"}
        };
        List<Map<String, Object>> confidenceTiers = new ArrayList<>();
        for (String[] t : tierOrder) {
            Map<String, Object> raw = tierIndex.get(t[0]);
            long settled = raw == null ? 0L : toLong(raw.get("settled"), 0L);
            long hit = raw == null ? 0L : toLong(raw.get("hit"), 0L);
            long miss = raw == null ? 0L : toLong(raw.get("miss"), 0L);
            long push = raw == null ? 0L : toLong(raw.get("push_cnt"), 0L);
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("tier", t[0]);
            item.put("label", t[1]);
            item.put("settled", settled);
            item.put("hit", hit);
            item.put("miss", miss);
            item.put("push", push);
            item.put("hitRate", pct(hit, settled));
            confidenceTiers.add(item);
        }

        List<Map<String, Object>> dayRows = dayF.join();
        List<Map<String, Object>> dailyHitTrend = new ArrayList<>();
        for (Map<String, Object> r : dayRows) {
            long settled = toLong(r.get("settled"), 0L);
            long hit = toLong(r.get("hit"), 0L);
            long h90s = toLong(r.get("h90_settled"), 0L);
            long h90h = toLong(r.get("h90_hit"), 0L);
            Map<String, Object> pt = new LinkedHashMap<>();
            pt.put("day", str(r.get("d")));
            pt.put("settled", settled);
            pt.put("hit", hit);
            pt.put("hitRate", pct(hit, settled));
            pt.put("high90Settled", h90s);
            pt.put("high90Hit", h90h);
            pt.put("high90HitRate", pct(h90h, h90s));
            dailyHitTrend.add(pt);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("days", safeDays);
        out.put("leagueRanking", leagueRanking);
        out.put("confidenceTiers", confidenceTiers);
        out.put("dailyHitTrend", dailyHitTrend);
        return out;
    }

    private long queryLong(String sql, Object... args) {
        if (jdbcTemplate == null) {
            return 0L;
        }
        try {
            Long v = (args == null || args.length == 0)
                    ? jdbcTemplate.queryForObject(sql, Long.class)
                    : jdbcTemplate.queryForObject(sql, Long.class, args);
            return v == null ? 0L : v;
        } catch (Exception e) {
            log.debug("商用后台统计查询忽略异常: {}", e.getMessage());
            return 0L;
        }
    }

    private BigDecimal queryDecimal(String sql, Object... args) {
        if (jdbcTemplate == null) {
            return BigDecimal.ZERO;
        }
        try {
            BigDecimal v = (args == null || args.length == 0)
                    ? jdbcTemplate.queryForObject(sql, BigDecimal.class)
                    : jdbcTemplate.queryForObject(sql, BigDecimal.class, args);
            return v == null ? BigDecimal.ZERO : v;
        } catch (Exception e) {
            log.debug("商用后台金额查询忽略异常: {}", e.getMessage());
            return BigDecimal.ZERO;
        }
    }

    private List<Map<String, Object>> queryList(String sql, Object... args) {
        if (jdbcTemplate == null) {
            return List.of();
        }
        try {
            return (args == null || args.length == 0)
                    ? jdbcTemplate.queryForList(sql)
                    : jdbcTemplate.queryForList(sql, args);
        } catch (Exception e) {
            log.debug("商用后台列表查询忽略异常: {}", e.getMessage());
            return List.of();
        }
    }

    private static String detectChannelCode(String phone) {
        String lower = trim(phone).toLowerCase(Locale.ROOT);
        if (lower.startsWith("tg_") || lower.contains("telegram")) {
            return "telegram";
        }
        if (lower.contains("@")) {
            return "google";
        }
        return "phone";
    }

    private static String channelLabel(String code) {
        return switch (code) {
            case "google" -> "Google";
            case "telegram" -> "Telegram";
            default -> "手机号";
        };
    }

    private static String planLabel(String orderType, String planCode, String title) {
        String ot = trim(orderType).toLowerCase(Locale.ROOT);
        String pc = trim(planCode).toLowerCase(Locale.ROOT);
        if ("wallet_topup".equals(ot) || pc.startsWith("topup")) {
            return "U 钱包储值";
        }
        if ("monthly".equals(pc)) {
            return "月卡 · 9.9U";
        }
        if ("quarterly".equals(pc)) {
            return "季卡 · 19.9U";
        }
        if ("yearly".equals(pc)) {
            return "年卡 · 39.9U";
        }
        if ("unlock".equals(ot) || "unlock".equals(pc)) {
            return "单场解锁";
        }
        return trim(title).isEmpty() ? (pc.isEmpty() ? "会员订单" : pc) : trim(title);
    }

    private static double pct(long num, long denom) {
        if (denom <= 0) {
            return 0.0;
        }
        return Math.round((num * 1000.0) / denom) / 10.0;
    }

    private static String formatMoney(BigDecimal val) {
        if (val == null) {
            return "0.00";
        }
        return val.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static String formatTime(Object val) {
        if (val == null) {
            return "—";
        }
        if (val instanceof Timestamp ts) {
            return ts.toLocalDateTime().format(BJ_FMT);
        }
        if (val instanceof LocalDateTime ldt) {
            return ldt.format(BJ_FMT);
        }
        String s = str(val);
        return s.isEmpty() ? "—" : s;
    }

    private static LocalDateTime toLocalDateTime(Object val) {
        if (val instanceof Timestamp ts) {
            return ts.toLocalDateTime();
        }
        if (val instanceof LocalDateTime ldt) {
            return ldt;
        }
        return null;
    }

    private static BigDecimal toDecimal(Object val) {
        if (val == null) {
            return BigDecimal.ZERO;
        }
        if (val instanceof BigDecimal bd) {
            return bd;
        }
        try {
            return new BigDecimal(String.valueOf(val).trim());
        } catch (Exception e) {
            return BigDecimal.ZERO;
        }
    }

    private static BigDecimal parseDecimalStrict(Object val, String errMsg) {
        try {
            return new BigDecimal(String.valueOf(val).trim());
        } catch (Exception e) {
            throw new ServiceException(errMsg);
        }
    }

    private static long toLong(Object val, long def) {
        if (val instanceof Number n) {
            return n.longValue();
        }
        try {
            return val == null ? def : Long.parseLong(String.valueOf(val).trim());
        } catch (Exception e) {
            return def;
        }
    }

    private static int toInt(Object val, int def) {
        if (val instanceof Number n) {
            return n.intValue();
        }
        try {
            return val == null ? def : Integer.parseInt(String.valueOf(val).trim());
        } catch (Exception e) {
            return def;
        }
    }

    private static boolean parseBoolean(Object val) {
        if (val instanceof Boolean b) {
            return b;
        }
        String s = trim(str(val)).toLowerCase(Locale.ROOT);
        return "true".equals(s) || "1".equals(s) || "yes".equals(s);
    }

    private static String str(Object val) {
        return val == null ? "" : String.valueOf(val).trim();
    }

    private static String trim(String s) {
        return s == null ? "" : s.trim();
    }
}
