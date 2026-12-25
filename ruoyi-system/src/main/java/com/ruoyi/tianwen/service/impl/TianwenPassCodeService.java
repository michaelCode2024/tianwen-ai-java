package com.ruoyi.tianwen.service.impl;

import com.ruoyi.common.exception.ServiceException;
import jakarta.annotation.PostConstruct;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * 免注册看球通行口令（TW-XXXX-XXXX）持久化与核验服务。
 *
 * <p>支持两种签发路径：
 * 1. 星汇链上支付到账后按订单号幂等自动签发；
 * 2. 管理后台客服人工收单后一键签发指定时长口令。
 */
@Service
public class TianwenPassCodeService {

    private static final Logger log = LoggerFactory.getLogger(TianwenPassCodeService.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final char[] CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789".toCharArray();
    private static final DateTimeFormatter ISO_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final long CACHE_TTL_MS = 30_000L;

    private final JdbcTemplate jdbcTemplate;
    private final Map<String, CachedPass> verifyCache = new ConcurrentHashMap<>();

    public TianwenPassCodeService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * 启动时幂等创建 {@code tw_h5_pass_code} 表，避免人工建表遗漏。
     */
    @PostConstruct
    public void ensureTable() {
        try {
            jdbcTemplate.execute(
                    "CREATE TABLE IF NOT EXISTS tw_h5_pass_code ("
                            + "id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY, "
                            + "pass_code VARCHAR(32) NOT NULL, "
                            + "plan_code VARCHAR(32) NOT NULL DEFAULT 'pass_72h', "
                            + "duration_hours INT NOT NULL DEFAULT 72, "
                            + "mch_order_no VARCHAR(64) DEFAULT NULL, "
                            + "source VARCHAR(32) NOT NULL DEFAULT 'guest_pay', "
                            + "note VARCHAR(255) NOT NULL DEFAULT '', "
                            + "created_by VARCHAR(64) NOT NULL DEFAULT '', "
                            + "status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE', "
                            + "activated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP, "
                            + "expire_at DATETIME NOT NULL, "
                            + "created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP, "
                            + "UNIQUE KEY uk_pass_code (pass_code), "
                            + "KEY idx_mch_order_no (mch_order_no), "
                            + "KEY idx_expire_status (status, expire_at)"
                            + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
        } catch (Exception e) {
            log.warn("自动检查或创建 tw_h5_pass_code 表失败: {}", e.getMessage());
        }
    }

    /**
     * 规范化口令输入：去除首尾空白并统一转为大写。
     *
     * @param raw 原始口令字符串
     * @return 规范化后的口令字符串
     */
    public static String normalizeCode(String raw) {
        if (raw == null) {
            return "";
        }
        return raw.trim().toUpperCase(Locale.ROOT);
    }

    /**
     * 签发唯一看球通行口令（{@code TW-XXXX-XXXX}）。若传入非空订单号且该订单已签发过口令，则幂等返回原口令。
     *
     * @param planCode 套餐编码（pass_72h / monthly / quarterly / yearly / admin_manual）
     * @param durationHours 有效时长（小时），范围限制在 1 ~ 87600
     * @param mchOrderNo 关联支付订单号（可为空）
     * @param source 签发来源（guest_pay / user_pay / admin_manual）
     * @param note 备注信息
     * @param createdBy 操作人或来源标识
     * @return 签发后的口令详情 Map
     */
    public Map<String, Object> issuePassCode(
            String planCode,
            int durationHours,
            String mchOrderNo,
            String source,
            String note,
            String createdBy) {
        String cleanOrderNo = mchOrderNo == null ? "" : mchOrderNo.trim();
        if (!cleanOrderNo.isEmpty()) {
            Map<String, Object> existing = findByOrderNo(cleanOrderNo);
            if (existing != null) {
                return existing;
            }
        }

        int safeHours = Math.max(1, Math.min(87600, durationHours));
        String cleanPlan = (planCode == null || planCode.isBlank()) ? "pass_72h" : planCode.trim().toLowerCase(Locale.ROOT);
        String cleanSource = (source == null || source.isBlank()) ? "guest_pay" : source.trim().toLowerCase(Locale.ROOT);
        String cleanNote = note == null ? "" : note.trim();
        if (cleanNote.length() > 240) {
            cleanNote = cleanNote.substring(0, 240);
        }
        String cleanActor = createdBy == null ? "" : createdBy.trim();
        if (cleanActor.length() > 60) {
            cleanActor = cleanActor.substring(0, 60);
        }

        LocalDateTime now = LocalDateTime.now();
        LocalDateTime expireAt = now.plusHours(safeHours);

        for (int attempt = 0; attempt < 8; attempt++) {
            String code = generateCode();
            try {
                jdbcTemplate.update(
                        "INSERT INTO tw_h5_pass_code "
                                + "(pass_code, plan_code, duration_hours, mch_order_no, source, note, created_by, status, activated_at, expire_at, created_at) "
                                + "VALUES (?, ?, ?, ?, ?, ?, ?, 'ACTIVE', ?, ?, ?)",
                        code,
                        cleanPlan,
                        safeHours,
                        cleanOrderNo.isEmpty() ? null : cleanOrderNo,
                        cleanSource,
                        cleanNote,
                        cleanActor,
                        Timestamp.valueOf(now),
                        Timestamp.valueOf(expireAt),
                        Timestamp.valueOf(now));
                Map<String, Object> created = buildPassDto(code, cleanPlan, safeHours, cleanOrderNo, cleanSource, cleanNote, cleanActor, "ACTIVE", now, expireAt);
                verifyCache.put(code, new CachedPass(created, System.currentTimeMillis() + CACHE_TTL_MS));
                return created;
            } catch (Exception ex) {
                if (attempt == 7) {
                    log.error("签发观赛通行码失败: planCode={}, mchOrderNo={}", cleanPlan, cleanOrderNo, ex);
                    throw new ServiceException("签发通行码失败，请稍后重试");
                }
            }
        }
        throw new ServiceException("签发看球口令失败");
    }

    /**
     * 按商户订单号查询已签发的看球口令。
     *
     * @param mchOrderNo 商户订单号
     * @return 口令详情 Map，未签发时返回 {@code null}
     */
    public Map<String, Object> findByOrderNo(String mchOrderNo) {
        String clean = mchOrderNo == null ? "" : mchOrderNo.trim();
        if (clean.isEmpty()) {
            return null;
        }
        try {
            List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                    "SELECT pass_code, plan_code, duration_hours, mch_order_no, source, note, created_by, status, activated_at, expire_at, created_at "
                            + "FROM tw_h5_pass_code WHERE mch_order_no = ? ORDER BY id DESC LIMIT 1",
                    clean);
            if (rows == null || rows.isEmpty()) {
                return null;
            }
            return rowToDto(rows.get(0));
        } catch (Exception e) {
            log.debug("按订单号查询口令跳过: orderNo={}, reason={}", clean, e.getMessage());
            return null;
        }
    }

    /**
     * 校验看球通行口令是否有效且未过期（带 30 秒本地热缓存）。
     *
     * @param rawCode 原始口令码
     * @return 校验结果 Map（始终包含 valid 布尔值）
     */
    public Map<String, Object> verifyPassCode(String rawCode) {
        String code = normalizeCode(rawCode);
        if (code.isEmpty() || code.length() > 32 || !code.startsWith("TW-")) {
            return invalidResult(code, "口令格式不正确（示例：TW-XXXX-XXXX）");
        }
        long nowMs = System.currentTimeMillis();
        CachedPass cached = verifyCache.get(code);
        if (cached != null && cached.cacheExpireAtMs > nowMs) {
            Map<String, Object> copy = new LinkedHashMap<>(cached.data);
            refreshValidity(copy);
            return copy;
        }

        try {
            List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                    "SELECT pass_code, plan_code, duration_hours, mch_order_no, source, note, created_by, status, activated_at, expire_at, created_at "
                            + "FROM tw_h5_pass_code WHERE pass_code = ? LIMIT 1",
                    code);
            if (rows == null || rows.isEmpty()) {
                Map<String, Object> res = invalidResult(code, "口令不存在，请核对后重试");
                verifyCache.put(code, new CachedPass(res, nowMs + 5_000L));
                return res;
            }
            Map<String, Object> dto = rowToDto(rows.get(0));
            verifyCache.put(code, new CachedPass(dto, nowMs + CACHE_TTL_MS));
            return new LinkedHashMap<>(dto);
        } catch (Exception e) {
            log.warn("校验看球口令异常: code={}, reason={}", code, e.getMessage());
            return invalidResult(code, "口令校验服务暂忙，请稍后重试");
        }
    }

