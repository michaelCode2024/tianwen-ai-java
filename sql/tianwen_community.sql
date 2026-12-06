-- 天问体育 AI 观赛圈、赛事阵营投票与官方战报社区表及后台菜单初始化脚本
-- 执行方式：在 MySQL tianwen 库中幂等执行

CREATE TABLE IF NOT EXISTS tw_community_post (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL DEFAULT 0 COMMENT '发帖用户 ID（官方战报号为 0）',
    author_name VARCHAR(80) NOT NULL COMMENT '展示昵称',
    author_avatar VARCHAR(512) NOT NULL DEFAULT '' COMMENT '展示头像地址',
    author_badge VARCHAR(32) NOT NULL DEFAULT 'USER' COMMENT '作者徽章 USER / OFFICIAL_AI / VERIFIED_USER',
    is_official TINYINT(1) NOT NULL DEFAULT 0 COMMENT '是否官方战报动态 1=是 0=否',
    is_real_user TINYINT(1) NOT NULL DEFAULT 1 COMMENT '是否真实用户 1=是 0=否',
    post_type VARCHAR(32) NOT NULL DEFAULT 'USER_POST' COMMENT '动态类型 USER_POST / MATCH_PREVIEW / MATCH_RECAP',
    match_id VARCHAR(64) DEFAULT NULL COMMENT '关联赛事 match_id',
    recommendation_id VARCHAR(64) DEFAULT NULL COMMENT '关联推荐记录 ID',
    match_snapshot_json TEXT DEFAULT NULL COMMENT '服务端固化的真实赛事快照 JSON',
    content TEXT NOT NULL COMMENT '动态正文内容',
    like_count INT NOT NULL DEFAULT 0 COMMENT '点赞计数',
    comment_count INT NOT NULL DEFAULT 0 COMMENT '已审核通过的评论计数',
    is_pinned TINYINT(1) NOT NULL DEFAULT 0 COMMENT '是否置顶 1=是 0=否',
    status VARCHAR(20) NOT NULL DEFAULT 'APPROVED' COMMENT '审核状态 APPROVED / PENDING / HIDDEN / DELETED',
    unique_biz_key VARCHAR(128) DEFAULT NULL COMMENT '幂等业务唯一键（用于官方战报防重）',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    UNIQUE KEY uk_unique_biz_key (unique_biz_key),
    KEY idx_post_feed (status, is_pinned, created_at),
    KEY idx_post_match (match_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='天问体育观赛圈动态表';

CREATE TABLE IF NOT EXISTS tw_community_comment (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    target_type VARCHAR(20) NOT NULL COMMENT '评论挂载目标类型 POST / MATCH',
    post_id BIGINT DEFAULT NULL COMMENT '所属动态 ID（target_type=POST 时有值）',
    match_id VARCHAR(64) DEFAULT NULL COMMENT '所属赛事 ID（target_type=MATCH 时有值）',
    user_id BIGINT NOT NULL COMMENT '评论用户 ID',
    author_name VARCHAR(80) NOT NULL COMMENT '评论者昵称',
    author_avatar VARCHAR(512) NOT NULL DEFAULT '' COMMENT '评论者头像',
    parent_id BIGINT DEFAULT NULL COMMENT '父评论 ID（回复场景）',
    reply_to_name VARCHAR(80) NOT NULL DEFAULT '' COMMENT '被回复人昵称',
    content VARCHAR(1000) NOT NULL COMMENT '评论正文',
    like_count INT NOT NULL DEFAULT 0 COMMENT '点赞计数',
    is_real_user TINYINT(1) NOT NULL DEFAULT 1 COMMENT '是否真实用户 1=是 0=否',
    status VARCHAR(20) NOT NULL DEFAULT 'APPROVED' COMMENT '审核状态 APPROVED / HIDDEN / DELETED',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    KEY idx_cmt_post (post_id, status, created_at),
    KEY idx_cmt_match (match_id, status, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='天问体育观赛圈与赛事讨论评论表';

CREATE TABLE IF NOT EXISTS tw_community_reaction (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    target_type VARCHAR(20) NOT NULL COMMENT '互动类型 POST_LIKE / COMMENT_LIKE / MATCH_POLL',
    target_id VARCHAR(64) NOT NULL COMMENT '目标 ID（动态 ID / 评论 ID / 赛事 match_id）',
    user_id BIGINT NOT NULL COMMENT '互动用户 ID',
    choice VARCHAR(24) NOT NULL DEFAULT 'LIKE' COMMENT '互动选项 LIKE / HOME / DRAW / AWAY',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    UNIQUE KEY uk_reaction_user (target_type, target_id, user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='天问体育观赛圈点赞与赛事阵营投票表';

CREATE TABLE IF NOT EXISTS tw_community_config (
    config_key VARCHAR(64) NOT NULL PRIMARY KEY COMMENT '配置键名',
    config_value VARCHAR(512) NOT NULL COMMENT '配置值',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='天问体育观赛圈运行开关配置表';

INSERT IGNORE INTO tw_community_config (config_key, config_value) VALUES
('communityEnabled', 'true'),
('postingEnabled', 'true'),
('commentEnabled', 'true'),
('pollEnabled', 'true'),
('autoReportEnabled', 'true'),
('requireAudit', 'false'),
('tgNotifyEnabled', 'true');

-- 若依后台菜单幂等种子：挂载到天问业务父目录（若不存在则先创建天问业务目录）
INSERT INTO sys_menu (
    menu_name, parent_id, order_num, path, component, `query`, route_name,
    is_frame, is_cache, menu_type, visible, status, perms, icon, create_by, create_time, remark
)
SELECT
    '天问管理', 0, 5, 'tianwen', NULL, '', '',
    1, 0, 'M', '0', '0', '', 'peoples', 'admin', NOW(), '天问体育业务目录'
FROM DUAL
WHERE NOT EXISTS (
    SELECT 1 FROM sys_menu WHERE path = 'tianwen' AND menu_type = 'M'
);

SET @tw_parent_id = COALESCE(
    (SELECT menu_id FROM sys_menu WHERE path = 'tianwen' AND menu_type = 'M' ORDER BY menu_id ASC LIMIT 1),
    0
);

INSERT INTO sys_menu (
    menu_name, parent_id, order_num, path, component, `query`, route_name,
    is_frame, is_cache, menu_type, visible, status, perms, icon, create_by, create_time, remark
)
SELECT
    '观赛圈管理', @tw_parent_id, 30, 'community', 'tianwen/community/index', '', 'TianwenCommunity',
    1, 0, 'C', '0', '0', 'tianwen:community:list', 'message', 'admin', NOW(), '天问观赛圈动态、评论与战报开关管理'
FROM DUAL
WHERE NOT EXISTS (
    SELECT 1 FROM sys_menu WHERE component = 'tianwen/community/index'
);

SET @tw_community_menu_id = (
    SELECT menu_id FROM sys_menu WHERE component = 'tianwen/community/index' ORDER BY menu_id ASC LIMIT 1
);

INSERT INTO sys_menu (
    menu_name, parent_id, order_num, path, component, `query`, route_name,
    is_frame, is_cache, menu_type, visible, status, perms, icon, create_by, create_time, remark
)
SELECT
    '观赛圈审核与设置', @tw_community_menu_id, 1, '#', '', '', '',
    1, 0, 'F', '0', '0', 'tianwen:community:edit', '#', 'admin', NOW(), '观赛圈审帖、置顶、删评、打标及开关控制权限'
FROM DUAL
WHERE @tw_community_menu_id IS NOT NULL
  AND NOT EXISTS (
      SELECT 1 FROM sys_menu WHERE perms = 'tianwen:community:edit'
  );
