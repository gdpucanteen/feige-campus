# GAPC14 管理端 Web 层补缺（feige-web config/error/admin）逐行审查报告（L1）

> 审查范围：`server-v2/feige-web/src/main/java/com/feige/v2/web/**`，45 文件 / 清单约 2,027 行（实际 gap 段约 2,018 行）；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**（用户尚未确认上线范围，按最严口径）

## 1. 结论摘要
- 覆盖：清单 45 文件，完整读 45（其中 9 文件本批从 start+1 读到真实 EOF，36 文件 start≥EOF 由前批覆盖至末行、本批无新增行），部分读 0，未读 0。
- 发现：P0 0 / P1 0 / P2 2 / P3 4；A 4 / B 1 / C 1。
- 一句话判断：本切片为管理端 Web 薄层（过滤器装配、读模型行视图、审计回执、DTO 契约），资金/状态机/越权主逻辑均委托领域应用服务，未发现可直接阻断上线的 P0/P1；主要风险集中在批量审核的审计弱口径与幂等键共享（待 wave2 核验），以及管理端 IP 白名单默认不强制。

## 2. 最致命的 3 条（带 file:line）
1. [GAPC14-P2-002] `V2AdminModerationController.java:769` 批量动作在循环内对每个 contentId 取同一个 `Idempotency-Key` 请求头；若内容域幂等仓按 key（非 key+contentId）去重，第 2..N 条可能被误判重放而静默跳过（success<ids.size() 但 failed 也不含）。处置 C，待 wave2 核验幂等仓键维度。
2. [GAPC14-P2-001] `V2AdminModerationController.java:763` 批量审核 reason 为空时缺省填"批量操作"，不强制 2~500 字（单条处置在 L354 强制了），批量删除/置顶最多 100 条可能只落无信息量审计。
3. [GAPC14-P3-002] `AdminIpWhitelistProperties.java:87` 空白名单=全放行，配合 `V2WebConfiguration.java:108` `require-configured:false` 默认值，未配置时管理端 IP 限制为零（纵深防御层，主认证仍走 token）。

## 3. 逻辑正确性判读（按 3.1 逐项）
- **状态机**：本切片不含状态机迁移本身；控制器层对裁决动作做了入参守值——`V2AdminOrderController.java:577-585` 正确要求退款类裁决带 amountMinor、非退款类禁止携带 amountMinor；`requireApproval`/`requireApprovalText`（587-600）强制 approvalId。状态词全部经 `AdminStateVocabulary.requireEmitted/requirePresent` 到场闸，域外值 400 而非 500。
- **并发/幂等/事务**：单条内容/评论/账号写命令经 `commandContext`/`socialContext`（Moderation L1055-1064、L396-405）强制 `Idempotency-Key` 头并取身份快照；批量审核（L759-786）逐条 try/catch 收集 failed，但共享同一幂等键（见 P2-002）。控制器层无 `@Transactional` 跨聚合写入，事务边界在应用服务侧。
- **金额账务**：管理端订单详情金额全部来自 `order.price().minor()`/`paidAmount().minor()`/`refundedAmount().minor()`（Order L353），long minor；读模型列表 `amountMinor`/`gmvAmountMinor` 均 longField；课程 credit 与评分 score 用 BigDecimal 是教学分而非金额，经 `V2Wire.creditBps`/`scoreBps` 换算（Read L447、L472）。`requireAmount`（Order L551-556）用 `Money.ofMinor`，currency 缺省 CNY。唯一浮点出现在审计文案拼接（ErrandConfig L312），非入账。
- **租户越权**：所有端点经 `V2AdminRequests.administrator(request)`/`schoolAdministrator(request)` 取可信身份上下文的 tenantId，不从请求体取租户；跨校读（Read L580-624 stats）显式只收窄本校，不接学校集合参数；`pointsTimeline`（Moderation L701-722）先调 `adminAccountDetail` 做同校收窄再查流水。
- **失败态降级**：凭据重置（Moderation L870-907）显式按 SMS 渠道 `externallyWired()` 判定，未装配桩直接 CAPABILITY_NOT_CONFIGURED 拒绝（L913-928），不伪装成功；投递失败如实上抛 503 并落审计。支付回调白名单（V2WebConfig L122-140）fail-closed 未配置即 403。
- **契约一致性**：所有 view record 与 OpenAPI 词汇经 `AdminStateVocabulary` 对齐；`course_rating` scoreBps 折算口径注释明确（Read L470）曾修过 ×10000→×1000 的 bug。
- **可观测性**：停写闸门指标 `writeFrozenGauge`（V2WebConfig L153-162）用强引用 Gauge 绑定 WriteGate.frozen()，避免弱引用 NaN；审计动作逐行记录并带 clientIp/traceId。

