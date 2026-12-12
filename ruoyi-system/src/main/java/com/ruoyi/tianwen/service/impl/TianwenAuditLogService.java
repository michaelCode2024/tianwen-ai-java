package com.ruoyi.tianwen.service.impl;

import com.alibaba.fastjson2.JSON;
import jakarta.annotation.PostConstruct;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * 天问体育安全审计与运营日志分析服务，负责建表落库、异步上报 Pulse 及聚合分析查询。
 */
@Service
public class TianwenAuditLogService {

    /**
     * Pulse 安全审计上报接口地址。
     */
    private static final String PULSE_AUDIT_URL = "https://pulse.kitspry.com/api/pulse/audit";

    /**
     * 当前站点在 Pulse 监控中心的标识域名。
     */
    private static final String PULSE_SITE = "sports.kitspry.com";

    /**
     * 日志展示时间格式。
     */
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /**
     * 共享异步 HTTP 客户端。
     */
    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .build();

    private final JdbcTemplate jdbcTemplate;

    /**
     * 构造天问安全审计日志服务。
     *
     * @param jdbcTemplate JDBC 模板
     */
    public TianwenAuditLogService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * 应用启动时幂等创建 tw_security_audit_log 审计日志表。
     */
    @PostConstruct
    public void ensureTable() {
        try {
            jdbcTemplate.execute(
                    "CREATE TABLE IF NOT EXISTS tw_security_audit_log (" +
                    "id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY, " +
                    "category VARCHAR(32) NOT NULL, " +
                    "action VARCHAR(64) NOT NULL, " +
                    "actor VARCHAR(128) NOT NULL, " +
                    "target_id VARCHAR(128) DEFAULT NULL, " +
                    "client_ip VARCHAR(64) DEFAULT NULL, " +
                    "detail_json TEXT DEFAULT NULL, " +
                    "created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP, " +
                    "KEY idx_tw_audit_created (created_at), " +
                    "KEY idx_tw_audit_cat_created (category, created_at)" +
                    ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4"
            );
        } catch (Exception ignored) {
            // 建表异常不阻断容器启动
        }
    }

    /**
     * 记录一条安全审计或管理操作事件，写入 MySQL 并异步非阻塞上报至 Pulse。
     *
     * @param category 事件分类（risk_block、auth、admin、anomaly）
     * @param action   动作编码（如 H5_REGISTER_RATE_LIMITED、ADMIN_SSO_LOGIN）
     * @param actor    操作主体或账号标识
     * @param targetId 目标对象标识
     * @param clientIp 客户端真实公网 IP
     * @param detail   可选补充上下文映射
     */
    public void recordEvent(String category, String action, String actor,
                            String targetId, String clientIp, Map<String, Object> detail) {
        String safeCategory = truncate(category, 32, "admin").toLowerCase(Locale.ROOT);
        String safeAction = truncate(action, 64, "UNKNOWN").toUpperCase(Locale.ROOT);
        String safeActor = truncate(actor, 128, "system");
        String safeTarget = truncate(targetId, 128, "-");
        String safeIp = truncate(clientIp, 64, "");
        String detailJson = null;
        try {
            detailJson = detail == null || detail.isEmpty() ? null : JSON.toJSONString(detail);
            jdbcTemplate.update(
                    "INSERT INTO tw_security_audit_log (category, action, actor, target_id, client_ip, detail_json) VALUES (?, ?, ?, ?, ?, ?)",
                    safeCategory, safeAction, safeActor, safeTarget,
                    safeIp.isEmpty() ? null : safeIp, detailJson
            );
        } catch (Exception ignored) {
            // 审计落库失败不阻断主流程
        }
        reportToPulseAsync(safeCategory, safeAction, safeActor, safeTarget, safeIp, detailJson);
    }

