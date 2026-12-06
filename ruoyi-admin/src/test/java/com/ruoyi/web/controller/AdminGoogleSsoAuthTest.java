package com.ruoyi.web.controller;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.framework.web.exception.GlobalExceptionHandler;
import com.ruoyi.framework.web.service.SysLoginService;
import com.ruoyi.framework.web.service.SysPermissionService;
import com.ruoyi.framework.web.service.TokenService;
import com.ruoyi.system.service.ISysConfigService;
import com.ruoyi.system.service.ISysMenuService;
import com.ruoyi.system.service.ISysUserService;
import com.ruoyi.tianwen.config.TianwenAiProperties;
import com.ruoyi.tianwen.service.ITianwenRecommendationService;
import com.ruoyi.tianwen.service.ITianwenUserService;
import com.ruoyi.tianwen.service.impl.TianwenAiAnalysisService;
import com.ruoyi.tianwen.service.impl.TianwenHeroPosterService;
import com.ruoyi.tianwen.service.impl.TianwenOpsAlertService;
import com.ruoyi.tianwen.service.impl.TianwenOrderService;
import com.ruoyi.web.controller.system.SysLoginController;
import com.ruoyi.web.controller.tianwen.TianwenH5Controller;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 天问 AI 分析后台与若依管理后台 Google SSO 白名单认证、保留用户端与定时任务密钥的独立单元测试。
 */
class AdminGoogleSsoAuthTest {

  private static final String TEST_SSO_SECRET = "mock-sso-shared-secret-for-unit-tests-only";
  private static final String TEST_ADMIN_KEY = "mock-cron-admin-key-for-unit-tests";
  private static final String TEST_ORIGIN = "https://sports-admin.kitspry.com";
  private static final String ALLOWED_EMAIL = "x1601046@gmail.com";
  private static final String DENIED_EMAIL = "outsider@gmail.com";

  private TianwenAiProperties properties;
  private ITianwenUserService userService;
  private ITianwenRecommendationService recommendationService;
  private ISysUserService sysUserService;
  private SysPermissionService permissionService;
  private TokenService tokenService;
  private MockMvc h5MockMvc;
  private MockMvc sysMockMvc;

  @BeforeEach
  void setUp() {
    properties = new TianwenAiProperties();
    properties.setSsoBaseUrl("https://auth.kitspry.com");
    properties.setSsoSharedSecret(TEST_SSO_SECRET);
    properties.setAdminAllowedEmails("x1601046@gmail.com, w95138770@gmail.com");
    properties.setAdminKey(TEST_ADMIN_KEY);
    properties.setExportKey("mock-export-key-for-unit-tests");

    userService = mock(ITianwenUserService.class);
    recommendationService = mock(ITianwenRecommendationService.class);
    TianwenOrderService orderService = mock(TianwenOrderService.class);
    TianwenHeroPosterService heroPosterService = mock(TianwenHeroPosterService.class);
    TianwenAiAnalysisService aiAnalysisService = mock(TianwenAiAnalysisService.class);
    TianwenOpsAlertService opsAlertService = mock(TianwenOpsAlertService.class);

    when(recommendationService.adminPredictions(any(), any()))
        .thenReturn(Map.of("code", 200, "items", List.of(), "days", List.of(), "date", "2026-12-06"));
    when(recommendationService.adminPredictionDetail(eq("jiebao"), eq("m-1001")))
        .thenReturn(Map.of("code", 200, "item", Map.of("match_id", "m-1001"), "ranking", List.of()));
    when(recommendationService.collectAiAnalysisCandidates(anyInt(), anyInt()))
        .thenReturn(Map.of("code", 200, "candidates", List.of()));

    TianwenH5Controller h5Controller =
        new TianwenH5Controller(
            userService,
            recommendationService,
            orderService,
            heroPosterService,
            aiAnalysisService,
            properties,
            opsAlertService);
    h5MockMvc =
        MockMvcBuilders.standaloneSetup(h5Controller)
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();

    sysUserService = mock(ISysUserService.class);
    permissionService = mock(SysPermissionService.class);
    tokenService = mock(TokenService.class);
    SysLoginController sysLoginController = new SysLoginController();
    ReflectionTestUtils.setField(sysLoginController, "loginService", mock(SysLoginService.class));
    ReflectionTestUtils.setField(sysLoginController, "menuService", mock(ISysMenuService.class));
    ReflectionTestUtils.setField(sysLoginController, "permissionService", permissionService);
    ReflectionTestUtils.setField(sysLoginController, "tokenService", tokenService);
    ReflectionTestUtils.setField(sysLoginController, "configService", mock(ISysConfigService.class));
    ReflectionTestUtils.setField(sysLoginController, "userService", sysUserService);
    ReflectionTestUtils.setField(sysLoginController, "tianwenAiProperties", properties);

    sysMockMvc =
        MockMvcBuilders.standaloneSetup(sysLoginController)
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();
  }

