package com.ruoyi.tianwen.dto;

import java.math.BigDecimal;
import lombok.Data;

/**
 * U 钱包链上提现申请请求参数。
 */
@Data
public class WithdrawRequest {

    /** 提币网络标识（tron、arb、bsc）。 */
    private String chainKey;

    /** 提币币种（USDT 或 USDC）。 */
    private String coin;

    /** 目标链上收款钱包地址。 */
    private String toAddress;

    /** 申请提现金额（USD 等值，最低 10）。 */
    private BigDecimal amount;

    /** 客户端语言（zh 或 en）。 */
    private String lang;
}
