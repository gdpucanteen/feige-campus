/**
 * LowcodeNode 分发器挂载测试（阶段二）。
 * 双端组件契约测试的 jsdom 侧：显式映射、fallback 可见、事件白名单转发。
 */
import { nextTick } from 'vue'
import { flushPromises, mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import type { components } from '@api-schema'

vi.mock('@tarojs/components', () => ({
  View: 'div',
  Text: 'span',
  Image: 'img',
}))

import LowcodeNode from '../LowcodeNode.vue'
import { setLocale } from '../../../i18n'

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
    expect(exposed.view.style.height).toBe('calc(120 * var(--feige-rpx))')
  })

  it('文案语言键优先取当前语言，缺键回退字面值', () => {
    // 字面值是"运营兜底"，语言键命中时以语言包为准（同一条模板可随语言切换）。
    const hit = mountNode({
      id: 't2', componentType: 'text', componentVersion: '1.0.0',
      props: { content: '字面值-字号', contentI18nKey: 'mini.settings.fontTitle' },
    })
    expect(hit.text()).toContain('字号')
    expect(hit.text()).not.toContain('字面值-字号')

    // 缺键时 t() 原样返回 key，此时不能把 key 显示到界面上。
    const miss = mountNode({
      id: 't3', componentType: 'text', componentVersion: '1.0.0',
      props: { content: '字面值-缺键', contentI18nKey: 'mini.__not_a_real_key__' },
    })
    expect(miss.text()).toContain('字面值-缺键')
    expect(miss.text()).not.toContain('mini.__not_a_real_key__')
  })

  it('切换语言后已挂载的整页节点即时换文案（无需重新挂载）', async () => {
    setLocale('zh-CN')
    const wrapper = mountNode({
      id: 't4', componentType: 'text', componentVersion: '1.0.0',
      props: { content: '字面值-语言切换', contentI18nKey: 'mini.lcTxt.feige-campus' },
    })
    expect(wrapper.text()).toContain('飞鸽校园')

    setLocale('en-US')
    await nextTick()
    expect(wrapper.text()).toContain('Feige Campus')
    expect(wrapper.text()).not.toContain('飞鸽校园')

    setLocale('ja-JP')
    await nextTick()
    expect(wrapper.text()).toContain('飛鴿キャンパス')

    setLocale('zh-CN')
    await nextTick()
    expect(wrapper.text()).toContain('飞鸽校园')
  })

  it('数组选项文案（options[].labelI18nKey）按当前语言取词', () => {
    const wrapper = mountNode({
      id: 'r1', componentType: 'radio-group', componentVersion: '1.0.0',
      props: {
        label: '分组',
        value: 'A',
        options: [{ value: 'A', label: '字面值-选项', labelI18nKey: 'mini.settings.fontTitle' }],
      },
    })
    expect(wrapper.text()).toContain('字号')
    expect(wrapper.text()).not.toContain('字面值-选项')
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

  it('拖拽中途卸载：document 上的 mousemove/mouseup 监听被兜底摘除，不攥住已卸载实例（I-6）', async () => {
    const addSpy = vi.spyOn(document, 'addEventListener')
    const removeSpy = vi.spyOn(document, 'removeEventListener')
    const wrapper = mountNode(
      {
        id: 'box', componentType: 'container', componentVersion: '1.0.0',
        props: { direction: 'vertical' },
        style: { width: '200px', height: '100px' },
        nodes: [],
      },
      { editorShell: true, parentNodeId: 'region-1', selectedId: 'box' },
    )
    const parentRoot = wrapper.find('[data-node-id="box"]')
    const handleEl = Array.from(parentRoot.element.children)
      .find((el) => el.classList.contains('preview-node-resize')) as HTMLElement

    const mouseAt = (type: string, x: number, y: number): void => {
      const target = type === 'mousedown' ? handleEl : document
      const event = new Event(type, { bubbles: true, cancelable: true })
      Object.defineProperty(event, 'clientX', { value: x })
      Object.defineProperty(event, 'clientY', { value: y })
      target.dispatchEvent(event)
    }

    mouseAt('mousedown', 0, 0)
    // 会话已建立：document 上挂了两枚监听
    expect(addSpy.mock.calls.filter((call) => call[0] === 'mousemove' || call[0] === 'mouseup')).toHaveLength(2)

    // 松手之前卸载（编辑器关停 / 节点被删），mouseup 永远不会到达
    wrapper.unmount()

    const removed = removeSpy.mock.calls.filter((call) => call[0] === 'mousemove' || call[0] === 'mouseup')
    expect(removed).toHaveLength(2)
    // 再派发也不会写回已卸载实例
    mouseAt('mousemove', 30, 30)
    mouseAt('mouseup', 30, 30)
    expect((wrapper.emitted('shell-resize') ?? [])).toHaveLength(0)

    addSpy.mockRestore()
    removeSpy.mockRestore()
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

    // 按住节点主体拖动（不经手柄）：mousedown 在节点根 → document 级 mousemove/mouseup
    const mouseAt = async (target: Element | Document, type: string, x: number, y: number): Promise<void> => {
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

  it('button 带 confirmText 时把确认文案随 action 上抛（执行仍由宿主决定）', async () => {
    const wrapper = mountNode({
      id: 'b3', componentType: 'button', componentVersion: '1.0.0',
      props: { label: '删除', confirmText: '确定删除这条内容吗？' },
      events: [{ event: 'tap', actionId: 'delete-content' }],
    })
    await wrapper.find('.lowcode-button').trigger('tap')
    const actions = wrapper.emitted('action')
    expect(actions).toHaveLength(1)
    expect(actions![0][0]).toMatchObject({
      nodeId: 'b3', actionId: 'delete-content', event: 'tap', confirmText: '确定删除这条内容吗？',
    })
  })
  it('post-card：节点 style 的背景落到真实卡面，而不是被卡片盖住的外层', () => {
    const wrapper = mountNode({
      id: 'pc1', componentType: 'post-card', componentVersion: '1.0.0',
      props: { authorName: '楼主' },
      style: { backgroundColor: '#ffffff', borderWidth: 2, borderColor: '#ff0000', borderRadius: 20 },
    })
    const cardStyle = wrapper.find('.lowcode-post-card').attributes('style') ?? ''
    expect(cardStyle).toContain('rgb(255, 255, 255)')
  })

  it('post-card：逐边边框/阴影下沉到卡面 surfaceStyle，外层不重复画边框', () => {
    const wrapper = mountNode({
      id: 'pc2', componentType: 'post-card', componentVersion: '1.0.0',
      props: { authorName: '楼主' },
      style: { backgroundColor: '#ffffff', borderWidth: 2, borderColor: '#ff0000', borderStyle: 'dashed', borderTopWidth: 4, borderTopColor: '#00ff00', boxShadow: '0 2rpx 4rpx rgba(0,0,0,0.2)' },
    })
    const card = wrapper.findComponent({ name: 'LowcodePostCard' })
    const surface = card.props('surfaceStyle') as Record<string, string>
    expect(surface['border-style']).toBe('dashed')
    expect(surface['border-top']).toContain('calc(4 * var(--feige-rpx))')
    expect(surface['box-shadow']).toContain('2rpx')
    // 外层节点不再重复背景/边框/圆角，避免内层卡面外再套一圈双边框。
    const rootStyle = wrapper.find('.lowcode-node').attributes('style') ?? ''
    expect(rootStyle).not.toContain('border')
    expect(rootStyle).not.toContain('rgb(255, 255, 255)')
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

describe('LowcodeNode 布局族真实渲染（3.1 起 stack/row/grid/card 承载子节点）', () => {
  function layoutStyleOf(wrapper: ReturnType<typeof mount>): Record<string, string> {
    const exposed = wrapper.vm as unknown as { childrenLayoutStyle: Record<string, string> }
    return exposed.childrenLayoutStyle
  }

  it('stack：垂直 flex 渲染子节点，gap/align 按 props 内联', () => {
    const wrapper = mountNode({
      id: 'st1', componentType: 'stack', componentVersion: '1.0.0',
      props: { gap: 16, align: 'center' },
      nodes: [
        { id: 's1', componentType: 'text', componentVersion: '1.0.0', props: { content: '第一行' } },
        { id: 's2', componentType: 'text', componentVersion: '1.0.0', props: { content: '第二行' } },
      ],
    })
    const stack = wrapper.find('.lowcode-layout--stack')
    expect(stack.exists()).toBe(true)
    expect(stack.element.children).toHaveLength(2)
    expect(wrapper.text()).toContain('第一行')
    expect(wrapper.text()).toContain('第二行')
    expect(layoutStyleOf(wrapper)).toEqual({ gap: 'calc(16 * var(--feige-rpx))', 'align-items': 'center' })
  })

  it('row：水平 flex 渲染子节点，justify/wrap 按 props 内联', () => {
    const wrapper = mountNode({
      id: 'rw1', componentType: 'row', componentVersion: '1.0.0',
      props: { gap: 8, justify: 'between', wrap: true },
      nodes: [
        { id: 'r1', componentType: 'text', componentVersion: '1.0.0', props: { content: '左侧' } },
        { id: 'r2', componentType: 'text', componentVersion: '1.0.0', props: { content: '右侧' } },
      ],
    })
    const row = wrapper.find('.lowcode-layout--row')
    expect(row.exists()).toBe(true)
    expect(row.element.children).toHaveLength(2)
    expect(wrapper.text()).toContain('左侧')
    expect(layoutStyleOf(wrapper)).toEqual({ gap: 'calc(8 * var(--feige-rpx))', 'justify-content': 'space-between', 'flex-wrap': 'wrap' })
  })

  it('grid：列数跟随 props.columns（回归：不再固定 2 列），子节点平铺为网格直接子元素', () => {
    const wrapper = mountNode({
      id: 'gd1', componentType: 'grid', componentVersion: '1.0.0',
      props: { columns: 3, gap: 12 },
      nodes: [
        { id: 'g1', componentType: 'text', componentVersion: '1.0.0', props: { content: '格子一' } },
        { id: 'g2', componentType: 'text', componentVersion: '1.0.0', props: { content: '格子二' } },
        { id: 'g3', componentType: 'text', componentVersion: '1.0.0', props: { content: '格子三' } },
      ],
    })
    const grid = wrapper.find('.lowcode-layout--grid')
    expect(grid.exists()).toBe(true)
    // 子节点必须是网格元素直接子元素（格子才能落到列轨道上）
    expect(grid.element.children).toHaveLength(3)
    expect(wrapper.text()).toContain('格子三')
    expect(layoutStyleOf(wrapper)['grid-template-columns']).toBe('repeat(3, minmax(0, 1fr))')
  })

  it('card：可选标题 + 子节点；padded=false 去内距', () => {
    const wrapper = mountNode({
      id: 'cd1', componentType: 'card', componentVersion: '1.0.0',
      props: { headerTitle: '推荐卡片', padded: false },
      nodes: [{ id: 'c1', componentType: 'text', componentVersion: '1.0.0', props: { content: '卡片内容' } }],
    })
    expect(wrapper.find('.lowcode-layout--card').exists()).toBe(true)
    expect(wrapper.find('.lowcode-layout__title').text()).toBe('推荐卡片')
    expect(wrapper.text()).toContain('卡片内容')
    expect(layoutStyleOf(wrapper)).toEqual({ padding: '0' })
  })

  it('tabs：页头来自 props.items，激活页本地切换，子节点作为激活页内容', async () => {
    const wrapper = mountNode({
      id: 'tb1', componentType: 'tabs', componentVersion: '1.0.0',
      props: { items: [{ key: 'a', label: '简介' }, { key: 'b', label: '详情' }] },
      nodes: [{ id: 't1', componentType: 'text', componentVersion: '1.0.0', props: { content: '选项卡正文' } }],
    })
    const items = wrapper.findAll('.lowcode-tabs__item')
    expect(items).toHaveLength(2)
    expect(items[0]!.text()).toBe('简介')
    // 默认激活第一项；子节点照常渲染
    expect(items[0]!.classes()).toContain('is-active')
    expect(wrapper.text()).toContain('选项卡正文')

    await items[1]!.trigger('tap')
    expect(wrapper.findAll('.lowcode-tabs__item')[1]!.classes()).toContain('is-active')
    expect(wrapper.findAll('.lowcode-tabs__item')[0]!.classes()).not.toContain('is-active')
  })

  it('collapse：defaultOpen 展开子节点，点击页头可收起/再展开', async () => {
    const wrapper = mountNode({
      id: 'cl1', componentType: 'collapse', componentVersion: '1.0.0',
      props: { title: '报名须知', defaultOpen: true },
      nodes: [{ id: 'cs1', componentType: 'text', componentVersion: '1.0.0', props: { content: '须知正文' } }],
    })
    expect(wrapper.find('.lowcode-collapse__head').exists()).toBe(true)
    expect(wrapper.text()).toContain('须知正文')

    await wrapper.find('.lowcode-collapse__head').trigger('tap')
    expect(wrapper.find('.lowcode-collapse__body').exists()).toBe(false)
    expect(wrapper.text()).not.toContain('须知正文')

    await wrapper.find('.lowcode-collapse__head').trigger('tap')
    expect(wrapper.find('.lowcode-collapse__body').exists()).toBe(true)
    expect(wrapper.text()).toContain('须知正文')
  })

  it('collapse 默认收起（无 defaultOpen）：子节点不渲染，动作/降级机制不受影响', () => {
    const wrapper = mountNode({
      id: 'cl2', componentType: 'collapse', componentVersion: '1.0.0',
      props: { title: '默认收起' },
      nodes: [{ id: 'cs2', componentType: 'text', componentVersion: '1.0.0', props: { content: '被折叠内容' } }],
    })
    expect(wrapper.find('.lowcode-collapse__body').exists()).toBe(false)
    expect(wrapper.text()).not.toContain('被折叠内容')
    expect(wrapper.emitted('render-issue')).toBeUndefined()
  })

  it('布局族嵌套：grid 内嵌 card，子树递归渲染', () => {
    const wrapper = mountNode({
      id: 'gd2', componentType: 'grid', componentVersion: '1.0.0',
      props: { columns: 2 },
      nodes: [
        {
          id: 'cell', componentType: 'card', componentVersion: '1.0.0',
          props: { headerTitle: '格子卡片' },
          nodes: [{ id: 'deep', componentType: 'text', componentVersion: '1.0.0', props: { content: '深层文本' } }],
        },
      ],
    })
    expect(wrapper.find('.lowcode-layout--grid .lowcode-layout--card').exists()).toBe(true)
    expect(wrapper.text()).toContain('深层文本')
  })
})

describe('LowcodeNode 组件族真实挂载（分发器补充分派）', () => {
  it('基础族：badge/spacer/form-input/form-button 逐一挂载并透传 props', () => {
    const badge = mountNode({ id: 'bg1', componentType: 'badge', componentVersion: '1.0.0', props: { text: '新' } })
    expect(badge.find('.lowcode-badge').text()).toBe('新')
    expect(badge.find('.lowcode-badge').classes()).toContain('lowcode-badge--neutral')

    const spacer = mountNode({ id: 'sp1', componentType: 'spacer', componentVersion: '1.0.0', props: {} })
    expect(spacer.find('.lowcode-spacer').exists()).toBe(true)

    const input = mountNode({
      id: 'fi1', componentType: 'form-input', componentVersion: '1.0.0',
      props: { placeholder: '请输入手机号', value: '138', type: 'number', radius: 8, height: 64, fontSize: 28, textAlign: 'left' },
    })
    expect(input.find('.lowcode-form-input').exists()).toBe(true)
    expect(input.find('input').attributes('placeholder')).toBe('请输入手机号')

    const formBtn = mountNode({
      id: 'fb1', componentType: 'form-button', componentVersion: '1.0.0',
      props: { label: '提交报名', fontWeight: '600' },
    })
    expect(formBtn.text()).toContain('提交报名')
  })

  it('form-field 上抛：form-input 声明 fieldKey 时输入事件转发；未声明不转发', async () => {
    const wrapper = mountNode({
      id: 'fi-fk', componentType: 'form-input', componentVersion: '1.0.0',
      props: { fieldKey: 'errandPickupPoint', placeholder: '取件地址' },
    })
    await wrapper.find('input').setValue('宿舍楼 A 栋')
    await flushPromises()
    expect(wrapper.emitted('form-field')).toEqual([[{ nodeId: 'fi-fk', key: 'errandPickupPoint', value: '宿舍楼 A 栋' }]])

    // 未声明 fieldKey：输入不参与表单收集（form-submit 映射的目标字段必须显式声明）
    const bare = mountNode({
      id: 'fi-nofk', componentType: 'form-input', componentVersion: '1.0.0',
      props: { placeholder: '不参与收集' },
    })
    await bare.find('input').setValue('x')
    await flushPromises()
    expect(bare.emitted('form-field')).toBeUndefined()
  })

  it('form-field 上抛：address-picker 声明 fieldKey 时 change 转发地点 label（非枚举 value）', async () => {
    const wrapper = mountNode({
      id: 'ap-fk', componentType: 'address-picker', componentVersion: '1.0.0',
      props: {
        fieldKey: 'errandDeliverToPoint',
        options: [
          { value: 'A1', label: '图书馆' },
          { value: 'A2', label: '一号宿舍楼' },
        ],
      },
    })
    // 选中"图书馆"：change 负载是 (value, label)，收集必须用 label 地点文本而非枚举 value
    const picker = wrapper.findComponent({ name: 'LowcodeAddressPicker' })
    picker.vm.$emit('change', 'A1', '图书馆')
    await flushPromises()
    expect(wrapper.emitted('form-field')).toEqual([[{ nodeId: 'ap-fk', key: 'errandDeliverToPoint', value: '图书馆' }]])
  })

  it('swiper-banner：slides 经 assetArrayProp 透传，autoplay/intervalMs/height 下发', async () => {
    const wrapper = mountNode(
      {
        id: 'sb1', componentType: 'swiper-banner', componentVersion: '1.0.0',
        props: { slides: [{ assetId: 'a1', alt: '一' }, { assetId: 'a2' }], autoplay: true, intervalMs: 3000, height: 240 },
      },
      { resolveAsset: (id: string) => `https://cdn.feige.com/${id}.png` },
    )
    await flushPromises()
    expect(wrapper.find('.lowcode-swiper-banner').exists()).toBe(true)
    expect(wrapper.findAll('.lowcode-swiper-banner image')).toHaveLength(2)
  })

  it('image：fit 显式配置时不再回落 cover', async () => {
    const wrapper = mountNode(
      {
        id: 'i9', componentType: 'image', componentVersion: '1.0.0',
        props: { asset: { assetId: 'fit-1' }, fit: 'contain' },
      },
      { resolveAsset: (id: string) => `https://cdn.feige.com/${id}.png` },
    )
    await flushPromises()
    // fit=contain 经 LowcodeImage 映射为 mode=aspectFit
    expect(wrapper.find('image').attributes('mode')).toBe('aspectFit')
  })

  it('page-header：标题/返回/右侧区渲染，点击统一走 node tap action', async () => {
    const wrapper = mountNode({
      id: 'ph1', componentType: 'page-header', componentVersion: '1.0.0',
      props: { title: '活动详情', rightText: '分享', showBack: true },
      events: [{ event: 'tap', actionId: 'header-zone' }],
    })
    expect(wrapper.text()).toContain('活动详情')
    expect(wrapper.text()).toContain('分享')

    await wrapper.find('.lowcode-page-header__back').trigger('tap')
    expect(wrapper.emitted('action')![0][0]).toMatchObject({ nodeId: 'ph1', actionId: 'header-zone' })
    await wrapper.find('.lowcode-page-header__side--right').trigger('tap')
    expect(wrapper.emitted('action')).toHaveLength(2)
  })

  it('page-footer：footerButtons 归一化（primary/secondary/icon/actionId），按压上抛 action', async () => {
    const wrapper = mountNode({
      id: 'pf1', componentType: 'page-footer', componentVersion: '1.0.0',
      props: {
        buttons: [
          { label: '立即报名', type: 'primary', actionId: 'join' },
          { label: '联系主办方', type: 'secondary', icon: 'chat', actionId: 'chat' },
        ],
        showSafeArea: true,
      },
    })
    const buttons = wrapper.findAll('.lowcode-page-footer__button')
    expect(buttons).toHaveLength(2)
    expect(wrapper.text()).toContain('立即报名')

    await buttons[0]!.trigger('tap')
    expect(wrapper.emitted('action')![0][0]).toMatchObject({ nodeId: 'pf1', actionId: 'join', event: 'tap' })
  })

  it('banner-carousel：bannerImages 透传，autoPlay/showDots 默认开', () => {
    const wrapper = mountNode({
      id: 'bc1', componentType: 'banner-carousel', componentVersion: '1.0.0',
      props: {
        images: [{ url: 'https://img.example/1.png' }, { url: 'https://img.example/2.png', link: '/v2/pages/a' }],
        height: 200, radius: 12,
      },
    })
    expect(wrapper.find('.lowcode-banner-carousel').exists()).toBe(true)
    expect(wrapper.findAll('.lowcode-banner-carousel image')).toHaveLength(2)
  })

  it('quick-entry-grid：quickEntries 归一化，列数/图标大小透传', () => {
    const wrapper = mountNode({
      id: 'qe1', componentType: 'quick-entry-grid', componentVersion: '1.0.0',
      props: {
        entries: [{ icon: '📚', label: '图书馆' }, { icon: '🍜', label: '食堂', link: '/v2/pages/canteen' }],
        columns: 4, iconSize: 48,
      },
    })
    expect(wrapper.find('.lowcode-quick-grid').exists()).toBe(true)
    expect(wrapper.text()).toContain('图书馆')
    expect(wrapper.text()).toContain('食堂')
  })

  it('quick-entry-grid：每格站内 link 上抛 navigate，不再触发整块 tap', async () => {
    const wrapper = mountNode({
      id: 'qe2', componentType: 'quick-entry-grid', componentVersion: '1.0.0',
      props: {
        entries: [{ icon: '📚', label: '图书馆' }, { icon: '🍜', label: '食堂', link: '/v2/pages/canteen' }],
        columns: 4, iconSize: 48,
      },
      events: [{ event: 'tap', actionId: 'open-grid' }],
    })
    const items = wrapper.findAll('.lowcode-quick-grid__item')
    await items[1].trigger('tap')
    expect(wrapper.emitted('navigate')![0][0]).toEqual({ nodeId: 'qe2', url: '/v2/pages/canteen' })
    expect(wrapper.emitted('action')).toBeUndefined()
  })

  it('operation-slot / notice-bar：文案渲染，点击走 node tap action', async () => {
    const slot = mountNode({
      id: 'os1', componentType: 'operation-slot', componentVersion: '1.0.0',
      props: { title: '新生礼包', subtitle: '限时领取', radius: 16 },
      events: [{ event: 'tap', actionId: 'open-slot' }],
    })
    expect(slot.text()).toContain('新生礼包')
    expect(slot.text()).toContain('限时领取')
    await slot.find('.lowcode-operation-slot').trigger('tap')
    expect(slot.emitted('action')![0][0]).toMatchObject({ actionId: 'open-slot' })

    const notice = mountNode({
      id: 'nb1', componentType: 'notice-bar', componentVersion: '1.0.0',
      props: { text: '系统维护通知', scrollable: true },
      events: [{ event: 'tap', actionId: 'open-notice' }],
    })
    expect(notice.text()).toContain('系统维护通知')
    await notice.find('.lowcode-notice-bar').trigger('tap')
    expect(notice.emitted('action')![0][0]).toMatchObject({ actionId: 'open-notice' })
  })

  it('data-list：itemLayout card/plain 切换，items 透传', () => {
    const card = mountNode({
      id: 'dl1', componentType: 'data-list', componentVersion: '1.0.0',
      props: { itemLayout: 'card', showDivider: true, items: [{ title: '条目一' }, { title: '条目二' }] },
    })
    expect(card.find('.lowcode-data-list').exists()).toBe(true)
    expect(card.text()).toContain('条目一')

    const plain = mountNode({
      id: 'dl2', componentType: 'data-list', componentVersion: '1.0.0',
      props: { items: [{ title: '无布局声明' }] },
    })
    expect(plain.text()).toContain('无布局声明')
  })

  it('data-list 整行点击：把被点行数据随 tap 动作上抛（item 参数绑定的运行时来源）', async () => {
    const wrapper = mountNode({
      id: 'dl-row', componentType: 'data-list', componentVersion: '1.0.0',
      props: { items: [{ id: 'listing-1', title: '台灯' }, { id: 'listing-2', title: '教材' }] },
      events: [{ event: 'tap', actionId: 'go-detail' }],
    })
    const rows = wrapper.findAll('.lowcode-data-list__item')
    expect(rows).toHaveLength(2)
    await rows[1].trigger('tap')
    const actions = (wrapper.emitted('action') ?? []).map((args) => args[0]) as Array<{ actionId: string; item?: Record<string, unknown> }>
    expect(actions[0]).toMatchObject({ actionId: 'go-detail', item: { id: 'listing-2', title: '教材' } })
  })

  it('help-faq-list：同源 12 条 FAQ 挂载，展开后提问把 actionId/item 冒泡给页面执行器', async () => {
    setLocale('zh-CN')
    const wrapper = mountNode({
      id: 'hf1', componentType: 'help-faq-list', componentVersion: '1.0.0',
      props: { showSearch: true, showCategories: true, showAsk: true },
      events: [{ event: 'tap', actionId: 'open-feedback-about' }],
    })
    expect(wrapper.find('.lowcode-help-faq').exists()).toBe(true)
    expect(wrapper.findAll('.lowcode-help-faq__question')).toHaveLength(12)

    await wrapper.findAll('.lowcode-help-faq__question')[0].trigger('tap')
    await nextTick()
    await wrapper.find('.lowcode-help-faq__ask').trigger('tap')
    await nextTick()

    const actions = wrapper.emitted('action') ?? []
    expect(actions).toHaveLength(1)
    expect(actions[0][0]).toMatchObject({
      nodeId: 'hf1', actionId: 'open-feedback-about', event: 'tap',
      item: { category: 'OTHER' },
    })
    expect((actions[0][0] as unknown as { item: { question: string } }).item.question).not.toBe('')
  })

  it('errand-order-card：真实订单行挂载，点卡片把 nodeId + 订单 id 冒泡给页面执行器', async () => {
    setLocale('zh-CN')
    const wrapper = mountNode({
      id: 'eo1', componentType: 'errand-order-card', componentVersion: '1.0.0',
      props: {
        items: [{
          id: 'ord-1', state: 'PAID', serviceType: 'PICKUP_PACKAGE',
          rewardAmountMinor: 1200, currency: 'CNY', pickupLocation: '东门驿站',
          itemType: 'DOCUMENT', publisher: { handle: 'pub-1' },
        }],
        showRiderNet: true, showLocations: true,
      },
      events: [{ event: 'tap', actionId: 'open-order-detail' }],
    })
    expect(wrapper.find('.lowcode-errand-order').exists()).toBe(true)
    expect(wrapper.findAll('.lowcode-errand-order__card')).toHaveLength(1)
    await wrapper.find('.lowcode-errand-order__card').trigger('tap')

    const actions = wrapper.emitted('action') ?? []
    expect(actions).toHaveLength(1)
    expect(actions[0][0]).toMatchObject({
      nodeId: 'eo1', actionId: 'open-order-detail', event: 'tap',
      item: { id: 'ord-1' },
    })
  })

  it('secondhand-order-card：真实订单行挂载，点卡片把 nodeId + 订单 id 冒泡给页面执行器', async () => {
    setLocale('zh-CN')
    const wrapper = mountNode({
      id: 'sho1', componentType: 'secondhand-order-card', componentVersion: '1.0.0',
      props: {
        items: [{
          id: 'sh-1', orderNo: 'SH001', listingTitle: '山地车', state: 'SHIPPED',
          amountMinor: 12800, currency: 'CNY', deliveryMode: 'EXPRESS', trackingNo: 'SF1',
          buyer: { handle: 'buyer-1' }, seller: { handle: 'seller-1' },
        }],
        showOrderNo: true, showDelivery: true,
      },
      events: [{ event: 'tap', actionId: 'open-order-native' }],
    })
    expect(wrapper.find('.lowcode-secondhand-order').exists()).toBe(true)
    expect(wrapper.findAll('.lowcode-secondhand-order__card')).toHaveLength(1)
    await wrapper.find('.lowcode-secondhand-order__card').trigger('tap')

    const actions = wrapper.emitted('action') ?? []
    expect(actions).toHaveLength(1)
    expect(actions[0][0]).toMatchObject({
      nodeId: 'sho1', actionId: 'open-order-native', event: 'tap',
      item: { id: 'sh-1' },
    })
  })

  it('rider-onboarding-card：资格/档案/收益真实字段渲染，点卡片把 nodeId 冒泡给页面执行器', async () => {
    setLocale('zh-CN')
    const wrapper = mountNode({
      id: 'rid1', componentType: 'rider-onboarding-card', componentVersion: '1.0.0',
      props: {
        state: 'ACTIVE', online: true, serviceAreas: ['东区'], completedCount: 12,
        eligible: true, requiredDocuments: ['STUDENT_CARD'], submittedDocuments: ['STUDENT_CARD'],
        today: { completedCount: 2, incomeMinor: 3000, currency: 'CNY' },
      },
      events: [{ event: 'tap', actionId: 'open-onboarding-native' }],
    })
    expect(wrapper.find('.lowcode-rider-onboarding').exists()).toBe(true)
    const text = wrapper.find('.lowcode-rider-onboarding__card').text()
    expect(text).toContain('正常接单')
    expect(text).toContain('东区')
    expect(text).toContain('学生证')
    expect(text).toContain('¥30.00')
    expect(text).not.toContain('ACTIVE')
    await wrapper.find('.lowcode-rider-onboarding__card').trigger('tap')

    const actions = wrapper.emitted('action') ?? []
    expect(actions).toHaveLength(1)
    expect(actions[0][0]).toMatchObject({
      nodeId: 'rid1', actionId: 'open-onboarding-native', event: 'tap',
      item: { state: 'ACTIVE', eligible: true },
    })
  })

  it('wallet-ledger-list：账本条目按方向/余额渲染，不是通用 data-list 平铺', () => {
    const wrapper = mountNode({
      id: 'wl1', componentType: 'wallet-ledger-list', componentVersion: '1.0.0',
      props: {
        title: '账单',
        account: { currency: 'CNY', availableAmountMinor: 10000, frozenAmountMinor: 500 },
        items: [
          { entryId: 'e1', category: 'TOP_UP', direction: 'IN', amountMinor: 1200, currency: 'CNY', balanceAfterMinor: 10000 },
          { entryId: 'e2', category: 'PAYMENT', direction: 'OUT', amountMinor: 500, currency: 'CNY', balanceAfterMinor: 9500 },
        ],
      },
    })
    expect(wrapper.find('.lowcode-wallet-ledger').exists()).toBe(true)
    expect(wrapper.text()).toContain('账单')
    expect(wrapper.text()).toContain('可用余额')
    expect(wrapper.text()).toContain('¥100.00')
    expect(wrapper.text()).toContain('+¥12.00')
    expect(wrapper.text()).toContain('-¥5.00')
    expect(wrapper.text()).toContain('余额 ¥100.00')
    expect(wrapper.find('.lowcode-data-list').exists()).toBe(false)
  })

  it('data-card：title/name 回落与默认文案，description/status 元信息', () => {
    const full = mountNode({
      id: 'dc1', componentType: 'data-card', componentVersion: '1.0.0',
      props: { padded: true, data: { title: '订单中心', description: '查看全部订单', status: '已完成' } },
    })
    expect(full.text()).toContain('订单中心')
    expect(full.text()).toContain('查看全部订单')
    expect(full.text()).toContain('已完成')

    const fallback = mountNode({
      id: 'dc2', componentType: 'data-card', componentVersion: '1.0.0',
      props: { data: { name: '姓名回落' } },
    })
    expect(fallback.text()).toContain('姓名回落')

    const empty = mountNode({ id: 'dc3', componentType: 'data-card', componentVersion: '1.0.0', props: {} })
    expect(empty.text()).toContain('数据卡片')
  })

  it('状态族：empty-state/loading-state/error-state/load-more 各自默认与显式文案', () => {
    const empty = mountNode({
      id: 'es1', componentType: 'empty-state', componentVersion: '1.0.0',
      props: { title: '暂无数据', description: '下拉刷新试试' },
    })
    expect(empty.text()).toContain('暂无数据')
    expect(empty.text()).toContain('下拉刷新试试')

    const emptyNoDesc = mountNode({
      id: 'es2', componentType: 'empty-state', componentVersion: '1.0.0', props: { title: '空空如也' },
    })
    expect(emptyNoDesc.find('.lowcode-state__description').exists()).toBe(false)

    const loading = mountNode({ id: 'ls1', componentType: 'loading-state', componentVersion: '1.0.0', props: {} })
    expect(loading.text()).toContain('加载中…')

    const error = mountNode({
      id: 'er1', componentType: 'error-state', componentVersion: '1.0.0',
      props: { title: '加载失败', retryable: true },
    })
    expect(error.text()).toContain('加载失败')
    expect(error.text()).toContain('点击重试')

    const exhausted = mountNode({
      id: 'lm1', componentType: 'load-more', componentVersion: '1.0.0',
      props: { state: 'exhausted', exhaustedText: '到底了' },
    })
    expect(exhausted.text()).toContain('到底了')

    const more = mountNode({ id: 'lm2', componentType: 'load-more', componentVersion: '1.0.0', props: {} })
    expect(more.text()).toContain('加载更多')
  })

  it('load-more：点击上抛 sourceId 取下一页，同时照常发一次 tap 动作（不重复触发）', async () => {
    const wrapper = mountNode({
      id: 'lm3', componentType: 'load-more', componentVersion: '1.0.0',
      props: { sourceId: 'ds-search-contents' },
      events: [{ event: 'tap', actionId: 'track-loadmore' }],
    })
    await wrapper.find('.lowcode-load-more').trigger('tap')
    const more = wrapper.emitted('load-more')
    expect(more).toHaveLength(1)
    expect((more![0][0] as { sourceId: string }).sourceId).toBe('ds-search-contents')
    const actions = wrapper.emitted('action')
    expect(actions).toHaveLength(1)
    expect((actions![0][0] as { actionId: string }).actionId).toBe('track-loadmore')
  })

  it('load-more 空结果 hidden：走本分支被 v-show 隐藏，不能掉进未知节点 fallback', () => {
    const wrapper = mountNode({
      id: 'lm4', componentType: 'load-more', componentVersion: '1.0.0',
      props: { hidden: true, sourceId: 'ds-search-contents' },
    })
    expect(wrapper.find('.lowcode-node__fallback').exists()).toBe(false)
    expect((wrapper.find('.lowcode-load-more').element as HTMLElement).style.display).toBe('none')
  })

  it('activity-entry：封面 asset 渲染 + 默认标题', async () => {
    const withCover = mountNode(
      {
        id: 'ae1', componentType: 'activity-entry', componentVersion: '1.0.0',
        props: { title: '校园马拉松', entryActionKey: 'join', coverAssetId: 'cover-1' },
      },
      { resolveAsset: (id: string) => `https://cdn.feige.com/${id}.png` },
    )
    await flushPromises()
    expect(withCover.text()).toContain('校园马拉松')
    expect(withCover.find('image').exists()).toBe(true)

    const noCover = mountNode({
      id: 'ae2', componentType: 'activity-entry', componentVersion: '1.0.0',
      props: { title: '无封面入口', entryActionKey: 'join' },
    })
    expect(noCover.text()).toContain('无封面入口')
    expect(noCover.find('image').exists()).toBe(false)
  })

  it('activity-countdown：未来时间倒计时，过期显示已结束', () => {
    const future = mountNode({
      id: 'ac1', componentType: 'activity-countdown', componentVersion: '1.0.0',
      props: { endsAt: new Date(Date.now() + 3_600_000).toISOString(), prefixText: '距结束 ' },
    })
    expect(future.text()).toContain('距结束 ')
    expect(future.text()).toMatch(/\d{2}:\d{2}:\d{2}/)

    const past = mountNode({
      id: 'ac2', componentType: 'activity-countdown', componentVersion: '1.0.0',
      props: { endsAt: new Date(Date.now() - 3_600_000).toISOString() },
    })
    expect(past.text()).toContain('已结束')
  })

  it('受控入口：login-gate/signup-entry/product-purchase-entry 文案', () => {
    const login = mountNode({
      id: 'lg1', componentType: 'login-gate', componentVersion: '1.0.0',
      props: { gateActionKey: 'do-login', hint: '登录后查看更多' },
    })
    expect(login.text()).toContain('请先登录')
    expect(login.text()).toContain('登录后查看更多')

    const signup = mountNode({
      id: 'se1', componentType: 'signup-entry', componentVersion: '1.0.0',
      props: { label: '立即报名', signupActionKey: 'do-signup' },
    })
    expect(signup.text()).toContain('立即报名')

    const purchase = mountNode({
      id: 'pp1', componentType: 'product-purchase-entry', componentVersion: '1.0.0',
      props: { label: '立即购买', purchaseActionKey: 'do-buy' },
    })
    expect(purchase.text()).toContain('立即购买')
  })

  it('product-info：sellingPoints 归一化，显示开关与行数透传', () => {
    const wrapper = mountNode({
      id: 'pi1', componentType: 'product-info', componentVersion: '1.0.0',
      props: { title: '限量球鞋', sellingPoints: ['正品保证', '顺丰包邮'], showSellingPoints: true, titleLines: 2 },
    })
    expect(wrapper.find('.lowcode-product-info').exists()).toBe(true)
    expect(wrapper.text()).toContain('限量球鞋')
    expect(wrapper.text()).toContain('正品保证')
  })

  it('product-gallery：images 经 assetArrayProp 归一化', async () => {
    const wrapper = mountNode(
      {
        id: 'pg1', componentType: 'product-gallery', componentVersion: '1.0.0',
        props: { images: [{ assetId: 'g1' }, { assetId: 'g2', alt: '图二' }], showThumbs: true, autoplay: false },
      },
      { resolveAsset: (id: string) => `https://cdn.feige.com/${id}.png` },
    )
    await flushPromises()
    expect(wrapper.find('.lowcode-product-gallery').exists()).toBe(true)
    expect(wrapper.findAll('.lowcode-product-gallery__item')).toHaveLength(2)
  })

  it('native-order-status：默认标签 + 时间线条目三种回落', () => {
    const wrapper = mountNode({
      id: 'nos1', componentType: 'native-order-status', componentVersion: '1.0.0',
      props: {
        showTimeline: true,
        timeline: [{ id: '1', label: '已下单' }, { id: '2', status: 'SHIPPED' }, { id: '3' }],
      },
    })
    expect(wrapper.text()).toContain('订单状态')
    expect(wrapper.text()).toContain('已下单')
    expect(wrapper.text()).toContain('SHIPPED')

    const withLabel = mountNode({
      id: 'nos2', componentType: 'native-order-status', componentVersion: '1.0.0',
      props: { statusLabel: '配送中', timeline: [] },
    })
    expect(withLabel.text()).toContain('配送中')
  })

  it('activity-entry 点击：entryActionKey 作为预设动作触发（事件系统 tap 优先）', async () => {
    const noEvent = mountNode({
      id: 'ae3', componentType: 'activity-entry', componentVersion: '1.0.0',
      props: { title: '校园马拉松', entryActionKey: 'join-race', coverAssetId: 'cover-1' },
    })
    await noEvent.find('.lowcode-business-entry').trigger('tap')
    expect(noEvent.emitted('action')![0][0]).toMatchObject({ nodeId: 'ae3', actionId: 'join-race' })

    const withEvent = mountNode({
      id: 'ae4', componentType: 'activity-entry', componentVersion: '1.0.0',
      props: { title: '校园马拉松', entryActionKey: 'join-race' },
      events: [{ event: 'tap', actionId: 'custom-open' }],
    })
    await withEvent.find('.lowcode-business-entry').trigger('tap')
    expect(withEvent.emitted('action')![0][0]).toMatchObject({ nodeId: 'ae4', actionId: 'custom-open' })
  })

  it('受控入口点击：actionKey 预设动作；events tap 优先；requireVerified 显示实名角标', async () => {
    const gate = mountNode({
      id: 'lg2', componentType: 'login-gate', componentVersion: '1.0.0',
      props: { gateActionKey: 'do-login', hint: '登录后查看更多' },
    })
    await gate.find('.lowcode-controlled-entry').trigger('tap')
    expect(gate.emitted('action')![0][0]).toMatchObject({ nodeId: 'lg2', actionId: 'do-login' })

    const signup = mountNode({
      id: 'se2', componentType: 'signup-entry', componentVersion: '1.0.0',
      props: { label: '立即报名', signupActionKey: 'do-signup', requireVerified: true },
    })
    expect(signup.text()).toContain('需实名')
    await signup.find('.lowcode-controlled-entry').trigger('tap')
    expect(signup.emitted('action')![0][0]).toMatchObject({ nodeId: 'se2', actionId: 'do-signup' })

    const purchase = mountNode({
      id: 'pp2', componentType: 'product-purchase-entry', componentVersion: '1.0.0',
      props: { label: '立即购买', purchaseActionKey: 'do-buy' },
      events: [{ event: 'tap', actionId: 'events-first' }],
    })
    await purchase.find('.lowcode-controlled-entry').trigger('tap')
    expect(purchase.emitted('action')![0][0]).toMatchObject({ nodeId: 'pp2', actionId: 'events-first' })
  })

  it('native-order-status：showTimeline=false 隐藏时间线', () => {
    const wrapper = mountNode({
      id: 'nos3', componentType: 'native-order-status', componentVersion: '1.0.0',
      props: { showTimeline: false, timeline: [{ id: '1', label: '已下单' }] },
    })
    expect(wrapper.text()).toContain('订单状态')
    expect(wrapper.text()).not.toContain('已下单')
  })

  it('container.minHeight / divider.inset：节点级字段真生效', () => {
    const container = mountNode({
      id: 'c1', componentType: 'container', componentVersion: '1.0.0',
      props: { direction: 'vertical', minHeight: 240 },
    })
    const containerEl = container.find('.lowcode-layout--container')
    expect(containerEl.attributes('style')).toContain('calc(240 * var(--feige-rpx))')

    const divider = mountNode({
      id: 'd1', componentType: 'divider', componentVersion: '1.0.0',
      props: { orientation: 'horizontal', inset: true },
    })
    expect(divider.find('.lowcode-divider').exists(), 'inset 接 bool 后 divider 正常渲染（此前 number 传参导致 invalid-props fallback）').toBe(true)
  })
  it('post-card：计数缺省回落 0，卡片点击走 node tap action', async () => {
    const wrapper = mountNode({
      id: 'pc1', componentType: 'post-card', componentVersion: '1.0.0',
      props: { authorName: '小明', content: '今天天气不错', time: '3分钟前' },
      events: [{ event: 'tap', actionId: 'open-post' }],
    })
    expect(wrapper.find('.lowcode-post-card').exists()).toBe(true)
    expect(wrapper.text()).toContain('今天天气不错')
    await wrapper.find('.lowcode-post-card').trigger('tap')
    expect(wrapper.emitted('action')![0][0]).toMatchObject({ nodeId: 'pc1', actionId: 'open-post' })
  })

  it('order-card：price=0 正常渲染零价', () => {
    const wrapper = mountNode({
      id: 'oc1', componentType: 'order-card', componentVersion: '1.0.0',
      props: { orderNo: 'NO-1', status: '待支付', productTitle: '二手吉他', price: 0 },
    })
    expect(wrapper.find('.lowcode-order-card').exists()).toBe(true)
    expect(wrapper.text()).toContain('¥0')
  })

  it('user-card：卡片与关注按钮分别上抛，均走 node tap action', async () => {
    const wrapper = mountNode({
      id: 'uc1', componentType: 'user-card', componentVersion: '1.0.0',
      props: { name: '小红', isVerified: true, bio: '爱摄影', followStatus: '关注' },
      events: [{ event: 'tap', actionId: 'user-zone' }],
    })
    expect(wrapper.find('.lowcode-user-card').exists()).toBe(true)
    expect(wrapper.text()).toContain('✓')

    await wrapper.find('.lowcode-user-card__button').trigger('tap')
    expect(wrapper.emitted('action')![0][0]).toMatchObject({ nodeId: 'uc1', actionId: 'user-zone' })
    await wrapper.find('.lowcode-user-card').trigger('tap')
    expect(wrapper.emitted('action')).toHaveLength(2)
  })

  it('topic-chip/price-tag/status-pill：缺省 tone/unit 回落', () => {
    const chip = mountNode({
      id: 'tc1', componentType: 'topic-chip', componentVersion: '1.0.0', props: { name: '校园话题', count: 12 },
    })
    expect(chip.text()).toContain('校园话题')

    const price = mountNode({
      id: 'pt1', componentType: 'price-tag', componentVersion: '1.0.0', props: { price: 99, unit: '起' },
    })
    expect(price.text()).toContain('99')

    const pill = mountNode({
      id: 'sp1', componentType: 'status-pill', componentVersion: '1.0.0', props: { text: '进行中' },
    })
    expect(pill.find('.lowcode-status-pill').classes()).toContain('lowcode-status-pill--neutral')
  })

  it('stats-row：stats 透传，layout 缺省 horizontal', () => {
    const wrapper = mountNode({
      id: 'sr1', componentType: 'stats-row', componentVersion: '1.0.0',
      props: { stats: [{ value: '128', label: '帖子' }, { value: '36', label: '关注' }] },
    })
    expect(wrapper.find('.lowcode-stats-row').classes()).toContain('lowcode-stats-row--horizontal')
    expect(wrapper.text()).toContain('帖子')
  })

  it('布局样式回落：stack 未知 align / row 未知 justify 原样透传', () => {
    const stack = mountNode({
      id: 'st9', componentType: 'stack', componentVersion: '1.0.0',
      props: { align: 'baseline' },
      nodes: [{ id: 's9', componentType: 'text', componentVersion: '1.0.0', props: { content: 'x' } }],
    })
    expect((stack.vm as unknown as { childrenLayoutStyle: Record<string, string> }).childrenLayoutStyle['align-items']).toBe('baseline')

    const row = mountNode({
      id: 'rw9', componentType: 'row', componentVersion: '1.0.0',
      props: { justify: 'space-around' },
      nodes: [{ id: 'r9', componentType: 'text', componentVersion: '1.0.0', props: { content: 'y' } }],
    })
    expect((row.vm as unknown as { childrenLayoutStyle: Record<string, string> }).childrenLayoutStyle['justify-content']).toBe('space-around')
  })

  it('tabs 空 items：激活 key 回落空串不崩', () => {
    const wrapper = mountNode({
      id: 'tb9', componentType: 'tabs', componentVersion: '1.0.0',
      props: { items: [] },
      nodes: [{ id: 't9', componentType: 'text', componentVersion: '1.0.0', props: { content: '空页正文' } }],
    })
    expect(wrapper.findAll('.lowcode-tabs__item')).toHaveLength(0)
    expect(wrapper.text()).toContain('空页正文')
  })

  it('longpress 不在 manifest 白名单：不产生 action', async () => {
    const wrapper = mountNode({
      id: 'lp1', componentType: 'text', componentVersion: '1.0.0',
      props: { content: '长按我' },
      events: [{ event: 'long-press', actionId: 'lp-hack' }],
    })
    await wrapper.find('.lowcode-node').trigger('longpress')
    expect(wrapper.emitted('action')).toBeUndefined()
  })

  it('asset 解析失败经分发器上报 render-issue(kind=asset)', async () => {
    const wrapper = mountNode(
      { id: 'i8', componentType: 'image', componentVersion: '1.0.0', props: { asset: { assetId: 'broken' } } },
      { resolveAsset: () => '' },
    )
    await flushPromises()
    const issues = (wrapper.emitted('render-issue') ?? []).map((args) => args[0]) as Array<{ kind: string }>
    expect(issues.some((issue) => issue.kind === 'asset')).toBe(true)
  })
})

describe('LowcodeNode 编辑器壳层交互补充分派', () => {
  it('shell click → shell-tap；dragstart → shell-dragstart 并写入 dataTransfer', async () => {
    const wrapper = mountNode(
      { id: 'box', componentType: 'container', componentVersion: '1.0.0', props: { direction: 'vertical' } },
      { editorShell: true, parentNodeId: 'region-1' },
    )
    const shell = wrapper.find('.preview-node-shell')

    // click（非 tap）：壳层点选链路
    const clickEvent = new Event('click', { bubbles: true, cancelable: true })
    shell.element.dispatchEvent(clickEvent)
    await flushPromises()
    expect(wrapper.emitted('shell-tap')![0][0]).toEqual({ nodeId: 'box', parentNodeId: 'region-1' })

    // dragstart：HTML5 树序拖放起点，dataTransfer 写入节点 id
    const startEvent = new Event('dragstart', { bubbles: true, cancelable: true })
    Object.defineProperty(startEvent, 'dataTransfer', { value: { setData: vi.fn() } })
    shell.element.dispatchEvent(startEvent)
    await flushPromises()
    expect(wrapper.emitted('shell-dragstart')![0][0]).toEqual({ nodeId: 'box' })
  })

  it('按住 Ctrl/Meta/Shift 点选 → shell-tap 携带 additive（普通点选不带，保持消息形状）', async () => {
    const wrapper = mountNode(
      { id: 'box', componentType: 'container', componentVersion: '1.0.0', props: { direction: 'vertical' } },
      { editorShell: true, parentNodeId: 'region-1' },
    )
    const shell = wrapper.find('.preview-node-shell')

    shell.element.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true, ctrlKey: true }))
    await flushPromises()
    expect(wrapper.emitted('shell-tap')![0][0]).toEqual({ nodeId: 'box', parentNodeId: 'region-1', additive: true })

    shell.element.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true, shiftKey: true }))
    await flushPromises()
    expect(wrapper.emitted('shell-tap')![1][0]).toEqual({ nodeId: 'box', parentNodeId: 'region-1', additive: true })

    shell.element.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true }))
    await flushPromises()
    expect(wrapper.emitted('shell-tap')![2][0]).toEqual({ nodeId: 'box', parentNodeId: 'region-1' })
  })

  it('非容器节点 dragover 下半部：落到父级之后（beforeNodeId 取 nextSiblingId）', async () => {
    const wrapper = mountNode(
      { id: 'leaf', componentType: 'text', componentVersion: '1.0.0', props: { content: '叶子' } },
      { editorShell: true, parentNodeId: 'region-1', nextSiblingId: 'after-me' },
    )
    const shell = wrapper.find('.preview-node-shell')
    const dragoverAt = async (clientY: number): Promise<void> => {
      const event = new Event('dragover', { bubbles: true, cancelable: true })
      Object.defineProperty(event, 'clientY', { value: clientY })
      shell.element.dispatchEvent(event)
      await flushPromises()
    }
    await dragoverAt(10)
    expect(
      (wrapper.emitted('shell-dragover') ?? []).map((args) => args[0])[0],
    ).toEqual({ nodeId: 'leaf', parentNodeId: 'region-1', targetParentId: 'region-1', beforeNodeId: 'after-me' })
  })

  it('容器 dragover 下半部：is-drop-into 高亮类随落点开合', async () => {
    const wrapper = mountNode(
      {
        id: 'box', componentType: 'container', componentVersion: '1.0.0', props: { direction: 'vertical' },
        nodes: [{ id: 'in1', componentType: 'text', componentVersion: '1.0.0', props: { content: '子' } }],
      },
      { editorShell: true, parentNodeId: 'region-1' },
    )
    const shell = wrapper.find('.preview-node-shell')
    const dragoverAt = async (clientY: number): Promise<void> => {
      const event = new Event('dragover', { bubbles: true, cancelable: true })
      Object.defineProperty(event, 'clientY', { value: clientY })
      shell.element.dispatchEvent(event)
      await flushPromises()
    }
    await dragoverAt(10) // 下半部落容器 → beforeNodeId null → 高亮
    expect(shell.classes()).toContain('is-drop-into')
    await dragoverAt(-10) // 上半部 → 取消高亮
    expect(shell.classes()).not.toContain('is-drop-into')
  })

  it('移动手柄：未声明坐标时回落实测 offset（jsdom=0），仍按增量发事件', async () => {
    const wrapper = mountNode(
      {
        id: 'canvas', componentType: 'container', componentVersion: '1.0.0', props: { direction: 'absolute' },
        nodes: [{ id: 'free', componentType: 'text', componentVersion: '1.0.0', props: { content: '无坐标' } }],
      },
      { editorShell: true, parentNodeId: 'region-1' },
    )
    const childRoot = wrapper.find('[data-node-id="free"]')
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
    await mouseAt('mousemove', 30, 20)
    await mouseAt('mouseup', 30, 20)
    const moves = (wrapper.emitted('shell-absolute-move') ?? []).map((args) => args[0])
    expect(moves).toEqual([{ nodeId: 'free', left: '30px', top: '20px' }])
  })

  it('缩放手柄：未声明尺寸时回落实测 rect（jsdom=0），最小 40/24 兜底', async () => {
    const wrapper = mountNode(
      {
        id: 'box', componentType: 'container', componentVersion: '1.0.0', props: { direction: 'vertical' },
        nodes: [{ id: 'in1', componentType: 'text', componentVersion: '1.0.0', props: { content: '子' } }],
      },
      { editorShell: true, parentNodeId: 'region-1' },
    )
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
    await mouseAt('mousemove', 10, 5) // 0+10 与 0+5 均小于最小阈值 → 走最小兜底
    await mouseAt('mouseup', 10, 5)
    const resizes = (wrapper.emitted('shell-resize') ?? []).map((args) => args[0])
    expect(resizes).toEqual([{ nodeId: 'box', width: '40px', height: '24px' }])
  })

  it('缩放手柄：按下后无位移直接抬起 → 无草稿不发 shell-resize', async () => {
    const wrapper = mountNode(
      {
        id: 'box', componentType: 'container', componentVersion: '1.0.0', props: { direction: 'vertical' },
        nodes: [{ id: 'in1', componentType: 'text', componentVersion: '1.0.0', props: { content: '子' } }],
      },
      { editorShell: true, parentNodeId: 'region-1' },
    )
    const parentRoot = wrapper.find('[data-node-id="box"]')
    const handleEl = Array.from(parentRoot.element.children)
      .find((el) => el.classList.contains('preview-node-resize'))
    const mouseAt = async (type: string, x: number, y: number): Promise<void> => {
      const target = type === 'mousedown' ? handleEl! : document
      const event = new Event(type, { bubbles: true, cancelable: true })
      Object.defineProperty(event, 'clientX', { value: x })
      Object.defineProperty(event, 'clientY', { value: y })
      target.dispatchEvent(event)
      await flushPromises()
    }
    await mouseAt('mousedown', 0, 0)
    await mouseAt('mouseup', 0, 0) // 中间无 mousemove → resizeDraft 为 null → 早退
    expect(wrapper.emitted('shell-resize')).toBeUndefined()
  })

  it('view 重算但 status/styleIssues 不变：watch 早退，不重复上报', async () => {
    const wrapper = mountNode({ id: 'w1', componentType: 'text', componentVersion: '1.0.0', props: { content: '一' } })
    expect(wrapper.emitted('render-issue')).toBeUndefined()
    await wrapper.setProps({
      node: nodeOf({ id: 'w1', componentType: 'text', componentVersion: '1.0.0', props: { content: '二' } }),
    })
    expect(wrapper.text()).toContain('二')
    expect(wrapper.emitted('render-issue')).toBeUndefined()
  })

  it('无 events 的节点 tap：fire 缺 actionId 早退，不产生 action', async () => {
    const wrapper = mountNode({ id: 'n1', componentType: 'text', componentVersion: '1.0.0', props: { content: '点我' } })
    await wrapper.find('.lowcode-node').trigger('tap')
    expect(wrapper.emitted('action')).toBeUndefined()
  })
})

