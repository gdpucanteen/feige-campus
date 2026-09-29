# 低代码组件注册表 v1（阶段二交付说明）

- **日期**：2026-09-30
- **分支**：`codex/lowcode-platform-foundation`
- **权威定义**：`packages/api-contract/src/lowcode/component-registry.ts`
- **运行时节点层**：`apps/mini-program/src/v2/lowcode/render/`
- **测试**：`packages/api-contract/tests/component-registry.spec.ts`（契约侧）、`apps/mini-program/src/v2/lowcode/render/__tests__/`（运行时侧）

## 1. 组件协议（LowcodeComponentManifest）

每个组件登记以下字段（工程手册 §4.1 全覆盖 + §4.3.5 补充）：

| 字段 | 说明 |
|---|---|
| componentType / componentVersion | kebab-case 类型 + semver；版本兼容规则：主版本一致且注册表版本 ≥ 请求版本 |
| displayName / category | basic / layout / data / business 四层 |
| orchestration | `free`（可完全编排）/ `controlled`（受控业务组件）；自检强制 controlled ↔ business 安全级绑定 |
| securityClass | content / navigation / data / business |
| propsSchema / styleSchema | JSON Schema 受限子集；运行时与发布前共用 `validateAgainstLowcodeJsonSchema` 执行 |
| eventSchema | 事件白名单（v1 仅 tap / long-press）；Schema 事件超出白名单发布前阻断 |
| dataBindingSchema? | 声明 fieldMappingTargets 写入面与数据态；未声明组件不接受数据绑定 |
| capabilities / supportedTargets / minRuntimeVersion | 能力标签、目标端、最低运行时 |
| fallback / owner / sizeBudgetKb | 降级声明、负责人、包体预算（KB） |
| deprecation? / migration? | 弃用时间与迁移策略（自检约束格式） |

## 2. 首期注册表（30 个，版本统一 1.0.0）

- **基础展示（9，free）**：container、text、rich-text、image、icon、divider、spacer、badge、button
- **布局（7，free）**：stack、row、grid、card、tabs、collapse、swiper-banner
- **数据（6，free，securityClass=data）**：data-list、data-card、empty-state、loading-state、error-state、load-more
- **业务（8，controlled，securityClass=business）**：activity-entry、activity-countdown、signup-entry、product-info、product-gallery、product-purchase-entry、login-gate、native-order-status

业务组件只暴露注册动作 key（如 `purchaseActionKey`、`signupActionKey`），不暴露支付密钥、订单状态机或任意后端方法（§4.3.7）。

## 3. Schema × 注册表交叉校验（发布前阻断执行器）

`checkSchemaAgainstRegistry(schema)` 产出 `blocking`（阻断发布）与 `advisories`（可见降级）：

| code | 级别 |
|---|---|
| COMPONENT_NOT_REGISTERED / COMPONENT_VERSION_INCOMPATIBLE | 阻断 |
| COMPONENT_PROPS_INVALID / COMPONENT_STYLE_INVALID / EVENT_NOT_ALLOWED | 阻断 |
| COMPONENT_TARGET_UNSUPPORTED（业务组件不支持某端） | 阻断（不允许 fallback 顶替业务入口） |
| COMPONENT_TARGET_FALLBACK（普通组件某端不支持） | advisory（按 manifest fallback 渲染） |
| DATA_BINDING_NOT_ALLOWED / DATA_BINDING_TARGET_INVALID | 阻断 |

## 4. 运行时节点层（双端，阶段二落地范围）

`apps/mini-program/src/v2/lowcode/render/`：

- `tokens.ts` / `normalize-style.ts`：主题 token 解析与样式归一（数字→rpx、percent→%、`token:xxx` 经主题表、border 简写）；token 未定义丢弃属性并产出 issue——失败可见。
- `node-view.ts`：纯函数节点视图——未登记/版本不兼容/props 非法/未实现四类显式状态，由 `IMPLEMENTED_COMPONENT_TYPES` 登记实现状态，不靠运行时猜测。
- `LowcodeNode.vue`：分发器——显式 v-if 组件映射（**红线：任意动态组件名称禁止**）、事件白名单转发、结构性问题即时 `render-issue` 上报、受控 fallback 渲染。
- 已实现组件（7）：text（多行截断）、image（assetId→URL 解析 + 失败占位 + alt）、icon（受限字形表）、badge（五档 tone）、button（按压反馈/禁用态/action 转发，`@tap.stop` 防重复触发）、divider、spacer。
- 双端说明：同一 Taro 工程编译 weapp 与 H5，节点层代码两端共用；平台差异点（`tel:` vs makePhoneCall、分享等）属动作执行层（阶段四）。

## 5. v1 边界（如实登记，不冒充完成）

1. **已注册未实现的 23 个组件**（布局/数据/业务全部 + rich-text）：运行时按 manifest fallback 显式降级并上报，不渲染空白。实现排期：布局/数据组件随页面级渲染器（阶段三/四）、业务组件随三页验证（阶段六）。
2. **v3.0 Schema 节点为叶子节点**（无 children 嵌套）：容器嵌套布局由区域层（region.layout）承担；节点级嵌套需 3.1 schema migration，冻结前不放开。
3. **动作执行器未落地**：button/事件只向上抛 `action`，站内跳转/登录后继续/埋点执行在阶段四实现。
4. **assetId→URL 的对象存储解析器**由宿主页面注入（`resolveAsset`），对象存储域名白名单在发布前校验（阶段四/五）。
5. **真机（weapp）渲染验证**未执行——当前证据为 jsdom 侧双端一致纯函数测试 + weapp 构建通过；真机/弱网证据按手册属阶段六。

## 6. 验证结果

- 契约包测试 80/80（含组件注册表 22 例）；
- 运行时测试 23/23（渲染引擎纯函数 + 分发器挂载）；
- `taro build --type weapp` 编译通过（跨包 TS 源码导入被 webpack 正常处理）；
- 覆盖率棘轮与全量门禁结果见 `audit-evidence/lowcode-phase2-*.txt`。
