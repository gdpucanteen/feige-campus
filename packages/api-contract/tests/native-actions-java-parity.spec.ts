/**
 * 原生业务动作 TS⇄Java 双向对账（2026-11-12）。
 *
 * `native-actions.ts` 决定编辑器/动作执行器能配哪些参数，
 * `LowcodeSchemaPrecheck.NATIVE_ACTIONS` 决定发布时服务端是否接受。
 * 两份表漂移不会编译报错：TS 多一个键 → 端上能配、发布被拒；
 * Java 多一个键 → 服务端放行、端上执行器又拒绝。这里按 key + allowedParams 钉死。
 */
import { readFileSync } from 'node:fs'
import { describe, expect, it } from 'vitest'
import { LOWCODE_NATIVE_ACTIONS } from '../src/lowcode/native-actions'

interface JavaNativeAction {
  key: string
  allowedParams: string[]
}

function parseJavaNativeActions(): JavaNativeAction[] {
  const source = readFileSync(
    new URL('../../../server-v2/feige-platform/src/main/java/com/feige/v2/platform/lowcode/LowcodeSchemaPrecheck.java', import.meta.url),
    'utf8',
  )
  const start = source.indexOf('Map<String, Set<String>> NATIVE_ACTIONS = Map.of(')
  const end = source.indexOf('private static final java.util.Set<String> CHILD_BEARING_TYPES', start)
  if (start === -1 || end === -1) throw new Error('Java NATIVE_ACTIONS 区块未找到')
  const block = source.slice(start, end)
  const entry = /^\s*"([^"]+)",\s*Set\.of\(([^)]*)\)\s*(?:,|\);)?\s*$/gm
  const actions: JavaNativeAction[] = []
  for (const match of block.matchAll(entry)) {
    actions.push({
      key: match[1],
      allowedParams: [...match[2].matchAll(/"([^"]*)"/g)].map((m) => m[1]).sort(),
    })
  }
  return actions
}

describe('TS native-actions ⇄ Java LowcodeSchemaPrecheck NATIVE_ACTIONS', () => {
  it('两份表逐条一致（key / allowedParams）', () => {
    const java = parseJavaNativeActions()
    expect(java.length, 'Java 原生动作表解析结果过少，可能是正则失效').toBeGreaterThanOrEqual(8)
    expect(new Set(java.map((action) => action.key)).size, 'Java 原生动作表存在重复 key').toBe(java.length)

    const ts = new Map(
      LOWCODE_NATIVE_ACTIONS.map((action) => [action.key, [...action.allowedParams].sort()]),
    )
    const problems: string[] = []

    for (const action of java) {
      const left = ts.get(action.key)
      if (!left) {
        problems.push(`Java 多登记 ${action.key}（TS 原生动作表没有）`)
        continue
      }
      if (left.join(',') !== action.allowedParams.join(',')) {
        problems.push(
          `${action.key}: allowedParams TS=[${left.join(', ')}] ≠ Java=[${action.allowedParams.join(', ')}]`,
        )
      }
      ts.delete(action.key)
    }
    for (const key of ts.keys()) problems.push(`TS 登记 ${key}，Java 原生动作表缺失`)

    expect(problems, problems.join('\n')).toEqual([])
  })
})
