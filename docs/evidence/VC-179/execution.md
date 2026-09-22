# VC-179 · 门禁判据 C9：分层限流的"边缘 ↔ 应用"从口号变成对账（号段 VC-170~179 收尾）

- 卡号：VC-179（L8 号段最后一张）
- 泳道：L8，仓 `feige-campus`，分支 `qoder/L8-0921`，基线 `6cdb6dd6`（VC-178）
- 运行时：node v26.4.0。**本卡零 Java 改动 ⇒ 未跑 maven**（不是漏跑，见第五节）

## 一 缺陷：第 6 节那句"scope 与 nginx 分层的 8 类一致"，8 与哪一边都不等于

`OBSERVABILITY.md` 第 6 节把"边缘 / 应用"两层写成一组一致的东西。逐边实测：

- `docker-v2/nginx/nginx.conf:55-60` → **6 个 zone**：api 30r/s、admin 10r/s、login 5r/m、sms 1r/s、pay 20r/m、callback 50r/s；
- `RateLimitPolicy#defaults()` → **14 个档位**（login / sms / student-verification / publish / search / feed /
  pay / refund / withdraw / admin-read / admin-write / admin-export / ai / callback）。

**8 既不等于 6 也不等于 14**，而且两边粒度不同（zone 按路径前缀、档位按 scope），
本就不是一一对应。更要紧的是逐条比速率之后的结论：

| zone | 边缘 | 可比档位 | 应用 | 谁先触发 |
|---|---|---|---|---|
| `v2_login_limit` | 5r/m = 0.0833/s | `login` 5.0/60 = 0.0833/s | 同 | 同速 |
| `v2_sms_limit` | 1r/s | `sms` 3.0/60 = 0.05/s | 0.05 | 应用 |
| `v2_pay_limit` | 20r/m = 0.333/s | `pay` 10.0/60 = 0.1667/s | 0.1667 | 应用 |
| `v2_cb_limit` | 50r/s | `callback` 5.0/s | 5.0 | 应用 |
| `v2_admin_limit` | 10r/s | `admin-write` 20.0/60 = 0.333/s | 0.333 | 应用 |
| `v2_api_limit` | 30r/s | — 全站兜底，应用层由 feed/search/publish 分担 | — | 不比 |

⇒ **没有任何一个 zone 比应用档位更紧**。也就是说当前参数下这 6 个 zone 在正常流量里
**一个都不会先触发**（`burst=… nodelay` 只影响瞬时）。所以"分层限流"今天是
**一层真限额 + 一层只应用故障时才可能起作用的粗筛**，而文档把它写成两层一致的策略。
把某条限额"调到边缘层"这个动作，目前不会生效。

同一文件里 nginx 自己的注释也在说反话：`# ---- 分层限流（与 …OBSERVABILITY.md 的 429 指标一一对应）----`
—— 而 X-5 已经证明那一行的指标在 Java 侧根本无法存在（nginx 不产 Prometheus 序列，被它拒掉的请求也到不了应用计数器）。
**两个产物各自声称与对方一一对应，两句都是假的。**

这是同一族的第五个引用面（VC-171 的 B → VC-175 的 B-1 → VC-176 的 B-2/C7 → VC-178 的 C8 → 本卡）。

## 二 交付：C9

`scripts/v2/check-metrics-contract.mjs` 新增 C9，输入是 `nginx.conf` 与 `RateLimitPolicy.java`：

- `parseNginxZones()`：`zone=NAME:10m rate=Nr/s|Nr/m` → 次/秒。
- `parsePolicyScopes()`：`new RateLimitPolicy("scope", capacity, refill…)`，`5.0 / 60` 这种写法就地求值
  （纯数字除法，不用 `eval`）。
- **`ZONE_SCOPE_JOIN` 显式对照表**（形状照 `v2-spotbugs-excludes.xml` / `K8S_GATE_EXEMPTIONS`）：
  每条要么给出可比档位，要么写 `scope: null` + 理由。新增 zone 不进表 ⇒ 红；表里指向已改名的档位 ⇒ 红；
  表里的 zone 在 nginx 里没了 ⇒ 红。
- **实质判据**：任一 zone 比其可比档位**更紧** ⇒ 红 —— 那意味着应用层这一档永不生效，
  "配了两层其实只有一层"正是这一族的原始形状。
- **文档对账**：第 6 节边缘行写的每个 `<label> <rate>` 必须与 `nginx.conf` 实测一致；
  第 6 节任何 `<N> 类` 式计数句必须等于实测 6 或 14，否则红。
