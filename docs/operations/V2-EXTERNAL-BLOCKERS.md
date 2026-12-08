# V2 外部阻断项人工执行手册（R-01 / R-02 / R-03 / R-04 / R-05 / R-09 / R-13）

> **这份文档存在的原因**：2026-10-20 权威审计（`audit-report/report-source.md`）的 P0/P1 里有一批
> **无法由仓库内代码/单测/静态门禁完成**的项——它们要么依赖仓库外的集群、凭据、真实渠道、托管中间件，
> 要么是必须由人做的签核。此前发布决策只能写一句 `blocked`；本手册把每一项写成**可交接、可验收、
> 可回填**的人工执行步骤：现状 / 为什么仓库内无法完成 / 前置依赖 / 精确命令与验收判据 / 证据归档 / 回填台账。
>
> **证据边界（先读）**：
> - 本手册是**执行说明**，不是任何一项已达到的证据。任何一项只有在 `audit-evidence/` 里有带时间戳的
>   原始命令输出、且满足本节验收判据后，才能把台账状态从 `BLOCKED_EXTERNAL` / `未验证` 改为 `已闭环`。
> - **fixture / local sink / 单测 / 静态门禁 / 本机 Docker 替身都不等于外部真实验证**；不得用它们替代。
> - 手册里所有 `<...>` 都是占位符；命令中的密钥、token、私钥、webhook 值一律**只经环境变量/Secret/KMS 注入**，
>   不写进本文件、不写进证据文件、不贴进聊天记录。
> - 执行时若与"另一会话正在改同一工作区"重叠，先在证据 README 记录 `git rev-parse HEAD` 与 `git status --porcelain` 行数，
>   并遵守 `.mvn-lock/` / 构建互斥约定（R-22）。
>
> 执行人：外部阻断项负责人（每人/项在台账行登记 owner）。所有时间建议同时记录 local（Asia/Shanghai）与 UTC。

## 0. 通用规则（所有 R 项共用）

### 0.1 状态词表（只允许这四种）

| 状态 | 含义 | 允许写成 |
|---|---|---|
| `已闭环` | 验收判据全部满足，且原始输出已归档 | 发布材料可写"已验证"（仅限该项覆盖范围） |
| `BLOCKED_EXTERNAL` | 前置依赖（集群/凭据/渠道/托管中间件/真实设备）不可用 | 必须保留在发布阻断清单，不得转绿灯 |
| `未验证` | 仓库内可做但尚未执行，或只做了 fixture/单测/静态检查 | 只能写成"未验证" |
| `部分闭环` | 同一项内部分子项已闭环（须逐子项列证据） | 逐子项标注，不得用"部分闭环"整体放行 |

### 0.2 证据格式与目录约定

每个子项建一个目录：`audit-evidence/20261020-external-<R编号>-<topic>/`，至少包含：

- `README.md`：执行时间（local+UTC）、HEAD、执行人、环境（集群 context / staging URL / 中间件版本）、
  **做了什么、没做什么、哪一条判据没过**；
- `commands.log`：逐条命令**原文** + 退出码；命令若含密钥，用 `<REDACTED>` 替换后再归档；
- `raw/`：命令原始输出（`kubectl get -o yaml`、SQL 结果、HTTP 响应头/体、manifest.json 等）；
- `manifest.json`（若为脚本产出）：脚本原始产物，不手改；
- `sha256sums.txt`（可选）：证据文件自身校验和。

**禁止**把浏览器截图单独当唯一证据（截图可附，但必须有原始命令输出）；**禁止**把 fixture/替身输出写成
`PASS_EXTERNAL`；**禁止**在证据里保留明文密钥/个人隐私。

### 0.3 回填台账方式（每项完成后必须做）

1. 更新本仓库**整改台账** `audit-evidence/20261020-remediation-ledger/README.md` 对应 `R-xx` 行：
   状态（用 §0.1 词表）+ 一句可复核结论 + 证据目录路径；
2. 若该项在 `docs/operations/V2-RELEASE-CHECKLIST.md` 有对应判据/签核格，同步回填（见各 R 项"回填"字段）；
3. 若涉及 RPO/RTO 目标（R-03），同步 `docs/architecture-v2/RPO-RTO.md §3.1` 对应 HA-x 行的"当前状态"；
4. 未通过/未执行完的，**保持原状态**并在台账"未闭环/受限清单"里补一句"当前缺什么"。

### 0.4 一票否决的复用

本手册任何一项未闭环时，`docs/operations/V2-RELEASE-CHECKLIST.md` 的 §0.1（SKIP 不算通过）、§0.2（无可用备份不得切换）、
§10（签核）与 §11（closure gate）仍然有效；**外部阻断项不能靠"其他项绿了"抵消**。

---

## 1. R-01：部署与审批（CI 有构建，部署/审批半截）

### 1.1 现状（2026-10-20 仓库事实）

- 已落地：`.github/workflows/ci-v2.yml` 的 `v2-image` job 在 **main push** 时构建
  `docker-v2/backend/Dockerfile` 并推送 GHCR，tag 为 `main` 与 `sha-<commit>`；
  文件内注释明确写"部署半截（拉镜像→k8s/compose 应用）需要部署目标与凭据拍板，未在此文件里假装存在"。
- 未（真实）落地：**没有启用过的 deploy run**（仓库侧骨架已存在，见下一条）、**没有 GitHub environment
  （required reviewers）审批配置**、**没有目标集群 kubeconfig**；
  `k8s-v2` 清单从未在真实集群 `apply`（`k8s-v2/README.md §7` 记录：本机只有 kubectl 客户端，未做 `--dry-run=server`）。
- **另有一个必须先解决的漂移**：CI 推送的镜像名是 `ghcr.io/gdpucanteen/feige-campus/v2-backend`（`ghcr.io/${github.repository}/v2-backend`），
  而 `k8s-v2/overlays/{staging,production}/kustomization.yaml` 里写的是 `ghcr.io/feige/feige-campus-v2-backend`。
  **两者不一致，直接 apply 会 ImagePullBackOff**。部署前必须用 `kustomize edit set image` 统一（见 1.4）。
- `v2-deploy-check.yml` 只做**清单层**校验（verify-deploy.ps1 + 渲染留档），不连集群、不部署。
- **2026-10-20 补：仓库侧部署/审批骨架已存在** `.github/workflows/cd-v2.yml`：仅 `workflow_dispatch`
  （inputs：environment=staging|production、image_digest 必填、image、dry_run 默认 true）；
  deploy job 级 `if: vars.V2_DEPLOY_ENABLED == 'true'` **默认关闭**（仓库变量未设置/为 false 时整条流水线
  不执行）；job 使用 `environment: ${{ inputs.environment }}` 承接 GitHub Environments 的 required reviewers。
  **该 workflow 从未在 GitHub runner 执行过**（无集群、无 kubeconfig、未配置 Environments/审批人），
  `kubectl apply` / `rollout` / environment 审批均**未实测**；启用前置见 §1.3，验收判据见 §1.5。

### 1.2 为什么仓库内无法完成

目标 Kubernetes 集群（staging/production）、其网络/证书/命名空间、集群侧镜像拉取凭据、GitHub environment
的 required reviewers 与 secrets 都属于仓库外的基础设施/人事配置；仓库内能做的只有清单、脚本、校验与本文档。

### 1.3 前置依赖（执行前逐项打勾）

- [ ] GHCR 上存在待部署镜像，且已记下 **tag 与 digest**（不要把 `main` 浮动 tag 直接发生产）；
- [ ] 目标集群 kubeconfig（最小权限 service account；staging 与 production 分开）；
- [ ] 集群命名空间 `feige-v2-staging` / `feige-v2-prod` 及 `feige-v2-backend-secret`（真实凭据，见 R-09）；
- [ ] 集群可拉 GHCR 私有镜像：`imagePullSecret`（PAT scope `read:packages`）；
- [ ] GitHub 仓库 Settings 有权限创建 Environments/secrets；
- [ ] 仓库变量 `V2_DEPLOY_ENABLED=true`（`.github/workflows/cd-v2.yml` 的 job 级开关；
      默认不存在 = 关闭，不会红也不会假绿）；
- [ ] 仓库 secret `KUBECONFIG_BASE64`（目标集群最小权限 SA 的 kubeconfig，`base64 -w0` 单行；
      **staging 与 production 必须分开配置**，不要把生产 kubeconfig 给 staging）；
- [ ] GitHub Environments 已建 `staging` / `production`，且 `production` 配置 **Required reviewers**
      （审批人不得同时是执行人；建议限制 deployment branches 为 main）；
- [ ] 生产环境变量集已就绪（`verify-deploy.ps1 -Environment production` 的 strict-config 必填集；R-05/R-09 联动）。

### 1.4 精确命令

