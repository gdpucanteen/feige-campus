/**
 * 低代码渲染引擎纯函数测试（阶段二）。
 * 双端一致性契约在此以纯函数断言：同一输入（node + theme）必须产出同一归一结果。
 */
import { describe, expect, it } from 'vitest'
import type { components } from '@api-schema'
import { LOWCODE_COMPONENTS } from '../../../../../../../packages/api-contract/src/lowcode/component-registry'
import { computeNodeView, IMPLEMENTED_COMPONENT_TYPES } from '../node-view'
import { normalizeLowcodeStyle } from '../normalize-style'
import { resolveTokenValue } from '../tokens'

type LowcodeComponentNode = components['schemas']['LowcodeComponentNode']

function nodeOf(plain: Record<string, unknown>): LowcodeComponentNode {
  return plain as unknown as LowcodeComponentNode
}

describe('resolveTokenValue', () => {
  it('非 token 引用原样返回', () => {
    expect(resolveTokenValue('#ff0000', {})).toEqual({ value: '#ff0000' })
  })

  it('token 命中返回主题值，未命中产出 issue', () => {
    expect(resolveTokenValue('token:primary', { primary: '#1677ff' })).toEqual({ value: '#1677ff' })
    expect(resolveTokenValue('token:missing', { primary: '#1677ff' }).issue).toContain('missing')
  })
})

describe('normalizeLowcodeStyle', () => {
  it('数字归一为 rpx，percent 长度换算为 %', () => {
    const { style, issues } = normalizeLowcodeStyle(
      { width: '100%', height: 360, padding: { value: 12, unit: 'rpx' }, margin: { value: 50, unit: 'percent' } } as never,
      undefined,
    )
    expect(issues).toEqual([])
    expect(style).toMatchObject({ width: '100%', height: 'calc(360 * var(--feige-rpx))', padding: 'calc(12 * var(--feige-rpx))', margin: '50%' })
  })

  it('token 颜色经主题表解析', () => {
    const { style, issues } = normalizeLowcodeStyle({ color: 'token:primary' } as never, { primary: '#1677ff' })
    expect(issues).toEqual([])
    expect(style.color).toBe('#1677ff')
  })

  it('未定义 token 丢弃属性并产出 issue（失败可见）', () => {
    const { style, issues } = normalizeLowcodeStyle({ color: 'token:missing', fontSize: 28 } as never, {})
    expect(style.color).toBeUndefined()
    // 字号跟随全局字体缩放（与组件内 calc(...) 同源），防止端上双字号混排
    expect(style['font-size']).toBe('calc(28 * var(--feige-rpx) * var(--feige-font-scale, 1))')
    expect(issues).toHaveLength(1)
    expect(issues[0]).toContain('missing')
  })

  it('borderWidth + borderColor 组合为 border 简写；缺 borderColor 产出 issue', () => {
    const ok = normalizeLowcodeStyle({ borderWidth: 2, borderColor: '#dddddd' } as never, undefined)
    expect(ok.style.border).toBe('calc(2 * var(--feige-rpx)) solid #dddddd')

    const bad = normalizeLowcodeStyle({ borderWidth: 2 } as never, undefined)
    expect(bad.style.border).toBeUndefined()
    expect(bad.issues[0]).toContain('borderColor')
  })

  it('opacity/overflow/fontWeight 等直传', () => {
    const { style } = normalizeLowcodeStyle(
      { opacity: 0.8, overflow: 'hidden', fontWeight: 'bold', textAlign: 'center', borderRadius: 16 } as never,
      undefined,
    )
    expect(style).toMatchObject({
      opacity: '0.8', overflow: 'hidden', 'font-weight': 'bold', 'text-align': 'center', 'border-radius': 'calc(16 * var(--feige-rpx))',
    })
  })

  it('3.2 自由坐标：left/top 归一并自动注入 position:absolute（仅 left 也注入）', () => {
    const both = normalizeLowcodeStyle({ left: '120px', top: 88 } as never, undefined)
    expect(both.style).toMatchObject({ left: '120px', top: 'calc(88 * var(--feige-rpx))', position: 'absolute' })
    expect(both.issues).toEqual([])

    const onlyLeft = normalizeLowcodeStyle({ left: 24 } as never, undefined)
    expect(onlyLeft.style).toMatchObject({ left: 'calc(24 * var(--feige-rpx))', position: 'absolute' })

    const none = normalizeLowcodeStyle({ width: 100 } as never, undefined)
    expect(none.style.position).toBeUndefined()
  })
})

