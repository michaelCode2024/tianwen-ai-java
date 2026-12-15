package com.ruoyi.tianwen.service.impl;

import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.tianwen.domain.TianwenH5User;
import com.ruoyi.tianwen.mapper.TianwenH5UserMapper;
import com.ruoyi.tianwen.service.ITianwenUserService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 天问体育 U 钱包邀请返佣裂变服务。
 *
 * <p>核心能力：
 * 1. 基于用户 ID 生成可逆且短小的专属邀请码（TW + Base36）；
 * 2. 终身唯一绑定上下级关系，防自邀、防循环邀请、幂等写入；
 * 3. 仅在真实链上付费订单履约成功后按比例自动向邀请人 U 钱包入账 USDT 返佣（单订单严格幂等，不重复发佣）；
 * 4. 提供前端推广返佣中心所需的总览统计、返佣明细与受邀好友列表。
 */
@Service
public class TianwenReferralService {

    private static final Logger log = LoggerFactory.getLogger(TianwenReferralService.class);
    private static final long CODE_OFFSET = 10000L;
    private static final BigDecimal MIN_COMMISSION_USD = new BigDecimal("0.01");
    private static final DateTimeFormatter DT_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final AtomicBoolean schemaReady = new AtomicBoolean(false);

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TianwenH5UserMapper userMapper;

    @Autowired
    private ITianwenUserService userService;

    @Value("${tianwen.pay.referral-commission-rate:0.25}")
    private BigDecimal commissionRate = new BigDecimal("0.25");

    @Value("${tianwen.pay.referral-web-base-url:https://sports.kitspry.com}")
    private String webBaseUrl = "https://sports.kitspry.com";

    /**
     * 生成用户专属邀请码（如 userId=123 -> TW7Q3）。
     */
    public static String encodeInviteCode(Long userId) {
        if (userId == null || userId <= 0) {
            return "";
        }
        return "TW" + Long.toString(userId + CODE_OFFSET, 36).toUpperCase(Locale.ROOT);
    }

    /**
     * 解析邀请码得到邀请人用户 ID；支持 TW 前缀 Base36 码或纯数字 ID。
     */
    public static Long decodeInviteCode(String rawCode) {
        if (rawCode == null) {
            return null;
        }
        String code = rawCode.trim().toUpperCase(Locale.ROOT);
        if (code.isEmpty() || code.length() > 32) {
            return null;
        }
        try {
            if (code.startsWith("TW") && code.length() >= 3) {
                long decoded = Long.parseLong(code.substring(2), 36) - CODE_OFFSET;
                return decoded > 0 ? decoded : null;
            }
            if (code.chars().allMatch(Character::isDigit)) {
                long direct = Long.parseLong(code);
                return direct > 0 ? direct : null;
            }
        } catch (NumberFormatException ignored) {
            return null;
        }
        return null;
    }

    /**
     * 幂等确保邀请关系表与返佣明细表已创建。
     */
    public void ensureTables() {
        if (schemaReady.get()) {
            return;
        }
        synchronized (this) {
            if (schemaReady.get()) {
                return;
            }
            jdbcTemplate.execute(
                "CREATE TABLE IF NOT EXISTS tw_h5_referral ("
                    + "id BIGINT PRIMARY KEY AUTO_INCREMENT,"
                    + "inviter_user_id BIGINT NOT NULL,"
                    + "invitee_user_id BIGINT NOT NULL,"
                    + "invite_code VARCHAR(32) NOT NULL,"
                    + "source VARCHAR(32) NOT NULL DEFAULT 'h5',"
                    + "created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,"
                    + "UNIQUE KEY uk_tw_referral_invitee (invitee_user_id),"
                    + "KEY idx_tw_referral_inviter (inviter_user_id, created_at)"
                    + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4"
            );
            jdbcTemplate.execute(
                "CREATE TABLE IF NOT EXISTS tw_h5_referral_reward ("
                    + "id BIGINT PRIMARY KEY AUTO_INCREMENT,"
                    + "inviter_user_id BIGINT NOT NULL,"
                    + "invitee_user_id BIGINT NOT NULL,"
                    + "order_no VARCHAR(64) NOT NULL,"
                    + "order_type VARCHAR(32) NOT NULL,"
                    + "order_usd_amount DECIMAL(12,2) NOT NULL DEFAULT 0.00,"
                    + "commission_rate DECIMAL(6,4) NOT NULL DEFAULT 0.2500,"
                    + "commission_usd DECIMAL(12,2) NOT NULL DEFAULT 0.00,"
                    + "status VARCHAR(20) NOT NULL DEFAULT 'CREDITED',"
                    + "created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,"
                    + "UNIQUE KEY uk_tw_referral_order (order_no),"
                    + "KEY idx_tw_referral_reward_inviter (inviter_user_id, created_at)"
                    + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4"
            );
            schemaReady.set(true);
        }
    }

