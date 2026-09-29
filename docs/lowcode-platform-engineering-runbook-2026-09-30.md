# 飞鸽校园全页面低代码平台工程师执行手册（V2）

- **版本**：1.0
- **日期**：2026-09-30
- **适用仓库**：`C:\Users\Admin\Desktop\feige-campus`
- **执行对象**：产品经理、架构师、后端工程师、管理后台工程师、小程序/H5 工程师、测试/运维工程师
- **审查对象**：完成本手册阶段交付后，由外部审查者复核
- **目标**：在不引入 V1、不破坏现有核心业务的前提下，建立覆盖全部 Taro 小程序/H5 页面的统一可视化配置、组件协议、发布和运行时基础设施，并先用首页、活动页、商品详情页完成真实双端技术验证。

> 本文是执行手册，不是“做一个简单装修页”的建议。工程师必须按阶段交付，不能跳过契约、权限、发布、失败态和真实设备验证。

---

## 0. 最高优先级约束

1. **V2-only**：后端只允许 `server-v2`；客户端新代码只能进入 `apps/mini-program/src/v2/`、`apps/admin/src/v2/`；业务 API 只允许 `/api/v2/**`。
2. **保存不等于上线**：保存生成草稿；预览只对授权用户可见；审核通过后才允许发布；发布生成不可变 `releaseId`。
3. **全页面纳管不等于任意代码注入**：所有页面都要登记、受控渲染、可观测、可回滚；禁止任意 JavaScript、任意 SQL、任意接口调用和任意租户切换。
4. **核心业务必须受控**：支付、库存、订单状态、登录鉴权、聊天、认证、结算等只能通过已注册的原生业务组件暴露能力，不能让 Schema 自由编排其内部状态机。
5. **双端一致、平台差异显式化**：同一业务语义使用统一 Schema；小程序/H5 的能力差异必须在组件协议和兼容性校验中明确，不能靠运行时静默猜测。
6. **租户/学校范围来自可信身份上下文**：不得信任请求体、查询参数或 Schema 中的租户 ID。
7. **失败必须可见**：未知组件、资源失败、版本过期、数据源无权限时必须显示 fallback 并上报，不能静默展示旧内容冒充成功。
8. **当前仓库已有未提交改动**：开始前先记录 `git status --short`；只提交本功能相关文件，不能覆盖或回滚无关改动。

---

## 1. 交付范围与首期成功标准

### 1.1 首期必须完成

- 统一 `Page Schema v3`；
- 组件注册协议、组件版本和双端能力声明；
- 主题 Token、布局/尺寸/颜色/字体/边框/阴影等样式协议；
- 受限动作协议：站内跳转、H5 路由、小程序路由、参数、登录后继续、弹窗、复制、拨号、分享、埋点；
- 数据绑定白名单和字段映射；
- 草稿、预览、审核、定时发布、灰度、正式发布、回滚、归档；
- H5 与小程序运行时拉取、缓存、失效、降级和版本观测；
- 管理后台页面树、画布/属性面板、组件面板、主题面板、链接配置、预览和发布入口的最小闭环；
- 三个真实页面双端验证：
  - 首页：主题、导航、Banner、图标、卡片、按钮、站内跳转、数据绑定；
  - 活动页：固定模板、新建页面、区块编排、列表/倒计时/报名入口；
  - 商品详情页：受控可配置区 + 原生购买能力；支付/库存/订单/鉴权不进入任意 Schema。

### 1.2 首期不允许声称已完成

以下事项除非有真实证据，不得写“已支持”：任意 Taro 页面全部组件自动迁移、已打开页面无刷新重绘、绕过小程序审核的任意代码更新、所有原生交互均可低代码重写、无限制拖拽布局、任意第三方接口绑定、生产级高可用和多活。

### 1.3 验收口径

- 运营人员能从固定模板新建活动页，并编辑文字、图片、图标、颜色、尺寸、间距、按钮和跳转；
- 同一 release 在 H5 和小程序可加载并完成可用交互；
- 发布前非法组件、非法路由、外链、资源域名、数据源、端能力和体积问题会被阻断；
- 发布后 H5 下次请求、小程序启动/回前台/进入页面可获取新版本；
- 回滚到已验证 releaseId 后，两个端均能恢复；
- 商品详情页购买动作真实可点击，但其业务状态由原生业务模块处理；
- 每个阶段均有测试输出、接口样例、截图或录屏、监控字段和回滚说明。

