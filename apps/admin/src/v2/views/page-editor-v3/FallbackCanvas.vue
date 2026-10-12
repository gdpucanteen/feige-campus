<template>
  <div class="pe3__fb" data-test="fallback-canvas">
    <div
      v-for="region in regions"
      :key="region.id"
      class="pe3__fb-region"
      :data-region-id="region.id"
      @dragover.prevent="onRegionDragOver"
      @drop.prevent="onRegionDrop(region.id)"
    >
      <div class="pe3__fb-region-label">{{ pe('tree.region', { id: region.id, type: region.layoutType }) }}</div>
      <FallbackNode
        v-for="(node, ni) in region.nodes"
        :key="String(node.id)"
        :node="node"
        :region-id="region.id"
        :parent-id="region.id"
        :next-sibling-id="region.nodes[ni + 1] ? String(region.nodes[ni + 1].id) : null"
        :selected-id="selectedId"
      />
      <p v-if="region.nodes.length === 0" class="pe3__fb-empty">{{ pe('canvas.regionEmpty') }}</p>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 内置回退画布：预览 iframe 不可达时接管中央画布。
 * 渲染当前 schema 树（结构 chip + 主文案占位 + 子树递归），交互经 actions 注入下放、
 * 事件冒泡上交 index.vue——文档写路径与选中链路完全复用（addNode/moveNodeTo/selectNode）。
 * 拖拽负载沿用 index.vue 的 dragPayload（调色板/树拖入共用一份状态）。
 */
import { provide } from 'vue'
import { useI18n } from 'vue-i18n'
import FallbackNode from './FallbackNode.vue'
import {
  FALLBACK_CANVAS_ACTIONS_KEY,
  type FallbackDropTarget,
  type FallbackRegion,
} from './fallback-canvas'

const { t } = useI18n()
/** 编辑器壳层 i18n 快捷入口：省略 admin.v2.pageEditor 前缀（与 index.vue 同口径）。 */
const pe = (key: string, params?: Record<string, unknown>) =>
  t(`admin.v2.pageEditor.${key}`, params ?? {})

const props = defineProps<{
  regions: FallbackRegion[]
  selectedId?: string | null
  /** index.vue 共享的拖拽负载：非空才允许画布内 drop（外部拖入不做语义猜测）。 */
  dragPayload?: { kind: 'move' | 'insert'; value: string } | null
}>()

const emit = defineEmits<{
  (e: 'select', regionId: string, nodeId: string): void
  (e: 'duplicate', nodeId: string): void
  (e: 'remove', nodeId: string): void
  (e: 'node-dragstart', nodeId: string): void
  (e: 'node-dragend'): void
  (e: 'drop-at', target: FallbackDropTarget): void
}>()

provide(FALLBACK_CANVAS_ACTIONS_KEY, {
  select: (regionId: string, nodeId: string) => emit('select', regionId, nodeId),
  duplicate: (nodeId: string) => emit('duplicate', nodeId),
  remove: (nodeId: string) => emit('remove', nodeId),
  dropAt: (target: FallbackDropTarget) => emit('drop-at', target),
  dragStart: (nodeId: string) => emit('node-dragstart', nodeId),
  dragEnd: () => emit('node-dragend'),
  dragPayload: () => props.dragPayload ?? null,
})

function onRegionDragOver(event: DragEvent): void {
  if (!props.dragPayload) return
  if (event.dataTransfer) event.dataTransfer.dropEffect = props.dragPayload.kind === 'move' ? 'move' : 'copy'
}

function onRegionDrop(regionId: string): void {
  if (!props.dragPayload) return
  emit('drop-at', { parentId: regionId, beforeNodeId: null })
}
</script>
