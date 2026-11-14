# PM 终审执行进度台账（2026-11-03 批次）

**依据**：[PM-FINAL-AUDIT-EXECUTION-PLAN-2026-11-03.md](PM-FINAL-AUDIT-EXECUTION-PLAN-2026-11-03.md)
**开工基线**：`0ff6a057`（main；工作树含并行会话未提交改动，本批次只改本卡文件）
**落链提交**：`7195082b`（97 文件，本卡代码/测试/UI/证据；提交后 HEAD 契约 202/202、i18n 八道门禁通过）、
`09002595`（P1-10 验收 IT）、`0e73380d`（P2 隐藏入口/删假权重）、`b2a69252`（台账附注）。
**迁移归属更正**（共享树并发落链，内容本会话编写但由并行提交先行入库，sha256 已对账相同）：
V141/U141 由 `86cd9925` 落链、V142/U142 由 `1013a80b` 落链；本会话提交不含 V14x 文件。
**本批次状态**：P0 我负责的 3 张 + P1 12 张已收口（P1-12 为 HEAD 既有实现复核；P1-10 为 HEAD 既有机制 + 新增真库验收 IT）；P0-02/P0-03 与 P1-01/02 由并行会话负责；P2 已按“做/延后并隐藏/明确不承诺”给出逐项结论（见第六节）。

> 口径：`DONE` = 代码 + 测试 + 证据目录；`VERIFIED-EXISTING` = HEAD 已实现，本批次只复核并留证；
> `DELEGATED` = 并行会话负责；`OPEN` = 未开工。任何 E3 外部证据缺失的卡都不得写成“生产可用”。

## 一、P0

| 卡 | 状态 | 关键修复 | 读数 | 证据 |
|---|---|---|---|---|
| PMX-P0-01 定时帖编辑绕过重审 | DONE | `Content.editContent` 对“过审持有”的 UNDER_REVIEW 帖清 review/publishAt/机审结论并重置 SLA；`publishIfDue` 防御保留 | 单测 5/5；content 模块 187/187；真库 IT 2/2 | `audit-evidence/20261103-pmx-p0-01/` |
| PMX-P0-02 跑腿售后重复裁决双退 | DELEGATED（WIP 单测绿） | 并行会话在 `ErrandOrder`/`ErrandDisputeService` 增加在途退款守卫 | `ErrandV4FulfillmentFlowTest` 21/21、`ErrandSettlementIdempotencyTest` 17/17（只读复跑其 WIP，38/38）；未落链、无 P0-02 真库 IT，本会话不签收 | — |
| PMX-P0-03 退款在途重投骑手收益 | DELEGATED（WIP 单测绿） | 并行会话在 `ErrandCompletionService` 收口 | 同上（38/38）；未落链、真库 IT 未补，本会话不签收 | — |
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
| P1-03/04 审批中心覆盖/统一校验 | DONE | D2：`requiresApproval=true` 收敛为 9 个真资金动作（7 订单 + 跑腿争议裁决 + 骑手违约回退），三处词表一致；两条跑腿资金动作经 `ApprovalApplicationService.execute` 校验/消费；其余 11 个假标记删除，`approvalId` 改可选审计备注 | platform 410/410；web 1079/1079；定向 46/46（含新增矩阵 2/2）；契约 202/202 | `audit-evidence/20261103-pmx-p1-03-04/` |
| P1-10 注销后重注册 | DONE | HEAD 既有“保留期到期匿名化四表同事务”：凭据 HMAC 换 tombstone、微信绑定删行释放唯一键；新增真库 IT 证明同手机号可重新注册、墓碑保留 | 真库 IT 1/1；匿名化适配器 9/9、作业 9/9 | `audit-evidence/20261103-pmx-p1-10/` |

## 三、本批次全量读数（2026-11-03 复核于 2026-11-06）

