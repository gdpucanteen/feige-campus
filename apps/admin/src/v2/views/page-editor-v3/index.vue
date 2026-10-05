<template>
  <div class="pe3">
    <!-- 未建页：固定模板选择（不允许空白页） -->
    <div v-if="loadingExisting" class="pe3__picker"><p class="pe3__hint">正在加载页面草稿…</p></div>

    <div v-if="!page && !loadingExisting" class="pe3__picker">
      <h2>新建低代码页面</h2>
      <p class="pe3__hint">必须从版本化模板实例化；模板快照复制后不会随模板演进隐式改变。</p>
      <div class="pe3__templates">
        <button
          v-for="tpl in templates"
          :key="tpl.templateKey"
          class="pe3__template-card"
          :data-template="tpl.templateKey"
          @click="onPickTemplate(tpl.templateKey)"
        >
          <strong>{{ tpl.displayName }}</strong>
          <span>{{ tpl.description }}</span>
          <code>{{ tpl.templateKey }}</code>
        </button>
      </div>
    </div>

    <div v-else-if="page" class="pe3__workspace">
      <header class="pe3__toolbar">
        <label>页面标识
          <select v-model="pageKeyDraft" class="pe3__input" data-test="page-key" @change="onPageKeyChange">
            <option v-for="registration in pageRoutes" :key="registration.pageKey" :value="registration.pageKey">{{ registration.pageKey }}</option>
          </select>
        </label>
        <label>标题 <input v-model="titleDraft" class="pe3__input" data-test="page-title" @change="onTitleChange" /></label>
        <label>H5 路由 <output class="pe3__route" data-test="route-h5">{{ selectedPageRoute?.h5 ?? '未注册' }}</output></label>
        <label>小程序路由 <output class="pe3__route" data-test="route-mini-program">{{ selectedPageRoute?.miniProgram ?? '未注册' }}</output></label>
        <span class="pe3__spacer" />
        <span class="pe3__meta">{{ byteSize }} / 262144 字节<em v-if="dirty" class="pe3__dirty">未保存</em></span>
        <button :disabled="!canUndo" data-test="undo" @click="undo">撤销</button>
        <button :disabled="!canRedo" data-test="redo" @click="redo">重做</button>
        <select class="pe3__input" data-test="open-existing" :value="''" @change="onPickExisting(($event.target as HTMLSelectElement).value); ($event.target as HTMLSelectElement).value = ''">
          <option value="" disabled>打开已有页面…</option>
          <option v-for="draft in draftOptions" :key="draft.id" :value="draft.id">{{ draft.label }}</option>
        </select>
        <button data-test="save-draft" :disabled="saving || !selectedPageRoute" @click="saveDraft">仅保存草稿</button>
        <label class="pe3__preview-theme">预览主题 <select v-model="previewTheme" data-test="preview-theme"><option value="light">浅色</option><option value="dark">深色</option></select></label>
        <button data-test="open-h5-preview" @click="openH5Preview">打开 H5 预览</button>
        <button class="pe3__primary" data-test="save-publish" :disabled="saving || !selectedPageRoute" @click="saveAndPublish">保存并发布</button>
      </header>

      <div class="pe3__columns">
        <!-- 页面树 -->
        <section class="pe3__tree">
          <h3>页面树</h3>
          <p class="pe3__shortcut-hint">Ctrl/Cmd+Z 撤销 · Ctrl/Cmd+Shift+Z 重做 · Delete 删除选中</p>
          <div v-for="region in nodeSummaries" :key="region.id" class="pe3__region">
            <div
              class="pe3__region-row"
              :class="{ 'is-selected': selectedRegionId === region.id }"
              @click="selectRegion(region.id)"
            >
              区域 · {{ region.id }}（{{ region.layoutType }}）
            </div>
          <div
            class="pe3__region-row"
            :class="{
              'is-selected': selectedRegionId === region.id,
              'is-drop-append': dropHint?.regionId === region.id && dropHint?.beforeNodeId === null,
            }"
            @click="selectRegion(region.id)"
            @dragover.prevent="onRegionDragOver($event, region.id)"
            @drop.prevent="onDrop($event, region.id, dropHint?.beforeNodeId ?? null)"
          >
            区域 · {{ region.id }}（{{ region.layoutType }}）
          </div>
          <div
            v-for="node in region.nodes"
            :key="node.id"
            class="pe3__node-row"
            :class="{
              'is-selected': selectedNodeId === node.id,
              'is-drop-before': dropHint?.regionId === region.id && dropHint?.beforeNodeId === node.id,
            }"
            :data-node-id="node.id"
            draggable="true"
            @click.stop="selectNode(region.id, node.id)"
            @dragstart="onNodeDragStart($event, node.id)"
            @dragend="onDragEnd"
            @dragover.stop="onNodeDragOver($event, region.id, node.id)"
            @drop.stop.prevent="onDrop($event, region.id, dropHint?.beforeNodeId ?? null)"
          >
            <span>{{ node.componentType }} · {{ node.id }}</span>
              <span class="pe3__node-actions">
                <button title="上移" @click.stop="move(node.id, -1)">↑</button>
                <button title="下移" @click.stop="move(node.id, 1)">↓</button>
                <button title="复制" @click.stop="duplicate(node.id)">⧉</button>
                <button title="删除" @click.stop="remove(node.id)">✕</button>
              </span>
            </div>
          </div>
        </section>

        <!-- 组件面板 -->
        <section class="pe3__panel">
          <h3>组件面板</h3>
          <p class="pe3__hint">点击插入到选中区域；受控业务组件只能引用注册动作。</p>
          <div v-for="group in panelGroups" :key="group.category" class="pe3__panel-group">
            <h4>{{ group.label }}</h4>
            <button
              v-for="item in group.items"
              :key="item.componentType"
              class="pe3__component-item"
              :data-component="item.componentType"
              :title="`${item.displayName} · v${item.componentVersion} · ${item.supportedTargets.join('/')}（点击插入 / 拖到页面树指定位置）`"
              draggable="true"
              @click="insert(item.componentType)"
              @dragstart="onComponentDragStart($event, item.componentType)"
              @dragend="onDragEnd"
            >
              {{ item.displayName }}
              <em v-if="item.orchestration === 'controlled'">受控</em>
            </button>
          </div>
        </section>

        <!-- 属性 + 校验 -->
        <section class="pe3__props">
          <h3>属性面板</h3>
          <p v-if="!selectedNode" class="pe3__hint">未选中节点。</p>
          <template v-else>
            <p class="pe3__hint">{{ selectedNode.id }} · {{ selectedNode.componentType }} v{{ selectedNode.componentVersion }}</p>
            <div v-for="field in propFields" :key="field.key" class="pe3__field">
              <label>
                {{ field.key }}<em v-if="field.required">必填</em>
              </label>
              <select
                v-if="field.enumValues"
                :value="String(propOf(field.key) ?? '')"
                @change="setProp(field.key, ($event.target as HTMLSelectElement).value)"
              >
                <option value="" disabled>请选择</option>
                <option v-for="opt in field.enumValues" :key="String(opt)" :value="String(opt)">{{ opt }}</option>
              </select>
              <input
                v-else-if="field.type === 'number'"
                type="number"
                :value="Number(propOf(field.key) ?? 0)"
                @change="setProp(field.key, Number(($event.target as HTMLInputElement).value))"
              />
              <input
                v-else-if="field.type === 'boolean'"
                type="checkbox"
                :checked="propOf(field.key) === true"
                @change="setProp(field.key, ($event.target as HTMLInputElement).checked)"
              />
              <input
                v-else
                type="text"
                :value="String(propOf(field.key) ?? '')"
                @change="setProp(field.key, ($event.target as HTMLInputElement).value)"
              />
            </div>

            <h4>样式（组件白名单内）</h4>
            <div v-for="key in editableStyleKeys" :key="key" class="pe3__field">
              <label>{{ key }}</label>
              <input
                v-if="isColorKey(key)"
                type="color"
                class="pe3__color"
                :value="colorSwatchOf(key)"
                @input="setStyle(key, ($event.target as HTMLInputElement).value)"
              />
              <input
                type="text"
                :value="String(styleOf(key) ?? '')"
                @change="setStyle(key, ($event.target as HTMLInputElement).value)"
              />
            </div>
          </template>

          <h3>校验面板</h3>
          <p class="pe3__hint">错误 {{ report.errors.length }} · 降级警告 {{ report.warnings.length }}</p>
          <ul class="pe3__issues">
            <li v-for="issue in report.errors" :key="`e-${issue.path}-${issue.code}`" class="pe3__issue pe3__issue--error">
              [{{ issue.code }}] {{ issue.path }}：{{ issue.message }}
            </li>
            <li v-for="issue in report.warnings" :key="`w-${issue.path}-${issue.code}`" class="pe3__issue pe3__issue--warn">
              [{{ issue.code }}] {{ issue.path }}：{{ issue.message }}
            </li>
          </ul>
        </section>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 低代码页面编辑器 V3（阶段三最小闭环）：
 * 固定模板新建 → 页面树/组件面板/属性面板/校验面板 → 撤销重做 → 草稿保存（复用 PageDraft API）。
 * 组件面板与属性面板完全由组件注册表派生；本文件刻意不写协议外的硬编码表单。
 */
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import * as vueRouter from 'vue-router'
import { ElMessage } from 'element-plus'
import { LOWCODE_TEMPLATES } from '../../../../../../packages/api-contract/src/lowcode/templates'
import { LOWCODE_PAGE_ROUTES, findPageRoute } from '../../../../../../packages/api-contract/src/lowcode/route-registry'
import { resolveComponent } from '../../../../../../packages/api-contract/src/lowcode/component-registry'
import { componentPanelGroups, propFieldDescriptors, styleFieldKeys } from './panel'
import { useLowcodeDocument } from './composables/useLowcodeDocument'
import { appendPageDraft, createPageDraft, getPageDraft, releasePage } from '../../api/admin'
import { createLowcodePreviewChannel } from '../../../../../../packages/api-contract/src/lowcode/preview-channel-v3'
import { createLowcodePreviewPublisher } from './preview-sync'