#### A. 取镜像 tag/digest（构建机，有 docker）

```bash
# 1) 确认 CI 产出的 tag（示例：main / sha-<short>）
docker buildx imagetools inspect ghcr.io/gdpucanteen/feige-campus/v2-backend:main

# 2) 取 digest（二选一；均只读）
docker buildx imagetools inspect ghcr.io/gdpucanteen/feige-campus/v2-backend:main \
  --format '{{json .Manifest}}' | jq -r '.digest'
# 或：crane digest ghcr.io/gdpucanteen/feige-campus/v2-backend:main

# 3) 回读镜像内 revision label，确认与待发布 commit 一致
docker buildx imagetools inspect ghcr.io/gdpucanteen/feige-campus/v2-backend:main \
  --format '{{json .Image}}' | jq -r '.config.Labels["org.opencontainers.image.revision"]'
```

#### B. 在集群创建 GHCR 拉取 secret（一次性）

```bash
kubectl create namespace feige-v2-staging --dry-run=client -o yaml | kubectl apply -f -
kubectl -n feige-v2-staging create secret docker-registry ghcr-pull-secret \
  --docker-server=ghcr.io \
  --docker-username='<github-user>' \
  --docker-password='<PAT-with-read:packages>' \
  --dry-run=client -o yaml | kubectl apply -f -
# 注：当前 backend-deployment.yaml 未声明 imagePullSecrets；需在 overlay 增加 patch（属于清单变更，走 review），
# 否则集群拉私有镜像仍会失败。
```

#### C. 统一 image 名并钉 digest（仓库内，产生待 review 的清单改动）

```bash
# 以 production 为例；staging 同理。先确认当前 image 名：
kubectl kustomize k8s-v2/overlays/production | grep -n 'image:'

cd k8s-v2/overlays/production
# 用 digest 固定（推荐；digest 天然不可变）
kustomize edit set image feige-v2-backend=ghcr.io/gdpucanteen/feige-campus/v2-backend@sha256:<DIGEST>
# 若本机 kustomize 版本不支持 @sha256: 写法，直接编辑 kustomization.yaml 的 images 条目（kustomize v4+）：
#   images:
#     - name: feige-v2-backend
#       newName: ghcr.io/gdpucanteen/feige-campus/v2-backend
#       digest: sha256:<DIGEST>
# 本机无独立 kustomize CLI 时可用 `kubectl kustomize k8s-v2/overlays/production` 验证渲染。
cd -
git diff -- k8s-v2/overlays/production/kustomization.yaml   # 交给 review，勿直接提交
```

#### D. 部署前校验（不触集群的 + 触集群只读的）

```bash
# 1) 清单渲染 + 门禁（本机；production 默认 Strict）
pwsh -NoProfile -ExecutionPolicy Bypass -File scripts/v2/verify-deploy.ps1 -Environment production
#    期望：exit 0（本 shell 已注入生产变量时）；未注入时只允许 FAIL 在"环境变量缺失"，不得有清单结构 FAIL

# 2) 只读服务端渲染（需要 kubeconfig）
kubectl kustomize k8s-v2/overlays/production > /tmp/v2-prod-rendered.yaml
kubectl apply --dry-run=server -f /tmp/v2-prod-rendered.yaml

# 3) 一次性切换编排的 DryRun（会打印每一步判据，不碰环境）
pwsh -NoProfile -ExecutionPolicy Bypass -File scripts/v2/blue-green-deploy.ps1 \
  -Environment production -Topology k8s -DryRun \
  -Image ghcr.io/gdpucanteen/feige-campus/v2-backend@sha256:<DIGEST> \
  -BaseUrl https://v2-api.feige-campus.com
```

#### E. 执行部署（在维护窗口、写入口已关的前提下）

```bash
export KUBECONFIG=/path/to/prod-kubeconfig
kubectl config current-context           # 先确认是 production，不是 staging
kubectl apply -k k8s-v2/overlays/production
kubectl -n feige-v2-prod rollout status deployment/feige-v2-backend --timeout=300s
kubectl -n feige-v2-prod get pods -o wide
kubectl -n feige-v2-prod get events --sort-by=.lastTimestamp | tail -n 40

# 健康与迁移头
curl -fsS https://v2-api.feige-campus.com/api/v2/health/ready
curl -fsS https://v2-api.feige-campus.com/api/v2/health/migrations

# 正式切换编排（含停写→迁移校验→只读健康→开写→观察窗口→证据落盘）
pwsh -NoProfile -ExecutionPolicy Bypass -File scripts/v2/blue-green-deploy.ps1 \
  -Environment production -Topology k8s \
  -Image ghcr.io/gdpucanteen/feige-campus/v2-backend@sha256:<DIGEST> \
  -BaseUrl https://v2-api.feige-campus.com
```

#### F. GitHub environment + required reviewers（仓库 Settings → Environments）

1. 打开 `https://github.com/gdpucanteen/feige-campus/settings/environments`；
2. `New environment` 建 `staging` 与 `production` 两个环境；
3. `production` → `Required reviewers` 添加至少 1 名 reviewer（建议 2 名，且执行人不能自审）；
   `Deployment branches` 选 `Selected branches → main`；
   `Wait timer` 可设 0（V2 是一次性切换，等待窗口用停写/观察窗口控制，不靠 GitHub 计时器）；
4. 环境 secrets（建议名；与部署 job 对齐）：
   - `KUBECONFIG_BASE64`：`base64 -w0 < prod-kubeconfig > kubeconfig.b64` 的产物（只读、最小权限 SA）；
   - `K8S_NAMESPACE`：`feige-v2-prod` / `feige-v2-staging`；
   - `GHCR_PULL_USERNAME` / `GHCR_PULL_TOKEN`（若集群侧 secret 由 CI 维护）；
   - 其余生产变量按 R-09 清单进 **Environment secrets / KMS**，不进仓库变量；
5. 部署 workflow **已落地为独立文件** `.github/workflows/cd-v2.yml`（2026-10-20 补）：仅 `workflow_dispatch`、
   deploy job 级 `if: vars.V2_DEPLOY_ENABLED == 'true'` 默认关闭、`environment: ${{ inputs.environment }}`
   承接审批、`image_digest` 必填（sha256 格式校验）、`dry_run` 默认 true、证据 artifact 上传。
   **未在 GitHub runner 执行过**；启用前置见 §1.3，验收见 §1.5。
   下面这段是早先写在手册里的示意骨架，**仅作对照**，不要直接抄（它没有 digest 校验、没有默认关闭开关，
   kubeconfig 写法也未处理 base64 换行）：

```yaml
# 早期示意（已被 .github/workflows/cd-v2.yml 取代）：
deploy-production:
  needs: [v2-image]
  if: github.event_name == 'push' && github.ref == 'refs/heads/main'
  runs-on: ubuntu-latest
  environment: production          # ← 触发 required reviewers 人工批准
  permissions: { contents: read }
  steps:
    - uses: actions/checkout@v4
    - uses: azure/setup-kubectl@v4
      with: { version: 'v1.32.0' }
    - name: kubeconfig
      run: |
        echo "${{ secrets.KUBECONFIG_BASE64 }}" | base64 -d > "$RUNNER_TEMP/kubeconfig"
        echo "KUBECONFIG=$RUNNER_TEMP/kubeconfig" >> "$GITHUB_ENV"
    - name: deploy
      run: |
        kubectl apply -k k8s-v2/overlays/production
        kubectl -n "${{ secrets.K8S_NAMESPACE }}" rollout status deployment/feige-v2-backend --timeout=300s
```

### 1.5 验收判据（全部满足才算 R-01 部署半截闭环）

- [ ] 部署 commit = 镜像 `org.opencontainers.image.revision` label = 本次待发布 HEAD；
- [ ] `kustomize edit set image` 已把 overlay image 统一到 CI 实际推送名 + digest；`kubectl kustomize` 渲染结果里 image 正确；
- [ ] `kubectl apply --dry-run=server` 通过；
- [ ] `verify-deploy.ps1 -Environment production` 无非"环境变量缺失"类 FAIL；
- [ ] `kubectl rollout status` 成功、Pod Ready、`/api/v2/health/ready` 200、`/api/v2/health/migrations` 与本地 head 一致；
- [ ] GitHub environment required reviewer 的批准记录可在 run 页面看到（截图 + run URL 归档）；
- [ ] `.github/workflows/cd-v2.yml` 的成功 run URL 与证据 artifact 已归档（proves：workflow 在启用后
      真能走完 verify-deploy → 服务端 dry-run → apply → digest 固定 → rollout）；仅有文件不算通过；
- [ ] `blue-green-deploy.ps1` 全流程通过且证据在 `audit-evidence/cutover/<UTC>/`。

### 1.6 证据归档

