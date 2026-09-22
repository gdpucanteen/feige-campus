# VC-169 · 「本人改密」有后端、有契约、有 Java 测试，小程序 V2 面却零调用点 —— 交付记录

- 泳道/会话：**L7/qoder-l7**（§3.4 口径 `<泳道ID>/<会话代号>`）
- 卡：**VC-169**（L7 号段 VC-160~169 的最后一张），对应 §5 · L7 · **Task 12**「V2 前端 API 层 + 关键页面」
- 本卡登记来源：`audit-evidence/VC-160/exceptions.md` 第 6 行（VC-164 写域放开后由 L7 自己接线）
- 可写面：`apps/mini-program/src/v2/**`、`apps/mini-program/src/app.config.ts`、`apps/mini-program/config/index.ts`，以及 §3.7 点名给 L7 的 `scripts/v2/check-contract-sync.mjs`（本卡只动两处：摘掉被接线消费掉的登记、把覆盖下限 110→111；**没有放宽任何棘轮**）
- 如何复跑（§6.5：运行时 + 树身份记在证据里）：
  ```bash
  export PATH="/c/Users/Admin/node22/node-v22.18.0-win-x64:$PATH"   # Node v22.18.0
  # 树 = C:/Users/Admin/AppData/Local/fg-L7-campus（隔离工作树，分支 qoder/L7-0921，基线 HEAD 234e3f5b）
  node scripts/v2/check-contract-sync.mjs                 # 绿：绑定 111 / 已实现 111（下限 111）
  node scripts/v2/check-contract-sync.mjs --selftest      # 12 条实跑 + 1 条带理由不适用（§九 之后；本卡交付时是 9+1）
  node audit-evidence/VC-160/mutate-VC-160.mjs            # 8 项（1 加载证明 + 7 变异）；本卡交付时是 6 项，下限提到 111 之后复跑过
  node audit-evidence/VC-169/prove-vc169-bites.mjs        # 5 条源码级变异
  node audit-evidence/VC-169/prove-mask-shape.mjs         # 2 次真 taro build 的两态产物对照（约 60s）
  cd apps/mini-program && npx vitest run src/v2           # 15 文件 / 81 用例（并入主树后复测 89）
  cd apps/mini-program && npx vue-tsc --noEmit            # exit 0
  ```

---

## 一 · 缺陷实况（含"为什么一直没被抓住"）

**主线**：`POST /api/v2/auth/password` 这条契约路由，后端是**完整交付**的——

- 交付层：`server-v2/feige-web/.../rest/AuthController.java:291` `changePassword(@RequestBody @Valid ChangePasswordRequest …)`
- 应用层：`IdentityApplicationService.java:361`（passwordVersion +1，撤销其它会话，当前会话默认保留）
- 后端自己的用例：`TokenRotationTest.java:134 changePasswordKeepsCurrentSessionAndRevokesOthers`、`IdentityVerticalSliceIT.java:212 changePasswordInvalidatesOldTokens`
- 网关面：`GatewayGateAndTraceFilterTest.java:177` 断言 `/api/v2/auth/password` **不是**公开路径（必须登录）

而小程序 V2 面的调用点是 **0**。它此前躺在 `CONTRACT_ONLY_WITH_REASON` 里，理由写"本人改密未做页面"——门禁对此的判定是**登记即通过**，所以这条"待办"可以永远待下去，退出码永远是 0。这正是 §5·Task 12 那句"前端不得以编译通过代偿真机"的同族反面：**也不得以"登记了理由"代偿接线**。

**接线过程中实测出的第二个缺陷（顺手修，形状已锁）**：登录页的口令框写的是裸属性 `password`。Vue 编译成 `password:""`，Taro 的小程序模板再绑成 `password="{{xs.b(i.p12,!1)}}"`，而 `xs.b` 的实现是 `a === undefined ? b : a`（只对 undefined 兜底，空串原样透传）⇒ **传给组件的字面量是 `""` 而不是 `true`**，遮蔽与否被交给了微信的布尔属性转换，产物本身不担保。两态对照见 `prove-mask-shape.txt`。

**为什么一直没被抓住**（三条结构性原因）：

1. 门禁的判据形状是"要么有调用点、要么有登记"，二选一即绿 ⇒ 登记项没有保质期，也没人回头数"这条登记了几轮了"。
2. 单测跑在 happy-dom 上：`<input password>` 在 DOM 里没有对应物，挂载断言看不见遮蔽 ⇒ 只有真机/产物才看得见，而真机没有接入 CI（见"七"的例外口径）。
3. 没有"遮蔽输入形状"这类守卫，所以"源码写法"与"产物形状"之间那段编译语义完全无人对账。