- 非空转：`REAL_TREE_NGINX_ZONES = 6` / `REAL_TREE_POLICY_SCOPES = 14` 两条下限 + 夹具里
  "好样本必须确实读到 2 个 zone、2 个档位、比对 2 行"。

文档侧把第 6 节改写成上面那张实测表，并明确"今天没有序列"那一格（X-5 的口径决定仍留给 owner，本卡只把事实写对）。

## 三 先红与判定力

| 证据 | 内容 |
|---|---|
| 本卡首跑 C9（真仓） | **FAIL 1 项**：`第 6 节写了"8 类"，实测 nginx 6 个 zone、Java 14 个档位` —— 红的内容就是被删掉的那句 |
| 改文档过程中 | 我新写的更正段落里**逐字引用**了被删的"8 类一致"，C9 立刻把它又判红。判据不认"我在引用错误"这种例外 —— 于是改成不带数字的描述。**这条值得留着**：门禁拒绝被引用式绕过 |
| `selftest-26.txt` | 20 项 → **26 项**：好样本非空转 1 条 + 5 张坏样本（边缘更紧 / 文档速率脱钩 / "N 类"计数句 / 新增 zone 未进表 / 表指向已改名档位） |
| `mutation-full-17.txt` | **17/17 全检出**，探针失效/未还原 0。含新增 **G10**（不再比较谁更紧）、**G11**（"N 类"计数句不再核对）。四个 sha256 与提交时的树逐一核对过 |
| harness 自身 | G11 的 `to` 里含 `''`，写在单引号串中把变异脚本自己弄成语法错误 —— 修成双引号并**先 `node --check` 再跑**。教训见第四节 |

## 四 一次"退出码说谎"的现场样本

第一次跑全量变异时，后台任务的完成通知报的是 **exit code 0**，而输出文件里是
`SyntaxError … MUT_EXIT=1`（那份原始输出留在 `mutation-harness-syntaxerror.txt`）。
原因：我把 `… > file 2>&1; echo "MUT_EXIT=$?" >> file` 写成一条命令，
shell 的退出码由**最后那条 echo** 决定。**结论：包一层重定向/追加之后，外层退出码不再代表被测对象** ——
以后判定以文件里的 `MUT_EXIT=` 与 `变异 N/M` 行为准。这与 VC-175 记的 `-Dtest=A+B+C` 是同族
（退出码绿但没跑东西），本轮第三次遇到。修完 G11 的引号后改为**先 `node --check` 两个脚本再跑**，
全量结果见 `mutation-full-17.txt`。

## 五 没跑什么（如实）

- **未跑 maven**：本卡零 Java 改动（`git status` 只有 `scripts/v2/`、`docs/`、`docker-v2/`），
  且 B 系列变异复跑时读到的 Java 源文件 sha256 与 VC-177 提交时一致（`4e4df363…` / `e2631f70…` / `1697998b…`）。
- 未起进程、未抓 `/actuator/prometheus` ⇒ **B-3 仍开着**；无 staging/生产 ⇒ B-4 仍开着。
- 跑了：C9 门禁 PASS、`--selftest` 26 项、`assert-v2-only`、`check-schema-catalog`、
  `check-citations` 50/50、`verify-deploy -Environment staging` **60 PASS / 0 FAIL**
  （改了 `nginx.conf` 注释，故连清单门禁一起复跑）。全在 `pre-commit-gates.txt`。
  本树 `.husky/_` 不存在 ⇒ 钩子不执行（X-10），以上手工跑。

## 六 越界与回滚

- 改的都在 L8 名下：`scripts/v2/check-metrics-contract.mjs`、`docs/architecture-v2/OBSERVABILITY.md` 第 6 节、
  `docker-v2/nginx/nginx.conf` 的**注释**（未动任何 `limit_req_zone` 参数）。
- **刻意没做的事**：没有为了让"分层"名副其实去收紧任何 nginx 速率 —— 那会改变对外 429 行为，
  属参数决策，交 L6/告警 owner（与 X-5、X-8 一并）。C9 只保证：**再出现"两层一致"这类说法时，
  它必须与两份真配置对得上**。
- 回滚本卡 = 文档退回那句假话 + C9 消失；`ZONE_SCOPE_JOIN` 与两条真仓下限同时失效 ⇒ 必须整体回滚。

## 七 号段收尾（VC-170~179）

