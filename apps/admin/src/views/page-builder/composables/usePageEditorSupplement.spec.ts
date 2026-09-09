/**
 * usePageEditor.ts 覆盖补齐测试
 * 覆盖: 自动保存定时器链路、键盘快捷键(Ctrl+Z/Y/S)、ensureSaved 缺字段警告、
 *       应用到小程序确认取消、版本回滚失败分支
 */
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { defineComponent, nextTick } from 'vue'
import { mount, type VueWrapper } from '@vue/test-utils'
import { usePageEditor } from './usePageEditor'

const mocks = vi.hoisted(() => ({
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

describe('usePageEditor 覆盖补齐', () => {
  const mountedEditors: VueWrapper[] = []

  beforeEach(() => {
    for (const key of ['detail', 'saveDraft', 'save', 'publishVersion', 'publish', 'versions', 'rollback']) {
      ;(mocks.pageBuilderApi as Record<string, unknown>)[key] = vi.fn()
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
    // 等待 loadPage 链内的 nextTick 回调把 isRestoring 置为 false
    for (let i = 0; i < 5; i++) {
      await Promise.resolve()
      await nextTick()
    }
    expect(mocks.history.isRestoring.value).toBe(false)
    return editor
  }

  it('编辑区块后应在自动保存定时器到期时静默保存并恢复 clean 状态', async () => {
    vi.useFakeTimers()
    const editor = await createEditor()
    editor.addBlock('text')
    await nextTick() // 等待 blocks 深 watcher 触发
    expect(editor.hasUnsavedChanges.value).toBe(true)
    expect(editor.editorState.value).toBe('dirty')

    await vi.advanceTimersByTimeAsync(3000)
    expect(mocks.pageBuilderApi.saveDraft).toHaveBeenCalled()
    expect(editor.autoSaved.value).toBe(true)
    expect(editor.hasUnsavedChanges.value).toBe(false)
    expect(editor.editorState.value).toBe('clean')
  })

  it('自动保存失败应进入 save_failed 状态', async () => {
    vi.useFakeTimers()
    mocks.pageBuilderApi.saveDraft.mockRejectedValue(new Error('boom'))
    const editor = await createEditor()
    editor.addBlock('text')
    await nextTick()
    await vi.advanceTimersByTimeAsync(3000)
    expect(editor.editorState.value).toBe('save_failed')
    expect(editor.hasUnsavedChanges.value).toBe(true)
  })

  it('Ctrl+Z/Y/S 键盘快捷键应触发撤销/重做/保存', async () => {
    await createEditor()
    const fire = (key: string, opts: { ctrl?: boolean; shift?: boolean } = {}) => {
      window.dispatchEvent(new KeyboardEvent('keydown', { key, ctrlKey: !!opts.ctrl, shiftKey: !!opts.shift, bubbles: true }))
    }
    fire('z', { ctrl: true })
    expect(mocks.history.undo).toHaveBeenCalledTimes(1)
    fire('z', { ctrl: true, shift: true })
    expect(mocks.history.redo).toHaveBeenCalledTimes(1)
    fire('y', { ctrl: true })
    expect(mocks.history.redo).toHaveBeenCalledTimes(2)
    fire('s', { ctrl: true })
    await Promise.resolve()
    await nextTick()
    expect(mocks.pageBuilderApi.saveDraft).toHaveBeenCalled()
    // 无 Ctrl 按键不应触发
    fire('z')
    fire('y')
    expect(mocks.history.undo).toHaveBeenCalledTimes(1)
    expect(mocks.history.redo).toHaveBeenCalledTimes(2)
  })

  it('ensureSaved 缺少页面名称/标识时应警告并中止发布', async () => {
    mocks.pageBuilderApi.detail.mockResolvedValue({
      id: 'p1', pageName: '', pageKey: '', pageType: 0, status: 0, version: 0, schema: '[]',
    })
    const editor = await createEditor()
    editor.addBlock('text') // 产生未保存更改 → handleApplyMini 先确认
    await nextTick()
    await editor.handleApplyMini()
    expect(mocks.message.warning).toHaveBeenCalledWith('请先填写页面名称和页面标识')
    expect(mocks.miniAppApi.publishPage).not.toHaveBeenCalled()
    expect(mocks.pageBuilderApi.publishVersion).not.toHaveBeenCalled()
  })

  it('handleApplyMini 用户取消确认时应中止且不调用发布', async () => {
    mocks.messageBox.confirm.mockRejectedValue('cancel')
    const editor = await createEditor()
    editor.addBlock('text') // 产生未保存更改 → 触发确认弹窗
    await nextTick()
    await editor.handleApplyMini()
    expect(mocks.miniAppApi.publishPage).not.toHaveBeenCalled()
    expect(mocks.pageBuilderApi.publishVersion).not.toHaveBeenCalled()
  })

  it('rollbackToVersion 失败应进入 save_failed 并返回 false', async () => {
    mocks.pageBuilderApi.rollback.mockRejectedValue(new Error('rollback fail'))
    const editor = await createEditor()
    const ok = await editor.rollbackToVersion('r9')
    expect(ok).toBe(false)
    expect(editor.editorState.value).toBe('save_failed')
    expect(mocks.message.error).toHaveBeenCalledWith('保存失败，请重试')
  })

  it('waitForSaveIdle 应等待在途保存完成，且轮询上限(20s)覆盖请求超时(15s)', async () => {
    vi.useFakeTimers()
    const editor = await createEditor()
    editor.addBlock('text')
    await nextTick()

    // 第一个保存：挂起 saveDraft，占住 saveInFlight（模拟保存请求悬挂）
    let releaseFirstSave!: (value: unknown) => void
    mocks.pageBuilderApi.saveDraft.mockImplementationOnce(
      () => new Promise(resolve => { releaseFirstSave = resolve })
    )

    const firstSave = editor.handleSave()
    await vi.advanceTimersByTimeAsync(0) // 让 handleSave 进入 saveDraftRequest
    expect(mocks.pageBuilderApi.saveDraft).toHaveBeenCalledTimes(1)

    // 第二个保存（handleApplyMini → ensureSaved → waitForSaveIdle）：在在途保存悬挂期间应轮询等待而非并发发起
    let secondSettled = false
    void editor.handleApplyMini().then(() => { secondSettled = true })

    // V2-4修复: 上限 400×50ms=20s ≥ REQUEST_TIMEOUT 15s — 前 19950ms（399 次轮询）内保持等待
    await vi.advanceTimersByTimeAsync(19950)
    expect(secondSettled).toBe(false)
    expect(mocks.pageBuilderApi.saveDraft).toHaveBeenCalledTimes(1)

    // 达到 20s 有界上限后放行，不再无限等待（saveInFlight 由请求超时兜底复位）
    await vi.advanceTimersByTimeAsync(50)
    expect(secondSettled).toBe(true)
    expect(mocks.pageBuilderApi.saveDraft).toHaveBeenCalledTimes(2)

    releaseFirstSave({ template: { id: 'p1', version: 3 }, revision: { id: 'd9' } })
    await firstSave
  })
})
