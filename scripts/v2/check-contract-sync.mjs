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

const CONTRACT_ONLY_WITH_REASON = new Map([
  ['POST /api/v2/auth/password', '本人改密：后端与幂等语义已实现并有测试，账号安全页尚未接入（Task 4 遗留的前端接线）'],
  ['POST /api/v2/callbacks/wechat/pay', '供应商回调：只能由微信服务器调用，前端不得调用（Task 5 回调适配器）'],
  ['POST /api/v2/callbacks/tianque/pay', '供应商回调：只能由天阙调用，前端不得调用（Task 5 回调适配器）'],
  ['GET /api/v2/ws/chat', 'WebSocket 升级入口：由 ws 通道实现使用，不走 REST 客户端'],
  ['GET /api/v2/sse/remind', 'SSE 通道：由 EventSource/fetch-stream 使用，不走 JSON 客户端'],
  ['POST /api/v2/ai/conversations/{id}/messages', 'SSE 流式端点：页面用流式 fetch 调用，仅共享请求头约定'],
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

async function main() {
  const requireBackend = process.argv.includes('--require-backend')
  const asJson = process.argv.includes('--json')
  const { operations } = await loadContract()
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

/** Controller 声明里的路径模板可能与契约写法不同（{id} / {sessionId}），按段名占位归一后再比。 */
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
