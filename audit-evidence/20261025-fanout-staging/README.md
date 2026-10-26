# 跨副本聊天扇出（R-1）+ 重连补发（R-2）staging 实测证据

- 日期：2026-10-25
- 环境：本机 docker compose（`docker-v2/docker-compose.yml`，`docker-v2/.env`，profile=dev）
- 结论：**PASS** —— 双副本部署下，副本 A 上的发送方经 WS 发消息，连在副本 B 的收件人实时收到 `chat.message` 推送；`direct_message.delivered_at` 由**订阅侧（连接所在副本）**补记落库。

## 拓扑

| 副本 | 容器 | 宿主端口 | fanout | 镜像 |
|---|---|---|---|---|
| A | feige-v2-backend-2（compose + `/tmp/compose-fanout.yml` override：`FEIGE_V2_REALTIME_FANOUT=true`） | 127.0.0.1:8082 | true | feige-campus-v2-backend:local（2026-10-25 构建，含扇出"本地未命中即广播"修复） |
| B | feige-v2-backend-b（`docker run`，env-file 复制自副本 A） | 127.0.0.1:8083 | true（继承） | 同上 |

共享 MySQL（feige-v2-mysql，112→114 条迁移实库全量应用，含 V105）/ Redis / RabbitMQ。

## 方法（`fanout-e2e.mjs`，本目录）

1. 以 dev profile 的 `JWT_ACCESS_SECRET` 手工签发两个 STUDENT access token（与 `JwtTokenAdapter` 同形：HS256 + issuer `feige-campus-v2` + claims `sub/sid/tnl/tnv/pv/role/dev`；`device_session` 表为每个 token 预插 ACTIVE 会话行——验签链会校验 sid 存在性/`device_id`/`absolute_expires_at` 非空）。
2. WS 客户端 ×2：A 连 `ws://127.0.0.1:8082/api/v2/ws/chat`、B 连 `:8083`（access token 走 `Sec-WebSocket-Protocol` 子协议）。
3. A 调 `POST /api/v2/dm/conversations`（source=PROFILE）建/复用会话 → A 经 WS 帧 `chat.send` 发送。
4. 断言：A 收到 `chat.ack`（messageId=X）且 B 收到 `chat.message`（同一 messageId=X）。

## 结果（`fanout-e2e-run3-final.txt`）

- `create status 201`、`B received cross-replica push: true`、`A got ack: true`、`EXIT=0`。
- 落库核验：该消息 `delivered_at IS NOT NULL` —— 投递事实由**副本 B 的订阅侧**（`RedisChatFanoutSubscriber` → `markDeliveredFromFanout`）补记，与设计一致（发送方副本拿 ROUTED_REMOTE 不落事实，真源在连接所在副本）。

## 同轮附带实证

- `fanout-e2e-run2.txt`：请求态 3 条硬闸在 staging 实库生效——请求态第 4 条发送被拒（`DM_REQUEST_LIMIT`，"对方接受前最多发送 3 条私信"）。
- 健康与迁移：两副本 `/api/v2/health/ready` = `{"status":"UP","writeFrozen":false}`；`/api/v2/health/migrations` 全量通过（快照见 `migrations.json`；迁移数随并行批次演进 112→114）。
- `verify-deploy.ps1 -Environment staging`：**62 PASS / 0 FAIL**（本轮修复了残留扫描对天阙协议枚举值 `legacy-md5` 的误伤——封闭例外，非放宽禁词表）。

## 实测发现并修复的设计缺陷

初版 `RedisChatFanoutPublisher.tryFanout` 以"本地路由表中存在**其它实例**的令牌"为广播前提——而路由表是各副本本地内存，发送方副本永远看不到远端副本的令牌，跨副本扇出**永远不会触发**。已改为通知渠道同款的"**本地未命中即广播**"语义（广播无回执无副作用，命中副本自行推送并补记投递事实；收件人连在本副本则本地直投不广播），单测 `RedisChatFanoutTest` 8/8 更新后全绿（含"本地无路由→广播 + ROUTED_REMOTE"新语义用例）。

## 边界（如实声明）

- **profile=dev**：prod profile 的能力矩阵门禁（V2ProductionCapabilityGuard）未在本栈覆盖；本证据不构成 prod 配置验证。
- **Redis 断连降级**：由单测覆盖（`RedisChatFanoutTest.redisOutageDegradesToOffline`），未做实库断 Redis 演练。
- **告警送达未验证**：alertbridge 使用显式占位 webhook（`LOCAL_STAGING_PLACEHOLDER`）拉通依赖链；真实钉钉机器人送达未测。
- **真机/微信开发者工具点测未做**：tabBar 红点、发送失败气泡等 UI 行为由 mini 单测（1529 用例）覆盖，真机体验验证待人工执行。
- 单副本 `fanout=false`（默认）行为不变性由既有单测与 E2E 覆盖。
