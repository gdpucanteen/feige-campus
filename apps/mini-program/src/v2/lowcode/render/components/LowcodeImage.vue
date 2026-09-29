<template>
  <image
    v-if="!failed && src !== ''"
    class="lowcode-image"
    :src="src"
    :mode="mode"
    :lazy-load="lazy"
    :aria-label="alt"
    @error="onError"
  />
  <view v-else class="lowcode-image__fallback" :aria-label="alt">
    <text>{{ alt || '图片加载失败' }}</text>
  </view>
</template>

<script setup lang="ts">
/**
 * 图片：assetId 经宿主注入的 resolveAsset 换成 URL；无解析器/加载失败
 * 都落到显式占位（失败可见），并通过 asset-failed 上报。
 */
import { computed, ref, watch } from 'vue'

const props = defineProps<{
  asset?: { assetId: string; alt?: string }
  fit: string
  lazy?: boolean
  resolveAsset?: (assetId: string) => string
}>()

const emit = defineEmits<{
  (e: 'asset-failed', message: string): void
}>()

const failed = ref(false)
const src = computed(() => (props.asset ? (props.resolveAsset?.(props.asset.assetId) ?? '') : ''))
const alt = computed(() => props.asset?.alt ?? '')
const mode = computed(() => (props.fit === 'contain' ? 'aspectFit' : props.fit === 'fill' ? 'scaleToFill' : 'aspectFill'))

watch(
  () => props.asset?.assetId,
  () => {
    failed.value = false
  },
)

function onError(): void {
  failed.value = true
  emit('asset-failed', `图片资源加载失败: ${props.asset?.assetId ?? 'unknown'}`)
}
</script>

<style>
.lowcode-image {
  width: 100%;
  height: 100%;
}
.lowcode-image__fallback {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 100%;
  height: 100%;
  min-height: 64rpx;
  background: #f0f2f5;
  color: #909399;
  font-size: 24rpx;
}
</style>
