-- =====================================================================================
-- V81 跑腿骑手审批驳回事实落库（P0-1 闭合：拒绝原因 + 补件 + 重新审核）
--
-- 缺口：P0-1 此前只补到"审批通过 / 停用"两道动作，缺"驳回"。骑手自助建档写 approved_at=NULL
-- 后，平台侧若选择"不通过"，没有落点——只能永远停在 PENDING，骑手看不到任何原因、也无法
-- 补件后重新进入审核。这与"申请 → 审核 → 拒绝原因 → 补件 → 重新审核"的完整供给侧闭环差一环。
--
-- 三列都挂在平台半区（与 approved_at/approved_by 同口径），只有平台侧管理动作可写：
--   * denied_at    驳回事实时刻（非空即"当前被驳回"）
--   * denied_by    驳回操作者（管理员 account_id，与 approved_by 同类型 BINARY(16)）
--   * denied_reason 驳回原因（骑手可见，驱动补件；最长 512）
--
-- 派生态语义（见 RiderProfile.stateAt）：
--   已审批且未停用 → ACTIVE；已审批且停用期内 → SUSPENDED；
--   未审批且未驳回 → PENDING；未审批且已驳回 → DENIED。
-- 驳回只对未审批档案有意义（已审批档案要取消资格走"停用"，不用驳回语义），
-- 生产谓词 setDenial 因此带 approved_at IS NULL AND denied_at IS NULL，复用这两列当守卫，
-- 重复驳回 / 对已审批档案驳回都返回 false 由调用方翻成冲突。
--
-- 重新审核：骑手在 deny 后通过 submitMyRiderEligibility 重新提交材料，clearDenial 把这三列归零，
-- 派生态回到 PENDING（"重新审核中"），驳回史留在 operation_audit 不可磨灭。

ALTER TABLE errand_rider_profile
    ADD COLUMN denied_at     DATETIME(6) NULL COMMENT '驳回事实时刻（P0-1）：非空即当前被驳回' AFTER suspended_until,
    ADD COLUMN denied_by     BINARY(16)  NULL COMMENT '驳回操作者（管理员 account_id，与 approved_by 同口径）' AFTER denied_at,
    ADD COLUMN denied_reason VARCHAR(512) NULL COMMENT '驳回原因（骑手可见，驱动补件；最长 512）' AFTER denied_by;
