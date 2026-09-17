# 肥哥校园重构与修复计划

> 这是基于 `docs/authoritative-audit-report-2026-09-03.md` 的执行顺序。计划采用一次性契约切换，不保留旧字段、旧路径或“兼容性”分支。

## 目标

在不引入新业务范围的前提下，把当前系统从“多端功能目录 + 部分静态实现”收敛为可编译、可测试、可审计、前后端契约一致的单一版本。

## 执行顺序

### 1. 构建红灯清零

- 修复 `AnalyticsController` 泛型错误、`ExchangeItem` 字段错误、`Badge` 字段错误。
- 固定 Java 21、Node 22 LTS、pnpm 10。
- 修复 ESLint 的 no-use-before-define、Vue block-order、测试 mock hoisting 和空函数问题。
- 修复 admin/mini 所有 type-check 错误，再恢复 CI 阻断。

### 2. 路由与页面死链清零

- 统一内容详情参数为 `id`。
- 决定 feedback、seven-day 是补齐完整页面/API，还是从动态 registry 和配置中删除；不得保留“看起来可点但打不开”的入口。
- 修复二手详情路径和动态跑腿 schoolId。
- 生成后端 OpenAPI 与前端路径对照，17 条断链清零。

### 3. DTO/VO 单一契约

- 活动、聊天、主题、课程、支付、打卡、兑换、VIP、钱包全部以 OpenAPI schema 生成前端类型。
- 删除 `request<unknown>`、`Record<string, any>` 和跨层 `as unknown as`。
- 共享 schema 全量导出业务 Props，增加 schemaVersion 和运行时校验。

### 4. 安全与多校隔离

- 删除不可达 internal Controller 或改为受控 Service 调用。
- 以 JWT schoolId 覆盖客户端 schoolId；RAG、内容、板块、活动、模板全链路校验。
- 为骑手、用户、教务、支付、2FA 返回最小化 VO。
- 增加限流、幂等键、CAS、唯一索引、Redis TTL、注销清理和失败重试状态。

### 5. 管理后台真实接线

- clock-in 改接 ClockInController；course 改接课程管理/导入 API；公告改接 admin list 和 publish；学校页接 admin CRUD；角色页接真实 RBAC API。
- 对后端已有但前端缺失的审核、仲裁、撤销、删除、详情功能逐项决定“补页面”或“删除 API”，不保留半成品。
- 下载/导出统一走 blob response，不在 adapter 中假装支持。

### 6. 编辑器重建

- 先定义 block 数据源/动作协议，再实现 renderer。
- 管理端和小程序复用同一套渲染契约；业务 block 禁止静态 mock 作为默认预览数据。
- 保存时解析 query 初始化 pageType/pageKey；服务端校验 pageType 枚举、pageKey 唯一、schoolId 权限和 schemaVersion。
- 发布改为版本快照与同步状态机，支持失败重试和冲突提示。

### 7. 数据库和配置清理

- Flyway 一次性统一列命名、索引和唯一约束；补充旧数据回填和回滚预案。
- 合并重复 YAML 键，统一 secrets 注入和 Docker/K8s 镜像版本。
- 通过 CI 在空库和升级库执行 Flyway dry-run/集成测试。

## 每阶段交付门禁

每个阶段必须同时提交：源码变更、针对性测试、API/迁移说明、失败场景测试和 CI 输出。任何阶段未达到报告第 9 节验收标准，不得进入下一阶段，也不得以“兼容旧系统”延期。