describe('computeNodeView', () => {
  it('已实现组件返回 ok 且携带 manifest 与归一样式', () => {
    const view = computeNodeView(
      nodeOf({ id: 't1', componentType: 'text', componentVersion: '1.0.0', props: { content: 'hi' }, style: { height: 100 } }),
      undefined,
    )
    expect(view.status).toBe('ok')
    expect(view.manifest?.componentType).toBe('text')
    expect(view.style.height).toBe('calc(100 * var(--feige-rpx))')
    expect(IMPLEMENTED_COMPONENT_TYPES.has('text')).toBe(true)
  })

  it('未登记类型 → unknown-type', () => {
    expect(computeNodeView(nodeOf({ id: 'x', componentType: 'image-banner', componentVersion: '1.0.0' }), undefined).status).toBe('unknown-type')
  })

  it('版本不兼容 → version-incompatible', () => {
    expect(computeNodeView(nodeOf({ id: 'x', componentType: 'text', componentVersion: '2.0.0' }), undefined).status).toBe('version-incompatible')
  })

  it('props 违反 manifest → invalid-props 并给出字段级 issue', () => {
    const view = computeNodeView(nodeOf({ id: 'x', componentType: 'button', componentVersion: '1.0.0', props: { size: 'medium' } }), undefined)
    expect(view.status).toBe('invalid-props')
    expect(view.propsIssues[0].path).toBe('props.label')
  })

  it('首期已登记组件均可进入运行时映射', () => {
    const view = computeNodeView(
      nodeOf({ id: 'x', componentType: 'rich-text', componentVersion: '1.0.0', props: { markdown: '# 标题' } }),
      undefined,
    )
    expect(view.status).toBe('ok')
    expect(IMPLEMENTED_COMPONENT_TYPES.has('rich-text')).toBe(true)
    for (const type of ['swiper-banner', 'data-list', 'data-card', 'activity-countdown', 'signup-entry', 'product-info', 'product-gallery', 'product-purchase-entry', 'login-gate']) {
      expect(IMPLEMENTED_COMPONENT_TYPES.has(type)).toBe(true)
    }
  })

  it('非 button 组件把 tap 事件提升到 root；button 不提升', () => {
    const image = computeNodeView(
      nodeOf({ id: 'i1', componentType: 'image', componentVersion: '1.0.0', props: { asset: { assetId: 'a1' } }, events: [{ event: 'tap', actionId: 'go' }] }),
      undefined,
    )
    expect(image.rootTapActionId).toBe('go')

    const button = computeNodeView(
      nodeOf({ id: 'b1', componentType: 'button', componentVersion: '1.0.0', props: { label: '点我' }, events: [{ event: 'tap', actionId: 'act' }] }),
      undefined,
    )
    expect(button.rootTapActionId).toBeUndefined()
  })
  it('every registered component has an explicit runtime mapping', () => {
    for (const manifest of LOWCODE_COMPONENTS) {
      expect(IMPLEMENTED_COMPONENT_TYPES.has(manifest.componentType)).toBe(true)
    }
  })

  it('address-picker 节点通过校验，字号跟随全局缩放，边距透传', () => {
    const view = computeNodeView(
      nodeOf({
        id: 'addr1',
        componentType: 'address-picker',
        componentVersion: '1.0.0',
        props: {
          label: '取件地址',
          placeholder: '请选择取件地址',
          options: [{ value: '宿舍A', label: '宿舍A' }],
          value: '宿舍A',
        },
        style: { fontSize: 26, width: '100%', margin: { value: 16, unit: 'rpx' } },
      }),
      { border: '#dddddd' },
    )
    expect(view.status).toBe('ok')
    expect(view.manifest?.componentType).toBe('address-picker')
    expect(view.style['font-size']).toBe('calc(26 * var(--feige-rpx) * var(--feige-font-scale, 1))')
    expect(view.style.width).toBe('100%')
    expect(view.style.margin).toBe('calc(16 * var(--feige-rpx))')
    expect(IMPLEMENTED_COMPONENT_TYPES.has('address-picker')).toBe(true)
  })

  it('address-picker 缺 options 优雅降级：状态 ok、无 props issue', () => {
    const view = computeNodeView(
      nodeOf({ id: 'addr2', componentType: 'address-picker', componentVersion: '1.0.0', props: { label: '取件地址' } }),
      undefined,
    )
    expect(view.status).toBe('ok')
    expect(view.propsIssues).toEqual([])
    expect(view.style).toEqual({})
  })

})
