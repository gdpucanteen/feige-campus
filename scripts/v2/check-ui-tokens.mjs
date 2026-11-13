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
  return block.replace(/\/\*[\s\S]*?\*\//g, (comment) => comment.replace(/[^\n]/g, ' '))
}

/** 扫描一棵迷你程序源码树：返回违规清单与按文件裸 hex 计数（relRoot 决定键的相对前缀）。 */
function collect(root, relRoot = REPO) {
  const violations = []
  const literals = new Map()
  for (const file of walk(root)) {
    const rel = relative(relRoot, file).replace(/\\/g, '/')
    if (rel.endsWith('shared/design-tokens.scss')) continue
    const text = readFileSync(file, 'utf8')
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
  write('pages/good/index.vue', '<template><view /></template>\n<style>\n.card { color: #333; background: var(--feige-field-bg); }\n</style>\n')
  const { violations, literals } = collect(tmp, tmp)
  const problems = []
  if (!violations.some((v) => v.includes('surface-muted'))) problems.push('输入底色违规样本未被抓出')
  if (!violations.some((v) => v.includes('#fff'))) problems.push('低代码硬编码色样本未被抓出')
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