    /**
     * 绑定当前登录用户的邀请人（终身一次，防自邀、防循环）。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> bindByToken(String token, String rawInviteCode, String source) {
        TianwenH5User current = requireUser(token);
        return bindInviter(current.getId(), rawInviteCode, source);
    }

    /**
     * 为指定用户绑定邀请人。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> bindInviter(Long inviteeUserId, String rawInviteCode, String source) {
        ensureTables();
        Map<String, Object> res = new LinkedHashMap<>();
        if (inviteeUserId == null || inviteeUserId <= 0) {
            throw new ServiceException("用户信息无效", 401);
        }
        Long inviterId = decodeInviteCode(rawInviteCode);
        if (inviterId == null) {
            throw new ServiceException("邀请码格式无效", 400);
        }
        if (inviterId.equals(inviteeUserId)) {
            throw new ServiceException("不能绑定自己的邀请码", 400);
        }

        // 检查是否已绑定过邀请人
        Long existingInviter = queryInviterId(inviteeUserId);
        if (existingInviter != null) {
            res.put("bound", false);
            res.put("alreadyBound", true);
            res.put("inviterCode", encodeInviteCode(existingInviter));
            res.put("message", "当前账号已绑定邀请人");
            return res;
        }

        // 校验邀请人存在
        TianwenH5User inviter = userMapper.selectById(inviterId);
        if (inviter == null) {
            throw new ServiceException("邀请码对应的用户不存在", 404);
        }

        // 防循环邀请（A 不能反向绑定自己已邀请的下级 B）
        Long inviterSuperior = queryInviterId(inviterId);
        if (inviteeUserId.equals(inviterSuperior)) {
            throw new ServiceException("不能绑定您已邀请的好友作为邀请人", 400);
        }

        String normalizedCode = encodeInviteCode(inviterId);
        String safeSource = normalizeSource(source);
        int inserted = jdbcTemplate.update(
            "INSERT IGNORE INTO tw_h5_referral (inviter_user_id, invitee_user_id, invite_code, source) VALUES (?, ?, ?, ?)",
            inviterId, inviteeUserId, normalizedCode, safeSource
        );
        res.put("bound", inserted > 0);
        res.put("alreadyBound", inserted == 0);
        res.put("inviterCode", normalizedCode);
        res.put("message", inserted > 0 ? "邀请码绑定成功" : "当前账号已绑定邀请人");
        return res;
    }

    /**
     * 在真实链上付费订单履约成功后发放返佣至邀请人 U 钱包（按 orderNo 严格幂等）。
     *
     * @return 实际入账的返佣金额；无邀请人或已发放过则返回 0
     */
    @Transactional(rollbackFor = Exception.class)
    public BigDecimal grantCommissionOnOrderPaid(
            Long buyerUserId,
            String orderNo,
            String orderType,
            BigDecimal paidUsdAmount) {
        if (buyerUserId == null || orderNo == null || orderNo.trim().isEmpty()) {
            return BigDecimal.ZERO;
        }
        if (paidUsdAmount == null || paidUsdAmount.compareTo(BigDecimal.ZERO) <= 0) {
            return BigDecimal.ZERO;
        }
        BigDecimal rate = effectiveCommissionRate();
        if (rate.compareTo(BigDecimal.ZERO) <= 0) {
            return BigDecimal.ZERO;
        }
        try {
            ensureTables();
            Long inviterId = queryInviterId(buyerUserId);
            if (inviterId == null || inviterId.equals(buyerUserId)) {
                return BigDecimal.ZERO;
            }
            BigDecimal commission = paidUsdAmount.multiply(rate).setScale(2, RoundingMode.HALF_UP);
            if (commission.compareTo(MIN_COMMISSION_USD) < 0) {
                return BigDecimal.ZERO;
            }

            String safeOrderNo = orderNo.trim();
            String safeOrderType = (orderType == null || orderType.trim().isEmpty()) ? "member" : orderType.trim();
            int inserted = jdbcTemplate.update(
                "INSERT IGNORE INTO tw_h5_referral_reward "
                    + "(inviter_user_id, invitee_user_id, order_no, order_type, order_usd_amount, commission_rate, commission_usd, status) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, 'CREDITED')",
                inviterId,
                buyerUserId,
                safeOrderNo,
                safeOrderType,
                paidUsdAmount.setScale(2, RoundingMode.HALF_UP),
                rate,
                commission
            );
            if (inserted <= 0) {
                return BigDecimal.ZERO;
            }

            userMapper.addBalance(inviterId, commission);
            TianwenH5User freshInviter = userMapper.selectById(inviterId);
            recordAccountLogQuietly(
                inviterId,
                commission,
                freshInviter,
                "邀请好友返佣:" + rate.multiply(new BigDecimal("100")).stripTrailingZeros().toPlainString() + "%(" + safeOrderNo + ")"
            );
            log.info(
                "邀请返佣入账成功: inviter={}, buyer={}, orderNo={}, paidUsd={}, commissionUsd={}",
                inviterId, buyerUserId, safeOrderNo, paidUsdAmount, commission
            );
            return commission;
        } catch (Exception ex) {
            log.warn("邀请返佣结算异常(已隔离不影响主订单): buyer={}, orderNo={}, err={}", buyerUserId, orderNo, ex.getMessage());
            return BigDecimal.ZERO;
        }
    }

