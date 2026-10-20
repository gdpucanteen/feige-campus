# R-18 监控校验镜像版本对齐证据（2026-10-20）

依据：`audit-report/report-source.md` R-18「CI promtool/amtool 镜像版本与运行版本漂移」，
方案见 `docs/architecture-v2/MONITORING-VERSION-ALIGNMENT.md`（建议 A）。

## 改动

`.github/workflows/ci-v2.yml`（v2-purity 的 promtool/amtool 校验步骤）：
- `prom/prometheus:v2.54.0` → **`prom/prometheus:v3.13.0`**（4 处：check rules ×2、test rules、check config、k8s 规则）
- `prom/alertmanager:v0.27.0` → **`prom/alertmanager:v0.34.1`**（1 处：amtool check-config）

对齐依据：`docs/architecture-v2/MONITORING-VERSION-ALIGNMENT.md` §4 曾用**运行版本镜像**实测
现有全部校验对象（36 条告警规则 test/check、k8s 4 条 V2Gate 规则、alertmanager 配置）均 exit 0；
旧 v2.54.0/v0.27.0 镜像因本机无 registry 出口无法复跑（原始错误在
`audit-evidence/20261020-r07-trusted-proxy-cleanup/r18-*.log`）。

## 验证

| 检查 | 结果 |
|---|---|
| `ci-v2.yml` 中 `v2.54.0` / `v0.27.0` 残留 | **0**（grep） |
| Prettier YAML 解析 | exit 0 |
| `node scripts/v2/check-gate-runtime.mjs --json` | exit 0（problems: []） |
| 运行版本镜像对现有校验对象 | 见 MONITORING-VERSION-ALIGNMENT §4 / r18 日志，全部 pass |

## 边界

- **未在 GitHub Actions runner 上真实拉取/执行**：本机无 registry 出口，无法验证 CI 拉取 v3.13.0/v0.34.1
  的耗时/缓存行为；首次 CI 运行结果才是最终证据。
- 建议 B（新增"CI tag ↔ compose tag 一致性"门禁）未做——需观测 owner 在 `v2-purity` 内实现并接入
  `check-gate-runtime` 登记；本任务只做 tag 对齐。
- `docker-v2/docker-compose.yml` 未改（运行版本本来就是 v3.13.0/v0.34.1）。
