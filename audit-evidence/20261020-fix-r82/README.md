# FIX-82 证据：私信敏感词扫描接入 DM 写路径

日期：2026-10-20 ｜ 基线 HEAD：fa8ed8c（修复起点；工作树存在并发改动，仅显式 add 本任务 6 文件）

## 修复内容（一句话）

`SensitiveWordPort` 此前只装配内容发布链（`ContentApplicationService`），私信发送 0 命中敏感词
（deepdive/16 新发现 E2-1）。本轮把同一词表接入私信写路径：social 侧新增同构端口
`SensitiveWordScanPort`，基础设施 `JooqSensitiveWordRepository` 加实现该端口（零新查询代码，
`firstHit` 形状完全匹配），`DirectMessageApplicationService.sendInTx` 在引用内容权限检查之后、
任何落库之前扫描正文，命中即抛 `DM_SENSITIVE_WORD_REJECTED(65_007, 422)`。

## 策略对齐说明（与内容链一致）

- 命中即拒（422），**不转人工审核**：私信没有审核队列，"转人工"= 不送达 = 假成功。
- 端口未装配（null）= 跳过扫描、不阻断发送（fail-open），与 content 链 `words==null → 不阻断`
  同一降级语义；实现侧读不到词表即视为无命中，不抛阻断异常。
- 不改 IM 状态机与投递逻辑；扫描在事务内、落库前，命中即整链回滚——不留消息行、不推进会话
  位点、不投递不通知。

## 红绿记录

| 阶段 | 日志 | 结果 |
|---|---|---|
| 红灯（修复前复现 E2-1） | `20261020-fix-r82-red.log` | `Tests run: 3, Failures: 1` —— `hitRejectsAndPersistsNothing` 报 "Expecting code to raise a throwable"（含敏感词私信当前照发不误） |
| 绿灯（修复后目标测试） | `20261020-fix-r82-green.log` | `Tests run: 3, Failures: 0, Errors: 0` —— 命中拒绝不落库 / 正常放行 / 端口未装配 fail-open 三例全绿 |
| 回归（feige-social 全量单测） | `20261020-fix-r82-social-full.log` | `Tests run: 116, Failures: 0, Errors: 0, Skipped: 0`（含 `DirectMessageApplicationServiceTenantGateTest` 切校越权 6 例） |
| 装配/适配器编译（12 模块 test-compile） | `20261020-fix-r82-bootstrap-compile.log` | BUILD SUCCESS |
| IM 集成 IT（Docker-backed，Spring 全上下文启动） | `20261020-fix-r82-chat-e2e.log` | `V2ChatRealtimeE2EIT`：`Tests run: 1, Failures: 0`（REST 发消息 → WS 送达；证明新 ObjectProvider 装配在真实上下文可启动） |

注：红灯后的一次 `-pl feige-social test`（无 -am）报 `NoSuchFieldError: DM_SENSITIVE_WORD_REJECTED`，
是误用 ~/.m2 旧 kernel jar 所致，非代码问题；带 `-am` 重建 kernel 后即绿（教训已记录）。

## 改动文件（6 个，全部显式路径 add）

1. `server-v2/feige-social/src/main/java/com/feige/v2/social/port/SensitiveWordScanPort.java`（新建端口）
2. `server-v2/feige-kernel/.../kernel/error/ErrorCode.java`（新增 65_007）
3. `server-v2/feige-social/.../social/application/DirectMessageApplicationService.java`（volatile 字段+setter+sendInTx 扫描块）
4. `server-v2/feige-infrastructure/.../db/content/JooqSensitiveWordRepository.java`（implements 第三个端口）
5. `server-v2/feige-bootstrap/.../bootstrap/config/V2SocialConfiguration.java`（Bean 接 ObjectProvider）
6. `server-v2/feige-social/src/test/.../DirectMessageSensitiveWordTest.java`（新建测试）

## 未跑项

完整 61 IT/284 例集成泳道本轮未复跑；本轮只钉了 IM 链路的 `V2ChatRealtimeE2EIT`。如需全量
IT 证据，按 mvn-lock 纪律另行执行（`mvn -B -ntp -Pintegration test`）。
