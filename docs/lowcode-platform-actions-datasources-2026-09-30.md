# 低代码数据绑定、动作与路由安全（阶段四交付说明）

- **日期**：2026-09-30
- **分支**：`codex/lowcode-platform-foundation`
- **契约侧**：`packages/api-contract/src/lowcode/data-source-registry.ts`、`route-registry.ts`
- **运行时侧**：`apps/mini-program/src/v2/lowcode/action/action-executor.ts`、`apps/mini-program/src/v2/lowcode/data/data-source-fetcher.ts`

## 1. 数据源白名单（手册 §6.2）

首期登记 4 个数据源，**提供方只允许 GET 的真实 `/api/v2/**` 契约端点**，字段白名单从真实 DTO 派生：

| sourceId | 提供方 | 分页 | 脱敏 | 说明 |
|---|---|---|---|---|
| `ds-activity-list` | `GET /api/v2/activities` | cursor | public | 字段=UserActivity DTO + items 信封 |
| `ds-activity-detail` | `GET /api/v2/activities/{activityId}` | 无 | public | 上下文参数 activityId 受模式约束 |
| `ds-product-summary` | `GET /api/v2/secondhand/listings/{listingId}` | 无 | masked | 卖家身份字段**不进**白名单 |
| `ds-product-list` | `GET /api/v2/secondhand/listings` | cursor | masked | 同上 |

- `validateSchemaDataSources`：sourceId 未登记（含 URL 形态）→ `DATA_SOURCE_NOT_REGISTERED`；`fieldMapping.from` 不在白名单 → `DATA_SOURCE_FIELD_FORBIDDEN`。
- 运行时取数器：未登记 sourceId 直接抛错；响应按白名单**投影后**才交付渲染层（`seller`/未知字段不外流）；游标透传、cacheSeconds 进程内缓存；上下文参数缺失/不合法拒绝（防路径穿越样本已测）。
- 模板自检升级为**四重校验**：Schema 形状 + 组件注册表 + 数据源白名单 + 路由安全。

## 2. 路由注册表与导航校验（手册 §6.3）

- 登记路由：3 个低代码页 + 受控原生入口（auth/campus/publish/chat/secondhand-order），扩展须同步《页面纳管清单》。
- 校验规则与错误码：未知 pageKey → `PAGE_KEY_NOT_REGISTERED`；未登记路由 → `ROUTE_NOT_REGISTERED`；外链非 https 或域名不在 `feige.com`(+子域) 白名单 → `EXTERNAL_HOST_FORBIDDEN`；租户上下文参数 → `NAV_PARAM_FORBIDDEN`；页面白名单外参数 → `NAV_PARAM_NOT_ALLOWED`。
- **开放重定向双防线**：Schema 层 `LOGIN_CHAIN_OPEN_REDIRECT`（登录后继续链经过外链动作）+ 运行时执行器二次拒绝；登录回跳目标**只取运行时真实当前页路径**，不接受任何外部传入回跳地址。

## 3. 客户端动作执行器（手册 §6.1）

- 8 类白名单动作全部落地，平台能力（导航/弹窗/剪贴板/拨号/外链/分享/埋点/登录态）**全部注入**——weapp/H5 适配器由宿主提供，执行器双端共用。
- `native-business-action` 注册表：`auth:login:start`、`content:post:create`、`trade:secondhand:order-create`、`trade:secondhand:contact-dm`，只映射页面纳管清单已登记原生页；未注册动作显式拒绝。
- `call-phone` 先弹确认再拨打（手册"需权限和明确提示"）；所有拒绝都 toast 可见 + `lowcode.action.rejected` 埋点上报（客户端侧留痕；服务端审计日志随阶段五发布管道落地）。

## 4. 恶意用例回归（手册 §6.4 验收）

契约测试 + 运行时测试双重覆盖，全部被拒并有错误码：`javascript:` 外链、未知 pageKey、开放重定向登录链、未授权 sourceId、越权 schoolId 参数、白名单外字段（seller/internalNote 投影剥离）、超长/非法参数（Schema 层 256 上限 + 路由白名单）。

## 5. 未验证/未完成登记

1. **审计记录的服务端部分**未落地——`lowcode.action.rejected` 目前只有客户端埋点；发布前校验的服务端执行与 AdminAuditService 留痕属阶段五发布管道。
2. 数据源 provider 目前是"注册表声明"，运行时取数器已实现，但**尚未接到 v3 页面渲染器的数据组件**（阶段六三页验证时闭环）；真实网络/弱网/缓存过期未实测。
3. 分享在 weapp 的系统限制（无法编程唤起分享面板）由平台适配器如实降级，未实测真机。
4. 低代码页面本身尚未注册进 `LOWCODE_PAGE_ROUTES` 的运行时生效链（页面注册/发布后可跳转需阶段五 release 生效机制）。