| 项 | 结果 |
|---|---|
| 后端模块单测（本批改动面） | money **134/134**、platform **410/410**、web **1079/1079**（均为完整模块，非子集） |
| 后端模块单测（P2-10 改动面，2026-11-06） | social **177/177**、platform **411/411**、web **1080/1080**（完整模块；全 reactor 因并行会话内容测试编译红未复跑） |
| 后端全量单测（V-20 落链后复跑） | **3972 / 0 failures / 0 errors / 0 skipped**，11 模块 BUILD SUCCESS |
| 契约测试 | **202 / 202** |
| 管理端全量 `pnpm -C apps/admin test` | **1320 / 1320** |
| 小程序全量 `pnpm -C apps/mini-program test` | **1987 / 1987**（V-20 注册页用例并入后） |
| admin `vue-tsc --noEmit` | 通过 |
| 静态门禁（9 个 .mjs + runtime） | 9 个全 EXIT=0；`check-contract-sync` 仍有 **3 项 V-20 同意闭环缺口**（非本批） |
| 迁移/目录 | 工作树 144 / 144、HEAD 链 V1..V144 连续且各有回滚；161 表 / 孤儿 0 |
| 真库 IT（本批次新增/复跑） | P0-01 2/2、P0-04 2/2、P0-05 9/9、P1-10 1/1 |
| 恢复演练（2026-11-07 现跑，迁移头 V152） | **45/45 断言、exit 0、VERIFIED**（迁移 152 / 基表 162 / 产物 62284 字节 / RabbitMQ 队列 21；证据 `audit-evidence/recovery/20261107T113533Z/`） |

## 四、未验证 / 风险

- **E3 外部证据**：恢复演练已跑（2026-11-06，干净 HEAD + Docker 29.8.0，**45/45 断言、exit 0、
  classification=VERIFIED**；证据 `audit-evidence/recovery/20261106T170839Z/`，迁移 150 / 基表 162 /
  RabbitMQ 队列 21）。其余仍未跑：微信支付/商家转账沙箱与真实回调、双副本 WS、真机、告警送达。
  因此仍只能支持“进入 RC 候选”，不能对外称“已修复/已完善”。
- P0-02/P0-03 与 P1-01/P1-02 由并行会话负责，本台账不替对方签收；合并前需复跑全量。
  2026-11-06 只读复跑其 commerce WIP：38/38 绿（E1），但代码仍未落链、无 P0-02/03 真库 IT。
- P1-10 的匿名化按小时调度：保留期到期后存在最长约 1 小时 + 批处理的释放延迟；对外文案不得承诺秒级重注册。
- **V-20/V-21 已收口（2026-11-06）**：定义侧 8 个源文件 + 3 个测试（`85c9c002`）、接线侧 2 个文件
  （`b4f4c59f`）、契约与小程序消费面（`0fe861d9`）全部入链。
  - `check-contract-sync` 的 3 项 V-20 缺口全部消失：`GET /account/consents`、`POST /consents`
    已在设置页真实消费（同意记录 + 版本升级再同意）；`AuthWechatSessionRequest.consents` 已进契约，
    微信新客注册在 NEED_PHONE 时必须先勾选协议（此前缺清单必 400，链路实际不可用）。
  - 读数：契约 **202/202**；小程序全量 **1994/1994**；`vue-tsc` 通过；i18n 全量检查通过；
    干净 HEAD `mvn -pl feige-identity -am test` **232/232**。
  - 当前 `check-contract-sync` 的 26 项红全部来自并行 errand 配置 WIP（`V2AdminErrandConfigController`
    工作树未提交：14 × BODY_FIELD、3+3 × CLIENT_UNBOUND、3 × BACKEND_UNDOCUMENTED、
    2 × EMIT_ROW_NO_SHAPE、1 × RESPONSE_DRIFT），不含 consents。
- **CP-04 money 替身已补（`64040adf`）**：`PaymentCallbackWiringTest.CountingMetrics` 实现
  `mediaMachineReview`；干净树 `mvn -pl feige-money -am -DskipTests test-compile` **BUILD SUCCESS**，
  该用例 **6/6** 绿。