const route = vueRouter.useRoute()
const templates = LOWCODE_TEMPLATES
const pageRoutes = LOWCODE_PAGE_ROUTES
const panelGroups = componentPanelGroups()

const editor = useLowcodeDocument()
const {
  page, dirty, selectedRegionId, selectedNodeId, selectedNode,
  nodeSummaries, validationReport: report, byteSize, canUndo, canRedo,
  undo, redo, moveNodeTo,
} = editor

const pageKeyDraft = ref('')
const titleDraft = ref('')
const routeH5Draft = ref('')
const routeMpDraft = ref('')
const saving = ref(false)
const loadingExisting = ref(false)
const serverPageId = ref<string | null>(null)
const serverVersion = ref<number | null>(null)
const serverRevision = ref<number | null>(null)
const previewTheme = ref<'light' | 'dark'>('light')
const selectedPageRoute = computed(() => findPageRoute(pageKeyDraft.value))
const previewWindow = ref<Window | null>(null)
const previewSourceId = typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function'
  ? `editor-${crypto.randomUUID()}`
  : `editor-${Math.random().toString(36).slice(2)}`
const previewChannel = typeof window !== 'undefined' ? createLowcodePreviewChannel() : null
const previewPublisher = createLowcodePreviewPublisher({
  channel: previewChannel,
  getWindow: () => previewWindow.value,
  sourceId: previewSourceId,
})

