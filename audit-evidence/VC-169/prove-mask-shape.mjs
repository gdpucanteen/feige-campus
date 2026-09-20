/**
 * VC-169 编译级证据：证明"裸写 password 属性"和":password=\"true\""在**产物里不是一个东西**。
 *
 * 形状守卫（src/v2/password-input-shape.spec.ts）判的是源码形状，这条判的是编译结果形状：
 *   1. 把 auth 页临时退回裸写 `password` → 真实跑一次 taro build → 读产物里的 password 字面量；
 *   2. 还原 → 再跑一次 taro build → 要求三处遮蔽输入全部编译成 `password:!0`（true）。
 * 断言钉在"产物必须出现 true 字面量"上，不依赖微信怎么把空串兜成 false（那层真机未验证，见 §9 例外）。
 * 全程 try/finally + sha256 还原校验；只改一个源文件，产物 dist/ 本就 gitignored。
 *
 * 复跑：export PATH="/c/Users/Admin/node22/node-v22.18.0-win-x64:$PATH"
 *      node audit-evidence/VC-169/prove-mask-shape.mjs
 */
// 根 eslint flat config 的 Node 全局只声明给 scripts/**，本目录不在其中 ⇒ 显式声明。
/* global process */
/* eslint-disable no-console -- 探针/变异脚本的产出就是 console 里打印的分母与判定 */
import { spawnSync } from 'node:child_process'
import { createHash } from 'node:crypto'
import { existsSync, readFileSync, readdirSync, writeFileSync } from 'node:fs'
import { dirname, join, relative } from 'node:path'
import { fileURLToPath } from 'node:url'

const REPO = join(dirname(fileURLToPath(import.meta.url)), '..', '..')
const MP = join(REPO, 'apps/mini-program')
const AUTH = join(MP, 'src/v2/pages/auth/index.vue')
const CHUNKS = ['v2/pages/auth/index.js', 'v2/pages/security/index.js']

const sha = (path) => createHash('sha256').update(readFileSync(path)).digest('hex').slice(0, 16)
const original = readFileSync(AUTH)
const before = sha(AUTH)
const failures = []

function build() {
  const res = spawnSync('npx', ['taro', 'build', '--type', 'weapp'], {
    cwd: MP,
    encoding: 'utf8',
    shell: process.platform === 'win32',
    maxBuffer: 128 * 1024 * 1024,
  })
  return { exit: res.status ?? -1, tail: `${res.stdout ?? ''}${res.stderr ?? ''}`.split('\n').slice(-4).join(' ') }
}

/** 产物里 password 的字面量形状：只数 `password:` 后面跟的那一段，不看源码。
 *  必须带 (?<![A-Za-z]) —— 否则 currentPassword:/newPassword: 的尾巴也会被当成 password: 计入分母。 */
function compiledShapes() {
  const shapes = []
  for (const chunk of CHUNKS) {
    const path = join(MP, 'dist', chunk)
    if (!existsSync(path)) throw new Error(`产物缺失：${chunk} —— 构建没跑成，判定无效`)
    for (const match of readFileSync(path, 'utf8').matchAll(/(?<![A-Za-z])password:([^,;}]*)/g)) {
      shapes.push({ chunk, value: match[1].trim() })
    }
  }
  return shapes
}

/** 逐分片比对：变异只动 auth 页，security 页两态都该是 true ⇒ 期望必须按分片写，混在一起数会自己判错。 */
function report(label, shapes, expected) {
  const lines = shapes.map(({ chunk, value }) => `${chunk} → password:${value}`)
  const counts = new Map()
  for (const { chunk, value } of shapes) {
    const key = `${chunk}|${value}`
    counts.set(key, (counts.get(key) ?? 0) + 1)
  }
  console.log(`〔${label}〕共 ${shapes.length} 处遮蔽输入：${lines.map((l) => l.split(' → ')[1]).join('，')}`)
  for (const line of lines) console.log(`   ${line}`)
  if (shapes.length !== 3) failures.push(`${label}：产物里扫到 ${shapes.length} 处 password，分母应是 3（登录 1 + 改密 2）`)
  for (const [chunk, byValue] of Object.entries(expected)) {
    for (const [value, want] of Object.entries(byValue)) {
      const got = counts.get(`${chunk}|${value}`) ?? 0
      if (got !== want) failures.push(`${label}：${chunk} 的 password:${value} 期望 ${want} 处，实得 ${got} 处`)
    }
  }
}

