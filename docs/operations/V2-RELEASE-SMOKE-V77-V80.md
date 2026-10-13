# V77–V80 发布冒烟清单（staging）

> 适用：V77–V80 迁移部署到 staging 后的一次性人工/脚本冒烟。
> 原则：每一步写明"动作 → 预期"，出现任何不符即停，按 `docs/operations/V2-OPERATIONS.md` 排障。
> 完成后在 `audit-evidence/` 落一份带时间戳的执行记录（原始输出，不得事后修饰）。

## 0. 前置确认

| 步骤 | 动作 | 预期 |
|---|---|---|
| 0.0 | Docker/中间件若未运行：`docker compose -f docker-v2/docker-compose.yml --env-file docker-v2/.env up -d`，等全部容器 healthy | `docker ps` 全部 Up (healthy)；staging 后端 8082 可达 |
| 0.1 | `curl -s http://127.0.0.1:8082/api/v2/health/migrations` | `currentVersion` ≥ **78** 且 `failed:false` |
| 0.2 | `curl -s http://127.0.0.1:8082/actuator/health` | `status: UP` |
| 0.3 | `curl -s http://127.0.0.1:8082/api/v2/health/ready` | `UP` 且 `writeFrozen:false`（否则先开写窗口） |
| 0.4 | 管理员登录 `POST /api/v2/auth/login`（校级或平台管理员，记 `$TOKEN`） | 200 + accessToken |

以下 `$BASE` = `http://127.0.0.1:8082`；带 `-H "Authorization: Bearer $TOKEN"`。

## 1. 公开校区目录 + 定位绑定（V78）

| 步骤 | 动作 | 预期 |
|---|---|---|
| 1.1 | `curl -s $BASE/api/v2/campuses`（**不带任何令牌**） | 200；`items` 只含 ACTIVE 校区的 `schoolId/name`，已配坐标的带 `latitude/longitude` |
| 1.2 | 带一个**无效**令牌重放 1.1 | 仍 200（公开路由）或 401（若网关严格模式），**绝不能 500** |
| 1.3 | 管理端 → 系统设置 → 校区管理 → 新建/编辑，填纬度 30.5 / 经度 114.0879 | 200；列表刷新后坐标上屏；`operation_audit` 出现 `SCHOOL_UPDATE` |
| 1.4 | 编辑对话框填纬度 91 | 400（`@DecimalMin/Max` 拦截），不落库 |
| 1.5 | 小程序注册页：选校区 / 点「就近校区」 | 有坐标时按距离预选；未授权定位出现降级 toast；注册 `homeSchoolId` 为所选拨十进制串 |
| 1.6 | 小程序（学生，家校=A）尝试切到 B | 校区 A 若为 LOCKED → 403 `TENANT_SWITCH_NOT_ALLOWED`；管理端把 A 改 ALLOWED 后同操作 → 200 |

## 2. 提现队列与裁决（V77）

前置：造一笔待审提现（C 端钱包 `POST /api/v2/wallet/top-up` 充值 → `POST /api/v2/withdrawals` 申请）。

| 步骤 | 动作 | 预期 |
|---|---|---|
| 2.1 | `GET $BASE/api/v2/admin/withdrawals?state=PENDING` | 200；行含 `withdrawalId/amountMinor/state=PENDING/requestedAt/version` |
| 2.2 | `POST /api/v2/admin/withdrawals/{id}/complete`，body `{"reason":"冒烟放款"}` | 200；`state=SETTLED`；钱包可用余额减少 |
| 2.3 | 对同一单重放 2.2 | 409 或 `SETTLEMENT_NOT_ELIGIBLE`（只有 PENDING 可放款） |
| 2.4 | 造第二笔申请 → `POST .../reject`，body `{"reason":"冒烟驳回"}` | 200；`state=FAILED`；钱包可用余额恢复（解冻） |
| 2.5 | `GET /api/v2/admin/audit-logs?action=WITHDRAWAL_RELEASE` | 出现 2.2 的操作行（双轨审计的 operation_audit 侧） |
| 2.6 | 版主令牌调 2.1 | 403（moneyOperator 闸 + `finance.withdrawals` 权限面） |

