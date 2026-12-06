package com.ruoyi.tianwen.service;

import com.ruoyi.tianwen.domain.TianwenH5User;

import java.util.Map;

public interface ITianwenRecommendationService {

    Map<String,Object> list(
            Map<String,String> query,
            TianwenH5User user
    );

    Map<String,Object> stats(
            Map<String,String> query
    );

    Map<String,Object> homeLatest(
            Map<String,String> query,
            TianwenH5User user
    );

    /**
     * V18推荐详情：
     * item    当前推荐
     * history 同场其它推荐
     * match   比赛/结算摘要
     */
    Map<String,Object> detail(
            String recommendationId,
            Map<String,String> query,
            TianwenH5User user
    );

    Map<String, Object> predictions(String date, String model, TianwenH5User user);

    Map<String, Object> predictions(String date, String model, Integer days, TianwenH5User user);

    /**
     * 获取指定日期范围、模型、球类及排序方式的赛前预测列表。
     *
     * @param date 起始日期（YYYY-MM-DD）
     * @param model 模型标识（jiebao / nami）
     * @param days 跨越天数（1~7）
     * @param sport 球类过滤（all / football / basketball）
     * @param sortBy 排序方式（hot / rate / match_time）
     * @param user 当前登录用户，用于判断解锁权限
     * @return 赛前预测响应结果
     */
    Map<String, Object> predictions(
            String date, String model, Integer days, String sport, String sortBy, TianwenH5User user);

    Map<String, Object> exportPredictions(String date, String model);

    Map<String, Object> adminPredictions(String date, String model);

    Map<String, Object> adminPredictionDetail(String model, String matchId);

    Map<String,Object> adminList(
            Map<String,String> query
    );

    Map<String,Object> updateOverride(
            String recommendationId,
            Map<String,Object> fields,
            String adminUsername
    );

    Map<String,Object> resetOverride(
            String recommendationId
    );

    Map<String,Object> legacyRecommendations(
            Map<String,String> query
    );

    Map<String,Object> summary(
            Map<String,String> query
    );

    Map<String,Object> review(
            Map<String,String> query
    );

    Map<String, Object> collectAiAnalysisCandidates(
            int includeSettledHours,
            int limit
    );

    Map<String, Object> saveAdminAiAnalysis(
            String recommendationId,
            Map<String, Object> fields,
            String adminUsername
    );
}