    /**
     * 获取当前登录用户的推广返佣中心总览、最近返佣明细与受邀好友列表。
     */
    public Map<String, Object> getSummary(String token) {
        TianwenH5User user = requireUser(token);
        ensureTables();
        Long userId = user.getId();
        String inviteCode = encodeInviteCode(userId);
        String baseUrl = (webBaseUrl == null || webBaseUrl.trim().isEmpty())
            ? "https://sports.kitspry.com"
            : webBaseUrl.trim().replaceAll("/+$", "");
        String inviteUrl = baseUrl + "/?ref=" + inviteCode;
        BigDecimal rate = effectiveCommissionRate();

        Integer invitedCount = jdbcTemplate.queryForObject(
            "SELECT COUNT(1) FROM tw_h5_referral WHERE inviter_user_id = ?",
            Integer.class,
            userId
        );
        Integer paidInviteeCount = jdbcTemplate.queryForObject(
            "SELECT COUNT(DISTINCT invitee_user_id) FROM tw_h5_referral_reward WHERE inviter_user_id = ?",
            Integer.class,
            userId
        );
        BigDecimal totalCommission = jdbcTemplate.queryForObject(
            "SELECT COALESCE(SUM(commission_usd), 0) FROM tw_h5_referral_reward WHERE inviter_user_id = ?",
            BigDecimal.class,
            userId
        );
        Long myInviterId = queryInviterId(userId);

        List<Map<String, Object>> recentRewards = jdbcTemplate.query(
            "SELECT r.order_no, r.order_type, r.order_usd_amount, r.commission_rate, r.commission_usd, r.created_at, "
                + "u.nickname, u.phone "
                + "FROM tw_h5_referral_reward r "
                + "LEFT JOIN tw_h5_user u ON u.id = r.invitee_user_id "
                + "WHERE r.inviter_user_id = ? ORDER BY r.id DESC LIMIT 20",
            (rs, rowNum) -> {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("orderNo", rs.getString("order_no"));
                item.put("orderType", rs.getString("order_type"));
                item.put("orderUsdAmount", rs.getBigDecimal("order_usd_amount"));
                item.put("commissionRate", rs.getBigDecimal("commission_rate"));
                item.put("commissionUsd", rs.getBigDecimal("commission_usd"));
                item.put("inviteeLabel", maskUserLabel(rs.getString("nickname"), rs.getString("phone")));
                item.put("createdAt", formatTimestamp(rs.getTimestamp("created_at")));
                return item;
            },
            userId
        );

        List<Map<String, Object>> recentInvitees = jdbcTemplate.query(
            "SELECT ref.invitee_user_id, ref.source, ref.created_at, u.nickname, u.phone, "
                + "COALESCE((SELECT SUM(rw.commission_usd) FROM tw_h5_referral_reward rw "
                + "WHERE rw.inviter_user_id = ref.inviter_user_id AND rw.invitee_user_id = ref.invitee_user_id), 0) AS contributed_usd "
                + "FROM tw_h5_referral ref "
                + "LEFT JOIN tw_h5_user u ON u.id = ref.invitee_user_id "
                + "WHERE ref.inviter_user_id = ? ORDER BY ref.id DESC LIMIT 20",
            (rs, rowNum) -> {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("inviteeLabel", maskUserLabel(rs.getString("nickname"), rs.getString("phone")));
                item.put("source", rs.getString("source"));
                item.put("contributedUsd", rs.getBigDecimal("contributed_usd"));
                item.put("createdAt", formatTimestamp(rs.getTimestamp("created_at")));
                return item;
            },
            userId
        );

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("inviteCode", inviteCode);
        out.put("inviteUrl", inviteUrl);
        out.put("commissionRate", rate);
        out.put("commissionPercent", rate.multiply(new BigDecimal("100")).setScale(0, RoundingMode.HALF_UP).intValue());
        out.put("invitedCount", invitedCount == null ? 0 : invitedCount);
        out.put("paidInviteeCount", paidInviteeCount == null ? 0 : paidInviteeCount);
        out.put("totalCommissionUsd", (totalCommission == null ? BigDecimal.ZERO : totalCommission).setScale(2, RoundingMode.HALF_UP));
        out.put("walletBalance", (user.getBalance() == null ? BigDecimal.ZERO : user.getBalance()).setScale(2, RoundingMode.HALF_UP));
        out.put("inviterBound", myInviterId != null);
        out.put("inviterCode", myInviterId == null ? "" : encodeInviteCode(myInviterId));
        out.put("recentRewards", recentRewards);
        out.put("recentInvitees", recentInvitees);
        return out;
    }

