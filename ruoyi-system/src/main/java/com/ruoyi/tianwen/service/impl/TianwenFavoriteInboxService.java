package com.ruoyi.tianwen.service.impl;

import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.tianwen.domain.TianwenH5User;
import com.ruoyi.tianwen.service.ITianwenUserService;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 天问体育云端收藏同步 + 临场变盘与命中结算站内消息提醒服务。
 */
@Service
public class TianwenFavoriteInboxService {

    private static final Logger log = LoggerFactory.getLogger(TianwenFavoriteInboxService.class);
    private static final BigDecimal ODDS_SHIFT_THRESHOLD = new BigDecimal("0.08");
    private static final DateTimeFormatter DT_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final AtomicBoolean schemaReady = new AtomicBoolean(false);

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ITianwenUserService userService;

    public void ensureTables() {
        if (schemaReady.get()) {
            return;
        }
        synchronized (this) {
            if (schemaReady.get()) {
                return;
            }
            jdbcTemplate.execute(
                "CREATE TABLE IF NOT EXISTS tw_h5_favorite ("
                    + "id BIGINT PRIMARY KEY AUTO_INCREMENT,"
                    + "user_id BIGINT NOT NULL,"
                    + "recommendation_id VARCHAR(64) NOT NULL,"
                    + "last_handicap DECIMAL(8,3) NULL,"
                    + "last_odds DECIMAL(10,4) NULL,"
                    + "created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,"
                    + "updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,"
                    + "UNIQUE KEY uk_tw_fav_user_rec (user_id, recommendation_id),"
                    + "KEY idx_tw_fav_user (user_id, created_at)"
                    + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4"
            );
            jdbcTemplate.execute(
                "CREATE TABLE IF NOT EXISTS tw_h5_inbox_message ("
                    + "id BIGINT PRIMARY KEY AUTO_INCREMENT,"
                    + "user_id BIGINT NOT NULL,"
                    + "msg_type VARCHAR(24) NOT NULL DEFAULT 'recommend',"
                    + "biz_key VARCHAR(120) NOT NULL,"
                    + "title VARCHAR(160) NOT NULL,"
                    + "body VARCHAR(500) NOT NULL,"
                    + "target_rec_id VARCHAR(64) NULL,"
                    + "is_read TINYINT NOT NULL DEFAULT 0,"
                    + "created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,"
                    + "UNIQUE KEY uk_tw_inbox_dedup (user_id, biz_key),"
                    + "KEY idx_tw_inbox_user (user_id, is_read, created_at)"
                    + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4"
            );
            schemaReady.set(true);
        }
    }