  @Test
  void analysisAdmin_googleRedirectAndWhitelistedCallback_issuesCookieAndAllowsPredictions()
      throws Exception {
    h5MockMvc
        .perform(
            get("/api/h5/admin/auth/google")
                .header("Host", "sports-admin.kitspry.com")
                .header("X-Forwarded-Proto", "https"))
        .andExpect(status().isFound())
        .andExpect(
            header()
                .string(
                    "Location",
                    containsString(
                        "https://auth.kitspry.com/login?return_to=https%3A%2F%2Fsports-admin.kitspry.com%2Fapi%2Fh5%2Fadmin%2Fauth%2Fsso-callback")));

    String validToken =
        signSsoToken(ALLOWED_EMAIL, true, "auth.kitspry.com", TEST_ORIGIN, nowSec() + 120, false);

    MvcResult callbackResult =
        h5MockMvc
            .perform(
                get("/api/h5/admin/auth/sso-callback")
                    .param("sso_token", validToken)
                    .header("Host", "sports-admin.kitspry.com")
                    .header("X-Forwarded-Proto", "https"))
            .andExpect(status().isFound())
            .andExpect(header().string("Location", "/tianwen-admin.html"))
            .andReturn();

    Cookie sessionCookie = callbackResult.getResponse().getCookie("tw_admin_session");
    assertNotNull(sessionCookie);
    assertTrue(sessionCookie.isHttpOnly());
    assertTrue(sessionCookie.getSecure());

    h5MockMvc
        .perform(get("/api/h5/admin/auth/me").cookie(sessionCookie))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.authenticated").value(true))
        .andExpect(jsonPath("$.admin.email").value(ALLOWED_EMAIL));

    h5MockMvc
        .perform(get("/api/h5/admin/predictions").cookie(sessionCookie))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.code").value(200));

    h5MockMvc
        .perform(get("/api/h5/admin/predictions/jiebao/m-1001").cookie(sessionCookie))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.item.match_id").value("m-1001"));

    MvcResult logoutResult =
        h5MockMvc
            .perform(post("/api/h5/admin/auth/logout"))
            .andExpect(status().isOk())
            .andReturn();
    Cookie cleared = logoutResult.getResponse().getCookie("tw_admin_session");
    assertNotNull(cleared);
    assertEquals(0, cleared.getMaxAge());
  }