    /**
     * 管理后台分页查询已签发的看球通行口令列表。
     *
     * @param q 搜索关键词（按口令码、订单号、备注模糊匹配）
     * @param status 状态筛选（all / active / expired / revoked）
     * @param page 页码（从 1 开始）
     * @param pageSize 每页条数（默认 10，最大 50）
     * @return 分页列表与汇总数据
     */
    public Map<String, Object> listPassCodes(String q, String status, int page, int pageSize) {
        int safePage = Math.max(1, page);
        int safeSize = Math.max(1, Math.min(50, pageSize));
        int offset = (safePage - 1) * safeSize;

        StringBuilder where = new StringBuilder(" WHERE 1=1 ");
        List<Object> args = new ArrayList<>();

        String cleanQ = q == null ? "" : q.trim();
        if (!cleanQ.isEmpty()) {
            where.append(" AND (pass_code LIKE ? OR mch_order_no LIKE ? OR note LIKE ? OR created_by LIKE ?) ");
            String like = "%" + cleanQ + "%";
            args.add(like);
            args.add(like);
            args.add(like);
            args.add(like);
        }

        String st = status == null ? "all" : status.trim().toLowerCase(Locale.ROOT);
        if ("active".equals(st)) {
            where.append(" AND status = 'ACTIVE' AND expire_at > NOW() ");
        } else if ("expired".equals(st)) {
            where.append(" AND status = 'ACTIVE' AND expire_at <= NOW() ");
        } else if ("revoked".equals(st)) {
            where.append(" AND status = 'REVOKED' ");
        }

        Integer total = jdbcTemplate.queryForObject(
                "SELECT COUNT(1) FROM tw_h5_pass_code" + where,
                Integer.class,
                args.toArray());
        int totalCount = total == null ? 0 : total;

        List<Object> listArgs = new ArrayList<>(args);
        listArgs.add(safeSize);
        listArgs.add(offset);
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT pass_code, plan_code, duration_hours, mch_order_no, source, note, created_by, status, activated_at, expire_at, created_at "
                        + "FROM tw_h5_pass_code"
                        + where
                        + " ORDER BY id DESC LIMIT ? OFFSET ?",
                listArgs.toArray());

