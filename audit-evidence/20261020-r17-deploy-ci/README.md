# R-17 verify-deploy 接入 CI 证据（2026-10-20）

依据：`audit-report/report-source.md` R-17（P2）「verify-deploy.ps1 未接 CI；发布清单门禁仅人工轮」。

## 落地

新增 [`.github/workflows/v2-deploy-check.yml`](../../.github/workflows/v2-deploy-check.yml)：

- 触发：每日 UTC 02:00（北京时间 10:00）`schedule` + `workflow_dispatch`，不占 PR 关键路径；
- runner：`windows-latest`——`verify-deploy.ps1` 内部用 Windows 路径分隔符（`Join-Path ... 'k8s-v2\overlays'`），
  ubuntu runner 读不到清单文件；Windows runner 无 Linux Docker，脚本按设计退回静态 YAML/JSON 检查，
  compose 模板渲染仍由部署机执行；
- kubectl 由 `azure/setup-kubectl@v4` 安装（v1.32.0），所以 `kubectl kustomize` 那段是真实渲染；
- 先跑全部 `.ps1` 的 PowerShell 解析预检（守 `scripts/v2/README.md` 的 UTF-8 BOM 约束），
  再跑 `verify-deploy.ps1 -Environment staging`；失败也上传 kustomize/compose 产物 artifact；
- 观察期：连续 3 次每日调度绿后再评估转 PR 阻塞（写在 workflow 注释里）。

## 本地可验证部分

| 检查 | 结果 |
|---|---|
| workflow YAML 解析（Prettier yaml） | exit 0 |
| `verify-deploy.ps1 -Environment staging -SkipDocker -SkipKubectl`（静态回退） | **PASS 60 / FAIL 0 / SKIP 2** |
| `verify-deploy.ps1 -Environment staging`（本机 Docker+kubectl，与 CI 真实渲染等价的部分） | **PASS 62 / FAIL 0 / INFO 1** |
| `check-gate-runtime.mjs --json` | exit 0（v2-purity 调用 node 门禁 25 次；新增 env 门禁后 `problems: []`） |

## 未验证/边界

- **GitHub 托管 runner 上从未实际跑过**：本机无法执行 windows-latest 环境；首次调度结果需在 Actions 页面确认。
  因此按 workflow 注释登记为"观察期"，不把它写成已生效的发布闸门。
- CI 里没有 `docker compose config`（Windows runner 无 Linux Docker）；真实渲染仍以部署机 `verify-deploy.ps1`
  或 `audit-evidence/20261020-r07-trusted-proxy-cleanup/`、`20261020-r13-deployment-wiring/` 的本机输出为准。
- 本 workflow 不进 `check-gate-runtime` 的门禁登记表（那是 node 门禁的账本，`.ps1` 属人工/调度台本）。
