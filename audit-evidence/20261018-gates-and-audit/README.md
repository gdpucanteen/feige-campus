# 2026-10-18 门禁/测试读数与 task-8 改动归档

> **证据边界（先读这句）**：本目录是 **2026-10-18 本地工作区**的门禁/测试读数与快照归档，
> **不是 staging / 生产证据**。Docker-backed 集成、真实支付/退款回调、对象存储、通知送达、
> 恢复演练、目标集群/HA 等外部依赖项在本目录中**仍未验证**；本目录里的绿灯不能用于宣称
> staging 或生产可用，也不改变 `docs/operations/V2-RELEASE-CHECKLIST.md` 的发布判据。
> 另：门禁读的是**工作区**；当前 HEAD（`1f30575c`）之后仍有大量未提交在途改动（归档时
> 311 个已修改 + 104 个未跟踪文件，见 `git-status-final-*.txt`），"工作区绿 ≠ 提交态绿"。

## 1. 归档时点与环境

- 归档时间：2026-10-18 05:41–05:44（+08:00，Asia/Shanghai）
- HEAD：`1f30575c456a58c12e9a6b4d7a05ee4de0aaf8b9`（分支 `codex/lowcode-platform-foundation`）
- 本机：Node `v26.4.0`、pnpm `10.0.0`、Maven `3.9.16`、Docker `29.8.0`（归档时可用；本轮**未**借
  Docker 跑集成/恢复，读数仅为本地文件与静态门禁）
- 现场细节与 git status 计数：`metadata.txt`、`git-status.txt`、`git-status-final-*.txt`

## 2. 目录内容

| 文件 | 内容 |
|---|---|
| `metadata.txt` | 归档时点、HEAD/分支、Node/pnpm/Maven/Docker、工作区改动计数、证据边界声明 |
| `git-status*.txt` | 归档时 `git status --porcelain` 全文（含行数统计） |
| `tmp-snapshot-0409/` | 本轮审计中另一会话于 **04:09** 生成的 `tmp/gate-check-*.txt` 快照 + `test-root5.txt`（前端全量测试日志）+ `type-check4.txt`；含 `FILES.txt`（原 mtime/大小）。其中也保留了 02:47 的 `gate-contract-sync.txt`（当时失败 18 项），可与 04:09 通过快照对照看门禁迭代，引用时务必按文件内时点 |
| `gates-final-<ts>.log` / `gates-final-summary-<ts>.txt` | **本轮改动后**的 V2 门禁电池原始输出（每个门禁一段，附命令、时间与 exit code） |
| `gates-postchange-<ts>.log` 等 | 同日更早一次改动后电池（保留以显示两次读数一致） |
| `surefire-summary-<ts>.txt` | 工作区 `target/surefire-reports` 汇总（模块 × 报告数/用例数/失败/错误/跳过/最新 mtime）。**并发会话在 05:17–05:26 重跑过测试，数字随会话变化，不是提交态读数** |
| `skip0-flag-proof-<ts>.txt` | `assert-surefire-ran --max-skipped=0` 参数解析证明（解析为合法开关、0 为合法阈值、exit 0/2 语义正确） |
| `engine-probe-<ts>.txt` | pnpm `engine-strict` 探针：本地 Node 26 对 `engines.node=">=22 <23"` 仅 `WARN Unsupported engine`（exit 0，未触发 `ERR_PNPM_UNSUPPORTED_ENGINE`）；repo 无 `.npmrc`，`engine-strict=undefined`；CI Node 22 落在区间内 |
| `validation-syntax-<ts>.log` | `package.json` JSON 解析、`.nvmrc` 内容、Prettier 解析 YAML（仅历史格式 warn，无语法错误）、关键字编辑 grep、scoped diff stat |
| `scoped-changes-<ts>.diff.txt` | 本轮 task-8 范围改动 `git diff` 全文（含 `.nvmrc` 新增内容）。注意 `OBSERVABILITY.md`/`V2-RELEASE-CHECKLIST.md` 在本轮开始前已有**另一会话**未提交改动，本 diff 同时包含那部分历史差异 |

## 3. 本轮验证命令与结果（2026-10-18 05:42:37，改后）

全部在仓库根目录执行，原始输出见 `gates-final-20261018-054237.log`：

