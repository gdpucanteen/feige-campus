/**
 * 低代码编辑器面板派生测试（阶段三）——面板必须完全由注册表驱动。
 */
import { describe, expect, it } from 'vitest'
import {
  componentPanelGroups,
  defaultPropsFor,
  propFieldDescriptors,
  searchPanelItems,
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
    expect(counts).toEqual({ basic: 8, layout: 8, data: 6, business: 8 })
    const business = groups.find((g) => g.category === 'business')!
    expect(business.items.every((i) => i.orchestration === 'controlled')).toBe(true)
  })

  it('目标端过滤：只要一端支持即出现在面板（发布前再按端阻断/降级）', () => {
    const groups = componentPanelGroups(['mini-program'])
    const total = groups.reduce((sum, g) => sum + g.items.length, 0)
    expect(total).toBe(LOWCODE_COMPONENTS.filter((m) => m.supportedTargets.includes('mini-program')).length)
  })
})

describe('searchPanelItems（P0 组件检索）', () => {
  const groups = componentPanelGroups()

  it('空关键词原样返回全量分组', () => {
    expect(searchPanelItems(groups, '')).toEqual(groups)
    expect(searchPanelItems(groups, '   ')).toEqual(groups)
  })

  it('按显示名中文匹配（如"轮播"命中 swiper-banner）', () => {
    const hit = searchPanelItems(groups, '轮播')
    expect(hit).toHaveLength(1)
    expect(hit[0]!.items.map((i) => i.componentType)).toContain('swiper-banner')
  })

  it('按类型 key 英文大小写不敏感匹配（如 DATA 命中 data-list）', () => {
    const flattened = searchPanelItems(groups, 'data-list').flatMap((g) => g.items)
    expect(flattened.map((i) => i.componentType)).toContain('data-list')
  })

  it('按类目中文标签匹配整组（如"布局"命中 layout 全组）', () => {
    const hit = searchPanelItems(groups, '布局')
    expect(hit).toHaveLength(1)
    expect(hit[0]!.category).toBe('layout')
  })

  it('无命中返回空数组（不保留空分组）', () => {
    expect(searchPanelItems(groups, '不存在的组件')).toEqual([])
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

  it('样式白名单派生：icon = 视觉四项 + left/top（自由定位是全组件通用能力）', () => {
    expect(styleFieldKeys(manifestOf('icon')).sort()).toEqual(['color', 'left', 'margin', 'opacity', 'top'])
  })

  it('字段描述透出：manifest 注记的 description 进入描述符（属性面板悬浮提示）', () => {
    const fields = propFieldDescriptors(manifestOf('text'))
    expect(fields.find((f) => f.key === 'content')?.description).toContain('2000')
    expect(fields.find((f) => f.key === 'ellipsis')?.description).toBeTruthy()
  })

  it('数组字段结构化描述：扁平标量 itemSchema 透出 itemProperties，looseObj 回退 JSON', () => {
    const tabsItems = propFieldDescriptors(manifestOf('tabs')).find((f) => f.key === 'items')
    expect(tabsItems?.description).toBeTruthy()
    expect(tabsItems?.itemProperties?.map((p) => p.key).sort()).toEqual(['key', 'label'])
    // obj(properties, maxProperties) 的条目 schema 不带 required 列表，约束走 minLength
    expect(tabsItems?.itemProperties?.every((p) => !p.required)).toBe(true)
    expect(tabsItems?.itemProperties?.every((p) => p.minLength === 1)).toBe(true)
    expect(tabsItems?.itemMaxItems).toBe(6)
    // 条目级描述也透出（结构化编辑器 cell 悬浮提示）
    expect(tabsItems?.itemProperties?.find((p) => p.key === 'label')?.description).toBeTruthy()

    const dataListItems = propFieldDescriptors(manifestOf('data-list')).find((f) => f.key === 'items')
    expect(dataListItems?.itemProperties).toBeUndefined()
    expect(dataListItems?.description).toBeTruthy()
  })
})
