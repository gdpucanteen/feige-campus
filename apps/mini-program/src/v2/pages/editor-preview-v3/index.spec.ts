/**
 * V3 编辑器画布/预览宿主页测试。
 * 钉住：嵌入模式渲染、文档消息渲染节点、select 高亮、画布点击回传 tap（会话绑定）。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { instantiateTemplate } from '../../../../../../packages/api-contract/src/lowcode/templates'
import {
  createLowcodePreviewMessage,
  createLowcodePreviewSelectMessage,
  LOWCODE_PREVIEW_CHANNEL_NAME,
} from '../../../../../../packages/api-contract/src/lowcode/preview-channel-v3'

class FakeChannel {
  static instances: FakeChannel[] = []
  readonly sent: unknown[] = []
  private readonly listeners = new Set<(event: { data: unknown }) => void>()

  constructor(readonly name: string) {
    FakeChannel.instances.push(this)
  }

  postMessage(message: unknown): void {
    this.sent.push(message)
  }

  addEventListener(_type: 'message', listener: (event: { data: unknown }) => void): void {
    this.listeners.add(listener)
  }

  removeEventListener(_type: 'message', listener: (event: { data: unknown }) => void): void {
    this.listeners.delete(listener)
  }

  close(): void {
    /* 弹窗句柄桩：无需真实关闭 */
  }

  emit(data: unknown): void {
    for (const listener of [...this.listeners]) listener({ data })
  }
}

vi.mock('../../services/api/lowcode', () => ({
  resolveLowcodeAsset: vi.fn(() => 'asset://mock'),
}))

async function mountPreview(query: string) {
  window.history.replaceState(null, '', `/editor-preview-v3${query}`)
  const mod = await import('./index.vue')
  return mount(mod.default, {
    global: {
      // 壳层语义桩：透传 node/selectedId 渲染断言所需属性，click/drop 直接触发页面的 shell 事件
      stubs: {
        LowcodeNode: {
          name: 'LowcodeNode',
          props: ['node', 'theme', 'resolveAsset', 'editorShell', 'parentNodeId', 'nextSiblingId', 'selectedId'],
          emits: ['action', 'render-issue', 'shell-tap', 'shell-dragstart', 'shell-dragover', 'shell-drop'],
          template:
            '<div ' +
            'class="lowcode-node-stub preview-node-shell" ' +
            ':data-node-id="node ? String(node.id) : undefined" ' +
            ':data-parent-node-id="parentNodeId ?? undefined" ' +
            ':class="{ \'is-editor-selected\': selectedId != null && node && selectedId === String(node.id) }" ' +
            '@click="$emit(\'shell-tap\', { nodeId: String(node.id), parentNodeId })" ' +
            '@dragstart="$emit(\'shell-dragstart\', { nodeId: String(node.id) })" />',
        },
      },
    },
  })
}

function pageChannel(): FakeChannel {
  const found = FakeChannel.instances.at(-1)
  if (!found || found.name !== LOWCODE_PREVIEW_CHANNEL_NAME) throw new Error('预览页未创建 BroadcastChannel')
  return found
}

function pushDocument(sourceId: string, revision: number): void {
  pageChannel().emit(createLowcodePreviewMessage({
    schema: instantiateTemplate('campus-home-v1'),
    theme: 'light',
    sourceId,
    revision,
  }))
}

beforeEach(() => {
  FakeChannel.instances = []
  vi.stubGlobal('BroadcastChannel', FakeChannel)
  window.localStorage.clear()
})

