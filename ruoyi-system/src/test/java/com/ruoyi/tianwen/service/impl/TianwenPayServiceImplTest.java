package com.ruoyi.tianwen.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.tianwen.config.TianwenPayProperties;
import com.ruoyi.tianwen.domain.TianwenH5User;
import com.ruoyi.tianwen.domain.TianwenPayOrder;
import com.ruoyi.tianwen.domain.TianwenWithdrawOrder;
import com.ruoyi.tianwen.dto.BalancePayRequest;
import com.ruoyi.tianwen.dto.WithdrawRequest;
import com.ruoyi.tianwen.mapper.TianwenH5UserMapper;
import com.ruoyi.tianwen.mapper.TianwenPayOrderMapper;
import com.ruoyi.tianwen.mapper.TianwenUnlockMapper;
import com.ruoyi.tianwen.mapper.TianwenWithdrawMapper;
import com.ruoyi.tianwen.service.ITianwenUserService;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * U 钱包储值履约、余额秒付扣款与提现地址校验单元测试。
 */
class TianwenPayServiceImplTest {

    private TianwenPayProperties payProperties;
    private TianwenPayOrderMapper payOrderMapper;
    private TianwenH5UserMapper userMapper;
    private TianwenUnlockMapper unlockMapper;
    private TianwenWithdrawMapper withdrawMapper;
    private ITianwenUserService userService;
    private TianwenPayServiceImpl payService;

    @BeforeEach
    void setUp() {
        payProperties = new TianwenPayProperties();
        payOrderMapper = mock(TianwenPayOrderMapper.class);
        userMapper = mock(TianwenH5UserMapper.class);
        unlockMapper = mock(TianwenUnlockMapper.class);
        withdrawMapper = mock(TianwenWithdrawMapper.class);
        userService = mock(ITianwenUserService.class);
        payService = new TianwenPayServiceImpl(
                payProperties, payOrderMapper, userMapper, unlockMapper, withdrawMapper, userService);
    }

    private TianwenH5User sampleUser(BigDecimal balance) {
        TianwenH5User u = new TianwenH5User();
        u.setId(1001L);
        u.setPhone("13800138000");
        u.setBalance(balance);
        u.setFreeViewsRemaining(2);
        u.setVipLevel(0);
        return u;
    }

    @Test
    void fulfillOrder_topup30_creditsBalanceAndFreeViewIdempotently() {
        TianwenPayOrder order = new TianwenPayOrder();
        order.setMchOrderNo("TW202612010001");
        order.setUserId(1001L);
        order.setOrderType("wallet_topup");
        order.setPlanCode("topup_30");
        order.setUsdAmount(new BigDecimal("30.00"));

        when(payOrderMapper.markPaidAndFulfill(
                eq("TW202612010001"), any(), any(), any(), any(), any())).thenReturn(1, 0);
        when(userMapper.selectById(1001L)).thenReturn(sampleUser(new BigDecimal("30.00")));

        payService.fulfillOrder(order, "GW1", "tron", "USDT", "30", "0xabc");
        // 第二次重复回调应被幂等拦截
        payService.fulfillOrder(order, "GW1", "tron", "USDT", "30", "0xabc");

        verify(userMapper).addBalance(1001L, new BigDecimal("30.00"));
        verify(userMapper).addFreeViews(1001L, 1);
        verify(userMapper).insertAccountLog(
                eq(1001L), eq(new BigDecimal("30.00")), eq(1), any(), anyInt(), anyString(), eq("system_pay"));
        verify(userService).evictUserCacheById(1001L);
    }

    @Test
    void fulfillOrder_topup100_creditsBalanceAndGrantsVip() {
        TianwenPayOrder order = new TianwenPayOrder();
        order.setMchOrderNo("TW202612010002");
        order.setUserId(1001L);
        order.setOrderType("wallet_topup");
        order.setPlanCode("topup_100");
        order.setUsdAmount(new BigDecimal("100.00"));
        order.setVipLevel(1);
        order.setVipDays(30);

        when(payOrderMapper.markPaidAndFulfill(
                eq("TW202612010002"), any(), any(), any(), any(), any())).thenReturn(1);
        when(userMapper.selectById(1001L)).thenReturn(sampleUser(new BigDecimal("100.00")));

        payService.fulfillOrder(order, "GW2", "arb", "USDT", "100", "0xdef");

        verify(userMapper).addBalance(1001L, new BigDecimal("100.00"));
        verify(userMapper).updateVip(eq(1001L), eq(1), any(), any());
    }

    @Test
    void balancePay_unlock_deductsBalanceAndUnlocksMatch() {
        TianwenH5User user = sampleUser(new BigDecimal("20.00"));
        when(userService.currentUser("tok")).thenReturn(user);
        when(unlockMapper.selectOne(1001L, "8888")).thenReturn(null);
        when(userMapper.deductBalance(1001L, new BigDecimal("1.50"))).thenReturn(1);
        when(userMapper.selectById(1001L)).thenReturn(sampleUser(new BigDecimal("18.50")));
        when(userService.buildPublicUser(any())).thenReturn(new LinkedHashMap<>());

        BalancePayRequest req = new BalancePayRequest();
        req.setPlanCode("unlock");
        req.setRecommendationId("8888");
        req.setLang("zh");

        Map<String, Object> res = payService.balancePay("tok", req);

        assertEquals(200, res.get("code"));
        verify(userMapper).deductBalance(1001L, new BigDecimal("1.50"));
        verify(unlockMapper).insertIgnore(eq(1001L), eq("8888"), eq("paid"), any());
        verify(payOrderMapper).markPaidAndFulfill(anyString(), anyString(), eq("wallet"), eq("USDT"), anyString(), isNull());
    }