---

## 2. 开始前：基线盘点与冻结规则

### 2.1 工程师任务

1. 创建功能分支，命名建议：`codex/lowcode-platform-foundation` 或团队约定的同等分支。
2. 保存当前工作树证据：

```powershell
git status --short
git branch --show-current
git log -5 --oneline
```

3. 盘点现有页面：
   - `apps/mini-program/src/v2/pages/**`；
   - H5 的 V2 路由/入口；
   - `apps/mini-program/src/v2/pages/editor-preview/**`；
   - 现有 API 契约和服务端 V2 模块。
4. 输出《页面纳管清单》，每个页面必须有：`pageKey`、当前路由、端、页面类型、是否允许全编排、受控区域、原生区域、数据源、负责人、迁移状态。
5. 输出《能力差异矩阵》：H5、小程序、编辑器预览分别支持哪些组件、样式、动作和资源。
6. 评估现有 `BlockRenderer`：可复用的代码、需要替换的接口、缺失的安全校验和测试。

### 2.2 交付物

- `docs/lowcode-platform-page-inventory-2026-09-30.md`；
- `docs/lowcode-platform-capability-matrix-2026-09-30.md`；
- 基线命令输出，放入 `audit-evidence/`，文件名必须带时间戳；
- 不得删除或覆盖现有未提交改动。

### 2.3 阻断条件

页面清单不完整、无法识别现有路由、无法确定 H5 入口、无法区分原生核心区域时，停止进入 Schema 实现，先由 PM/架构师确认。

---

## 3. 阶段一：定义并冻结 Page Schema v3

### 3.1 Schema 必须表达的对象

```text
Application
  └─ Page
      ├─ PageMeta
      ├─ ThemeRef
      ├─ Regions[]
      │   └─ ComponentNode[]
      ├─ Actions[]
      ├─ DataBindings[]
      ├─ Compatibility
      ├─ Fallback
      └─ ReleaseMeta
```

### 3.2 推荐最小结构

```json
{
  "schemaVersion": "3.0",
  "pageKey": "home",
  "releaseId": "rel_20260930_0001",
  "target": ["h5", "mini-program"],
  "pageMeta": {
    "title": "校园首页",
    "route": {"h5": "/home", "miniProgram": "/pages/home/index"},
    "templateKey": "campus-home-v1"
  },
  "themeRef": "theme-campus-default-v1",
  "regions": [
    {
      "id": "hero-region",
      "layout": {"type": "stack", "gap": {"value": 12, "unit": "rpx"}},
      "nodes": [
        {
          "id": "hero-banner",
          "componentType": "image-banner",
          "componentVersion": "1.0.0",
          "props": {"image": {"assetId": "asset_001", "alt": "校园活动"}},
          "style": {"width": "100%", "height": 360, "borderRadius": 16},
          "events": [{"event": "tap", "actionId": "go-activity"}],
          "visibleWhen": null
        }
      ]
    }
  ],
  "actions": [
    {
      "id": "go-activity",
      "actionType": "navigate",
      "config": {
        "target": "internal-page",
        "pageKey": "activity-detail",
        "params": {"activityId": {"type": "literal", "value": "demo-001"}}
      }
    }
  ],
  "dataBindings": [],
  "compatibility": {
    "minRuntimeVersion": "1.0.0",
    "supportedTargets": ["h5", "mini-program"],
    "maxNodes": 300,
    "maxSchemaBytes": 524288
  },
  "fallback": {"mode": "page-safe-fallback", "message": "页面暂时无法加载"},
  "releaseMeta": {"createdBy": "operator", "createdAt": "2026-09-30T00:00:00Z"}
}
```

> 示例只用于说明契约字段。实际字段命名必须以 OpenAPI、TypeScript 生成类型和服务端 DTO 最终冻结版本为准，不能让前后端各自定义一套。

### 3.3 Schema 设计要求

必须支持：

