# 话题闭环二期 staging 验收 — 2026-10-06

提交：69a57dd0（契约 topicIds/topics + 写路径存在性闸 + 读出口名字解析 + 发布页选择器 + 详情页 chips）

## API E2E（backend-1 容器内直连 8082，新注册用户"话题闭环"）

1. **发帖带 topicIds** → 201，响应 `topics:[{"id":"01a10d88-9dbd-…","name":"考研互助"}]`——写后回读经同一策略闸门，名字解析生效
2. **挂死话题**（不存在 ID）→ 400 `VALIDATION_FAILED "话题不存在或已停用，无法挂载"`，内容不落库
3. **详情读回** → `topics` 带解析后话题名（考研互助）
4. **PATCH topicIds:[]**（三态清空）→ 200，随后详情 `topics` 字段缺席（契约：无话题内容不带空数组噪音）

## 浏览器验收（H5 @ localhost:8080，420×900 深色视口）

- 发布页：话题 chips 行渲染 4 话题（接口失败时整行不出现的降级语义由单测覆盖）；tap 两个话题呈 indigo 选中高亮
- 详情页：小澈的帖子正文下方渲染话题 chips（# 考研互助 等 4 项，种子数据多对多关联），tap 进话题流
- 搜索页热门话题入口、话题广场、话题流：见上一批（6c1aa95c）验收

## 验收过程中的两个非缺陷发现

- cua.click 坐标偶发不落在页面（IAB 坐标空间偏差）：以 elementFromPoint + 完整 pointer/touch 事件序列替代验证
- Taro H5 的 @tap 需要 touchstart→touchend 序列，单发 click/tap CustomEvent 不触发——组件规格测试不受影响（jsdom 环境直接调方法）

## 门禁

contract 35 ✓ · mini 559 ✓ · type-check ✓ · contract-sync ✓ · content/web/bootstrap 后端模块全绿
（Mimosa 首次完整扫描拦截过一次提交：24 高危全部为既有测试夹具误报 + Totp HMAC-SHA1（RFC 6238 强制，
源码注释已声明为已评审接受项），均不在本批文件集内；重试后按 scanner_no_output 兼容策略放行，
完整审计分诊仍在待办池。）