## 3. 内容机审 + 4h SLA（V69）

前置：`feige.v2.identity.wechat.app-id/secret` 已配真实小程序凭据；发布账号已绑定 openid（wechat_binding 有行）。

| 步骤 | 动作 | 预期 |
|---|---|---|
| 3.1 | 小程序发布普通文本帖（正常内容） | 直接过审：列表立即可见；管理端该行 `machineDecision=PASS` |
| 3.2 | 发布明显违规文本（如微信安全文档样例） | `machineDecision=RISKY`（或 BLOCK→人工），停人工队列，`reviewDueAt=now+4h` |
| 3.3 | 停掉外网（或清空 app-secret）再发帖 | `machineDecision=ERROR` 停人工队列——**绝不静默放行** |
| 3.4 | 管理端对 3.2 的帖「通过」 | 200；`reviewDueAt` 清空、发布；审计 `CONTENT_APPROVE` |
| 3.5 | 概况页待办队列 | `pendingContentCount` / `overdueContentCount` 与队列页一致 |

## 4. 帖级「仅认证用户可见」（V69）

| 步骤 | 动作 | 预期 |
|---|---|---|
| 4.1 | 已认证账号发帖，可见范围选「仅认证用户可见」 | 200；过审后详情对作者可见 |
| 4.2 | 未认证账号拉该帖详情 | `STUDENT_VERIFICATION_REQUIRED`（摘要占位，无作者泄漏）；列表仍出现但点开被拒 |
| 4.3 | 未认证账号发 VERIFIED_ONLY 帖 | 400「仅认证用户可见的内容必须由已认证用户发布」 |
| 4.4 | 未认证账号**搜索**该帖关键词 | 不出现在结果里（V75 白名单：PRIVATE/FRIENDS/VERIFIED_ONLY 不给未认证者召回） |

## 5. 认证方式四种 + 凭证原图（V77/V78 契约）

| 步骤 | 动作 | 预期 |
|---|---|---|
| 5.1 | 小程序认证页 | 出现四种方式（学生证/校园卡/录取通知书·在读证明/学信网截图），选任一可上传 |
| 5.2 | 管理端认证审核 → 该记录「查看原图」 | 弹出签名 URL 图片；`operation_audit`/身份审计各落一行 `verification.evidence.read` |
| 5.3 | 通过/驳回各走一单 | 状态翻转、驳回理由上屏、账号认证徽章联动 |

## 6. 支付渠道配置状态页（V69）

| 步骤 | 动作 | 预期 |
|---|---|---|
| 6.1 | 管理端 → 支付渠道配置 | 微信/随行付两卡；已配字段「已配置」+ 尾缀，缺失清单与 `.env` 变量名一致 |
| 6.2 | 核对 APIv3 密钥/商户私钥/天阙密钥行 | maskedValue 为空（**这些值永不出服务器**；AppSecret 同样全脱敏） |

## 7. 编辑器兜底画布 + 布局组件（V79）

| 步骤 | 动作 | 预期 |
|---|---|---|
| 7.1 | **不启动**小程序预览服务，打开低代码编辑器 | ~3.5s 后横幅「预览服务未连接，已切换内置画布」；内置画布渲染结构 |
| 7.2 | 点画布节点 | 右侧属性面板出该节点字段（不再"选不中"） |
| 7.3 | 拖 stack/row/grid/card 进画布并嵌子节点 | 真实布局渲染（不是占位文字）；保存→小程序端渲染一致 |
| 7.4 | 组件面板搜索框输入 "grid" | 面板过滤到匹配项 |

## 8. 概况时间窗（V69）

| 步骤 | 动作 | 预期 |
|---|---|---|
| 8.1 | `GET $BASE/api/v2/admin/stats/overview?from=...&to=...`（今天） | 200；`from/to` 原样回显 |
| 8.2 | `to` 早于 `from` | 400 `统计时间窗非法` |
| 8.3 | 概况页切"今天/昨天/近7天/近30天/自定义" | 每次请求载荷带对应 `from/to`；待办队列六卡数字与各队列页一致 |

## 完成判据

全部步骤无"不符"；任何一条不符 = 阻断发布，回到 `V2-OPERATIONS.md` 排障。
