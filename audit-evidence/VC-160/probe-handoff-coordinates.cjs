/* global process, require, __dirname */
/* eslint-disable no-console -- 证据探针：读数只打印给人看 */
/**
 * 交接文（handoff-L6-L8.md）里每一处"文件:行号"坐标的承重复核。
 *
 * 为什么不直接钉行号：并入主树一次，`V2AdminOperationController` 的 boards 从 172 挪到 246、
 * `PasswordChangeResult` 从 582 挪到 636 —— 钉死行号的复核脚本每合并一次就自己变成一条假失效，
 * 而"复核脚本天天报失效"的下场是没人看它。所以这里按**内容定位**：
 *   找到唯一一处 ⇒ 若这条钉了行号就与文里写的比对，不同就是"文需要刷新"（报 drift，不算崩）；
 *                若这条属于 L7 自己的写域（每轮都在我手里长），只打印现值、不进判据；
 *   找到 0 处   ⇒ 事实没了（判 exit 1）；
 *   找到 >1 处  ⇒ 锚点不唯一，本探针无从断言（判 exit 1）。
 * 两类共用同一张表，第二列写 `null` 即"故意不钉号"——它不是漏了，所以消失/歧义两条判据照旧生效。
 */
const fs = require('fs')
const path = require('path')
const { execFileSync } = require('child_process')

const REPO = path.resolve(process.argv[2] || path.join(__dirname, '..', '..'))
// 读数必须带上它量的是哪棵树的哪个提交：L6/L8 在公共工作树跑同一个脚本，行号会跟这里不同。
const HEAD = execFileSync('git', ['-C', REPO, 'rev-parse', '--short', 'HEAD'], { encoding: 'utf8' }).trim()

// [文件, 文里写的行号, 那一行必须含的文本]
const CITED = [
  ['server-v2/feige-web/src/main/java/com/feige/v2/web/rest/PaymentCallbackController.java', 33, '@RequestMapping("/api/v2/callbacks")'],
  ['server-v2/feige-web/src/main/java/com/feige/v2/web/rest/PaymentCallbackController.java', 42, '@PostMapping'],
  ['server-v2/feige-web/src/main/java/com/feige/v2/web/rest/ai/V2AiController.java', 53, '@RequestMapping("/api/v2/ai")'],
  ['server-v2/feige-web/src/main/java/com/feige/v2/web/rest/ai/V2AiController.java', 69, '@PostMapping("/conversations")'],
  ['server-v2/feige-web/src/main/java/com/feige/v2/web/rest/ai/V2AiController.java', 90, '@GetMapping("/usage")'],
  ['server-v2/feige-web/src/main/java/com/feige/v2/web/rest/messaging/V2DirectMessageController.java', 141, '@PostMapping("/conversations/{conversationId}/messages")'],
  ['server-v2/feige-web/src/main/java/com/feige/v2/web/rest/money/V2PaymentController.java', 145, '@PostMapping("/payments")'],
  ['server-v2/feige-web/src/main/java/com/feige/v2/web/rest/money/V2PaymentController.java', 147, 'public void createPayment'],
  ['server-v2/feige-web/src/main/java/com/feige/v2/web/rest/money/V2PaymentController.java', 222, 'WECHAT, TIANQUE, WALLET, OFFLINE'],
  ['server-v2/feige-web/src/main/java/com/feige/v2/web/rest/money/V2ReconciliationController.java', 62, '@GetMapping("/runs/{date}")'],
  ['server-v2/feige-web/src/main/java/com/feige/v2/web/rest/money/V2ReconciliationController.java', 63, 'public void getReconciliationRun'],
  ['server-v2/feige-web/src/main/java/com/feige/v2/web/rest/money/V2WalletController.java', 142, 'TopUpChannel.TIANQUE'],
  ['server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminOperationController.java', 249, '@PostMapping("/boards")'],
  ['server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminOperationController.java', 250, 'public void createBoard'],
  ['server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminOperationController.java', 257, '@PostMapping("/activities")'],
  ['server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminOperationController.java', 258, 'public void createActivity'],
  ['server-v2/feige-web/src/main/java/com/feige/v2/web/rest/AuthController.java', 290, '@PostMapping("/password")'],
  ['server-v2/feige-web/src/main/java/com/feige/v2/web/rest/AuthController.java', 291, 'public PasswordChangeResult changePassword'],
  ['server-v2/feige-web/src/main/java/com/feige/v2/web/rest/AuthController.java', 299, '@GetMapping("/me")'],
  ['server-v2/feige-web/src/main/java/com/feige/v2/web/rest/AuthController.java', 300, 'CurrentProfile me('],
  ['server-v2/feige-identity/src/main/java/com/feige/v2/identity/application/IdentityApplicationService.java', 636, 'public record PasswordChangeResult'],
  ['server-v2/feige-identity/src/main/java/com/feige/v2/identity/application/StudentVerificationApplicationService.java', 384, 'public record CurrentProfile'],
  ['server-v2/feige-kernel/src/main/java/com/feige/v2/kernel/error/ErrorCode.java', 27, 'CAPABILITY_NOT_CONFIGURED(10_008, 503'],
  ['server-v2/feige-web/pom.xml', 61, 'spring-boot-starter-websocket'],
  ['server-v2/feige-bootstrap/src/main/resources/application.yml', 78, 'V2_SERVER_PORT:8092'],
  // L7 自己写域里的文件（门禁脚本 + `apps/*/src/v2/**` + 契约本体）**一律不钉行号**：它们每轮都在我手里长，
  // 钉了就等于每轮制造一条"漂移"噪音。判据退化成"锚点必须唯一命中"，现值当场打印给人当坐标用。
  // 反过来，别人写域里的坐标（server-v2 的 Java、pom、application.yml、V1 树那两个文件）**照旧钉号** ——
  // 那些挪动了才说明交接文真的要看新位置。
  ['scripts/v2/check-contract-sync.mjs', null, 'CONTRACT_ONLY_WITH_REASON = new Map'],
  ['scripts/v2/check-contract-sync.mjs', null, '供应商回调：只能由天阙调用，前端不得调用'],
  ['scripts/v2/check-contract-sync.mjs', null, 'BACKEND_MISSING_WITH_REASON = new Map(['],
  ['scripts/v2/check-contract-sync.mjs', null, '视图记录里出现'],
  ['scripts/v2/check-contract-sync.mjs', null, '[check-contract-sync] C 线格式：'],
  ['apps/admin/src/v2/views/shared/capability.ts', null, "key: 'POST /api/v2/admin/boards'"],
  ['apps/admin/src/v2/views/shared/capability.ts', null, "key: 'GET /api/v2/admin/boards'"],
  ['apps/admin/src/v2/views/shared/capability.ts', null, "key: 'POST /api/v2/admin/activities'"],
  ['apps/admin/src/v2/views/shared/capability.ts', null, "key: 'GET /api/v2/admin/activities'"],
  ['apps/admin/src/v2/api/admin.ts', null, 'aiMessages:'],
  ['apps/admin/src/v2/api/admin.ts', null, 'path: ADMIN_PATHS.aiMessages'],
  ['apps/mini-program/src/composables/useChatWebSocket.ts', 164, "httpToWsUrl(BASE_URL, '/ws/chat')"],
  ['apps/mini-program/src/services/api/core.ts', 56, 'export const BASE_URL'],
  ['packages/api-contract/openapi.yaml', null, '/api/v2/ws/chat:'],
  ['packages/api-contract/openapi.yaml', null, '/api/v2/sse/remind:'],
]

