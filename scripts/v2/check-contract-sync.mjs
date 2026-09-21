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
 * 用法：
 *   node scripts/v2/check-contract-sync.mjs [--require-backend] [--json]
 */
import { existsSync, readFileSync, readdirSync, statSync, mkdtempSync, mkdirSync, writeFileSync, rmSync } from 'node:fs'
import { createRequire } from 'node:module'
import { dirname, join, relative, sep } from 'node:path'
import { tmpdir } from 'node:os'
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
  ['POST /api/v2/admin/boards', '看板配置项由运营模板决定，服务端按 map 收下再逐键校验'],
  ['POST /api/v2/admin/activities', '活动配置同上：结构开放，约束在校验层而不在 DTO 形状上'],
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
 */
const RESPONSE_DRIFT_MAXIMUM = 3

const CONTRACT_ONLY_WITH_REASON = new Map([
  ['POST /api/v2/auth/password', '本人改密：后端与幂等语义已实现并有测试，账号安全页尚未接入（Task 4 遗留的前端接线）'],
  ['POST /api/v2/callbacks/wechat/pay', '供应商回调：只能由微信服务器调用，前端不得调用（Task 5 回调适配器）'],
  ['POST /api/v2/callbacks/tianque/pay', '供应商回调：只能由天阙调用，前端不得调用（Task 5 回调适配器）'],
  ['GET /api/v2/ws/chat', 'WebSocket 升级入口：由 ws 通道实现使用，不走 REST 客户端'],
  ['GET /api/v2/sse/remind', 'SSE 通道：由 EventSource/fetch-stream 使用，不走 JSON 客户端'],
  ['POST /api/v2/ai/conversations/{id}/messages', 'SSE 流式端点：页面用流式 fetch 调用，仅共享请求头约定'],
  ['GET /api/v2/health/ready', '切换窗口的开写判据：由 blue-green-deploy.ps1 第 5 步轮询，免鉴权且在闸门豁免集内，客户端不应调用（L8 的 VC-170~174 实现）'],
  ['GET /api/v2/health/migrations', '切换窗口的"线上库到没到 head"判据：发布脚本第 4 步消费，同样免鉴权 + 闸门豁免，不走 REST 客户端（L8 的 VC-175 实现）'],
])

/** 客户端调用了、但允许暂不在契约中的路径（必须为空；保留结构以便显式登记）。 */
const CLIENT_ONLY_WITH_REASON = new Map([])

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

