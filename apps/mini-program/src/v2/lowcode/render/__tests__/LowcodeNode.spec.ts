/**
 * LowcodeNode 分发器挂载测试（阶段二）。
 * 双端组件契约测试的 jsdom 侧：显式映射、fallback 可见、事件白名单转发。
 */
import { flushPromises, mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import type { components } from '../../../../../../../packages/api-contract/generated/typescript/schema'

vi.mock('@tarojs/components', () => ({
  View: 'div',
  Text: 'span',
  Image: 'img',
}))

import LowcodeNode from '../LowcodeNode.vue'

type LowcodeComponentNode = components['schemas']['LowcodeComponentNode']

function nodeOf(plain: Record<string, unknown>): LowcodeComponentNode {
  return plain as unknown as LowcodeComponentNode
}

function mountNode(node: Record<string, unknown>, extraProps: Record<string, unknown> = {}) {
  return mount(LowcodeNode, {
    props: { node: nodeOf(node), ...extraProps },
  })
}

describe('LowcodeNode', () => {
  it('text 节点渲染内容与归一化样式', () => {
    const wrapper = mountNode({
      id: 't1', componentType: 'text', componentVersion: '1.0.0',
      props: { content: '校园首页' }, style: { height: 120 },
    })
    expect(wrapper.text()).toContain('校园首页')
    // jsdom 会丢弃 rpx 单位的样式值，归一化结果经 defineExpose(view) 断言
    const exposed = wrapper.vm as unknown as { view: { style: Record<string, string> } }
    expect(exposed.view.style.height).toBe('120rpx')
  })

  it('未登记组件渲染受控占位并上报 render-issue', () => {
    const wrapper = mountNode({ id: 'x1', componentType: 'image-banner', componentVersion: '1.0.0', props: {} })
    expect(wrapper.text()).toContain('暂不支持的组件')
    const issues = wrapper.emitted('render-issue')
    expect(issues?.length).toBeGreaterThan(0)
    expect((issues![0][0] as { kind: string }).kind).toBe('unknown-type')
  })

  it('rich-text 组件按协议渲染且不再降级', () => {
    const wrapper = mountNode({
      id: 'r1', componentType: 'rich-text', componentVersion: '1.0.0', props: { markdown: '# hi' },
    })
    expect(wrapper.text()).toContain('hi')
    expect(wrapper.emitted('render-issue')).toBeUndefined()
  })

  it('props 违反 manifest 渲染配置不合法占位', () => {
    const wrapper = mountNode({ id: 'b9', componentType: 'button', componentVersion: '1.0.0', props: { size: 'medium' } })
    expect(wrapper.text()).toContain('组件配置不合法')
  })

  it('button 按压转发白名单 action，且不向 root 重复冒泡', async () => {
    const wrapper = mountNode({
      id: 'b1', componentType: 'button', componentVersion: '1.0.0',
      props: { label: '查看活动', size: 'medium', tone: 'primary' },
      events: [{ event: 'tap', actionId: 'go-activity' }],
    })
    await wrapper.find('.lowcode-button').trigger('tap')
    const actions = wrapper.emitted('action')
    expect(actions).toHaveLength(1)
    expect(actions![0][0]).toMatchObject({ nodeId: 'b1', actionId: 'go-activity', event: 'tap' })
  })

  it('disabled button 不产生 action', async () => {
    const wrapper = mountNode({
      id: 'b2', componentType: 'button', componentVersion: '1.0.0',
      props: { label: '不可点', disabled: true },
      events: [{ event: 'tap', actionId: 'go' }],
    })
    await wrapper.find('.lowcode-button').trigger('tap')
    expect(wrapper.emitted('action')).toBeUndefined()
  })

  it('image 走 root tap → action；assetId 经 resolveAsset 解析；失败上报 asset', async () => {
    const wrapper = mountNode(
      {
        id: 'i1', componentType: 'image', componentVersion: '1.0.0',
        props: { asset: { assetId: 'asset_001', alt: '校园活动' } },
        events: [{ event: 'tap', actionId: 'open-detail' }],
      },
      { resolveAsset: (id: string) => `https://cdn.feige.com/${id}.png` },
    )
    await flushPromises()
    // Taro 全局小写标签在 jsdom 中按未知元素原样渲染（<image>），非 <img>
    const img = wrapper.find('image')
    expect(img.attributes('src')).toBe('https://cdn.feige.com/asset_001.png')
    await wrapper.find('.lowcode-node').trigger('tap')
    expect(wrapper.emitted('action')![0][0]).toMatchObject({ nodeId: 'i1', actionId: 'open-detail' })

    const failing = mountNode(
      { id: 'i2', componentType: 'image', componentVersion: '1.0.0', props: { asset: { assetId: 'gone' } } },
      { resolveAsset: () => '' },
    )
    await flushPromises()
    expect(failing.text()).toContain('图片加载失败')
  })

  it('事件不在 manifest 白名单时即使 schema 声明了也不转发', async () => {
    const wrapper = mountNode({
      id: 'd1', componentType: 'divider', componentVersion: '1.0.0',
      props: {}, events: [{ event: 'tap', actionId: 'hack' }],
    })
    await wrapper.find('.lowcode-node').trigger('tap')
    expect(wrapper.emitted('action')).toBeUndefined()
  })

  it('未定义主题 token 上报 style-token issue', () => {
    const wrapper = mountNode({
      id: 't2', componentType: 'text', componentVersion: '1.0.0',
      props: { content: 'x' }, style: { color: 'token:missing' },
    })
    const issues = wrapper.emitted('render-issue') ?? []
    expect(issues.some(([payload]) => (payload as { kind: string }).kind === 'style-token')).toBe(true)
  })

  it('icon 按字形表渲染，aria 角色跟随 root 动作', () => {
    const wrapper = mountNode({
      id: 'ic1', componentType: 'icon', componentVersion: '1.0.0',
      props: { iconKey: 'star', size: 40 }, events: [{ event: 'tap', actionId: 'fav' }],
    })
    expect(wrapper.text()).toContain('★')
    expect(wrapper.find('.lowcode-node').attributes('aria-role')).toBe('button')
  })
})