        List<Map<String, Object>> items = new ArrayList<>();
        if (rows != null) {
            for (Map<String, Object> r : rows) {
                items.add(rowToDto(r));
            }
        }

        Integer activeTotal = jdbcTemplate.queryForObject(
                "SELECT COUNT(1) FROM tw_h5_pass_code WHERE status = 'ACTIVE' AND expire_at > NOW()",
                Integer.class);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put("items", items);
        out.put("total", totalCount);
        out.put("activeTotal", activeTotal == null ? 0 : activeTotal);
        out.put("page", safePage);
        out.put("pageSize", safeSize);
        return out;
    }

    /**
     * 作废指定看球通行口令并立即清除本地校验缓存。
     *
     * @param rawCode 待作废口令码
     * @param actor 操作管理员标识
     * @return 操作结果 Map
     */
    public Map<String, Object> revokePassCode(String rawCode, String actor) {
        String code = normalizeCode(rawCode);
        if (code.isEmpty()) {
            throw new ServiceException("口令不能为空", 400);
        }
        int updated = jdbcTemplate.update(
                "UPDATE tw_h5_pass_code SET status = 'REVOKED', note = CONCAT(note, ?) WHERE pass_code = ?",
                actor != null && !actor.isBlank() ? (" [revoked by " + actor.trim() + "]") : " [revoked]",
                code);
        verifyCache.remove(code);
        if (updated <= 0) {
            throw new ServiceException("口令不存在", 404);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put("msg", "口令已作废");
        out.put("passCode", code);
        return out;
    }

    private Map<String, Object> rowToDto(Map<String, Object> r) {
        String code = str(r.get("pass_code"));
        String plan = str(r.get("plan_code"));
        int hours = toInt(r.get("duration_hours"), 72);
        String orderNo = str(r.get("mch_order_no"));
        String source = str(r.get("source"));
        String note = str(r.get("note"));
        String createdBy = str(r.get("created_by"));
        String status = str(r.get("status"));
        LocalDateTime activatedAt = toLocalDateTime(r.get("activated_at"));
        LocalDateTime expireAt = toLocalDateTime(r.get("expire_at"));
        return buildPassDto(code, plan, hours, orderNo, source, note, createdBy, status, activatedAt, expireAt);
    }

    private Map<String, Object> buildPassDto(
            String code,
            String planCode,
            int durationHours,
            String mchOrderNo,
            String source,
            String note,
            String createdBy,
            String status,
            LocalDateTime activatedAt,
            LocalDateTime expireAt) {
        LocalDateTime now = LocalDateTime.now();
        boolean revoked = "REVOKED".equalsIgnoreCase(status);
        boolean expired = expireAt == null || !expireAt.isAfter(now);
        boolean valid = !revoked && !expired;
        long remainingSeconds = valid ? Math.max(0L, Duration.between(now, expireAt).getSeconds()) : 0L;

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("valid", valid);
        m.put("passCode", code);
        m.put("planCode", planCode);
        m.put("durationHours", durationHours);
        m.put("mchOrderNo", mchOrderNo);
        m.put("source", source);
        m.put("note", note);
        m.put("createdBy", createdBy);
        m.put("status", revoked ? "REVOKED" : (expired ? "EXPIRED" : "ACTIVE"));
        m.put("activatedAt", activatedAt == null ? null : activatedAt.format(ISO_FMT));
        m.put("expireAt", expireAt == null ? null : expireAt.format(ISO_FMT));
        m.put("expireAtEpochMs", expireAt == null ? 0L : Timestamp.valueOf(expireAt).getTime());
        m.put("remainingSeconds", remainingSeconds);
        m.put("msg", valid ? "口令有效，全站预测已解锁" : (revoked ? "该口令已被作废" : "该口令已过期"));
        return m;
    }

    private void refreshValidity(Map<String, Object> m) {
        Object expObj = m.get("expireAtEpochMs");
        if (expObj instanceof Number n && "ACTIVE".equalsIgnoreCase(str(m.get("status")))) {
            long remMs = n.longValue() - System.currentTimeMillis();
            if (remMs <= 0) {
                m.put("valid", false);
                m.put("status", "EXPIRED");
                m.put("remainingSeconds", 0L);
                m.put("msg", "该口令已过期");
            } else {
                m.put("remainingSeconds", remMs / 1000L);
            }
        }
    }

    private Map<String, Object> invalidResult(String code, String msg) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("valid", false);
        m.put("passCode", code);
        m.put("status", "INVALID");
        m.put("remainingSeconds", 0L);
        m.put("msg", msg);
        return m;
    }

    private static String generateCode() {
        StringBuilder sb = new StringBuilder(12);
        sb.append("TW-");
        for (int i = 0; i < 4; i++) {
            sb.append(CODE_ALPHABET[RANDOM.nextInt(CODE_ALPHABET.length)]);
        }
        sb.append('-');
        for (int i = 0; i < 4; i++) {
            sb.append(CODE_ALPHABET[RANDOM.nextInt(CODE_ALPHABET.length)]);
        }
        return sb.toString();
    }

    private static LocalDateTime toLocalDateTime(Object v) {
        if (v == null) return null;
        if (v instanceof LocalDateTime ldt) return ldt;
        if (v instanceof Timestamp ts) return ts.toLocalDateTime();
        try {
            return LocalDateTime.parse(String.valueOf(v).replace('T', ' ').substring(0, 19), ISO_FMT);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static int toInt(Object v, int def) {
        if (v == null) return def;
        if (v instanceof Number n) return n.intValue();
        try {
            return Integer.parseInt(String.valueOf(v));
        } catch (Exception ignored) {
            return def;
        }
    }

    private static String str(Object v) {
        return v == null ? "" : String.valueOf(v).trim();
    }

    private static final class CachedPass {
        final Map<String, Object> data;
        final long cacheExpireAtMs;

        CachedPass(Map<String, Object> data, long cacheExpireAtMs) {
            this.data = data;
            this.cacheExpireAtMs = cacheExpireAtMs;
        }
    }
}
