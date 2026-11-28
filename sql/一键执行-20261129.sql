-- 天问体育 2026-11-29 数据库性能索引与盘口符号修复脚本
-- 1. 为 football_feature_snapshot 增加 (match_time, stage, model_platform) 联合索引，消除 7s 全表扫描
CREATE INDEX idx_snap_time_stage_platform
    ON football_feature_snapshot (match_time, stage, model_platform);

-- 2. 修正未开赛 AntScore 快照中被误存为正数的让球盘口符号（AntScore 正数代表主让，统一转为负数主让）
UPDATE football_feature_snapshot
   SET asia_line = -asia_line
 WHERE model_platform = 'antscore'
   AND match_time >= DATE_SUB(NOW(), INTERVAL 3 HOUR)
   AND asia_line IS NOT NULL
   AND asia_line != 0;

-- 3. 修正未开赛纳米模型历史推荐表中的同源亚盘符号（后续新抓取将直接以正确符号入库）
UPDATE football_ai_recommend_record
   SET handicap = -handicap
 WHERE model = 'nami'
   AND market = '亚盘'
   AND result_status = 0
   AND match_time >= DATE_SUB(NOW(), INTERVAL 3 HOUR)
   AND handicap IS NOT NULL
   AND handicap != 0;