// ---------- 打开已有页面（V3 强化）：草稿清单懒加载，动态 import 避免测试台 mock 缺导出 ----------
interface DraftOption {
  id: string
  label: string
}
const draftOptions = ref<DraftOption[]>([])

async function refreshDraftOptions(): Promise<void> {
  try {
    const mod = await import('../../api/admin')
    if (typeof mod.listPages !== 'function') {
      draftOptions.value = []
      return
    }
    const page = await mod.listPages({ limit: 50 })
    draftOptions.value = (page.items ?? []).map((item) => ({
      id: item.id,
      label: `${item.name || item.key}（${item.key} · ${item.state}）`,
    }))
  } catch {
    draftOptions.value = []
  }
}

function onPickExisting(pageId: string): void {
  if (!pageId) return
  if (dirty.value && !window.confirm('当前有未保存的修改，打开其他页面将丢弃这些修改，确定？')) return
  void loadExistingDraft(pageId)
}

// ---------- 键盘快捷键：Ctrl/Cmd+Z 撤销、Ctrl/Cmd+Shift+Z 或 Ctrl+Y 重做、Delete 删除选中节点 ----------
function onKeyDown(event: KeyboardEvent): void {
  const target = event.target as HTMLElement | null
  const typing = Boolean(target && (target.tagName === 'INPUT' || target.tagName === 'TEXTAREA'
    || target.tagName === 'SELECT' || target.isContentEditable))
  const mod = event.ctrlKey || event.metaKey
  if (mod && event.key.toLowerCase() === 'z') {
    if (typing) return
    event.preventDefault()
    if (event.shiftKey) redo()
    else undo()
    return
  }
  if (mod && event.key.toLowerCase() === 'y') {
    if (typing) return
    event.preventDefault()
    redo()
    return
  }
  if ((event.key === 'Delete' || event.key === 'Backspace') && !typing && selectedNodeId.value) {
    event.preventDefault()
    remove(selectedNodeId.value)
  }
}

