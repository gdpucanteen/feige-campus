/**
 * 低代码契约一致性守护（第十轮，2026-10-25）。
 *
 * 模板/数据源是用户新建页面的起点，它们声明的路由与取数端点一旦与契约漂移：
 *   - 模板 pageMeta.route 与 route-registry 不一致 → 从模板新建的页面跳转/别名错位；
 *   - 数据源 provider.path 在 openapi 不存在 → 前端取数 404，发布后页面数据恒空（假闭环）。
 * 本测试把两处一致性机械钉死。
 */
import { readFileSync } from 'node:fs'
import { describe, expect, it } from 'vitest'
import { LOWCODE_PAGE_ROUTES } from '../src/lowcode/route-registry'
import { LOWCODE_TEMPLATES } from '../src/lowcode/templates'
import { LOWCODE_DATA_SOURCES } from '../src/lowcode/data-source-registry'

function openapiYaml(): string {
  return readFileSync(new URL('../openapi.yaml', import.meta.url), 'utf8')
}

describe('模板路由与注册表一致性', () => {
  it('每个模板声明的 h5 路由与 route-registry 完全一致', () => {
    const problems: string[] = []
    for (const template of LOWCODE_TEMPLATES) {
      const key = template.schema.pageKey
      const route = template.schema.pageMeta?.route
      const registration = LOWCODE_PAGE_ROUTES.find((r) => r.pageKey === key)
      if (!registration) {
        problems.push(`${key}: 模板引用了未登记 pageKey`)
        continue
      }
      if (route?.h5 !== registration.h5) {
        problems.push(`${key}: 模板 route.h5=${route?.h5} ≠ 注册表 h5=${registration.h5}`)
      }
      if (route?.miniProgram !== registration.miniProgram) {
        problems.push(`${key}: 模板 route.miniProgram=${route?.miniProgram} ≠ 注册表 miniProgram=${registration.miniProgram}`)
      }
    }
    expect(problems, '模板声明的路由必须与注册表一致（发布后跳转/别名不漂移）').toEqual([])
  })
})

describe('数据源端点与 openapi 契约存在性', () => {
  it('每个数据源声明的 GET 端点都在 openapi.yaml 中存在', () => {
    const yaml = openapiYaml()
    const problems: string[] = []
    for (const source of LOWCODE_DATA_SOURCES) {
      const path = source.provider.path
      if (source.provider.method !== 'get') {
        problems.push(`${source.sourceId}: 非 GET 方法不受支持（${source.provider.method}）`)
        continue
      }
      // 契约路径模板是 {param} 形态；数据源同用 {activityId} 形态 → 直接匹配 openapi 行首
      if (!yaml.includes(`\n  ${path}:`)) {
        problems.push(`${source.sourceId}: GET ${path} 在 openapi.yaml 中不存在（前端取数会 404）`)
      }
    }
    expect(problems, '数据源端点必须真实存在于 openapi 契约').toEqual([])
  })

  it('路径占位符都能被 contextParams 替换（替换不到会留下字面 {x} 致 404）', () => {
    const problems: string[] = []
    for (const source of LOWCODE_DATA_SOURCES) {
      const placeholders = [...source.provider.path.matchAll(/\{([^}]+)\}/g)].map((m) => m[1])
      const substitutable = new Set((source.contextParams ?? []).map((c) => c.pathParam ?? c.key))
      for (const placeholder of placeholders) {
        if (!substitutable.has(placeholder)) {
          problems.push(`${source.sourceId}: 路径占位符 {${placeholder}} 无对应 contextParams（pathParam ?? key）可替换`)
        }
      }
    }
    expect(problems, '路径占位符必须可替换（防字面 {x} 残留在 URL 中）').toEqual([])
  })
})
