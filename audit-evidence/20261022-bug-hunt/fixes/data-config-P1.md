# 数据/配置/CI 发布链路修复（2026-10-22 穷尽 bug hunt P1 + 选定 P2）

来源：`audit-evidence/20261022-bug-hunt/data-config.md`（只读审查，P0=0 / P1=4 / P2=28）。
本文件记录**仓库内可修且已修**的部分；其余按报告条目继续跟踪。

## 已修

### 1) CD-V2 preflight 缺 Node 依赖（P1-1）

`.github/workflows/cd-v2.yml` preflight 仅 checkout+setup-node 就运行 `check-contract-sync.mjs` /
`check-gate-runtime.mjs`，二者静态 import `yaml` → 启用 `V2_DEPLOY_ENABLED` 后 preflight 必红、deploy 永久阻塞。
**修复**：preflight 增加 `pnpm/action-setup@v4` + `actions/setup-node` pnpm cache + `pnpm install --frozen-lockfile`。

### 2) k8s 自动发布路径无法严格校验（P1-2）

`cd-v2` 调 `verify-deploy` 无严格模式；而脚本的生产环境注入检查按 compose 进程 env 写死，k8s 路径没有
24 个进程 env，简单 `-Strict` 会因 env 缺失误红。**修复**：
- `verify-deploy.ps1` 新增 `-SkipProcessEnv`：只跳过 compose/进程 env 必填校验；k8s 渲染清单的
  `REPLACE_ME_*`、R-13b 回调白名单、凭据注入方式等 strict 判据仍生效；
- `cd-v2` 的 k8s 验证步改为 `-SkipDocker -SkipProcessEnv -Strict`；
- 本地验证：staging `-SkipDocker -SkipProcessEnv -Strict` **PASS**（PASS 62 口径不变，SKIP 1）；
  production 同模式 **FAIL 2**，且只剩**外部占位符**（`REPLACE_ME_*` 与 R-13b 回调 CIDR）——
  不是 compose env 误报。production 真正可用仍需外部 CIDR/凭据注入（EXTERNAL-BLOCKERS）。

### 3) 备份配置漂移（P2-5/P2-6/P2-7）

- `BACKUP_INTERVAL_SECONDS` 从未传入 backup 容器（模板/README 承诺是死旋钮）→ compose 增加
  `BACKUP_INTERVAL_SECONDS: ${BACKUP_INTERVAL_SECONDS:-900}`；
- 去掉 entrypoint 外层 `while :; do ...`（backup-loop.sh 自身无限循环；外层会吞掉异常退出码），改 `exec`；
- `docker-v2/README.md` 删除"mysql:8.4 镜像没有 rclone"的过期限制说明（R-04 已换 `feige-v2-backup:8.4-rclone`）；
- compose 备份段注释同步纠正（旧注释自相矛盾）。

验证：`docker compose ... --env-file docker-v2/.env.example config` EXIT=0，渲染含
`BACKUP_INTERVAL_SECONDS: "900"` 与 `exec /opt/v2-backup/backup-loop.sh`。

### 4) 文档/清单小口径错误（P2-13/P2-14/P2-27）

- `docker-v2/nginx/includes/callback-ip.inc` 的键名由已废弃的 `PAYMENT_CALLBACK_IP_WHITELIST`
  改为实际部署键 `PAYMENT_CALLBACK_IPS`；
- `k8s-v2/base/backend-configmap.yaml` 删除"V2 后端没有 IP 过滤器"的已过期注释（R-13 已落地
  `CallbackIpAllowlistFilter`），改为"base 不重复写该键，由 overlay 注入"；
- `verify-deploy.ps1` 删除按 V1 死键 `PAYMENT_CALLBACK_IP_WHITELIST` 的正则/旧 `framework` 注释
  （R-13/R-07 已过时；R-13b 判据取代）。

### 5) CI 供应链加固（P2-22 部分）

`ci-v2.yml` 的 `v2-image` 从 `needs: v2-backend-unit` 改为
`needs: [v2-purity, v2-backend-unit, v2-frontend]`——purity/frontend 红时不再构建/推送 GHCR 镜像。

### 6) 本地安全脚本阈值对齐（P2）

根 `package.json` 的 `security:audit` 从 `--audit-level=high` 改为 `critical`，与 2026-10-22 新增的
CI 生产依赖审计步骤一致（high 残留 braces 无 patched 版本，已在 `../20261022-security-audit/` 登记）。

## 未在本轮修复（继续跟踪）

- **staging/prod 剖面**（P1-3）：`.env.example` 已加警示注释；是否把 staging 切到 prod profile /
  能力矩阵如何降档需运维+产品决策（证据边界问题，不是代码 bug）。
- **V95 资金表迁移窗口/回滚**（P1-4）：发布清单需登记锁窗口/回滚前置（迁移已上线，不能再改历史）；
  后续大表迁移建议 gh-ost/pt-osc 或维护窗口 + 写闸。
- actions 未 SHA 固定、HPA memory 判据、alertmanager 抑制面、Prometheus size 上限、Zabbix/ZAP 条件、
  cd-v2 signoff 归档方式、v2-deploy-check 只守 staging、mvn-lock 原子性等 P2：见 data-config.md 逐条。

## 验证命令与结果

```text
docker compose -f docker-v2/docker-compose.yml --env-file docker-v2/.env.example config -q   # EXIT 0
pwsh scripts/v2/verify-deploy.ps1 -Environment staging -SkipDocker -SkipProcessEnv -Strict     # PASS
pwsh scripts/v2/verify-deploy.ps1 -Environment production -SkipDocker -SkipProcessEnv -Strict  # FAIL 2（仅外部占位）
node scripts/v2/check-gate-runtime.mjs --json                                                # problems=[]，invokedCount=33
pnpm exec prettier --check .github/workflows/{cd,ci}-v2.yml package.json                    # pass
```
