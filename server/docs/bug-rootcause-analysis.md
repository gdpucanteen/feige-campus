# Role D Bug 归因分析与防复发措施

> 工程师 D 负责的 30 个 Bug + 深度审计发现的 7 个额外问题，共 37 个问题。
> 本文档对每个 Bug 进行根因归类，并给出机制性防复发措施，从代码和流程层面杜绝同类问题再次发生。

---

## 一、根因分类总览

| 根因类型 | 涉及 Bug 数 | 严重度 | 防复发机制 |
|---------|-----------|-------|-----------|
| RC-1: 外部输入未校验 | 8 | P0~P2 | `@Validated` + 手动 null 检查 + 输入边界测试 |
| RC-2: 认证/鉴权缺失 | 5 | P0~P1 | 握手拦截器统一入口 + SecurityConfig 白名单 |
| RC-3: 并发状态不一致 | 6 | P0~P1 | ConcurrentHashMap + 批量删除模式 + `@Scheduled` 清理 |
| RC-4: 安全配置不安全 | 4 | P0~P1 | 安全默认值(`false`/空) + `ProductionSecurityValidator` |
| RC-5: MQ 消息可靠性缺失 | 5 | P1~P2 | 手动 ACK + 幂等服务 + 死信队列 + 异常清除标记 |
| RC-6: 框架配置遗漏 | 1 | P1 | 启动类注解检查清单 + CI 启动日志断言 |

---

## 二、逐 Bug 根因分析

### RC-1: 外部输入未校验（8 个）

| Bug # | 根因 | 防复发措施 |
|-------|------|-----------|
| #190 | WebSocket 消息内容未做 XSS 消毒，直接转发 | `Jsoup.clean()` 消毒 + `Safelist.none()` 白名单 |
| #191 | 无消息大小限制和频率控制 | 容器级 `setMaxTextMessageBufferSize(8KB)` + Handler 级 4KB 检查 + Redis Lua 原子限流 |
| #106 | 骑手打款补偿未校验金额合法范围 | `BigDecimal.compareTo(>0)` + `MAX_COMPENSATION_AMOUNT(10000)` 上限 |
| type==null NPE | `switch(type)` 在 type 为 null 时抛 NPE | **switch 前显式 null 检查** ← 机制性修复 |
| chatterId==null | `markAsRead(userId, null)` 导致 NPE | 参数 blank 校验 + 返回错误消息 |
| receiverId==null | 消息发送时 receiverId 为 null 导致 DB 写入异常 | 参数 blank 校验 + 返回错误消息 |
| remindId==null | `redisTemplate.opsForSet().add(key, null)` 抛异常 | null + isEmpty 检查 |
| #203 | 提现 userId 从前端传入，可伪造他人身份 | 从 `PayRecord.getUserId()` 获取，不信任前端 |

**机制性防复发 — `WsInputValidator` 工具类**:
所有 WebSocket 消息处理入口必须经过统一的输入校验工具，确保 `type`/`receiverId` 等关键字段非 null 非空。

### RC-2: 认证/鉴权缺失（5 个）

| Bug # | 根因 | 防复发措施 |
|-------|------|-----------|
| #188 | WebSocket 端点无认证，任何人可连接 | `JwtHandshakeInterceptor` 在握手阶段验证 JWT |
| #201 | 支付回调无验签，伪造回调可触发假支付 | `PayCallbackHelper` 使用 SDK `NotificationParser` 验签 |
| #205 | 从 URL 参数获取 token，可通过日志/Referer 泄露 | 仅从 `Authorization` 头和 `Sec-WebSocket-Protocol` 获取 |
| BUG-338 | WebSocket 可冒充其他用户 | `session.getAttributes().get("userId")` 由拦截器注入，不可伪造 |
| #202 | 退款回调未处理 outRefundNo 为空的场景 | 验签后显式检查 `outRefundNo != null && !isEmpty` |

**机制性防复发 — `JwtHandshakeInterceptor` 统一入口**:
所有 WebSocket 端点必须注册 `JwtHandshakeInterceptor`，未认证连接在 HTTP 401 阶段被拒绝，不会进入 Handler。

### RC-3: 并发状态不一致（6 个）

| Bug # | 根因 | 防复发措施 |
|-------|------|-----------|
| #189 | `Map<String, WebSocketSession>` 同一用户重连覆盖旧 Session | 改为 `Map<String, Set<WebSocketSession>>` 多设备支持 |
| #213 | `handleTransportError` 未清理失效 Session，内存泄漏 | 错误处理中显式 `sessions.remove(session)` + `close()` |
| INFRA-034 | `sessions` 和 `lastActiveTime` 两个 Map 不一致 | 合并为 `SessionEntry` 单一 Map |
| INFRA-021 | `new ObjectMapper()` 每次 Handler 调用都创建新实例 | 注入 Spring 管理的 `ObjectMapper` Bean |
| SEC-WS-01 | 迭代 ConcurrentHashMap 时 `remove` 导致弱一致性迭代器跳过 | 先收集到 `List` 再批量删除 |
| #192 | 无空闲超时清理，断线 Session 永久驻留内存 | `@Scheduled` 定时清理 + 容器级 idle timeout |

**机制性防复发 — ConcurrentHashMap 安全操作模式**:
在所有并发 Map 遍历场景中，统一使用「先收集 toRemove List → 迭代结束后批量删除」模式，禁止在迭代中直接 `remove`。

### RC-4: 安全配置不安全（4 个）

