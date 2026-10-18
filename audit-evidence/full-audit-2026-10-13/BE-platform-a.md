test# BE-platform-a 只读代码审计报告

- 审计日期：2026-10-13
- 区域：`server-v2/feige-platform/src/main/java/com/feige/v2/platform/` 下 ai/、event/、jobs/、lowcode/、media/、moderation/ 六个子包（含 `src/test` 对应测试）
- 方法：`find` 枚举全部 .java 后逐文件完整 Read，无抽样。本报告为唯一写操作。

## 1. 覆盖范围与覆盖率声明

枚举并完整阅读 36/36 个文件（主源 30 + 测试 6），覆盖率 100%：

| 包 | 主源 | 测试 |
|---|---|---|
| ai | AiApplicationService, AiChargePolicy, AiCitation, AiConversation, AiGatewayPort, AiMessage, AiTurnSession, AiUsageRecord | AiChargeRefundTest, AiOpenConversationTest |
| event | CallbackInboxRecord, DeadLetterEntry, DeadLetterReplayService, EventBusMetrics, EventReplayService, InboxConsumerTemplate, InboxEvent, InboxEventDispatcher, OutboxEvent, OutboxPublisher, OutboxState, RetryPolicy | DeadLetterReplayServiceTest |
| jobs | DurableJob, DurableJobRunner | （无） |
| lowcode | LowcodeSchemaPrecheck | LowcodeSchemaPrecheckTest |
| media | MediaApplicationService, MediaObject, MediaPolicy, MediaType, MediaTypeSniffer | MediaApplicationTest |
| moderation | ModerationApplicationService, ModerationItem, ModerationOutcome | ModerationFlowTest |

## 2. 缺陷统计

| 级别 | 数量 | 编号 |
|---|---|---|
| P0 构建/核心链断裂 | 0 | - |
| P1 安全/数据正确性 | 1 | P1-1 |
| P2 功能 bug | 3 | P2-1, P2-2, P2-3 |
| P3 观察 | 16 | P3-1 ~ P3-16 |

---

## 3. P1 详细发现

### P1-1 Outbox 已发布事件重放被静默跳过且计数虚报（数据正确性 / 伪装成功）

- 位置：`event/EventReplayService.java:91-95`
- 代码：
  ```java
  if (event.state() == OutboxState.PUBLISHED && !request.dryRun()) {
      // 已发布事件允许重放（消费侧 Inbox 幂等），但仍需显式请求，这里不跳过
      republished.add(event.eventId());
      continue;
  }
  ```
- 问题：注释写"这里不跳过"，代码却 `continue` 跳过了 `transport.send`——PUBLISHED 状态的事件被计入 `republished` 但**从未真正重投**。`Outcome.republished` 对调用方/审计呈现成功假象。
- 影响：Outbox 语义注释明确"已发送未确认"类事件重投是消费侧丢失后的最后恢复手段（崩溃在 `markPublished` 与 broker 送达之间、或消费侧 Inbox 行被清）。该分支使 EVENT_ID/AGGREGATE/TENANT/TIME_RANGE 四种 scope 下所有"已发布事件"的重放全部静默失效，而 `execute` 返回非零 `republished`、`skipped=0`，fail-open 伪装成功。另注：dry-run 时 `plan.executable()=false`，`plan()` 已置 `executable=false`、`execute` 先于发送抛 `ADMIN_ACTION_REQUIRES_APPROVAL`（见 P3-14），故循环内 `!request.dryRun()` 恒真。
- 建议：删除该分支让 PUBLISHED 事件与其余状态一样走 `transport.send`（消费侧 Inbox 幂等本来就会吸收重复），或在确实要跳过时不把 eventId 计入 `republished` 并在 `Plan.reason` 中显式说明。

## 4. P2 详细发现

### P2-1 扫描未完成回执虚报 requiresReview（fail-open 伪装）