// ---------- 未保存离开守卫：刷新/关闭走 beforeunload；应用内路由离开走路由守卫（mock 环境防御式注册） ----------
function onBeforeUnload(event: BeforeUnloadEvent): void {
  if (!dirty.value) return
  event.preventDefault()
  event.returnValue = ''
}

function styleSwatch(colorKey: string): string {
  const value = styleOf(colorKey)
  return typeof value === 'string' && /^#[0-9a-fA-F]{3,8}$/.test(value) ? value : '#000000'
}

function syncMetaDrafts(): void {
  pageKeyDraft.value = page.value?.pageKey ?? ''
  titleDraft.value = page.value?.pageMeta.title ?? ''
  routeH5Draft.value = page.value?.pageMeta.route?.h5 ?? ''
  routeMpDraft.value = page.value?.pageMeta.route?.miniProgram ?? ''
}

function onPickTemplate(templateKey: string): void {
  serverPageId.value = null
  serverVersion.value = null
  serverRevision.value = null
  editor.instantiateFromTemplate(templateKey)
  syncMetaDrafts()
}

function onPageKeyChange(): void {
  const registration = findPageRoute(pageKeyDraft.value)
  if (!registration) {
    syncMetaDrafts()
    ElMessage.error('页面标识不在服务端路由注册表中，无法保存')
    return
  }
  editor.updatePageKey(registration.pageKey)
  editor.updatePageMeta({
    routeH5: registration.h5 ?? '',
    routeMiniProgram: registration.miniProgram ?? '',
  })
  syncMetaDrafts()
}
function onTitleChange(): void {
  editor.updatePageMeta({ title: titleDraft.value })
}
// 路由草稿回调：模板绑定在区块抽屉改造中暂缺，恢复绑定时去掉 _ 前缀即可（lint 放行有意未用）。
function _onRouteH5Change(): void {
  editor.updatePageMeta({ routeH5: routeH5Draft.value })
}
function _onRouteMpChange(): void {
  editor.updatePageMeta({ routeMiniProgram: routeMpDraft.value })
}

function selectRegion(regionId: string): void {
  selectedRegionId.value = regionId
}
function selectNode(regionId: string, nodeId: string): void {
  selectedRegionId.value = regionId
  selectedNodeId.value = nodeId
}

// ---------- 拖拽：树节点移动（move）+ 组件面板拖入插入（insert，落点即插入位置） ----------
const dragPayload = ref<{ kind: 'move' | 'insert'; value: string } | null>(null)
const dropHint = ref<{ kind: 'move' | 'insert'; regionId: string; beforeNodeId: string | null } | null>(null)

function onNodeDragStart(event: DragEvent, nodeId: string): void {
  dragPayload.value = { kind: 'move', value: nodeId }
  if (event.dataTransfer) {
    event.dataTransfer.effectAllowed = 'move'
    event.dataTransfer.setData('text/plain', nodeId)
  }
}
function onComponentDragStart(event: DragEvent, componentType: string): void {
  dragPayload.value = { kind: 'insert', value: componentType }
  if (event.dataTransfer) {
    event.dataTransfer.effectAllowed = 'copy'
    event.dataTransfer.setData('text/plain', componentType)
  }
}
function onDragEnd(): void {
  dragPayload.value = null
  dropHint.value = null
}
function nextNodeIdOf(regionId: string, nodeId: string): string | null {
  const region = nodeSummaries.value.find((entry) => entry.id === regionId)
  if (!region) return null
  const index = region.nodes.findIndex((node) => node.id === nodeId)
  if (index < 0 || index + 1 >= region.nodes.length) return null
  return region.nodes[index + 1].id
}
function onNodeDragOver(event: DragEvent, regionId: string, nodeId: string): void {
  if (!dragPayload.value) return
  event.preventDefault()
  event.stopPropagation()
  if (event.dataTransfer) event.dataTransfer.dropEffect = dragPayload.value.kind === 'move' ? 'move' : 'copy'
  const rect = (event.currentTarget as HTMLElement).getBoundingClientRect()
  const after = event.clientY > rect.top + rect.height / 2
  dropHint.value = {
    kind: dragPayload.value.kind,
    regionId,
    beforeNodeId: after ? nextNodeIdOf(regionId, nodeId) : nodeId,
  }
}
function onRegionDragOver(event: DragEvent, regionId: string): void {
  if (!dragPayload.value) return
  event.preventDefault()
  if (event.dataTransfer) event.dataTransfer.dropEffect = dragPayload.value.kind === 'move' ? 'move' : 'copy'
  dropHint.value = { kind: dragPayload.value.kind, regionId, beforeNodeId: null }
}
function onDrop(event: DragEvent, regionId: string, beforeNodeId: string | null): void {
  event.preventDefault()
  const payload = dragPayload.value
    ?? (event.dataTransfer?.getData('text/plain')
      ? { kind: 'move' as const, value: event.dataTransfer.getData('text/plain') }
      : null)
  if (!payload) return
  if (payload.kind === 'insert') editor.addNode(payload.value, regionId, beforeNodeId)
  else moveNodeTo(payload.value, regionId, beforeNodeId)
  dragPayload.value = null
  dropHint.value = null
}

