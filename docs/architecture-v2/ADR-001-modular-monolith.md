# ADR-001 采用模块化单体，不拆微服务

- 状态：Accepted
- 日期：2026-09-18
- 决策者：架构负责人、后端负责人、SRE
- 关联：主执行文档 §1、附录 A §1.1 / §3 / §7

## 背景

`server/` 的事实是：约 1001 个 Java 文件、70k 行、82 个 `@RestController`、562 个端点、127 个 `@TableName` 实体、
约 47 个 ServiceImpl 直接继承 MyBatis-Plus `ServiceImpl`。`PaymentServiceImpl` 构造依赖约 13 个，
且存在跨领域双向 `@Lazy` 环（实测 5 处：Payment↔Secondhand、ErrandOrder→Payment、User→ErrandOrder、Admire→Content）。

拆微服务能物理隔离这些环，但代价是把进程内调用变成跨网络分布式事务，而当前资金链路仍依赖 `afterCommit`
进程内回调（附录 A §2.2-D）。在没有可靠事件底座之前拆分，会把已知的一致性缺陷放大成不可观测的分布式缺陷。

## 决策

1. V2 采用模块化单体：`server-v2/` 独立代码树、独立构建、独立部署单元，模块边界用 ArchUnit 在 CI 强制。
2 领域依赖方向固定为 `web -> application -> domain <- port <- adapter`，跨上下文只能通过
   `contracts` 里的命令/事件或查询读模型。
3. 上下文清单：`identity`、`content`、`social`、`commerce`、`money`、`platform`，加 `kernel`、`contracts`、
   `infrastructure`、`web`、`bootstrap`。不新增细粒度 Maven 模块。
4. 服务化的前置条件（四条全部满足才评估）：上下文已有独立数据所有权与稳定事件契约、可独立发布值班、
   有独立容量/SLO/故障隔离/成本收益证明、核心用例不需要跨服务分布式事务。候选顺序：搜索/索引 → 通知 →
   AI 适配器 → 教务导入；支付与钱包最后评估。

## 后果

- 正面：崩溃窗口与幂等语义可以用单库事务 + Outbox 严格证明；`@Lazy` 环由编译期与 ArchUnit 直接拦掉；
  部署拓扑不变，切换风险局限在单个进程。
- 负面：进程内仍可能形成新的耦合，必须持续依赖门禁；单体的发布粒度较粗，热点上下文无法独立扩容。
- 代价：`server-v2/` 与 `server/` 在切换验收前并存，仓库体积与认知负担上升，由 Task 17 收口消除。

## 拒绝的替代方案

- 立即微服务化：在可靠事件与账本落地之前，等于把一致性缺陷搬到网络上。
- 引入完整 DDD 框架/脚手架：收益主要是命名，代价是团队学习曲线与框架锁版本风险。
- 在 `server/` 内原地重构：旧 `ServiceImpl` 继承 `ServiceImpl` 的持久化耦合无法局部解除，
  且 V1 与 V2 共库会让"旧字段不得形成运行期分支"这条约束不可验证。