- 位置：`media/MediaApplicationService.java:672-675`（`MediaUploadReceipt.pendingScan`）
- 代码：`pendingScan(object)` 第 5 参 `requiresReview` 硬编码 `true`，但 `upload()` 的 PENDING/隔离路径（`quarantinedForScan` 后 `schedule(JOB_SCAN_RETRY,...)`）与 `completeUpload` 的 `pendingScan` 分支都**没有调用 `submitForModeration`**——送审发生在复检通过 `applyScanClean` 之后。
- 影响：上层/前端收到"需要人工审核"的假事实，实际审核队列中并无该条目；若复检任务丢失，媒体永远停在隔离态且无人知晓应送审。与"扫描未完成即隔离、绝不按干净放行"的基线不冲突（隔离本身是对的），但回执字段失真。
- 建议：`pendingScan` 的 `requiresReview` 取 `false`，或补上隔离态的送审策略并在注释中说明。

### P2-2 AI 供应商未配置与临时不可用混用同一错误码（应为 CAPABILITY_NOT_CONFIGURED）

- 位置：`ai/AiApplicationService.java:186-196`
- 代码：`if (!gateway.available()) throw new ProviderUnavailableException(...)` → 全额回补后抛 `ErrorCode.MAINTENANCE_MODE`。
- 问题：任务重点要求"AI 能力未配置时必须显式 CAPABILITY_NOT_CONFIGURED 而非空跑装作成功"。当前做到了显式失败 + 自动回补（fail-closed 方向正确），但**错误码语义错误**：供应商未装配（配置缺失）与服务临时抖动都映射为 MAINTENANCE_MODE（"暂不可用，请稍后重试"），运维与前端无法区分"去配置供应商"与"等待恢复"，重试引导也会误导。对照 `media/MediaApplicationService.java:281,326` 同类场景正确使用了 `ErrorCode.CAPABILITY_NOT_CONFIGURED`。
- 建议：`AiGatewayPort` 增加配置探测（如 `configured()` 与 `available()` 分离）或由装配层在未配置时直接抛 `CAPABILITY_NOT_CONFIGURED`；至少错误消息中区分两种成因。

### P2-3 举报 upholding 硬上限 50 且 CAS 结果未检查（数据完整性）

- 位置：`moderation/ModerationApplicationService.java:201-214`（`upholdOpenReports`）
- 代码：`reports.listOpen(decided.tenantId(), decided.targetType(), null, 50)` 单批 50 条，无 cursor 续拉；循环内 `reports.update(upheld, report.version())` 返回值未检查。
- 影响：同一被拒内容的 open 举报超过 50 条时，第 51 条起静默保持 open 不再收敛（举报人视角"已采纳"始终不生效）；`update` CAS 失败（并发处置）也被静默吞掉。REJECT 决策语义要求"所有指向该目标的 open 举报 UPHELD"。
- 建议：按 CursorPage 游标循环拉取至 hasMore=false；检查 `update` 返回值并在失败时告警或重试。

## 5. P3 观察项

### P3-1 审核结论事件 ID 随机，幂等重放去重键不稳定
- 位置：`moderation/ModerationApplicationService.java:191-197`
- `publishOutcome` 用 `PublicId.random().value()` 作 eventId。若 `events.publish` 成功后 `audit.append` 抛异常导致 decide 整体失败，条目已 CLOSED（CAS 已落），重试被"已结案"拦截但事实上事件已投递一份；broker 侧重投/补偿再产一份时 eventId 不同，消费侧 Inbox 无法识别为同一逻辑事件。对照 `ai/AiApplicationService.java:375-378`（`stableEventId`）的正确做法，应由 `item.id()` 确定性派生。

### P3-2 机审 PASS 系统审核人静态随机，审计追溯跨进程断链
- 位置：`moderation/ModerationItem.java:46`（`SYSTEM_REVIEWER = PublicId.random()`）
- 类加载时随机生成一次，进程重启/多副本部署后各 JVM 值不同：同一"机审通过（系统）"事实的 reviewer_id 随时间漂移，审计查询无法聚合。应使用固定的、语义化的系统主体 ID。

