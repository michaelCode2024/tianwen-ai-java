package com.ruoyi.tianwen.mapper;

import com.ruoyi.tianwen.domain.TianwenUnlock;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Param;

public interface TianwenUnlockMapper {

  boolean isPublished(@Param("recommendationId") Long recommendationId);

  TianwenUnlock selectOne(
      @Param("userId") Long userId, @Param("recommendationId") String recommendationId);

  List<String> selectUnlockedIds(@Param("userId") Long userId);

  List<String> selectUnlockedMatchIds(
      @Param("userId") Long userId, @Param("matchIds") Collection<String> matchIds);

  /**
   * 查询用户已解锁推荐的历史记录列表，关联赛事基础信息按解锁时间倒序返回。
   *
   * @param userId 用户 ID
   * @param limit 返回条数上限
   * @return 已解锁赛事历史记录列表
   */
  List<Map<String, Object>> selectUnlockedHistory(
      @Param("userId") Long userId, @Param("limit") int limit);

  int insert(TianwenUnlock unlock);

  /** 唯一索引 + INSERT IGNORE。 返回1：本次插入；返回0：已存在。 */
  int insertIgnore(
      @Param("userId") Long userId,
      @Param("recommendationId") String recommendationId,
      @Param("unlockType") String unlockType,
      @Param("amount") BigDecimal amount);
}
