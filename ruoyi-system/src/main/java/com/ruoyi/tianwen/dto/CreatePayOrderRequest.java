package com.ruoyi.tianwen.dto;

import java.math.BigDecimal;
import lombok.Data;

/**
 * 创建链上支付或 U 钱包储值订单的请求参数。
 */
@Data
public class CreatePayOrderRequest {
    /** 套餐编码（unlock、vip、svip、king、topup_10/30/50/100、topup_custom）。 */
    private String planCode;
    /** 单场解锁关联的推荐记录 ID。 */
    private String recommendationId;
    /** 支付网络标识。 */
    private String chainKey;
    /** 支付稳定币种（USDT 或 USDC）。 */
    private String coin;
    /** 自定义储值金额（USD 等值，仅 topup_custom 使用）。 */
    private BigDecimal amountUsd;
    /** 是否使用抵扣积分进行部分折扣（仅单场解锁与会员订单可用，不可全额免费抵扣）。 */
    private Boolean usePoints;
    /** 客户端语言（zh 或 en）。 */
    private String lang;
}
