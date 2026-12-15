-- 天问体育云端收藏与站内消息提醒表（幂等可执行）

CREATE TABLE IF NOT EXISTS tw_h5_favorite (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id BIGINT NOT NULL COMMENT 'H5用户ID',
    recommendation_id VARCHAR(64) NOT NULL COMMENT '关联推荐ID',
    last_handicap DECIMAL(8,3) NULL COMMENT '上次观测盘口（用于临场变盘提醒）',
    last_odds DECIMAL(10,4) NULL COMMENT '上次观测赔率（用于临场变盘提醒）',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_tw_fav_user_rec (user_id, recommendation_id),
    KEY idx_tw_fav_user (user_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='天问H5用户云端收藏表';

CREATE TABLE IF NOT EXISTS tw_h5_inbox_message (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id BIGINT NOT NULL COMMENT '接收用户ID',
    msg_type VARCHAR(24) NOT NULL DEFAULT 'recommend' COMMENT '消息分类(recommend/system/order)',
    biz_key VARCHAR(120) NOT NULL COMMENT '幂等去重键',
    title VARCHAR(160) NOT NULL COMMENT '消息标题',
    body VARCHAR(500) NOT NULL COMMENT '消息正文',
    target_rec_id VARCHAR(64) NULL COMMENT '关联推荐ID（点击跳转详情）',
    is_read TINYINT NOT NULL DEFAULT 0 COMMENT '是否已读(0未读/1已读)',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_tw_inbox_dedup (user_id, biz_key),
    KEY idx_tw_inbox_user (user_id, is_read, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='天问H5站内消息提醒表';