`audit-evidence/20261020-external-r01-deploy/`：`README.md`、`commands.log`、`raw/`
（`imagetools-inspect.txt`、`image-revision-label.txt`、`kustomize-rendered.yaml`、`dry-run-server.txt`、
`rollout-status.txt`、`pods.txt`、`health-ready.txt`、`health-migrations.txt`、`blue-green-console.txt`）、
`github-environment-approval.png` + `github-run-url.txt`。

### 1.7 回填台账

- 台账 `R-01` 行 → `已闭环（部署/审批实测）`，写清 image digest、集群 context、批准人、证据目录；
- `V2-RELEASE-CHECKLIST.md §10` 运维签核格可签；
- 若只完成 staging、production 未做：状态写 `部分闭环`，production 仍 `BLOCKED_EXTERNAL`。

---

## 2. R-02：五角色发布签核（人工，不得代签）

### 2.1 现状

`docs/operations/V2-RELEASE-CHECKLIST.md §10` 的签核表目前**全空白**；台账 `R-02` 状态 `BLOCKED（人工）`。
签核是人事确认，AI/自动化不得代签；仓库内只能提供模板与证据清单。

### 2.2 为什么仓库内无法完成

签核需要**具体责任人**对"证据是否充分、条件是否可接受"做判断并留签名/时间；这是仓库外的人事行为。

### 2.3 前置依赖（签核会前必须齐备的证据包）

| 角色 | 签核项（CHECKLIST §10 原文） | 前置证据清单 |
|---|---|---|
| 后端 | §1 代码门禁 + §3 迁移 | 当轮 `mvn -B -ntp clean test`、`-Pintegration test` 输出 + `assert-surefire-ran`（单元/集成各一次，`--max-skipped=0`）、V2 门禁电池、`check-v2-migrations` 95/95、Failsafe/Surefire 报告（含 skipped 数） |
| 资金 | §3.1 备份自证 + §3.3 恢复演练 + §8 前四条告警 | `backup-v2.sh` 原始输出（非空、`CREATE TABLE` 数=库内基表数、sha256、`upload_state=ok`——真实对象存储见 R-04）、`recovery-drill.mjs` 全断言 PASS、`restore-drill.ps1` 真跑报告、告警规则与投递证据（R-05.2） |
| 运维 | §4 拓扑与凭据 + §5 密钥 + §6 开关 | `verify-deploy.ps1` staging/production 输出、R-03 HA 证据或书面接受单点、R-09 轮换记录、`k8s-v2` 部署证据（R-01）、能力开关逐条决策记录 |
| 前端 | §2 契约同步 + §7 客户端网关 | `check-contract-sync.mjs --json` PASS（现读 253 路径/313 操作）、`pnpm type-check`/`pnpm test` 输出、`X-Client-Version`/426 冒烟记录 |
| 测试 | §0.1 skipped=0 + §2 全门禁 + 性能基线不劣化 | `assert-surefire-ran` 两泳道 exit 0 + skipped=0、门禁电池 12/12、`PERFORMANCE-BASELINE.md` 对照与当轮读数、closure-summary 读法（§11） |

### 2.4 精确操作（签核会 + 留痕）

```text
1. 主持人准备：打印/共享 §10 表格与 §2.3 证据包索引（每条证据路径 + sha256 + 生成时间）；
2. 逐角色过项：每格只能填「通过 / 阻断 / 带条件通过」；带条件必须当场写出条件、责任人与关闭期限；
3. 记录：新建 audit-evidence/cutover/<UTC>/signoff.md，把 §10 表格原样复制并填入结论，附：
   - 每个角色对应的证据路径清单（不得写"见附件"而无路径）；
   - 无法到场的角色：必须有书面委托（记录委托人/被委托人/时间）；
4. 未签或阻断的项：写进台账「未闭环/受限清单」，不得用"默认通过"；
5. 签名：姓名（工号/邮箱）+ 时间（local + UTC）。
```

`signoff.md` 模板骨架：

```markdown
# V2 发布签核记录 — <环境> — <UTC 时间>
- 发布 commit：<sha>
- 镜像 digest：<sha256>
- 证据包：audit-evidence/cutover/<UTC>/（见 evidence-index.txt）

| 角色 | 项 | 结论 | 签名 | 时间(local/UTC) | 备注/条件 |
|---|---|---|---|---|---|
| 后端 | §1+§3 | 通过/阻断/带条件 | | | |
| 资金 | §3.1+§3.3+§8 | | | | |
| 运维 | §4+§5+§6 | | | | |
| 前端 | §2+§7 | | | | |
| 测试 | §0.1+§2+性能 | | | | |

## 带条件项登记（条件/责任人/关闭期限/证据）
- ...
```

### 2.5 验收判据

- [ ] §10 五格全部有"通过/阻断/带条件通过"结论；
- [ ] 每个"通过"都能在 `evidence-index.txt` 找到对应证据路径（与 §2.3 表格一致）；
- [ ] 带条件项的关闭条件、责任人、期限已登记进台账未闭环清单（不是只写签核格子）；
- [ ] `signoff.md` 与证据包已归档且含时间戳/签名。

### 2.6 证据归档 & 回填

- 目录：`audit-evidence/cutover/<UTC>/signoff/`（`signoff.md`、`evidence-index.txt`、各角色证据 hash 清单）；
- 回填：`V2-RELEASE-CHECKLIST.md §10` 表格 + 台账 `R-02`（`已闭环` 或 `带条件`，条件继续留在未闭环清单）。

---

## 3. R-03：数据层生产 HA（MySQL / Redis / RabbitMQ / ES）

### 3.1 现状（只登记，不可伪造）

- `k8s-v2/` **不含任何数据层对象**（无 StatefulSet/Operator/托管实例清单），只写死三组中间件 DNS 契约名
  （`k8s-v2/README.md §5`）；明确"当前清单没有证明任何数据层 HA"。
- `docker-v2/` 的 MySQL/Redis/RabbitMQ 全部单副本；`mysql-ha` profile 只是**同主机双容器**（同一故障域，不算 HA）；
  RabbitMQ 单节点 quorum 的"多数派=1"没有容错意义；ES 为单节点。
- 结论：核心账务 **RPO ≤5min / RTO ≤60min 在中间件层不成立**；当前只能承诺 `RPO-RTO.md §5` 的降级目标。
- 详细待决表与验收命令已登记在 `docs/architecture-v2/RPO-RTO.md §3.1`（HA-1~HA-5），本手册不重复抄表，
  **以 RPO-RTO §3.1 为唯一权威**；执行时按该表逐行补 owner/前置/原始输出。

### 3.2 为什么仓库内无法完成

托管实例/Operator、跨 AZ 网络、KMS 凭据、采购与 DBA/SRE 排班都在仓库外；仓库只能登记判据与拒绝伪造证据。

### 3.3 方案矩阵（选择一项后把选型写进证据 README）

| 组件 | 最小可用方案（二选一） | 备选/升级 | 必须留的证据 |
|---|---|---|---|
| MySQL | 托管主从（跨 AZ、半同步或等效 PITR） | Group Replication/Operator | `RPO-RTO §3.1 HA-1` 全部命令输出 + 主库故障切换演练耗时 |
| Redis | Sentinel（≥3 节点） | Cluster（≥3 主） | `HA-2` 命令 + kill master 后客户端重连与 P95 抖动记录 |
| RabbitMQ | ≥3 节点 quorum 集群（RF=3） | Operator/托管 | `HA-3` 命令 + 停 1 节点发布/消费不中断 + `quorum_status` members=3 |
| Elasticsearch | 多节点 + ≥1 replica | 托管 | `HA-4` 命令 + 索引删除→全量重建条数/抽样比对 |
| 应用接线 | HA-1~HA-4 完成后滚动切换 | — | `HA-5`：切换期间 `GET /api/v2/health/ready` 读数 + after 写探针无丢失 |

**已知前置缺口（必须先解决）**：`HA-4` 依赖 `search_index_build_run` 全量重建脚本，**当前未实现**
（RPO-RTO §3.1 已登记）。在该脚本落地前，ES 只能写"多节点/副本"静态证据，不能写"可重建"。

### 3.4 精确命令（逐项见 RPO-RTO §3.1；执行时把输出落盘）