- 页面/区域/组件树；
- 主题引用和 Token 覆盖；
- 尺寸、定位、间距、颜色、字体、边框、圆角、阴影、透明度；
- 图标、图片、文本、按钮、列表、标签、分割线、占位和空态；
- 站内页、小程序路由、H5 路由、参数、外链白名单；
- 登录后继续、条件显示、加载/空/错误态；
- 数据源白名单和字段映射；
- 组件版本、目标端、能力和 fallback；
- `releaseId`、`schemaVersion`、校验结果和审计关联。

禁止出现：`javascript`、任意函数、任意 SQL、任意 URL 接口、任意租户 ID 覆盖、任意 HTML 注入。

### 3.4 Schema 工程步骤

1. 在 `packages/api-contract/` 增加 Schema 的 OpenAPI DTO/JSON Schema 定义；
2. 更新 `packages/api-contract/openapi.yaml`；
3. 运行 `pnpm api:generate`，提交生成的 TypeScript 类型；
4. 在管理后台和运行时共享生成类型；
5. 增加合法、未知字段、非法动作、超限节点、超限体积、非法外链、错误版本的契约测试；
6. 服务端使用 DTO 校验并拒绝未授权字段，不能实体绑定；
7. 将 Schema 示例和字段解释写入 `docs/lowcode-platform-schema-v3.md`；
8. 由 PM、前端、后端和安全负责人签字冻结，冻结后变更必须走 schema migration。

### 3.5 阶段验收

- 同一个合法 Schema 能被编辑器预览、H5 运行时、小程序运行时解析；
- 非法 Schema 在服务端和客户端均能得到明确错误码；
- 生成类型与 OpenAPI 一致；
- 有 schemaVersion 升级和迁移策略；
- 没有任何任意代码执行字段。

---

## 4. 阶段二：组件注册协议与组件库

### 4.1 组件协议最小字段

每个组件必须注册：

```ts
interface LowcodeComponentManifest {
  componentType: string
  componentVersion: string
  displayName: string
  category: string
  propsSchema: JsonSchema
  styleSchema: JsonSchema
  eventSchema: EventSchema[]
  dataBindingSchema?: DataBindingSchema
  capabilities: string[]
  supportedTargets: ('h5' | 'mini-program')[]
  minRuntimeVersion: string
  fallback: FallbackSpec
  securityClass: 'content' | 'navigation' | 'data' | 'business'
  deprecation?: { deprecatedAt: string; replacement?: string }
  migration?: { from: string; to: string; strategy: string }
}
```

### 4.2 首期组件分层

**基础展示组件**：Container、Text、RichText（纯文本/受限 Markdown，不允许原始 HTML）、Image、Icon、Divider、Spacer、Badge、Button。

**布局组件**：Stack、Row、Grid、Card、Tabs、Collapse、Swiper/Banner。

**数据组件**：DataList、DataCard、EmptyState、LoadingState、ErrorState、Pagination/LoadMore。

**业务注册组件**：ActivityEntry、ActivityCountdown、SignupEntry、ProductInfo、ProductGallery、ProductPurchaseEntry、LoginGate、NativeOrderStatus。

组件库必须标注哪些组件“可完全编排”，哪些是“受控业务组件”。

### 4.3 组件实现步骤

1. 在共享契约目录维护 manifest 和组件类型；
2. 编辑器根据 manifest 自动生成组件面板和属性面板，不允许写一套脱离协议的硬编码属性；
3. H5 和小程序各实现同一 manifest 的适配器；
4. 每个组件实现 props 校验、样式归一化、事件白名单、数据错误态和 fallback；
5. 组件注册表必须记录版本、兼容端、包体预算、负责人和弃用时间；
6. 每个组件至少有：单位转换、主题 Token、无障碍语义、点击反馈、加载/空/错误态、埋点字段；
7. 业务组件不得直接暴露支付密钥、订单内部状态机或任意后端方法。

### 4.4 首期必须覆盖的可配置项

- 文本：内容、字号、字重、颜色、行高、对齐、截断；
- 图片：资源、裁剪、比例、圆角、懒加载、alt；
- 图标：图标 key、颜色、大小、点击动作；
- 按钮：文字、尺寸、颜色、圆角、禁用态、点击动作；
- 布局：宽高、内外边距、gap、方向、对齐、背景、边框、阴影；
- 主题：主色、辅助色、背景、文本、成功/警告/错误色、字体和圆角 token；
- 列表：数据源、字段映射、空态、加载态、错误态、分页/加载更多；
- 导航：站内页面、小程序路由、H5 路由、参数和登录后继续；
- 资源：对象存储 assetId、尺寸、格式、域名白名单和失败占位。

