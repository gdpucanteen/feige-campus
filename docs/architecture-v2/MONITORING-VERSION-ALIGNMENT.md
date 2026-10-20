# MONITORING-VERSION-ALIGNMENT —— 监控校验镜像与运行镜像版本对齐（R-18）

> 2026-10-20 全维度审计 R-18（P2）：**CI 的 promtool/amtool 校验镜像版本与运行栈版本漂移**。
> 本文是**核对清单与对齐建议**，不修改 `ci-v2.yml` / `docker-compose.yml`（2026-10-20 这两个文件
> 正被另一 AI 修改，行号以内容为准）；改动需由对应文件 owner 在合入窗口执行。
>
> 快照时间：2026-10-20T07:00+08:00。核对方式：静态提取两处镜像 tag + 用**运行版本镜像**实测
> 现有规则/配置能否通过校验（见 §4）。原始输出：`audit-evidence/20261020-r07-trusted-proxy-cleanup/r18-*.log`。
>
> **2026-10-20 09:26 更新（Lead）：建议 A 已执行**——`ci-v2.yml` 的 5 处校验镜像已对齐到运行版本
> （`prom/prometheus:v3.13.0` ×4、`prom/alertmanager:v0.34.1` ×1），与 §4 实测"运行版本镜像可通过全部
> 现有校验对象"一致；`ci-v2.yml` 中不再出现 `v2.54.0` / `v0.27.0`。**建议 B 也已落地**：新增
> `scripts/v2/check-monitoring-version-alignment.mjs`（含 4 组 selftest：对齐/漂移/半升级/缺失），
> 已接入 ci-v2 v2-purity；`check-gate-runtime` 0 problems。本文 §1 表格保留为**对齐前快照**。
> CI runner 上的真实拉取/执行尚未发生（本机无 registry 出口，旧镜像也无法复跑），
> 发布材料按"配置已对齐 + 门禁已接线、runner 待验证"表述。

## 1. 现状对照表（对齐前快照）

| 用途 | CI 校验面（`ci-v2.yml`） | 运行面（`docker-v2/docker-compose.yml`） | 差异 |
|---|---|---|---|
| Prometheus 规则/配置校验 | `prom/prometheus:v2.54.0`（第 122、127、137、151 行附近共 4 处 `docker run`） | `prom/prometheus:v3.13.0`（compose prometheus 服务） | **主版本 2.x ↔ 3.x（跨 major）** |
| Alertmanager 路由校验 | `prom/alertmanager:v0.27.0`（第 162 行 `amtool check-config`） | `prom/alertmanager:v0.34.1` | 0.27 ↔ 0.34（7 个 minor） |
| 其它监控镜像 | 无校验 | `prom/pushgateway:v1.11.0`、`grafana/grafana:12.4.12`、`prom/node-exporter:v1.12.1` | 无校验面（不在 R-18 范围，登记备查） |

CI 校验对象：`docker-v2/monitoring/rules/v2-alerts.yml`、`docker-v2/monitoring/tests/v2-alerts-test.yml`、
`docker-v2/monitoring/prometheus.yml`、`k8s-v2/base/service-monitor.yaml` 的 4 条 `V2Gate*`（经
`extract-k8s-rules.mjs` 抽出）、`docker-v2/monitoring/alertmanager.yml`。

## 2. 漂移风险（为什么这不是"只差一个 tag"）

1. **promtool 2.x 校验 3.x 运行面**：Prometheus 3.x 是 major 升级（UTF-8 指标名、配置/规则校验、
   PromQL 语义与 CLI 行为均有变更）。在 2.54 上 `SUCCESS` 不代表 3.13 的 `promtool check config`
   与 `test rules` 也接受同一份文件；反之 3.x 的规则在 2.54 上也可能被误报。CI 是发布前唯一的
   机器校验面，**校验版本与实际运行的规则引擎不一致 = 校验结论不可迁移**。
2. **amtool 0.27 校验 0.34 的 Alertmanager 配置**：0.28+ 引入了配置结构/字段与输出格式变化。
   CI 现存判据还是 grep 输出行（`"/m/alertmanager.yml"  SUCCESS`），这类"抓输出"判据与
   amtool 版本耦合，升级/降级时最容易静默失真（退出码与输出文案都变了，grep 却可能还在匹配旧形状）。
3. **升级路径不可见**：运行栈升级（compose image bump）不会触发 CI 校验镜像变化，反之亦然；
   没有机器判据比对两者，下一次漂移仍然只能靠人工审计发现（R-18 就是人工发现的）。

## 3. 对齐建议（按优先级，建议只做 A+B）

**A. 直接把 CI 校验镜像钉到运行版本（首选，改动 5 处 tag）**

```diff
# .github/workflows/ci-v2.yml
- prom/prometheus:v2.54.0      ->  prom/prometheus:v3.13.0      # 4 处：check rules ×2、test rules、check config、k8s rules
- prom/alertmanager:v0.27.0    ->  prom/alertmanager:v0.34.1    # 1 处：amtool check-config
```

依据：本机已用 **v3.13.0 / v0.34.1** 对现有全部对象实测通过（§4），且 CI 的两条 grep 判据
（`SUCCESS: N rules found`、`'/m/alertmanager.yml'  SUCCESS`）在运行版本输出下仍然成立
（v3 输出示例见 §4 日志）。改动后"校验面 = 运行面"，不再需要维护两套版本。

