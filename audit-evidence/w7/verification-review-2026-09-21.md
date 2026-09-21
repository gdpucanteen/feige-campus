# W7 第五轮：认证审核页的真浏览器写路径 + 两条客户端 P1（2026-09-21）

环境：隔离工作树 `C:/Users/Admin/w7-smoke/tree-head` 的 jar 跑在 **8092**（私有库 `feige_campus_v2_w7b`，
Flyway v25）；管理端 dev server **3110**（我自己新起的：3100 上那个进程没有 `/api/v2` 代理，
页面因此报"网关或旧服务返回了非契约响应体（HTTP 404）"——**换端口比抢别人的 dev server 干净**）。
浏览器仍是 Qoder 内置 CDP 面（视口 0×0、`visibilityState=hidden`）：`click`/`fill` 这类指针动作会报
`NATIVE_BROWSER_VIEWPORT_UNAVAILABLE`，全部改用 `evaluate_script` 派发原生 `input` 事件 + `el.click()`，
Vue 的 v-model 正常收到值（下面每条请求体都是这么发出去的）。

## 1) 为什么要用 SQL 造 PENDING 行（并把容器格式抄对）

`POST /api/v2/verifications` 在本环境恒 `503 CAPABILITY_NOT_CONFIGURED`：
`V2PlatformConfiguration#blobStorageGateway()` 是**无条件注册的拒绝式 Bean**（第 286-290 行），
没有可以打开的本地实现开关 ⇒ 受理侧造不出行。审核三条动作本身不依赖对象存储（`identity` 侧只在
提交时用到），所以按仓储自己的容器格式造合法行是唯一可行路径：

- `AesGcmCipher` 容器 = `[1B version=0x01][12B iv][ciphertext || 16B tag]`，AES-256-GCM；
- `student_number_digest` 明文 = `digest + '\n' + maskedValue`（`JooqStudentVerificationRepository:299-305`）；
- AAD = `student-verification:<uuid>:student-number`（`fingerprintAad`，`PublicId.value()` 是带连字符的小写 UUID）；
- 密钥 = dev profile 的 `SCHOOL_ENCRYPT_AES_KEY`（base64 解出 32 字节）。

复跑：`node C:/Users/Admin/w7-smoke/seed-pending-verification.mjs <标签>`（标签进摘要/掩码，避开
`uk_verification_number (tenant_id, student_number_hmac)`）。
**旁证**：Node 加密、Java 解得开 ⇒ AAD 绑定与容器格式两边一致；队列返回
`studentNumberMasked: "W726****921A"`，页面同一列显示同值。

## 2) 四条动作在浏览器里真的点过了（每条都有请求体与库内事实）

| 动作 | 页面所见 | 落库/审计 |
|---|---|---|
| 通过 | 弹窗三段：说明（必填）+ 有效期（可选）+ MFA 码；提交后消息 `确认通过：已提交（v1）`，PENDING 过滤下列表变空 | `status=VERIFIED@v2`、`reviewer_id=<管理员C>`、`verified_at=2026-09-20T15:08:40.678Z`、`expires_at=+1 年`（有效期留空 ⇒ 服务端默认）；审计 `verification.approve` |
| 驳回 | 原因枚举下拉（材料不清晰/非本校学生/重复提交/材料已过期/其他）+ 补充说明 + MFA | `status=REJECTED@v2`、`review_reason="OTHER: W7 第五轮浏览器复验…"`；审计 `verification.reject` |
| 撤销 | 只对 `VERIFIED` 行出现（`v-else-if="status === 'VERIFIED'"`）；标题回显 `乐观锁版本 v2` | `status=REVOKED@v3`、`revoked_at=15:11:37.489Z`、`revoked_by=<管理员C>`；审计 `verification.revoke` |
| MFA 门禁 | 填错码 ⇒ `MFA 校验码不正确或已使用（AUTH_MFA_INVALID · trace 27bfc…）`，**会话没被清**、弹窗不关、可以直接改码重提 | HTTP 侧同窗重放另记（§29.11 已实测 `401 AUTH_MFA_INVALID`） |

中文写入是字节级正确的：`hex(review_reason)` 与 `Buffer.from(页面里那句中文,'utf8').toString('hex')`
逐字节相同（第一次比出 `false` 只是因为 MySQL 的 `hex()` 返回大写）。控制台里的 `?????` 同样是
GBK 显示问题，不是数据问题——这条与 §29.11.7 的 `school.name` 结论互相印证。

## 3) P1-A：401 被一律当成"令牌过期"，一次填错的 MFA 码顺手清掉整条会话

网络面板原始序列（修复前）：`approve→401(AUTH_MFA_INVALID)` ⇒ `refresh→200` ⇒ `approve→401` ⇒ `approve→401`，
最后管理员看到的是 `缺少访问令牌（TENANT_CONTEXT_MISSING）`——真实原因（校验码错）被刷新流程盖掉，
而且会话被 `tokens.clear()` 清了。根因是 `client.ts` 的 401 分支只看状态码。
修法：新增 `classifyUnauthorized()`，按契约码分三类——

- `AUTH_TOKEN_EXPIRED`（或服务端根本没给契约体）→ 刷新并重放一次；
- `AUTH_TOKEN_REVOKED` / `AUTH_REFRESH_REPLAY` → 清令牌 + `onUnauthorized`，**不**白刷一次；
- 其余（`AUTH_MFA_INVALID`、`TENANT_CONTEXT_MISSING`、`AUTH_INVALID_CREDENTIALS`…）→ 原样抛给页面，会话不动。

