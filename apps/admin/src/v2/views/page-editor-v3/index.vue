<template>
  <div class="pe3">
    <!-- 未建页：固定模板选择（不允许空白页） -->
    <div v-if="!page" class="pe3__picker">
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

    <div v-else class="pe3__workspace">
      <header class="pe3__toolbar">
        <label>页面标识 <input v-model="pageKeyDraft" class="pe3__input" data-test="page-key" @change="onPageKeyChange" /></label>
        <label>标题 <input v-model="titleDraft" class="pe3__input" data-test="page-title" @change="onTitleChange" /></label>
        <label>H5 路由 <input v-model="routeH5Draft" class="pe3__input" @change="onRouteH5Change" /></label>
        <label>小程序路由 <input v-model="routeMpDraft" class="pe3__input" @change="onRouteMpChange" /></label>
        <span class="pe3__spacer" />
        <span class="pe3__meta">{{ byteSize }} / 262144 字节<em v-if="dirty" class="pe3__dirty">未保存</em></span>
        <button :disabled="!canUndo" @click="undo">撤销</button>
        <button :disabled="!canRedo" @click="redo">重做</button>
        <button class="pe3__primary" data-test="save-draft" :disabled="saving" @click="saveDraft">保存草稿</button>
      </header>

      <div class="pe3__columns">
        <!-- 页面树 -->
        <section class="pe3__tree">
          <h3>页面树</h3>
          <div v-for="region in nodeSummaries" :key="region.id" class="pe3__region">
            <div
              class="pe3__region-row"
              :class="{ 'is-selected': selectedRegionId === region.id }"
              @click="selectRegion(region.id)"
            >
              区域 · {{ region.id }}（{{ region.layoutType }}）
            </div>
            <div
              v-for="node in region.nodes"
              :key="node.id"
              class="pe3__node-row"
              :class="{ 'is-selected': selectedNodeId === node.id }"
              :data-node-id="node.id"
              @click.stop="selectNode(region.id, node.id)"
            >
              <span>{{ node.id }}</span>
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
              :title="`${item.displayName} · v${item.componentVersion} · ${item.supportedTargets.join('/')}`"
              @click="insert(item.componentType)"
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
import { computed, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { LOWCODE_TEMPLATES } from '../../../../../../packages/api-contract/src/lowcode/templates'
import { resolveComponent } from '../../../../../../packages/api-contract/src/lowcode/component-registry'
import { componentPanelGroups, propFieldDescriptors, styleFieldKeys } from './panel'
import { useLowcodeDocument } from './composables/useLowcodeDocument'
import { createPageDraft } from '../../api/admin'

const templates = LOWCODE_TEMPLATES
const panelGroups = componentPanelGroups()

const editor = useLowcodeDocument()
const {
  page, dirty, selectedRegionId, selectedNodeId, selectedNode,
  nodeSummaries, validationReport: report, byteSize, canUndo, canRedo,
  undo, redo,
} = editor

const pageKeyDraft = ref('')
const titleDraft = ref('')
const routeH5Draft = ref('')
const routeMpDraft = ref('')
const saving = ref(false)

function syncMetaDrafts(): void {
  pageKeyDraft.value = page.value?.pageKey ?? ''
  titleDraft.value = page.value?.pageMeta.title ?? ''
  routeH5Draft.value = page.value?.pageMeta.route?.h5 ?? ''
  routeMpDraft.value = page.value?.pageMeta.route?.miniProgram ?? ''
}

function onPickTemplate(templateKey: string): void {
  editor.instantiateFromTemplate(templateKey)
  syncMetaDrafts()
}

function onPageKeyChange(): void {
  editor.updatePageKey(pageKeyDraft.value.trim())
  pageKeyDraft.value = page.value?.pageKey ?? pageKeyDraft.value
}
function onTitleChange(): void {
  editor.updatePageMeta({ title: titleDraft.value })
}
function onRouteH5Change(): void {
  editor.updatePageMeta({ routeH5: routeH5Draft.value })
}
function onRouteMpChange(): void {
  editor.updatePageMeta({ routeMiniProgram: routeMpDraft.value })
}

function selectRegion(regionId: string): void {
  selectedRegionId.value = regionId
}
function selectNode(regionId: string, nodeId: string): void {
  selectedRegionId.value = regionId
  selectedNodeId.value = nodeId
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

async function saveDraft(): Promise<void> {
  if (!page.value || saving.value) return
  const reportNow = report.value
  if (reportNow.errors.length > 0) {
    ElMessage.error(`存在 ${reportNow.errors.length} 个校验错误，保存被阻断；请先处理校验面板`)
    return
  }
  saving.value = true
  try {
    const draft = await createPageDraft({
      slug: page.value.pageKey,
      name: page.value.pageMeta.title,
      schema: editor.toJson(),
    })
    ElMessage.success(`草稿已保存（revision ${draft.revision}）；发布请到「页面发布(V2)」提交审核`)
    dirty.value = false
  } catch (error) {
    const status = (error as { status?: number }).status
    if (status === 409) ElMessage.error('页面标识已存在（409）：请更换页面标识或走追加草稿')
    else ElMessage.error('草稿保存失败，请稍后重试')
  }
}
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
.pe3__spacer { flex: 1; }
.pe3__meta { font-size: 12px; color: #606266; }
.pe3__dirty { color: #e6a23c; margin-left: 6px; font-style: normal; }
.pe3__primary { background: #1677ff; color: #fff; border: none; border-radius: 4px; padding: 6px 16px; cursor: pointer; }
.pe3__columns { display: grid; grid-template-columns: 280px 240px 1fr; gap: 12px; align-items: start; }
.pe3__tree, .pe3__panel, .pe3__props { border: 1px solid #ebeef5; border-radius: 8px; padding: 12px; background: #fff; }
.pe3__region-row, .pe3__node-row { display: flex; justify-content: space-between; gap: 8px; padding: 4px 8px; border-radius: 4px; cursor: pointer; font-size: 13px; }
.pe3__region-row { background: #f5f7fa; margin-top: 6px; font-weight: 600; }
.pe3__node-row { margin: 2px 0 2px 16px; }
.is-selected { outline: 2px solid #1677ff; }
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
.pe3__issues { list-style: none; margin: 0; padding: 0; max-height: 260px; overflow: auto; }
.pe3__issue { font-size: 12px; padding: 4px 6px; border-radius: 4px; margin: 2px 0; }
.pe3__issue--error { background: #fef0f0; color: #c45656; }
.pe3__issue--warn { background: #fdf6ec; color: #b88230; }
</style>
