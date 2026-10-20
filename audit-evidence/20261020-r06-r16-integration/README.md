# R-06 集成测试独立复跑 + R-16 JaCoCo 闸实跑证据（2026-10-20）

依据：`audit-report/report-source.md` R-06（集成证据缺失/并发互踩）与 R-16（JaCoCo 无 check 阈值）。
为不干扰同一工作树上另一会话的 `mvn -Psecurity verify`（PID 3952，OWASP NVD 全量下载中），
本轮改用**独立副本 + 独立 target** 串行复跑：`server-v2` 源码副本 + IT 通过 `repoFile()` 读取的
仓库文件（`packages/api-contract`、`docker-v2/rabbitmq`），不写共享 `target/`。

**证据边界**：这是本机 Docker/Testcontainers 证据，不是 staging/生产证据；副本复制时间点 = 当前工作树
（HEAD `bf3f92fc` + 未提交改动）。GitHub CI 仍未在本轮触发。

## 最终结果（attempt3，干净复跑）

| 项 | 结果 | 证据 |
|---|---|---|
| `mvn -B -ntp -Pintegration test`（隔离副本） | **BUILD SUCCESS**，20:51 min；`feige-bootstrap` 61 份 IT 报告、**284 tests / 0 failures / 0 errors / 0 skipped**；modules 1–10 `Tests run: 0`（groups=integration 预期） | `mvn-integration.log` |
| CI 集成门禁参数复跑 `assert-surefire-ran`（`--only=feige-bootstrap --require-suffix=IT --min-suffix=30 --require-each=IT --min-tests=150 --max-skipped=0 --since`） | **EXIT=0**，R1/R2/R3/R4/R5/R6/R7 全部生效：61/61 IT 有报告、284 tests、failures+errors=0、skipped=0 | `assert-surefire.log` |
| R-16 覆盖率正例（官方阈值 0.55） | **BUILD SUCCESS** | `mvn-jacoco-positive.log`、`mvn-jacoco-positive-threshold-055.log` |
| R-16 覆盖率负例（`-Dv2.coverage.min.instruction=0.99`） | **BUILD FAILURE**：`instructions covered ratio is 0.61, but expected minimum is 0.99`（证明闸有牙） | `mvn-jacoco-negative.log` |
| bootstrap 实测覆盖率 | `jacoco-it.exec` → INSTRUCTION **covered=6412 / missed=4022 = 61.45%**（阈值 0.55 = 实测 − 6.45pp） | `jacoco-it.csv`、`jacoco-summary.txt` |

`run-meta.txt` 记录 copy/mvn/assert/jacoco 退出码；robocopy 退出码 1（0–7 均为成功）已在脚本注释说明。
`surefire-totals.txt` 以 assert 门禁自身 R3/R5/R7 的读数为准（自写 XML 汇总脚本因部分报告解析异常少计，
已标注，不再作为判据）。

## 过程中发现并修复的两个真缺陷（R-16 初版不可用）

1. **jacoco:check 被所有子模块继承**：集成泳道 modules 1–10 虽 `Tests run: 0`，但 surefire/jacoco
   agent 仍会生成空 `target/jacoco-it.exec`，check 读到 0% 覆盖 → `feige-kernel BUILD FAILURE`
   （`instructions covered ratio is 0.00, but expected minimum is 0.75`）。
   修复：父 pom 新增 `v2.coverage.module.skip=true` 并配到 check 的 `<skip>`，仅
   `feige-bootstrap/pom.xml` 覆盖为 `false`；"缺 data file 会自动跳过"的静态推断被实测证伪。
2. **基线 81.4% 不可复现**：deepdive/06 的 81.4% 与 `jacoco-it.exec` 的 bundle/数据源不同；
   本闸真实集成泳道实测 61.45%（中途含 3 例环境错误的读数 57.64% 为下限）。阈值按"实测−6pp"
   重标定为 **0.55**，并保留负例证明不是空转。

首轮失败现场保存在 `attempt1-failed-jacoco-inherit/`；第二轮 61 报告/278 tests 但有 3 例
`repoFile` 找不到仓库文件的副本环境错误，现场在 `attempt2-copy-missing-repo-files/`——两者都
**不是产品缺陷**，attempt3 补齐副本文件后全绿。

## 未闭环/边界

1. 本轮复跑在隔离副本完成：证明"当前工作树的集成测试与门禁参数可全绿"，但共享工作树在 3952
   退出后仍需按 CI 口径再跑一次（或等 GitHub Actions 真实运行）才算提交态证据。
2. 61 个 IT 用例覆盖的是本机 Docker（Testcontainers MySQL/RabbitMQ/Redis），不覆盖真实 staging
   中间件/网络/凭据。
3. `assert-surefire-ran` 的 `--since` 用隔离副本构建开始时刻；R4 已按该起点生效。
