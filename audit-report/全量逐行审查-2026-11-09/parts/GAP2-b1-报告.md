# GAP2-b1 报告（reviewer=GAP2@wave1）

## 范围
- 批次清单：`_inventory/GAP2-b1.txt`
- 文件数：10；清单行数：11,743；实际读完行数：约 11,611（各文件实际行数与清单略有出入，已逐行读到末行）
- 优先级：P1（业务源码）—— server-v2 main Spring 配置接线 + 小程序 services API 客户端 + 后台 views

## 文件清单与结论

| 文件 | 行数 | finding |
|---|---|---|
| apps/admin/src/v2/views/page-editor-v3/index.vue | 4435 | 0（iframe token 残留风险已在文件 353-374 行自带注释标注） |
| server-v2/.../config/V2CommerceConfiguration.java | 1144 | F2 |
| server-v2/.../config/V2PlatformConfiguration.java | 1127 | F6 |
| server-v2/.../config/V2MoneyConfiguration.java | 921 | F4 |
| apps/mini-program/src/v2/services/api/trade.ts | 967 | F5 |
| apps/admin/src/v2/views/login/index.vue | 762 | 0 |
| server-v2/.../config/V2IdentityConfiguration.java | 653 | F3 |
| apps/mini-program/src/v2/services/api/content.ts | 628 | 0 |
| server-v2/.../config/V2ContentConfiguration.java | 602 | F1 |
| server-v2/.../config/V2SocialConfiguration.java | 572 | 0 |

## Finding 摘要

- **F1 (medium)** `V2ContentConfiguration.java:594-595` — 组局 join/quit 通知 dedup key 不含轮次，注释却声称含轮次；join→quit→rejoin 时 rejoin 通知可能被误去重。建议补轮次号。
- **F2 (minor)** `V2CommerceConfiguration.java:830` — 降价通知 priceLabel 用 long/100.0 浮点拼接，可能渲染 19.999999。
- **F3 (minor)** `V2IdentityConfiguration.java:507` — `(Number) value` 无 instanceof 守卫，forum_setting 存字符串即崩。
- **F4 (trivial)** `V2MoneyConfiguration.java:369-385` — 两个静态装配 helper 疑似死代码。
- **F5 (trivial)** `trade.ts:150-155` — secondhandOrderPay 与 pay 端点重复定义。
- **F6 (trivial)** `V2PlatformConfiguration.java:1105` — 上下文不符的残留注释。

## 回读验证（抽 3 条）
1. F1：重读 V2ContentConfiguration.java:555-601，确认 dedup key 字符串拼接为 `"party." + join/quit + ":" + contentId + ":" + memberId`，无轮次段；560 行注释确为"含成员与轮次信息"。
2. F2：重读 V2CommerceConfiguration.java:820-839，确认 830 行 `"¥" + (newPrice.minor() / 100.0)`。
3. F3：重读 V2IdentityConfiguration.java:504-513，确认 507 行 `((Number) value).intValue()` 无守卫。

## 评价
本批均为接线配置与 API 客户端，业务逻辑薄。整体安全姿态良好：外部依赖 fail-closed/显式降级、iframe postMessage 校验 origin/source、金额核心用 long minor 分单位、并发冲突 409 有重读路径。F1 是本批唯一 medium，建议下一轮修复。
