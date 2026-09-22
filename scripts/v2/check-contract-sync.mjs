#!/usr/bin/env node
/**
 * V2 契约双向门禁（附录B Task 5 交付物 C）。
 *
 * 三方对账，任何一侧漂移都必须显式登记后才允许合并：
 *   A. packages/api-contract/openapi.yaml  —— 唯一权威路由表
 *   B. apps 下 src/v2 目录               —— 前端 V2 客户端实际调用的路径
 *   C. server-v2/feige-web/**              —— 后端 Controller 的 @*Mapping 声明
 *
 * 判定：
 *   - 客户端调用了契约里不存在的路径/方法 = 断链 → 失败
 *   - 契约声明但前端未调用且未登记 = 失败（防止"契约写了没人用"的僵尸路由）
 *   - 后端声明了契约外的路径/方法 = 失败
 *   - 后端未接线（feige-web 下没有任何 @*Mapping 的 Java 文件）→ C 侧输出 **SKIP**，
 *     绝不把"没实现"当成"已通过"；`--require-backend` 下 SKIP 直接判失败。
 *
 * 段册（每段各管一种"三端都在却互不认账"的形状）：
 *   B/B2 路由存在性 · C 线格式（tenantId 必须是字符串）· D 请求体分量 · E 响应体分量
 *   F 管理端筛选**取值域**（只对有 enum 形状的参数有兴趣）· G 管理端查询参数**有没有被读**
 *   （不看形状，只看读没读 ⇒ 一枚退回裸 string 的 state 躲得过 F 却躲不过 G，两段互为补集）；
 *   G 还含两条反向（契约外参数、登记表与现实的错位）与一格**路径变量 ↔ URI 模板**对账（不读契约）
 *   H 管理端**出参**枚举格：契约声明的响应值域 ⇄ 服务端值域登记 ⇄ 调用点出口 ⇄ 前端"不发"登记
 *   （G 管进来，H 管出去；H 的出口模式取契约的 required，不许由人手工挑）。H 有四刀：
 *     第一刀按**格**问"这一格有人判吗"，分母含行内一层 $ref（嵌在行里的子对象同样发给页面）；
 *     第二刀按**发射点**问"每一处发它的地方都判了吗"——把契约行按"分量集⊆行属性集"反查到
 *     Java 视图形状（类名靠不住：四枚行视图在两个控制器里重名而形状不同），再逐处 new R(...)
 *     的实参区间查这一枚键。一处接闸 + 一处裸发在第一刀是全绿，这就是 §74.7 登记的那一格。
 *     第三刀问"必发的格带着值到场了吗"（值域与到场是两件事：§75 那枚 author 空壳发的是合法值）；
 *     第四刀问"倍率三方说得一样吗"——契约 description 的 ×N ⇄ 发射槽位（可回看到局部变量赋值右侧）
 *     ⇄ V2Wire 方法体的 movePointRight(k) ⇄ 页面 formatBps(格, 除数)。§76 那两枚 ×10000 就漏在
 *     "值域判得出越界、判不出两处同不同"这一缝里，而且落在可选格上（第三刀按 required 走，不访问它）。
 *
 * 用法：
 *   node scripts/v2/check-contract-sync.mjs [--require-backend] [--json]
 *     [--list-query] [--list-emit] [--probe-nonadmin]
 *   --list-query   展开 G 段逐格判定；--list-emit 展开 H 段逐格判定；
 *   --probe-nonadmin 另附 G′ 那份"只测量不判分"的非管理端读数
 */
import { existsSync, readFileSync, readdirSync, statSync } from 'node:fs'
import { createRequire } from 'node:module'
import { dirname, join, relative, sep } from 'node:path'
import { fileURLToPath } from 'node:url'

const HERE = dirname(fileURLToPath(import.meta.url))
const REPO = join(HERE, '..', '..')
const CONTRACT = join(REPO, 'packages', 'api-contract', 'openapi.yaml')
const CLIENT_ROOTS = [
  join(REPO, 'apps', 'admin', 'src', 'v2'),
  join(REPO, 'apps', 'mini-program', 'src', 'v2'),
]
const BACKEND_ROOT = join(REPO, 'server-v2', 'feige-web', 'src', 'main', 'java')
const HTTP_OPERATIONS = ['get', 'post', 'put', 'patch', 'delete']
const METHOD_ALIASES = {
  get: 'GET', post: 'POST', put: 'PUT', patch: 'PATCH', del: 'DELETE', delete: 'DELETE',
  // 游标分页封装都是 GET 语义
  page: 'GET', nextPage: 'GET', pager: 'GET', collectPages: 'GET',
  request: 'REQUEST',
}

/**
 * 契约声明但前端页面尚未调用的路由，必须写明理由（新页面接入后要从这里删除）。
 * key = `METHOD path`。
 */
// 棘轮下限：只许涨不许跌。数值来自首次实测，新增实现后请一并上调。
// 110 = 前端在调的全部路由都已落到后端（缺口首次归零，此前实测为 73/110）。
const BACKEND_COVERAGE_MINIMUM = 110

/**
 * 非 record 请求体的显式豁免：key = `METHOD path`，value = 为什么服务端不把它绑成记录。
 * 走裸 String/Map 的正文都是"结构本身就是协议的一部分"的那几条，必须写明理由才允许通过。
 */
const REQUEST_BODY_EXEMPTIONS = new Map([
  ['POST /api/v2/callbacks/wechat/pay', '渠道回调要拿原始字节验签，绑成 DTO 会按声明丢字段，验签结果就不再对应真实报文'],
  ['POST /api/v2/callbacks/tianque/pay', '天阙历史协议同理：MD5 签名串基于原始报文计算，绑成 TianquePayCallbackPayload 会按声明丢字段，验签结果就不再对应真实报文'],
])

/**
 * 响应侧对账的显式豁免：路由 → 为什么形状不在这里比。
 * 只收"结构本身开放"的那几条；能用记录表达的都必须绑成记录并被比到。
 */
const RESPONSE_EXEMPTIONS = new Map([
  ['GET /api/v2/actuator/{}', 'Actuator 端点由 Spring 自身渲染，契约只声明存在性'],
  ['GET /api/v2/ai/usage', '路由为诚实 503：conversationId/scene 无列、token 与分单位口径、状态档位三处契约前提不成立（V2AiController javadoc 有完整论证），补齐前响应形状无从谈起'],
])

/**
 * 响应侧漂移的棘轮上限：E 段第一次跑就量出这么多历史债（管理端读接口的行视图、
 * 内容与交易视图的 author/seller/buyer 快照）。一次性判红会被立刻忽略（本仓库已有一次
 * "101 条缺口判红 → 门禁被绕"的教训），所以做成只许降不许涨的棘轮：
 * 修掉一条就把这个数字改小，台账 §14.5 记着每一类是谁。
 *
 * <p>轨迹：151 → 135 → 79 → 37 → 3（台账 §19~§23，管理类行视图逐个补成真事实）
 * → **0**（台账 §27：最后 3 条是管理动作回执缺 `auditLogId`，根因不是"字段没对齐"而是
 * `operation_audit` 从来没有写入方——三条 admin 动作流程接上审计后归零）。
 * 现在归零了，任何新增漂移都会立刻判红，棘轮不再当装饰。
 */
const RESPONSE_DRIFT_MAXIMUM = 0

const CONTRACT_ONLY_WITH_REASON = new Map([
  ['POST /api/v2/auth/password', '本人改密：后端与幂等语义已实现并有测试，账号安全页尚未接入（Task 4 遗留的前端接线）'],
  ['POST /api/v2/callbacks/wechat/pay', '供应商回调：只能由微信服务器调用，前端不得调用（Task 5 回调适配器）'],
  ['POST /api/v2/callbacks/tianque/pay', '供应商回调：只能由天阙调用，前端不得调用（后端为独立 TianqueCallbackHandler 端口，见 PaymentCallbackController）'],
  ['GET /api/v2/ws/chat', 'WebSocket 升级入口：不走 JSON 客户端，所以免 A 段调用点对账；后端存在性由 B2 段按 addHandler 注册判定（ChatWebSocketHandler 已落地）'],
  ['GET /api/v2/sse/remind', 'SSE 通道：EventSource/流式 fetch 使用，不走 JSON 客户端（V2RemindStreamController 已落地）'],
  ['POST /api/v2/ai/conversations/{id}/messages', 'SSE 流式端点：页面用流式 fetch 调用，仅共享请求头约定（V2AiController 流式回合已落地）'],
])

/** 客户端调用了、但允许暂不在契约中的路径（必须为空；保留结构以便显式登记）。 */
const CLIENT_ONLY_WITH_REASON = new Map([])

/**
 * B2 后端存在性：契约声明了、后端却没有任何处理器的路由，必须在这里逐条写明"缺哪一层、归谁"。
 *
 * <p>为什么单独要这一条：A 段只管"前端在调的路由契约里有没有"，B 段只管"前端在调的路由后端有没有"，
 * 两边的分母都是**前端调用点**。于是一条被 CONTRACT_ONLY_WITH_REASON 登记为"前端不走 JSON 客户端"
 * 的路由，就从两端同时掉出对账范围——`GET /api/v2/ws/chat` 与 `GET /api/v2/sse/remind` 正是这样：
 * 登记理由写着"由 ws 通道实现使用"，而 server-v2 里没有任何 WebSocketHandler/SseEmitter。
 * 门禁每轮报"未登记差异 0"，实时链路却一条都没实现。
 *
 * <p>所以 B2 的分母换成**契约声明的每个操作**，与前端调用点无关。
 *
 * <p>当前为空（2026-09-22 P0-1 整改：天阙回调、AI 流式回合、WS 聊天、SSE 提醒四条全部落地）。
 * 后续任何"契约先写、实现后补"的缺口都必须回到这里逐条登记并写明归属——上限是 0，
 * 空表 + 0 上限意味着"契约有、后端没有"直接判红，不存在豁免空间。
 */
const BACKEND_MISSING_WITH_REASON = new Map([])

/**
 * B2 棘轮上限：只许降不许涨，目标 0。
 * 轨迹：4（本条检查新增当天实测：ws 升级、SSE 提醒、AI SSE 取帧、天阙回调）→ **0**
 * （P0-1 整改：4 条协议端点全部实现，登记表清空）。STALE_ALLOWLIST 会拦住
 * "实现了但没删登记"的那一侧；任何新增缺口都必须先补登记、补完实现再归零。
 */
const BACKEND_MISSING_MAXIMUM = 0


function fail(list, rule, detail) {
  list.push({ rule, detail })
}

// ==================== 契约侧 ====================

async function loadContract() {
  if (!existsSync(CONTRACT)) throw new Error(`缺少契约文件：${relative(REPO, CONTRACT)}`)
  const require = createRequire(join(REPO, 'packages', 'api-contract', 'package.json'))
  let parse
  try {
    ;({ parse } = require('yaml'))
  } catch {
    throw new Error('无法解析 YAML：请先在仓库根执行 pnpm install（yaml 由 packages/api-contract 提供）')
  }
  const doc = parse(readFileSync(CONTRACT, 'utf8'))
  const operations = new Map()
  for (const [path, item] of Object.entries(doc?.paths ?? {})) {
    for (const method of HTTP_OPERATIONS) {
      if (item && typeof item[method] === 'object') operations.set(`${method.toUpperCase()} ${path}`, { path, method: method.toUpperCase(), operationId: item[method].operationId })
    }
  }
  if (operations.size < 100) throw new Error(`契约解析异常：只解析到 ${operations.size} 个操作`)
  return { doc, operations }
}

/** 路径参数名归一：/contents/{id} 与 /contents/{contentId} 视为同一形态。 */
function normalizePath(path) {
  return path.replace(/\{[^}]*\}/g, '{}').replace(/\/+$/, '') || '/'
}

function contractIndex(operations) {
  const byNormalized = new Map()
  for (const [key, value] of operations.entries()) {
    const normalized = normalizePath(value.path)
    if (!byNormalized.has(normalized)) byNormalized.set(normalized, { methods: new Set(), keys: [] })
    const entry = byNormalized.get(normalized)
    entry.methods.add(value.method)
    entry.keys.push({ key, operationId: value.operationId })
  }
  return byNormalized
}

// ==================== 客户端侧 ====================

/** 去掉块注释与行注释，避免文档注释里的示例路径被当成调用点。 */
const BACKSLASH = String.fromCharCode(92)
const LINE_FEED = String.fromCharCode(10)

function stripComments(source) {
  let out = ''
  let index = 0
  let quote = null
  while (index < source.length) {
    const char = source[index]
    const next = source[index + 1]
    if (quote) {
      out += char
      if (char === BACKSLASH) {
        out += next ?? ''
        index += 2
        continue
      }
      if (char === quote) quote = null
      index += 1
      continue
    }
    if (char === "'" || char === '"' || char === '`') {
      quote = char
      out += char
      index += 1
      continue
    }
    if (char === '/' && next === '*') {
      const end = source.indexOf('*/', index + 2)
      index = end < 0 ? source.length : end + 2
      out += ' '
      continue
    }
    if (char === '/' && next === '/') {
      const end = source.indexOf(LINE_FEED, index)
      index = end < 0 ? source.length : end
      continue
    }
    out += char
    index += 1
  }
  return out
}

function walk(dir, matcher, out = []) {
  if (!existsSync(dir)) return out
  for (const name of readdirSync(dir)) {
    const full = join(dir, name)
    const stat = statSync(full)
    if (stat.isDirectory()) walk(full, matcher, out)
    else if (matcher(full)) out.push(full)
  }
  return out
}

function templateToPath(literal) {
  return literal.replace(/\$\{[^}]*\}/g, '{}')
}

