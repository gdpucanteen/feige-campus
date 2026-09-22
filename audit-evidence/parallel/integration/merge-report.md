# V2 三支补充分支集成合并报告（§6.5）

- 集成工程师：集成轮（本报告）
- 日期：2026-09-22
- 集成分支：`codex/v2-integration`（worktree `C:\Users\Admin\Desktop\feige-campus-integration`，从 `08ade013` 建立）
- 基线 HEAD：`08ade013`（codex/v2-agent-e 检查点：六单元成果已含）
- 合并顺序：L6 → L7 → L8（每支 `--no-ff --no-commit`，冲突解决后提交）
- 主工作树未触碰（除本报告文件本身）；未跑 Maven；未 force push；未删任何分支/worktree

## 合并链（合并前后 SHA）

| 支 | 合并前 HEAD | 合入 tip | 合并提交 |
|---|---|---|---|
| L6 (qoder/L6-0921, 18 commits) | `08ade013` | `bcee0787` | **`0e43406d`** merge: integrate L6 money and commerce |
| L7 (qoder/L7-0921, 51 commits) | `0e43406d` | `893e3ca7` | **`e807c17b`** merge: integrate L7 contract gates |
| L8 (qoder/L8-0921, 49 commits) | `e807c17b` | `28d58bea` | **`21025df3`** merge: integrate L8 deployment and operations（含一次 amend：回修 ci-v2.yml 漏解 + 清理误入提交的临时文件 `.real-gate-out.txt`；amend 前为 `a869cfd7`，未离开本机） |

---

## 1. L6（qoder/L6-0921）— 合并完成

- **冲突文件数：0**（git 自动合并成功）。
- 交叠文件核验（git 报告 auto-merging 的两处）：
  - `docs/architecture-v2/EXECUTION-STATUS.md`：核验为超集——L6 的 §0/§1 环境事实重写与基线侧 §20（Agent A P0-1）条目共存，双方条目全保留。决策：接受自动合并，不改写。
  - `server-v2/.../commerce/application/ErrandApplicationService.java`：核验为超集——L6 的 VC-157 接单取证时序修复（`at = time.now()`）与基线侧 `releaseEarning`/`ACTION_ESCROW_RELEASE` 等新增共存。
- 关键决策：无需人工解决冲突；两处自动合并结果均按"保留双方有效行为"核验通过。

## 2. L7（qoder/L7-0921）— 合并完成

- **冲突文件数：0**（git 自动合并成功）。
- 交叠文件核验：`scripts/v2/check-contract-sync.mjs`（与基线双方都改）——核验合并结果为超集：L7 的 VC-160/VC-169 逻辑（`SHAPE_ROOT`、`--selftest`、`CLIENT_UNRESOLVED_MAXIMUM=8`、`CLIENT_DESCRIPTOR_MAXIMUM=8`、`BACKEND_COVERAGE_MINIMUM` 110→111、删除 auth/password 契约豁免）与基线侧 P0-1 语义（`REQUEST_BODY_EXEMPTIONS` boards/activities→tianque、四条端点"已落地"措辞、`BACKEND_MISSING_WITH_REASON` 清空、上限 4→0）全部在场。L7 侧对该表未做改动，自动合并取基线版属正确行为（已按三版本比对确认）。`node --check` 语法通过。
- 关键决策：接受自动合并，逐 hunk 核验两侧意图均保留。

## 3. L8（qoder/L8-0921）— 合并完成（9 个冲突文件，全部人工解决；无 abort）

