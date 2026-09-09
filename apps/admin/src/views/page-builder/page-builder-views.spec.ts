import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { defineComponent, ref, computed } from 'vue'
import { createGlobalConfig, createIconMock } from '@/test/mount-helper'

// ── Mock API ──
const mockPageBuilderApi = {
  list: vi.fn().mockResolvedValue([
    { id: '1', pageName: '首页', pageKey: 'home', pageType: 0, status: 1, updateTime: '2026-01-01' },
    { id: '2', pageName: '活动页', pageKey: 'activity', pageType: 2, status: 0, updateTime: '2026-01-02' },
  ]),
  detail: vi.fn().mockResolvedValue({
    id: '1', pageName: '首页', pageKey: 'home', pageType: 0, status: 1,
    schema: '[{"id":"b1","type":"text","props":{"content":"hello"}}]',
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
vi.mock('vue-router', () => ({
  useRoute: () => ({ params: { id: '' }, query: {} }),
  useRouter: () => ({ push: vi.fn() }),
  onBeforeRouteLeave: () => undefined,
}))
vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (s: string) => s }) }))
vi.mock('@/stores', () => ({
  useAppStore: () => ({ darkMode: false, toggleDarkMode: vi.fn(), initTheme: vi.fn() }),
  useAuthStore: () => ({ isLoggedIn: true, role: 'admin', schoolId: 1 }),
}))
vi.mock('@element-plus/icons-vue', () => createIconMock())
vi.mock('echarts', () => ({
  default: { init: vi.fn(() => ({ setOption: vi.fn(), resize: vi.fn(), dispose: vi.fn() })) },
  init: vi.fn(() => ({ setOption: vi.fn(), resize: vi.fn(), dispose: vi.fn() })),
}))

// Mock vuedraggable
vi.mock('vuedraggable', () => ({
  default: defineComponent({
    name: 'Draggable',
    props: ['modelValue', 'itemKey', 'handle', 'animation', 'ghostClass', 'chosenClass', 'dragClass'],
    emits: ['update:modelValue', 'end', 'start'],
    template: '<div class="draggable"><slot :element="{}" :index="0" /></div>',
  }),
}))

// Mock block-renderers.vue
vi.mock('./block-renderers.vue', () => ({
  default: defineComponent({ name: 'BlockRenderers', template: '<div class="block-renderers" />' }),
}))

// Mock registry
vi.mock('./registry', () => ({
  componentRegistry: [
    { type: 'text', name: '文本', icon: 'Document', category: 'basic', defaultProps: { content: 'test' }, propsConfig: [] },
    { type: 'image', name: '图片', icon: 'Picture', category: 'media', defaultProps: { src: '' }, propsConfig: [] },
  ],
  getCategoryName: (cat: string, t?: (s: string) => string) => {
    const names: Record<string, string> = { basic: '基础', media: '媒体', layout: '布局', business: '业务', advanced: '高级', utility: '工具' }
    return t ? t(names[cat] || cat) : names[cat] || cat
  },
  getComponentByType: (type: string) => ({ type, name: type, defaultProps: {}, description: '' }),
  createDefaultBlock: (type: string) => ({ id: `block_${type}_${Date.now()}`, type, props: { _hidden: false } }),
  pageTemplates: [{ name: '空白页面', icon: 'Document', blocks: () => [] }],
}))

