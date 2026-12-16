package com.ruoyi.tianwen.mapper;

import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

/**
 * 战绩 V2 + 数据中心 V2 聚合查询。
 *
 * 公开赛前首发主推，单模型独立统计，综合视图按赛事去重。
 */
public interface TianwenAnalyticsMapper {

    List<Map<String,Object>> selectLeagueRanking(@Param("q") Map<String,Object> q);

    List<Map<String,Object>> selectAdminTiers(@Param("q") Map<String,Object> q);

    Map<String,Object> selectOverview(
            @Param("q") Map<String,Object> q
    );

    List<Map<String,Object>> selectDailyTrend(
            @Param("q") Map<String,Object> q
    );

    List<Map<String,Object>> selectMarketStats(
            @Param("q") Map<String,Object> q
    );

    List<Map<String,Object>> selectRateBucketStats(
            @Param("q") Map<String,Object> q
    );

    List<Map<String,Object>> selectModelStats(
            @Param("q") Map<String,Object> q
    );

    List<Map<String,Object>> selectResultDistribution(
            @Param("q") Map<String,Object> q
    );

    List<Map<String,Object>> selectRateDistribution(
            @Param("q") Map<String,Object> q
    );

    List<Map<String,Object>> selectSportStats(
            @Param("q") Map<String,Object> q
    );

    /**
     * 按自然日倒序聚合全站主推的每日预测率日报明细。
     *
     * @param q 包含时间窗口与可选筛选条件的查询参数
     * @return 每日预测率汇总行列表
     */
    List<Map<String,Object>> selectDailyReportSummary(
            @Param("q") Map<String,Object> q
    );
}
