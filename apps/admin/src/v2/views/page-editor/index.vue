<template>
  <div class="studio" :style="cssVars" :data-editor-theme="resolvedTheme" @keydown="handleKeydown" tabindex="0">
    <header class="topbar">
      <div class="brand-lockup">
        <div class="brand-icon">F</div>
        <div>
          <strong>Feige Studio</strong>
          <span>校园体验编辑器</span>
        </div>
      </div>
      <div class="topbar-center">
        <div class="breadcrumb"><span>工作区</span><i>/</i><strong>{{ page.settings?.navTitle || pageKey }}</strong></div>
        <div class="save-state"><span class="pulse" :class="status"></span>{{ statusText }}<small v-if="lastSavedAt">· {{ formatTime(lastSavedAt) }}</small></div>
      </div>
      <div class="topbar-actions">
        <el-button circle text :disabled="!canUndo" title="撤销（⌘/Ctrl + Z）" aria-label="撤销" @click="undo"><el-icon><RefreshLeft /></el-icon></el-button>
        <el-button circle text :disabled="!canRedo" title="重做（⌘/Ctrl + Shift + Z）" aria-label="重做" @click="redo"><el-icon><RefreshRight /></el-icon></el-button>
        <span class="action-divider"></span>
        <el-tooltip content="手机预览" placement="bottom"><el-button :class="['device-button', device === 'mobile' && 'is-active']" text aria-label="手机预览" @click="device = 'mobile'"><el-icon><Iphone /></el-icon></el-button></el-tooltip>
        <el-tooltip content="平板预览" placement="bottom"><el-button :class="['device-button', device === 'tablet' && 'is-active']" text aria-label="平板预览" @click="device = 'tablet'"><el-icon><Monitor /></el-icon></el-button></el-tooltip>
        <el-tooltip content="H5 预览" placement="bottom"><el-button :class="['device-button', device === 'desktop' && 'is-active']" text aria-label="H5 预览" @click="device = 'desktop'"><el-icon><View /></el-icon></el-button></el-tooltip>
        <div class="theme-switcher" role="group" aria-label="?????">
          <button v-for="option in themeOptions" :key="option.value" type="button" :class="{ 'is-active': editorThemeMode === option.value }" @click="setTheme(option.value)">{{ option.label }}</button>
        </div>
        <el-button class="real-preview-button" text @click="openRealPreview"><el-icon><View /></el-icon>???? H5</el-button>
        <el-button class="snapshot-button" text @click="snapshotOpen = true"><el-icon><Clock /></el-icon>快照</el-button>
        <el-button class="save-button" type="primary" @click="saveDraft"><el-icon><Check /></el-icon>保存草稿</el-button>
      </div>
    </header>

    <div class="sync-strip">
      <el-icon><Connection /></el-icon>
      <span>本地草稿</span><i></i><span>同源窗口实时同步</span>
      <span class="sync-caption">服务端发布同步需接入 V2 页面配置 API</span>
    </div>

    <main class="workspace">
      <aside class="sidebar left-sidebar">
        <section class="sidebar-section workspace-section">
          <div class="section-kicker">DESIGN SYSTEM</div>
          <button :class="['nav-item', scope === 'global' && 'is-active']" aria-label="全局设计" @click="setScope('global')">
            <span class="nav-icon"><el-icon><Brush /></el-icon></span><span>全局设计</span><el-icon class="nav-arrow"><ArrowRight /></el-icon>
          </button>
          <button :class="['nav-item', scope === 'page' && 'is-active']" aria-label="页面设置" @click="setScope('page')">
            <span class="nav-icon"><el-icon><Document /></el-icon></span><span>页面设置</span><el-icon class="nav-arrow"><ArrowRight /></el-icon>
          </button>
        </section>

        <section class="sidebar-section pages-section">
          <div class="section-heading"><div><div class="section-kicker">PAGES</div><strong>页面</strong></div><el-button circle text aria-label="页面操作" @click="pageMenuOpen = !pageMenuOpen"><el-icon><MoreFilled /></el-icon></el-button></div>
          <div v-if="pageMenuOpen" class="floating-menu page-menu">
            <button @click="renameCurrentPage">重命名当前页</button><button @click="duplicateCurrentPage">复制当前页</button><button class="danger" @click="deleteCurrentPage">删除当前页</button>
          </div>
          <button v-for="key in pageKeys" :key="key" :class="['page-row', key === pageKey && 'is-active']" @click="switchPage(key)">
            <span class="page-dot" :class="key === pageKey && 'is-active'"></span><span class="page-name">{{ document.pages[key]?.settings?.navTitle || key }}</span><small>/{{ key }}</small>
          </button>
          <button class="create-page" @click="createPage"><el-icon><Plus /></el-icon>新建页面</button>
        </section>

        <section class="sidebar-section library-section">
          <div class="section-heading"><div><div class="section-kicker">COMPONENTS</div><strong>组件库</strong></div><span class="component-count">{{ filteredBlocks.length }}</span></div>
          <div class="search-wrap"><el-icon><Search /></el-icon><input ref="searchInput" v-model="search" placeholder="搜索组件" aria-label="搜索组件" /><kbd>/</kbd></div>
          <div class="category-tabs"><button v-for="category in categories" :key="category.value" :class="categoryFilter === category.value && 'is-active'" @click="categoryFilter = category.value">{{ category.label }}</button></div>
          <div class="library-list">
            <button v-for="item in filteredBlocks" :key="item.type" class="library-card" @click="addBlock(item.type)">
              <span class="library-icon" :class="item.tone"><el-icon><component :is="item.icon" /></el-icon></span><span class="library-copy"><strong>{{ item.label }}</strong><small>{{ item.description }}</small></span><el-icon class="library-add"><Plus /></el-icon>
            </button>
          </div>
        </section>
      </aside>

      <section class="canvas-area">
        <div class="canvas-header">
          <div><span class="canvas-eyebrow">LIVE PREVIEW</span><h1>{{ page.settings?.navTitle || pageKey }}</h1></div>
          <div class="canvas-meta"><span>{{ deviceLabel }}</span><i></i><span>{{ blocks.length }} 个组件</span><button class="canvas-refresh" aria-label="刷新预览" @click="previewKey++"><el-icon><Refresh /></el-icon></button></div>
        </div>
        <div class="canvas-stage">
          <div :class="['device-shell', device]">
            <div class="device-chrome" v-if="device !== 'desktop'"><span class="camera-dot"></span><span class="device-time">9:41</span><span class="device-signal">● ● ●</span></div>
            <div class="preview-browser" v-else><span class="browser-dot red"></span><span class="browser-dot yellow"></span><span class="browser-dot green"></span><span class="browser-url">feige-campus.local/{{ pageKey }}</span></div>
            <div :key="previewKey" class="preview-viewport" :style="pageStyle" @click="selectBlock(null)">
              <div class="preview-nav"><button class="preview-back" aria-label="返回"><el-icon><ArrowLeft /></el-icon></button><strong>{{ page.settings?.navTitle || '校园首页' }}</strong><button class="preview-more" aria-label="更多"><el-icon><MoreFilled /></el-icon></button></div>
              <div v-if="!blocks.length" class="empty-state"><div class="empty-icon"><el-icon><Plus /></el-icon></div><strong>开始构建你的页面</strong><span>从左侧组件库添加第一个组件</span><button @click.stop="addBlock('title')">添加标题</button></div>
              <article v-for="(block, index) in blocks" :key="block.id" :class="['preview-block', selectedId === block.id && 'is-selected', block.type]" @click.stop="selectBlock(block.id)">
                <div v-if="selectedId === block.id" class="selection-toolbar"><span>{{ labelOf(block.type) }}</span><button title="上移" aria-label="上移" :disabled="index === 0" @click.stop="moveBlock(block.id, -1)"><el-icon><ArrowUp /></el-icon></button><button title="下移" aria-label="下移" :disabled="index === blocks.length - 1" @click.stop="moveBlock(block.id, 1)"><el-icon><ArrowDown /></el-icon></button><button title="复制" aria-label="复制组件" @click.stop="duplicateBlock(block.id)"><el-icon><CopyDocument /></el-icon></button><button title="删除" aria-label="删除组件" @click.stop="removeBlock(block.id)"><el-icon><Delete /></el-icon></button></div>
                <div class="block-inner">
                  <template v-if="block.type === 'title'"><div class="eyebrow-pill">FEIGE CAMPUS</div><h2>{{ propText(block, 'content', '页面标题') }}</h2><p>{{ propText(block, 'subTitle', '让每一次发现、交易与互助都更简单') }}</p></template>
                  <template v-else-if="block.type === 'text' || block.type === 'rich-text'"><p class="text-preview">{{ propText(block, block.type === 'text' ? 'content' : 'html', '点击编辑文案') }}</p></template>
                  <template v-else-if="block.type === 'button'"><button class="preview-action">{{ propText(block, 'text', '立即行动') }}<el-icon><ArrowRight /></el-icon></button></template>
                  <template v-else-if="block.type === 'image' || block.type === 'carousel' || block.type === 'image-group'"><div class="visual-placeholder"><el-icon><PictureFilled /></el-icon><span>{{ labelOf(block.type) }}</span><small>媒体内容预览</small></div></template>
                  <template v-else-if="block.type === 'notice'"><div class="notice-preview"><el-icon><Bell /></el-icon><div><strong>{{ propText(block, 'title', '校园公告') }}</strong><span>{{ propText(block, 'text', '重要通知会显示在这里') }}</span></div><el-icon><ArrowRight /></el-icon></div></template>
                  <template v-else-if="block.type === 'grid'"><div class="section-title"><strong>{{ propText(block, 'title', '快捷服务') }}</strong><span>全部</span></div><div class="service-grid"><div v-for="item in ['论坛','二手','跑腿','课程']" :key="item"><span class="service-icon"><el-icon><component :is="serviceIcon(item)" /></el-icon></span><small>{{ item }}</small></div></div></template>
                  <template v-else-if="block.type === 'post-list' || block.type === 'secondhand-list' || block.type === 'errand-list'"><div class="section-title"><strong>{{ propText(block, 'title', labelOf(block.type)) }}</strong><span>查看全部</span></div><div v-for="item in 2" :key="item" class="feed-row"><span class="feed-avatar">{{ item === 1 ? '校' : '新' }}</span><span class="feed-copy"><strong>{{ item === 1 ? '今天校园里有什么新鲜事？' : '限时优惠，欢迎来看看' }}</strong><small>{{ item }} 小时前 · {{ item + 2 }} 条评论</small></span><span class="feed-mark">•••</span></div></template>
                  <template v-else-if="block.type === 'schedule-table'"><div class="section-title"><strong>今日课程</strong><span>课表</span></div><div class="schedule-card"><span class="schedule-time">08:00</span><div><strong>高等数学</strong><small>明德楼 · 302</small></div><span class="schedule-tag">进行中</span></div></template>
                  <template v-else-if="block.type === 'chat-entry' || block.type === 'ai-chat-entry'"><div class="assistant-card"><span class="assistant-orb"><el-icon><ChatDotRound /></el-icon></span><div><strong>{{ propText(block, 'title', block.type === 'ai-chat-entry' ? 'AI 校园助手' : '校园私信') }}</strong><small>{{ propText(block, 'desc', '有什么需要帮忙的吗？') }}</small></div><el-icon><ArrowRight /></el-icon></div></template>
                  <template v-else><div class="generic-card"><span class="generic-icon"><el-icon><component :is="genericIcon(block.type)" /></el-icon></span><div><strong>{{ propText(block, 'title', labelOf(block.type)) }}</strong><small>{{ propText(block, 'desc', '校园服务组件预览') }}</small></div><el-icon><ArrowRight /></el-icon></div></template>
                </div>
              </article>
            </div>
          </div>
        </div>
      </section>

      <aside class="sidebar inspector-sidebar">
        <div class="inspector-top"><div><span class="section-kicker">INSPECTOR</span><h2>{{ inspectorTitle }}</h2></div><button class="inspector-close" aria-label="取消选择" @click="selectBlock(null)"><el-icon><Close /></el-icon></button></div>
        <div v-if="error" class="error-banner"><el-icon><WarningFilled /></el-icon>{{ error }}</div>
        <template v-if="scope === 'global'"><div class="inspector-intro">统一管理校园产品的色彩、字体与空间节奏。所有页面会实时继承这些设计令牌。</div><div class="token-card"><div class="token-heading"><span class="token-swatch" :style="{ background: global.primaryColor }"></span><strong>品牌系统</strong><small>Brand</small></div><ColorField label="品牌主色" :value="global.primaryColor" @update="updateGlobal('primaryColor', $event)" /><ColorField label="强调色" :value="global.accentColor" @update="updateGlobal('accentColor', $event)" /></div><InspectorSection title="页面表面"><ColorField label="基础背景" :value="global.pageBackground" @update="updateGlobal('pageBackground', $event)" /><ColorField label="卡片表面" :value="global.surfaceColor" @update="updateGlobal('surfaceColor', $event)" /><div class="field"><div class="field-label"><span>圆角</span><output>{{ global.radius }}px</output></div><el-slider v-model="global.radius" :min="0" :max="32" :show-tooltip="false" @change="updateGlobal('radius', global.radius)" /></div></InspectorSection><InspectorSection title="密度与字体"><div class="field"><div class="field-label"><span>界面密度</span></div><el-segmented v-model="global.density" :options="densityOptions" @change="updateGlobal('density', global.density)" /></div><div class="field"><div class="field-label"><span>字体</span></div><el-select v-model="global.fontFamily" @change="updateGlobal('fontFamily', global.fontFamily)"><el-option label="现代无衬线" value="Inter, -apple-system, BlinkMacSystemFont, 'Segoe UI', sans-serif" /><el-option label="系统默认" value="system-ui, sans-serif" /></el-select></div></InspectorSection></template>
        <template v-else-if="scope === 'page'"><div class="inspector-intro">当前页面的结构与入口配置。修改会立即反馈到中间预览画布。</div><InspectorSection title="页面信息"><div class="field"><div class="field-label"><span>页面名称</span></div><el-input :model-value="page.settings?.navTitle || pageKey" @update:model-value="updatePageSetting('navTitle', $event)" /></div><div class="field"><div class="field-label"><span>路由 Key</span><small>只读</small></div><el-input :model-value="pageKey" disabled /></div></InspectorSection><InspectorSection title="页面外观"><ColorField label="页面背景" :value="String(page.settings?.bgColor || global.pageBackground)" @update="updatePageSetting('bgColor', $event)" /><ColorField label="页面强调色" :value="String(page.settings?.accentColor || global.primaryColor)" @update="updatePageSetting('accentColor', $event)" /></InspectorSection><div class="page-tip"><el-icon><Mouse /></el-icon><span>点击画布中的任意组件，即可编辑它的内容、样式和行为。</span></div></template>
        <template v-else-if="selectedBlock"><div class="selected-meta"><span class="block-type-icon"><el-icon><component :is="genericIcon(selectedBlock.type)" /></el-icon></span><div><strong>{{ labelOf(selectedBlock.type) }}</strong><small>{{ selectedBlock.type }}</small></div><el-dropdown trigger="click"><button class="more-button" aria-label="组件操作"><el-icon><MoreFilled /></el-icon></button><template #dropdown><el-dropdown-menu><el-dropdown-item @click="duplicateBlock()">复制组件</el-dropdown-item><el-dropdown-item class="danger-item" @click="removeBlock()">删除组件</el-dropdown-item></el-dropdown-menu></template></el-dropdown></div><div class="block-tabs"><button v-for="tab in blockTabs" :key="tab.value" :class="tab.value === activeBlockTab && 'is-active'" @click="activeBlockTab = tab.value">{{ tab.label }}</button></div><InspectorSection v-for="group in visibleGroups" :key="group.value" :title="group.label"><div v-for="prop in propsByGroup(group.value)" :key="prop.key" class="field"><div class="field-label"><span>{{ prop.label }}</span><small>{{ prop.kind }}</small></div><el-input v-if="prop.kind === 'text'" :model-value="String(selectedBlock.props[prop.key] ?? '')" @update:model-value="updateBlockProp(prop.key, $event)" /><el-input-number v-else-if="prop.kind === 'number'" :model-value="Number(selectedBlock.props[prop.key] ?? 0)" :min="0" controls-position="right" @update:model-value="updateBlockProp(prop.key, $event)" /><div v-else-if="prop.kind === 'color'" class="color-control"><input type="color" :value="String(selectedBlock.props[prop.key] ?? '#ffffff')" @input="updateBlockProp(prop.key, ($event.target as HTMLInputElement).value)" /><span>{{ String(selectedBlock.props[prop.key] ?? '#ffffff') }}</span></div><el-switch v-else :model-value="Boolean(selectedBlock.props[prop.key])" @update:model-value="updateBlockProp(prop.key, $event)" /></div><div v-if="!propsByGroup(group.value).length" class="empty-props">这个分组暂无可编辑属性</div></InspectorSection><div class="block-tip"><el-icon><Connection /></el-icon><span>属性修改会自动保存到本地草稿，并同步到同源编辑窗口。</span></div></template>
        <div v-else class="inspector-empty"><div class="empty-inspector-icon"><el-icon><Mouse /></el-icon></div><strong>选择一个组件开始编辑</strong><span>在画布中点击组件，右侧会显示可编辑属性。</span></div>
      </aside>
    </main>

    <el-drawer v-model="snapshotOpen" title="版本快照" direction="rtl" size="390px" class="snapshot-drawer"><div class="drawer-intro"><div class="drawer-icon"><el-icon><Clock /></el-icon></div><div><strong>保存过的设计版本</strong><p>在重大调整前创建快照，随时可以恢复。</p></div></div><el-button class="snapshot-create" type="primary" plain @click="createNamedSnapshot"><el-icon><Plus /></el-icon>创建当前快照</el-button><div v-if="!snapshots.length" class="snapshot-empty"><el-icon><Camera /></el-icon><span>还没有快照</span><small>创建后会显示在这里</small></div><div v-for="snapshot in snapshots" :key="snapshot.id" class="snapshot-row"><div class="snapshot-preview"><span></span><span></span><span></span></div><div class="snapshot-copy"><strong>{{ snapshot.label }}</strong><small>{{ formatTime(snapshot.createdAt) }}</small></div><el-dropdown trigger="click"><button class="more-button" aria-label="快照操作"><el-icon><MoreFilled /></el-icon></button><template #dropdown><el-dropdown-menu><el-dropdown-item @click="restoreSnapshot(snapshot.id)">恢复此版本</el-dropdown-item><el-dropdown-item class="danger-item" @click="deleteSnapshot(snapshot.id)">删除快照</el-dropdown-item></el-dropdown-menu></template></el-dropdown></div></el-drawer>
    <el-dialog v-model="pageDialogOpen" :title="pageDialogMode === 'create' ? '新建页面' : pageDialogMode === 'rename' ? '重命名页面' : '复制页面'" width="390px"><el-form label-position="top"><el-form-item label="页面标题"><el-input v-model="pageForm.title" placeholder="例如：校园集市" /></el-form-item><el-form-item label="路由 Key"><el-input v-model="pageForm.key" :disabled="pageDialogMode === 'rename'" placeholder="例如：market" /></el-form-item></el-form><template #footer><el-button @click="pageDialogOpen = false">取消</el-button><el-button type="primary" @click="submitPageDialog">确认</el-button></template></el-dialog>
  </div>