describe('LowcodeNode 子节点事件沿递归链冒泡（三种子节点渲染块）', () => {
  /** 在子壳层上派发 click/dragstart/dragover/drop，验证 7 类事件逐类上抛。 */
  async function exerciseChildShellEvents(wrapper: ReturnType<typeof mount>, childId: string): Promise<void> {
    const childShell = wrapper.findAll(`[data-node-id="${childId}"]`)[0]
    expect(childShell).toBeDefined()

    const clickEvent = new Event('click', { bubbles: true, cancelable: true })
    childShell.element.dispatchEvent(clickEvent)
    await flushPromises()

    const startEvent = new Event('dragstart', { bubbles: true, cancelable: true })
    Object.defineProperty(startEvent, 'dataTransfer', { value: { setData: vi.fn() } })
    childShell.element.dispatchEvent(startEvent)
    await flushPromises()

    const overEvent = new Event('dragover', { bubbles: true, cancelable: true })
    Object.defineProperty(overEvent, 'clientY', { value: 10 })
    childShell.element.dispatchEvent(overEvent)
    await flushPromises()

    const dropEvent = new Event('drop', { bubbles: true, cancelable: true })
    Object.defineProperty(dropEvent, 'clientY', { value: 10 })
    childShell.element.dispatchEvent(dropEvent)
    await flushPromises()
  }

  function assertBubbled(wrapper: ReturnType<typeof mount>): void {
    const emitted = (name: string): unknown[] => (wrapper.emitted(name) ?? []).map((args) => args[0])
    expect(emitted('action').length).toBeGreaterThan(0)
    expect(emitted('render-issue').some((p) => (p as { kind: string }).kind === 'unknown-type')).toBe(true)
    expect(emitted('shell-tap').length).toBeGreaterThan(0)
    expect(emitted('shell-dragstart').length).toBeGreaterThan(0)
    expect(emitted('shell-dragover').length).toBeGreaterThan(0)
    expect(emitted('shell-drop').length).toBeGreaterThan(0)
  }

  it('container 块：子节点 action/render-issue/shell-* 逐类冒泡到根', async () => {
    const wrapper = mountNode(
      {
        id: 'box', componentType: 'container', componentVersion: '1.0.0',
        props: { direction: 'vertical' },
        nodes: [
          { id: 'cbtn', componentType: 'button', componentVersion: '1.0.0', props: { label: '子按钮' }, events: [{ event: 'tap', actionId: 'child-act' }] },
          { id: 'cleaf', componentType: 'text', componentVersion: '1.0.0', props: { content: '叶子' } },
          { id: 'cghost', componentType: 'image-banner', componentVersion: '1.0.0', props: {} },
        ],
      },
      { editorShell: true, parentNodeId: 'region-1' },
    )
    await wrapper.find('.lowcode-layout--container .lowcode-button').trigger('tap')
    await exerciseChildShellEvents(wrapper, 'cleaf')
    assertBubbled(wrapper)
  })

  it('collapse 块：子节点 action/render-issue/shell-* 逐类冒泡到根', async () => {
    const wrapper = mountNode(
      {
        id: 'cl', componentType: 'collapse', componentVersion: '1.0.0',
        props: { title: '折叠', defaultOpen: true },
        nodes: [
          { id: 'xbtn', componentType: 'button', componentVersion: '1.0.0', props: { label: '折叠内按钮' }, events: [{ event: 'tap', actionId: 'in-collapse' }] },
          { id: 'xleaf', componentType: 'text', componentVersion: '1.0.0', props: { content: '折叠叶子' } },
          { id: 'xghost', componentType: 'image-banner', componentVersion: '1.0.0', props: {} },
        ],
      },
      { editorShell: true, parentNodeId: 'region-1' },
    )
    expect(wrapper.find('.lowcode-collapse__body').exists()).toBe(true)
    await wrapper.find('.lowcode-collapse__body .lowcode-button').trigger('tap')
    await exerciseChildShellEvents(wrapper, 'xleaf')
    assertBubbled(wrapper)
  })

  it('layout 块（grid）：子节点 action/render-issue/shell-* 逐类冒泡到根', async () => {
    const wrapper = mountNode(
      {
        id: 'gd', componentType: 'grid', componentVersion: '1.0.0',
        props: { columns: 2 },
        nodes: [
          { id: 'gbtn', componentType: 'button', componentVersion: '1.0.0', props: { label: '格子按钮' }, events: [{ event: 'tap', actionId: 'in-grid' }] },
          { id: 'gleaf', componentType: 'text', componentVersion: '1.0.0', props: { content: '格子叶子' } },
          { id: 'gghost', componentType: 'image-banner', componentVersion: '1.0.0', props: {} },
        ],
      },
      { editorShell: true, parentNodeId: 'region-1' },
    )
    await wrapper.find('.lowcode-layout--grid .lowcode-button').trigger('tap')
    await exerciseChildShellEvents(wrapper, 'gleaf')
    assertBubbled(wrapper)
  })
})

