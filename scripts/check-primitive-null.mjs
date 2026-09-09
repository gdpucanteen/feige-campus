/**
 * CI 门禁: 基本类型与 null 比较检查（security-gate.sh 规则 5 的实现）
 *
 * 背景: 原 bash 正则按 getter 名启发式匹配（getType()/getStatus()/getScore() 等），
 * 但本项目实体字段遵循 MyBatis-Plus 包装类型约定（Integer/Long/BigDecimal），
 * `entity.getType() != null` 是**有意义的判空**（防 Mass Assignment 清空列），
 * 曾把 AnnouncementServiceImpl 等 13 处合法代码全部误报（V3-R5/R14 门禁误报项）。
 * 逐条豁免不可维护，故做真正的类型解析：
 *   receiver 变量 → 文件内向前找声明（方法参数/局部变量/字段）→ 实体类字段声明
 *   → 仅当字段为基本类型（int/long/boolean...）时报错。
 * 解析失败的行跳过不报（宁漏勿误；真·基本类型与 null 比较是编译错误，
 * security-gate.sh 规则 10 的 mvn compile 兜底必拦）。
 *
 * 盲区与适用边界（V4-R3 T1.1 全量复算量化，宁漏勿误设计，本脚本是"启发式前置过滤"，
 * 与规则 10 的 mvn compile 编译兜底组合成完整防线，不单独承担正确性）:
 *   - server/ 907 个 .java 实测 getter-null 比较共 432 处，完整解析 328 处（76%），
 *     跳过约 24%（104 处），构成：
 *     · 同文件嵌套 DTO 类不在 classIndex（classIndex 按文件名索引顶层类，
 *       Controller 内嵌 DTO 约 60 处，feige-web 跳过率 58.7% 的主因）；
 *     · `var` 声明接收者不可解析（12 处，resolveReceiverType 只认 `Type var` 形态）；
 *     · 接收者声明找不到（跨文件/方法链中间变量等 20 处）；
 *     · 类内找不到字段（继承字段场景 7 处，如 e.getMessage() 实际来自 Throwable）。
 *   - 泛型类型（Map.Entry<K,V> 等）做接收者时同样解析不到（声明前瞻只认简单类型名）。
 *
 * fixture 回归测试（真阳性/假阴性固化，仅开发期手动运行，不在 security-gate 门禁内）:
 *   node scripts/__tests__/check-primitive-null.spec.mjs
 *
 * 用法: node scripts/check-primitive-null.mjs
 * 退出码: 0 = 通过, 1 = 发现基本类型与 null 比较
 */

import { readFileSync, readdirSync, statSync, existsSync } from 'fs'
import { join, dirname } from 'path'
import { pathToFileURL, fileURLToPath } from 'url'

const __dirname = dirname(fileURLToPath(import.meta.url))
const projectRoot = join(__dirname, '..')

const PRIMITIVES = new Set(['int', 'long', 'short', 'byte', 'char', 'boolean', 'float', 'double'])

/** receiver 形如 foo；getter 形如 getFoo（首字母大写） */
const GETTER_NULL = /([A-Za-z_$][\w$]*)\.\s*get([A-Z]\w*)\s*\(\)\s*(==|!=)\s*null/g
const escapeRe = (s) => s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')

/**
 * 扫描 rootDir 下全部 .java（递归，跳过 target/node_modules/.git），
 * 返回"基本类型字段与 null 比较"违规行数组（每条含 文件:行号 与解释）。
 * 导出供 scripts/__tests__/check-primitive-null.spec.mjs 复用。
 */
export function scanTree(rootDir) {
  const javaFiles = []
  const classIndex = new Map() // 简单类名 → 文件路径（重名时后者覆盖，误指向时解析不到字段只会跳过）

  function walk(dir) {
    if (!existsSync(dir)) return
    for (const entry of readdirSync(dir)) {
      const full = join(dir, entry)
      let stat
      try { stat = statSync(full) } catch { continue }
      if (stat.isDirectory()) {
        if (entry === 'target' || entry === 'node_modules' || entry === '.git') continue
        walk(full)
      } else if (entry.endsWith('.java')) {
        javaFiles.push(full)
        classIndex.set(entry.replace(/\.java$/, ''), full)
      }
    }
  }
  walk(rootDir)

  /**
   * 在 file 内从 lineIdx 向上找 receiver 的声明类型：
   * 匹配 `Type receiver[,)=;:]`（方法参数 / 局部变量 / 字段 / 增强 for 均可命中；
   * 前瞻含 ':' 才能覆盖 `for (Foo bar : list)` 声明，V4-R3-G3 修复——
   * 原字符集 [,)=;] 漏 ':' 导致增强 for 声明实际不可命中，与注释不符）。
   * 找不到返回 null（跳过该行）。
   */
  function resolveReceiverType(lines, lineIdx, receiver) {
    const declRe = new RegExp(`(?:^|[^\\w$])([A-Za-z_][A-Za-z0-9_]*)\\s+${escapeRe(receiver)}\\s*(?=[,)=;:])`)
    for (let i = lineIdx; i >= 0; i--) {
      const m = lines[i].match(declRe)
      if (m) return m[1]
    }
    return null
  }

  const violations = []

  for (const file of javaFiles) {
    let content
    try { content = readFileSync(file, 'utf-8') } catch { continue }
    if (!content.includes(' null')) continue
    // `this.getX() != null` 的 receiver 是所在类本身
    const selfClass = (content.match(/(?:class|interface|enum)\s+([A-Za-z0-9_]+)/) || [])[1] || null
    const lines = content.split('\n')
    lines.forEach((line, idx) => {
      GETTER_NULL.lastIndex = 0
      let m
      while ((m = GETTER_NULL.exec(line)) !== null) {
        const receiver = m[1]
        const prop = m[2]
        const field = prop.charAt(0).toLowerCase() + prop.slice(1)
        const typeName = receiver === 'this' ? selfClass : resolveReceiverType(lines, idx, receiver)
        if (!typeName) continue
        const classFile = classIndex.get(typeName)
        if (!classFile) continue
        let decl
        try { decl = readFileSync(classFile, 'utf-8') } catch { continue }
        const fieldRe = new RegExp(
          `(?:private|protected|public)\\s+(?:static\\s+)?(?:final\\s+)?([\\w.<>\\[\\],\\s]+?)\\s+${escapeRe(field)}\\s*[;=]`,
        )
        const fm = decl.match(fieldRe)
        if (!fm) continue
        const fieldType = fm[1].trim().split(/\s+/).pop()
        if (PRIMITIVES.has(fieldType)) {
          violations.push(
            `${file}:${idx + 1}: '${receiver}.get${m[2]}() ${m[3]} null' —— ${typeName}.${field} 是基本类型 ${fieldType}，与 null 比较恒真/恒假`,
          )
        }
      }
    })
  }

  return violations
}

function runCli() {
  const violations = scanTree(join(projectRoot, 'server'))
  if (violations.length > 0) {
    console.log(`\n❌ 发现 ${violations.length} 处基本类型与 null 比较（Java 基本类型不能为 null）:`)
    violations.forEach((v) => console.log(`  - ${v}`))
    process.exit(1)
  } else {
    console.log('  ✅ 无基本类型与 null 比较（包装类型判空属正常防御，不误报）')
    process.exit(0)
  }
}

// 仅直接执行时跑 CLI（被 fixture 测试 import 时无副作用）
if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  runCli()
}
