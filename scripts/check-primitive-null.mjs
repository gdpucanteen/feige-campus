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
 * 用法: node scripts/check-primitive-null.mjs
 * 退出码: 0 = 通过, 1 = 发现基本类型与 null 比较
 */

import { readFileSync, readdirSync, statSync, existsSync } from 'fs'
import { join, dirname } from 'path'
import { fileURLToPath } from 'url'

const __dirname = dirname(fileURLToPath(import.meta.url))
const projectRoot = join(__dirname, '..')
const serverDir = join(projectRoot, 'server')

const PRIMITIVES = new Set(['int', 'long', 'short', 'byte', 'char', 'boolean', 'float', 'double'])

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
walk(serverDir)

/** receiver 形如 foo；getter 形如 getFoo（首字母大写） */
const GETTER_NULL = /([A-Za-z_$][\w$]*)\.\s*get([A-Z]\w*)\s*\(\)\s*(==|!=)\s*null/g
const escapeRe = (s) => s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')

/**
 * 在 file 内从 lineIdx 向上找 receiver 的声明类型：
 * 匹配 `Type receiver[,)=;]`（方法参数 / 局部变量 / 字段 / 增强 for 均可命中）。
 * 找不到返回 null（跳过该行）。
 */
function resolveReceiverType(lines, lineIdx, receiver) {
  const declRe = new RegExp(`(?:^|[^\\w$])([A-Za-z_][A-Za-z0-9_]*)\\s+${escapeRe(receiver)}\\s*(?=[,)=;])`)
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

if (violations.length > 0) {
  console.log(`\n❌ 发现 ${violations.length} 处基本类型与 null 比较（Java 基本类型不能为 null）:`)
  violations.forEach((v) => console.log(`  - ${v}`))
  process.exit(1)
} else {
  console.log('  ✅ 无基本类型与 null 比较（包装类型判空属正常防御，不误报）')
  process.exit(0)
}
