# RBAC 与账号自助找回 —— 细粒度权限与密保找回契约

适用范围：`server-v2`（feige-identity / feige-web / feige-bootstrap）、`apps/admin`、`apps/mini-program`。
本文是**契约文档**：权限键目录、注册表规则、错误码三处与代码逐条对应，任何一侧改动都要同步另外两侧。
契约面：`packages/api-contract/openapi.yaml` 的 `AdminPermission*` / `AdminRole*` / `AuthPermissionsView` / `AuthCaptcha*` / `PasswordReset*` / `SecurityQuestion*` 系列 schema。

## 1. 细粒度 RBAC（V71 迁移 V72）

### 1.1 模型一句话

每个后台功能一个**权限键**（32 个，如 `forum.contents`），按键归组为**权限集**（11 组，与侧边栏菜单分组同构）；
内置角色的权限集是代码目录里的固定事实；每所学校可自建**自定义角色**（勾选键集）并**一对一指派**给账号；
指派即覆盖该账号在管理端的内置权限集，解除即回退。

### 1.2 三处唯一事实源

| 事实 | 位置 | 规则 |
|---|---|---|
| 权限键目录 + 内置角色权限集 | `feige-identity/.../application/AdminPermissionCatalog.java` | 键一经发布只增不改名；分组与菜单同序 |
| 路径+方法 → 权限键 | `feige-web/.../security/AdminPermissionInterceptor.java` 的 `RULES` | **更具体的模式在前，首个命中生效**；每条规则键必须在目录内 |
| 自定义角色与指派 | `admin_role` / `admin_role_permission` / `admin_account_role`（V72） | 一人一角色；停用行保留、解析回退内置 |

菜单显隐（`apps/admin/src/layout/menu.ts` 的 `permission` 字段）与路由守卫只是展示层；
**真正的强制在拦截器**，展示层数据源是 `GET /api/v2/auth/permissions`。

### 1.3 强制链

```
请求 → 认证过滤器（验签）→ AdminPermissionInterceptor（/api/v2/admin/**）
        ├─ 注册表命中：有效权限含键？
        │    ├─ 否 → DENY 审计（identity.permission.denied）+ 403 ACCESS_DENIED（点名键）
        │    └─ 是 → CUSTOM 来源打标 ATTR_CUSTOM_ROLE → 控制器内 V2AdminRequests 粗闸让路
        └─ 未命中：交回既有粗闸（V2AdminRequests），口径不放大
```

有效权限解析（`AdminPermissionService.effectivePermissions`）：
ACTIVE 自定义角色指派 → 该角色键集（**覆盖**，非并集）；否则内置角色固定集；停用/被删角色视同无指派。
解析带 30 秒本机缓存，任何写路径（角色改/删、指派/解除）主动失效；多实例最迟 30 秒收敛。

### 1.4 防提权

创建/修改角色的权限集、把角色指派给账号，都要求**操作者本人有效权限 ⊇ 目标键集**，越界 403 并点名键。
持有 `roles.manage`/`roles.assign` 的受限角色只能在自己权限范围内分发。

### 1.5 新增后台功能的固定动作清单

1. `AdminPermissionCatalog` 追加键（不改旧键）；
2. `AdminPermissionInterceptor.RULES` 加规则——**具体模式排在宽泛规则之前**；
3. `apps/admin/src/layout/menu.ts` 对应叶子挂同一个键；
4. `AdminPermissionRegistryTest`（守恒）与 `AdminPermissionCoverageTest`（契约覆盖）自动把关；
5. 管理端响应里新增枚举格记得在 `AdminStateVocabulary.EMITTED` 登记。

### 1.6 关键测试落点

| 层 | 测试 |
|---|---|
| 覆盖不变量 | `AdminPermissionCoverageTest`（契约每条 /admin 操作必须有键） |
| 注册表守恒 | `AdminPermissionRegistryTest`（键在目录内 / Ant 形状 / 顺序） |
| 拦截器强制 | `AdminPermissionEnforcementTest`（放行打标 / 403 点名 / DENY 审计） |
| 领域语义 | `AdminRbacTest`（解析覆盖 / 防提权 / 停用回退 / 生命周期） |
| 真库 SQL | `V2AdminRbacVerticalIT`（join / 唯一键 / CAS，Docker） |
| HTTP 全链路 | `V2AdminRbacE2EIT`（建→指派→放行/拒绝→停用→解除→删除，Docker） |

## 2. 账号自助找回（V71 迁移 V71）

### 2.1 图形验证码

`GET /api/v2/auth/captcha` 匿名签发 4 位码（PNG data URL）：答案 BCrypt 落 `auth_captcha`、明文渲染后即弃；
**一次校验尝试（无论对错）即作废**（`consumed_at` CAS），有效期 300 秒。
`POST /auth/login` 必填 `captchaId`/`captchaCode`，闸在口令校验之前（不计登录失败——脚本撞闸走限流）。
开关 `feige.v2.identity.captcha-required` 默认 **true**（fail-closed）；唯一合法关闭场景是集成测试台架
（E2E 读不出图里的码），由测试配置显式关闭并随哑值字段过契约校验。

### 2.2 密保 + 忘记密码

- 登记（登录态）：`GET/PUT /api/v2/auth/security-questions`，2-3 题、键取自固定目录、当前口令二次确认、
  整体替换；答案归一化（trim/小写/折叠空白）后 BCrypt 存储，任何人（含管理员）不可读回。
- 找回（匿名，全链自带验证码）：
  1. `POST /auth/password-reset/challenge`（手机号+全名+验证码）→ 账号不存在与姓名不匹配同一 404（防枚举）；
     **未登记密保 → 409 AUTH_SECURITY_QUESTION_REQUIRED**（显式拒绝引导找管理员，绝不伪装成功）；
  2. `POST /auth/password-reset/confirm` → 必须答对登记的**全部**题目（集合相等）；答案错误计入预算
     （5 次耗尽挑战作废）；成功 = 口令旋转（passwordVersion+1）+ 撤全部会话 + 清失败计数 + 挑战消费。
- 挑战有效期 15 分钟；表 `auth_reset_challenge`，状态迁移按期望态 CAS。

## 3. 运维要点

- **权限变更生效时间**：服务端 ≤30s（缓存）；前端菜单在重新登录或刷新页面后刷新。
- **越权排查**：`operation_audit` 中 `identity.permission.denied` 的 DENY 行——持管理会话反复撞无权接口
  是账号被盗的直接信号；配合 traceId 串联访问日志。
- **回滚**：U71/U72 可逆迁移存在，但回滚前必须先回退应用（登录验证码闸与角色 CRUD 依赖对应表）。
- **集成测试**：`mvn -Pintegration test -pl feige-bootstrap -Dtest=V2AdminRbacVerticalIT,V2AdminRbacE2EIT`
  （需 Docker）；台架以 `feige.v2.identity.captcha-required=false` 显式豁免验证码闸。