**B. 加一条版本一致性门禁（防再次漂移）**

建议新增 `scripts/v2/check-monitoring-version-parity.mjs`：从 `docker-v2/docker-compose.yml`
提取 `prom/prometheus`、`prom/alertmanager` 的 tag，从 `.github/workflows/ci-v2.yml` 提取
`prom/prometheus:*`、`prom/alertmanager:*` 的 tag，逐一比对；不一致 exit 1 并打印两处行号。
接进 `v2-purity` job（该 job 已装 node、无需 Docker）。**归属**：观测 owner；**前置依赖**：
`ci-v2.yml` 当前由另一 AI 修改中，需在其合入后接线，避免编辑冲突。

**C. 反向对齐（不推荐）**：把运行栈降到 v2.54.0 / v0.27.0。这会把运行面回退到旧 major 版本
（含已知 CVE/特性缺口），只为迁就校验镜像，方向错误；除非运行面因兼容性必须留在 2.x，否则不采用。

## 4. 实测（运行版本镜像，2026-10-20）

Docker daemon 可用（29.8.0）。本机已有运行版本镜像，命令与结果：

```bash
# promtool v3.13.0 校验规则（CI 第 1 条判据的等价命令）
docker run --rm -v "$PWD/docker-v2/monitoring:/m:ro" --entrypoint promtool \
  prom/prometheus:v3.13.0 check rules /m/rules/v2-alerts.yml
# -> Checking /m/rules/v2-alerts.yml
#    SUCCESS: 36 rules found        (EXIT=0)

# promtool v3.13.0 跑告警表达式单测（CI 第 2 条）
docker run --rm -v "$PWD/docker-v2/monitoring:/m:ro" --entrypoint promtool \
  prom/prometheus:v3.13.0 test rules /m/tests/v2-alerts-test.yml
# -> SUCCESS                       (EXIT=0)

# promtool v3.13.0 check config（CI 第 3 条，按 compose 挂载布局）
docker run --rm -v "$PWD/docker-v2/monitoring/prometheus.yml:/etc/prometheus/prometheus.yml:ro" \
  -v "$PWD/docker-v2/monitoring/rules:/etc/prometheus/rules:ro" --entrypoint promtool \
  prom/prometheus:v3.13.0 check config /etc/prometheus/prometheus.yml
# -> SUCCESS: 1 rule files found / SUCCESS: 36 rules found / valid prometheus config file syntax (EXIT=0)

# k8s 4 条 V2Gate* 规则（先 extract，再 promtool v3.13.0）
node scripts/v2/extract-k8s-rules.mjs --out "$TEMP/v2-k8s-rules.yml"
docker run --rm -v "$TEMP:/r:ro" --entrypoint promtool prom/prometheus:v3.13.0 check rules /r/v2-k8s-rules.yml
# -> ✓ 4 条告警抬进 / SUCCESS: 4 rules found (EXIT=0)

# amtool v0.34.1 校验告警路由（CI 第 4 条）
docker run --rm -v "$PWD/docker-v2/monitoring:/m:ro" --entrypoint amtool \
  prom/alertmanager:v0.34.1 check-config /m/alertmanager.yml
# -> Checking '/m/alertmanager.yml'  SUCCESS (EXIT=0)
```

**未能实测的部分（如实登记）**：本机网络无法访问 `registry-1.docker.io`（Docker Desktop 无 HTTPS
代理，`docker pull prom/prometheus:v2.54.0` / `prom/alertmanager:v0.27.0` 均 20s 超时失败），
因此**没有**在旧版本镜像上复跑同一批校验，无法给出"旧版本是否已经误报/漏报"的实证。
实现 A 时不需要这份实证（对齐后校验面=运行面）；若坚持先评估旧版本风险，需在有 registry 出口的
runner 上补跑上述 4 条命令（把 tag 换成 v2.54.0/v0.27.0）。

## 5. 对齐后的验收判据

1. `docker pull prom/prometheus:v3.13.0`、`docker pull prom/alertmanager:v0.34.1` 在 CI runner 可拉取；
2. `ci-v2.yml` 中不再出现 `v2.54.0` / `v0.27.0`；
3. 两条 grep 判据仍能匹配（见 §4 输出形状；v3.13.0 的 `SUCCESS: 36 rules found`、
   0.34.1 的 `Checking '/m/alertmanager.yml'  SUCCESS` 均满足现有正则）；
4. 版本一致性门禁（建议 B）在 CI 中常驻，故意改一处 tag 能让它红。

## 6. owner / 前置依赖

| 项 | owner | 前置依赖 |
|---|---|---|
| A（CI tag 对齐） | 观测/CI owner | `ci-v2.yml` 当前编辑者先合入；runner 可拉 v3.13.0/v0.34.1 |
| B（版本一致性门禁） | 观测 owner + 门禁 owner | 同上；`check-gate-runtime.mjs` 的登记表需加一行（新门禁必须被 job 真实调用） |
| 运行面变更（若有） | 平台/SRE | 走 compose 变更评审；不得只为对齐校验面而降级运行版本 |
