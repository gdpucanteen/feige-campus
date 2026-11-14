# GAP2-b22 补读批次逐行审查报告（L1）
> 审查范围：admin 布局/路由冒烟、mini-program lowcode 组件与配置、packages/ui+api-contract+api-core、docker-v2/alertbridge、server-v2 基础设施与仓储单测、脚本夹具；45 文件 / 4861 行；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**（用户尚未确认上线范围，按最严口径）

## 1. 结论摘要
- 覆盖：清单 45 文件，完整读 45，部分读 0，未读 0
- 发现：P0 0 / P1 0 / P2 1 / P3 5；A 4 / B 0 / C 2
- 一句话判断：本切片以基础设施/配置/测试/布局壳为主，无阻断上线缺陷；alertbridge 入站认证需环境确认，PageResult 残留 V1 字段需清理。

## 2. 最致命的 3 条（带 file:line）
1. [GAP2-b22-P2-001] docker-v2/alertbridge/app.mjs:151-179 — 入站 POST 无认证，若 8060 端口暴露可被注入伪造告警
2. [GAP2-b22-P3-001] packages/api-core/src/index.ts:25-32 — PageResult 仍导出 page/pageSize/pageNum，与 api-contract 的 FORBIDDEN_PAGINATION_FIELDS 自相矛盾
3. [GAP2-b22-P3-004] apps/mini-program/src/project.config.json:5 — appid 仍为 touristappid 占位

## 3. 逻辑正确性判读
### 状态机
- IndexBuildRun（IndexBuildRunTest）：RUNNING→SUCCEEDED/FAILED 终态闭合，advance 版本递增、remaining clamp 到 0，构造函数拒绝 mappingVersion=0。无死状态。
- 跑腿救援队列（CommerceFakesErrandAdminQueryTest）：阻断单按 deadline 升序 NULLS LAST，复合 keyset `deadline|id` 翻页不漏单，pendingConfirmation 限定 24h 内到期。谓词与端口契约对齐。

### 并发/幂等/事务
- Outbox purge（OutboxRepositoryJooqPurgeTest）：DELETE 限 status='PUBLISHED' + published_at<=截止 + LIMIT，DEAD/FAILED 终态不被回收路径碰到。语句形状正确。
- StatsCounter upsert（JooqStatsCounterGatewayTest）：INSERT .. ON DUPLICATE KEY UPDATE 原子 upsert，冲突分支列名带表名限定（防 MySQL 8 ERROR 1052 歧义列）。
- SearchMirror upsert（JooqSearchMirrorStoreTest）：ON DUPLICATE KEY UPDATE（非 INSERT IGNORE），策略条件逐项下推 WHERE，LIKE 转义 `%书包\_100\%%`，空学校范围收窄不放宽。

### 金额账务
- 夹具 import-parity-sample.json 中 money_ledger_entry 借贷平衡（CREDIT 1200 / DEBIT 1200）；反向夹具故意做不平（1200 vs 1000）。夹具本身正确，不涉及生产金额计算。

### 租户与越权
- Layout（index.vue）：切校走 switchSchool 重签 token 后整页 reload，不在请求里带 schoolId；菜单按 usePermissions 过滤（展示层），服务端拦截器为强制层。me() 失败时切校器整体隐藏。
- SearchMirror 查询：tenant_id 收窄逐项下推，ContentGate 公开面白名单（NULL+PUBLIC+SCHOOL_ONLY），已认证读者额外放行 VERIFIED_ONLY，PRIVATE/FRIENDS_ONLY 永不召回。测试覆盖充分。
- api-contract/index.ts：FORBIDDEN_TENANT_FIELDS 显式列出 schoolId/school_id/targetSchoolId，客户端 assertNoTenantField 拒绝请求体携带。

### 失败态与降级
- UnconfiguredSearchIndexAdapter / UnconfiguredBlobStorageAdapter / UnconfiguredMediaAccessAdapter：全部 fail-closed 抛 CAPABILITY_NOT_CONFIGURED(10008/503)，不伪装成功；delete/release 为安全空操作（因 upsert 恒抛，索引里不可能有文档）。
- alertbridge：未配置时 ready 返回 503、POST 拒绝 503；投递失败返回 502 并标记 healthFailure，成功后恢复。有 MAX_IN_FLIGHT=8 限流、512KB body 上限、2s 超时 ×3 次重试。
- ErrorBoundary.vue：onErrorCaptured 返回 false 阻止冒泡，展示错误 UI + 重试按钮。

### 契约一致性
- VC-166 生成物同步门禁（generated-sync.spec.ts）：真跑 openapi-typescript CLI 生成到 tmpdir，EOL 归一后逐行比对提交物，含负对照（注入一处改动就要报差异）。设计严谨。
- **矛盾点**：api-core 的 PageResult 仍含 page/pageSize/pageNum，而 api-contract 明确禁用。见 P3-001。

### 可观测性
- alertbridge 有 /health 和 /ready 端点，ready 反映 config.ready && !healthFailure。
- Layout 审批角标 60s 轮询，但 catch 空块无日志。见 P3-003。

## 4. 功能完备性缺口
本切片无核心业务功能缺口（以壳/配置/测试/基础设施为主）。上线前必须项：
- alertbridge 端口暴露面确认（C 类，需 docker-compose 实际网络配置验证）
- 小程序真实 AppID 替换（C 类，需微信平台资质）

## 5. findings 明细
见 GAP2-b22-findings.csv。6 条：P2×1（C）、P3×5（A×3 + C×2）。

## 6. 覆盖账本摘要
45 文件全部完整读，无部分读/未读。详见 GAP2-b22-ledger.csv。

## 7. 旧结论复核
本批次为补读 GAP 缺口，无直接旧报告结论需复核。

## 8. 死代码与半成品清单
- LowcodeProductGallery.vue:15 — showThumbs/autoplay 两个 prop 声明后未使用（P3-002，已入 findings）。
- 其余文件均为测试/配置/基础设施代码，无业务死代码。

## 9. 本次审不出结论的问题
- alertbridge 在 docker-v2 实际网络拓扑中 8060 端口是否暴露到宿主机/外部：需查 docker-compose.yml 端口映射（不在本切片清单内）。
- 真实钉钉 webhook 限流与告警量匹配：需真告警流量验证。
- S3/S3Verification 适配器的 HMAC 签名端到端正确性：单测用假传输只钉请求形状，真实 MinIO/MinIO 容器 IT 兜底。

## 10. 自检（抽 3 条 finding 回读核对行号）
1. GAP2-b22-P3-001 → packages/api-core/src/index.ts:25-32：回读确认 `export interface PageResult` 含 `page: number; pageSize: number; pageNum?: number`。✓
2. GAP2-b22-P3-002 → LowcodeProductGallery.vue:15：回读确认 defineProps 含 `showThumbs?: boolean; autoplay?: boolean`，模板未引用。✓
3. GAP2-b22-P3-003 → apps/admin/src/layout/index.vue:261-263：回读确认 `} catch { // 权限/会话变化由 401 刷新链处理；角标失败不弹错 }` 空块。✓
- ledger 45 行 vs inventory 45 行，一一对应。✓
- 无"读目录当读文件"。✓
