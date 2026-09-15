/**
 * usePageEditor 世界一流升级（P0 系列补充测试）
 * 覆盖: P0-2 保存校验闭环（坏 schema 阻断保存/自动保存跳过/payload 写 schemaVersion+settings）、
 *       P0-4 settings 读写回环、P0-3 快捷键（Delete/Esc/Ctrl+D/Ctrl+C/V/方向键/缩放/?）、
 *       P0-5 落点插入（computeDropIndex / addBlock(index) / 100 块上限）
 */
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { defineComponent, nextTick } from 'vue'
import { mount, type VueWrapper } from '@vue/test-utils'
import { usePageEditor } from './usePageEditor'

const mocks = vi.hoisted(() => ({
  route: { params: { id: 'p1' }, query: {} },
  push: vi.fn(),
  message: { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() },
  messageBox: { confirm: vi.fn().mockResolvedValue('confirm') },
  pageBuilderApi: {
    detail: vi.fn(), saveDraft: vi.fn(), save: vi.fn(), publishVersion: vi.fn(), publish: vi.fn(),
    versions: vi.fn(), rollback: vi.fn(),
  },
  miniAppApi: { publishPage: vi.fn() },
  history: {
    history: { value: [] as unknown[] }, historyIndex: { value: -1 }, isRestoring: { value: false },
    pushHistory: vi.fn(), undo: vi.fn(), redo: vi.fn(), initHistory: vi.fn(),
    debouncePushHistory: vi.fn(), clearPersistedHistory: vi.fn(),
  },
}))

vi.mock('@/api', () => ({ pageBuilderApi: mocks.pageBuilderApi, miniAppApi: mocks.miniAppApi }))
vi.mock('element-plus', () => ({ ElMessage: mocks.message, ElMessageBox: mocks.messageBox }))
vi.mock('vue-router', () => ({ useRoute: () => mocks.route, useRouter: () => ({ push: mocks.push }), onBeforeRouteLeave: () => undefined }))
vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (value: string) => value }) }))
vi.mock('../registry', () => ({
  getComponentByType: (type: string) => type === 'missing' ? undefined : { name: `name-${type}` },
  createDefaultBlock: (type: string) => type === 'missing' ? null : { id: `${type}-${Math.random().toString(36).slice(2, 6)}`, type, props: {} },
}))
vi.mock('../block-renderers.vue', () => ({ default: { name: 'BlockRenderers' } }))
vi.mock('./useEditorHistory', () => ({ useEditorHistory: () => mocks.history }))

const BASE_DETAIL = {
  id: 'p1', pageName: 'Home', pageKey: 'home', pageType: 0, status: 0, version: 2,
  draftVersionId: 'd1', publishedVersionId: 'r1', schema: '[{"id":"a","type":"text","props":{}}]',
}

