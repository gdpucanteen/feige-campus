# 提交前审查报告（2026-10-12）

> 范围：当前工作区全部未提交改动（127 个已跟踪文件 + 25+ 未跟踪文件，10212+/5304−）。
> 方法：`git status/diff/numstat` 全量盘点 + 在 HEAD 干净 worktree 上对跑门禁做**基线对照** + 门禁判定链路逐层探针复现。
> 结论一句话：**HEAD 是绿的；当前工作树原本是红的；而且工作树此刻正被另一个进程并发写入。**
>
> **2026-10-12 后续更新**：4 项阻断已全部清除，5 个 v2 门禁现已全绿（详见 §6）。§0.2 的并发写入警告**仍然有效**——提交前务必确认那路写入已停。

---

## 0. 最重要的两条结论

### 0.1 工作树过不了 CI（`v2-purity` 阻断）

CI 的 `v2-purity` 作业里这些脚本**不带 `|| true`**，即硬阻断（`.github/workflows/ci-v2.yml:54-102`）：

| 门禁 | HEAD 干净树 | 当前工作树 |
|---|---|---|
| `check-contract-sync.mjs` | **通过**（无 ✗） | **失败：2 项** |
| `check-schema-catalog.mjs` | **通过**（孤儿表 0/0） | **失败：2 项** |
| `check-sql-shape.mjs` | 通过 | 通过 |
| `check-v2-migrations.mjs` | 通过 | 通过 |
| `check-baseline-table.mjs` | 通过 | 通过 |

基线对照用 `git worktree add --detach <tmp> HEAD` 后在新树里直接跑门禁得出，**不是推断**。

### 0.2 ⚠️ 工作树正在被另一个进程并发修改（阻断一切提交动作）

证据（同一轮观测内）：

- `git status --porcelain | wc -l`：**154 → 163**（本轮内自增 9）。
- `stat` 显示源文件在会话进行中被改写：
  - `server-v2/.../admin/V2AdminOrderController.java` → **06:24:58**
  - `packages/api-contract/openapi.yaml` → **06:25:52**
  - `packages/api-contract/generated/typescript/schema.d.ts` → 06:20:46
- 未跟踪文件在本轮**新出现**：`apps/mini-program/src/v2/shared/concurrency.ts`、`concurrency.spec.ts`、`pages/shared/FavoriteFolderSheet.vue(.spec.ts)`、`hidden-contents.ts(.spec.ts)`。
- `find -mmin -6` 命中一大批 `feige-commerce` / `feige-infrastructure` / `feige-web` 的 `.java` 与小程序 `.vue`。
- 已排除是本机命令所为：单独跑门禁后 mtime **不变**，静置 8 秒 mtime **不变** → 不是门禁/我的命令在写。

**直接后果**：我观测到一次"自愈"——首轮门禁报 4 项（含 `AdminOrderActionRequest.caseId/.ruling` 不接收），几十秒后同一命令只报 2 项，因为期间有人把字段补进了后端记录与契约。**在写入停止前，任何"提交/拆分提交/基线结论"都会被这层不确定性污染。**

> 建议：先确认并暂停那路写入（另一个 agent 会话 / IDE / 定时任务），再跑 0.1 的门禁复核。

---

## 1. 阻断项明细（当前工作树）

### 1.1 `check-contract-sync`（2 项）

```
✗ CONTRACT_UNCONSUMED: 契约路由 POST /api/v2/secondhand/orders/{id}/arbitration/{caseId}/evidence
    既无前端调用也未登记理由（页面接入后请保持登记一致）
✗ EMIT_MODE_WRONG: AuthorSnapshotPublic.verification 在契约里是可选格，只能走 emitOrOmit，
    实际用了 require（在册出口：require）
```

**A. 仲裁举证端点僵尸路由**
- 契约新增 `/api/v2/secondhand/orders/{id}/arbitration/{caseId}/evidence`（HEAD 中 0 处，工作树 5 处）。
- 未被前端调用，也没登记进"未接入理由"表 → 触发僵尸路由门禁。
- 处置二选一：前端接进去，或按既有惯例登记理由（该门禁就是防"契约写了没人用"）。

