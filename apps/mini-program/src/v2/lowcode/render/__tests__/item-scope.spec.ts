import { describe, expect, it } from 'vitest'
import type { components } from '@api-schema'
import { scopeNodeForItem } from '../item-scope'

type LowcodeComponentNode = components['schemas']['LowcodeComponentNode']

function nodeOf(plain: Record<string, unknown>): LowcodeComponentNode {
  return plain as unknown as LowcodeComponentNode
}

describe('scopeNodeForItem', () => {
  it('解析 $item. 字符串、保留普通字面量，并递归子树', () => {
    const node = nodeOf({
      id: 'card', componentType: 'container', componentVersion: '1.0.0',
      props: { direction: 'vertical', title: '$item.title', note: '普通文案' },
      nodes: [{
        id: 'price', componentType: 'text', componentVersion: '1.0.0',
        props: { content: '$item.price' },
      }],
    })
    const scoped = scopeNodeForItem(node, { title: '校园卡', price: 12.5 })!
    expect(scoped.props).toMatchObject({ direction: 'vertical', title: '校园卡', note: '普通文案' })
    expect((scoped.nodes?.[0]?.props as Record<string, unknown>).content).toBe(12.5)
    expect(node.props).toMatchObject({ title: '$item.title' })
  })

  it('缺失字段回空串，拒绝原型链路径', () => {
    const scoped = scopeNodeForItem(nodeOf({
      id: 't', componentType: 'text', componentVersion: '1.0.0',
      props: { content: '$item.missing' },
    }), { title: 'x' })!
    expect((scoped.props as Record<string, unknown>).content).toBe('')

    const proto = scopeNodeForItem(nodeOf({
      id: 'p', componentType: 'text', componentVersion: '1.0.0',
      props: { content: '$item.__proto__.x' },
    }), {})!
    expect((proto.props as Record<string, unknown>).content).toBe('')
  })

  it('按 propsSchema 回退：必填文本空格、数字 0，不把缺字段打成配置不合法', () => {
    const scoped = scopeNodeForItem(nodeOf({
      id: 'typed', componentType: 'text', componentVersion: '1.0.0',
      props: { content: '$item.title', lines: '$item.lines' },
    }), {}, () => ({
      content: { type: 'string', minLength: 1 },
      lines: { type: 'number', minimum: 1 },
    }))!
    expect(scoped.props).toMatchObject({ content: ' ', lines: 1 })
  })

  it('嵌套循环：外层只解析内层 items，不提前吃掉内层 $item 模板', () => {
    const scoped = scopeNodeForItem(nodeOf({
      id: 'nested', componentType: 'repeat-container', componentVersion: '1.0.0',
      props: { items: '$item.children' },
      nodes: [{
        id: 'name', componentType: 'text', componentVersion: '1.0.0',
        props: { content: '$item.name' },
      }],
    }), { children: [{ name: '内层' }] })!
    expect((scoped.props as Record<string, unknown>).items).toEqual([{ name: '内层' }])
    expect((scoped.nodes?.[0]?.props as Record<string, unknown>).content).toBe('$item.name')
  })

  it('visibleWhen 支持 $item.：命中保留并清条件，未命中整棵子树返回 null', () => {
    const node = nodeOf({
      id: 'card', componentType: 'container', componentVersion: '1.0.0',
      props: {},
      visibleWhen: { fieldPath: '$item.state', operator: 'eq', value: 'OPEN' },
      nodes: [{
        id: 'child', componentType: 'text', componentVersion: '1.0.0',
        props: { content: '内部' },
        visibleWhen: { fieldPath: '$item.kind', operator: 'eq', value: 'PUBLIC' },
      }],
    })
    const shown = scopeNodeForItem(node, { state: 'OPEN', kind: 'PUBLIC' })!
    expect(shown.visibleWhen).toBeNull()
    expect(shown.nodes).toHaveLength(1)
    expect(shown.nodes?.[0]?.visibleWhen).toBeNull()

    expect(scopeNodeForItem(node, { state: 'CLOSED', kind: 'PUBLIC' })).toBeNull()
    const partial = scopeNodeForItem(node, { state: 'OPEN', kind: 'PRIVATE' })
    expect(partial?.nodes).toEqual([])
  })
})
