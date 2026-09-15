import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { defineComponent, nextTick } from 'vue'
import { mount, type VueWrapper } from '@vue/test-utils'
import { usePageEditor } from './usePageEditor'

const mocks = vi.hoisted(() => ({
  box: <T>(value: T) => ({ value }),
  route: { params: { id: 'p1' } },
  push: vi.fn(),
  message: { success: vi.fn(), error: vi.fn(), warning: vi.fn() },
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
  createDefaultBlock: (type: string) => type === 'missing' ? null : { id: `${type}-new`, type, props: {} },
}))
vi.mock('../block-renderers.vue', () => ({ default: { name: 'BlockRenderers' } }))
vi.mock('./useEditorHistory', () => ({ useEditorHistory: () => mocks.history }))

describe('usePageEditor real state transitions', () => {
  const mountedEditors: VueWrapper[] = []

  beforeEach(() => {
    for (const key of ['detail', 'saveDraft', 'save', 'publishVersion', 'publish', 'versions', 'rollback']) {
      ;(mocks.pageBuilderApi as any)[key] = vi.fn()
    }
    mocks.miniAppApi.publishPage = vi.fn()
    vi.clearAllMocks()
    mocks.route.params.id = 'p1'
    mocks.messageBox.confirm.mockResolvedValue('confirm')
    mocks.pageBuilderApi.detail.mockResolvedValue({
      id: 'p1', pageName: 'Home', pageKey: 'home', pageType: 0, status: 0, version: 2,
      draftVersionId: 'd1', publishedVersionId: 'r1', schema: '[{"id":"a","type":"text","props":{}}]',
    })
    mocks.pageBuilderApi.saveDraft.mockResolvedValue({ template: { id: 'p1', version: 3, draftVersionId: 'd2' }, revision: { id: 'd2' } })
    mocks.pageBuilderApi.save.mockResolvedValue({ id: 'p1' })
    mocks.pageBuilderApi.publishVersion.mockResolvedValue({ version: 4 })
    mocks.pageBuilderApi.publish.mockResolvedValue({})
    mocks.pageBuilderApi.versions.mockResolvedValue({ list: [{ id: 'd1' }] })
    mocks.pageBuilderApi.rollback.mockResolvedValue({ template: { id: 'p1', version: 5 }, revision: { id: 'd3', schema: '[{"id":"rolled","type":"text","props":{}}]' } })
    mocks.miniAppApi.publishPage.mockResolvedValue({})
    mocks.history.isRestoring.value = false
    mocks.history.history.value = []
    mocks.history.historyIndex.value = -1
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
    await Promise.resolve()
    await nextTick()
    return editor
  }

  it('loads valid and invalid schemas without crashing', async () => {
    const editor = await createEditor()
    expect(editor.pageInfo.pageName).toBe('Home')
    expect(editor.blocks.value).toHaveLength(1)
    expect(editor.visibleBlocks.value).toHaveLength(1)

    mocks.pageBuilderApi.detail.mockResolvedValueOnce({ id: 'p1', pageName: 'Broken', pageKey: 'broken', pageType: 0, status: 0, schema: '{broken' })
    const second = await createEditor()
    expect(second.blocks.value).toEqual([])
    expect(mocks.message.warning).toHaveBeenCalled()
  })

  it('manages block ordering, selection, visibility, duplication and drag drop', async () => {
    const editor = await createEditor()
    editor.addBlock('image')
    editor.addBlock('missing')
    expect(editor.blocks.value.map((b) => b.type)).toEqual(['text', 'image'])
    editor.selectedBlockId.value = 'a'
    editor.duplicateBlock()
    expect(editor.blocks.value).toHaveLength(3)
    expect(editor.selectedBlockId.value).not.toBe('a')
    editor.toggleBlockVisibility(editor.blocks.value[0])
    expect(editor.blocks.value[0].props._hidden).toBe(true)
    expect(editor.visibleBlocks.value).toHaveLength(2)
    editor.moveDown(0)
    editor.moveUp(1)
    editor.moveUp(0)
    editor.moveDown(editor.blocks.value.length - 1)
    editor.deleteBlock(0)
    expect(editor.selectedBlockId.value).toBeNull()

    editor.onDragStart({} as DragEvent, 'text')
    const dataTransfer = { dropEffect: '' }
    editor.onDragOver({ dataTransfer } as unknown as DragEvent)
    expect(editor.isDragOver.value).toBe(true)
    editor.onDrop()
    expect(editor.isDragOver.value).toBe(false)
    expect(editor.blocks.value.some((b) => b.type === 'text')).toBe(true)
    expect(editor.getCompName('text')).toBe('name-text')
    expect(editor.getCompName('missing')).toBe('missing')
    expect(editor.getBlockRenderer('text')).toBeDefined()
  })

  it('applies templates directly or after confirmation', async () => {
    const editor = await createEditor()
    editor.blocks.value = []
    editor.applyTemplate({ name: 'blank', blocks: () => [{ id: 'tpl', type: 'text', props: { _hidden: true } }] })
    expect(editor.blocks.value[0].props._hidden).toBe(false)
    expect(mocks.message.success).toHaveBeenCalled()

    editor.blocks.value = []
    mocks.messageBox.confirm.mockClear()
    editor.applyTemplate({ name: 'replace', blocks: () => [null, { id: 'tpl2', type: 'image', props: {} }] })
    await Promise.resolve()
    expect(mocks.messageBox.confirm).not.toHaveBeenCalled()
    expect(editor.blocks.value[0].id).toBe('tpl2')

    editor.blocks.value.push({ id: 'old', type: 'text', props: {} })
    mocks.messageBox.confirm.mockRejectedValueOnce(new Error('cancel'))
    editor.applyTemplate({ name: 'cancel', blocks: () => [{ id: 'new', type: 'text', props: {} }] })
    await Promise.resolve()
    expect(editor.blocks.value.some((b) => b.id === 'old')).toBe(true)
    mocks.messageBox.confirm.mockResolvedValueOnce('confirm')
    editor.applyTemplate({ name: 'replace', blocks: () => [{ id: 'new', type: 'text', props: {} }] })
    await Promise.resolve()
    expect(editor.blocks.value.map((b) => b.id)).toEqual(['new'])
  })

  it('validates save fields and saves through versioned and legacy APIs', async () => {
    const editor = await createEditor()
    editor.pageInfo.pageName = ''
    expect(await editor.handleSave()).toBe(false)
    editor.pageInfo.pageName = 'Home'
    editor.pageInfo.pageKey = ''
    expect(await editor.handleSave()).toBe(false)
    editor.pageInfo.pageKey = 'home'
    expect(await editor.handleSave()).toBe(true)
    await nextTick()
    expect(mocks.pageBuilderApi.saveDraft).toHaveBeenCalled()
    expect(editor.pageInfo.version).toBe(3)
    expect(editor.editorState.value).toBe('clean')

    const oldSaveDraft = mocks.pageBuilderApi.saveDraft
    ;(mocks.pageBuilderApi as any).saveDraft = undefined
    editor.hasUnsavedChanges.value = true
    await editor.handleApplyH5()
    expect(mocks.pageBuilderApi.save).toHaveBeenCalled()
    ;(mocks.pageBuilderApi as any).saveDraft = oldSaveDraft
  })

  it('handles conflict and generic save failures', async () => {
    const editor = await createEditor()
    mocks.pageBuilderApi.saveDraft.mockRejectedValueOnce({ response: { data: { code: 409 } }, message: 'conflict' })
    expect(await editor.handleSave()).toBe(false)
    expect(editor.editorState.value).toBe('conflict')
    expect(editor.lastError.value).toBe('conflict')

    mocks.pageBuilderApi.saveDraft.mockRejectedValueOnce(new Error('network'))
    editor.hasUnsavedChanges.value = true
    await editor.handleApplyH5()
    expect(editor.editorState.value).toBe('save_failed')
    expect(editor.lastError.value).toBe('network')
  })

  it('publishes, applies to mini/H5 and handles publish errors', async () => {
    const editor = await createEditor()
    expect(await editor.handleApplyMini()).toBeUndefined()
    expect(mocks.miniAppApi.publishPage).toHaveBeenCalledWith('p1')
    editor.hasUnsavedChanges.value = true
    mocks.messageBox.confirm.mockRejectedValueOnce(new Error('cancel'))
    await editor.handleApplyH5()
    expect(mocks.pageBuilderApi.publishVersion).toHaveBeenCalledTimes(1)

    mocks.messageBox.confirm.mockResolvedValue('confirm')
    await editor.handlePublish()
    expect(editor.pageInfo.status).toBe(1)
    expect(editor.pageInfo.version).toBe(4)
    expect(editor.editorState.value).toBe('published')
    expect(mocks.history.clearPersistedHistory).toHaveBeenCalled()

    mocks.pageBuilderApi.publishVersion.mockRejectedValueOnce({ code: 409, message: 'conflict' })
    await editor.handlePublish()
    expect(editor.editorState.value).toBe('conflict')
    mocks.pageBuilderApi.publishVersion.mockRejectedValueOnce(new Error('down'))
    await editor.handlePublish()
    expect(editor.editorState.value).toBe('publish_failed')
  })

  it('loads versions and rolls back with invalid ids handled', async () => {
    const editor = await createEditor()
    await editor.openVersionHistory()
    expect(editor.versionHistoryVisible.value).toBe(true)
    expect(editor.versions.value).toEqual([{ id: 'd1' }])
    expect(editor.versionsLoading.value).toBe(false)
    expect(await editor.rollbackToVersion('d1')).toBe(true)
    expect(editor.blocks.value[0].id).toBe('rolled')
    await nextTick()
    expect(editor.hasUnsavedChanges.value).toBe(false)
    expect(editor.editorState.value).toBe('clean')

    const oldVersions = mocks.pageBuilderApi.versions
    try {
      ;(mocks.pageBuilderApi as any).versions = undefined
      await editor.openVersionHistory()
      expect(await editor.rollbackToVersion('d1')).toBe(true)
    } finally {
      ;(mocks.pageBuilderApi as any).versions = oldVersions
    }
  })

  it('supports zoom limits, preview, navigation and no-id editors', async () => {
    const editor = await createEditor()
    editor.zoom.value = 2.0
    editor.zoomIn()
    expect(editor.zoom.value).toBe(2.0)
    editor.zoom.value = 0.5
    editor.zoomOut()
    expect(editor.zoom.value).toBe(0.5)
    editor.handlePreview()
    expect(editor.previewVisible.value).toBe(true)
    editor.goBack()
    expect(mocks.push).toHaveBeenCalledWith('/page-builder/list')

    mocks.route.params.id = ''
    mocks.pageBuilderApi.detail.mockClear()
    const blank = await createEditor()
    expect(mocks.pageBuilderApi.detail).not.toHaveBeenCalled()
    expect(blank.pageInfo.id).toBe('')
    expect(await blank.handleSave()).toBe(false)
  })
})
