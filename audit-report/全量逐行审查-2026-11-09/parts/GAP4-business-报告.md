# GAP4-business 补读报告

8 文件共 6083 行，实读 6083 行，缺口 0。

审查人：GAP4@wave1
范围：跑腿履约配置/完成结算/两个小程序 spec/help 页/内容装配/E2E 台架
口径：只读、禁 git、禁抽样；每文件读到真实末行（已用 UTF-8 split 复核）。

## 一、文件实读清单

| # | 文件 | 末行 | 实读 |
|---|------|------|------|
| 1 | apps/mini-program/src/v2/pages/publish/index.spec.ts | 1422 | 1422 |
| 2 | apps/mini-program/src/v2/pages/feed/index.spec.ts | 1392 | 1392 |
| 3 | server-v2/feige-bootstrap/.../config/V2ContentConfiguration.java | 602 | 602 |
| 4 | server-v2/feige-commerce/.../application/ErrandFulfillmentConfigService.java | 511 | 511 |
| 5 | server-v2/feige-commerce/.../application/ErrandCompletionService.java | 493 | 493 |
| 6 | server-v2/feige-commerce/.../application/ErrandServiceSupport.java | 458 | 458 |
| 7 | apps/mini-program/src/v2/pages/help/index.vue | 418 | 418 |
| 8 | server-v2/feige-bootstrap/.../e2e/V2EndToEndFixture.java | 787 | 787 |

合计 6083 行，与 UTF-8 末行计数一致，无中段截断。

## 二、关注点结论

### 1. 跑腿履约配置的缺省值与 fail-open/fail-closed
- **策略与费用边界 fail-closed**：`publishedPolicy`/`publishedFeeBounds` 无发布行返回 `Optional.empty()`，下单入口据此 503（ErrandFulfillmentConfigService.java:414-419）。
- **运营动作闸门 fail-open**：`operationsOf` 无发布行回 `ErrandOperationSettings.DEFAULTS`（:398-400），注释明确"闸门读不到配置时行为不变、不额外拒绝"。这与策略/费用的 fail-closed **不对称**，是设计选择，但对"租户从未发布配置"与"发布后又撤回"两种场景，接单/距离/收货码/催单次数/价值声明上限仍按硬编码默认值放行——见 GAP4-P2-001。
- 激活逻辑 `activateDueConfigs`（:331-356）按行事务、捕获 CAS 冲突跳过，幂等；`nextPublishVersion` 依赖 `(tenant_id, version)` 唯一索引防并发跳号。
- 发布批次 `FEE_MINOR_PLATFORM_MAX = 10_000_000`（¥100,000，:84）为硬上限，suggestedFeeMinor 按区间 clamp。

### 2. 完成结算的幂等与部分失败回滚
- **幂等键**：`settleCompleted` 先发 `ERRAND_SETTLEMENT_DUE` 事件再 `submitEarning`（ErrandCompletionService.java:83-88），结算命令以 `order.earningCommand(..., traceId)` 为业务幂等键；`SETTLEMENT_SUBMIT` 超时扫描（:414-436）按 `completed() && settlementState()==SETTLED` 短路，在途退款短路，其余重投——同键重放由 `settlements.submit` 幂等。
- **部分失败原子性**：完成状态迁移、`commit`、`onCompleted`（电话窗 upsert、成长积分）与结算投递同处一个 `inTransaction`；`submitEarning` 返回 REJECTED 时 `order.failSettlement` 同事务落 `SETTLEMENT_FAILED` 并写审计（ErrandServiceSupport.java:326-342），不跨资源半提交。
- **风险点 GAP4-P2-002**：`revalidateRiderBeforeSettlement`（ErrandServiceSupport.java:362-369）在结算前 `Invariant.check` 抛 `ERRAND_RIDER_NOT_ELIGIBLE`。该抛出发生在完成/重投事务内部，会回滚同事务内的状态迁移；而注释（:360）写"拒绝后订单保持 SETTLEMENT_REQUESTED，由超时任务持续重投"——与实际回滚行为不符。重投路径上骑手若在完成后被封禁，每次扫描都抛同一异常、无可见死信/放弃上限。需运行时/外部告警侧核实。
- **定位 fail-open GAP4-P3-003**：`locationHealthy`（ErrandCompletionService.java:294-296）在 `summary.status()==null` 时直接返回 `true`（健康），即定位信号缺失不阻断自动完成。属刻意降级，但与 STALE/JUMP_DETECTED/NETWORK_UNAVAILABLE 判 false 的口径不对称。