- **链上全绿（2026-11-07 最新 HEAD `136e310a6` + 本批 `7f8e5a041`）**：
  - 干净 HEAD 全量单测 **4053 / 0 failures / 0 errors / 0 skipped**（11 模块：bootstrap 279、
    commerce 418、content 209、contracts 11、identity 243、infrastructure 1046、kernel 36、
    money 136、platform 413、social 181、web 1081）。
  - 契约 **202/202**：ROUTE_TABLE 补登 `GET admin/secondhand/listings/{id}` 与
    `POST admin/users/{id}/verification/grant`（此前 openapi 已入链、表漏登），计数 467/174/248/200；
    `V2ForumSettingsClientControllerTest` 补 `money.withdrawalMinAmountMinor` client 键夹具
    （缺键使 clientView 拒绝 null → 500）。
  - `check-contract-sync`（干净 HEAD 与共享工作树）均 **0**；`check-committed-tree-imports`
    （含 S8 成员面、S9 简单名面）**缺失 0**。
  - 小程序全量 **2020 / 2020**；管理端干净 HEAD `c02ce17c5` **1327 / 1327**，提交 AI 抽屉后
    共享树全量 **1345 / 1345**（98 files，含并行 WIP 用例）；恢复演练 **45/45、VERIFIED**
    （迁移 152 / 基表 162 / 产物 62284 字节，证据 `audit-evidence/recovery/20261107T113533Z/`）；
    真库 IT **40/40**。
- **管理端 AI 用量抽屉已提交（`83f21595c`）**：页面 + 用例 + 四语言 `usage*` 键 + dist 模块产物；
  修掉重复 `defineExpose` 的 TDZ。AI 页 + 路由冒烟 **77/77**；共享树管理端全量 **1345/1345** 绿。
  `check-translation-placeholders` 的 zh-TW `reviewSlaHoursHint` 单字占位已由 `1cfc0f22` 修正；
  `05932ec9` 补齐逐边边框 9 条 `style-spec` 字段 + 四语言 `styleLabels`（含 dist）并把注册表门禁
  分母 32 → 41。i18n 七项检查**全绿**（registry 175 键 ×4、占位 0）；page-editor 13 files /
  **253 tests** 绿。
- **真库 IT（2026-11-07，最新 HEAD `f11f15e84` + Docker 29.8.0）**：本轮适配过的 7 个 Testcontainers IT
  **40/40 绿**——IdentityVerticalSliceIT 8、LoginLockoutVerticalSliceIT 3、V2AdminRbacVerticalIT 9、
  RegisterAtomicityVerticalSliceIT 3、ApprovalCenterIT 7、NotificationOutboxIdentityIT 7、
  SocialCommentRollbackIT 3。恢复演练已跑（见 §三，迁移头 V152）；其余 E3 外部证据
  （微信沙箱/真实回调/双副本 WS/真机/告警送达）仍未跑。
- **HEAD 另一处会话级不一致**：`menu.ts` 已有 `/v2/notifications` 叶子（6cb1dd53 起），
  而 `router/index.ts` 的对应路由尚未提交；工作树里已由对方 WIP 补齐（本批提交时按归属过滤，
  未夹带该路由）。合并该会话分支前需把菜单/路由/视图/API 一起落链，否则 HEAD 的 menu.spec 会红。
- **2026-11-06 工作树编译红（已随并行提交修复）**：`StudentContentVisibilityTest` 的
  `ReaderCase.VERIFIED` 引用问题已不在工作树（该文件当前无未提交改动），不再阻塞共享树编译。
- **HEAD 提交树的一处红（本批已补）**：`6d647e86` 只落了 `V2NotificationControllerTest` 的
  `outcome/decisionReason` 断言，未落控制器实现，HEAD 上该用例应红；P2-10 提交的控制器文件
  带上这段接线，并在本批复跑 18/18 绿。

