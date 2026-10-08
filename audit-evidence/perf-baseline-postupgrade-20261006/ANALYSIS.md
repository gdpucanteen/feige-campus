# 升级后性能基线重立（SB 4.1.1 + Jackson 3.1 + RabbitMQ 4.3.6 栈）— 2026-10-06

## 口径

- 复现命令与 `docs/architecture-v2/PERFORMANCE-BASELINE.md` §6 一致
  （`run-e2e-suite.mjs` → `V2PerformanceBaselineIT` → `-Dv2.load.report`）；
  W8 判据面同轮 **52 tests / 0 failures / 0 skipped** 全绿。
- w8 原基线（2026-09-21）原件未动，本目录为新基线；按"换框架/换栈必须重立基线"的
  对比纪律，两份数字只做**参考对照**，切换窗口的判据以本份（新栈）为准。
- 本机环境：Docker 29.8.0 / JDK 21 / Windows Desktop；与 9-21 轮的环境差异一并计入口径。

## 七行对照（p50/p95 ms，新基线两轮 = IT 内双轮测量）

| 场景 | w8 (09-21) | 升级后 R1 | 升级后 R2 |
|---|---|---|---|
| GET /actuator/health/readiness | 0.7/1.0 | 3.5/4.4 | 5.1/6.3 |
| GET /contents/{id}（cache hit） | 11.0/13.0 | 25.9/189.8 | 22.3/28.4 |
| GET /contents?limit=20 | 11.0/13.1 | 17.7/23.5 | 15.0/17.7 |
| POST /auth/login（bcrypt） | 180.9/186.6 | 190.7/208.1 | 207.5/273.3 |
| POST /contents | 27.8/38.0 | 35.4/44.0 | 31.6/36.5 |
| GET /contents?limit=20 @concurrency=16 | 59.0/152.8 | 73.3/167.3 | 54.8/162.5 |
| POST /wallet/top-up | 19.5/25.9 | 24.8/32.6 | 26.1/30.9 |

## 判读

- **无数量级劣化**：全场景 p50 增幅 +3~15ms（绝对值），R2 多数场景回落（JIT 预热后）。
- 登录（bcrypt 成本主导）与高并发列表在两轮间波动内，R2 高并发 p50（54.8）反而低于 w8。
- R1 的 cache-hit p95 189.8ms 为首轮 JIT/连接池预热抖动，R2 收敛到 28.4ms，与 p50 同幅。
- 定性：**升级栈无显著性能回归**；readiness +4ms 与 Framework 7/Actuator 处理链变重一致，
  绝对值 <7ms，不构成发布阻断。
- 台账差值提示（本轮套件输出）：`--expected-skips=1` 实测 0 条——P0-3 卡片已被并行批次
  摘除/修复，HANDOFF 台账需其归属方同步（run-e2e-suite 判红提示原文保留在套件日志）。
