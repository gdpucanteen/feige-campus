# F5-admin-sys-3 交互元素清单（逐页逐按钮）

> 范围：apps/admin/src/v2（外壳+11 个页面+shared）。判读基于本轮逐行读码；异常态列已对照 `useCursorList`/`useExportJob`/`errors.ts`。
> 说明：路由守卫、动态菜单、角色映射、401/403 跳转逻辑**不在本切片文件内**（位于 src/router、src/stores、layout），本切片只能看到这些页面的消费端，故不在这里判。

### users/index.vue（2047 行，约 30 个交互元素）
| # | 元素 | 位置 | 预期行为 | 实现位置 | 实际行为 | 异常态 | finding |
|---|------|------|---------|---------|---------|--------|---------|
| 1 | 关键字输入 | 顶部栏 | 本地筛选已加载行 | users:7,869-873 | 本地筛选，localNote 如实提示 | 空=不过滤 | 无 |
| 2 | 认证状态下拉 | 顶部栏 | 服务端筛选重拉 | users:9-16,887 | watch 触发 reload | 空=全部 | 无 |
| 3 | 账号状态下拉/注册日期 | 顶部栏 | 本地谓词+查询串双发 | users:19-35,874-880 | 服务端未补列前只筛已加载行 | localNote 提示 | 无 |
| 4 | 刷新/导出全量/导出记录 | 顶部栏 | 重拉/异步导出/抽屉 | users:36-38,837-842 | excel.busy 防重 | 导出走 useExportJob | F5-P2-002 |
| 5 | 禁用/启用按钮 | 行内 | 弹理由+OTP 确认 | users:99-105,948-1004 | 本人禁用、DELETED 拦截 | reason 2-500 校验 | 无 |
| 6 | 指派角色按钮 | 行内 | canAssignRoles 才显 | users:107-115 | v-if 权限控制 | 服务端防提权 | 见§9 |
| 7 | 授予/回收版主 | 行内 | platformOnly 授予才锁 | users:116-127,795-799 | GRANT 锁校级管理员 | 回收不锁(注释说明) | 无 |
| 8 | 重置密码(禁用) | 行内 | SMS 未接线时禁用 | users:806-808 | UNSUPPORTED 渲染禁用+notice | fail-closed 503 | 无 |
| 9 | 禁言/拉黑对话框 | 档案抽屉 | 时长(MUTE only)+理由+OTP | users:200-221,1097-1133 | MUTE 带 durationMinutes；UNMUTE/拉黑不带 | reason 2-500 | 无 |
| 10 | 手动认证对话框 | 档案 | 学号≥4+理由≥2+OTP | users:225-246,1155-1188 | 仅校级/平台管理员入口显 | 409/403 如实提示 | 无 |
| 11 | DM 治理 tab | 档案 | 理由≥2 才解锁，ID 只显前8位 | users:573-608,588,620 | canViewDm 控 tab | 未解锁无正文 | 无 |
| 12 | 行为时间线 6 tab | 档案 | 切 tab 懒拉 | users:407-609 | 各自 loading/error/empty | 失败就地提示 | 无 |

小结：users 页 30 个元素，权限显隐/OTP/本人拦截/理由校验齐备，0 个明确缺陷；唯一待确认项是角色指派是否要第二因子（§9）。

### roles/index.vue（645 行，12 个交互元素）
| # | 元素 | 位置 | 预期 | 实现 | 实际 | 异常态 | finding |
|---|------|------|------|------|------|--------|---------|
| 1 | 新建角色 | 头部 | canManageRoles 才显 | roles:9-14,341 | v-if 权限 | 未加载 fail-open | F5-P3-005 |
| 2 | 编辑/停用/删除 | 行内 | 仅自定义+canManageRoles | roles:95-115 | 内置只读 | 删除有 confirm+409 引导 | 无 |
| 3 | 编辑器权限勾选树 | 对话框 | name≥2+至少1键 | roles:148-209,508-537 | saving 防连点 | 403 点名越界键 | 见§9 |
| 4 | 停用确认 | toggleStatus | 停用二次确认 | roles:396-405 | 仅禁用要确认 | 409/403 如实 | 无 |
| 5 | 成员列表/移除指派 | 成员对话框 | 游标翻页 | roles:441-456,472-487 | confirm 后 assignAccountRole(roleId:null) | busy 守卫 | 无 |

小结：12 个元素，CRUD 与权限树闭环；待确认=角色写是否要求第二因子（§9）。

### push/index.vue（326 行，8 个交互元素）
| # | 元素 | 位置 | 预期 | 实现 | 实际 | 异常态 | finding |
|---|------|------|------|------|------|--------|---------|
| 1 | 标题/正文输入 | 表单 | 必填+长度限制 | push:17-29 | validate 校验 | 空拦截 | 无 |
| 2 | 目标范围 ALL/SCHOOLS/TIER | 表单 | 条件显隐 | push:30-46 | SCHOOLS 需校ID，TIER 需勾选项 | 空拦截 | F5-P3-006 |
| 3 | 预览 | 按钮 | dryRun 估人数 | push:48,179-195 | previewing 防重 | 失败红条 | F5-P3-004 |
| 4 | 立即发送 | 按钮 | 确认人数→发 | push:49,197-221 | ElMessageBox 确认 | sending 防连点 | F5-P2-001 |
| 5 | 历史列表 | 卡片 | 列表+状态/送达统计 | push:78-119,287-300 | 无游标 | 错误条+重试 | F5-P3-003 |

小结：8 个元素，广播全量发送前端无权限/二次因子门禁是本切片最该补的动作级闸。

### security/index.vue（674 行，自助页，10 个元素）
改密(8-72 位+确认一致)、TOTP 注册(需当前密码)、安全问题、会话列表/吊销(当前会话警示)。均为本人自助，服务端裁决；异常态按 code 呈现。无缺陷。

### security/policy/index.vue（517 行，6 个元素）
高风险安全策略保存统一收集 MFA code 字段(133-135 同页复用)，IP 白名单增删带 OTP。fail-closed。无缺陷。

### verification-review/index.vue（629 行，10 个元素）
通过/驳回/撤销三动作：expectedVersion 乐观锁(fail-closed 缺 version 拦下)、reason 封闭枚举必填、OTP 输入、409 先 reload 再提示、凭证签名 URL 短时有效不进日志。无缺陷。

### report-review / ratings / topic / page-release / security/login-logs
均为 useCursorList 或自管 phase 的只读+受控动作页：reason min2/max500、busy 防连点、409 冲突如实提示、空态/错误条+重试齐备。0 个明确缺陷。

### page-editor-v3/composables/useLowcodeDocument.ts（1775 行）
文档核心：模板实例化、增删改/复制粘贴/拖排、撤销重做(COW)、数据绑定配额/嵌套深度上限、交易关键组件禁挂 visibleWhen、操作结果全走 i18n 键。单元测试钉住 20+ 回归。无缺陷。

---
**逐页汇总**：11 个页面约 76 个交互元素；异常态缺陷集中在 push 页与 useExportJob（共 6 条 finding，0 条 P0/P1）。