  @Test
  void analysisAdmin_ssoExchangeAndCookieWhitelistRevocation_workFailClosed() throws Exception {
    String validToken =
        signSsoToken(
            "  X1601046@GMAIL.COM ", true, "auth.kitspry.com", TEST_ORIGIN, nowSec() + 120, false);

    MvcResult exchangeRes =
        h5MockMvc
            .perform(
                post("/api/h5/admin/auth/sso-exchange")
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Origin", TEST_ORIGIN)
                    .content(JSON.toJSONString(Map.of("ssoToken", validToken))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(200))
            .andExpect(jsonPath("$.admin.email").value(ALLOWED_EMAIL))
            .andReturn();

    String bearerToken = JSON.parseObject(exchangeRes.getResponse().getContentAsString()).getString("token");
    assertNotNull(bearerToken);
    assertFalse(bearerToken.isBlank());

    h5MockMvc
        .perform(
            get("/api/h5/admin/predictions")
                .header("Authorization", "Bearer " + bearerToken))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.code").value(200));

    // 当管理员邮箱从白名单移除后，已签发的会话令牌也必须立即被 403 拦截
    properties.setAdminAllowedEmails("w95138770@gmail.com");
    h5MockMvc
        .perform(
            get("/api/h5/admin/predictions")
                .header("Authorization", "Bearer " + bearerToken))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.msg").value("当前账号暂无访问权限"));
  }

  @Test
  void analysisAdmin_rejectsNonWhitelistedAndEmptyWhitelistEvenIfIsAdminClaimTrue()
      throws Exception {
    String nonWhitelistToken =
        signSsoToken(DENIED_EMAIL, true, "auth.kitspry.com", TEST_ORIGIN, nowSec() + 120, true);

    MvcResult cbResult =
        h5MockMvc
            .perform(
                get("/api/h5/admin/auth/sso-callback")
                    .param("sso_token", nonWhitelistToken)
                    .header("Host", "sports-admin.kitspry.com")
                    .header("X-Forwarded-Proto", "https"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.msg").value("当前账号暂无访问权限"))
            .andReturn();
    assertNull(cbResult.getResponse().getCookie("tw_admin_session"));

    h5MockMvc
        .perform(
            post("/api/h5/admin/auth/sso-exchange")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Origin", TEST_ORIGIN)
                .content(JSON.toJSONString(Map.of("ssoToken", nonWhitelistToken))))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.msg").value("当前账号暂无访问权限"));

    // 空白名单必须严格失败关闭，即使 token 的 email 在之前列表内且 is_admin=true 也不能放行
    properties.setAdminAllowedEmails("");
    String allowedEmailToken =
        signSsoToken(ALLOWED_EMAIL, true, "auth.kitspry.com", TEST_ORIGIN, nowSec() + 120, true);
    h5MockMvc
        .perform(
            post("/api/h5/admin/auth/sso-exchange")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Origin", TEST_ORIGIN)
                .content(JSON.toJSONString(Map.of("ssoToken", allowedEmailToken))))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.msg").value("当前账号暂无访问权限"));
  }

  @Test
  void ssoVerification_rejectsTamperedExpiredUnverifiedWrongIssuerAndWrongAud() throws Exception {
    String valid =
        signSsoToken(ALLOWED_EMAIL, true, "auth.kitspry.com", TEST_ORIGIN, nowSec() + 120, true);
    String tampered = valid.substring(0, valid.length() - 2) + "ff";
    String expired =
        signSsoToken(ALLOWED_EMAIL, true, "auth.kitspry.com", TEST_ORIGIN, nowSec() - 10, true);
    String expNow =
        signSsoToken(ALLOWED_EMAIL, true, "auth.kitspry.com", TEST_ORIGIN, nowSec(), true);
    String unverified =
        signSsoToken(ALLOWED_EMAIL, false, "auth.kitspry.com", TEST_ORIGIN, nowSec() + 120, true);
    String wrongIss =
        signSsoToken(ALLOWED_EMAIL, true, "evil.example.com", TEST_ORIGIN, nowSec() + 120, true);
    String wrongAud =
        signSsoToken(
            ALLOWED_EMAIL, true, "auth.kitspry.com", "https://evil.example.com", nowSec() + 120, true);
    String missingExp = signCustomPayload(Map.of(
        "iss", "auth.kitspry.com",
        "email", ALLOWED_EMAIL,
        "email_verified", true,
        "aud", TEST_ORIGIN));

    for (String badToken : List.of(tampered, expired, expNow, unverified, wrongIss, wrongAud, missingExp)) {
      h5MockMvc
          .perform(
              post("/api/h5/admin/auth/sso-exchange")
                  .contentType(MediaType.APPLICATION_JSON)
                  .header("Origin", TEST_ORIGIN)
                  .content(JSON.toJSONString(Map.of("ssoToken", badToken))))
          .andExpect(status().isUnauthorized());
    }
  }

  @Test
  void ruoyiAdmin_disablesPasswordLoginAndIssuesJwtForWhitelistedSsoOnly() throws Exception {
    sysMockMvc
        .perform(
            post("/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"admin\",\"password\":\"admin123\"}"))
        .andExpect(status().isGone());

    SysUser adminUser = new SysUser();
    adminUser.setUserId(1L);
    adminUser.setUserName("admin");
    adminUser.setDelFlag("0");
    adminUser.setStatus("0");
    when(sysUserService.selectUserByUserName(ALLOWED_EMAIL)).thenReturn(null);
    when(sysUserService.selectUserByUserName("admin")).thenReturn(adminUser);
    when(permissionService.getMenuPermission(adminUser)).thenReturn(Set.of("*:*:*"));
    when(tokenService.createToken(any(LoginUser.class))).thenReturn("ruoyi-jwt-token-mock");

    String validSso =
        signSsoToken(
            ALLOWED_EMAIL, true, "auth.kitspry.com", "https://admin.kitspry.com", nowSec() + 120, false);

    sysMockMvc
        .perform(
            post("/auth/sso-login")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Origin", "https://admin.kitspry.com")
                .content(JSON.toJSONString(Map.of("ssoToken", validSso))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.code").value(200))
        .andExpect(jsonPath("$.token").value("ruoyi-jwt-token-mock"))
        .andExpect(jsonPath("$.email").value(ALLOWED_EMAIL));

    String deniedSso =
        signSsoToken(
            DENIED_EMAIL, true, "auth.kitspry.com", "https://admin.kitspry.com", nowSec() + 120, true);
    sysMockMvc
        .perform(
            post("/auth/sso-login")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Origin", "https://admin.kitspry.com")
                .content(JSON.toJSONString(Map.of("ssoToken", deniedSso))))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.msg").value("当前账号暂无访问权限"));
  }

  @Test
  void preservesPublicH5AuthAndCronMachineAdminKeyContract() throws Exception {
    when(userService.register("13800138000", "pass123456"))
        .thenReturn(Map.of("code", 200, "token", "h5-user-token"));
    when(userService.login("13800138000", "pass123456"))
        .thenReturn(Map.of("code", 200, "token", "h5-user-token"));

    h5MockMvc
        .perform(
            post("/api/h5/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"phone\":\"13800138000\",\"password\":\"pass123456\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.token").value("h5-user-token"));

    h5MockMvc
        .perform(
            post("/api/h5/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"phone\":\"13800138000\",\"password\":\"pass123456\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.token").value("h5-user-token"));

    h5MockMvc
        .perform(
            get("/api/h5/auth/google")
                .header("Host", "sports.kitspry.com")
                .header("X-Forwarded-Proto", "https"))
        .andExpect(status().isFound())
        .andExpect(
            header()
                .string(
                    "Location",
                    containsString("https://auth.kitspry.com/login?return_to=")));

    // 浏览器分析接口不接受仅凭 X-Tianwen-Admin-Key 绕过 Google SSO
    h5MockMvc
        .perform(
            get("/api/h5/admin/predictions")
                .header("X-Tianwen-Admin-Key", TEST_ADMIN_KEY))
        .andExpect(status().isUnauthorized());

    // 机器批处理定时任务接口保留 X-Tianwen-Admin-Key 鉴权
    h5MockMvc
        .perform(
            get("/api/h5/admin/ai-analysis/candidates")
                .header("X-Tianwen-Admin-Key", TEST_ADMIN_KEY))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.code").value(200));

    h5MockMvc
        .perform(
            get("/api/h5/admin/ai-analysis/candidates")
                .header("X-Tianwen-Admin-Key", "wrong-key"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.code").value(500))
        .andExpect(jsonPath("$.msg").value("管理密钥不正确"));

    // 配置属性回退顺序：adminKey -> exportKey；白名单支持逗号/分号/换行与大小写归一化
    TianwenAiProperties fallbackProps = new TianwenAiProperties();
    fallbackProps.setAdminAllowedEmails(" A@Example.COM ; b@example.com\nc@example.com ");
    assertTrue(fallbackProps.isAdminEmailAllowed("a@example.com"));
    assertTrue(fallbackProps.isAdminEmailAllowed("B@EXAMPLE.COM"));
    assertFalse(fallbackProps.isAdminEmailAllowed("d@example.com"));
  }

  private static long nowSec() {
    return System.currentTimeMillis() / 1000L;
  }

  private static String signSsoToken(
      String email, boolean emailVerified, String iss, String aud, long exp, boolean isAdmin)
      throws Exception {
    JSONObject payload = new JSONObject();
    payload.put("iss", iss);
    payload.put("sub", "google-sub-1");
    payload.put("email", email);
    payload.put("email_verified", emailVerified);
    payload.put("is_admin", isAdmin);
    payload.put("name", "Admin Tester");
    payload.put("picture", "");
    payload.put("aud", aud);
    payload.put("iat", nowSec() - 10);
    payload.put("exp", exp);
    return signCustomPayload(payload);
  }

  private static String signCustomPayload(Map<String, Object> payload) throws Exception {
    String json = JSON.toJSONString(payload);
    String bodyB64 =
        Base64.getUrlEncoder()
            .withoutPadding()
            .encodeToString(json.getBytes(StandardCharsets.UTF_8));
    Mac mac = Mac.getInstance("HmacSHA256");
    mac.init(new SecretKeySpec(TEST_SSO_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
    byte[] raw = mac.doFinal(bodyB64.getBytes(StandardCharsets.UTF_8));
    StringBuilder hex = new StringBuilder(raw.length * 2);
    for (byte b : raw) {
      hex.append(String.format("%02x", b));
    }
    return bodyB64 + "." + hex;
  }
}