### 4.5 阶段验收

- 编辑器可从注册表发现组件，不依赖页面内手写清单；
- H5/小程序同一 Schema 渲染出语义一致的组件；
- 未支持端会在发布前阻断或使用声明的 fallback；
- 组件版本升级有迁移测试；
- 每个组件有单元测试和至少一个双端契约测试。

---

## 5. 阶段三：编辑器与模板体系

### 5.1 编辑器最小闭环

1. 页面树：页面、区域、组件层级和选中态；
2. 组件面板：分类、搜索、支持端、业务权限；
3. 画布：选择、插入、排序、复制、删除、撤销/重做、设备预览；
4. 属性面板：内容、样式、布局、主题、动作、数据绑定；
5. 页面设置：标题、路由、模板、主题、权限和 SEO/H5 元信息；
6. 链接配置：站内页面、小程序路由、H5 路由、参数、登录后继续、外链白名单；
7. 校验面板：错误、警告、受影响端、修复建议；
8. 草稿保存、预览、提交审核和发布入口；
9. 版本对比、变更记录和恢复草稿。

### 5.2 新建页面固定模板

新建页面必须选择模板，不允许创建空白且不可控的未知结构。首期至少：

- `campus-home-v1`：头部、Banner、快捷入口、列表、推荐区、底部导航；
- `activity-detail-v1`：封面、标题、时间、富文本、报名入口、推荐活动；
- `product-detail-v1`：图集、标题、价格展示、卖点、详情、推荐区、原生购买入口。

模板本身是版本化资产；新页面复制模板快照，不会随模板后续修改而隐式改变。

### 5.3 阶段验收

运营人员不改代码即可：新建页面、改主题、改颜色/尺寸/间距、替换图标和图片、配置按钮跳转、预览双端并提交审核。

---

## 6. 阶段四：数据绑定、动作和路由安全

### 6.1 动作白名单

首期允许：

- `navigate`：内部 pageKey 或已登记路由；
- `login-gate`：未登录时进入登录，完成后继续；
- `open-modal`；
- `copy-text`；
- `call-phone`（需权限和明确提示）；
- `share`（按端能力）；
- `track-event`；
- `native-business-action`（只能引用注册动作）。

首期禁止：任意脚本、任意接口、任意 SQL、任意动态组件名称、任意外部页面注入。

### 6.2 数据源白名单

每个数据源登记：`sourceId`、返回 DTO、字段白名单、权限、分页、缓存、脱敏等级、支持端和失败态。Schema 只能绑定登记后的 `sourceId` 和字段路径，不能写 URL。

### 6.3 路由校验

发布前必须检查：

- pageKey 存在且对当前租户/学校可见；
- H5 与小程序路由均为登记路由；
- 参数类型、长度和允许字段正确；
- 外链域名在平台白名单；
- 不能通过参数切换 tenant/school scope；
- 登录后继续链路不会形成开放重定向。

### 6.4 阶段验收

用恶意测试用例验证：`javascript:`、未知 pageKey、开放重定向、未授权 sourceId、越权学校、非法字段、超长参数均被拒绝，并有审计记录。

---

## 7. 阶段五：发布、灰度、回滚和缓存

### 7.1 状态机

```text
draft → preview → review → approved → scheduled/gray → published
published → rolled_back
任意未发布版本 → archived
```

发布操作必须幂等；同一草稿重复提交不能产生不可追踪的多个有效 release。

### 7.2 服务端发布流程

1. 校验调用人角色和 tenant/school scope；
2. 校验 Schema、组件、动作、路由、数据源、资源、主题和兼容性；
3. 生成校验报告；
4. 保存不可变版本并生成 `releaseId`；
5. 审核通过后按立即/定时/灰度规则激活；
6. 写审计日志；
7. 发布版本索引和缓存失效事件；
8. H5/小程序运行时按版本拉取；
9. 失败时切回最近一次健康 releaseId，并上报错误。

### 7.3 必须提供的 API（最终以 OpenAPI 冻结）

