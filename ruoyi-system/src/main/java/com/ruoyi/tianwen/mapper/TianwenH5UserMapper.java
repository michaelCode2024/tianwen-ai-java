package com.ruoyi.tianwen.mapper;

import com.ruoyi.tianwen.domain.TianwenH5User;
import org.apache.ibatis.annotations.Param;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

public interface TianwenH5UserMapper {

    TianwenH5User selectById(Long id);

    TianwenH5User selectByPhone(String phone);

    int insert(TianwenH5User user);

    /** 同步更新用户的昵称与头像地址。 */
    int updateProfile(
            @Param("id") Long id,
            @Param("nickname") String nickname,
            @Param("avatar") String avatar
    );

    int updatePassword(
            @Param("id") Long id,
            @Param("passwordHash") String passwordHash,
            @Param("salt") String salt
    );

    /**
     * 更新用户登录密码并清除自动生成密码标记。
     *
     * @param id 用户 ID
     * @param passwordHash BCrypt 密码哈希
     * @param salt 盐值（BCrypt 传空字符串）
     * @return 受影响行数
     */
    int updatePasswordAndClearAuto(
            @Param("id") Long id,
            @Param("passwordHash") String passwordHash,
            @Param("salt") String salt
    );

    int updateAsset(
            @Param("id") Long id,
            @Param("balance") BigDecimal balance,
            @Param("freeViewsRemaining") Integer freeViewsRemaining
    );

    int addFreeViews(
            @Param("id") Long id,
            @Param("delta") Integer delta
    );

    /**
     * 原子增加用户抵扣积分余额。
     *
     * @param id 用户 ID
     * @param delta 增加积分数（正数）
     * @return 受影响行数
     */
    int addDeductPoints(
            @Param("id") Long id,
            @Param("delta") Integer delta
    );

    /**
     * 原子扣减用户抵扣积分余额，仅当可用积分大于等于扣减值时生效。
     *
     * @param id 用户 ID
     * @param points 扣减积分数
     * @return 受影响行数；返回 0 表示积分不足
     */
    int deductPoints(
            @Param("id") Long id,
            @Param("points") Integer points
    );

    int decrementFreeView(Long id);

    /**
     * 原子增加用户 U 钱包余额。
     *
     * @param id 用户 ID
     * @param delta 增加金额（正数）
     * @return 受影响行数
     */
    int addBalance(
            @Param("id") Long id,
            @Param("delta") BigDecimal delta
    );

    /**
     * 原子扣减用户 U 钱包余额，仅当当前余额大于等于扣减金额时生效。
     *
     * @param id 用户 ID
     * @param amount 扣减金额
     * @return 受影响行数；返回 0 表示余额不足或用户不存在
     */
    int deductBalance(
            @Param("id") Long id,
            @Param("amount") BigDecimal amount
    );

    /**
     * 查询指定用户的最近账户资金与权益变动流水。
     *
     * @param userId 用户 ID
     * @param limit 返回条数上限
     * @return 流水记录列表
     */
    List<Map<String, Object>> selectAccountLogs(
            @Param("userId") Long userId,
            @Param("limit") int limit
    );

    /**
     * 为第三阶段管理后台预留。
     * 当前也可以直接从SQL测试会员。
     */
    int updateVip(
            @Param("id") Long id,
            @Param("vipLevel") Integer vipLevel,
            @Param("vipStartAt") LocalDateTime vipStartAt,
            @Param("vipExpireAt") LocalDateTime vipExpireAt
    );

    /**
     * 原子顺延用户会员到期时间与等级，避免并发购买时后写入覆盖前一次累加天数。
     *
     * @param id 用户 ID
     * @param vipLevel 购买会员等级
     * @param addDays 累加有效天数
     * @return 受影响行数
     */
    int extendVipAtomic(
            @Param("id") Long id,
            @Param("vipLevel") Integer vipLevel,
            @Param("addDays") Integer addDays
    );

    List<Map<String, Object>> selectAdminList(
            @Param("q") String q,
            @Param("offset") int offset,
            @Param("limit") int limit
    );

    long countAdminList(
            @Param("q") String q
    );

    int insertAccountLog(
            @Param("userId") Long userId,
            @Param("balanceDelta") BigDecimal balanceDelta,
            @Param("freeViewsDelta") Integer freeViewsDelta,
            @Param("balanceAfter") BigDecimal balanceAfter,
            @Param("freeViewsAfter") Integer freeViewsAfter,
            @Param("remark") String remark,
            @Param("adminUsername") String adminUsername
    );
}