| # | 冲突文件 | 决策（一句话） |
|---|---|---|
| 1 | `.github/workflows/ci-v2.yml` | 双方都保留：HEAD 的整块门禁步骤（SQL shape/v2-migrations/ledger/指标发射/promtool/amtool/prove-alert-delivery 及各自 `--self-test`）+ L8 的两条 `check-metrics-contract`（含自检）追加其后。注：此文件首次提交时被漏解（标记误入 `a869cfd7`），当即发现并 amend 修复，最终提交 `21025df3` 已核验 0 标记。 |
| 2 | `docker-v2/monitoring/rules/v2-alerts.yml`（3 hunks） | hunk1/2 取 HEAD：outbox 指标在合并树上已有发射点（W5 EventBacklogGauges），L8 的"producer 未实现"注释已过时；内容可见性告警保留 HEAD 的门禁强制 `# INERT` 标记（`check-metric-emission` R6 机器校验，L8 的同义散文注释不满足该判据）。hunk3 双保：L8 的 `V2RestoreDrillMetricMissing`（C11 absent 伴生）留在 backup 组 V2RestoreDrillOverdue 之后，HEAD 的 `feige-v2-event-bus`/`feige-v2-adapter` 两组原样保留。终态 29 alerts / 7 INERT / 8 groups。 |
| 3 | `docs/architecture-v2/EXECUTION-STATUS.md` | 追加式双保：公共 §0–§12 + HEAD 侧 §13–§20（W8 轮+P0-1 整改）+ L8 侧 §13–§30（VC-170~179 十四轮）全量保留；两侧编号各自不动（重编号会破坏 §29.17 等交叉引用；ledger 门禁只判"少了"，容忍重号）。L8 块追加在文件尾部。 |
| 4 | `docs/architecture-v2/OBSERVABILITY.md` | 双节双保：HEAD 的 §7（emission 视角，`check-metric-emission` R5 锚定 `## 7.`）与 §8（告警到人）原号保留；L8 的"实现待补（逐名归属）"整节重号为 §9（9.1–9.6，`check-metrics-contract` C6/C7 锚定 `## 7.`，无法两全，见遗留问题）。§7 末尾加一行互见注记。首次重组曾丢失 §7 标题，已按 index 三个 stage（base/ours/theirs）确定性重建并核验。 |
| 5 | `packages/api-contract/tests/contract.spec.ts` | 棘轮取并集：路由表自动合并后权威表 119 条操作（116 + HEAD 的 adminGetExport + L8 的 health/ready、health/migrations，两侧新增互不相交），`toBe(117)`/`toBe(118)` 统一为 `toBe(119)`，双方注释保留。 |
| 6 | `scripts/v2/backup-v2.sh`（2 hunks） | 两支对同一"空 gzip"P0 的两套修法，取 HEAD 实现为主体（`--set-gtid-purged=AUTO` + `pitr_gtid_purged` PITR 锚点——`recovery-drill.mjs:206` 硬依赖该标记；完成标记自证 + `gzip -t`；exit 4 契约），移植 L8 的三处独有保障：GTID 显式判空+WARN（`gtid=none`）、mysqldump stderr 权限类报错扫描、对账通过日志行。binlog 位点函数保留 HEAD 的 `show_binlog_status`（`pre_dump_binlog_*` 词表 = 保留的 V2-RECOVERY-DRILL.md 所载词表），弃 L8 的 `emit_binlog_pos` 同体异名版——正是 L8 注释里预警的"两套词表"，合并后只留一套。`bash -n` 语法通过。 |
| 7 | `scripts/v2/check-contract-sync.mjs`（5 hunks） | 两套门禁逻辑都保留（§6.5 明示要求）：imports 并集；`CONTRACT_ONLY_WITH_REASON` 并集（HEAD 4 条已落地措辞 + L8 的 2 条 health 端点 = 6 条）；`collectClientSide`/`collectBackendSide` 取 L8 的参数化签名（`clientRoots`/`backendRoot`）+ HEAD 的 VC-160 反假绿逻辑（`extractDescriptorSites`、`backendAbsence` LOST/SKIP 二态）；HEAD 的 `inspectShapeRoot`/`strayMappingFiles` + L8 的 `runSelftest`（X-15②）成对保留。另修三处跨线族缝合：① `collectBackendSide` 内 WS addHandler 扫描与缺席文案的 `BACKEND_ROOT` 改用注入的 `backendRoot`（真实运行默认值不变，自证夹具不再误扫真仓）；② 文件尾派发改为两套自证顺序执行（`selftest()` 先、`runSelftest()` 后），并移除 L8 侧的顶层早跑点（其成功即 `process.exit(0)` 会吞掉另一套）；③ L8 自证的"后端根不存在→SKIP"断言按合并语义改为 LOST（VC-160：下限已登记>0 时缺席≠未接线）。 |
| 8 | `scripts/v2/check-schema-catalog.mjs` | 双保：HEAD 的孤儿表门禁（Agent E 清零后 `ORPHAN_MAXIMUM=0`）+ L8 的 `--selftest`（X-15②，经 subprocess 测真实迁移集）——两者锚点相同纯属同位追加，顺序拼接即可。 |
| 9 | `server-v2/.../rest/ai/V2AiControllerTest.java` | 按合并后生产类真实签名缝合：`V2GatewayProperties` 用 L8 的 5 参（+`writeGateFile`），控制器用 HEAD 线族 3 参测试便利构造器（合并树上无参构造已不存在）。 |

