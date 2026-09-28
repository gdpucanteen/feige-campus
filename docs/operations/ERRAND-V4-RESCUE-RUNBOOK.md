# Errand V4 救援 Runbook（后台人工处置手册）

> 适用：V2 跑腿履约 V4。处置入口：管理后台「跑腿工作台」（`/v2/errand`）。
> 所有敏感动作需要：对应 capability + 原因（必填）+ 幂等键；系统记录操作者、前置状态、审计回执（auditLogId）。
> 状态词表/阻断原因词表见 `docs/superpowers/specs/2026-09-29-errand-blueprint-v4-design.md` 与 `ERRAND-V4-RELEASE-BASELINE.md`。

## 1. 阻断原因 → 处置对照（auto_completion_block_reason）

| 原因 | 含义 | 客服动作 |
|---|---|---|
| `NONE` | 无阻断 | — |
| `HIGH_RISK` | 风险 MEDIUM+ 且无豁免 | 联系风控复核；豁免需记录原因，系统重估后自动放行 |
| `EVIDENCE_INCOMPLETE` | 取/送达证据不满足快照 | 联系骑手补拍；补拍合格后重估 |
| `LOCATION_ANOMALY` | STALE/JUMP/精度不足未消除 | 联系骑手恢复上报或确认异常；处置后重估 |
| `USER_DISPUTE` | 用户异议未决 | 客服裁决（支持用户→恢复待确认；支持骑手→驳回异议）；不得读收货码 |
| `REFUND_PENDING` | 退款在途 | 等退款回执或财务确认；完结被禁止 |
| `ARBITRATION_PENDING` | 仲裁中 | 等仲裁结论 |
| `LOST_OR_DAMAGED` | 丢失/损坏登记 | 客服登记责任结论→退款/赔付通道 |
| `RESPONSIBILITY_UNRESOLVED` | 责任未判定 | 客服/管理员判定后解除 |
| `CONTACT_FAILURE` | 联系双方失败（记录在案） | 换渠道联系；留存联系记录 |
| `MANUAL_HOLD` | 人工挂起 | 有权限者解除（原因必填） |

处理完成后订单回到 `DELIVERED_AWAITING_CONFIRMATION` 等待下一次资格重估（到期 job 持续扫描）；或者客服/管理员直接受控完结。

## 2. 常见场景 SOP

### 2.1 用户不在线、没有收货码（骑手求助）
1. 骑手端错误/锁定提示自带"联系客服"；客服在工作台按订单号进入详情。
2. 核对证据墙（送达照片+定位摘要）→ 若证据完整，等待自动完结或管理员人工完结（`ADMIN_MANUAL`，原因必填+审批引用）。
3. 收货码可由**用户**在App重新生成；管理员只能"重置"（重新生成并通知用户）或受控人工完结，**任何角色不能读取原码**。

### 2.2 收货码被锁（暴力尝试）
- 达到快照上限自动锁定（`RECEIPT_CODE_LOCKED` 事件）；用户可冷却后重生成；管理员重置走 `POST /api/v2/admin/errand/orders/{id}/receipt-code/reset`（审计）。连续多单锁定 → 转风控（反暴力）。

### 2.3 照片缺失/审核失败
- 订单卡在 `PICKED_UP`/送达被拒（`ERRAND_EVIDENCE_REJECTED` 事件 + 原因）。骑手端补拍新媒体（旧证据不可覆盖）；客服跟进队列 `evidenceMissing/rejected` 筛选。

### 2.4 定位异常（STALE/JUMP/断网）
- 骑手端显示真实失败态（授权关闭→`CONSENT_REQUIRED`；断网→`NETWORK_UNAVAILABLE` 可离线补报；跳点→`JUMP_DETECTED`）。客服可查看精度摘要（非精确坐标）。定位不可被后台关闭。

### 2.5 骑手失联
- 接单/取货超时任务进入队列（SLA 分层：预警→breach→紧急）；客服一键联系（记录结果）；无法联系≠用户同意，自动完结按阻断规则继续。
- 需要回退：管理员"违约回退"（退款工单+骑手扣款，既有幂等通道）。

### 2.6 用户异议/售后（完成后）
- 待确认期异议 ⇒ `DISPUTED`，自动完结必被阻断；裁决后恢复或转退款。
- 完成后售后期（快照，默认 7 天）内 ⇒ `POST_COMPLETION_DISPUTE`；**完成方式与完成事实不改写**，退款/赔付走既有幂等通道；窗口过期走仲裁路径。

### 2.7 手机号越权/泄露疑虑
- 审计页按 action（VIEW/COPY/CALL/ADMIN_VIEW）+ audit id 追溯；确认越权立即冻结会话（既有安全流程）并登记事故；手机号窗口按订单快照执行，管理员不可改历史订单快照。

### 2.8 自动完结误触发
- 完成事实不可变；若违规完成（应阻断而未阻断）：先 `MANUAL_HOLD` 同类订单（停止扩大），登记事故，按 §V4-RELEASE-BASELINE 阻断阈值上报；单笔资金纠错走退款/赔付幂等通道，**不得手改订单状态**。

## 3. 队列与指标速查

- 后台筛选：`pendingConfirmation`、`dueWithin24h`、`autoCompleted`、`evidenceMissing/rejected`、`locationStale/jump`、`receiptLocked`、`dispute`、`refundHold`、`risk`。
- 指标：确认队列年龄、自动完结成功率/阻断原因分布、定位首点成功率/过期率、证据驳回率、收货码错误率/锁定率、通知滞后/死信、手机号敏感读取次数（详见 `docs/architecture-v2/OBSERVABILITY.md` 跑腿段）。

## 4. 升级路径

客服 → 运营（配置类）/ 财务（资金类）/ 安全管理员（隐私审计类）→ 技术值班（门禁红、死信堆积、job 停摆）。事故记录：发现时间、止损、影响、恢复、责任人、后续任务。