    private Long queryInviterId(Long inviteeUserId) {
        List<Long> ids = jdbcTemplate.query(
            "SELECT inviter_user_id FROM tw_h5_referral WHERE invitee_user_id = ? LIMIT 1",
            (rs, rowNum) -> rs.getLong(1),
            inviteeUserId
        );
        return ids.isEmpty() ? null : ids.get(0);
    }

    private TianwenH5User requireUser(String token) {
        TianwenH5User user = userService.getUserByToken(token);
        if (user == null || user.getId() == null) {
            throw new ServiceException("请先登录", 401);
        }
        return user;
    }

    private BigDecimal effectiveCommissionRate() {
        if (commissionRate == null) {
            return new BigDecimal("0.25");
        }
        if (commissionRate.compareTo(BigDecimal.ZERO) < 0) {
            return BigDecimal.ZERO;
        }
        if (commissionRate.compareTo(new BigDecimal("0.60")) > 0) {
            return new BigDecimal("0.60");
        }
        return commissionRate;
    }

    private String normalizeSource(String raw) {
        String s = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        if (s.isEmpty() || s.length() > 32) {
            return "h5";
        }
        return s;
    }

    private String maskUserLabel(String nickname, String phone) {
        if (nickname != null && !nickname.trim().isEmpty()) {
            String n = nickname.trim();
            return n.length() <= 2 ? n.charAt(0) + "*" : n.substring(0, 2) + "***";
        }
        if (phone != null && !phone.trim().isEmpty()) {
            String p = phone.trim();
            if (p.contains("@")) {
                int at = p.indexOf('@');
                String head = p.substring(0, Math.min(2, at));
                return head + "***" + p.substring(at);
            }
            if (p.length() >= 7) {
                return p.substring(0, 3) + "****" + p.substring(p.length() - 4);
            }
            return p;
        }
        return "好友";
    }

    private String formatTimestamp(Timestamp ts) {
        if (ts == null) {
            return "";
        }
        LocalDateTime ldt = ts.toLocalDateTime();
        return ldt.format(DT_FMT);
    }

    private void recordAccountLogQuietly(Long userId, BigDecimal delta, TianwenH5User freshUser, String remark) {
        try {
            BigDecimal bal = (freshUser == null || freshUser.getBalance() == null) ? BigDecimal.ZERO : freshUser.getBalance();
            int fv = (freshUser == null || freshUser.getFreeViewsRemaining() == null) ? 0 : freshUser.getFreeViewsRemaining();
            jdbcTemplate.update(
                "INSERT INTO tw_h5_account_log(user_id, balance_delta, free_views_delta, balance_after, free_views_after, remark, operator) "
                    + "VALUES (?, ?, 0, ?, ?, ?, 'system_referral')",
                userId, delta, bal, fv, remark
            );
        } catch (Exception ex) {
            log.debug("记录返佣账户流水失败: userId={}, err={}", userId, ex.getMessage());
        }
    }
}