describe('editor-preview-v3', () => {
  it('嵌入模式：隐藏页头、根节点带 is-embedded', async () => {
    const wrapper = await mountPreview('?sourceId=editor-1&embed=1')
    expect(wrapper.find('main').classes()).toContain('is-embedded')
    pushDocument('editor-1', 1)
    await flushPromises()
    expect(wrapper.find('.preview-header').exists()).toBe(false)
    wrapper.unmount()
  })

  it('文档消息渲染节点壳，select 消息高亮绑定会话的选中节点', async () => {
    const wrapper = await mountPreview('?sourceId=editor-1')
    expect(wrapper.find('.preview-header').exists()).toBe(false)
    pushDocument('editor-1', 1)
    await flushPromises()
    expect(wrapper.find('.preview-header').exists()).toBe(true)
    expect(wrapper.find('[data-node-id="home-title"]').exists()).toBe(true)

    pageChannel().emit(createLowcodePreviewSelectMessage({ sourceId: 'editor-1', nodeId: 'home-title' }))
    await flushPromises()
    expect(wrapper.find('[data-node-id="home-title"]').classes()).toContain('is-editor-selected')

    pageChannel().emit(createLowcodePreviewSelectMessage({ sourceId: 'editor-1', nodeId: 'home-banner' }))
    await flushPromises()
    expect(wrapper.find('[data-node-id="home-title"]').classes()).not.toContain('is-editor-selected')
    expect(wrapper.find('[data-node-id="home-banner"]').classes()).toContain('is-editor-selected')

    // 其他会话的选择不影响本页
    pageChannel().emit(createLowcodePreviewSelectMessage({ sourceId: 'editor-2', nodeId: 'home-title' }))
    await flushPromises()
    expect(wrapper.find('[data-node-id="home-banner"]').classes()).toContain('is-editor-selected')
    wrapper.unmount()
  })

  it('点击节点壳回传 tap 消息（携带会话 sourceId 与节点/区域）；无会话时不回传', async () => {
    const wrapper = await mountPreview('?sourceId=editor-9')
    pushDocument('editor-9', 1)
    await flushPromises()

    await wrapper.find('[data-node-id="home-title"]').trigger('click')
    const taps = pageChannel().sent.filter((m) => (m as { type?: string }).type === 'lowcode-v3-tap')
    expect(taps).toEqual([
      { type: 'lowcode-v3-tap', sourceId: 'editor-9', nodeId: 'home-title', regionId: 'header-region' },
    ])
    wrapper.unmount()

    const standalone = await mountPreview('')
    pushDocument('editor-1', 1)
    await flushPromises()
    await standalone.find('[data-node-id="home-title"]').trigger('click')
    const standaloneTaps = pageChannel().sent.filter((m) => (m as { type?: string }).type === 'lowcode-v3-tap')
    expect(standaloneTaps).toEqual([])
    standalone.unmount()
  })

  it('画布拖排：dragstart + shell-drop 组装 move 消息发往绑定会话', async () => {
    const wrapper = await mountPreview('?sourceId=editor-9')
    pushDocument('editor-9', 1)
    await flushPromises()

    const stub = wrapper.findComponent({ name: 'LowcodeNode' })
    stub.vm.$emit('shell-dragstart', { nodeId: 'home-title' })
    await flushPromises()
    stub.vm.$emit('shell-drop', { nodeId: 'home-banner', targetParentId: 'banner-region', beforeNodeId: null })
    await flushPromises()

    const moves = pageChannel().sent.filter((m) => (m as { type?: string }).type === 'lowcode-v3-move')
    expect(moves).toEqual([
      { type: 'lowcode-v3-move', sourceId: 'editor-9', nodeId: 'home-title', targetParentId: 'banner-region', beforeNodeId: null },
    ])
    wrapper.unmount()
  })

  it('画布缩放：shell-resize 组装 resize 消息发往绑定会话', async () => {
    const wrapper = await mountPreview('?sourceId=editor-9')
    pushDocument('editor-9', 1)
    await flushPromises()

    const stub = wrapper.findComponent({ name: 'LowcodeNode' })
    stub.vm.$emit('shell-resize', { nodeId: 'home-banner', width: '640px', height: null })
    await flushPromises()

    const resizes = pageChannel().sent.filter((m) => (m as { type?: string }).type === 'lowcode-v3-resize')
    expect(resizes).toEqual([
      { type: 'lowcode-v3-resize', sourceId: 'editor-9', nodeId: 'home-banner', width: '640px', height: null },
    ])
    wrapper.unmount()
  })
})