    /**
     * 获取当前用户的云端收藏列表（关联最新赛程盘口与结算状态）。
     */
    public Map<String, Object> listFavorites(String token) {
        TianwenH5User user = requireUser(token);
        ensureTables();
        List<Map<String, Object>> rawItems = jdbcTemplate.query(
            "SELECT f.recommendation_id, f.created_at, r.id AS rec_id, r.match_id, r.model, r.sport, "
                + "r.league_name, r.match_time, r.home_team, r.guest_team, r.stage, r.market, "
                + "r.direction, r.handicap, r.odds, r.odds_format, r.rate, r.result_status, "
                + "r.final_home_score, r.final_guest_score "
                + "FROM tw_h5_favorite f "
                + "LEFT JOIN football_ai_recommend_record r ON r.id = ("
                + "  SELECT r2.id FROM football_ai_recommend_record r2 "
                + "  WHERE CAST(r2.id AS CHAR) = f.recommendation_id "
                + "     OR (f.recommendation_id NOT REGEXP '^[0-9]+$' AND r2.match_id = f.recommendation_id "
                + "         AND r2.is_latest = 1 AND r2.rate >= 90 AND COALESCE(r2.recommend_role,'primary')='primary' "
                + "         AND r2.result_status BETWEEN 0 AND 5 AND COALESCE(r2.recommend_minute,0) <= 0 "
                + "         AND COALESCE(r2.stage,'') NOT REGEXP '滚球|复盘' AND r2.create_time < r2.match_time "
                + "         AND COALESCE(r2.published_at,r2.create_time) < r2.match_time) "
                + "  ORDER BY COALESCE(r2.published_at,r2.create_time), r2.id LIMIT 1"
                + ") "
                + "WHERE f.user_id = ? ORDER BY f.id DESC LIMIT 100",
            (rs, rowNum) -> {
                if (rs.getObject("rec_id") == null) {
                    return null;
                }
                Map<String, Object> m = new LinkedHashMap<>();
                String recId = rs.getString("recommendation_id");
                String matchId = rs.getString("match_id");
                String league = rs.getString("league_name");
                String home = rs.getString("home_team");
                String guest = rs.getString("guest_team");
                java.math.BigDecimal rate = rs.getBigDecimal("rate");
                m.put("id", recId);
                m.put("rec_id", rs.getLong("rec_id"));
                m.put("match_id", matchId);
                m.put("model", rs.getString("model"));
                m.put("sport", rs.getString("sport"));
                m.put("league_name", league);
                m.put("league", league);
                m.put("match_time", formatTs(rs.getTimestamp("match_time")));
                m.put("home_team", home);
                m.put("guest_team", guest);
                m.put("away_team", guest);
                m.put("stage", rs.getString("stage"));
                m.put("market", rs.getString("market"));
                m.put("direction", rs.getString("direction"));
                m.put("handicap", rs.getBigDecimal("handicap"));
                m.put("odds", rs.getBigDecimal("odds"));
                m.put("odds_format", rs.getString("odds_format"));
                m.put("rate", rate);
                m.put("rec_rate", rate);
                int st = rs.getInt("result_status");
                m.put("result_status", st);
                m.put("settled", st >= 1 && st <= 5);
                Object hs = rs.getObject("final_home_score");
                Object gs = rs.getObject("final_guest_score");
                m.put("final_home_score", hs);
                m.put("final_guest_score", gs);
                if (hs != null && gs != null) {
                    m.put("actualScore", hs + "-" + gs);
                    m.put("score", hs + "-" + gs);
                }
                m.put("resultText", statusLabel(st));
                m.put("resultType", statusType(st));
                return m;
            },
            user.getId()
        );
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> item : rawItems) {
            if (item != null) {
                items.add(item);
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", items.size());
        return out;
    }

    /**
     * 切换收藏状态（收藏时自动记录当前盘口/赔率基线，用于后续临场变盘提醒）。
     */
    public Map<String, Object> toggleFavorite(String token, String recommendationId) {
        TianwenH5User user = requireUser(token);
        ensureTables();
        String recId = trim(recommendationId);
        if (recId.isEmpty()) {
            throw new ServiceException("推荐ID不能为空", 400);
        }
        int deleted = jdbcTemplate.update(
            "DELETE FROM tw_h5_favorite WHERE user_id = ? AND recommendation_id = ?",
            user.getId(), recId
        );
        boolean favorited;
        if (deleted > 0) {
            favorited = false;
        } else {
            BigDecimal[] baseline = queryRecBaseline(recId);
            jdbcTemplate.update(
                "INSERT IGNORE INTO tw_h5_favorite (user_id, recommendation_id, last_handicap, last_odds) VALUES (?, ?, ?, ?)",
                user.getId(), recId, baseline[0], baseline[1]
            );
            favorited = true;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("favorited", favorited);
        out.put("recommendationId", recId);
        return out;
    }

    /**
     * 登录后将客户端本地收藏批量合并同步到云端（幂等）。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> syncFavorites(String token, Collection<String> recommendationIds) {
        TianwenH5User user = requireUser(token);
        ensureTables();
        int synced = 0;
        if (recommendationIds != null) {
            for (String raw : recommendationIds) {
                String recId = trim(raw);
                if (recId.isEmpty() || recId.length() > 64) {
                    continue;
                }
                BigDecimal[] baseline = queryRecBaseline(recId);
                synced += jdbcTemplate.update(
                    "INSERT IGNORE INTO tw_h5_favorite (user_id, recommendation_id, last_handicap, last_odds) VALUES (?, ?, ?, ?)",
                    user.getId(), recId, baseline[0], baseline[1]
                );
                if (synced >= 100) {
                    break;
                }
            }
        }
        Map<String, Object> out = listFavorites(token);
        out.put("synced", synced);
        return out;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> clearFavorites(String token) {
        TianwenH5User user = requireUser(token);
        ensureTables();
        int deleted = jdbcTemplate.update("DELETE FROM tw_h5_favorite WHERE user_id = ?", user.getId());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("deleted", deleted);
        return out;
    }

    /**
     * 获取当前用户的站内消息列表与未读计数。
     */
    public Map<String, Object> listMessages(String token, String msgType) {
        TianwenH5User user = requireUser(token);
        ensureTables();
        String safeType = trim(msgType);
        boolean filterType = !safeType.isEmpty() && !"all".equalsIgnoreCase(safeType);
        String sql = "SELECT id, msg_type, title, body, target_rec_id, is_read, created_at "
            + "FROM tw_h5_inbox_message WHERE user_id = ? "
            + (filterType ? "AND msg_type = ? " : "")
            + "ORDER BY id DESC LIMIT 60";

        List<Map<String, Object>> list = filterType
            ? jdbcTemplate.query(sql, this::mapInboxRow, user.getId(), safeType)
            : jdbcTemplate.query(sql, this::mapInboxRow, user.getId());

        Integer unread = jdbcTemplate.queryForObject(
            "SELECT COUNT(1) FROM tw_h5_inbox_message WHERE user_id = ? AND is_read = 0",
            Integer.class,
            user.getId()
        );
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", list);
        out.put("unreadCount", unread == null ? 0 : unread);
        return out;
    }

    /**
     * 标记单条消息或全部消息已读。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> markRead(String token, Long messageId) {
        TianwenH5User user = requireUser(token);
        ensureTables();
        int updated;
        if (messageId != null && messageId > 0) {
            updated = jdbcTemplate.update(
                "UPDATE tw_h5_inbox_message SET is_read = 1 WHERE user_id = ? AND id = ?",
                user.getId(), messageId
            );
        } else {
            updated = jdbcTemplate.update(
                "UPDATE tw_h5_inbox_message SET is_read = 1 WHERE user_id = ? AND is_read = 0",
                user.getId()
            );
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("updated", updated);
        return out;
    }

    /**
     * 写入一条幂等站内消息（同一 userId + bizKey 不重复入库）。
     */
    public boolean pushInboxMessage(
            Long userId,
            String msgType,
            String bizKey,
            String title,
            String body,
            String targetRecId) {
        if (userId == null || userId <= 0 || trim(bizKey).isEmpty() || trim(title).isEmpty()) {
            return false;
        }
        ensureTables();
        int inserted = jdbcTemplate.update(
            "INSERT IGNORE INTO tw_h5_inbox_message (user_id, msg_type, biz_key, title, body, target_rec_id) "
                + "VALUES (?, ?, ?, ?, ?, ?)",
            userId,
            trim(msgType).isEmpty() ? "recommend" : trim(msgType),
            trim(bizKey),
            trim(title),
            trim(body),
            trim(targetRecId).isEmpty() ? null : trim(targetRecId)
        );
        return inserted > 0;
    }

    /**
     * 定时扫描用户收藏的临场盘口异动与完场结算结果，自动生成站内提醒（每 5 分钟一次）。
     */
    @Scheduled(fixedDelay = 300000L, initialDelay = 60000L)
    public int scanFavoriteAlerts() {
        try {
            ensureTables();
            int created = 0;
            List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT f.id AS fav_id, f.user_id, f.recommendation_id, f.last_handicap, f.last_odds, "
                    + "r.league_name, r.home_team, r.guest_team, r.market, r.direction, "
                    + "r.handicap, r.odds, r.result_status, r.final_home_score, r.final_guest_score "
                    + "FROM tw_h5_favorite f "
                    + "JOIN football_ai_recommend_record r ON CAST(r.id AS CHAR) = f.recommendation_id "
                    + "WHERE f.created_at >= DATE_SUB(NOW(), INTERVAL 7 DAY) "
                    + "ORDER BY f.id DESC LIMIT 500"
            );
            for (Map<String, Object> row : rows) {
                Long favId = ((Number) row.get("fav_id")).longValue();
                Long userId = ((Number) row.get("user_id")).longValue();
                String recId = String.valueOf(row.get("recommendation_id"));
                String matchTitle = trim(row.get("home_team")) + " vs " + trim(row.get("guest_team"));
                String league = trim(row.get("league_name"));
                int status = row.get("result_status") == null ? 0 : ((Number) row.get("result_status")).intValue();

                // 1. 完场命中 / 结算提醒
                if (status >= 1 && status <= 5) {
                    String score = (row.get("final_home_score") != null && row.get("final_guest_score") != null)
                        ? row.get("final_home_score") + "-" + row.get("final_guest_score")
                        : "完场";
                    boolean isWin = (status == 1 || status == 4);
                    String title = isWin
                        ? "赛事命中结算提醒 · " + matchTitle
                        : "完场结算提醒 · " + matchTitle;
                    String body = String.format(
                        "%s %s（比分 %s）已结算为%s，点击查看复盘。",
                        league, matchTitle, score, statusLabel(status)
                    );
                    if (pushInboxMessage(userId, "recommend", "settled:" + recId, title, body, recId)) {
                        created++;
                    }
                    continue;
                }

                // 2. 赛前临场变盘 / 赔率异动提醒
                BigDecimal oldLine = toBigDecimal(row.get("last_handicap"));
                BigDecimal newLine = toBigDecimal(row.get("handicap"));
                BigDecimal oldOdds = toBigDecimal(row.get("last_odds"));
                BigDecimal newOdds = toBigDecimal(row.get("odds"));

                boolean lineChanged = oldLine != null && newLine != null
                    && oldLine.subtract(newLine).abs().compareTo(new BigDecimal("0.01")) > 0;
                boolean oddsChanged = oldOdds != null && newOdds != null
                    && oldOdds.subtract(newOdds).abs().compareTo(ODDS_SHIFT_THRESHOLD) >= 0;

                if (lineChanged || oddsChanged) {
                    String bizKey = "shift:" + recId + ":" + newLine + ":" + newOdds;
                    String title = "临场变盘提醒 · " + matchTitle;
                    String body = String.format(
                        "%s %s 盘口/赔率出现显著异动（盘口 %s -> %s，赔率 %s -> %s），建议立即查看最新拆解。",
                        league, matchTitle,
                        oldLine == null ? "-" : oldLine.stripTrailingZeros().toPlainString(),
                        newLine == null ? "-" : newLine.stripTrailingZeros().toPlainString(),
                        oldOdds == null ? "-" : oldOdds.stripTrailingZeros().toPlainString(),
                        newOdds == null ? "-" : newOdds.stripTrailingZeros().toPlainString()
                    );
                    if (pushInboxMessage(userId, "recommend", bizKey, title, body, recId)) {
                        created++;
                    }
                    jdbcTemplate.update(
                        "UPDATE tw_h5_favorite SET last_handicap = ?, last_odds = ? WHERE id = ?",
                        newLine, newOdds, favId
                    );
                }
            }
            return created;
        } catch (Exception ex) {
            log.debug("扫描收藏变盘/结算提醒异常: {}", ex.getMessage());
            return 0;
        }
    }

    private BigDecimal[] queryRecBaseline(String recId) {
        try {
            List<BigDecimal[]> rows;
            if (recId != null && recId.matches("^\\d+$")) {
                rows = jdbcTemplate.query(
                    "SELECT handicap, odds FROM football_ai_recommend_record WHERE id = ? LIMIT 1",
                    (rs, rowNum) -> new BigDecimal[] { rs.getBigDecimal("handicap"), rs.getBigDecimal("odds") },
                    Long.parseLong(recId)
                );
            } else {
                rows = jdbcTemplate.query(
                    "SELECT handicap, odds FROM football_ai_recommend_record WHERE match_id = ? ORDER BY is_latest DESC, id DESC LIMIT 1",
                    (rs, rowNum) -> new BigDecimal[] { rs.getBigDecimal("handicap"), rs.getBigDecimal("odds") },
                    recId
                );
            }
            if (!rows.isEmpty()) {
                return rows.get(0);
            }
        } catch (Exception ignored) {
        }
        return new BigDecimal[] { null, null };
    }

    private Map<String, Object> mapInboxRow(java.sql.ResultSet rs, int rowNum) throws java.sql.SQLException {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", rs.getLong("id"));
        item.put("type", rs.getString("msg_type"));
        item.put("title", rs.getString("title"));
        item.put("body", rs.getString("body"));
        item.put("targetRecId", rs.getString("target_rec_id"));
        item.put("read", rs.getInt("is_read") == 1);
        item.put("time", formatTs(rs.getTimestamp("created_at")));
        return item;
    }

    private TianwenH5User requireUser(String token) {
        TianwenH5User user = userService.currentUser(token);
        if (user == null || user.getId() == null) {
            throw new ServiceException("请先登录", 401);
        }
        return user;
    }

    private static BigDecimal toBigDecimal(Object val) {
        if (val == null) return null;
        if (val instanceof BigDecimal) return (BigDecimal) val;
        try {
            return new BigDecimal(String.valueOf(val));
        } catch (Exception e) {
            return null;
        }
    }

    private static String trim(Object val) {
        return val == null ? "" : String.valueOf(val).trim();
    }

    private static String formatTs(Timestamp ts) {
        return ts == null ? "" : ts.toLocalDateTime().format(DT_FMT);
    }

    private static String statusLabel(int status) {
        return switch (status) {
            case 1 -> "全赢";
            case 2 -> "全输";
            case 3 -> "走水";
            case 4 -> "赢半";
            case 5 -> "输半";
            default -> "待结算";
        };
    }

    private static String statusType(int status) {
        return switch (status) {
            case 1, 4 -> "win";
            case 2, 5 -> "loss";
            case 3 -> "push";
            default -> "pending";
        };
    }
}
