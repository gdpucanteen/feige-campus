# k6 性能基准测试套件 (scripts/perf)

> 发布前的性能回归交付物。对后端 (`server/feige-web`, 默认 `:8082`) 的关键读/写路径做基准压测，
> 在每次发布前于**预发布环境**手动执行，与上次基线对比，防止性能回归。
>
> 端点契约以 2026-09 工作树为准 (对照 `server/feige-web/.../controller/*` 与 `docs/admin-api.md` 第 4 节)。
> 新增/改动画响下列端点时，请同步调整场景脚本。

---

## 1. 定位与边界 (与 CI 的关系)

**本套件不进 CI。** 定位为"手动 / 预发布环境执行"的发布前门禁，原因：

| 原因 | 说明 |
|---|---|
| 依赖真实环境 | 需要可用的 MySQL/Redis/RabbitMQ 与有种子数据的服务实例，CI 容器内跑出的数字无意义 |
| 产生业务数据 | 写场景会发 `[perf]` 前缀的帖子/评论、创建二手订单 (详见各脚本头注与第 7 节清理 SOP) |
| 结果需人工判读 | 性能拐点、缓存命中与否需要结合环境状态解读，不适合作为 pass/fail 自动门禁 |

因此：PR CI (`security-gate.sh`、`check-*` 系列) 不调用本目录任何脚本；
**发布检查单**把"跑完执行矩阵 (第 6 节) 并归档 summary"作为人工项。
禁止对生产环境执行 stress 档；生产只允许在低峰期跑 smoke（只读场景）。

## 2. 目录结构与安装

```
scripts/perf/
├── README.md                 ← 本文档
├── lib/
│   └── helpers.js            ← 环境变量/token 注入/请求封装/三档 profile/限流自律
└── scenarios/
    ├── browse.js             ← 匿名浏览热路径 (公开 GET)
    ├── authenticated-read.js ← 登录态读路径 (我的/通知/消息/积分/收藏)
    ├── content-write.js      ← 发帖/评论/点赞混合写
    └── secondhand-flow.js    ← 二手浏览→详情→想要→下单 (止步于支付创建之前)
```

安装 k6（任选其一）：

```bash
# Windows (Chocolatey)
choco install k6
# macOS
brew install k6
# Docker (免安装)
docker run --rm -i grafana/k6 run - <scripts/perf/scenarios/browse.js
# 版本要求 >= v0.45 (用到 http.expectedStatuses / RampingVUs)
k6 version
```

## 3. 环境变量与如何取 token

### 3.1 环境变量总表

| 变量 | 默认 | 说明 |
|---|---|---|
| `BASE_URL` | `http://localhost:8082` | 目标服务地址（预发布环境填其域名，**勿填生产**） |
| `PROFILE` | `load` | `smoke` / `load` / `stress` 三档（含义见第 5 节） |
| `TEST_USER_TOKEN` | 无 | 单个 access token（JWT），`Authorization: Bearer` 直传 |
| `TEST_USER_TOKENS` | 无 | 逗号分隔多账号 token，**推荐**：分摊服务端 user 维度限流桶 |
| `TEST_REFRESH_TOKEN` / `TEST_REFRESH_TOKENS` | 无 | refresh token；setup 阶段经公开端点 `POST /v1/auth/refresh` 自动换发 access token |
| `SEED_ONLY` / `SEED_COUNT` | `0` / `3` | 仅 secondhand-flow：只播种 `[perf]` 商品不压测 |
| `PERF_PAYMENT_CREATE` | `false` | **默认关闭**。`true` 时 secondhand-flow 才会调用 `POST /v1/payment/create`——仅限支付沙箱环境，见 4.4 与第 7 节 |
| `PERF_PAY_APP_ID` | `perf-sandbox-appid` | 支付创建时的 appId 透传值 |
| `PUBLISH_COOLDOWN_MS` / `COMMENT_COOLDOWN_MS` | `115000` / `7000` | content-write 客户端限流自律冷却（>300s/3、<60s/10） |

### 3.2 如何取 access token (三选一)

登录链路 (`wx-login` 需真实微信 code、`phone-login` 需 RSA 加密手机号+短信码) 不适合在压测脚本内完成，
因此 token 一律**预先取得、环境变量注入**：