### P3-3 回收任务先 purge 行后 delete 字节，失败即存储泄漏且无补偿
- 位置：`media/MediaApplicationService.java:540-553`（`reclaimExpired`）
- `media.purge(...) > 0` 后 `storage.delete(...)`；delete 抛异常时行已不存在而字节滞留对象存储，下轮 `findReclaimable` 不会再返回该行，无任何补偿路径。建议：delete 失败重试/记死信，或改为先 delete 后 purge（以 purge CAS 兜底）。

### P3-4 病毒命中分支的 storage.put 未捕获内容寻址冲突，并发同内容返回 500
- 位置：`media/MediaApplicationService.java:143-148`
- 两条并发上传同一带毒内容：A 完成 `storage.put` + `insert(rejected)`；B 在 `existing.isEmpty()` 窗口后走到 INFECTED 分支，`storage.put` 抛 `StorageConflictException`（内容寻址不允许覆盖，见 `storeProxiedUpload.java:254` 对Handler），未捕获 → 用户得到 INTERNAL_ERROR 而非 MEDIA_REJECTED，且无需扫描的字节已落库存储留证。低概率但路径真实。

### P3-5 refund 递归重入无深度保护
- 位置：`ai/AiApplicationService.java:634-637`
- CAS 失败时 `refund(usageId, ...)` 递归；版本被并发持续推进时最坏 StackOverflowError。建议改循环 + 次数上限。

### P3-6 回合命令构造器静默纠正非法输入，DTO 校验被吸收
- 位置：`ai/AiApplicationService.java:799-802`（`maxTokens<=0 → 1024`、`ragLimit<=0 → 5`）
- `validate()` 的 `maxTokens >= 1` 等断言因此恒真，客户端传 0/负值不收到 VALIDATION_FAILED。与"DTO 校验"铁律相悖，应在 validate 层显式拒绝。

### P3-7 usagesOfAccount 领域层缺账号归属校验，越权读取依赖交付层
- 位置：`ai/AiApplicationService.java:919-930`
- 方法只按传入 `accountId` 过滤，未校验 `accountId` 与 `tenant.actorId()` 的关系或跨租户。若交付层未强制"仅本人"，即可按任意 accountId 拉取他人用量明细（含 businessEventId、扣费金额）。测试 `usageListIsAccountScoped` 只验证了过滤、未验证越权拒绝。建议领域层 `require(accountId.equals(tenant.actorId()) || 管理角色)`。

### P3-8 completeUpload 拒绝后已写字节无回收路径
- 位置：`media/MediaApplicationService.java:337-343`（`rejectPendingUpload`）
- 客户端直传/代写的字节在 reject 后留在对象存储；行状态 REJECTED 但 `reclaimableAt` 要求 `deletedAt != null`，`reclaimExpired` 不会处理。`MediaObjectRepository.findOrphaned` 端口存在但本包无调用方（或在上层上下文）。建议明确孤儿字节回收作业归属。

### P3-9 审核预览可签发隔离/带毒取证对象签名 URL
- 位置：`media/MediaApplicationService.java:448-457`（`issueAdminAuditUrl`）
- 产品 2026-10-08 拍板"待审/已拒/隔离可看"，但 INFECTED 留证对象同样REJECTED+quarantine，审核员浏览器直接打开可能执行恶意样本。建议对 `magicSniffed` 命中已知危险头的对象以 attachment/Content-Disposition 或只读哈希方式呈现（依赖存储网关能力）。

