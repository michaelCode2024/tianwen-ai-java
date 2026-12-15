package com.ruoyi.tianwen.service.impl;

import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.tianwen.config.TianwenAiProperties;
import com.ruoyi.tianwen.util.TianwenPasswordUtil;
import jakarta.annotation.PostConstruct;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * 天问体育管理后台账号与审批服务。
 *
 * <p>负责 {@code tw_admin_account} 表幂等建表、加盐 PBKDF2 密码校验、同 IP 登录与注册申请限流、
 * Google SSO 白名单主超管自动建档同步、注册强审批流转、个人资料与密码维护及分页账号管理。
 */
@Service
public class TianwenAdminAccountService {

    private static final Logger log = LoggerFactory.getLogger(TianwenAdminAccountService.class);
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final Pattern USERNAME_PATTERN = Pattern.compile("^[a-zA-Z0-9._@-]{3,60}$");
    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");

    /** 密码哈希存储前缀（格式：pbkdf2$盐值$哈希值）。 */
    private static final String PBKDF2_PREFIX = "pbkdf2$";

    /** 登录防爆破限流窗口（15 分钟）与最大尝试次数（10 次）。 */
    private static final long LOGIN_WINDOW_MS = 15L * 60L * 1000L;
    private static final int LOGIN_MAX_ATTEMPTS = 10;

    /** 注册申请限流窗口（1 小时）与最大提交次数（5 次）。 */
    private static final long REGISTER_WINDOW_MS = 60L * 60L * 1000L;
    private static final int REGISTER_MAX_ATTEMPTS = 5;

    /** 限流表最大 IP 键容量，防止内存无限增长。 */
    private static final int MAX_RATE_LIMIT_KEYS = 4096;

    private final JdbcTemplate jdbcTemplate;
    private final TianwenAiProperties properties;
    private final TianwenAuditLogService auditLogService;
    private final TianwenOpsAlertService opsAlertService;
    @Autowired(required = false)
    private TianwenAdminSessionHelper adminSessionHelper;

    private final ConcurrentHashMap<String, Deque<Long>> loginRateMap = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Deque<Long>> registerRateMap = new ConcurrentHashMap<>();

    /**
     * 构造天问管理后台账号与审批服务。
     *
     * @param jdbcTemplate    JDBC 数据源模板
     * @param properties      天问配置属性（用于识别白名单主超管）
     * @param auditLogService 安全审计日志服务（可选）
     * @param opsAlertService Telegram 运营通知服务（可选）
     */
    @Autowired
    public TianwenAdminAccountService(
            JdbcTemplate jdbcTemplate,
            TianwenAiProperties properties,
            @Autowired(required = false) TianwenAuditLogService auditLogService,
            @Autowired(required = false) TianwenOpsAlertService opsAlertService) {
        this.jdbcTemplate = jdbcTemplate;
        this.properties = properties;
        this.auditLogService = auditLogService;
        this.opsAlertService = opsAlertService;
    }

    /**
     * 注入管理员会话助手，用于在密码变更、重置或账号停用时立即吊销历史会话令牌。
     *
     * @param adminSessionHelper 管理员会话助手实例
     */
    public void setAdminSessionHelper(TianwenAdminSessionHelper adminSessionHelper) {
        this.adminSessionHelper = adminSessionHelper;
    }