/** 抓取 `export const XXX = { key: '/api/v2/...' | (a) => \`/api/v2/...\` }` 里的路径字典。 */
function extractPathTables(source) {
  const tables = new Map()
  const tableStart = /export const ([A-Za-z0-9_]+)\s*=\s*\{/g
  for (const match of source.matchAll(tableStart)) {
    const name = match[1]
    const body = sliceBalanced(source, match.index + match[0].length - 1)
    if (!body) continue
    const entries = new Map()
    const entryPattern = /([A-Za-z0-9_]+)\s*:\s*(?:\([^)(]*\)\s*=>\s*)?(['"`])(\/api\/v2[^'"`]*)\2/g
    for (const entry of body.matchAll(entryPattern)) entries.set(entry[1], templateToPath(entry[3]))
    if (entries.size > 0) tables.set(name, entries)
  }
  return tables
}

function sliceBalanced(source, openIndex) {
  let depth = 0
  for (let index = openIndex; index < source.length; index += 1) {
    const char = source[index]
    if (char === '{') depth += 1
    else if (char === '}') {
      depth -= 1
      if (depth === 0) return source.slice(openIndex + 1, index)
    }
  }
  return null
}

/** 顶层常量路径：`export const REFRESH_PATH = '/api/v2/auth/refresh'`。 */
function extractConstPaths(source) {
  const consts = new Map()
  for (const match of source.matchAll(/const\s+([A-Z0-9_]+)\s*=\s*(['"`])(\/api\/v2[^'"`]*)\2/g)) {
    consts.set(match[1], templateToPath(match[3]))
  }
  return consts
}

function resolvePathExpression(expression, tables, consts) {
  const trimmed = expression.trim()
  const literal = /^(['"`])(\/api\/v2[^'"`]*)\1$/.exec(trimmed)
  if (literal) return { path: templateToPath(literal[2]), resolved: true }
  const tableRef = /^([A-Za-z0-9_]+)\.([A-Za-z0-9_]+)/.exec(trimmed)
  if (tableRef) {
    const [, tableName, key] = tableRef
    const path = tables.get(tableName)?.get(key)
    if (path) return { path, resolved: true }
    return { path: `${tableName}.${key}`, resolved: false }
  }
  if (consts.has(trimmed)) return { path: consts.get(trimmed), resolved: true }
  return { path: trimmed, resolved: false }
}

/**
 * 抓取调用点：`apiClient.get('/api/v2/x')` / `client.post(PATHS.key, body)` / `client.request('PUT', path)`。
 * 支持泛型实参 `client.get<Foo>(...)`；`page/pager/nextPage/collectPages` 是游标分页封装（GET 语义）。
 */
function extractClientCalls(source, tables, consts) {
  const calls = []
  const pattern =
    /\b(?:apiClient|client|http|v2)\.(get|post|put|patch|del|pager|nextPage|collectPages|page|request)(?:<[^()\n]*>)?\s*\(/g
  for (const match of source.matchAll(pattern)) {
    const verb = match[1]
    const argsStart = match.index + match[0].length
    const args = splitTopLevelArguments(sliceBalancedPairs(source, argsStart))
    if (args.length === 0) continue
    if (verb === 'request') {
      const methodLiteral = /^'([A-Z]+)'$/.exec(args[0]?.trim() ?? '')
      const target = resolvePathExpression(args[1] ?? '', tables, consts)
      calls.push({ method: methodLiteral ? methodLiteral[1] : 'ANY', ...target })
      continue
    }
    calls.push({ method: METHOD_ALIASES[verb], ...resolvePathExpression(args[0] ?? '', tables, consts) })
  }
  // 对象字面量式调用（内部 rawCall / 流式请求）：method: 'POST', path: REFRESH_PATH
  for (const match of source.matchAll(/method:\s*'(GET|POST|PUT|PATCH|DELETE)'/g)) {
    const window = source.slice(match.index, match.index + 220)
    const pathExpr = /path:\s*([^;,]+)/.exec(window)
    if (!pathExpr) continue
    const target = resolvePathExpression(pathExpr[1], tables, consts)
    if (target.resolved) calls.push({ method: match[1], ...target })
  }
  return calls
}

/** 从 `(` 之后取到与之匹配的 `)`，返回内部文本。 */
function sliceBalancedPairs(source, startIndex) {
  let depth = 1
  for (let index = startIndex; index < source.length; index += 1) {
    const char = source[index]
    if (char === '(') depth += 1
    else if (char === ')') {
      depth -= 1
      if (depth === 0) return source.slice(startIndex, index)
    }
  }
  return source.slice(startIndex)
}

function splitTopLevelArguments(text) {
  if (text === null) return []
  const args = []
  let current = ''
  let depth = 0
  let quote = null
  for (let index = 0; index < text.length; index += 1) {
    const char = text[index]
    if (quote) {
      current += char
      if (char === quote && text[index - 1] !== '\\') quote = null
      continue
    }
    if (char === "'" || char === '"' || char === '`') {
      quote = char
      current += char
      continue
    }
    if ('([{'.includes(char)) depth += 1
    if (')]}'.includes(char)) depth -= 1
    if (char === ',' && depth === 0) {
      args.push(current)
      current = ''
      continue
    }
    current += char
  }
  args.push(current)
  return args.map((arg) => arg.trim()).filter((arg) => arg.length > 0)
}

/** 兜底：任何 /api/v2 字面量（常量表、测试夹具、URL 拼接）都必须存在于契约。 */
function extractAllPathLiterals(source) {
  // 只认 `/api/v2/...`：裸 `/api/v2` 是前缀常量（API_V2_PREFIX），不是一条路由。
  return [...source.matchAll(/(['"`])(\/api\/v2\/[^'"`]*)\1/g)].map((match) => templateToPath(match[2]))
}

function collectClientSide(contractByPath) {
  const problems = []
  const used = new Set()
  const files = CLIENT_ROOTS.flatMap((root) => walk(root, (name) => name.endsWith('.ts') && !name.endsWith('.spec.ts') && !name.endsWith('.test.ts')))
  const summary = { files: files.length, calls: 0, unresolved: 0 }
  if (files.length === 0) {
    fail(problems, 'CLIENT_MISSING', 'apps/*/src/v2 下没有任何客户端文件，A 侧无法对账')
    return { problems, used, summary }
  }
  for (const file of files) {
    const source = stripComments(readFileSync(file, 'utf8'))
    const tables = extractPathTables(source)
    const consts = extractConstPaths(source)
    const label = relative(REPO, file).split(sep).join('/')
    for (const call of extractClientCalls(source, tables, consts)) {
      summary.calls += 1
      const normalized = normalizePath(call.path)
      const entry = contractByPath.get(normalized)
      if (!call.resolved) {
        summary.unresolved += 1
        continue
      }
      if (!entry) {
        fail(problems, 'CLIENT_UNBOUND', `${label}: 调用 ${call.method} ${call.path} 在契约中不存在（断链）`)
        continue
      }
      if (call.method !== 'ANY' && !entry.methods.has(call.method)) {
        fail(problems, 'CLIENT_METHOD_MISMATCH', `${label}: ${call.method} ${call.path} 契约只允许 ${[...entry.methods].join('/')}（${entry.keys.map((item) => item.key).join(', ')}）`)
        continue
      }
      for (const key of entry.keys) {
        if (call.method === 'ANY' || key.key.startsWith(`${call.method} `)) used.add(key.key)
      }
    }
    for (const pathLiteral of extractAllPathLiterals(source)) {
      if (!contractByPath.has(normalizePath(pathLiteral))) {
        fail(problems, 'CLIENT_UNBOUND_LITERAL', `${label}: 出现契约外路径字面量 ${pathLiteral}`)
      }
    }
  }
  return { problems, used, summary }
}

// ==================== 后端侧 ====================

const SPRING_MAPPING = '@(Get|Post|Put|Patch|Delete|Request)Mapping'

function collectBackendSide(contractByPath) {
  const problems = []
  const declared = new Map()
  if (!existsSync(BACKEND_ROOT)) {
    return { status: 'SKIP', reason: `后端未接线：${relative(REPO, BACKEND_ROOT)} 不存在`, problems, declared }
  }
  const files = walk(BACKEND_ROOT, (name) => name.endsWith('.java'))
  const withMapping = []
  for (const file of files) {
    const source = readFileSync(file, 'utf8')
    if (new RegExp(SPRING_MAPPING).test(source)) withMapping.push({ file, source })
  }
  if (withMapping.length === 0) {
    return {
      status: 'SKIP',
      reason: `后端未接线：server-v2/feige-web 下 ${files.length} 个 Java 文件里没有 @*Mapping，Controller 尚未落地`,
      problems,
      declared,
    }
  }
  for (const { file, source } of withMapping) {
    const label = relative(REPO, file).split(sep).join('/')
    const base = firstMappingValue(source, '@RequestMapping') ?? ''
    // 类级 @RequestMapping 只是路径前缀，不是一条操作：出现在类型声明之前的注解全部跳过，
    // 否则 `@RequestMapping("/api/v2/auth")` 会被当成 ANY /api/v2/auth 再拼一次前缀。
    const typeIndex = /\b(?:class|interface|record|enum)\s+[A-Za-z_]\w*/.exec(source)?.index ?? 0
    for (const match of source.matchAll(new RegExp(SPRING_MAPPING, 'g'))) {
      if (match.index < typeIndex) continue
      const verb = match[1].toUpperCase()
      const method = verb === 'REQUEST' ? 'ANY' : verb
      const value = mappingValueAt(source, match.index + match[0].length)
      if (value === null) {
        fail(problems, 'BACKEND_UNPARSEABLE', `${label}: 无法解析 @${match[1]}Mapping 的路径`)
        continue
      }
      const fullPath = joinPaths(base, value)
      if (!fullPath.startsWith('/api/v2/')) {
        fail(problems, 'BACKEND_BAD_PREFIX', `${label}: @${match[1]}Mapping 解析为 ${fullPath}，不是 /api/v2 前缀`)
        continue
      }
      declared.set(`${method} ${normalizePath(fullPath)}`, label)
      const entry = contractByPath.get(normalizePath(fullPath))
      if (!entry) {
        fail(problems, 'BACKEND_UNDOCUMENTED', `${label}: ${method} ${fullPath} 未在契约中声明`)
        continue
      }
      if (method !== 'ANY' && !entry.methods.has(method)) {
        fail(problems, 'BACKEND_METHOD_MISMATCH', `${label}: ${method} ${fullPath} 契约只声明了 ${[...entry.methods].join('/')}`)
      }
    }
  }

  // WebSocket 升级入口没有（也不允许有）@GetMapping：同一路径的注解映射会以更高的
  // HandlerMapping 优先级把升级请求抢下来，升级从此握手失败。所以 ws 路径的后端存在性
  // 只能从 WebSocketHandlerRegistry.addHandler 的注册声明里取——B2 的分母才是完整的
  // "契约声明的每个操作"，而不是"恰好能被注解扫描看到的那部分"。
  const WS_ADD_HANDLER = /\.addHandler\s*\(\s*[\w.]+\s*,\s*"([^"]+)"/g
  for (const file of walkJava(BACKEND_ROOT)) {
    const source = readFileSync(file, 'utf8')
    if (!source.includes('WebSocketHandlerRegistry')) continue
    const label = relative(REPO, file).split(sep).join('/')
    for (const match of source.matchAll(WS_ADD_HANDLER)) {
      const fullPath = match[1]
      if (!fullPath.startsWith('/api/v2/')) {
        fail(problems, 'BACKEND_BAD_PREFIX', `${label}: addHandler 注册为 ${fullPath}，不是 /api/v2 前缀`)
        continue
      }
      declared.set(`GET ${normalizePath(fullPath)}`, label)
      const entry = contractByPath.get(normalizePath(fullPath))
      if (!entry) {
        fail(problems, 'BACKEND_UNDOCUMENTED', `${label}: GET ${fullPath}（WebSocket 升级入口）未在契约中声明`)
        continue
      }
      if (!entry.methods.has('GET')) {
        fail(problems, 'BACKEND_METHOD_MISMATCH', `${label}: GET ${fullPath} 契约只声明了 ${[...entry.methods].join('/')}`)
      }
    }
  }
  return { status: 'OK', reason: `${withMapping.length} 个 Controller 文件`, problems, declared }
}

function firstMappingValue(source, annotation) {
  const index = source.indexOf(annotation)
  if (index < 0) return null
  return mappingValueAt(source, index + annotation.length)
}

/** 读 `("...")` / `(value = "...")` / `({"a","b"})` 的第一个路径，无参数时返回 ''。 */
function mappingValueAt(source, startIndex) {
  let index = startIndex
  while (index < source.length && /\s/.test(source[index])) index += 1
  if (source[index] !== '(') return ''
  const body = sliceParen(source, index)
  if (body === null) return null
  const strings = [...body.matchAll(/"([^"]*)"/g)].map((match) => match[1])
  if (strings.length === 0) return ''
  const explicit = /(?:value|path)\s*=\s*"([^"]*)"/.exec(body)
  return explicit ? explicit[1] : strings[0]
}

function sliceParen(source, openIndex) {
  let depth = 0
  for (let index = openIndex; index < source.length; index += 1) {
    const char = source[index]
    if (char === '(') depth += 1
    else if (char === ')') {
      depth -= 1
      if (depth === 0) return source.slice(openIndex + 1, index)
    }
  }
  return null
}

function joinPaths(base, value) {
  const clean = (segment) => segment.replace(/\{\s*[^}]+\s*\}/g, '{}').replace(/\/+/g, '/')
  const left = base ? `/${clean(base)}` : ''
  const right = value ? `/${clean(value)}` : ''
  return `${left}${right}`.replace(/\/{2,}/g, '/') || '/'
}

// ==================== 主流程 ====================

/**
 * 扫描交付层视图记录里以数值形态承载的 tenantId。
 *
 * 只匹配"声明形态"（`long tenantId` / `Long tenantId`），不匹配局部变量用法以外的东西：
 * 记录组件声明与构造参数是唯一能稳定成形的写法，命中即应改成 `String tenantId` +
 * `V2Wire.tenant(...)`（见 server-v2/feige-web/.../rest/V2Wire.java）。
 */
function scanTenantIdWireType() {
  const webRoot = join(BACKEND_ROOT, 'com', 'feige', 'v2', 'web')
  const hits = []
  for (const file of walkJava(webRoot)) {
    const source = readFileSync(file, 'utf8')
    // 只看记录组件声明：方法参数里的 `long tenantId` 是服务入参/中间量，与线格式无关
    // （V2Wire.tenant(long) 自己就必须是数值形参）。
    for (const match of source.matchAll(/\brecord\s+\w+\s*(<[^>]*>)?\s*\(((?:[^()]|\([^()]*\))*)\)/gs)) {
      const components = match[2]
      const drift = /\b(long|Long)\s+tenantId\b/.exec(components)
      if (!drift) continue
      const line = source.slice(0, match.index).split(/\r?\n/).length
      hits.push({ file: relative(REPO, file).split(sep).join('/'), line, type: drift[1] })
    }
  }
  return hits
}

/**
 * F 段：管理端列表筛选的取值域三方对账。
 *
 * 契约枚举 →（AdminStateVocabularyTest）→ 服务端值域 →（领域常量反射）→ 领域枚举，
 * 这一段管最后两跳：**契约枚举 ⇄ 前端下拉数组**，以及**查询参数的枚举与行 schema 的枚举是不是同一枚**。
 *
 * 判据全部按"点名 + 分母"写：一条对不上就报哪一条，少了一条（改了名、删了数组）也报——
 * 否则一次重命名就能让这一段悄悄变成空转。
 */
const ADMIN_DOMAIN_PAIRS = [
  ['AdminContentState', 'CONTENT_STATE_DOMAIN'],
  ['AdminAnnouncementState', 'ANNOUNCEMENT_STATE_DOMAIN'],
  ['AdminPageState', 'PAGE_STATE_DOMAIN'],
  ['AdminActivityState', 'ACTIVITY_STATE_DOMAIN'],
  ['AdminFeedbackState', 'FEEDBACK_STATE_DOMAIN'],
  ['AdminRatingState', 'RATING_STATE_DOMAIN'],
  ['AdminOrderState', 'ORDER_STATE_DOMAIN'],
  ['AdminAuditFilterState', 'AUDIT_FILTER_STATE_DOMAIN'],
  // 认证状态不是 Admin* 前缀的那批：它与身份侧、审核队列共用同一枚枚举。
  // 值域链路对前缀无感——下拉里的值来自契约，那契约叫什么都得钉住（§70）。
  ['VerificationStatus', 'VERIFICATION_STATUS_DOMAIN'],
  // 这一枚不是下拉（列表路由没有 kind 参数），是**标签表的定义域**：页面按它给中文，
  // 少一格就是审核台上的一串英文原文。F 段的判据本来就只管"契约枚举 ⇄ 前端这一份抄本"，
  // 抄本被用如下拉还是用作标签，由 H 段与前端各自的用例去区分。
  ['AdminContentKind', 'ADMIN_CONTENT_KIND_DOMAIN'],
]

/** 有枚举但没有前端下拉数组的例外，必须写清"为什么没有"，否则 F 段的派生判据直接报红。 */
const ENUM_WITHOUT_FRONTEND_DOMAIN = {
  // board.state 是 active 位推导出来的展示值，那一列不是可筛事实（JooqAdminReadGateway#filterable 会拒收）
  AdminBoardState: '板块状态可显示不可筛：它是 active 位的推导值，没有对应的列',
}

/**
 * 筛选侧是响应侧**真子集**的路由：多出来的每一格都要点名，并写明"为什么筛不了"。
 * 这类路由不能塞进 ADMIN_PARAM_PAIRS（那条判据是"两侧逐字逐序相等"），但也不能因为
 * "形状不一样"就干脆不登记——那正是审计结论这一格当初漏掉的原因。
 */
const ADMIN_PARAM_SUBSET_PAIRS = [
  // FAILED 只在响应枚举里：库里今天没有写入方，按它筛必然 0 行（服务端绑的是 StateFilter 三值枚举）
  ['/api/v2/admin/audit-logs', 'AuditLog', 'AdminAuditFilterState', ['FAILED']],
]

/** 列表路由：查询参数 state 与行 schema 的 state 必须是同一枚枚举。 */
const ADMIN_PARAM_PAIRS = [
  ['/api/v2/admin/contents', 'AdminContentRecord', 'AdminContentState'],
  ['/api/v2/admin/announcements', 'Announcement', 'AdminAnnouncementState'],
  ['/api/v2/admin/pages', 'PageTemplate', 'AdminPageState'],
  ['/api/v2/admin/activities', 'Activity', 'AdminActivityState'],
  ['/api/v2/admin/ratings', 'Rating', 'AdminRatingState'],
  ['/api/v2/admin/feedback', 'Feedback', 'AdminFeedbackState'],
  ['/api/v2/admin/orders', 'AdminOrderRecord', 'AdminOrderState'],
]

/**
 * 参数名**不叫 state** 的那一类：[路由, 行 schema, 参数名, 枚举名]。
 *
 * §70 的 `GET /api/v2/admin/users?verification` 是第一条。把它单列而不是塞进上面那张表，
 * 是因为上面那条判据钉的是"state 这一枚"；而"查询参数与行字段共用一枚枚举、且那一格必须下发"
 * 这条规矩跟参数叫什么名字无关——下一枚叫 `category`、叫 `channel` 的都得走同一条路。
 */
const ADMIN_ENUM_PARAM_PAIRS = [
  ['/api/v2/admin/users', 'AdminUserRecord', 'verification', 'VerificationStatus'],
  // 认证队列那枚下拉比 users 早存在（参数叫 status，行里也叫 status）：
  // 这条判据一上线就把它也拽进对账，说明"值域链路"本来就该覆盖它，不是为 §70 特设的。
  ['/api/v2/admin/verifications', 'StudentVerification', 'status', 'VerificationStatus'],
]

function resolveSchema(doc, refOrSchema, problems, where) {
  if (!refOrSchema) return null
  if (Array.isArray(refOrSchema.enum)) return refOrSchema
  const ref = refOrSchema.$ref
  if (typeof ref !== 'string' || !ref.startsWith('#/')) return null
  const node = ref.slice(2).split('/').reduce((acc, part) => (acc ? acc[part.replace(/~/g, '/')] : undefined), doc)
  if (!node) fail(problems, 'STATE_DOMAIN_UNRESOLVABLE', `${where} 的 $ref 指向不存在的位置：${ref}`)
  return node
}

function checkAdminStateDomains(doc) {
  const problems = []
  const schemas = doc?.components?.schemas ?? {}
  const formatFile = join(REPO, 'apps', 'admin', 'src', 'v2', 'views', 'shared', 'format.ts')
  if (!existsSync(formatFile)) {
    fail(problems, 'STATE_DOMAIN_SOURCE_MISSING', `找不到前端值域文件：${relative(REPO, formatFile)}`)
    return { problems, compared: 0, derivedParams: 0, derivedEnums: 0 }
  }
  const format = readFileSync(formatFile, 'utf8')

  let compared = 0
  for (const [enumName, arrayName] of ADMIN_DOMAIN_PAIRS) {
    const declared = schemas[enumName]?.enum
    if (!Array.isArray(declared)) {
      fail(problems, 'STATE_ENUM_MISSING', `契约里没有 ${enumName} 或它不是枚举（F 段的分母塌了）`)
      continue
    }
    const block = new RegExp(`export const ${arrayName}\\s*:[^=]*=\\s*\\[([^\\]]*)\\]`).exec(format)
    if (!block) {
      fail(problems, 'STATE_DOMAIN_ARRAY_MISSING',
        `前端值域数组 ${arrayName} 不存在或形状不是"字面量数组"：下拉就没被契约钉住`)
      continue
    }
    const listed = [...block[1].matchAll(/'([^']*)'/g)].map((match) => match[1])
    if (listed.join('|') !== declared.join('|')) {
      fail(problems, 'STATE_DOMAIN_DRIFT',
        `${arrayName} 与契约 ${enumName} 不一致（顺序也是契约的一部分：它就是下拉的显示顺序）\n`
        + `        契约：${declared.join(', ')}\n        前端：${listed.join(', ')}`)
    }
    compared += 1
  }

  for (const [path, recordName, enumName] of ADMIN_PARAM_PAIRS) {
    const params = doc?.paths?.[path]?.get?.parameters ?? []
    const state = params.find((param) => param?.name === 'state')
    const paramSchema = resolveSchema(doc, state?.schema, problems, `${path}#state`)
    const recordState = schemas[recordName]?.properties?.state
    const recordSchema = resolveSchema(doc, recordState, problems, `${recordName}.state`)
    for (const [label, schema] of [[`GET ${path}#state`, paramSchema], [`${recordName}.state`, recordSchema]]) {
      if (!schema) {
        // "解析不到"不能等同于"没得比"：把 state 参数退回裸 string 正是这一格最省事的退化方式
        fail(problems, 'STATE_DOMAIN_SIDE_MISSING',
          `${label} 已经没有取值域（既不是枚举也 $ref 不到枚举）：筛选侧或响应侧脱链了`)
        continue
      }
      if (!Array.isArray(schema.enum) || schema.enum.join('|') !== schemas[enumName]?.enum?.join('|')) {
        fail(problems, 'STATE_DOMAIN_SIDE_DRIFT',
          `${label} 与 ${enumName} 不是同一套值：筛选侧与响应侧各说一套，页面就会显出一个筛不中的值`)
      }
    }
    compared += 1
  }
  // 不叫 state 的枚举入参：同一枚枚举要同时站在筛选侧与响应侧，而且响应侧那格必须恒下发
  for (const [route, recordName, paramName, enumName] of ADMIN_ENUM_PARAM_PAIRS) {
    const params = doc?.paths?.[route]?.get?.parameters ?? []
    const declared = params.find((item) => item?.name === paramName)
    if (!declared) {
      fail(problems, 'ENUM_PARAM_PAIR_STALE',
        `F 段登记的 GET ${route}#${paramName} 在契约里已经没有这枚查询参数了：筛选被撤走却没删登记`)
      continue
    }
    const paramSchema = resolveSchema(doc, declared.schema, problems, `${route}#${paramName}`)
    const rowSchema = resolveSchema(doc, schemas[recordName]?.properties?.[paramName], problems,
      `${recordName}.${paramName}`)
    const canonical = schemas[enumName]
    // 判"同一枚"而不是"同一套取值"：内容相同的两份内联枚举会各自漂移，那正是 §62 的成因
    for (const [label, schema] of [[`GET ${route}#${paramName}`, paramSchema], [`${recordName}.${paramName}`, rowSchema]]) {
      if (schema !== canonical) {
        fail(problems, 'ENUM_PARAM_SIDE_DRIFT',
          `${label} 不是 $ref 到 ${enumName} 本身：两侧一旦各抄一份，"筛得出的值读不回来"就没人管了`)
      }
    }
    if (!Array.isArray(schemas[recordName]?.required)
      || !schemas[recordName].required.includes(paramName)) {
      fail(problems, 'ENUM_PARAM_ROW_NOT_REQUIRED',
        `${recordName}.${paramName} 是筛选入参却不在 required 里：能按它筛的那一格必须每行都下发，`
        + '否则页面就得为「服务端到底发没发」再猜一次（§69 那条 users#verification 登记就是这么长出来的）')
    }
    if (!ADMIN_DOMAIN_PAIRS.some((pair) => pair[0] === enumName)) {
      fail(problems, 'ENUM_PARAM_DOMAIN_UNPAIRED',
        `${enumName} 被 ${route}#${paramName} 用来筛值，却没有配对应的前端下拉数组：值域链路断在最前面那一跳`)
    }
    compared += 1
  }
  // 真子集那一类路由：两侧不许"各说一套"，但要允许响应侧多出**点名过的那几格**
  for (const [path, recordName, enumName, extras] of ADMIN_PARAM_SUBSET_PAIRS) {
    const params = doc?.paths?.[path]?.get?.parameters ?? []
    const state = params.find((param) => param?.name === 'state')
    const paramSchema = resolveSchema(doc, state?.schema, problems, `${path}#state`)
    const recordSchema = resolveSchema(doc, schemas[recordName]?.properties?.state, problems, `${recordName}.state`)
    const filterValues = schemas[enumName]?.enum
    if (!Array.isArray(filterValues)) {
      fail(problems, 'STATE_ENUM_MISSING', `契约里没有 ${enumName} 或它不是枚举（${path} 的筛选侧没有值域可对账）`)
      continue
    }
    if (paramSchema && Array.isArray(paramSchema.enum) && paramSchema.enum.join('|') !== filterValues.join('|')) {
      fail(problems, 'STATE_DOMAIN_SIDE_DRIFT',
        `GET ${path}#state 与 ${enumName} 不是同一套值：筛选入参绕开了自己的取值域`)
    }
    if (recordSchema && Array.isArray(recordSchema.enum)) {
      const missing = filterValues.filter((value) => !recordSchema.enum.includes(value))
      if (missing.length > 0) {
        fail(problems, 'STATE_DOMAIN_SIDE_DRIFT',
          `${recordName}.state 少了筛选侧的 ${missing.join(', ')}：能按它筛却永远读不到那一格`)
      }
      const undeclared = recordSchema.enum.filter((value) => !filterValues.includes(value) && !extras.includes(value))
      const unheld = extras.filter((value) => !recordSchema.enum.includes(value))
      if (undeclared.length > 0 || unheld.length > 0) {
        fail(problems, 'STATE_DOMAIN_SIDE_DRIFT',
          `${path} 的响应侧比筛选侧多出的格子与登记不符（响应多：${undeclared.join(', ') || '无'}；`
          + `登记已不在响应里：${unheld.join(', ') || '无'}）：多筛出来的每一格都要写明"为什么筛不了"`)
      }
    }
    compared += 1
  }
  // 分母不能由清单自己说了算：两条清单各自从契约里**派生**一遍，派生出来却没登记的、
  // 登记了却派生不出来的，都是事故。否则把 ADMIN_PARAM_PAIRS 删一行就能让这一段对某条路由永久空转，
  // 而上面那条 coverage 判据（compared < 清单长度）恰恰看不见这种"自我调适"的缩小。
  const derivedParamPaths = Object.entries(doc?.paths ?? {})
    .filter(([path, operation]) => path.startsWith('/api/v2/admin/')
      && (operation?.get?.parameters ?? []).some((param) => param?.name === 'state'))
    .map(([path]) => path).sort()
  const registeredPaths = [...ADMIN_PARAM_PAIRS.map((pair) => pair[0]),
    ...ADMIN_PARAM_SUBSET_PAIRS.map((pair) => pair[0])].sort()
  for (const path of derivedParamPaths) {
    if (!registeredPaths.includes(path)) {
      fail(problems, 'STATE_PARAM_UNREGISTERED',
        `GET ${path} 声明了 state 查询参数却没登记进 F 段：这一段不会再对账它，清单是被人为缩小的`)
    }
  }
  for (const path of registeredPaths) {
    if (!derivedParamPaths.includes(path)) {
      fail(problems, 'STATE_PARAM_STALE',
        `F 段登记的 ${path} 在契约里已经没有 state 参数了：要么路由改名，要么这条筛选已经没了`)
    }
  }
  // 同一套"清单 ⇄ 派生"的规矩，管的是**不叫 state** 的枚举入参（§70 起才有第二条腿）：
  // 契约里每一枚带值域的管理端查询参数都必须在 ADMIN_ENUM_PARAM_PAIRS 里有一条，
  // 反过来在册的每条都得还能从契约里派生出来。少了这一圈，"新接一枚枚举筛选却没人对账值域"
  // 就又成了一条只能靠人记得的暗路。
  const derivedEnumParams = []
  for (const [route, operation] of Object.entries(doc?.paths ?? {})) {
    if (!route.startsWith('/api/v2/admin/')) continue
    for (const item of operation?.get?.parameters ?? []) {
      const ref = item?.schema?.$ref
      if (typeof ref !== 'string' || !ref.startsWith('#/')) continue
      const target = ref.slice(2).split('/').reduce((acc, part) => (acc ? acc[part.replace(/~/g, '/')] : undefined), doc)
      if (Array.isArray(target?.enum)) derivedEnumParams.push({ route, name: item?.name, enumName: ref.split('/').pop() })
    }
  }
  const registeredEnumParams = ADMIN_ENUM_PARAM_PAIRS.map(([route, , name]) => ({ route, name }))
  for (const found of derivedEnumParams.filter((item) => item.name !== 'state')) {
    if (!registeredEnumParams.some((reg) => reg.route === found.route && reg.name === found.name)) {
      fail(problems, 'ENUM_PARAM_UNREGISTERED',
        `GET ${found.route}#${found.name} 的取值域是枚举（${found.enumName}）却没登记进 F 段：`
        + '这枚下拉里的值从此没人对账')
    }
  }
  for (const reg of registeredEnumParams) {
    if (!derivedEnumParams.some((found) => found.route === reg.route && found.name === reg.name)) {
      fail(problems, 'ENUM_PARAM_STALE',
        `F 段登记的 ${reg.route}#${reg.name} 在契约里已经不是枚举形状的查询参数了：改名或撤参数都要同步清单`)
    }
  }
  // 契约里每一枚 Admin*State 都必须有对应的前端下拉数组；例外逐条写明出处，不写例外名一律算事故
  const derivedStateEnums = Object.keys(schemas).filter((name) => /^Admin.*State$/.test(name)).sort()
  const pairedEnums = ADMIN_DOMAIN_PAIRS.map((pair) => pair[0]).sort()
  for (const enumName of derivedStateEnums) {
    if (!pairedEnums.includes(enumName) && !ENUM_WITHOUT_FRONTEND_DOMAIN[enumName]) {
      fail(problems, 'STATE_ENUM_UNPAIRED',
        `契约枚举 ${enumName} 既没有前端下拉数组，也没登记"为什么可以没有"：新加的值域就此没人对账`)
    }
  }
  for (const enumName of pairedEnums) {
    // 反向判据不能拿名字形状当依据： paired 清单里可以出现非 Admin* 前缀的共用枚举
    // （VerificationStatus 就是），只要它在契约里真的还是一枚枚举。
    if (!Array.isArray(schemas[enumName]?.enum)) {
      fail(problems, 'STATE_ENUM_PAIR_STALE',
        `F 段登记的 ${enumName} 在契约里已经不是一枚枚举了（改名或取值被内联进 schema）`)
    }
  }
  // 分母：两条清单都要逐条对上，少一条就是改名/删条目级别的事故
  const floor = ADMIN_DOMAIN_PAIRS.length + ADMIN_PARAM_PAIRS.length + ADMIN_ENUM_PARAM_PAIRS.length
  if (compared < floor) {
    fail(problems, 'STATE_DOMAIN_COVERAGE_REGRESSION',
      `F 段对账从 ${floor} 降到 ${compared}：值域链路上有人改了名或删了数组`)
  }
  return { problems, compared, derivedParams: derivedParamPaths.length, derivedEnums: derivedStateEnums.length,
    derivedEnumParams: derivedEnumParams.filter((item) => item.name !== 'state').length }
}

// ==================== G 段：查询参数是否真的参与查询 ====================

/**
 * G 段管的是 F 段管不到的那一类形状：**契约声明了查询参数，服务端收下就丢**。
 *
 * 三边关系，缺任何一边都是一格"能传却筛不动"：
 *   契约有参数 + 处理器读了它               ⇒ 正常
 *   契约有参数 + 处理器没读 + 登记表点名了   ⇒ 已登记的能力缺口（页面据此退回本地筛并显示口径）
 *   契约有参数 + 处理器没读 + 没登记         ⇒ 参数被静默丢掉，管理员看到的是"筛了，没变化"
 * 反向两条同样要判：登记表点名了一枚契约里已经不存在的查询参数（那条登记是死的，页面的退回逻辑还挂着），
 * 以及登记表说"服务端不参与"而处理器其实在读——§70 之前 users#verification 正是这个形状：
 * 服务端早已能筛，登记没删，于是页面永远退回本地筛。当时只靠前端一条 vitest 按住，这里补上服务端侧。
 *
 * 为什么 F 段没盖住这一格：F 判的是**取值域**，只对带 enum 形状（或 $ref 到枚举）的参数有兴趣，
 * 一枚裸 string 参数正好从它脚下滑过去；把 `state` 退回裸 string 就能同时躲开两段。
 * 所以 G 段刻意**不看值的形状**，只看"读没读"——两段各有各的盲区，互为补集。
 *
 * 只判管理端（/api/v2/admin/）：三边里的第三边（能力登记表）是 apps/admin 独有的，小程序侧没有
 * "这一格服务端不筛"的登记面。非管理端那些带查询参数的 GET 如实记为本段未覆盖，见台账 §72.7。
 */
const ADMIN_QUERY_SCOPE = '/api/v2/admin/'

/** 分页两根不参与筛选，每条列表路由都要读它们；逐条登记只会把真缺口淹在分母里。 */
const QUERY_STRUCTURAL_PARAMS = new Set(['cursor', 'limit'])

/** `@RequestParam(...)` 的声明形状：注解（可带属性）+ 类型（可泛型/数组）+ 参数名。 */
const REQUEST_PARAM_DECL = /@RequestParam\b(\s*\((?:[^()]|\([^()]*\))*\))?\s*([\w.$<>\[\], ?]+?)\s+(\w+)\b/g

/** `@PathVariable` 同一形状；它常见地**不带括号**（`@PathVariable String id`），那时要走第二支。 */
const PATH_VARIABLE_DECL = /@PathVariable\b(\s*\((?:[^()]|\([^()]*\))*\))?\s*(?:final\s+)?([\w.$<>\[\], ?]+?)\s+(\w+)\b/g

/** `#/components/parameters/Cursor` → 那个节点；不是本地 $ref 就原样返回。 */
function refTarget(doc, node) {
  const ref = node?.$ref
  if (typeof ref !== 'string' || !ref.startsWith('#/')) return node ?? null
  return ref.slice(2).split('/').reduce((acc, part) => (acc ? acc[part.replace(/~/g, '/')] : undefined), doc) ?? null
}

/**
 * 一条操作声明的查询参数名（先把 `$ref` 落地，再按 `in: query` 取）。
 *
 * 之所以自己走这一步：`cursor` / `limit` 在契约里是 `$ref: '#/components/parameters/Cursor'`，
 * 只看 `item.name` 会读到 undefined——那等于把分页两根之外的所有参数都当成"契约没声明"，
 * 整段判据会绿得毫无内容。解析不出的参数（`in` 不是 query 之外还读不到 name）一律点名，不按"没有"处理。
 */
function contractQueryParamNames(doc, operation, problems, where) {
  const names = []
  for (const raw of operation?.parameters ?? []) {
    const resolved = refTarget(doc, raw)
    if (!resolved) {
      fail(problems, 'QUERY_PARAM_UNRESOLVABLE', `${where} 的一枚参数 $ref 落不到节点：无法判断它是否参与查询`)
      continue
    }
    if (typeof resolved.name !== 'string') {
      fail(problems, 'QUERY_PARAM_UNRESOLVABLE', `${where} 的一枚参数没有 name：无法判断它是否参与查询`)
      continue
    }
    if (resolved.in === 'query') names.push(resolved.name)
  }
  return names
}

/**
 * 从 openIndex 处的 `(` 或 `{` 走到配对的闭合符，返回**闭合符之后**的下标；-1 表示不配对。
 *
 * 只数同一种括号，字符串与字符字面量整段跳过（`AuthTokensView{...}` 那类 toString 里的花括号、
 * `'{'` 这类字符字面量都不参与计数）。
 */
function endOfBalanced(source, openIndex) {
  const opener = source[openIndex]
  if (opener !== '(' && opener !== '{') return -1
  const closer = opener === '(' ? ')' : '}'
  let depth = 0
  let quote = null
  for (let index = openIndex; index < source.length; index += 1) {
    const char = source[index]
    if (quote) {
      if (char === BACKSLASH) index += 1
      else if (char === quote) quote = null
      continue
    }
    if (char === '"' || char === '\'') { quote = char; continue }
    if (char === opener) depth += 1
    else if (char === closer) {
      depth -= 1
      if (depth === 0) return index + 1
    }
  }
  return -1
}

/**
 * 从注解之后扫到方法体结束：先跳过方法级注解（连同它们的括号），再取参数表与花括号体。
 *
 * 读不出形状时返回 null，由调用方报成红——"签名读不出来"绝不等"这一格没有参数要判"。
 */
function parseHandlerSignature(source, from) {
  let index = from
  let quote = null
  let paramsOpen = -1
  let bodyOpen = -1
  while (index < source.length) {
    const char = source[index]
    if (quote) {
      if (char === BACKSLASH) index += 1
      else if (char === quote) quote = null
      index += 1
      continue
    }
    if (char === '"' || char === '\'') { quote = char; index += 1; continue }
    if (char === '@') {
      let scan = index + 1
      while (scan < source.length && /[\w.]/.test(source[scan])) scan += 1
      while (scan < source.length && /\s/.test(source[scan])) scan += 1
      if (source[scan] === '(') {
        const after = endOfBalanced(source, scan)
        if (after < 0) return null
        index = after
        continue
      }
      index = scan
      continue
    }
    if (char === '(') { paramsOpen = index; break }
    if (char === '{') { bodyOpen = index; break }
    index += 1
  }
  if (paramsOpen < 0 && bodyOpen < 0) return null
  let params = ''
  if (bodyOpen < 0) {
    const afterParams = endOfBalanced(source, paramsOpen)
    if (afterParams < 0) return null
    params = source.slice(paramsOpen + 1, afterParams - 1)
    bodyOpen = source.indexOf('{', afterParams)
    if (bodyOpen < 0) return null
  }
  const bodyEnd = endOfBalanced(source, bodyOpen)
  if (bodyEnd < 0) return null
  const head = source.slice(from, paramsOpen >= 0 ? paramsOpen : bodyOpen).replace(/\s+/g, ' ').trim()
  return {
    method: /\b(\w+)$/.exec(head)?.[1] ?? '(匿名)',
    params,
    body: source.slice(bodyOpen, bodyEnd),
  }
}

/**
 * 每个 GET 处理器的"声明了哪些查询参数、方法体里读没读"。
 *
 * 判"读没读"是在**剥掉注释的方法体**上按标识符找的：§70 那条 keyword 的说明注释里写着
 * "keyword 仍不参与查询"，不剥注释就会把注释当读取，把唯一的真缺口读成绿。
 */
function collectQueryHandlers(problems) {
  const handlers = new Map()
  if (!existsSync(BACKEND_ROOT)) return handlers
  for (const file of walkJava(BACKEND_ROOT)) {
    const raw = readFileSync(file, 'utf8')
    if (!new RegExp(SPRING_MAPPING).test(raw)) continue
    const label = relative(REPO, file).split(sep).join('/')
    const source = stripComments(raw)
    const typeIndex = /\b(?:class|interface|record|enum)\s+[A-Za-z_]\w*/.exec(source)?.index ?? 0
    const base = firstMappingValue(source, '@RequestMapping') ?? ''
    for (const match of source.matchAll(new RegExp(SPRING_MAPPING, 'g'))) {
      // 类级 @RequestMapping 只是前缀（与 B 段同一口径：类型声明之前的注解全部跳过）
      if (match.index < typeIndex) continue
      // GET 之外也要收：查询参数那半截只判 GET，而"路径模板与绑定对不对得上"与动词无关
      // （POST /verifications/{id}/approve 漏绑 id 同样是一个真缺陷）。
      const verb = match[1].toUpperCase()
      if (verb === 'REQUEST') continue
      const value = mappingValueAt(source, match.index + match[0].length)
      if (value === null) continue // B 段已经报过 BACKEND_UNPARSEABLE，不在这里重复
      const afterAnnotation = endOfBalanced(source, skipSpace(source, match.index + match[0].length))
      const anchor = source[skipSpace(source, match.index + match[0].length)] === '(' && afterAnnotation > 0
        ? afterAnnotation : match.index + match[0].length
      const fullPath = joinPaths(base, value)
      if (!fullPath.startsWith('/api/v2/')) continue
      const signature = parseHandlerSignature(source, anchor)
      if (!signature) {
        fail(problems, 'QUERY_HANDLER_UNPARSEABLE',
          `${label}: GET ${fullPath} 的方法签名或方法体读不出来——本段不能把它当作"参数都读了"`)
        continue
      }
      const declared = []
      for (const decl of signature.params.matchAll(REQUEST_PARAM_DECL)) {
        const attributes = decl[1] ?? ''
        const explicit = /(?:value|name)\s*=\s*"([^"]*)"/.exec(attributes)
          ?? (/^\s*\(\s*"([^"]*)"/.exec(attributes) ?? [])
        declared.push({
          wire: explicit?.[1] ?? decl[3],
          java: decl[3],
          read: new RegExp(`\\b${decl[3]}\\b`).test(signature.body),
        })
      }
      // 路径变量单独收一份：判据不同——它不与契约的**名字**对账（URL 是按位置匹配的，
      // 契约叫 folderId 而代码叫 id 只是客户端标签不一致），对账的是**代码自己的模板与绑定**：
      // 模板里有 {x} 而方法没绑 x ⇒ 那个 id 被静默忽略；绑了 x 而模板里没有 ⇒ Spring 当场
      // MissingPathVariableException（500）。两种都是真缺陷，且都不需要读契约就能判。
      const pathVars = []
      for (const decl of signature.params.matchAll(PATH_VARIABLE_DECL)) {
        const attributes = decl[1] ?? ''
        const explicit = /(?:value|name)\s*=\s*"([^"]*)"/.exec(attributes)
          ?? (/^\s*\(\s*"([^"]*)"/.exec(attributes) ?? [])
        pathVars.push({
          wire: (explicit?.[1] ?? decl[3]).replace(/^\//, ''),
          java: decl[3],
          read: new RegExp(`\\b${decl[3]}\\b`).test(signature.body),
        })
      }
      const markers = (signature.params.match(/@RequestParam\b/g) ?? []).length
      const pathMarkers = (signature.params.match(/@PathVariable\b/g) ?? []).length
      if (pathMarkers !== pathVars.length) {
        fail(problems, 'QUERY_PARAM_DECL_UNPARSEABLE',
          `${label}#${signature.method}: 参数表里有 ${pathMarkers} 枚 @PathVariable，只解析出 ${pathVars.length} 条声明`)
        continue
      }
      if (markers !== declared.length) {
        fail(problems, 'QUERY_PARAM_DECL_UNPARSEABLE',
          `${label}#${signature.method}: 参数表里有 ${markers} 枚 @RequestParam，只解析出 ${declared.length} 条声明：`
          + '形状外的那几枚会被当成"契约参数没人读"或"读了却没声明"，两种都是假结论')
        continue
      }
      const key = `${verb} ${normalizePath(fullPath)}`
      if (handlers.has(key)) {
        fail(problems, 'QUERY_HANDLER_DUPLICATE',
          `${key} 有两个 ${verb} 处理器（${handlers.get(key).label}#${handlers.get(key).method} 与 ${label}#${signature.method}）：`
          + '查询参数到底归谁读，这一段无法裁决')
        continue
      }
      handlers.set(key, {
        label,
        method: signature.method,
        declared,
        pathVars,
        // 模板变量必须从**未归一**的路径上取：joinPaths 会把 `{id}` 统一压成 `{}`（那是给路由
        // 对账用的形状），拿它的输出找变量名会永远找到 0 个——本轮第一次跑就是这么造出 5 条假红的
        // （报文自己写着"模板变量是 无"，和同一行里的 `/schools/{}/access-policy` 当场矛盾，才被抓出来）。
        // 这里也别只取方法级 value：`@RequestMapping("/admin/x/{id}")` 把变量写在前缀上是合法形状。
        templateVars: [...new Set(
          [...`/${base}/${value}`.matchAll(/\{\s*([^{}]+?)\s*\}/g)]
            // Spring 允许 `{id:\d+}` 这种带正则约束的写法，变量名只是冒号前那半截
            .map((match) => match[1].split(':')[0].trim()),
        )],
      })
    }
  }
  return handlers
}

function skipSpace(source, index) {
  let cursor = index
  while (cursor < source.length && /\s/.test(source[cursor])) cursor += 1
  return cursor
}

/**
 * 整张能力登记表（key → kind）。G 段只要 filter 那一族，H 段要 field 那一族（"这一格根本不发"），
 * 所以读文件与形状自检只做一次、两侧共用——同一份脏文件不许一边读得出一边读不出。
 *
 * 解析不出配对（改了字段顺序、加了注释隔行）时报红并让整段跳过，绝不按"零条登记"继续判。
 */
function collectCapabilityGaps(problems) {
  const file = join(REPO, 'apps', 'admin', 'src', 'v2', 'views', 'shared', 'capability.ts')
  if (!existsSync(file)) {
    fail(problems, 'QUERY_REGISTRY_MISSING', `找不到能力登记表：${relative(REPO, file)}——G/H 段没有第三边可对账`)
    return null
  }
  const source = readFileSync(file, 'utf8')
  const pairs = [...source.matchAll(/key:\s*'([^']+)'\s*,\s*(?:\/\/[^\n]*\n\s*)*kind:\s*'(\w+)'/g)]
    .map((match) => ({ key: match[1], kind: match[2] }))
  const keys = (source.match(/^\s+key:\s*'/gm) ?? []).length
  if (pairs.length !== keys) {
    fail(problems, 'QUERY_REGISTRY_UNPARSEABLE',
      `能力登记表有 ${keys} 条 key，只解析出 ${pairs.length} 条 key+kind 配对：G/H 段的第三边读不出来，不能当作通过`)
    return null
  }
  const byKey = new Map()
  for (const pair of pairs) byKey.set(pair.key, pair.kind)
  return byKey
}

/**
 * 能力登记表里 `kind: 'filter'` 的那些 `GET 路由#参数` 键——即"这一格服务端不参与查询"的点名。
 *
 * 只认 filter：`field`/`action` 那两类 `#` 说的是响应字段或动作码，不是查询参数，
 * 把它们混进来会把一条合法的响应字段登记判成"契约里没有这枚参数"，逼着人删掉一条真登记。
 */
function collectFilterGapRegistry(problems) {
  const byKey = collectCapabilityGaps(problems)
  if (!byKey) return null
  const filters = new Map()
  for (const [key, kind] of byKey) if (kind === 'filter') filters.set(key, { key, kind })
  return filters
}

function checkAdminQueryParams(doc, backendReady, measureNonAdmin) {
  const problems = []
  const probe = { routes: 0, params: 0, unread: [], noHandler: [], undocumented: [] }
  const empty = { problems, probe, routes: 0, params: 0, bound: 0, registered: 0, skipped: true, reason: '' }
  if (!backendReady) {
    return { ...empty, reason: '后端 Controller 未接线（B 段 SKIP），查询参数无处可判' }
  }
  const registry = collectFilterGapRegistry(problems)
  const handlers = collectQueryHandlers(problems)
  if (registry === null) return { ...empty, reason: '能力登记表读不出来' }
  if (handlers.size === 0) {
    return { ...empty, reason: 'server-v2/feige-web 下一个处理器都没解析出来——尺子断了，不是没有参数' }
  }

  let routes = 0
  let params = 0
  let bound = 0
  let registered = 0
  const contractParams = new Map()
  const table = []
  for (const [route, item] of Object.entries(doc?.paths ?? {})) {
    if (!route.startsWith(ADMIN_QUERY_SCOPE)) continue
    const operation = item?.get
    if (!operation) continue
    const normalized = normalizePath(route)
    const names = contractQueryParamNames(doc, operation, problems, `GET ${route}`).filter((name) => name !== '')
    const filtered = names.filter((name) => !QUERY_STRUCTURAL_PARAMS.has(name))
    // 反向那一条要拿**全量**参数表去核对：登记表的键若指向 `limit` 这类结构参数，
    // 用剔除后的清单判会报成"契约里没有这枚参数"，把人推向删一条其实没写错的登记。
    contractParams.set(normalized, names)
    if (filtered.length === 0) continue
    routes += 1
    params += filtered.length
    const handler = handlers.get(`GET ${normalized}`)
    if (!handler) {
      // 处理器整个不存在：B2 那段管"有没有实现"，这里管"参数去哪了"，两边都要出声，
      // 否则一条没实现的路由会在 G 段留下一个没人认领的"未判分"。
      for (const name of filtered) {
        fail(problems, 'QUERY_PARAM_NO_HANDLER',
          `GET ${route}#${name} 契约声明了这枚查询参数，但找不到对应的处理器，也没有登记它不参与查询`)
      }
      continue
    }
    for (const name of filtered) {
      const key = `GET ${normalized}#${name}`
      const found = handler.declared.find((decl) => decl.wire === name)
      if (registry.has(key) && found?.read) {
        fail(problems, 'QUERY_GAP_DEAD',
          `${key} 登记着"服务端不参与筛选"，但 ${handler.label.replace(/^.*\//, '')}#${handler.method} 的方法体里真的读了它。`
          + '条目要整条删除：留着它，页面会继续挂本地谓词并写"本地筛选"，把一条已经能筛的用例锁死（§70 的成因）')
        registered += 1
        continue
      }
      if (registry.has(key)) {
        registered += 1
        table.push({ route, param: name, verdict: found ? '登记缺口(声明未读)' : '登记缺口(未声明)' })
        continue
      }
      if (!found) {
        fail(problems, 'QUERY_PARAM_NOT_DECLARED',
          `GET ${route}#${name}：处理器 ${handler.label.replace(/^.*\//, '')}#${handler.method} 的参数表里没有这一枚`
          + `（在册的是 ${handler.declared.map((decl) => decl.wire).join(', ') || '无'}），Spring 会直接把它丢掉。`
          + '要么接进查询，要么在 capability.ts 登记一条 filter 缺口并写明为什么不做')
        continue
      }
      if (!found.read) {
        fail(problems, 'QUERY_PARAM_UNBOUND',
          `GET ${route}#${name}：${handler.method} 收了它却没用（方法体里再也找不到这个标识符），`
          + '管理员看到的是"筛了，没变化"。要么接进查询，要么登记成 filter 缺口')
        continue
      }
      bound += 1
      table.push({ route, param: name, verdict: `${handler.method}() 已读` })
    }
  }

  // 反向第二半：**处理器收了契约说不出来的查询参数**。
  // B 段管的是"后端声明了契约外的**路径**"，一枚契约外的 @RequestParam 从来没人管——
  // 而它恰恰是未文档化的输入面：客户端能传、Spring 会绑、契约与生成的类型都不知道它存在，
  // 于是这条参数既不在前端下拉里、也不在导出/审计的口径里，只在源码里活着。
  let reverseHandlers = 0
  let reverseDeclarations = 0
  let reverseUndocumented = 0
  for (const [key, handler] of handlers) {
    if (!key.startsWith(`GET ${ADMIN_QUERY_SCOPE}`)) continue
    const route = key.slice('GET '.length)
    const declared = contractParams.get(route)
    if (!declared) continue // 这条路由本身不在契约里：B 段的 BACKEND_UNDOCUMENTED 才是它的真因
    reverseHandlers += 1
    reverseDeclarations += handler.declared.length
    for (const decl of handler.declared) {
      if (declared.includes(decl.wire)) continue
      reverseUndocumented += 1
      fail(problems, 'QUERY_PARAM_UNDOCUMENTED',
        `${key}：${handler.method} 声明并绑定了查询参数 "${decl.wire}"（Java 形参 ${decl.java}），`
        + `而契约里这条路由的查询参数只有 ${declared.join(', ') || '无'}。要么补进契约（并同步生成类型），`
        + '要么把它改名/撤掉——留在源码里的参数是一个没人审计得到的输入面')
    }
  }
  // "0 条违规"只有在**确实扫过东西**时才叫通过：键前缀写错、handlers 里全是非管理端路由，
  // 都会让这半个反向判据静默空转。所以分母自己也要有牙（正向那 12 条路由在册而这里 0 ⇒ 尺子断了）。
  if (routes > 0 && reverseHandlers === 0) {
    fail(problems, 'QUERY_REVERSE_EMPTY',
      `正向判到 ${routes} 条管理端路由，反向却一个处理器都没扫到（解析面 ${handlers.size} 个处理器）：`
      + '这一半判据在空转，"0 条契约外参数"不作数')
  }

  // 路径变量那一格：**代码自己的** URI 模板与 @PathVariable 绑定必须互相对得上。
  // 这半截完全不需要读契约（URL 是按位置匹配的，契约里变量叫什么只影响客户端标签），
  // 判的是两种真缺陷：模板有 {id} 而方法没绑/绑了不用 ⇒ 那个 id 被静默忽略；
  // 绑了 {id} 而模板里没有 ⇒ Spring 解析不到占位符，当场 MissingPathVariableException（500）。
  let pathHandlers = 0
  let pathFindings = 0
  for (const [key, handler] of handlers) {
    const adminRoute = key.slice(key.indexOf(' ') + 1).startsWith(ADMIN_QUERY_SCOPE)
    if (handler.templateVars.length === 0 && handler.pathVars.length === 0) continue
    if (adminRoute) pathHandlers += 1
    const bound = new Set(handler.pathVars.map((item) => item.wire))
    for (const name of handler.templateVars) {
      if (!adminRoute) continue
      if (!bound.has(name)) {
        pathFindings += 1
        fail(problems, 'PATH_VAR_UNBOUND',
          `${key}：URI 模板里有 "{${name}}"，但 ${handler.method} 没有绑定它`
          + `（绑的是 ${handler.pathVars.map((item) => item.wire).join(', ') || '无'}）——`
          + '路径里那一段被静默忽略，任何 id 都会拿到同一个结果')
        continue
      }
      const item = handler.pathVars.find((candidate) => candidate.wire === name)
      if (!item.read) {
        pathFindings += 1
        fail(problems, 'PATH_VAR_UNUSED',
          `${key}：${handler.method} 绑定了 "{${name}}" 却没有任何分量用它 ——`
          + '路径里的这个 id 收了就丢，与查询参数不参与查询是同一格缺陷')
      }
    }
    for (const item of handler.pathVars) {
      if (!adminRoute) continue
      if (!handler.templateVars.includes(item.wire)) {
        pathFindings += 1
        fail(problems, 'PATH_VAR_NOT_IN_TEMPLATE',
          `${key}：${handler.method} 绑定了 @PathVariable "${item.wire}"，但该处理器的 URI 模板里`
          + `没有这一段（模板变量是 ${handler.templateVars.join(', ') || '无'}）——`
          + 'Spring 解析不到占位符，这条路由真打过来是 500 MissingPathVariable')
      }
    }
  }

  // 反向：登记表点名的每一格，契约里必须还真有这枚查询参数
  for (const key of registry.keys()) {
    const parsed = /^GET\s+(\S+)#([^#]+)$/.exec(key)
    if (!parsed) {
      fail(problems, 'QUERY_GAP_KEY_SHAPE',
        `能力登记表的键 ${key} 形如 GET 路由#参数 却不是这个形状：页面的退回开关按这一约定拼键`)
      continue
    }
    const normalized = normalizePath(parsed[1])
    const declared = contractParams.get(normalized)
    if (!declared) {
      fail(problems, 'QUERY_GAP_STALE',
        `${key} 登记的是筛选缺口，但契约里 GET ${parsed[1]} 已经没有这枚查询参数（路由改名或参数被撤）`)
      continue
    }
    if (!declared.includes(parsed[2])) {
      fail(problems, 'QUERY_GAP_STALE',
        `${key} 在契约里已经没有这枚查询参数了（GET ${parsed[1]} 的查询参数是 ${declared.join(', ') || '无'}）：`
        + '登记不删，页面的本地谓词和"本地筛选"说明就永远挂着')
    }
  }

  // 只测量、不判分的那一半：非管理端 GET 路由同样被同一个解析器读一遍，但**不进 problems**。
  // 为什么不顺手也闸上：三边关系在这里缺第三边——小程序侧没有"这一格服务端不筛"的登记面，
  // 判红只能逼着人去改别人在飞的控制器。为什么不干脆不测：那样这条未决就只能靠猜。
  // 于是留成一份可复跑的数字，出处与归属写在台账 §72.7。
  if (measureNonAdmin) {
    for (const [route, item] of Object.entries(doc?.paths ?? {})) {
      if (route.startsWith(ADMIN_QUERY_SCOPE)) continue
      const operation = item?.get
      if (!operation) continue
      const names = contractQueryParamNames(doc, operation, [], `GET ${route}`)
        .filter((name) => name && !QUERY_STRUCTURAL_PARAMS.has(name))
      if (names.length === 0) continue
      probe.routes += 1
      probe.params += names.length
      const handler = handlers.get(`GET ${normalizePath(route)}`)
      if (!handler) {
        probe.noHandler.push(`${route}（${names.join(', ')}）`)
        continue
      }
      for (const name of names) {
        const found = handler.declared.find((decl) => decl.wire === name)
        if (!found || !found.read) probe.unread.push(`${route}#${name} —— ${!found ? '参数表里没有' : '收了未读'}`)
      }
      // 同一把尺子的另一半：那边声明了而契约里说不出来的参数（同样只测量）
      const declaredNames = contractQueryParamNames(doc, operation, [], `GET ${route}`)
      for (const decl of handler.declared) {
        if (!declaredNames.includes(decl.wire)) probe.undocumented.push(`${route}#${decl.wire} —— ${decl.java}`)
      }
    }
  }

  return {
    problems, routes, params, bound, registered, skipped: false, reason: '', table, probe,
    reverseHandlers, reverseDeclarations, reverseUndocumented, pathHandlers, pathFindings,
    registryFilters: registry.size, handlers: handlers.size,
  }
}

// ==================== H 段：契约声明的出参枚举格 ⇄ 服务端登记 ⇄ 调用点 ====================

/**
 * F/G 段管"进来的值"：查询参数有没有值域、收下了有没有真去筛。H 段管**出去的值**——
 * 契约在管理端响应里承诺的每一枚枚举属性，服务端要么过出参闸下发，要么显式登记"这一格今天不发"。
 *
 * | 契约声明 | 服务端登记并接线 | 出口与 required 一致 | 前端登记不发 | 结论 |
 * | --- | --- | --- | --- | --- |
 * | 是 | 是 | 是 | — | 正常 |
 * | 是 | 否 | — | 是 | 已登记的"根本不发"：页面不会等到一格里没有的东西 |
 * | 是 | 是 | 否 | — | 必发格被省略 / 可选格把整页打死 |
 * | 是 | 否 | — | 否 | **违约面**：值原样出去（可能越界），或者这一格悄悄没人管 |
 * | 是 | 是 | 是 | 是 | 那条登记是死的（EMIT_GAP_STALE） |
 * | 否 | 是 | — | — | 那条登记是死的（EMIT_CELL_STALE） |
 *
 * 出口模式不许由人手工挑：它等于"这一格域外时页面是报错还是少一列"，
 * 判据取契约自己的 {@code required} 列表——两侧同源于契约，才有对账可言。
 */
const VOCABULARY_FILE = join(BACKEND_ROOT, 'com', 'feige', 'v2', 'web', 'rest', 'admin', 'AdminStateVocabulary.java')
const ADMIN_REST_DIR = join(BACKEND_ROOT, 'com', 'feige', 'v2', 'web', 'rest', 'admin')
/** 折算的唯一出处（§76 把两族 ×N 收进来的那个文件）；第四刀拿它的**方法体**当事实源。 */
const WIRE_FILE = join(BACKEND_ROOT, 'com', 'feige', 'v2', 'web', 'rest', 'V2Wire.java')

/** 就地解引用：$ref 落到 components.schemas，非 $ref 的节点原样返回（内联对象也算一个 schema）。 */
function contractEmissionDeref(doc, node) {
  if (!node || typeof node !== 'object') return null
  if (typeof node.$ref !== 'string') return node
  if (!node.$ref.startsWith('#/')) return null
  return node.$ref.slice(2).split('/').reduce((acc, part) => (acc ? acc[part.replace(/~/g, '/')] : undefined), doc) ?? null
}

/**
 * 契约面：管理端 2xx 响应行 schema 里的每一枚枚举属性，**含行内一层 $ref 指出去的那个子对象**。
 *
 * 返回两样东西，H 段的两刀各用一样：
 *   {@code cells} —— `行.属性 → {required, enumName, values, routes}`：第一刀的分母（登记 ⇄ 出口模式 ⇄ 前端"不发"）；
 *   {@code rows}  —— 每张行 schema 的**全量属性集**与其中的枚举行号：第二刀用它按分量集反查发射形状。
 *
 * 为什么第二刀要全量属性、又为什么要按名字之外的事来定位发射点：Java 视图记录只发契约声明的一部分
 * （AdminUserRecord 声明 10 格、AdminUserView 只有 8 格——另两格无事实源），所以"这张行由哪个 record
 * 承载"只能是**子集**关系；而类名靠不住——ActionReceipt / AnnouncementView / RatingView / FeedbackView
 * 各在两个控制器里重名且形状不同（探针读数见 audit-evidence/task-11/w1-probe-75*.mjs）。
 */
function collectContractEmissionCells(doc, problems) {
  const cells = new Map()
  const rows = new Map()
  /** 一枚行 schema 进索引：属性全集、其中的枚举行号、出现在哪些路由上。 */
  const noteRow = (index, name, schema, route) => {
    const cur = index.get(name) ?? {
      props: new Set(), enums: new Set(), req: new Set(), routes: new Set(), hosts: new Set(),
      scales: new Map(), scaledBy: new Set(),
    }
    for (const prop of Object.keys(schema.properties ?? {})) {
      const target = contractEmissionDeref(doc, schema.properties[prop])
      cur.props.add(prop)
      if (Array.isArray(target?.enum)) cur.enums.add(prop)
      // 名字带倍率后缀的格：契约说了 ×N 的进第四刀分母，没说的只进"缺口"读数（不判红，见 SCALE_UNDECLARED）
      if (SCALED_SUFFIX.test(prop)) {
        const declared = DECLARED_SCALE.exec(String(target?.description ?? ''))
        if (declared) cur.scales.set(prop, Number(declared[1]))
        else cur.scaledBy.add(prop)
      }
    }
    // 契约的 required 清单（含非枚举格）：第三刀"必发的格必须有值到场"的分母由这里派生
    for (const prop of Array.isArray(schema.required) ? schema.required : []) {
      if (cur.props.has(prop)) cur.req.add(prop)
    }
    cur.routes.add(route)
    index.set(name, cur)
    return cur
  }
  /** 一枚枚举属性进分母。同名格从多条路由汇进来时只补路由，不另设判据（同 §74 的理由）。 */
  const noteCell = (rowName, prop, def, requiredList, route, via) => {
    const target = contractEmissionDeref(doc, def)
    if (!target || !Array.isArray(target.enum)) return
    const key = `${rowName}.${prop}`
    const known = cells.get(key)
    if (known) {
      // 行 schema 是按**名字**解引用的，所以 required 与值集只可能有一份——"两条路由对同一格
      // 说法不同"在这里结构上就构造不出来。（能构造出来的那种分裂是响应里内联一行 schema，
      // 那由 EMIT_SCHEMA_UNNAMED 点名。）这里只补路由，写了永远不会红的判据等于自造假覆盖。
      known.routes.add(route)
      if (via) known.via.add(via)
      return
    }
    cells.set(key, {
      required: requiredList.includes(prop),
      enumName: typeof def.$ref === 'string' ? def.$ref.split('/').pop() : '(inline)',
      values: target.enum,
      routes: new Set([route]),
      via: new Set(via ? [via] : []),
      row: rowName,
    })
  }
  for (const [route, item] of Object.entries(doc?.paths ?? {})) {
    if (!route.startsWith(ADMIN_QUERY_SCOPE)) continue
    for (const [verb, operation] of Object.entries(item ?? {})) {
      if (!['get', 'post', 'put', 'patch', 'delete'].includes(verb) || !operation?.responses) continue
      for (const [code, response] of Object.entries(operation.responses)) {
        if (!/^2/.test(String(code))) continue
        const declared = response?.content?.['application/json']?.schema
        if (!declared) continue
        // 这里不用 F 段那枚 resolveSchema：它只认 $ref 与内联 enum，遇到**内联对象**返回 null，
        // 于是"响应行 schema 是内联写的"这一形状会被整段跳过——正是要抓的那种漏法。
        const top = contractEmissionDeref(doc, declared)
        if (!top) continue
        // 列表响应：行 schema 在 items 的 items 里；单资源响应：顶层就是那一行
        const rowRef = top.properties?.items?.items ?? null
        const rowName = typeof rowRef?.$ref === 'string' ? rowRef.$ref.split('/').pop()
          : (typeof declared.$ref === 'string' ? declared.$ref.split('/').pop() : null)
        const row = rowRef ? contractEmissionDeref(doc, rowRef) : top
        if (!row) continue
        if (!rowName) {
          fail(problems, 'EMIT_SCHEMA_UNNAMED',
            `${verb.toUpperCase()} ${route} 的响应行 schema 是内联对象（${code}）：`
            + '没有名字就无法与服务端登记表对上坐标，这一段的分母会漏掉它')
          continue
        }
        if (!row.properties) continue
        const op = `${verb.toUpperCase()} ${route}`
        noteRow(rows, rowName, row, op)
        const requiredList = Array.isArray(row.required) ? row.required : []
        for (const [prop, def] of Object.entries(row.properties)) {
          noteCell(rowName, prop, def, requiredList, op)
          // 行内一层 $ref：嵌在行里的子对象同样发给页面，它的枚举格若不进分母，
          // "外层每一格都过闸、内层原样透"就成了没人管的漏点（实测的第一例见台账 §75）。
          const nestedName = typeof def.$ref === 'string' ? def.$ref.split('/').pop() : null
          const nested = nestedName ? contractEmissionDeref(doc, def) : null
          if (!nested?.properties || Array.isArray(nested.enum)) continue
          const nestedIndex = noteRow(rows, nestedName, nested, op)
          nestedIndex.hosts.add(`${rowName}.${prop}`)
          for (const [child, childDef] of Object.entries(nested.properties)) {
            noteCell(nestedName, child, childDef,
              Array.isArray(nested.required) ? nested.required : [], op, `${rowName}.${prop}`)
          }
        }
      }
    }
  }
  return { cells, rows }
}

/**
 * Java 登记面：{@code AdminStateVocabulary.EMITTED} 的键与它指向的常量。
 *
 * 值集只有在"常量是字面量 List.of(\"A\", ...)"时才在这里比；写成 {@code names(Xxx.values())}
 * 或引用别的类的字符串常量的那些，值域由 {@code AdminStateVocabularyTest} 反射钉——
 * 这里读不懂不等于没人管，所以那些格的 values 记成 null（跳过值比对，仍比键与出口模式）。
 */
function collectEmissionRegistry(problems) {
  if (!existsSync(VOCABULARY_FILE)) {
    fail(problems, 'EMIT_REGISTRY_MISSING',
      `找不到出参登记表：${relative(REPO, VOCABULARY_FILE)}——H 段没有第二边可对账`)
    return null
  }
  const source = stripComments(readFileSync(VOCABULARY_FILE, 'utf8'))
  const anchor = source.search(/\bMap<\s*String\s*,\s*List<\s*String\s*>\s*>\s+EMITTED\s*=/)
  const open = anchor < 0 ? -1 : source.indexOf('(', source.indexOf('Map.ofEntries', anchor))
  const close = open < 0 ? -1 : endOfBalanced(source, open)
  if (close < 0) {
    fail(problems, 'EMIT_REGISTRY_UNPARSEABLE',
      '读不出 EMITTED = Map.ofEntries(...) 的配对括号：H 段的第二边读不出来，不能当作通过')
    return null
  }
  const body = source.slice(open + 1, close - 1)
  const entries = [...body.matchAll(/Map\.entry\(\s*"([^"]+)"\s*,\s*([A-Za-z_][\w.]*)\s*\)/g)]
    .map((match) => ({ cell: match[1], constant: match[2] }))
  const declared = (body.match(/Map\.entry\(\s*"/g) ?? []).length
  if (entries.length !== declared) {
    fail(problems, 'EMIT_REGISTRY_UNPARSEABLE',
      `EMITTED 里有 ${declared} 条 Map.entry，只解析出 ${entries.length} 对"键+常量"：`
      + '登记形状不认识的那几条不会参与对账，整段判为读不出来')
    return null
  }
  const constants = new Map()
  for (const match of source.matchAll(/List<\s*String\s*>\s+([A-Z_0-9]+)\s*=\s*([\s\S]*?);/g)) {
    const initializer = match[2]
    const literals = [...initializer.matchAll(/"([^"]*)"/g)].map((item) => item[1])
    // 只有"清一色字符串字面量"才算读得出值集：掺了 X.CONST 那种跨类常量的交给 Java 反射那条判据
    const crossClass = /[A-Za-z_][\w]*\.[A-Z_]/.test(initializer)
    constants.set(match[1], literals.length > 0 && !crossClass ? literals : null)
  }
  const cells = new Map()
  for (const entry of entries) {
    const resolved = constants.has(entry.constant) ? constants.get(entry.constant) : undefined
    cells.set(entry.cell, {
      constant: entry.constant,
      values: resolved ?? null,
      unresolved: resolved === undefined,
    })
  }
  return cells
}

/** record 头 → 分量表（**按声明顺序**，第三刀要靠序位对齐构造实参）。读不出来返回 null。 */
function recordComponents(header) {
  const open = header.indexOf('(')
  if (open < 0) return null
  const close = endOfBalanced(header, open)
  if (close < 0) return null
  return splitTopLevel(header.slice(open + 1, close - 1)).map((part) => {
    const tokens = part.trim().split(/[\s<>,]+/).filter(Boolean)
    if (tokens.length < 2) return null
    // 原生类型（boolean/int/long…）按定义不可能发 null，这一格不需要到场闸
    return { name: tokens[tokens.length - 1], primitive: PRIMITIVE_TYPES.has(tokens[0]) }
  }).filter(Boolean)
}
const PRIMITIVE_TYPES = new Set(['boolean', 'int', 'long', 'double', 'float', 'short', 'byte', 'char'])

/** 按顶层逗号切分（括号/方括号/花括号/尖括号内不切）——分量表与构造实参共用。 */
function splitTopLevel(text) {
  const parts = []
  let buf = '', depth = 0
  for (const char of text) {
    if ('<([{'.includes(char)) depth += 1
    else if ('>)]}'.includes(char)) depth -= 1
    if (char === ',' && depth === 0) { parts.push(buf); buf = '' } else buf += char
  }
  parts.push(buf)
  return parts.map((part) => part.trim()).filter(Boolean)
}

/**
 * 发射点自承可空的读法：这些表达式自己写着"这里可能没有值"。
 * 契约说必发而发射点这么写，两边只能有一个对——第三刀就是来逼这一处表态的。
 *
 * <p>这里按**名字**认这几枚 helper，是个可被绕过的口径（把 `field` 改叫 `maybeField` 就躲开了）。
 * 所以同一刀还配了 {@link nullableHelpersInFile}：按声明体判，与名字无关。两者取并集。
 */
const NULLABLE_READ = /\b(?:field|instant|longField|integer|boolField|booleanField)\(\s*row\s*,|\?\s*null\s*:|\.orElse\(\s*null\s*\)/

/**
 * 第四刀（折算口径）的三面事实源。
 *
 * <p>为什么单独一刀：值域闸判得出"这一格越界没有"，判不出"服务端乘的是不是一千、页面除的是一千还是
 * 一万"。§76 那两枚 ×10000（{@code Rating.scoreBps} 与 {@code Course.creditBps}）都是这么来的，
 * 而且都在**可选格**上——第三刀按契约 required 走分母，压根不访问它们，所以当时只能靠手抓。
 */
const SCALED_SUFFIX = /(Bps|Basis|BasisPoints|Minor)$/
const DECLARED_SCALE = /×\s*(\d{2,7})/
const VIA_WIRE = /\bV2Wire\s*\.\s*(\w+)\s*\(/
const MOVE_POINT = /movePoint(Right|Left)\s*\(\s*(\d+)\s*\)/
/**
 * 页面把线上的整数除回可读值：{@code formatBps(asRow(row).creditBps, 100)}。
 *
 * <p>第一个实参里允许有括号（{@code asRow(row).creditBps} 就是页面里的真写法），只不许有逗号——
 * 一有逗号就跨到下一个实参去了。反面实测：早期写成 `[^,()]*?` 时三处只认出一处，
 * 而"认出一处"照样过掉 inert 那枚哨兵（见 §78.3），所以通过行里把"认出几处 / 比上几处"两个数都打出来。
 */
const PAGE_DIVIDE = /formatBps\(\s*[^,]*?\.(\w+)\s*,\s*(\d+)\s*\)/g

/**
 * {@code V2Wire} 里每一枚折算方法实际乘了多少（{@code movePointRight(k)} ⇒ 10^k）。
 *
 * <p>取**方法体**而不是注释：{@code stripComments} 先过一遍，否则 javadoc 里那句
 * "倍数写岔过一次（×10000 那条…）"会被读成这一枚方法就是 ×10000——历史上确实岔过，
 * 但判据要问的是现在。认不出倍数的方法（{@code tenant} 那类只做字符串化）记 null，
 * 由调用方退回"判不了"，绝不当成一致。
 */
function wireScaleMethods(problems) {
  const out = new Map()
  if (!existsSync(WIRE_FILE)) {
    fail(problems, 'SCALE_WIRE_FILE_MISSING', `折算的单一出处读不到：${relative(REPO, WIRE_FILE)}`)
    return out
  }
  const source = stripComments(readFileSync(WIRE_FILE, 'utf8'))
  for (const match of source.matchAll(/\bstatic\s+[\w<>,.\[\]?\s]+?\s(\w+)\s*\(([^)]*)\)\s*\{/g)) {
    const brace = match.index + match[0].length - 1
    const end = endOfBalanced(source, brace)
    if (end < 0) continue
    const body = source.slice(brace + 1, end)
    const move = MOVE_POINT.exec(body)
    let multiplier = null
    let moveText = ''
    if (move) {
      const digits = Number(move[2])
      multiplier = move[1] === 'Right' ? 10 ** digits : 10 ** -digits
      moveText = move[0]
    }
    out.set(match[1], { multiplier, moveText, body: body.replace(/\s+/g, ' ').trim().slice(0, 120) })
  }
  return out
}

/** 管理端页面里"除回可读值"的那些格：`格名 → [{文件, 除数}]`（同名格可能出现在多个页面）。 */
function collectPageDivisors(problems) {
  const out = new Map()
  const adminRoot = CLIENT_ROOTS[0]
  const files = walk(adminRoot, (name) => name.endsWith('.vue'))
  for (const file of files) {
    const source = readFileSync(file, 'utf8')
    for (const match of source.matchAll(PAGE_DIVIDE)) {
      const list = out.get(match[1]) ?? []
      list.push({ file: relative(REPO, file).split(sep).join('/'), divisor: Number(match[2]) })
      out.set(match[1], list)
    }
  }
  if (out.size === 0) {
    fail(problems, 'SCALE_PAGE_SCAN_EMPTY',
      `管理端页面里一枚 formatBps(格, 除数) 都没读到（扫了 ${files.length} 份 .vue）：`
      + '要么页面改了写法、要么 PAGE_DIVIDE 这个量具塌了——两种都会让"除数与契约一致"这句变成空话')
  }
  return out
}

/**
 * 本文件里声明的、**声明体自己写着可能返回 null** 的静态 helper 名。
 *
 * <p>判据只朝一个方向用：认出一枚 helper 可空，就把"必发格从它取值"判红；认不出（方法在别的模块、
 * 或体里没有 null 字样）一律退回"判不了"的提示，绝不当成"这一格必然到场"——声明体不含 null
 * 并不等于不返回 null（`return row.createdAt();` 就是反例），所以这一枚量具只对红负责，不对绿负责。
 */
function nullableHelpersInFile(source) {
  const names = new Set()
  for (const match of source.matchAll(/\bstatic\s+(?:final\s+)?[\w.]+(?:<[^;{]*?>)?\s+(\w+)\s*\([^;{]*\)\s*\{/g)) {
    const open = source.indexOf('{', match.index + match[0].length - 1)
    const close = endOfBalanced(source, open)
    if (close < 0) continue // 读不出体就算认不出，不猜
    const body = source.slice(open, close)
    if (/\breturn\b[^;]*\bnull\b/.test(body) || /\?\s*null\s*:/.test(body)) names.add(match[1])
  }
  return names
}

/**
 * Java 发射面（H 段第二刀的两个视图，同一次扫描产出）：
 *
 *   {@code shapes} —— rest/admin 下每条 record 声明的**分量名集合**。形状的身份是 `(文件, 记录名)`，
 *     不能只按名字：ActionReceipt / AnnouncementView / RatingView / FeedbackView 各在两个控制器里
 *     重名而形状不同，只按名字 join 会把 A 文件的构造点算到 B 文件头上（探针 II 实测）。
 *   {@code sites}  —— 每一处 {@code new R(...)} 的实参区间里过了哪几枚闸、用的哪个出口。
 *     内层构造表达式的区间<b>要扣掉</b>：外层 span 天然包含内层，不扣的话内层那一次的闸调用
 *     会被算到外层头上，正是一个"看着判了其实没判"的假绿形状。
 *   {@code nullableHelpers} —— 每份文件里"声明体自承可空"的静态 helper 名（第三刀的按名认法的补集）。
 *
 * 为什么只认"长在构造表达式实参里的闸"：探针实测（w1-probe-75c）rest/admin 下每一枚闸键今天都在
 * 某一处 {@code new R(} 的实参区间里，所以这个口径不会误伤现有写法；反过来，先算好值再传进来的写法
 * 会被判成"没接线"——门禁无法证明那枚值真进了这一次构造，把闸调用写在实参里既是最省的写法也是可判的写法。
 */
function collectAdminEmissionFaces(problems) {
  const shapes = []
  const sites = []
  const nullableHelpers = new Map()
  const sources = new Map()
  for (const file of walkJava(ADMIN_REST_DIR)) {
    const label = relative(REPO, file).split(sep).join('/').replace(/^server-v2\/feige-web\/src\/main\/java\/com\/feige\/v2\/web\/rest\/admin\//, '')
    const source = stripComments(readFileSync(file, 'utf8'))
    nullableHelpers.set(label, nullableHelpersInFile(source))
    for (const match of source.matchAll(/\brecord\s+([A-Z]\w*)\s*(?:<[^>]*>)?\s*\(/g)) {
      const components = recordComponents(source.slice(match.index, match.index + 4000))
      if (!components) {
        fail(problems, 'EMIT_SHAPE_UNPARSEABLE',
          `${label} 里的 record ${match[1]} 的分量表读不出来（括号配不上或超出读取窗口）：`
          + '这一格承载不了任何对账，读不出来判红而不是跳过')
        continue
      }
      shapes.push({
        file: label,
        record: match[1],
        components,
        names: new Set(components.map((component) => component.name)),
      })
    }
    const spans = []
    for (const match of source.matchAll(/\bnew\s+([A-Z]\w*)\s*\(/g)) {
      const open = match.index + match[0].length - 1
      const close = endOfBalanced(source, open)
      if (close < 0) {
        fail(problems, 'EMIT_SHAPE_UNPARSEABLE',
          `${label} 里的 new ${match[1]}( 括号配不上：这一处发射的实参区间读不出来，不能当作已过闸`)
        continue
      }
      spans.push({ record: match[1], open, close })
    }
    for (const span of spans) {
      const nested = spans.filter((other) => other !== span
        && other.open >= span.open && other.close <= span.close)
      const gates = new Map()
      const gateText = source.slice(span.open, span.close)
      for (const gate of gateText.matchAll(/\b(requireEmitted|requirePresent|emitOrOmit)\(\s*"([^"]+)"/g)) {
        const at = span.open + gate.index
        if (nested.some((other) => at >= other.open && at < other.close)) continue
        gates.set(gate[2], gate[1] === 'requireEmitted' ? 'require'
          : gate[1] === 'requirePresent' ? 'present' : 'omit')
      }
      // 实参按顶层逗号切，与 record 分量表**同序**——第三刀要问的就是"这一格的槽位上写的是什么"
      sites.push({
        file: label,
        record: span.record,
        at: span.open,
        gates,
        args: splitTopLevel(gateText.slice(1, gateText.length - 1)),
      })
    }
    sources.set(label, source)
  }
  const byCell = new Map()
  for (const site of sites) {
    for (const [cell, mode] of site.gates) {
      if (!byCell.has(cell)) byCell.set(cell, new Map())
      const modes = byCell.get(cell)
      if (!modes.has(mode)) modes.set(mode, [])
      modes.get(mode).push(`${site.file}#${site.record}`)
    }
  }
  return { shapes, sites, byCell, nullableHelpers, sources }
}

/**
 * 槽位上是一枚裸标识符时，回看它在同一文件里<b>最近一次</b>的声明赋值，取右侧表达式。
 *
 * <p>这一支是给第三刀补躲法的：把 {@code field(row, "x")} 提成一句
 * {@code Long x = value == null ? null : ...;} 再传裸名字，槽位本身看着人畜无害，
 * 实测这一格就是这么把 {@code Rating.scoreBps} 的可空读法藏过去的（§76）。
 * 找不到赋值（形参、字段、跨方法作用域）就返回 null——照旧退回"判不了"的提示，不作数。
 */
function nearestAssignment(faces, file, beforeIndex, identifier) {
  const source = faces.sources.get(file)
  if (!source || !/^[a-z_$][\w$]*$/.test(identifier)) return null
  let found = null
  const pattern = new RegExp(
    '\\b[A-Za-z_$][\\w.$]*(?:<[^;=]*?>)?(?:\\[\\])?\\s+' + identifier + '\\s*=\\s*([^;]{1,400});', 'g')
  for (const match of source.matchAll(pattern)) {
    if (match.index < beforeIndex) found = match[1].trim()
    else break
  }
  return found
}

/** 一个 Java 形状是否承载这张契约行：分量集是行属性集的**子集**，且含其中至少一枚枚举行号。 */
function carriersOfRow(shapes, row) {
  return shapes.filter((shape) => [...shape.names].every((c) => row.props.has(c))
    && [...shape.names].some((c) => row.enums.has(c)))
}

function checkAdminEmittedDomains(doc, backendReady) {
  const problems = []
  if (!backendReady) {
    return { skipped: true, problems, cells: 0, reason: '后端 C 侧本轮 SKIP（feige-web 下没有 @*Mapping 处理器），出参面对账无从谈起' }
  }
  const { cells, rows } = collectContractEmissionCells(doc, problems)
  if (cells.size === 0) {
    fail(problems, 'EMIT_CELLS_EMPTY',
      '从契约里一枚管理端枚举格都没派生出来：分母塌了，这一段从此对任何路由空转')
    return { skipped: true, problems, cells: 0, reason: '契约侧分母为 0（见 EMIT_CELLS_EMPTY），H 段不判分' }
  }
  const registry = collectEmissionRegistry(problems)
  if (!registry) {
    return {
      skipped: true, problems, cells: cells.size,
      reason: '出参登记表读不出来（见 EMIT_REGISTRY_*），H 段不判分',
    }
  }
  const faces = collectAdminEmissionFaces(problems)
  const sites = faces.byCell
  const gaps = collectCapabilityGaps(problems)
  const fieldGaps = new Set(
    gaps ? [...gaps.entries()].filter(([, kind]) => kind === 'field').map(([key]) => key) : [])

  let gated = 0
  let declaredAbsent = 0
  /** 第一刀判成"登记不发"的格留给第二刀用：视图形状里若已经装了它，那条登记就是死的。 */
  const gapCells = new Map()
  const table = []
  for (const [cell, info] of [...cells.entries()].sort()) {
    const prop = cell.slice(cell.indexOf('.') + 1)
    // "这一格根本不发"这条退路只对**可选格**开：契约把某一格写进 required，就等于承诺它必到，
    // 拿一条 field 登记去按住它，等于让登记表推翻契约。
    // 这一条本来不是"严格一点"那么好讲——首轮实测撞出来的是一枚假红：
    // 既有的 POST /admin/feedback#state 登记说的是**请求体**那枚 state（结单原因不进事实），
    // 而 H 按"路由 + 属性名"去配，把它读成了响应行 Feedback 的 state 一格不发。
    // 坐标同名而两侧语义不同，只有"必发格不许登记成不发"这条规矩能把它稳稳切开。
    const gapKey = info.required ? undefined
      : [...info.routes].map((route) => `${route}#${prop}`).find((key) => fieldGaps.has(key))
    const entry = registry.get(cell)
    const modes = sites.get(cell)
    let verdict
    if (entry) {
      if (!modes || modes.size === 0) {
        fail(problems, 'EMIT_CELL_NO_CALLSITE',
          `${cell} 登记了值域（常量 ${entry.constant}）但 rest/admin 下没有任何调用点：闸门是空的，值仍原样出去`)
        verdict = '登记未接线'
      } else {
        const expected = info.required ? 'require' : 'omit'
        const wrong = [...modes.keys()].filter((mode) => mode !== expected)
        if (wrong.length > 0) {
          fail(problems, 'EMIT_MODE_WRONG',
            `${cell} 在契约里${info.required ? '是必发格，只能过 requireEmitted' : '是可选格，只能走 emitOrOmit'}，`
            + `实际用了 ${wrong.join(' + ')}（在册出口：${[...modes.keys()].join(' + ')}）——`
            + '必发格省略等于替管理员抹掉一列，可选格报错等于让一行脏数据打死整页')
        }
        if (entry.unresolved) {
          fail(problems, 'EMIT_CONST_UNRESOLVED',
            `${cell} 指向的常量 ${entry.constant} 在本文件里读不出定义：登记悬空，值域无从比对`)
        } else if (entry.values && entry.values.join('|') !== info.values.join('|')) {
          fail(problems, 'EMIT_DOMAIN_DRIFT',
            `${cell} 的值域与契约 ${info.enumName} 不一致（顺序也是契约的一部分）\n`
            + `        契约：${info.values.join(', ')}\n        登记：${entry.values.join(', ')}`)
        }
        if (wrong.length === 0) {
          gated += 1
          verdict = info.required ? '必发·过闸' : '可选·过闸'
        } else verdict = '出口模式不符'
        if (gapKey) {
          fail(problems, 'EMIT_GAP_STALE',
            `能力登记表还按 ${gapKey} 说"这一格不发"，但服务端已经有调用点在发它：登记该删——`
            + '留着它，将来这一格真出问题时会先被读成"已登记的缺口"')
        }
      }
    } else if (gapKey) {
      declaredAbsent += 1
      verdict = `登记不发（${gapKey}）`
      gapCells.set(cell, gapKey)
      if (sites.has(cell)) {
        fail(problems, 'EMIT_GAP_CALLSITE_CONFLICT',
          `${cell} 登记为"不发"，却又在 rest/admin 里有 ${[...sites.get(cell).keys()].join(' + ')} 调用点：两侧各说一遍`)
      }
    } else {
      fail(problems, 'EMIT_CELL_UNREGISTERED',
        `契约声明的出参枚举格 ${cell}（${info.enumName}，${[...info.routes].sort().join(', ')}）既没有登记值域，`
        + (info.required
          ? '也没有登记"这一格不发"——而它在契约里是必发格：要么接进出参闸，要么把这一格从 required 里拿掉再登记'
          : '也没有登记"这一格不发"：这一格发什么都不判，页面收到契约外的值只会渲染成空白'))
      verdict = '未登记'
    }
    table.push({ cell, verdict, required: info.required, routes: [...info.routes].sort().join(', ') })
  }

  for (const cell of registry.keys()) {
    if (!cells.has(cell)) {
      fail(problems, 'EMIT_CELL_STALE',
        `出参登记表里的 ${cell} 在契约里已经不是管理端响应的枚举格了：改名/删格都要同步登记（留着它，`
        + '闸门会继续为一个不存在的坐标判值域，而真那一格仍然没人管）')
    }
  }
  // 调用点上的键必须登记过：没登记的键在**运行时**是 domainOfEmitted 直接 500（fail-closed），
  // 但门禁这一侧看不见的话，一次拼写错误就能带着"全绿"上线，然后在第一次真打到那一页时炸。
  // 这一条与 EMIT_CELL_STALE 是一对：那边管"登记了没人发"，这边管"发了没登记"。
  //
  // 到场闸（requirePresent）不在这一对里：它判的是"值到没到"，没有值域可登记，登记表天然不认识它，
  // 拿登记表去卡它等于每接一处就多一枚假红。它自己的纪律在反半格（PRESENT_CELL_NOT_REQUIRED）：
  // 键必须真是契约 required 里的格，否则就是在给一枚合法缺席的格出 500。
  for (const [cell, modes] of sites) {
    const domain = [...modes.keys()].filter((mode) => mode !== 'present')
    if (domain.length === 0 || registry.has(cell)) continue
    fail(problems, 'EMIT_CALLSITE_UNREGISTERED',
      `rest/admin 里有调用点按 "${cell}" 过${domain.join('+')}闸，但出参登记表里没有这一格：运行时它必然 500（闸门只认识登记过的格），`
      + `而门禁全绿——键拼错了。登记在册的键：${[...registry.keys()].sort().join(', ')}`)
  }

  // ---- H 的第二刀：**每一处发射**都要过闸，而不是"这一格有人在某处过闸"
  // 第一刀把调用点读成"这一格有没有键"，于是同一枚格在第二个视图形状里漏接不会红：
  // 一处接闸 + 一处裸发 = 全绿（§74.7 登记的正是这一格）。要闭上它，得把契约行反查到 Java 形状上
  // （子集关系，理由见 collectAdminEmissionFaces 的注释），再逐处 new R(...) 的实参区间查这一枚键。
  const shapeLabel = (shape) => `${shape.file}#${shape.record}`
  const siteRead = new Map()
  const gapShapeNotes = []
  for (const [rowName, row] of [...rows.entries()].sort()) {
    const enumProps = [...row.enums].filter((prop) => cells.has(`${rowName}.${prop}`))
    if (!enumProps.length) continue
    const carriers = carriersOfRow(faces.shapes, row)
    if (!carriers.length) {
      fail(problems, 'EMIT_ROW_NO_SHAPE',
        `契约行 ${rowName} 声明了 ${enumProps.length} 枚枚举格（${enumProps.join(', ')}，${[...row.routes].join(', ')}），`
        + '而 rest/admin 下没有任何 record 的分量集是它的子集：这一行的发射点定位不了，'
        + '逐构造点的判据在它上面空转——视图换了形状（改名、换封装、改成 Map）就要把这里对上')
      continue
    }
    for (const shape of carriers) {
      const also = [...rows.keys()].filter((other) => other !== rowName
        && carriersOfRow([shape], rows.get(other)).length > 0)
      if (also.length > 0) {
        fail(problems, 'EMIT_SHAPE_AMBIGUOUS',
          `${shapeLabel(shape)} 的分量集同时是 ${rowName} 与 ${also.join(', ')} 的发射形状：`
        + '一枚形状服务两张行时，"这一处发射的是哪一格的值"没有答案，逐点判据只能空转。'
        + '让两侧的形状差一格（或在契约侧改属性名）再来对账——按名字猜不算对账')
        continue
      }
      for (const prop of enumProps.filter((p) => shape.names.has(p))) {
        const cell = `${rowName}.${prop}`
        // 登记为"不发"的格：视图形状里装了它，说明那条登记要么该删要么这一格在裸发。
        // 但分量在场不等于值到场（non_null 序列化下 null 就省略），这里比不了 ⇒ 提示而不是红。
        if (gapCells.has(cell)) {
          gapShapeNotes.push(`${cell} 登记不发（${gapCells.get(cell)}），而发射形状 ${shapeLabel(shape)} 里有这一枚分量：确认它是恒 null 还是该接闸`)
          continue
        }
        if (!registry.has(cell)) continue // 未登记的格由 EMIT_CELL_UNREGISTERED 点名，这里不重复
        const cur = siteRead.get(cell) ?? { total: 0, missing: [] }
        for (const site of faces.sites) {
          if (site.file !== shape.file || site.record !== shape.record) continue
          cur.total += 1
          if (!site.gates.has(cell)) cur.missing.push(shapeLabel(shape))
        }
        siteRead.set(cell, cur)
      }
    }
  }
  let siteTotal = 0
  let siteMissing = 0
  for (const [cell, read] of [...siteRead.entries()].sort()) {
    siteTotal += read.total
    siteMissing += read.missing.length
    if (read.missing.length > 0) {
      fail(problems, 'EMIT_SITE_NO_GATE',
        `${cell} 有 ${read.missing.length}/${read.total} 处发射没有过闸（${[...new Set(read.missing)].join(', ')}）：`
        + '同一枚格在别处接了闸不等于这一处也接了——值从这一处原样出去，页面按契约枚举建的标签表只会把它渲染成空白')
    } else if (read.total === 0) {
      fail(problems, 'EMIT_GATE_NOT_ON_SHAPE',
        `${cell} 登记了值域、也有闸调用，但没有一处落在这一行的发射形状上（候选形状：`
        + `${carriersOfRow(faces.shapes, rows.get(cell.slice(0, cell.indexOf('.')))).map(shapeLabel).join(', ')}）：`
        + '闸门没长在这一行的构造点上，值仍原样出去')
    }
  }
  for (const t of table) {
    const read = siteRead.get(t.cell)
    t.sites = read ? `${read.total - read.missing.length}/${read.total}` : '—'
  }

  // ---- H 的第三刀：契约 required 的**每一格**都要有值到场，不只是枚举那几格
  // §75 修掉的那枚缺陷（author 半空）的形状是"必发格发了 null ⇒ non_null 把整键省掉"，与值域无关，
  // 只判枚举行的 H 对它全看不见。这一刀问的是发射点自己：那一格的槽位上，写的可是一句"这里可能没有值"。
  let presentGated = 0
  let presentTyped = 0
  let presentBare = 0
  let presentOpaque = 0
  let presentUnlocated = 0
  let presentViaNullableHelper = 0
  const presentNotes = []
  // 肯定性断言：按声明体认可空的那一枚量具今天必须至少认出helper，否则"少了几枚提示"这种
  // 退化没人看得见——正则一坏，判不了的面就悄悄变成"看起来没问题"，那正是量具最危险的失效形状。
  const helperNames = [...new Set([...faces.nullableHelpers.values()].flatMap((set) => [...set]))].sort()
  if (helperNames.length === 0) {
    fail(problems, 'PRESENT_HELPER_SCAN_EMPTY',
      'rest/admin 下一枚"声明体自承可空"的静态 helper 都没认出来：要么真的没有（那 field/instant 那批读法'
      + '是怎么写的？），要么 nullableHelpersInFile 的解析塌了——两种都必须先看一眼，不能当作通过')
  }
  for (const [rowName, row] of [...rows.entries()].sort()) {
    for (const prop of [...row.req].filter((p) => !row.enums.has(p)).sort()) {
      const cell = `${rowName}.${prop}`
      let sitesJudged = 0
      const carriers = faces.shapes.filter((shape) => [...shape.names].every((c) => row.props.has(c))
        && shape.names.has(prop))
      for (const shape of carriers) {
        const slot = shape.components.findIndex((c) => c.name === prop)
        const primitive = shape.components[slot]?.primitive === true
        for (const site of faces.sites) {
          if (site.file !== shape.file || site.record !== shape.record) continue
          sitesJudged += 1
          if (site.gates.get(cell) === 'present' || site.gates.get(cell) === 'require') { presentGated += 1; continue }
          if (primitive) { presentTyped += 1; continue } // 原生类型按定义不可能发 null
          if (slot < 0 || site.args.length !== shape.components.length) {
            presentOpaque += 1
            presentNotes.push(`${cell} ⇄ ${shapeLabel(shape)} 槽位对不上（实参 ${site.args.length} 个 / 分量 ${shape.components.length} 个）：判不了，既不算通过也不算红`)
            continue
          }
          const expr = site.args[slot]
          // 裸标识符先回看它的赋值右侧：可空的读法提成一行局部变量，槽位上就只剩一个名字（§76 实测）
          const hoisted = nearestAssignment(faces, shape.file, site.at, expr)
          const judged = hoisted ?? expr
          const viaHelper = [...(faces.nullableHelpers.get(shape.file) ?? [])]
            .filter((name) => new RegExp(`\\b${name}\\s*\\(`).test(judged))
          if (NULLABLE_READ.test(judged) || viaHelper.length > 0) {
            presentBare += 1
            presentViaNullableHelper += viaHelper.length
            fail(problems, 'PRESENT_SITE_NULLABLE',
              `${cell} 在契约里是必发格，而 ${shapeLabel(shape)} 第 ${slot + 1} 槽写的是自承可空的读法 `
              + `"${expr}"${hoisted ? `（它的赋值右侧是 "${hoisted.slice(0, 80)}"）` : ''}`
              + (viaHelper.length ? `（其中的 ${viaHelper.join(' / ')} 声明体自己写着可能返回 null）` : '') + '：'
              + '值没到场时 non_null 会把这一整键省掉，响应体自己就违约（§75 那枚 author:{authorId} 空壳就是这么被真库 IT 抓出来的）。'
              + '两条出路选一条：列本就 NOT NULL ⇒ 接 requirePresent（读到 null 是读模型在说谎）；'
              + '列本来可为 NULL ⇒ 把这一格从契约 required 里拿掉（别替没发生过的事出值）')
          } else {
            presentOpaque += 1
            presentNotes.push(`${cell} 的槽位是 "${expr.slice(0, 60)}"`
              + (hoisted ? `（赋值右侧 "${judged.slice(0, 60)}"）` : '')
              + `（${shapeLabel(shape)}）：这一格到场与否本刀判不了，不计入通过`)
          }
        }
      }
      // 定位不到发射链的必发格：这一刀在它上面一行都没跑。不判红（形状归属要靠猜就等于假绿），
      // 但必须把枚数打印出来——否则"判不了 56 处"这句话会被读成"62 枚都判过了"。
      if (sitesJudged === 0) {
        presentUnlocated += 1
        presentNotes.push(`${cell} 定位不到任何构造点（载体形状 ${carriers.length} 条）：这一枚必发格今天没人判`)
      }
    }
  }
  // 反向半格：requirePresent 的键必须是契约真说了 required 的格。给一枚本来可为 NULL 的格接上到场闸，
  // 等于要求服务端替一条没发生过的事出值——§76 那两格（Announcement.publishedAt、
  // AdminContentRecord.submittedAt）正是这条判据要挡住的方向。
  for (const [cell, modes] of sites.entries()) {
    if (!modes.has('present')) continue
    const dot = cell.indexOf('.')
    const row = rows.get(cell.slice(0, dot))
    if (!row || !row.req.has(cell.slice(dot + 1))) {
      fail(problems, 'PRESENT_CELL_NOT_REQUIRED',
        `rest/admin 里按 requirePresent("${cell}") 判到场，但契约里这一格不在 required 清单中（行在册吗：`
        + `${row ? '在册，那一格是可选的' : '这一张行根本不在管理端响应里'}）：必发是契约说的，不是服务端自己挑的——`
        + '给可选格判到场，等于把"这一格可以没有"这句话收回')
    }
  }

  // ---- H 的第四刀：折算口径三向对账（契约 description 的 ×N ⇄ 发射槽位 ⇄ V2Wire 方法体 ⇄ 页面除数）
  // 值域闸只问"这一格越界没有"，不问"服务端乘的是不是一千、页面除的又是一千还是一万"。§76 那两枚 ×10000
  // 正是从这一缝里漏出去的，而且都落在**可选格**上——第三刀按契约 required 走分母，根本不访问它们。
  const wire = wireScaleMethods(problems)
  const pageDivisors = collectPageDivisors(problems)
  // 页面上"除回可读值"一共认出了几处、其中比上契约的几处——两个数一起打，只报后者会把
  // "量具认不出"读成"没有这种东西"（本轮实测：正则收窄时三处只认一处，比上的那 1 处照样过哨兵）
  const scalePageHits = [...pageDivisors.values()].reduce((sum, list) => sum + list.length, 0)
  let scaleJudged = 0
  let scalePageJudged = 0
  let scaleInline = 0
  let scaleUndeclared = 0
  const scaleNotes = []
  for (const [rowName, row] of [...rows.entries()].sort()) {
    scaleUndeclared += (row.scaledBy?.size ?? 0)
    for (const [prop, declared] of [...(row.scales ?? new Map()).entries()].sort()) {
      const cell = `${rowName}.${prop}`
      let compared = 0
      for (const shape of faces.shapes.filter((s) => [...s.names].every((c) => row.props.has(c)) && s.names.has(prop))) {
        const slot = shape.components.findIndex((c) => c.name === prop)
        for (const site of faces.sites) {
          if (site.file !== shape.file || site.record !== shape.record) continue
          if (slot < 0 || site.args.length !== shape.components.length) continue
          const expr = site.args[slot]
          const hoisted = nearestAssignment(faces, shape.file, site.at, expr)
          const judged = hoisted ?? expr
          const viaWire = VIA_WIRE.exec(judged)
          if (!viaWire) {
            if (MOVE_POINT.test(judged)) {
              scaleInline += 1
              fail(problems, 'SCALE_INLINE_CONVERSION',
                `${cell} 在 ${shapeLabel(shape)} 的槽位上自己写着折算算术 "${judged.slice(0, 90)}"：`
                + '折算必须收进 V2Wire 的单一出处——同一枚契约格在两条路上各乘一次时，值域闸只看得见'
                + '"越界没有"，看不见"两处同不同"（§76 的 ×10000 就是这个形状：列表乘一万、详情乘一千）')
            } else {
              scaleNotes.push(`${cell} 的槽位是 "${expr.slice(0, 60)}"`
                + (hoisted ? `（赋值右侧 "${judged.slice(0, 60)}"）` : '')
                + `（${shapeLabel(shape)}）：既没认出 V2Wire 折算也不含 movePoint*，这一格本刀判不了，不计入通过`)
            }
            continue
          }
          const method = wire.get(viaWire[1])
          if (!method) {
            fail(problems, 'SCALE_WIRE_METHOD_UNREADABLE',
              `${cell} 由 V2Wire.${viaWire[1]}() 供值，但 V2Wire.java 里读不出那一枚方法的体：`
              + '代码编得过而量具读不动，就是量具坏了（不是这一格没问题）')
            continue
          }
          if (method.multiplier === null) {
            scaleNotes.push(`${cell} 由 V2Wire.${viaWire[1]}() 供值，而那个方法体里没有 movePoint*（原样透传）：`
              + `契约声明的是 ×${declared} ⇒ 判不了，不计入通过`)
            continue
          }
          compared += 1
          if (method.multiplier === declared) {
            scaleJudged += 1
            continue
          }
          fail(problems, 'SCALE_MULTIPLIER_MISMATCH',
            `${cell} 契约 description 声明 ×${declared}，而 V2Wire.${viaWire[1]}() 实际是 ${method.moveText}`
            + `（= ${method.multiplier}；体：${method.body}）：上线口径与契约不符——`
            + `页面按 ×${declared} 除回去会把值读偏 ${method.multiplier / declared} 倍`
            + '（§76 那枚 4.5 星发成 45000 就是这条，只是当时没人判得出来）')
        }
      }
      if (compared === 0) {
        scaleNotes.push(`${cell} 没定位到任何"由 V2Wire 折算并比对成功"的发射点（载体形状 `
          + `${faces.shapes.filter((s) => s.names.has(prop)).length} 条）：这一枚折算格今天没人判`)
      }
      // 页面那一侧：除数与契约不符时，用户在页面上看到的数就是偏的，而后端一切读数全对。
      for (const hit of pageDivisors.get(prop) ?? []) {
        scalePageJudged += 1
        if (hit.divisor !== declared) {
          fail(problems, 'SCALE_PAGE_MISMATCH',
            `${cell} 契约声明 ×${declared}，而 ${hit.file} 里 formatBps(…, ${hit.divisor}) 除的是 ${hit.divisor}：`
            + `页面把这一格读成 ${(declared / hit.divisor).toFixed(4)} 倍的样子——`
            + '服务端与契约都对了也没用，这一格在页面上仍然是错的')
        }
      }
    }
  }
  // 页面上除了一枚契约没声明倍率的格：不判红（"契约没写"不等于"页面写错"），但必须数出来——
  // 否则"页面除数全部一致"这句话只对已经声明的那两格成立，读者会以为整面都判过了。
  const declaredProps = new Set([...rows.values()].flatMap((r) => [...(r.scales ?? new Map()).keys()]))
  for (const [prop, hits] of [...pageDivisors.entries()].sort()) {
    if (declaredProps.has(prop)) continue
    scaleNotes.push(`页面用 formatBps(<${prop}>, ${[...new Set(hits.map((h) => h.divisor))].join('/')}) 除这一格，`
      + `而契约的 description 没写 ×N（${hits.map((h) => h.file).join(' / ')}）：本刀判不了，不计入通过`)
  }
  // 量具的量具：这一刀必须至少真比过服务端与页面各一枚，否则"0 项红"只是扫描塌了。
  if (scaleJudged === 0) {
    fail(problems, 'SCALE_CUT_INERT',
      `服务端一侧一枚折算都没比对成功（认出 V2Wire 方法 ${wire.size} 枚、契约声明倍率的格 0 枚对上）：`
      + '不是"口径都一致"，是判据没跑起来——先查 DECLARED_SCALE / VIA_WIRE / nearestAssignment')
  }
  if (scalePageJudged === 0) {
    fail(problems, 'SCALE_CUT_INERT',
      `页面一侧一枚除数都没比对成功（读到 formatBps 的格 ${pageDivisors.size} 枚、其中契约声明过倍率 0 枚）：`
      + '同上，这句"0 项红"不作数')
  }

  return {
    skipped: false, reason: '', problems,
    cells: cells.size, gated, declaredAbsent, registered: registry.size,
    callSites: sites.size, fieldGaps: fieldGaps.size,
    rows: rows.size, shapes: faces.shapes.length, siteTotal, siteMissing,
    gapShapeNotes,
    presentGated, presentTyped, presentBare, presentOpaque, presentUnlocated, presentNotes,
    presentViaNullableHelper, nullableHelpers: helperNames,
    scaleJudged, scalePageJudged, scalePageHits, scaleInline, scaleUndeclared, scaleNotes,
    table,
  }
}

function walkJava(dir) {
  if (!existsSync(dir)) return []
  const out = []
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const full = join(dir, entry.name)
    if (entry.isDirectory()) out.push(...walkJava(full))
    else if (entry.name.endsWith('.java')) out.push(full)
  }
  return out
}

async function main() {
  const requireBackend = process.argv.includes('--require-backend')
  const asJson = process.argv.includes('--json')
  const listQuery = process.argv.includes('--list-query')
  const listEmit = process.argv.includes('--list-emit')
  const { doc, operations } = await loadContract()
  const contractByPath = contractIndex(operations)
  const client = collectClientSide(contractByPath)
  const backend = collectBackendSide(contractByPath)
  const problems = [...client.problems, ...backend.problems]

  // 契约声明但客户端未调用 → 必须在 CONTRACT_ONLY_WITH_REASON 里登记理由
  const unregistered = []
  let registered = 0
  for (const key of operations.keys()) {
    if (client.used.has(key)) continue
    if (CONTRACT_ONLY_WITH_REASON.has(key)) {
      registered += 1
      continue
    }
    if (CLIENT_ONLY_WITH_REASON.has(key)) continue
    unregistered.push(key)
  }
  for (const key of unregistered) fail(problems, 'CONTRACT_UNCONSUMED', `契约路由 ${key} 既无前端调用也未登记理由（页面接入后请保持登记一致）`)

  // 反向对账：前端在调、契约也声明了，但后端没有实现。**这一条此前完全没人管**，
  // 于是 GET /api/v2/auth/me 这种"三端里只有后端缺"的路由可以一路绿灯穿过门禁。
  // 一次性判红会暴露上百条真实缺口（V2 后端交付面本来就还没铺开），那种门禁会被立刻忽略，
  // 所以做成棘轮：已实现条数不得低于登记的下限，且每次都把缺口如实打印出来。
  if (backend.status === 'OK') {
    const consumed = [...client.used]
    const missing = consumed.filter((key) => !declaredCovers(backend.declared, key))
    const implemented = consumed.length - missing.length
    if (implemented < BACKEND_COVERAGE_MINIMUM) {
      fail(problems, 'BACKEND_COVERAGE_REGRESSION',
        `后端已实现的前端在调路由从 ${BACKEND_COVERAGE_MINIMUM} 降到 ${implemented}：交付面不得收缩`)
    }
    if (missing.length > 0) {
      console.log(`[check-contract-sync] B 缺口：前端在调而后端未实现 ${missing.length} 条` +
        `${process.argv.includes('--list-missing') ? '：' + missing.join(', ') : '（--list-missing 展开）'}`)
    }
  }

  // B2 后端存在性：分母换成契约声明的每个操作，与前端调用点无关（见 BACKEND_MISSING_WITH_REASON 注释）。
  const unbacked = []
  if (backend.status === 'OK') {
    for (const key of operations.keys()) {
      if (declaredCovers(backend.declared, key)) continue
      unbacked.push(key)
      if (!BACKEND_MISSING_WITH_REASON.has(key)) {
        fail(problems, 'CONTRACT_UNBACKED',
          `契约声明 ${key} 而后端没有任何处理器，且未登记缺哪一层：补齐实现，或登记进 BACKEND_MISSING_WITH_REASON 写明归属`)
      }
    }
    if (unbacked.length > BACKEND_MISSING_MAXIMUM) {
      fail(problems, 'BACKEND_MISSING_ABOVE_RATCHET',
        `契约有、后端没有 ${unbacked.length} 条 > 棘轮上限 ${BACKEND_MISSING_MAXIMUM}：`
        + unbacked.map((key) => `${key}（${BACKEND_MISSING_WITH_REASON.get(key) ?? '未登记'}）`).join('；'))
    }
    for (const key of BACKEND_MISSING_WITH_REASON.keys()) {
      if (!operations.has(key)) {
        fail(problems, 'STALE_ALLOWLIST', `${key} 已不在契约中，请从 BACKEND_MISSING_WITH_REASON 删除`)
      } else if (declaredCovers(backend.declared, key)) {
        fail(problems, 'STALE_ALLOWLIST',
          `${key} 后端已实现，请从 BACKEND_MISSING_WITH_REASON 删除，并把 BACKEND_MISSING_MAXIMUM 同步改小`)
      }
    }
  }

  // C 线格式：契约里 21 处 tenantId 全部引用 TenantId（十进制字符串），零 integer。
  // 路由对上了但字段类型不对，同样是断链——BIGINT 过 2^53 会在前端 JSON.parse 静失真，
  // 而 MockMvc 的 jsonPath 断言会把数值 101 与字符串 "101" 判等，所以测试也拦不住。
  // 这里按源码形态判：视图记录里出现 `long tenantId` / `Long tenantId` 即为漂移（用 V2Wire.tenant 转）。
  const wireDrift = scanTenantIdWireType()
  for (const hit of wireDrift) {
    fail(problems, 'TENANT_ID_WIRE_TYPE', `${hit.file}:${hit.line} 用 ${hit.type} 承载 tenantId，契约 TenantId 是字符串`)
  }

  // D 请求体字段：路由对了但字段名不对，同样是断链——而且比路由断链更阴，
  // 因为 MockMvc 用例直接构造服务端 DTO，前端类型又由契约生成，两边都测不到对方。
  const bodies = scanRequestBodyFields(doc, backend.declared)
  for (const hit of bodies.problems) fail(problems, hit.rule, hit.detail)

  // E 响应体字段：请求体对上但响应少一位，客户端读到 undefined 且不报错——比断链更难发现。
  // 历史债按棘轮管：只许降不许涨，降了要同步改 RESPONSE_DRIFT_MAXIMUM。
  const responses = scanResponseFields(doc, backend.declared)
  if (responses.problems.length > RESPONSE_DRIFT_MAXIMUM) {
    fail(problems, 'RESPONSE_DRIFT_REGRESSION', `响应体字段漂移从 ${RESPONSE_DRIFT_MAXIMUM} 涨到 ${responses.problems.length}：新增/改动的视图必须与契约同名同形`)
    for (const hit of responses.problems.slice(0, 20)) {
      console.error(`  ✗ ${hit.rule}: ${hit.detail}`)
    }
    if (responses.problems.length > 20) console.error(`  … 其余 ${responses.problems.length - 20} 条同类`)
  } else if (responses.problems.length < RESPONSE_DRIFT_MAXIMUM) {
    fail(problems, 'STALE_ALLOWLIST', `响应体漂移已降到 ${responses.problems.length}，请把 RESPONSE_DRIFT_MAXIMUM 同步改小（棘轮不许留着旧数字当装饰）`)
  }

/** 顶层逗号切分记录分量（容忍嵌套泛型、注解里的括号与数组）。 */
function splitComponents(body) {
  const parts = []
  let depth = 0
  let current = ''
  let quote = null
  for (const ch of body) {
    if (quote) {
      current += ch
      if (ch === quote) quote = null
      continue
    }
    if (ch === '"' || ch === '\'') { quote = ch; current += ch; continue }
    if (ch === '(' || ch === '<' || ch === '[') depth += 1
    else if (ch === ')' || ch === '>' || ch === ']') depth -= 1
    if (ch === ',' && depth === 0) { parts.push(current.trim()); current = '' } else current += ch
  }
  if (current.trim()) parts.push(current.trim())
  return parts
}

/** 一个分量声明里最后的标识符就是字段名（`@NotNull @Size(max = 64) String nickname` → nickname）。 */
function componentSource(src) {
  const records = new Map()
  for (const match of src.matchAll(/\brecord\s+(\w+)\s*(?:<[^>]*>)?\s*\(((?:[^()]|\([^()]*\))*)\)/gs)) {
    const components = splitComponents(match[2]).map((raw) => {
      const stripped = raw.replace(/@\w+(?:\([^)]*\))?\s*/g, '').trim()
      const tokens = stripped.split(/\s+/)
      return {
        name: tokens[tokens.length - 1],
        // 必填判定：显式校验注解，或基本类型（基本类型不传就编译不过，天然是必填）
        required: /@(NotNull|NotBlank|NotEmpty|Nonnull)\b/.test(raw)
          || /\b(boolean|long|int|short|byte|char|float|double)\s+\w+$/.test(stripped),
      }
    }).filter((component) => /^[a-z][A-Za-z0-9]*$/.test(component.name))
    if (!records.has(match[1])) records.set(match[1], components)
  }
  return records
}

function scanRequestBodyFields(doc, declared) {
  const webRoot = join(BACKEND_ROOT, 'com', 'feige', 'v2', 'web')
  const files = walkJava(webRoot)
  const records = new Map()
  const byFile = new Map()
  const declaredBy = new Map()
  const handlers = []
  for (const file of files) {
    const src = readFileSync(file, 'utf8')
    const local = new Map()
    for (const [name, components] of componentSource(src)) {
      if (!local.has(name)) local.set(name, components)
      if (!records.has(name)) records.set(name, components)
      if (!declaredBy.has(name)) declaredBy.set(name, new Set())
      declaredBy.get(name).add(file)
    }
    byFile.set(file, local)
    const base = (src.match(/@RequestMapping\(\s*(?:value\s*=\s*)?"([^"]*)"/) || [])[1] ?? ''
    const methodRe = /@(Get|Post|Put|Patch|Delete)Mapping\b(?:\(\s*(?:value\s*=\s*)?"([^"]*)")?/g
    for (const match of src.matchAll(methodRe)) {
      const tail = src.slice(match.index, match.index + 1600)
      const body = tail.match(/@RequestBody\s+(?:\([^)]*\)\s*)?((?:@[\w.]+(?:\([^)]*\))?\s*)*)([A-Za-z0-9_]+)\s+\w+/)
      if (!body) continue
      handlers.push({
        key: `${match[1].toUpperCase()} ${(base + (match[2] ?? '')).replace(/\{[^}]*\}/g, '{}')}`,
        typeName: body[2],
        sourceFile: file,
        file: relative(REPO, file).split(sep).join('/'),
        line: src.slice(0, match.index).split(/\r?\n/).length,
      })
    }
  }

  // 与 E 段同一口径：同名记录先按声明文件解析，跨文件兜底只允许在全局唯一时生效。
  const resolveRecord = (name, sourceFile) => {
    const local = byFile.get(sourceFile)?.get(name)
    if (local) return local
    const owners = declaredBy.get(name)
    if (!owners || owners.size > 1) return undefined
    return records.get(name)
  }

  const contractBodies = new Map()
  for (const [path, item] of Object.entries(doc?.paths ?? {})) {
    for (const method of HTTP_OPERATIONS) {
      const op = item?.[method]
      const schemaRef = op?.requestBody?.content?.['application/json']?.schema?.$ref
      if (!schemaRef) continue
      const schema = doc?.components?.schemas?.[schemaRef.split('/').pop()]
      if (!schema) continue
      contractBodies.set(`${method.toUpperCase()} ${path}`.replace(/\{[^}]*\}/g, '{}'), {
        schema: schemaRef.split('/').pop(),
        required: schema.required ?? [],
        props: Object.keys(schema.properties ?? {}),
      })
    }
  }

  const problems = []
  let checked = 0
  for (const [key, contract] of contractBodies) {
    const handler = handlers.find((candidate) => candidate.key === key)
    if (!handler) {
      // 后端整条路由都还没映射时，"请求体形状"无从对账——那是 B 段/覆盖率棘轮管的事，
      // 在这里再判一次只会把同一个缺口报成两种错。
      if (!declaredCovers(declared, key)) continue
      if (!REQUEST_BODY_EXEMPTIONS.has(key)) {
        problems.push({ rule: 'BODY_HANDLER_NOT_FOUND', detail: `${key} 已实现但没绑成记录请求体（契约 ${contract.schema}）` })
      }
      continue
    }
    const components = resolveRecord(handler.typeName, handler.sourceFile)
    if (!components) {
      if (!REQUEST_BODY_EXEMPTIONS.has(key)) {
        problems.push({ rule: 'BODY_HANDLER_NOT_FOUND', detail: `${key} 的 @RequestBody 类型 ${handler.typeName} 不是可解析的记录（${handler.file}:${handler.line}）` })
      }
      continue
    }
    checked += 1
    const names = new Set(components.map((component) => component.name))
    for (const prop of contract.required) {
      if (!names.has(prop)) {
        problems.push({ rule: 'BODY_FIELD_MISSING_IN_BACKEND', detail: `${key} 契约必填 ${contract.schema}.${prop}，服务端 ${handler.typeName} 没有该分量（按契约生成的客户端必然 400）` })
      }
    }
    for (const component of components) {
      if (!contract.props.includes(component.name)) {
        // 服务端能收、契约没写：客户端类型里就没这个字段，等于该字段永远传不上来
        // （审核类操作的 expectedVersion/otpCode 就是这样把管理台卡在校验前的）。
        problems.push({ rule: 'BODY_FIELD_MISSING_IN_CONTRACT', detail: `${key} 服务端分量 ${handler.typeName}.${component.name} 在契约 ${contract.schema} 里没有声明（${handler.file}:${handler.line}）` })
      }
    }
    for (const prop of contract.props) {
      if (!names.has(prop)) {
        problems.push({ rule: 'BODY_FIELD_UNKNOWN_TO_BACKEND', detail: `${key} 契约字段 ${contract.schema}.${prop} 服务端记录不接收 ⇒ 全局 fail-on-unknown-properties 会把它拒成 400` })
      }
    }
  }
  // 豁免项一旦真的绑成了记录，就是过期登记
  for (const key of REQUEST_BODY_EXEMPTIONS.keys()) {
    if (contractBodies.has(key) && handlers.some((handler) => handler.key === key
      && resolveRecord(handler.typeName, handler.sourceFile))) {
      problems.push({ rule: 'STALE_ALLOWLIST', detail: `${key} 已用记录绑定请求体，请从 REQUEST_BODY_EXEMPTIONS 删除` })
    }
  }
  return { problems, checked, total: contractBodies.size }
}

/** 解析契约响应 schema：吃掉 allOf / 数组 / $ref 包装，拿到对象本体。 */
function resolveSchema(doc, schema, depth = 0) {
  if (!schema || depth > 6) return null
  if (schema.$ref) {
    return resolveSchema(doc, doc?.components?.schemas?.[schema.$ref.split('/').pop()], depth + 1)
  }
  if (Array.isArray(schema.allOf)) {
    const merged = { required: [], properties: {} }
    for (const part of schema.allOf) {
      const resolved = resolveSchema(doc, part, depth + 1)
      if (!resolved) continue
      merged.required.push(...(resolved.required ?? []))
      Object.assign(merged.properties, resolved.properties ?? {})
    }
    return merged
  }
  if (schema.type === 'array' || Array.isArray(schema.items)) {
    return resolveSchema(doc, Array.isArray(schema.items) ? schema.items[0] : schema.items, depth + 1)
  }
  if (schema.items) return resolveSchema(doc, schema.items, depth + 1)
  return schema.properties ? schema : null
}

/** 一个分量的类型名（`List<AuthSessionView> items` → List；`PublicId id` → PublicId）。 */
function componentType(raw) {
  const stripped = raw.replace(/@\w+(?:\([^)]*\))?\s*/g, '').trim()
  const tokens = stripped.split(/\s+/)
  const type = tokens.length > 1 ? tokens[tokens.length - 2] : ''
  const inner = type.match(/<([A-Za-z0-9_]+)>/)
  return (inner ? inner[1] : type).replace(/\[\]$/, '')
}

function scanResponseFields(doc, declared) {
  const webRoot = join(BACKEND_ROOT, 'com', 'feige', 'v2', 'web')
  const records = new Map()
  const byFile = new Map()
  const declaredBy = new Map()
  const handlers = new Map()
  for (const file of walkJava(webRoot)) {
    const src = readFileSync(file, 'utf8')
    const local = new Map()
    for (const match of src.matchAll(/\brecord\s+(\w+)\s*(?:<[^>]*>)?\s*\(((?:[^()]|\([^()]*\))*)\)/gs)) {
      const components = splitComponents(match[2]).map((raw) => ({
        name: raw.replace(/@\w+(?:\([^)]*\))?\s*/g, '').trim().split(/\s+/).pop(),
        type: componentType(raw),
      })).filter((component) => /^[a-z][A-Za-z0-9]*$/.test(component.name))
      if (!local.has(match[1])) local.set(match[1], components)
      if (!records.has(match[1])) records.set(match[1], components)
      if (!declaredBy.has(match[1])) declaredBy.set(match[1], new Set())
      declaredBy.get(match[1]).add(file)
    }
    byFile.set(file, local)
    const base = (src.match(/@RequestMapping\(\s*(?:value\s*=\s*)?"([^"]*)"/) || [])[1] ?? ''
    for (const match of src.matchAll(/@(Get|Post|Put|Patch|Delete)Mapping\b(?:\(\s*(?:value\s*=\s*)?"([^"]*)")?/g)) {
      const after = src.slice(match.index, match.index + 1600)
      const signature = after.match(/(?:public|@[\w.]+(?:\([^)]*\))?\s+)*\s*(?:@\w+(?:\([^)]*\))?\s*)*([A-Za-z][\w.<>,\s]*?)\s+\w+\s*\(/)
      if (!signature) continue
      const key = `${match[1].toUpperCase()} ${(base + (match[2] ?? '')).replace(/\{[^}]*\}/g, '{}')}`
      if (!handlers.has(key)) handlers.set(key, { type: signature[1].trim().replace(/\s+/g, ''), file })
    }
  }

  /**
   * 记录解析：**先按声明它的那个文件取**。同名记录在多个 Controller 里各有一份是这里的常态
   * （admin 的 RatingView / FeedbackView / AnnouncementView 与用户侧同名记录的分量根本不同），
   * 只按 simple name 全局先到先得，就会把 A 文件的分量表套到 B 文件的路由上。
   * 实测：把 orders 回执的 `auditLogId` 分量整条删掉，旧口径的门禁照绿——因为它比的是
   * moderation 那份同名记录。跨文件兜底只允许在"全局唯一"时使用，否则判比不了而不是猜。
   */
  const resolveRecord = (name, file) => {
    if (!name) return undefined
    const local = byFile.get(file)?.get(name)
    if (local) return local
    const owners = declaredBy.get(name)
    if (!owners || owners.size > 1) return undefined
    return records.get(name)
  }

  const problems = []
  let compared = 0
  let unresolved = 0
  for (const [path, item] of Object.entries(doc?.paths ?? {})) {
    for (const method of HTTP_OPERATIONS) {
      const op = item?.[method]
      if (!op) continue
      const key = `${method.toUpperCase()} ${path}`.replace(/\{[^}]*\}/g, '{}')
      if (RESPONSE_EXEMPTIONS.has(key) || !declaredCovers(declared, key)) continue
      const okEntry = Object.entries(op.responses ?? {}).find(([code]) => code.startsWith('2') && code !== '204')
      const jsonSchema = okEntry?.[1]?.content?.['application/json']?.schema
      if (!jsonSchema) continue
      const handler = handlers.get(key)
      const returnType = handler?.type ?? ''
      const rootName = (returnType ?? '').match(/([A-Za-z0-9_]+)(?:<([A-Za-z0-9_]+)>)?$/)?.[1]
      const rootCandidates = [rootName, returnType.match(/<([A-Za-z0-9_]+)>/)?.[1]].filter(Boolean)
      const rootRecord = rootCandidates.map((name) => resolveRecord(name, handler?.file)).find(Boolean)
      if (!rootRecord) {
        // 返回类型不是本层记录（List<String>、别的模块的视图、Map 等）：比不了，如实报数不判错。
        unresolved += 1
        continue
      }
      const schema = resolveSchema(doc, jsonSchema)
      if (!schema?.properties) { unresolved += 1; continue }
      compared += 1
      const names = new Set(rootRecord.map((component) => component.name))
      for (const prop of schema.required ?? []) {
        if (!names.has(prop)) {
          problems.push({ rule: 'RESPONSE_FIELD_MISSING_IN_BACKEND', detail: `${key} 契约必填响应字段 ${prop} 不在服务端记录 ${rootRecord === undefined ? '' : rootCandidates.join('/')} 的分量里（客户端按契约读它会拿到 undefined）` })
        }
      }
      for (const component of rootRecord) {
        if (!Object.keys(schema.properties).includes(component.name)) {
          problems.push({ rule: 'RESPONSE_FIELD_NOT_IN_CONTRACT', detail: `${key} 服务端下发 ${returnType}.${component.name}，契约响应没声明（additionalProperties:false 下等于自造字段）` })
        }
      }
      // 下一层：分量类型本身是记录、且契约该属性是对象/数组 of 对象时才比。
      for (const component of rootRecord) {
        const propSchema = schema.properties?.[component.name]
        const nestedRecord = resolveRecord(component.type, handler?.file)
        if (!propSchema || !nestedRecord) continue
        const nested = resolveSchema(doc, propSchema)
        if (!nested?.properties) continue
        const nestedNames = new Set(nestedRecord.map((child) => child.name))
        for (const prop of nested.required ?? []) {
          if (!nestedNames.has(prop)) {
            problems.push({ rule: 'RESPONSE_FIELD_MISSING_IN_BACKEND', detail: `${key} 契约必填响应字段 ${component.name}.` + prop + ` 不在服务端记录 ${component.type} 的分量里` })
          }
        }
        for (const child of nestedRecord) {
          if (!Object.keys(nested.properties).includes(child.name)) {
            problems.push({ rule: 'RESPONSE_FIELD_NOT_IN_CONTRACT', detail: `${key} 服务端下发 ${component.name}.` + child.name + `，契约响应没声明` })
          }
        }
      }
    }
  }
  return { problems, compared, unresolved }
}

function declaredCovers(declared, key) {
  if (declared.has(key)) return true
  const [method, path] = key.split(' ')
  for (const candidate of declared.keys()) {
    if (!candidate.startsWith(`${method} `) && !candidate.startsWith('ANY ')) continue
    const candidatePath = candidate.slice(candidate.indexOf(' ') + 1)
    if (sameTemplate(candidatePath, path)) return true
  }
  return false
}

function sameTemplate(left, right) {
  const a = left.split('/')
  const b = right.split('/')
  if (a.length !== b.length) return false
  return a.every((segment, index) => segment === b[index]
    || (segment.startsWith('{') && segment.endsWith('}'))
    || (b[index].startsWith('{') && b[index].endsWith('}')))
}

  // 登记项若已被前端使用，属于"过期登记"，同样要报错
  for (const key of CONTRACT_ONLY_WITH_REASON.keys()) {
    if (client.used.has(key)) fail(problems, 'STALE_ALLOWLIST', `${key} 已被前端调用，请从 CONTRACT_ONLY_WITH_REASON 中删除`)
  }
  for (const key of CLIENT_ONLY_WITH_REASON.keys()) {
    if (operations.has(key)) fail(problems, 'STALE_ALLOWLIST', `${key} 已在契约中，请从 CLIENT_ONLY_WITH_REASON 中删除`)
  }

  // ==================== F 段：管理端筛选值域 ⇄ 前端下拉 ====================
  // 链条的最后一环：领域常量 →（AdminStateVocabularyTest）→ 服务端值域 →（同类的契约对账用例）→
  // 枚举 →（这一段）→ apps/admin 的下拉数组。少这一段，前端照样可以只列三枚而契约有六枚，
  // 于是"有一个真值筛不出来"，而且没人会红。
  const domains = checkAdminStateDomains(doc)
  problems.push(...domains.problems)

  // ==================== G 段：契约查询参数 ⇄ 服务端读没读 ⇄ 能力登记表 ====================
  // F 段只看带值域的那几枚；G 段不看形状，只看"收下了有没有真去筛"。
  const queries = checkAdminQueryParams(doc, backend.status === 'OK', process.argv.includes('--probe-nonadmin'))
  problems.push(...queries.problems)

  // ==================== H 段：契约出参枚举格 ⇄ 服务端登记 ⇄ 调用点出口 ⇄ 前端"不发"登记 =========
  const emissions = checkAdminEmittedDomains(doc, backend.status === 'OK')
  problems.push(...emissions.problems)

  const summary = {
    contractOperations: operations.size,
    contractPaths: contractByPath.size,
    client: { files: client.summary.files, calls: client.summary.calls, bound: client.used.size, unresolvedExpressions: client.summary.unresolved },
    backend: backend.status === 'SKIP'
      ? { status: 'SKIP', reason: backend.reason }
      : { status: 'OK', controllers: backend.declared.size },
    registeredContractOnly: registered,
    unregisteredDifferences: unregistered.length,
    // G 段的读数进 JSON：将来要给它加棘轮（"bound 不得下跌"）时，读数由门禁自己产，
    // 不劳谁把 18/20 抄进断言里——抄进去的那一天就是它变成假红的那一天（台账 §72 记的正是这件事）。
    queryParams: queries.skipped
      ? { status: 'SKIP', reason: queries.reason }
      : { routes: queries.routes, params: queries.params, bound: queries.bound,
        registered: queries.registered, registryFilters: queries.registryFilters, handlers: queries.handlers,
        reverseHandlers: queries.reverseHandlers, reverseDeclarations: queries.reverseDeclarations,
        reverseUndocumented: queries.reverseUndocumented,
        pathHandlers: queries.pathHandlers, pathFindings: queries.pathFindings },
    b2: backend.status === 'SKIP'
      ? { status: 'SKIP' }
      : { operations: operations.size, unbacked: unbacked.length, ceiling: BACKEND_MISSING_MAXIMUM },
    // H 段读数同理由门禁自己产（登记/接线/省略三态各一格），将来要钉棘轮不必有人抄数字
    emissionCells: emissions.skipped
      ? { status: 'SKIP', reason: emissions.reason, contractCells: emissions.cells }
      : { contractCells: emissions.cells, registered: emissions.registered, callSites: emissions.callSites,
        gated: emissions.gated, declaredAbsent: emissions.declaredAbsent, fieldGaps: emissions.fieldGaps,
        contractRows: emissions.rows, viewShapes: emissions.shapes,
        emissionSites: emissions.siteTotal, sitesUngated: emissions.siteMissing,
        presentGated: emissions.presentGated, presentTyped: emissions.presentTyped,
        presentBare: emissions.presentBare, presentOpaque: emissions.presentOpaque,
        presentUnlocated: emissions.presentUnlocated,
        presentViaNullableHelper: emissions.presentViaNullableHelper,
        presentNotes: emissions.presentNotes.length,
        nullableHelpers: emissions.nullableHelpers.length,
        scaleJudged: emissions.scaleJudged, scalePageJudged: emissions.scalePageJudged,
        scalePageHits: emissions.scalePageHits,
        scaleInline: emissions.scaleInline, scaleUndeclared: emissions.scaleUndeclared,
        scaleNotes: emissions.scaleNotes.length },
    problems: problems.length,
  }

  if (asJson) console.log(JSON.stringify({ summary, problems }, null, 2))
  else {
    console.log(`[check-contract-sync] 契约 ${summary.contractOperations} 个操作 / ${summary.contractPaths} 条路径`)
    console.log(`[check-contract-sync] A 前端：${summary.client.files} 个文件、${summary.client.calls} 个调用点、绑定 ${summary.client.bound} 条契约路由、登记未调用 ${summary.registeredContractOnly} 条`)
    if (backend.status === 'SKIP') {
      console.log(`[check-contract-sync] B 后端：SKIP —— ${backend.reason}`)
      console.log('[check-contract-sync] B 后端：本轮未对账，**不得视为通过**（Controller 落地后重跑本门禁）')
    } else {
      console.log(`[check-contract-sync] B 后端：OK —— ${backend.reason}，${summary.backend.controllers} 个 @*Mapping 已比对`)
      console.log(`[check-contract-sync] B2 后端存在性：分母=契约 ${summary.b2.operations} 个操作（不看前端调不调）、`
        + `无处理器 ${summary.b2.unbacked} 条、棘轮上限 ${summary.b2.ceiling}`)
      for (const key of unbacked) {
        console.log(`[check-contract-sync]   · ${key} —— ${BACKEND_MISSING_WITH_REASON.get(key) ?? '未登记'}`)
      }
    }
    console.log(`[check-contract-sync] D 请求体字段：${bodies.checked}/${bodies.total} 条有请求体的路由已完成分量对账`)
    console.log(`[check-contract-sync] E 响应体字段：${responses.compared} 条完成对账，${responses.unresolved} 条返回类型不是本层记录（未判分）`)
    console.log(`[check-contract-sync] F 管理端筛选值域：${domains.compared} 项对账（契约枚举 ⇄ 前端下拉 ⇄ 行 schema），`
      + `分母派生自契约：${domains.derivedParams} 条带 state 参数的管理端列表路由 / ${domains.derivedEnums} 枚 Admin*State 枚举，`
      + `链条是 领域常量 → AdminStateVocabulary → 契约 → format.ts 的 DOMAIN 数组`)
    if (queries.skipped) {
      console.log(`[check-contract-sync] G 查询参数绑定：SKIP —— ${queries.reason}；**不得视为通过**`)
    } else {
      console.log(`[check-contract-sync] G 查询参数绑定：${queries.bound}/${queries.params} 枚（${queries.routes} 条管理端 GET 路由）`
        + `处理器真读了、${queries.registered} 枚已登记为 filter 缺口（登记表在册 ${queries.registryFilters} 条 filter），`
        + `反向扫 ${queries.reverseHandlers} 个处理器共 ${queries.reverseDeclarations} 枚 @RequestParam 声明`
        + `（契约外参数 ${queries.reverseUndocumented} 条），`
        + `分母派生自契约并排除 cursor/limit 两根分页参数；反向还扫了 ${queries.pathHandlers} 个带路径变量的管理端处理器`
        + `（模板与绑定不合 ${queries.pathFindings} 处），处理器解析面 ${queries.handlers} 个（GET/POST/PUT/PATCH/DELETE）`)
      if (listQuery) {
        for (const row of queries.table) {
          console.log(`[check-contract-sync]   · ${row.route}#${row.param} —— ${row.verdict}`)
        }
      }
      if (queries.probe.routes > 0) {
        console.log(`[check-contract-sync] G′ 非管理端 GET（**只测量、不判分**——三边里缺"能力登记表"那一边的落点）：`
          + `${queries.probe.routes} 条路由 / ${queries.probe.params} 枚查询参数，其中未读 ${queries.probe.unread.length} 枚`
          + `、无处理器路由 ${queries.probe.noHandler.length} 条、契约外参数 ${queries.probe.undocumented.length} 枚`)
        for (const line of queries.probe.unread) console.log(`[check-contract-sync]   · ${line}`)
        for (const line of queries.probe.undocumented) {
          console.log(`[check-contract-sync]   · ${line} —— 契约里说不出这枚参数（只测量）`)
        }
        for (const line of queries.probe.noHandler) console.log(`[check-contract-sync]   · ${line} —— 整条路由无处理器`)
      }
    }
    if (emissions.skipped) {
      console.log(`[check-contract-sync] H 出参值域闸：SKIP —— ${emissions.reason}；**不得视为通过**`)
    } else {
      console.log(`[check-contract-sync] H 出参值域闸：契约派生 ${emissions.cells} 枚管理端响应枚举格`
        + `（全部 2xx 动词、含写回执与行内一层 $ref）、登记 ${emissions.registered} 枚、有调用点 ${emissions.callSites} 枚、`
        + `过闸 ${emissions.gated} 枚（必发⇒域外 500 / 可选⇒域外省略，出口由契约 required 决定）、`
        + `登记"根本不发" ${emissions.declaredAbsent} 枚（前端 field 缺口在册 ${emissions.fieldGaps} 条）`)
      // 第二刀的读数单独一行：它数的是"格 × 发射点"这一层，与上面按格算的分母不是一回事，不能混在一句话里
      console.log(`[check-contract-sync]   逐发射点：契约行 ${emissions.rows} 张 ⇄ Java 视图形状 ${emissions.shapes} 条`
        + `（分量集⊆行属性集）⇒ 格×构造点 ${emissions.siteTotal} 项判定，裸发 ${emissions.siteMissing} 项`)
      // 第三刀问的不是"值在不在域里"而是"值到没到场"，分母换回契约的 required 清单（含非枚举格）
      console.log(`[check-contract-sync]   必发格到场：接闸 ${emissions.presentGated} 处、原生类型 ${emissions.presentTyped} 处`
        + `（不可能发 null）、自承可空而必发 ${emissions.presentBare} 处、判不了 ${emissions.presentOpaque} 处（判不了不算通过）`
        + `、定位不到构造点 ${emissions.presentUnlocated} 枚（这一枚今天没人判）`)
      // 认null helper 的按声明体那一支单独打印：它今天认出几枚是可数的，认出 0 枚就该红（见 PRESENT_HELPER_SCAN_EMPTY）
      console.log(`[check-contract-sync]   按声明体认可空的 helper ${emissions.nullableHelpers.length} 枚：`
        + `${emissions.nullableHelpers.join(', ')}（必发格里由它们供值 ${emissions.presentViaNullableHelper} 处）`)
      // 第四刀数的是"倍率"这一层：服务端乘的、契约说的、页面除的三方各比对了多少，与到场与否无关
      console.log(`[check-contract-sync]   折算口径：服务端比对成功 ${emissions.scaleJudged} 处、`
        + `页面 formatBps 认出 ${emissions.scalePageHits} 处其中比上契约 ${emissions.scalePageJudged} 处、`
        + `视图里内联折算 ${emissions.scaleInline} 处（必须 0）、`
        + `名字带倍率后缀而契约未声明 ×N ${emissions.scaleUndeclared} 枚（判不了不算通过）`)
      if (listEmit) {
        for (const note of emissions.scaleNotes) {
          console.log(`[check-contract-sync]   · 提示 ${note}`)
        }
      }
      if (listEmit) {
        for (const note of emissions.presentNotes) {
          console.log(`[check-contract-sync]   · 提示 ${note}`)
        }
        for (const note of emissions.gapShapeNotes) {
          console.log(`[check-contract-sync]   · 提示 ${note}`)
        }
      } else if (emissions.presentNotes.length + emissions.gapShapeNotes.length + emissions.scaleNotes.length > 0) {
        console.log(`[check-contract-sync]   （另有 ${emissions.presentNotes.length} 条"判不了"提示、`
          + `${emissions.gapShapeNotes.length} 条"登记不发但形状在场"提示、${emissions.scaleNotes.length} 条折算提示，`
          + '--list-emit 展开；三条都不计入通过）')
      }
      if (listEmit) {
        for (const row of emissions.table) {
          console.log(`[check-contract-sync]   · ${row.cell} —— ${row.verdict} [${row.routes}] 发射点 ${row.sites}`)
        }
      }
    }
  }

  // 收尾那三行人读的话：`--json` 下必须走 stderr，否则 stdout 变成"JSON + 一行散文"，
  // 任何 `--json | 解析器` 的用法都会在 JSON 之后当场炸掉（本轮复核时实测出来的）。
  const say = (line) => (asJson ? console.error(line) : console.log(line))
  if (problems.length > 0) {
    for (const problem of problems) console.error(`  ✗ ${problem.rule}: ${problem.detail}`)
    console.error(`[check-contract-sync] 失败：${problems.length} 项未登记差异`)
    process.exit(1)
  }
  if (requireBackend && backend.status === 'SKIP') {
    console.error('[check-contract-sync] 失败：--require-backend 指定下后端未接线不可跳过')
    process.exit(1)
  }
  if (backend.status === 'SKIP') {
    say(`[check-contract-sync] 通过：A/B/D/E 侧无未登记差异；backend=SKIP（${backend.reason}）——`
      + 'B2 后端存在性本轮未对账，**不得计为通过**，Controller 接线后重跑')
  } else {
    say(`[check-contract-sync] 通过：A 侧无断链，未登记差异 0；backend=${backend.status}、`
      + `B2 无处理器 ${unbacked.length} 条（上限 ${BACKEND_MISSING_MAXIMUM}）`)
  }
}

main().catch((error) => {
  console.error(`[check-contract-sync] 异常：${error.message}`)
  process.exit(1)
})
