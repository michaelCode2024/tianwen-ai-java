package com.ruoyi.tianwen.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.tianwen.config.TianwenAiProperties;
import com.ruoyi.tianwen.config.TianwenPayProperties;
import com.ruoyi.tianwen.domain.TianwenH5User;
import com.ruoyi.tianwen.domain.TianwenPayOrder;
import com.ruoyi.tianwen.domain.TianwenWithdrawOrder;
import com.ruoyi.tianwen.dto.BalancePayRequest;
import com.ruoyi.tianwen.dto.WithdrawRequest;
import com.ruoyi.tianwen.mapper.TianwenCheckinMapper;
import com.ruoyi.tianwen.mapper.TianwenH5UserMapper;
import com.ruoyi.tianwen.mapper.TianwenPayOrderMapper;
import com.ruoyi.tianwen.mapper.TianwenSessionMapper;
import com.ruoyi.tianwen.mapper.TianwenUnlockMapper;
import com.ruoyi.tianwen.mapper.TianwenWithdrawMapper;
import com.ruoyi.tianwen.service.ITianwenUserService;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 天问体育 Telegram 运营通知、脱敏冷却、运维摘要接口及业务钩子单元测试。
 */
class TianwenOpsAlertServiceTest {

    private static final Executor DIRECT_EXECUTOR = Runnable::run;

    @Test
    void maskHelpers_redactPhoneEmailAndWalletAddresses() {
        assertEquals("138****8000", TianwenOpsAlertService.maskAccount("13800138000"));
        assertEquals("x16***@gmail.com", TianwenOpsAlertService.maskAccount("x1601046@gmail.com"));
        assertEquals("a***@example.com", TianwenOpsAlertService.maskAccount("ab@example.com"));
        assertEquals("TQn9...bLSE", TianwenOpsAlertService.maskAddress("TQn9Y2khEsLJW1ChVWFMSMeRDow5KcbLSE"));
        assertEquals("0x71...976F", TianwenOpsAlertService.maskAddress("0x71C7656EC7ab88b098defB751B7401B5f6d8976F"));
    }

    @Test
    void formatWhitespaceCardHtml_matchesEcosystemContract() {
        String card = TianwenOpsAlertService.formatWhitespaceCardHtml(
                "💰 【天问体育｜支付到账履约】",
                "SVIP会员月卡（$41.90） · 实收 41.9 USDT",
                List.of(
                        "• <b>所属系统：</b>天问体育 AI（<code>sports.kitspry.com</code>）",
                        "• <b>会员账号：</b><code>#1001 / 138****8000</code>",
                        "",
                        "• <b>到账时间：</b><code>2026-12-06 20:15:00</code>（北京时间）"));

        assertTrue(card.contains("<b>💰 【天问体育｜支付到账履约】</b>"));
        assertTrue(card.contains("<blockquote><b>📌 SVIP会员月卡（$41.90） · 实收 41.9 USDT</b></blockquote>"));
        assertTrue(card.contains("🕒 <code>2026-12-06 20:15:00</code>（北京时间）"));
        assertFalse(card.contains("13800138000"));
    }