## 二 · 先红与判定力

**先红（三条，全部是真实跑出来的，不是描述）**：

| 红证 | 文件 | 读数 |
|---|---|---|
| 摘掉登记、页面未接线时门禁必须判红 | `red-contract-gate.txt` | `✗ CONTRACT_UNCONSUMED: 契约路由 POST /api/v2/auth/password 既无前端调用也未登记理由`，exit 1；同轮 A 侧 `绑定 110 条 / 登记 5 条`、B 侧 `已实现 110（下限 110）` |
| 先写用例、后写实现 | `red-spec-before-wiring.txt` | `Failed to resolve import "./index.vue"`，Test Files 1 failed / Tests **no tests**（用例根本没执行，正是"红要红在该红的地方"） |
| 形状守卫第一版把自己扫歪了 | `shape-guard-first-scan-wide-denominator.txt` | 扫描根错到整个 `src`，把 V1 页面 `package_schedule/pages/edu-system/index.vue` 的 `type="password"` 判成违规 ⇒ **这是本卡自己的分母红**（守卫扫的面 ≠ 它声称管的面），修窄到 `src/v2/**` 后复扫通过。留证不删 |

**判定力（源码级，`prove-vc169-bites.mjs` → `mutation-check.txt`，分母 5 条、未达期望 0）**：

- `M1` 去掉 `!result.currentSessionKept` 分支 → 点名红在「currentSessionKept=false 时必须把用户送去重新登录」
- `M2` 清空锁定风险提示 → 红在「当前密码不正确：…提示会计入登录失败预算」
- `M3` 去掉 72 位上限 → 红在「超过契约硬上限」
- `M4` 成功文案不报设备数 → 红在「revokedOtherSessions > 0 时如实报出被退出的设备数」
- `M5` auth 页退回裸写 `password` → 红在形状守卫「不接受裸写属性」

每条锚点强制**恰好命中 1 处**（命中 0 处直接抛错，空变异不算判绿），跑完按字节还原并校验 sha256 一致。

**判定力（编译层，`prove-mask-shape.mjs` → `prove-mask-shape.txt`）**：态 A（裸写）产物 `v2/pages/auth/index.js → password:""`、态 B（`:password="true"`）→ `password:!0`；`v2/pages/security/index.js` 两态恒为 2 处 `!0`；分母固定 3 处（登录 1 + 改密 2），并顺带核对 `dist/app.json` 的 v2 分包 13 页里点名了 `pages/security/index`、新页四个产物文件齐全。
**这条 harness 自己也红过一次**：第一版把两个分片的字面量混在一起数，要求"态 A 里 `!0` 出现 0 处"，实测报 `期望 !0 出现 0 处，实得 2 处` exit 1 —— 因为被变异的只有登录页，改密页在**两态都该是 true**。计数改成按分片比对后 exit 0。这次失败保留了本卡最想要的那种性质：判据是活的，写错期望就崩给人看。

**未被判据覆盖的一项（诚实口径）**：`""` 经微信布尔属性转换后到底是遮蔽还是明文，**没有真机实测**（本卡无设备，见 §9 例外口径）。守卫锁的是"产物必须出现 true 字面量"这一层，不依赖那一步转换的结果。

## 三 · 实现

| 文件 | 改了什么 |
|---|---|
| `apps/mini-program/src/v2/services/api/identity.ts` | `IDENTITY_PATHS.password = '/api/v2/auth/password'` + `changePassword()`；请求/响应类型直接取生成物 `components['schemas']`，不在前端重抄字段 |
| `apps/mini-program/src/v2/pages/security/index.vue` | 新页：两字段表单、`canSubmit` 本地挡契约硬上限 72、成功文案按 `currentSessionKept`/`revokedOtherSessions` 三分支播报、`AUTH_INVALID_CREDENTIALS` 附带锁定预算提示、成功后清空明文、两个输入均 `:password="true"` |
| `apps/mini-program/src/v2/pages/security/index.spec.ts` + `index.config.ts` | 9 条用例（提交内容 3 / 会话口径 3 / 失败口径 3）+ 页面配置 `navigationBarTitleText: '账号安全'` |
| `apps/mini-program/src/v2/password-input-shape.spec.ts` | 新守卫：扫 `src/v2/**` 的 `<input>`，先断分母（扫到 input > 0 且遮蔽字段 ≥ 3），再要求每个遮蔽意图的标签都写成 `:password="true"` |
| `apps/mini-program/src/v2/pages/auth/index.vue` | 登录口令框 `password` → `:password="true"`（缺陷修复） |
| `apps/mini-program/src/v2/pages/profile/index.vue`（+ `.spec.ts`） | 入口按钮「账号安全」+ `goSecurity()`；用例断言按钮文案渲染且跳转 `/v2/pages/security/index` |
| `apps/mini-program/src/app.config.ts` + `config/index.ts` | v2 分包两侧同时加 `pages/security/index` —— 仓库自带 `config-build-manifest.spec.ts` 要求运行时清单与构建清单一致，只改一边当场判红（实测过） |
| `scripts/v2/check-contract-sync.mjs` | 从 `CONTRACT_ONLY_WITH_REASON` 摘掉这条登记；`BACKEND_COVERAGE_MINIMUM` 110 → **111**（棘轮只紧不松） |