</template>
<script setup lang="ts">
import { computed, defineComponent, h, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { createPreviewChannel, type BlockType, type PreviewTheme } from '@feige/page-renderer-schema'
import {
  ArrowDown, ArrowLeft, ArrowRight, ArrowUp, Bell, Brush, Calendar, Camera, ChatDotRound, Check, Clock,
  Close, Connection, CopyDocument, Delete, Document, Iphone, MoreFilled, Monitor, Mouse, PictureFilled,
  Plus, Refresh, RefreshLeft, RefreshRight, Search, Shop, Van, View, WarningFilled,
} from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { editableProps, type EditablePropGroup } from './types'
import { usePageEditor } from './composables/usePageEditor'
import { useEditorTheme } from './composables/useEditorTheme'
import { createPreviewPublisher } from './preview-sync'

const editor = usePageEditor()
const {
  document, pageKey, page, blocks, selectedId, selectedBlock, scope, device, status, lastSavedAt, error, snapshots,
  canUndo, canRedo, setScope, selectBlock, updateGlobal, updatePageSetting, updateBlockProp, addBlock, removeBlock,
  duplicateBlock, moveBlock, undo, redo, saveDraft, createSnapshot, restoreSnapshot, deleteSnapshot, switchPage,
  addPage, renamePage, duplicatePage, deletePage,
} = editor

const search = ref('')
const categoryFilter = ref<'all' | 'base' | 'community' | 'campus'>('all')
const pageMenuOpen = ref(false)
const snapshotOpen = ref(false)
const pageDialogOpen = ref(false)
const pageDialogMode = ref<'create' | 'rename' | 'duplicate'>('create')
const previewKey = ref(0)
const searchInput = ref<HTMLInputElement | null>(null)
const activeBlockTab = ref<EditablePropGroup>('content')
const pageForm = ref({ key: '', title: '' })

const previewWindow = ref<Pick<Window, 'postMessage'> | null>(null)
const previewChannel = createPreviewChannel()
const previewSourceId = `editor-${typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function' ? crypto.randomUUID() : `1790554583354-${Math.random().toString(36).slice(2)}`}`
const previewPublisher = createPreviewPublisher({
  channel: previewChannel,
  getWindow: () => previewWindow.value,
  sourceId: previewSourceId,
})
const { mode: editorThemeMode, resolvedTheme, setTheme } = useEditorTheme()
const themeOptions = [
  { label: '??', value: 'light' as const },
  { label: '??', value: 'dark' as const },
  { label: '??', value: 'system' as const },
]

const ColorField = defineComponent({
  props: { label: { type: String, required: true }, value: { type: String, required: true } },
  emits: ['update'],
  setup(props, { emit }) {
    return () => h('div', { class: 'color-field field' }, [
      h('div', { class: 'field-label' }, [h('span', props.label)]),
      h('div', { class: 'color-control' }, [
        h('input', { type: 'color', value: props.value, onInput: (event: Event) => emit('update', (event.target as HTMLInputElement).value) }),
        h('span', props.value),
      ]),
    ])
  },
})

const InspectorSection = defineComponent({
  props: { title: { type: String, required: true } },
  setup(props, { slots }) {
    return () => h('section', { class: 'inspector-section' }, [h('div', { class: 'inspector-section-title' }, props.title), slots.default?.()])
  },
})

const global = computed(() => document.value.global)
const pageKeys = computed(() => Object.keys(document.value.pages))
const inspectorTitle = computed(() => scope.value === 'global' ? '全局设计' : scope.value === 'block' ? '组件属性' : '页面设置')
const deviceLabel = computed(() => ({ mobile: '手机预览', tablet: '平板预览', desktop: 'H5 桌面预览' }[device.value]))
const statusText = computed(() => ({ clean: '已保存', dirty: '有未保存修改', saving: '正在保存', 'local-only': '本地草稿已同步', conflict: '存在同步冲突' }[status.value]))
const cssVars = computed(() => ({ '--primary': global.value.primaryColor, '--accent': global.value.accentColor, '--surface': global.value.surfaceColor, '--page-bg': global.value.pageBackground, '--radius': `${global.value.radius}px`, '--font': global.value.fontFamily }))
const pageStyle = computed(() => ({ background: String(page.value.settings?.bgColor || global.value.pageBackground) }))
const densityOptions = [{ label: '舒适', value: 'comfortable' }, { label: '紧凑', value: 'compact' }]
const blockTabs = [{ label: '内容', value: 'content' as const }, { label: '样式', value: 'style' as const }, { label: '行为', value: 'behavior' as const }]
const visibleGroups = computed(() => blockTabs.filter((tab) => propsByGroup(tab.value).length))

const categoryLabels = { base: '基础', community: '社区', campus: '校园服务' } as const
const blockItems: Array<{ type: BlockType; label: string; description: string; category: keyof typeof categoryLabels; tone: string; icon: typeof Document }> = [
  { type: 'title', label: '标题', description: '页面标题与副标题', category: 'base', tone: 'violet', icon: Document },
  { type: 'text', label: '文本', description: '段落与说明文案', category: 'base', tone: 'blue', icon: Document },
  { type: 'button', label: '按钮', description: '行动号召与跳转', category: 'base', tone: 'pink', icon: ArrowRight },
  { type: 'image', label: '图片', description: '单张图片展示', category: 'base', tone: 'orange', icon: PictureFilled },
  { type: 'notice', label: '公告', description: '校园通知提醒', category: 'campus', tone: 'yellow', icon: Bell },
  { type: 'grid', label: '快捷服务', description: '常用功能入口', category: 'campus', tone: 'green', icon: Calendar },
  { type: 'post-list', label: '校园动态', description: '论坛内容流', category: 'community', tone: 'blue', icon: ChatDotRound },
  { type: 'secondhand-list', label: '二手集市', description: '闲置交易列表', category: 'community', tone: 'orange', icon: Shop },
  { type: 'errand-list', label: '校园跑腿', description: '互助任务列表', category: 'campus', tone: 'pink', icon: Van },
  { type: 'schedule-table', label: '课程表', description: '课程与提醒入口', category: 'campus', tone: 'violet', icon: Calendar },
  { type: 'chat-entry', label: '校园私信', description: '私聊与消息入口', category: 'community', tone: 'blue', icon: ChatDotRound },
  { type: 'ai-chat-entry', label: 'AI 助手', description: '智能问答入口', category: 'campus', tone: 'green', icon: Connection },
]
const categories = [{ label: '全部', value: 'all' as const }, { label: '基础', value: 'base' as const }, { label: '社区', value: 'community' as const }, { label: '校园', value: 'campus' as const }]
const filteredBlocks = computed(() => blockItems.filter((item) => (categoryFilter.value === 'all' || item.category === categoryFilter.value) && `${item.label}${item.description}${item.type}`.toLowerCase().includes(search.value.trim().toLowerCase())))

function labelOf(type: string): string { return blockItems.find((item) => item.type === type)?.label || type.replaceAll('-', ' ') }
function propText(block: { props: Record<string, unknown> }, key: string, fallback: string): string { const value = block.props[key]; return typeof value === 'string' && value.trim() ? value : fallback }
function serviceIcon(item: string) { return item === '二手' ? Shop : item === '跑腿' ? Van : item === '课程' ? Calendar : ChatDotRound }
function genericIcon(type: string) { return type.includes('list') ? Document : type.includes('calendar') || type.includes('schedule') ? Calendar : type.includes('chat') ? ChatDotRound : type.includes('card') ? Shop : Brush }
function propsByGroup(group: EditablePropGroup) { return selectedBlock.value ? editableProps(selectedBlock.value).filter((prop) => prop.group === group) : [] }
function formatTime(value: string): string { return new Intl.DateTimeFormat('zh-CN', { hour: '2-digit', minute: '2-digit' }).format(new Date(value)) }

function createPage() { pageDialogMode.value = 'create'; pageForm.value = { key: '', title: '' }; pageDialogOpen.value = true }
function renameCurrentPage() { pageMenuOpen.value = false; pageDialogMode.value = 'rename'; pageForm.value = { key: pageKey.value, title: String(page.value.settings?.navTitle || pageKey.value) }; pageDialogOpen.value = true }
function duplicateCurrentPage() { pageMenuOpen.value = false; pageDialogMode.value = 'duplicate'; pageForm.value = { key: `${pageKey.value}-copy`, title: `${page.value.settings?.navTitle || pageKey.value} 副本` }; pageDialogOpen.value = true }
async function deleteCurrentPage() { pageMenuOpen.value = false; if (pageKeys.value.length <= 1) { ElMessage.warning('至少保留一个页面'); return } if (await confirmAction('删除当前页面？', '删除后无法从编辑器直接恢复，请先创建快照。')) deletePage(pageKey.value) }
function submitPageDialog() { const title = pageForm.value.title.trim() || pageForm.value.key.trim(); const key = pageForm.value.key.trim(); let success = false; if (pageDialogMode.value === 'create') success = addPage(key, title); if (pageDialogMode.value === 'rename') success = renamePage(pageKey.value, key, title); if (pageDialogMode.value === 'duplicate') success = duplicatePage(pageKey.value, key, title); if (!success) { ElMessage.error('页面 Key 无效或已存在'); return } pageDialogOpen.value = false; if (pageDialogMode.value !== 'rename') switchPage(key); ElMessage.success('页面已更新') }
async function createNamedSnapshot() { const label = await snapshotLabel(); if (label) { createSnapshot(label); ElMessage.success('快照已创建') } }
async function snapshotLabel(): Promise<string | null> { try { const result = await ElMessageBox.prompt('给这个版本取一个容易识别的名字', '创建快照', { inputValue: `版本 ${snapshots.value.length + 1}`, confirmButtonText: '创建', cancelButtonText: '取消', inputPattern: /\S+/, inputErrorMessage: '请输入名称' }); return result.value.trim() } catch { return null } }
async function confirmAction(title: string, message: string): Promise<boolean> { try { await ElMessageBox.confirm(message, title, { type: 'warning', confirmButtonText: '确认', cancelButtonText: '取消' }); return true } catch { return false } }
let previewTimer: ReturnType<typeof setTimeout> | undefined

function postPreviewState(): void {
  if (typeof window === 'undefined') return
  previewPublisher.publish(document.value, pageKey.value, resolvedTheme.value as PreviewTheme)
}

function schedulePreviewBroadcast(): void {
  if (previewTimer) clearTimeout(previewTimer)
  previewTimer = setTimeout(postPreviewState, 50)
}

function openRealPreview(): void {
  if (typeof window === 'undefined') return
  const configuredUrl = import.meta.env.VITE_MINI_H5_PREVIEW_URL
  const path = configuredUrl || '/v2/pages/editor-preview/index'
  // sourceId 随 URL 传给预览页：预览端只接受与自己 sourceId 匹配的广播，
  // 多个编辑器标签页同时预览时互不串台（此前任何编辑器的广播都会被所有预览窗接收）
  const joiner = path.includes('?') ? '&' : '?'
  previewWindow.value = window.open(`${path}${joiner}sourceId=${encodeURIComponent(previewSourceId)}`, 'feige-page-editor-preview', 'popup,width=430,height=860,resizable=yes,scrollbars=yes')
  postPreviewState()
  window.setTimeout(postPreviewState, 250)
  window.setTimeout(postPreviewState, 800)
}

function handleKeydown(event: KeyboardEvent) { const modifier = event.metaKey || event.ctrlKey; if (modifier && event.key.toLowerCase() === 'z') { event.preventDefault(); event.shiftKey ? redo() : undo() } else if (modifier && event.key.toLowerCase() === 'y') { event.preventDefault(); redo() } else if (event.key === 'Delete' && selectedId.value && !(event.target as HTMLElement)?.matches('input, textarea')) { removeBlock(); } else if (event.key === 'Escape') { selectBlock(null) } else if (event.key === '/' && !(event.target as HTMLElement)?.matches('input, textarea')) { event.preventDefault(); nextTick(() => searchInput.value?.focus()) } }

onMounted(() => nextTick(() => window.document.body?.classList.add('page-editor-active')))
watch([document, pageKey, resolvedTheme], schedulePreviewBroadcast, { deep: true, immediate: true })
onBeforeUnmount(() => {
  if (previewTimer) clearTimeout(previewTimer)
  previewWindow.value = null
  previewChannel?.close()
  if (typeof window !== 'undefined') window.document.body?.classList.remove('page-editor-active')
})
</script>
<style scoped>
:global(*){box-sizing:border-box}.studio{height:100vh;min-width:1180px;display:flex;flex-direction:column;background:#f7f8fb;color:#15171d;font-family:var(--font);outline:none}.topbar{height:72px;display:flex;align-items:center;justify-content:space-between;padding:0 28px;border-bottom:1px solid #e8eaf0;background:rgba(255,255,255,.94);backdrop-filter:blur(20px);z-index:5}.brand-lockup{display:flex;align-items:center;gap:11px;min-width:210px}.brand-icon{width:34px;height:34px;border-radius:11px;display:grid;place-items:center;color:white;font-size:18px;font-weight:800;background:linear-gradient(135deg,#111827,#4f46e5);box-shadow:0 6px 14px rgba(79,70,229,.25)}.brand-lockup strong,.brand-lockup span{display:block}.brand-lockup strong{font-size:14px;letter-spacing:-.02em}.brand-lockup span{margin-top:3px;color:#98a2b3;font-size:10px}.topbar-center{display:flex;align-items:center;gap:22px}.breadcrumb{display:flex;gap:10px;align-items:center;color:#98a2b3;font-size:12px}.breadcrumb i{font-style:normal;color:#d0d5dd}.breadcrumb strong{color:#344054;font-weight:650}.save-state{display:flex;align-items:center;gap:7px;color:#667085;font-size:11px}.save-state small{color:#98a2b3}.pulse{width:7px;height:7px;border-radius:50%;background:#10b981}.pulse.dirty{background:#f59e0b}.pulse.saving{background:#6366f1;animation:pulse 1s infinite}.pulse.conflict{background:#ef4444}.pulse.local-only{background:#10b981}.topbar-actions{display:flex;align-items:center;gap:4px}.topbar-actions :deep(.el-button){color:#667085}.action-divider{height:20px;width:1px;background:#e4e7ec;margin:0 9px}.device-button{height:32px!important;width:32px!important;padding:0!important;border-radius:9px!important}.device-button.is-active{color:var(--primary)!important;background:#f0efff!important}.snapshot-button{margin-left:12px}.save-button{border:0!important;border-radius:10px!important;padding:9px 14px!important;box-shadow:0 5px 14px color-mix(in srgb,var(--primary) 25%,transparent)}.sync-strip{height:32px;display:flex;align-items:center;gap:7px;padding:0 28px;background:#fbfbfd;color:#7c8698;border-bottom:1px solid #eceef3;font-size:10px}.sync-strip :deep(.el-icon){color:#10b981}.sync-strip i{height:3px;width:3px;border-radius:50%;background:#c4c9d2}.sync-caption{margin-left:auto;color:#b0b7c5}.workspace{display:grid;grid-template-columns:274px minmax(520px,1fr) 328px;min-height:0;flex:1}.sidebar{min-height:0;background:#fff}.left-sidebar{overflow:auto;border-right:1px solid #e7e9ef}.inspector-sidebar{overflow:auto;border-left:1px solid #e7e9ef;padding:26px 22px}.sidebar-section{padding:23px 18px;border-bottom:1px solid #f0f1f5}.section-kicker{font-size:9px;font-weight:800;letter-spacing:.14em;color:#a1a8b6}.workspace-section{padding-top:26px}.nav-item{width:100%;display:flex;align-items:center;gap:10px;height:40px;padding:0 10px;margin-top:9px;border:0;border-radius:10px;background:transparent;color:#667085;text-align:left;cursor:pointer;font:inherit;font-size:12px}.nav-item:hover,.nav-item.is-active{color:var(--primary);background:#f3f2ff}.nav-icon{width:20px;height:20px;display:grid;place-items:center;border-radius:6px;background:#f4f5f8}.nav-item.is-active .nav-icon{background:#e8e6ff}.nav-arrow{margin-left:auto;font-size:12px;opacity:.6}.section-heading{display:flex;align-items:center;justify-content:space-between;margin-bottom:13px}.section-heading strong{display:block;margin-top:5px;font-size:13px}.section-heading :deep(.el-button){color:#98a2b3}.component-count{color:#98a2b3;font-size:11px}.page-row{width:100%;display:flex;align-items:center;gap:9px;height:37px;padding:0 10px;border:0;border-radius:9px;background:transparent;color:#667085;text-align:left;cursor:pointer;font:inherit}.page-row:hover,.page-row.is-active{background:#f6f5ff;color:#4338ca}.page-dot{width:7px;height:7px;border-radius:50%;background:#d0d5dd}.page-dot.is-active{background:var(--primary);box-shadow:0 0 0 4px #e8e6ff}.page-name{overflow:hidden;text-overflow:ellipsis;white-space:nowrap;font-size:12px}.page-row small{margin-left:auto;color:#b1b7c2;font-size:10px}.create-page{width:100%;display:flex;align-items:center;gap:7px;padding:11px 10px;margin-top:5px;border:0;background:transparent;color:var(--primary);font:inherit;font-size:12px;text-align:left;cursor:pointer}.search-wrap{height:34px;display:flex;align-items:center;gap:7px;padding:0 9px;border:1px solid #e4e7ec;border-radius:9px;color:#98a2b3}.search-wrap:focus-within{border-color:#aaa5ff;box-shadow:0 0 0 3px #f0efff}.search-wrap input{min-width:0;flex:1;border:0;outline:0;color:#344054;font:inherit;font-size:11px}.search-wrap kbd{padding:2px 5px;border:1px solid #e4e7ec;border-radius:4px;color:#a4abb8;font-size:9px}.category-tabs{display:flex;gap:4px;margin:13px 0 11px;overflow:auto}.category-tabs button{border:0;border-radius:6px;padding:5px 8px;background:#f5f6f8;color:#98a2b3;white-space:nowrap;font-size:10px;cursor:pointer}.category-tabs button.is-active{background:#ecebff;color:#4f46e5;font-weight:700}.library-list{display:flex;flex-direction:column;gap:5px}.library-card{width:100%;display:flex;align-items:center;gap:9px;padding:8px 7px;border:1px solid transparent;border-radius:10px;background:transparent;text-align:left;cursor:pointer}.library-card:hover{border-color:#e6e3ff;background:#faf9ff}.library-icon{width:29px;height:29px;display:grid;place-items:center;border-radius:8px;font-size:14px}.library-icon.violet{background:#efedff;color:#685fe8}.library-icon.blue{background:#eaf4ff;color:#3d8de8}.library-icon.pink{background:#ffedf5;color:#ec5b9b}.library-icon.orange{background:#fff2e5;color:#ed9a38}.library-icon.yellow{background:#fff7db;color:#d9a318}.library-icon.green{background:#e8f8f0;color:#22a36a}.library-copy{min-width:0;flex:1}.library-copy strong,.library-copy small{display:block;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}.library-copy strong{color:#475467;font-size:11px}.library-copy small{margin-top:3px;color:#a1a8b6;font-size:9px}.library-add{color:#c2c7d0;font-size:12px}.library-card:hover .library-add{color:var(--primary)}.floating-menu{position:absolute;z-index:10;right:18px;padding:5px;border:1px solid #e7e9ef;border-radius:10px;background:#fff;box-shadow:0 12px 28px rgba(16,24,40,.13)}.page-menu{margin-top:-6px}.floating-menu button{display:block;width:150px;padding:8px 10px;border:0;border-radius:6px;background:transparent;color:#475467;text-align:left;font-size:11px;cursor:pointer}.floating-menu button:hover{background:#f6f7f9}.floating-menu .danger,.danger-item{color:#d92d20}.canvas-area{min-width:0;display:flex;flex-direction:column;background:radial-gradient(circle at 50% -5%,#fff 0,#f7f8fb 45%,#f2f4f7 100%)}.canvas-header{height:88px;display:flex;align-items:center;justify-content:space-between;padding:0 34px}.canvas-eyebrow{color:#a1a8b6;font-size:9px;font-weight:800;letter-spacing:.14em}.canvas-header h1{margin:6px 0 0;color:#1d2939;font-size:20px;letter-spacing:-.03em}.canvas-meta{display:flex;align-items:center;gap:10px;color:#98a2b3;font-size:11px}.canvas-meta i{width:3px;height:3px;border-radius:50%;background:#c8cdd5}.canvas-refresh{display:grid;place-items:center;width:27px;height:27px;margin-left:6px;border:1px solid #e5e7eb;border-radius:8px;background:#fff;color:#98a2b3;cursor:pointer}.canvas-stage{display:flex;justify-content:center;align-items:flex-start;min-height:0;flex:1;overflow:auto;padding:5px 28px 50px}.device-shell{width:375px;min-height:720px;align-self:flex-start;overflow:hidden;background:#111827;border:9px solid #111827;border-radius:39px;box-shadow:0 28px 70px rgba(31,41,55,.2);transition:width .25s ease}.device-shell.tablet{width:600px;border-radius:27px;border-width:8px}.device-shell.desktop{width:min(940px,calc(100% - 10px));border-width:5px;border-radius:13px}.device-chrome{height:25px;display:flex;align-items:center;justify-content:center;position:relative;background:#fff;color:#667085;font-size:9px}.camera-dot{width:5px;height:5px;border-radius:50%;background:#111827}.device-time,.device-signal{position:absolute;font-size:8px}.device-time{left:16px}.device-signal{right:13px;letter-spacing:-2px}.preview-browser{height:28px;display:flex;align-items:center;gap:5px;padding:0 11px;background:#fff;border-bottom:1px solid #edf0f4}.browser-dot{width:7px;height:7px;border-radius:50%}.browser-dot.red{background:#ff6b6b}.browser-dot.yellow{background:#ffc85c}.browser-dot.green{background:#54c97c}.browser-url{height:17px;flex:1;margin-left:8px;padding:2px 8px;border-radius:5px;background:#f4f5f7;color:#98a2b3;font-size:8px}.preview-viewport{min-height:700px;overflow:hidden;background:var(--page-bg);font-family:var(--font)}.preview-nav{height:50px;display:flex;align-items:center;justify-content:space-between;padding:0 15px;color:#1d2939;background:color-mix(in srgb,var(--surface) 88%,transparent);border-bottom:1px solid rgba(16,24,40,.05)}.preview-nav strong{font-size:13px}.preview-back,.preview-more{display:grid;place-items:center;width:28px;height:28px;border:0;border-radius:8px;background:transparent;color:#667085;cursor:pointer}.preview-block{position:relative;margin:0 12px 11px;padding:16px;border:1px solid transparent;border-radius:var(--radius);background:color-mix(in srgb,var(--surface) 95%,transparent);box-shadow:0 4px 18px rgba(16,24,40,.035);cursor:pointer;transition:box-shadow .18s,border-color .18s,transform .18s}.preview-block:first-of-type{margin-top:12px}.preview-block:hover{transform:translateY(-1px);box-shadow:0 8px 24px rgba(16,24,40,.08)}.preview-block.is-selected{border-color:var(--primary);box-shadow:0 0 0 3px color-mix(in srgb,var(--primary) 14%,transparent),0 8px 24px rgba(16,24,40,.09)}.selection-toolbar{position:absolute;top:-30px;left:-1px;z-index:2;display:flex;align-items:center;gap:2px;padding:3px 4px;border-radius:8px 8px 0 0;background:var(--primary);color:#fff;box-shadow:0 4px 10px rgba(16,24,40,.14)}.selection-toolbar span{padding:0 6px;font-size:9px}.selection-toolbar button{display:grid;place-items:center;width:20px;height:20px;border:0;border-radius:4px;background:transparent;color:#fff;cursor:pointer}.selection-toolbar button:hover{background:rgba(255,255,255,.18)}.selection-toolbar button:disabled{opacity:.35;cursor:not-allowed}.block-inner{min-height:28px}.eyebrow-pill{display:inline-block;padding:4px 7px;border-radius:5px;background:#f0efff;color:var(--primary);font-size:8px;font-weight:800;letter-spacing:.08em}.preview-block h2{margin:11px 0 7px;color:#101828;font-size:25px;line-height:1.15;letter-spacing:-.045em}.preview-block.title p{margin:0;color:#98a2b3;font-size:11px;line-height:1.6}.text-preview{margin:0;color:#667085;font-size:12px;line-height:1.75}.preview-action{display:flex;align-items:center;justify-content:center;gap:10px;width:100%;padding:11px 15px;border:0;border-radius:11px;background:var(--primary);color:#fff;font:inherit;font-size:12px;font-weight:700;cursor:pointer}.visual-placeholder{height:128px;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:6px;border-radius:12px;background:linear-gradient(135deg,#e8e6ff,#ffe5f0);color:#7166e8}.visual-placeholder :deep(.el-icon){font-size:23px}.visual-placeholder span{font-size:12px;font-weight:700}.visual-placeholder small{font-size:9px;color:#918bcf}.notice-preview,.assistant-card,.generic-card,.feed-row,.schedule-card{display:flex;align-items:center;gap:10px}.notice-preview{padding:10px;border-radius:10px;background:#fff8e8;color:#c58c18}.notice-preview>div{min-width:0;flex:1}.notice-preview strong,.notice-preview span,.assistant-card strong,.assistant-card small,.generic-card strong,.generic-card small,.feed-copy strong,.feed-copy small,.schedule-card strong,.schedule-card small{display:block}.notice-preview strong,.assistant-card strong,.generic-card strong,.feed-copy strong,.schedule-card strong{color:#344054;font-size:11px}.notice-preview span,.assistant-card small,.generic-card small,.feed-copy small,.schedule-card small{margin-top:4px;color:#98a2b3;font-size:9px}.section-title{display:flex;align-items:center;justify-content:space-between;margin-bottom:11px}.section-title strong{color:#344054;font-size:13px}.section-title span{color:var(--primary);font-size:9px}.service-grid{display:grid;grid-template-columns:repeat(4,1fr);gap:8px}.service-grid>div{text-align:center}.service-icon{display:grid;place-items:center;width:34px;height:34px;margin:0 auto 5px;border-radius:10px;background:#f0efff;color:var(--primary)}.service-grid small{color:#667085;font-size:9px}.feed-row{padding:9px 0;border-top:1px solid #f0f1f4}.feed-row:first-of-type{border-top:0}.feed-avatar{display:grid;place-items:center;width:27px;height:27px;border-radius:50%;background:#e9e7ff;color:var(--primary);font-size:9px;font-weight:700}.feed-copy{min-width:0;flex:1}.feed-copy strong{overflow:hidden;text-overflow:ellipsis;white-space:nowrap}.feed-mark{color:#b2b8c3;font-size:12px}.schedule-card{padding:10px;border-radius:9px;background:#f6f5ff}.schedule-time{color:var(--primary);font-size:10px;font-weight:700}.schedule-card>div{min-width:0;flex:1}.schedule-tag{padding:4px 6px;border-radius:5px;background:#dff7e9;color:#1b9b5d;font-size:8px}.assistant-card,.generic-card{padding:10px;border:1px solid #f0f1f5;border-radius:11px}.assistant-orb,.generic-icon{display:grid;place-items:center;width:33px;height:33px;border-radius:10px;background:#ecebff;color:var(--primary)}.assistant-card>div,.generic-card>div{min-width:0;flex:1}.empty-state{display:flex;flex-direction:column;align-items:center;justify-content:center;min-height:560px;padding:32px;text-align:center;color:#98a2b3}.empty-icon{display:grid;place-items:center;width:50px;height:50px;margin-bottom:16px;border-radius:16px;background:#eeecff;color:var(--primary);font-size:22px}.empty-state strong{color:#475467;font-size:14px}.empty-state span{margin-top:6px;font-size:10px}.empty-state button{margin-top:17px;padding:8px 13px;border:0;border-radius:8px;background:var(--primary);color:#fff;font-size:10px;cursor:pointer}.inspector-top{display:flex;align-items:flex-start;justify-content:space-between;margin-bottom:22px}.inspector-top h2{margin:7px 0 0;color:#1d2939;font-size:20px;letter-spacing:-.03em}.inspector-close{display:grid;place-items:center;width:28px;height:28px;border:0;border-radius:8px;background:#f5f6f8;color:#98a2b3;cursor:pointer}.inspector-intro{margin-bottom:18px;color:#98a2b3;font-size:11px;line-height:1.7}.token-card{padding:14px;border:1px solid #eceef3;border-radius:13px;background:#fcfcfd}.token-heading{display:flex;align-items:center;gap:7px;margin-bottom:13px}.token-swatch{width:16px;height:16px;border-radius:5px;box-shadow:inset 0 0 0 1px rgba(0,0,0,.08)}.token-heading strong{color:#475467;font-size:12px}.token-heading small{margin-left:auto;color:#b0b7c2;font-size:9px}.inspector-section{padding:18px 0;border-top:1px solid #eef0f4}.inspector-section-title{margin-bottom:14px;color:#475467;font-size:11px;font-weight:750}.field{margin-bottom:15px}.field:last-child{margin-bottom:0}.field-label{display:flex;align-items:center;justify-content:space-between;margin-bottom:7px;color:#667085;font-size:11px}.field-label small,.field-label output{color:#a1a8b6;font-size:10px}.field :deep(.el-input__wrapper),.field :deep(.el-select__wrapper){box-shadow:0 0 0 1px #e5e7eb inset;border-radius:8px}.field :deep(.el-segmented){width:100%}.field :deep(.el-slider){padding:0 5px}.color-field{margin-bottom:13px}.color-control{display:flex;align-items:center;gap:8px;height:32px}.color-control input{width:32px;height:28px;padding:2px;border:1px solid #e4e7ec;border-radius:7px;background:#fff;cursor:pointer}.color-control span{color:#98a2b3;font-size:10px;text-transform:uppercase}.selected-meta{display:flex;align-items:center;gap:10px;padding:0 0 18px;border-bottom:1px solid #eef0f4}.block-type-icon{display:grid;place-items:center;width:34px;height:34px;border-radius:10px;background:#eeecff;color:var(--primary)}.selected-meta>div{min-width:0;flex:1}.selected-meta strong,.selected-meta small{display:block}.selected-meta strong{color:#344054;font-size:13px}.selected-meta small{margin-top:4px;color:#a1a8b6;font-size:10px}.more-button{display:grid;place-items:center;width:27px;height:27px;border:0;border-radius:7px;background:#f5f6f8;color:#98a2b3;cursor:pointer}.block-tabs{display:flex;gap:3px;padding:16px 0 4px}.block-tabs button{flex:1;border:0;border-radius:7px;padding:7px 4px;background:transparent;color:#98a2b3;font-size:10px;cursor:pointer}.block-tabs button.is-active{background:#f0efff;color:var(--primary);font-weight:700}.empty-props{padding:10px;border-radius:8px;background:#f8f9fb;color:#a1a8b6;font-size:10px}.page-tip,.block-tip{display:flex;gap:8px;padding:11px;border-radius:9px;background:#f7f8fb;color:#98a2b6;font-size:10px;line-height:1.6}.page-tip :deep(.el-icon),.block-tip :deep(.el-icon){flex:0 0 auto;color:var(--primary)}.inspector-empty{display:flex;flex-direction:column;align-items:center;justify-content:center;min-height:350px;text-align:center;color:#98a2b3}.empty-inspector-icon{display:grid;place-items:center;width:44px;height:44px;margin-bottom:12px;border-radius:14px;background:#f1f0ff;color:var(--primary);font-size:19px}.inspector-empty strong{color:#667085;font-size:12px}.inspector-empty span{max-width:190px;margin-top:6px;font-size:10px;line-height:1.6}.error-banner{display:flex;gap:7px;margin-bottom:14px;padding:10px;border:1px solid #fecdca;border-radius:9px;background:#fff4f2;color:#b42318;font-size:10px;line-height:1.5}.snapshot-drawer :deep(.el-drawer__header){margin-bottom:5px}.drawer-intro{display:flex;gap:10px;padding:5px 0 20px}.drawer-icon{display:grid;place-items:center;width:36px;height:36px;border-radius:11px;background:#eeecff;color:var(--primary)}.drawer-intro strong{font-size:13px;color:#344054}.drawer-intro p{margin:5px 0 0;color:#98a2b3;font-size:10px}.snapshot-create{width:100%;margin-bottom:20px}.snapshot-empty{display:flex;flex-direction:column;align-items:center;padding:48px 0;color:#a1a8b6}.snapshot-empty :deep(.el-icon){font-size:25px;margin-bottom:10px}.snapshot-empty span{font-size:12px}.snapshot-empty small{margin-top:5px;font-size:10px}.snapshot-row{display:flex;align-items:center;gap:10px;padding:10px 0;border-bottom:1px solid #f0f1f5}.snapshot-preview{display:flex;flex-direction:column;gap:2px;width:38px;padding:5px;border-radius:7px;background:#f0efff}.snapshot-preview span{height:3px;border-radius:3px;background:#b8b3ff}.snapshot-preview span:nth-child(2){width:70%;background:#d8d5ff}.snapshot-copy{min-width:0;flex:1}.snapshot-copy strong,.snapshot-copy small{display:block}.snapshot-copy strong{overflow:hidden;text-overflow:ellipsis;white-space:nowrap;color:#475467;font-size:11px}.snapshot-copy small{margin-top:4px;color:#a1a8b6;font-size:9px}.snapshot-row :deep(.more-button){background:transparent}.studio :deep(.el-dialog){border-radius:16px}.studio :deep(.el-dialog__title){font-size:16px}.studio :deep(.el-form-item__label){font-size:11px;color:#667085}.studio :deep(.el-button--primary){--el-button-bg-color:var(--primary);--el-button-border-color:var(--primary);--el-button-hover-bg-color:var(--primary);--el-button-hover-border-color:var(--primary)}
@keyframes pulse{0%,100%{opacity:1}50%{opacity:.45}}
@media (max-width:1380px){.workspace{grid-template-columns:248px minmax(480px,1fr) 300px}.topbar{padding:0 20px}.sync-strip{padding:0 20px}}

.studio{--editor-bg:#f7f8fb;--editor-surface:#fff;--editor-surface-raised:#fff;--editor-border:#e8eaf0;--editor-text:#1d2433;--editor-muted:#667085;--editor-subtle:#98a2b3;--editor-hover:#f5f6f8;--editor-grid:#eef0f4;--editor-shadow:0 12px 40px rgba(15,23,42,.06);background:var(--editor-bg);color:var(--editor-text)}
.studio[data-editor-theme='dark']{--editor-bg:#09090b;--editor-surface:#151518;--editor-surface-raised:#1d1d21;--editor-border:rgba(255,255,255,.1);--editor-text:#f5f5f7;--editor-muted:#a5a5ad;--editor-subtle:#77777f;--editor-hover:#222226;--editor-grid:rgba(255,255,255,.07);--editor-shadow:0 18px 48px rgba(0,0,0,.24)}
.studio[data-editor-theme='dark'] .topbar,.studio[data-editor-theme='dark'] .sidebar,.studio[data-editor-theme='dark'] .inspector{background:var(--editor-surface);border-color:var(--editor-border)}
.studio[data-editor-theme='dark'] .sync-strip{background:var(--editor-surface-raised);border-color:var(--editor-border);color:var(--editor-muted)}
.studio[data-editor-theme='dark'] .workspace,.studio[data-editor-theme='dark'] .canvas{background:var(--editor-bg)}
.studio[data-editor-theme='dark'] .nav-item,.studio[data-editor-theme='dark'] .page-row,.studio[data-editor-theme='dark'] .create-page,.studio[data-editor-theme='dark'] .component-item,.studio[data-editor-theme='dark'] .category-tabs button,.studio[data-editor-theme='dark'] .block-tabs button{color:var(--editor-muted)}
.studio[data-editor-theme='dark'] .nav-item:hover,.studio[data-editor-theme='dark'] .page-row:hover,.studio[data-editor-theme='dark'] .component-item:hover,.studio[data-editor-theme='dark'] .category-tabs button:hover,.studio[data-editor-theme='dark'] .block-tabs button:hover{background:var(--editor-hover);color:var(--editor-text)}
.studio[data-editor-theme='dark'] .nav-item.is-active,.studio[data-editor-theme='dark'] .page-row.is-active,.studio[data-editor-theme='dark'] .block-tabs button.is-active{background:color-mix(in srgb,var(--primary) 20%,transparent);color:#b8b3ff}
.studio[data-editor-theme='dark'] .search-wrap,.studio[data-editor-theme='dark'] .token-card,.studio[data-editor-theme='dark'] .page-tip,.studio[data-editor-theme='dark'] .block-tip,.studio[data-editor-theme='dark'] .empty-props,.studio[data-editor-theme='dark'] .inspector-empty{background:var(--editor-surface-raised);border-color:var(--editor-border);color:var(--editor-muted)}
.studio[data-editor-theme='dark'] .preview-viewport{box-shadow:var(--editor-shadow);border-color:var(--editor-border)}
.studio[data-editor-theme='dark'] :deep(.el-input__wrapper),.studio[data-editor-theme='dark'] :deep(.el-select__wrapper){background:var(--editor-surface-raised);box-shadow:0 0 0 1px var(--editor-border) inset;color:var(--editor-text)}
.studio[data-editor-theme='dark'] :deep(.el-input__inner),.studio[data-editor-theme='dark'] :deep(.el-select__placeholder),.studio[data-editor-theme='dark'] :deep(.el-select__selected-item){color:var(--editor-text)}
.studio[data-editor-theme='dark'] :deep(.el-drawer),.studio[data-editor-theme='dark'] :deep(.el-dialog){background:var(--editor-surface);color:var(--editor-text)}
.theme-switcher{display:flex;align-items:center;gap:2px;margin-left:8px;padding:3px;border:1px solid var(--editor-border);border-radius:9px;background:var(--editor-surface-raised)}
.theme-switcher button{border:0;border-radius:6px;padding:5px 7px;background:transparent;color:var(--editor-subtle);font:inherit;font-size:10px;cursor:pointer;transition:background 160ms ease,color 160ms ease}.theme-switcher button:hover{color:var(--editor-text);background:var(--editor-hover)}.theme-switcher button.is-active{background:var(--primary);color:#fff;box-shadow:0 3px 8px color-mix(in srgb,var(--primary) 26%,transparent)}
.real-preview-button{margin-left:4px;color:var(--primary)!important}
@media (max-width:1380px){.theme-switcher,.real-preview-button{display:none}}
</style>