### P3-10 低代码 Style/visibleWhen 校验存在宽松面
- 位置：`lowcode/LowcodeSchemaPrecheck.java:311-319, 301-303`
- `style.width/height/left/top/overflow` 在白名单内但无值域校验（任意字符串可过，靠 `scanDangerous` 兜底 `javascript:` 等字样）；`visibleWhen` 仅校验 `fieldPath` 格式，对象其余字段完全未做 `rejectUnknown`。运行时消费方若按值渲染存在未定义行为面。另 `DATA_FIELDS`（`:87-91`）白名单含 `tenantId` 字段，可绑定到 `props.*` 向端上暴露租户标识（navigate params 侧已被 `FORBIDDEN_PARAM_KEYS` 拦截，数据绑定侧没有）。

### P3-11 MediaType.byMime 把裸扩展名当 MIME 接受
- 位置：`media/MediaType.java:82-93`
- `declaredMimeType` 传 `"jpg"`/`"png"` 等扩展名也能解析为类型。交叉验证由魔数兜底、最终判定不信任声明，风险低，但输入面宁严勿宽。

### P3-12 InboxConsumerTemplate 不捕获 Error，毒消息可无限重投
- 位置：`event/InboxConsumerTemplate.java:110-122`
- `catch (Exception ex)`：handler 抛 `Error`（OOM、StackOverflowError、AssertionError）时 `markFailed` 不执行、attempts 不前进、死信永不落，broker 重投同一消息无限循环（prefetch 槽位占死）。建议至少对 `LinkageError/VirtualMachineError` 落死信后重抛。

### P3-13 Inbox DEAD 路径每次重投 append 新死信
- 位置：`event/InboxConsumerTemplate.java:84-90`
- existing=FAILED 且 attempts>=max 时每次到达都 `deadLetters.append(...)`。若仓储 `DeadLetterRepository.append` 无 (eventId,consumerGroup) 唯一键，死信台账会累积重复行。端口实现不在本区域，请仓储侧确认幂等语义。

### P3-14 EventReplayService 杂项
- 位置：`event/EventReplayService.java:36-45, 108`
- (a) `Request` 强制所有 scope（含 EVENT_ID）必须带 from/to 时间范围，单事件重放也要编造窗口，API 别扭；(b) `match()` 用 `aggregateId` 字段承载 eventId（Scope.EVENT_ID 时 `outbox.findByEventId(request.aggregateId())`），字段复用易错；(c) dry-run 时 `execute` 抛 `ADMIN_ACTION_REQUIRES_APPROVAL` 而非"dry-run 不支持执行"类错误码，语义误导。

### P3-15 DurableJob.addWork 无版本/租约保护
- 位置：`jobs/DurableJob.java:136-139`
- `addWork` 直接改 `runAfter` 且不 bump version，与聚合其余迁移（全部 `version++` 并配 CAS）不一致；若被 RUNNING 持有方之外的对象调用会产生读改写窗口。建议确认唯一调用方并纳入 CAS。

### P3-16 OutboxPublisher lost 路径符合设计但值得监控
- 位置：`event/OutboxPublisher.java:80-90`
- `markPublished` 后 `outbox.update` 失败（租约被接管）时事件实际已投递、行状态未推进，下轮 lease 过期后重投；重复投递由消费侧 Inbox 吸收，类注释已声明该取舍。仅提示：`lost` 计数进 `Outcome` 但 `healthy()` 只看 `dead`，监控告警规则（`feige_v2_outbox_batch_healthy`）不会覆盖 lost。

---

## 6. 铁律符合性核对

