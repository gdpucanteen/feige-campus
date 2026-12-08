/**
 * V3 编辑器画布/预览宿主页测试。
 * 钉住：嵌入模式渲染、文档消息渲染节点、select 高亮、画布点击回传 tap（会话绑定）。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { instantiateTemplate } from '../../../../../../packages/api-contract/src/lowcode/templates'
import {
  createLowcodePreviewArmInsertMessage,
  createLowcodePreviewMessage,
  createLowcodePreviewSelectMessage,
  LOWCODE_PREVIEW_CHANNEL_NAME,
} from '../../../../../../packages/api-contract/src/lowcode/preview-channel-v3'

// 环境兼容（Node 26 + jsdom 下 window.localStorage 可能缺失；CI Node 22 正常）：
// 用例需要真实 storage 语义，缺失时补内存实现，避免整份用例红在测试台架。
if (!window.localStorage) {
  const memory = new Map<string, string>()
  Object.defineProperty(window, 'localStorage', {
    configurable: true,
    value: {
      get length() { return memory.size },
      clear: () => { memory.clear() },
      getItem: (key: string) => memory.get(key) ?? null,
      key: (index: number) => [...memory.keys()][index] ?? null,
      removeItem: (key: string) => { memory.delete(key) },
      setItem: (key: string, value: string) => { memory.set(key, String(value)) },
    } as Storage,
  })
}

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
  // 整页编辑器预览挂载很重（单跑 ~1s），全量并行时会被 5s 默认超时误杀，放宽到 15s。
  it('嵌入模式：隐藏页头、根节点带 is-embedded', async () => {
    const wrapper = await mountPreview('?sourceId=editor-1&embed=1')
    expect(wrapper.find('main').classes()).toContain('is-embedded')
    pushDocument('editor-1', 1)
    await flushPromises()
    expect(wrapper.find('.preview-header').exists()).toBe(false)
    wrapper.unmount()
  }, 15_000)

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

  it('页头标题优先 titleI18nKey；无 key 时回退单语 title', async () => {
    const wrapper = await mountPreview('?sourceId=editor-1')
    pushDocument('editor-1', 1)
    await flushPromises()
    expect(wrapper.find('.preview-header strong').text()).toBe('校园首页')

    const literal = instantiateTemplate('campus-home-v1')
    delete literal.pageMeta.titleI18nKey
    literal.pageMeta.title = '单语标题'
    pageChannel().emit(createLowcodePreviewMessage({
      schema: literal, theme: 'light', sourceId: 'editor-1', revision: 2,
    }))
    await flushPromises()
    expect(wrapper.find('.preview-header strong').text()).toBe('单语标题')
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

  it('画布内加选点选 → tap 消息带 additive=true（AD-10）', async () => {
    const wrapper = await mountPreview('?sourceId=editor-9')
    pushDocument('editor-9', 1)
    await flushPromises()

    wrapper.findComponent({ name: 'LowcodeNode' }).vm.$emit('shell-tap', {
      nodeId: 'home-title',
      parentNodeId: null,
      additive: true,
    })
    await flushPromises()

    const tap = pageChannel().sent.find((m) => (m as { type?: string }).type === 'lowcode-v3-tap')
    expect(tap).toMatchObject({
      type: 'lowcode-v3-tap',
      sourceId: 'editor-9',
      nodeId: 'home-title',
      regionId: 'header-region',
      additive: true,
    })
    wrapper.unmount()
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

  it('拖入插入：arm-insert 预备后，没有本文档 dragstart 的 shell-drop 回传 insert 而不是 move', async () => {
    const wrapper = await mountPreview('?sourceId=editor-9')
    pushDocument('editor-9', 1)
    await flushPromises()

    pageChannel().emit(createLowcodePreviewArmInsertMessage({
      sourceId: 'editor-9', componentType: 'badge', componentVersion: '1.0.0',
    }))
    await flushPromises()

    const stub = wrapper.findComponent({ name: 'LowcodeNode' })
    // 刻意不发 shell-dragstart：本文档没拖任何东西，这次 drop 只可能是父侧调色板拖进来
    stub.vm.$emit('shell-drop', { nodeId: 'home-banner', targetParentId: 'banner-region', beforeNodeId: 'home-title' })
    await flushPromises()

    const inserts = pageChannel().sent.filter((m) => (m as { type?: string }).type === 'lowcode-v3-insert')
    expect(inserts).toEqual([
      {
        type: 'lowcode-v3-insert', sourceId: 'editor-9', componentType: 'badge', componentVersion: '1.0.0',
        targetParentId: 'banner-region', beforeNodeId: 'home-title',
      },
    ])
    // 预备是一次性的：一次拖拽不许插第二个节点
    stub.vm.$emit('shell-drop', { nodeId: 'home-banner', targetParentId: 'banner-region', beforeNodeId: null })
    await flushPromises()
    expect(pageChannel().sent.filter((m) => (m as { type?: string }).type === 'lowcode-v3-insert')).toHaveLength(1)
    wrapper.unmount()
  })

  it('别的会话的 arm 不生效；空区域的 drop 也认预备（追加到区域末尾）', async () => {
    const wrapper = await mountPreview('?sourceId=editor-9')
    pushDocument('editor-9', 1)
    await flushPromises()

    pageChannel().emit(createLowcodePreviewArmInsertMessage({
      sourceId: 'editor-2', componentType: 'badge', componentVersion: '1.0.0',
    }))
    await flushPromises()
    const stub = wrapper.findComponent({ name: 'LowcodeNode' })
    stub.vm.$emit('shell-drop', { nodeId: 'home-banner', targetParentId: 'banner-region', beforeNodeId: null })
    await flushPromises()
    expect(pageChannel().sent.filter((m) => (m as { type?: string }).type === 'lowcode-v3-insert')).toEqual([])

    // 本会话预备 + 区域级 drop（空区域/空白处）：目标就是区域 id，锚点 null
    pageChannel().emit(createLowcodePreviewArmInsertMessage({
      sourceId: 'editor-9', componentType: 'divider', componentVersion: '1.0.0',
    }))
    await wrapper.find('[data-region-id="header-region"]').trigger('drop')
    await flushPromises()
    const regionInserts = pageChannel().sent.filter((m) => (m as { type?: string }).type === 'lowcode-v3-insert')
    expect(regionInserts).toEqual([
      {
        type: 'lowcode-v3-insert', sourceId: 'editor-9', componentType: 'divider', componentVersion: '1.0.0',
        targetParentId: 'header-region', beforeNodeId: null,
      },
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

  /**
   * 画布要回答"发布后长什么样"：页面主题的底色/正文色必须压过编辑器的明暗偏好。
   * 修复前画布背景只按编辑器 theme 取值，运营在浅色编辑器里选「暗夜」页面时画布仍是白底。
   */
  it('画布背景与正文色跟随页面主题，而非编辑器明暗', async () => {
    const wrapper = await mountPreview('?sourceId=editor-1')
    const night = { ...instantiateTemplate('campus-home-v1'), themeRef: 'theme-campus-night-v1' }
    pageChannel().emit(createLowcodePreviewMessage({ schema: night, theme: 'light', sourceId: 'editor-1', revision: 1 }))
    await flushPromises()

    const main = wrapper.find('main').element as HTMLElement
    expect(main.style.getPropertyValue('--preview-page-bg')).toBe('#14161c')
    expect(main.style.color).toBe('rgb(230, 232, 238)')
    // 只改背景/正文不够：卡片、输入默认读这些变量，必须一起落到预览根。
    expect(main.style.getPropertyValue('--feige-surface')).toBe('#1f2530')
    expect(main.style.getPropertyValue('--feige-text')).toBe('#e6e8ee')
    expect(main.style.getPropertyValue('--feige-border')).toBe('#3a4252')
    wrapper.unmount()
  })

  /**
   * P2-1：H5 window 消息接收侧必须校验 origin。修复前无 opener 时不校验 source，
   * 任意页面可注入伪造 lowcode schema（渲染任意内容）。同源消息仍须正常生效（不改变协议）。
   */
  it('window 消息：跨源伪造被拒，同源消息正常生效（P2-1）', async () => {
    const wrapper = await mountPreview('?sourceId=editor-1')
    const main = () => wrapper.find('main')
    expect(main().attributes('data-editor-theme')).toBe('light')

    const message = createLowcodePreviewMessage({
      schema: instantiateTemplate('campus-home-v1'),
      theme: 'dark',
      sourceId: 'editor-1',
      revision: 1,
    })
    // 跨源伪造：即使 payload 完全合法，也必须被 origin 校验丢弃
    window.dispatchEvent(new MessageEvent('message', { data: message, origin: 'https://evil.example', source: null }))
    await flushPromises()
    expect(main().attributes('data-editor-theme')).toBe('light')

    // 同源（编辑器 iframe/popup）：原协议不变，正常接受
    window.dispatchEvent(new MessageEvent('message', { data: message, origin: window.location.origin, source: null }))
    await flushPromises()
    expect(main().attributes('data-editor-theme')).toBe('dark')
    wrapper.unmount()
  })

  it('画布动作：action 事件显示 toast（含动作 id），超时自动清除，卸载清定时器', async () => {
    vi.useFakeTimers()
    const wrapper = await mountPreview('?sourceId=editor-9')
    pushDocument('editor-9', 1)
    await flushPromises()

    const stub = wrapper.findComponent({ name: 'LowcodeNode' })
    stub.vm.$emit('action', { actionId: 'go-errand-form' })
    await flushPromises()
    expect(wrapper.find('.preview-toast').text()).toContain('go-errand-form')

    await vi.advanceTimersByTimeAsync(1800)
    expect(wrapper.find('.preview-toast').exists()).toBe(false)

    // 再触发一次后卸载：onBeforeUnmount 清理 timer 不抛错
    stub.vm.$emit('action', { actionId: 'share-home' })
    await flushPromises()
    wrapper.unmount()
    vi.useRealTimers()
  })

  it('画布资产解析：resolveAsset prop 转发到 resolveLowcodeAsset（不自己拼 URL）', async () => {
    const wrapper = await mountPreview('?sourceId=editor-1')
    pushDocument('editor-1', 1)
    await flushPromises()
    const resolveAsset = wrapper.findComponent({ name: 'LowcodeNode' }).props('resolveAsset') as (id: string) => string
    expect(typeof resolveAsset).toBe('function')
    expect(resolveAsset('asset_home_banner_1')).toBe('asset://mock')
    wrapper.unmount()
  })

  it('画布深色主题：同步页面 body 背景；卸载恢复原状', async () => {
    const wrapper = await mountPreview('?sourceId=editor-1')
    pushDocument('editor-1', 1)
    await flushPromises()
    // 浅色初始不写 body 背景（保持原样）
    expect(document.body.style.background).toBe('')

    const night = { ...instantiateTemplate('campus-home-v1'), themeRef: 'theme-campus-night-v1' }
    pageChannel().emit(createLowcodePreviewMessage({ schema: night, theme: 'dark', sourceId: 'editor-1', revision: 2 }))
    await flushPromises()
    // theme ref 确实变为 dark（模板 data-editor-theme 同步）；watch 应同步 body 背景
    expect(wrapper.find('main').attributes('data-editor-theme')).toBe('dark')
    expect(document.body.style.background).toBe('rgb(9, 9, 11)')

    wrapper.unmount()
    expect(document.body.style.background).toBe('')
  })

  it('画布拖排边界：拖到自身不发 move；无会话时 drop/resize/absolute-move 均不回传', async () => {
    const wrapper = await mountPreview('?sourceId=editor-9')
    pushDocument('editor-9', 1)
    await flushPromises()
    const stub = wrapper.findComponent({ name: 'LowcodeNode' })
    // 拖到自身：moved === payload.nodeId → 静默忽略（不是移动也不是插入）
    stub.vm.$emit('shell-dragstart', { nodeId: 'home-title' })
    stub.vm.$emit('shell-drop', { nodeId: 'home-title', targetParentId: 'header-region', beforeNodeId: null })
    await flushPromises()
    expect(pageChannel().sent.filter((m) => (m as { type?: string }).type === 'lowcode-v3-move')).toEqual([])
    wrapper.unmount()

    // 无会话（无 sourceId）：拖拽/缩放/自由坐标都不回传
    const standalone = await mountPreview('')
    pushDocument('editor-1', 1)
    await flushPromises()
    const soloStub = standalone.findComponent({ name: 'LowcodeNode' })
    soloStub.vm.$emit('shell-dragstart', { nodeId: 'home-title' })
    soloStub.vm.$emit('shell-drop', { nodeId: 'home-banner', targetParentId: 'banner-region', beforeNodeId: null })
    await standalone.find('[data-region-id="header-region"]').trigger('drop')
    soloStub.vm.$emit('shell-resize', { nodeId: 'home-banner', width: '640px', height: null })
    soloStub.vm.$emit('shell-absolute-move', { nodeId: 'home-banner', left: '10px', top: '20px' })
    await flushPromises()
    const types = pageChannel().sent.map((m) => (m as { type?: string }).type)
    expect(types).toEqual([])
    standalone.unmount()
  })

  it('arm-insert 空组件类型：预备被清空（不 armed），后续 drop 不产生 insert', async () => {
    const wrapper = await mountPreview('?sourceId=editor-9')
    pushDocument('editor-9', 1)
    await flushPromises()
    pageChannel().emit(createLowcodePreviewArmInsertMessage({
      sourceId: 'editor-9', componentType: '', componentVersion: '',
    }))
    await flushPromises()
    const stub = wrapper.findComponent({ name: 'LowcodeNode' })
    stub.vm.$emit('shell-drop', { nodeId: 'home-banner', targetParentId: 'banner-region', beforeNodeId: null })
    await flushPromises()
    expect(pageChannel().sent.filter((m) => (m as { type?: string }).type === 'lowcode-v3-insert')).toEqual([])
    wrapper.unmount()
  })
})
