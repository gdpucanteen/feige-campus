/**
 * 样式键 TS⇄Java 对账（2026-11-12）。
 *
 * `style-spec.ts` 决定编辑器能配哪些样式键，`LowcodeSchemaPrecheck.STYLE_FIELDS`
 * 决定发布时服务端接受哪些。两份表漂移不会编译报错：TS 多一个键 → 编辑器能配、
 * 发布 400 "未知字段"；Java 多一个键 → 服务端放行、端上渲染器不认。
 *
 * 本次真实发布就是被 `marginTop` 挡下的（模板自己用了 style-spec 已登记的键）。
 */
import { readFileSync } from 'node:fs'
import { describe, expect, it } from 'vitest'
import { LOWCODE_STYLE_KEYS } from '../src/lowcode/style-spec'

function parseJavaStyleFields(): string[] {
  const source = readFileSync(
    new URL('../../../server-v2/feige-platform/src/main/java/com/feige/v2/platform/lowcode/LowcodeSchemaPrecheck.java', import.meta.url),
    'utf8',
  )
  const start = source.indexOf('Set<String> STYLE_FIELDS = Set.of(')
  if (start === -1) throw new Error('Java STYLE_FIELDS 未找到')
  const end = source.indexOf(');', start)
  if (end === -1) throw new Error('Java STYLE_FIELDS 结束符未找到')
  return [...source.slice(start, end).matchAll(/"([^"]+)"/g)]
    .map((match) => match[1])
    .filter((token) => /^[a-zA-Z]+$/.test(token))
}

describe('TS style-spec ⇄ Java LowcodeSchemaPrecheck STYLE_FIELDS', () => {
  it('两份样式键清单逐条一致', () => {
    const java = parseJavaStyleFields()
    expect(java.length, 'Java 样式键解析结果过少，可能是正则失效').toBeGreaterThanOrEqual(30)
    expect(new Set(java).size, 'Java 样式键存在重复').toBe(java.length)

    const problems: string[] = []
    const javaSet = new Set(java)
    for (const key of LOWCODE_STYLE_KEYS) {
      if (!javaSet.has(key)) problems.push(`TS 登记 ${key}，Java 预检缺失`)
    }
    const tsSet = new Set(LOWCODE_STYLE_KEYS)
    for (const key of java) {
      if (!tsSet.has(key)) problems.push(`Java 多登记 ${key}，TS 样式表没有`)
    }
    expect(problems, problems.join('\n')).toEqual([])
  })
})
