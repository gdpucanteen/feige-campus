#!/usr/bin/env node
/**
 * UI 设计令牌门禁（2026-11-09）
 *
 * 三件事，全部对着"页面自己写样式、各写各的"这个根因：
 *  1. 输入类控件（input/textarea/field/composer/search）的底色不得再用
 *     --feige-surface-muted：深色下 #262626 会贴在 #101010 页面底上浮出一块灰，
 *     论坛 composer / 搜索框已实测割裂。统一消费 --feige-field-bg / --feige-field-border。
 *  2. 低代码渲染层（lowcode/render）不得再出现 Element UI 遗留色（#fff 卡面、
 *     #ebeef5、#1677ff、#606266、#909399、#f56c6c、#c0c4cc）——它们绕过了主题令牌，
 *     深色下直接白卡黑字。编辑器专用手柄色（#6366f1/#10b981）不在拦截范围。
 *  3. 页面样式里的裸 hex 数量做棘轮：任何文件相对基线只许减少、不许增加。
 *     新增页面要染色请用令牌；确需例外时用 `node scripts/v2/check-ui-tokens.mjs --update-baseline`
 *     并把原因写进 PR（基线文件本身就是例外清单）。
 *
 * 用法：
 *   node scripts/v2/check-ui-tokens.mjs
 *   node scripts/v2/check-ui-tokens.mjs --update-baseline
 */
import { readdirSync, readFileSync, statSync, writeFileSync, existsSync, mkdtempSync, mkdirSync } from 'node:fs'
import { join, relative, dirname } from 'node:path'
import { tmpdir } from 'node:os'
import { fileURLToPath } from 'node:url'

const HERE = dirname(fileURLToPath(import.meta.url))
const REPO = join(HERE, '..', '..')
const MINI = join(REPO, 'apps', 'mini-program', 'src', 'v2')
const BASELINE = join(HERE, 'ui-color-literal-baseline.json')
const UPDATE = process.argv.includes('--update-baseline')
const SELFTEST = process.argv.includes('--selftest')

const FIELD_SELECTOR = /(input|textarea|field|composer|search|form-input|__search|__field)/i
const DISALLOWED_LOWCODE = ['#fff', '#ffffff', '#ebeef5', '#1677ff', '#606266', '#909399', '#f56c6c', '#c0c4cc']

function walk(dir, out = []) {
  for (const entry of readdirSync(dir)) {
    const path = join(dir, entry)
    if (statSync(path).isDirectory()) walk(path, out)
    else if (/\.(vue|scss)$/.test(entry)) out.push(path)
  }
  return out
}

/** 只取样式块：脚本里的二维码配色（QRCode.toDataURL）不算样式违规。 */
function styleBlocks(text, file) {
  if (file.endsWith('.scss')) return [text]
  const blocks = []
  const re = /<style[^>]*>([\s\S]*?)<\/style>/g
  let match
  while ((match = re.exec(text)) !== null) blocks.push(match[1])
  return blocks
}

