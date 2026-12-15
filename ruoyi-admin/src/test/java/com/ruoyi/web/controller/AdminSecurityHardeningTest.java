package com.ruoyi.web.controller;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.common.core.redis.RedisCache;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.utils.ip.IpUtils;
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
import com.ruoyi.tianwen.service.impl.TianwenAdminAccountService;
import com.ruoyi.tianwen.service.impl.TianwenAdminCommercialService;
import com.ruoyi.tianwen.service.impl.TianwenAdminSessionHelper;
import com.ruoyi.tianwen.service.impl.TianwenAiAnalysisService;
import com.ruoyi.tianwen.service.impl.TianwenHeroPosterService;
import com.ruoyi.tianwen.service.impl.TianwenOpsAlertService;
import com.ruoyi.tianwen.service.impl.TianwenOrderService;
import com.ruoyi.tianwen.service.impl.TianwenPassCodeService;
import com.ruoyi.tianwen.util.TianwenPasswordUtil;
import com.ruoyi.web.controller.system.SysLoginController;
import com.ruoyi.web.controller.tianwen.TianwenH5Controller;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 覆盖 4 项 P0/P1 安全加固修复的独立单元测试：
 * SSO 预注册劫持与自动提权防护、SUPER_ADMIN 角色强校验、代理头 IP/Host 伪造防护及可吊销会话机制。
 */
class AdminSecurityHardeningTest {

  private static final String TEST_SSO_SECRET = "mock-sso-shared-secret-for-security-tests";
  private static final String ALLOWED_EMAIL = "x1601046@gmail.com";

  private TianwenAiProperties properties;
  private JdbcTemplate jdbcTemplate;
  private TianwenAdminSessionHelper sessionHelper;
  private TianwenAdminAccountService accountService;
  private TianwenAdminCommercialService commercialService;
  private TianwenPassCodeService passCodeService;
  private MockMvc h5MockMvc;
  private MockMvc sysMockMvc;

  @BeforeEach
  void setUp() {
    properties = new TianwenAiProperties();
    properties.setSsoBaseUrl("https://auth.kitspry.com");
    properties.setSsoSharedSecret(TEST_SSO_SECRET);
    properties.setAdminAllowedEmails(ALLOWED_EMAIL);

    jdbcTemplate = mock(JdbcTemplate.class);
    sessionHelper = new TianwenAdminSessionHelper(properties, jdbcTemplate);
    accountService = new TianwenAdminAccountService(jdbcTemplate, properties, null, null);
    accountService.setAdminSessionHelper(sessionHelper);

    commercialService = mock(TianwenAdminCommercialService.class);
    passCodeService = mock(TianwenPassCodeService.class);
    when(commercialService.adjustUser(anyLong(), any(), anyString(), anyString()))
        .thenReturn(Map.of("code", 200, "msg", "ok"));
    when(commercialService.reviewWithdraw(anyLong(), any(), anyString(), anyString()))
        .thenReturn(Map.of("code", 200, "msg", "ok"));
    when(passCodeService.issuePassCode(anyString(), anyInt(), any(), anyString(), anyString(), anyString()))
        .thenReturn(Map.of("passCode", "TW-TEST-1234"));

    TianwenH5Controller h5Controller = new TianwenH5Controller(
        mock(ITianwenUserService.class),
        mock(ITianwenRecommendationService.class),
        mock(TianwenOrderService.class),
        mock(TianwenHeroPosterService.class),
        mock(TianwenAiAnalysisService.class),
        properties,
        mock(TianwenOpsAlertService.class));
    ReflectionTestUtils.setField(h5Controller, "adminSessionHelper", sessionHelper);
    ReflectionTestUtils.setField(h5Controller, "adminAccountService", accountService);
    ReflectionTestUtils.setField(h5Controller, "adminCommercialService", commercialService);
    ReflectionTestUtils.setField(h5Controller, "passCodeService", passCodeService);

    h5MockMvc = MockMvcBuilders.standaloneSetup(h5Controller)
        .setControllerAdvice(new GlobalExceptionHandler())
        .build();

    ISysUserService sysUserService = mock(ISysUserService.class);
    SysPermissionService permissionService = mock(SysPermissionService.class);
    TokenService tokenService = mock(TokenService.class);
    SysUser adminUser = new SysUser();
    adminUser.setUserId(1L);
    adminUser.setUserName("admin");
    adminUser.setDelFlag("0");
    adminUser.setStatus("0");
    when(sysUserService.selectUserByUserName("admin")).thenReturn(adminUser);
    when(permissionService.getMenuPermission(adminUser)).thenReturn(Set.of("*:*:*"));
    when(tokenService.createToken(any(LoginUser.class))).thenReturn("mock-jwt");

    SysLoginController sysLoginController = new SysLoginController();
    ReflectionTestUtils.setField(sysLoginController, "loginService", mock(SysLoginService.class));
    ReflectionTestUtils.setField(sysLoginController, "menuService", mock(ISysMenuService.class));
    ReflectionTestUtils.setField(sysLoginController, "permissionService", permissionService);
    ReflectionTestUtils.setField(sysLoginController, "tokenService", tokenService);
    ReflectionTestUtils.setField(sysLoginController, "configService", mock(ISysConfigService.class));
    ReflectionTestUtils.setField(sysLoginController, "userService", sysUserService);
    ReflectionTestUtils.setField(sysLoginController, "tianwenAiProperties", properties);

    sysMockMvc = MockMvcBuilders.standaloneSetup(sysLoginController)
        .setControllerAdvice(new GlobalExceptionHandler())
        .build();
  }