```bash
# 通用：先确认连的是哪个实例（禁止在 prod 上跑演练命令而不记录 context/实例）
mysql -h <mysql-host> -u <user> -p -e 'SELECT @@hostname, @@version, @@gtid_mode, @@sync_binlog, @@innodb_flush_log_at_trx_commit;'
mysql -h <mysql-host> -u <user> -p -e 'SHOW REPLICA STATUS\G' | tee raw/mysql-replica-status.txt
mysql -h <mysql-host> -u <user> -p -e "SHOW STATUS LIKE 'Rpl_semi_sync%';"

# Redis
redis-cli -h <sentinel-host> -p 26379 SENTINEL master <master-name>
redis-cli -h <redis-host> -p 6379 INFO replication
redis-cli -h <redis-host> -p 6379 CLUSTER INFO    # Cluster 形态

# RabbitMQ
rabbitmqctl -n <node> cluster_status
rabbitmqctl -n <node> list_queues name type | grep quorum
rabbitmq-queues -n <node> quorum_status <queue-name>   # members 应为 3

# Elasticsearch
curl -fsS 'http://<es-host>:9200/_cluster/health?pretty'
curl -fsS 'http://<es-host>:9200/_cat/nodes?v'
curl -fsS 'http://<es-host>:9200/_cat/shards?v' | grep -v ' UNASSIGNED '
```

**故障切换演练必须真做**：停主→提升/重连→写探针→记录恢复时间与数据丢失窗口；只读命令的结果不能替代演练。

### 3.5 验收判据

- [ ] `RPO-RTO.md §3.1` 的 HA-1~HA-5 每一行都有带时间戳原始输出（不是"已配置"）；
- [ ] 至少一次真实主节点/节点故障切换演练，记录切换耗时与写丢失窗口；
- [ ] 应用侧 `HA-5`：readiness 在切换期间如实 DOWN/UP，写探针数据无丢失；
- [ ] 若选择"明确接受单点"：必须有书面决策（决策人/日期/影响范围）写进 RPO-RTO §3.1 与发布说明，
      **不得**同时写"HA 已就绪"。

### 3.6 证据归档 & 回填

- 目录：`audit-evidence/20261020-external-r03-ha/`（按组件分子目录 + `failover-drill/`）；
- 回填：`RPO-RTO.md §3.1` 的 HA-x"当前状态"列 + 台账 `R-03` 行；`V2-RELEASE-CHECKLIST.md §10` 运维签核引用本证据。

---

## 4. R-04：真实对象存储 / 跨故障域备份验证

### 4.1 现状

- `docker-v2/backup/Dockerfile` 已换为 `mysql:8.4 + rclone` 镜像（2026-10-20 修复 zip 目录名/`RCLONE_VERSION` 两个构建 bug 后 build 成功）。
- 已实测通过**上传分支**：148/148 表、254260B、rclone **local backend** 上传 + 读回 sha256 三方一致、`upload_state=ok`、exit 0
  （证据 `audit-evidence/20261020-r04-backup-image/`）。
- **未完成**：真实 S3/OSS/GCS 端点与跨区域桶未接（local backend 代替），即"跨故障域"实体证据仍缺。
- compose backup 服务已在 `docker-v2/docker-compose.yml` 的 `backup:` 段注入 `OBJECT_STORAGE_URI` / `OBJECT_STORAGE_ACCESS_KEY` / `OBJECT_STORAGE_SECRET_KEY`（空时脚本 exit 3）。

### 4.2 为什么仓库内无法完成

真实桶、跨故障域区域、访问密钥、桶策略（加密/版本化/生命周期/独立只读恢复凭据）都在仓库外；
本机 local backend 不能证明跨域。

### 4.3 前置依赖

- [ ] 真实桶（S3/OSS/COS/GCS 任一，S3 兼容），与业务库**不同故障域/地域**；
- [ ] 最小权限 writer 凭据（只允许写目标前缀 + 读回校验）；独立只读恢复凭据另备；
- [ ] 桶策略：SSE 加密、版本化、生命周期（按 RPO 保留）、禁止公共访问；
- [ ] `rclone` 能访问该桶（rclone.conf 或连接串；见 4.4 注）；
- [ ] `.env` 中 `OBJECT_STORAGE_*` 指向真实桶（**不写进仓库、不贴证据**）。

### 4.4 精确命令

```bash
# 0) 构建/确认备份镜像（首次或 Dockerfile 变更后）
docker compose -f docker-v2/docker-compose.yml --env-file docker-v2/.env build backup
docker run --rm --entrypoint /bin/sh feige-v2-backup:8.4-rclone -c 'rclone version; mysql --version'

# 1) 桶连通性探针（凭据只经环境；示例为 rclone 连接串，也可挂 rclone.conf）
docker run --rm \
  -e RCLONE_CONFIG_S3_TYPE=s3 \
  -e RCLONE_CONFIG_S3_PROVIDER=<AWS|Aliyun|Other> \
  -e RCLONE_CONFIG_S3_ACCESS_KEY_ID='<redacted>' \
  -e RCLONE_CONFIG_S3_SECRET_ACCESS_KEY='<redacted>' \
  -e RCLONE_CONFIG_S3_ENDPOINT='<https://...>' \
  feige-v2-backup:8.4-rclone rclone lsd s3:<bucket>/<prefix>

# 2) 真跑一轮备份（走 compose 网络连 MySQL；run 默认会拉起 depends_on 的 mysql/pushgateway）
docker compose -f docker-v2/docker-compose.yml --env-file docker-v2/.env \
  run --rm --entrypoint /bin/sh backup -c '/opt/v2/backup-v2.sh; echo "RC=$?"' 2>&1 | tee raw/backup-run.log

# 3) 读回 manifest 与远端校验和
docker compose -f docker-v2/docker-compose.yml --env-file docker-v2/.env exec backup \
  sh -c 'cat /backup/v2/manifest-*.json' | tee raw/manifest.json
docker volume ls | grep v2_backup   # 若容器已退出，用 volume 名挂载读取
# 远端（rclone 方式）：
rclone --config <rclone.conf> sha256sum s3:<bucket>/<prefix>/full-<stamp>.sql.gz | tee raw/remote-sha256.txt
# 远端（aws cli 方式）：
aws s3api head-object --bucket <bucket> --key <prefix>/full-<stamp>.sql.gz | tee raw/remote-head.json
aws s3 cp s3://<bucket>/<prefix>/full-<stamp>.sql.gz - | sha256sum | tee raw/remote-sha256.txt

# 4) 从对象存储取回并做一次真实恢复校验（走 restore-drill）
pwsh -NoProfile -ExecutionPolicy Bypass -File scripts/v2/restore-drill.ps1 \
  -Environment staging -ObjectStoreUri 's3://<bucket>/<prefix>' \
  -TargetSchema feige_campus_v2_drill_<stamp>
```

### 4.5 验收判据

- [ ] `backup-v2.sh` **exit 0**（不是 3：3 = 只有本地副本，按脚本定义不算可用备份）；
- [ ] manifest `upload_state: "ok"`、`sha256` 与 `size_bytes` 与本地/远端一致（三方比对）；
- [ ] 远端对象真实存在且可读回（`rclone sha256sum` 或 `aws s3 cp - | sha256sum` 与本地一致）；
- [ ] `restore-drill.ps1` 能从对象存储取回并通过 sha256 + 导入 + 对账（提供真实恢复耗时）；
- [ ] 桶策略与凭据最小权限证据（`aws s3api get-bucket-encryption/versioning/lifecycle` 或平台截图+命令）；
- [ ] 证据中无明文密钥。

### 4.6 证据归档 & 回填

- 目录：`audit-evidence/20261020-external-r04-real-object-storage/`：`README.md`、`commands.log`、
  `raw/backup-run.log`、`raw/manifest.json`、`raw/remote-sha256.txt`、`raw/restore-drill/`、
  `raw/bucket-policy.txt`（脱敏）；
- 回填：台账 `R-04` 行 → `已闭环（真实对象存储）`（跨域桶区域写清）+ `V2-RELEASE-CHECKLIST.md §3.1` 备份证据列。

---

## 5. R-05：外部能力（真实支付 / 通知 / 对象存储 / k8s 集群）

### 5.1 总则

这四项的仓库内证据边界：fixture / local sink / 静态清单都只能证明"接线与逻辑"，**不能证明真实外部链路**。
闭环标志是"**真实外部依赖 + 真实数据往返 + 可复核原始输出**"。四子项可以分别闭环、分别回填台账（逐项写状态）。

### 5.2 真实支付（微信支付/天阙，staging 真凭据 + 公网回调 + 小额实付/退款）

**前置**：staging 商户凭据（V2-PAYMENT-GO-LIVE 清单）；公网 HTTPS 回调域名直达 V2 nginx/ingress；
商户平台侧回调 URL 报备；回调源 IP 三层白名单同源（见 R-13）；小额资金账户与退款权限。

**命令**：

