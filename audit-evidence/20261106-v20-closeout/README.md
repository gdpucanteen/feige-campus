# V-20 同意闭环 / CP-04 替身 收口证据（2026-11-06）

- 基线：`0fe861d9`（main）
- 提交：`85c9c002`（定义 8 + 测试 3）、`b4f4c59f`（接线 2）、`0fe861d9`（契约/小程序/测试收口）、
  `64040adf`（money 指标替身）

## 本轮收口内容

- 契约：`AuthWechatSessionRequest` 补 `consents`（REGISTER 分支条件必填），重生成 TS 类型。
- 微信注册：`NEED_PHONE` 时拉取并展示协议勾选；未全部勾选不发注册重发（服务端缺清单 400，
  此前该链路实际不可用）。
- 设置页：新增“协议同意记录”——`GET /account/consents` 展示记录；当前 PUBLISHED 版本未同意时
  就地 `POST /consents` 再同意并回源。两条路由自此有真实消费端。
- i18n：四语言补键；`dist/locales/*/mini.json` 更新（顶层聚合由 `pnpm -C packages/i18n test`
  的 aggregate 步骤生成，本提交不落盘，避免与并行会话生成物冲突）。
- 测试：auth 正反两例、设置页一例；两个既有通知 spec 补 `getNotificationUnreadCounts` 替身
  （P2-10 引入的依赖）。

## 读数

- `check-contract-sync.mjs`：V-20 三项（两条 CONTRACT_UNCONSUMED + `WechatSessionRequest.consents`
  缺字段）全部消失；当前 26 项红全部来自并行 errand 配置 WIP（`V2AdminErrandConfigController`
  工作树未提交），与本轮无关。
- 契约测试：**202/202**。
- 小程序全量：**1994/1994**（155 files，exit 0）；`vue-tsc --noEmit` 通过。
- i18n：`pnpm -C packages/i18n test` 全部检查通过（`ja-JP/mini.json 缺少 @review 标记` 为既有警告）。
- CP-04：干净树 `mvn -pl feige-money -am -DskipTests test-compile` → **BUILD SUCCESS**；
  `PaymentCallbackWiringTest` **6/6**。

## 未验证 / 残余

- **链上编译已恢复（`62dd76274` + `0ff291b56` + `9a4ea7609`）**：`88583890` 补入两个端口后，
  继续补入组局关闭、楼中楼回复、耐久任务指标、审批提醒的定义/夹具与 4 个落链漏改的测试支撑。
  干净 HEAD 全 reactor `test-compile` **BUILD SUCCESS**；全量单测 **3950/0/0/0**（11 模块）；
  自足性闸（含 S8/S9）缺失 0；干净 HEAD `check-contract-sync` **0 项差异**
  （V140 邀请排行榜按“后端先交付、mini 榜单页未接入”登记，页面接入后删除）。
  共享工作树会因未提交的 `growth.ts` 封装报 STALE_ALLOWLIST，属预期正向消费提示。
- **真库 IT（Docker 29.8.0，干净 HEAD）**：本轮适配过的 7 个 Testcontainers IT **40/40 绿**——
  IdentityVerticalSliceIT 8、LoginLockoutVerticalSliceIT 3、V2AdminRbacVerticalIT 9、
  RegisterAtomicityVerticalSliceIT 3、ApprovalCenterIT 7、NotificationOutboxIdentityIT 7、
  SocialCommentRollbackIT 3。
- **恢复演练（2026-11-07，干净 HEAD + Docker 29.8.0，迁移头 V152）**：`recovery-drill.mjs`
  **45/45 断言、exit 0、classification=VERIFIED**（迁移 152 / 基表 162 / 全量产物 62284 字节 /
  RabbitMQ 队列 21）；原始证据 `audit-evidence/recovery/20261107T113533Z/`。E3 其余外部项
  （微信沙箱/真实回调/双副本 WS/真机/告警送达）仍未跑。
- 真机/微信开发者工具未跑：微信注册同意 UI 与设置页再同意为真机人工项。
- 后端 consent 真库 IT 未新增：V-20 的注册/再同意仍以单测与契约检查为证。