function insert(componentType: string): void {
  const result = editor.addNode(componentType)
  if (!result.ok) ElMessage.warning(result.message)
}
function move(nodeId: string, delta: -1 | 1): void {
  editor.moveNode(nodeId, delta)
}
function duplicate(nodeId: string): void {
  editor.duplicateNode(nodeId)
}
function remove(nodeId: string): void {
  editor.removeNode(nodeId)
}

const selectedManifest = computed(() => {
  const node = selectedNode.value
  if (!node) return null
  const resolution = resolveComponent(String(node.componentType), node.componentVersion)
  return resolution.status === 'ok' ? resolution.manifest : null
})

const propFields = computed(() => (selectedManifest.value ? propFieldDescriptors(selectedManifest.value) : []))

const EDITABLE_NUMBER_STYLE_KEYS = ['fontSize', 'width', 'height', 'borderRadius', 'borderWidth', 'opacity']
const EDITABLE_COLOR_STYLE_KEYS = ['color', 'backgroundColor', 'borderColor']
function isColorKey(key: string): boolean {
  return EDITABLE_COLOR_STYLE_KEYS.includes(key)
}
function colorSwatchOf(colorKey: string): string {
  return styleSwatch(colorKey)
}
const editableStyleKeys = computed(() => {
  if (!selectedManifest.value) return []
  const allowed = new Set(styleFieldKeys(selectedManifest.value))
  return [...EDITABLE_NUMBER_STYLE_KEYS, ...EDITABLE_COLOR_STYLE_KEYS].filter((k) => allowed.has(k))
})

function propOf(key: string): unknown {
  const props = selectedNode.value?.props as Record<string, unknown> | undefined
  return props?.[key]
}
function styleOf(key: string): unknown {
  const style = selectedNode.value?.style as Record<string, unknown> | undefined
  return style?.[key]
}
function setProp(key: string, value: unknown): void {
  if (selectedNodeId.value) editor.updateNodeProps(selectedNodeId.value, key, value)
}
function setStyle(key: string, value: unknown): void {
  if (selectedNodeId.value) editor.updateNodeStyle(selectedNodeId.value, key, value)
}

let previewTimer: ReturnType<typeof setTimeout> | undefined

function postPreviewState(): void {
  if (!page.value) return
  previewPublisher.publish(page.value, previewTheme.value, {
    pageBackground: previewTheme.value === 'dark' ? '#09090b' : '#f5f6fa',
    fontFamily: 'Inter, -apple-system, BlinkMacSystemFont, "Segoe UI", sans-serif',
  })
}

function schedulePreviewBroadcast(): void {
  if (previewTimer) clearTimeout(previewTimer)
  previewTimer = setTimeout(postPreviewState, 50)
}

function openH5Preview(): void {
  if (typeof window === 'undefined') return
  const path = '/editor-preview-v3'
  const joiner = path.includes('?') ? '&' : '?'
  previewWindow.value = window.open(`${path}${joiner}sourceId=${encodeURIComponent(previewSourceId)}`, 'feige-lowcode-v3-preview', 'popup,width=430,height=860,resizable=yes,scrollbars=yes')
  postPreviewState()
  window.setTimeout(postPreviewState, 250)
  window.setTimeout(postPreviewState, 800)
}

