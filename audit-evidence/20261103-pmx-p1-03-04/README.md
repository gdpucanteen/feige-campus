# PMX-P1-03 / P1-04 证据：审批中心覆盖与统一校验

- 日期：2026-11-03（工作树日期 2026-11-06 复跑）
- 基线：`0ff6a057`（main，含并行会话未提交改动）
- 决策：D2 = 仅资金类走审批中心；非资金 `requiresApproval=true` 假标记一律删除

## 一、D2 分档结果（20 → 9 真审批 + 11 假标记删除）

| 动作 | requiresApproval | 依据 |
|---|---|---|
| FORCE_REFUND / ESCROW_RELEASE / ORDER_FORCE_COMPLETE / ORDER_FORCE_CANCEL / ORDER_CLOSE / ARBITRATION_RULE / ARBITRATION_EXECUTE | true（7） | 订单资金强操作，已由 `V2AdminOrderController` 经 `ApprovalApplicationService.execute` 校验并消费 |
| ERRAND_DISPUTE_RESOLVE（待确认期 + 售后期） | true（新） | 直接派生全额退款；目标 `errand_order`，经 `execute` 校验/消费 |
| ERRAND_RIDER_DEFAULT | true（新） | 用户退款 + 骑手扣款命令；目标 `errand_order`，经 `execute` 校验/消费 |
| BALANCE_ADJUST | false | 无生产调用方；审批中心无法表达其目标，保留 true 只会留下随机 UUID 可冒充的假闸 |
| RECEIPT_CODE_RESET / CONFIG_PUBLISH / CONFIG_ROLLBACK | false | 非直接资金动作；无审批目标类型，改为权限+理由+审计（approvalId 仅可选备注） |
| ERRAND_RISK_MARK / ERRAND_RIDER_APPROVE / SUSPEND / DENY / QUALIFY / SERVICE_WINDOW / SERVICE_ZONE | false | 非资金动作；假标记删除，权限+理由+审计 |

## 二、改动

- `AdminAuditService.SensitiveAction` 11 个 true → false；类注释与 D2 口径同步。
- `ApprovalAction` + `AdminStateVocabulary.APPROVAL_ACTION` + OpenAPI `AdminApprovalAction` 新增
  `ERRAND_DISPUTE_RESOLVE`、`ERRAND_RIDER_DEFAULT`（三处逐字同源）。
- `V2AdminErrandRiskController`：争议裁决（两条路由）与骑手违约回退先
  `approvals.execute(action, errand_order, orderId, 金额不预填)` 再执行领域动作；
  审批单不存在/跨校/未通过/动作或目标不匹配/已使用/过期一律拒绝，动作失败回滚不烧审批单。
- 非资金动作的 `approvalId` 从“必填但不校验”改为可选审计备注（骑手 6 口、风险标记、收货码重置、配置发布/回滚）。
- 契约：`ErrandConfigPublishRequest` / `ErrandConfigRollbackRequest` 的 `approvalId` 改为可选；
  描述注明 D2 语义；生成类型同步。
- 管理端：审批中心动作下拉与标签新增两项；i18n 四语言同步。

## 三、读数

- `mvn -B -ntp -pl feige-platform -Djacoco.skip=true test` → **410 / 0 failures / 0 errors / 0 skipped**
- `mvn -B -ntp -pl feige-web -Djacoco.skip=true test` → **1079 / 0 failures / 0 errors / 0 skipped**
- 定向：`AdminTenantScopeTest` 16/16、`ApprovalApplicationServiceTest` 8/8、
  `V2AdminErrandControllerTest` 44/44、`AdminApprovalActionCoverageTest` 2/2、`V2AdminOrderControllerTest` 21/21
- 契约：`pnpm -C packages/api-contract test` → 202/202；admin `vue-tsc` 通过；admin 全量 1320/1320
- 新增矩阵断言：`requiresApproval=true` 集合 = `ApprovalAction` = 契约词表（9 个，不多不少）。

## 四、共享工作树上的存量红（非本卡引入，未修改对方文件）

- `node scripts/v2/check-contract-sync.mjs` 当前 4 项未登记差异：3 条 consent 路由未被前端消费 +
  `POST /auth/wechat/session` 的 `WechatSessionRequest.consents` 未进契约。
  来源是并行会话正在写的 consent 功能（`AuthController.java` 等），本卡改动前该门禁为绿、
  本卡改动未新增差异项。
- 全量后端单测第一次复跑被并行会话正在写入的 `ContentAnonymousPartyMutexTest.java`（语法未完整）
  打断；待其稳定后已重新执行（见台账全量读数）。

## 五、未验证

- “创建审批单 → 复核 → 在跑腿裁决/违约回退执行”的真实 HTTP + 真库 E2E 未单独跑；
  执行链路由控制器单测（审批层被 stub 为执行 supplier）+ 审批服务既有
  `ApprovalApplicationServiceTest` / `ApprovalCenterIT` 覆盖。
- 非资金动作改可选后，前端 errand 页仍会带 approvalId（向后兼容），未做“可留空”的 UI 引导。

## 六、回滚

纯代码/契约；回退枚举标志与控制器包装即可（无迁移、无数据变更）。