  @Test
  void ssoPreRegistrationHijack_isBlockedAcrossRegisterSyncLoginAndSessionResolve() {
    // 1. registerApply 禁止用户名包含 @
    ServiceException atEx = assertThrows(ServiceException.class, () -> accountService.registerApply(
        Map.of("username", "victim@example.com", "password", "StrongPass123"), "127.0.0.1"));
    assertEquals(400, atEx.getCode());

    // 2. registerApply 禁止使用白名单管理员邮箱作为联系邮箱
    ServiceException wlEx = assertThrows(ServiceException.class, () -> accountService.registerApply(
        Map.of("username", "attacker01", "email", ALLOWED_EMAIL, "password", "StrongPass123"), "127.0.0.1"));
    assertEquals(403, wlEx.getCode());

    // 3. syncGoogleSsoAdmin 同步已有记录时清空 password_hash 并将 source 置为 GOOGLE_SSO
    when(jdbcTemplate.queryForList(
        eq("SELECT id, display_name FROM tw_admin_account WHERE LOWER(email) = ? OR LOWER(username) = ? ORDER BY id ASC LIMIT 1"),
        eq(ALLOWED_EMAIL), eq(ALLOWED_EMAIL)))
        .thenReturn(List.of(Map.of("id", 7L, "display_name", "Owner")));
    accountService.syncGoogleSsoAdmin(ALLOWED_EMAIL, "Owner", "127.0.0.1");
    verify(jdbcTemplate).update(
        eq("UPDATE tw_admin_account SET role = 'SUPER_ADMIN', status = 'ACTIVE', "
            + "source = 'GOOGLE_SSO', password_hash = '', "
            + "display_name = ?, last_login_at = NOW(), last_login_ip = ? WHERE id = ?"),
        eq("Owner"), eq("127.0.0.1"), eq(7L));

    // 4. loginWithPassword 拒绝白名单邮箱与 GOOGLE_SSO 来源账号
    TianwenAdminAccountService.LoginOutcome wlLogin =
        accountService.loginWithPassword(ALLOWED_EMAIL, "StrongPass123", "127.0.0.1");
    assertFalse(wlLogin.isSuccess());
    assertEquals(403, wlLogin.httpStatus());

    String validHash = encodePbkdf2("StrongPass123");
    when(jdbcTemplate.queryForList(
        eq("SELECT * FROM tw_admin_account WHERE LOWER(username) = ? OR LOWER(email) = ? ORDER BY id ASC LIMIT 1"),
        eq("sso_user"), eq("sso_user")))
        .thenReturn(List.of(Map.of(
            "id", 8L,
            "username", "sso_user",
            "email", "sso_user@example.com",
            "display_name", "SSO User",
            "password_hash", validHash,
            "role", "SUPER_ADMIN",
            "source", "GOOGLE_SSO",
            "status", "ACTIVE")));
    TianwenAdminAccountService.LoginOutcome ssoLogin =
        accountService.loginWithPassword("sso_user", "StrongPass123", "127.0.0.1");
    assertFalse(ssoLogin.isSuccess());
    assertEquals(403, ssoLogin.httpStatus());

    // 5. resolveSession 不会把本地 MANUAL 令牌仅因 email 命中白名单就自动提权为 SUPER_ADMIN
    when(jdbcTemplate.queryForList(anyString(), any(), any(), any())).thenReturn(List.of());
    String forgedLocalToken = sessionHelper.signSessionToken(
        "local_user", ALLOWED_EMAIL, "Local", "", "ADMIN", "MANUAL", "dummy-fp", 3600L);
    MockHttpServletRequest req = new MockHttpServletRequest();
    req.addHeader("Authorization", "Bearer " + forgedLocalToken);
    TianwenAdminSessionHelper.AdminSession resolved = sessionHelper.resolveSession(req);
    assertFalse(resolved.isAllowed());
    assertEquals(TianwenAdminSessionHelper.SessionState.FORBIDDEN, resolved.state);

    // 6. 仅经验证的 GOOGLE_SSO 令牌才允许以白名单 SUPER_ADMIN 身份通过
    String ssoSessionToken = sessionHelper.signSessionToken(
        ALLOWED_EMAIL, ALLOWED_EMAIL, "Owner", "", "SUPER_ADMIN", "GOOGLE_SSO", "", 3600L);
    MockHttpServletRequest ssoReq = new MockHttpServletRequest();
    ssoReq.addHeader("Authorization", "Bearer " + ssoSessionToken);
    TianwenAdminSessionHelper.AdminSession ssoResolved = sessionHelper.resolveSession(ssoReq);
    assertTrue(ssoResolved.isAllowed());
    assertEquals("SUPER_ADMIN", ssoResolved.role);
    assertEquals("GOOGLE_SSO", ssoResolved.source);
  }