    @Test
    void balancePay_insufficientBalance_throwsServiceException() {
        TianwenH5User user = sampleUser(new BigDecimal("0.50"));
        when(userService.currentUser("tok")).thenReturn(user);
        when(unlockMapper.selectOne(1001L, "8888")).thenReturn(null);
        when(userMapper.deductBalance(1001L, new BigDecimal("1.50"))).thenReturn(0);

        BalancePayRequest req = new BalancePayRequest();
        req.setPlanCode("unlock");
        req.setRecommendationId("8888");
        req.setLang("zh");

        assertThrows(ServiceException.class, () -> payService.balancePay("tok", req));
        verify(unlockMapper, never()).insertIgnore(anyLong(), anyString(), anyString(), any());
    }

    @Test
    void isValidWithdrawAddress_validatesTronAndEvmFormats() {
        assertTrue(TianwenPayServiceImpl.isValidWithdrawAddress("tron", "TQn9Y2khEsLJW1ChVWFMSMeRDow5KcbLSE"));
        assertFalse(TianwenPayServiceImpl.isValidWithdrawAddress("tron", "0x71C7656EC7ab88b098defB751B7401B5f6d8976F"));
        assertFalse(TianwenPayServiceImpl.isValidWithdrawAddress("tron", "TShort123"));

        assertTrue(TianwenPayServiceImpl.isValidWithdrawAddress("arb", "0x71C7656EC7ab88b098defB751B7401B5f6d8976F"));
        assertTrue(TianwenPayServiceImpl.isValidWithdrawAddress("bsc", "0x71C7656EC7ab88b098defB751B7401B5f6d8976F"));
        assertFalse(TianwenPayServiceImpl.isValidWithdrawAddress("arb", "TQn9Y2khEsLJW1ChVWFMSMeRDow5KcbLSE"));
        assertFalse(TianwenPayServiceImpl.isValidWithdrawAddress("eth", "0x71C7656EC7ab88b098defB751B7401B5f6d8976F"));
    }

    @Test
    void withdraw_validRequest_deductsBalanceAndCreatesPendingAuditOrder() {
        TianwenH5User user = sampleUser(new BigDecimal("50.00"));
        when(userService.currentUser("tok")).thenReturn(user);
        when(userMapper.deductBalance(1001L, new BigDecimal("25.00"))).thenReturn(1);
        when(userMapper.selectById(1001L)).thenReturn(sampleUser(new BigDecimal("25.00")));
        when(userService.buildPublicUser(any())).thenReturn(new LinkedHashMap<>());

        WithdrawRequest req = new WithdrawRequest();
        req.setChainKey("arb");
        req.setCoin("USDT");
        req.setToAddress("0x71C7656EC7ab88b098defB751B7401B5f6d8976F");
        req.setAmount(new BigDecimal("25.00"));
        req.setLang("zh");

        Map<String, Object> res = payService.withdraw("tok", req);

        assertEquals(200, res.get("code"));
        ArgumentCaptor<TianwenWithdrawOrder> captor = ArgumentCaptor.forClass(TianwenWithdrawOrder.class);
        verify(withdrawMapper).insert(captor.capture());
        TianwenWithdrawOrder saved = captor.getValue();
        assertNotNull(saved.getWithdrawNo());
        assertEquals("PENDING_AUDIT", saved.getStatus());
        assertEquals(new BigDecimal("0.1"), saved.getFee());
        assertEquals(new BigDecimal("24.90"), saved.getNetAmount());
    }

    @Test
    void fulfillOrder_and_balancePay_triggerPulseConversionAfterCommitAndFallback() {
        TianwenOpsAlertService mockOps = mock(TianwenOpsAlertService.class);
        TianwenPayServiceImpl paySvcWithOps = new TianwenPayServiceImpl(
                payProperties, payOrderMapper, userMapper, unlockMapper, withdrawMapper, userService, mockOps);

        TianwenPayOrder order = new TianwenPayOrder();
        order.setMchOrderNo("TW202612060101");
        order.setUserId(1001L);
        order.setOrderType("member");
        order.setPlanCode("vip");
        order.setUsdAmount(new BigDecimal("13.90"));

        when(payOrderMapper.markPaidAndFulfill(
                eq("TW202612060101"), any(), any(), any(), any(), any())).thenReturn(1);
        when(userMapper.selectById(1001L)).thenReturn(sampleUser(new BigDecimal("50.00")));

        // 1. 存在活跃事务同步时，应在事务提交后才调用 sendPulseConversionAsync
        TransactionSynchronizationManager.initSynchronization();
        try {
            paySvcWithOps.fulfillOrder(order, "GW101", "arb", "USDT", "13.90", "0x111");
            verify(mockOps, never()).sendPulseConversionAsync(any(), any(), any());
            for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
                sync.afterCommit();
            }
            verify(mockOps).sendPulseConversionAsync(eq(order), any(TianwenH5User.class), eq(new BigDecimal("13.90")));
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }

        // 2. 无活跃事务同步时，balancePay 应通过兜底路径立即触发 sendPulseConversionAsync
        clearInvocations(mockOps);
        when(userService.currentUser("tok")).thenReturn(sampleUser(new BigDecimal("50.00")));
        when(userMapper.deductBalance(1001L, new BigDecimal("13.90"))).thenReturn(1);
        when(userService.buildPublicUser(any())).thenReturn(new LinkedHashMap<>());

        BalancePayRequest req = new BalancePayRequest();
        req.setPlanCode("vip");
        req.setLang("en");
        paySvcWithOps.balancePay("tok", req);
        verify(mockOps).sendPulseConversionAsync(
                any(TianwenPayOrder.class), any(TianwenH5User.class), eq(new BigDecimal("13.90")));
    }
}
