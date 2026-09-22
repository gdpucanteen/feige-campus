// L7 复现探针：证明 check-contract-sync.mjs 把"空输入"当成"零结果"判绿。
// 对未修改的门禁跑，输出红证据。夹具 = 真实子树拷贝（不造入参，§4 判据 3/4）。

// 根 eslint flat config 的 Node 全局只声明给 scripts/**，本目录不在其中 ⇒ 显式声明。
/* global process */
/* eslint-disable no-console -- 探针/变异脚本的产出就是 console 里打印的分母与判定 */
import {
  cpSync,
  existsSync,
  mkdirSync,
  readFileSync,
  readdirSync,
  realpathSync,
  rmSync,
  symlinkSync,
  writeFileSync,
} from 'node:fs'
import { spawnSync } from 'node:child_process'
import { dirname, join, relative, sep } from 'node:path'
import { fileURLToPath } from 'node:url'
import os from 'node:os'

const HERE = dirname(fileURLToPath(import.meta.url))
const REPO = join(HERE, '..', '..')
const SCRIPT = join('scripts', 'v2', 'check-contract-sync.mjs')
const SUBTREES = [
  join('packages', 'api-contract', 'openapi.yaml'),
  join('packages', 'api-contract', 'package.json'),
  join('apps', 'admin', 'src', 'v2'),
  join('apps', 'mini-program', 'src', 'v2'),
  join('server-v2', 'feige-web', 'src', 'main', 'java'),
]
const YAML_MODULES = join('packages', 'api-contract', 'node_modules')
const WEB_JAVA = join('server-v2', 'feige-web', 'src', 'main', 'java')

function walk(dir, filter = () => true, out = []) {
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const full = join(dir, entry.name)
    if (entry.isDirectory()) walk(full, filter, out)
    else if (filter(full)) out.push(full)
  }
  return out
}

function buildFixture(caseDir) {
  if (existsSync(caseDir)) rmSync(caseDir, { recursive: true, force: true })
  mkdirSync(caseDir, { recursive: true })
  for (const rel of SUBTREES) cpSync(join(REPO, rel), join(caseDir, rel), { recursive: true })
  mkdirSync(dirname(join(caseDir, SCRIPT)), { recursive: true })
  cpSync(join(REPO, SCRIPT), join(caseDir, SCRIPT))
  linkYamlModules(caseDir)
}

/** 解析 yaml 依赖：优先 junction/symlink，退化为去引用拷贝（Linux runner 上走后者）。 */
function linkYamlModules(caseDir) {
  const link = join(caseDir, YAML_MODULES)
  const target = realpathSync(join(REPO, YAML_MODULES))
  mkdirSync(dirname(link), { recursive: true })
  try {
    symlinkSync(target, link, 'junction')
  } catch {
    cpSync(target, link, { dereference: true, recursive: true })
  }
}

function stripBackendMappings(caseDir) {
  const javaRoot = join(caseDir, WEB_JAVA)
  const files = walk(javaRoot, (f) => f.endsWith('.java'))
  let stripped = 0
  for (const file of files) {
    const src = readFileSync(file, 'utf8')
    const next = src.replace(/@(Get|Post|Put|Patch|Delete|Request)Mapping\b(\([^)]*\))?/g, '')
    if (next !== src) {
      writeFileSync(file, next)
      stripped += 1
    }
  }
  return { files: files.length, stripped }
}

function renameWebPackage(caseDir) {
  const from = join(caseDir, WEB_JAVA, 'com', 'feige', 'v2', 'web')
  const to = join(caseDir, WEB_JAVA, 'com', 'feige', 'v2', 'rest')
  if (!existsSync(from)) return { moved: false }
  cpSync(from, to, { recursive: true })
  rmSync(from, { recursive: true, force: true })
  return { moved: true }
}

function setConstant(caseDir, name, value) {
  const file = join(caseDir, SCRIPT)
  const src = readFileSync(file, 'utf8')
  const next = src.replace(new RegExp(`(const ${name} = )\\d+`), `$1${value}`)
  if (next === src) throw new Error(`夹具脚本里没改到常量 ${name} 的声明 ⇒ 这条样本是空操作，别拿它当结论`)
  writeFileSync(file, next)
  return { [name]: value }
}

/**
 * 相对现网值放宽 delta：样本的判别力不能钉死在某一天的读数上。
 * 棘轮被别的泳道合法归零之后，"把它改成 0"就成了空操作 —— 那正是必须当场报错、而不是静默复制上一条样本的情形。
 */
function loosenConstant(caseDir, name, delta) {
  const live = Number(new RegExp(`^const ${name} = (\\d+)`, 'm').exec(readFileSync(join(caseDir, SCRIPT), 'utf8'))?.[1])
  if (!Number.isFinite(live)) throw new Error(`读不到现网常量 ${name}，无法相对放宽`)
  return setConstant(caseDir, name, live + delta)
}

function runGate(caseDir, args = []) {
  const res = spawnSync(process.execPath, [SCRIPT, ...args], { cwd: caseDir, encoding: 'utf8' })
  const out = `${res.stdout ?? ''}${res.stderr ?? ''}`.replace(/\r\n/g, '\n')
  return { status: res.status, out, lines: out.split('\n').filter((l) => l.trim()).length }
}

const root = join(os.tmpdir(), 'fg-L7-vc160-probe')
if (existsSync(root)) rmSync(root, { recursive: true, force: true })

const cases = [
  { id: 'C0-pristine', note: '真实子树原样拷贝（夹具保真度自检）', mutate: () => ({}) },
  { id: 'C1-backend-unwired', note: '后端 @*Mapping 全部摘掉（Controller 回退为零）', mutate: stripBackendMappings },
  {
    id: 'C2-unwired-with-e-slack',
    note: '同 C1，但把 E 棘轮在现网值上再放宽 2（E 侧留有余量时，B 侧空输入照样必须 LOST）',
    mutate: (d) => {
      const m = stripBackendMappings(d)
      return Object.assign(m, loosenConstant(d, 'RESPONSE_DRIFT_MAXIMUM', 2))
    },
  },
  {
    id: 'C3-web-package-moved',
    note: '交付层包重命名 com.feige.v2.web → .rest（Controller 一个没动）',
    mutate: renameWebPackage,
  },
  {
    id: 'C4-web-package-deleted',
    note: '交付层目录被删，其它 Java 文件仍在（扫描根蒸发）',
    mutate: (d) => {
      rmSync(join(d, WEB_JAVA, 'com', 'feige', 'v2', 'web'), { recursive: true, force: true })
      return { deleted: true }
    },
  },
]

const report = []
for (const testCase of cases) {
  const dir = join(root, testCase.id)
  buildFixture(dir)
  const mutation = testCase.mutate(dir)
  const gate = runGate(dir)
  report.push({ id: testCase.id, note: testCase.note, mutation, exit: gate.status, output: gate.out })
  console.log(`\n########## ${testCase.id} :: ${testCase.note}`)
  console.log(`mutation: ${JSON.stringify(mutation)}`)
  console.log(`exit=${gate.status}`)
  console.log(gate.out.replace(/^/gm, '  | '))
}

writeFileSync(join(root, 'probe-report.json'), JSON.stringify(report, null, 2))
console.log(`\n[probe] 报告：${relative(process.cwd(), root)}${sep}probe-report.json`)
