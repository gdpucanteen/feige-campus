/**
 * 用户自定义组件模板（本机 localStorage）纯函数测试。
 *
 * 钉住的是：形状守卫（脏数据不炸面板）、同名覆盖、最新置前、上限裁剪、
 * 删除按名移除。存储路径用 jsdom 的 window.localStorage。
 */
import { beforeEach, describe, expect, it } from 'vitest'
import { loadUserTemplates, removeUserTemplate, upsertUserTemplate, USER_TEMPLATE_LIMIT } from './user-templates'
import type { components } from '@api-schema'

type LowcodeComponentNode = components['schemas']['LowcodeComponentNode']

function makeNode(id: string, type = 'banner'): LowcodeComponentNode {
  return {
    id,
    componentType: type,
    componentVersion: '1.0.0',
    props: { text: id },
    style: {},
    events: [],
    visibleWhen: null,
  } as LowcodeComponentNode
}

describe('user-templates：本机组件模板存取', () => {
  beforeEach(() => {
    window.localStorage.clear()
  })

  it('空存储返回空列表', () => {
    expect(loadUserTemplates()).toEqual([])
  })

  it('保存后可读出，且节点是深拷贝（改原对象不影响已存快照）', () => {
    const node = makeNode('a-1')
    let list = loadUserTemplates()
    list = upsertUserTemplate(list, '首页 Banner', node)
    expect(list).toHaveLength(1)
    expect(list[0]!.name).toBe('首页 Banner')
    // 改原节点 props，已存快照不应跟着变
    node.props = { text: 'mutated' }
    expect(loadUserTemplates()[0]!.node.props).toEqual({ text: 'a-1' })
  })

  it('同名覆盖（调同款组件反复存 = 升级快照），最新置前', () => {
    let list = upsertUserTemplate([], 'Banner', makeNode('a-1'))
    list = upsertUserTemplate(list, '卡片', makeNode('b-1'))
    list = upsertUserTemplate(list, 'Banner', makeNode('a-2'))
    expect(list.map((item) => item.name)).toEqual(['Banner', '卡片'])
    expect(list[0]!.node.props).toEqual({ text: 'a-2' })
  })

  it('空白名不入列', () => {
    const list = upsertUserTemplate([], '   ', makeNode('a-1'))
    expect(list).toEqual([])
  })

  it('删除按名移除', () => {
    let list = upsertUserTemplate([], 'Banner', makeNode('a-1'))
    list = upsertUserTemplate(list, '卡片', makeNode('b-1'))
    list = removeUserTemplate(list, 'Banner')
    expect(list.map((item) => item.name)).toEqual(['卡片'])
  })

  it('超限裁剪到 USER_TEMPLATE_LIMIT', () => {
    let list = loadUserTemplates()
    for (let i = 0; i < USER_TEMPLATE_LIMIT + 5; i += 1) {
      list = upsertUserTemplate(list, `模板-${i}`, makeNode(`n-${i}`))
    }
    expect(list).toHaveLength(USER_TEMPLATE_LIMIT)
    // 最早被挤掉的是"模板-0"
    expect(list.some((item) => item.name === '模板-0')).toBe(false)
  })

  it('脏数据（缺 name / 缺 node.id）被形状守卫丢弃，不抛', () => {
    window.localStorage.setItem('feige-lowcode-v3-user-templates', JSON.stringify([
      { name: 'ok', componentType: 'banner', node: makeNode('x-1'), savedAt: '' },
      { name: '', componentType: 'banner', node: makeNode('bad-1') },
      { componentType: 'banner', node: makeNode('bad-2') },
      { name: 'no-id', componentType: 'banner', node: { componentType: 'banner' } },
      'not-an-object',
    ]))
    const list = loadUserTemplates()
    expect(list.map((item) => item.name)).toEqual(['ok'])
  })
})