**B. `AuthorSnapshotPublic.verification` 发射模式错配**
- 契约（工作树）把 `AuthorSnapshotPublic` 的 `required` 从 `[authorId, handle, verification]` **放宽为 `[authorId]`**（含一段"读不到即缺席、不得猜一个 verification"的说明，是**有意的**设计收紧）。
- 但发射点没跟着改：`server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminReadController.java:90-133` 仍按三格必发（`AuthorSnapshotPublicView(authorId, handle, verification)`，第 118 行注释还写着"三格都写进 required"）。
- 正解方向（契约注释已给）：发射侧对 `handle`/`verification` 改走 `emitOrOmit`。

### 1.2 `check-schema-catalog`（2 项，根因同一条）

```
✗ ORPHAN_TABLE logistics_event: 迁移建了表但主代码零引用（上限已钉死为 0）
✗ ORPHAN_REGRESSION *: 孤儿表 1 > 上限 0：logistics_event
```

**这是一条"注释级"触发，值得单独记一笔：**

- HEAD 上门禁**之所以绿**，是因为 `V2SecondhandOrderController.java:202` 的一句 Javadoc 里写了 `{@code logistics_event}，当前无写入口` —— 门禁把 `.java` 文本里的表名（**含注释**）算作"引用"。
- 本次工作树为把 `remark` 从"收下即丢"改成"随单冻结落库"，重写了该方法 Javadoc，**顺手删掉了这句注释** → `logistics_event` 当场失去唯一"引用"，变成孤儿。
- 而该表**本来就没有任何读写路径**（全仓 `logistics_event|LogisticsEvent|LOGISTICS_EVENT` 除迁移/catalog/rollback 外零命中）。

**结论**：不是这次改动引入了坏表，而是一次"删注释"揭穿了 HEAD 上靠注释维持的假绿。处置与 `accfda08`（Agent E，孤儿表 20→0）同策：**把 `logistics_event` 从 `V1__v2_baseline.sql` / `V3__schema_catalog.sql` / `U1__v1_baseline` 回滚中移除**（基线迁移删表的既有先例即该提交）。不要用"补回一句注释"糊过去。

---

## 2. 改动分类（按可独立提交的工作流切分）

当前工作树横跨 **9 条彼此独立的流**。若硬塞成一个提交，回滚粒度、评审信噪比、`git bisect` 全会坏掉。建议按下表拆（括号为该组代表性文件）：

| # | 工作流 | 主要内容 | 关键文件 |
|---|---|---|---|
| 1 | **低代码编辑器 V3** | 核心层消息键化（`code`/`params` + `coreMsg`）、校验定位、JSON 导入对话框、模板 i18n 收口 | `apps/admin/src/v2/views/page-editor-v3/{index.vue,index.spec.ts,panel.ts,composables/useLowcodeDocument.ts,.spec.ts}`、`docs/architecture-v2/LOWCODE-EDITOR*.md` |
| 2 | **i18n 门禁 + 四语言清理** | zh-TW 全包 s2twp 归一化（约 808 键）、ja-JP admin 补齐、新增繁体占位门禁并接入 CI | `packages/i18n/src/locales/**`、`packages/i18n/dist/locales/**`、`packages/i18n/package.json`、`scripts/check-translation-placeholders.mjs`(新)、`packages/i18n/turbo.json`(新)、`pnpm-lock.yaml`(opencc-js) |
| 3 | **小程序·上传链路 H5 修复** | `readFileBytes` 三分支降级 + H5 改走同源 `/bytes`；`preview-server.mjs` 转义修 | `apps/mini-program/src/v2/services/api/{media.ts,media.upload.spec.ts,content.ts,trade.ts}`、`scripts/preview-server.mjs` |
| 4 | **小程序·列表新鲜度/分页** | `RequestOptions`/`skipCache` 透传、下拉刷新回源、`client.ts` 缓存失效 | `apps/mini-program/src/v2/services/api/{client.ts,client.spec.ts,content.ts}`、`pages/{feed,topics,topic-feed,content-detail,publish}/*` |
| 5 | **小程序·身份与互动** | 认证页、`identity.ts`、reaction-kinds、收藏夹/隐藏内容 | `services/api/identity.ts(.spec.ts)`、`pages/auth/*`、`pages/shared/reaction-kinds.ts`、`pages/shared/{FavoriteFolderSheet.vue,hidden-contents.ts}`(新) |
| 6 | **服务端·二手闲置 + 仲裁** | 挂牌/订单/额度/会员/策略、仲裁裁决与执行、V79/V80 迁移、`V2AdminOrderController` 仲裁动作 | `server-v2/feige-commerce/**`、`feige-bootstrap/{V2CommerceConfiguration,SecondhandQuotaGuardWorker,MicrometerV2Metrics}.java`、`migration/V79,V80 + rollback/U79,U80`(新)、`feige-web/.../V2AdminOrderController.java`、`V2SecondhandOrderController.java` |
| 7 | **服务端·社交风控** | 拉黑/限制/举报/反应/私信、`RestErrorHandler` | `server-v2/feige-social/**`、`feige-web/.../RestErrorHandler.java` |
| 8 | **服务端·学生认证 + 媒体** | 认证生命周期、`VerificationEvidencePort`、S3 适配、限流策略、媒体上传统一 | `feige-identity/**`、`feige-platform/media/**`、`feige-web/.../{V2VerificationController,V2MediaController}.java`、`feige-infrastructure/{S3VerificationEvidenceAdapter,RateLimitPolicy}.java` |
| 9 | **契约 + 部署** | `openapi.yaml` 与生成物 `schema.d.ts`、契约测试、nginx/CSP（编辑器 iframe 同源反代 + H5 WebSocket 透传） | `packages/api-contract/**`、`scripts/v2/check-contract-sync.mjs`、`apps/admin/docker/nginx.conf`、`docker-v2/nginx/conf.d/mini-h5.conf` |

