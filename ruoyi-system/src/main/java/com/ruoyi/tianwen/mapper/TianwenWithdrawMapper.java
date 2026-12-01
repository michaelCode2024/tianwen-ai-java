package com.ruoyi.tianwen.mapper;

import com.ruoyi.tianwen.domain.TianwenWithdrawOrder;
import java.util.List;
import org.apache.ibatis.annotations.Param;

/**
 * U 钱包提现订单数据访问接口，负责 tw_h5_withdraw_order 表的建表、写入与查询。
 */
public interface TianwenWithdrawMapper {

    /**
     * 检查并自动创建 tw_h5_withdraw_order 表。
     */
    void ensureTable();

    /**
     * 插入一条新的提现申请记录。
     *
     * @param order 提现订单实体
     * @return 受影响行数
     */
    int insert(TianwenWithdrawOrder order);

    /**
     * 根据提现单号查询提现记录。
     *
     * @param withdrawNo 提现单号
     * @return 提现订单实体，不存在时返回 null
     */
    TianwenWithdrawOrder selectByWithdrawNo(@Param("withdrawNo") String withdrawNo);

    /**
     * 查询指定用户的最近提现记录，按创建时间倒序排列。
     *
     * @param userId 用户 ID
     * @param limit 返回条数上限
     * @return 提现订单列表
     */
    List<TianwenWithdrawOrder> selectByUser(@Param("userId") Long userId, @Param("limit") int limit);
}