    /**
     * 聚合指定时间窗内的安全审计日志与存量用户注册、调账、提现流水，输出分析看板数据。
     *
     * @param days     统计天数窗口（1 到 90，默认 7）
     * @param category 可选分类筛选（risk_block、auth、anomaly、admin）
     * @param q        可选关键词筛选
     * @return 包含 kpis、topSources、byCategory 与明细 items 的结果映射
     */
    public Map<String, Object> buildAnalytics(int days, String category, String q) {
        int safeDays = Math.max(1, Math.min(days, 90));
        Timestamp cutoff = Timestamp.valueOf(LocalDateTime.now().minusDays(safeDays));

        List<Map<String, Object>> allEvents = new ArrayList<>();
        Set<String> recordedRegisterPhones = new HashSet<>();

        try {
            List<Map<String, Object>> auditRows = jdbcTemplate.queryForList(
                    "SELECT id, category, action, actor, target_id, client_ip, detail_json, created_at " +
                    "FROM tw_security_audit_log WHERE created_at >= ? ORDER BY id DESC LIMIT 600",
                    cutoff
            );
            for (Map<String, Object> row : auditRows) {
                String cat = strOrDefault(row.get("category"), "admin").toLowerCase(Locale.ROOT);
                String action = strOrDefault(row.get("action"), "UNKNOWN").toUpperCase(Locale.ROOT);
                String actor = strOrDefault(row.get("actor"), "系统");
                if ("H5_REGISTER".equals(action) && !actor.isEmpty()) {
                    recordedRegisterPhones.add(actor);
                }
                boolean anomaly = isAnomalyEvent(cat, action);
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", "audit-" + str(row.get("id")));
                item.put("category", cat);
                item.put("categoryLabel", categoryLabel(cat));
                item.put("isAnomaly", anomaly);
                item.put("action", action);
                item.put("actionLabel", actionLabel(action));
                item.put("actor", actor);
                item.put("targetId", strOrDefault(row.get("target_id"), "-"));
                item.put("clientIp", strOrDefault(row.get("client_ip"), ""));
                item.put("detail", formatAuditDetail(strOrDefault(row.get("detail_json"), "")));
                item.put("createdAt", formatTime(row.get("created_at")));
                item.put("sortEpoch", toEpochMillis(row.get("created_at")));
                allEvents.add(item);
            }
        } catch (Exception ignored) {
            // 审计表尚未创建时忽略
        }

        try {
            List<Map<String, Object>> userRows = jdbcTemplate.queryForList(
                    "SELECT id, phone, nickname, vip_level, created_at FROM tw_h5_user WHERE created_at >= ? ORDER BY id DESC LIMIT 300",
                    cutoff
            );
            for (Map<String, Object> u : userRows) {
                String phone = strOrDefault(u.get("phone"), "");
                if (!phone.isEmpty() && recordedRegisterPhones.contains(phone)) {
                    continue;
                }
                String userId = str(u.get("id"));
                String nickname = strOrDefault(u.get("nickname"), "");
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", "user-" + userId);
                item.put("category", "auth");
                item.put("categoryLabel", categoryLabel("auth"));
                item.put("isAnomaly", false);
                item.put("action", "H5_REGISTER");
                item.put("actionLabel", "H5 新用户注册");
                item.put("actor", phone.isEmpty() ? ("用户#" + userId) : phone);
                item.put("targetId", userId);
                item.put("clientIp", "");
                item.put("detail", nickname.isEmpty() ? "新用户注册" : ("昵称: " + nickname));
                item.put("createdAt", formatTime(u.get("created_at")));
                item.put("sortEpoch", toEpochMillis(u.get("created_at")));
                allEvents.add(item);
            }
        } catch (Exception ignored) {
            // 用户表查询失败时忽略
        }

        try {
            List<Map<String, Object>> accountRows = jdbcTemplate.queryForList(
                    "SELECT id, user_id, balance_delta, free_views_delta, remark, admin_username, created_at " +
                    "FROM tw_h5_account_log WHERE created_at >= ? ORDER BY id DESC LIMIT 200",
                    cutoff
            );
            for (Map<String, Object> a : accountRows) {
                String adminName = strOrDefault(a.get("admin_username"), "系统");
                String detailText = String.format("余额变动 %s · 次数变动 %s · %s",
                        strOrDefault(a.get("balance_delta"), "0"),
                        strOrDefault(a.get("free_views_delta"), "0"),
                        strOrDefault(a.get("remark"), "账户调账"));
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", "acct-" + str(a.get("id")));
                item.put("category", "admin");
                item.put("categoryLabel", categoryLabel("admin"));
                item.put("isAnomaly", false);
                item.put("action", "ACCOUNT_ADJUST");
                item.put("actionLabel", "用户账户调账");
                item.put("actor", adminName);
                item.put("targetId", strOrDefault(a.get("user_id"), "-"));
                item.put("clientIp", "");
                item.put("detail", detailText);
                item.put("createdAt", formatTime(a.get("created_at")));
                item.put("sortEpoch", toEpochMillis(a.get("created_at")));
                allEvents.add(item);
            }
        } catch (Exception ignored) {
            // 调账流水表查询失败时忽略
        }

        try {
            List<Map<String, Object>> withdrawRows = jdbcTemplate.queryForList(
                    "SELECT id, withdraw_no, user_id, chain_key, coin, amount, status, created_at " +
                    "FROM tw_h5_withdraw_order WHERE created_at >= ? ORDER BY id DESC LIMIT 200",
                    cutoff
            );
            for (Map<String, Object> w : withdrawRows) {
                String status = strOrDefault(w.get("status"), "PENDING_AUDIT").toUpperCase(Locale.ROOT);
                boolean anomaly = "REJECTED".equals(status) || "FAILED".equals(status);
                String detailText = String.format("%s %s (%s) · 状态：%s",
                        strOrDefault(w.get("amount"), "0"),
                        strOrDefault(w.get("coin"), "USDT"),
                        strOrDefault(w.get("chain_key"), ""),
                        statusLabel(status));
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", "wd-" + str(w.get("id")));
                item.put("category", anomaly ? "anomaly" : "admin");
                item.put("categoryLabel", anomaly ? categoryLabel("anomaly") : "资金申请");
                item.put("isAnomaly", anomaly);
                item.put("action", "WITHDRAW_ORDER");
                item.put("actionLabel", "链上提现申请");
                item.put("actor", "用户#" + strOrDefault(w.get("user_id"), "-"));
                item.put("targetId", strOrDefault(w.get("withdraw_no"), "-"));
                item.put("clientIp", "");
                item.put("detail", detailText);
                item.put("createdAt", formatTime(w.get("created_at")));
                item.put("sortEpoch", toEpochMillis(w.get("created_at")));
                allEvents.add(item);
            }
        } catch (Exception ignored) {
            // 提现表尚未初始化时忽略
        }

        allEvents.sort((a, b) -> Long.compare(
                ((Number) b.getOrDefault("sortEpoch", 0L)).longValue(),
                ((Number) a.getOrDefault("sortEpoch", 0L)).longValue()
        ));

        long riskBlocks = 0L;
        long authEvents = 0L;
        long anomalies = 0L;
        long adminOps = 0L;

        Map<String, SourceStat> sourceMap = new LinkedHashMap<>();
        Map<String, Long> categoryCountMap = new LinkedHashMap<>();

        for (Map<String, Object> ev : allEvents) {
            String cat = str(ev.get("category"));
            boolean anomaly = Boolean.TRUE.equals(ev.get("isAnomaly"));
            if ("risk_block".equals(cat)) {
                riskBlocks++;
            } else if ("auth".equals(cat)) {
                authEvents++;
            } else if ("admin".equals(cat)) {
                adminOps++;
            }
            if (anomaly) {
                anomalies++;
            }

            categoryCountMap.merge(cat, 1L, Long::sum);

            String ip = str(ev.get("clientIp"));
            String actor = str(ev.get("actor"));
            String sourceKey = !ip.isEmpty() ? ip : actor;
            if (!sourceKey.isEmpty()) {
                SourceStat stat = sourceMap.computeIfAbsent(sourceKey, k -> new SourceStat(k, !ip.isEmpty()));
                stat.count++;
                if ("risk_block".equals(cat) || anomaly) {
                    stat.riskCount++;
                }
                if (stat.lastSeenAt.isEmpty()) {
                    stat.lastSeenAt = str(ev.get("createdAt"));
                }
            }
        }

        List<Map<String, Object>> topSources = sourceMap.values().stream()
                .sorted((a, b) -> Long.compare(b.count, a.count))
                .limit(8)
                .map(s -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("source", s.source);
                    m.put("isIp", s.isIp);
                    m.put("count", s.count);
                    m.put("riskCount", s.riskCount);
                    m.put("lastSeenAt", s.lastSeenAt);
                    return m;
                })
                .toList();

