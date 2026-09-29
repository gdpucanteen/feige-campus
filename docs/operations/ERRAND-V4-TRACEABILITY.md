# Errand V4 需求覆盖矩阵（E01–E12）

> 追踪口径：每个需求编号 → 实现/契约/存储/测试/门禁的位置，以及当前验证状态。
> 验证状态分级：`已验证（本轮）` = 当轮命令输出证据（audit-evidence/errand-v4/）；
> `待工程师验证` = 需要 Docker staging / 真实 provider / 恢复演练 / 真机的发布证据，本轮未冒充通过。

| 编号 | 需求 | 状态/词表 | 存储 | API | 用户端 | 后台 | 测试 | 状态 |
|---|---|---|---|---|---|---|---|---|
| E01 | 真实手机号 | 快照 phone_visible_minutes；窗口=完成后 N 分钟 | `errand_phone_window`；号码在 `account.phone_ciphertext` | GET /orders/{id}/contact（拟）；后台敏感端点（拟） | 联系卡片（拟） | 敏感查看+原因+审计（拟） | ErrandContactService 单测（拟）+ 租户隔离测试 | 开发完成；窗口/审计单测待随后台端点补齐 |
| E02 | 跑腿禁用站内 IM | 全链路无 conversation 字段 | — | errand 契约无 IM 字段 | 页面无 IM 入口（保持） | — | 回归：errand 契约 grep 无 conversation/thread | 已验证（契约层）；运行时回归随 e2e |
| E03 | 强制定位 | consent_version/text_version；Status 六值 | `errand_location_track`（首点/末点/状态/保留期） | accept 携带同意+首点；POST /{id}/location | 骑手端授权+上报（拟） | 定位摘要筛选（拟） | ErrandLocationService + ErrandV4FulfillmentFlowTest | 开发完成（服务端强制门槛）；真机待验证 |
| E04 | 取货照片 | ErrandEvidencePolicy(REQUIRED/OPTIONAL/DISABLED) 快照 | `errand_evidence`（一行一媒体，hash/审核/归属） | /pickup 携带 evidence | 骑手拍照上传（拟） | 证据墙（拟） | ErrandEvidenceService + flow 测试 | 已验证（服务层+真库 IT；真实媒体 provider 待 staging） |
| E05 | 送达照片 | 同上 DELIVERY 阶段 | 同上 | /deliver 门禁 | 同上 | 同上 | 同上 | 已验证（真库 IT：BCrypt/AES-GCM 往返、锁定与幂等） |
| E06 | 四位收货码 | 3–10 次上限快照；BCrypt+字段级密文 | `errand_receipt_code`（hash+ciphertext，pii 登记） | POST /{id}/receipt-code；发布者查看/重生成（拟端点） | 收货码输入（拟） | 重置/人工核验（拟，永不可读原码） | 收货码单测（错误计数/锁定/幂等/格式） | 已验证（真库 IT：BCrypt/AES-GCM 往返、锁定与幂等） |
| E07 | 48h 自动完结 | autoCompleteHours 快照 1–720；11 值阻断词表 | auto_complete_deadline_at + block_reason 列；完成事实 `errand_completion_fact` | 列表字段下发 | 倒计时+标签（拟） | 阻断队列/筛选（拟） | 状态机测试 + attemptAutoCompletion 测试 | 已验证（真库 IT：生命周期链/自动完结/收货码在 MySQL 8.4 全绿） |
| E08 | 后台高度可控 | 配置范围表已冻结（BASELINE §1） | （拟 `errand_config` 版本化配置） | （拟 admin config API） | — | （拟 settings 页） | 校验依赖规则测试（拟） | 未实现——本期以快照列+迁移默认值落地，配置中心列为下一步 |
| E09 | 用户档案跳转 | — | account/认证事实（既有） | （拟 admin profile API） | — | （拟档案抽屉） | 权限/脱敏测试（拟） | 未实现——依赖后台端点排期 |
| E10 | V2 兼容与重构 | 词表 11 值全栈一致 | V37/U37 状态迁移+审计回溯 | /complete 删除、pickup/deliver 直改、新增 3 端点 | 同步迁移 | 同步迁移 | contract.spec/generate-sync/迁移门禁 | 本轮改造完成；契约门禁随代理 B 落地 |
| E11 | 真实依赖 | — | — | — | — | — | — | 待工程师验证（Compose staging、通知/媒体/定位 provider、队列重启） |
| E12 | 生产可用 | — | — | — | — | — | — | 待工程师验证（恢复演练、灰度、事故演练、签字） |

## 本轮已运行的验证命令（当轮证据在 audit-evidence/errand-v4/）

- 全部 V2 门禁当轮绿：assert-v2-only / schema-catalog / v2-migrations / baseline-table / ledger-intact / contract-sync / metric-emission / metrics-contract / gate-runtime（T7-v2-gates.txt）
- `mvn -B -ntp test`（feige-commerce 82 绿；feige-web 620/621 绿——唯一失败属并行二手批次 V2ListingControllerTest）
- **`mvn -B -ntp -Pintegration test`（Docker 真库）：244 tests, 0 failures, 0 errors, BUILD SUCCESS** —— 含 Flyway V37 在 MySQL 8.4 的执行、跑腿全生命周期链（下单→支付→同意定位→证据取送→收货码完成→收益结算→SETTLED）、全应用 E2E（T7-integration-suite.txt）
- `pnpm type-check` 11/11、`pnpm test` 8 工作区全绿、`pnpm build` 3/3（T7-*.txt）
- 状态机红→绿证据：T1.1-red.txt（编译失败=新规则不存在）→ 测试全绿输出
- 本轮自查修复的三个真实缺陷（均有测试/IT 覆盖）：完成事实重复插入（PK 冲突，ErrandLifecycleChainIT 实证）、接单 CAS 落败时同意轨迹记错人、E2E 装配缺 Bean

## 明确未做/延后（诚实清单）

1. 配置中心（E08）：本期快照由迁移默认值+开单参数冻结；草稿/发布/回滚版本化服务与后台页面未实现。
2. 用户档案投影（E09）、admin 跑腿工作台/救援队列页面：随 Phase 5 交付排期。
3. campus zone/楼栋/交接（Phase 6.1）：未实现，无部分交付。
4. 指标/告警的 V4 扩展（3.3）：未新增 metric 名（避免文档-发射点棘轮红），复用既有 outbox/job 观测；V4 专项指标随 Java 发射点一起交付。
5. staging 全链路、真实 provider、恢复演练、灰度与演练（E11/E12）：必须由工程师在真实环境执行。
