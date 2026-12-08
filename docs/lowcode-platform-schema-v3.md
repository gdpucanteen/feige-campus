# Page Schema v3 规范与字段解释（低代码平台 · 阶段一冻结件）

- **日期**：2026-09-30
- **状态**：v1 冻结候选（schemaVersion = `3.0`），待 PM/前端/后端/安全签字（见 §7）
- **权威定义**：`packages/api-contract/openapi.yaml` 中 `Lowcode*` 系列 schema（结构）与 `packages/api-contract/src/lowcode/page-schema-v3.ts`（可执行校验器，语义）
- **生成类型**：`packages/api-contract/generated/typescript/schema.d.ts` → `components['schemas']['LowcodePageSchemaV3']`
- **同步守卫**：`packages/api-contract/tests/page-schema-v3.spec.ts`（含 openapi 与校验器一致性断言）

> 手册 §3.2 的示例仅用于说明字段意图；本文与 OpenAPI 为最终命名权威。与示例的一处命名差异：`compatibility.minRuntimeVersion` → `minSupportedVersion`（避免与时间字段启发式门禁冲突，语义不变）。

## 1. 结构总览

```text
LowcodePageSchemaV3
  ├─ schemaVersion: "3.0"            解析器选择；升级必须走 migration
  ├─ pageKey: kebab-case             页面唯一键（同租户唯一，服务端校验）
  ├─ releaseId?: rel_xxx             发布后由服务端生成；草稿中不填
  ├─ target: ("h5"|"mini-program")[] 目标端，非空、去重
  ├─ pageMeta
  │    ├─ title（1..60）
  │    ├─ route { h5?, miniProgram? }  / 开头登记路径；target 声明的端必须给路由
  │    └─ templateKey?               模板快照来源
  ├─ themeRef?: theme-xxx            主题资产引用
  ├─ regions[1..30]
  │    ├─ id, layout? {type: stack|row|grid, gap?, columns?}
  │    └─ nodes[≤100]                单页节点总数 ≤ compatibility.maxNodes（默认 300，硬上限 1000）
  │         ├─ id / componentType / componentVersion(semver)
  │         ├─ props?（≤32 字段；由组件 manifest propsSchema 发布前校验）
  │         ├─ style?（LowcodeStyle）
  │         ├─ events?[≤8] {event: tap|long-press, actionId}
  │         └─ visibleWhen?: LowcodeCondition | null
  ├─ actions?[≤64]                   动作白名单，见 §3
  ├─ dataBindings?[≤32]              数据绑定白名单，见 §4
  ├─ compatibility { minSupportedVersion, supportedTargets, maxNodes?, maxSchemaBytes? }
  ├─ fallback { mode, message? }     失败必须可见
  └─ releaseMeta? { createdBy?, createdAt? }
```

## 2. 样式协议（LowcodeStyle）

| 字段 | 约束 |
|---|---|
| width / height | 数字（rpx）或受限字符串（`100%` 等；字符集 `a-zA-Z0-9 .%_-`，杜绝 `url()`/`calc()`） |
| padding / margin | `{value: number, unit: rpx\|px\|percent}` |
| backgroundColor / color / borderColor | `#RGB` / `#RRGGBB` / `#RRGGBBAA` / `token:xxx`（主题 token 引用） |
| fontSize | 8~96；fontWeight：normal/bold；textAlign：left/center/right |
| borderRadius 0~200 / borderWidth 0~20 / opacity 0~1 | 数字 |
| boxShadow | 受限字符集字符串（禁函数与协议） |
| overflow | visible/hidden |

任何位置出现的字符串都会被深扫：`javascript:`、`vbscript:`、`data:text/html`、`<script` 一律拒绝（`DANGEROUS_CONTENT`）——props 等开放字段也不例外。

**rpx 的运行时口径（2026-11-29）**：协议里的数字仍按 rpx 语义书写，但渲染端不能把裸 `N rpx` 写进动态 `style`——WXSS 认 rpx，H5/WebView 的 style 属性不认，整条声明会被判无效。节点级动态长度在 weapp 继续输出原生 `N rpx`，在 H5 输出 `calc(N * var(--feige-rpx))`，字号再乘 `var(--feige-font-scale, 1)`；weapp 的 `--feige-rpx` 兜底为 `1rpx`，H5 由 `theme.ts` 写成 `100vw / 750`。作者手写的 `boxShadow`/自定义字符串仍按字符串透传，不在该折算范围内。

## 3. 动作白名单（封闭，永不包含任意代码/接口/SQL）

| actionType | 必填 config | 允许 config | 备注 |
|---|---|---|---|
| navigate | target | target+对应字段+params | `internal-page`→pageKey；`mini-program-route`/`h5-route`→route；`external-link`→externalUrl（https，域名白名单发布前校验） |
| login-gate | continueActionId | — | 引用必须存在且不得链接到另一个 login-gate |
| open-modal | — | title, content | — |
| copy-text | text | — | — |
| call-phone | phoneNumber | — | `^[0-9+()-]{5,20}$`；运行时需权限提示 |
| share | — | title | 按端能力（weapp onShareAppMessage / H5 navigator.share） |
| track-event | eventKey | eventKey, params | 埋点字段统一 |
| native-business-action | nativeActionKey | — | 形如 `trade:secondhand:order-create`；注册表核对在发布前 |

config 字段白名单封闭；每个类型禁用的字段（如 internal-page 携带 route）会被拒绝。params：≤16 个，v3.0 仅 `literal` 字符串值；参数名禁止 `tenantId/schoolId/school_id/targetSchoolId`（租户上下文只能来自服务端身份）。

