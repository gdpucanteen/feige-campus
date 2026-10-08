# Phase 1 门禁基线证据（prelaunch-20261004）

- 执行时间：2026-10-04 04:47 – 05:40（本地）
- 分支：codex/lowcode-platform-foundation @ 0cd187387e716ba359c4b29edbb7a8a33ccdd121
- 工作树：106+ 个未提交改动（含另一并行会话在途的"通知退订"特性，见 ENV-001）

## 门禁结果总表

| 门禁 | 结果 | 证据 |
|---|---|---|
| pnpm type-check | PASS（turbo 10/10 任务成功） | 会话日志 |
| pnpm test | PASS（admin 517、mini-program 490、ui 10、shared-types 11、其余包全绿；0 失败） | pnpm-test-full.log |
| assert-v2-only（含 selftest 面版） | PASS | /tmp/gate-*.log |
| check-schema-catalog | PASS | 同上 |
| check-contract-sync | PASS | 同上 |
| check-v2-migrations | PASS | 同上 |
| check-baseline-table | PASS | 同上 |
| check-ledger-intact | PASS | 同上 |
| check-metric-emission | PASS | 同上 |
| check-metrics-contract | PASS | 同上 |
| check-sql-shape | PASS | 同上 |
| v1-blast-radius | PASS | 同上 |
| check-gate-runtime --json | PASS（24 个脚本接线确认） | 会话日志 |
| pnpm api:generate | 幂等（两次运行 diff 哈希一致）；生成差异为分支存量，非生成器漂移 | api-generate.log |
| mvn clean test（全量，独占） | **BUILD SUCCESS（最终轮）**：12/12 模块全绿，含 bootstrap 160 用例；feige-money 含本轮 2 个 P0 修复 + 3 个新回归用例 | mvn-full-test-final2.log |
| feige-social/bootstrap 补跑 | 并行会话 05:47 更新夹具后，social 编译恢复；.m2 social 构件刷新（install -pl feige-social -DskipTests）解除 bootstrap 的陈旧 test-jar 遮蔽 | /tmp/social-install.log |
| assert-surefire-ran | **判据不成立（读数被污染）**：与后台集成测试并发，读到半写报告（errors=1 与 BUILD SUCCESS 矛盾）——集成结束后重跑 | 会话日志 |
| mvn -Pintegration test | **245 用例 238 绿 / 7 红——与 B3 基线（提交 3783e160）逐卡吻合，零新增回归**：SecondhandArbitrationSettlementIT ×4（V50 fee snapshot 在途实现）、V2ContentSocialE2EIT ×1（通知扇出 500，并行会话在途论坛特性）、V2VerifiedAuthorE2EIT ×1（读者桶断言，在途可见性特性）、V2MigrationRehearsalIT ×1（U50 回滚脚本空删 bug，已登记）。资金域全部真库 E2E（含退款闸门）绿 | mvn-integration-test.log |
| assert-surefire-ran（终读） | 329 份报告 / tests=2618 / failures=3 errors=3——与 B3 已登记 7 张红卡一致（护栏如实拦截，非本轮回归） | 会话日志 |
| run-e2e-suite --recount-only | W8 判据面 2 红 + 1 个非判据红（V2MigrationRehearsalIT），归属同上 4 类 | 会话日志 |
| run-closure-gates | **FAIL（预期中的上线前状态）**：strict-config FAIL（23 个生产密钥/占位符未配置——拒绝式默认正确拦截切换窗口）、contract-sync PASS、metric-emission PASS、alert-delivery BLOCKED_EXTERNAL、**recovery-drill PASS（D1-D4 全流程当日实测：52 迁移、备份 sha 校验、GTID PITR 精确恢复到事故前、Redis AOF 存活、RabbitMQ quorum 重建+消息存活）** | closure-gates.log |

## 过程中的环境教训（对应 checklist §1.2）

1. `mvn … | tail` 管道吞掉退出码，造成后台任务假绿——后续一律全量落盘 + `echo EXIT=$?`。
2. maven 与 turbo 构建并发触发 Windows 文件锁，Surefire fork 崩溃伪装成代码问题。
3. feige-social test-jar 经 .m2 跨模块消费，陈旧安装包会遮蔽 reactor 产物（BUILD-001）。

## 结论

Phase 1 前端面与静态门禁**全绿**；后端单测 11/12 模块绿，剩余 1 模块被并行在途改动阻塞（非代码缺陷）。**在并行改动落地并重跑全量绿之前，Phase 1 不判定为完成。**