```bash
# 1) 注入凭据（只进 .env/Secret，不写仓库）后重启 backend
#    WECHAT_PAY_ENABLED / WECHAT_APP_ID / WECHAT_MCH_ID / WECHAT_API_V3_KEY /
#    WECHAT_MCH_SERIAL_NO / WECHAT_MERCHANT_PRIVATE_KEY_PEM / WECHAT_PLATFORM_CERT_PEM
#    PAYMENT_CALLBACK_URL / PAYMENT_CALLBACK_REFUND_URL / PAYMENT_CALLBACK_IPS
docker compose -f docker-v2/docker-compose.yml --env-file docker-v2/.env up -d --no-deps --build backend

# 2) 健康 + 真实小额下单/退款（按 V2-PAYMENT-GO-LIVE 步骤；微信侧扫真实付款码）
curl -fsS https://<staging-host>/api/v2/health/ready
# 下面 SQL 用到的口令变量只在当前 shell 从本地 .env 读取（不要把值写进命令历史/证据）
set -a; . docker-v2/.env; set +a
docker compose -f docker-v2/docker-compose.yml exec -T mysql mysql -uroot -p"$MYSQL_ROOT_PASSWORD" feige_campus_v2 -e \
  "SELECT id, tenant_id, process_state, received_at FROM payment_callback_inbox ORDER BY received_at DESC LIMIT 5;"
docker compose -f docker-v2/docker-compose.yml exec -T mysql mysql -uroot -p"$MYSQL_ROOT_PASSWORD" feige_campus_v2 -e \
  "SELECT id, state, amount_minor FROM payment_order ORDER BY created_at DESC LIMIT 5;"
docker compose -f docker-v2/docker-compose.yml exec -T mysql mysql -uroot -p"$MYSQL_ROOT_PASSWORD" feige_campus_v2 -e \
  "SELECT source_type, direction, amount_minor FROM money_ledger_entry ORDER BY occurred_at DESC LIMIT 20;"

# 3) 真实退款一笔，重复上面查询（refund_order / 回调 / 反向分录）

# 4) 外部验收 harness（HTTP 模式；fixture 模式不算）
FEIGE_PAYMENT_SANDBOX_TOKEN='<non-placeholder sandbox token>' \
FEIGE_PAYMENT_SANDBOX_CERT_SERIAL='<serial>' \
FEIGE_PAYMENT_SANDBOX_CERT_ROTATED_AT='<iso8601>' \
node scripts/v2/payment-sandbox-harness.mjs \
  --base-url https://<staging-host> --environment staging \
  --scenario create,signature,ip,replay,out-of-order,timeout,refund,withdrawal \
  --evidence-dir audit-evidence/20261020-external-r05-payment/harness
# 注：compensation/dlq 场景需要 FEIGE_PAYMENT_SANDBOX_DURABLE_EVIDENCE（真实 broker-worker 证据）才能开跑。
```

**通过标准**：真实支付→回调进件→订单 PAID→账本入账；真实退款→回调→订单 REFUNDED/账本反向分录；
金额/租户/商户号三处一致；harness 产出 `status: PASS_EXTERNAL`（production 环境且凭据真实时才是 `productionReady`）；
回调被白名单内来源接受、白名单外 403。证据：`manifest.json`（脱敏）+ SQL 输出 + 渠道账单流水（脱敏）。

### 5.3 真实通知投递（钉钉机器人）

**前置**：真实钉钉群机器人（webhook + 加签 secret 或自定义关键词），与生产/值班群一致；Alertmanager 可路由到 alertbridge。

```bash
# 1) 注入真实 webhook/secret 并重启告警栈的 bridge
#    ALERT_DINGTALK_ENABLED=true / ALERT_DINGTALK_WEBHOOK_URL=<real> / ALERT_DINGTALK_SECRET=<real>
docker compose -f docker-v2/docker-compose.yml --env-file docker-v2/.env up -d --no-deps alertbridge alertmanager prometheus
docker compose -f docker-v2/docker-compose.yml ps alertbridge alertmanager

# 2) 先跑仓内路由/抑制证据（会明示"真实 IM 未接"）
node scripts/v2/prove-alert-delivery.mjs   # 证据落 audit-evidence/alerts/<UTC>/manifest.json

# 3) 真投递一条测试告警（走真实 alertbridge→钉钉出口）
curl -fsS -X POST http://127.0.0.1:9093/api/v2/alerts -H 'Content-Type: application/json' -d '[{
  "labels": {"alertname": "V2ManualDeliveryProof", "severity": "critical", "instance": "staging"},
  "annotations": {"summary": "V2 真实通知投递手工验收 <UTC>", "runbook_url": "docs/architecture-v2/OBSERVABILITY.md#v2-alert-runbook"}
}]'

# 4) 回读 Alertmanager 状态 + 保留钉钉侧收条（消息截图/机器人回复 ID）
curl -fsS 'http://127.0.0.1:9093/api/v2/alerts' | tee raw/alertmanager-alerts.json
```

**通过标准**：真实钉钉群收到带 runbook_url、severity 正确的消息；`/api/v2/alerts` 状态 active/firing（收敛后 resolved）；
证据包含 Alertmanager 原始 JSON + 钉钉收条（截图/机器人消息 ID）+ 时间；**不要**把 local sink 的 manifest 当真实投递证据。

### 5.4 真实对象存储（应用链路）

备份侧见 R-04；应用侧需验证媒体对象真实往返。前置：`OSS_ENABLED=true` + 真实桶 + 桶 CORS（如前端直传）；
`rclone`/`aws` 可查桶。

```bash
# 1) 按 openapi 的 createMedia（POST /api/v2/media）创建对象并拿到 id
#    （请求体字段以 packages/api-contract/openapi.yaml#createMedia 为准；下面为骨架）
curl -fsS -X POST "https://<staging-host>/api/v2/media" \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -H "Idempotency-Key: $(uuidgen)" \
  -d '{"type":"<MediaType>","sizeBytes":<bytes>,"fileName":"probe.bin"}' | tee raw/create-media.json

# 2) 上传字节（H5 同源代理通道；或小程序直传预签名，按客户端形态选）
curl -fsS -X POST "https://<staging-host>/api/v2/media/$MEDIA_ID/bytes" \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/octet-stream" \
  --data-binary @probe.bin -o raw/upload-response.json -w '%{http_code}\n'
curl -fsS -X POST "https://<staging-host>/api/v2/media/$MEDIA_ID/complete" \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' | tee raw/complete.json

# 3) 回读：下载 URL 200 且内容 sha256 与本地 probe.bin 一致
curl -fsS "https://<staging-host>/api/v2/media/$MEDIA_ID/download-url" -H "Authorization: Bearer $TOKEN" | tee raw/download-url.json
# 按返回的签名 URL 下载（示例）
curl -fsS "$SIGNED_URL" -o raw/roundtrip.bin
sha256sum probe.bin raw/roundtrip.bin | tee raw/sha256.txt

# 4) 桶侧直接确认对象存在
rclone --config <rclone.conf> lsjson s3:<bucket>/<prefix> | tee raw/bucket-ls.json
```

**通过标准**：上传→complete→下载 200，回读字节 sha256 与上传一致；桶内真实对象可见；DB 媒体行状态与策略一致
（如需审核，按审核结论断言）；证据无明文 URL 签名/密钥。

### 5.5 k8s 集群 apply 与 staging 端到端

见 R-01 的部署步骤；本项验收聚焦"集群真实存在 V2 且在 staging 域名下可访问"：

```bash
kubectl config current-context
kubectl get nodes -o wide
kubectl -n feige-v2-staging get deploy,pods,svc,ingress
curl -fk https://v2-api.staging.feige-campus.internal/api/v2/health/ready

# 用真实 staging 跑 closure（把 V2_BASE_URL / V2_PAYMENT_BASE_URL 注入后）
V2_BASE_URL=https://v2-api.staging.feige-campus.internal \
V2_PAYMENT_BASE_URL=https://v2-api.staging.feige-campus.internal \
node scripts/v2/run-closure-gates.mjs --json --evidence-dir audit-evidence/20261020-external-r05-closure
```

**通过标准**：`closure-summary.json` 中 `payment-sandbox`/`product-acceptance`/`alert-delivery` 不再是
`BLOCKED_EXTERNAL`（`PASS`/`PASS_EXTERNAL`），且没有 `FAIL`；任何仍 `BLOCKED_EXTERNAL` 的 gate 逐条写明缺什么。

### 5.6 产品验收（真实设备 fixture）补充说明

`product-acceptance.mjs` 的"真实设备"验收需要**认证过的真机 fixture + 带外 attestation**：
fixture 必须含 `search/messaging/tenant/verification` 全部布尔 + `provenance.authenticated/realDevice/environment`
+ 环境变量 `V2_PRODUCT_ACCEPTANCE_ATTESTATION`（带外签发）。未提供时为 `BLOCKED_EXTERNAL`（不是通过）。
手册要求：真机验收执行人按该脚本只读要求准备 fixture，输出 `VERIFIED`（staging）或 `productionProof`（production）
才可回填；不得用 fixture 模式或手写 JSON 冒充。