> 组 6/7/8 与组 9 的契约部分**存在交叉依赖**：契约先行、后端滞后是这套仓库的常态做法，因此拆分时 **9 的契约改动应与 6/7/8 同批**，否则中间任一提交都会让 `check-contract-sync` 红。若要严格按组拆，需按"契约+实现"成对提交。

**未跟踪的审计产物**（`audit-findings/*.md`、根目录两份中文报告、`audit-evidence/alerts/…`）建议单独一次 `chore(audit)` 提交或直接进 `.gitignore`，别混在功能提交里。

---

## 3. 其它风险清单

1. **锁文件**：`pnpm-lock.yaml` 除新增 `opencc-js@1.4.2`（i18n 门禁需要）外，还把一处传递依赖从 `yaml@2.9.1` **回退到 `yaml@2.9.0`**。若非本意，提交前应 `pnpm install --frozen-lockfile` 复核一致性，避免不可复现构建。
2. **生成物入库**：`packages/api-contract/generated/typescript/schema.d.ts`（+1642/−149）与 `packages/i18n/dist/locales/**` 都是**被跟踪的生成物**。它们必须与源头（`openapi.yaml` / `src/locales/**`）**同一次提交**，且提交前用 `pnpm api:generate`、i18n 聚合脚本重新生成，防止手改漂移。
3. **迁移成对性**：`V79__secondhand_scan_indexes.sql`、`V80__secondhand_order_notes.sql` 与 `rollback/U79`、`U80` 均存在且编号连续（`check-v2-migrations` 已通过）。上线前仍需确认真实库 `flyway` 到 head。
4. **CRLF 噪声**：`git diff` 对大量文件报 `LF will be replaced by CRLF`（仓库在 Windows 检出）。提交前建议确认 `.gitattributes` 策略，避免整文件行尾翻转污染 diff。
5. **`audit-evidence/alerts/20261011T221314Z/`**：告警归档目录被留在工作区，未跟踪；确认是产物还是需要入库。

---

## 4. 复核命令（供写入停止后一键重跑）

```bash
# 硬阻断门禁（与 CI v2-purity 同口径）
for g in check-schema-catalog check-contract-sync check-sql-shape check-v2-migrations check-baseline-table; do
  printf '%-24s ' "$g"; node "scripts/v2/$g.mjs" >/dev/null 2>&1 && echo PASS || echo FAIL
done

# 与 HEAD 做基线对照（确认红是不是本次引入）
WT="$(mktemp -d)"; git worktree add --detach "$WT" HEAD >/dev/null 2>&1
node "$WT/scripts/v2/check-contract-sync.mjs"; node "$WT/scripts/v2/check-schema-catalog.mjs"
git worktree remove --force "$WT"
```

