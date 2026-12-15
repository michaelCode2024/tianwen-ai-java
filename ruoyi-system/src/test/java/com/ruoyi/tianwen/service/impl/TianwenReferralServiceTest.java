package com.ruoyi.tianwen.service.impl;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.tianwen.domain.TianwenH5User;
import com.ruoyi.tianwen.mapper.TianwenH5UserMapper;
import com.ruoyi.tianwen.service.ITianwenUserService;
import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class TianwenReferralServiceTest {

    private TianwenReferralService service;
    private JdbcTemplate jdbcTemplate;
    private TianwenH5UserMapper userMapper;
    private ITianwenUserService userService;

    @BeforeEach
    void setUp() throws Exception {
        service = new TianwenReferralService();
        jdbcTemplate = mock(JdbcTemplate.class);
        userMapper = mock(TianwenH5UserMapper.class);
        userService = mock(ITianwenUserService.class);
        setField(service, "jdbcTemplate", jdbcTemplate);
        setField(service, "userMapper", userMapper);
        setField(service, "userService", userService);
    }

    @Test
    void inviteCodeRoundTrip() {
        String code = TianwenReferralService.encodeInviteCode(12345L);
        assertTrue(code.startsWith("TW"));
        assertEquals(12345L, TianwenReferralService.decodeInviteCode(code));
        assertEquals(12345L, TianwenReferralService.decodeInviteCode(code.toLowerCase()));
        assertEquals(88L, TianwenReferralService.decodeInviteCode("88"));
        assertNull(TianwenReferralService.decodeInviteCode("INVALID_CODE"));
    }

    @Test
    void bindInviterRejectsSelfReferral() {
        String ownCode = TianwenReferralService.encodeInviteCode(100L);
        ServiceException ex = assertThrows(
            ServiceException.class,
            () -> service.bindInviter(100L, ownCode, "h5")
        );
        assertTrue(ex.getMessage().contains("不能绑定自己"));
    }

    @Test
    void grantCommissionCreditsInviterWalletIdempotently() {
        Long inviterId = 10L;
        Long buyerId = 20L;
        when(jdbcTemplate.query(
                contains("SELECT inviter_user_id FROM tw_h5_referral"),
                any(RowMapper.class),
                eq(buyerId)))
            .thenReturn(List.of(inviterId));

        // 第一次订单插入返回 1 -> 正常入账 25% (100 * 0.25 = 25.00 U)
        when(jdbcTemplate.update(contains("INSERT IGNORE INTO tw_h5_referral_reward"), any(Object[].class)))
            .thenReturn(1)
            .thenReturn(0);

        TianwenH5User inviter = new TianwenH5User();
        inviter.setId(inviterId);
        inviter.setBalance(new BigDecimal("25.00"));
        inviter.setFreeViewsRemaining(2);
        when(userMapper.selectById(inviterId)).thenReturn(inviter);

        BigDecimal first = service.grantCommissionOnOrderPaid(buyerId, "TW_ORD_001", "member", new BigDecimal("100.00"));
        assertEquals(new BigDecimal("25.00"), first);
        verify(userMapper, times(1)).addBalance(inviterId, new BigDecimal("25.00"));

        // 同一订单号重复回调 -> INSERT IGNORE 返回 0，不重复加余额
        BigDecimal second = service.grantCommissionOnOrderPaid(buyerId, "TW_ORD_001", "member", new BigDecimal("100.00"));
        assertEquals(BigDecimal.ZERO, second);
        verify(userMapper, times(1)).addBalance(inviterId, new BigDecimal("25.00"));
    }

    @Test
    void grantCommissionSkipsWhenNoInviter() {
        when(jdbcTemplate.query(
                contains("SELECT inviter_user_id FROM tw_h5_referral"),
                any(RowMapper.class),
                eq(99L)))
            .thenReturn(Collections.emptyList());

        BigDecimal amount = service.grantCommissionOnOrderPaid(99L, "TW_ORD_002", "member", new BigDecimal("39.90"));
        assertEquals(BigDecimal.ZERO, amount);
        verify(userMapper, never()).addBalance(anyLong(), any());
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
