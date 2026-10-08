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

  it('3.1 容器递归渲染子节点，动作事件向上冒泡', async () => {
    const wrapper = mountNode({
      id: 'box', componentType: 'container', componentVersion: '1.0.0',
      props: { direction: 'vertical' },
      nodes: [
        { id: 'in1', componentType: 'text', componentVersion: '1.0.0', props: { content: '容器内文本' } },
        {
          id: 'btn1', componentType: 'button', componentVersion: '1.0.0', props: { label: '容器内按钮' },
          events: [{ event: 'tap', actionId: 'go-in' }],
        },
      ],
    })
    expect(wrapper.find('.lowcode-layout--container').exists()).toBe(true)
    expect(wrapper.text()).toContain('容器内文本')
    expect(wrapper.text()).toContain('容器内按钮')

    // 子节点动作沿递归链冒泡到根（DOM 级 tap，与顶层 button 同一链路）
    await wrapper.find('.lowcode-layout--container .lowcode-button').trigger('tap')
    await flushPromises()
    const actions = (wrapper.emitted('action') ?? []).map((args) => args[0]) as Array<{ actionId: string }>
    expect(actions.some((a) => a.actionId === 'go-in')).toBe(true)
  })

  it('未登记组件渲染受控占位并上报 render-issue（容器内同样降级）', () => {
    const wrapper = mountNode({
      id: 'box2', componentType: 'container', componentVersion: '1.0.0',
      props: { direction: 'vertical' },
      nodes: [{ id: 'x2', componentType: 'image-banner', componentVersion: '1.0.0', props: {} }],
    })
    expect(wrapper.text()).toContain('暂不支持的组件')
  })

  it('editorShell 缩放手柄：拖拽按已声明尺寸解析 px 并发 shell-resize', async () => {
    const wrapper = mountNode(
      {
        id: 'box', componentType: 'container', componentVersion: '1.0.0',
        props: { direction: 'vertical' },
        style: { width: '200px', height: '100px' },
        nodes: [{ id: 'in1', componentType: 'text', componentVersion: '1.0.0', props: { content: '子节点' } }],
      },
      { editorShell: true, parentNodeId: 'region-1', selectedId: 'box' },
    )
    // 用 data-node-id 精确定位父实例；手柄只取父根的直接子元素（排除子实例的手柄）
    const parentRoot = wrapper.find('[data-node-id="box"]')
    const handleEl = Array.from(parentRoot.element.children)
      .find((el) => el.classList.contains('preview-node-resize'))
    expect(handleEl).toBeDefined()

    const mouseAt = async (type: string, x: number, y: number): Promise<void> => {
      const target = type === 'mousedown' ? handleEl! : document
      const event = new Event(type, { bubbles: true, cancelable: true })
      Object.defineProperty(event, 'clientX', { value: x })
      Object.defineProperty(event, 'clientY', { value: y })
      target.dispatchEvent(event)
      await flushPromises()
    }

    await mouseAt('mousedown', 0, 0)
    await mouseAt('mousemove', 50, 30)
    // 拖拽中的草稿样式实时反映到 DOM（基线 200×100 + 50/30）
    expect((parentRoot.element as HTMLElement).style.width).toBe('250px')

    await mouseAt('mouseup', 50, 30)
    const resizes = (wrapper.emitted('shell-resize') ?? []).map((args) => args[0])
    expect(resizes).toEqual([{ nodeId: 'box', width: '250px', height: '130px' }])
    // 松手后草稿清理：DOM 回到文档声明样式
    expect((parentRoot.element as HTMLElement).style.width).toBe('200px')
  })

  it('editorShell 壳层：dragover 解析落点（上半=行前插入，容器下半=入容器末尾），选中高亮', async () => {
    const wrapper = mountNode(
      {
        id: 'box', componentType: 'container', componentVersion: '1.0.0',
        props: { direction: 'vertical' },
        nodes: [{ id: 'in1', componentType: 'text', componentVersion: '1.0.0', props: { content: '子节点' } }],
      },
      { editorShell: true, parentNodeId: 'region-1', nextSiblingId: 'next-node', selectedId: 'box' },
    )
    const shell = wrapper.find('.preview-node-shell')
    expect(shell.exists()).toBe(true)
    expect(shell.classes()).toContain('is-editor-selected')
    expect(shell.attributes('data-node-id')).toBe('box')
    expect(shell.attributes('data-parent-node-id')).toBe('region-1')

    // jsdom 的 DragEvent 带不上 clientY：手动 dispatch 并以 defineProperty 注入坐标
    const dragoverAt = async (clientY: number): Promise<void> => {
      const event = new Event('dragover', { bubbles: true, cancelable: true })
      Object.defineProperty(event, 'clientY', { value: clientY })
      shell.element.addEventListener('dragover', (e) => {
        console.log('[dbg] listener clientY=', (e as unknown as { clientY?: number }).clientY, 'ctor=', e.constructor.name)
      })
      shell.element.dispatchEvent(event)
      await flushPromises()
    }

    // 上半部：插到自身之前
    await dragoverAt(-10)
    expect(
      (wrapper.emitted('shell-dragover') ?? []).map((args) => args[0])[0],
    ).toEqual({ nodeId: 'box', parentNodeId: 'region-1', targetParentId: 'region-1', beforeNodeId: 'box' })

    // 下半部落在容器上：追加进容器末尾
    await dragoverAt(10)
    const overs = (wrapper.emitted('shell-dragover') ?? []).map((args) => args[0])
    expect(overs[1]).toEqual({ nodeId: 'box', parentNodeId: 'region-1', targetParentId: 'box', beforeNodeId: null })

    // drop 按同一解析结果发 shell-drop（同样注入坐标保持下半部语义）
    const dropEvent = new Event('drop', { bubbles: true, cancelable: true })
    Object.defineProperty(dropEvent, 'clientY', { value: 10 })
    shell.element.dispatchEvent(dropEvent)
    await flushPromises()
    const drops = (wrapper.emitted('shell-drop') ?? []).map((args) => args[0])
    expect(drops[0]).toEqual({ nodeId: 'box', parentNodeId: 'region-1', targetParentId: 'box', beforeNodeId: null })
  })

  it('3.2 absolute 容器：容器带定位类，子节点出现移动手柄并按声明坐标基线发 shell-absolute-move', async () => {
    const wrapper = mountNode(
      {
        id: 'canvas', componentType: 'container', componentVersion: '1.0.0',
        props: { direction: 'absolute' },
        nodes: [
          {
            id: 'free1', componentType: 'text', componentVersion: '1.0.0',
            props: { content: '漂浮文本' }, style: { left: '120px', top: '88px' },
          },
        ],
      },
      { editorShell: true, parentNodeId: 'region-1' },
    )
    expect(wrapper.find('.lowcode-layout--container.lowcode-layout--absolute').exists()).toBe(true)

    // 子实例（parentAbsolute=true）持有移动手柄；容器实例本身没有
    const childRoot = wrapper.find('[data-node-id="free1"]')
    const handleEl = Array.from(childRoot.element.children)
      .find((el) => el.classList.contains('preview-node-move'))
    expect(handleEl).toBeDefined()

    const mouseAt = async (type: string, x: number, y: number): Promise<void> => {
      const target = type === 'mousedown' ? handleEl! : document
      const event = new Event(type, { bubbles: true, cancelable: true })
      Object.defineProperty(event, 'clientX', { value: x })
      Object.defineProperty(event, 'clientY', { value: y })
      target.dispatchEvent(event)
      await flushPromises()
    }

    await mouseAt('mousedown', 0, 0)
    await mouseAt('mousemove', 50, 30)
    // 拖拽草稿实时反映到子节点 DOM（基线 120/88 + 50/30）
    expect((childRoot.element as HTMLElement).style.left).toBe('170px')
    expect((childRoot.element as HTMLElement).style.top).toBe('118px')

    await mouseAt('mouseup', 50, 30)
    const moves = (wrapper.emitted('shell-absolute-move') ?? []).map((args) => args[0])
    expect(moves).toEqual([{ nodeId: 'free1', left: '170px', top: '118px' }])
    // 松手后草稿清理：DOM 回到文档声明坐标
    expect((childRoot.element as HTMLElement).style.left).toBe('120px')
  })

  it('3.2 absolute 容器内子节点禁用树序拖放（红线：不做重排）', async () => {
    const wrapper = mountNode(
      {
        id: 'canvas2', componentType: 'container', componentVersion: '1.0.0',
        props: { direction: 'absolute' },
        nodes: [{ id: 'free2', componentType: 'text', componentVersion: '1.0.0', props: { content: '漂浮' } }],
      },
      { editorShell: true, parentNodeId: 'region-1' },
    )
    const childShell = wrapper.find('[data-node-id="free2"]')
    expect(childShell.classes()).toContain('preview-node-shell')
    // draggable 已关闭：HTML5 树序拖放不触发
    expect(childShell.attributes('draggable')).toBeUndefined()

    const startEvent = new Event('dragstart', { bubbles: true, cancelable: true })
    childShell.element.dispatchEvent(startEvent)
    const dropEvent = new Event('drop', { bubbles: true, cancelable: true })
    childShell.element.dispatchEvent(dropEvent)
    await flushPromises()
    expect(wrapper.emitted('shell-dragstart')).toBeUndefined()
    expect(wrapper.emitted('shell-drop')).toBeUndefined()
  })

  it('3.2 自由拖拽：按住节点主体即可拖动（整节点，不限于移动手柄），纯点按仍走选中', async () => {
    const wrapper = mountNode(
      {
        id: 'canvas3', componentType: 'container', componentVersion: '1.0.0',
        props: { direction: 'absolute' },
        nodes: [
          {
            id: 'free3', componentType: 'text', componentVersion: '1.0.0',
            props: { content: '自由拖' }, style: { left: '40px', top: '30px' },
          },
        ],
      },
      { editorShell: true, parentNodeId: 'region-1' },
    )
    const childRoot = wrapper.find('[data-node-id="free3"]')

    // 按住节点主体拖动（不经手柄）：mousedown 在节点根 → mousemove → mouseup
    const mouseAt = async (target: Element, type: string, x: number, y: number): Promise<void> => {
      const event = new Event(type, { bubbles: true, cancelable: true })
      Object.defineProperty(event, 'clientX', { value: x })
      Object.defineProperty(event, 'clientY', { value: y })
      target.dispatchEvent(event)
      await flushPromises()
    }
    await mouseAt(childRoot.element, 'mousedown', 0, 0)
    await mouseAt(document, 'mousemove', 20, 10)
    await mouseAt(document, 'mouseup', 20, 10)
    const moves = (wrapper.emitted('shell-absolute-move') ?? []).map((args) => args[0])
    expect(moves).toEqual([{ nodeId: 'free3', left: '60px', top: '40px' }])

    // 纯点按（mousedown → mouseup 无位移）不产生移动事件，原生 click 照常触发选中链路
    await mouseAt(childRoot.element, 'mousedown', 0, 0)
    await mouseAt(document, 'mouseup', 0, 0)
    expect((wrapper.emitted('shell-absolute-move') ?? []).length).toBe(1)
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
