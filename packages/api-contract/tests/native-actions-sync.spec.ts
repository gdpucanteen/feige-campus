/**
 * 原生动作注册表跨端同步守卫。
 *
 * 低代码发布预检有 Java（LowcodeSchemaPrecheck）与 TS（native-actions/page-schema-v3）两份白名单：
 * 只改一侧会造成「编辑器能配、发布被拒」或「发布通过、运行时拒绝」的静默分叉。
 * 这里直接读 Java 源码解析注册表，逐条比对 key 与参数白名单（与 contract.spec 读 ErrorCode.java 同法）。
 */
import { readFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { describe, expect, it } from 'vitest'
import { LOWCODE_NATIVE_ACTIONS } from '../src/lowcode/native-actions'
import { ACTION_TYPES } from '../src/lowcode/page-schema-v3'

const HERE = dirname(fileURLToPath(import.meta.url))
const PRECHECK_JAVA = join(
  HERE, '..', '..', '..',
  'server-v2', 'feige-platform', 'src', 'main', 'java',
  'com', 'feige', 'v2', 'platform', 'lowcode', 'LowcodeSchemaPrecheck.java',
)
const source = readFileSync(PRECHECK_JAVA, 'utf8')

function javaNativeActions(): Map<string, string[]> {
  const anchor = source.indexOf('NATIVE_ACTIONS = Map.of(')
  expect(anchor, 'Java 预检缺少 NATIVE_ACTIONS 注册表').toBeGreaterThan(-1)
  const end = source.indexOf(');', anchor)
  const block = source.slice(anchor, end)
  const entries = [...block.matchAll(/"([^"]+)",\s*Set\.of\(([^)]*)\)/g)]
  return new Map(entries.map((entry) => [
    entry[1],
    [...entry[2].matchAll(/"([^"]+)"/g)].map((param) => param[1]).sort(),
  ]))
}

describe('原生动作注册表跨端同步', () => {
  it('Java 预检与 TS 注册表的动作 key 集完全一致', () => {
    const java = javaNativeActions()
    expect([...java.keys()].sort()).toEqual(LOWCODE_NATIVE_ACTIONS.map((action) => action.key).sort())
  })

  it('每个动作的参数白名单逐条一致（多一个会误拒，少一个会放行越权参数）', () => {
    const java = javaNativeActions()
    for (const action of LOWCODE_NATIVE_ACTIONS) {
      expect(java.get(action.key), action.key).toEqual([...action.allowedParams].sort())
    }
  })

  it('Java 预检的 ACTION_TYPES 覆盖契约全部动作类型（form-submit 曾因漏登记整类被误杀）', () => {
    const anchor = source.indexOf('ACTION_TYPES = Set.of(')
    expect(anchor).toBeGreaterThan(-1)
    const line = source.slice(anchor, source.indexOf(');', anchor))
    for (const type of ACTION_TYPES) {
      expect(line, type).toContain(`"${type}"`)
    }
  })
})
