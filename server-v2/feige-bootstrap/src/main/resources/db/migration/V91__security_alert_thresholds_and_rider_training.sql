-- =====================================================================================
-- V91 告警阈值落库 + 骑手规则培训通过事实落库
--
-- 两部分都遵循 V88/V81 的既有口径，不重建任何表：
--
-- A. security_policy 补两条告警业务阈值（key/value 行，与 V88 同一张 EAV 配置表）：
--   * alert_abnormal_order_threshold  异常订单数阈值（默认 10）
--   * alert_dispute_rate_threshold     异常纠纷率阈值，百分比（默认 5.00，DECIMAL(5,2) 口径）
--
--   注意：新设备/新 IP 的两个开关 alert_on_new_device / alert_on_new_ip 已在 V88 种子里
--   （默认 true），管理端 GET/PUT /api/v2/admin/security/policy 已可读写，本迁移不重复插入。
--   本次只补"阈值"维度；开关语义沿用 V88。应用侧解析失败/缺行一律回落这里的默认值。
--
-- B. errand_rider_profile 补一列 training_passed_at：
--   NULL = 未通过骑手规则培训考试；非空 = 通过时刻（UTC）。
--   由骑手本人提交考试成绩（POST /errand/riders/me/training-pass，后端校验 score>=80）写入；
--   submitDocuments（提交资质材料申请审核）前置校验该列非空，未通过直接拒绝——
--   前端 storage 只是体验优化，后端这一列才是最终闸。
--
-- 该列与自助半区同生命周期（骑手本人动作写入），但不参与 stateAt 派生态：
--   它是"能否进入审核"的前置事实，不改变 PENDING/ACTIVE/SUSPENDED/DENIED 的判定。
-- =====================================================================================

-- A. 告警业务阈值（两条 key/value 行；description 与 V88 种子同列宽）
INSERT INTO security_policy (policy_key, policy_value, description) VALUES
    ('alert_abnormal_order_threshold', '10',    '异常订单数达到该阈值时触发告警（默认 10）'),
    ('alert_dispute_rate_threshold',  '5.00',  '纠纷率达到该百分比时触发告警（默认 5.00，单位 %）');

-- B. 骑手规则培训通过时刻（NULL = 未通过；非空 = 通过时刻）
ALTER TABLE errand_rider_profile
    ADD COLUMN training_passed_at DATETIME(6) NULL COMMENT '骑手规则培训考试通过时刻（UTC）；NULL=未通过，提交审核前必须通过' AFTER self_updated_at;