| Bug # | 根因 | 防复发措施 |
|-------|------|-----------|
| #200 | `OkHttpClient` 无条件信任所有 SSL 证书 | `http.ssl.insecure` 默认 `false`，仅开发环境可开启 |
| BUG-P1-7 | WebSocket CORS 使用 `*` 通配符 | 环境感知白名单，生产仅允许 `*.feige-campus.com` |
| #207 | 密钥硬编码在 `application.properties` | 环境变量注入，dev profile 提供开发用密钥但 prod 不继承 |
| BUG-P2-42 | Redis 故障时幂等检查 fail-open 导致重复履约 | 关键消息 `checkAndMark(id, true)` fail-close 模式 |

**机制性防复发 — 安全默认值原则**:
所有安全相关配置的默认值必须为最安全选项（`false`/空/最小权限）。生产环境通过 `ProductionSecurityValidator` 在启动时强制检查。

### RC-5: MQ 消息可靠性缺失（5 个）

| Bug # | 根因 | 防复发措施 |
|-------|------|-----------|
| #105 | 幂等标记在 try 块内，异常时无法清除 | `messageId` 提到 try 外面，catch 中 `clearMark` |
| BUG-P1-16 | auto ACK 模式下消费失败消息丢失 | 改为 `MANUAL` ACK + `basicNack(requeue=false)` 进死信 |
| INFRA-046 | 消费者无 prefetch 控制，消息堆积 | `setPrefetchCount(10)` + 并发消费者 2~8 |
| MQ-02 | 骑手打款补偿无幂等保护 | 内层 `checkAndMark("rider_income_compensate:" + orderId)` |
| SVC-SAGA-03 | DLX 使用 DirectExchange，routing key 不匹配导致死信丢失 | 改为 `FanoutExchange`，广播到所有绑定队列 |

**机制性防复发 — MQ 消费者模板**:
所有 MQ 消费者必须遵循统一模板：① `messageId` 在 try 外定义 ② `checkAndMark(id, critical)` 幂等检查 ③ 成功 `basicAck` ④ 失败 `clearMark` + `basicNack(requeue=false)`。

### RC-6: 框架配置遗漏（1 个）

| Bug # | 根因 | 防复发措施 |
|-------|------|-----------|
| @Scheduled 不生效 | 启动类缺少 `@EnableScheduling` | 添加 `@EnableScheduling` + 启动检查清单 |

**机制性防复发 — 启动类注解检查清单**:
在 `FeigeApplication` 类注释中维护必须的注解清单，CI 流程通过启动日志断言验证。

---

## 三、防复发落地措施

### 3.1 代码级防御

1. **WebSocket 消息处理模板** — 所有 Handler 的 `handleTextMessage` 必须遵循：
   - `type == null` → 返回错误
   - `switch(type)` 必须有 `default` 分支
   - 关键参数（receiverId/chatterId/messageId）必须 null + blank 校验

2. **ConcurrentHashMap 遍历安全模式** — 禁止在迭代中 `remove`：
   ```java
   // ✅ 正确模式
   List<K> toRemove = new ArrayList<>();
   for (Map.Entry<K, V> entry : map.entrySet()) {
       if (条件) toRemove.add(entry.getKey());
   }
   toRemove.forEach(map::remove);
   
   // ❌ 错误模式（弱一致性迭代器可能跳过元素）
   for (Map.Entry<K, V> entry : map.entrySet()) {
       if (条件) map.remove(entry.getKey()); // 禁止
   }
   ```

3. **MQ 消费者模板** — 所有 `@RabbitListener` 方法必须遵循：
   ```java
   String messageId = "prefix-" + key;  // try 外定义
   try {
       if (!idempotentService.checkAndMark(messageId, isCritical)) {
           channel.basicAck(deliveryTag, false);
           return;
       }
       // 业务逻辑
       channel.basicAck(deliveryTag, false);
   } catch (Exception e) {
       idempotentService.clearMark(messageId);
       channel.basicNack(deliveryTag, false, false);
   }
   ```

4. **资金操作三重校验** — 所有涉及资金流转的操作必须：
   - 金额 > 0（`compareTo(BigDecimal.ZERO) > 0`）
   - 金额 ≤ 合理上限（如 `10000`）
   - 订单终态校验（如 `FINISHED`）

### 3.2 配置级防御

| 配置项 | 默认值 | 说明 |
|-------|-------|------|
| `http.ssl.insecure` | `false` | 生产禁止信任所有证书 |
| `spring.rabbitmq.listener.simple.acknowledge-mode` | `manual` | 手动 ACK 防消息丢失 |
| `spring.profiles.active` | 空 | 强制显式指定环境 |
| `springdoc.api-docs.enabled` | `false` | 生产禁用 API 文档 |

### 3.3 测试级防御

- **Bug #106 回归测试**: 4 个测试用例覆盖正常打款/金额≤0/金额超限/非终态
- **幂等性测试**: 覆盖首次处理/重复消息/Redis 故障 fail-close/fail-open
- **NPE 测试**: 需补充 type==null 的测试用例（见 3.4）

### 3.4 待补充测试

以下测试用例应在新迭代中补充，以防止回归：

| 测试用例 | 覆盖 Bug | 优先级 |
|---------|---------|-------|
| `ChatWebSocketHandler_handleTextMessage_nullType_returnsError` | type==null NPE | P1 |
| `ChatWebSocketHandler_handleTextMessage_emptyPayload_returnsError` | 空消息体 | P2 |
| `RemindWebSocketHandler_handleTextMessage_nullType_noCrash` | 提醒 WS type==null | P2 |
| `PaymentCallbackConsumer_riderIncomeCompensate_nullApplicantId_skips` | applicantId==null | P2 |
| `PaymentCallbackConsumer_riderIncomeCompensate_nullOrderCost_skips` | orderCost==null | P2 |