1. **小程序开发者工具抓包（最简单）**：微信开发者工具打开小程序登录后，Network 面板任选一个
   `/v1/` 请求，复制请求头 `Authorization: Bearer eyJ...` 中 `Bearer ` 后面的部分。
   注意 access token 有有效期（默认配置见 `application.yml` 的 JWT 相关项），过期会 401，需重取。
2. **refresh token 换发（推荐批量账号）**：先用方式 1 拿到 refresh token（登录响应 `data.refreshToken`），
   交给 `TEST_REFRESH_TOKENS`，脚本 setup 时自动换发：
   ```bash
   curl -s -X POST "$BASE_URL/v1/auth/refresh" \
     -H 'Content-Type: application/json' \
     -d '{"refreshToken":"<你的refreshToken>"}'
   ```
3. **测试环境直连数据库**（仅自建预发）：从 `sys_user` 找到测试账号 id 后走方式 2；
   不要手工伪造 JWT（`JWT_ACCESS_SECRET` 环境可用 `JwtUtils` 生成，见 docs/operations 文档）。

**账号要求**：准备 2~5 个普通测试账号（`userType=0` 学生态、非封禁、同校）。
`secondhand-flow` 要求 **>=2 个 token**（第 1 个作卖家，其余作买家——后端禁止自购）。

## 4. 场景说明

### 4.1 browse.js — 匿名浏览热路径

只打匿名可用的公开 GET（与 `SecurityConfig` permitAll + `@PublicApi` 清单对应）：

| 端点 | 说明 | 服务端约束 |
|---|---|---|
| `GET /v1/content/home?requestType=hot\|recommend` | 首页热帖/推荐流 | `@PublicApi`，IP 限流 60/min；第一页有 60s Redis 缓存，**翻页走 DB** |
| `GET /v1/content/plates` · `/v1/content/schools` | 板块/学校列表 | `@PublicApi` |
| `GET /v1/announcement/list` | 公告 | permitAll |
| `GET /v1/sensitive-words/list` | 启动敏感词 | `@PublicApi` |

> 说明：任务原定的"二手列表 / 课程表公共查询"在后端**要求登录**（无 `@PublicApi`），
> 匿名流量会 401。二者放在本脚本可选组 `05_authed_browse_optional`：
> 提供 `TEST_USER_TOKENS` 时以登录态执行，否则跳过并计数（`perf_skipped_ops`），保证纯匿名运行零噪音。

### 4.2 authenticated-read.js — 登录态读路径

`GET /v1/user/me`、`/v1/remind/page`、`/v1/remind/unread`、`/v1/chat/list`、`/v1/score/records`、
`/v1/score/balance`、`/v1/collect-folder/list`、`/v1/content/my-collects`、`/v1/common/unread-count`。
setup 时校验 token 有效性，401 直接报错退出（防无效压测）。

### 4.3 content-write.js — 混合写路径

`POST /v1/content/publish`（限流 3/300s per user！）、`POST /v1/comment/publish`（10/60s）、
`POST /v1/content/{id}/like`（30/60s，toggle）。行为约束：

- 发帖标题 / 评论文本一律带 `[perf]` 前缀（`[perf] <时间戳>-<随机串> ...`），可按关键字清理；
- 评论/点赞目标为 setup 从首页流取得的真实帖子，只增不改；
- 客户端限流自律：发帖冷却 115s/token（服务端 3/300s），评论冷却 7s/token；
  发帖吞吐上限 = 3 × token 数 / 5min，这是服务端有意约束，加 VU 只会推高 429。

### 4.4 secondhand-flow.js — 二手流程（资金安全重点）

```
浏览列表 → 商品详情 → 我想要 → 下单(orderState=1 待支付) → 【默认到此为止】
                                              └─ PERF_PAYMENT_CREATE=true 时才调支付创建(仅沙箱)
```

- **绝不产生真实资金动作**：流程止步于 `POST /v1/secondhand/order`；脚本永不调用
  `/v1/payment/paySuccess` 等任何回调端点（那些才会触发履约/资金）。
- **无支付预留自动回收**：未拉起支付的预订由后端定时任务 `releaseExpiredOrders`
  （10 分钟一轮）在 30 分钟后自动释放回在售，无需人工清理。
- **只碰 `[perf]` 商品**：want/下单只对标题带 `[perf]` 的种子商品执行；
  setup 自动检索在售 `[perf]` 商品，不足 3 件自动补发（`SEED_ONLY=1` 可单独播种）。
