package com.ruoyi.tianwen.service.impl;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.tianwen.config.TianwenAiProperties;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 分析后台管理员会话共享校验助手。
 *
 * <p>复核请求中的 {@code X-Tianwen-Admin-Token}、{@code Authorization: Bearer} 或
 * {@code tw_admin_session} HttpOnly Cookie，执行 fail-closed HMAC-SHA256 验签，
 * 并同时支持 {@link TianwenAiProperties#isAdminEmailAllowed(String)} 白名单主超管与
 * {@code tw_admin_account} 表中状态为 {@code ACTIVE} 的已审批管理员账号实时校验。
 */
@Component
public class TianwenAdminSessionHelper {

    /** 管理员会话 Cookie 名称。 */
    public static final String ADMIN_SESSION_COOKIE = "tw_admin_session";

    /** 管理员会话载荷类型标识。 */
    public static final String ADMIN_SESSION_TYP = "tw_admin_session";

    /** 非白名单或已停用账号统一拒绝提示文案。 */
    public static final String ADMIN_FORBIDDEN_MSG = "当前账号暂无访问权限";

    /** 未登录管理员统一提示文案。 */
    public static final String ADMIN_UNAUTHENTICATED_MSG = "请先登录管理员账号";

    private final TianwenAiProperties properties;
    private final JdbcTemplate jdbcTemplate;

    /**
     * 构造仅基于配置白名单校验的管理员会话助手（用于无数据库依赖的单元测试）。
     *
     * @param properties 天问 AI 配置属性（提供共享密钥与管理员邮箱白名单）
     */
    public TianwenAdminSessionHelper(TianwenAiProperties properties) {
        this.properties = properties;
        this.jdbcTemplate = null;
    }

    /**
     * Spring 容器注入构造函数，支持白名单与 {@code tw_admin_account} 数据库双轨实时鉴权。
     *
     * @param properties           天问 AI 配置属性
     * @param jdbcTemplateProvider 可选 JDBC 模板提供器
     */
    @Autowired
    public TianwenAdminSessionHelper(
            TianwenAiProperties properties,
            ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        this.properties = properties;
        this.jdbcTemplate = jdbcTemplateProvider == null ? null : jdbcTemplateProvider.getIfAvailable();
    }

    /**
     * 管理员会话校验状态枚举。
     */
    public enum SessionState {
        ALLOWED,
        UNAUTHENTICATED,
        FORBIDDEN
    }

    /**
     * 管理员会话校验结果快照。
     */
    public static final class AdminSession {
        /** 鉴权状态。 */
        public final SessionState state;

        /** 已校验通过的管理员邮箱（纯账号登录未绑邮箱时回退为用户名）。 */
        public final String email;

        /** 已校验通过的管理员显示名称。 */
        public final String name;

        /** 已校验通过的管理员头像地址。 */
        public final String picture;

        /** 管理员登录用户名（如有）。 */
        public final String username;

        /** 管理员角色编码（SUPER_ADMIN 或 ADMIN）。 */
        public final String role;

        /** 账号来源（GOOGLE_SSO、MANUAL 或 REGISTER）。 */
        public final String source;

        /**
         * 构造基础管理员会话快照。
         *
         * @param state   鉴权状态
         * @param email   管理员邮箱
         * @param name    管理员昵称
         * @param picture 管理员头像
         */
        public AdminSession(SessionState state, String email, String name, String picture) {
            this(state, email, name, picture, "", "ADMIN", "GOOGLE_SSO");
        }

        /**
         * 构造完整管理员会话快照。
         *
         * @param state    鉴权状态
         * @param email    管理员邮箱或主标识
         * @param name     管理员显示名称
         * @param picture  管理员头像地址
         * @param username 登录用户名
         * @param role     角色编码（SUPER_ADMIN / ADMIN）
         * @param source   账号来源（GOOGLE_SSO / MANUAL / REGISTER）
         */
        public AdminSession(
                SessionState state,
                String email,
                String name,
                String picture,
                String username,
                String role,
                String source) {
            this.state = state;
            this.email = email == null ? "" : email;
            this.name = name == null ? "" : name;
            this.picture = picture == null ? "" : picture;
            this.username = username == null ? "" : username;
            this.role = (role == null || role.isBlank()) ? "ADMIN" : role;
            this.source = (source == null || source.isBlank()) ? "MANUAL" : source;
        }

        /**
         * 判断当前会话是否已通过签名及权限校验。
         *
         * @return 已授权返回 {@code true}
         */
        public boolean isAllowed() {
            return state == SessionState.ALLOWED && (!email.isEmpty() || !username.isEmpty());
        }
    }

    /**
     * 签发管理员 HMAC-SHA256 会话令牌，兼容 Google SSO 白名单主号与已审批账密账号。
     *
     * @param username 登录用户名
     * @param email    管理员邮箱（可为空）
     * @param name     显示名称
     * @param picture  头像地址
     * @param role     角色编码（SUPER_ADMIN / ADMIN）
     * @param ttlSec   有效期秒数
     * @return 签名后的令牌字符串，密钥缺失时返回空串
     */
    public String signSessionToken(
            String username,
            String email,
            String name,
            String picture,
            String role,
            long ttlSec) {
        String secret = properties == null ? "" : properties.resolvedSsoSharedSecret();
        String safeUser = username == null ? "" : username.trim();
        String safeEmail = email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
        if (secret.isEmpty() || (safeUser.isEmpty() && safeEmail.isEmpty())) {
            return "";
        }
        long now = System.currentTimeMillis() / 1000L;
        JSONObject payload = new JSONObject();
        payload.put("typ", ADMIN_SESSION_TYP);
        payload.put("username", safeUser);
        payload.put("email", safeEmail.isEmpty() ? safeUser : safeEmail);
        payload.put("name", name == null ? "" : name.trim());
        payload.put("picture", picture == null ? "" : picture.trim());
        payload.put("role", (role == null || role.isBlank()) ? "ADMIN" : role.trim().toUpperCase(Locale.ROOT));
        payload.put("iat", now);
        payload.put("exp", now + Math.max(300L, ttlSec));
        String bodyB64 = Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(payload.toJSONString().getBytes(StandardCharsets.UTF_8));
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] rawHmac = mac.doFinal(bodyB64.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(rawHmac.length * 2);
            for (byte b : rawHmac) {
                sb.append(String.format("%02x", b));
            }
            return bodyB64 + "." + sb;
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * 解析并实时校验当前 HTTP 请求携带的管理员会话令牌。
     *
     * @param request HTTP 请求对象
     * @return 校验后的 {@link AdminSession} 状态快照
     */
    public AdminSession resolveSession(HttpServletRequest request) {
        String token = readAdminSessionToken(request);
        String secret = properties == null ? "" : properties.resolvedSsoSharedSecret();
        if (token.isEmpty() || secret.isEmpty() || !token.contains(".")) {
            return new AdminSession(SessionState.UNAUTHENTICATED, "", "", "");
        }
        int idx = token.lastIndexOf('.');
        if (idx <= 0) {
            return new AdminSession(SessionState.UNAUTHENTICATED, "", "", "");
        }
        String bodyB64 = token.substring(0, idx);
        String sig = token.substring(idx + 1).trim().toLowerCase(Locale.ROOT);
        if (sig.isEmpty()) {
            return new AdminSession(SessionState.UNAUTHENTICATED, "", "", "");
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] rawHmac = mac.doFinal(bodyB64.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(rawHmac.length * 2);
            for (byte b : rawHmac) {
                sb.append(String.format("%02x", b));
            }
            if (!MessageDigest.isEqual(
                    sig.getBytes(StandardCharsets.UTF_8),
                    sb.toString().getBytes(StandardCharsets.UTF_8))) {
                return new AdminSession(SessionState.UNAUTHENTICATED, "", "", "");
            }
            byte[] jsonBytes = Base64.getUrlDecoder().decode(bodyB64);
            JSONObject obj = JSON.parseObject(new String(jsonBytes, StandardCharsets.UTF_8));
            if (obj == null || !ADMIN_SESSION_TYP.equals(obj.getString("typ"))) {
                return new AdminSession(SessionState.UNAUTHENTICATED, "", "", "");
            }
            Object expRaw = obj.get("exp");
            if (!(expRaw instanceof Number)) {
                return new AdminSession(SessionState.UNAUTHENTICATED, "", "", "");
            }
            long exp = ((Number) expRaw).longValue();
            if (exp <= (System.currentTimeMillis() / 1000L)) {
                return new AdminSession(SessionState.UNAUTHENTICATED, "", "", "");
            }
            String emailRaw = obj.getString("email");
            String usernameRaw = obj.getString("username");
            String normalizedEmail = emailRaw == null ? "" : emailRaw.trim().toLowerCase(Locale.ROOT);
            String normalizedUsername = usernameRaw == null ? "" : usernameRaw.trim();
            if (normalizedEmail.isEmpty() && normalizedUsername.isEmpty()) {
                return new AdminSession(SessionState.UNAUTHENTICATED, "", "", "");
            }
            String name = obj.getString("name") == null ? "" : obj.getString("name").trim();
            String picture = obj.getString("picture") == null ? "" : obj.getString("picture").trim();

            if (!normalizedEmail.isEmpty() && properties.isAdminEmailAllowed(normalizedEmail)) {
                String resolvedName = name;
                String resolvedUser = normalizedUsername.isEmpty() ? normalizedEmail : normalizedUsername;
                Map<String, Object> dbRow = lookupAdminAccount(resolvedUser, normalizedEmail);
                if (dbRow != null) {
                    String dbName = str(dbRow.get("display_name"));
                    String dbUser = str(dbRow.get("username"));
                    if (!dbName.isEmpty()) {
                        resolvedName = dbName;
                    }
                    if (!dbUser.isEmpty()) {
                        resolvedUser = dbUser;
                    }
                }
                return new AdminSession(
                        SessionState.ALLOWED,
                        normalizedEmail,
                        resolvedName.isEmpty() ? normalizedEmail : resolvedName,
                        picture,
                        resolvedUser,
                        "SUPER_ADMIN",
                        "GOOGLE_SSO");
            }

            Map<String, Object> dbRow = lookupAdminAccount(normalizedUsername, normalizedEmail);
            if (dbRow != null) {
                String status = str(dbRow.get("status")).toUpperCase(Locale.ROOT);
                String dbUser = str(dbRow.get("username"));
                String dbEmail = str(dbRow.get("email")).toLowerCase(Locale.ROOT);
                String dbName = str(dbRow.get("display_name"));
                String dbRole = str(dbRow.get("role")).toUpperCase(Locale.ROOT);
                String dbSource = str(dbRow.get("source")).toUpperCase(Locale.ROOT);
                String actorId = dbEmail.isEmpty() ? dbUser : dbEmail;
                String display = dbName.isEmpty() ? (name.isEmpty() ? dbUser : name) : dbName;
                if ("ACTIVE".equals(status)) {
                    return new AdminSession(
                            SessionState.ALLOWED,
                            actorId,
                            display,
                            picture,
                            dbUser,
                            dbRole.isEmpty() ? "ADMIN" : dbRole,
                            dbSource.isEmpty() ? "MANUAL" : dbSource);
                }
                return new AdminSession(
                        SessionState.FORBIDDEN,
                        actorId,
                        display,
                        picture,
                        dbUser,
                        dbRole.isEmpty() ? "ADMIN" : dbRole,
                        dbSource.isEmpty() ? "MANUAL" : dbSource);
            }

            return new AdminSession(
                    SessionState.FORBIDDEN,
                    normalizedEmail.isEmpty() ? normalizedUsername : normalizedEmail,
                    name,
                    picture,
                    normalizedUsername,
                    "ADMIN",
                    "MANUAL");
        } catch (Exception e) {
            return new AdminSession(SessionState.UNAUTHENTICATED, "", "", "");
        }
    }

    /**
     * 按用户名或邮箱查询 {@code tw_admin_account} 最新状态记录，表未初始化或查询异常时安全降级返回 {@code null}。
     *
     * @param username 登录用户名
     * @param email    邮箱地址
     * @return 匹配账号记录映射，不存在时返回 {@code null}
     */
    private Map<String, Object> lookupAdminAccount(String username, String email) {
        if (jdbcTemplate == null) {
            return null;
        }
        String u = username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
        String e = email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
        if (u.isEmpty() && e.isEmpty()) {
            return null;
        }
        try {
            List<Map<String, Object>> rows;
            if (!u.isEmpty() && !e.isEmpty()) {
                rows = jdbcTemplate.queryForList(
                        "SELECT id, username, email, display_name, role, source, status "
                                + "FROM tw_admin_account "
                                + "WHERE LOWER(username) = ? OR LOWER(email) = ? OR LOWER(username) = ? "
                                + "ORDER BY id ASC LIMIT 1",
                        u, e, e);
            } else {
                String key = !u.isEmpty() ? u : e;
                rows = jdbcTemplate.queryForList(
                        "SELECT id, username, email, display_name, role, source, status "
                                + "FROM tw_admin_account "
                                + "WHERE LOWER(username) = ? OR LOWER(email) = ? "
                                + "ORDER BY id ASC LIMIT 1",
                        key, key);
            }
            return rows.isEmpty() ? null : rows.get(0);
        } catch (Exception ignored) {
            return null;
        }
    }

    /**
     * 当请求未通过管理员授权时构建对应的 HTTP 401 或 403 JSON 响应。
     *
     * @param session 已解析的会话校验快照
     * @return 若已授权返回 {@code null}，否则返回对应的 401/403 响应体
     */
    public ResponseEntity<Map<String, Object>> buildUnauthorizedResponse(AdminSession session) {
        if (session != null && session.isAllowed()) {
            return null;
        }
        if (session != null && session.state == SessionState.FORBIDDEN) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .header("Cache-Control", "no-store")
                    .body(Map.of("code", 403, "msg", ADMIN_FORBIDDEN_MSG));
        }
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .header("Cache-Control", "no-store")
                .body(Map.of("code", 401, "msg", ADMIN_UNAUTHENTICATED_MSG));
    }

    private static String readAdminSessionToken(HttpServletRequest request) {
        if (request == null) {
            return "";
        }
        String custom = request.getHeader("X-Tianwen-Admin-Token");
        if (custom != null && !custom.isBlank()) {
            return custom.trim();
        }
        String auth = request.getHeader("Authorization");
        if (auth != null && !auth.isBlank()) {
            String trimmed = auth.trim();
            if (trimmed.regionMatches(true, 0, "Bearer ", 0, 7)) {
                return trimmed.substring(7).trim();
            }
        }
        Cookie[] cookies = request.getCookies();
        if (cookies != null) {
            for (Cookie c : cookies) {
                if (ADMIN_SESSION_COOKIE.equals(c.getName())
                        && c.getValue() != null
                        && !c.getValue().isBlank()) {
                    return c.getValue().trim();
                }
            }
        }
        return "";
    }

    private static String str(Object val) {
        return val == null ? "" : String.valueOf(val).trim();
    }
}