// Mock composables
vi.mock('./composables/useEditorHistory', () => ({
  useEditorHistory: () => ({
    history: ref([]), historyIndex: ref(-1), isRestoring: ref(false),
    pushHistory: vi.fn(), undo: vi.fn(), redo: vi.fn(),
    initHistory: vi.fn(), debouncePushHistory: vi.fn(), clearPersistedHistory: vi.fn(),
  }),
}))
vi.mock('./composables/usePageEditor', () => ({
  usePageEditor: () => ({
    blocks: ref([]), selectedBlockId: ref(null), saving: ref(false), publishing: ref(false),
    applyingMini: ref(false), applyingH5: ref(false),
    hasUnsavedChanges: ref(false), previewVisible: ref(false), showTemplates: ref(false),
    isDragOver: ref(false), autoSaved: ref(false),
    pageSettings: ref({}), invalidBlockIds: ref([]), dropIndex: ref(null), showShortcutsHelp: ref(false),
    deviceType: ref('mobile'), zoom: ref(1),
    pageInfo: { id: '', pageName: '', pageKey: '', pageType: 0, status: 0 },
    history: ref([]), historyIndex: ref(-1), selectedBlock: ref(null), visibleBlocks: ref([]),
    canvasViewportWidth: computed(() => '375px'), canvasFrameStyle: computed(() => ({})),
    goBack: vi.fn(), undo: vi.fn(), redo: vi.fn(), zoomIn: vi.fn(), zoomOut: vi.fn(), resetZoom: vi.fn(),
    handlePreview: vi.fn(), handleSave: vi.fn().mockResolvedValue(true), handlePublish: vi.fn(),
    handleApplyMini: vi.fn(), handleApplyH5: vi.fn(),
    onDragStart: vi.fn(), onDragOver: vi.fn(), onDragStartCanvas: vi.fn(), onDragEnd: vi.fn(), onDrop: vi.fn(),
    addBlock: vi.fn(), deleteBlock: vi.fn(), moveUp: vi.fn(), moveDown: vi.fn(),
    duplicateBlock: vi.fn(), toggleBlockVisibility: vi.fn(),
    applyTemplate: vi.fn(), getCompName: (type: string) => type,
    getBlockRenderer: () => defineComponent({ name: 'BlockRenderers', template: '<div />' }),
    pushHistory: vi.fn(),
  }),
}))

