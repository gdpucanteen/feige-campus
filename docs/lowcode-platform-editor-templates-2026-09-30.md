# 低代码编辑器与模板体系（阶段三交付说明）

- **日期**：2026-09-30
- **分支**：`codex/lowcode-platform-foundation`
- **交付物**：`packages/api-contract/src/lowcode/templates.ts`（模板资产）、`apps/admin/src/v2/views/page-editor-v3/`（编辑器核心 + 视图，路由 `/v2/editor-v3`）

## 1. 模板体系（工程手册 §5.2）

| templateKey | 结构 | 关键受控入口 |
|---|---|---|
| `campus-home-v1` | 头部、Banner（swiper-banner）、快捷入口（3 按钮）、活动列表（data-list+绑定）、底部操作 | 内部跳转 / h5 路由 / 分享 / 拨号 / 原生动作 `content:post:create` |
| `activity-detail-v1` | 封面、标题、时间+倒计时、富文本、报名入口、推荐 | `signup-entry`（`activity:signup:join`）、`login-gate` 组件 + login-gate 动作链（登录后继续 track-signup） |
| `product-detail-v1` | 图集、标题卖点、服务承诺、详情、推荐、购买区 | `product-purchase-entry`（`trade:secondhand:order-create`）；价格/库存/支付不进 Schema |

- **版本化快照**：`instantiateTemplate` 深拷贝 + pageKey/标题/路由覆盖，模板后续演进不影响已建页面（契约测试钉住）。
- **模板集自检**：`validateLowcodeTemplates()` 保证三模板同时通过 Schema 校验与注册表交叉校验——从模板实例化即"发布可校验"。

## 2. 编辑器最小闭环（工程手册 §5.1）

| 手册条目 | 本阶段状态 |
|---|---|
| 1 页面树（区域/节点/选中态） | ✅ `nodeSummaries` + 树形选择 |
| 2 组件面板（分类/搜索/端/权限） | ✅ 分类由注册表派生；受控组件显式标注；端过滤（搜索待补） |
| 3 画布（选择/插入/排序/复制/删除/撤销重做/设备预览） | ✅ 选择/插入/上下移/复制/删除/撤销重做（50 步）；拖拽与设备预览不在首期声称范围（§1.2） |
| 4 属性面板（内容/样式/布局/主题/动作/绑定） | ✅ props 全字段由 manifest 派生（文本/数字/布尔/枚举）；样式白名单子集（数字+颜色）；动作/绑定字段只读展示，编辑器表单化在阶段四 |
| 5 页面设置 | ✅ 标题/pageKey/H5+小程序路由 |
| 6 链接配置 | 部分：动作白名单校验已内建（Schema 层）；编辑器专用链接配置 UI 在阶段四 |
| 7 校验面板 | ✅ 错误（Schema+注册表）/降级警告，实时刷新 |
| 8 草稿保存/预览/提交审核 | ✅ 草稿保存复用既有 `POST /api/v2/admin/pages/drafts`（256KB JSON 文本、幂等键、409 冲突提示）；**校验错误阻断保存**；预览双端需阶段六运行时，未声称完成 |
| 9 版本对比/变更记录/恢复草稿 | ❌ 未实现（属阶段五发布体系），如实登记 |

## 3. 安全与一致性设计

- 保存前强制 `validateLowcodePageSchema` + `checkSchemaAgainstRegistry` 零错误；有错误不发请求。
- 组件面板只列注册表组件（含当前端支持过滤），编辑器不存在协议外硬编码组件清单。
- 未实现运行时的组件（布局/数据/业务 23 个）可插入、可配置、可校验——运行时端按 manifest fallback 显式降级（阶段二机制）。
- 服务端存储复用 PageDraft 管道（append-only revision + 乐观锁 + 审计），未新增端点，contract-sync 无新差异。

## 4. 测试与验证

- 契约包：89/89（含模板 9 例：快照隔离、业务入口结构、红线字符串扫描）。
- 编辑器核心：24/24（组合式 13 + 面板 6 + 视图交互 5：模板新建/插入校验/保存/错误阻断/409）。
- `vue-tsc` 类型检查零错误；v2-only 通过。
- 全量测试（覆盖率棘轮 89.5%）与 vite 构建结果见 `audit-evidence/lowcode-phase3-*.txt`。

## 5. 未验证/未完成登记

1. 真实浏览器中的编辑器操作与 H5 预览链路未走通（预览依赖阶段六 v3 运行时页面）；当前证据为 jsdom 交互测试。
2. "提交审核/发布"入口复用既有 page-release 视图，未做端到端发布演练（阶段五）。
3. 属性面板的动作/数据绑定编辑表单、链接配置器在阶段四补齐。