| 卡 | 内容 | 提交 |
|---|---|---|
| VC-170~174 | Task 3 尾巴 / Task 13 / Task 14 预备 / Task 15~16 台本 / Task 17 预演，修 4 个会造成生产事故的洞 | `db93eb45` |
| VC-175 | B-1 关闭：迁移判据落地且可被证明 | `fb747933` |
| VC-176 | B-2 转为可判定：3 条注册 + 指标契约门禁（C0~C6） | `1e795516` |
| VC-177 | 更正 VC-176 一处过度声明 + C7（比率缺哪一半） | `76231f27` |
| VC-178 | C8（关写入口 ↔ k8s PrometheusRule 对账）+ X-11 | `6cdb6dd6` |
| VC-179 | C9（边缘 ↔ 应用分层限流对账）+ X-5 事实化 | 本笔 |

号段内**未做**：B-3（真进程）、B-4（staging/生产）—— 两条都不是"再写代码"能收的，
可执行清单与 X-1~X-11 都在 `docs/evidence/L8-exceptions-2026-09-21.md`。

## 八 第三轮复核（应用要求"再三检查"之后）：三处判据缺陷 + 两条我自己的空用例

本节不改结论，改的是**判据的取数方式**。做法是先从全新检出树复跑（排除"绿依赖本机未跟踪状态"），
再逐处问"这个数是从哪一列、哪一行、哪一段读出来的"。

| # | 缺陷 | 现状是否已错 | 加固 |
|---|---|---|---|
| ① | C8 用 `cells[4]` 取"是否关写入口" | 今天恰好对（实测该列就在下标 4），但插列/换序即读错列，**会静默把 7 条读成 0 条** | 按表头文字定位；找不到该列 ⇒ 报红（判不了 ≠ 没有门禁） |
| ② | C7 用"§7 里任何提到该指标的行" | 潜在：实测 `feige_v2_http_requests_total` 被 2 行提到、只有 1 行是它自己那行 | 只认**首格即该指标**的行；别人的顺带一句不算登记 |
| ③ | 表达式块注释在 join 之后整串摘 | 潜在：两份 YAML 块内今天都没有 `#`（已实测），有则会吃掉分母 | 逐行摘注释 |

**反空转验证**（`verify-anti-vacuity.cjs`：把每处加固逐一改回旧写法，要求对应自证立刻红）
第一轮就翻出我自己的两条空用例：

- (b) 我把"借用的一句"放进**第 3 节**，而 C7 只读第 7 节 ⇒ 旧写法也照样红，用例什么都没抓；
- (c) 我只改回两处改动中的**一处**，压根没复现旧行为。

两处重做后 ⇒ 三项在旧写法下**全部**报红、新写法下全绿。`--selftest` 26 → **30 项**。

**变异锚点会死于自己的重构**：G8 锚点是 `cells[4]` 那行，改掉后 harness 报
**"探针失效"、16/17、MUT_EXIT=1**（`mutation-full-after-fix.txt`）——期望行为：锚点失配意味着
"这条判据本轮没被攻击过"，绝不能记成通过。补锚点 + 同步改掉已不成立的 `why` 文案 ⇒
**17/17、探针失效 0**（`mutation-full-final.txt`）。

独立性证据：`git worktree add --detach` 出的新树里 `assert-v2-only` / `check-schema-catalog` /
`check-metrics-contract`(+`--selftest`) / `check-citations` **全部 exit 0**
⇒ 这些绿不依赖本树的 `node_modules`、`.env`、`.husky/_`（本树后两样根本不存在，见 X-10）。
探针与读数记录：`probe-column-and-row.cjs` / `.txt`、`third-check.txt`。

## 九 本卡的验证器自己被干净检出树判红（第四轮复核）

`verify-anti-vacuity.cjs` 的 (b)(c) 两条锚点带 `\n`，而本仓无 `.gitattributes` + `core.autocrlf=true`
⇒ 工作树是 CRLF。在 `15722fbe` 的干净检出树里它报 `✗ 锚点没命中 ⇒ 验证本身无效`（**exit 1**），
开发树却绿。读入时归一行尾即修好，两棵树同绿。
同因的还有 `docs/evidence/VC-175/mutate-VC-175.mjs` 的 `A1`（那边改成按被变异文件的行尾落地锚点，
不能整体归一 —— 会把每行行尾都改掉、sha 还原也就不是"只改了那一行"）。
完整读数与普查（全仓只有我这 3 条跨行锚点、Node 22 下 7 个入口全绿）：
`docs/evidence/VC-175/eol-anchor-and-node22.txt`。根条件登记为 **X-13**（`.gitattributes` 归 L1 拍板）。
