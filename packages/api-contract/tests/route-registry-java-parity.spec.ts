/**
 * TS 注册表 ⇄ Java 服务端预检表 双向对账（2026-11-12）。
 *
 * `packages/api-contract/src/lowcode/route-registry.ts` 是编辑器/动作执行器的白名单，
 * `LowcodeSchemaPrecheck.java` 的 `PAGE_ROUTES` 是发布时最后一次校验用的**另一份硬编码表**。
 * 两份表任何一处不一致，都会造成两类静默故障：
 *   - Java 少登记 pageKey → 后台选得到、草稿能存，发布时判"pageKey 未注册"；
 *   - Java 白名单多/少参数 → 端上校验通过、服务端发布被拒（或反之）。
 * 这里按 key、h5、miniProgram、allowedParams 四项逐条比较，任何漂移直接判红。
 */
import { readFileSync } from 'node:fs'
import { describe, expect, it } from 'vitest'
import { LOWCODE_PAGE_ROUTES } from '../src/lowcode/route-registry'

interface JavaRoute {
  pageKey: string
  h5: string | null
  miniProgram: string
  allowedParams: string[]
}

function parseJavaRoutes(): JavaRoute[] {
  const source = readFileSync(
    new URL('../../../server-v2/feige-platform/src/main/java/com/feige/v2/platform/lowcode/LowcodeSchemaPrecheck.java', import.meta.url),
    'utf8',
  )
  const start = source.indexOf('Map<String, PageRoute> PAGE_ROUTES = Map.ofEntries(')
  const end = source.indexOf('Map<String, Set<String>> DATA_FIELDS', start)
  if (start === -1 || end === -1) throw new Error('Java PAGE_ROUTES 区块未找到')
  const block = source.slice(start, end)
  const entry = /Map\.entry\("([^"]+)", new PageRoute\((null|"[^"]*"), "([^"]*)", (Set\.of\([^)]*)\)\)/g
  const routes: JavaRoute[] = []
  for (const match of block.matchAll(entry)) {
    const h5Raw = match[2]
    const paramsRaw = match[4]
    routes.push({
      pageKey: match[1],
      h5: h5Raw === 'null' ? null : h5Raw.slice(1, -1),
      miniProgram: match[3],
      allowedParams: [...paramsRaw.matchAll(/"([^"]*)"/g)].map((m) => m[1]).sort(),
    })
  }
  return routes
}

describe('TS route-registry ⇄ Java LowcodeSchemaPrecheck PAGE_ROUTES', () => {
  it('两份表逐条一致（key / h5 / miniProgram / allowedParams）', () => {
    const java = parseJavaRoutes()
    expect(java.length, 'Java 表解析结果过少，可能是正则失效').toBeGreaterThan(60)
    expect(new Set(java.map((r) => r.pageKey)).size, 'Java 表存在重复 pageKey').toBe(java.length)

    const ts = new Map(
      LOWCODE_PAGE_ROUTES.map((route) => [
        route.pageKey,
        {
          h5: route.h5 ?? null,
          miniProgram: route.miniProgram ?? null,
          allowedParams: [...(route.allowedParams ?? [])].sort(),
        },
      ]),
    )
    const problems: string[] = []

    for (const route of java) {
      const left = ts.get(route.pageKey)
      if (!left) {
        problems.push(`Java 多登记 ${route.pageKey}（TS 注册表没有）`)
        continue
      }
      if (left.h5 !== route.h5) problems.push(`${route.pageKey}: h5 TS=${left.h5} ≠ Java=${route.h5}`)
      if (left.miniProgram !== route.miniProgram) {
        problems.push(`${route.pageKey}: miniProgram TS=${left.miniProgram} ≠ Java=${route.miniProgram}`)
      }
      if (left.allowedParams.join(',') !== route.allowedParams.join(',')) {
        problems.push(
          `${route.pageKey}: allowedParams TS=[${left.allowedParams.join(', ')}] ≠ Java=[${route.allowedParams.join(', ')}]`,
        )
      }
      ts.delete(route.pageKey)
    }
    for (const pageKey of ts.keys()) problems.push(`TS 注册 ${pageKey}，Java 预检表缺失`)

    expect(problems, problems.join('\n')).toEqual([])
  })
})
