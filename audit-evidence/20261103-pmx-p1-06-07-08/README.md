# PMX-P1-06 / P1-07 / P1-08 证据：权限键漂移三连

- 日期：2026-11-03
- 基线：`0ff6a057`（main）

## P1-06 页面发布权限键（选 B，写死语义）

- `miniapp.pages` 降为**只读列表** alt key（GET /admin/pages 任一键可读）；发布/详情/修订均需
  `miniapp.editor`（拦截器 `/pages/**` 既有规则不变）。
- 菜单「页面发布」改挂 `miniapp.editor`；权限目录描述同步为“页面列表只读（发布需页面装修编辑器权限）”。
- 结果：自定义角色不再出现“菜单可见但发布 403”；只授 pages 的角色看不到该菜单。

## P1-07 安全策略页跨键（段级显隐）

- `MenuLeaf.permission` 支持“任一命中”数组；`usePermissions.has` 同步收窄（readonly 数组按 string 反向收窄）。
- 安全策略菜单 = `['security.policy','security.ip-whitelist']`；页面内策略段（登录/密码/告警/保存栏）
  按 `security.policy` 渲染，IP 白名单段按 `security.ip-whitelist` 独立渲染与加载。
- 结果：只授 IP 键时只请求 `/security/ip-whitelist`，不请求策略接口；只授策略键时不渲染 IP 段。

## P1-08 积分商城核销 tab 跨键

- 菜单 = `['growth.rewards','growth.redemptions']`；目录 tab 按 `growth.rewards`、核销 tab 按
  `growth.redemptions` 显隐；只授核销键时默认落在核销 tab，目录接口不请求。

## 读数

- `pnpm -C apps/admin exec vitest run security/policy/index.spec.ts rewards/index.spec.ts menu.spec.ts shared/permissions.spec.ts`
  → `Test Files 4 passed; Tests 41 passed`
- `pnpm -C apps/admin type-check` → 通过（修复了 readonly 数组收窄的 TS2345）。
- i18n 四语言一致性门禁通过。

## 未验证

- 自定义角色 + 真实登录态的浏览器 E2E 未跑（页面级测试用可控权限键集替代 /auth/permissions）。

## 回滚

纯代码/文案；回退菜单键与页面显隐即可。