```text
POST   /api/v2/lowcode/pages
GET    /api/v2/lowcode/pages/{pageKey}
PUT    /api/v2/lowcode/pages/{pageKey}/draft
POST   /api/v2/lowcode/pages/{pageKey}/preview
POST   /api/v2/lowcode/pages/{pageKey}/submit-review
POST   /api/v2/lowcode/pages/{pageKey}/publish
POST   /api/v2/lowcode/pages/{pageKey}/rollback
GET    /api/v2/lowcode/pages/{pageKey}/runtime
GET    /api/v2/lowcode/components
GET    /api/v2/lowcode/themes
GET    /api/v2/lowcode/releases/{releaseId}
```

接口必须使用 DTO、幂等键、乐观锁/版本号、权限校验和统一错误码。发布接口不能接受客户端传入的 tenant/school scope 作为可信依据。

### 7.4 缓存与实时更新口径

- H5：启动和页面进入时读取版本；必要时主动刷新；
- 小程序：启动、后台回前台和页面进入时检查版本；
- 网络失败：使用最近一次**已验证有效**版本；首次加载失败显示安全兜底；
- “实时更新”定义为：发布后秒级到分钟级，在下一次请求/页面进入/生命周期检查时可见；不承诺已打开页面强制无刷新重绘；
- 缓存 key 必须包含 `tenant/school/pageKey/target/releaseId`，但 scope 由服务端身份上下文决定。

### 7.5 阶段验收

- 可创建草稿、预览、审核、发布、灰度、回滚；
- 发布失败不改变当前线上版本；
- 重复发布有幂等结果；
- H5 和小程序均能获得 releaseId；
- 可证明缓存失效和回滚生效；
- 审计日志可定位操作者、页面、版本、结果和错误码。

---

## 8. 阶段六：三个真实页面技术验证

### 8.1 首页

**验证内容**：主题 Token、Banner、图标、快捷入口、卡片、列表、按钮、页面跳转、数据绑定、空/错/加载态。

**真实操作**：
1. 新建首页模板；
2. 改主色、背景色、按钮圆角和 Banner 高度；
3. 替换一个图标和图片；
4. 将快捷入口跳转到活动页；
5. 绑定一个白名单列表数据源；
6. 发布到测试租户；
7. 在 H5 和真机小程序点击验证。

### 8.2 活动页

**验证内容**：固定模板、可排序区块、活动时间、倒计时、报名入口、登录后继续、列表/空态、模板快照。

**真实操作**：
1. 从活动模板新建页面；
2. 调整封面、标题、时间、内容块和报名按钮样式；
3. 配置报名动作；
4. 未登录点击，完成登录后继续；
5. 验证过期、加载失败和无活动数据状态；
6. 发布、回滚并再次验证双端。

### 8.3 商品详情页

**可配置**：图集、标题、卖点、详情、推荐商品、主题、间距、按钮展示和入口。

**不可任意编排**：库存、价格最终一致性、支付、订单创建、订单状态、鉴权、风控。

**真实操作**：
1. 从商品详情模板新建页面；
2. 修改图集顺序、标题样式、卖点卡片和推荐区；
3. 点击原生购买入口；
4. 验证未登录、库存不足、下单失败和订单状态跳转；
5. 证明装修发布不会伪造支付成功或订单状态；
6. 验证回滚后购买入口仍可用。

### 8.4 三页统一验收矩阵

| 项目 | H5 | 小程序 | 证据 |
|---|---:|---:|---|
| Schema 拉取与校验 | 通过 | 通过 | 请求/日志 |
| 主题与样式 | 通过 | 通过 | 前后截图 |
| 组件渲染 | 通过 | 通过 | 录屏/快照 |
| 站内跳转 | 通过 | 通过 | 点击录屏 |
| 数据绑定 | 通过 | 通过 | 脱敏响应 |
| 加载/空/错误态 | 通过 | 通过 | 三态截图 |
| 发布后新版本可见 | 通过 | 通过 | releaseId |
| 回滚 | 通过 | 通过 | 前后版本日志 |
| 越权/恶意配置拦截 | 通过 | 通过 | 安全测试输出 |
| 性能预算 | 通过 | 通过 | Lighthouse/真机数据 |

---

## 9. 阶段七：全页面迁移计划

三个页面通过后，不能直接宣称“全部页面完成”。按风险分批迁移：

