# GAP3-backend-a 后台测试与交易/平台装配 逐行审查报告（L1）

> 审查范围：5 个 V2 文件，6,192 行；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**

## 1. 结论摘要

- 覆盖：清单 5 文件，完整读 5，部分读 0，未读 0
  - V2AdminErrandControllerTest.java：清单约 1,329 行，实际 **1,430 行**，实读 1,430，缺口 0
  - AdminReadModelIT.java：清单约 1,256 行，实际 **1,255 行**，实读 1,255，缺口 0
  - V2AdminOperationControllerTest.java：清单约 1,197 行，实际 **1,250 行**，实读 1,250，缺口 0
  - V2CommerceConfiguration.java：清单约 1,116 行，实际 **1,130 行**，实读 1,130，缺口 0
  - V2PlatformConfiguration.java：清单约 1,100 行，实际 **1,127 行**，实读 1,127，缺口 0
- 发现：P0 0 / P1 0 / P2 1 / P3 6；A 5 / B 1 / C 1
- 一句话判断：三个测试文件断言质量高（真验证、无 @Disabled、无注释断言、无 assertNotNull 凑数），两个 Configuration 的 Bean 装配生产安全（条件装配严格互补、无循环依赖、无内部端口暴露）；唯一需要 PM 拍板的是 feature flag 缺省 fail-open 语义。

## 2. 最致命的 3 条

1. **[GAP3-P2-001]** `V2CommerceConfiguration.java:707-710` — `intFlagOn` 在 forum_setting 查不到 key 或值非 Number 时返回 true（开）。若 flag key 改名/迁移遗漏，业务开关静默保持开启，运营以为关了其实还开着。
2. **[GAP3-P3-001]** `V2CommerceConfiguration.java:1112-1113` — 卖家关注 `SocialBlockCheck` 接成空 lambda，依赖社交域在 follow 路径上拦拉黑；本文件内看不到社交域是否真拦，需跨文件确认。
3. **[GAP3-P3-006]** `AdminReadModelIT.java:578-585` — funnel 正数断言用 `isGreaterThanOrEqualTo` 而非精确值（共享容器所致），过计数抓不到。

## 3. 逻辑正确性判读

### 3.1 测试断言真实性（三个测试文件）
- **V2AdminErrandControllerTest（1,430 行）**：全部为 `jsonPath().value(...)` / `verify(...)` / `assertThat(...).isEqualTo(...)` / 状态码断言；租户谓词用 ArgumentCaptor 捕获后断言 `tenantId == TENANT_A`（242-247），审计摘要用 `doesNotContain("13800005678")` 精确手机号（397-398），收货码哈希用 `doesNotContain("hash","salt","ciphertext","codeHash")`（352）。**无 assertNotNull 凑数、无 @Disabled、无注释掉的断言**。
- **AdminReadModelIT（1,255 行）**：Testcontainers 真 MySQL；role 子查询、UNION 双表、审计密文不落列（633-635 `doesNotContain("退款额 1000")`）、outcome 三态筛选、租户收窄均为精确等值/集合断言。
- **V2AdminOperationControllerTest（1,250 行）**：公告/页面/反馈/导出/板块/活动 happy path + 401/403/400/409 负向，幂等重放用 `verify(...times(1))` 真验重放不重复写。
- 唯一偏弱：funnel 正数断言为下界（共享容器），见 GAP3-P3-006。

### 3.2 两个 Configuration 的生产安全
- **条件装配**：V2PlatformConfiguration 对 SearchPort/BlobStorageGateway/VirusScanGateway/AiGatewayPort/四个 NotificationChannelGateway 全部用 `@ConditionalOnProperty` 严格互补——真适配器 `havingValue="true"`，桩适配器 `havingValue="false", matchIfMissing=true`，缺省走桩并 `log.warn`。**不伪装成功**：未配对象存储=媒体上传 `CAPABILITY_NOT_CONFIGURED`；未配病毒扫描=扫描环节显式失败。
- **缺省值**：`@Value` 全部带显式缺省（settlement claim-lease 60s/max-attempts 12；rider max-distance 5000m/quota 20；timeout batch 50/max-attempts 8/backoff 2m/dead-letter 6h；export batch 500/url-ttl 30m/stale 30m）。worker-id 留空时随机生成（多副本互异）。
- **循环依赖**：commerceServices 用 compose 单例出口 + 后置 setter（setCampusZoneService/setSlaTaskService/setOperations）打破潜在环；settlementGateway → SettlementApplicationService 由 Spring 依赖图自动排序，无环。
- **暴露内部端口**：两个文件均无 HTTP server/actuator/management port bean；外部适配器全部出站连接（ES/S3/ClamAV/AI/SMS/PUSH/微信），`JdkHttpTransport(..., false)` 第二参 trustAll=false 即**正常 TLS 校验**（已核对 JdkHttpTransport 构造器）。
- **唯一风险**：`intFlagOn` fail-open（GAP3-P2-001）；`DEFAULT_SYSTEM_OPERATOR_ID` 硬编码 UUID（94 行）作为缺省系统执行者，注释明确"生产可用配置覆写"，启动不告警——若部署漏配，所有自动确认/超时审计归到同一固定 UUID，可接受（跨重启稳定），但建议启动期对"使用缺省值"打 WARN。

## 4. 功能完备性缺口
- 无阻断上线的功能缺口。feature flag fail-open 语义需 PM 拍板（B 类）。

## 5. findings 明细
见 `GAP3-backend-a-findings.csv`（7 条）。

## 6. 覆盖账本摘要
5 文件全部完整读至真实末行，无部分读/未读。详见 `GAP3-backend-a-ledger.csv`。

## 7. 旧结论复核
本切片未对照旧报告（GAP3 切片无指定旧结论条目）。

## 8. 死代码与半成品清单
- 无。两个 Configuration 的所有 @Bean 均有调用方（测试或生产 worker/调度）。
- `SellerFollowApplicationService.SocialBlockCheck` 空 lambda（1112-1113）是接线桩，非死代码，但需跨文件确认社交域真拦。

## 9. 本次审不出结论的问题
- 社交域是否在 follow 路径真拦拉黑/禁言（需读 SellerFollowApplicationService 与 social 端口实现，超出本切片 5 文件范围）。
- 生产部署是否真的覆写了 `feige.v2.commerce.system-operator-id` 与各 `feige.v2.*.enabled` 开关（需 staging/prod 环境验证，C 类）。

## 10. 自检
- 抽 3 条 finding 回读源码核对行号：
  1. GAP3-P3-001（V2CommerceConfiguration.java:1112-1113）：回读确认空 lambda 原文一致。
  2. GAP3-P2-001（V2CommerceConfiguration.java:707-710）：回读确认 `return value == null || ...` 原文一致。
  3. GAP3-P3-002（V2AdminOperationControllerTest.java:42-43）：回读确认 PublicId/TimeProvider 重复 import。
- ledger 5 文件与清单 5 文件一一对应，行数以实际为准（清单估值与实际有 ±50 行偏差，已如实记录）。
- 无"读目录当读文件"。