## 4. 数据绑定白名单

```json
{ "sourceId": "ds-activity-list", "targetNodeId": "activity-list-node",
  "fieldMapping": [{ "from": "items", "to": "props.items" }] }
```

- `sourceId` 形如 `ds-xxx`；**Schema 不允许出现 URL**。sourceId 是否已登记、字段是否在白名单、权限/脱敏/分页/缓存由数据源登记项（阶段四）在发布前校验。
- `targetNodeId` 必须是本页存在的节点 id；`fieldMapping` ≤16 条，from/to 均为受限字段路径。

## 5. 错误码目录（校验器稳定输出）

| code | 含义 |
|---|---|
| SCHEMA_VERSION_UNSUPPORTED | 版本不在 `LOWCODE_SCHEMA_VERSIONS` 内 |
| ROOT_NOT_OBJECT / ROOT_NOT_SERIALIZABLE | 根结构/序列化失败 |
| UNKNOWN_FIELD | 白名单外字段（含嵌套，报告精确路径） |
| MISSING_REQUIRED_FIELD | 必填缺失 |
| PAGE_KEY_INVALID / RELEASE_ID_INVALID / THEME_REF_INVALID | 键形态 |
| TARGET_INVALID / ROUTE_INVALID | 目标端与路由（路由拒绝查询串、协议） |
| REGION_LIMIT_EXCEEDED / NODE_LIMIT_EXCEEDED | 区域/节点超限 |
| NODE_STRUCTURE_INVALID / COMPONENT_TYPE_INVALID / COMPONENT_VERSION_INVALID / ID_DUPLICATED | 节点结构 |
| STYLE_INVALID | 样式越界（颜色格式、数值范围、字符集） |
| CONDITION_INVALID | visibleWhen 条件非法 |
| EVENT_ACTION_UNKNOWN | 事件引用未定义动作 |
| ACTION_TYPE_FORBIDDEN / ACTION_CONFIG_INVALID | 动作白名单/配置 |
| EXTERNAL_LINK_FORBIDDEN | 外链非 https 或形态非法 |
| FORBIDDEN_PARAM_FIELD | 参数触碰租户上下文字段 |
| DATA_SOURCE_INVALID / DATA_BINDING_TARGET_UNKNOWN | 数据绑定 |
| COMPATIBILITY_INVALID / FALLBACK_INVALID | 兼容性与 fallback |
| SCHEMA_BYTES_EXCEEDED | 序列化字节超 `compatibility.maxSchemaBytes`（≤512KB，与 PageDraft 存储对齐） |
| DANGEROUS_CONTENT | 危险协议/脚本注入 |

## 6. 版本与迁移策略

1. `3.0` 为首期冻结版本；`LOWCODE_SCHEMA_VERSIONS` 是兼容解析器封闭清单。
2. 向后兼容的新增（新组件类型在注册表登记、新 actionType、新可选字段）：`3.1`，运行时按"未知字段拒绝"校验的旧解析器不会误读新版本——旧运行时遇到不认识的 `schemaVersion` 必须走 fallback 并上报，**不得静默按旧语义渲染**。
3. 破坏性变更（改义、删字段）：`4.0`，必须提供注册在代码中的 migration 函数 + 契约迁移测试。
4. 每次冻结变更必须同步：openapi.yaml、校验器、`tests/page-schema-v3.spec.ts` 同步用例、本文档。

## 7. 冻结签字

| 角色 | 状态 |
|---|---|
| PM | 待签 |
| 前端负责人 | 待签 |
| 后端负责人 | 待签 |
| 安全负责人 | 待签 |

## 8. 完整示例（同 `tests/page-schema-v3.spec.ts` baseSchema）

```json
{
  "schemaVersion": "3.0",
  "pageKey": "home",
  "target": ["h5", "mini-program"],
  "pageMeta": {
    "title": "校园首页",
    "route": { "h5": "/home", "miniProgram": "/v2/pages/home/index" },
    "templateKey": "campus-home-v1"
  },
  "themeRef": "theme-campus-default-v1",
  "regions": [{
    "id": "hero-region",
    "layout": { "type": "stack", "gap": { "value": 12, "unit": "rpx" } },
    "nodes": [{
      "id": "hero-banner",
      "componentType": "image-banner",
      "componentVersion": "1.0.0",
      "props": { "image": { "assetId": "asset_001", "alt": "校园活动" } },
      "style": { "width": "100%", "height": 360, "borderRadius": 16 },
      "events": [{ "event": "tap", "actionId": "go-activity" }],
      "visibleWhen": null
    }]
  }],
  "actions": [{
    "id": "go-activity",
    "actionType": "navigate",
    "config": {
      "target": "internal-page",
      "pageKey": "activity-detail",
      "params": { "activityId": { "type": "literal", "value": "demo-001" } }
    }
  }],
  "dataBindings": [{
    "sourceId": "ds-activity-list",
    "targetNodeId": "hero-banner",
    "fieldMapping": [{ "from": "items", "to": "props.items" }]
  }],
  "compatibility": {
    "minSupportedVersion": "1.0.0",
    "supportedTargets": ["h5", "mini-program"],
    "maxNodes": 300,
    "maxSchemaBytes": 524288
  },
  "fallback": { "mode": "page-safe-fallback", "message": "页面暂时无法加载" },
  "releaseMeta": { "createdBy": "operator", "createdAt": "2026-09-30T00:00:00Z" }
}
```