---

## 6. 阻断项已清除（2026-10-12 后续处理记录）

动手前先按 `stat` mtime 排除了与并发写入者撞车：`V1__v2_baseline.sql`(09-22)、`V3__schema_catalog.sql`(09-29)、`V2AdminReadController.java`(10-10)、`V2AdminSecondhandReviewController.java`(10-10) 均不在它当时的活跃集合（它正在改 secondhand Java 与小程序页面）。

### 6.1 孤儿表 `logistics_event`（按 `accfda08` 先例直接改基线）

| 文件 | 处理 |
|---|---|
| `V1__v2_baseline.sql` | 删 `CREATE TABLE logistics_event`，留一句"已移除 + 零读写方"说明 |
| `V3__schema_catalog.sql` | 删该表登记行 |
| `rollback/U1__v2_baseline.sql` | 删 `DROP TABLE IF EXISTS` |

结果：catalog **125 表 / 124 登记行，孤儿 0/0**。

### 6.2 `AuthorSnapshotPublic.verification` 改可选格发射

契约已把该 schema 的 `required` 收窄为 `[authorId]`，发射侧必须跟着走 `emitOrOmit`：

- `V2AdminReadController.java:142`：`requireEmitted` → `emitOrOmit`，并补 `verification() == null` 防 NPE。
- `V2AdminSecondhandReviewController.java`：另有 **3 处** `requireEmitted`（原 122/125/148）全部改 `emitOrOmit`。

> **这里连续踩了两级门禁**：先报 `EMIT_MODE_WRONG`（在册出口 `require`）；改成 `emitOrOmit` 后又冒出**另一条规则** `EMIT_SITE_NO_GATE`——`orElseGet` 缺席分支传的裸 `null` 没过闸。补 `emitOrOmit("AuthorSnapshotPublic.verification", null)` 才静默。
> **要点**：把一格改成可选，要改到**每一个构造点**，包括传 `null` 的那个分支；闸门必须是该格的唯一出口。

测试：两个类的桩都始终返回确定快照，断言不受影响（`68/68` 绿）；只更新了两处已失真的注释（原写"快照缺失=500"，现已不成立）。

### 6.3 仲裁举证端点僵尸路由

在 `scripts/v2/check-contract-sync.mjs` 的 `CONTRACT_ONLY_WITH_REASON` 新增登记：

```
['POST /api/v2/secondhand/orders/{id}/arbitration/{caseId}/evidence',
 '前端接入排期：仲裁举证（当事人向已立案的仲裁案提交凭证）尚未接入（后端与契约已闭环）']
```

沿用同表既有 10 条的格式，并在代码注释里写明：页面接入后要**删除本条**，让它回到 A/B 段正常对账（`STALE_ALLOWLIST` 会反过来强制）。

### 6.4 验证结果

| 检查 | 结果 |
|---|---|
| 5 个 v2 门禁 | **全 PASS**（`schema-catalog` / `contract-sync` / `sql-shape` / `v2-migrations` / `baseline-table`） |
| 两个门禁 `--selftest` 自证 | **全 PASS** |
| `mvn -o -pl feige-web -DskipTests compile` | BUILD SUCCESS |
| `V2AdminReadControllerTest` + `V2AdminSecondhandEndpointsTest` | **68/68 绿** |

> 期间出现过一次 compile 失败，重试即 BUILD SUCCESS —— 属并发写入者的中间态，非本次改动。

---

## 5. 建议的收口顺序

1. **冻结**：确认并暂停并发写入源（否则结论不可复现）。
2. **清阻断**：
   - 删 `logistics_event` 表（迁移 + catalog + 回滚三处），或按仓库既有惯例给出"根本没这表"的收口；
   - `AuthorSnapshotPublic.verification` 发射侧改 `emitOrOmit`（`V2AdminReadController`）；
   - 仲裁举证端点：前端接入 or 登记未接入理由。
3. **重跑第 4 节两条命令**，要求全绿 + HEAD 对照一致。
4. **按第 2 节表格分批提交**（契约与后端同批），生成物与源头同批。
5. 审计产物单独一批。
