// 链上依赖自足性审计：某一笔提交里，页面 import 的文件**是否真的在那棵树上**。
// 动机是本泳道踩过一次实伤：`622975c3`（T0 补链）之前，几件共享组件被已提交页面 import，
// 却从未 `git add`——工作树里存在 ⇒ 构建照过、测试照绿，单独把那笔提交拉出来构建必红。
// 所以判据的坐标必须是**提交树**（`git ls-tree`），不是工作树（`os.path.exists` 在这一案上是瞎的）。
//
// 用法：
//   node chain-import-audit.mjs --selftest              # 先证明解析器自己有牙
//   node chain-import-audit.mjs <ref>                   # 审那棵树（ref 可以是 SHA 或分支名）
// 退出码：0 = 无缺失；1 = 有缺失或解析器空转（后者绝不许当成"干净"）。
import { execFileSync } from 'node:child_process'

const MINI = 'apps/mini-program'
const SCAN_ROOT = `${MINI}/src`
const CONFIG = `${MINI}/config/index.ts`
// `.d.ts` 必须在列：`packages/api-contract/generated/typescript/schema.d.ts` 是**跟踪**文件，
// 而说明符写成 `…/schema`——漏掉这一档时，本审计在链上 HEAD 上报出 24 处"缺失"，全是量具自己的
// 盲区（不是依赖断链）。⇒ 新出现的整批同类缺失，先怀疑解析表，别先怀疑被检对象。
const EXTENSIONS = ['', '.ts', '.d.ts', '.tsx', '.vue', '.js', '.json', '.scss', '.css']
const FILE_TYPES = /\.(vue|ts|scss)$/

function git(args) {
  return execFileSync('git', args, { encoding: 'utf8', maxBuffer: 128 * 1024 * 1024 })
}
function repoRoot() {
  return git(['rev-parse', '--show-toplevel']).trim().replace(/\\/g, '/')
}
function join(...parts) {
  const out = []
  for (const part of parts) {
    if (!part) continue
    for (const seg of String(part).split('/')) {
      if (seg === '' || seg === '.') continue
      if (seg === '..') { out.pop(); continue }
      out.push(seg)
    }
  }
  return out.join('/')
}
function dirname(p) {
  const i = p.lastIndexOf('/')
  return i < 0 ? '' : p.slice(0, i)
}