function collectClientSide(contractByPath, clientRoots = CLIENT_ROOTS) {
  const problems = []
  const used = new Set()
  const files = clientRoots.flatMap((root) => walk(root, (name) => name.endsWith('.ts') && !name.endsWith('.spec.ts') && !name.endsWith('.test.ts')))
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

function collectBackendSide(contractByPath, backendRoot = BACKEND_ROOT) {
  const problems = []
  const declared = new Map()
  if (!existsSync(backendRoot)) {
    return { status: 'SKIP', reason: `后端未接线：${relative(REPO, backendRoot)} 不存在`, problems, declared }
  }
  const files = walk(backendRoot, (name) => name.endsWith('.java'))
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

/**
 * --selftest（2026-09-21 补；此前该旗标不被解析，带不带输出逐字节相同 = 空旗标，登记于 X-15②）。
 *
 * 本门禁的路由对账全靠**手写的解析器**（stripComments / templateToPath / extractPathTables /
 * extractConstPaths / resolvePathExpression / extractClientCalls / mappingValueAt / joinPaths），
 * 这类代码改一个字符就静默不匹配 —— 而它一旦不匹配，门禁会从"报红"退化成"看不到断链"（假绿）。
 * 所以自证的重点不是"能不能跑"，而是**每条规则在坏样本上确实报红、在正例上确实不报**。
 *
 * 做法：不引入任何环境变量开关（那等于给门禁开后门），而是走 collectClientSide /
 * collectBackendSide 的参数注入，夹具落在系统 Temp、跑完删。
 * 未覆盖：main() 里的三条棘轮（CONTRACT_UNCONSUMED / STALE_ALLOWLIST / BACKEND_COVERAGE_REGRESSION、
 * RESPONSE_DRIFT_REGRESSION）与 D/E 请求响应体对账 —— 它们依赖真实契约的规模与登记清单，
 * 要测得先把 loadContract 的 100 操作下限做成可调，那是在给门禁装旁路，本轮刻意不做。
 */
const SELFTEST = process.argv.includes('--selftest')

function selftestOps(list) {
  const m = new Map()
  for (const [method, path] of list) {
    m.set(`${method} ${path}`, { path, method, operationId: `${method.toLowerCase()}_${path}` })
  }
  return m
}

function selftestWrite(root, files) {
  for (const [rel, text] of Object.entries(files)) {
    const p = join(root, rel)
    mkdirSync(dirname(p), { recursive: true })
    writeFileSync(p, text, 'utf8')
  }
}

function runSelftest() {
  let bad = 0
  let total = 0
  const say = (ok, msg, extra) => {
    total += 1
    if (!ok) bad += 1
    console.log(`${ok ? 'OK  ' : 'FAIL'} ${msg}${ok ? '' : (extra ? `  ← 实际：${extra}` : '')}`)
  }
  const rulesOf = (problems) => [...new Set(problems.map((p) => p.rule))].join(',') || '（无）'
  const root = mkdtempSync(join(tmpdir(), 'v2-contract-sync-selftest-'))

  const OPS = [['GET', '/api/v2/things'], ['POST', '/api/v2/things'], ['GET', '/api/v2/things/{id}']]
  const idx = () => contractIndex(selftestOps(OPS))

  const GOOD_CLIENT = `export const list = () => apiClient.get('/api/v2/things')
export const create = () => apiClient.request('POST', '/api/v2/things')
export const one = (id: string) => apiClient.get(\`/api/v2/things/\${id}\`)
`
  const GOOD_JAVA = `package com.feige.v2.web;
@RestController
@RequestMapping("/api/v2")
public class ThingController {
    @GetMapping("/things")
    public String list() { return "x"; }
    @PostMapping("/things")
    public String create() { return "x"; }
    @GetMapping("/things/{id}")
    public String one() { return "x"; }
}
`
  const c = (dir, text) => collectClientSide(idx(), [dir])
  const putClient = (name, text) => {
    const dir = join(root, `client-${name}`)
    selftestWrite(dir, { 'api.ts': text })
    return dir
  }
  const putBackend = (name, text) => {
    const dir = join(root, `backend-${name}`)
    selftestWrite(dir, { 'com/feige/v2/web/ThingController.java': text })
    return dir
  }

  // 1) 正例：三方一致必须 0 问题（否则后面所有"报红"都无从归因）
  const okDir = putClient('aligned', GOOD_CLIENT)
  const okBackend = putBackend('aligned', GOOD_JAVA)
  const okClient = c(okDir, GOOD_CLIENT)
  const okBe = collectBackendSide(idx(), okBackend)
  say(okClient.problems.length === 0, `对照：客户端与契约一致 → 0 问题`, rulesOf(okClient.problems))
  say(okBe.problems.length === 0 && okBe.status === 'OK', `对照：后端与契约一致 → 0 问题且 status=OK`,
      `${rulesOf(okBe.problems)} status=${okBe.status}`)
  // 参数化路径要真的匹配上（模板 → {id} 的归一是这里最容易腐烂的地方）
  say(okClient.used.size === 3, `对照：三条调用全部归到契约操作上（used=${okClient.used.size}/3）`)

  // 2) 前端调了契约里不存在的路径
  const ghost = c(putClient('ghost', `export const g = () => apiClient.get('/api/v2/ghost')\n`))
  say(rulesOf(ghost.problems).includes('CLIENT_UNBOUND'), `破坏：契约外调用 → CLIENT_UNBOUND`, rulesOf(ghost.problems))

  // 3) 方法不匹配（契约该路径只有 GET）
  const wrongVerb = c(putClient('verb', `export const w = () => apiClient.post('/api/v2/things/{id}')\n`))
  say(rulesOf(wrongVerb.problems).includes('CLIENT_METHOD_MISMATCH'),
      `破坏：POST 打在只有 GET 的路径 → CLIENT_METHOD_MISMATCH`, rulesOf(wrongVerb.problems))

  // 4) 解析不回来的调用必须计入 unresolved，而不是"看不见就当通过"
  const dyn = c(putClient('dynamic', `export const d = (base: string) => apiClient.get(base)\n`))
  say(dyn.summary.unresolved === 1 && dyn.summary.calls === 1,
      `破坏不可静态判定 → 计入 unresolved（calls=${dyn.summary.calls} unresolved=${dyn.summary.unresolved}）`)

  // 5) 客户端根目录为空 → 显式 CLIENT_MISSING（fail-closed）
  mkdirSync(join(root, 'client-empty'), { recursive: true })
  const empty = collectClientSide(idx(), [join(root, 'client-empty')])
  say(rulesOf(empty.problems).includes('CLIENT_MISSING'), `破坏：客户端目录为空 → CLIENT_MISSING`, rulesOf(empty.problems))

  // 6) 后端实现了契约里没有的路由
  const undocumented = collectBackendSide(idx(), putBackend('undoc', `package com.feige.v2.web;
@RestController
@RequestMapping("/api/v2")
public class GhostController {
    @GetMapping("/ghost")
    public String g() { return "x"; }
}
`))
  say(rulesOf(undocumented.problems).includes('BACKEND_UNDOCUMENTED'),
      `破坏：后端有而契约未声明 → BACKEND_UNDOCUMENTED`, rulesOf(undocumented.problems))

  // 7) 后端方法不匹配
  const verbMismatch = collectBackendSide(idx(), putBackend('verb', `package com.feige.v2.web;
@RestController
@RequestMapping("/api/v2")
public class DelController {
    @DeleteMapping("/things")
    public String d() { return "x"; }
}
`))
  say(rulesOf(verbMismatch.problems).includes('BACKEND_METHOD_MISMATCH'),
      `破坏：契约只有 GET/POST，后端给 DELETE → BACKEND_METHOD_MISMATCH`, rulesOf(verbMismatch.problems))

  // 8) 非 /api/v2 前缀
  const badPrefix = collectBackendSide(idx(), putBackend('prefix', `package com.feige.v2.web;
@RestController
@RequestMapping("/api/v1")
public class OldController {
    @GetMapping("/things")
    public String o() { return "x"; }
}
`))
  say(rulesOf(badPrefix.problems).includes('BACKEND_BAD_PREFIX'),
      `破坏：@RequestMapping 是 /api/v1 → BACKEND_BAD_PREFIX`, rulesOf(badPrefix.problems))

  // 9) 后端根不存在 → SKIP（必须显式，不能混成"通过"）
  const skipped = collectBackendSide(idx(), join(root, 'no-such-backend'))
  say(skipped.status === 'SKIP', `破坏：后端根不存在 → status=SKIP 而不是 OK`, `status=${skipped.status}`)

  // 10) 纯解析函数的钉子：这些一旦腐烂，上面所有对账都会静默失真
  say(normalizePath('/api/v2/contents/{id}') === normalizePath('/api/v2/contents/{contentId}'),
      `单元：不同参数名的路径参数视为同形`)
  say(normalizePath('/api/v2/things/') === '/api/v2/things', `单元：尾斜杠归一`)
  say(normalizePath('/') === '/', `单元：根路径归一不为空串`)
  // Spring 的语义是"类级前缀 + 方法级路径**拼接**"，不是"绝对值覆盖前缀"。
  // 这里钉的是拼接 + 重复斜杠折叠 + 路径参数归一，写错一个就整条路由对不上号。
  say(joinPaths('/api/v2', '/things') === '/api/v2/things', `单元：joinPaths 不重复斜杠`)
  say(joinPaths('/api/v2/things', '/extra') === '/api/v2/things/extra',
      `单元：joinPaths 按 Spring 语义拼接而不是覆盖`, `实际 ${joinPaths('/api/v2/things', '/extra')}`)
  // joinPaths 自己只折叠**内部**重复斜杠，尾部斜杠是 normalizePath 负责去掉的。
  // 单独断言"joinPaths 去尾斜杠"会是假命题（实测 '/api/v2/' + '/things/' → '/api/v2/things/'），
  // 所以钉的是两步复合之后的结果 —— 生产路径就是这两步连着走的。
  say(joinPaths('/api/v2//', '/things') === '/api/v2/things',
      `单元：joinPaths 折叠内部重复斜杠`, `实际 ${joinPaths('/api/v2//', '/things')}`)
  say(normalizePath(joinPaths('/api/v2/', '/things/')) === '/api/v2/things',
      `单元：joinPaths + normalizePath 复合后尾斜杠与重复斜杠都不残留`,
      `实际 ${normalizePath(joinPaths('/api/v2/', '/things/'))}`)
  say(joinPaths('/api/v2', '/things/{id}') === '/api/v2/things/{}',
      `单元：joinPaths 把路径参数归一成 {}`, `实际 ${joinPaths('/api/v2', '/things/{id}')}`)
  const tpl = extractClientCalls(`apiClient.get(\`/api/v2/things/\${id}\`)`, new Map(), new Map())
  say(tpl.length === 1 && tpl[0].resolved && tpl[0].path === '/api/v2/things/{}',
      `单元：模板串解析成 {} 形态`, JSON.stringify(tpl[0]))
  const viaConst = extractClientCalls(
    `const REF = '/api/v2/things'\nexport const g = () => apiClient.get(REF)\n`, new Map(), extractConstPaths(`const REF = '/api/v2/things'\n`))
  say(viaConst.length === 1 && viaConst[0].resolved && viaConst[0].path === '/api/v2/things',
      `单元：常量间接引用能解析回来`, JSON.stringify(viaConst[0]))
  // 注释剥离发生在 collectClientSide 里（它先 stripComments 再 extractClientCalls），
  // 单测 extractClientCalls 自己时也必须走同一条链，否则测的不是生产路径。
  const rawWithComment = `// apiClient.get('/api/v2/in-comment')\napiClient.get('/api/v2/things')`
  const commented = extractClientCalls(stripComments(rawWithComment), new Map(), new Map())
  say(commented.length === 1 && commented[0].path === '/api/v2/things',
      `单元：行注释里的示例路径不算调用点`, JSON.stringify(commented))
  // 反向钉子：如果 stripComments 腐烂成"整行删光"，真调用也会一起消失 ⇒ 门禁会假绿。
  // 所以同时断言"剥掉注释后正调用还在"（上面那条已含），以及块注释里的调用同样不计。
  const blockCommented = extractClientCalls(stripComments(`/*\napiClient.get('/api/v2/in-block')\n*/\napiClient.post('/api/v2/things')`), new Map(), new Map())
  say(blockCommented.length === 1 && blockCommented[0].method === 'POST',
      `单元：块注释里的调用不计、注释外的照计`, JSON.stringify(blockCommented))

  rmSync(root, { recursive: true, force: true })
  // 断言条数由计数器给出，不写死 —— 写死的数字每次加用例都会变谎话
  console.log(bad ? `[check-contract-sync] --selftest 失败 ${bad}/${total} 项`
    : `[check-contract-sync] --selftest 通过：${total} 项断言（三方一致对照 + 9 类破坏必报红 + 解析器钉子）`)
  process.exit(bad ? 1 : 0)
}

if (SELFTEST) runSelftest()

async function main() {
  const requireBackend = process.argv.includes('--require-backend')
  const asJson = process.argv.includes('--json')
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
  const handlers = []
  for (const file of files) {
    const src = readFileSync(file, 'utf8')
    for (const [name, components] of componentSource(src)) {
      if (!records.has(name)) records.set(name, components)
    }
    const base = (src.match(/@RequestMapping\(\s*(?:value\s*=\s*)?"([^"]*)"/) || [])[1] ?? ''
    const methodRe = /@(Get|Post|Put|Patch|Delete)Mapping\b(?:\(\s*(?:value\s*=\s*)?"([^"]*)")?/g
    for (const match of src.matchAll(methodRe)) {
      const tail = src.slice(match.index, match.index + 1600)
      const body = tail.match(/@RequestBody\s+(?:\([^)]*\)\s*)?((?:@[\w.]+(?:\([^)]*\))?\s*)*)([A-Za-z0-9_]+)\s+\w+/)
      if (!body) continue
      handlers.push({
        key: `${match[1].toUpperCase()} ${(base + (match[2] ?? '')).replace(/\{[^}]*\}/g, '{}')}`,
        typeName: body[2],
        file: relative(REPO, file).split(sep).join('/'),
        line: src.slice(0, match.index).split(/\r?\n/).length,
      })
    }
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
    const components = records.get(handler.typeName)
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
    if (contractBodies.has(key) && handlers.some((handler) => handler.key === key && records.has(handler.typeName))) {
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
  const handlers = new Map()
  for (const file of walkJava(webRoot)) {
    const src = readFileSync(file, 'utf8')
    for (const match of src.matchAll(/\brecord\s+(\w+)\s*(?:<[^>]*>)?\s*\(((?:[^()]|\([^()]*\))*)\)/gs)) {
      const components = splitComponents(match[2]).map((raw) => ({
        name: raw.replace(/@\w+(?:\([^)]*\))?\s*/g, '').trim().split(/\s+/).pop(),
        type: componentType(raw),
      })).filter((component) => /^[a-z][A-Za-z0-9]*$/.test(component.name))
      if (!records.has(match[1])) records.set(match[1], components)
    }
    const base = (src.match(/@RequestMapping\(\s*(?:value\s*=\s*)?"([^"]*)"/) || [])[1] ?? ''
    for (const match of src.matchAll(/@(Get|Post|Put|Patch|Delete)Mapping\b(?:\(\s*(?:value\s*=\s*)?"([^"]*)")?/g)) {
      const after = src.slice(match.index, match.index + 1600)
      const signature = after.match(/(?:public|@[\w.]+(?:\([^)]*\))?\s+)*\s*(?:@\w+(?:\([^)]*\))?\s*)*([A-Za-z][\w.<>,\s]*?)\s+\w+\s*\(/)
      if (!signature) continue
      const key = `${match[1].toUpperCase()} ${(base + (match[2] ?? '')).replace(/\{[^}]*\}/g, '{}')}`
      if (!handlers.has(key)) handlers.set(key, signature[1].trim().replace(/\s+/g, ''))
    }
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
      const returnType = handlers.get(key)
      const rootName = (returnType ?? '').match(/([A-Za-z0-9_]+)(?:<([A-Za-z0-9_]+)>)?$/)?.[1]
      const rootCandidates = [rootName, returnType.match(/<([A-Za-z0-9_]+)>/)?.[1]].filter(Boolean)
      const rootRecord = rootCandidates.map((name) => records.get(name)).find(Boolean)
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
        if (!propSchema || !records.has(component.type)) continue
        const nested = resolveSchema(doc, propSchema)
        if (!nested?.properties) continue
        const nestedRecord = records.get(component.type)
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

  const summary = {
    contractOperations: operations.size,
    contractPaths: contractByPath.size,
    client: { files: client.summary.files, calls: client.summary.calls, bound: client.used.size, unresolvedExpressions: client.summary.unresolved },
    backend: backend.status === 'SKIP'
      ? { status: 'SKIP', reason: backend.reason }
      : { status: 'OK', controllers: backend.declared.size },
    registeredContractOnly: registered,
    unregisteredDifferences: unregistered.length,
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
    }
    console.log(`[check-contract-sync] D 请求体字段：${bodies.checked}/${bodies.total} 条有请求体的路由已完成分量对账`)
    console.log(`[check-contract-sync] E 响应体字段：${responses.compared} 条完成对账，${responses.unresolved} 条返回类型不是本层记录（未判分）`)
  }

  if (problems.length > 0) {
    for (const problem of problems) console.error(`  ✗ ${problem.rule}: ${problem.detail}`)
    console.error(`[check-contract-sync] 失败：${problems.length} 项未登记差异`)
    process.exit(1)
  }
  if (requireBackend && backend.status === 'SKIP') {
    console.error('[check-contract-sync] 失败：--require-backend 指定下后端未接线不可跳过')
    process.exit(1)
  }
  console.log(`[check-contract-sync] 通过：A 侧无断链，未登记差异 0；backend=${backend.status}`)
}

main().catch((error) => {
  console.error(`[check-contract-sync] 异常：${error.message}`)
  process.exit(1)
})
