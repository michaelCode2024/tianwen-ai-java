package com.ruoyi.tianwen.service;

import com.ruoyi.tianwen.dto.BalancePayRequest;
import com.ruoyi.tianwen.dto.CreatePayOrderRequest;
import com.ruoyi.tianwen.dto.WithdrawRequest;
import java.util.Map;

/**
 * 天问 AI 链上支付、U 钱包储值、余额秒付与提现服务接口。
 */
public interface ITianwenPayService {

    /** 获取支付通道与套餐配置。 */
    Map<String, Object> getPayConfig();

    /** 创建链上支付或 U 钱包储值订单。 */
    Map<String, Object> createOrder(String bearerToken, CreatePayOrderRequest request, String requestOrigin);

    /** 查询订单详情并按需向收银台同步状态。 */
    Map<String, Object> getOrder(String bearerToken, String mchOrderNo, boolean sync, String lang);

    /** 查询当前用户的订单列表。 */
    Map<String, Object> listOrders(String bearerToken, String tab);

    /** 处理星汇支付网关异步回调通知。 */
    String handleNexaVaultWebhook(Map<String, Object> payload);

    /** 使用 U 钱包余额秒付解锁单场推荐或开通会员。 */
    Map<String, Object> balancePay(String bearerToken, BalancePayRequest request);

    /** 获取当前用户的 U 钱包余额、提现费率及最近流水与提现记录。 */
    Map<String, Object> getWallet(String bearerToken);

    /** 提交 U 钱包链上提现申请并扣减对应余额。 */
    Map<String, Object> withdraw(String bearerToken, WithdrawRequest request);
}
