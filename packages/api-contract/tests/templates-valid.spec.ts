/**
 * 模板 schema 全量校验闭环（第十二轮，2026-10-25）。
 *
 * 用户从模板新建页面的那一刻，模板就是页面的起点——模板若带病（结构非法、样式越界、
 * 组件未注册、数据源绑定悬空、事件引用不存在的 actionId），新建出来的页面就是带病发布。
 * 本测试钉死两件事：
 *   1. 9 个模板全部通过 validateLowcodeTemplates（Page Schema v3 + 注册表交叉 + 数据源绑定
 *      + 路由登记四合一校验，0 issues）——从模板新建必须立即合法；
 *   2. 每个模板事件引用的 actionId 必须存在（validateLowcodeTemplates 不含事件引用检查，
 *      此为本测试独有补充——事件引用悬空 = 点击按钮没反应）。
 */
import { describe, expect, it } from 'vitest'
import { LOWCODE_TEMPLATES, validateLowcodeTemplates } from '../src/lowcode/templates'

describe('模板 schema 全量校验（从模板新建必须立即合法）', () => {
  it('每个模板都通过四合一校验（schema + 注册表 + 数据源 + 路由，0 issues）', () => {
    const report = validateLowcodeTemplates()
    const problems: string[] = []
    for (const [templateKey, issues] of Object.entries(report)) {
      if (issues.length > 0) {
        problems.push(`[${templateKey}] ${issues.map((i) => `${i.code}@${i.path}: ${i.message}`).join(' | ')}`)
      }
    }
    expect(problems, '以下模板未通过校验（带病出厂）').toEqual([])
  })

  it('每个模板的事件 actionId 都引用已定义的 action（点击不悬空）', () => {
    const problems: string[] = []
    for (const template of LOWCODE_TEMPLATES) {
      const schema = template.schema as unknown as {
        actions?: { id?: string }[]
        regions?: { nodes?: unknown[] }[]
      }
      const actionIds = new Set(schema.actions?.map((a) => a.id) ?? [])
      const walk = (nodes: unknown[] | undefined): void => {
        for (const node of nodes ?? []) {
          const n = node as { events?: { event?: string; actionId?: string }[]; nodes?: unknown[]; componentType?: string }
          for (const e of n.events ?? []) {
            if (e.actionId !== undefined && !actionIds.has(e.actionId)) {
              problems.push(`[${template.templateKey}] ${n.componentType ?? '?'}.${e.event} 引用未定义 action ${e.actionId}`)
            }
          }
          walk(n.nodes)
        }
      }
      walk(schema.regions?.flatMap((r) => r.nodes ?? []))
    }
    expect(problems, '模板事件引用了不存在的动作').toEqual([])
  })
})
