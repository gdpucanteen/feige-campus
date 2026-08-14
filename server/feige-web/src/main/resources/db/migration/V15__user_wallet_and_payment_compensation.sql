-- V15: 用户通用钱包 + 资金补偿表
-- P1任务卡 T1.3/T1.5/T1.6/T1.7: 充值补偿、二手放款补偿、用户钱包（替代骑手钱包寄生写法）

-- ============================================================
-- 1. 用户通用钱包表 (替代 ErrandRider.balance 寄生写法)
-- ============================================================
CREATE TABLE IF NOT EXISTS bbs_user_wallet (
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    user_id     VARCHAR(64)  NOT NULL COMMENT '用户ID',
    balance     DECIMAL(12,2) NOT NULL DEFAULT 0.00 COMMENT '钱包余额(元)',
    frozen_balance DECIMAL(12,2) NOT NULL DEFAULT 0.00 COMMENT '冻结余额(提现中)',
    total_income DECIMAL(12,2) NOT NULL DEFAULT 0.00 COMMENT '累计收入',
    create_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_user_id (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户通用钱包';

-- 用户钱包流水记录表
CREATE TABLE IF NOT EXISTS bbs_user_wallet_record (
    id          VARCHAR(64)  NOT NULL,
    user_id     VARCHAR(64)  NOT NULL COMMENT '用户ID',
    change_type INT          NOT NULL COMMENT '变动类型: 1=充值 2=二手放款 3=赞赏结算 4=提现冻结 5=提现成功 6=提现失败解冻 7=管理员调整 8=退款退回',
    amount      DECIMAL(12,2) NOT NULL COMMENT '变动金额(正=入账, 负=出账)',
    balance_after DECIMAL(12,2) NOT NULL COMMENT '变动后余额',
    related_id  VARCHAR(64)  COMMENT '关联业务ID(订单号/商品ID等)',
    description VARCHAR(255) COMMENT '描述',
    create_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_user_id (user_id),
    KEY idx_related_id (related_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户钱包流水';

-- ============================================================
-- 2. 资金补偿表 (充值入账失败/二手放款失败/赞赏结算失败)
-- ============================================================
CREATE TABLE IF NOT EXISTS bbs_payment_compensation (
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    order_num   VARCHAR(64)  NOT NULL COMMENT '订单号',
    user_id     VARCHAR(64)  NOT NULL COMMENT '用户ID',
    amount      DECIMAL(12,2) NOT NULL COMMENT '补偿金额',
    comp_type   VARCHAR(32)  NOT NULL COMMENT '补偿类型: RECHARGE/ESCROW_RELEASE/ADMIRE_SETTLE',
    related_id  VARCHAR(64)  COMMENT '关联业务ID',
    status      INT          NOT NULL DEFAULT 0 COMMENT '状态: 0=待补偿 1=已补偿 2=已放弃',
    fail_reason VARCHAR(512) COMMENT '失败原因',
    retry_count INT          NOT NULL DEFAULT 0 COMMENT '重试次数',
    create_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_order_num (order_num),
    KEY idx_status (status),
    KEY idx_comp_type_status (comp_type, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='资金补偿表';