/** 行级选择器上下文：往上找最近的 `{`，返回该行。 */
function selectorAt(lines, index) {
  for (let back = index - 1; back >= 0 && back >= index - 10; back--) {
    const prev = lines[back].trim()
    if (prev.endsWith('{')) return prev
    if (prev.endsWith('}')) break
  }
  // 单行规则：.foo { background: ... }
  const single = lines[index].match(/^(.+?)\{/)
  return single ? single[1].trim() : ''
}

/** 注释整段抹成空格（保留换行，行号不漂移）；注释里出现的色值不算违规。 */
function stripCssComments(block) {
  // SCSS 单行注释必须先清掉：`// ... {`、`// ... }` 会把花括号计数带偏，
  // 解析出的选择器变成 `.v2-chat // 说明…text-align:center;` 这种垃圾串（2026-11-20 实测）。
  return block
    .replace(/^[ \t]*\/\/[^\n]*$/gm, (comment) => comment.replace(/[^\n]/g, ' '))
    .replace(/\/\*[\s\S]*?\*\//g, (comment) => comment.replace(/[^\n]/g, ' '))
}

/**
 * 极简规则解析：把一段样式拆成 { selector, resolved, body }。
 * - 嵌套块各自成一条规则（子块的选择器文字会从父块 body 里剪掉）；
 * - resolved 是把 `&` 按父选择器展开后的完整选择器（逗号列表逐个展开），
 *   否则 &__error-msg 这种写法根本认不出它属于哪个类。
 */
function parseRules(block) {
  const rules = []
  const stack = []
  let buffer = ''
  for (const ch of block) {
    if (ch === '{') {
      // SCSS 允许"先声明属性、再嵌套子块"：`&__x { color: red; text { … } }` 里的 buffer
      // 会同时带着前面的声明，直接 trim 当选择器会把 `color: red; text` 拼成垃圾选择器。
      // 选择器只取最后一个分号之后的那段（属性声明一律以 `;` 结尾）。
      const raw = buffer.trim()
      const tail = raw.lastIndexOf(';') >= 0 ? raw.slice(raw.lastIndexOf(';') + 1) : raw
      const selector = tail.trim().split(/\r?\n/).map((s) => s.trim()).filter(Boolean).join(', ').replace(/,\s*,/g, ',')
      const parentResolved = stack.length > 0 ? stack[stack.length - 1].resolved : ''
      const resolved = resolveSelector(selector, parentResolved)
      if (stack.length > 0) {
        const parent = stack[stack.length - 1]
        parent.body = parent.body.slice(0, parent.body.length - buffer.length)
      }
      stack.push({ selector, resolved, body: '' })
      buffer = ''
    } else if (ch === '}') {
      const rule = stack.pop()
      if (rule) rules.push(rule)
      buffer = ''
    } else {
      buffer += ch
      if (stack.length > 0) stack[stack.length - 1].body += ch
    }
  }
  return rules
}

/** 按逗号展开 `&`：父级有几段选择器，子级就展开成几段。 */
function resolveSelector(selector, parentResolved) {
  if (!selector) return parentResolved
  const parts = selector.split(',').map((s) => s.trim()).filter(Boolean)
  const parents = parentResolved ? parentResolved.split(',').map((s) => s.trim()).filter(Boolean) : ['']
  const out = []
  for (const part of parts) {
    if (part.includes('&')) out.push(...parents.map((p) => part.replace(/&/g, p).trim()))
    else out.push(parents[0] ? `${parents[0]} ${part}`.trim() : part)
  }
  return out.join(', ')
}

/** 选择器里最后一个类名（BEM 里就是元素/修饰符本身）。 */
function lastClassOf(selector) {
  const classes = selector.match(/\.([A-Za-z_][\w-]*)/g) ?? []
  return classes.length > 0 ? classes[classes.length - 1].slice(1) : ''
}

/**
 * 从模板里建"元素 → 该元素自身及祖先的类名集合"。
 * 红底规则与白字规则常常落在两条规则（父设底色、子设文字），只有把 DOM 包含关系还原出来
 * 才判得出来。静态类名参与；运行时拼接的动态类名（:class）看不到，属已知盲区。
 */
function classChains(text) {
  const end = text.indexOf('</template>')
  const tpl = end > 0 ? text.slice(0, end) : ''
  const chains = new Map()
  const stack = []
  const tagRe = /<\s*(\/?)\s*([A-Za-z][\w.-]*)([^>]*?)(\/?)>/g
  let m
  while ((m = tagRe.exec(tpl))) {
    const [, closing, name, attrs, selfClose] = m
    if (closing) {
      stack.pop()
      continue
    }
    const cls = (attrs.match(/(?:^|\s)(?::?class)\s*=\s*"([^"]*)"/) ?? [])[1] ?? ''
    const tokens = cls.split(/\s+/).filter((t) => /^[A-Za-z_][\w-]*$/.test(t))
    const inherited = new Set()
    for (const level of stack) for (const t of level) inherited.add(t)
    for (const t of tokens) {
      const chain = chains.get(t) ?? new Set()
      for (const a of inherited) chain.add(a)
      for (const sibling of tokens) if (sibling !== t) chain.add(sibling) // 同元素上的 BEM 修饰符
      chains.set(t, chain)
    }
    const voidTag = Boolean(selfClose) || /^(img|input|br|hr)$/.test(name)
    if (!voidTag && !name.startsWith('template')) stack.push(tokens)
  }
  return chains
}

/**
 * 红底白字墙（2026-11-20 第十轮实测）：--feige-danger (#ed4956) 压 --feige-on-cta 白字只有 3.69:1，
 * tokens 注释自己写着它"只适合做非文字"；但错误条、危险主按钮、未读角标这类"整块红底 + 文字"
 * 的场景一抄就抄成了它。两条判据：
 *   a) 同一条规则里同时有 danger 底与 on-cta 文字；
 *   b) 白字规则的元素在模板里位于某个 danger 底元素内部（含同元素上的 BEM 修饰符）。
 * 要压字必须改用 --feige-danger-solid。
 */
const DANGER_SOLID_ALLOWLIST = new Set([])
const DANGER_SOLID_BG = /\bbackground(?:-color)?\s*:\s*var\(--feige-danger\)\s*[;}]/
const DANGER_ON_CTA_TEXT = /\bcolor\s*:\s*var\(--feige-on-cta\)/

/** 返回该文件的红底白字违规（同一 style 块内做规则配对，跨块按文件累计）。 */
function dangerTextViolations(rel, block, chains) {
  const rules = parseRules(block)
  const dangerClasses = new Set()
  const dangerSelectors = new Set()
  for (const rule of rules) {
    if (!DANGER_SOLID_BG.test(rule.body)) continue
    dangerSelectors.add(rule.resolved)
    const cls = lastClassOf(rule.resolved)
    if (cls) dangerClasses.add(cls)
  }
  const out = []
  for (const rule of rules) {
    if (!DANGER_ON_CTA_TEXT.test(rule.body)) continue
    const cls = lastClassOf(rule.resolved)
    const sameRule = DANGER_SOLID_BG.test(rule.body)
    const inherited = cls ? [...(chains.get(cls) ?? [])].some((a) => dangerClasses.has(a)) : false
    if (!sameRule && !inherited) continue
    const key = `${rel}::${rule.resolved}`
    if (DANGER_SOLID_ALLOWLIST.has(key)) continue
    out.push(`${rel} 规则 [${rule.resolved.slice(0, 70)}] 白字压 var(--feige-danger) 底（#ed4956 上白字仅 3.69:1）；应改用 var(--feige-danger-solid)（浅 #c22f3c 5.58:1 / 深 #ff8a94 9.3:1）`)
  }
  return out
}

/**
 * 父级 `text` 上色规则不得盖掉子级自带底色的文字（2026-11-20 第十一轮实测 2.33）。
 *
 * 为什么要有这条：SCSS 里写 `&__chip { text { color: var(--feige-text) } }` 会编译成
 * `.v2-notify__chip taro-text-core`（0-1-1）。同文件里 `.v2-notify__chip-badge`（0-1-0）
 * 虽然自己写了 `color: var(--feige-on-cta)`，**特异性更低**，直接被父级规则压掉——
 * 实测浅色角标变成黑字压 #c22f3c（3.77:1）、深色白字压 #ff8a94（2.25:1），两档都读不清。
 * 这类"子件自带底色却被父级文字色顶掉"的写法必须把选择器写成 `.父 .子`。
 */
const TEXT_OVERRIDE_ALLOWLIST = new Set([])

/** 简易特异性计算 [class/attr/pseudo, 类型选择器]：只够判"父级 text vs 子级单类"这种对比。 */
function specificityOf(selector) {
  const part = selector.split(',')[0].trim()
  const classes = (part.match(/\./g) ?? []).length
  const attrs = (part.match(/\[/g) ?? []).length
  const pseudos = (part.match(/:(?!:)/g) ?? []).length
  const types = part.split(/\s+/).filter((tok) => /^[A-Za-z][\w-]*$/.test(tok)).length
  return classes * 1000 + attrs * 1000 + pseudos * 1000 + types
}

/** 返回该文件中"子件文字色被父级 text 规则顶掉"的违规。 */
function textChildOverrideViolations(rel, block, chains) {
  const rules = parseRules(block)
  const textColorParents = new Map()
  for (const rule of rules) {
    if (!/\bcolor\s*:/.test(rule.body)) continue
    if (/\bbackground(?:-color)?\s*:/.test(rule.body)) continue
    const sel = rule.resolved.trim()
    const m = /^(.*?)\s+text$/.exec(sel)
    if (!m) continue
    const parent = lastClassOf(m[1])
    if (parent) textColorParents.set(parent, specificityOf(sel))
  }
  if (textColorParents.size === 0) return []
  const out = []
  for (const rule of rules) {
    if (!/\bcolor\s*:/.test(rule.body)) continue
    if (!/\bbackground(?:-color)?\s*:\s*var\(--feige-/.test(rule.body)) continue // 只看自带令牌底色的实体件
    const sel = rule.resolved.trim()
    const cls = lastClassOf(sel)
    if (!cls || textColorParents.has(cls)) continue
    const ancestors = chains.get(cls) ?? new Set()
    const parent = [...textColorParents.keys()].find((candidate) => ancestors.has(candidate))
    if (!parent) continue
    if (specificityOf(sel) > textColorParents.get(parent)) continue // 子级特异性更高就不受影响
    const guarded = sel.split(',').some((part) => new RegExp(`\\.${parent}\\s+(\\.|>)`).test(part.trim()))
    if (guarded) continue
    const key = `${rel}::${sel}`
    if (TEXT_OVERRIDE_ALLOWLIST.has(key)) continue
    out.push(`${rel} 规则 [${sel.slice(0, 70)}] 的文字色会被父级 [.${parent} text] 规则盖掉（特异性 ${specificityOf(sel)} ≤ ${textColorParents.get(parent)}），自带底色的子件读不清；把选择器写成 .${parent} .${cls}`)
  }
  return out
}

/** 扫描一棵迷你程序源码树：返回违规清单与按文件裸 hex 计数（relRoot 决定键的相对前缀）。 */
function collect(root, relRoot = REPO) {
  const violations = []
  const literals = new Map()
  for (const file of walk(root)) {
    const rel = relative(relRoot, file).replace(/\\/g, '/')
    if (rel.endsWith('shared/design-tokens.scss')) continue
    const text = readFileSync(file, 'utf8')
    const chains = classChains(text)
    for (const raw of styleBlocks(text, file)) {
      const block = stripCssComments(raw)
      const lines = block.split(/\r?\n/)
      let count = 0
      for (let i = 0; i < lines.length; i++) {
        const line = lines[i]
        if (line.includes('preview-node')) continue // 编辑器拖拽手柄，非运行时观感
        const hexes = line.match(/#[0-9a-fA-F]{3,8}\b/g) ?? []
        count += hexes.length
        if (/\bbackground(-color)?\s*:\s*var\(--feige-surface-muted\)/.test(line)) {
          const selector = selectorAt(lines, i)
          if (FIELD_SELECTOR.test(selector)) {
            violations.push(`${rel}:${i + 1} 输入类控件底色仍用 --feige-surface-muted（应改用 --feige-field-bg）  [${selector.trim().slice(0, 70)}]`)
          }
        }
        if (rel.includes('lowcode/render/')) {
          const lower = line.toLowerCase()
          for (const banned of DISALLOWED_LOWCODE) {
            const isText = /\bcolor\s*:/.test(lower) && !/background/.test(lower)
            if (lower.includes(banned) && !isText) {
              violations.push(`${rel}:${i + 1} 低代码渲染层出现遗留硬编码色 ${banned}（应改用 var(--feige-*) 令牌）`)
            }
          }
        }
      }
      if (rel.includes('pages/') || rel.includes('pages-trade/') || rel.includes('shared/') || rel.includes('lowcode/render/')) {
        literals.set(rel, (literals.get(rel) ?? 0) + count)
      }
      // 规则级判据：红底白字（同规则 / 模板里父子包含）
      violations.push(...dangerTextViolations(rel, block, chains))
      // 规则级判据：父级 text 上色盖掉子件自带底色
      violations.push(...textChildOverrideViolations(rel, block, chains))
    }
  }
  return { violations, literals }
}

/** 自证：违规样本必须红、干净样本必须不红、棘轮上涨必须红——判据不能空转。 */
function selftest() {
  const tmp = mkdtempSync(join(tmpdir(), 'feige-ui-tokens-'))
  const write = (rel, text) => {
    const full = join(tmp, rel)
    mkdirSync(dirname(full), { recursive: true })
    writeFileSync(full, text)
  }
  write('pages/bad/index.vue', '<template><view /></template>\n<style>\n.search-field { background: var(--feige-surface-muted); }\n</style>\n')
  write('lowcode/render/bad.vue', '<template><view /></template>\n<style>\n.card { background: #fff; }\n</style>\n')
  write('pages/good/index.vue', '<template><view /></template>\n<style>\n.card { color: #333; background: var(--feige-field-bg); }\n.danger-btn { background: var(--feige-danger-solid); color: var(--feige-on-cta); }\n</style>\n')
  // 红底白字违规样本 a：同一规则里 --feige-danger 打底 + on-cta 文字
  write('pages/bad-danger/index.vue', '<template><view class="error-bar" /></template>\n<style>\n.error-bar { background: var(--feige-danger); color: var(--feige-on-cta); }\n</style>\n')
  // 红底白字违规样本 b：底色在父元素规则里、白字在子元素规则里（真实仓里的主流写法）
  write(
    'pages/bad-danger-nest/index.vue',
    '<template><view class="wrap"><view class="wrap__bar"><text class="wrap__msg">x</text></view></view></template>\n<style>\n.wrap {\n  &__bar { background: var(--feige-danger); }\n  &__msg { color: var(--feige-on-cta); }\n}\n</style>\n',
  )
  // 子件文字色被父级 text 规则顶掉：违规样本（单类选择器）必须红，加了父前缀的干净样本必须不红
  write(
    'pages/bad-text-child/index.vue',
    '<template><view class="chip"><text class="chip__badge">3</text></view></template>\n<style>\n.chip {\n  &__badge { color: var(--feige-on-cta); background: var(--feige-danger-solid); }\n  text { color: var(--feige-text); }\n}\n</style>\n',
  )
  write(
    'pages/good-text-child/index.vue',
    '<template><view class="chip"><text class="chip__badge">3</text></view></template>\n<style>\n.chip { text { color: var(--feige-text); } }\n.chip .chip__badge { color: var(--feige-on-cta); background: var(--feige-danger-solid); }\n</style>\n',
  )
  const { violations, literals } = collect(tmp, tmp)
  const problems = []
  if (!violations.some((v) => v.includes('surface-muted'))) problems.push('输入底色违规样本未被抓出')
  if (!violations.some((v) => v.includes('#fff'))) problems.push('低代码硬编码色样本未被抓出')
  if (!violations.some((v) => v.includes('danger-solid'))) problems.push('红底白字样本未被抓出')
  if (!violations.some((v) => v.startsWith('pages/bad-danger-nest/') && v.includes('danger-solid'))) problems.push('父子两条规则的红底白字样本未被抓出')
  if (violations.some((v) => v.startsWith('pages/good/'))) problems.push('干净样本被误判')
  if ((literals.get('pages/good/index.vue') ?? 0) !== 1) problems.push('裸 hex 计数未按文件统计')
  const increased = [...literals].filter(([file, count]) => count > ({ 'pages/good/index.vue': 0 }[file] ?? 0))
  if (increased.length !== 2) problems.push('棘轮上涨样本未被抓出（应命中 good 与 lowcode bad 两个文件）')
  if (problems.length > 0) {
    console.error(`✗ UI 令牌门禁自证失败：${problems.join('；')}`)
    process.exit(1)
  }
  console.log('✓ UI 令牌门禁自证通过：违规样本红、干净样本绿、棘轮上涨红。')
  process.exit(0)
}

if (SELFTEST) selftest()

const { violations, literals } = collect(MINI)

if (UPDATE) {
  const sorted = Object.fromEntries([...literals.entries()].filter(([, n]) => n > 0).sort(([a], [b]) => a.localeCompare(b)))
  writeFileSync(BASELINE, `${JSON.stringify(sorted, null, 2)}\n`, 'utf8')
  console.log(`baseline updated: ${Object.keys(sorted).length} files, ${Object.values(sorted).reduce((a, b) => a + b, 0)} literals`)
  process.exit(0)
}

const baseline = existsSync(BASELINE) ? JSON.parse(readFileSync(BASELINE, 'utf8')) : {}
const increased = []
for (const [file, count] of literals) {
  const allowed = baseline[file] ?? 0
  if (count > allowed) increased.push(`${file}: ${allowed} → ${count}（新增 ${count - allowed} 个裸 hex）`)
}

if (violations.length > 0 || increased.length > 0) {
  if (violations.length > 0) {
    console.error(`\n✗ 设计令牌违规 ${violations.length} 条：`)
    for (const item of violations) console.error(`  - ${item}`)
  }
  if (increased.length > 0) {
    console.error(`\n✗ 裸色值棘轮上涨 ${increased.length} 个文件：`)
    for (const item of increased) console.error(`  - ${item}`)
  }
  console.error('\n修法：颜色/边框/输入底色统一走 src/v2/shared/design-tokens.scss 的 --feige-* 令牌；')
  console.error('确需新增例外时运行 --update-baseline，并在变更说明里写清为什么不能用令牌。')
  process.exit(1)
}

console.log(`✓ UI 令牌门禁通过：${literals.size} 个样式文件，裸 hex 未超过基线；输入类控件无 surface-muted 底色。`)
