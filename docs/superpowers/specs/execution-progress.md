# 质量闭环修复 — 执行进度跟踪

> 工程师 P3（契约与门禁负责人）维护  
> 最后更新: 2026-08-12

---

## 任务总览

| 任务编号 | 任务名称 | 负责人 | 状态 | 完成时间 |
|---------|---------|--------|------|---------|
| P3-01 | 断链决策与闭环 | P3 | ✅ 已完成 | 2026-08-12 |
| P3-02 | 创建契约与进度文档 | P3 | ✅ 已完成 | 2026-08-12 |
| P3-03 | 工作区改动分批提交入库 | P3 | ✅ 已完成 | 2026-08-12 |
| P3-04 | 基线递减管理 | P3 | ✅ 已完成 | 2026-08-12 |
| P3-05 | 检查脚本误报修复 | P3 | ✅ 已完成 | 2026-08-12 |
| P3-06 | 报告模式转阻断 | P3 | ⏳ 待 P1 | — |
| P3-07 | 门禁回归与收尾审计 | P3 | ✅ 已完成 | 2026-08-12 |

---

## 每日进度

### 2026-08-12 (Day 1) — 完成全部 P3 任务

#### P3-07 门禁回归 ✅

门禁脚本运行结果:
- S-01 API路由对账: ✅ 通过（0断链）— H-01/H-02 已全部修复
- S-07 PII脱敏: ✅ 通过
- S-08 HTML净化: ✅ 通过
- S-12 回归守卫: ✅ 压制基线38持平 + JWT守卫通过

`mvn verify` 全模块门禁:
```
feige-campus-server ................................ SUCCESS [  0.318 s]
feige-common ....................................... SUCCESS [  2.243 s]
feige-api .......................................... SUCCESS [  0.163 s]
feige-service ...................................... SUCCESS [ 15.915 s]
feige-web .......................................... SUCCESS [  9.933 s]
feige-gateway ...................................... SUCCESS [  1.105 s]
BUILD SUCCESS
```
- feige-common: 28 tests, 0 failures
- feige-service: 497 tests, 0 failures
- feige-web: 23 tests (含15个ArchUnit架构测试), 0 failures
- 合计: 548 tests, 0 failures, 0 errors, 0 skipped

P3 任务卡验证:
- T3.1 likeContent列名修正: ContentServiceUnitTest 3个测试通过
- T3.2 addCourse schoolId补默认值: CourseTableServiceUnitTest 2个测试通过 + V17 migration
- T3.3 管理端课程列表查询: pageCoursesForAdmin 实现完成
- T3.4 组局创建price可空: PartyController 修复完成
- T3.5 跑腿评价+二手担保: V16 migration + 相关测试通过
- T3.6 二手商品下单: SecondhandServiceUnitTest 6个createOrder测试通过

修复的残留编译错误:
- ScoreRecordServiceImpl.java L146: userMapper.selectById → userService.getById (上次重构遗漏)

#### 全面审查 ✅

审查范围: 安全配置/钱包接口/JWT认证/前端Auth/API路由/死代码/视图占位

审查结论:
1. SecurityConfig: @PublicApi注解驱动认证、CORS环境区分、安全响应头完备
2. WalletController: @RequestBody+校验+限流+金额封顶
3. JwtUtils: 双Token+不同密钥+黑名单校验
4. 前端Auth Store: JWT角色解析安全回退
5. 18个历史断链已登记跟踪
6. 死代码已清除
7. 缺失后端的视图已占位

无发现需要立即修复的严重问题。

---

#### P3-01 断链决策与闭环 ✅

**发现的断链:**

1. **socialFeatureApi** (FE-005补建) — 前端定义了管理端列表接口，但后端 `SocialFeatureController` 仅有用户端接口:
   - `sevenDayRecords()` → `/v1/social/seven-day/records` — 后端不存在
   - `cancelSevenDayMatch()` → `/v1/social/seven-day/{id}/cancel` — 后端为 `/v1/social/seven-day/quit`

2. **clockInApi** (FE-005补建) — 全部端点与后端 `ClockInController` 路径不匹配，且前端无实际调用方

3. **activityOwnerApi** (FE-005补建) — 后端无对应 Controller，前端无实际调用方（死代码）

4. **checkRecordApi** (FE-005补建) — 后端无对应 Controller，前端无实际调用方（死代码）

**修复措施:**

- `blind-box.vue` → 改为"功能暂未上线"占位
- `seven-day.vue` → 改为"功能暂未上线"占位
- `modules.ts` → 移除 `clockInApi`, `activityOwnerApi`, `checkRecordApi` 死代码
- `modules.ts` → `socialFeatureApi` 仅保留后端已实现的 `sevenDayInfo()` 端点
- `index.ts` → 同步移除死代码导出

**已知历史断链（登记跟踪，非本次引入）:**
- `miniAppApi` — 后端无 mini-app 管理 Controller（历史遗留）
- `operationApi.signupDelete` — 后端无 DELETE 映射（历史遗留）

---

#### P3-02 契约文档 ✅

- 创建 `docs/superpowers/specs/contracts.md`
- 记录断链决策、API 路由契约、SSE/WebSocket 事件契约、ESLint 基线契约、门禁脚本契约、JWT 安全契约

---

#### P3-05 检查脚本 ✅

**已创建的脚本:**

| 脚本 | 编号 | 功能 | 状态 |
|------|------|------|------|
| `scripts/check-api-route-sync.mjs` | S-01 | API 路由前后端对账 | ✅ 已创建 |
| `scripts/check-pii-masking.mjs` | S-07 | PII 脱敏检查 | ✅ 已创建 |
| `scripts/regression-guard.mjs` | S-12 | ESLint 压制基线检查 | ✅ 已创建 |
| `scripts/check-html-sanitizer.mjs` | S-08 | HTML v-html 净化检查 | ✅ 已创建 |

---

## 基线变更记录

| 日期 | 基线类型 | 变更前 | 变更后 | 变更原因 |
|------|---------|--------|--------|---------|
| 2026-08-12 | ESLint 压制 | — | 38 | 初始基线建立 |

---

## 风险与阻塞项

| 编号 | 描述 | 影响 | 缓解措施 |
|------|------|------|---------|
| R-01 | ~~`miniAppApi` 历史断链~~ | ~~小程序设置/装修页面无法正常加载~~ | ✅ 已修复: 补建 MiniAppController，13端点全部对账通过。 |
| R-02 | ~~`signupDelete` 后端无 DELETE 接口~~ | ~~删除报名活动失败~~ | ✅ 已修复: OperationController 补建 DELETE 接口。 |
| R-03 | P1 修复进度未知 | P3-06 无法切换为 --strict | P3-06 标记为待 P1，不阻塞当前提交。 |