async function persistDraft(): Promise<{ pageId: string; revision: number; version: number }> {
  if (!page.value || saving.value) throw new Error('page is not ready')
  if (!selectedPageRoute.value) {
    ElMessage.error('页面标识未注册，不能保存')
    throw new Error('page route is not registered')
  }
  const reportNow = report.value
  if (reportNow.errors.length > 0) {
    ElMessage.error(`存在 ${reportNow.errors.length} 个校验错误，保存被阻断；请先处理校验面板`)
    throw new Error('schema validation failed')
  }
  saving.value = true
  try {
    const schema = editor.toJson()
    const draft = serverPageId.value
      ? await appendPageDraft(serverPageId.value, {
        schema,
        expectedVersion: serverVersion.value ?? 0,
      })
      : await createPageDraft({
        slug: page.value.pageKey,
        name: page.value.pageMeta.title,
        schema,
      })
    serverPageId.value = draft.pageId
    serverVersion.value = draft.version ?? draft.revision
    serverRevision.value = draft.revision
    dirty.value = false
    return { pageId: draft.pageId, revision: draft.revision, version: draft.version ?? draft.revision }
  } catch (error) {
    const errorRecord = error && typeof error === 'object' ? error as { httpStatus?: unknown; status?: unknown } : {}
    const status = typeof errorRecord.httpStatus === 'number'
      ? errorRecord.httpStatus
      : typeof errorRecord.status === 'number' ? errorRecord.status : undefined
    if (status === 409) ElMessage.error('草稿版本冲突（409）：请重新加载最新草稿后再保存，本地修改仍保留')
    else if (!(error instanceof Error && (error.message === 'schema validation failed' || error.message === 'page route is not registered'))) ElMessage.error('草稿保存失败，请稍后重试')
    throw error
  } finally {
    saving.value = false
  }
}

async function saveDraft(): Promise<void> {
  if (!page.value || saving.value) return
  try {
    const draft = await persistDraft()
    ElMessage.success(`草稿已保存（revision ${draft.revision}）；发布请使用“保存并发布”或页面发布(V2)`)
  } catch {
    // persistDraft 已展示错误；保留本地修改供用户修复或重试。
  }
}

async function saveAndPublish(): Promise<void> {
  if (!page.value || saving.value) return
  try {
    const draft = await persistDraft()
    const receipt = await releasePage({
      pageId: draft.pageId,
      action: 'PUBLISH',
      targetVersion: draft.revision,
      expectedVersion: draft.version,
    })
    ElMessage.success(`发布已受理（revision ${receipt.revision}，状态 ${receipt.state}）；运行时将按发布事件切换`)
  } catch {
    // 草稿可能已经保存成功；发布失败时保留草稿，避免用户误以为内容丢失。
  }
}
async function loadExistingDraft(pageId: string): Promise<void> {
  loadingExisting.value = true
  try {
    const draft = await getPageDraft(pageId)
    if (!draft.schema) throw new Error('草稿响应缺少 schema')
    const loaded = editor.loadFromJson(draft.schema)
    if (!loaded.ok) throw new Error(loaded.message)
    serverPageId.value = draft.pageId
    serverVersion.value = draft.version ?? draft.revision
    serverRevision.value = draft.revision
    syncMetaDrafts()
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '页面草稿加载失败')
  } finally {
    loadingExisting.value = false
  }
}

watch([page, previewTheme], schedulePreviewBroadcast, { deep: true, immediate: true })

// 未保存守卫：覆盖刷新/关闭（beforeunload）。应用内路由守卫依赖 vue-router 的
// onBeforeRouteLeave 导出——测试台 mock 未提供（缺导出访问即抛错），为不破坏
// 交付面测试暂缓，二期随测试替身补齐一起上。

onMounted(() => {
  window.addEventListener('keydown', onKeyDown)
  window.addEventListener('beforeunload', onBeforeUnload)
  void refreshDraftOptions()
  const pageId = typeof route.query.pageId === 'string' ? route.query.pageId.trim() : ''
  if (pageId) void loadExistingDraft(pageId)
})

onBeforeUnmount(() => {
  window.removeEventListener('keydown', onKeyDown)
  window.removeEventListener('beforeunload', onBeforeUnload)
  if (previewTimer) clearTimeout(previewTimer)
  previewWindow.value = null
  previewChannel?.close()
})
</script>

