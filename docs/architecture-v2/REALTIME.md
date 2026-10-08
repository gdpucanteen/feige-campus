# V2 实时通道（WS）— 契约与运行手册

> 状态：**已接入**（2026-10-08）。收方向实时推送 + REST 对账兜底；发送仍走 REST（幂等键链路不变）。
> 本文是 WS 通道的权威契约文档（OpenAPI 3.1 不建模 WebSocket；帧载荷的事件 schema 在
> [`packages/api-contract/events/notification.yaml`](../../../packages/api-contract/events/notification.yaml) 的 `chat.messageRouted`）。

## 端点与鉴权

| 项 | 值 |
|---|---|
| 端点 | `GET /api/v2/ws/chat`（契约 `openChatSocket`，OpenAPI 已声明；后端以 `addHandler` 注册，B2 门禁判定存在性） |
| 鉴权 | 访问令牌走 **`Sec-WebSocket-Protocol` 子协议**（浏览器/小程序 API 不能自定义握手头；令牌不进 URL，避免落访问日志）。缺/坏令牌 401，非学生角色 403——语义与 HTTP 过滤器一致，公开路径 ≠ 忽略令牌 |
| 边缘 | nginx `location ~ ^/api/v2/ws/`（升级头 + `v2_ws_conn` 连接数限流）；k8s ingress 前缀 `/api/v2/ws` + 3600s 读写超时注解。**历史上曾有 `/ws/v2/` 边缘区，从未与后端注册路径打通（透传 404），2026-10-08 订正为契约路径直通** |
| 连接上限 | 每用户 3 条，超出以 `1008 POLICY_VIOLATION` 关闭 |
| fail-closed | 会话网关未装配时以 `1013 try again later` 关闭，绝不假装在线 |

## 帧协议

客户端 → 服务端：

```json
{"type":"ping"}                                          // 心跳（客户端 30s 一发，兜住 60s 读超时）
{"type":"chat.send","conversationId":"…","clientMessageId":"…","body":"…"}   // 幂等；当前小程序端发送仍走 REST
```

服务端 → 客户端：

```json
{"type":"pong"}
{"type":"chat.ack", …} / {"type":"chat.error", …}
{"type":"chat.message","eventId":"<uuid>","conversationId":"…","message":{ …chat.messageRouted 载荷… }}
```

- **去重**：客户端按 `eventId` 去重，重复投递不得渲染两条；断线重连同理。
- **载荷即线格式**：`chat.messageRouted` 的 payload（messageId/conversationId/senderUserId/kind/body/recalled/sentAt…）。
- **访问判定**：推送文本离开 `RealtimeDeliveryPort` 前已按收件人重算（权限变更/内容删除不会经通道泄漏）。

## 客户端策略（小程序 chat 页）

1. **REST 是唯一事实源**：收到 `chat.message` 只触发一次对账 merge（按 messageId 去重回填），不直接渲染载荷——避免 WS 载荷与 REST 视图两套形状漂移。
2. **轮询兜底**：15 秒 REST 轮询保留（对账 + 断线兜底）；页面顶部条如实展示通道状态（连接中/未连接），连接成功收起。
3. **重连**：指数退避 1s→30s；`1008`（鉴权失败，令牌失效/角色不符）不重连，保持轮询兜底。
4. **心跳**：30s `ping`，防部署默认 60s 读超时掐断空闲连接。
5. **发送（2026-10-08 起双通道）**：通道 `open` 时优先经 WS `chat.send` 帧（`clientMessageId` 幂等，`chat.ack`/`chat.error` 帧回执按 id 关联；`ACCESS_DENIED`/`DM_REQUEST_LIMIT` 映射既有文案）；3s 无 ack 或通道不可用回退 REST `POST /dm/conversations/{id}/messages`（同一 clientMessageId，服务端 `uk_message_client` 跨传输去重，不产生第二条）。

## 验证边界

- 已验证：握手/帧协议单测（`ChatWebSocketProtocolTest`）、服务端整链集成（模块链 + Testcontainers 250/250，含 RealtimeDeliveryPort 装配）。
- 未验证（部署侧，需 staging）：nginx 升级头真实转发、真机 `Taro.connectSocket` 的 `protocols` 子协议行为（微信基础库对 `Sec-WebSocket-Protocol` 的透传）、跨副本 Redis 路由。上线前按 `V2-RELEASE-CHECKLIST` 补一轮实测。
