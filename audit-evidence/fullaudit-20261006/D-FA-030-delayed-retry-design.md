# D-FA-030 后半：延迟重投拓扑设计（待协调批次执行）

> 状态：**设计已定稿，待协调批次执行**。不能单方面中途落盘的原因：队列唯一事实源是
> `docker-v2/rabbitmq/definitions.json`（挂载为 broker 的 `10-topology.json`，应用零声明），
> 变更拓扑需要 broker 重建/definitions 导入——而并行会话的 staging E2E 正跑在同一 broker 上。
> 工作量估计：0.5~1 天（代码 ~80 行 + 拓扑 json + IT 一条 + 协调窗口）。

## 1. 目标与不变量

**目标**：RETRY 不再 nack(requeue=true) 毫秒级重投烧穿预算，改为经 TTL 等待队列退避重投。

**不变量**：
- 重试预算唯一事实源仍是 Inbox `attempts`（max-attempts=5，超出 → DEAD 走死信表，不变）；
- DEAD 路径（死信表 + DLQ 原件）一字不动；
- `x-delivery-limit` 保留为 broker 侧兜底（正常流不再触达它）；
- 至少一次语义不变：wait 队列消息在 TTL 到期前 broker 崩溃 → 消息仍在（持久化队列 + 持久化消息）。

## 2. 拓扑变更（definitions.json）

为五条受影响工作队列各加一条**等待队列**（notify/search/cache/stats/ai；money/trade/job
三条是 single-active-consumer + 幂等重放语义，保留现状不动——其 RETRY 本就罕见且重放无害）：

```json
{
  "name": "feige.v2.notify.wait",
  "vhost": "/",
  "durable": true,
  "auto_delete": false,
  "arguments": {
    "x-queue-type": "quorum",
    "x-message-ttl": 5000,
    "x-dead-letter-exchange": "",
    "x-dead-letter-routing-key": "feige.v2.notify.queue"
  }
}
```

（search/cache/stats/ai 同型，TTL 统一 5000ms：固定 TTL 无 per-message TTL 的队头阻塞问题；
DLX 用默认交换器 + routing-key 直指工作队列名。）

**运维**：队列参数不可就地变更 ⇒ 需 broker 重建或 definitions 导入；与 staging E2E 协调窗口执行。

## 3. 代码变更

### 3.1 RabbitAckProtocol（签名扩展）

RETRY 需要原始报文才能重发到 wait 队列 ⇒ 拆出专用方法（DEAD/PROCESSED/DUPLICATE 保持原签名）：

```java
/** RETRY：原件重发到本队列的 TTL 等待队列（退避重投），再 ack 原消息。 */
public static void retryViaWaitQueue(Channel channel, long deliveryTag, String queueName,
                                     byte[] body, Map<String, Object> headers) throws IOException {
    var props = new AMQP.BasicProperties.Builder()
            .headers(headers).deliveryMode(2).build();
    channel.basicPublish("", queueName + ".wait", props, body);
    channel.basicAck(deliveryTag, false);
}
```

监听器（V2EventConsumerConfiguration）的 RETRY 分支改为：

```java
RabbitAckProtocol.Result verdict = dispatcher.consume(...);
if (verdict == InboxConsumerTemplate.Result.RETRY) {
    RabbitAckProtocol.retryViaWaitQueue(channel, tag, queueName,
            message.getBody(), message.getMessageProperties().getHeaders());
} else {
    RabbitAckProtocol.apply(channel, tag, verdict);
}
```

（headers 原样透传：event-id/tenant/trace 供重投后的 Inbox 判重与审计。）

### 3.2 预算语义

- RETRY 重发是**新消息**：broker 侧 delivery-count 归零 ⇒ 重试次数完全由 Inbox attempts 承担
  （现状对齐，x-delivery-limit=5 回落为纯兜底）；
- wait 队列自身**不设** x-delivery-limit（TTL 到期必然出队，无需预算）。

## 4. 测试计划

1. **单测**（infrastructure，Mock Channel）：RETRY → 断言 basicPublish 到 `<queue>.wait`（body/headers 原样）+ basicAck；
   DEAD → 仍 basicNack(requeue=false)（回归钉死）。
2. **IT**（真 broker，feige-bootstrap）：脚本化消费失败一次 → 断言消息进入 wait 队列 → 等 TTL（测试拓扑可用 1s 短 TTL 的独立 wait 队列）→ 重投后消费成功 → 断言 Inbox attempts=2 且业务恰好生效一次。
3. **拓扑对账**：check-gate-runtime 式对账不适用（broker 拓扑），以 definitions.json 与
   `EventKind.Category.queueName()` 的既有对齐纪律人工复核 + IT 真跑覆盖。

## 5. 回滚

wait 队列保留无害（无消息进即空）；代码回滚到 nack(requeue=true) 即恢复现状，
唯一的持久化痕迹是 5 条空队列。

## 6. 执行清单（协调批次）

1. definitions.json 加 5 条 wait 队列（本设计 §2）；
2. 代码 §3.1/3.2 + 单测 §4.1；
3. IT §4.2；
4. 协调窗口：staging E2E 停跑 → broker 重建（compose down rabbitmq && up，definitions 自动导入）→ 跑 E2E 冒烟；
5. 台账 D-FA-030 改 ✅。
