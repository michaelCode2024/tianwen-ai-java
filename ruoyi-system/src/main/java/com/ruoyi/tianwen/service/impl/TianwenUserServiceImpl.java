package com.ruoyi.tianwen.service.impl;

import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.tianwen.config.TianwenAiProperties;
import com.ruoyi.tianwen.domain.TianwenCheckin;
import com.ruoyi.tianwen.domain.TianwenH5Session;
import com.ruoyi.tianwen.domain.TianwenH5User;
import com.ruoyi.tianwen.domain.TianwenVipLevel;
import com.ruoyi.tianwen.mapper.TianwenCheckinMapper;
import com.ruoyi.tianwen.mapper.TianwenH5UserMapper;
import com.ruoyi.tianwen.mapper.TianwenSessionMapper;
import com.ruoyi.tianwen.mapper.TianwenUnlockMapper;
import com.ruoyi.tianwen.service.ITianwenUserService;
import com.ruoyi.tianwen.util.TianwenPasswordUtil;
import com.ruoyi.tianwen.util.TianwenTokenUtil;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TianwenUserServiceImpl implements ITianwenUserService {

    private static final Pattern PHONE =
            Pattern.compile("^1[3-9]\\d{9}$|^\\+?[1-9]\\d{7,14}$");

    /**
     * 新注册用户统一使用 BCrypt。
     * BCrypt 自带随机 salt，因此 tw_h5_user.salt 对新用户保存空字符串即可。
     */
    private static final BCryptPasswordEncoder PASSWORD_ENCODER =
            new BCryptPasswordEncoder();

    /**
     * 同一 token 在首页 -> 详情 -> 解锁的短时间内会被重复校验。
     * 30 秒缓存可以避免每个接口都查询 tw_h5_session + tw_h5_user。
     */
    private static final long USER_CACHE_MILLIS = 30_000L;

    private final Map<String, CachedUser> userCache =
            new ConcurrentHashMap<>();
    private final TianwenAiProperties properties;
    private final TianwenH5UserMapper userMapper;
    private final TianwenSessionMapper sessionMapper;
    private final TianwenUnlockMapper unlockMapper;
    private final TianwenCheckinMapper checkinMapper;
    private final JdbcTemplate jdbcTemplate;
    private final TianwenOpsAlertService opsAlertService;
    private volatile boolean phoneColumnChecked = false;

    public TianwenUserServiceImpl(
            TianwenAiProperties properties,
            TianwenH5UserMapper userMapper,
            TianwenSessionMapper sessionMapper,
            TianwenUnlockMapper unlockMapper,
            TianwenCheckinMapper checkinMapper,
            JdbcTemplate jdbcTemplate) {
        this(properties, userMapper, sessionMapper, unlockMapper, checkinMapper, jdbcTemplate, null);
    }

    /**
     * Spring 注入构造函数，支持可选的 Telegram 运营通知服务。
     */
    @Autowired
    public TianwenUserServiceImpl(
            TianwenAiProperties properties,
            TianwenH5UserMapper userMapper,
            TianwenSessionMapper sessionMapper,
            TianwenUnlockMapper unlockMapper,
            TianwenCheckinMapper checkinMapper,
            JdbcTemplate jdbcTemplate,
            TianwenOpsAlertService opsAlertService) {
        this.properties = properties;
        this.userMapper = userMapper;
        this.sessionMapper = sessionMapper;
        this.unlockMapper = unlockMapper;
        this.checkinMapper = checkinMapper;
        this.jdbcTemplate = jdbcTemplate;
        this.opsAlertService = opsAlertService;
    }

    /** 幂等补齐 tw_h5_user.phone 宽度及 nickname/avatar 字段，避免旧库缺失列导致查询报错。 */
    @jakarta.annotation.PostConstruct
    private void ensurePhoneColumnWidth() {
        if (phoneColumnChecked) {
            return;
        }
        synchronized (this) {
            if (phoneColumnChecked) {
                return;
            }
            try {
                Integer maxLen = jdbcTemplate.queryForObject(
                        "SELECT CHARACTER_MAXIMUM_LENGTH FROM information_schema.COLUMNS "
                                + "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'tw_h5_user' AND COLUMN_NAME = 'phone'",
                        Integer.class);
                if (maxLen != null && maxLen < 128) {
                    jdbcTemplate.execute("ALTER TABLE tw_h5_user MODIFY COLUMN phone VARCHAR(128) NOT NULL");
                }
                Integer nickCnt = jdbcTemplate.queryForObject(
                        "SELECT COUNT(1) FROM information_schema.COLUMNS "
                                + "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'tw_h5_user' AND COLUMN_NAME = 'nickname'",
                        Integer.class);
                if (nickCnt != null && nickCnt == 0) {
                    jdbcTemplate.execute("ALTER TABLE tw_h5_user ADD COLUMN nickname VARCHAR(128) NOT NULL DEFAULT '' AFTER phone");
                }
                Integer avatarCnt = jdbcTemplate.queryForObject(
                        "SELECT COUNT(1) FROM information_schema.COLUMNS "
                                + "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'tw_h5_user' AND COLUMN_NAME = 'avatar'",
                        Integer.class);
                if (avatarCnt != null && avatarCnt == 0) {
                    jdbcTemplate.execute("ALTER TABLE tw_h5_user ADD COLUMN avatar VARCHAR(512) NOT NULL DEFAULT '' AFTER nickname");
                }
                Integer pointsCnt = jdbcTemplate.queryForObject(
                        "SELECT COUNT(1) FROM information_schema.COLUMNS "
                                + "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'tw_h5_user' AND COLUMN_NAME = 'deduct_points'",
                        Integer.class);
                if (pointsCnt != null && pointsCnt == 0) {
                    jdbcTemplate.execute("ALTER TABLE tw_h5_user ADD COLUMN deduct_points INT NOT NULL DEFAULT 0 AFTER free_views_remaining");
                }
                Integer autoPwdCnt = jdbcTemplate.queryForObject(
                        "SELECT COUNT(1) FROM information_schema.COLUMNS "
                                + "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'tw_h5_user' AND COLUMN_NAME = 'password_auto_generated'",
                        Integer.class);
                if (autoPwdCnt != null && autoPwdCnt == 0) {
                    jdbcTemplate.execute("ALTER TABLE tw_h5_user ADD COLUMN password_auto_generated TINYINT(1) NOT NULL DEFAULT 0 AFTER salt");
                }
                Integer promo7dCnt = jdbcTemplate.queryForObject(
                        "SELECT COUNT(1) FROM information_schema.COLUMNS "
                                + "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'tw_h5_user' AND COLUMN_NAME = 'promo_202612_7d'",
                        Integer.class);
                if (promo7dCnt != null && promo7dCnt == 0) {
                    jdbcTemplate.execute("ALTER TABLE tw_h5_user ADD COLUMN promo_202612_7d TINYINT(1) NOT NULL DEFAULT 0");
                }
                Integer statusCnt = jdbcTemplate.queryForObject(
                        "SELECT COUNT(1) FROM information_schema.COLUMNS "
                                + "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'tw_h5_user' AND COLUMN_NAME = 'status'",
                        Integer.class);
                if (statusCnt != null && statusCnt == 0) {
                    jdbcTemplate.execute("ALTER TABLE tw_h5_user ADD COLUMN status TINYINT(1) NOT NULL DEFAULT 0 AFTER vip_expire_at");
                }
                // 2026-12 年末活动：存量用户幂等补足 7 天全站免解锁直看体验 VIP（新老用户同享）
                jdbcTemplate.execute(
                        "UPDATE tw_h5_user SET vip_level = 3, "
                                + "vip_start_at = COALESCE(vip_start_at, NOW()), "
                                + "vip_expire_at = GREATEST(COALESCE(vip_expire_at, NOW()), DATE_ADD(NOW(), INTERVAL 7 DAY)), "
                                + "promo_202612_7d = 1 "
                                + "WHERE promo_202612_7d = 0");
                Integer orderTableCnt = jdbcTemplate.queryForObject(
                        "SELECT COUNT(1) FROM information_schema.TABLES "
                                + "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'tw_h5_pay_order'",
                        Integer.class);
                if (orderTableCnt != null && orderTableCnt > 0) {
                    Integer orderPtsCnt = jdbcTemplate.queryForObject(
                            "SELECT COUNT(1) FROM information_schema.COLUMNS "
                                    + "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'tw_h5_pay_order' AND COLUMN_NAME = 'deduct_points'",
                            Integer.class);
                    if (orderPtsCnt != null && orderPtsCnt == 0) {
                        jdbcTemplate.execute("ALTER TABLE tw_h5_pay_order ADD COLUMN deduct_points INT NOT NULL DEFAULT 0 AFTER cny_amount");
                    }
                    Integer orderUsdCnt = jdbcTemplate.queryForObject(
                            "SELECT COUNT(1) FROM information_schema.COLUMNS "
                                    + "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'tw_h5_pay_order' AND COLUMN_NAME = 'deduct_usd'",
                            Integer.class);
                    if (orderUsdCnt != null && orderUsdCnt == 0) {
                        jdbcTemplate.execute("ALTER TABLE tw_h5_pay_order ADD COLUMN deduct_usd DECIMAL(10,2) NOT NULL DEFAULT 0.00 AFTER deduct_points");
                    }
                }
            } catch (Exception ignored) {
            }
            phoneColumnChecked = true;
        }
    }

    @Override
    @Transactional
    public Map<String, Object> loginOrRegisterByGoogle(String email) {
        return loginOrRegisterByGoogle(email, "", "");
    }

    /** 仅当 Google 邮箱对应账号已存在时签发登录态，未注册时不自动建号。 */
    @Override
    @Transactional
    public Map<String, Object> loginExistingByGoogle(String email, String nickname, String avatar) {
        String cleanEmail = email == null ? "" : email.trim().toLowerCase();
        if (cleanEmail.isEmpty() || !cleanEmail.contains("@") || cleanEmail.length() > 120) {
            return null;
        }
        TianwenH5User existing = userMapper.selectByPhone(cleanEmail);
        if (existing == null) {
            return null;
        }
        String cleanNick = trimToEmpty(nickname);
        if (cleanNick.length() > 120) {
            cleanNick = cleanNick.substring(0, 120);
        }
        String cleanAvatar = trimToEmpty(avatar);
        if (cleanAvatar.length() > 500) {
            cleanAvatar = cleanAvatar.substring(0, 500);
        }
        String nextNick = cleanNick.isEmpty() ? trimToEmpty(existing.getNickname()) : cleanNick;
        String nextAvatar = cleanAvatar.isEmpty() ? trimToEmpty(existing.getAvatar()) : cleanAvatar;
        if (!nextNick.equals(trimToEmpty(existing.getNickname()))
                || !nextAvatar.equals(trimToEmpty(existing.getAvatar()))) {
            userMapper.updateProfile(existing.getId(), nextNick, nextAvatar);
            existing.setNickname(nextNick);
            existing.setAvatar(nextAvatar);
            evictUserCacheById(existing.getId());
        }
        return authResult("登录成功", existing);
    }

    /** 通过 Google 邮箱登录或自动注册，并按需刷新最新的 Google 昵称与头像。 */
    @Override
    @Transactional
    public Map<String, Object> loginOrRegisterByGoogle(String email, String nickname, String avatar) {
        String cleanEmail = email == null ? "" : email.trim().toLowerCase();
        if (cleanEmail.isEmpty() || !cleanEmail.contains("@") || cleanEmail.length() > 120) {
            throw new ServiceException("Google 账号邮箱无效");
        }
        String cleanNick = trimToEmpty(nickname);
        if (cleanNick.length() > 120) {
            cleanNick = cleanNick.substring(0, 120);
        }
        String cleanAvatar = trimToEmpty(avatar);
        if (cleanAvatar.length() > 500) {
            cleanAvatar = cleanAvatar.substring(0, 500);
        }
        ensurePhoneColumnWidth();
        TianwenH5User existing = userMapper.selectByPhone(cleanEmail);
        if (existing != null) {
            String nextNick = cleanNick.isEmpty() ? trimToEmpty(existing.getNickname()) : cleanNick;
            String nextAvatar = cleanAvatar.isEmpty() ? trimToEmpty(existing.getAvatar()) : cleanAvatar;
            if (!nextNick.equals(trimToEmpty(existing.getNickname()))
                    || !nextAvatar.equals(trimToEmpty(existing.getAvatar()))) {
                userMapper.updateProfile(existing.getId(), nextNick, nextAvatar);
                existing.setNickname(nextNick);
                existing.setAvatar(nextAvatar);
                evictUserCacheById(existing.getId());
            }
            return authResult("登录成功", existing);
        }
        TianwenH5User user = new TianwenH5User();
        user.setPhone(cleanEmail);
        user.setNickname(cleanNick);
        user.setAvatar(cleanAvatar);
        user.setPasswordHash(PASSWORD_ENCODER.encode(UUID.randomUUID().toString()));
        user.setSalt("");
        user.setPasswordAutoGenerated(1);
        user.setBalance(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP));
        user.setFreeViewsRemaining(properties.getFreeViewCount());
        user.setDeductPoints(0);
        // 年末活动（至 2026-12-31）：新注册用户赠送 7 天全站免解锁直看体验 VIP
        LocalDateTime trialStart = LocalDateTime.now();
        user.setVipLevel(3);
        user.setVipStartAt(trialStart);
        user.setVipExpireAt(trialStart.plusDays(7));
        try {
            userMapper.insert(user);
        } catch (DuplicateKeyException e) {
            TianwenH5User raced = userMapper.selectByPhone(cleanEmail);
            if (raced != null) {
                return authResult("登录成功", raced);
            }
            throw e;
        }
        if (opsAlertService != null) {
            opsAlertService.notifyUserRegistered(user, "Google SSO");
        }
        return authResult("注册成功", user);
    }

    @Override
    @Transactional
    public Map<String, Object> register(String phone, String password) {
        phone = normalizePhone(phone);
        password = password == null ? "" : password;

        if (!PHONE.matcher(phone).matches()) {
            throw new ServiceException("手机号格式不正确");
        }
        if (password.length() < 6) {
            throw new ServiceException("密码至少6位");
        }
        if (userMapper.selectByPhone(phone) != null) {
            throw new ServiceException("手机号已注册，请直接登录");
        }

        TianwenH5User user = new TianwenH5User();
        user.setPhone(phone);

        // 新注册用户直接使用 BCrypt。
        user.setPasswordHash(PASSWORD_ENCODER.encode(password));

        // BCrypt 的 salt 已包含在 password_hash 内。
        // 如果数据库 salt 是 NOT NULL，这里保存空字符串。
        user.setSalt("");
        user.setPasswordAutoGenerated(0);

        user.setBalance(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP));
        user.setFreeViewsRemaining(properties.getFreeViewCount());
        user.setDeductPoints(0);
        // 年末活动（至 2026-12-31）：新注册用户赠送 7 天全站免解锁直看体验 VIP
        LocalDateTime trialStart = LocalDateTime.now();
        user.setVipLevel(3);
        user.setVipStartAt(trialStart);
        user.setVipExpireAt(trialStart.plusDays(7));

        try {
            userMapper.insert(user);
        } catch (DuplicateKeyException e) {
            throw new ServiceException("手机号已注册，请直接登录");
        }

        if (opsAlertService != null) {
            opsAlertService.notifyUserRegistered(user, "手机号注册");
        }
        // useGeneratedKeys 已回填主键，不再额外 SELECT。
        return authResult("注册成功", user);
    }

    @Override
    @Transactional
    public Map<String, Object> login(String phone, String password) {
        phone = normalizePhone(phone);
        password = password == null ? "" : password;

        TianwenH5User user = userMapper.selectByPhone(phone);
        if (user == null) {
            throw new ServiceException("手机号或密码错误");
        }

        String storedHash = trimToEmpty(user.getPasswordHash());
        String salt = trimToEmpty(user.getSalt());

        if (storedHash.isEmpty()) {
            throw new ServiceException("手机号或密码错误");
        }

        boolean matched = false;
        boolean legacyPassword = false;

        /*
         * 新 Java 用户：
         * BCrypt hash 一般以 $2a$ / $2b$ / $2y$ 开头。
         */
        if (isBcryptHash(storedHash)) {
            try {
                matched = PASSWORD_ENCODER.matches(password, storedHash);
            } catch (Exception e) {
                matched = false;
            }
        } else {
            /*
             * 兼容之前 Python / 旧 Java PBKDF2 用户。
             * 这里继续使用项目现有 TianwenPasswordUtil。
             */
            legacyPassword = true;
            if (!salt.isEmpty()) {
                try {
                    matched = TianwenPasswordUtil.matches(
                            password,
                            storedHash,
                            salt
                    );
                } catch (Exception e) {
                    matched = false;
                }
            }
        }

        if (!matched) {
            throw new ServiceException("手机号或密码错误");
        }

        /*
         * 老 PBKDF2 用户登录成功后自动升级为 BCrypt。
         * 用户不需要重置密码。
         */
        if (legacyPassword) {
            String newHash = PASSWORD_ENCODER.encode(password);
            userMapper.updatePassword(user.getId(), newHash, "");
            user.setPasswordHash(newHash);
            user.setSalt("");
        }

        return authResult("登录成功", user);
    }

    private Map<String, Object> authResult(String msg, TianwenH5User user) {
        if (user != null && Integer.valueOf(1).equals(user.getStatus())) {
            throw new ServiceException("当前账号已被限制登录，请联系客服处理");
        }
        String token = TianwenTokenUtil.createToken();

        TianwenH5Session session = new TianwenH5Session();
        session.setToken(token);
        session.setUserId(user.getId());
        session.setExpiresAt(
                System.currentTimeMillis() / 1000
                        + properties.getSessionSeconds()
        );
        sessionMapper.insert(session);

        cacheUser(token, user);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put("msg", msg);
        out.put("token", token);
        out.put("user", publicUser(user));

        // 登录/注册首屏不需要签到明细，避免多查签到表。
        out.put("checkin", null);
        return out;
    }

    @Override
    public TianwenH5User currentUser(String bearerToken) {
        String token = cleanBearer(bearerToken);
        if (token.isEmpty()) {
            return null;
        }

        long now = System.currentTimeMillis();
        CachedUser cached = userCache.get(token);

        if (cached != null) {
            if (cached.expireAt > now) {
                return cached.user;
            }
            userCache.remove(token);
        }

        TianwenH5User user =
                sessionMapper.selectUserByToken(
                        token,
                        now / 1000
                );

        if (user != null) {
            if (Integer.valueOf(1).equals(user.getStatus())) {
                return null;
            }
            cacheUser(token, user);
        }

        return user;
    }

    @Override
    public Map<String, Object> me(String bearerToken) {
        TianwenH5User user = currentUser(bearerToken);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put("user", user == null ? null : publicUser(user));
        out.put(
                "checkin",
                user == null ? null : checkinStatus(user.getId())
        );
        return out;
    }

    @Override
    @Transactional
    public Map<String, Object> checkin(String bearerToken) {
        String token = cleanBearer(bearerToken);
        TianwenH5User user = requireUser(token);
        LocalDate today = LocalDate.now();

        TianwenCheckin existing =
                checkinMapper.selectByDate(user.getId(), today);

        if (existing != null) {
            return checkinResult("今日已签到", false, user);
        }

        TianwenCheckin latest =
                checkinMapper.selectLatestBefore(user.getId(), today);

        int streak =
                latest != null
                        && today.minusDays(1).equals(latest.getCheckinDate())
                        ? latest.getStreak() + 1
                        : 1;

        int pointsDelta = Math.max(1, properties.getCheckinRewardPoints());

        TianwenCheckin c = new TianwenCheckin();
        c.setUserId(user.getId());
        c.setCheckinDate(today);
        c.setStreak(streak);
        c.setRewardGranted(1);

        try {
            checkinMapper.insert(c);
        } catch (DuplicateKeyException e) {
            return checkinResult("今日已签到", false, user);
        }

        userMapper.addDeductPoints(user.getId(), pointsDelta);
        Integer currentPoints = user.getDeductPoints();
        user.setDeductPoints((currentPoints == null ? 0 : currentPoints) + pointsDelta);
        cacheUser(token, user);

        String msg = "签到成功，已获得 " + pointsDelta + " 抵扣积分";

        return checkinResult(msg, true, user);
    }

    private Map<String, Object> checkinResult(
            String msg,
            boolean reward,
            TianwenH5User user) {

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put("msg", msg);
        out.put("rewardGranted", reward);
        out.put("user", publicUser(user));
        out.put("checkin", checkinStatus(user.getId()));
        return out;
    }

    /**
     * V15 极速解锁。
     *
     * 解锁接口只负责：
     * 1. 校验 token（优先 JVM 缓存）
     * 2. INSERT IGNORE 解锁记录
     * 3. 免费解锁时原子扣减免费次数
     *
     * 不查推荐详情、不重新查用户、不先 SELECT 是否已解锁。
     */
    @Override
    @Transactional
    public Map<String, Object> unlock(
            String bearerToken,
            String recommendationId,
            String unlockType) {

        final long t0 = System.nanoTime();

        String token = cleanBearer(bearerToken);
        TianwenH5User user = requireUser(token);

        final long t1 = System.nanoTime();

        String recId =
                recommendationId == null
                        ? ""
                        : recommendationId.trim();

        if (recId.isEmpty()) {
            throw new ServiceException("recommendationId不能为空");
        }

        if (!recId.matches("^(\\d+|pm_(jiebao|nami)_[A-Za-z0-9_-]{1,48})$")) {
            throw new ServiceException("recommendationId格式错误");
        }

        String type =
                unlockType == null
                        || unlockType.trim().isEmpty()
                        ? "free"
                        : unlockType.trim();

        BigDecimal amount;

        if ("free".equals(type)) {
            amount = BigDecimal.ZERO;
        } else if ("paid".equals(type)) {
            if (!properties.isAllowManualPaidUnlock()) {
                throw new ServiceException(
                        "请先接入支付回调，确认支付后再创建付费解锁记录"
                );
            }
            amount = new BigDecimal(
                    properties.getPaidUnlockAmount()
            );
        } else {
            throw new ServiceException("unlockType错误");
        }

        /*
         * 唯一索引 + INSERT IGNORE：
         * 1 = 本次新解锁
         * 0 = 之前已经解锁
         *
         * 比“selectOne -> insert”少一次数据库往返。
         */
        int inserted = unlockMapper.insertIgnore(
                user.getId(),
                recId,
                type,
                amount
        );

        final long t2 = System.nanoTime();

        if (inserted == 0) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("code", 200);
            out.put("msg", "已解锁");
            out.put("unlocked", true);
            out.put("recommendationId", recId);
            out.put("user", publicUser(user));
            out.put(
                    "debugCostMs",
                    unlockCost(t0, t1, t2, t2)
            );
            return out;
        }

        if ("free".equals(type)) {
            /*
             * 先 INSERT，再扣次数。
             * 如果次数不足抛异常，Spring 事务会同时回滚 INSERT。
             */
            int affected =
                    userMapper.decrementFreeView(user.getId());

            if (affected <= 0) {
                throw new ServiceException(
                        "免费次数已用完，请付费解锁"
                );
            }

            Integer remain = user.getFreeViewsRemaining();
            user.setFreeViewsRemaining(
                    Math.max(
                            0,
                            remain == null ? 0 : remain - 1
                    )
            );
        }

        final long t3 = System.nanoTime();

        cacheUser(token, user);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put("msg", "解锁成功");
        out.put("unlocked", true);
        out.put("recommendationId", recId);
        out.put("user", publicUser(user));

        // 暂时保留，用于 Network Preview 精确判断后端耗时。
        out.put(
                "debugCostMs",
                unlockCost(t0, t1, t2, t3)
        );

        return out;
    }

    @Override
    public Map<String, Object> adminUsers(
            String q,
            int page,
            int pageSize) {

        page = Math.max(1, page);
        pageSize = Math.min(100, Math.max(1, pageSize));

        int offset = (page - 1) * pageSize;

        List<Map<String, Object>> items =
                userMapper.selectAdminList(
                        q,
                        offset,
                        pageSize
                );

        long total =
                userMapper.countAdminList(q);

        Map<String, Object> pagination =
                new LinkedHashMap<>();

        pagination.put("page", page);
        pagination.put("pageSize", pageSize);
        pagination.put("total", total);
        pagination.put(
                "hasMore",
                offset + items.size() < total
        );

        Map<String, Object> out =
                new LinkedHashMap<>();

        out.put("code", 200);
        out.put("items", items);
        out.put("pagination", pagination);

        return out;
    }

    @Override
    @Transactional
    public Map<String, Object> adminAdjust(
            Long userId,
            BigDecimal balanceDelta,
            Integer freeViewsDelta,
            String remark,
            String adminUsername) {

        TianwenH5User user =
                userMapper.selectById(userId);

        if (user == null) {
            throw new ServiceException("用户不存在");
        }

        BigDecimal bd =
                balanceDelta == null
                        ? BigDecimal.ZERO
                        : balanceDelta;

        int fd =
                freeViewsDelta == null
                        ? 0
                        : freeViewsDelta;

        if (bd.compareTo(BigDecimal.ZERO) == 0 && fd == 0) {
            throw new ServiceException(
                    "请输入加钱金额或免费次数"
            );
        }

        BigDecimal currentBalance =
                user.getBalance() == null
                        ? BigDecimal.ZERO
                        : user.getBalance();

        int currentFree =
                user.getFreeViewsRemaining() == null
                        ? 0
                        : user.getFreeViewsRemaining();

        BigDecimal balanceAfter =
                currentBalance
                        .add(bd)
                        .max(BigDecimal.ZERO)
                        .setScale(
                                2,
                                RoundingMode.HALF_UP
                        );

        int freeAfter =
                Math.max(0, currentFree + fd);

        userMapper.updateAsset(
                userId,
                balanceAfter,
                freeAfter
        );

        userMapper.insertAccountLog(
                userId,
                bd,
                fd,
                balanceAfter,
                freeAfter,
                remark,
                adminUsername
        );

        Map<String, Object> out =
                new LinkedHashMap<>();

        out.put("code", 200);
        out.put("msg", "调整成功");
        user.setBalance(balanceAfter);
        user.setFreeViewsRemaining(freeAfter);
        out.put("user", publicUser(user));

        return out;
    }

    private TianwenH5User requireUser(String bearerToken) {
        TianwenH5User user =
                currentUser(bearerToken);

        if (user == null) {
            throw new ServiceException(
                    "请先登录或登录已过期"
            );
        }

        return user;
    }

    private String cleanBearer(String value) {
        if (value == null) {
            return "";
        }

        String v = value.trim();

        if (v.regionMatches(
                true,
                0,
                "Bearer ",
                0,
                7)) {
            return v.substring(7).trim();
        }

        return v;
    }

    /**
     * 更新或首次设置用户独立登录密码；Google SSO 自动生成密码的用户首次设置免填原密码。
     *
     * @param bearerToken 用户登录凭证
     * @param oldPassword 原密码（非自动生成密码用户必填）
     * @param newPassword 新密码（6-64位）
     * @return 更新后的用户信息结果
     */
    @Override
    @Transactional
    public Map<String, Object> updatePassword(String bearerToken, String oldPassword, String newPassword) {
        TianwenH5User cachedUser = requireUser(cleanBearer(bearerToken));
        String nextPwd = newPassword == null ? "" : newPassword;
        if (nextPwd.length() < 6 || nextPwd.length() > 64) {
            throw new ServiceException("新密码长度需在 6 至 64 位之间");
        }
        TianwenH5User fresh = userMapper.selectById(cachedUser.getId());
        if (fresh == null) {
            throw new ServiceException("请先登录");
        }
        boolean autoGenerated = Integer.valueOf(1).equals(fresh.getPasswordAutoGenerated());
        if (!autoGenerated) {
            String oldPwd = oldPassword == null ? "" : oldPassword;
            String storedHash = trimToEmpty(fresh.getPasswordHash());
            String salt = trimToEmpty(fresh.getSalt());
            boolean matched = false;
            if (!storedHash.isEmpty()) {
                if (isBcryptHash(storedHash)) {
                    matched = PASSWORD_ENCODER.matches(oldPwd, storedHash);
                } else if (!salt.isEmpty()) {
                    matched = TianwenPasswordUtil.matches(oldPwd, storedHash, salt);
                }
            }
            if (!matched) {
                throw new ServiceException("当前密码不正确");
            }
        }
        String newHash = PASSWORD_ENCODER.encode(nextPwd);
        userMapper.updatePasswordAndClearAuto(fresh.getId(), newHash, "");
        fresh.setPasswordHash(newHash);
        fresh.setSalt("");
        fresh.setPasswordAutoGenerated(0);
        evictUserCacheById(fresh.getId());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put("msg", autoGenerated ? "独立密码设置成功" : "登录密码修改成功");
        out.put("user", publicUser(fresh));
        return out;
    }

    /**
     * 查询当前用户的已解锁赛事历史记录列表。
     *
     * @param bearerToken 用户登录凭证
     * @param limit 返回条数上限（1-100）
     * @return 已解锁历史记录集合
     */
    @Override
    public Map<String, Object> unlockedHistory(String bearerToken, int limit) {
        TianwenH5User user = requireUser(cleanBearer(bearerToken));
        int safeLimit = Math.min(Math.max(limit, 1), 100);
        List<Map<String, Object>> items = unlockMapper.selectUnlockedHistory(user.getId(), safeLimit);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put("items", items == null ? List.of() : items);
        return out;
    }

    @Override
    public void evictUserCacheById(Long userId) {
        if (userId == null) {
            return;
        }
        userCache.entrySet().removeIf(entry -> {
            CachedUser cu = entry.getValue();
            return cu != null && cu.user != null && userId.equals(cu.user.getId());
        });
    }

    @Override
    public Map<String, Object> buildPublicUser(TianwenH5User user) {
        return user == null ? null : publicUser(user);
    }

    private Map<String, Object> publicUser(TianwenH5User user) {
        Map<String, Object> m =
                new LinkedHashMap<>();

        m.put("id", user.getId());
        m.put("phone", user.getPhone());
        m.put("nickname", trimToEmpty(user.getNickname()));
        m.put("avatar", trimToEmpty(user.getAvatar()));
        m.put("balance", user.getBalance());
        m.put(
                "freeViewsRemaining",
                user.getFreeViewsRemaining()
        );
        m.put(
                "deductPoints",
                user.getDeductPoints() == null ? 0 : user.getDeductPoints()
        );
        m.put(
                "passwordAutoGenerated",
                Integer.valueOf(1).equals(user.getPasswordAutoGenerated())
        );
        m.put(
                "createdAt",
                user.getCreatedAt() == null
                        ? null
                        : user.getCreatedAt().format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
        );

        TianwenVipLevel level =
                TianwenVipLevel.of(
                        user.getVipLevel()
                );

        boolean vipActive =
                level != TianwenVipLevel.NORMAL
                        && (
                        user.getVipExpireAt() == null
                                || user.getVipExpireAt()
                                .isAfter(
                                        java.time.LocalDateTime.now()
                                )
                );

        boolean whitelisted = user != null && properties != null && properties.isAdminEmailAllowed(user.getPhone());
        if (whitelisted) {
            vipActive = true;
            level = TianwenVipLevel.SUPREME;
        }
        TianwenVipLevel effective =
                vipActive
                        ? level
                        : TianwenVipLevel.NORMAL;
        LocalDateTime effectiveExpireAt = whitelisted
                ? LocalDateTime.of(2099, 12, 31, 23, 59, 59)
                : user.getVipExpireAt();

        m.put(
                "vipLevel",
                effective.getLevel()
        );
        m.put(
                "vipName",
                effective.getLabel()
        );
        m.put("vipActive", vipActive);
        m.put(
                "vipStartAt",
                user.getVipStartAt()
        );
        m.put(
                "vipExpireAt",
                effectiveExpireAt
        );
        m.put(
                "vipMaxFreeRate",
                effective.getMaxFreeRate()
        );
        m.put(
                "vipAllAccess",
                effective.isAllAccess()
        );
        m.put("whitelisted", whitelisted);

        return m;
    }

    private Map<String, Object> checkinStatus(Long userId) {
        LocalDate today = LocalDate.now();

        TianwenCheckin todayRow =
                checkinMapper.selectByDate(
                        userId,
                        today
                );

        TianwenCheckin latest =
                checkinMapper.selectLatest(userId);

        boolean checked =
                todayRow != null;

        boolean rewardToday =
                checked
                        && Integer.valueOf(1)
                        .equals(
                                todayRow.getRewardGranted()
                        );

        int streak;
        LocalDate lastDate;

        if (todayRow != null) {
            streak = todayRow.getStreak();
            lastDate = todayRow.getCheckinDate();
        } else if (
                latest != null
                        && today.minusDays(1)
                        .equals(
                                latest.getCheckinDate()
                        )) {
            streak = latest.getStreak();
            lastDate = latest.getCheckinDate();
        } else {
            streak = 0;
            lastDate =
                    latest == null
                            ? null
                            : latest.getCheckinDate();
        }

        int days =
                Math.max(
                        1,
                        properties.getCheckinRewardDays()
                );

        int cycle =
                streak == 0
                        ? 0
                        : streak % days;

        int progress =
                rewardToday && cycle == 0
                        ? days
                        : cycle;

        int next =
                rewardToday
                        ? 0
                        : (
                        cycle == 0
                                ? days
                                : days - cycle
                );

        Map<String, Object> m =
                new LinkedHashMap<>();

        m.put("checkedInToday", checked);
        m.put("streak", streak);
        m.put("progress", progress);
        m.put("rewardDays", days);
        m.put(
                "rewardFreeViews",
                0
        );
        m.put(
                "rewardPoints",
                Math.max(1, properties.getCheckinRewardPoints())
        );
        m.put(
                "pointsPerUsd",
                Math.max(1, properties.getPointsPerUsd())
        );
        m.put(
                "maxDiscountRatio",
                properties.getMaxPointDiscountRatio()
        );
        m.put("nextRewardIn", next);
        m.put(
                "rewardGrantedToday",
                rewardToday
        );
        m.put(
                "lastCheckinDate",
                lastDate
        );

        return m;
    }

    private void cacheUser(String token, TianwenH5User user) {
        if (token == null || token.isEmpty() || user == null) {
            return;
        }

        userCache.put(
                token,
                new CachedUser(
                        user,
                        System.currentTimeMillis() + USER_CACHE_MILLIS
                )
        );
    }

    private Map<String, Long> unlockCost(
            long t0,
            long t1,
            long t2,
            long t3) {

        Map<String, Long> m = new LinkedHashMap<>();
        m.put("currentUser", elapsedMs(t0, t1));
        m.put("insertIgnore", elapsedMs(t1, t2));
        m.put("decrement", elapsedMs(t2, t3));
        m.put("total", elapsedMs(t0, t3));
        return m;
    }

    private long elapsedMs(long start, long end) {
        return (end - start) / 1_000_000L;
    }

    private String normalizePhone(String phone) {
        return phone == null
                ? ""
                : phone.trim();
    }

    private String trimToEmpty(String value) {
        return value == null
                ? ""
                : value.trim();
    }

    private boolean isBcryptHash(String hash) {
        return hash.startsWith("$2a$")
                || hash.startsWith("$2b$")
                || hash.startsWith("$2y$");
    }

    private static final class CachedUser {
        private final TianwenH5User user;
        private final long expireAt;

        private CachedUser(TianwenH5User user, long expireAt) {
            this.user = user;
            this.expireAt = expireAt;
        }
    }
}
