# closure gate 复跑证据（2026-10-20，R-08）

依据：`audit-report/report-source.md` R-08「closure 证据漂移：最新证据 10-06 判 FAIL 的四项已被脚本移除，
14 天未复跑」，修复建议「以当前 HEAD + 当前脚本复跑 closure gate 并归档」。

## 怎么跑出来的

```bash
node scripts/v2/run-closure-gates.mjs --json --evidence-dir audit-evidence/closure/20261020-r08-rerun
```

- 运行时刻：2026-10-20T07:01+08:00（closure-summary.json `generatedAt` = 2026-10-19T23:06:48Z）
- 运行环境：本机 Docker 29.8.0 可用、Node v26.4.0、仓库工作区（HEAD `bf3f92fc` + 未提交工作区改动）
- 本目录内 `closure-summary.json` 是脚本原始输出；各 gate 详情见 `results[].detail`。

## 原始结论（不改写）

```json
{
  "status": "FAIL",
  "classification": "FAILED",
  "verified": false,
  "production_proof": false,
  "exitCode": 1,
  "failures": ["strict-config"],
  "blockers": ["alert-delivery", "payment-sandbox", "product-acceptance"]
}
```

## 逐门读法与真实性边界

| gate | 结果 | 说明 |
|---|---|---|
| strict-config | **FAIL** | `verify-deploy.ps1 -Environment production -Strict`：本 shell 未注入生产凭据/环境变量（清单列出 21 个缺失项：DB/Redis/Rabbit 口令、JWT/HMAC/AES 密钥、微信支付凭据、回调 URL、Grafana 口令、对象存储凭据）。这是**外部注入缺失**（R-05/R-09 类别），不是清单结构回归：同目录的 staging 渲染检查 PASS 61/FAIL 0（见 `audit-evidence/20261020-r07-trusted-proxy-cleanup/` 与 `20261020-r10-r22-env-lock/`）。 |
| contract-sync | **PASS** | 313 操作 / 253 路径；A 侧无断链、未登记差异 0。 |
| metric-emission | **PASS** | 74 点名 / 51 发射 / 22 已知缺口与基线一致；告警/看板/发布门禁引用无清单外空白。 |
| alert-delivery | **BLOCKED_EXTERNAL**（exit 2） | 替身 sink 实测：告警接收器装载、severity 分流、runbook_url 随告警到出口、inhibit_rules 抑制 warning 全部 ✓；但**真实 IM 机器人未收**（替身只记账），且未经 Prometheus external_labels，故按外部依赖阻塞。 |
| recovery-drill | **PASS** | Docker 全跑：**D1 全量备份→空实例恢复、D2 PITR 到误删前一刻+反证、D3 Redis AOF 跨重启、D4 RabbitMQ definitions 重建 + quorum 消息跨重启**。关键数字：迁移 **95** 个、基表 **133** 张、备份 sha256 校验一致、PITR 锚点/重放集合逐项断言、SAC `basic.get` 405 约束如实登记。产物在 `recovery-drill/`。 |
| payment-sandbox | **BLOCKED_EXTERNAL** | 缺 `V2_PAYMENT_BASE_URL`（无 staging/沙箱端点与真实凭据）。fixture 结果按仓库规则不得当生产证据。 |
| product-acceptance | **BLOCKED_EXTERNAL** | 缺 `V2_BASE_URL`（本机无可用 staging 产品端点）。 |

## 这轮消掉了什么、没消掉什么

**消掉的漂移**：此前"最新 closure 证据停在 2026-10-06、且当时判 FAIL 的四项判据已从脚本移除"——
现在有了一份与当前脚本/当前工作区同源的 closure 输出；**恢复演练从 10-06 的 63 迁移/115 表推进到
V95/95 迁移/133 表并全断言通过**（这是 R-08 里最实质的补证）。

**没消掉的阻断**（依旧 NO-GO）：
1. `strict-config` 的生产环境变量注入（需要真实 Secret Manager/KMS 注入，属 R-05/R-09）；
2. 真实支付回调 / 通知 IM 送达 / 对象存储 / k8s 集群四项外部能力（R-05）；
3. 数据层生产 HA（R-03）与发布签核（R-02）——本目录不构成这两项的替代证据。

**结论**：R-08 的"证据漂移"已用当轮证据闭合；但 release gate 仍是 **FAIL/BLOCKED_EXTERNAL**，
不得据此宣称可切换。下一次发布决策引用本目录时必须同时引用以上"没消掉"三类。