- **支付创建是显式 opt-in**：`PERF_PAYMENT_CREATE=true` 时调用 `POST /v1/payment/create`
  （微信 prepay 单，用户不支付则不扣款），但后端**没有"取消支付"端点**，商品会进入
  "在途支付保护态"不再自动释放（BUG-6 修复的保护逻辑）——因此**仅限支付沙箱/mock
  环境**，跑完必须执行第 7 节的清理 SOP。并发争抢同一商品产生的"已被预订"错误
  按预期竞争计数（`perf_order_contention`），不计失败。

## 5. 三档 profile 与阈值含义

`PROFILE` 环境变量选择档位，各场景的 stages（阶梯 ramp-up → plateau → ramp-down）与阈值见脚本源码，规则统一：

| 档位 | stages 形态 | 阈值 (读) | 阈值 (写) | 用途 |
|---|---|---|---|---|
| `smoke` | 1 VU × ~35s | p95 < 800ms, 错误率 < 1% | p95 < 1500ms, 错误率 < 1% | 连通性 + 脚本自检，发布日必跑 |
| `load` | ramp 至目标 VU，平台期 ≥2min，ramp-down | p95 < 800ms, 错误率 < 1% | p95 < 1500ms, 错误率 < 1% | **基线档**，与上次发布基线对比 |
| `stress` | 持续加压至拐点 | p95 < 2000ms, 错误率 < 5% | p95 < 3000ms, 错误率 < 5% | 观察降级行为与拐点，阈值放宽为"不崩" |

指标口径：

- `http_req_duration{scope:business}` — 只统计业务请求（helper 自动打 `scope:business` tag）；
- `http_req_failed` — 网络/HTTP 层失败；**429 已白名单排除**（限流是自我保护非故障），
  另有部分预期业务态（二手竞争 400/409）在 secondhand-flow 中排除；
- `perf_business_error` — HTTP 2xx 但 `body.code !== 200`，或非预期 4xx/5xx（业务正确性）；
- `perf_rate_limited` — 429 占比（load 档期望 < 5%~10%，各场景阈值略有差异）；
- `perf_auth_failures` — 401 计数，**任何档位都应为 0**（>0 说明 token 过期，结果作废）；
- `perf_skipped_ops` — 因无 token/无 `[perf]` 商品等前置缺失跳过的操作数。

summary 归档（结果 JSON 按场景+日期落 `scripts/perf/results/`——该目录按需创建，不入库，仅本地/制品库留档）：

```bash
mkdir -p scripts/perf/results
k6 run --summary-export=scripts/perf/results/browse-load-$(date +%Y%m%d).json \
  scripts/perf/scenarios/browse.js
```

## 6. 上线前建议执行矩阵

前置条件：预发布环境（数据量级尽量贴近生产，尤其 `bbs_content`/`bbs_second_hand_order` 行数）、
2~5 个测试账号 token、`[perf]` 种子商品就绪（`SEED_ONLY=1` 预先播种 5~10 件）。

| # | 场景 | 档位 | 环境 | 期望指标（不达标的处理见下） | 频率 |
|---|---|---|---|---|---|
| 1 | browse | smoke | 预发 | 全组 0 错误、`perf_auth_failures=0`、p95 < 800ms | 每次发布日 |
| 2 | browse | load | 预发 | p95(home 翻页) < 1200ms、整体 p95 < 800ms、错误率 < 1%、`perf_rate_limited` < 5% | 每次发布日 |
| 3 | authenticated-read | smoke → load | 预发 | p95 < 800ms（`unread-count` < 500ms）、错误率 < 1%、`perf_rate_limited` < 5% | 每次发布日 |
| 4 | content-write | smoke | 预发 | 三类写操作各至少成功 1 次、p95 < 1500ms、`[perf]` 数据可检索到 | 每次发布日 |
| 5 | content-write | load | 预发 | p95(评论/点赞) < 1500ms、发帖吞吐 ≈ 3×token数/5min、`perf_rate_limited` < 10% | 涉及内容/评论/积分域改动时 |
| 6 | secondhand-flow | smoke（买+卖双 token） | 预发(支付沙箱) | 下单成功或预期竞争、无 `perf_auth_failures`；如开启 `PERF_PAYMENT_CREATE`，跑完立即执行清理 SOP | 涉及二手/支付域改动时 |
| 7 | browse | stress | 独立压测环境 | 观察拐点：p95 < 2000ms 且错误率 < 5% 时的最大 VU 记录入基线，不设硬门槛 | 大版本/架构改动时 |
| 8 | （生产）browse | smoke，只读 | 生产低峰 | p95 < 800ms；出现劣化只记录不重跑 | 可选，重大发布后验证 |