try {
  // ── 态 A：裸写属性（源码里去掉 :password="true" 的绑定）──
  const src = original.toString('utf8')
  const anchor = ':password="true" placeholder="登录口令"'
  const hits = src.split(anchor).length - 1
  if (hits !== 1) throw new Error(`探针失效：auth 页的锚点命中 ${hits} 处（要求恰好 1）`)
  writeFileSync(AUTH, src.replace(anchor, 'password placeholder="登录口令"'))
  const buildA = build()
  console.log(`〔构建 A：裸写 password〕exit=${buildA.exit}｜${buildA.tail.trim().slice(0, 120)}`)
  if (buildA.exit !== 0) throw new Error('构建 A 失败，拿不到产物 ⇒ 判定无效')
  report('态 A｜源码裸写 password', compiledShapes(), {
    [CHUNKS[0]]: { '""': 1, '!0': 0 },
    [CHUNKS[1]]: { '""': 0, '!0': 2 },
  })
  writeFileSync(AUTH, original)
  if (sha(AUTH) !== before) throw new Error('还原失败（态 A 之后），中止以免留下半个变异体')

  // ── 态 B：还原后的真实源码 ──
  const buildB = build()
  console.log(`\n〔构建 B：:password="true"〕exit=${buildB.exit}｜${buildB.tail.trim().slice(0, 120)}`)
  if (buildB.exit !== 0) throw new Error('构建 B 失败，拿不到产物 ⇒ 判定无效')
  // 登录 1 处 + 改密 2 处 = 3 处，全部必须是布尔 true
  report('态 B｜源码 :password="true"', compiledShapes(), {
    [CHUNKS[0]]: { '""': 0, '!0': 1 },
    [CHUNKS[1]]: { '""': 0, '!0': 2 },
  })

  // ── 顺手把"为什么 true 是唯一可信形状"的两条事实打出来 ──
  const wxs = readFileSync(join(MP, 'dist/utils.wxs'), 'utf8')
  const helper = /b: function \(a, b\) \{[\s\S]{0,80}?\}/.exec(wxs)?.[0] ?? '(没找到 xs.b，别据此下结论)'
  const tpl = [...readFileSync(join(MP, 'dist/base.wxml'), 'utf8').matchAll(/password="([^"]+)"/g)].map((m) => m[1])
  console.log(`\n〔运行时形状〕xs.b 兜底实现：${helper.replace(/\s+/g, ' ')}`)
  console.log(`〔运行时形状〕base.wxml 里 password 的绑定：${[...new Set(tpl)].join(' | ')}`)

  // ── 分包产物：新页必须真的存在，且 app.json 的 v2 分包点名它 ──
  const appJson = JSON.parse(readFileSync(join(MP, 'dist/app.json'), 'utf8'))
  const v2 = (appJson.subPackages ?? appJson.subpackages ?? []).find((p) => p.root === 'v2')
  const listed = v2?.pages ?? []
  console.log(`〔产物清单〕dist/app.json 的 v2 分包 ${listed.length} 页：${listed.join(', ')}`)
  if (!listed.includes('pages/security/index')) failures.push(`app.json 的 v2 分包里没有 pages/security/index（实得 ${listed.length} 页）`)
  const emitted = readdirSync(join(MP, 'dist/v2/pages/security'))
  console.log(`〔产物清单〕dist/v2/pages/security/ 实际文件：${emitted.join(', ')}`)
  for (const need of ['index.js', 'index.wxml', 'index.wxss', 'index.json']) {
    if (!emitted.includes(need)) failures.push(`新页产物缺 ${need}`)
  }
} finally {
  writeFileSync(AUTH, original)
  const now = sha(AUTH)
  const ok = now === before
  console.log(`\n[build] 还原 ${relative(REPO, AUTH)}：${ok ? 'sha256 一致' : '不一致 —— 立刻手工核对！'} ${before} / ${now}`)
  if (!ok) failures.push('auth/index.vue 未还原')
}

console.log(`\n[build] 判定项：态 A 字面量 + 态 B 字面量 + app.json 点名 + 四个产物文件｜未达期望 ${failures.length}`)
for (const f of failures) console.error(`[build] ✘ ${f}`)
process.exit(failures.length === 0 ? 0 : 1)