### L8 合并附带的跨线族缝合（非冲突文件，编译层修复）

- `server-v2/.../config/V2GatewayProperties.java`：record 已并入 L8 的第 5 分量 `writeGateFile`，但 HEAD 线族的两个测试（`V2AiMessageStreamTest`、`V2RemindSseStreamTest` ×2）仍按 4 分量构造 → 增加 4 参便利构造器（委托 canonical，`writeGateFile=null` 不启用文件闸门，语义等价于 HEAD 树）。紧凑构造器只归一前四分量，`writeGateFile` 原样透传，null 安全。
- 全树扫描确认无其他 `new V2AiController()` 残留；`check-metric-emission` 相关的 4 参调用点仅上述两文件。

### 终检

- 已提交树全量扫描 `^(<<<<<<<|>>>>>>>|=======)`：0 命中。
- `git status` 干净；三笔合并提交的父指针核验无误。

---

## 门禁冒烟（纯 node，未跑 Maven）

| 门禁 | 结果 | 读数 |
|---|---|---|
| `node scripts/v2/check-ledger-intact.mjs` | **绿 exit 0** | HANDOFF 行数 8279→8279（100%）、R2 75/75 认领、R3 357/357 认领；EXECUTION-STATUS 1452→1452（100%）、R2 39/39 认领（含双份 §13–§20/§13–§30 全部认领）。注：本机 `core.autocrlf=true` 下物理文件为 CRLF，门禁标题正则 `(.*)$` 吃不下尾随 `\r` 会报"工作树 0 条节"的**环境假红**；已将两个台账文件物理行尾归一为 LF（字节级 EOL、内容零变化，blob 本就是 LF）后复跑为绿。根因与 L8 的 `.gitattributes` 注释、已登记的 X-13（全仓 eol 策略待 L1 拍板）同源。 |
| `node scripts/v2/check-v2-migrations.mjs` | **绿 exit 0** | `{"migrations":28,"rollbacks":28,"latest":"V28","problems":0}`：V1..V28 连续、回滚一对一。 |
| `node scripts/v2/check-contract-sync.mjs`（真实门禁，附加冒烟） | **绿 exit 0** | "A 侧无断链，未登记差异 0；backend=OK shape=OK、B2 无处理器 0 条（上限 0）"——合并后的 6 条契约豁免登记 + 119 操作路由表在集成树上自洽。 |
| `node scripts/v2/check-contract-sync.mjs --selftest`（附加冒烟） | **红 exit 1**（L8 套件 23/23 绿；L7 套件 4 条样本红：S14/S19/S20/S21） | 归因核验：把 HEAD 版脚本放进同一棵集成树跑，同样红且更多（S1/S10/S13/S14/S19/S20/S21）——这 4 条是 B2 清空（Agent A 把 `BACKEND_MISSING_WITH_REASON` 清零、ws/chat 已落地）后的**树状态过期样本**，两版脚本同红，非本次合并引入；合并版反而比 HEAD 版少红 3 条。未替 L7 线族改写其样本判据（不越权），见遗留问题。 |
| `node scripts/v2/check-schema-catalog.mjs`（附加冒烟） | **绿 exit 0** | 孤儿表 0/0（迁移建表 90 张 × 主代码 615 个 .java）；全部表分类登记且租户约束成立。 |
| 同上 `--selftest`（附加冒烟） | **绿 exit 0** | L8 自证 15 类破坏全部按期望检出。 |

## 遗留问题清单（交主工程师编译验证/后续处理）