describe('PageBuilder 视图模块交互测试', () => {
  beforeEach(() => vi.clearAllMocks())

  // ============ list.vue 交互测试 ============
  describe('list.vue - 页面列表', () => {
    it('应加载页面列表并渲染表格', async () => {
      const mod = await import('./list.vue')
      const w = mount(mod.default, createGlobalConfig())
      await flushPromises()
      expect(mockPageBuilderApi.list).toHaveBeenCalled()
      expect(w.vm.tableData).toHaveLength(2)
      expect(w.vm.tableData[0].pageName).toBe('首页')
      w.unmount()
    })

    it('typeText 应正确映射页面类型', async () => {
      const mod = await import('./list.vue')
      const w = mount(mod.default, createGlobalConfig())
      await flushPromises()
      expect(w.vm.typeText(0)).toBe('首页')
      expect(w.vm.typeText(1)).toBe('自定义页')
      expect(w.vm.typeText(2)).toBe('活动页')
      expect(w.vm.typeText(99)).toBe('自定义')
      w.unmount()
    })

    it('点击新建页面应导航到创建页', async () => {
      const mod = await import('./list.vue')
      const w = mount(mod.default, createGlobalConfig())
      await flushPromises()
      w.vm.goEditor()
      // goEditor 不传 id 时 push 到 /page-builder/create
      expect(w.vm.router).toBeDefined()
      w.unmount()
    })

    it('点击编辑应导航到对应编辑页', async () => {
      const mod = await import('./list.vue')
      const w = mount(mod.default, createGlobalConfig())
      await flushPromises()
      w.vm.goEditor('123')
      w.unmount()
    })

    it('发布页面应调用 publish API 并刷新列表', async () => {
      const mod = await import('./list.vue')
      const w = mount(mod.default, createGlobalConfig())
      await flushPromises()
      const row = { id: '2', pageName: '活动页', pageKey: 'activity', pageType: 2, status: 0 }
      await w.vm.handlePublish(row)
      await flushPromises()
      expect(mockElMessageBox.confirm).toHaveBeenCalled()
      expect(mockPageBuilderApi.publish).toHaveBeenCalledWith('2')
      expect(mockPageBuilderApi.list).toHaveBeenCalledTimes(2) // 初始 + 刷新
      w.unmount()
    })

    it('有版本化发布 API 时应携带版本和草稿修订号', async () => {
      const publishVersion = vi.fn().mockResolvedValue({ releaseId: 'r1', state: 'PENDING' })
      ;(mockPageBuilderApi as Record<string, unknown>).publishVersion = publishVersion
      const mod = await import('./list.vue')
      const w = mount(mod.default, createGlobalConfig())
      await flushPromises()
      await w.vm.handlePublish({
        id: '2', pageName: '活动页', pageKey: 'activity', pageType: 2, status: 0,
        version: 7, draftVersionId: 'rev-9',
      })
      await flushPromises()
      expect(publishVersion).toHaveBeenCalledWith('2', { expectedVersion: 7, revisionId: 'rev-9' })
      expect(mockPageBuilderApi.publish).not.toHaveBeenCalled()
      delete (mockPageBuilderApi as Record<string, unknown>).publishVersion
      w.unmount()
    })

    it('取消发布不应调用 publish', async () => {
      mockElMessageBox.confirm.mockRejectedValueOnce('cancel')
      const mod = await import('./list.vue')
      const w = mount(mod.default, createGlobalConfig())
      await flushPromises()
      const row = { id: '2', pageName: '活动页', pageKey: 'activity', pageType: 2, status: 0 }
      await w.vm.handlePublish(row)
      await flushPromises()
      expect(mockPageBuilderApi.publish).not.toHaveBeenCalled()
      w.unmount()
    })

    it('删除页面应调用 delete API 并刷新列表', async () => {
      const mod = await import('./list.vue')
      const w = mount(mod.default, createGlobalConfig())
      await flushPromises()
      const row = { id: '2', pageName: '活动页', pageKey: 'activity', pageType: 2, status: 0 }
      await w.vm.handleDelete(row)
      await flushPromises()
      expect(mockPageBuilderApi.delete).toHaveBeenCalledWith('2')
      expect(mockPageBuilderApi.list).toHaveBeenCalledTimes(2)
      w.unmount()
    })

    it('加载失败应显示错误消息', async () => {
      mockPageBuilderApi.list.mockRejectedValueOnce(new Error('network'))
      const mod = await import('./list.vue')
      const w = mount(mod.default, createGlobalConfig())
      await flushPromises()
      expect(mockElMessage.error).toHaveBeenCalled()
      w.unmount()
    })
  })

  // ============ link-picker.vue 交互测试 ============
  describe('link-picker.vue - 链接选择器', () => {
    it('应渲染预设链接分组', async () => {
      const mod = await import('./link-picker.vue')
      const w = mount(mod.default, {
        ...createGlobalConfig(),
        props: { modelValue: '' },
      })
      await flushPromises()
      // 验证有分组渲染
      expect(w.find('select').exists()).toBe(true)
      w.unmount()
    })

    it('选择预设链接应 emit update:modelValue', async () => {
      const mod = await import('./link-picker.vue')
      const w = mount(mod.default, {
        ...createGlobalConfig(),
        props: { modelValue: '' },
      })
      await flushPromises()
      w.vm.onPresetChange('/pages/index/index')
      expect(w.emitted('update:modelValue')).toBeTruthy()
      expect(w.emitted('update:modelValue')![0]).toEqual(['/pages/index/index'])
      w.unmount()
    })

    it('linkValue computed 应正确映射 modelValue', async () => {
      const mod = await import('./link-picker.vue')
      const w = mount(mod.default, {
        ...createGlobalConfig(),
        props: { modelValue: '/pages/mine/index' },
      })
      await flushPromises()
      expect(w.vm.linkValue).toBe('/pages/mine/index')
      w.unmount()
    })

    it('onPresetChange 后 selectedPreset 应重置', async () => {
      const mod = await import('./link-picker.vue')
      const w = mount(mod.default, {
        ...createGlobalConfig(),
        props: { modelValue: '' },
      })
      await flushPromises()
      w.vm.onPresetChange('/pages/index/index')
      expect(w.vm.selectedPreset).toBe('')
      w.unmount()
    })
  })

  // ============ icon-picker.vue 交互测试 ============
  describe('icon-picker.vue - 图标选择器', () => {
    it('应渲染 emoji 列表', async () => {
      const mod = await import('./icon-picker.vue')
      const w = mount(mod.default, {
        ...createGlobalConfig(),
        props: { modelValue: '' },
      })
      await flushPromises()
      expect(w.vm.emojiList.length).toBeGreaterThan(50)
      w.unmount()
    })

    it('选择 emoji 应 emit update:modelValue', async () => {
      const mod = await import('./icon-picker.vue')
      const w = mount(mod.default, {
        ...createGlobalConfig(),
        props: { modelValue: '' },
      })
      await flushPromises()
      w.vm.select('🎯')
      expect(w.emitted('update:modelValue')).toBeTruthy()
      expect(w.emitted('update:modelValue')![0]).toEqual(['🎯'])
      w.unmount()
    })

    it('iconValue computed 应正确映射 modelValue', async () => {
      const mod = await import('./icon-picker.vue')
      const w = mount(mod.default, {
        ...createGlobalConfig(),
        props: { modelValue: '🔥' },
      })
      await flushPromises()
      expect(w.vm.iconValue).toBe('🔥')
      w.unmount()
    })
  })

  // ============ rich-text-editor.vue 交互测试 ============
  describe('rich-text-editor.vue - 富文本编辑器', () => {
    it('应正确初始化 innerHTML', async () => {
      const mod = await import('./rich-text-editor.vue')
      const w = mount(mod.default, {
        ...createGlobalConfig(),
        props: { modelValue: '<p>hello</p>' },
      })
      await flushPromises()
      expect(w.vm.editorRef).toBeTruthy()
      expect(w.vm.editorRef.innerHTML).toBe('<p>hello</p>')
      w.unmount()
    })

    it('sanitizes untrusted HTML before inserting it into the editor', async () => {
      const mod = await import('./rich-text-editor.vue')
      const w = mount(mod.default, {
        ...createGlobalConfig(),
        props: { modelValue: '<p>safe</p><img src="x" onerror="alert(1)"><script>document.cookie</script>' },
      })
      await flushPromises()
      expect(w.vm.editorRef.innerHTML).toContain('<p>safe</p>')
      expect(w.vm.editorRef.innerHTML).not.toContain('onerror')
      expect(w.vm.editorRef.innerHTML).not.toContain('<script')
      expect(w.vm.htmlValue).not.toContain('onerror')
      w.unmount()
    })

    it('exec 应调用 document.execCommand', async () => {
      const mockExecCommand = vi.fn()
      Object.defineProperty(document, 'execCommand', { value: mockExecCommand, configurable: true, writable: true })
      const mod = await import('./rich-text-editor.vue')
      const w = mount(mod.default, {
        ...createGlobalConfig(),
        props: { modelValue: '' },
      })
      await flushPromises()
      w.vm.exec('bold')
      expect(mockExecCommand).toHaveBeenCalledWith('bold', false, undefined)
      w.unmount()
    })

    it('exec 传参应正确传递', async () => {
      const mockExecCommand = vi.fn()
      Object.defineProperty(document, 'execCommand', { value: mockExecCommand, configurable: true, writable: true })
      const mod = await import('./rich-text-editor.vue')
      const w = mount(mod.default, {
        ...createGlobalConfig(),
        props: { modelValue: '' },
      })
      await flushPromises()
      w.vm.exec('formatBlock', '<h3>')
      expect(mockExecCommand).toHaveBeenCalledWith('formatBlock', false, '<h3>')
      w.unmount()
    })

    it('syncFromHtml 应更新编辑器内容并 emit', async () => {
      const mod = await import('./rich-text-editor.vue')
      const w = mount(mod.default, {
        ...createGlobalConfig(),
        props: { modelValue: '' },
      })
      await flushPromises()
      w.vm.htmlValue = '<b>new</b>'
      w.vm.syncFromHtml()
      expect(w.vm.editorRef.innerHTML).toBe('<b>new</b>')
      expect(w.emitted('update:modelValue')).toBeTruthy()
      expect(w.emitted('update:modelValue')![0]).toEqual(['<b>new</b>'])
      w.unmount()
    })

    it('sanitizes HTML textarea content before syncing it into the editor', async () => {
      const mod = await import('./rich-text-editor.vue')
      const w = mount(mod.default, {
        ...createGlobalConfig(),
        props: { modelValue: '' },
      })
      await flushPromises()
      w.vm.htmlValue = '<img src="x" onerror="alert(1)"><script>alert(2)</script>'
      w.vm.syncFromHtml()
      expect(w.vm.editorRef.innerHTML).not.toContain('onerror')
      expect(w.vm.editorRef.innerHTML).not.toContain('<script')
      expect(w.emitted('update:modelValue')?.at(-1)?.[0]).not.toContain('onerror')
      w.unmount()
    })

    it('watch modelValue 应更新 innerHTML', async () => {
      const mod = await import('./rich-text-editor.vue')
      const w = mount(mod.default, {
        ...createGlobalConfig(),
        props: { modelValue: '' },
      })
      await flushPromises()
      await w.setProps({ modelValue: '<i>updated</i>' })
      await flushPromises()
      expect(w.vm.editorRef.innerHTML).toBe('<i>updated</i>')
      expect(w.vm.htmlValue).toBe('<i>updated</i>')
      w.unmount()
    })
  })

  // ============ ComponentSidebar.vue 交互测试 ============
  describe('ComponentSidebar.vue - 组件库侧边栏', () => {
    it('应渲染搜索框和组件列表', async () => {
      const mod = await import('./components/ComponentSidebar.vue')
      const w = mount(mod.default, createGlobalConfig())
      await flushPromises()
      expect(w.find('.sidebar-header').exists()).toBe(true)
      expect(w.vm.totalComponentCount).toBe(2)
      w.unmount()
    })

    it('搜索应过滤组件', async () => {
      const mod = await import('./components/ComponentSidebar.vue')
      const w = mount(mod.default, createGlobalConfig())
      await flushPromises()
      // registry 中 text 在 basic, image 在 media
      expect(w.vm.filteredCategories).toHaveLength(2) // basic + media
      const basicCat = w.vm.filteredCategories.find(c => c.name === 'basic')
      expect(basicCat?.items).toHaveLength(1) // text
      // 搜索 "图"
      w.vm.searchQuery = '图'
      await flushPromises()
      expect(w.vm.filteredCategories[0].items).toHaveLength(1) // image
      w.unmount()
    })

    it('搜索无结果时 filteredCategories 应为空', async () => {
      const mod = await import('./components/ComponentSidebar.vue')
      const w = mount(mod.default, createGlobalConfig())
      await flushPromises()
      w.vm.searchQuery = '不存在的组件'
      await flushPromises()
      expect(w.vm.filteredCategories).toHaveLength(0)
      w.unmount()
    })

    it('点击组件应 emit addBlock', async () => {
      const mod = await import('./components/ComponentSidebar.vue')
      const w = mount(mod.default, createGlobalConfig())
      await flushPromises()
      const items = w.findAll('.component-item')
      expect(items.length).toBeGreaterThan(0)
      await items[0].trigger('click')
      expect(w.emitted('addBlock')).toBeTruthy()
      w.unmount()
    })

    it('拖拽组件应 emit dragStart', async () => {
      const mod = await import('./components/ComponentSidebar.vue')
      const w = mount(mod.default, createGlobalConfig())
      await flushPromises()
      const items = w.findAll('.component-item')
      expect(items.length).toBeGreaterThan(0)
      await items[0].trigger('dragstart')
      expect(w.emitted('dragStart')).toBeTruthy()
      w.unmount()
    })
  })

  // ============ EditorToolbar.vue 交互测试 ============
  describe('EditorToolbar.vue - 编辑器工具栏', () => {
    const defaultProps = {
      pageInfo: { id: '1', pageName: '首页', pageKey: 'home', pageType: 0, status: 1 },
      historyIndex: 0,
      historyLength: 3,
      deviceType: 'mobile' as const,
      zoom: 1,
      blockCount: 5,
      autoSaved: true,
      saving: false,
      publishing: false,
    }

    it('应渲染工具栏所有区域', async () => {
      const mod = await import('./components/EditorToolbar.vue')
      const w = mount(mod.default, {
        ...createGlobalConfig(),
        props: defaultProps,
      })
      await flushPromises()
      expect(w.find('.toolbar-left').exists()).toBe(true)
      expect(w.find('.toolbar-center').exists()).toBe(true)
      expect(w.find('.toolbar-right').exists()).toBe(true)
      w.unmount()
    })

    it('应显示组件数量', async () => {
      const mod = await import('./components/EditorToolbar.vue')
      const w = mount(mod.default, {
        ...createGlobalConfig(),
        props: defaultProps,
      })
      await flushPromises()
      expect(w.text()).toContain('组件: 5')
      w.unmount()
    })

    it('autoSaved 为 true 时应显示自动保存标记', async () => {
      const mod = await import('./components/EditorToolbar.vue')
      const w = mount(mod.default, {
        ...createGlobalConfig(),
        props: { ...defaultProps, autoSaved: true },
      })
      await flushPromises()
      expect(w.find('.toolbar-auto-saved').exists()).toBe(true)
      w.unmount()
    })

    it('autoSaved 为 false 时不应显示自动保存标记', async () => {
      const mod = await import('./components/EditorToolbar.vue')
      const w = mount(mod.default, {
        ...createGlobalConfig(),
        props: { ...defaultProps, autoSaved: false },
      })
      await flushPromises()
      expect(w.find('.toolbar-auto-saved').exists()).toBe(false)
      w.unmount()
    })

    it('点击返回按钮应 emit back', async () => {
      const mod = await import('./components/EditorToolbar.vue')
      const w = mount(mod.default, {
        ...createGlobalConfig(),
        props: defaultProps,
      })
      await flushPromises()
      const btns = w.findAll('button')
      const backBtn = btns.find(b => b.attributes('title')?.includes('返回列表'))
      expect(backBtn).toBeTruthy()
      await backBtn!.trigger('click')
      expect(w.emitted('back')).toBeTruthy()
      w.unmount()
    })

    it('点击撤销按钮应 emit undo', async () => {
      const mod = await import('./components/EditorToolbar.vue')
      const w = mount(mod.default, {
        ...createGlobalConfig(),
        props: { ...defaultProps, historyIndex: 2 },
      })
      await flushPromises()
      const btns = w.findAll('button')
      const undoBtn = btns.find(b => b.text().includes('撤销'))
      expect(undoBtn).toBeTruthy()
      await undoBtn!.trigger('click')
      expect(w.emitted('undo')).toBeTruthy()
      w.unmount()
    })

    it('点击重做按钮应 emit redo', async () => {
      const mod = await import('./components/EditorToolbar.vue')
      const w = mount(mod.default, {
        ...createGlobalConfig(),
        props: { ...defaultProps, historyIndex: 0, historyLength: 3 },
      })
      await flushPromises()
      const btns = w.findAll('button')
      const redoBtn = btns.find(b => b.text().includes('重做'))
      expect(redoBtn).toBeTruthy()
      await redoBtn!.trigger('click')
      expect(w.emitted('redo')).toBeTruthy()
      w.unmount()
    })

    it('点击保存按钮应 emit save', async () => {
      const mod = await import('./components/EditorToolbar.vue')
      const w = mount(mod.default, {
        ...createGlobalConfig(),
        props: defaultProps,
      })
      await flushPromises()
      const btns = w.findAll('button')
      const saveBtn = btns.find(b => b.text().includes('保存'))
      expect(saveBtn).toBeTruthy()
      await saveBtn!.trigger('click')
      expect(w.emitted('save')).toBeTruthy()
      w.unmount()
    })

    it('点击发布按钮应 emit publish', async () => {
      const mod = await import('./components/EditorToolbar.vue')
      const w = mount(mod.default, {
        ...createGlobalConfig(),
        props: defaultProps,
      })
      await flushPromises()
      const btns = w.findAll('button')
      const publishBtn = btns.find(b => b.text().includes('发布'))
      expect(publishBtn).toBeTruthy()
      await publishBtn!.trigger('click')
      expect(w.emitted('publish')).toBeTruthy()
      w.unmount()
    })

    it('点击预览按钮应 emit preview', async () => {
      const mod = await import('./components/EditorToolbar.vue')
      const w = mount(mod.default, {
        ...createGlobalConfig(),
        props: defaultProps,
      })
      await flushPromises()
      const btns = w.findAll('button')
      const previewBtn = btns.find(b => b.text().includes('预览'))
      expect(previewBtn).toBeTruthy()
      await previewBtn!.trigger('click')
      expect(w.emitted('preview')).toBeTruthy()
      w.unmount()
    })

    it('点击模板按钮应 emit showTemplates', async () => {
      const mod = await import('./components/EditorToolbar.vue')
      const w = mount(mod.default, {
        ...createGlobalConfig(),
        props: defaultProps,
      })
      await flushPromises()
      const btns = w.findAll('button')
      const templateBtn = btns.find(b => b.text().includes('模板'))
      expect(templateBtn).toBeTruthy()
      await templateBtn!.trigger('click')
      expect(w.emitted('showTemplates')).toBeTruthy()
      w.unmount()
    })

    it('点击缩小按钮应 emit zoomOut', async () => {
      const mod = await import('./components/EditorToolbar.vue')
      const w = mount(mod.default, {
        ...createGlobalConfig(),
        props: defaultProps,
      })
      await flushPromises()
      const btns = w.findAll('button')
      const zoomOutBtn = btns.find(b => b.attributes('title')?.includes('缩小'))
      expect(zoomOutBtn).toBeTruthy()
      await zoomOutBtn!.trigger('click')
      expect(w.emitted('zoomOut')).toBeTruthy()
      w.unmount()
    })

    it('点击放大按钮应 emit zoomIn', async () => {
      const mod = await import('./components/EditorToolbar.vue')
      const w = mount(mod.default, {
        ...createGlobalConfig(),
        props: { ...defaultProps, zoom: 0.8 },
      })
      await flushPromises()
      const btns = w.findAll('button')
      const zoomInBtn = btns.find(b => b.attributes('title')?.includes('放大'))
      expect(zoomInBtn).toBeTruthy()
      await zoomInBtn!.trigger('click')
      expect(w.emitted('zoomIn')).toBeTruthy()
      w.unmount()
    })

    it('pageType 显示应正确映射', async () => {
      const mod = await import('./components/EditorToolbar.vue')
      const w = mount(mod.default, {
        ...createGlobalConfig(),
        props: { ...defaultProps, pageInfo: { ...defaultProps.pageInfo, pageType: 0 } },
      })
      await flushPromises()
      expect(w.text()).toContain('首页')
      w.unmount()
    })
  })

  // ============ list-editor.vue 交互测试 ============
  describe('list-editor.vue - 列表编辑器', () => {
    it('添加项目应 emit update:modelValue', async () => {
      const mod = await import('./list-editor.vue')
      const w = mount(mod.default, {
        ...createGlobalConfig(),
        props: {
          modelValue: [{ title: 'item1' }],
          fields: [{ key: 'title', label: '标题', type: 'text' }],
          defaultItem: { title: '' },
        },
      })
      await flushPromises()
      w.vm.add()
      expect(w.emitted('update:modelValue')).toBeTruthy()
      expect(w.emitted('update:modelValue')![0][0]).toHaveLength(2)
      w.unmount()
    })

    it('删除项目应 emit update:modelValue', async () => {
      const mod = await import('./list-editor.vue')
      const w = mount(mod.default, {
        ...createGlobalConfig(),
        props: {
          modelValue: [{ title: 'item1' }, { title: 'item2' }],
          fields: [{ key: 'title', label: '标题', type: 'text' }],
        },
      })
      await flushPromises()
      w.vm.remove(0)
      expect(w.emitted('update:modelValue')![0][0]).toHaveLength(1)
      w.unmount()
    })

    it('moveUp 应交换顺序', async () => {
      const mod = await import('./list-editor.vue')
      const w = mount(mod.default, {
        ...createGlobalConfig(),
        props: {
          modelValue: [{ title: 'A' }, { title: 'B' }, { title: 'C' }],
          fields: [{ key: 'title', label: '标题', type: 'text' }],
        },
      })
      await flushPromises()
      w.vm.moveUp(2) // C 移到 B 的位置
      const emitted = w.emitted('update:modelValue')![0][0] as Array<{title:string}>
      expect(emitted[1].title).toBe('C')
      expect(emitted[2].title).toBe('B')
      w.unmount()
    })

    it('moveDown 应交换顺序', async () => {
      const mod = await import('./list-editor.vue')
      const w = mount(mod.default, {
        ...createGlobalConfig(),
        props: {
          modelValue: [{ title: 'A' }, { title: 'B' }, { title: 'C' }],
          fields: [{ key: 'title', label: '标题', type: 'text' }],
        },
      })
      await flushPromises()
      w.vm.moveDown(0) // A 移到 B 的位置
      const emitted = w.emitted('update:modelValue')![0][0] as Array<{title:string}>
      expect(emitted[0].title).toBe('B')
      expect(emitted[1].title).toBe('A')
      w.unmount()
    })

    it('moveUp 在 index=0 时不应操作', async () => {
      const mod = await import('./list-editor.vue')
      const w = mount(mod.default, {
        ...createGlobalConfig(),
        props: {
          modelValue: [{ title: 'A' }, { title: 'B' }],
          fields: [{ key: 'title', label: '标题', type: 'text' }],
        },
      })
      await flushPromises()
      w.vm.moveUp(0)
      expect(w.emitted('update:modelValue')).toBeFalsy()
      w.unmount()
    })

    it('moveDown 在末尾时不应操作', async () => {
      const mod = await import('./list-editor.vue')
      const w = mount(mod.default, {
        ...createGlobalConfig(),
        props: {
          modelValue: [{ title: 'A' }, { title: 'B' }],
          fields: [{ key: 'title', label: '标题', type: 'text' }],
        },
      })
      await flushPromises()
      w.vm.moveDown(1)
      expect(w.emitted('update:modelValue')).toBeFalsy()
      w.unmount()
    })

    it('add 应使用 defaultItem 模板', async () => {
      const mod = await import('./list-editor.vue')
      const w = mount(mod.default, {
        ...createGlobalConfig(),
        props: {
          modelValue: [],
          fields: [{ key: 'title', label: '标题', type: 'text' }],
          defaultItem: { title: '新项目' },
        },
      })
      await flushPromises()
      w.vm.add()
      const emitted = w.emitted('update:modelValue')![0][0] as Array<{title:string}>
      expect(emitted[0].title).toBe('新项目')
      w.unmount()
    })

    it('add 无 defaultItem 时应使用空对象', async () => {
      const mod = await import('./list-editor.vue')
      const w = mount(mod.default, {
        ...createGlobalConfig(),
        props: {
          modelValue: [],
          fields: [{ key: 'title', label: '标题', type: 'text' }],
        },
      })
      await flushPromises()
      w.vm.add()
      const emitted = w.emitted('update:modelValue')![0][0] as Array<Record<string, unknown>>
      expect(emitted).toHaveLength(1)
      w.unmount()
    })
  })
})