describe('usePageEditor P0 升级补充', () => {
  const mountedEditors: VueWrapper[] = []

  beforeEach(() => {
    for (const key of ['detail', 'saveDraft', 'save', 'publishVersion', 'publish', 'versions', 'rollback']) {
      ;(mocks.pageBuilderApi as Record<string, unknown>)[key] = vi.fn()
    }
    mocks.miniAppApi.publishPage = vi.fn()
    vi.clearAllMocks()
    mocks.route.params.id = 'p1'
    mocks.pageBuilderApi.detail.mockResolvedValue({ ...BASE_DETAIL })
    mocks.pageBuilderApi.saveDraft.mockResolvedValue({ template: { id: 'p1', version: 3, draftVersionId: 'd2' }, revision: { id: 'd2' } })
    mocks.history.isRestoring.value = false
    mocks.history.history.value = []
    mocks.history.historyIndex.value = -1
    sessionStorage.clear()
    vi.useRealTimers()
  })

  afterEach(() => {
    mountedEditors.splice(0).forEach((wrapper) => wrapper.unmount())
    vi.useRealTimers()
  })

  async function createEditor() {
    let editor!: ReturnType<typeof usePageEditor>
    const wrapper = mount(defineComponent({
      setup() {
        editor = usePageEditor()
        return () => null
      },
    }))
    mountedEditors.push(wrapper)
    for (let i = 0; i < 5; i++) {
      await Promise.resolve()
      await nextTick()
    }
    return editor
  }

  // ============ P0-2 保存校验闭环 ============
  it('坏 schema 应阻断手动保存并红框标记对应块', async () => {
    const editor = await createEditor()
    editor.blocks.value = [{ id: 'bad', type: 'nope' as never, props: {} }]
    const ok = await editor.handleSave()
    expect(ok).toBe(false)
    expect(mocks.pageBuilderApi.saveDraft).not.toHaveBeenCalled()
    expect(editor.invalidBlockIds.value).toEqual(['bad'])
    expect(mocks.message.warning).toHaveBeenCalled()
    expect(mocks.message.error).toHaveBeenCalled()
  })

  it('URL 不安全块保存时也应被阻断', async () => {
    const editor = await createEditor()
    editor.blocks.value = [{ id: 'img1', type: 'image', props: { src: 'javascript:alert(1)' } }]
    const ok = await editor.handleSave()
    expect(ok).toBe(false)
    expect(mocks.pageBuilderApi.saveDraft).not.toHaveBeenCalled()
    expect(editor.invalidBlockIds.value).toEqual(['img1'])
  })

  it('合法保存 payload 应写入 schemaVersion 与 blocks', async () => {
    const editor = await createEditor()
    editor.pageInfo.pageName = 'Home'
    editor.pageInfo.pageKey = 'home'
    const ok = await editor.handleSave()
    expect(ok).toBe(true)
    expect(mocks.pageBuilderApi.saveDraft).toHaveBeenCalledTimes(1)
    const payload = mocks.pageBuilderApi.saveDraft.mock.calls[0][0] as { schema: string }
    const parsed = JSON.parse(payload.schema)
    expect(parsed.schemaVersion).toBe(1)
    expect(Array.isArray(parsed.blocks)).toBe(true)
  })

  it('校验失败时自动保存应静默跳过且保持 dirty', async () => {
    vi.useFakeTimers()
    const editor = await createEditor()
    editor.blocks.value = [{ id: 'bad2', type: 'nope' as never, props: {} }]
    await nextTick() // 触发 blocks watcher → 排队自动保存
    await vi.advanceTimersByTimeAsync(3000)
    expect(mocks.pageBuilderApi.saveDraft).not.toHaveBeenCalled()
    expect(editor.hasUnsavedChanges.value).toBe(true)
  })

  // ============ P0-4 settings 读写回环 ============
  it('加载含 settings 的 schema 应回填页面设置，并随保存落库', async () => {
    mocks.pageBuilderApi.detail.mockResolvedValueOnce({
      ...BASE_DETAIL,
      schema: JSON.stringify({
        schemaVersion: 1,
        settings: { bgColor: '#112233', navTitle: '自定义导航' },
        blocks: [{ id: 'a', type: 'text', props: {} }],
      }),
    })
    const editor = await createEditor()
    expect(editor.pageSettings.value).toEqual({ bgColor: '#112233', navTitle: '自定义导航' })

    editor.pageInfo.pageName = 'Home'
    editor.pageInfo.pageKey = 'home'
    await editor.handleSave()
    const payload = mocks.pageBuilderApi.saveDraft.mock.calls[0][0] as { schema: string }
    const parsed = JSON.parse(payload.schema)
    expect(parsed.settings).toEqual({ bgColor: '#112233', navTitle: '自定义导航' })
  })

  it('settings 更新随保存写入 schema', async () => {
    const editor = await createEditor()
    editor.pageSettings.value = { bgColor: '#445566' }
    editor.pageInfo.pageName = 'Home'
    editor.pageInfo.pageKey = 'home'
    await editor.handleSave()
    const payload = mocks.pageBuilderApi.saveDraft.mock.calls[0][0] as { schema: string }
    expect(JSON.parse(payload.schema).settings).toEqual({ bgColor: '#445566' })
  })

  it('页面设置变更应标记 dirty 并排入历史与自动保存', async () => {
    const editor = await createEditor()
    mocks.history.debouncePushHistory.mockClear()
    editor.hasUnsavedChanges.value = false
    editor.editorState.value = 'clean'

    editor.pageSettings.value = { bgColor: '#778899' }
    await nextTick()

    expect(editor.hasUnsavedChanges.value).toBe(true)
    expect(editor.editorState.value).toBe('dirty')
    expect(mocks.history.debouncePushHistory).toHaveBeenCalledTimes(1)
  })

  it('空 settings 保存时不应写入 settings 字段（旧端兼容）', async () => {
    const editor = await createEditor()
    editor.pageInfo.pageName = 'Home'
    editor.pageInfo.pageKey = 'home'
    await editor.handleSave()
    const payload = mocks.pageBuilderApi.saveDraft.mock.calls[0][0] as { schema: string }
    expect(JSON.parse(payload.schema).settings).toBeUndefined()
  })

  // ============ P0-3 快捷键 ============
  const fire = (key: string, opts: { ctrl?: boolean; shift?: boolean; alt?: boolean } = {}) =>
    window.dispatchEvent(new KeyboardEvent('keydown', {
      key, ctrlKey: !!opts.ctrl, shiftKey: !!opts.shift, altKey: !!opts.alt, bubbles: true,
    }))

  it('Delete 删除选中块，Esc 取消选中', async () => {
    const editor = await createEditor()
    editor.addBlock('text')
    editor.addBlock('image')
    editor.selectedBlockId.value = editor.blocks.value[1].id
    fire('Delete')
    expect(editor.blocks.value).toHaveLength(2) // 1 加载 + 2 新增 - 1 删除 = 2
    expect(editor.selectedBlockId.value).toBeNull()
    fire('Escape')
    expect(editor.selectedBlockId.value).toBeNull()
  })

  it('Ctrl+D 复制选中块；Ctrl+C/V 内部剪贴板粘贴新 id 块', async () => {
    const editor = await createEditor()
    editor.selectedBlockId.value = 'a'
    fire('d', { ctrl: true })
    expect(editor.blocks.value).toHaveLength(2)
    const copy = editor.blocks.value[1]
    expect(copy.id).not.toBe('a')

    editor.selectedBlockId.value = 'a'
    fire('c', { ctrl: true })
    fire('v', { ctrl: true })
    expect(editor.blocks.value).toHaveLength(3)
    expect(editor.selectedBlockId.value).not.toBe('a')
    expect(editor.blocks.value[2].type).toBe('text')
  })

  it('方向键上下移动选中块，Alt+↑ 移到顶部', async () => {
    const editor = await createEditor()
    editor.blocks.value = [
      { id: 'b1', type: 'text', props: {} },
      { id: 'b2', type: 'image', props: {} },
      { id: 'b3', type: 'text', props: {} },
    ]
    editor.selectedBlockId.value = 'b2'
    fire('ArrowDown')
    expect(editor.blocks.value.map(b => b.id)).toEqual(['b1', 'b3', 'b2'])
    fire('ArrowUp')
    expect(editor.blocks.value.map(b => b.id)).toEqual(['b1', 'b2', 'b3'])
    fire('ArrowDown')
    editor.selectedBlockId.value = 'b2'
    fire('ArrowUp', { alt: true })
    expect(editor.blocks.value.map(b => b.id)).toEqual(['b2', 'b1', 'b3'])
  })

  it('输入框聚焦时编辑类快捷键应跳过', async () => {
    const editor = await createEditor()
    editor.selectedBlockId.value = 'a'
    const input = document.createElement('input')
    document.body.appendChild(input)
    input.focus()
    try {
      input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Delete', bubbles: true }))
      expect(editor.blocks.value).toHaveLength(1)
    } finally {
      input.remove()
    }
  })

  it('加减号缩放、Ctrl+0 重置、? 切换帮助浮层', async () => {
    const editor = await createEditor()
    fire('=')
    expect(editor.zoom.value).toBeCloseTo(1.1)
    fire('-')
    expect(editor.zoom.value).toBeCloseTo(1)
    editor.zoom.value = 1.5
    fire('0', { ctrl: true })
    expect(editor.zoom.value).toBe(1)
    fire('?')
    expect(editor.showShortcutsHelp.value).toBe(true)
    fire('?')
    expect(editor.showShortcutsHelp.value).toBe(false)
  })

  // ============ P0-5 落点插入 ============
  it('computeDropIndex 应按块中点返回插入位置', async () => {
    const editor = await createEditor()
    const container = document.createElement('div')
    const inner = document.createElement('div')
    inner.className = 'canvas-blocks'
    for (let i = 0; i < 3; i++) {
      const item = document.createElement('div')
      item.className = 'canvas-block'
      vi.spyOn(item, 'getBoundingClientRect').mockReturnValue({
        top: i * 100, bottom: i * 100 + 100, height: 100, width: 375, left: 0, right: 375, x: 0, y: i * 100, toJSON: () => ({}),
      } as DOMRect)
      inner.appendChild(item)
    }
    container.appendChild(inner)

    expect(editor.computeDropIndex(container, 40)).toBe(0)
    expect(editor.computeDropIndex(container, 140)).toBe(1)
    expect(editor.computeDropIndex(container, 999)).toBe(3)
    expect(editor.computeDropIndex(null, 100)).toBe(1)
  })

  it('addBlock 支持 index 插入与 100 块上限保护', async () => {
    const editor = await createEditor()
    editor.blocks.value = [
      { id: 'b1', type: 'text', props: {} },
      { id: 'b2', type: 'text', props: {} },
    ]
    editor.addBlock('image', 1)
    expect(editor.blocks.value[1].type).toBe('image')
    expect(editor.blocks.value).toHaveLength(3)

    editor.blocks.value = Array.from({ length: 100 }, (_, i) => ({ id: `x${i}`, type: 'text' as const, props: {} }))
    editor.addBlock('image')
    expect(editor.blocks.value).toHaveLength(100)
    expect(mocks.message.warning).toHaveBeenCalled()
  })

  it('onDrop 应按落点插入而非永远 append', async () => {
    const editor = await createEditor()
    editor.blocks.value = [
      { id: 'b1', type: 'text', props: {} },
      { id: 'b2', type: 'text', props: {} },
    ]
    // 构造画布容器：两块，clientY=40 → 应插到第一块之前
    const container = document.createElement('div')
    const inner = document.createElement('div')
    inner.className = 'canvas-blocks'
    for (let i = 0; i < 2; i++) {
      const item = document.createElement('div')
      item.className = 'canvas-block'
      vi.spyOn(item, 'getBoundingClientRect').mockReturnValue({
        top: i * 100, bottom: i * 100 + 100, height: 100, width: 375, left: 0, right: 375, x: 0, y: i * 100, toJSON: () => ({}),
      } as DOMRect)
      inner.appendChild(item)
    }
    container.appendChild(inner)

    editor.onDragStart({} as DragEvent, 'image')
    editor.onDragOver({ dataTransfer: {}, clientY: 40, currentTarget: container } as unknown as DragEvent)
    editor.onDrop({ currentTarget: container, clientY: 40 } as unknown as DragEvent)
    expect(editor.blocks.value[0].type).toBe('image')
    expect(editor.blocks.value).toHaveLength(3)
    expect(editor.isDragOver.value).toBe(false)
    expect(editor.dropIndex.value).toBeNull()
  })
})