describe('LowcodeNode props 缺省回落与壳层空值分支补测', () => {
  it('props 缺省：icon 无 size / form-input 无 type 各走默认', () => {
    const icon = mountNode({ id: 'ic9', componentType: 'icon', componentVersion: '1.0.0', props: { iconKey: 'star' } })
    expect(icon.text()).toContain('★')

    const input = mountNode({ id: 'fi9', componentType: 'form-input', componentVersion: '1.0.0', props: {} })
    expect(input.find('.lowcode-form-input').exists()).toBe(true)
  })

  it('tabs 条目无 key/label：键回落空串，标题回落 key', async () => {
    const wrapper = mountNode({
      id: 'tb8', componentType: 'tabs', componentVersion: '1.0.0',
      props: { items: [{ label: '仅文案' }] },
      nodes: [{ id: 't8', componentType: 'text', componentVersion: '1.0.0', props: { content: '无 key 正文' } }],
    })
    const items = wrapper.findAll('.lowcode-tabs__item')
    expect(items).toHaveLength(1)
    expect(items[0]!.text()).toBe('仅文案')
    await items[0]!.trigger('tap')
    expect(wrapper.findAll('.lowcode-tabs__item')[0]!.classes()).toContain('is-active')
  })

  it('error-state 无 retryable / load-more 无 exhaustedText：分支回落', () => {
    const error = mountNode({
      id: 'er9', componentType: 'error-state', componentVersion: '1.0.0', props: { title: '失败了' },
    })
    expect(error.text()).not.toContain('点击重试')

    const loadMore = mountNode({ id: 'lm9', componentType: 'load-more', componentVersion: '1.0.0', props: { text: '拖动加载' } })
    expect(loadMore.text()).toContain('拖动加载')

    const exhaustedNoText = mountNode({
      id: 'lm8', componentType: 'load-more', componentVersion: '1.0.0', props: { state: 'exhausted' },
    })
    expect(exhaustedNoText.text()).toContain('没有更多了')
  })

  it('button 无 events：buttonActionId 回落空表，按压不产生 action', async () => {
    const wrapper = mountNode({
      id: 'b8', componentType: 'button', componentVersion: '1.0.0', props: { label: '无动作按钮' },
    })
    await wrapper.find('.lowcode-button').trigger('tap')
    expect(wrapper.emitted('action')).toBeUndefined()
  })

  it('非壳层节点：click/dragover/mousedown 均不触发壳层链路', async () => {
    const wrapper = mountNode({
      id: 'plain', componentType: 'text', componentVersion: '1.0.0', props: { content: '普通节点' },
    })
    const root = wrapper.find('.lowcode-node')
    for (const type of ['click', 'dragover', 'mousedown']) {
      root.element.dispatchEvent(new Event(type, { bubbles: true, cancelable: true }))
    }
    await flushPromises()
    expect(wrapper.emitted('shell-tap')).toBeUndefined()
    expect(wrapper.emitted('shell-dragover')).toBeUndefined()
    expect(wrapper.emitted('shell-absolute-move')).toBeUndefined()
  })

  it('壳层空值：无 parentNodeId 时 data 属性与 payload 回落空串/null', async () => {
    const wrapper = mountNode(
      { id: 'orphan', componentType: 'text', componentVersion: '1.0.0', props: { content: '孤儿壳' } },
      { editorShell: true },
    )
    const shell = wrapper.find('.preview-node-shell')
    expect(shell.attributes('data-parent-node-id')).toBe('')

    shell.element.dispatchEvent(new Event('click', { bubbles: true, cancelable: true }))
    await flushPromises()
    expect(wrapper.emitted('shell-tap')![0][0]).toEqual({ nodeId: 'orphan', parentNodeId: null })
  })

  it('dragstart 无 dataTransfer：不写传输数据仍发 dragstart', async () => {
    const wrapper = mountNode(
      { id: 'dt1', componentType: 'text', componentVersion: '1.0.0', props: { content: '无传输' } },
      { editorShell: true, parentNodeId: 'region-1' },
    )
    wrapper.find('.preview-node-shell').element.dispatchEvent(new Event('dragstart', { bubbles: true, cancelable: true }))
    await flushPromises()
    expect(wrapper.emitted('shell-dragstart')![0][0]).toEqual({ nodeId: 'dt1' })
  })

  it('非容器壳层无 parentNodeId/nextSiblingId：落点回落自身节点', async () => {
    const wrapper = mountNode(
      { id: 'solo', componentType: 'text', componentVersion: '1.0.0', props: { content: '单节点' } },
      { editorShell: true },
    )
    const shell = wrapper.find('.preview-node-shell')
    const overEvent = new Event('dragover', { bubbles: true, cancelable: true })
    Object.defineProperty(overEvent, 'clientY', { value: 10 })
    shell.element.dispatchEvent(overEvent)
    await flushPromises()
    expect(
      (wrapper.emitted('shell-dragover') ?? []).map((args) => args[0])[0],
    ).toEqual({ nodeId: 'solo', parentNodeId: null, targetParentId: 'solo', beforeNodeId: null })
  })

  it('absolute 移动：声明坐标非数值时回落实测 offset（left=NaN→0，top 照常）', async () => {
    const wrapper = mountNode(
      {
        id: 'canvas', componentType: 'container', componentVersion: '1.0.0', props: { direction: 'absolute' },
        nodes: [
          {
            id: 'free', componentType: 'text', componentVersion: '1.0.0',
            props: { content: '脏坐标' }, style: { left: 'lefty', top: '88px' },
          },
        ],
      },
      { editorShell: true, parentNodeId: 'region-1' },
    )
    const childRoot = wrapper.find('[data-node-id="free"]')
    const handleEl = Array.from(childRoot.element.children)
      .find((el) => el.classList.contains('preview-node-move'))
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
    await mouseAt('mouseup', 50, 30)
    const moves = (wrapper.emitted('shell-absolute-move') ?? []).map((args) => args[0])
    expect(moves).toEqual([{ nodeId: 'free', left: '50px', top: '118px' }])
  })

  it('缩放手柄：声明 width=0 视为未声明回退实测；height-only 清单 width 置空发 null', async () => {
    const zeroWidth = mountNode(
      {
        id: 'zw', componentType: 'container', componentVersion: '1.0.0', props: { direction: 'vertical' },
        style: { width: '0px', height: '100px' },
        nodes: [{ id: 'zwc', componentType: 'text', componentVersion: '1.0.0', props: { content: '子' } }],
      },
      { editorShell: true, parentNodeId: 'region-1' },
    )
    const zeroRoot = zeroWidth.find('[data-node-id="zw"]')
    const zeroHandle = Array.from(zeroRoot.element.children)
      .find((el) => el.classList.contains('preview-node-resize'))
    const mouseAt = async (handle: Element, type: string, x: number, y: number): Promise<void> => {
      const target = type === 'mousedown' ? handle : document
      const event = new Event(type, { bubbles: true, cancelable: true })
      Object.defineProperty(event, 'clientX', { value: x })
      Object.defineProperty(event, 'clientY', { value: y })
      target.dispatchEvent(event)
      await flushPromises()
    }
    await mouseAt(zeroHandle!, 'mousedown', 0, 0)
    await mouseAt(zeroHandle!, 'mousemove', 50, 30)
    await mouseAt(zeroHandle!, 'mouseup', 50, 30)
    // width='0px' → 声明值 0 不 >0 → 回退实测 rect(0) → 0+50=50；height=100+30
    expect(
      (zeroWidth.emitted('shell-resize') ?? []).map((args) => args[0])[0],
    ).toEqual({ nodeId: 'zw', width: '50px', height: '130px' })

    // height-only 清单（无 width 能力）：宽度草稿为空串 → 上报 null，不伪造尺寸
    const heightOnly = mountNode(
      { id: 'ho', componentType: 'loading-state', componentVersion: '1.0.0', props: { text: '载入中' } },
      { editorShell: true, parentNodeId: 'region-1' },
    )
    const hoRoot = heightOnly.find('[data-node-id="ho"]')
    const hoHandle = Array.from(hoRoot.element.children)
      .find((el) => el.classList.contains('preview-node-resize'))
    expect(hoHandle).toBeDefined()
    await mouseAt(hoHandle!, 'mousedown', 0, 0)
    await mouseAt(hoHandle!, 'mousemove', 50, 30)
    await mouseAt(hoHandle!, 'mouseup', 50, 30)
    expect(
      (heightOnly.emitted('shell-resize') ?? []).map((args) => args[0])[0],
    ).toEqual({ nodeId: 'ho', width: null, height: '30px' })
  })

  it('循环容器：按条目解析 $item. props，缺字段按 schema 回退不报配置错', () => {
    const wrapper = mountNode({
      id: 'repeat', componentType: 'repeat-container', componentVersion: '1.0.0',
      props: { items: [{ title: '校园公告' }, { title: '失物招领' }, {}] },
      nodes: [
        { id: 'rt', componentType: 'text', componentVersion: '1.0.0', props: { content: '$item.title' } },
      ],
    })
    const texts = wrapper.findAll('text')
    expect(texts).toHaveLength(3)
    expect(texts[0]!.text()).toContain('校园公告')
    expect(texts[1]!.text()).toContain('失物招领')
    expect(texts[2]!.text().trim()).toBe('')
  })

  it('循环容器：$item. 条件显隐按条目求值，未命中的条目不渲染子模板', () => {
    const wrapper = mountNode({
      id: 'repeat-visible', componentType: 'repeat-container', componentVersion: '1.0.0',
      props: { items: [{ state: 'OPEN', title: '开放' }, { state: 'CLOSED', title: '关闭' }] },
      nodes: [{
        id: 'rv-text', componentType: 'text', componentVersion: '1.0.0',
        props: { content: '$item.title' },
        visibleWhen: { fieldPath: '$item.state', operator: 'eq', value: 'OPEN' },
      }],
    })
    expect(wrapper.findAll('text')).toHaveLength(1)
    expect(wrapper.text()).toContain('开放')
    expect(wrapper.text()).not.toContain('关闭')
  })

  it('循环外出现 $item. 条件：运行时兜底为不渲染（发布预检之外的存量脏文档）', () => {
    const wrapper = mountNode({
      id: 'orphan', componentType: 'text', componentVersion: '1.0.0',
      props: { content: '不该出现' },
      visibleWhen: { fieldPath: '$item.state', operator: 'eq', value: 'OPEN' },
    })
    expect(wrapper.find('.lowcode-node').exists()).toBe(false)
  })

  it('循环容器：运行时对第三层嵌套兜底，不再继续铺子模板', () => {
    const wrapper = mountNode({
      id: 'r1', componentType: 'repeat-container', componentVersion: '1.0.0',
      props: { items: [{ children: [{ name: '内层' }] }] },
      nodes: [{
        id: 'r2', componentType: 'repeat-container', componentVersion: '1.0.0',
        props: { items: '$item.children' },
        nodes: [{
          id: 'r3', componentType: 'repeat-container', componentVersion: '1.0.0',
          props: { items: [] },
          nodes: [{ id: 'deep', componentType: 'text', componentVersion: '1.0.0', props: { content: '$item.name' } }],
        }],
      }],
    })
    expect(wrapper.text()).toContain('组件暂时无法显示')
    expect(wrapper.findAll('text')).toHaveLength(1)
  })

  it('循环容器：编辑器里有真实条目时也按条目求值，预览不再显示原始 $item', () => {
    const wrapper = mountNode({
      id: 'repeat-preview-data', componentType: 'repeat-container', componentVersion: '1.0.0',
      props: { items: [{ title: '校园公告' }, { title: '失物招领' }] },
      nodes: [{ id: 'rpd-text', componentType: 'text', componentVersion: '1.0.0', props: { content: '$item.title' } }],
    }, { editorShell: true, parentNodeId: 'region-1' })
    expect(wrapper.findAll('text')).toHaveLength(2)
    expect(wrapper.text()).toContain('校园公告')
    expect(wrapper.text()).toContain('失物招领')
    expect(wrapper.text()).not.toContain('$item.title')
  })

  it('循环容器：运行时把渲染条数夹到 50，编辑器无数据也露出模板', () => {
    const many = Array.from({ length: 60 }, (_, i) => ({ title: `条目${i}` }))
    const runtime = mountNode({
      id: 'repeat-many', componentType: 'repeat-container', componentVersion: '1.0.0',
      props: { items: many, limit: 50 },
      nodes: [{ id: 'rmt', componentType: 'text', componentVersion: '1.0.0', props: { content: '$item.title' } }],
    })
    expect(runtime.findAll('text')).toHaveLength(50)

    const editor = mountNode({
      id: 'repeat-edit', componentType: 'repeat-container', componentVersion: '1.0.0',
      props: { items: [] },
      nodes: [{ id: 'ret', componentType: 'text', componentVersion: '1.0.0', props: { content: '$item.title' } }],
    }, { editorShell: true, parentNodeId: 'region-1' })
    expect(editor.find('[data-node-id="ret"]').exists()).toBe(true)
  })
})
