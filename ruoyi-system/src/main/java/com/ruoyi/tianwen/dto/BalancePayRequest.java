package com.ruoyi.tianwen.dto;

import lombok.Data;

/**
 * 使用 U 钱包余额秒付购买会员或解锁推荐的请求参数。
 */
@Data
public class BalancePayRequest {

    /** 套餐编码（unlock、vip、svip、king）。 */
    private String planCode;

    /** 单场解锁关联的推荐记录 ID。 */
    private String recommendationId;

    /** 是否使用抵扣积分进行部分折扣（仅单场解锁与会员订单可用，不可全额免费抵扣）。 */
    private Boolean usePoints;

    /** 客户端语言（zh 或 en）。 */
    private String lang;
}
