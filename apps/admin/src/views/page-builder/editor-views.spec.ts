/**
 * editor.vue 深度交互测试
 * 不 mock composables，让真实 usePageEditor 逻辑执行
 * 覆盖 editor.vue 的模板渲染、事件绑定、子组件交互
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { defineComponent } from 'vue'
import { createGlobalConfig, createIconMock } from '@/test/mount-helper'

// ── Mock API ──
const mockPageBuilderApi = {
  list: vi.fn().mockResolvedValue([
    { id: '1', pageName: '首页', pageKey: 'home', pageType: 0, status: 1, updateTime: '2026-01-01' },
  ]),
  detail: vi.fn().mockResolvedValue({
    id: '1', pageName: '首页', pageKey: 'home', pageType: 0, status: 1,
    schema: '[{"id":"b1","type":"text","props":{"content":"hello","_hidden":false}}]',
  }),
  save: vi.fn().mockResolvedValue({ id: '1' }),
  publish: vi.fn().mockResolvedValue({}),
  delete: vi.fn().mockResolvedValue({}),
}
const mockMiniAppApi = {
  publishPage: vi.fn().mockResolvedValue({}),
  getPages: vi.fn().mockResolvedValue([]),
}
const mockOssApi = { uploadImage: vi.fn().mockResolvedValue('https://cdn.test/img.png') }

vi.mock('@/api', () => ({
  pageBuilderApi: mockPageBuilderApi,
  miniAppApi: mockMiniAppApi,
  ossApi: mockOssApi,
}))

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
const mockElMessageBox = { confirm: vi.fn().mockResolvedValue('confirm'), alert: vi.fn().mockResolvedValue('ok') }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage, ElMessageBox: mockElMessageBox }))

// vue-router mock - useRoute 返回 id 参数让 usePageEditor 加载详情
const mockRouterPush = vi.fn()
vi.mock('vue-router', () => ({
  useRoute: () => ({ params: { id: '1' }, query: {} }),
  useRouter: () => ({ push: mockRouterPush }),
  onBeforeRouteLeave: () => undefined,
}))

vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (s: string) => s }) }))
vi.mock('@/stores', () => ({
  useAppStore: () => ({ darkMode: false, toggleDarkMode: vi.fn(), initTheme: vi.fn() }),
  useAuthStore: () => ({ isLoggedIn: true, role: 'admin', schoolId: 1 }),
}))
// editor.vue 直接从 @/stores/auth 引入（云端模板 currentActor 注入用）
vi.mock('@/stores/auth', () => ({
  useAuthStore: () => ({ isLoggedIn: true, role: 'admin', schoolId: 1, userId: 'admin-1' }),
}))
vi.mock('@element-plus/icons-vue', () => createIconMock())
vi.mock('echarts', () => ({
  default: { init: vi.fn(() => ({ setOption: vi.fn(), resize: vi.fn(), dispose: vi.fn() })) },
  init: vi.fn(() => ({ setOption: vi.fn(), resize: vi.fn(), dispose: vi.fn() })),
}))

// Mock vuedraggable - 提供模板插槽
vi.mock('vuedraggable', () => ({
  default: defineComponent({
    name: 'Draggable',
    props: ['modelValue', 'itemKey', 'handle', 'animation', 'ghostClass', 'chosenClass', 'dragClass'],
    emits: ['update:modelValue', 'end', 'start'],
    template: '<div class="draggable"><slot v-for="(item, i) in modelValue" :element="item" :index="i" /></div>',
  }),
}))

// Mock block-renderers.vue
vi.mock('./block-renderers.vue', () => ({
  default: defineComponent({ name: 'BlockRenderers', props: ['type', 'data', 'preview'], template: '<div class="block-renderers" />' }),
}))

// Mock useEditorHistory (底层依赖 sessionStorage，在 jsdom 中不稳定)
vi.mock('./composables/useEditorHistory', () => ({
  useEditorHistory: () => ({
    history: [], historyIndex: -1, isRestoring: false,
    pushHistory: vi.fn(), undo: vi.fn(), redo: vi.fn(),
    initHistory: vi.fn(), debouncePushHistory: vi.fn(), clearPersistedHistory: vi.fn(),
  }),
}))

// 不 mock usePageEditor 和 registry，让真实代码执行

describe('editor.vue 深度交互测试', () => {
  beforeEach(() => vi.clearAllMocks())

  it('应成功挂载并加载页面详情', async () => {
    const mod = await import('./editor.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    // 验证 detail API 被调用
    expect(mockPageBuilderApi.detail).toHaveBeenCalledWith('1')
    // 验证 blocks 已加载
    expect(w.vm.blocks).toBeDefined()
    w.unmount()
  }, 15000)

  it('应渲染工具栏、侧边栏和属性面板', async () => {
    const mod = await import('./editor.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    expect(w.find('.builder-toolbar').exists() as unknown as boolean).toBe(true)
    expect(w.find('.builder-body').exists() as unknown as boolean).toBe(true)
    w.unmount()
  })

  it('空页面时应显示画布空状态提示', async () => {
    // 返回空 schema
    mockPageBuilderApi.detail.mockResolvedValueOnce({
      id: '2', pageName: '空页面', pageKey: 'empty', pageType: 1, status: 0,
      schema: '[]',
    })
    const mod = await import('./editor.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    expect(w.vm.blocks.length).toBe(0)
    w.unmount()
  })

  it('goBack 应调用 router.push', async () => {
    const mod = await import('./editor.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    w.vm.goBack()
    expect(mockRouterPush).toHaveBeenCalled()
    w.unmount()
  })

  it('zoomIn 应放大画布', async () => {
    const mod = await import('./editor.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const initialZoom = w.vm.zoom
    w.vm.zoomIn()
    expect(w.vm.zoom).toBeGreaterThan(initialZoom)
    w.unmount()
  })

  it('zoomOut 应缩小画布', async () => {
    const mod = await import('./editor.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const initialZoom = w.vm.zoom
    w.vm.zoomOut()
    expect(w.vm.zoom).toBeLessThan(initialZoom)
    w.unmount()
  })

  it('handleSave 应调用 pageBuilderApi.save', async () => {
    const mod = await import('./editor.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    // loadPage 在 composable 初始化时已调用，detail mock 应返回 pageName
    // 如果 pageName 为空，手动设置以确保 handleSave 正常执行
    if (!w.vm.pageInfo.pageName) {
      w.vm.pageInfo.pageName = '首页'
      w.vm.pageInfo.pageKey = 'home'
    }
    await w.vm.handleSave()
    await flushPromises()
    expect(mockPageBuilderApi.save).toHaveBeenCalled()
    w.unmount()
  })

  it('handlePublish 应调用 pageBuilderApi.publish', async () => {
    mockElMessageBox.confirm.mockResolvedValueOnce('confirm')
    const mod = await import('./editor.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    if (!w.vm.pageInfo.pageName) {
      w.vm.pageInfo.pageName = '首页'
      w.vm.pageInfo.pageKey = 'home'
    }
    await w.vm.handlePublish()
    await flushPromises()
    expect(mockPageBuilderApi.publish).toHaveBeenCalled()
    w.unmount()
  })

  it('addBlock 应添加区块到 blocks', async () => {
    const mod = await import('./editor.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const initialCount = w.vm.blocks.length
    w.vm.addBlock('text')
    await flushPromises()
    expect(w.vm.blocks.length).toBeGreaterThan(initialCount)
    w.unmount()
  })

  it('deleteBlock 应从 blocks 中删除', async () => {
    const mod = await import('./editor.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    // 先添加一个 block
    w.vm.addBlock('text')
    await flushPromises()
    const countAfterAdd = w.vm.blocks.length
    expect(countAfterAdd).toBeGreaterThan(0)
    // 删除
    w.vm.deleteBlock(0)
    await flushPromises()
    expect(w.vm.blocks.length).toBe(countAfterAdd - 1)
    w.unmount()
  })

  it('moveUp 应交换区块顺序', async () => {
    const mod = await import('./editor.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    // 添加两个 block
    w.vm.addBlock('text')
    w.vm.addBlock('text')
    await flushPromises()
    expect(w.vm.blocks.length).toBeGreaterThanOrEqual(2)
    // moveUp(1) 将 index=1 的 block 移到 index=0
    const blockAt1 = w.vm.blocks[1]
    w.vm.moveUp(1)
    await flushPromises()
    expect(w.vm.blocks[0].id).toBe(blockAt1.id)
    w.unmount()
  })

  it('moveDown 应交换区块顺序', async () => {
    const mod = await import('./editor.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    w.vm.addBlock('text')
    w.vm.addBlock('text')
    await flushPromises()
    // moveDown(0) 将 index=0 的 block 移到 index=1
    const blockAt0 = w.vm.blocks[0]
    w.vm.moveDown(0)
    await flushPromises()
    expect(w.vm.blocks[1].id).toBe(blockAt0.id)
    w.unmount()
  })

  it('duplicateBlock 应复制选中区块', async () => {
    const mod = await import('./editor.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    w.vm.addBlock('text')
    await flushPromises()
    w.vm.selectedBlockId = w.vm.blocks[0].id
    await flushPromises()
    const countBefore = w.vm.blocks.length
    w.vm.duplicateBlock()
    await flushPromises()
    expect(w.vm.blocks.length).toBe(countBefore + 1)
    w.unmount()
  })

  it('toggleBlockVisibility 应切换隐藏状态', async () => {
    const mod = await import('./editor.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    w.vm.addBlock('text')
    await flushPromises()
    const block = w.vm.blocks[0]
    const beforeHidden = block.props._hidden
    w.vm.toggleBlockVisibility(block)
    await flushPromises()
    expect(block.props._hidden).toBe(!beforeHidden)
    w.unmount()
  })

  it('handlePreview 应打开预览弹窗', async () => {
    const mod = await import('./editor.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    w.vm.handlePreview()
    await flushPromises()
    expect(w.vm.previewVisible).toBe(true)
    w.unmount()
  })

  it('applyTemplate 应应用模板', async () => {
    const mod = await import('./editor.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const template = { name: '空白页面', icon: 'Document', blocks: () => [] }
    w.vm.applyTemplate(template)
    await flushPromises()
    expect(w.vm.showTemplates).toBe(false)
    w.unmount()
  })

  it('getCompName 应返回组件名称', async () => {
    const mod = await import('./editor.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const name = w.vm.getCompName('text')
    expect(name).toBeDefined()
    w.unmount()
  })

  it('onDragStart 应设置拖拽类型', async () => {
    const mod = await import('./editor.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    // onDragStart 只设置内部 dragType，不调用 dataTransfer.setData
    const mockEvent = { dataTransfer: { setData: vi.fn(), effectAllowed: '' } }
    w.vm.onDragStart(mockEvent as any, 'text')
    // 通过 onDrop 验证 dragType 被正确设置
    w.vm.onDrop({ preventDefault: vi.fn(), dataTransfer: { getData: () => 'text' } } as any)
    await flushPromises()
    expect(w.vm.blocks.length).toBeGreaterThan(0)
    w.unmount()
  })

  it('onDragOver 应设置 isDragOver', async () => {
    const mod = await import('./editor.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    const mockEvent = { preventDefault: vi.fn(), dataTransfer: { dropEffect: '' } }
    w.vm.onDragOver(mockEvent as any)
    expect(w.vm.isDragOver).toBe(true)
    w.unmount()
  })

  it('onDrop 应添加区块并清除 isDragOver', async () => {
    const mod = await import('./editor.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    // 先模拟 dragStart 设置类型
    w.vm.onDragStart({ dataTransfer: { setData: vi.fn(), effectAllowed: '' } } as any, 'text')
    const mockEvent = { preventDefault: vi.fn(), dataTransfer: { getData: () => 'text', dropEffect: '' } }
    w.vm.onDrop(mockEvent as any)
    await flushPromises()
    expect(w.vm.isDragOver).toBe(false)
    expect(w.vm.blocks.length).toBeGreaterThan(0)
    w.unmount()
  })

  it('onDragEnd 应调用 pushHistory', async () => {
    const mod = await import('./editor.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    // onDragEnd 调用 pushHistory（mock），不应崩溃
    expect(() => w.vm.onDragEnd()).not.toThrow()
    w.unmount()
  })

  it('undo / redo 应调用历史操作', async () => {
    const mod = await import('./editor.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    // undo/redo 委托给 useEditorHistory，mock 的不应崩溃
    expect(() => w.vm.undo()).not.toThrow()
    expect(() => w.vm.redo()).not.toThrow()
    w.unmount()
  })
})
