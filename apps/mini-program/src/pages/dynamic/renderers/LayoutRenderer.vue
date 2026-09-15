<template>
  <component
    :is="renderer"
    :block="block"
    :props="block.props"
    :post-list="postList"
    :active-tabs="activeTabs"
    :countdown-map="countdownMap"
    @tab-change="onTabChange"
  />
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { getRenderer } from './rendererMap'
import type { CountdownViewModel } from '../countdown-ticker'

const props = defineProps<{
  block: { id: string; type: string; props: Record<string, unknown> }
  postList: unknown[]
  activeTabs: Record<string, number>
  countdownMap: Record<string, CountdownViewModel>
}>()

const emit = defineEmits<{
  (e: 'tab-change', blockId: string, tabIndex: number): void
}>()

const renderer = computed(() => getRenderer(props.block.type))

const onTabChange = (blockId: string, tabIndex: number) => {
  emit('tab-change', blockId, tabIndex)
}
</script>
