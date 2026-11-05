# PM 终审执行进度台账（2026-11-03 批次）

**依据**：[PM-FINAL-AUDIT-EXECUTION-PLAN-2026-11-03.md](PM-FINAL-AUDIT-EXECUTION-PLAN-2026-11-03.md)
**开工基线**：`0ff6a057`（main；工作树含并行会话未提交改动，本批次只改本卡文件）
**本批次状态**：P0 我负责的 3 张 + P1 9 张已收口；P0-02/P0-03 由并行会话负责；P1-01/02/03/04/10 与 P2 未开工。

> 口径：`DONE` = 代码 + 测试 + 证据目录；`VERIFIED-EXISTING` = HEAD 已实现，本批次只复核并留证；
> `DELEGATED` = 并行会话负责；`OPEN` = 未开工。任何 E3 外部证据缺失的卡都不得写成“生产可用”。

## 一、P0

| 卡 | 状态 | 关键修复 | 读数 | 证据 |
|---|---|---|---|---|
| PMX-P0-01 定时帖编辑绕过重审 | DONE | `Content.editContent` 对“过审持有”的 UNDER_REVIEW 帖清 review/publishAt/机审结论并重置 SLA；`publishIfDue` 防御保留 | 单测 5/5；content 模块 187/187；真库 IT 2/2 | `audit-evidence/20261103-pmx-p0-01/` |
| PMX-P0-02 跑腿售后重复裁决双退 | DELEGATED | 并行会话在 `ErrandOrder`/`ErrandDisputeService` 增加在途退款守卫 | 本会话未验收 | — |
| PMX-P0-03 退款在途重投骑手收益 | DELEGATED | 并行会话在 `ErrandCompletionService` 收口 | 本会话未验收 | — |
| PMX-P0-04 真实出款双出 | DONE | 新增 V141 渠道受理列；`PAYOUT_ACCEPTED/STUCK` 状态；受理后禁止驳回/自动解冻；同步成功账本失败转 STUCK+补偿工单；新增确认到账/失败端点与 UI | money 134/134；真库 IT 2/2；契约 202/202；admin 相关 12/12 | `audit-evidence/20261103-pmx-p0-04/` |
| PMX-P0-05 跨校资金红冲 | DONE | 红冲校验 `posting.tenantId == case.tenantId` + 每腿 `sourceId == case.subjectId`；红冲即结单；新增“候选原始事件”查询端点 + 管理端下拉选择 | money 134/134（含对账 11/11）；真库 IT 9/9；契约 202/202 | `audit-evidence/20261103-pmx-p0-05/` |

**P0 结论**：我负责的 3 张 P0 达到 E2（真库 IT）；P0-04 的 E3（微信沙箱）未跑，仍不得宣称“出款链路已生产可用”。
P0-02/P0-03 在并行会话完成前，整套 P0 不能宣告全清。

## 二、P1

