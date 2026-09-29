/**
 * 低代码编辑器面板派生测试（阶段三）——面板必须完全由注册表驱动。
 */
import { describe, expect, it } from 'vitest'
import {
  componentPanelGroups,
  defaultPropsFor,
  propFieldDescriptors,
  styleFieldKeys,
} from './panel'
import { LOWCODE_COMPONENTS, resolveComponent } from '../../../../../../packages/api-contract/src/lowcode/component-registry'

function manifestOf(componentType: string) {
  const resolution = resolveComponent(componentType)
  if (resolution.status !== 'ok') throw new Error(`未登记组件 ${componentType}`)
  return resolution.manifest
}

describe('componentPanelGroups', () => {
  it('四个分组与注册表分层一致，受控组件带标注', () => {
    const groups = componentPanelGroups()
    expect(groups.map((g) => g.category)).toEqual(['basic', 'layout', 'data', 'business'])
    const counts = Object.fromEntries(groups.map((g) => [g.category, g.items.length]))
    expect(counts).toEqual({ basic: 9, layout: 7, data: 6, business: 8 })
    const business = groups.find((g) => g.category === 'business')!
    expect(business.items.every((i) => i.orchestration === 'controlled')).toBe(true)
  })

  it('目标端过滤：只要一端支持即出现在面板（发布前再按端阻断/降级）', () => {
    const groups = componentPanelGroups(['mini-program'])
    const total = groups.reduce((sum, g) => sum + g.items.length, 0)
    expect(total).toBe(LOWCODE_COMPONENTS.filter((m) => m.supportedTargets.includes('mini-program')).length)
  })
})

describe('propFieldDescriptors / defaultPropsFor', () => {
  it('文本组件：content 必填且带长度约束', () => {
    const fields = propFieldDescriptors(manifestOf('text'))
    const content = fields.find((f) => f.key === 'content')
    expect(content?.required).toBe(true)
    expect(content?.minLength).toBe(1)
  })

  it('按钮组件：枚举字段派生为下拉', () => {
    const fields = propFieldDescriptors(manifestOf('button'))
    const tone = fields.find((f) => f.key === 'tone')
    expect(tone?.enumValues).toEqual(['primary', 'secondary', 'ghost', 'danger'])
    const label = fields.find((f) => f.key === 'label')
    expect(label?.required).toBe(true)
  })

  it('默认 props 只含必填项骨架（空字符串触发校验面板引导补齐）', () => {
    expect(defaultPropsFor(manifestOf('button'))).toEqual({ label: '' })
    expect(defaultPropsFor(manifestOf('divider'))).toEqual({})
  })

  it('样式白名单派生：icon 只有 color/margin/opacity', () => {
    expect(styleFieldKeys(manifestOf('icon')).sort()).toEqual(['color', 'margin', 'opacity'])
  })
})