1. **编译验证未做**（按分工归主工程师）：L6/L8 均改过 server-v2 Java；`V2GatewayProperties` 的 4 参便利构造器与 `V2AiControllerTest` 的缝合签名需 `mvn test` 确认。可能仍存在的编译断点：L8 对 `RestErrorHandler`/`V2AdminEndpointHarness`/`V2ContentEndpointHarness` 的自动合并改动 vs HEAD 线族新增测试的签名耦合。
2. **`check-contract-sync --selftest` 4 条过期样本**（S14-body-naming-lost、S19-b2-unregistered-bites、S20-b2-stale-registration-bites、S21-inuse-unbacked-bites）：B2 登记表清空后样本前提失效，HEAD 版脚本同样红。归属 L7/Agent A 线族：要么按"现网已落地"同 S8/S18 的先例标记不适用，要么把锚点改指 `CONTRACT_ONLY_WITH_REASON` 现行登记。
3. **OBSERVABILITY.md 双门禁锚点互斥**：`check-metric-emission`（R5）与 `check-metrics-contract`（C6/C7/C10）都硬编码从 `## 7.` 切片解析。合并后 §7=emission 视角、§9=逐名归属，真实门禁 `check-metrics-contract` **尚未在集成树上跑过**（需要 L8 侧完整依赖环境），跑通后大概率要求把 §9 的行首列对齐到 C7 的"指标在首格且点名告警"形状，或把 C6 的锚点改成可配置。两节的最终归一需拍板（建议：`check-metric-emission` 的 KNOWN_UNEMITTED 基线对集成树重打——合并树上有 3 个指标（http_requests/rate_limit_rejected/write_frozen）按 L8 侧已注册，HEAD 侧清单会判"已补发射点还留着→红"）。
4. **`ci-v2.yml` 两套指标门禁并存**：`check-metric-emission`（HEAD 线）与 `check-metrics-contract`（L8 线）都会进 CI；两者对 OBSERVABILITY/v2-alerts 的判据在集成树上未同时验证过，首次 CI 运行可能互相点红，需按第 3 条归一后复核。
5. **台账门禁在 Windows/autocrlf 环境的假红**：`check-ledger-intact` 的工作树读取不剥 `\r`，本机（autocrlf=true）任何 CRLF 检出都会报"工作树 0 条节"。与已登记的 X-13（全仓 eol 策略）同源，建议要么给 `.gitattributes` 补两份台账的 `eol=lf`，要么让门禁正则容忍尾随 `\r`（`(.*)\r?$`）。
6. **qoder/L8-0921 历史 worktree 的未提交改动**（前置事实已声明）不在本次范围：本次只合分支指针内容（`28d58bea`），那份在途改动仍散落在原 worktree，需其归属会话自行处置。
7. **无 abort**：三支全部合并完成，本报告无"语义无法判定而中止"的分支。

## 产物位置

- 集成 worktree：`C:\Users\Admin\Desktop\feige-campus-integration`（分支 `codex/v2-integration`，HEAD=`21025df3`，工作树干净）
- 本报告：`C:\Users\Admin\Desktop\feige-campus\audit-evidence\parallel\integration\merge-report.md`

---

## 附录：合并后全量验证读数（主工程师补记）

- reactor 默认套件（集成树）：567 run / 7 fail / 3 error / 0 skip，BUILD FAILURE（/tmp/int-default.log）
- bootstrap 集成套件：238 run / 1 fail / 5 error / 0 skip，BUILD FAILURE（/tmp/int-integration.log）
- 失败集中两簇：
  1. V2GatewayProperties 绑定失败（V2ReleasePropertiesBindingTest 3 错）：L8 版测试期待的字段形状与 HEAD 版类不一致（合并子代理只补了构造器，字段级差异未对齐）；
  2. AdminStateContractVocabularyTest 7 失败：契约词表读数为空——L8 合并后的 openapi.yaml/AdminStateVocabulary 口径未对齐。
- 定性：非本单元（Agent B）域回归；属 §6.5.3 L8 合并的跨文件语义配套缺口。按 §6.5.4 纪律留档待归属单元修复，不用后续分支掩盖。
- 主工作树（六单元交付线，无 L6/L7/L8 合并）全量读数不受影响：reactor 默认 1753/1753、bootstrap 集成 231→232 全绿。