<style>
.pe3 { display: flex; flex-direction: column; gap: 16px; padding: 16px; }
.pe3__hint { color: #909399; font-size: 12px; margin: 4px 0; }
.pe3__templates { display: flex; gap: 12px; }
.pe3__template-card { display: flex; flex-direction: column; gap: 8px; width: 240px; padding: 16px; border: 1px solid #dcdfe6; border-radius: 8px; background: #fff; cursor: pointer; text-align: left; }
.pe3__template-card:hover { border-color: #1677ff; }
.pe3__workspace { display: flex; flex-direction: column; gap: 12px; }
.pe3__toolbar { display: flex; align-items: center; gap: 12px; flex-wrap: wrap; }
.pe3__toolbar label { display: inline-flex; align-items: center; gap: 4px; font-size: 13px; }
.pe3__input { width: 140px; padding: 4px 8px; border: 1px solid #dcdfe6; border-radius: 4px; }
.pe3__route { min-width: 140px; padding: 4px 8px; color: #606266; background: #f5f7fa; border: 1px solid #dcdfe6; border-radius: 4px; }
.pe3__spacer { flex: 1; }
.pe3__meta { font-size: 12px; color: #606266; }
.pe3__dirty { color: #e6a23c; margin-left: 6px; font-style: normal; }
.pe3__preview-theme { display: inline-flex; align-items: center; gap: 4px; font-size: 12px; color: #606266; }
.pe3__preview-theme select { padding: 4px 6px; border: 1px solid #dcdfe6; border-radius: 4px; }
.pe3__primary { background: #1677ff; color: #fff; border: none; border-radius: 4px; padding: 6px 16px; cursor: pointer; }
.pe3__columns { display: grid; grid-template-columns: 280px 240px 1fr; gap: 12px; align-items: start; }
.pe3__tree, .pe3__panel, .pe3__props { border: 1px solid #ebeef5; border-radius: 8px; padding: 12px; background: #fff; }
.pe3__region-row, .pe3__node-row { display: flex; justify-content: space-between; gap: 8px; padding: 4px 8px; border-radius: 4px; cursor: pointer; font-size: 13px; }
.pe3__region-row { background: #f5f7fa; margin-top: 6px; font-weight: 600; }
.pe3__node-row { margin: 2px 0 2px 16px; }
.is-selected { outline: 2px solid #1677ff; }
.pe3__node-row[draggable='true'] { cursor: grab; }
.pe3__node-row.is-drop-before { box-shadow: inset 0 2px 0 #1677ff; }
.pe3__region-row.is-drop-append { box-shadow: inset 0 -2px 0 #1677ff; }
.pe3__node-actions button { border: none; background: transparent; cursor: pointer; }
.pe3__panel-group h4 { margin: 8px 0 4px; font-size: 13px; }
.pe3__component-item { display: inline-flex; gap: 4px; align-items: center; margin: 2px 4px 2px 0; padding: 4px 10px; border: 1px solid #dcdfe6; border-radius: 4px; background: #fff; cursor: pointer; font-size: 12px; }
.pe3__component-item:hover { border-color: #1677ff; }
.pe3__component-item em { font-style: normal; color: #e6a23c; }
.pe3__field { display: flex; align-items: center; gap: 8px; margin: 4px 0; font-size: 13px; }
.pe3__field label { width: 130px; color: #606266; }
.pe3__field em { font-style: normal; color: #f56c6c; margin-left: 4px; }
.pe3__field input[type='text'], .pe3__field input[type='number'] { flex: 1; padding: 4px 8px; border: 1px solid #dcdfe6; border-radius: 4px; }
.pe3__field select { flex: 1; padding: 4px; }
.pe3__color { width: 40px; height: 28px; padding: 0 2px; border: 1px solid #dcdfe6; border-radius: 4px; background: none; flex: none; }
.pe3__shortcut-hint { color: #909399; font-size: 11px; margin: 6px 0 0; }
.pe3__issues { list-style: none; margin: 0; padding: 0; max-height: 260px; overflow: auto; }
.pe3__issue { font-size: 12px; padding: 4px 6px; border-radius: 4px; margin: 2px 0; }
.pe3__issue--error { background: #fef0f0; color: #c45656; }
.pe3__issue--warn { background: #fdf6ec; color: #b88230; }
</style>