// 门禁点名的 A 侧未解析坐标：直接从门禁的 --json 读数里取，不照抄文里的数。
function liveUnresolvedSites() {
  const { spawnSync } = require('child_process')
  const res = spawnSync(process.execPath, [path.join('scripts', 'v2', 'check-contract-sync.mjs'), '--json'], { cwd: REPO, encoding: 'utf8', maxBuffer: 64 * 1024 * 1024 })
  if (res.status !== 0 && res.status !== 1) throw new Error(`门禁跑不出读数（exit=${res.status}）`)
  const parsed = JSON.parse(res.stdout)
  return {
    sites: parsed.summary.client.unresolvedSites,
    capabilityEntries: fs.readFileSync(path.join(REPO, 'apps/admin/src/v2/views/shared/capability.ts'), 'utf8').replace(/\r\n/g, '\n').split('\n').filter((l) => /kind: '/.test(l)).length,
    samples: new Set(fs.readFileSync(path.join(REPO, 'scripts/v2/check-contract-sync.mjs'), 'utf8').replace(/\r\n/g, '\n').split('\n').map((l) => /id: '(S\d+)/.exec(l)?.[1]).filter(Boolean)).size,
  }
}

const missing = []
const ambiguous = []
const moved = []
const unpinned = []
for (const [file, citedLine, needle] of CITED) {
  let lines
  try {
    lines = fs.readFileSync(path.join(REPO, file), 'utf8').replace(/\r\n/g, '\n').split('\n')
  } catch {
    missing.push(`${file} 读不到`)
    continue
  }
  const found = lines.map((l, i) => (l.includes(needle) ? i + 1 : 0)).filter(Boolean)
  if (found.length === 0) missing.push(`${file} 里找不到 "${needle}" ⇒ 这条线索已不成立，文要改`)
  else if (found.length > 1) ambiguous.push(`${file} "${needle}" 命中 ${found.length} 处（${found.join('/')}）⇒ 锚点不唯一`)
  // citedLine === null ⇒ 文里**故意不钉行号**：门禁脚本自己每轮都在长，钉了就等于每轮制造一条"漂移"噪音。
  // 锚点仍要唯一命中；现值当场打出来给人当坐标，但它不进判据。
  else if (citedLine === null) unpinned.push(`${file.split('/').pop()}:${found[0]} "${needle}"`)
  else if (found[0] !== citedLine) moved.push(`${file}:"${needle}" 文里写 :${citedLine}，现值 :${found[0]}`)
}

const live = liveUnresolvedSites()
console.log(`读取树：${REPO} @${HEAD}`)
console.log(`复核 ${CITED.length} 处坐标：不存在 ${missing.length}｜锚点不唯一 ${ambiguous.length}｜行号已挪 ${moved.length}｜按锚点取行（文里不钉号） ${unpinned.length}`)
for (const m of missing) console.log(`  ✘ 消失 ${m}`)
for (const a of ambiguous) console.log(`  ✘ 歧义 ${a}`)
for (const m of moved) console.log(`  ⚠ 挪动 ${m}`)
for (const u of unpinned) console.log(`  · 现值 ${u}`)
console.log(`门禁现点名 A 侧未解析 ${live.sites.length} 处：${live.sites.join(' , ')}`)
console.log(`对照量：capability.ts 登记 ${live.capabilityEntries} 条；门禁样本声明 ${live.samples} 条（自测打印的分母会扣掉不适用者）`)
process.exit(missing.length + ambiguous.length === 0 ? 0 : 1)
