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

- **GR-02 残留（`88583890` 后）**：`PartyNotificationPort` / `BoardAccessPort` 已入链，
  `check-committed-tree-imports --ref HEAD` 缺失 0。但干净全 reactor 编译仍卡在：
  content 的组局关闭成员（`PartyRepository`/`Content`/`ContentPartyState`/`JooqPartyRepository`/
  `InMemoryPartyRepository`，未提交）与 social 的楼中楼回复（`Comment.reply` 全参 /
  `SocialConfiguration`，未提交）。均为并行会话在建特性，本批不代签。
- 真机/微信开发者工具未跑：微信注册同意 UI 与设置页再同意为真机人工项。
- 后端 consent 真库 IT 未新增：V-20 的注册/再同意仍以单测与契约检查为证。
