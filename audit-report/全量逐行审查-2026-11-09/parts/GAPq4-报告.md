# GAPq4 补缺审查报告（PC 后台侧 149 文件 / 14,652 行）

- 审查人：GAP@wave1
- 日期：2026-11-09
- 范围：inventory GAPq4.txt 全量 149 文件，从 start+1 逐行读到末行
- 只读：是；抽样：否；git：否

## 一、范围与完成度

| 模块 | 文件数 | 缺口行数 | 完成 |
|------|--------|----------|------|
| mini-program services/api | 25 | ~4,200 | 逐行读完 |
| mini-program shared | 42 | ~3,800 | 逐行读完 |
| mini-program stores | 7 | ~900 | 逐行读完 |
| admin views | 57 | ~5,000 | 逐行读完（多文件 start=总行数，无缺口） |
| admin-sys+shell | 15 | ~1,800 | 逐行读完（start=1，从第 2 行读到末行） |
| **合计** | **149** | **~14,652** | **全部读完** |

## 二、审查结论

### 整体评价

本批次覆盖的前端代码（小程序 v2 API 层、shared 工具、stores、admin 后台视图、layout/router/test 基础设施）工程质量整体较高：

1. **API 层一致性**：所有金额字段使用 `*Minor` 命名（long 分单位），状态变更/写操作统一传 `skipRetry: true`，路径参数统一走 `seg()` 编码，与后端 Money 值对象和契约 DTO 对齐。
2. **测试覆盖**：每个 API 模块、shared 工具函数、admin 视图都有对应 `.spec.ts`，测试钉在契约事实上（筛选服务端化、金额单位、幂等、权限门、失败态），非"打桩即过"。
3. **安全边界**：
   - 租户上下文只从签名态读取，页面不传 schoolId/tenantId（layout/index.vue L94-95 注释明确）。
   - 错误上报页只展示 stack_summary 截断列与 user_id_masked，不下发全量堆栈/原始账号（monitoring/errors/index.vue L90-93）。
   - 通知渠道配置页对 routeTemplate 做占位符 `{`/`}` 拦截（notification-channels/index.vue L268），防止 `{id}` 渲染成空串生成坏链接。
   - 切校走 switchSchool 重签令牌后整页 reload，客户端 assertNoTenantField 拒绝请求体带租户 ID。
4. **i18n 全覆盖**：admin 侧所有文案走 `t()`，词表外的枚举值原样回显（不兜底成"系统"），菜单 i18nKey 缺译时回退中文 title。
5. **失败态诚实**：unreadCount 信封没带时保留上一次读数而不伪造成 0；广告位队列行缺列时动态隐藏列而不把空列当"素材为空"；通知摘要没下发时如实显示"未下发"。

### 未发现 P0/P1 问题

本批次未发现可导致资金错误、越权读写、XSS、数据丢失或崩溃的硬缺陷。

## 三、发现清单（均为 P3 观察项）

详见 `GAPq4-findings.csv`。共 3 条观察项：

1. **P3-01** `frontend-helpers.ts` L178-187：`setupNetworkMonitor` 注册 window offline/online 监听但不返回取消函数，重复调用会叠加监听。
2. **P3-02** `mount-helper.ts` L66-71：ElTable/ElTableColumn 测试桩使用合成行（`amount: 100` 裸数字 vs `amountMinor: 0`），与真实契约行形状不一致；notification-channels 等页已用自定义桩规避，但通用桩仍可能误导。
3. **P3-03** `layout/index.vue` L267-268：`reloadPerms()` 在 onMounted 和每次 route.path 变化时都调用，路由频繁切换时会产生权限列表重复拉取（虽有缓存，仍可优化为按权限缓存失效）。

## 四、回读抽样（3 条）

| # | 位置 | 回读内容 | 判定 |
|---|------|----------|------|
| 1 | `notification-channels/index.vue` L268 | `if (form.value.routeTemplate.includes('{') \|\| ...includes('}'))` 占位符拦截 | 确认存在，与服务端 enforceNoPlaceholder 同口径 |
| 2 | `frontend-helpers.ts` L178-187 | `setupNetworkMonitor` 两个 addEventListener 无返回清理 | 确认存在，无 off 取消 |
| 3 | `monitoring/errors/index.vue` L90-93 | 注释"只展示 stack_summary 截断列与 user_id_masked，不回全量堆栈/原始账号" | 确认安全边界注释与模板一致（L53-63 expand 区只渲染 stackSummary） |

## 五、未验证项声明

- 本批次为纯前端代码逐行审查，未运行测试、未启动应用、未连后端。
- 金额字段 `*Minor` 命名一致性为代码审查结论，未与后端 jOOQ 生成类型做编译期比对。
- i18n key 存在性由 `te()` 回退逻辑保证，未逐一核对 zh-CN/admin.json 键集完整性。
