# R-115 死信落地机制定位笔记（只读侦察结论）

## 死信落两处（V2-OPERATIONS.md §2.4 已钉，本轮复核一致）
1. broker 侧：RabbitMQ `feige.v2.*.dlq`，拓扑 `docker-v2/rabbitmq/definitions.json`；
   告警 = V2DlqNotEmpty（rabbitmq_queue_messages_ready{queue=~"feige\\.v2\\..*\\.dlq"} > 0，critical/1m）。
2. DB 侧：`dead_letter_event` 表，state=OPEN 为未归零事实行。

## OPEN 死信计数链路（本轮新读）
- 探针：`JooqEventBacklogProbe#deadLetterOpenByEventType()`（server-v2/feige-infrastructure/.../db/platform/JooqEventBacklogProbe.java）。
- 刷新桥：`EventBacklogGauges.java:121` 注册 gauge `feige_v2_dlq_open_count{event_type}`，15s 级定时刷新；
  不再返回的 event_type key 会归零（GaugeSnapshot.apply，:94-97）。
- 既有告警：V2DeadLetterOpenBacklog（sum > 0，warning/30m，v2-alerts.yml:319）。
- 既有盲区：V2DeadLetterOpen 引用的 feige_v2_dead_letter_total producer 未实现（规则内注释，inert）。

## staging 4 条死信的事件类型（DEFENSE 读数）
- chat.messageRouted ×3、announcement.published ×1 —— EventKind.java:56/68，均 Category.NOTIFY，
  队列名 chat_message / announcement。非资金类。

## 既有处置面（为何"无处置流程"）
- 领域层已实现：DeadLetterReplayService#replay/confirmResolved、DeadLetterEntry#abandon
  （资金/交易类 abandon 被领域层禁掉）；但无管理端/CLI 面（v2-alerts.yml:328 description 台账 §29.16）。
- 授权重放入口 = event_replay_request 表（资金类须 approverId）。
- 本次补 runbook §2.6 把"查哪、怎么处置、怎么验证"写成可执行步骤；未新增 Java/CLI 代码面（受不跑 mvn 约束）。

## 为什么加 V2DeadLetterOpenStale 而不是新指标
- 现有 30m warning 是分诊窗；4 条滞留 12-15 天说明窗后无人接手——缺的是"滞留升级"而非" presence 检测"。
- 复用已发射 gauge，避免触碰 KNOWN_UNEMITTED 注册（R4 双向棘轮）与 §5 读数单。