    /**
     * 应用启动时幂等创建 {@code tw_admin_account} 管理员账号与审批表。
     */
    @PostConstruct
    public void ensureTable() {
        try {
            jdbcTemplate.execute(
                    "CREATE TABLE IF NOT EXISTS tw_admin_account ("
                            + "id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY, "
                            + "username VARCHAR(64) NOT NULL, "
                            + "email VARCHAR(160) DEFAULT NULL, "
                            + "display_name VARCHAR(80) DEFAULT NULL, "
                            + "password_hash VARCHAR(255) DEFAULT NULL, "
                            + "role VARCHAR(24) NOT NULL DEFAULT 'ADMIN', "
                            + "source VARCHAR(24) NOT NULL DEFAULT 'MANUAL', "
                            + "status VARCHAR(24) NOT NULL DEFAULT 'PENDING', "
                            + "apply_note VARCHAR(300) DEFAULT NULL, "
                            + "approved_by VARCHAR(128) DEFAULT NULL, "
                            + "approved_at DATETIME DEFAULT NULL, "
                            + "last_login_at DATETIME DEFAULT NULL, "
                            + "last_login_ip VARCHAR(64) DEFAULT NULL, "
                            + "created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP, "
                            + "updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP, "
                            + "UNIQUE KEY uk_tw_admin_username (username), "
                            + "KEY idx_tw_admin_email (email), "
                            + "KEY idx_tw_admin_status_created (status, created_at)"
                            + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
        } catch (Exception e) {
            log.warn("初始化 tw_admin_account 表异常（不阻断启动）: {}", e.getMessage());
        }
    }

    /**
     * 账号密码登录结果封装。
     */
    public record LoginOutcome(
            int httpStatus,
            String message,
            String username,
            String email,
            String displayName,
            String role,
            String source,
            String sessionFingerprint) {
        /** 兼容不含会话指纹的 7 参构造。 */
        public LoginOutcome(
                int httpStatus,
                String message,
                String username,
                String email,
                String displayName,
                String role,
                String source) {
            this(httpStatus, message, username, email, displayName, role, source, "");
        }

        /** 判断是否登录成功。 */
        public boolean isSuccess() {
            return httpStatus == 200;
        }
    }

    /**
     * Google SSO 白名单主号登录成功时，幂等在 {@code tw_admin_account} 中建档或同步为 {@code SUPER_ADMIN} + {@code ACTIVE}。
     *
     * @param email    Google 管理员邮箱
     * @param name     Google 显示姓名
     * @param clientIp 客户端真实 IP
     */
    public void syncGoogleSsoAdmin(String email, String name, String clientIp) {
        String normEmail = trim(email).toLowerCase(Locale.ROOT);
        if (normEmail.isEmpty()) {
            return;
        }
        String safeName = trim(name);
        if (safeName.isEmpty()) {
            safeName = normEmail;
        }
        String safeIp = trim(clientIp);
        try {
            List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                    "SELECT id, display_name FROM tw_admin_account WHERE LOWER(email) = ? OR LOWER(username) = ? ORDER BY id ASC LIMIT 1",
                    normEmail, normEmail);
            if (rows.isEmpty()) {
                jdbcTemplate.update(
                        "INSERT INTO tw_admin_account "
                                + "(username, email, display_name, password_hash, role, source, status, approved_by, approved_at, last_login_at, last_login_ip) "
                                + "VALUES (?, ?, ?, NULL, 'SUPER_ADMIN', 'GOOGLE_SSO', 'ACTIVE', 'SYSTEM_WHITELIST', NOW(), NOW(), ?)",
                        normEmail, normEmail, truncate(safeName, 80), safeIp.isEmpty() ? null : truncate(safeIp, 64));
            } else {
                Long id = toLong(rows.get(0).get("id"), 0L);
                String existingName = str(rows.get(0).get("display_name"));
                jdbcTemplate.update(
                        "UPDATE tw_admin_account SET role = 'SUPER_ADMIN', status = 'ACTIVE', "
                                + "source = 'GOOGLE_SSO', password_hash = '', "
                                + "display_name = ?, last_login_at = NOW(), last_login_ip = ? WHERE id = ?",
                        existingName.isEmpty() ? truncate(safeName, 80) : existingName,
                        safeIp.isEmpty() ? null : truncate(safeIp, 64),
                        id);
            }
        } catch (Exception e) {
            log.debug("同步 Google SSO 主超管档案忽略异常: {}", e.getMessage());
        }
    }

    /**
     * 执行管理员账号或邮箱密码登录，含单 IP 15 分钟 10 次防爆破限流与审批状态强拦截。
     *
     * @param account  登录账号或邮箱
     * @param password 明文密码
     * @param clientIp 客户端真实 IP
     * @return 登录结果快照（200 成功、400 参数缺失、401 账密错误、403 待审或停用、429 频次限制）
     */
    public LoginOutcome loginWithPassword(String account, String password, String clientIp) {
        String safeIp = trim(clientIp).isEmpty() ? "unknown" : trim(clientIp);
        if (!allowRate(loginRateMap, safeIp, LOGIN_WINDOW_MS, LOGIN_MAX_ATTEMPTS)) {
            recordAudit("risk_block", "ADMIN_LOGIN_RATE_LIMITED", trim(account), safeIp, clientIp,
                    Map.of("reason", "15分钟内登录尝试超过10次"));
            return new LoginOutcome(429, "登录尝试过于频繁，请 15 分钟后再试", "", "", "", "", "");
        }
        String key = trim(account).toLowerCase(Locale.ROOT);
        String pwd = password == null ? "" : password;
        if (key.isEmpty() || pwd.isEmpty()) {
            return new LoginOutcome(400, "请输入登录账号与密码", "", "", "", "", "");
        }
        if (properties != null && properties.isAdminEmailAllowed(key)) {
            recordAudit("risk_block", "ADMIN_PWD_LOGIN_BLOCKED", key, key, clientIp,
                    Map.of("reason", "白名单主超管禁止密码登录"));
            return new LoginOutcome(403, "该账号仅支持 Google 快捷登录", "", "", "", "", "");
        }
        Map<String, Object> row = findByUsernameOrEmail(key);
        if (row == null) {
            recordAudit("risk_block", "ADMIN_PWD_LOGIN_FAILED", key, key, clientIp,
                    Map.of("reason", "账号不存在"));
            return new LoginOutcome(401, "账号或密码错误", "", "", "", "", "");
        }
        String username = str(row.get("username"));
        String email = str(row.get("email")).toLowerCase(Locale.ROOT);
        String displayName = str(row.get("display_name"));
        String role = str(row.get("role")).toUpperCase(Locale.ROOT);
        String source = str(row.get("source")).toUpperCase(Locale.ROOT);
        if ("GOOGLE_SSO".equals(source)
                || (properties != null && (properties.isAdminEmailAllowed(username)
                        || (!email.isEmpty() && properties.isAdminEmailAllowed(email))))) {
            recordAudit("risk_block", "ADMIN_PWD_LOGIN_BLOCKED", username, username, clientIp,
                    Map.of("reason", "Google SSO 或白名单主超管账号禁止密码登录"));
            return new LoginOutcome(403, "该账号仅支持 Google 快捷登录",
                    username, email, displayName, role, source);
        }
        String storedHash = str(row.get("password_hash"));
        if (storedHash.isBlank() || !verifyPassword(pwd, storedHash)) {
            recordAudit("risk_block", "ADMIN_PWD_LOGIN_FAILED", username, username, clientIp,
                    Map.of("reason", "密码校验失败"));
            return new LoginOutcome(401, "账号或密码错误", "", "", "", "", "");
        }
        String status = str(row.get("status")).toUpperCase(Locale.ROOT);
        if ("PENDING".equals(status)) {
            return new LoginOutcome(403, "您的注册申请正在等待管理员审批，审批通过后即可登录",
                    username, email, displayName, role, source);
        }
        if (!"ACTIVE".equals(status)) {
            return new LoginOutcome(403, "当前账号已被停用或未通过审核，请联系管理员",
                    username, email, displayName, role, source);
        }
        Long id = toLong(row.get("id"), 0L);
        try {
            jdbcTemplate.update(
                    "UPDATE tw_admin_account SET last_login_at = NOW(), last_login_ip = ? WHERE id = ?",
                    trim(clientIp).isEmpty() ? null : truncate(trim(clientIp), 64),
                    id);
        } catch (Exception ignored) {
            // 登录时间回写失败不阻断登录
        }
        String actor = email.isEmpty() ? username : email;
        recordAudit("auth", "ADMIN_PWD_LOGIN", actor, username, clientIp,
                Map.of("username", username, "role", role.isEmpty() ? "ADMIN" : role));
        String sessionFp = TianwenAdminSessionHelper.computeSessionFingerprint(storedHash, status);
        return new LoginOutcome(
                200,
                "登录成功",
                username,
                email,
                displayName.isEmpty() ? username : displayName,
                role.isEmpty() ? "ADMIN" : role,
                source.isEmpty() ? "MANUAL" : source,
                sessionFp);
    }