### 批次 A：低风险全编排页

首页、频道、专题、活动、公告、内容聚合、帮助/说明页。

### 批次 B：受控业务页

商品详情、个人中心、收藏、反馈、报名、发布信息等。配置区域与原生动作边界必须写入页面清单。

### 批次 C：原生核心页

登录、身份认证、聊天、支付、订单、结算等。先接入页面登记、主题、入口和受控插槽，再逐步开放安全配置，不进行任意逻辑编排。

每批次完成后必须有：迁移清单、页面负责人、兼容性结果、真机结果、灰度结果、回滚结果和遗留问题。

---

## 10. 测试与质量门禁

### 10.1 必须测试

- Schema JSON/契约测试；
- 组件 manifest、版本迁移和 fallback 测试；
- 编辑器撤销/重做、保存并发和草稿恢复；
- 服务端权限、租户隔离、幂等、乐观锁和审计；
- 发布失败不切线上、灰度停止、回滚；
- H5/小程序双端渲染与动作契约；
- 真实设备、弱网、断网、缓存过期、后台回前台；
- 恶意 Schema、外链、资源域名、开放重定向、任意代码注入；
- 节点数、Schema 字节、首屏性能、包体和分包。

### 10.2 每阶段必须运行

```powershell
pnpm api:generate
pnpm type-check
pnpm test
pnpm build
node scripts/v2/assert-v2-only.mjs
node scripts/v2/check-schema-catalog.mjs
node scripts/v2/check-contract-sync.mjs
node scripts/v2/check-v2-migrations.mjs
node scripts/v2/check-baseline-table.mjs
node scripts/v2/check-ledger-intact.mjs
node scripts/v2/check-metric-emission.mjs
node scripts/v2/check-metrics-contract.mjs
node scripts/v2/check-gate-runtime.mjs --json
```

后端涉及变更时，在 `server-v2/` 运行：

```powershell
mvn -B -ntp clean test
mvn -B -ntp -Pintegration test
mvn -B -ntp -Pci verify -DskipTests
```

如果 Docker、真实对象存储、真实通知/支付回调或目标集群未验证，交付报告必须明确写“未验证”，不能用单元测试代替。

---

## 11. 工程师提交标准

每个阶段提交以下内容：

1. 变更文件清单；
2. 设计决策和未决问题；
3. API/OpenAPI 变化；
4. 数据库迁移与 rollback（如有）；
5. 测试命令及完整结果；
6. 真实设备/浏览器/弱网证据；
7. 发布、灰度、回滚演练证据；
8. 观测字段、错误码、告警；
9. 未验证项和风险；
10. 下一阶段入口条件。

禁止只提交“代码已完成”“测试通过”而不提供输出和证据。

---

## 12. 交给审查者的材料清单

工程师完成后，请一次性提供：

- 分支名和 commit 列表；
- `git diff --stat`；
- Schema v3 文档和实际样例；
- OpenAPI diff、生成类型和契约测试结果；
- 组件注册表及组件双端实现清单；
- 发布状态机、API、数据库迁移、审计和回滚证据；
- 三个页面 H5/小程序录屏或截图；
- 发布前失败用例和安全测试输出；
- 性能、弱网、缓存、真机数据；
- 未验证项、已知缺陷和后续计划。

审查者将按“契约正确性、双端一致性、权限安全、发布可逆性、真实可用性、性能与可观测性、V2 边界”逐项检查。

---

## 13. 明确的完成定义

只有同时满足以下条件，才允许说“首期技术验证完成”：

- Schema、组件协议、发布体系均已冻结并有版本迁移策略；
- 三个真实页面在 H5 和小程序均可加载、点击、跳转和展示失败态；
- 发布、审核、灰度、回滚和缓存更新均有实际演练证据；
- 商品页原生购买流程未被低代码越权替代；
- V2 门禁、契约、类型、测试和构建结果真实通过；
- 所有未实测的 staging/生产能力明确登记；
- 所有变更均未引入 V1 路由、双写或旧部署链路。

### 结论

工程师应先完成第 2～8 节，再根据第 9 节扩大到全部 Taro 页面。目标可以一步到位设计，但实施必须按可回滚、可验收阶段推进。完成后将本手册第 12 节材料交给审查者，不接受仅凭口头承诺验收。