### 5.7 证据归档 & 回填（逐子项）

- 目录：`audit-evidence/20261020-external-r05-payment/`、`-r05-notification/`、`-r05-object-storage/`、`-r05-k8s/`，
  各自 `README.md` + `commands.log` + `raw/` + 脱敏说明；
- 回填：台账 `R-05` 行按子项写（例：`部分闭环（支付✔/通知✔/OSS✘/k8s✘）`，✘ 写缺什么）；
  `V2-RELEASE-CHECKLIST.md §10` 资金/运维签核引用；`§11` closure 证据路径。

---

## 6. R-09：staging 共享凭据轮换 + 平台侧吊销

### 6.1 现状

- staging 凭据目前主要沉淀在**本机 gitignored 文件**（`docker-v2/.env`、`docker/monitoring/.env`、
  `docker/monitoring/mysqld-exporter.my.cnf` 等）；台账 `R-09` 状态 `BLOCKED（人工）`。
- `.env` 本地化与 R-10 门禁已完成（5 个本地 env 已从 git 跟踪移除、`check-env-tracking.mjs` 已接入 CI），
  这解决了"凭据进仓库"的一半；**轮换与吊销仍需人工**。
- 与生产不同构的凭据（staging 专用）是硬要求：**任何 staging 凭据都不得与生产共用**。

### 6.2 需要轮换的键（只列键名，值一律不写；以 `.env.example` / 配置文件现读为准）

| 分组 | 键名 | 出现位置 | 轮换后影响 |
|---|---|---|---|
| 数据库 | `MYSQL_ROOT_PASSWORD`、`FEIGE_APP_PASSWORD`、`MYSQL_REPLICATION_PASSWORD`、`V2_DRILL_MYSQL_PWD` | `docker-v2/.env`、`docker/monitoring/mysqld-exporter.my.cnf`、KMS/Secret | 连接中断；须同轮更新所有消费方 |
| Redis | `REDIS_PASSWORD` | `.env`、`docker/monitoring/.env` | Redis/exporter、限流兜底路径 |
| RabbitMQ | `RABBITMQ_USER`、`RABBITMQ_PASSWORD` | `.env`、KMS/Secret | 事件消费/outbox 投递 |
| ES | `ES_PASSWORD`、`ES_APP_PASSWORD`、`ES_USERNAME` | `.env`、KMS/Secret | 搜索降级（若启用） |
| 应用密钥 | `JWT_ACCESS_SECRET`、`JWT_REFRESH_SECRET`、`PHONE_HMAC_SECRET`、`SCHOOL_ENCRYPT_AES_KEY` | `.env`、KMS/Secret | **JWT 轮换使现有会话/refresh 全部失效**；HMAC/AES 需与存量数据兼容策略（见 6.4） |
| 微信支付 | `WECHAT_API_V3_KEY`、`WECHAT_MCH_SERIAL_NO`、`WECHAT_MERCHANT_PRIVATE_KEY_PEM`、`WECHAT_PLATFORM_CERT_PEM` | KMS/Secret（内联 PEM/base64，不是文件路径） | 支付/回调验签；证书/密钥需商户平台换发窗口 |
| 微信登录 | `FEIGE_V2_IDENTITY_WECHAT_APP_SECRET`、`FEIGE_V2_IDENTITY_WECHAT_APP_ID` | KMS/Secret | 小程序登录 |
| 天阙 | `TIANQUE_MCH_ID`、`TIANQUE_MERCHANT_KEY` | `.env`、KMS/Secret | 天阙回调验签 |
| 短信/推送/AI | `SMS_AUTH_TOKEN`、`PUSH_AUTH_TOKEN`、`AI_GATEWAY_API_KEY` | `.env`、KMS/Secret | 对应外部能力 |
| 对象存储 | `OSS_ACCESS_KEY`、`OSS_SECRET_KEY`、`OBJECT_STORAGE_ACCESS_KEY`、`OBJECT_STORAGE_SECRET_KEY` | `.env`、KMS/Secret | 媒体/备份上传（R-04） |
| 告警 | `ALERT_DINGTALK_WEBHOOK_URL`、`ALERT_DINGTALK_SECRET`、`GRAFANA_ADMIN_PASSWORD` | `.env`、`docker/monitoring/.env`、Compose env | 告警送达/看板登录（R-05.3） |
| 监控 | `MYSQL_MONITOR_PASSWORD`、`FEISHU_WEBHOOK_URL`、`DINGTALK_WEBHOOK_URL` | `docker/monitoring/.env`、`mysqld-exporter.my.cnf` | 监控指标/旧 webhook 渠道 |
| 可观测外发 | `SENTRY_DSN` | `.env` | 前端错误上报（如启用） |

> 说明：`WECHAT_APP_SECRET`、`WECHAT_CERT_PATH`、`WECHAT_PRIVATE_KEY_PATH`、`PAYMENT_CALLBACK_IP_WHITELIST`、
> `TRUSTED_PROXY_PREFIXES` 是 V1 遗留/已删除键（见 CONFIGURATION §3.6/§5），**不在本轮轮换清单**；
> 真实回调 IP 用 `PAYMENT_CALLBACK_IPS`（R-13）。

### 6.3 轮换顺序（务必按序，避免"轮换到一半全站不可用"）

1. **冻结变更 + 备份证据**：公告维护窗口；先跑一次 `verify-deploy.ps1 -Environment staging` 与 `backup-v2.sh`，
   记录基线（证明轮换前系统是好的）；
2. **平台侧先签发新凭据**（旧凭据先不吊销）：微信商户平台 APIv3 key/证书、天阙密钥、钉钉/飞书新机器人、
   SMS/PUSH/AI/OSS 新 token——平台侧操作每步记录时间与操作人；
3. **中间件口令**：MySQL 建/改账号口令（新口令可先并存测试）→ Redis → RabbitMQ → ES；
   每改一项立即用新口令跑连通性探针（`mysql -e 'select 1'`、`redis-cli ping`、`rabbitmqctl status`、`curl ES`）；
4. **应用密钥**（JWT/HMAC/AES）：生成新值（`openssl rand -base64 48`，按各键长度要求）→ 写入 KMS/Secret →
   **在维护窗口内重启 backend**（JWT 轮换会让所有会话失效，需提前通知并准备重新登录/刷新策略）；
5. **外部能力 token**：短信/推送/AI/OSS → 重启/滚动；
6. **监控与告警**：更新 `docker/monitoring/.env`/compose/Secret → 重启 alertbridge/alertmanager/导出器 → 发测试告警；
7. **全链验证**（见 6.5），通过后才吊销旧凭据/旧 webhook；
8. **吊销与撤销**：旧 DB/Redis/Rabbit/ES 账号口令、旧 JWT 密钥、旧 API token、旧钉钉/飞书机器人 webhook
   （平台侧删除/停用）、旧证书；最后确认旧值全部不可用（负例测试）。

### 6.3a 图片读取版本切换时废止旧对象存储签名 URL

此步骤是部署到图片同源代理读取路径时的一次性切换工作。它用于撤销升级前已签发、仍可绕过学校 `forum.detail` 读权限的 S3 URL，**不在每次学校策略发布时轮换对象存储密钥**。V2 图片下载接口返回 `/api/v2/media/{id}/content`，每次下载请求会重新检查当前读者、媒体归属及论坛动作。

1. **盘点并停旧签发方。** 记录旧对象存储 IAM user/access key 标识、所有使用该凭据的 backend/worker/导出服务，以及最长 GET/PUT 签名有效期。停止所有旧 backend、后台任务及仍可签发旧凭据 URL 的服务，排空请求和后台任务，确认旧实例无法重启或继续签发。若先让新实例上线但旧实例仍能运行，旧签名仍会被创建，不能继续切换。
2. **准备新主体。** 在目标对象存储创建新 IAM user/access key，授予应用所需的桶级对象读写、删除和列举权限，按实际能力最小化权限。将新凭据写入 staging/production 各自的 Secret/KMS，不在仓库、命令输出或审计正文写 secret。目标 provider 若不能并存新旧用户，须先制定短维护窗口的存储端变更方案。
3. **新凭据上线并验证。** 将所有应用和 worker 切到新凭据后启动。验证 ready、媒体上传/complete、同源图片 GET、认证材料存取、履约证据和导出所需路径。通过 `GET /api/v2/media/{id}/download-url` 检查图片 URL 为同源 `/api/v2/media/{id}/content`，读者权限拒绝时返回非 2xx 且响应不含图片字节，内容作者仍可读取。确认所有仍运行的实例都使用新凭据并且没有旧签发者。
4. **禁用旧主体并验证失效。** 通过目标对象存储管理接口禁用/删除旧 user/access key，不只从 Secret 删除旧值。用切换前保存的旧 GET URL 和待上传 PUT URL 直接请求对象存储，分别确认失败且不返回/写入对象字节。provider 可返回非空 XML/JSON 错误信封，验收点是非成功状态、旧图片/对象字节不可读、旧 PUT 未写入对象。记录主体禁用回执、请求状态、对象读写验证与时间戳。
5. **恢复学校策略写入。** 上述旧签名失败、新凭据应用读写成功、同源代理权限拒绝、作者读取均通过后，才解除策略写入维护闸并开放学校管理员的发布操作。后续策略变更仅依赖同源媒体代理逐请求授权，不触发全局对象存储凭据轮换。

