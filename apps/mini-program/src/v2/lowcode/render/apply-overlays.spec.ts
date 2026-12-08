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
import { LOWCODE_TEMPLATES } from '../../../../../../packages/api-contract/src/lowcode/templates'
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

  it('$item. 条件在 overlay 阶段不求值，交给循环条目作用域', () => {
    const card = node({
      id: 'card', props: {}, visibleWhen: { fieldPath: '$item.state', operator: 'eq', value: 'OPEN' },
    })
    const out = applyOverlayToNode(card, overlaysOf({ card: { state: 'CLOSED' } }))
    expect(out).not.toBeNull()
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

  it('交易关键组件不参与 visibleWhen 剔除（条件不成立也保留：入口必须始终可见）', () => {
    for (const componentType of ['signup-entry', 'product-purchase-entry', 'login-gate', 'native-order-status']) {
      const entry = node({
        id: 'entry', componentType, visibleWhen: { fieldPath: 'state', operator: 'eq', value: 'OPEN' },
      })
      // 连 data 都不满足条件（显然不成立），但入口必须还在——否则"页面在、入口没了"
      const out = applyOverlayToNode(entry, overlaysOf({ entry: { state: 'CLOSED' } }))
      expect(out, `${componentType} 不应被条件剔除`).not.toBeNull()
      expect(out!.id).toBe('entry')
      expect(out!.props).toEqual({ state: 'CLOSED' })
    }
    // 普通展示组件行为不受影响（红线只收交易关键组件）
    const plain = node({ id: 'plain', visibleWhen: { fieldPath: 'state', operator: 'eq', value: 'OPEN' } })
    expect(applyOverlayToNode(plain, overlaysOf({ plain: { state: 'CLOSED' } }))).toBeNull()
  })

  it('能力开关按钮：取数失败也隐藏，能力关闭隐藏、能力开启才显形', () => {
    const button = node({
      id: 'wallet-withdraw', componentType: 'button',
      props: { label: '提现', disabled: true },
      visibleWhen: { fieldPath: 'disabled', operator: 'eq', value: false, onMissing: 'hide' },
    })
    // 能力接口失败/未返回 ⇒ 无 overlay，onMissing:'hide' 让入口直接不渲染（与原生 catch 分支同口径）
    expect(applyOverlayToNode(button, overlaysOf({}))).toBeNull()
    // 能力返回 disabled=true ⇒ 条件不成立，入口隐藏
    expect(applyOverlayToNode(button, overlaysOf({ 'wallet-withdraw': { disabled: true } }))).toBeNull()
    // 能力返回 disabled=false ⇒ 条件成立，入口显示并解除禁用
    const opened = applyOverlayToNode(button, overlaysOf({ 'wallet-withdraw': { disabled: false } }))
    expect(opened).not.toBeNull()
    expect(opened!.props).toEqual({ label: '提现', disabled: false })
  })

  it('真实 wallet-v1 模板：能力取数失败/关闭都剔除提现节点，能力开启保留', () => {
    const wallet = LOWCODE_TEMPLATES.find((t) => t.templateKey === 'wallet-v1')
    expect(wallet).toBeTruthy()
    const nodes = wallet!.schema.regions.flatMap((r) => r.nodes ?? [])
    const renderedMissing = applyOverlaysToNodes(nodes, overlaysOf({}))
    expect(renderedMissing.some((n) => n.id === 'wallet-withdraw')).toBe(false)
    const renderedOff = applyOverlaysToNodes(nodes, overlaysOf({ 'wallet-withdraw': { disabled: true } }))
    expect(renderedOff.some((n) => n.id === 'wallet-withdraw')).toBe(false)
    const renderedOn = applyOverlaysToNodes(nodes, overlaysOf({ 'wallet-withdraw': { disabled: false } }))
    const withdraw = renderedOn.find((n) => n.id === 'wallet-withdraw')
    expect(withdraw?.props).toMatchObject({ disabled: false })
  })
})

describe('applyOverlayToNode · 身份来源失败降级', () => {
  it('计划内节点降级为 error-state：不可点、不放模板占位', () => {
    const entry = node({
      id: 'purchase-entry',
      componentType: 'product-purchase-entry',
      props: { label: '立即购买', purchaseActionKey: 'trade:secondhand:order-create' },
      events: [{ event: 'tap', actionId: 'track-purchase' }],
      visibleWhen: { fieldPath: 'state', operator: 'eq', value: 'ON_SALE' },
    })
    const out = applyOverlayToNode(entry, overlaysOf({}), {
      entryTypes: new Set(['product-purchase-entry']),
      targetNodeIds: new Set<string>(),
    })

    expect(out).not.toBeNull()
    expect(out!.id).toBe('purchase-entry') // 保留 id：v-for key 与编辑器选中态不掉
    expect(out!.componentType).toBe('error-state')
    expect(out!.props).toEqual({ title: '信息加载失败，暂不可操作' })
    // 降级后必须彻底失能：events 清空（fire() 拿不到 actionId 直接 no-op）
    expect(out!.events).toEqual([])
    expect(out!.visibleWhen).toBeNull()
    // 源树未被就地修改（纯函数）
    expect(entry.componentType).toBe('product-purchase-entry')
  })

  it('按 id 命中的绑定目标同样降级（倒计时/商品信息不再放写死的模板占位）', () => {
    const countdown = node({
      id: 'activity-countdown',
      componentType: 'activity-countdown',
      props: { endsAt: '2026-10-01T18:00:00+08:00', prefixText: '距报名截止' },
    })
    const info = node({ id: 'product-info-node', componentType: 'product-info', props: { title: '商品标题（点击编辑）' } })
    const plan = { entryTypes: new Set<string>(), targetNodeIds: new Set(['activity-countdown', 'product-info-node']) }

    const out = applyOverlaysToNodes([countdown, info], overlaysOf({}), plan)
    expect(out.map((n) => n.componentType)).toEqual(['error-state', 'error-state'])
  })

  it('降级递归覆盖容器内节点；计划外节点不受影响', () => {
    const entry = node({ id: 'nested-signup', componentType: 'signup-entry', props: { label: '立即报名' } })
    const keep = node({ id: 'keep', props: { content: 'always' } })
    const container = node({ id: 'box', componentType: 'container', nodes: [entry] })

    const out = applyOverlaysToNodes([container, keep], overlaysOf({}), {
      entryTypes: new Set(['signup-entry']),
      targetNodeIds: new Set<string>(),
    })
    expect(childrenOf(out[0]!)[0]!.componentType).toBe('error-state')
    expect(out[1]).toBe(keep)
  })

  it('无降级计划时行为与改动前完全一致（回归闸门）', () => {
    const entry = node({ id: 'purchase-entry', componentType: 'product-purchase-entry', props: { label: '立即购买' } })
    expect(applyOverlayToNode(entry, overlaysOf({}))).toBe(entry)
  })
})
