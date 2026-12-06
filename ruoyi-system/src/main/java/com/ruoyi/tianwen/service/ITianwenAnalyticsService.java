package com.ruoyi.tianwen.service;

import java.util.Map;

public interface ITianwenAnalyticsService {

    /**
     * 战绩 V2：
     * overview + daily + bestMarket + bestRateBucket + bestModel
     */
    Map<String,Object> performance(
            Map<String,String> query
    );

    /**
     * 数据中心总览：
     * overview + rateDistribution + resultDistribution
     */
    Map<String,Object> dataOverview(
            Map<String,String> query
    );

    /**
     * 数据中心趋势分析。
     */
    Map<String,Object> dataTrend(
            Map<String,String> query
    );

    /**
     * 数据中心模型对比。
     */
    Map<String,Object> dataModels(
            Map<String,String> query
    );

    /**
     * 每日预测率汇总日报（含今日实时、昨日完场及近 N 天自然日明细）。
     *
     * @param query 查询参数（days 默认 14，支持可选 sport / model / min_rate）
     * @return 每日预测率日报响应对象
     */
    Map<String,Object> dailyReports(
            Map<String,String> query
    );
}
