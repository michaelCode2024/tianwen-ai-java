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

    /** 客户端语言（zh 或 en）。 */
    private String lang;
}