  @Test
  void sensitiveEndpoints_enforceSuperAdminRoleAndRejectRegularAdmin() throws Exception {
    String pwdHash = encodePbkdf2("AdminPass123");
    String adminFp = TianwenAdminSessionHelper.computeSessionFingerprint(pwdHash, "ACTIVE");
    Map<String, Object> regularAdminRow = new LinkedHashMap<>();
    regularAdminRow.put("id", 21L);
    regularAdminRow.put("username", "ops_staff");
    regularAdminRow.put("email", "ops@example.com");
    regularAdminRow.put("display_name", "Ops Staff");
    regularAdminRow.put("password_hash", pwdHash);
    regularAdminRow.put("role", "ADMIN");
    regularAdminRow.put("source", "MANUAL");
    regularAdminRow.put("status", "ACTIVE");

    when(jdbcTemplate.queryForList(
        eq("SELECT id, username, email, display_name, password_hash, role, source, status, updated_at "
            + "FROM tw_admin_account "
            + "WHERE LOWER(username) = ? OR LOWER(email) = ? OR LOWER(username) = ? "
            + "ORDER BY id ASC LIMIT 1"),
        eq("ops_staff"), eq("ops@example.com"), eq("ops@example.com")))
        .thenReturn(List.of(regularAdminRow));

    String regularToken = sessionHelper.signSessionToken(
        "ops_staff", "ops@example.com", "Ops Staff", "", "ADMIN", "MANUAL", adminFp, 3600L);

    // 普通 ADMIN 访问 8 个敏感管理接口一律返回 403
    h5MockMvc.perform(get("/api/h5/admin/accounts").header("Authorization", "Bearer " + regularToken))
        .andExpect(status().isForbidden());
    h5MockMvc.perform(post("/api/h5/admin/accounts/create")
            .header("Authorization", "Bearer " + regularToken)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{}"))
        .andExpect(status().isForbidden());
    h5MockMvc.perform(post("/api/h5/admin/accounts/review")
            .header("Authorization", "Bearer " + regularToken)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{}"))
        .andExpect(status().isForbidden());
    h5MockMvc.perform(post("/api/h5/admin/accounts/status")
            .header("Authorization", "Bearer " + regularToken)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{}"))
        .andExpect(status().isForbidden());
    h5MockMvc.perform(post("/api/h5/admin/accounts/reset-password")
            .header("Authorization", "Bearer " + regularToken)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{}"))
        .andExpect(status().isForbidden());
    h5MockMvc.perform(post("/api/h5/admin/users/100/adjust")
            .header("Authorization", "Bearer " + regularToken)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{}"))
        .andExpect(status().isForbidden());
    h5MockMvc.perform(post("/api/h5/admin/withdraws/100/review")
            .header("Authorization", "Bearer " + regularToken)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{}"))
        .andExpect(status().isForbidden());
    h5MockMvc.perform(post("/api/h5/admin/pass-codes/generate")
            .header("Authorization", "Bearer " + regularToken)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{}"))
        .andExpect(status().isForbidden());

    // 超级管理员（GOOGLE_SSO 白名单）访问上述敏感接口允许通过
    String superToken = sessionHelper.signSessionToken(
        ALLOWED_EMAIL, ALLOWED_EMAIL, "Owner", "", "SUPER_ADMIN", "GOOGLE_SSO", "", 3600L);
    h5MockMvc.perform(post("/api/h5/admin/users/100/adjust")
            .header("Authorization", "Bearer " + superToken)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{}"))
        .andExpect(status().isOk());
    h5MockMvc.perform(post("/api/h5/admin/withdraws/100/review")
            .header("Authorization", "Bearer " + superToken)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{}"))
        .andExpect(status().isOk());
    h5MockMvc.perform(post("/api/h5/admin/pass-codes/generate")
            .header("Authorization", "Bearer " + superToken)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{}"))
        .andExpect(status().isOk());
  }

  @Test
  void proxyIpAndHostSpoofing_areRejectedForUntrustedPeersAndDisallowedDomains() throws Exception {
    assertTrue(IpUtils.isTrustedProxy("127.0.0.1"));
    assertTrue(IpUtils.isTrustedProxy("::1"));
    assertTrue(IpUtils.isTrustedProxy("0:0:0:0:0:0:0:1"));
    assertTrue(IpUtils.isTrustedProxy("10.0.0.5"));
    assertTrue(IpUtils.isTrustedProxy("172.16.0.1"));
    assertTrue(IpUtils.isTrustedProxy("172.31.255.254"));
    assertTrue(IpUtils.isTrustedProxy("192.168.1.10"));
    assertFalse(IpUtils.isTrustedProxy("203.0.113.5"));
    assertFalse(IpUtils.isTrustedProxy("172.32.0.1"));
    assertFalse(IpUtils.isTrustedProxy("172.15.255.255"));

    // 非受信任公网直连请求不能伪造 X-Forwarded-For / CF-Connecting-IP
    MockHttpServletRequest untrustedReq = new MockHttpServletRequest();
    untrustedReq.setRemoteAddr("203.0.113.5");
    untrustedReq.addHeader("CF-Connecting-IP", "1.2.3.4");
    untrustedReq.addHeader("X-Real-IP", "5.6.7.8");
    untrustedReq.addHeader("X-Forwarded-For", "9.9.9.9");
    assertEquals("203.0.113.5", IpUtils.getIpAddr(untrustedReq));

    // 受信任反代请求正常提取真实客户端 IP
    MockHttpServletRequest trustedReq = new MockHttpServletRequest();
    trustedReq.setRemoteAddr("10.0.0.8");
    trustedReq.addHeader("CF-Connecting-IP", "198.51.100.42");
    assertEquals("198.51.100.42", IpUtils.getIpAddr(trustedReq));

    // X-Forwarded-Host 指向恶意域名时禁止拼入回跳地址
    h5MockMvc.perform(get("/api/h5/admin/auth/google")
            .header("X-Forwarded-Host", "evil.example.com")
            .header("Host", "evil.example.com")
            .header("X-Forwarded-Proto", "https"))
        .andExpect(status().isFound())
        .andExpect(header().string("Location", not(containsString("evil.example.com"))))
        .andExpect(header().string("Location", containsString("sports.kitspry.com")));

    // SysLoginController 拒绝伪造 Origin + 对应 aud 的 SSO 令牌
    String evilAudToken = signSsoToken(ALLOWED_EMAIL, "https://evil.example.com");
    sysMockMvc.perform(post("/auth/sso-login")
            .contentType(MediaType.APPLICATION_JSON)
            .header("Origin", "https://evil.example.com")
            .header("X-Forwarded-Host", "evil.example.com")
            .content(JSON.toJSONString(Map.of("ssoToken", evilAudToken))))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void revocableSessions_invalidateTianwenTokensOnLogoutResetPwdDisableAndRuoYiTokenService()
      throws Exception {
    // 1. 天问管理员注销后，原 Cookie/Bearer 令牌无法重放
    String ssoToken = sessionHelper.signSessionToken(
        ALLOWED_EMAIL, ALLOWED_EMAIL, "Owner", "", "SUPER_ADMIN", "GOOGLE_SSO", "", 3600L);
    MvcResult logoutRes = h5MockMvc.perform(post("/api/h5/admin/auth/logout")
            .cookie(new Cookie("tw_admin_session", ssoToken)))
        .andExpect(status().isOk())
        .andReturn();
    assertEquals(0, logoutRes.getResponse().getCookie("tw_admin_session").getMaxAge());

    h5MockMvc.perform(get("/api/h5/admin/predictions")
            .header("Authorization", "Bearer " + ssoToken))
        .andExpect(status().isUnauthorized());

    // 2. 天问本地管理员密码被重置或停用后，旧令牌因指纹变更与吊销时间戳立即失效
    String hash1 = encodePbkdf2("OldPassword123");
    String hash2 = encodePbkdf2("NewPassword456");
    String fp1 = TianwenAdminSessionHelper.computeSessionFingerprint(hash1, "ACTIVE");

    Map<String, Object> mutableRow = new LinkedHashMap<>();
    mutableRow.put("id", 33L);
    mutableRow.put("username", "local_admin");
    mutableRow.put("email", "local@example.com");
    mutableRow.put("display_name", "Local Admin");
    mutableRow.put("password_hash", hash1);
    mutableRow.put("role", "ADMIN");
    mutableRow.put("source", "MANUAL");
    mutableRow.put("status", "ACTIVE");

    when(jdbcTemplate.queryForList(
        eq("SELECT id, username, email, display_name, password_hash, role, source, status, updated_at "
            + "FROM tw_admin_account "
            + "WHERE LOWER(username) = ? OR LOWER(email) = ? OR LOWER(username) = ? "
            + "ORDER BY id ASC LIMIT 1"),
        eq("local_admin"), eq("local@example.com"), eq("local@example.com")))
        .thenAnswer(inv -> List.of(new LinkedHashMap<>(mutableRow)));
    when(jdbcTemplate.queryForList(
        eq("SELECT * FROM tw_admin_account WHERE id = ? LIMIT 1"), eq(33L)))
        .thenAnswer(inv -> List.of(new LinkedHashMap<>(mutableRow)));

    String localToken = sessionHelper.signSessionToken(
        "local_admin", "local@example.com", "Local Admin", "", "ADMIN", "MANUAL", fp1, 3600L);
    MockHttpServletRequest localReq = new MockHttpServletRequest();
    localReq.addHeader("Authorization", "Bearer " + localToken);
    assertTrue(sessionHelper.resolveSession(localReq).isAllowed());

    // 模拟管理员重置密码并更新数据库哈希
    accountService.resetAccountPassword(Map.of("id", 33L, "newPassword", "NewPassword456"), ALLOWED_EMAIL, "127.0.0.1");
    mutableRow.put("password_hash", hash2);
    assertEquals(TianwenAdminSessionHelper.SessionState.UNAUTHENTICATED,
        sessionHelper.resolveSession(localReq).state);

    // 使用新密码重新签发令牌后正常生效，随后停用账号再重新启用，停用前令牌仍保持失效
    String fp2 = TianwenAdminSessionHelper.computeSessionFingerprint(hash2, "ACTIVE");
    String freshToken = sessionHelper.signSessionToken(
        "local_admin", "local@example.com", "Local Admin", "", "ADMIN", "MANUAL", fp2, 3600L);
    MockHttpServletRequest freshReq = new MockHttpServletRequest();
    freshReq.addHeader("Authorization", "Bearer " + freshToken);
    assertTrue(sessionHelper.resolveSession(freshReq).isAllowed());

    TianwenAdminSessionHelper.AdminSession superSession = new TianwenAdminSessionHelper.AdminSession(
        TianwenAdminSessionHelper.SessionState.ALLOWED, ALLOWED_EMAIL, "Owner", "", ALLOWED_EMAIL, "SUPER_ADMIN", "GOOGLE_SSO");
    accountService.updateAccountStatus(Map.of("id", 33L, "status", "DISABLED"), superSession, "127.0.0.1");
    mutableRow.put("status", "DISABLED");
    assertFalse(sessionHelper.resolveSession(freshReq).isAllowed());
    mutableRow.put("status", "ACTIVE");
    assertEquals(TianwenAdminSessionHelper.SessionState.UNAUTHENTICATED,
        sessionHelper.resolveSession(freshReq).state);

    // 3. RuoYi TokenService 吊销后拒绝旧 JWT，重新签发的新 JWT 正常通过
    Map<String, Object> redisStore = new ConcurrentHashMap<>();
    RedisCache redisCache = mock(RedisCache.class);
    doAnswer(inv -> {
      redisStore.put(inv.getArgument(0), inv.getArgument(1));
      return null;
    }).when(redisCache).setCacheObject(anyString(), any(), anyInt(), any(TimeUnit.class));
    when(redisCache.getCacheObject(anyString())).thenAnswer(inv -> redisStore.get(inv.getArgument(0)));
    when(redisCache.deleteObject(anyString())).thenAnswer(inv -> redisStore.remove(inv.getArgument(0)) != null);
    when(redisCache.keys(anyString())).thenAnswer(inv -> new HashMap<>(redisStore).keySet());

    TokenService realTokenService = new TokenService() {
      @Override
      public void setUserAgent(LoginUser loginUser) {
        // 单元测试无需 ServletRequestContext
      }
    };
    ReflectionTestUtils.setField(realTokenService, "header", "Authorization");
    ReflectionTestUtils.setField(realTokenService, "secret", "ruoyi-unit-test-secret-key-0123456789abcdef");
    ReflectionTestUtils.setField(realTokenService, "expireTime", 30);
    ReflectionTestUtils.setField(realTokenService, "redisCache", redisCache);

    SysUser u = new SysUser();
    u.setUserId(99L);
    u.setUserName("tester");
    LoginUser lu1 = new LoginUser(99L, 100L, u, Set.of("*:*:*"));
    String jwt1 = realTokenService.createToken(lu1);

    MockHttpServletRequest ruoyiReq1 = new MockHttpServletRequest();
    ruoyiReq1.addHeader("Authorization", "Bearer " + jwt1);
    assertNotNull(realTokenService.getLoginUser(ruoyiReq1));

    realTokenService.revokeUserTokens(99L);
    assertNull(realTokenService.getLoginUser(ruoyiReq1));

    LoginUser lu2 = new LoginUser(99L, 100L, u, Set.of("*:*:*"));
    String jwt2 = realTokenService.createToken(lu2);
    MockHttpServletRequest ruoyiReq2 = new MockHttpServletRequest();
    ruoyiReq2.addHeader("Authorization", "Bearer " + jwt2);
    assertNotNull(realTokenService.getLoginUser(ruoyiReq2));
  }

  private static String encodePbkdf2(String rawPassword) {
    String salt = TianwenPasswordUtil.randomSalt();
    return "pbkdf2$" + salt + "$" + TianwenPasswordUtil.hash(rawPassword, salt);
  }

  private static String signSsoToken(String email, String aud) throws Exception {
    long now = System.currentTimeMillis() / 1000L;
    JSONObject payload = new JSONObject();
    payload.put("iss", "auth.kitspry.com");
    payload.put("sub", "google-sub-1");
    payload.put("email", email);
    payload.put("email_verified", true);
    payload.put("is_admin", true);
    payload.put("name", "Admin Tester");
    payload.put("picture", "");
    payload.put("aud", aud);
    payload.put("iat", now - 10);
    payload.put("exp", now + 120);
    String bodyB64 = Base64.getUrlEncoder()
        .withoutPadding()
        .encodeToString(payload.toJSONString().getBytes(StandardCharsets.UTF_8));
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