    @Test
    void opsBridgeDispatch_sendsUnifiedCardAndSuppressesCooldownDuplicates() throws IOException {
        List<JSONObject> receivedPayloads = Collections.synchronizedList(new ArrayList<>());
        List<String> receivedKeys = Collections.synchronizedList(new ArrayList<>());
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/portal/ops-alert", exchange -> {
            byte[] bodyBytes = exchange.getRequestBody().readAllBytes();
            receivedKeys.add(exchange.getRequestHeaders().getFirst("x-ops-bridge-key"));
            receivedPayloads.add(JSON.parseObject(new String(bodyBytes, StandardCharsets.UTF_8)));
            byte[] resp = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, resp.length);
            exchange.getResponseBody().write(resp);
            exchange.close();
        });
        server.start();
        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            TianwenOpsAlertService alertService = new TianwenOpsAlertService(
                    baseUrl,
                    "unit-test-bridge-secret",
                    "",
                    "",
                    "https://sports.kitspry.com/tianwen-admin.html",
                    null,
                    DIRECT_EXECUTOR);

            TianwenH5User user = new TianwenH5User();
            user.setId(9527L);
            user.setPhone("x1601046@gmail.com");
            user.setFreeViewsRemaining(2);

            alertService.notifyUserRegistered(user, "Google SSO");
            // 相同用户注册事件在冷却窗口内不应重复投递
            alertService.notifyUserRegistered(user, "Google SSO");

            assertEquals(1, receivedPayloads.size());
            assertEquals("unit-test-bridge-secret", receivedKeys.get(0));
            JSONObject payload = receivedPayloads.get(0);
            assertEquals("🆕 【天问体育｜新用户注册】", payload.getString("title"));
            assertTrue(payload.getString("banner").contains("Google SSO"));
            String joinedLines = payload.getJSONArray("lines").toJavaList(String.class).toString();
            assertTrue(joinedLines.contains("x16***@gmail.com"));
            assertFalse(joinedLines.contains("x1601046@gmail.com"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void opsSummary_validatesKeyAndBuildsSection22Json() {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        when(jdbcTemplate.queryForObject(contains("FROM tw_h5_user WHERE DATE"), eq(Long.class), eq("2026-12-06")))
                .thenReturn(4L);
        when(jdbcTemplate.queryForObject(contains("FROM tw_h5_pay_order WHERE status = 'PAID'"), eq(Long.class), eq("2026-12-06")))
                .thenReturn(3L);
        when(jdbcTemplate.queryForObject(contains("FROM tw_h5_pay_order WHERE status = 'PAID'"), eq(BigDecimal.class), eq("2026-12-06")))
                .thenReturn(new BigDecimal("185.40"));
        when(jdbcTemplate.queryForObject(contains("FROM tw_h5_withdraw_order"), eq(Long.class)))
                .thenReturn(2L);
        when(jdbcTemplate.queryForObject(contains("FROM tw_h5_pay_order WHERE status = 'PENDING'"), eq(Long.class)))
                .thenReturn(1L);
        when(jdbcTemplate.queryForObject(eq("SELECT COUNT(1) FROM tw_h5_user"), eq(Long.class)))
                .thenReturn(128L);

        TianwenOpsAlertService svc = new TianwenOpsAlertService(
                "http://127.0.0.1:5180",
                "ops-secret-123",
                "",
                "",
                "https://sports.kitspry.com/tianwen-admin.html",
                jdbcTemplate,
                DIRECT_EXECUTOR);

        assertFalse(svc.isOpsBridgeAuthorized(null));
        assertFalse(svc.isOpsBridgeAuthorized("wrong-key"));
        assertTrue(svc.isOpsBridgeAuthorized("ops-secret-123"));

        Map<String, Object> summary = svc.buildOpsSummary("2026-12-06");
        assertEquals(Boolean.TRUE, summary.get("ok"));
        assertEquals("tianwen-ai", summary.get("project"));
        assertEquals("2026-12-06", summary.get("day"));
        assertEquals(4L, summary.get("newUsersToday"));
        assertEquals(3L, summary.get("paidOrdersToday"));
        assertEquals("$185.40 USDT", summary.get("paidAmountSummary"));
        assertEquals(2L, summary.get("pendingCount"));
        assertNotNull(summary.get("extra"));
    }

    @Test
    void userAndPayHooks_dispatchOpsAlertsOnRegisterPaidAndWithdraw() {
        TianwenOpsAlertService mockOps = mock(TianwenOpsAlertService.class);

        TianwenAiProperties aiProps = new TianwenAiProperties();
        TianwenH5UserMapper userMapper = mock(TianwenH5UserMapper.class);
        TianwenSessionMapper sessionMapper = mock(TianwenSessionMapper.class);
        TianwenUnlockMapper unlockMapper = mock(TianwenUnlockMapper.class);
        TianwenCheckinMapper checkinMapper = mock(TianwenCheckinMapper.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        TianwenUserServiceImpl userSvc = new TianwenUserServiceImpl(
                aiProps, userMapper, sessionMapper, unlockMapper, checkinMapper, jdbc, mockOps);

        when(userMapper.selectByPhone("13900139000")).thenReturn(null);
        when(userMapper.insert(any(TianwenH5User.class))).thenAnswer(inv -> {
            TianwenH5User u = inv.getArgument(0);
            u.setId(501L);
            return 1;
        });

        userSvc.register("13900139000", "secret123");
        verify(mockOps).notifyUserRegistered(any(TianwenH5User.class), eq("手机号注册"));

        // 已存在的 Google 用户再次登录不应重复触发新用户注册推送
        TianwenH5User existingGoogle = new TianwenH5User();
        existingGoogle.setId(502L);
        existingGoogle.setPhone("exist@example.com");
        existingGoogle.setNickname("Exist");
        existingGoogle.setAvatar("");
        when(userMapper.selectByPhone("exist@example.com")).thenReturn(existingGoogle);
        userSvc.loginOrRegisterByGoogle("exist@example.com", "Exist", "");
        verify(mockOps, never()).notifyUserRegistered(eq(existingGoogle), anyString());

        TianwenPayProperties payProps = new TianwenPayProperties();
        TianwenPayOrderMapper payOrderMapper = mock(TianwenPayOrderMapper.class);
        TianwenWithdrawMapper withdrawMapper = mock(TianwenWithdrawMapper.class);
        ITianwenUserService mockUserSvc = mock(ITianwenUserService.class);
        TianwenPayServiceImpl paySvc = new TianwenPayServiceImpl(
                payProps, payOrderMapper, userMapper, unlockMapper, withdrawMapper, mockUserSvc, mockOps);

        TianwenH5User buyer = new TianwenH5User();
        buyer.setId(501L);
        buyer.setPhone("13900139000");
        buyer.setBalance(new BigDecimal("100.00"));
        when(mockUserSvc.currentUser("tok")).thenReturn(buyer);
        when(mockUserSvc.buildPublicUser(any())).thenReturn(new LinkedHashMap<>());
        when(userMapper.deductBalance(501L, new BigDecimal("41.90"))).thenReturn(1);
        when(userMapper.selectById(501L)).thenReturn(buyer);

        BalancePayRequest payReq = new BalancePayRequest();
        payReq.setPlanCode("svip");
        payReq.setLang("zh");
        paySvc.balancePay("tok", payReq);
        verify(mockOps).notifyOrderPaid(any(TianwenPayOrder.class), any(TianwenH5User.class), eq("U钱包余额秒付"));

        when(userMapper.deductBalance(501L, new BigDecimal("20.00"))).thenReturn(1);
        WithdrawRequest wReq = new WithdrawRequest();
        wReq.setChainKey("tron");
        wReq.setCoin("USDT");
        wReq.setToAddress("TQn9Y2khEsLJW1ChVWFMSMeRDow5KcbLSE");
        wReq.setAmount(new BigDecimal("20.00"));
        wReq.setLang("zh");
        paySvc.withdraw("tok", wReq);
        verify(mockOps).notifyWithdrawRequested(any(TianwenWithdrawOrder.class), any(TianwenH5User.class));
    }

    @Test
    void pulseConversionDispatch_sendsSignedPayloadAndSwallowsErrors() throws IOException {
        List<JSONObject> receivedPayloads = Collections.synchronizedList(new ArrayList<>());
        List<String> pulseKeys = Collections.synchronizedList(new ArrayList<>());
        List<String> bridgeKeys = Collections.synchronizedList(new ArrayList<>());
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/pulse/conversion", exchange -> {
            byte[] bodyBytes = exchange.getRequestBody().readAllBytes();
            pulseKeys.add(exchange.getRequestHeaders().getFirst("x-pulse-key"));
            bridgeKeys.add(exchange.getRequestHeaders().getFirst("x-ops-bridge-key"));
            receivedPayloads.add(JSON.parseObject(new String(bodyBytes, StandardCharsets.UTF_8)));
            byte[] resp = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, resp.length);
            exchange.getResponseBody().write(resp);
            exchange.close();
        });
        server.createContext("/api/pulse/conversion-fail", exchange -> {
            exchange.sendResponseHeaders(500, 0);
            exchange.close();
        });
        server.start();
        try {
            int port = server.getAddress().getPort();
            TianwenOpsAlertService svc = new TianwenOpsAlertService(
                    "",
                    "bridge-secret-xyz",
                    "",
                    "",
                    "https://sports.kitspry.com/tianwen-admin.html",
                    "http://127.0.0.1:" + port + "/api/pulse/conversion",
                    "pulse-key-abc",
                    null,
                    DIRECT_EXECUTOR);

            TianwenPayOrder order = new TianwenPayOrder();
            order.setMchOrderNo("TW202612060099");
            order.setOrderType("member");
            order.setPlanCode("svip");
            order.setTitle("SVIP会员（30天）");
            order.setCoin("USDT");
            order.setChainKey("arb");
            order.setUsdAmount(new BigDecimal("41.90"));

            TianwenH5User user = new TianwenH5User();
            user.setId(808L);
            user.setPhone("buyer@example.com");

            Map<String, String> attr = Map.of(
                    "sid", "ks_sid_123",
                    "utmSource", "google",
                    "utmMedium", "cpc",
                    "utmCampaign", "sports_en",
                    "lang", "en");

            boolean ok = svc.sendPulseConversionSync(order, user, new BigDecimal("41.90"), attr);
            assertTrue(ok);
            assertEquals(1, receivedPayloads.size());
            assertEquals("pulse-key-abc", pulseKeys.get(0));
            assertEquals("bridge-secret-xyz", bridgeKeys.get(0));

            JSONObject body = receivedPayloads.get(0);
            assertEquals("sports.kitspry.com", body.getString("site"));
            assertEquals("TW202612060099", body.getString("orderNo"));
            assertEquals("svip", body.getString("plan"));
            assertEquals("USDT", body.getString("currency"));
            assertEquals("arb", body.getString("chainKey"));
            assertEquals("808", body.getString("uid"));
            assertEquals("buyer@example.com", body.getString("account"));
            assertEquals("ks_sid_123", body.getString("sid"));
            assertEquals("google", body.getString("utmSource"));
            assertEquals(Boolean.FALSE, body.getBoolean("isSandbox"));
            assertEquals(0, new BigDecimal("41.90").compareTo(body.getBigDecimal("amountUsd")));

            TianwenOpsAlertService failSvc = new TianwenOpsAlertService(
                    "",
                    "bridge-secret-xyz",
                    "",
                    "",
                    "",
                    "http://127.0.0.1:" + port + "/api/pulse/conversion-fail",
                    "",
                    null,
                    DIRECT_EXECUTOR);
            assertFalse(failSvc.sendPulseConversionSync(order, user, new BigDecimal("41.90"), null));
        } finally {
            server.stop(0);
        }
    }
}
