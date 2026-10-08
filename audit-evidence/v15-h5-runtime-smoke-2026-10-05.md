# H5 运行时冒烟记录（2026-10-05，生产同款 nginx 链路）

**环境**：feige-v2-nginx :8080（root=apps/mini-program/dist 只读挂载，构建即部署）+
后端双实例（真 MySQL）。浏览器：ZCode IAB，420×860 移动视口。

## 通过项

1. **应用启动与路由**：hash 路由直达广场页，无白屏（根组件纯 options 形态修复持续有效）。
2. **页面完整渲染**：顶栏/发布按钮/三 Tab/校园服务卡/tabBar 全在位。
3. **认证闸门**：未登录态显示「需要登录 / 登录后即可查看内容」——PageUtils auth 家族
   文案在真链路正确工作。
4. **字号 calc(var) 机制（核心实测）**：`initFontScale()` 启动即在 documentElement 注入
   `--feige-font-scale: 1`；运行时切 1.3 档后文本实测 **15.68px → 20.384px（精确 ×1.3）**，
   切回恢复——H5 通道（theme.ts → documentElement）→ calc 链 → 渲染全通。
   截图：v15-h5-smoke-font-scale-1_3-2026-10-05.png。
5. **暗色模式**：跟随系统进入 Threads 黑，无硬编码残留。

## 过程事件（如实登记）

1. **并行流的 build:weapp 清空共享 dist**：Taro 构建先清输出目录，`apps/mini-program/dist`
   是 nginx 只读挂载的服务根——weapp 构建落盘瞬间 H5 站点失去 index.html 整站 403。
   本流随后重跑 build:h5 恢复。**两流共用 dist 目录的互踩是结构性的**：需要
   「weapp 与 h5 输出目录分离（Taro config outputRoot 按 TARO_ENV 区分）」的工程修复，
   建议登记给部署归属流。
2. **Docker Desktop 中途下线**：守护进程掉线导致整栈不可达，本流拉起 Docker Desktop
   后容器按 restart 策略全部自愈（mysql/minio healthy、backend starting→healthy）。
3. **登录态深冒烟未完成（遗留）**：合成令牌注入（含按 Taro `{"data":...}` 包装格式与
   浏览器自身 deviceId 绑定登录）仍被应用的 401 清理逻辑清空，出现 auth↔feed reLaunch
   循环；改走应用登录 UI 又因 **taro-input-core 的 shadow-DOM 输入对 Playwright/
   visible-DOM 两个自动化面均不可见**而受阻。curl 直连同令牌 auth/me 为 200，
   页内请求被清的时序根因待查（怀疑 Taro H5 storage 读写包装或启动首请求竞态）。
   登录态功能本身由 501 单测 + IT + 契约测试覆盖，本项仅是视觉冒烟缺口。

## 结论

未登录运行时（渲染/路由/闸门/字号机制/暗色）在真实浏览器全数通过；
登录态视觉冒烟留下一条明确根因待查项（见过程事件 3）。