| # | 命令 | 结果 |
|---|---|---|
| 1 | `node scripts/v2/assert-v2-only.mjs` | exit 0 |
| 2 | `node scripts/v2/check-schema-catalog.mjs` | exit 0 |
| 3 | `node scripts/v2/check-contract-sync.mjs` | exit 0 |
| 4 | `node scripts/v2/check-sql-shape.mjs` | exit 0 |
| 5 | `node scripts/v2/check-v2-migrations.mjs` | exit 0 |
| 6 | `node scripts/v2/check-baseline-table.mjs` | exit 0 |
| 7 | `node scripts/v2/check-ledger-intact.mjs` | exit 0（含本轮对 `EXECUTION-STATUS.md` 顶部加历史快照说明后的复跑） |
| 8 | `node scripts/v2/check-metric-emission.mjs` | exit 0（含 §7 数字纠偏后的 R5 逐名绑定复核） |
| 9 | `node scripts/v2/check-metrics-contract.mjs` | exit 0 |
| 10 | `node scripts/v2/check-gate-runtime.mjs --json` | exit 0（含本轮 workflow 改动后的接线对账） |
| 11 | `node scripts/v2/assert-surefire-ran.mjs --self-test` | exit 0（自证分母 15 条场景 / 0 条不符） |

## 4. 本轮 task-8 改动清单

| 文件 | 改动 | 动机 / 验证 |
|---|---|---|
| `audit-evidence/20261018-gates-and-audit/`（本目录） | 新增归档 | 发布清单 §9 要求"命令 + 输出 + 时间戳"；见上 |
| `.github/workflows/ci-v2.yml` | push 分支补 `codex/lowcode-platform-foundation`；两处 `--max-skipped=2` → `0` | 在飞分支 push 原先不触发 CI；skip 棘轮收紧（全仓 `@Disabled` 实测 0、surefire skipped=0）。验证：check-gate-runtime exit 0、`skip0-flag-proof` |
| `.github/workflows/e2e.yml` | 新增 `permissions: contents: read` | 与 ci-v2 一致的最小权限；Prettier 解析通过 |
| `.nvmrc`（新增） | `22` | 与 CI `NODE_VERSION=22` 对齐 |
| `package.json` | `engines.node` `>=22.0.0` → `>=22.0.0 <23.0.0` | 与 CI Node 22 一致；已用 `engine-probe` 证明本地 Node 26 仅 WARN 不报错 |
| `docs/architecture-v2/OBSERVABILITY.md` §7 | 现读数 42/12/27 → **74/51/22**（并注明 13 个类碰 Micrometer、47 已点名+4 未点名、9 个原缺口已转发射；缺口分类表加"以 `--dump` 现读为准"说明） | 与 `check-metric-emission` 现读一致；改后 check-metric-emission exit 0 |
| `docs/README.md` | §1 索引补 10-13/10-14 两份执行文档 + 2026-10-18 变更记录 | 索引补全；指向文件均存在 |
| `docs/architecture-v2/EXECUTION-STATUS.md` | **仅顶部加"历史快照（2026-10-18 标注）"说明**，正文未改 | 该文件停在 09-21 却自称"唯一真相来源"；check-ledger-intact exit 0 |
| `docs/operations/V2-RELEASE-CHECKLIST.md` | §0.1、§2.1 门禁表与 R6 段落的 `--max-skipped=2/skipped≤2` 与 W8 卡文案 → 0；历史实测段落（标注 2026-09-21）保持原样 | 与 CI 收紧一致；历史读数不篡改 |

## 5. 复现方式

```bash
# 门禁电池（逐条看 exit code；本目录 gates-final-*.log 即其输出）
for g in assert-v2-only check-schema-catalog check-contract-sync check-sql-shape \
         check-v2-migrations check-baseline-table check-ledger-intact \
         check-metric-emission check-metrics-contract; do
  node scripts/v2/$g.mjs; echo "$g exit=$?"
done
node scripts/v2/check-gate-runtime.mjs --json
node scripts/v2/assert-surefire-ran.mjs --self-test
# 读数字（OBSERVABILITY §7 对齐口径）
node scripts/v2/check-metric-emission.mjs --dump
```

## 6. 已知限制 / 风险（不隐藏）

1. **不是外部环境证据**：本目录没有任何 staging/生产/Docker 集成读数；"11 项全绿"只证明工作区静态门禁与门禁自证成立。
2. **工作区绿 ≠ 提交态绿**：HEAD 之后仍有 311 修改/104 未跟踪（归档时），CI 跑的是提交态；提交前须按发布清单重跑。
3. **读数会漂移**：`surefire-summary` 与 `tmp-snapshot-0409` 分别来自不同时点/会话；并发会话仍在跑测试，后续数字变化不代表本目录造假，引用时请带时点。
4. **Prettier 仅格式警告**：`validation-syntax` 中 Prettier `--check` 对 3 个文件报格式差异属历史风格问题（HEAD 版本同样 warn），未做格式化以避免超出 task-8 范围；YAML 已成功解析（无语法错误）。
5. **未提交**：按任务约束未执行任何 git 写操作，本目录与全部改动均留在工作区。
