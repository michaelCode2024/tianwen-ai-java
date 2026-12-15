-- 天问体育 U 钱包邀请返佣裂变系统建表脚本（幂等可执行）

CREATE TABLE IF NOT EXISTS tw_h5_referral (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    inviter_user_id BIGINT NOT NULL COMMENT '邀请人用户ID',
    invitee_user_id BIGINT NOT NULL COMMENT '被邀请人用户ID（终身唯一绑定）',
    invite_code VARCHAR(32) NOT NULL COMMENT '使用的邀请码',
    source VARCHAR(32) NOT NULL DEFAULT 'h5' COMMENT '归因来源(h5/tg_miniapp/manual)',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_tw_referral_invitee (invitee_user_id),
    KEY idx_tw_referral_inviter (inviter_user_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='天问H5用户邀请绑定关系表';

CREATE TABLE IF NOT EXISTS tw_h5_referral_reward (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    inviter_user_id BIGINT NOT NULL COMMENT '获佣邀请人ID',
    invitee_user_id BIGINT NOT NULL COMMENT '付费好友ID',
    order_no VARCHAR(64) NOT NULL COMMENT '关联商户订单号（幂等防重发）',
    order_type VARCHAR(32) NOT NULL COMMENT '订单类型(member/wallet_topup/unlock)',
    order_usd_amount DECIMAL(12,2) NOT NULL DEFAULT 0.00 COMMENT '订单实付USD金额',
    commission_rate DECIMAL(6,4) NOT NULL DEFAULT 0.2500 COMMENT '返佣比例',
    commission_usd DECIMAL(12,2) NOT NULL DEFAULT 0.00 COMMENT '实际入账U钱包返佣金额',
    status VARCHAR(20) NOT NULL DEFAULT 'CREDITED' COMMENT '发放状态',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_tw_referral_order (order_no),
    KEY idx_tw_referral_reward_inviter (inviter_user_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='天问H5邀请返佣入账明细表';