旧 URL 失效后的恢复入口：图片重新请求 `GET /api/v2/media/{id}/download-url`，调用方使用返回的代理 URL；本人待处理学生认证通过 `POST /api/v2/verifications/{id}/evidence-upload-url` 以当前 `expectedVersion`/`evidenceVersion` 重签上传位，再上传 `evidence-bytes` 并确认当前版本；管理员证据预览和履约证据通过对应业务 GET 重新授权、重新取得 URL；导出任务通过导出任务状态/下载入口重新生成或获取链接。待上传槽若已经过期或被清理，按认证业务的当前冲突响应新建证据版本，不复用旧 PUT URL。轮换会使旧认证预览、导出地址等所有由旧 IAM 凭据签出的链路同时失效，应通知仍持有这些 URL 的客户端重新读取。

**适配器边界。** 本地 Testcontainers MinIO 以官方 `mc admin user disable` 实际停用 IAM user，验证旧 URL 返回 `403 InvalidAccessKeyId` 且不含原 PNG，证明该 provider 的用户撤销行为。AWS S3、兼容存储、CDN 缓存和经第三方转发的 URL 需在目标环境确认撤销传播和缓存行为；若 provider 无法即时撤销单个主体凭据，必须在发布计划中采用其支持的 access-key/user 撤销机制并实测旧 URL。未做生产/staging 凭据操作，不将本地 MinIO 结果记作目标环境证据。

### 6.4 兼容性注意（做错会丢数据/赶走用户）

- **加密类密钥**（`PHONE_HMAC_SECRET`、`SCHOOL_ENCRYPT_AES_KEY`）不是"换掉就完"：存量密文/索引依赖旧密钥。
  轮换前必须有**双写/重加密迁移方案**（新写用新密钥、旧数据后台重加密；或按项目约定走 KMS 多版本解密），
  未设计好前**不得轮换**（这类项在台账里单独标"需数据迁移窗口"）。
- **JWT 密钥轮换**：所有 access/refresh 失效 → 用户重新登录；若不允许强制重登，需双密钥验证过渡（旧密钥只验发，
  新密钥签发，过渡期双开）——当前代码是否支持双密钥需先核实，不支持就按"强制重登 + 公告"处理。
- **微信支付 APIv3 key/商户证书**：换发与生效存在平台侧窗口，回调可能短时验签失败；必须选低峰并准备重放
  （`payment_callback_inbox` 重放机制）；旧平台证书保留到全部节点切换完成。
- staging 与 production 凭据必须不同构（不同值、不同平台应用/商户号），轮换记录分别登记。

### 6.5 验证命令（轮换后必须全跑）

```bash
# 1) 配置与清单门禁
pwsh -NoProfile -ExecutionPolicy Bypass -File scripts/v2/verify-deploy.ps1 -Environment staging
node scripts/v2/check-env-tracking.mjs          # env 未被误跟踪

# 2) 连接性（应用账号 feige_v2_app；口令只经容器内 MYSQL_PWD 环境变量，不落命令行）
docker compose -f docker-v2/docker-compose.yml exec -T -e MYSQL_PWD="$FEIGE_APP_PASSWORD" mysql \
  sh -c 'mysql -ufeige_v2_app -e "SELECT 1;"'
docker compose -f docker-v2/docker-compose.yml exec redis redis-cli -a "$REDIS_PASSWORD" ping
docker compose -f docker-v2/docker-compose.yml exec rabbitmq rabbitmqctl status
curl -fsS http://127.0.0.1:9200/_cluster/health    # 若启用 ES

# 3) 应用
curl -fsS http://127.0.0.1:8082/actuator/health/readiness
# 登录 + 刷新 token（真实账号）→ 200；旧会话应失效（JWT 轮换场景）

# 4) 备份与告警
docker compose -f docker-v2/docker-compose.yml exec backup sh -c '/opt/v2/backup-v2.sh; echo RC=$?'
node scripts/v2/prove-alert-delivery.mjs          # 告警路由/出口（真实 IM 见 R-05.3）

# 5) 负例：旧凭据/旧 webhook 必须失败
#    （旧 DB 口令连接应报 Access denied；旧钉钉 webhook 应 404/失效）
```

### 6.6 证据归档 & 回填

- 目录：`audit-evidence/20261020-external-r09-credential-rotation/`：`README.md`（谁/何时/轮换了哪些键名/旧值吊销时间）、
  `commands.log`、`raw/`（各验证输出、脱敏）、`revocation/`（平台侧吊销记录截图/工单号）；
- 回填：台账 `R-09` → `已闭环`（或 `部分闭环`，未轮换项列明）；`V2-RELEASE-CHECKLIST.md §5/§10` 运维签核引用。

---

## 7. R-13：k8s ingress 源 IP 白名单注解（三层同源）

### 7.1 现状（2026-10-20）

- 应用层：`CallbackIpAllowlistFilter` 已实现并测试（读 `feige.v2.payment.callback-ips` ← `PAYMENT_CALLBACK_IPS`，
  仅作用于 `/api/v2/callbacks/**`，**fail-closed**：空配置一律 403，注册在认证过滤器之前）。
- compose/边缘层：`docker-v2/nginx/includes/callback-ip.inc` 存在（当前 `deny all` + 注释示例 allow），
  `location ~ ^/api/v2/callbacks/` include 它，但**部署时必须手填与 `PAYMENT_CALLBACK_IPS` 同源的 CIDR**。
- **k8s 侧：已接线（清单侧）**——新增 `k8s-v2/overlays/production/callbacks-ingress.yaml`（独立 Ingress
  `feige-v2-callbacks`，同 host、只承载 `/api/v2/callbacks`，`whitelist-source-range` 占位
  `REPLACE_ME_PAYMENT_CALLBACK_CIDRS` 待注入真实 CIDR），并加入 production kustomization resources。
  `scripts/v2/verify-deploy.ps1` 新增 **R-13b** 静态判据：占位/缺注解/出现 `/api/v2` 全站路径都会 FAIL；
  本机正例（临时注入 `203.0.113.0/24`）→ R-13b PASS、负例（恢复占位）→ R-13b FAIL，证据
  `audit-evidence/20261022-r13-callback-ingress/`。
- 因此 k8s 形态现在具备「边缘 ingress 白名单（清单已接线）+ 应用层 fail-closed」两层；compose 是
  nginx+应用两层；距"三层同源"仍缺**真实 CIDR 注入 + 真集群生效验证**（外部）。

### 7.2 仓库内已完成 vs 仍需外部执行

- **仓库内已完成（2026-10-22）**：独立 Ingress 清单、production kustomization 接线、`verify-deploy` R-13b
  静态判据（正/负例验证）、文档与验收命令更新；模板占位保证未注入 CIDR 时 production 校验 FAIL（fail-closed）。
- **仍需外部执行**：`whitelist-source-range` 的值来自微信支付/天阙官方公告的真实回调 CIDR（且会随公告更新）；
  真实 ingress-nginx 集群生效、DNS/TLS、控制器真实客户端 IP 链（`use-forwarded-headers`/`proxy-real-ip-cidr`）
  与白名单外 403/白名单内放行的实测，仍必须在目标集群完成。

### 7.3 落点与同源要求（三层）

| 层 | 落点 | 值来源 | 当前状态 |
|---|---|---|---|
| 边缘（compose） | `docker-v2/nginx/includes/callback-ip.inc` 的 `allow` 行 | `PAYMENT_CALLBACK_IPS` 同一组 CIDR | 占位 `deny all`，待部署时填写 |
| 边缘（k8s） | 独立 Ingress `feige-v2-callbacks` 的 `nginx.ingress.kubernetes.io/whitelist-source-range` 注解（`k8s-v2/overlays/production/callbacks-ingress.yaml`） | 同上 | **清单已接线；真实 CIDR 占位，R-13b 判据拦截** |
| 应用 | `PAYMENT_CALLBACK_IPS` → `feige.v2.payment.callback-ips` → `CallbackIpAllowlistFilter` | 同上 | 已实现，fail-closed |
| 验签（不替代白名单） | 微信平台证书验签 / 天阙 MD5 验签 | 渠道证书/密钥（R-09） | 与白名单互补，互不替代 |

