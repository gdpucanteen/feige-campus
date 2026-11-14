# F5-admin-sys-4 交互元素清单（前端切片）

本切片无业务页面，唯一壳组件为 `apps/admin/src/layout/index.vue`（852 行）。路由表（router/index.ts）仅声明 lazy 视图，视图本体不在本切片。

### apps/admin/src/layout/index.vue（852 行，13 个交互元素）
| # | 元素 | 位置(区块) | 预期行为 | 实现位置 | 实际行为（读码判断） | 异常态处理 | 对标差距 | finding |
|---|------|-----------|---------|---------|--------------------|-----------|---------|---------|
| 1 | 侧边栏折叠按钮 | 顶栏左侧 | 折叠/展开侧栏，宽 248px↔72px | layout/index.vue:84-92 | 调 appStore.toggleSidebar，状态落 pinia；无防抖但纯本地开关，可接受 | 无 loading 需要；可接受 | 无 | — |
| 2 | 一级直达菜单（运营概况） | 侧栏 | 按权限过滤显隐，点击跳转 | :35-43 | 按 hasPermission(leaf.permission) 过滤；未加载权限时 fail-open 全显（:245-246 注释口径） | 权限失败 403 由服务端与错误页兜底 | 与主流后台一致 | — |
| 3 | 分组菜单叶子（11 组 ~50 项） | 侧栏 | 按权限过滤；整组空即隐藏 | :45-68 | children 过滤后 length>0 才渲染整组（:248-251） | 同上；权限键未加载全显 | 一致 | F5-P2-001 |
| 4 | 审批角标（/v2/approvals 红点） | 侧栏审批项内 | 显示待复核数，60s 轮询 | :61-67, :254-264, :445-446 | 轮询 getApprovalSummary；无 trade.orders 权限不发请求；失败静默 catch | 失败静默、不弹错（注释明示角标是便利）；onUnmounted 清定时器 | 一致 | — |
| 5 | 校区切换下拉（触发器） | 顶栏左侧 | 展开时首次拉校区列表 | :96-108, :353-366 | visible-change 懒加载；loading 期显示 disabled 占位项；403 整体隐藏 | **接口瞬时失败即永久隐藏切校器直到刷新** | 主流后台会区分 403 与故障 | F5-P3-005 |
| 6 | 校区切换确认弹窗 | 顶栏 | 确认后重签令牌并整页 reload | :368-393 | ElMessageBox 二次确认；switchingSchool 重入守卫；先 saveTokens 再 reload；失败透出服务端原话 | 重入守卫有；403/不允许切换弹 ElMessage.error | 一致 | — |
| 7 | 暗色/亮色/跟随系统循环按钮 | 顶栏右侧 | auto→dark→light 循环 | :132-143, stores/app.ts:91-95 | 偏好落 localStorage('admin_theme_pref')；监听器在 App.vue 注册，布局卸载不销毁（BUG-6 回归有测试） | 本地状态，无网络 | 一致 | — |
| 8 | 语言切换器 | 顶栏右侧 | 切四语言文案 | :144-147, :294-296 | @change 兜底同实例 changeLocale，防 LanguageSwitcher 内部动态 import 到第二实例 | 无 | 一致 | — |
| 9 | 用户头像下拉 | 顶栏右侧 | profile/登出两选项 | :148-178 | profile→/v2/session；logout→signOut | 未知命令静默（有测试 :143-149） | 一致 | — |
| 10 | 登出项 | 头像下拉 | 先撤销服务端会话，本地无论如何清令牌 | :169-175, :412-426 | logout({scope:CURRENT_SESSION})；失败弹 warning 但 finally 必清 token+resetPerms+跳会话页 | 撤销失败仍清本地（正确），有测试 :125-134 | 一致 | — |
| 11 | 主内容区路由出口（keep-alive） | el-main | 切页不闪、深链可达 | :188-202 | keep-alive max=15 按 route.name 缓存；路由切换主区滚动复位（:274-276） | 无 loading；页面自行负责 | 一致 | — |
| 12 | 身份加载（me()） | onMounted | 顶栏显示昵称+当前校区 | :428-447 | me({skipCache:true})；失败回退"管理员"文案、切校器保持隐藏 | 不拦路、显式降级 | 一致 | — |
| 13 | 路由守卫会话门 | 全局（router/index.ts:431-475） | 无会话弹登录页；有权限才放行 | router/index.ts:431-475 | 无会话→/v2/session；权限不符→概况；概况无权→第一个有权叶子；全 fail-open 口径一致，有 MODERATOR 防死循环测试 | 权限层加载失败放行（服务端拦截器裁决） | 一致 | F5-P3-006 |

该页 13 个元素，3 个异常态缺陷（F5-P2-001 图标错配 / F5-P3-005 切校器永久隐藏 / F5-P3-006 守卫每跳重拉权限待确认），10 个达标。

### 备注
- 本切片不含配置保存页（支付/论坛/功能开关/通知渠道等），"乐观锁+即时生效"只能在路由注释见到声称（router/index.ts:287 保存即生效、:382 热生效），未验证实现，归报告 §9。
- 本切片含权限页菜单登记（/v2/roles、/v2/security/policy、/v2/access-policy），页面本体在其他切片，提权与双人复核未审。