    /**
     * 提交公开后台账号注册申请，默认落库为 {@code PENDING} 状态并异步通知私密运营 Telegram（测试邮箱静默跳过）。
     *
     * @param body     请求参数（username, email, displayName, password, applyNote）
     * @param clientIp 客户端真实 IP
     * @return 处理结果响应映射
     */
    public Map<String, Object> registerApply(Map<String, Object> body, String clientIp) {
        String safeIp = trim(clientIp).isEmpty() ? "unknown" : trim(clientIp);
        if (!allowRate(registerRateMap, safeIp, REGISTER_WINDOW_MS, REGISTER_MAX_ATTEMPTS)) {
            recordAudit("risk_block", "ADMIN_REGISTER_RATE_LIMITED", safeIp, safeIp, clientIp,
                    Map.of("reason", "1小时内注册申请超过5次"));
            throw new ServiceException("注册申请过于频繁，请 1 小时后再试", 429);
        }
        String username = trim(body == null ? null : str(body.get("username")));
        String email = trim(body == null ? null : str(body.get("email"))).toLowerCase(Locale.ROOT);
        String displayName = trim(body == null ? null : str(body.get("displayName")));
        String password = body == null ? "" : String.valueOf(body.getOrDefault("password", ""));
        String applyNote = trim(body == null ? null : str(body.get("applyNote")));

        if (username.contains("@")) {
            throw new ServiceException("登录账号不能包含 @ 符号", 400);
        }
        if (!USERNAME_PATTERN.matcher(username).matches()) {
            throw new ServiceException("登录账号需为 3~60 位字母、数字或 . _ - 字符", 400);
        }
        if (!email.isEmpty() && !EMAIL_PATTERN.matcher(email).matches()) {
            throw new ServiceException("联系邮箱格式不正确", 400);
        }
        if (properties != null && (properties.isAdminEmailAllowed(username)
                || (!email.isEmpty() && properties.isAdminEmailAllowed(email)))) {
            throw new ServiceException("该账号或邮箱受系统保护，请使用 Google 快捷登录", 403);
        }
        if (password.length() < 8 || password.length() > 72) {
            throw new ServiceException("登录密码长度需在 8~72 位之间", 400);
        }
        if (existsByUsername(username)) {
            throw new ServiceException("该登录账号已被使用，请更换其他账号", 409);
        }
        if (!email.isEmpty() && existsByEmail(email)) {
            throw new ServiceException("该联系邮箱已提交过申请或已注册", 409);
        }
        String safeDisplay = displayName.isEmpty() ? username : truncate(displayName, 80);
        String safeNote = truncate(applyNote, 300);
        String pwdHash = encodePassword(password);

        jdbcTemplate.update(
                "INSERT INTO tw_admin_account "
                        + "(username, email, display_name, password_hash, role, source, status, apply_note) "
                        + "VALUES (?, ?, ?, ?, 'ADMIN', 'REGISTER', 'PENDING', ?)",
                username,
                email.isEmpty() ? null : truncate(email, 160),
                safeDisplay,
                pwdHash,
                safeNote.isEmpty() ? null : safeNote);

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("username", username);
        if (!email.isEmpty()) {
            detail.put("email", email);
        }
        detail.put("displayName", safeDisplay);
        if (!safeNote.isEmpty()) {
            detail.put("applyNote", safeNote);
        }
        recordAudit("auth", "ADMIN_REGISTER_APPLY", email.isEmpty() ? username : email, username, clientIp, detail);

        if (opsAlertService != null) {
            try {
                opsAlertService.notifyAdminRegisterApply(username, email, safeDisplay, safeNote, clientIp);
            } catch (Exception ignored) {
                // 通知失败静默降级，不阻断申请入库
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put("msg", "注册申请已提交，请等待管理员审批通过后登录");
        return out;
    }

    /**
     * 读取当前登录管理员的个人档案信息。
     *
     * @param session 已鉴权的管理员会话快照
     * @return 包含个人资料与安全状态字段的响应映射
     */
    public Map<String, Object> getProfile(TianwenAdminSessionHelper.AdminSession session) {
        Map<String, Object> row = findBySession(session);
        boolean isWhitelist = properties != null && properties.isAdminEmailAllowed(session.email);
        if (row == null && isWhitelist) {
            syncGoogleSsoAdmin(session.email, session.name, "");
            row = findBySession(session);
        }
        Map<String, Object> profile = new LinkedHashMap<>();
        if (row != null) {
            String role = str(row.get("role")).toUpperCase(Locale.ROOT);
            String source = str(row.get("source")).toUpperCase(Locale.ROOT);
            String status = str(row.get("status")).toUpperCase(Locale.ROOT);
            profile.put("id", toLong(row.get("id"), 0L));
            profile.put("username", str(row.get("username")));
            profile.put("email", str(row.get("email")));
            profile.put("displayName", str(row.get("display_name")).isEmpty() ? str(row.get("username")) : str(row.get("display_name")));
            profile.put("role", role.isEmpty() ? "ADMIN" : role);
            profile.put("roleLabel", roleLabel(role));
            profile.put("source", source.isEmpty() ? "MANUAL" : source);
            profile.put("sourceLabel", sourceLabel(source));
            profile.put("status", status.isEmpty() ? "ACTIVE" : status);
            profile.put("statusLabel", statusLabel(status));
            profile.put("hasPassword", !str(row.get("password_hash")).isEmpty());
            profile.put("lastLoginAt", formatTime(row.get("last_login_at")));
            profile.put("lastLoginIp", str(row.get("last_login_ip")));
            profile.put("createdAt", formatTime(row.get("created_at")));
        } else {
            profile.put("id", 0L);
            profile.put("username", session.username.isEmpty() ? session.email : session.username);
            profile.put("email", session.email);
            profile.put("displayName", session.name.isEmpty() ? session.email : session.name);
            profile.put("role", session.role);
            profile.put("roleLabel", roleLabel(session.role));
            profile.put("source", session.source);
            profile.put("sourceLabel", sourceLabel(session.source));
            profile.put("status", "ACTIVE");
            profile.put("statusLabel", "正常启用");
            profile.put("hasPassword", false);
            profile.put("lastLoginAt", "—");
            profile.put("lastLoginIp", "");
            profile.put("createdAt", "—");
        }
        profile.put("picture", session.picture);
        profile.put("isWhitelistSuperAdmin", isWhitelist);
        profile.put("pendingCount", countByStatus("PENDING"));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put("profile", profile);
        return out;
    }

    /**
     * 更新当前登录管理员的显示姓名与/或独立登录密码。
     *
     * <p>若当前账号已设置过密码且本次请求修改密码，则需核验原密码；首次为 Google SSO 主号设置独立密码时无需原密码。
     *
     * @param session  当前已鉴权管理员会话
     * @param body     请求体（displayName, oldPassword, newPassword）
     * @param clientIp 客户端真实 IP
     * @return 更新后的响应映射
     */
    public Map<String, Object> updatePasswordAndProfile(
            TianwenAdminSessionHelper.AdminSession session,
            Map<String, Object> body,
            String clientIp) {
        Map<String, Object> row = findBySession(session);
        if (row == null && properties != null && properties.isAdminEmailAllowed(session.email)) {
            syncGoogleSsoAdmin(session.email, session.name, clientIp);
            row = findBySession(session);
        }
        if (row == null) {
            throw new ServiceException("未找到当前管理员账号档案", 404);
        }
        Long id = toLong(row.get("id"), 0L);
        String displayName = trim(body == null ? null : str(body.get("displayName")));
        String oldPassword = body == null ? "" : String.valueOf(body.getOrDefault("oldPassword", ""));
        String newPassword = body == null ? "" : String.valueOf(body.getOrDefault("newPassword", ""));

        boolean changeName = !displayName.isEmpty();
        boolean changePwd = !newPassword.isEmpty();
        if (!changeName && !changePwd) {
            throw new ServiceException("请填写需要更新的显示姓名或新密码", 400);
        }
        if (changeName && displayName.length() > 80) {
            throw new ServiceException("显示姓名不能超过 80 个字符", 400);
        }
        String existingHash = str(row.get("password_hash"));
        if (changePwd) {
            if (newPassword.length() < 8 || newPassword.length() > 72) {
                throw new ServiceException("新密码长度需在 8~72 位之间", 400);
            }
            if (!existingHash.isEmpty()) {
                if (oldPassword.isEmpty() || !verifyPassword(oldPassword, existingHash)) {
                    throw new ServiceException("原密码校验失败，请重新输入", 400);
                }
            }
        }
        if (changeName && changePwd) {
            jdbcTemplate.update(
                    "UPDATE tw_admin_account SET display_name = ?, password_hash = ? WHERE id = ?",
                    displayName, encodePassword(newPassword), id);
        } else if (changeName) {
            jdbcTemplate.update("UPDATE tw_admin_account SET display_name = ? WHERE id = ?", displayName, id);
        } else {
            jdbcTemplate.update("UPDATE tw_admin_account SET password_hash = ? WHERE id = ?",
                    encodePassword(newPassword), id);
        }

        String actor = session.email.isEmpty() ? session.username : session.email;
        if (changePwd) {
            if (adminSessionHelper != null) {
                adminSessionHelper.revokeActorSessions(str(row.get("username")), str(row.get("email")));
            }
            recordAudit("auth", "ADMIN_PASSWORD_CHANGE", actor, str(row.get("username")), clientIp,
                    Map.of("username", str(row.get("username")), "remark", existingHash.isEmpty() ? "首次设置独立密码" : "修改登录密码"));
        }
        if (changeName) {
            recordAudit("admin", "ADMIN_PROFILE_UPDATE", actor, str(row.get("username")), clientIp,
                    Map.of("displayName", displayName));
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put("msg", changePwd ? "个人资料与密码已保存" : "显示姓名已更新");
        out.put("profile", getProfile(session).get("profile"));
        return out;
    }

    /**
     * 查询当前登录管理员本人的近 10 条中文操作记录。
     *
     * @param session 当前已鉴权管理员会话
     * @param limit   最大返回条数（默认 10）
     * @return 中文操作日志响应映射
     */
    public Map<String, Object> listMyLogs(TianwenAdminSessionHelper.AdminSession session, int limit) {
        List<Map<String, Object>> items = auditLogService == null
                ? List.of()
                : auditLogService.listRecentLogsByActor(session.username, session.email, limit);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put("items", items);
        return out;
    }

    /**
     * 分页查询后台管理员账号与待审批列表（默认 10 条/页），附带各状态统计计数。
     *
     * @param status   状态筛选（ALL / PENDING / ACTIVE / DISABLED）
     * @param q        关键词筛选（匹配账号、邮箱、显示姓名、申请说明）
     * @param page     页码（从 1 开始）
     * @param pageSize 每页条数（默认 10，最大 50）
     * @return 分页账号列表与统计计数
     */
    public Map<String, Object> listAccounts(String status, String q, int page, int pageSize) {
        int safePage = Math.max(1, page);
        int safeSize = Math.max(1, Math.min(pageSize <= 0 ? 10 : pageSize, 50));
        int offset = (safePage - 1) * safeSize;

        String normStatus = trim(status).toUpperCase(Locale.ROOT);
        String normQ = trim(q);

        StringBuilder where = new StringBuilder(" WHERE 1=1 ");
        List<Object> params = new ArrayList<>();
        if (!normStatus.isEmpty() && !"ALL".equals(normStatus)) {
            where.append(" AND status = ? ");
            params.add(normStatus);
        }
        if (!normQ.isEmpty()) {
            String like = "%" + normQ + "%";
            where.append(" AND (username LIKE ? OR email LIKE ? OR display_name LIKE ? OR apply_note LIKE ?) ");
            params.add(like);
            params.add(like);
            params.add(like);
            params.add(like);
        }

        long total = queryLong("SELECT COUNT(1) FROM tw_admin_account" + where, params.toArray());
        List<Object> listParams = new ArrayList<>(params);
        listParams.add(safeSize);
        listParams.add(offset);

        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT id, username, email, display_name, role, source, status, apply_note, "
                        + "approved_by, approved_at, last_login_at, last_login_ip, created_at, updated_at, "
                        + "CASE WHEN password_hash IS NOT NULL AND password_hash <> '' THEN 1 ELSE 0 END AS has_password "
                        + "FROM tw_admin_account" + where
                        + " ORDER BY CASE WHEN status = 'PENDING' THEN 0 ELSE 1 END ASC, id DESC LIMIT ? OFFSET ?",
                listParams.toArray());

        List<Map<String, Object>> items = new ArrayList<>(rows.size());
        for (Map<String, Object> r : rows) {
            String rEmail = str(r.get("email")).toLowerCase(Locale.ROOT);
            String rRole = str(r.get("role")).toUpperCase(Locale.ROOT);
            String rSource = str(r.get("source")).toUpperCase(Locale.ROOT);
            String rStatus = str(r.get("status")).toUpperCase(Locale.ROOT);
            boolean isWhitelist = properties != null && !rEmail.isEmpty() && properties.isAdminEmailAllowed(rEmail);

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", toLong(r.get("id"), 0L));
            item.put("username", str(r.get("username")));
            item.put("email", rEmail);
            item.put("displayName", str(r.get("display_name")).isEmpty() ? str(r.get("username")) : str(r.get("display_name")));
            item.put("role", rRole.isEmpty() ? "ADMIN" : rRole);
            item.put("roleLabel", roleLabel(rRole));
            item.put("source", rSource.isEmpty() ? "MANUAL" : rSource);
            item.put("sourceLabel", sourceLabel(rSource));
            item.put("status", rStatus.isEmpty() ? "PENDING" : rStatus);
            item.put("statusLabel", statusLabel(rStatus));
            item.put("applyNote", str(r.get("apply_note")));
            item.put("approvedBy", str(r.get("approved_by")));
            item.put("approvedAt", formatTime(r.get("approved_at")));
            item.put("lastLoginAt", formatTime(r.get("last_login_at")));
            item.put("lastLoginIp", str(r.get("last_login_ip")));
            item.put("createdAt", formatTime(r.get("created_at")));
            item.put("hasPassword", toLong(r.get("has_password"), 0L) == 1L);
            item.put("isWhitelistSuperAdmin", isWhitelist);
            items.add(item);
        }

        Map<String, Object> counts = new LinkedHashMap<>();
        counts.put("total", queryLong("SELECT COUNT(1) FROM tw_admin_account"));
        counts.put("pending", countByStatus("PENDING"));
        counts.put("active", countByStatus("ACTIVE"));
        counts.put("disabled", countByStatus("DISABLED"));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put("items", items);
        out.put("total", total);
        out.put("page", safePage);
        out.put("pageSize", safeSize);
        out.put("pendingCount", counts.get("pending"));
        out.put("counts", counts);
        return out;
    }

    /**
     * 管理员手动直接新建已启用（{@code ACTIVE}）的后台管理员账号。
     *
     * @param body     请求参数（username, email, displayName, password, role）
     * @param actor    当前操作管理员标识
     * @param clientIp 客户端真实 IP
     * @return 创建结果响应映射
     */
    public Map<String, Object> createAccount(Map<String, Object> body, String actor, String clientIp) {
        String username = trim(body == null ? null : str(body.get("username")));
        String email = trim(body == null ? null : str(body.get("email"))).toLowerCase(Locale.ROOT);
        String displayName = trim(body == null ? null : str(body.get("displayName")));
        String password = body == null ? "" : String.valueOf(body.getOrDefault("password", ""));
        String role = trim(body == null ? null : str(body.get("role"))).toUpperCase(Locale.ROOT);
        if (!"SUPER_ADMIN".equals(role)) {
            role = "ADMIN";
        }
        if (username.contains("@")) {
            throw new ServiceException("登录账号不能包含 @ 符号", 400);
        }
        if (!USERNAME_PATTERN.matcher(username).matches()) {
            throw new ServiceException("登录账号需为 3~60 位字母、数字或 . _ - 字符", 400);
        }
        if (!email.isEmpty() && !EMAIL_PATTERN.matcher(email).matches()) {
            throw new ServiceException("联系邮箱格式不正确", 400);
        }
        if (properties != null && (properties.isAdminEmailAllowed(username)
                || (!email.isEmpty() && properties.isAdminEmailAllowed(email)))) {
            throw new ServiceException("该账号或邮箱受系统保护，请使用 Google 快捷登录", 403);
        }
        if (password.length() < 8 || password.length() > 72) {
            throw new ServiceException("初始密码长度需在 8~72 位之间", 400);
        }
        if (existsByUsername(username)) {
            throw new ServiceException("该登录账号已存在", 409);
        }
        if (!email.isEmpty() && existsByEmail(email)) {
            throw new ServiceException("该联系邮箱已被绑定", 409);
        }
        String safeDisplay = displayName.isEmpty() ? username : truncate(displayName, 80);
        jdbcTemplate.update(
                "INSERT INTO tw_admin_account "
                        + "(username, email, display_name, password_hash, role, source, status, approved_by, approved_at) "
                        + "VALUES (?, ?, ?, ?, ?, 'MANUAL', 'ACTIVE', ?, NOW())",
                username,
                email.isEmpty() ? null : truncate(email, 160),
                safeDisplay,
                encodePassword(password),
                role,
                truncate(actor, 128));

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("username", username);
        detail.put("displayName", safeDisplay);
        detail.put("role", role);
        detail.put("source", "MANUAL");
        recordAudit("admin", "ADMIN_ACCOUNT_CREATE", actor, username, clientIp, detail);
        return Map.of("code", 200, "msg", "管理员账号已创建并启用");
    }

    /**
     * 审批待审管理员注册申请（同意开通或驳回）。
     *
     * @param body     请求参数（id, action: APPROVE / REJECT, remark）
     * @param actor    当前操作管理员标识
     * @param clientIp 客户端真实 IP
     * @return 审批结果响应映射
     */
    public Map<String, Object> reviewAccount(Map<String, Object> body, String actor, String clientIp) {
        long id = toLong(body == null ? null : body.get("id"), 0L);
        String action = trim(body == null ? null : str(body.get("action"))).toUpperCase(Locale.ROOT);
        String remark = trim(body == null ? null : str(body.get("remark")));
        if (id <= 0) {
            throw new ServiceException("缺少有效的账号编号", 400);
        }
        if (!"APPROVE".equals(action) && !"REJECT".equals(action)) {
            throw new ServiceException("审批动作仅支持同意开通或驳回", 400);
        }
        Map<String, Object> target = findById(id);
        if (target == null) {
            throw new ServiceException("目标账号不存在", 404);
        }
        String nextStatus = "APPROVE".equals(action) ? "ACTIVE" : "DISABLED";
        jdbcTemplate.update(
                "UPDATE tw_admin_account SET status = ?, approved_by = ?, approved_at = NOW() WHERE id = ?",
                nextStatus, truncate(actor, 128), id);

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("username", str(target.get("username")));
        detail.put("action", action);
        detail.put("status", nextStatus);
        if (!remark.isEmpty()) {
            detail.put("remark", truncate(remark, 200));
        }
        recordAudit("admin", "ADMIN_ACCOUNT_REVIEW", actor, str(target.get("username")), clientIp, detail);
        return Map.of("code", 200, "msg", "APPROVE".equals(action) ? "已同意开通该管理员账号" : "已驳回该注册申请");
    }

    /**
     * 切换后台管理员账号的启停状态，禁止停用当前登录者自身与白名单主超管。
     *
     * @param body           请求参数（id, status: ACTIVE / DISABLED）
     * @param currentSession 当前已鉴权管理员会话
     * @param clientIp       客户端真实 IP
     * @return 状态变更结果响应映射
     */
    public Map<String, Object> updateAccountStatus(
            Map<String, Object> body,
            TianwenAdminSessionHelper.AdminSession currentSession,
            String clientIp) {
        long id = toLong(body == null ? null : body.get("id"), 0L);
        String nextStatus = trim(body == null ? null : str(body.get("status"))).toUpperCase(Locale.ROOT);
        if (id <= 0) {
            throw new ServiceException("缺少有效的账号编号", 400);
        }
        if (!"ACTIVE".equals(nextStatus) && !"DISABLED".equals(nextStatus)) {
            throw new ServiceException("状态仅支持启用或停用", 400);
        }
        Map<String, Object> target = findById(id);
        if (target == null) {
            throw new ServiceException("目标账号不存在", 404);
        }
        String targetUser = str(target.get("username")).toLowerCase(Locale.ROOT);
        String targetEmail = str(target.get("email")).toLowerCase(Locale.ROOT);
        if ("DISABLED".equals(nextStatus)) {
            boolean isSelf = (!currentSession.username.isEmpty() && targetUser.equalsIgnoreCase(currentSession.username))
                    || (!currentSession.email.isEmpty() && (targetEmail.equalsIgnoreCase(currentSession.email)
                    || targetUser.equalsIgnoreCase(currentSession.email)));
            if (isSelf) {
                throw new ServiceException("不能停用当前正在使用的本人账号", 400);
            }
            if (properties != null && !targetEmail.isEmpty() && properties.isAdminEmailAllowed(targetEmail)) {
                throw new ServiceException("白名单主超级管理员受系统保护，无法停用", 400);
            }
        }
        jdbcTemplate.update("UPDATE tw_admin_account SET status = ? WHERE id = ?", nextStatus, id);
        if ("DISABLED".equals(nextStatus) && adminSessionHelper != null) {
            adminSessionHelper.revokeActorSessions(targetUser, targetEmail);
        }

        String actor = currentSession.email.isEmpty() ? currentSession.username : currentSession.email;
        recordAudit("admin", "ADMIN_ACCOUNT_STATUS", actor, str(target.get("username")), clientIp,
                Map.of("username", str(target.get("username")), "status", nextStatus));
        return Map.of("code", 200, "msg", "ACTIVE".equals(nextStatus) ? "账号已恢复启用" : "账号已停用");
    }

    /**
     * 管理员为指定后台账号重置登录密码。
     *
     * @param body     请求参数（id, newPassword）
     * @param actor    当前操作管理员标识
     * @param clientIp 客户端真实 IP
     * @return 重置结果响应映射
     */
    public Map<String, Object> resetAccountPassword(Map<String, Object> body, String actor, String clientIp) {
        long id = toLong(body == null ? null : body.get("id"), 0L);
        String newPassword = body == null ? "" : String.valueOf(body.getOrDefault("newPassword", ""));
        if (id <= 0) {
            throw new ServiceException("缺少有效的账号编号", 400);
        }
        if (newPassword.length() < 8 || newPassword.length() > 72) {
            throw new ServiceException("新密码长度需在 8~72 位之间", 400);
        }
        Map<String, Object> target = findById(id);
        if (target == null) {
            throw new ServiceException("目标账号不存在", 404);
        }
        jdbcTemplate.update("UPDATE tw_admin_account SET password_hash = ? WHERE id = ?",
                encodePassword(newPassword), id);
        if (adminSessionHelper != null) {
            adminSessionHelper.revokeActorSessions(str(target.get("username")), str(target.get("email")));
        }
        recordAudit("admin", "ADMIN_ACCOUNT_RESET_PWD", actor, str(target.get("username")), clientIp,
                Map.of("username", str(target.get("username")), "remark", "管理员已重置登录密码"));
        return Map.of("code", 200, "msg", "密码已重置");
    }

    /**
     * 查询当前待审批管理员申请数量，用于侧边栏红点角标展示。
     *
     * @return 待审批数量
     */
    public long getPendingCount() {
        return countByStatus("PENDING");
    }

    private Map<String, Object> findById(long id) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT * FROM tw_admin_account WHERE id = ? LIMIT 1", id);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private Map<String, Object> findByUsernameOrEmail(String key) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT * FROM tw_admin_account WHERE LOWER(username) = ? OR LOWER(email) = ? ORDER BY id ASC LIMIT 1",
                key, key);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private Map<String, Object> findBySession(TianwenAdminSessionHelper.AdminSession session) {
        if (session == null) {
            return null;
        }
        String u = trim(session.username).toLowerCase(Locale.ROOT);
        String e = trim(session.email).toLowerCase(Locale.ROOT);
        if (!u.isEmpty()) {
            Map<String, Object> row = findByUsernameOrEmail(u);
            if (row != null) {
                return row;
            }
        }
        if (!e.isEmpty()) {
            return findByUsernameOrEmail(e);
        }
        return null;
    }

    private boolean existsByUsername(String username) {
        return queryLong("SELECT COUNT(1) FROM tw_admin_account WHERE LOWER(username) = ?",
                username.toLowerCase(Locale.ROOT)) > 0;
    }

    private boolean existsByEmail(String email) {
        return queryLong("SELECT COUNT(1) FROM tw_admin_account WHERE LOWER(email) = ?",
                email.toLowerCase(Locale.ROOT)) > 0;
    }

    private long countByStatus(String status) {
        return queryLong("SELECT COUNT(1) FROM tw_admin_account WHERE status = ?", status);
    }

    private long queryLong(String sql, Object... args) {
        try {
            Long val = (args == null || args.length == 0)
                    ? jdbcTemplate.queryForObject(sql, Long.class)
                    : jdbcTemplate.queryForObject(sql, Long.class, args);
            return val == null ? 0L : val;
        } catch (Exception ignored) {
            return 0L;
        }
    }

    private boolean allowRate(ConcurrentHashMap<String, Deque<Long>> bucketMap, String key, long windowMs, int maxHits) {
        long now = System.currentTimeMillis();
        if (bucketMap.size() >= MAX_RATE_LIMIT_KEYS) {
            bucketMap.clear();
        }
        Deque<Long> q = bucketMap.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (q) {
            while (!q.isEmpty() && (now - q.peekFirst()) > windowMs) {
                q.pollFirst();
            }
            if (q.size() >= maxHits) {
                return false;
            }
            q.addLast(now);
            return true;
        }
    }

    private static String encodePassword(String rawPassword) {
        String salt = TianwenPasswordUtil.randomSalt();
        String hash = TianwenPasswordUtil.hash(rawPassword, salt);
        return PBKDF2_PREFIX + salt + "$" + hash;
    }

    private static boolean verifyPassword(String rawPassword, String storedHash) {
        if (storedHash == null || !storedHash.startsWith(PBKDF2_PREFIX)) {
            return false;
        }
        String rest = storedHash.substring(PBKDF2_PREFIX.length());
        int idx = rest.indexOf('$');
        if (idx <= 0 || idx >= rest.length() - 1) {
            return false;
        }
        String salt = rest.substring(0, idx);
        String hash = rest.substring(idx + 1);
        return TianwenPasswordUtil.matches(rawPassword, hash, salt);
    }

    private void recordAudit(
            String category,
            String action,
            String actor,
            String targetId,
            String clientIp,
            Map<String, Object> detail) {
        if (auditLogService != null) {
            auditLogService.recordEvent(category, action, actor, targetId, clientIp, detail);
        }
    }

    private static String roleLabel(String role) {
        return "SUPER_ADMIN".equalsIgnoreCase(role) ? "超级管理员" : "普通管理员";
    }

    private static String sourceLabel(String source) {
        if (source == null) {
            return "管理员新建";
        }
        return switch (source.trim().toUpperCase(Locale.ROOT)) {
            case "GOOGLE_SSO" -> "Google 快捷登录";
            case "REGISTER" -> "自主申请注册";
            default -> "管理员新建";
        };
    }

    private static String statusLabel(String status) {
        if (status == null) {
            return "待审批";
        }
        return switch (status.trim().toUpperCase(Locale.ROOT)) {
            case "ACTIVE" -> "正常启用";
            case "DISABLED" -> "已停用";
            default -> "待审批";
        };
    }

    private static String formatTime(Object val) {
        if (val instanceof Timestamp ts) {
            return ts.toLocalDateTime().format(TIME_FMT);
        }
        if (val instanceof LocalDateTime ldt) {
            return ldt.format(TIME_FMT);
        }
        String s = str(val);
        return s.isEmpty() ? "—" : s;
    }

    private static long toLong(Object val, long def) {
        if (val instanceof Number n) {
            return n.longValue();
        }
        try {
            return val == null ? def : Long.parseLong(String.valueOf(val).trim());
        } catch (Exception ignored) {
            return def;
        }
    }

    private static String str(Object val) {
        return val == null ? "" : String.valueOf(val).trim();
    }

    private static String trim(String val) {
        return val == null ? "" : val.trim();
    }

    private static String truncate(String val, int maxLen) {
        String s = trim(val);
        return s.length() > maxLen ? s.substring(0, maxLen) : s;
    }
}
