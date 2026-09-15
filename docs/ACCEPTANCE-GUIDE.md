# 肥哥校园 功能验收指南（上线前人工回归）

> 用途：上线前以"真实手机（微信开发者工具真机预览 / 体验版）+ 管理后台"做一轮人工功能回归。
> 范围：近期功能波次交付的全部新功能（组局付费代收、抽奖自动开奖+核销、跑腿凭证照片+双向评价、编辑器云端模板库、课表编辑、二手发货单号与退款仲裁、AI 会话持久化、分享卡片、跨校广场、评分 10 分制、通知跳转映射）+ 安全验收项。
> 依据：`audit-findings/v5-r1-p1-backend.md`、`audit-findings/v5-r2-p1-mini.md`、`audit-findings/v8-r2-features.md` 等实现/复审汇报，以及 [docs/operations/KNOWN-ISSUES-AND-OPS.md](./operations/KNOWN-ISSUES-AND-OPS.md) 第 10 节低危残留登记簿。
> 约定：本文引用的页面路径均为 `apps/mini-program/src/` 或 `apps/admin/src/` 下的相对路径；后端端点均已对照 `server/feige-web/src/main/java/com/feige/web/controller/` 源码核实（编写日期 2026-09-16）。

---

## 目录

1. [使用说明](#1-使用说明)
2. [验收用例](#2-验收用例)
   - 2.1 二手交易（SEC）
   - 2.2 组局（PRT）
   - 2.3 抽奖（LOT）
   - 2.4 活动（ACT）
   - 2.5 跑腿（ERN）
   - 2.6 AI 助手（AIC）
   - 2.7 课表（SCH）
   - 2.8 页面编辑器（EDT）
   - 2.9 通知跳转（NTF）
   - 2.10 评分 10 分制（RAT）
   - 2.11 跨校广场（CRS）
   - 2.12 分享卡片（SHR）
   - 2.13 安全验收（SEC-U）
3. [已知行为差异说明（验收时"不是 bug"）](#3-已知行为差异说明验收时不是-bug)
4. [验收结果汇总](#4-验收结果汇总)

---

## 1. 使用说明

### 1.1 环境准备

| 环境 | 启动方式 | 要点 |
|---|---|---|
| 中间件 | `docker compose up -d mysql redis rabbitmq` | 三者均为后端启动硬依赖；ES 可选（双条件启用：`--profile es` 且 `.env` 中 `ES_ENABLED=true`，否则搜索走 MySQL LIKE 降级，属预期行为） |
| 后端裸跑 | `cd server && mvn spring-boot:run -pl feige-web -am` | 默认端口 8082；dev profile 全默认值可直接起；`server/` 是 packaging=pom 聚合工程，**不可**在 server/ 根目录直接 `mvn spring-boot:run`。详见 [README.md](../README.md)「快速开始」 |
| 小程序 dev | `pnpm install && pnpm dev:mini` → 微信开发者工具导入 `apps/mini-program` | API 地址硬编码于 `apps/mini-program/config/dev.ts`（`http://localhost:8082`），不读 .env；真机预览需改为局域网 IP。详见 README |
| 管理后台 dev | `pnpm dev:admin` | http://localhost:3100 ；详见 README |

**登录与测试账号准备（dev）：**

- 小程序端登录走 `POST /v1/auth/wx-login`（微信 code）或手机号验证码 `POST /v1/auth/sms/send` + `POST /v1/auth/phone-login`。dev 环境未配置阿里云短信时，验证码**降级输出到后端日志**（搜关键字「短信服务降级」即可拿到验证码），便于批量准备账号。
- 管理后台登录走 `POST /v1/auth/admin/login`：账号必须在 `FEIGE_ADMIN_USER_IDS` 白名单内且 `userType>=3`；如启用 2FA 需先在管理端完成 `POST /v1/auth/admin/2fa/setup` 绑定。
- 真实支付前提：二手下单 / 组局付费加入 / 跑腿发单 / 活动押金均走**微信真实支付通道**（仅 `vip` / `ai_token` / `admire` 三类走虚拟支付）。无微信商户配置的环境，付费链路用例需在配好支付的联调环境执行，或标记"环境受限跳过"并在汇总表备注。

### 1.2 测试账号矩阵

| 角色 | 代号 | 所需认证状态 | 主要用途 |
|---|---|---|---|
| 学生 A | stu-A | 普通注册用户（学校 S1，如 schoolId=1），微信登录有效 | 买家 / 二手出价方 / 跑腿发单方 / 组局与抽奖参与者 / 报名者 |
| 学生 B | stu-B | 普通注册用户（学校 S1） | 卖家 / 出价对手方 / 跑腿接单前身份 / 抽奖组织者 / 通知互发对端 |
| 骑手 | rider | 学生 B 或独立账号，**已通过骑手审核**（管理端 `/v1/rider/{riderId}/audit` 审核通过） | 接单、上传取/送凭证、评价发布者 |
| 组织者 | owner | 学生 A 或独立账号，**已通过活动组织者认证**（`POST /v1/activity/owner/apply` → 管理端审核），用于活动域；组局组织者无需认证（创建人即组织者） | 建活动、发签到码、核销；建组局、审核报名、关闭组局 |
| 管理员 | admin | `FEIGE_ADMIN_USER_IDS` 白名单内、`userType>=3`；**必须配置 `school_id`**（见已知差异 V3-R1-6） | 骑手/组织者审核、二手仲裁工作台、管理后台各业务页回归、客服介入 |

> 建议真实准备 5 台设备或 4 台手机 + 1 台电脑（管理后台）；至少 stu-A 与 stu-B 必须是两台独立手机，因为议价、核销、评价、脱敏等用例都要求"双端同时在线互看"。

### 1.3 数据清理约定

1. 验收期间产生的全部业务数据（商品、帖子、组局、抽奖、活动、跑腿单、AI 会话等）**标题/名称统一加前缀 `[验收]`**；压测或批量造数场景加前缀 `[perf]`。两类前缀数据均不进生产。
2. 单轮验收结束后按前缀清理，示例口径（表名以 `server/feige-service` 各领域实体 @TableName 为准）：
   ```sql
   -- 思路示例：按前缀 + 时间窗定位后逐表清理，清理前先备份
   SELECT id, title, create_time FROM bbs_second_hand_order WHERE title LIKE '[验收]%' AND create_time > '<验收开始时间>';
   ```
3. 支付类数据**不可直接删**：`bbs_pay_record` 是支付事实源（组局付费以它为占位依据），验收退款/仲裁用例产生的资金记录保留原样并注明"验收数据"，避免破坏对账链路。
4. 验收用 AI 会话用例结束后在小程序内逐个删除（会走 `DELETE /v1/ai/chat/sessions/{id}`，顺带覆盖删除用例）。

### 1.4 结果记录约定

每个模块的用例表后附「模块执行记录」填空表。用例判定口径：**通过 / 失败 / 阻塞（环境受限）/ 跳过（备注原因）**。失败项必须附截图或录屏 + 请求路径 + 后端日志时间点。

---

## 2. 验收用例

### 2.1 二手交易（SEC）

涉及页面：`apps/mini-program/src/package_trade/pages/secondhand/`（index 列表 / detail 详情 / publish 发布 / payment 支付 / my-center 卖家·买家操作台 / my-orders 订单 / seller 卖家主页）。
涉及后端：`SecondhandController`（`/v1/secondhand/*`）、`SecondHandChatController`（`/v1/secondhand-chat/*`）、`AdminSecondhandController`（`/v1/admin/secondhand/arbitration*`）、`PaymentController`。

| 编号 | 用例 | 前置条件 | 步骤 | 预期结果 | 角色 |
|---|---|---|---|---|---|
| SEC-01 | 发布商品（多图） | stu-A 已登录 | 进入 二手 → 发布 `package_trade/pages/secondhand/publish`；填标题（加 `[验收]` 前缀）、价格、分类，上传 ≥3 张图，提交 | 发布成功；`POST /v1/secondhand`（限流 10/60s）返回商品 id；列表页与个人主页可见 | stu-A |
| SEC-02 | 详情页图片轮播 | SEC-01 已发布 | stu-B 打开该商品详情 `detail` | 多图可左右轮播切换，价格/描述/成色与发布一致；`GET /v1/secondhand/{id}` 正常 | stu-B |
| SEC-03 | 我想要 → 私聊带商品卡片 | SEC-02 | stu-B 在详情页点「我想要」（`POST /v1/secondhand/{id}/want`，限流 20/60s）→ 进入私聊 | 想要数 +1；聊天会话建立， stu-A 收到会话（`GET /v1/secondhand-chat/list`），会话内展示商品卡片（`POST /v1/secondhand-chat/item-card`） | stu-B / stu-A |
| SEC-04 | 买家出价（议价） | SEC-03 会话已建立 | stu-B 在聊天中发起出价（`POST /v1/secondhand-chat/offer`，body 含 offerPrice/itemId） | stu-A 收到出价消息卡片，展示出价金额与备注 | stu-B |
| SEC-05 | 卖家接受出价 → 改价 | SEC-04 | stu-A 点「接受出价」（`PUT /v1/secondhand-chat/offer/accept/{chatId}?newPrice=&itemId=`） | 商品价格同步改为出价价；双方会话收到系统提示。**幂等**：重复点接受不重复改价、不重复通知（V45 `offerState` 单次生效，第二次请求幂等返回或冲突提示） | stu-A |
| SEC-06 | 买家下单支付（担保） | SEC-05 改价后 | stu-B 详情页点「立即购买」→ `POST /v1/secondhand/order`（限流 5/60s）→ 支付页 `payment` 拉起微信支付（`POST /v1/payment/create`，bizType=SECONDHAND） | 支付成功后订单生成，商品转为"已锁定/交易中"；金额与改价后一致 | stu-B |
| SEC-07 | 卖家发货（填写运单号） | SEC-06 支付成功 | stu-A 进 `my-center`「已卖出」tab → 「标记已发货」→ 输入运单号（≤64 字符，trim 非空）提交（`PUT /v1/secondhand/{id}/delivery`） | 卡片出现「已发货」徽标；运单号与发货时间落库（`delivery_no`/`delivered_time`）。已放款/退款中/仲裁中的订单不可再改单号 | stu-A |
| SEC-08 | 买家查看运单号 | SEC-07 | stu-B 进 `my-center`「我买到的」tab | 该商品卡片展示运单号 + 发货时间（真数据源，非本地缓存标记） | stu-B |
| SEC-09 | 买家确认收货（放款） | SEC-08 | stu-B 在「我买到的」对该单点「确认收货」（`PUT /v1/secondhand/{id}/confirm`） | 订单完成，担保放款给卖家；双方钱包/资金流水正确（escrow 状态机推进） | stu-B |
| SEC-10 | 买家申请退款（附凭证） | 重复 SEC-06 造一单（未确认收货） | stu-B 在订单资金页发起退款，填理由 + 上传凭证图（`PUT /v1/secondhand/{id}/refund/request`，body 含 reason/evidenceUrls） | 申请成功；订单进入"退款申请中"；卖家收到通知，`my-center`「已卖出」出现待处理角标 | stu-B |
| SEC-11 | 卖家同意退款 | SEC-10 | stu-A 点「同意退款」（`PUT /v1/secondhand/{id}/refund/approve`） | 原路退款给买家；担保款项回退；商品按规则回到在售/下架 | stu-A |
| SEC-12 | 卖家拒绝退款 | 再造一单并发起退款 | stu-A 点「拒绝退款」，理由必填（`PUT /v1/secondhand/{id}/refund/reject`，body 含 reason） | 拒绝成功且通知买家；订单回到交易中；买家可再次申请或申请仲裁 | stu-A |
| SEC-13 | 客服介入仲裁 | 一单处于"退款申请中"（双方协商不一致） | stu-B（或 stu-A）申请客服介入（`PUT /v1/secondhand/{id}/refund/arbitrate`）；admin 登录管理后台 → 二手管理 `views/business/secondhand.vue` 仲裁工作台，查 `GET /v1/admin/secondhand/arbitration`，对该单执行「放款」（`PUT .../arbitration/{id}/release`）或「退款」（`PUT .../arbitration/{id}/refund`） | 仲裁列表可见纠纷单；执行后资金按裁决放款/退款，订单终态正确，双方收到结果通知 | admin / stu-A / stu-B |
| SEC-14 | 卖家操作台：擦亮/降价/下架 | stu-A 在售商品 ≥1 | 在 `my-center`「在售」分别执行：擦亮（`PUT /v1/secondhand/{id}/bump`）、降价（`PUT /v1/secondhand/{id}/price`）、下架（`PUT /v1/secondhand/{id}/status`） | 擦亮后排序刷新；降价后详情页价格即时更新；下架后列表不可见、详情不可再下单 | stu-A |
| SEC-15 | 收藏商品 | SEC-01 商品在售 | stu-B 详情页收藏（`POST /v1/secondhand/{id}/favorite`）→ 进 `my-center`「收藏」tab | 收藏计数 +1（`GET /{id}/favorite/count`）；收藏列表可见该商品；重复收藏不重复计数 | stu-B |
| SEC-16 | 浏览历史 | stu-B 已浏览多个商品 | 进 `my-center`「浏览历史」tab（`GET /v1/secondhand/history`） | 历史按时间倒序展示近期浏览过的商品 | stu-B |
| SEC-17 | 卖家主页 | SEC-01 | 在详情页点卖家头像进入 `seller` 页（`GET /v1/secondhand/seller/{sellerId}/profile` + `/seller/{sellerId}/items`） | 展示卖家在售商品列表与信用信息（`GET /v1/secondhand/credit/{sellerId}`）；不可见卖家隐私信息 | stu-B |

**模块执行记录（SEC）**

| 用例编号 | 通过/失败/阻塞/跳过 | 实际结果 | tester | 日期 |
|---|---|---|---|---|
| SEC-01 | | | | |
| SEC-02 | | | | |
| SEC-03 | | | | |
| SEC-04 | | | | |
| SEC-05 | | | | |
| SEC-06 | | | | |
| SEC-07 | | | | |
| SEC-08 | | | | |
| SEC-09 | | | | |
| SEC-10 | | | | |
| SEC-11 | | | | |
| SEC-12 | | | | |
| SEC-13 | | | | |
| SEC-14 | | | | |
| SEC-15 | | | | |
| SEC-16 | | | | |
| SEC-17 | | | | |

### 2.2 组局（PRT）

涉及页面：`apps/mini-program/src/package_trade/pages/party/publish`（创建）、`party-list`、`party-detail`、`party/my-joins`、`party/my-posts`。
涉及后端：`PartyController`（`/v1/party/*`）、`PaymentServiceImpl`（bizType=PARTY，服务端 `quotePartyPayment` 报价，先支付后占名额）。

| 编号 | 用例 | 前置条件 | 步骤 | 预期结果 | 角色 |
|---|---|---|---|---|---|
| PRT-01 | 免费组局创建（旧路径） | owner（stu-A）已登录 | 组局 → 发布 `party/publish`，price 填 0/留空，提交（`POST /v1/party/create`，限流 10/60s） | 创建成功；他人加入**不**拉起支付，直接占名额 | stu-A |
| PRT-02 | 付费组局创建 | 同上 | 发布时设置每人费用 price>0，maxNum=2，提交 | 创建成功；详情页展示"在线支付后加入，平台代收"文案 | stu-A |
| PRT-03 | B 支付加入（占名额） | PRT-02 | stu-B 在 `party-detail` 点「支付加入」→ `POST /v1/payment/create`（bizType=PARTY，金额以服务端报价为准）→ 微信支付 → 轮询支付状态（skipCache） | 支付完成后自动入局：名额 +1；`GET /v1/party/{id}/joined` 返回已加入；组局详情成员列表含 stu-B | stu-B |
| PRT-04 | 满员拒绝第二人 | PRT-03 后名额已满 | stu-A（另一小号 stu-C）尝试加入 | 满员时被拒（支付预检即拦截，不产生扣款）；如出现极端并发"支付成功但满员"，订单资金走人工退款 SOP（见已知差异），页面有对应提示 | stu-C |
| PRT-05 | 已支付未加入的兜底 | PRT-03 支付回调延迟场景（支付成功但轮询超时） | stu-B 重试点击加入 | 前端识别"已支付过该组局报名费"后**跳过下单直接调加入**（`POST /v1/party/{id}/join`），不再陷入重试死循环；最终入局成功 | stu-B |
| PRT-06 | 退出与关闭组局 | PRT-03 已入局 | stu-B 退出（`POST /v1/party/{id}/leave`）；stu-A 关闭组局（`PUT /v1/party/{id}/status`） | 退出后名额回收；关闭后新成员不可再加入；名单页 `GET /v1/party/{id}/applicants` 与审核（approve/reject）功能正常 | stu-B / stu-A |
| PRT-07 | 付费组局退款联动（防白嫖） | PRT-03 已占名额 | stu-B 尝试走用户通道对 PARTY 支付单自助退款（`POST /v1/payment/refund`） | 服务端拒绝（`validateBusinessStateForRefund` 有 PARTY 分支）：已占名额不可自助退款，席位不被"退款白嫖"；退款仅走管理端/人工 SOP | stu-B |

**模块执行记录（PRT）**

| 用例编号 | 通过/失败/阻塞/跳过 | 实际结果 | tester | 日期 |
|---|---|---|---|---|
| PRT-01 | | | | |
| PRT-02 | | | | |
| PRT-03 | | | | |
| PRT-04 | | | | |
| PRT-05 | | | | |
| PRT-06 | | | | |
| PRT-07 | | | | |

### 2.3 抽奖（LOT）

涉及页面：`apps/mini-program/src/package_misc/pages/lottery`（详情/参与/开奖/核销）。注意：该页无 tab 直达入口，通过**分享卡片或帖子内容卡进入**（见已知差异 F-3）。
涉及后端：`LotteryController`（`/v1/lottery/*`）、`LotteryScheduledTasks.autoDrawDueLotteries`（每分钟扫描，ShedLock 保护）。

| 编号 | 用例 | 前置条件 | 步骤 | 预期结果 | 角色 |
|---|---|---|---|---|---|
| LOT-01 | 创建抽奖 | stu-A 已登录 | 创建抽奖（`POST /v1/lottery/create`，限流 3/60s），设置奖品、名额、deadline（建议设为 2~3 分钟后便于验收自动开奖） | 创建成功，生成帖子/内容卡，可分享 | stu-A |
| LOT-02 | 参与与防重 | LOT-01 | stu-B 参与（`POST /v1/lottery/participate`，限流 5/60s）；再次点击 | 首次成功；重复参与被幂等拒绝（前端提示"已参与过此抽奖"）；`GET /v1/lottery/checkParticipated` 返回 true | stu-B |
| LOT-03 | 截止禁用与自动开奖 | LOT-01 deadline 已过（开奖任务未跑窗口内） | ① deadline 后立即刷新页面；② 等待 ≥1 个扫描周期（任务 fixedDelay=60s，启动后 initialDelay=90s） | ① 页面指针显示"已截止"，点击参与 toast「活动已截止」且不发请求；② 到点后任务自动开奖，`activityState` 变为已开奖，中奖名单生成 | stu-B / 系统 |
| LOT-04 | 中奖通知携码 | LOT-03 stu-B 中奖 | stu-B 打开通知（`pages/notification`）→ 进抽奖页查看「我的结果」（`GET /v1/lottery/my-result`） | 中奖者可见**本人**核销码大字卡片（verifyCode 仅 winner 分支返回，非中奖/他人拿不到）；通知可跳转 | stu-B |
| LOT-05 | 创建者核销 | LOT-04 | stu-B 向 stu-A 出示码；stu-A 在抽奖页核销面板输入码（或从 `GET /v1/lottery/{lotteryId}/winners` 名单点核销，recordId 与码双重比对），`POST /v1/lottery/prize/{recordId}/verify` body `{code}`（限流 30/60s） | 核销成功返回核销人与奖品信息；名单与"我的结果"即时翻转为已核销；中奖者端状态同步 | stu-A / stu-B |
| LOT-06 | 错码/重复核销 | LOT-05 已核销 | stu-A 输入错误码；再对同一中奖者重复核销 | 错误码提示「核销码无效…」；重复核销提示「该核销码已核销，请勿重复核销」（CAS `prize_claimed` 防并发双核），两者文案可区分 | stu-A |

**模块执行记录（LOT）**

| 用例编号 | 通过/失败/阻塞/跳过 | 实际结果 | tester | 日期 |
|---|---|---|---|---|
| LOT-01 | | | | |
| LOT-02 | | | | |
| LOT-03 | | | | |
| LOT-04 | | | | |
| LOT-05 | | | | |
| LOT-06 | | | | |

### 2.4 活动（ACT）

涉及页面：`apps/mini-program/src/package_misc/pages/sign-up`（活动详情/报名/签到码）、`activity-verify`（组织者核销台）、`activity-list`。
涉及后端：`ActivityController`（`/v1/activity/*`）、`PaymentServiceImpl`（bizType=SIGNUP：金额一律服务端取 `SignUpActivity.deposit`，免费活动拒建单）。

| 编号 | 用例 | 前置条件 | 步骤 | 预期结果 | 角色 |
|---|---|---|---|---|---|
| ACT-01 | 组织者认证与建活动 | stu-A 未认证 | `POST /v1/activity/owner/apply` 申请 → admin 在管理后台审核（`views/business/activity.vue`）→ stu-A 创建活动（`POST /v1/activity`，限流 5/300s），设置押金 deposit>0 | 未认证不可建活动；审核通过后创建成功；活动出现在列表（`GET /v1/activity/list`） | stu-A / admin |
| ACT-02 | 报名（押金先付后报） | ACT-01 | stu-B 在 `sign-up` 页点报名 → 先拉起押金支付（`POST /v1/payment/create`，bizType=SIGNUP，**金额以服务端 deposit 为准**）→ 支付成功后自动完成报名（`POST /v1/activity/{activityId}/sign-up`，限流 10/60s） | 报名成功；已支付凭证按 userId+activityId 本地留存，重试报名**不会重复扣款**；名额 -1 | stu-B |
| ACT-03 | 押金金额服务端化/免费活动拒建单 | ACT-01 | ① 造 deposit≤0 的免费活动尝试报名走支付建单；② 观察 ACT-02 的支付单金额 | ① 免费活动直接拒绝建支付单（deposit≤0 拒单）；② 任何客户端传参都改不了金额（服务端取 deposit；低价 PAID 单不认可锁名额） | stu-B |
| ACT-04 | 签到码生成与展示 | ACT-02 已报名 | stu-B 在 `sign-up` 页查看签到码卡片（`GET /v1/activity/{activityId}/my-signup`；存量记录懒生成回写） | 卡片仅本人可见（JWT 本人记录），常驻"向组织者出示"引导；已核销后显示"已核销签到 · 时间" | stu-B |
| ACT-05 | 组织者核销签到 | ACT-04 | stu-A 在活动页（组织者入口，无需自己报名）进入 `activity-verify` 核销台 → 输入 stu-B 出示的码（`POST /v1/activity/{activityId}/verify`，限流 30/60s） | 核销成功回显姓名与已核销计数；连续核销输入框清空；错码提示「核销码无效…」、重复核销提示「该核销码已核销…」，文案可区分 | stu-A / stu-B |
| ACT-06 | 防自签校验 | ACT-04 已发码 | stu-B 在 `sign-up` 页尝试自助「活动签到」（`POST /v1/activity/{activityId}/check-in`） | 已签发核销码的记录拒绝自签，提示"需组织者核验签到，请向组织者出示您的签到码" | stu-B |

**模块执行记录（ACT）**

| 用例编号 | 通过/失败/阻塞/跳过 | 实际结果 | tester | 日期 |
|---|---|---|---|---|
| ACT-01 | | | | |
| ACT-02 | | | | |
| ACT-03 | | | | |
| ACT-04 | | | | |
| ACT-05 | | | | |
| ACT-06 | | | | |

### 2.5 跑腿（ERN）

涉及页面：`apps/mini-program/src/package_errand/pages/`（errand-publish 发单 / errand-list 大厅 / errand-detail 详情 / my-orders 我的订单 / my-center 骑手台 / rider-apply 骑手申请 / errand-rate 评价）。
涉及后端：`ErrandController`（`/v1/errand/*`）、`ErrandRiderController`（`/v1/rider/*`）、`ErrandOrderServiceImpl`（凭证五层校验、取消自动退款）。

| 编号 | 用例 | 前置条件 | 步骤 | 预期结果 | 角色 |
|---|---|---|---|---|---|
| ERN-01 | 骑手申请 | stu-B 未认证骑手 | `rider-apply` 页提交申请（`POST /v1/rider/apply`） | 申请成功，状态待审核；`GET /v1/rider/info` 可查 | stu-B |
| ERN-02 | 管理员审核骑手 | ERN-01 | admin 管理后台 → 骑手管理 `views/business/rider.vue` → 审核通过（`PUT /v1/rider/{riderId}/audit`） | stu-B 变为已认证骑手，可接单；封禁接口（`/ban`）反向验证一次更佳 | admin |
| ERN-03 | 发布跑腿单 | stu-A 已登录 | `errand-publish` 发单（`POST /v1/errand/publish`，限流 10/60s），含酬金与联系方式 | 发布成功，出现在大厅 `GET /v1/errand/list` | stu-A |
| ERN-04 | 发单支付（托管） | ERN-03 | 发单流程拉起支付（`POST /v1/payment/create`，bizType=ERRAND） | 支付成功，订单进入待接单，酬金平台托管 | stu-A |
| ERN-05 | 骑手接单 | ERN-04 | stu-B（骑手）在大厅/详情接单（`POST /v1/errand/{id}/accept`） | 订单进入进行中（orderState=2）；双方可见对方联系方式原文 | stu-B |
| ERN-06 | 取件凭证照片 | ERN-05 | stu-B 在 `errand-detail` 拍照/选图上传取件凭证（`POST /v1/errand/{id}/evidence`，body `{type:'pickup', photoUrl}`，限流 20/60s；URL 经 `POST /v1/upload/image`） | 上传成功；详情页"取件凭证"区显示缩略图，可预览；状态不符（未接单）时按钮不渲染且服务端白名单拒绝 | stu-B |
| ERN-07 | 骑手完成 | ERN-06 | stu-B 点完成（`POST /v1/errand/{id}/finish`） | 订单 orderState=5；托管酬金按结算规则入骑手账户；通知发布者 | stu-B |
| ERN-08 | 送达凭证照片 | ERN-07 | stu-B 上传递送凭证（type='deliver'；FINISHED 态允许重传覆盖） | 送达凭证展示成功；重复上传覆盖旧图 | stu-B |
| ERN-09 | 双向评价 | ERN-07 完成 | stu-A 评价骑手（`POST /v1/errand/{id}/rate`，score 1-5，tags/content 选填，限流 10/60s）；stu-B 反向评价发布者；双方查看 `GET /v1/errand/{id}/ratings` | 双向各评一次；重复进入评价页显示"您已评价过此订单"只读态（幂等）；评价返回后详情页/我的订单 useDidShow 自动刷新入口与评价区 | stu-A / stu-B |
| ERN-10 | 凭证与联系方式三方脱敏 | ERN-05 进行中的单 | stu-C（同校第三名学生）打开该单详情 `GET /v1/errand/{id}` | stu-C 看不到：联系方式原文（`orderContact` 返回 `138****1234` 形式）、支付单号（置空）、取/送凭证图（置 null 且前端不渲染空图）；大厅列表同策略 | stu-C |
| ERN-11 | 取消自动退款 | ERN-04 已支付未接单（或再造一单接单后取消） | stu-A 取消订单（`POST /v1/errand/{id}/cancel`） | 已支付订单取消后**自动原路退款**给发布者（afterCommit 执行，失败由对账任务重试）；已接单的会通知骑手；完成后申诉再取消的不自动退（骑手可能已结算） | stu-A |
| ERN-12 | 返回页面刷新 | ERN-09 评价后 | 从评价页返回 `errand-detail` 与 `my-orders` | 两页 useDidShow 自动重拉详情/列表，入口与评价内容即时收敛（无陈旧 UI） | stu-A |

**模块执行记录（ERN）**

| 用例编号 | 通过/失败/阻塞/跳过 | 实际结果 | tester | 日期 |
|---|---|---|---|---|
| ERN-01 | | | | |
| ERN-02 | | | | |
| ERN-03 | | | | |
| ERN-04 | | | | |
| ERN-05 | | | | |
| ERN-06 | | | | |
| ERN-07 | | | | |
| ERN-08 | | | | |
| ERN-09 | | | | |
| ERN-10 | | | | |
| ERN-11 | | | | |
| ERN-12 | | | | |

### 2.6 AI 助手（AIC）

涉及页面：`apps/mini-program/src/package_ai/pages/ai-chat`。
涉及后端：`AIController`（`/v1/ai/*`：`GET /chat/stream` SSE、`GET|POST /chat/sessions`、`GET /chat/sessions/{id}/messages`、`DELETE /chat/sessions/{id}`、`GET /token` 余额、`POST /token/recharge`）。会话表 V35（`bbs_ai_chat_session`/`bbs_ai_chat_message`）。

| 编号 | 用例 | 前置条件 | 步骤 | 预期结果 | 角色 |
|---|---|---|---|---|---|
| AIC-01 | 会话列表/新建/切换 | stu-A 已登录 | 进 AI 聊天：查看会话列表（`GET /v1/ai/chat/sessions`，标准 PageResult）；点「新建会话」（`POST /v1/ai/chat/sessions`）；在多个会话间切换 | 列表按时间倒序；新建后进入空会话（有欢迎语）；切换会话加载各自历史（`GET /chat/sessions/{id}/messages`），互不串话 | stu-A |
| AIC-02 | 会话持久化 | AIC-01 | 在会话内发 1~2 条消息 → 退出页面/杀掉小程序重进 → 切回该会话 | 历史消息完整保留（服务端持久化，非本地缓存）；刷新后仍在 | stu-A |
| AIC-03 | 删除会话 | AIC-01 至少 2 个会话 | 左滑/长按删除某会话（`DELETE /v1/ai/chat/sessions/{id}`） | 会话与其消息删除；列表收敛；当前会话被删时自动落到其他会话或空态 | stu-A |
| AIC-04 | 多轮上下文 | AIC-01 | 同一会话内连续问"我叫小白 → 我刚才说我叫什么？" | 第二问能引用前文（服务端组装最近 10 条历史发给模型）；切换会话后上下文不带入 | stu-A |
| AIC-05 | 停止生成 | AIC-01 生成中 | 回复流式输出中点「停止」 | SSE 双端 abort；已输出部分保留并追加"（已停止生成）"标注；停止期间发送/切换/删除等操作被禁用 | stu-A |
| AIC-06 | 重新生成 | AIC-01 已有回复 | 对末条回复点「重新生成」 | 请求携带同一 message+sessionId；旧回复气泡被**替换**而非追加；生成期间操作禁用 | stu-A |
| AIC-07 | 复制回答 | 有任意回复 | 点回复气泡的「复制」 | 剪贴板内容与原文一致（Markdown 原文） | stu-A |
| AIC-08 | 余额展示 | stu-A 已登录 | 进入页面查看余额胶囊（`GET /v1/ai/token`）；充值（`package_misc/pages/recharge`）后返回 | 展示当前资源点余额。注意：充值返回后余额胶囊刷新时机有限（见已知差异），验收以重新进入页面后数值正确为准 | stu-A |
| AIC-09 | Markdown 渲染 | AIC-01 | 让模型输出含标题、加粗、代码块、有序/无序列表的回答 | 各元素正确渲染；未闭合代码块/加粗不丢字（半条 Markdown 有兜底）；停止后残留半行不乱渲染 | stu-A |
| AIC-10 | 积分不足提示 | 构造余额为 0/不足的账号 | 发起对话 | 前端识别错误码 70001/“积分不足”，给出明确**充值引导**（跳充值页），而非泛化"服务不可用" | stu-A |

**模块执行记录（AIC）**

| 用例编号 | 通过/失败/阻塞/跳过 | 实际结果 | tester | 日期 |
|---|---|---|---|---|
| AIC-01 | | | | |
| AIC-02 | | | | |
| AIC-03 | | | | |
| AIC-04 | | | | |
| AIC-05 | | | | |
| AIC-06 | | | | |
| AIC-07 | | | | |
| AIC-08 | | | | |
| AIC-09 | | | | |
| AIC-10 | | | | |

### 2.7 课表（SCH）

涉及页面：`apps/mini-program/src/package_schedule/pages/`（schedule 课表 / add 添加·编辑 / settings 设置 / time-schedule 作息时间）。
涉及后端：`OperationController`（`GET /v1/operation/course/list`、`POST /course/add`、`PUT /course/{courseId}`、`DELETE /course/{courseId}`；归属 IDOR 校验）。

| 编号 | 用例 | 前置条件 | 步骤 | 预期结果 | 角色 |
|---|---|---|---|---|---|
| SCH-01 | 添加课程 | stu-A 已登录 | 课表页 → 添加 `add`，填课程名/教师/教室/颜色/星期/节次/周次，提交（`POST /v1/operation/course/add`，限流 10/60s） | 网格对应格位出现课程色块；返回课表页自动重拉（useDidShow） | stu-A |
| SCH-02 | 编辑课程（?id= 回填） | SCH-01 | 点击课程色块 → 详情弹层点「编辑」→ add 页按 `?id=` 回填 → 修改教室与节次保存（`PUT /v1/operation/course/{courseId}`） | 回填完整（含周次缺省 1/16）；保存后课表即时更新；跨用户 id 提示"课程不存在"；他人课程 id 返回 FORBIDDEN | stu-A |
| SCH-03 | 删除课程 | SCH-01 | 长按课程色块 → ActionSheet「删除」→ showModal 二次确认（`DELETE /v1/operation/course/{courseId}`） | 删除成功并重拉；确认文案含课程名 | stu-A |
| SCH-04 | 冲突检测 | 课表已有周一 1-2 节课程 | 添加时间与之重叠（含边界 2/3 节与 1-2 节相接不误报、2/16 边界重叠正确报）的课程 | 弹冲突确认框（展示冲突课程与节次/周次描述）；可选择强制添加；被编辑行自身不与自身误报 | stu-A |
| SCH-05 | 今日高亮 | 当天有课 | 打开课表页停留 ≥60 秒；翻到其他周再翻回 | 今日列与当前节次高亮（60s 定时刷新跨节次）；翻周即灭高亮、回本周恢复 | stu-A |
| SCH-06 | 作息时间联动 | — | 在 `settings`/`time-schedule` 修改作息时间后返回课表 | 课表节次时间按新作息展示（存储键 `feige-time-schedule:<uid>` 按 userId 隔离） | stu-A |

**模块执行记录（SCH）**

| 用例编号 | 通过/失败/阻塞/跳过 | 实际结果 | tester | 日期 |
|---|---|---|---|---|
| SCH-01 | | | | |
| SCH-02 | | | | |
| SCH-03 | | | | |
| SCH-04 | | | | |
| SCH-05 | | | | |
| SCH-06 | | | | |

### 2.8 页面编辑器（EDT，管理后台）

涉及页面：`apps/admin/src/views/page-builder/`（list 列表 / editor 编辑器 / components/TemplateLibraryDialog.vue 模板库弹窗）。路由 `/page-builder` → `/page-builder/list`。
涉及后端：`PageTemplateLibraryController`（`GET|POST /v1/page-builder/templates`、`GET|DELETE /v1/page-builder/templates/{id}`；schema 上限 500KB / 100 块，服务端 canonical 校验）；`PageBuilderController`。

| 编号 | 用例 | 前置条件 | 步骤 | 预期结果 | 角色 |
|---|---|---|---|---|---|
| EDT-01 | 云端模板保存 | admin 已登录，画布有内容 | 编辑器 → 模板库弹窗 →「云端模板」tab → 保存当前页为云端模板（`POST /v1/page-builder/templates`，name≤60，schema≤500KB） | 保存成功后云端列表出现新行；**保存失败时表单输入保留**（异步成功才清空）；校验失败（块数超限/URL 不安全）双端拦截 | admin |
| EDT-02 | 云端模板应用 | EDT-01 | 另一页面打开模板库 → 应用该云端模板 | 弹确认框 → 校验通过后**整页替换**画布并写入历史（可撤销）；失败（超 100 块/schema 非法）时 ElMessage 取消且不污染当前画布 | admin |
| EDT-03 | 云端模板删除 | EDT-01；另准备他校管理员账号（可选） | 模板创建者删除自己的模板（`DELETE /v1/page-builder/templates/{id}`）；如具备双管理员环境，用非创建者验证 403 文案「仅模板创建者或平台管理员可删除」 | 创建者删除成功、列表收敛；非创建者（且非平台管理员 schoolId=0）收到 403 文案且列表保留 | admin |
| EDT-04 | JSON 导出 | 画布有内容 | 模板库 →「导入导出」→ 导出 JSON（`exportSchemaJson`，含 blocks + settings） | 下载/生成 schema.json；内容与画布一致 | admin |
| EDT-05 | JSON 导入 | EDT-04 的文件；另造一个非法 JSON | 导入合法文件成功；导入非法文件 | 合法：整页替换成功；非法：报「导入失败」且画布不受污染 | admin |
| EDT-06 | 快捷键 | 编辑器内 | 使用 Ctrl/Cmd+Z 撤销、Ctrl/Cmd+Shift+Z（或重做键）重做、删除选中块等；按 `?` 呼出快捷键帮助浮层 | 各快捷键生效且与帮助浮层表格一致；历史栈（块+页面设置）回退正确 | admin |
| EDT-07 | 页面设置落库（背景色） | — | 修改页面设置 bgColor 与导航标题 → 保存/导出 → 重新打开该页面 | `schema.settings` 落库（bgColor/navTitle），重新打开后背景色还原；导出 JSON 含 settings | admin |
| EDT-08 | 模板库跨标签页同步 | 两个浏览器标签页打开编辑器 | 标签页 1 保存/删除模板，标签页 2 打开模板库 | 标签页 2 监听 storage 事件合并最新快照，不出现旧列表覆盖新数据（V4-R3-6 已修） | admin |
| EDT-09 | 页面渲染回归 | EDT-07 已保存的页面 | 小程序端访问该页面构建产物 | 背景色/块渲染与编辑器一致（page-renderer-schema 渲染） | stu-A |

**模块执行记录（EDT）**

| 用例编号 | 通过/失败/阻塞/跳过 | 实际结果 | tester | 日期 |
|---|---|---|---|---|
| EDT-01 | | | | |
| EDT-02 | | | | |
| EDT-03 | | | | |
| EDT-04 | | | | |
| EDT-05 | | | | |
| EDT-06 | | | | |
| EDT-07 | | | | |
| EDT-08 | | | | |
| EDT-09 | | | | |

### 2.9 通知跳转（NTF）

涉及页面：`apps/mini-program/src/pages/notification`、`pages/message`；映射函数 `apps/mini-program/src/utils/remind-route.ts`（两页共用，单一映射）。
涉及后端：`RemindController`（`GET /v1/remind/page`、`POST /v1/remind/read`、`POST /v1/remind/read-all`、`GET /v1/remind/unread`）。

Remind.type 口径：1 私信 / 2 点赞 / 3 评论 / 4 关注 / 5 订单状态 / 6 支付结果 / 7 系统+@提及 / 8 跑腿。

| 编号 | 用例 | 前置条件 | 步骤 | 预期结果 | 角色 |
|---|---|---|---|---|---|
| NTF-01 | 点赞/评论/@提及通知 | stu-B 对 stu-A 的帖子点赞、评论、@stu-A | stu-A 打开 `pages/notification` 点对应通知 | 三类均跳转帖子详情 `pages/content-detail/index?id={relateId}` | stu-A |
| NTF-02 | 关注通知 | stu-B 关注 stu-A | stu-A 点该关注通知 | 跳转对方个人主页 `pages/user-home/index?userId={fromUserId}` | stu-A |
| NTF-03 | 私信通知 | stu-B 给 stu-A 发私信 | stu-A 点私信通知 | 跳转与发送者的聊天页 `pages/chat/index?userId={fromUserId}`；缺发送者 id 时回落会话列表 | stu-A |
| NTF-04 | 跑腿通知 | 产生跑腿状态变化通知（type=8） | stu-A 点该通知 | 回落跑腿「我的订单」列表 `package_errand/pages/my-orders/index`（relateId 语义混用，不直达详情） | stu-A |
| NTF-05 | 订单/支付通知不跳转 | 产生订单状态（type=5）或支付结果（type=6）通知 | stu-A 点该通知 | 仅标记已读、不跳转（无可靠直达目标，属设计内行为） | stu-A |
| NTF-06 | 已读/未读数 | 累积若干未读 | 点单条（`POST /v1/remind/read`）；点全部已读（`POST /v1/remind/read-all`）；查未读（`GET /v1/remind/unread`） | 角标/未读数正确递减、清零；已读态样式区分 | stu-A |

**模块执行记录（NTF）**

| 用例编号 | 通过/失败/阻塞/跳过 | 实际结果 | tester | 日期 |
|---|---|---|---|---|
| NTF-01 | | | | |
| NTF-02 | | | | |
| NTF-03 | | | | |
| NTF-04 | | | | |
| NTF-05 | | | | |
| NTF-06 | | | | |

### 2.10 评分 10 分制（RAT）

涉及页面：`apps/mini-program/src/package_rating/pages/`（category-list / object-list / object-detail / share-poster）。
涉及后端：`RatingController`（`POST /v1/rating/score` 校验 0-10、均值 AVG(score)；`POST /score/{ratingId}/like|dislike`）。

| 编号 | 用例 | 前置条件 | 步骤 | 预期结果 | 角色 |
|---|---|---|---|---|---|
| RAT-01 | 10 分制打分 | 存在评分对象 | stu-A 在 `object-detail` 用 picker 选择 1-10 分提交（`POST /v1/rating/score`，限流 10/60s） | 成功提交；picker 范围为 1-10（非 5 星）；重复打分被拦截/只读 | stu-A |
| RAT-02 | 均值 10 分制展示 | RAT-01；stu-B 再打不同分 | stu-A/B 刷新 `object-detail` | 均值显示 `x.x / 10`（AVG(score) 保留 1 位小数）；"全部评价"列表为数字分而非星星重复渲染 | stu-A / stu-B |
| RAT-03 | 评价点赞/点踩 | RAT-02 | 对某条评价点赞/点踩（`POST /v1/rating/score/{ratingId}/like|dislike`） | 计数正确；快速双击不双计（Redis SETNX 守卫；根治唯一索引未落地，见已知差异 DIMC-06） | stu-B |
| RAT-04 | 分享海报 | RAT-01 | `object-detail` →「生成分享海报」（`package_rating/pages/share-poster`） | 海报生成，含对象信息与评分 | stu-A |

**模块执行记录（RAT）**

| 用例编号 | 通过/失败/阻塞/跳过 | 实际结果 | tester | 日期 |
|---|---|---|---|---|
| RAT-01 | | | | |
| RAT-02 | | | | |
| RAT-03 | | | | |
| RAT-04 | | | | |

### 2.11 跨校广场（CRS）

涉及页面：`apps/mini-program/src/package_cross/pages/`（square 广场 / school-list 学校列表 / detail 跨校帖详情 / publish / comments）。
涉及后端：`ContentController`（`GET /v1/content/home?requestType=cross&targetSchoolId=`：仅 cross 分支接受客户端 targetSchoolId，其余场景维持 JWT 本校锁定；`GET /v1/content/schools`）。

| 编号 | 用例 | 前置条件 | 步骤 | 预期结果 | 角色 |
|---|---|---|---|---|---|
| CRS-01 | 切校查看跨校广场 | 学校 S1 的 stu-A、学校 S2 的 stu-C 各发一帖 | stu-A 进广场 `square` → 切换到学校 S2（`GET /v1/content/home`，requestType=cross + targetSchoolId=S2） | 广场展示 S2 的内容（含 stu-C 的帖子）；切回本校恢复本校内容 | stu-A |
| CRS-02 | 学校列表/搜索 | — | `school-list` 页拉取学校（`GET /v1/content/schools`，支持 `schools/search`） | 列表/搜索可用，选择后广场切换目标校 | stu-A |
| CRS-03 | 跨校帖详情与互动 | CRS-01 | stu-A 在跨校广场点开 stu-C 的帖子（`package_cross/pages/detail`） | 详情正常展示；分享卡落地跨校详情深链；评论区加载正常 | stu-A |
| CRS-04 | 越权防护（JWT 锁定） | — | 用非 cross 的 requestType（如 hot/recommend）携带 targetSchoolId 请求 | 服务端忽略 targetSchoolId，仍返回本校数据（防越权拉取他校内容） | stu-A |

**模块执行记录（CRS）**

| 用例编号 | 通过/失败/阻塞/跳过 | 实际结果 | tester | 日期 |
|---|---|---|---|---|
| CRS-01 | | | | |
| CRS-02 | | | | |
| CRS-03 | | | | |
| CRS-04 | | | | |

### 2.12 分享卡片（SHR）

涉及实现：各详情页 `useShareAppMessage`（小程序右上角菜单/`ShareButton` 组件 `open-type="share"`）；管理后台分享配置 `apps/admin/src/views/share-config/index.vue`（路由 `/share-config`）。

| 编号 | 用例 | 前置条件 | 步骤 | 预期结果 | 角色 |
|---|---|---|---|---|---|
| SHR-01 | 组局分享卡 | 存在组局 | `party-detail` 内转发给 stu-B；stu-B 打开 | 卡片标题/封面正确；落地组局详情页且数据加载正常 | stu-A / stu-B |
| SHR-02 | 抽奖分享卡 | 存在抽奖 | `package_misc/pages/lottery` 转发并打开 | 同上（抽奖页无 tab 入口，分享/扫码为主要到达路径，务必真机验证） | stu-A / stu-B |
| SHR-03 | 活动分享卡 | 存在活动 | `package_misc/pages/sign-up` 转发并打开 | 落地活动详情，报名态正确 | stu-A / stu-B |
| SHR-04 | 热帖/帖子分享卡 | 存在帖子 | `package_misc/pages/hot-posts` 与 `pages/content-detail` 分别转发并打开 | 落地对应详情页；首图作封面、标题截断正常 | stu-A / stu-B |
| SHR-05 | 板块分享卡 | 存在板块 | `package_misc/pages/plate-detail` 转发并打开 | 落地板块详情，帖子列表正常 | stu-A / stu-B |
| SHR-06 | 评价分享海报 | 存在评分对象 | `object-detail` 生成海报页转发/保存 | 海报内容完整可保存（配合 RAT-04） | stu-A |
| SHR-07 | 管理端分享配置 | admin 已登录 | 管理后台 → `/share-config`（`views/share-config/index.vue`）维护分享文案/图 → 小程序端验证生效 | 配置保存成功；小程序端分享卡按配置展示（如配置了默认文案/图） | admin |

**模块执行记录（SHR）**

| 用例编号 | 通过/失败/阻塞/跳过 | 实际结果 | tester | 日期 |
|---|---|---|---|---|
| SHR-01 | | | | |
| SHR-02 | | | | |
| SHR-03 | | | | |
| SHR-04 | | | | |
| SHR-05 | | | | |
| SHR-06 | | | | |
| SHR-07 | | | | |

### 2.13 安全验收（SEC-U）

涉及后端：`AuthController`（`POST /v1/auth/logout`：access 入 JWT 黑名单 + 删 refresh token，限流 10/60s）、`RateLimitAspect`（未登录按 IP 限流）、`ErrandController.maskSensitiveFields`、`PaymentServiceImpl`（金额服务端报价）。

| 编号 | 用例 | 前置条件 | 步骤 | 预期结果 | 角色 |
|---|---|---|---|---|---|
| SEC-U-01 | 登出后旧 token 失效 | stu-A 小程序已登录 | ① 登出（mine 页退出登录 → `POST /v1/auth/logout`）；② 用登出前的旧 accessToken 直接调业务接口（如 `GET /v1/errand/my`）；③ 用旧 refreshToken 调 `POST /v1/auth/refresh` | ② 返回 401（access 已入黑名单）；③ 续期失败（refresh 已删除，续期通道被阻断）；④ 登录态接口（如未登录首页）仍正常 | stu-A |
| SEC-U-02 | 未登录限流 | 清 redis 限流计数（或换 IP） | 未登录状态下高频调用公开接口（如二手详情 `GET /v1/secondhand/{id}`、`GET /v1/content/home`）超过限流阈值（RELAXED 档） | 触发限流（429/统一限流响应）；TRUSTED_PROXY_PREFIXES 未配置时按代理 IP 计（dev 直连无代理，按直连 IP 生效） | tester |
| SEC-U-03 | 跑腿联系方式三方脱敏（复验） | 同 ERN-10 的在途单 | 分别以 发布者 / 骑手 / 同校第三人 三方身份拉同一单详情 | 前两方可见 `orderContact` 原文；第三人仅见 `138****1234`，且 `orderPayNumber`、凭证 URL 均不可见；跑腿"我的订单"列表（role 语义）不泄露他人数据 | stu-A / rider / stu-C |
| SEC-U-04 | 支付金额不可篡改 | 任一付费场景 | 抓包/改参将 `POST /v1/payment/create` 的 amount 改小后提交 | 服务端忽略客户端金额（PARTY 取 price、SIGNUP 取 deposit、二手/跑腿取服务端订单金额），按服务端金额下单 | stu-B |
| SEC-U-05 | 管理后台登录防护 | — | ① 非 `FEIGE_ADMIN_USER_IDS` 白名单账号尝试 `POST /v1/auth/admin/login`；② 白名单账号登录 | ① 拒绝；② 成功且 JWT 含 ROLE_ADMIN；管理员账号必须配置 school_id（避免触发 V3-R1-6 跨校视野，见已知差异） | admin |

**模块执行记录（SEC-U）**

| 用例编号 | 通过/失败/阻塞/跳过 | 实际结果 | tester | 日期 |
|---|---|---|---|---|
| SEC-U-01 | | | | |
| SEC-U-02 | | | | |
| SEC-U-03 | | | | |
| SEC-U-04 | | | | |
| SEC-U-05 | | | | |

---

## 3. 已知行为差异说明（验收时"不是 bug"）

以下条目摘自 [docs/operations/KNOWN-ISSUES-AND-OPS.md](./operations/KNOWN-ISSUES-AND-OPS.md) 第 10 节「已知未修问题登记簿」及功能复审报告的登记项，均为**已知晓、已接受风险或产品边界**。验收遇到时记录现状即可，**不要作为缺陷提单**（如与描述不符才提单）。

| # | 现象 | 说明 / 登记编号 |
|---|---|---|
| K-01 | 付费组局没有"签到/核销"环节 | 组局域当前无核销功能（对比活动域的核销码），组织者线下自行确认到场。属当前产品形态，验收勿按"缺少核销"提单 |
| K-02 | AI 会话无"导出"功能 | AI 会话仅有列表/消息/删除/多轮上下文（`/v1/ai/chat/sessions` CRUD），未提供导出端点。属产品边界未做项 |
| K-03 | 报名活动无"已结束"终态，到期不自动关闭 | 登记簿 DIMC-05：deadline 只挡新报名，不挡列表曝光；活动"开始即永生"，管理端无关闭接口。验收看到过期活动仍出现在列表属预期 |
| K-04 | 评论点赞 30 天后可能"清零"、可重复点赞 | DIMC-01：评论点赞 Redis-only（TTL 30 天），键过期后点赞集合丢失、upNum 虚增不可对账。短期接受 |
| K-05 | 帖子被删/下架后其评论仍可读、可点赞 | DIMC-02：评论查询不感知帖子状态。验收遇到"删帖后评论仍可见"属已知残留 |
| K-06 | 投票可被重复计数（极端情况） | DIMC-04：投票防重 Redis-only 且无明细落库，键丢失后可重复投票、ticketNum 虚增 |
| K-07 | 板块"热门排序"实际接近插入序 | DIMC-07：`bbs_plate.upNum/contentNum` 恒 0，`orderByDesc(upNum)` 退化。热门排序不"热"属已知 |
| K-08 | 个人等级统计（发帖/评论/获赞数）只增不减 | DIMC-08：删帖/删评/取消点赞不回退统计。属"累计成就"语义，未最终定夺 |
| K-09 | 组织者/卖家/发单者注销后在途单无人收口 | DIMC-03：注销前置清算 SOP 未建（如组织者注销后活动核销码无人扫、ACCEPTED 跑腿单无确认出口）。验收不要制造"注销有在途单"场景作为通过标准 |
| K-10 | 评价点赞并发双击已缓解但未根治 | DIMC-06：Redis SETNX 守卫已加，根治唯一索引 DDL 未落地；极端并发下仍可能双计 |
| K-11 | AI 资源点 10 元/25 元充值档"赠送点数"仅前端展示 | KNOWN-ISSUES 第 8 节：服务端一律按 1 元=100 点入账（`yuanToTokens`）。高档位充值实到基准点数，验收以服务端入账口径为准 |
| K-12 | 未启用 ES 时搜索走 MySQL LIKE | ES 双条件启用（`--profile es` + `ES_ENABLED=true`）。只起容器不等于启用；LIKE 搜索结果/性能与 ES 有差异属预期 |
| K-13 | HTTP 教务地址课表导入/教务绑定失败 | KNOWN-ISSUES 第 7 节：教务 HTTPS 强制默认（破坏性变更）。非 HTTPS 教务地址需切 HTTPS 或显式配置 `edu-system.allow-insecure` |
| K-14 | schoolId=0 的平台管理员有跨校数据视野 | V3-R1-6（接受风险）：建管理员账号必须配 `school_id`；定期巡检 `userType>=3 AND school_id IS NULL` 存量 |
| K-15 | 二手 7 天自动放款倒计时从支付时刻起算，发货不顺延 | V5-R1-7：卖家第 6 天发货时买家确认窗仍剩 1 天。验收留意该口径，勿按"发货后 7 天"预期 |
| K-16 | 部分页面下拉刷新转圈不消失、AI 余额胶囊充值返回不自动刷新、抽奖页无 tab 直达入口 | 源自 v5-r2 / v8-r2 复审报告的 P3 体验项（F16/F11/F-3 等），未列入登记簿。遇到时记录，不作为上线阻断缺陷 |
| K-17 | 课表"单双周"无独立模型，冲突检测按连续周次保守误报；"不限周次"显示为"第1-16周" | v8-r2 F-14 登记。可强制添加，属设计限制 |

---

## 4. 验收结果汇总

| 模块 | 用例数 | 通过 | 失败 | 阻塞 | 跳过 | tester | 日期 | 备注 |
|---|---|---|---|---|---|---|---|---|
| 2.1 二手交易（SEC） | 17 | | | | | | | |
| 2.2 组局（PRT） | 7 | | | | | | | |
| 2.3 抽奖（LOT） | 6 | | | | | | | |
| 2.4 活动（ACT） | 6 | | | | | | | |
| 2.5 跑腿（ERN） | 12 | | | | | | | |
| 2.6 AI 助手（AIC） | 10 | | | | | | | |
| 2.7 课表（SCH） | 6 | | | | | | | |
| 2.8 页面编辑器（EDT） | 9 | | | | | | | |
| 2.9 通知跳转（NTF） | 6 | | | | | | | |
| 2.10 评分 10 分制（RAT） | 4 | | | | | | | |
| 2.11 跨校广场（CRS） | 4 | | | | | | | |
| 2.12 分享卡片（SHR） | 7 | | | | | | | |
| 2.13 安全验收（SEC-U） | 5 | | | | | | | |
| **合计** | **99** | | | | | | | |

**放行标准（建议）**：安全模块（SEC-U）5 条全部通过且无失败；付费链路（SEC-06/09/13、PRT-03/07、ACT-02、ERN-04/11）全部通过；其余模块失败项均有 P2 及以下定级与排期结论，方可放行。

---

> 文档维护：功能波次新增交付时，请在对应模块追加用例并更新汇总表；端点以 `server/feige-web/.../controller/` 现码为准复核后引用。
