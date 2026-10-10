<template>
  <div
    class="pe3__fb-node"
    :class="{
      'is-selected': selectedId === nodeId,
      'is-container': hasChildren,
      'is-drop-before': dropBefore,
      'is-drop-into': dropInto,
    }"
    :data-node-id="nodeId"
    :data-node-type="componentType"
    :style="inlineStyle"
    draggable="true"
    @click.stop="actions.select(regionId, nodeId)"
    @dragstart.stop="onDragStart"
    @dragend.stop="actions.dragEnd()"
    @dragover.stop.prevent="onDragOver"
    @drop.stop.prevent="onDrop"
  >
    <span class="pe3__fb-head">
      <span class="pe3__fb-chip">{{ displayName }} · {{ nodeId }}</span>
      <span class="pe3__fb-actions">
        <button type="button" :data-test="`fb-duplicate-${nodeId}`" title="复制节点" @click.stop="actions.duplicate(nodeId)">⧉</button>
        <button type="button" :data-test="`fb-remove-${nodeId}`" title="删除节点" @click.stop="actions.remove(nodeId)">✕</button>
      </span>
    </span>
    <span v-if="previewText" class="pe3__fb-text" :data-test="`fb-text-${nodeId}`">{{ previewText }}</span>
    <span v-else-if="assetId" class="pe3__fb-img" :data-test="`fb-img-${nodeId}`">🖼 {{ assetId }}</span>
    <div v-if="childNodes.length > 0" class="pe3__fb-children" :data-children-for="componentType">
      <FallbackNode
        v-for="(child, ci) in childNodes"
        :key="String(child.id)"
        :node="child"
        :region-id="regionId"
        :parent-id="nodeId"
        :next-sibling-id="childNodes[ci + 1] ? String(childNodes[ci + 1].id) : null"
        :selected-id="selectedId"
      />
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 内置回退画布节点（递归）：类型 chip + 主文案/图片占位 + 子树递归。
 * 与页面树同一套编辑动线：点选（selectNode 同路径）、树序拖拽、调色板拖入、快捷复制/删除。
 * 编辑态不按 visibleWhen 过滤——隐藏节点必须可见可改；动作/降级等运行时语义不在画布内模拟。
 */
import { computed, inject, ref } from 'vue'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'
import {
  FALLBACK_CANVAS_ACTIONS_KEY,
  fallbackAssetId,
  fallbackDisplayName,
  fallbackHasChildren,
  fallbackPreviewText,
  fallbackStyleToCss,
  resolveFallbackDropTarget,
  type FallbackCanvasActions,
} from './fallback-canvas'

type LowcodeComponentNode = components['schemas']['LowcodeComponentNode']

const props = defineProps<{
  node: LowcodeComponentNode
  /** 节点所在区域 id：点选回传与区域级落点都要带上。 */
  regionId: string
  /** 持有该节点的父级 id（区域或容器节点）；顶层节点 = 区域 id。 */
  parentId?: string
  nextSiblingId?: string | null
  selectedId?: string | null
}>()

const actions = inject<FallbackCanvasActions>(FALLBACK_CANVAS_ACTIONS_KEY, {
  select: () => undefined,
  duplicate: () => undefined,
  remove: () => undefined,
  dropAt: () => undefined,
  dragStart: () => undefined,
  dragEnd: () => undefined,
  dragPayload: () => null,
})

const componentType = computed(() => String(props.node.componentType))
const nodeId = computed(() => String(props.node.id))
const displayName = computed(() => fallbackDisplayName(componentType.value))
const hasChildren = computed(() => fallbackHasChildren(props.node))
const childNodes = computed(() => (Array.isArray(props.node.nodes) ? props.node.nodes : []))
const inlineStyle = computed(() => fallbackStyleToCss(props.node.style))
const previewText = computed(() => fallbackPreviewText(props.node))
const assetId = computed(() => (previewText.value ? '' : fallbackAssetId(props.node)))

// ---------- 拖放落点：与页面树同规则（上半=行前插入，容器下半=入容器末尾），hint 只作用于本节点 ----------
const dropBefore = ref(false)
const dropInto = ref(false)

function dropTargetFor(event: DragEvent): { parentId: string; beforeNodeId: string | null } {
  const rect = (event.currentTarget as HTMLElement).getBoundingClientRect()
  return resolveFallbackDropTarget({
    clientY: event.clientY,
    rectTop: rect.top,
    rectHeight: rect.height,
    nodeId: nodeId.value,
    parentId: props.parentId ?? props.regionId,
    isContainer: hasChildren.value,
    nextSiblingId: props.nextSiblingId ?? null,
  })
}

function onDragOver(event: DragEvent): void {
  if (!actions.dragPayload()) return
  const target = dropTargetFor(event)
  dropBefore.value = target.beforeNodeId === nodeId.value
  dropInto.value = target.parentId === nodeId.value && target.beforeNodeId === null
}

function onDrop(event: DragEvent): void {
  dropBefore.value = false
  dropInto.value = false
  // 无编辑器内拖拽负载时忽略（与页面树同守卫：外部拖入内容不做语义猜测）
  if (!actions.dragPayload()) return
  actions.dropAt(dropTargetFor(event))
}

function onDragStart(event: DragEvent): void {
  if (event.dataTransfer) {
    event.dataTransfer.effectAllowed = 'move'
    event.dataTransfer.setData('text/plain', nodeId.value)
  }
  actions.dragStart(nodeId.value)
}
</script>