## 四 · 真实依赖复验

- **不 mock 后端**：契约侧读 `packages/api-contract/openapi.yaml`（`ChangePasswordRequest` required `[currentPassword,newPassword]`、`additionalProperties:false`、`maxLength:72`；`ChangePasswordResult` required `[passwordVersion,revokedOtherSessions,currentSessionKept]`），页面播报的字段名与这三个 required 一一对应；后端实现与应用层测试见"一"的文件行号（真实存在，本轮 grep 复核）。
- **真构建**：`npx taro build --type weapp`（Taro 4.2.1）两轮，产物 `dist/app.json` 的 v2 分包 13 页含新页，`dist/v2/pages/security/{index.js,index.wxml,index.wxss,index.json}` 齐全，chunk 内 `password:!0` × 3（`prove-mask-shape.txt`）。
- **真测试**：`vitest run src/v2` → 15 文件 / **81 用例**绿（本卡新增 11 条：账号安全页 9 + 形状守卫 2），并入主树 `f2b7a0e7` 后复测 **89 条**（多的 8 条在别人的 chat 页）；整个小程序包 135 文件 / **1253 用例**，合并后 **1261 用例**。两份 txt 分别是：`vitest-v2.txt` 取合并后的 89，`vitest-mini-program-full.txt` 取接线当时的 1253。
- **真类型/真 lint**：`vue-tsc --noEmit` exit 0；`eslint apps/mini-program/src/v2 apps/mini-program/config/index.ts apps/mini-program/src/app.config.ts audit-evidence/ scripts/v2/check-contract-sync.mjs` 0 problems。
- **门禁复跑三份**：`gate-green-floor-111.txt`（绑定 111 / 已实现 111 / 下限 111）、`selftest-floor-111.txt`（9/9 + S8 带理由不计入分母）、VC-160 变异 `分母：6 项｜未达期望 0 项`。

## 五 · 门禁

接线后覆盖面的实际读数（本卡的"门禁增量"就是把这条下限抬到实测值）：

```
[check-contract-sync] A 前端：31 个文件、198 个调用点、绑定 111 条契约路由、登记未调用 5 条
[check-contract-sync] B 后端：OK —— 29 个 Controller 文件，112 个 @*Mapping 已比对，
                  前端在调的 111 条已实现 111 条（下限 111）
```

- `--selftest` 的分母由 `baselineReadout()` 现场量出（`基线：已实现 111 / 漂移 0 / E 比了 101 条`），**不钉死现网读数**（VC-160 复核轮的教训）；抬下限到 111 后 9 条样本全部照旧判住。
- `mutate-VC-160.mjs` 在下限改动后复跑：6/6，sha256 还原一致，还原后 selftest 仍 exit 0。
- VC-160 的四份证据（`selftest.txt` / `gate-json.json` / `mutation-check.txt` / `gate-3x.txt`）随下限变化**一并重生成**，本目录只放本卡新增读数。
- **本卡读数早于 §九（VC-160 复核轮 II）**：今天重跑，A 行是 199 个调用点，并多出「A 未解析 8 处 / D 未对账 5 条 / E 未判分 6 条」三段点名，selftest 变 12 条实跑、变异变 8 项。`red-contract-gate.txt`、`gate-green-floor-111.txt`、`selftest-floor-111.txt` 保留接线当时的原文，是为了留住"摘登记就红 / 接线就绿"那一对差分，不是现状快照。
- §九 的点名顺带量出：**本卡这条路由的响应形状从未被 E 判过账** —— `POST /api/v2/auth/password —— 服务端返回类型 PasswordChangeResult 不是本层可解析的记录`。也就是说 `currentSessionKept`/`revokedOtherSessions` 三个 required 字段是靠我逐条读契约 + 读 `AuthController` 保证的，不是靠门禁；补齐要在 `server-v2`（L6/L8 写域）动，已作为线索登记在 `VC-169/ledger-payload.json`。

