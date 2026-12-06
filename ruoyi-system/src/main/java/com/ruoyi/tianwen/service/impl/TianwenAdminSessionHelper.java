package com.ruoyi.tianwen.service.impl;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.tianwen.config.TianwenAiProperties;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

/**
 * 分析后台管理员 Google SSO 会话共享校验助手。
 *
 * <p>复核请求中的 {@code X-Tianwen-Admin-Token}、{@code Authorization: Bearer} 或
 * {@code tw_admin_session} HttpOnly Cookie，执行 fail-closed HMAC-SHA256 验签与
 * {@link TianwenAiProperties#isAdminEmailAllowed(String)} 实时白名单鉴权。
 */
@Component
public class TianwenAdminSessionHelper {

    /** 管理员会话 Cookie 名称。 */
    public static final String ADMIN_SESSION_COOKIE = "tw_admin_session";

    /** 管理员会话载荷类型标识。 */
    public static final String ADMIN_SESSION_TYP = "tw_admin_session";

    /** 非白名单账号统一拒绝提示文案。 */
    public static final String ADMIN_FORBIDDEN_MSG = "当前账号暂无访问权限";

    /** 未登录管理员统一提示文案。 */
    public static final String ADMIN_UNAUTHENTICATED_MSG = "请先使用管理员 Google 账号登录";

    private final TianwenAiProperties properties;

    /**
     * 构造管理员会话校验助手。
     *
     * @param properties 天问 AI 配置属性（提供共享密钥与管理员邮箱白名单）
     */
    public TianwenAdminSessionHelper(TianwenAiProperties properties) {
        this.properties = properties;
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

        /** 已校验通过的管理员邮箱。 */
        public final String email;

        /** 已校验通过的管理员昵称。 */
        public final String name;

        /** 已校验通过的管理员头像地址。 */
        public final String picture;

        /**
         * 构造管理员会话快照。
         *
         * @param state 鉴权状态
         * @param email 管理员邮箱
         * @param name 管理员昵称
         * @param picture 管理员头像
         */
        public AdminSession(SessionState state, String email, String name, String picture) {
            this.state = state;
            this.email = email == null ? "" : email;
            this.name = name == null ? "" : name;
            this.picture = picture == null ? "" : picture;
        }

        /**
         * 判断当前会话是否已通过签名及白名单授权。
         *
         * @return 已授权返回 {@code true}
         */
        public boolean isAllowed() {
            return state == SessionState.ALLOWED && !email.isEmpty();
        }
    }

    /**
     * 解析并校验当前 HTTP 请求携带的管理员会话令牌。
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
            String email = obj.getString("email");
            if (email == null || email.isBlank()) {
                return new AdminSession(SessionState.UNAUTHENTICATED, "", "", "");
            }
            String normalizedEmail = email.trim().toLowerCase(Locale.ROOT);
            String name = obj.getString("name") == null ? "" : obj.getString("name").trim();
            String picture = obj.getString("picture") == null ? "" : obj.getString("picture").trim();
            if (!properties.isAdminEmailAllowed(normalizedEmail)) {
                return new AdminSession(SessionState.FORBIDDEN, normalizedEmail, name, picture);
            }
            return new AdminSession(SessionState.ALLOWED, normalizedEmail, name, picture);
        } catch (Exception e) {
            return new AdminSession(SessionState.UNAUTHENTICATED, "", "", "");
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
}