**同源检查**：三层 CIDR 必须逐条一致，并记录来源（官方公告 URL + 抓取日期）。改一层必须三层同轮改；
`verify-deploy.ps1` 的「R-13 部署接线」判据覆盖 compose env + k8s ConfigMap 的 `PAYMENT_CALLBACK_IPS`/
admin-required；2026-10-22 起新增 **R-13b** 判据直接核对 ingress 注解（占位/缺注解/全站路径均 FAIL），
因此清单漂移会在 deployment gate 暴露，而不是只靠人工 review。

### 7.4 精确操作

#### A. docker-v2 边缘层

```bash
# 1) 编辑 include（手写；不读 env）：只改 allow 行，保留末尾 deny all
#    docker-v2/nginx/includes/callback-ip.inc
#      allow <CIDR-1>;
#      allow <CIDR-2>;
#      deny all;
docker compose -f docker-v2/docker-compose.yml exec nginx nginx -t
docker compose -f docker-v2/docker-compose.yml exec nginx nginx -s reload

# 2) 验证（从白名单外源请求应 403；白名单内源应到达应用层——签名错则是 4xx 但非 403）
curl -sk -o /dev/null -w '%{http_code}\n' -X POST https://<staging-host>/api/v2/callbacks/wechat/pay -d '{}'
```

#### B. k8s ingress 层（新增独立 Ingress；注解是 **Ingress 级**，不能按 path 设）

```yaml
# 建议文件：k8s-v2/overlays/<env>/callbacks-ingress-patch.yaml（或独立 resource；走清单 review）
# 关键点：单独一个 Ingress 只承载回调前缀，whitelist 注解只影响这个 Ingress；
#         同一 host 的路由由 ingress-nginx 按最长前缀合并（/api/v2/callbacks 优先于 /api/v2）。
apiVersion: networking.k8s.io/v1
kind: Ingress
metadata:
  name: feige-v2-callbacks
  namespace: feige-v2-prod            # staging 用 feige-v2-staging
  annotations:
    nginx.ingress.kubernetes.io/whitelist-source-range: "<CIDR-1>,<CIDR-2>"   # 与 PAYMENT_CALLBACK_IPS 逐条一致
    nginx.ingress.kubernetes.io/ssl-redirect: "true"
spec:
  ingressClassName: nginx
  tls:
    - hosts: [v2-api.feige-campus.com]
      secretName: feige-v2-tls
  rules:
    - host: v2-api.feige-campus.com
      http:
        paths:
          - path: /api/v2/callbacks
            pathType: Prefix
            backend:
              service: { name: feige-v2-backend, port: { name: http } }
```

```bash
export KUBECONFIG=<prod-kubeconfig>
kubectl kustomize k8s-v2/overlays/production > /tmp/render.yaml && grep -n 'whitelist-source-range' /tmp/render.yaml
kubectl apply --dry-run=server -k k8s-v2/overlays/production
kubectl apply -k k8s-v2/overlays/production
kubectl -n feige-v2-prod get ingress feige-v2-callbacks -o yaml | tee raw/callbacks-ingress.yaml
```

#### C. 真实客户端 IP 链（否则白名单会看错 IP）

- ingress-nginx 默认用连接源 IP；前面还有 L4/L7 负载均衡时，必须让控制器识别真实 IP：
  设置控制器 ConfigMap（**全局，不是 Ingress 注解**）`use-forwarded-headers: "true"`、
  `proxy-real-ip-cidr: "<LB 网段>"`（或 `enable-real-ip` + `real-ip-header`），并确保 LB 传入/覆写 XFF；
- 后端 `server.forward-headers-strategy=native` + `server.tomcat.remoteip.internal-proxies`：
  若 ingress↔backend 网段不在默认 RFC1918 内，用 `SERVER_TOMCAT_REMOTEIP_INTERNAL_PROXIES` 覆盖
  （`k8s-v2/base/backend-configmap.yaml` 已登记该链路口径；V2 **不读** `TRUSTED_PROXY_PREFIXES`）；
- 验证：从集群外/白名单外真实来源请求应 403；从白名单来源请求应通过边缘（到应用层后按验签结果 4xx/2xx）。
  用 `kubectl -n ingress-nginx logs deploy/ingress-nginx-controller | grep <traceId>` 对照。

### 7.5 验收判据

- [ ] 三层 CIDR 逐条一致（记录来源公告 URL+日期）；
- [ ] compose：`nginx -t` 通过、reload 成功；白名单外 403 / 白名单内到达应用层（非 403）；
- [ ] k8s 清单：`callbacks-ingress.yaml` 占位替换为真实 CIDR 后，`kubectl kustomize k8s-v2/overlays/production`
  渲染含 whitelist 注解，且 **R-13b 判据 PASS**（清单已就绪；`kubectl get ingress` 实测待集群）；
- [ ] 应用层：`PAYMENT_CALLBACK_IPS` 空 → 403（fail-closed）；填写后命中 200/验签 4xx、不命中 403（已有隔离运行证据
  `audit-evidence/20261020-r13-runtime/`，staging/集群需重跑一遍）；
- [ ] `verify-deploy.ps1 -Environment production` 的 **R-13 + R-13b** 判据均通过（R-13b 已实现并正/负例验证）；
- [ ] 三层同源记录写进发布说明（来源公告 + 更新日期 + 审核人）。

### 7.6 证据归档 & 回填

- 仓库侧已归档：`audit-evidence/20261022-r13-callback-ingress/`（清单、R-13b 判据、staging/goal 正负例日志）；
- 外部执行后归档目录：`audit-evidence/20261020-external-r13-ingress-whitelist/`：`README.md`、`commands.log`、
  `raw/nginx-t.txt`、`raw/callbacks-ingress.yaml`、`raw/curl-matrix.txt`（允许/拒绝两组）、`raw/cidr-source.txt`；
- 回填：台账 `R-13` 行（把"k8s ingress 注解未接线"更新为已闭环并附证据）；`V2-RELEASE-CHECKLIST.md §5.1`
  两个勾选框打勾 + 发布说明登记 CIDR 来源。

---

## 8. 附录

### 8.1 执行顺序建议（有依赖关系）

```text
R-09 前置（凭据轮换）──▶ R-01（部署/审批）──▶ R-05.4（k8s apply）──▶ R-05 支付/通知/OSS 真实验证
R-03（HA）可与 R-01 并行，但必须先于"生产切换"签核
R-04（真实对象存储）先于 R-02 资金签核（备份链路自证）
R-13（ingress 白名单）先于真实支付回调验收（否则回调会被边缘拒）
R-02 签核放在最后：五角色证据包齐全后一次签
```

### 8.2 台账回填模板（直接粘到 `audit-evidence/20261020-remediation-ledger/README.md` 对应行）

```markdown
| R-xx | <风险标题> | P0/P1 | **已闭环（<外部实测类型>）** | 执行人=<name>；时间=<UTC>；环境=<集群/域名/中间件版本>；证据 `audit-evidence/<dir>/README.md`；关键读数=<digest/副本数/sha256/消息ID 等> |
```

未闭环时写 `**BLOCKED_EXTERNAL（缺 <具体依赖>）**`，并在"未闭环/受限清单"补一条"当前缺什么、找谁解锁"。

### 8.3 相关文件索引

- 发布判据与签核：`docs/operations/V2-RELEASE-CHECKLIST.md`（§0 一票否决、§3 备份/迁移/恢复、§5.1 R-13 部署前置、§10 签核、§11 closure）
- 恢复目标与 HA 待决表：`docs/architecture-v2/RPO-RTO.md`（§3.1 HA-1~HA-5、§4 RTO 预算、§5 降级声明、§6 演练节奏）
- 支付接入：`docs/operations/V2-PAYMENT-GO-LIVE.md`
- 恢复演练：`docs/operations/V2-RECOVERY-DRILL.md`、`scripts/v2/recovery-drill.mjs`、`scripts/v2/restore-drill.ps1`
- 备份脚本：`scripts/v2/backup-v2.sh`、`docker-v2/backup/Dockerfile`、`docker-v2/docker-compose.yml` 的 `backup:` 段
- 部署/编排脚本：`scripts/v2/verify-deploy.ps1`、`scripts/v2/blue-green-deploy.ps1`
- k8s 清单与限制：`k8s-v2/README.md`（§2 渲染部署、§5 中间件、§6 停写、§7 校验记录、§9 Java 侧待补）
- 观测/告警契约：`docs/architecture-v2/OBSERVABILITY.md`（§7 实现待补、§8 告警送达真实状态）
- 整改台账：`audit-evidence/20261020-remediation-ledger/README.md`
- 权威审计：`audit-report/feige-campus-全维度审查报告-2026-10-20.html`、`audit-report/report-source.md`