## 六 · 同族清扫

**"有契约、有后端、前端只挂着登记"这一族，本轮还剩 5 条**（逐条判断"该不该前端调用"，而不是无脑接线）：

| 登记项 | 归谁 / 结论 |
|---|---|
| `POST /api/v2/callbacks/wechat/pay` | 供应商回调，前端**不得**调用 —— 正确登记，缺的是 Task 5 的回调适配器（`server-v2` 写域，L6/L8） |
| `POST /api/v2/callbacks/tianque/pay` | 同上 |
| `GET /api/v2/ws/chat` | WebSocket 升级入口：V2 面尚无 ws 客户端，现存的 `src/composables/useChatWebSocket.ts` 属 V1 面 —— 本来就不该出现在 V2 的 REST 调用点里 |
| `GET /api/v2/sse/remind` | SSE 通道，不走 JSON 客户端 |
| `POST /api/v2/ai/conversations/{id}/messages` | 页面用流式 fetch 调用，仅共享请求头约定 |

⇒ 前两条是**真缺口**（适配器未做，属 Task 5 的未完成部分，见"七"），后三条是**形状差异**（本来就不该出现在 REST 客户端调用点里）。这条区分以前只写在登记表的字符串里，门禁不参与判断；本轮把它写进本文件，下一步（号段外，另立提交）是让门禁**点名打印**这 5 条与 A 侧 8 处未解析表达式，而不是只报一个数。

**"裸写布尔属性"这一族的分母**：V2 面 3 处遮蔽输入全部锁成 `:password="true"`（守卫判据），V1 面（`package_schedule/pages/edu-system` 等用 `type="password"`）**不归本守卫管** —— 那是另一套形状约定，扫进来只会让守卫的分母说谎（第一版就是这么错的，见"二"）。

## 七 · 兼容矩阵

| 维度 | 实测结论 |
|---|---|
| 构建目标 | `weapp` 真跑两轮通过；`h5` 未跑（本卡未碰 h5 专属形状，V2 页面无 `<page>` 依赖，见 Taro 构建坑位记录） |
| 单测环境 | happy-dom：`defineExpose` 暴露的 ref 在 `wrapper.vm` 上**已解包**，写 `vm.canSubmit.value` 会拿到 undefined ⇒ 首版用例红过一次，改为 `vm.canSubmit` 后绿（这条是本卡踩到的真实坑，不是推测） |
| 类型来源 | 全部走 `components['schemas']`（VC-166 的生成物同步门禁保证它不脱钩）；未新增手写 DTO |
| 分包清单 | `app.config.ts` 与 `config/index.ts` 必须同步，否则 `config-build-manifest.spec.ts` 判红（实测：先只改 app.config 时该用例红） |
| 契约策略不本地复制 | `minLength: 8`、"不能与账号相同"这类**服务端可能配得更严**的策略不在前端复制数字，只播服务端文案；72 位上限例外（BCrypt 硬边界，超出即拒绝而非截断），挡在本地。理由写在页面注释与用例名里 |
| 行尾 | 本仓无 `.gitattributes`（VC-163，L1 写域）⇒ 检出即 CRLF；本轮所有产物判定都做了 CRLF 归一（`prove-mask-shape.txt` 的字面量比对不受影响） |
| ESLint 覆盖边界 | 根 flat config 的 Node 全局只声明给 `scripts/**`，`audit-evidence/**` 不在其中 ⇒ 本卡 7 份探针脚本改为**自带** `/* global process */` + `no-console` 定向豁免（26 error / 39 warning → 0）。顺带实测：`scripts/v2/assert-v2-only.mjs`、`check-schema-catalog.mjs` 仍有 200 warning + 1 error（未使用变量 `tenant`），属 L8/L6 写域，**未碰** |
| 真机 | 未验证（无设备）。按 §5·L7 出口口径登记在 `VC-160/exceptions.md`，不以"编译通过"代偿 |

## 八 · 回滚