- **并行 WIP 批量落链（2026-11-09，`e540f75e8` + `89983af5` + `d89ae6f7`）**：工作树剩余可入链批次
  457 文件整体提交（page-editor/二手/跑腿/活动/审批管理端、契约/i18n/迁移/门禁/审查报告）；
  批量提交带入了 V159 费用共担的迁移/领域/端口/Jooq/装配，但配置服务、买家读取器与
  `toUuid→fromBytes` 修正仍在工作树，`89983af5` 补齐后干净树 `test-compile` 恢复 BUILD SUCCESS；
  `d89ae6f7` 把放错目录的 V159 回滚挪回 `migration/rollback`，链上迁移恢复 **159/159**。
  - 读数（批量内容）：后端全量 **4157/0/0/0**；管理端 **1366/1366**；小程序 **2061/2061**；
    契约 **202/202**；contract-sync 0；schema/baseline/UI token/gate-runtime 0。
  - 本地 `.audit-*`、审查过程目录、`patch_jar_v153.py`、`secondhand-pm-fixes.patch` 按本地产物排除。
  - **共享树随后出现新 page-skin WIP**：`V159__page_skin_config.sql` 与已入链的
    `V159__errand_fee_sharing_settings.sql` **撞号**；page-skin 的 mini 代码使当前 mini 全量
    37 files / 387 tests 红。未入链，需该泳道重排版本并修 page-skin 后再提交。

## 五、建议下一批

1. 与并行会话对齐 P0-02/03、P1-01/02 与 consent 收口，合并后复跑全量与 P0 资金链 IT。
2. E3 证据环境（沙箱商户号、真机、双副本）优先于 P2 功能。

## 六、P2 结论（2026-11-06，D7 等）

| 卡 | 结论 | 落地 |
|---|---|---|
| P2-01 广告位 C 端消费 | D7 延后并隐藏后台入口 | 菜单 `/v2/ad-slots` 与路由已隐藏（页面/端点保留，恢复时同权限键一起恢复）；不承诺 C 端投放 |
| P2-02 课程课表/课件 | 明确不承诺 | 产品范围不含 C 端课表/课件（无端点、无入口）；管理端仅课程目录+评分 |
| P2-03 骑手收益明细 | D7 延后并隐藏入口 | 菜单 `/v2/riders/earnings` 与路由已隐藏；不展示空骨架页 |
| P2-04 Feed 权重/个性化 | 移除假权重展示 | 只保留真实“推荐模式”配置；只读假权重控件已删除，不再展示未生效数字 |
| P2-05 低代码审批/灰度 | 明确 v1 不承诺 | 发布即全量 + 回滚是现有能力；审批/灰度不在首发范围，不展示入口 |
| P2-06 安全策略阈值 | 已收口（控件移除） | 未开通的“新设备/新 IP 连续 N 次阈值”控件已移除，既有测试钉住 |
| P2-07 AppID/隐私/域名 | 阻塞于外部资产 | `touristappid` 仍为占位；需 PM 提供真实 appid 并在微信后台配置域名/隐私指引后才能真机发布 |
| P2-08 tracing/集中日志 | 登记为缺口 | 无 OTel/Loki；排障以 Prometheus/Grafana/结构化日志（traceId/tenantId）为准，不宣称分布式 tracing |
| P2-09 运行时 OpenAPI | 决定不加 springdoc | 生产不暴露运行时契约端点；联调口径以 `packages/api-contract/openapi.yaml` 为准 |
| P2-10 通知未读数按类目 | **已收口（2026-11-06）** | 新增 `GET /api/v2/notifications/unread-counts`：社交（GROUP BY action）+ 平台（GROUP BY kind）两源在服务端合并，九类恒在、`total` 为合计；小程序类目胶囊显示角标（>99 显示 99+），点开未读/全部已读后更新。聚合失败只牺牲角标，列表照常。读数见 §三与 `audit-evidence/20261103-pmx-p2-10/` |

> P2 均为完善度项：不影响 P0/P1 的缺陷判定，但 P2-01/03/04/06 的“隐藏/删假控件”已消除假入口；其余为明确不承诺或外部阻塞。
> P2-10 的提交同时补齐 HEAD 缺失的 P1-12 交付层接线（`outcome/decisionReason`），原 HEAD 红已复绿。