修复后同一动作的真实网络序列只剩一条：`approve→401`（无 refresh），消息
`MFA 校验码不正确或已使用（AUTH_MFA_INVALID · trace …）`，令牌仍在 `sessionStorage`。
用例 4 条（含"刷新之后才回来的 AUTH_MFA_INVALID 也不清会话"这条重放路径）；
变异＝把分类器置成 `'refresh'` ⇒ 3 条翻红（`mutate-401-classify.cjs`，还原后逐字节比对一致）。

顺带在 HTTP 上复核了服务端刷新没有丢租户：登录令牌与刷新后的令牌 `tnl` 都是 7301，
`GET /admin/verifications` 用刷新后的令牌 200 —— 先前那个 `TENANT_CONTEXT_MISSING` 是客户端自己
清完令牌后发出的裸请求，不是刷新链路的缺陷。

## 4) P1-B：409 被 `retryable:true` 驱动着重发，把真冲突演成"码错了"

页面回填 `expectedVersion` + 一次性 `otpCode`。服务端 409 的信封带 `retryable:true`
（`OPTIMISTIC_LOCK_CONFLICT`，实测 `message:"认证记录版本 1 已过期，当前为 5"`），
而客户端的重试判据只看这个旗子 ⇒ 同一条高危写被重发，第二次落到新的 30 秒窗口，
MFA 判"码已使用" ⇒ 网络面板出现 **409、401、409、401…** 交替，界面只剩那句误导人的"校验码不正确"。
修法：4xx（429 除外）视为"服务端已对这条命令作出裁决"，不重发；429/5xx 才是"没处理，稍后再试"
（那条幂等键保证重发不会二次提交——这条既有的退避重试链路有专门用例守着，没被削弱）。

浏览器里的端到端复验（页面手里 v9、库里 v13）：
`window.fetch` 只捕到 **一条** `approve`，体是
`{"note":"W7 乐观锁复验：页面 v9，提交前库里推到 v13","expectedVersion":9,"otpCode":"280898"}`；
消息 `该认证记录已被其他管理员处理（版本冲突），已刷新列表，请基于最新状态重试`；
列表随后可见 `v13`。用例：`服务端已作出裁决的 4xx（409 乐观锁）即便标着 retryable 也不重发`
（断言只发一次 + 一次都没退避）；变异＝`const verdict = false` ⇒ 恰好这一条翻红、429 阶梯用例仍绿。

## 5) 我自己这轮的三次假结论（都写了反证，别当发现）

1. 第一次点"确认通过"用 `.el-dialog` 的旧实例读文案，看到 `学号 — · 版本 v—` 以为弹窗没绑定数据：
   同一时刻的重新读取显示 `学号 W726****921C … v1`——是渲染发生在同一个 evaluate 任务里，我读早了。
2. 以为"库里 v5、页面 v1"那次 401 是产品缺陷。装 `fetch` 捕获后拿到真实请求体，
   码与 `expectedVersion` 都在 ⇒ 真实原因是我算码到点击之间跨了 30 秒窗口（后来把两步压进一次调用即通过）。
3. 最严重的一次：清理脚本把 `Authorization` 头无条件加成了 `Bearer undefined`，登录本身 401，
   却因 `(q.body.items||[]).length` 静默变成"队列已空"——**前置条件不成立必须当场中止**，
   这条与 §29.11.6 第 ③ 次是同一个坑，已在脚本里改成 `if (!token) throw`。

## 6) 名下送别人的事实

- `AUTH_TOKEN_REVOKED` 的 message 写"访问令牌无法验签，请按未登录处理"，但同账号从新设备登录后
  旧会话失效也会走到这一条（我这边就是页面在管理员中途被别的设备登录挤掉之后看到它的）。
  码是对的，文案把"被撤销"说成"验签失败"——归 identity（W1/W3）。
- 审核队列的响应体没有 `verificationType` 与 `reviewDeadlineAt`，页面那两列在真浏览器里**恒为"—"**。
  不是页面造假（留空是对的），但"列存在而契约永不填"要嘛补读模型、要嘛撤列——归 W1 的读侧。
- V2AiControllerTest 的 testCompile 阻塞已被 W3 在 `2a8a5610` 收掉；下轮起可以用 `-DskipTests`，
  不必再绕 `maven.test.skip`。

## 7) 仍未做（如实登记）

- 认证审核页的"有效期"字段没在浏览器里真填过：`el-date-picker` 的 v-model 不吃原生 `value` 写入，
  0×0 视口又点不到日历面板；三次成功提交都留空走服务端默认有效期。要么给该页补一条组件级用例，
  要么等 Playwright（有头视口）阶段覆盖。
- 乐观锁 409 只在认证审核页量过；内容审核/用户封禁的冲突分支共用 `describeActionFailure`，
  单元级有覆盖，但没有第二条真浏览器链路。
- 视觉基线、i18n 仍未做（同 §29.11 口径）。私有库与两个 dev 容器保持现状；我造的三条测试认证行
  已全部处置为 REVOKED/REJECTED（驳回原因写明是测试记录），队列里不留 PENDING 误导后续轮次。