- 删 `apps/mini-program/src/v2/pages/security/`、`apps/mini-program/src/v2/password-input-shape.spec.ts`、`audit-evidence/VC-169/`，回退 `identity.ts` / `auth/index.vue` / `profile/index.{vue,spec.ts}` / `app.config.ts` / `config/index.ts` 五个文件的改动，把登记项加回 `CONTRACT_ONLY_WITH_REASON` 且 `BACKEND_COVERAGE_MINIMUM` 改回 110 ⇒ 完整回到动手前状态，不留悬空 import（构建清单用例同时消失，不会半红）。
- 被本卡门禁挡住时的**正确动作**：把那条契约路由真的接进前端调用点（或明确它属于流式/回调面并说明理由），**不是**把登记加回去、更不是把下限改回去。
- 与本卡相关的历史口径更新：`VC-160/exceptions.md` 第 1、5、6 行已改写（第 6 行 = VC-169 已接线 110→111；第 5 行 = VC-168 的脚本侧债务已在探针内消化），号段 VC-160~169 至此用满；本轮并入主树后的窗口实测见第 4 行。

## 九 · 检出树（CRLF）复核轮 —— 在"别人拿到的那棵树"里重跑本卡全部判据

**为什么要单独做这一轮**：本仓没有 `.gitattributes` 且 `core.autocrlf=true`（VC-163，L1 写域），
所以任何人从 HEAD 检出的每一行都是 **CRLF**；而我这棵编辑树里本轮新写的文件是 LF。
"在我树里绿"不等于"在检出树上绿" —— 跨行锚点是这一类里唯一会静默分叉的形状。

**做法**：`git worktree add --detach …/fg-L7-pristine HEAD`（HEAD=`30db363e`），只 junction 三个 `node_modules`
（根 / `packages/api-contract` / `apps/mini-program`），不复制依赖。检出后先证明形态确实是 CRLF：

```
scripts/v2/check-contract-sync.mjs｜总换行 1370｜CRLF 1370｜裸 LF 0
apps/mini-program/src/v2/pages/security/index.vue｜总换行 180｜CRLF 180｜裸 LF 0
audit-evidence/VC-169/prove-mask-shape.mjs｜总换行 130｜CRLF 130｜裸 LF 0
```

**抓到一条真缺陷（本卡自己的 harness）**：`prove-vc169-bites.mjs` 的 `M3-length-cap-gone` 锚点是**两行**
（`() => …> 0` ⏎ `&& … <= PASSWORD_MAX_LENGTH …`），字面量里含 `\n` ⇒ 在检出树上命中 **0 处**，
探针按设计抛"要求恰好 1"停住（它拒绝空操作是对的，坏的是我给的素材）。
前两条变异（M1/M2，单行锚点）在同一棵树上照常判住 —— 缺陷只在跨行这一种形状上出现。
**修法**：harness 先把文件按 `\r\n → \n` 归一再匹配/替换（还原仍按字节写回，sha256 校验不变），
归一后检出树里 5/5。顺带证实另一件事：JS 的 `^`/`$` 把 `\r` 也当行终止符，所以**单行**锚点本来就 CRLF 安全
（门禁里的 `retuneConstant`、`muteBodyNaming` 在检出树上都照常判住，见下）。

**检出树上的全套读数（10 条探针，逐条真跑）**：

| 探针 | 结果 |
|---|---|
| 门禁本体 | exit 0（A 侧 32 文件 / 199 调用 / 绑定 111 / 未解析 8 处全部点名成功，行号与 LF 树一致） |
| 门禁 `--selftest` | exit 0，分母 13 条实跑 + 1 条带理由不适用，未达期望 0 |
| `mutate-VC-160.mjs` | exit 0，分母 8 项（1 加载证明 + 7 条变异）未达期望 0 |
| `prove-vc169-bites.mjs` | 修前 ✘（M3 锚点命中 0）→ 修后 ✔ 5/5，两个被改文件 sha256 还原一致 |
| `prove-mask-shape.mjs` | exit 0：两轮**真 taro build**（在 pristine 树里重新构建），态 A `password:""` ↔ 态 B `password:!0`×3、`dist/app.json` v2 13 页含 `pages/security/index`、新页四份产物齐全 |
| `prove-env-guard.mjs` | exit 0（缺依赖判"环境没装好"，未伪装成契约漂移） |
| `prove-coverage-bites.mjs` | exit 0（少一条契约路径被分母用例点名） |
| `prove-generated-blind.mjs` | exit 0（还原后复跑新门禁 3/3 绿） |
| `packages/api-contract` 套件 | exit 0，2 文件 / 37 用例 |
| `apps/mini-program` 的 `src/v2` 用例 | exit 0，15 文件 / 89 用例 |

**结论**：本卡交付的判据在"从 HEAD 检出的那棵树"上同样成立，唯一分叉点是本卡自己 harness 的跨行锚点，已修并有前后两次真跑为证。
复现命令：`git worktree add --detach <tmp> HEAD` → junction 三个 `node_modules` → 依次跑上表的 10 条；用完先 `unlink` 接点再 `git worktree remove`。