/** 从**那棵树上的** taro 配置里读 alias 表（不硬编码：口径变了判据要跟着变，否则量具自己先过时）。 */
function readAlias(ref) {
  let src
  try {
    src = git(['show', `${ref}:${CONFIG}`])
  } catch {
    return {}
  }
  const block = src.match(/alias:\s*\{([\s\S]*?)\n\s{2,}\}/)
  if (!block) return {}
  const map = {}
  const configDir = dirname(CONFIG)
  for (const m of block[1].matchAll(/['"]([^'"]+)['"]\s*:\s*path\.resolve\(([^)]*)\)/g)) {
    const segs = m[2].split(',').map((s) => s.trim())
    if (segs[0] !== '__dirname') continue
    const target = join(configDir, ...segs.slice(1).map((s) => s.replace(/^['"]|['"]$/g, '')))
    map[m[1]] = target
  }
  return map
}

/** 一条源码行里所有可能的模块/样式引用说明符。 */
function specifiers(line) {
  const found = []
  for (const m of line.matchAll(/\b(?:from|require|import)\s*\(?\s*['"`]([^'"`]+)['"`]/g)) found.push(m[1])
  for (const m of line.matchAll(/@import\s+(?:\([^)]*\)\s*)?['"`]([^'"`]+)['"`]/g)) found.push(m[1])
  return [...new Set(found)]
}

function resolveOne(spec, fromFile, alias, tracked) {
  if (spec.startsWith('.')) {
    const base = join(dirname(fromFile), spec)
    for (const ext of EXTENSIONS) if (tracked.has(base + ext)) return base + ext
    for (const ext of EXTENSIONS) {
      if (ext === '') continue
      if (tracked.has(`${base}/index${ext}`)) return `${base}/index${ext}`
    }
    return null
  }
  const aliased = Object.keys(alias).filter((k) => spec === k || spec.startsWith(`${k}/`)).sort((a, b) => b.length - a.length)[0]
  if (aliased !== undefined) {
    const base = join(alias[aliased], spec.slice(aliased.length))
    for (const ext of EXTENSIONS) if (tracked.has(base + ext)) return base + ext
    for (const ext of EXTENSIONS) {
      if (ext === '') continue
      if (tracked.has(`${base}/index${ext}`)) return `${base}/index${ext}`
    }
    return null
  }
  return 'external'
}

function audit(ref) {
  const tracked = new Set(git(['ls-tree', '-r', '--name-only', ref]).split('\n').filter(Boolean))
  const alias = readAlias(ref)
  const files = [...tracked].filter((f) => f.startsWith(`${SCAN_ROOT}/`) && FILE_TYPES.test(f))
  // 一行 grep 拿全部候选引用行：逐文件 `git show` 会 spawn 几百次，而这里只需要带说明符的那些行。
  // ⚠ 这里是 **POSIX ERE**，不是 JS 正则：写成 `(?:…)` git 直接 `Invalid preceding regular expression`
  //   （本轮第一跑就崩在这里，属于"响亮地失败"的好形状）⇒ 用捕获组 + `[[:space:]]`，别复用 JS 写法。
  //   另外 git grep **零命中时退出码是 1**，execFileSync 会抛 ⇒ 必须接住，让它落到下面那条
  //   "一条说明符都没抓到 ⇒ 结论作废"的闸，而不是把崩溃误读成"审计通过"。
  let grep = ''
  try {
    grep = git(['grep', '-I', '-n', '-E',
      '(from|require|@import)[[:space:]]*\\(?[[:space:]]*["\'`]|^import[[:space:]]+["\'`]',
      ref, '--', SCAN_ROOT])
  } catch (err) {
    grep = typeof err.stdout === 'string' ? err.stdout : ''
  }
  const seen = new Set()
  const misses = []
  let localResolved = 0
  let external = 0
  for (const line of grep.split('\n')) {
    if (!line) continue
    const m = line.match(/^(.+?):(\d+):([\s\S]*)$/)
    if (!m) continue
    const file = m[1].startsWith(`${ref}:`) ? m[1].slice(ref.length + 1) : m[1]
    for (const spec of specifiers(m[3])) {
      const key = `${file}|${spec}`
      if (seen.has(key)) continue
      seen.add(key)
      if (!file.startsWith(`${SCAN_ROOT}/`) || !FILE_TYPES.test(file)) continue
      const r = resolveOne(spec, file, alias, tracked)
      if (r === 'external') external += 1
      else if (r === null) misses.push({ file, line: m[2], spec })
      else localResolved += 1
    }
  }
  return { tracked: tracked.size, files: files.length, refs: seen.size, localResolved, external, misses, aliasKeys: Object.keys(alias) }
}

/** 解析器的牙：每条都必须在"该红的样本"上报红——否则 0 缺失只是"什么都没认出来"。 */
function selftest() {
  const tracked = new Set([
    'apps/mini-program/src/v2/pages/shared/FeigeSheet.vue',
    'apps/mini-program/src/v2/shared/icons.scss',
    'apps/mini-program/src/v2/services/api/content.ts',
    'apps/mini-program/src/v2/pages/list/index.ts',
    'packages/api-core/src/index.ts',
  ])
  const alias = { '@': 'apps/mini-program/src', '@feige/api-core': 'packages/api-core/src/index.ts' }
  const from = 'apps/mini-program/src/v2/pages/x/index.vue'
  const cases = [
    ['相对路径带扩展名命中', resolveOne('../shared/FeigeSheet.vue', from, alias, tracked), 'apps/mini-program/src/v2/pages/shared/FeigeSheet.vue'],
    ['相对路径省略扩展名命中 .vue', resolveOne('../shared/FeigeSheet', from, alias, tracked), 'apps/mini-program/src/v2/pages/shared/FeigeSheet.vue'],
    ['scss 省略扩展名命中', resolveOne('../../shared/icons', from, alias, tracked), 'apps/mini-program/src/v2/shared/icons.scss'],
    ['目录 index 命中', resolveOne('../list', from, alias, tracked), 'apps/mini-program/src/v2/pages/list/index.ts'],
    ['@ 别名命中', resolveOne('@/v2/services/api/content', from, alias, tracked), 'apps/mini-program/src/v2/services/api/content.ts'],
    ['整文件别名命中', resolveOne('@feige/api-core', from, alias, tracked), 'packages/api-core/src/index.ts'],
    // 这一条是本轮**被自己咬到之后补的钉**：`…/generated/typescript/schema` 的真文件是 `schema.d.ts`，
    // 扩展名表少 `.d.ts` 时解析器报"缺失"，24 处假红差点被写成"链上依赖不齐"。⇒ 类型声明文件必须认。
    ['省略扩展名要能命中 .d.ts（生成的类型声明也是链上文件）',
      resolveOne('../../services/api/schema', 'apps/mini-program/src/v2/pages/x/index.vue',
        alias, new Set([...tracked, 'apps/mini-program/src/v2/services/api/schema.d.ts'])),
      'apps/mini-program/src/v2/services/api/schema.d.ts'],
    ['不存在的相对路径必须判缺（这一条返回 null 才算有牙）', resolveOne('../shared/DoesNotExist', from, alias, tracked), null],
    ['别名指向不存在的子路径必须判缺', resolveOne('@/v2/services/api/nope', from, alias, tracked), null],
    ['裸包名归外部、不算缺失', resolveOne('@tarojs/taro', from, alias, tracked), 'external'],
    ['说明符抽取认 scss @import', specifiers(`@import '../shared/icons.scss';`).length > 0, true],
    ['说明符抽取认具名 import', specifiers(`import { a } from './b'`).length > 0, true],
    ['说明符抽取认副作用 import', specifiers(`import './shared/icons.scss'`).length > 0, true],
  ]
  let red = 0
  for (const [name, got, want] of cases) {
    const ok = JSON.stringify(got) === JSON.stringify(want)
    if (!ok) red += 1
    process.stdout.write(`${ok ? 'PASS' : 'FAIL'} ${name}${ok ? '' : ` （得到 ${JSON.stringify(got)}，期望 ${JSON.stringify(want)}）`}\n`)
  }
  process.stdout.write(`\n自证分母 ${cases.length} 条，红 ${red} 条\n`)
  return red === 0
}

const arg = process.argv[2]
if (!arg) {
  throw new Error('用法：node chain-import-audit.mjs --selftest | <ref>（不给参数就拒跑，空转的 0 缺失不是结论）')
}
if (arg === '--selftest') {
  process.exit(selftest() ? 0 : 1)
}
const root = repoRoot()
const r = audit(arg)
process.stdout.write(`实读仓库 ${root}｜被审树 ${arg}｜跟踪文件 ${r.tracked} 个｜扫描面 ${r.files} 个（${SCAN_ROOT} 下 .vue/.ts/.scss）`
  + `｜说明符 ${r.refs} 条（去重）｜本地/别名解析成功 ${r.localResolved}｜外部包 ${r.external}｜alias 现读键 [${r.aliasKeys.join(', ')}]\n`)
// 两条"解析器空转"闸：任一触发都不许把 0 缺失当成干净。
if (r.refs === 0) throw new Error('一条说明符都没抓到 ⇒ grep 口径或仓库形状变了，本次结论作废')
if (r.localResolved === 0) throw new Error('本地/别名解析成功 0 条 ⇒ 解析器没认路，0 缺失不算结论')
for (const miss of r.misses) process.stdout.write(`MISS ${miss.file}:${miss.line} → '${miss.spec}'（该目标不在这棵树上）\n`)
process.stdout.write(`\n缺失 ${r.misses.length} 处\n`)
process.exit(r.misses.length === 0 ? 0 : 1)
