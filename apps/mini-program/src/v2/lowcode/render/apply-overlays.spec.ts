/**
 * 数据绑定 overlay 注入用例（**任意深度**）。
 *
 * 为什么钉这条：契约对绑定目标只要求"本页存在的节点 id"（存在性，不限顶层），3.1 起容器可带
 * `nodes` 子节点；而上一版实现只按 `region.nodes` 顶层 map overlay ⇒ 容器内被绑定的节点
 * 渲染时拿不到数据（既不报错也不显示，静默）。同时钉住三条**不可退化**的语义：
 * fail-open（无数据不判显隐）、visibleWhen 连子树剔除、无变化保留引用身份。
 */
import { describe, expect, it } from 'vitest'
import type { components } from '@api-schema'
import { applyOverlayToNode, applyOverlaysToNodes, type OverlayMap } from './apply-overlays'

type LowcodeComponentNode = components['schemas']['LowcodeComponentNode']

const node = (over: Partial<LowcodeComponentNode> & { id: string }): LowcodeComponentNode => ({
  componentType: 'text',
  componentVersion: '1.0.0',
  props: {},
  visibleWhen: null,
  ...over,
})

const childrenOf = (n: LowcodeComponentNode): LowcodeComponentNode[] => n.nodes ?? []

const overlaysOf = (entries: Record<string, Record<string, unknown>>): OverlayMap =>
  new Map(Object.entries(entries))

describe('applyOverlaysToNodes · 任意深度注入', () => {
  it('顶层节点：有 overlay 合并 props，无 overlay 原引用不变', () => {
    const banner = node({ id: 'hero-banner', props: { alt: '校园活动' } })
    const other = node({ id: 'home-title', props: { content: '标题' } })
    const out = applyOverlaysToNodes([banner, other], overlaysOf({ 'hero-banner': { items: [1, 2] } }))

    expect(out[0]!.props).toEqual({ alt: '校园活动', items: [1, 2] })
    // 无 overlay ⇒ 保留原引用（编辑器 shell 的 diff/key 依赖身份稳定）
    expect(out[1]).toBe(other)
  })

  it('容器内的嵌套节点同样拿到 overlay（回归：顶层 map 实现下容器子节点静默无数据）', () => {
    const child = node({ id: 'nested-list', componentType: 'data-list', props: { itemLayout: 'card' } })
    const container = node({ id: 'box', componentType: 'container', nodes: [child] })
    const out = applyOverlaysToNodes([container], overlaysOf({ 'nested-list': { items: ['a'] } }))

    const appliedChild = childrenOf(out[0]!)[0]!
    expect(appliedChild.props).toEqual({ itemLayout: 'card', items: ['a'] })
    // 源树未被就地修改（纯函数）
    expect(child.props).toEqual({ itemLayout: 'card' })
  })

  it('深层（三层）嵌套节点也能注入', () => {
    const deep = node({ id: 'deep-list', componentType: 'data-list' })
    const mid = node({ id: 'mid', componentType: 'container', nodes: [deep] })
    const top = node({ id: 'top', componentType: 'container', nodes: [mid] })

    const out = applyOverlaysToNodes([top], overlaysOf({ 'deep-list': { items: ['x'] } }))

    const midOut = childrenOf(out[0]!)[0]!
    const deepOut = childrenOf(midOut)[0]!
    expect(deepOut.props).toEqual({ items: ['x'] })
  })

  it('子树无变化时保留容器原引用；有变化时换新对象', () => {
    const child = node({ id: 'child' })
    const container = node({ id: 'box', componentType: 'container', nodes: [child] })

    // 无任何 overlay ⇒ 全树引用稳定
    expect(applyOverlaysToNodes([container], overlaysOf({}))[0]).toBe(container)

    // 子节点命中 ⇒ 容器与子节点都是新对象
    const out = applyOverlaysToNodes([container], overlaysOf({ child: { content: 'x' } }))
    expect(out[0]).not.toBe(container)
    expect(childrenOf(out[0]!)[0]).not.toBe(child)
  })
})

describe('applyOverlayToNode · visibleWhen 语义', () => {
  it('无 overlay 不判 visibleWhen（fail-open：数据未达不放大成内容缺失）', () => {
    const hidden = node({
      id: 'card', props: {}, visibleWhen: { fieldPath: 'state', operator: 'eq', value: 'PUBLISHED' },
    })
    // 条件显然不成立，但没有 overlay ⇒ 必须保留
    const out = applyOverlayToNode(hidden, overlaysOf({}))
    expect(out).toBe(hidden)
  })

  it('有 overlay 且条件不成立 ⇒ 剔除该节点连同子树', () => {
    const child = node({ id: 'child' })
    const card = node({
      id: 'card',
      componentType: 'container',
      nodes: [child],
      visibleWhen: { fieldPath: 'state', operator: 'eq', value: 'PUBLISHED' },
    })
    const out = applyOverlayToNode(card, overlaysOf({ card: { state: 'DRAFT' } }))
    expect(out).toBeNull()
  })

  it('有 overlay 且条件成立 ⇒ 保留并合并 props', () => {
    const card = node({
      id: 'card', props: {}, visibleWhen: { fieldPath: 'state', operator: 'eq', value: 'PUBLISHED' },
    })
    const out = applyOverlayToNode(card, overlaysOf({ card: { state: 'PUBLISHED' } }))
    expect(out).not.toBeNull()
    expect(out!.props).toEqual({ state: 'PUBLISHED' })
  })

  it('节点自身 visibleWhen 被剔除时，数组版保持其余节点原顺序', () => {
    const a = node({ id: 'a' })
    const b = node({ id: 'b', visibleWhen: { fieldPath: 'state', operator: 'eq', value: 'ON' } })
    const c = node({ id: 'c' })
    const out = applyOverlaysToNodes([a, b, c], overlaysOf({ b: { state: 'OFF' } }))
    expect(out.map((n) => n.id)).toEqual(['a', 'c'])
  })
})
