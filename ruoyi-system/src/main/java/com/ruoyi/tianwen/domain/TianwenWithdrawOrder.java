package com.ruoyi.tianwen.domain;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import lombok.Data;

/**
 * H5 用户 U 钱包提现订单实体，对应数据库表 tw_h5_withdraw_order。
 */
@Data
public class TianwenWithdrawOrder {

    /** 主键 ID。 */
    private Long id;

    /** 平台提现单号。 */
    private String withdrawNo;

    /** 关联的 H5 用户 ID。 */
    private Long userId;

    /** 提币网络标识（tron、arb、bsc）。 */
    private String chainKey;

    /** 提币币种（USDT 或 USDC）。 */
    private String coin;

    /** 接收提现资产的链上钱包地址。 */
    private String toAddress;

    /** 申请提现总额（USD 等值）。 */
    private BigDecimal amount;

    /** 链上网络手续费（USD 等值）。 */
    private BigDecimal fee;

    /** 扣除手续费后的预计实际到账金额。 */
    private BigDecimal netAmount;

    /** 提现单状态（PENDING_AUDIT、APPROVED、PAID、REJECTED）。 */
    private String status;

    /** 链上打款交易哈希，审核打款后回填。 */
    private String txHash;

    /** 审核备注或失败原因。 */
    private String remark;

    /** 创建时间。 */
    private LocalDateTime createdAt;

    /** 最近更新时间。 */
    private LocalDateTime updatedAt;
}