        List<Map<String, Object>> byCategory = categoryCountMap.entrySet().stream()
                .sorted((a, b) -> Long.compare(b.getValue(), a.getValue()))
                .map(e -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("category", e.getKey());
                    m.put("label", categoryLabel(e.getKey()));
                    m.put("count", e.getValue());
                    return m;
                })
                .toList();

        String normCat = category == null ? "" : category.trim().toLowerCase(Locale.ROOT);
        String normKw = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);

        List<Map<String, Object>> filteredItems = new ArrayList<>();
        for (Map<String, Object> ev : allEvents) {
            if (!normCat.isEmpty() && !"all".equals(normCat)) {
                if ("anomaly".equals(normCat)) {
                    if (!Boolean.TRUE.equals(ev.get("isAnomaly"))) {
                        continue;
                    }
                } else if (!normCat.equals(str(ev.get("category")))) {
                    continue;
                }
            }
            if (!normKw.isEmpty()) {
                String joined = (
                        str(ev.get("actor")) + " " +
                        str(ev.get("action")) + " " +
                        str(ev.get("actionLabel")) + " " +
                        str(ev.get("targetId")) + " " +
                        str(ev.get("clientIp")) + " " +
                        str(ev.get("detail"))
                ).toLowerCase(Locale.ROOT);
                if (!joined.contains(normKw)) {
                    continue;
                }
            }
            ev.remove("sortEpoch");
            filteredItems.add(ev);
            if (filteredItems.size() >= 200) {
                break;
            }
        }

        Map<String, Object> kpis = new LinkedHashMap<>();
        kpis.put("riskBlocks", riskBlocks);
        kpis.put("authEvents", authEvents);
        kpis.put("anomalies", anomalies);
        kpis.put("adminOps", adminOps);
        kpis.put("totalEvents", (long) allEvents.size());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put("days", safeDays);
        out.put("kpis", kpis);
        out.put("topSources", topSources);
        out.put("byCategory", byCategory);
        out.put("items", filteredItems);
        return out;
    }

    /**
     * 异步非阻塞向 Pulse 安全审计中心发送事件，未配置密钥时静默跳过。
     *
     * @param category   事件分类
     * @param action     动作编码
     * @param actor      操作主体
     * @param targetId   目标对象标识
     * @param clientIp   客户端真实 IP
     * @param detailJson 详情 JSON
     */
    private void reportToPulseAsync(String category, String action, String actor,
                                    String targetId, String clientIp, String detailJson) {
        String apiKey = resolvePulseApiKey();
        if (apiKey.isEmpty()) {
            return;
        }
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("site", PULSE_SITE);
            payload.put("category", category);
            payload.put("action", action);
            payload.put("actor", actor);
            payload.put("targetId", targetId);
            payload.put("clientIp", clientIp);
            payload.put("detail", detailJson);
            payload.put("occurredAt", Instant.now().toString());

            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(PULSE_AUDIT_URL))
                    .timeout(Duration.ofSeconds(4))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + apiKey)
                    .header("X-Pulse-Key", apiKey)
                    .POST(HttpRequest.BodyPublishers.ofString(JSON.toJSONString(payload)))
                    .build();

            HTTP_CLIENT.sendAsync(req, HttpResponse.BodyHandlers.discarding())
                    .exceptionally(ex -> null);
        } catch (Exception ignored) {
            // 外部上报失败不阻断主流程
        }
    }

    /**
     * 提取客户端真实公网 IP，优先读取 Cloudflare 与反向代理透传请求头。
     *
     * @param request HTTP 请求对象
     * @return 规范化后的客户端 IP 字符串
     */
    public static String resolveClientIp(HttpServletRequest request) {
        if (request == null) {
            return "";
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
        return request.getRemoteAddr() == null ? "" : request.getRemoteAddr().trim();
    }

    private static final class SourceStat {
        private final String source;
        private final boolean isIp;
        private long count;
        private long riskCount;
        private String lastSeenAt = "";

        private SourceStat(String source, boolean isIp) {
            this.source = source;
            this.isIp = isIp;
        }
    }

    /**
     * 聚合管理后台通知中心所需的多源实时事件流（支付订单、提现申请、新注册用户、观赛圈待审与安全审计日志）。
     *
     * @param limit 最大返回条数（1 到 100，默认 40）
     * @return 包含 serverTime、counts 与按时间倒序排列的 items 映射
     */
    public Map<String, Object> pollAdminNotifications(int limit) {
        int safeLimit = Math.max(1, Math.min(limit, 100));
        int fetchEach = Math.min(safeLimit, 30);
        List<Map<String, Object>> events = new ArrayList<>();

        try {
            List<Map<String, Object>> payRows = jdbcTemplate.queryForList(
                    "SELECT p.id, p.mch_order_no, p.gateway_order_no, p.user_id, p.order_type, p.plan_code, p.title, " +
                    "p.usd_amount, p.actual_amount, p.coin, p.chain_key, p.tx_hash, p.status, p.paid_at, p.created_at, " +
                    "u.phone AS user_phone " +
                    "FROM tw_h5_pay_order p LEFT JOIN tw_h5_user u ON u.id = p.user_id ORDER BY p.id DESC LIMIT ?",
                    fetchEach
            );
            for (Map<String, Object> p : payRows) {
                String status = strOrDefault(p.get("status"), "PENDING").toUpperCase(Locale.ROOT);
                boolean paid = "PAID".equals(status) || "SUCCESS".equals(status) || "COMPLETED".equals(status);
                Object ts = paid && p.get("paid_at") != null ? p.get("paid_at") : p.get("created_at");
                String orderNo = strOrDefault(p.get("mch_order_no"), "-");
                String userPhone = str(p.get("user_phone"));
                String actorLabel = userPhone.isEmpty() ? ("用户#" + strOrDefault(p.get("user_id"), "-")) : userPhone;
                Map<String, Object> ev = new LinkedHashMap<>();
                ev.put("id", "order-" + str(p.get("id")) + "-" + status);
                ev.put("category", "ORDER");
                ev.put("level", "INFO");
                ev.put("soundType", "order");
                ev.put("title", paid ? "订单支付成功" : "新增支付订单");
                ev.put("summary", String.format("%s · %s U (%s) · %s",
                        strOrDefault(p.get("title"), "会员/解锁订单"),
                        strOrDefault(p.get("usd_amount"), "0"),
                        strOrDefault(p.get("coin"), "USDT"),
                        orderNo));
                ev.put("actor", actorLabel);
                ev.put("targetId", orderNo);
                ev.put("status", status);
                ev.put("amount", strOrDefault(p.get("actual_amount"), strOrDefault(p.get("usd_amount"), "0")));
                ev.put("coin", strOrDefault(p.get("coin"), "USDT"));
                ev.put("chainKey", strOrDefault(p.get("chain_key"), "auto"));
                ev.put("detail", String.format("订单号: %s | 套餐: %s | 金额: %s %s | 公链: %s | 状态: %s | 下单时间: %s | 到账时间: %s%s",
                        orderNo,
                        strOrDefault(p.get("title"), strOrDefault(p.get("plan_code"), "-")),
                        strOrDefault(p.get("usd_amount"), "0"),
                        strOrDefault(p.get("coin"), "USDT"),
                        strOrDefault(p.get("chain_key"), "自动匹配"),
                        statusLabel(status),
                        formatTime(p.get("created_at")),
                        formatTime(p.get("paid_at")),
                        str(p.get("tx_hash")).isEmpty() ? "" : (" | 交易哈希: " + str(p.get("tx_hash")))));
                ev.put("createdAt", formatTime(ts));
                ev.put("targetView", "orders");
                ev.put("searchKey", orderNo);
                ev.put("_sortEpoch", toEpochMillis(ts));
                events.add(ev);
            }
        } catch (Exception ignored) {
            // 支付订单表未初始化时忽略
        }

        try {
            List<Map<String, Object>> wdRows = jdbcTemplate.queryForList(
                    "SELECT w.id, w.withdraw_no, w.user_id, w.chain_key, w.coin, w.to_address, w.amount, w.fee, w.net_amount, " +
                    "w.status, w.tx_hash, w.remark, w.created_at, u.phone AS user_phone " +
                    "FROM tw_h5_withdraw_order w LEFT JOIN tw_h5_user u ON u.id = w.user_id ORDER BY w.id DESC LIMIT ?",
                    fetchEach
            );
            for (Map<String, Object> w : wdRows) {
                String status = strOrDefault(w.get("status"), "PENDING_AUDIT").toUpperCase(Locale.ROOT);
                String level = "INFO";
                String soundType = "info";
                String title = "提现申请更新";
                if ("PENDING_AUDIT".equals(status)) {
                    level = "WARN";
                    soundType = "warn";
                    title = "提现待人工审核";
                } else if ("FAILED".equals(status) || "REJECTED".equals(status)) {
                    level = "ERROR";
                    soundType = "error";
                    title = "提现处理异常";
                } else if ("PAID".equals(status) || "APPROVED".equals(status)) {
                    title = "提现已放款";
                }
                String withdrawNo = strOrDefault(w.get("withdraw_no"), "-");
                String userPhone = str(w.get("user_phone"));
                String actorLabel = userPhone.isEmpty() ? ("用户#" + strOrDefault(w.get("user_id"), "-")) : userPhone;
                Map<String, Object> ev = new LinkedHashMap<>();
                ev.put("id", "withdraw-" + str(w.get("id")) + "-" + status);
                ev.put("category", "FINANCE");
                ev.put("level", level);
                ev.put("soundType", soundType);
                ev.put("title", title);
                ev.put("summary", String.format("%s %s (%s) · 单号 %s",
                        strOrDefault(w.get("amount"), "0"),
                        strOrDefault(w.get("coin"), "USDT"),
                        strOrDefault(w.get("chain_key"), "-"),
                        withdrawNo));
                ev.put("actor", actorLabel);
                ev.put("targetId", withdrawNo);
                ev.put("status", status);
                ev.put("amount", strOrDefault(w.get("amount"), "0"));
                ev.put("coin", strOrDefault(w.get("coin"), "USDT"));
                ev.put("chainKey", strOrDefault(w.get("chain_key"), "-"));
                ev.put("detail", String.format("提现单号: %s | 申请金额: %s %s (手续费 %s / 实到 %s) | 公链: %s | 收款地址: %s | 状态: %s%s",
                        withdrawNo,
                        strOrDefault(w.get("amount"), "0"),
                        strOrDefault(w.get("coin"), "USDT"),
                        strOrDefault(w.get("fee"), "0"),
                        strOrDefault(w.get("net_amount"), "0"),
                        strOrDefault(w.get("chain_key"), "-"),
                        strOrDefault(w.get("to_address"), "-"),
                        statusLabel(status),
                        str(w.get("remark")).isEmpty() ? "" : (" | 备注: " + str(w.get("remark")))));
                ev.put("createdAt", formatTime(w.get("created_at")));
                ev.put("targetView", "withdraws");
                ev.put("searchKey", withdrawNo);
                ev.put("_sortEpoch", toEpochMillis(w.get("created_at")));
                events.add(ev);
            }
        } catch (Exception ignored) {
            // 提现表未初始化时忽略
        }

        try {
            List<Map<String, Object>> userRows = jdbcTemplate.queryForList(
                    "SELECT id, phone, nickname, vip_level, balance, created_at FROM tw_h5_user ORDER BY id DESC LIMIT ?",
                    fetchEach
            );
            for (Map<String, Object> u : userRows) {
                String phone = strOrDefault(u.get("phone"), "");
                String nick = strOrDefault(u.get("nickname"), "");
                String uid = str(u.get("id"));
                Map<String, Object> ev = new LinkedHashMap<>();
                ev.put("id", "reg-" + uid);
                ev.put("category", "USER");
                ev.put("level", "INFO");
                ev.put("soundType", "info");
                ev.put("title", "新用户注册");
                ev.put("summary", nick.isEmpty() ? "新账号完成注册" : ("昵称：" + nick));
                ev.put("actor", phone.isEmpty() ? ("用户#" + uid) : phone);
                ev.put("targetId", "#" + uid);
                ev.put("status", "ACTIVE");
                ev.put("detail", String.format("用户ID: #%s | 账号: %s | 昵称: %s | VIP等级: %s | 当前余额: %s USDT | 注册时间: %s",
                        uid,
                        phone.isEmpty() ? "-" : phone,
                        nick.isEmpty() ? "-" : nick,
                        strOrDefault(u.get("vip_level"), "0"),
                        strOrDefault(u.get("balance"), "0.00"),
                        formatTime(u.get("created_at"))));
                ev.put("createdAt", formatTime(u.get("created_at")));
                ev.put("targetView", "users");
                ev.put("searchKey", phone.isEmpty() ? uid : phone);
                ev.put("_sortEpoch", toEpochMillis(u.get("created_at")));
                events.add(ev);
            }
        } catch (Exception ignored) {
            // 用户表未初始化时忽略
        }

        try {
            List<Map<String, Object>> postRows = jdbcTemplate.queryForList(
                    "SELECT id, author_name, content, created_at FROM tw_community_post " +
                    "WHERE status = 'PENDING' ORDER BY id DESC LIMIT ?",
                    fetchEach
            );
            for (Map<String, Object> cp : postRows) {
                String content = strOrDefault(cp.get("content"), "");
                String preview = content.length() > 48 ? content.substring(0, 48) + "..." : content;
                String pid = str(cp.get("id"));
                Map<String, Object> ev = new LinkedHashMap<>();
                ev.put("id", "post-" + pid);
                ev.put("category", "COMMUNITY");
                ev.put("level", "INFO");
                ev.put("soundType", "info");
                ev.put("title", "观赛圈动态待审核");
                ev.put("summary", preview.isEmpty() ? "收到一条待审核动态" : preview);
                ev.put("actor", strOrDefault(cp.get("author_name"), "球友"));
                ev.put("targetId", "动态#" + pid);
                ev.put("status", "PENDING");
                ev.put("detail", content.isEmpty() ? "待审核观赛圈动态" : content);
                ev.put("createdAt", formatTime(cp.get("created_at")));
                ev.put("targetView", "community");
                ev.put("searchKey", strOrDefault(cp.get("author_name"), ""));
                ev.put("_sortEpoch", toEpochMillis(cp.get("created_at")));
                events.add(ev);
            }
        } catch (Exception ignored) {
            // 观赛圈表未初始化时忽略
        }

        try {
            List<Map<String, Object>> auditRows = jdbcTemplate.queryForList(
                    "SELECT id, category, action, actor, target_id, client_ip, detail_json, created_at " +
                    "FROM tw_security_audit_log ORDER BY id DESC LIMIT ?",
                    fetchEach
            );
            for (Map<String, Object> a : auditRows) {
                String cat = strOrDefault(a.get("category"), "admin").toLowerCase(Locale.ROOT);
                String action = strOrDefault(a.get("action"), "UNKNOWN").toUpperCase(Locale.ROOT);
                String level = "INFO";
                String soundType = "info";
                if ("risk_block".equals(cat)) {
                    level = "WARN";
                    soundType = "warn";
                } else if ("anomaly".equals(cat) || isAnomalyEvent(cat, action)) {
                    level = action.contains("FORBIDDEN") || "anomaly".equals(cat) ? "CRITICAL" : "ERROR";
                    soundType = "error";
                }
                Map<String, Object> ev = new LinkedHashMap<>();
                ev.put("id", "audit-" + str(a.get("id")));
                ev.put("category", "LOG");
                ev.put("level", level);
                ev.put("soundType", soundType);
                ev.put("title", actionLabel(action));
                ev.put("summary", String.format("分类：%s · 目标：%s%s",
                        categoryLabel(cat),
                        strOrDefault(a.get("target_id"), "-"),
                        str(a.get("client_ip")).isEmpty() ? "" : (" · IP " + str(a.get("client_ip")))));
                ev.put("actor", strOrDefault(a.get("actor"), "系统"));
                ev.put("targetId", strOrDefault(a.get("target_id"), "-"));
                ev.put("clientIp", strOrDefault(a.get("client_ip"), ""));
                ev.put("status", cat.toUpperCase(Locale.ROOT));
                ev.put("detail", formatAuditDetail(strOrDefault(a.get("detail_json"), "")));
                ev.put("createdAt", formatTime(a.get("created_at")));
                ev.put("targetView", "logs");
                ev.put("searchKey", strOrDefault(a.get("actor"), ""));
                ev.put("_sortEpoch", toEpochMillis(a.get("created_at")));
                events.add(ev);
            }
        } catch (Exception ignored) {
            // 审计日志表未初始化时忽略
        }

        events.sort((a, b) -> Long.compare(
                ((Number) b.getOrDefault("_sortEpoch", 0L)).longValue(),
                ((Number) a.getOrDefault("_sortEpoch", 0L)).longValue()
        ));

        List<Map<String, Object>> limited = new ArrayList<>();
        Map<String, Integer> counts = new LinkedHashMap<>();
        counts.put("total", 0);
        counts.put("order", 0);
        counts.put("finance", 0);
        counts.put("user", 0);
        counts.put("community", 0);
        counts.put("log", 0);
        counts.put("info", 0);
        counts.put("warn", 0);
        counts.put("error", 0);
        counts.put("critical", 0);

        for (int i = 0; i < events.size() && i < safeLimit; i++) {
            Map<String, Object> ev = new LinkedHashMap<>(events.get(i));
            ev.remove("_sortEpoch");
            limited.add(ev);
            String catKey = str(ev.get("category")).toLowerCase(Locale.ROOT);
            String lvlKey = str(ev.get("level")).toLowerCase(Locale.ROOT);
            counts.put("total", counts.get("total") + 1);
            if (counts.containsKey(catKey)) {
                counts.put(catKey, counts.get(catKey) + 1);
            }
            if (counts.containsKey(lvlKey)) {
                counts.put(lvlKey, counts.get(lvlKey) + 1);
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("code", 200);
        result.put("serverTime", System.currentTimeMillis());
        result.put("counts", counts);
        result.put("items", limited);
        return result;
    }

    private static boolean isAnomalyEvent(String category, String action) {
        return "risk_block".equals(category)
                || "anomaly".equals(category)
                || action.contains("FAILED")
                || action.contains("FORBIDDEN")
                || action.contains("RATE_LIMITED")
                || action.contains("REJECT");
    }

    private static String categoryLabel(String category) {
        return switch (category) {
            case "risk_block" -> "风控拦截";
            case "auth" -> "认证与注册";
            case "anomaly" -> "异常告警";
            default -> "后台管理";
        };
    }

    private static String actionLabel(String action) {
        return switch (action) {
            case "H5_REGISTER_RATE_LIMITED" -> "H5 同 IP 注册限流拦截";
            case "H5_REGISTER" -> "H5 新用户注册";
            case "H5_LOGIN_FAILED" -> "H5 登录密码校验失败";
            case "ADMIN_SSO_LOGIN" -> "分析后台 Google 登录";
            case "ADMIN_SSO_FORBIDDEN" -> "非白名单后台登录拦截";
            case "AI_BATCH_UPSERT" -> "AI 深度拆解批量入库";
            case "AI_BRIEFING_UPDATE" -> "每日盘路早报更新";
            case "AI_AUDIO_UPLOAD" -> "双语语音解说上传";
            case "AI_ANALYSIS_PRUNE" -> "过期 AI 分析缓存清理";
            case "HERO_POSTER_UPLOAD" -> "焦点赛事海报上传";
            case "HERO_POSTER_PRUNE" -> "过期焦点海报清理";
            case "COMMUNITY_POST_MODERATE" -> "观赛圈动态审核";
            case "COMMUNITY_POST_BADGE" -> "观赛圈作者徽章调整";
            case "COMMUNITY_COMMENT_MODERATE" -> "观赛圈评论审核";
            case "COMMUNITY_CONFIG_SAVE" -> "观赛圈开关配置保存";
            case "COMMUNITY_OFFICIAL_GENERATE" -> "官方战报手动生成";
            case "ACCOUNT_ADJUST" -> "用户账户调账";
            case "ADMIN_USER_ADJUST" -> "管理员调整会员与余额";
            case "ADMIN_WITHDRAW_REVIEW" -> "管理员审核链上提现";
            case "WITHDRAW_ORDER" -> "链上提现申请";
            case "ADMIN_PWD_LOGIN" -> "后台账号密码登录";
            case "ADMIN_PWD_LOGIN_FAILED" -> "后台账号登录校验失败";
            case "ADMIN_LOGIN_RATE_LIMITED" -> "后台登录频次限制拦截";
            case "ADMIN_REGISTER_APPLY" -> "提交后台账号注册申请";
            case "ADMIN_REGISTER_RATE_LIMITED" -> "后台注册申请频次限制";
            case "ADMIN_ACCOUNT_CREATE" -> "新建后台管理员账号";
            case "ADMIN_ACCOUNT_REVIEW" -> "审批后台注册申请";
            case "ADMIN_ACCOUNT_STATUS" -> "调整后台账号启停状态";
            case "ADMIN_ACCOUNT_RESET_PWD" -> "重置后台账号密码";
            case "ADMIN_PROFILE_UPDATE" -> "更新管理员个人资料";
            case "ADMIN_PASSWORD_CHANGE" -> "修改管理员登录密码";
            default -> action;
        };
    }

    /**
     * 查询指定管理员近期操作日志，返回已中文化格式化的记录列表（用于个人中心展示）。
     *
     * @param username 登录用户名（可为空）
     * @param email    管理员邮箱（可为空）
     * @param limit    最大返回条数（1 到 30，默认 10）
     * @return 中文操作日志列表
     */
    public List<Map<String, Object>> listRecentLogsByActor(String username, String email, int limit) {
        int safeLimit = Math.max(1, Math.min(limit, 30));
        String u = str(username);
        String e = str(email);
        if (u.isEmpty() && e.isEmpty()) {
            return List.of();
        }
        try {
            List<Map<String, Object>> rows;
            if (!u.isEmpty() && !e.isEmpty() && !u.equalsIgnoreCase(e)) {
                rows = jdbcTemplate.queryForList(
                        "SELECT id, category, action, actor, target_id, client_ip, detail_json, created_at "
                                + "FROM tw_security_audit_log "
                                + "WHERE LOWER(actor) = ? OR LOWER(actor) = ? "
                                + "ORDER BY id DESC LIMIT ?",
                        u.toLowerCase(Locale.ROOT), e.toLowerCase(Locale.ROOT), safeLimit);
            } else {
                String key = !e.isEmpty() ? e.toLowerCase(Locale.ROOT) : u.toLowerCase(Locale.ROOT);
                rows = jdbcTemplate.queryForList(
                        "SELECT id, category, action, actor, target_id, client_ip, detail_json, created_at "
                                + "FROM tw_security_audit_log "
                                + "WHERE LOWER(actor) = ? "
                                + "ORDER BY id DESC LIMIT ?",
                        key, safeLimit);
            }
            List<Map<String, Object>> out = new ArrayList<>(rows.size());
            for (Map<String, Object> row : rows) {
                String cat = strOrDefault(row.get("category"), "admin").toLowerCase(Locale.ROOT);
                String action = strOrDefault(row.get("action"), "UNKNOWN").toUpperCase(Locale.ROOT);
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", row.get("id"));
                item.put("category", cat);
                item.put("categoryLabel", categoryLabel(cat));
                item.put("action", action);
                item.put("actionLabel", actionLabel(action));
                item.put("targetId", strOrDefault(row.get("target_id"), "-"));
                item.put("clientIp", strOrDefault(row.get("client_ip"), ""));
                item.put("detail", formatAuditDetail(strOrDefault(row.get("detail_json"), "")));
                item.put("createdAt", formatTime(row.get("created_at")));
                out.add(item);
            }
            return out;
        } catch (Exception ignored) {
            return List.of();
        }
    }

    /**
     * 将审计日志 {@code detail_json} 解析并格式化为清晰的中文业务键值对摘要，避免原始 JSON 字符串直出。
     *
     * @param rawDetail 原始详情文本或 JSON 字符串
     * @return 中文可读摘要文本
     */
    public static String formatAuditDetail(String rawDetail) {
        String text = str(rawDetail);
        if (text.isEmpty()) {
            return "—";
        }
        if (text.startsWith("{") && text.endsWith("}")) {
            try {
                com.alibaba.fastjson2.JSONObject obj = JSON.parseObject(text);
                if (obj != null && !obj.isEmpty()) {
                    List<String> parts = new ArrayList<>();
                    for (Map.Entry<String, Object> entry : obj.entrySet()) {
                        String val = formatDetailValue(entry.getValue());
                        if (val.isEmpty()) {
                            continue;
                        }
                        parts.add(detailKeyLabel(entry.getKey()) + "：" + val);
                    }
                    if (!parts.isEmpty()) {
                        return String.join(" · ", parts);
                    }
                }
            } catch (Exception ignored) {
                // 非标准 JSON 文本保留原样并做状态码中文化替换
            }
        }
        return text.replace("PENDING_AUDIT", "待人工审核")
                .replace("PENDING", "待处理")
                .replace("APPROVED", "已通过")
                .replace("REJECTED", "已驳回")
                .replace("PAID", "已支付")
                .replace("FAILED", "失败");
    }

    private static String detailKeyLabel(String key) {
        if (key == null) {
            return "说明";
        }
        return switch (key.trim()) {
            case "reason" -> "原因";
            case "name", "displayName", "display_name" -> "姓名";
            case "username" -> "账号";
            case "email" -> "邮箱";
            case "role" -> "角色";
            case "source" -> "来源";
            case "status" -> "状态";
            case "action" -> "操作";
            case "remark" -> "备注";
            case "applyNote", "apply_note" -> "申请说明";
            case "txHash", "tx_hash" -> "交易哈希";
            case "vipLevel", "vip_level" -> "会员等级";
            case "balanceDelta", "balance_delta" -> "余额变动";
            case "freeViewsDelta", "free_views_delta" -> "次数变动";
            case "matchId", "match_id" -> "赛事编号";
            case "postId", "post_id" -> "动态编号";
            case "commentId", "comment_id" -> "评论编号";
            case "count" -> "数量";
            case "days" -> "天数";
            case "ip", "clientIp" -> "来源 IP";
            case "target", "targetId" -> "目标";
            case "operator" -> "操作人";
            case "title" -> "标题";
            default -> key;
        };
    }

    private static String formatDetailValue(Object raw) {
        if (raw == null) {
            return "";
        }
        String s = String.valueOf(raw).trim();
        if (s.isEmpty()) {
            return "";
        }
        return switch (s.toUpperCase(Locale.ROOT)) {
            case "PENDING_AUDIT" -> "待人工审核";
            case "PENDING" -> "待审批";
            case "ACTIVE" -> "正常启用";
            case "DISABLED" -> "已停用";
            case "PAID" -> "已放款/已支付";
            case "APPROVED", "APPROVE" -> "已通过";
            case "REJECTED", "REJECT" -> "已驳回";
            case "FAILED" -> "失败";
            case "SUPER_ADMIN" -> "超级管理员";
            case "ADMIN" -> "普通管理员";
            case "MANUAL" -> "管理员新建";
            case "REGISTER" -> "自主申请";
            case "GOOGLE_SSO" -> "Google 快捷登录";
            case "TRUE" -> "是";
            case "FALSE" -> "否";
            default -> s;
        };
    }

    private static String statusLabel(String status) {
        if (status == null) {
            return "未知";
        }
        return switch (status.trim().toUpperCase(Locale.ROOT)) {
            case "PENDING_AUDIT" -> "待人工审核";
            case "PENDING" -> "待处理";
            case "PAID" -> "已支付";
            case "SUCCESS", "COMPLETED" -> "已完成";
            case "APPROVED" -> "已通过";
            case "REJECTED" -> "已驳回";
            case "FAILED" -> "处理失败";
            case "EXPIRED" -> "已过期";
            case "CANCELLED" -> "已取消";
            case "ACTIVE" -> "正常启用";
            case "DISABLED" -> "已停用";
            default -> status;
        };
    }

    private static String resolvePulseApiKey() {
        for (String envName : new String[]{"PULSE_API_KEY", "OPS_BRIDGE_KEY", "OPS_BRIDGE_SECRET"}) {
            String val = System.getenv(envName);
            if (val != null && !val.isBlank()) {
                return val.trim();
            }
        }
        return "";
    }

    private static String truncate(String raw, int maxLen, String defaultValue) {
        if (raw == null || raw.isBlank()) {
            return defaultValue;
        }
        String trimmed = raw.trim();
        return trimmed.length() > maxLen ? trimmed.substring(0, maxLen) : trimmed;
    }

    private static String str(Object val) {
        return val == null ? "" : String.valueOf(val).trim();
    }

    private static String strOrDefault(Object val, String def) {
        String s = str(val);
        return s.isEmpty() ? def : s;
    }

    private static String formatTime(Object val) {
        if (val instanceof Timestamp ts) {
            return ts.toLocalDateTime().format(TIME_FMT);
        }
        if (val instanceof LocalDateTime ldt) {
            return ldt.format(TIME_FMT);
        }
        return strOrDefault(val, "—");
    }

    private static long toEpochMillis(Object val) {
        if (val instanceof Timestamp ts) {
            return ts.getTime();
        }
        if (val instanceof LocalDateTime ldt) {
            return Timestamp.valueOf(ldt).getTime();
        }
        return 0L;
    }
}