## 4. 功能完备性缺口
- 批量审核幂等键维度（P2-002）：上线前必须在 wave2/运行时核验幂等仓是否按 contentId 维度去重；若否，批量处置在重试时会部分失效。工作量约 0.5 人日。
- 批量审核 reason 强约束（P2-001）：上线前建议补齐（A 类，0.5 人日）。
- 管理端 IP 白名单是否 fail-closed（P3-002）：需 PM 决策（B 类）。
- 其余无阻断性缺口。

## 5. findings 明细
见 `GAPC14-findings.csv`（6 条）。要点：
- GAPC14-P2-001（A）批量 reason 缺省"批量操作"。
- GAPC14-P2-002（C）批量共享 Idempotency-Key，待核验。
- GAPC14-P3-001（A）审计文案浮点除法。
- GAPC14-P3-002（B）空白名单=放行 + require-configured 默认 false。
- GAPC14-P3-003（A）SecurityFilterChain permitAll，靠控制器层兜底。
- GAPC14-P3-004（A）学期起点缺省 LocalDate.now()。

## 6. 覆盖账本摘要
45 文件全部登记，0 未读。9 文件本批新读至真实 EOF（AdminIpWhitelistProperties 152、FlywayEndpointMigrationStatusSource 95、V2WebConfiguration 241、TraceIdFilter 108、V2AdminErrandConfigController 338、V2AdminNavConfigController 119、V2AdminOrderController 602、V2AdminModerationController 1078、V2AdminReadController 801）；36 文件 start≥EOF，前批已覆盖至末行，本批无新增行。详见 `GAPC14-ledger.csv`。

## 7. 旧结论复核
本切片为补缺批次，未对旧报告条目逐条回验；只读范围内未发现与本批 gap 段直接相关的"已修复/已闭环"声明被推翻。

## 8. 死代码与半成品清单
- `V2AdminOrderController.java:455-457` `public enum CourseFormat { JSON, CSV }` 仍被 `CourseImportRequest.format` 引用但注释（L430-435）说明服务端 JSON/CSV 走同一链、format 只是来源声明；枚举保留属契约留口，非死代码。
- 其余未见无调用路径的公开方法。

## 9. 本次审不出结论的问题
- 批量审核幂等仓的去重键维度（是否含 contentId）需运行时/代码跨文件核验，本切片静态无法定论（P2-002）。
- 管理端 IP 白名单默认行为是否符合运维预期需 PM/部署环境确认。

## 10. 自检（抽 3 条回读核对行号）
1. 回读 `V2AdminModerationController.java:763`：确为 `String reason = ... ? "批量操作" : ...`，P2-001 行号成立。
2. 回读 `V2AdminErrandConfigController.java:312`：确为 `: " ¥" + next.buyerFeeCapMinor() / 100.0);`，P3-001 行号成立。
3. 回读 `AdminIpWhitelistProperties.java:87-88`：确为 `if (subnets.isEmpty()) { return true; }`，P3-002 行号成立。
- ledger 45 行与清单 45 行一一对应，无"读目录当读文件"。
