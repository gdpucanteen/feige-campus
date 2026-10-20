# 共享工作树集成泳道干净复跑（2026-10-20）

背景：R-06 此前证据是**隔离副本**的整轮复跑（`../20261020-r06-r16-integration/`）与
共享树**单元面**（`../20261020-shared-tree-verification/`）；本目录补上最后一块：
**共享工作树 + `-Pintegration clean test`** 的真库整轮。执行时无其他 Maven 进程，
全程经 `scripts/v2/mvn-lock.ps1` 串行（R-22）。

**证据边界**：当前工作树（HEAD `bf3f92fc` + 未提交改动，含本轮新增的 XFF/限流 E2E 测试与
`backup-v2.sh` 修复）；不是 GitHub Actions 提交态绿证据；Testcontainers 本机 Docker 真库，
不是 staging 中间件。

## 结果

| 项 | 结果 |
|---|---|
| `mvn -B -ntp -Pintegration clean test`（共享树） | **BUILD SUCCESS**，总耗时 **21:01**（bootstrap 20:11） |
| CI 同参数 `assert-surefire-ran`（`--only=feige-bootstrap --require-suffix=IT --min-suffix=30 --require-each=IT --min-tests=150 --max-skipped=0 --since`） | **EXIT=0**：**61 份 IT 报告 / 285 tests / 0 failures / 0 errors / 0 skipped**；R1/R3/R5/R6/R7 全生效 |
| R-16 覆盖率闸（integration profile，阈值 0.55） | 随 BUILD SUCCESS 通过（jacoco-it 报告在 target；`jacoco-it-*.csv` 见本目录） |
| 新增测试是否在整轮中被执行 | 是——`V2RateLimitE2EIT`（含伪造 XFF 用例）在 61 份报告内；`assert-surefire` R7 现扫 61 个 `*IT.java` 与报告一一对应 |

## 文件

- `mvn-integration-clean-*.log`：完整 Maven 输出（BUILD SUCCESS / 各模块摘要 / Flyway V95 迁移日志）。
- `assert-surefire-it-*.log`：CI 判据原始输出（已含 R1/R3/R5/R6/R7 逐条 ✓ 与总计 285 tests）。
- `run-meta-*.txt`：since/HEAD/两处退出码（test=0、assert=0）。
- `surefire-totals-*.txt`：自写 XML 汇总（**解析异常会少计**，以 assert 的 285 为准，口径与上一轮相同）。
- `jacoco-it-*.csv`：若存在则为 bootstrap 集成泳道覆盖率明细。

## 仍未替代的

1. **GitHub Actions 提交态绿证据**：仓库内无法伪造；需真实 runner 跑 ci-v2（含 v2-image 构建）后归档。
2. staging 中间件/真实支付/OSS/k8s 等外部能力（R-05）仍按外部阻断登记。
3. 本轮跑的是"工作树"而非"提交态"；最终提交后仍需重跑或等 CI。