**不达标处理指引**：

1. 先判读指标口径——`perf_auth_failures > 0` → token 过期，重取 token 重跑；`perf_rate_limited` 超阈值 →
   出口 IP 过于集中或 token 过少，属测试方法问题，调整后重跑而非直接判不合格；
2. `p95` 超阈但 `p50` 正常 → 查慢查询（MySQL slowlog）、Redis 命中率（首页缓存是否失效）、
   GC 日志；结合 `docs/operations/KNOWN-ISSUES-AND-OPS.md` 中已登记的性能类事项（如首页
   hot/recommend 全表表达式排序的历史问题）判断是否为**已知问题复发**——已知问题按该文档的
   登记簿流程处理，不阻塞发布但必须留痕；
3. 错误率/`perf_business_error` 超阈 → 截取 k6 summary 与对应服务端 `server/logs/` 日志，
   按 KNOWN-ISSUES-AND-OPS.md 的补偿/回滚章节评估是否需要回滚本次发布；
4. 所有超标结果（即使不阻塞）在发布检查单留档：summary JSON + 环境版本 (`git rev-parse HEAD`) + 时间。

## 7. 测试数据清理 SOP

| 数据 | 产生方 | 清理方式 |
|---|---|---|
| `[perf]` 帖子/评论 | content-write | 管理端检索 `GET /v1/admin/contents?keyword=[perf]` → `POST /v1/admin/contents/{id}/fold` 下架 或直接软删；评论同理走 `/v1/admin/comments`；或运维 SQL `UPDATE bbs_content SET is_deleted=1 WHERE title LIKE '[perf]%'`（评论按 `comment_text LIKE '[perf]%'`） |
| `[perf]` 二手商品 | secondhand-flow（setup/SEED_ONLY） | 管理端 `DELETE /v1/admin/secondhand/{id}`（在途担保会拒绝删除，属预期保护）或软删 SQL |
| 被预订未支付的商品 | secondhand-flow 组 04 | **无需清理**：30 分钟后 `releaseExpiredOrders` 自动释放回在售 |
| 在途支付单（仅当开过 `PERF_PAYMENT_CREATE=true`） | secondhand-flow 组 05 | **必须手工处理**：商品带 `order_pay_number` 不再自动释放。沙箱环境按 KNOWN-ISSUES-AND-OPS.md 人工补偿 SOP：确认对应 `bbs_pay_record` 未支付 → 后台作废支付单 → 商品 CAS 释放回在售。**生产环境严禁开启该开关** |
| 点赞 toggle | content-write | 无持久数据，无需清理 |

## 8. 快速开始（示例）

```bash
cd <repo-root>

# 1) 匿名场景（无需任何 token）
BASE_URL=http://localhost:8082 PROFILE=smoke k6 run scripts/perf/scenarios/browse.js

# 2) 登录态读路径
TEST_USER_TOKENS="eyJ...a,eyJ...b,eyJ...c" PROFILE=load \
  k6 run scripts/perf/scenarios/authenticated-read.js

# 3) 内容写路径（预发环境!）
TEST_USER_TOKENS="eyJ...a,eyJ...b" PROFILE=load \
  k6 run --summary-export=scripts/perf/results/content-write-load.json \
  scripts/perf/scenarios/content-write.js

# 4) 二手流程：先播种，再跑（卖家 token 在前）
TEST_USER_TOKENS="SELLER,BUYER1,BUYER2" SEED_ONLY=1 SEED_COUNT=6 \
  k6 run scripts/perf/scenarios/secondhand-flow.js
TEST_USER_TOKENS="SELLER,BUYER1,BUYER2" PROFILE=smoke \
  k6 run scripts/perf/scenarios/secondhand-flow.js

# Windows PowerShell 写法
$env:BASE_URL="http://staging-internal:8082"; $env:PROFILE="load"; k6 run scripts/perf/scenarios/browse.js
```

相关文档：[发布与回滚手册](../../docs/operations/RELEASE-AND-ROLLBACK.md) ·
[已知问题与运维事项](../../docs/operations/KNOWN-ISSUES-AND-OPS.md)（不达标处理与补偿 SOP） ·
[管理端接口清单](../../docs/admin-api.md)（清理用管理端接口）