### 3. 两个小程序 spec 是否真断言
- **publish/index.spec.ts（1422 行）**：无 `toMatchSnapshot`/`toMatchInlineSnapshot`。全部为对响应状态、`contentApi.*` 调用载荷、`Taro.navigateTo/switchTab/navigateBack` 参数、`mockTaro.showToast` 文案、草稿 envelope 字段、上传拒绝/超时/in-flight 守卫的具体 `expect(...)` 断言。覆盖可见性、话题、@提及、#话题、定时、草稿恢复/损坏、学生认证失败、继续编辑与重试、幂等键复用、字数环、表情面板、媒体网格、PHOTO 上传/失败、QUESTION/POST/PARTY/POLL/thread、媒体草稿、三向离开守卫。**真断言，非快照凑数**。
- **feed/index.spec.ts（1392 行）**：同样无快照。断言批量 60/100 页、accessGranted=false 空态、quick grid 移除、state tag、话题 chip、转发评论、空/错态、loadMore、静默刷新合并、tab 切换、hot tab、过期响应弃用（竞态）、why-reason、卡片菜单、滚动恢复/跨实例、点赞乐观更新与回滚、REACTION_DUPLICATE 静默、removeReaction、reaction panel、作者跳转、匿名、转发引用、评论图标、双击点赞、坏图、批量媒体下载/兜底、下拉刷新 skipCache、badge 节流、搜索/话题跳转、分享复制链接/海报/收藏夹/隐藏/删除/举报/分享消息、reaction panel 关闭。**真断言，非快照凑数**。
- 仅两处 P3 格式瑕疵（见 findings）。

### 4. help 页外链/客服跳转安全校验
- **无硬编码外链**：help/index.vue 全页仅 `Taro.navigateTo` 到内部 `/v2/pages/feedback/index`、`/v2/pages/reports/index`（:240-253），无 `web-view`、无 `Taro.setClipboardData` 外发、无 `openURL` 到任意 https。
- **微信客服二维码 fail-closed**：`contactQrUrl` 仅当 `/api/v2/contact-support` 返回 `serviceQrMediaId` 且 `/api/v2/media/download-urls` 换签成功（`entry?.url` 存在）时才赋值（:269-283）；任一失败保持空串，入口按钮（:64 `v-if="contactQrUrl"`）与弹层二维码均不渲染。`previewContactQr`（:290-293）空值守卫后才调 `Taro.previewImage`。
- 跳转参数 `encodeURIComponent(prefix)`（:241）已转义。**未发现外链/客服跳转安全缺口**。

### 5. 其余文件
- **V2ContentConfiguration.java（602 行）**：缓存端口（:152-156）、对象存储端口（:198-202）缺失时均装配 fail-closed stub 并在调用时抛 `CAPABILITY_NOT_CONFIGURED`；匿名 persona 密钥空串→空字节 supplier（:340-353，启动期 <32 字节直接失败）；机审/敏感词/审核告警为可选端口，缺席按"未配置"降级为人工队列，不伪装成功。未发现 fail-open 安全缺口。
- **V2EndToEndFixture.java（787 行）**：测试台架。`events.transport=memory`、`rabbit listener auto-startup=false`、readiness 分组摘除 rabbit 均在注释中显式说明（:65-82）；自签 JWT/二次因子/Base32 解码均为测试专用，`registerAndLoginAdmin` 通过 JDBC 升 `tenant_membership.role='SCHOOL_ADMIN'` 并校验 rows==1。无生产代码风险。

## 三、回读抽验（3 条）

1. `ErrandFulfillmentConfigService.java:398-400` 已重读：`return configs.findPublished(tenantId).map(ConfigRow::operations).orElse(ErrandOperationSettings.DEFAULTS);`，与 finding 描述一致。
2. `ErrandServiceSupport.java:362-369` 已重读：`Invariant.check(!revalidated.blocksEarningSettlement(), ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE, ...)`，注释 :360 原文"拒绝后订单保持 SETTLEMENT_REQUESTED，由超时任务持续重投，等待人工复核"——与抛异常回滚行为存在出入，与 finding 一致。
3. `ErrandCompletionService.java:294-296` 已重读：`if (summary.status() == null) { return true; }`，与 finding 一致。

## 四、交付物

- `GAP4-business-报告.md`（本文件）
- `GAP4-business-ledger.csv`（10 列，reviewer=GAP4@wave1）
- `GAP4-business-findings.csv`（13 列）

未改 `01-覆盖账本.csv`，由终裁代理统一并入。