| 卡 | 状态 | 处置 | 读数 | 证据 |
|---|---|---|---|---|
| P1-05 强制退款/提现放款 MFA | DONE | 订单资金强操作与提现四动作先过 `AdminMfaService`（`X-MFA-Code`）；管理端补 OTP 输入 | web 24/24；admin 42/42；type-check 通过 | `audit-evidence/20261103-pmx-p1-05/` |
| P1-06 页面发布权限键漂移 | DONE | 选 B：菜单改 `miniapp.editor`；`miniapp.pages` 降为列表只读 alt key；目录描述同步 | admin 41/41；type-check 通过 | `audit-evidence/20261103-pmx-p1-06-07-08/` |
| P1-07 安全策略页跨权限键 | DONE | 菜单任一命中；页面按 `security.policy` / `security.ip-whitelist` 分段加载与渲染 | 同上 | 同上 |
| P1-08 积分商城核销 tab 跨键 | DONE | 菜单任一命中；目录/核销 tab 按各自键显隐；仅核销角色默认落核销 tab | 同上 | 同上 |
| P1-09 私信发起方自接受 | DONE | `acceptRequest` 增 `requireReceiver`；发起方 400 且请求态保留 | social 9/9 | `audit-evidence/20261103-pmx-p1-09/` |
| P1-11 通知类目空页 + hasMore | DONE | 空页 + hasMore 保持 success 可继续翻页；到底才 empty | mini 1955/1955（含新增 2 例） | `audit-evidence/20261103-pmx-p1-11/` |
| P1-12 举报结果通知无结论 | VERIFIED-EXISTING | HEAD 已有 outcome 回读 + 结果页路由 + 结果页展示；无新改动 | social 10/10 | `audit-evidence/20261103-pmx-p1-12/` |
| P1-13 媒体删除链 | DONE（补政策） | 删除级联→保留期→回收 worker 已在 HEAD 闭环；新增 V142 仅对 DRAFT 隐私政策追加“删除=不可访问+保留期”章节 | 迁移 142/142；目录门禁通过 | `audit-evidence/20261103-pmx-p1-13/` |
| P1-14 自助提现 capability/POST | DONE | D1：capability 恒 false（`SELF_WITHDRAWAL_DISABLED`）；钱包页隐藏申请入口；POST 503 同源 | web 12/12；mini 40/40 | `audit-evidence/20261103-pmx-p1-14/` |
| P1-01/02 二手退款重投/审批单号当工单 | DELEGATED | 并行会话 commerce 泳道 | 本会话未验收 | — |
| P1-03/04 审批中心覆盖/统一校验 | OPEN | 需把 12 个跑腿/履约动作与 `BALANCE_ADJUST` 逐一接 `ApprovalApplicationService.execute` 或按 D2 删除假标记；跨 web/commerce/identity，建议单独批次 | — | — |
| P1-10 注销后重注册 | OPEN | 需凭据墓碑/释放的迁移方案（D4=保留期后允许），属数据不可逆项，建议单独评审 | — | — |

## 三、本批次全量读数（2026-11-03）

| 项 | 结果 |
|---|---|
| 后端全量单测 `mvn -B -ntp -Djacoco.skip=true test` | **3899 / 0 failures / 0 errors / 0 skipped**，12 模块 BUILD SUCCESS |
| 契约测试 `pnpm -C packages/api-contract test` | **202 / 202** |
| 管理端全量 `pnpm -C apps/admin test` | **1320 / 1320** |
| 小程序全量 `pnpm -C apps/mini-program test` | **1955 / 1955** |
| admin `vue-tsc --noEmit` | 通过 |
| 静态门禁 10 个（A–H + runtime） | 全部 EXIT=0 |
| 迁移/目录 | 142 迁移 / 142 回滚 / 160 表 / 孤儿 0 |
| 真库 IT（本批次新增/复跑） | P0-01 2/2、P0-04 2/2、P0-05 9/9 |

## 四、未验证 / 风险

- **E3 全部未跑**：微信支付/商家转账沙箱、真实回调、双副本 WS、真机、恢复演练、告警送达。
  因此本批次只能支持“进入 RC 候选”，不能对外称“已修复/已完善”。
- P0-02/P0-03 与 P1-01/P1-02 由并行会话负责，本台账不替对方签收；合并前需复跑全量。
- P1-03/04 的 D2 口径仍需按“资金类/非资金类”逐动作定案；本次未动审批中心。
- P1-10 涉及注销数据不可逆与唯一键释放，需 PM 书面确认保留期与人工申诉口径后再动。
- 工作树含并行会话未提交改动；本批次未提交任何 commit。

## 五、建议下一批

1. 与并行会话对齐 P0-02/03、P1-01/02，合并后复跑全量与 P0 资金链 IT。
2. 单独立项 P1-03/04：先出 20 个 `requiresApproval=true` 动作的“资金/非资金”分档表，再决定接审批中心或删标记。
3. P1-10 先出凭据墓碑/释放迁移草案 + 回滚/备份演练，再落代码。
4. E3 证据环境（沙箱商户号、真机、双副本）优先于 P2 功能。