| 铁律 | 结论 |
|---|---|
| 租户隔离 | 大体符合。AI/媒体/审核主路径均有 `requireSameTenant`/`actorId` 绑定；例外见 P3-7（usagesOfAccount 缺归属校验，依赖交付层）。jobs/event 为平台级设施无租户维度，属设计。 |
| BigDecimal/金额 | 符合。全部金额走 `Money.ofMinor(long)`，`AiChargePolicy.ceilPerThousand` 用 `multiplyExact/addExact/floorDiv` 防溢出；无浮点计费。 |
| 事务+幂等 | 大体符合。AI 回合（唯一 business_event_id + version CAS + 账本幂等键 + DUPLICATE 账本回查）、Inbox/Outbox/DurableJob（租约 + CAS）、死信重放（双人授权 + CAS + Inbox 先重置）均落实。缺口见 P1-1（重放静默跳过）、P3-1（事件 ID 随机）、P3-13（死信 append 幂等依赖仓储）。 |
| DTO 校验 | 大体符合。低代码预检 fail-closed、AI/媒体/审核入口均有 validate；缺口见 P3-6（构造器静默纠正）、P3-14（Request 强制时间窗的别扭设计）。 |
| fail-closed | AI 未配置路径 fail-closed但错误码不当（P2-2）；扫描 PENDING/不可用均隔离（符合）；缺虚构造的哈希（Inbox `deadLetterUnprocessed` 记 `unavailable`）符合。伪装成功类问题见 P1-1、P2-1。 |

## 7. 重点专项结论

1. **AI 能力未配置显式失败**：`AiApplicationService.startTurn:187` 对 `!gateway.available()` 显式抛错并全额回补，无空跑假装成功；但错误码用 `MAINTENANCE_MODE` 而非 `CAPABILITY_NOT_CONFIGURED`（P2-2）。
2. **定时任务/调度器租约与重入安全**：`DurableJob`/`DurableJobRunner`/`OutboxEvent`/`OutboxPublisher` 的租约 + attempts 预算 + CAS 模型完整，接管时 attempts++（D-B26-006）防无限接管；`deadLetters`/`Inbox` 重放前重置顺序有测试钉住（D-FA-078）。缺口：P3-15（addWork 无 CAS）、P3-12（Error 类不落死信）、P3-16（lost 未纳入 healthy）。
3. **低代码注册表注入面**：`LowcodeSchemaPrecheck` 白名单 + 危险内容扫描 + 外链仅 https(*.)feige.com + login-gate 链环/外链检测 + params 禁 tenantId 白名单，覆盖全面；残留宽松面见 P3-10、P3-11。
4. **媒体扫描失败态**：PENDING/扫描器不可用一律隔离 + 复检任务化，签名 URL 与挂载门禁均校验 APPROVED+未隔离+未删除，回收期逻辑有测试闭环；残留问题见 P2-1（回执虚报）、P3-3/P3-4/P3-8/P3-9。

## 8. 测试覆盖观察

- ai：AiChargeRefundTest 33 个用例覆盖扣费/回补/重放/恢复/并发/RAG 授权，质量高；AiOpenConversationTest 覆盖 V24 两条用例。
- event：仅 DeadLetterReplayServiceTest（6 用例）；OutboxPublisher/InboxConsumerTemplate/OutboxEvent/RetryPolicy/EventReplayService/CallbackInboxRecord 在本包无单测（可能在集成测试层，IT 命名见于注释如 DeadLetterReplayIT）。
- jobs：**无任何测试**（DurableJob/DurableJobRunner 状态机与租约逻辑零覆盖）。
- lowcode：LowcodeSchemaPrecheckTest 覆盖 slug 一致性/3.1/3.2/红线/上限。
- media：MediaApplicationTest 15 用例覆盖魔数/配额/扫描/审核/签名/回收/直传三通道。
- moderation：ModerationFlowTest 14 用例覆盖机审分流/人工三态/权限/CAS/跨租户。

## 9. 结论

P0 缺失。最需立即修复的是 **P1-1**（Outbox 已发布事件重放被静默跳过且 republished 计数虚报，直接破坏事件补偿链并伪装成功）。其次 **P2-1/P2-2/P2-3** 均为"事实/错误码失真"类问题，与 fail-closed 文化相悖，建议同批修复。P3 项可在后续迭代收敛，其中 **jobs 包零测试** 与 **P3-7（usagesOfAccount 归属校验）** 建议优先补强。
