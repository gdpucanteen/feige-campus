<template>
  <image
    v-if="!failed && resolvedSrc !== ''"
    class="lowcode-image"
    :style="imageStyle"
    :src="resolvedSrc"
    :mode="mode"
    :lazy-load="lazyLoad"
    :aria-label="alt"
    @error="onError"
  />
  <view v-else class="lowcode-image__fallback" :style="imageStyle" :aria-label="alt">
    <text>{{ alt || t('mini.lowcode.imageLoadFailed') }}</text>
  </view>
</template>

<script setup lang="ts">
import { rpxLength } from '../normalize-style'
import { computed, ref, watch, type CSSProperties } from 'vue'
import { useMiniI18n } from '../../../i18n'
import { safeImageSrc } from '../../safe-link'

const { t } = useMiniI18n()

const props = defineProps<{
  asset?: { assetId: string; alt?: string }
  fit: string
  lazy?: boolean
  /** 节点级圆角（rpx，来自 node.style.borderRadius）：图片本体裁剪，避免外层圆角而图片方角溢出。 */
  radius?: number
  resolveAsset?: (assetId: string) => string | Promise<string>
}>()

const emit = defineEmits<{
  (e: 'asset-failed', message: string): void
}>()

const failed = ref(false)
const resolvedSrc = ref('')
let requestId = 0
const alt = computed(() => props.asset?.alt ?? '')
const mode = computed(() => (props.fit === 'contain' ? 'aspectFit' : props.fit === 'fill' ? 'scaleToFill' : 'aspectFill'))
/** 懒加载默认开启（编辑器未显式传 lazy 时），显式传 false 才关闭。 */
const lazyLoad = computed(() => props.lazy !== false)
/** 圆角 + 裁剪：确保 borderRadius 作用于图片本体而非外层容器。 */
const imageStyle = computed<CSSProperties>(() =>
  props.radius !== undefined ? { borderRadius: `${rpxLength(props.radius)}`, overflow: 'hidden' } : {},
)

watch(
  () => [props.asset?.assetId, props.resolveAsset] as const,
  async ([assetId, resolver]) => {
    const currentRequestId = ++requestId
    failed.value = false
    resolvedSrc.value = ''
    if (!assetId || !resolver) {
      failed.value = true
      emit('asset-failed', t('mini.lowcode.assetResolveFailed', { assetId: assetId ?? 'unknown' }))
      return
    }
    try {
      const value = await resolver(assetId)
      if (currentRequestId !== requestId) return
      // 素材解析结果同样来自服务端配置，过一遍 scheme 收窄：data:/blob:/file: 一律当解析失败。
      resolvedSrc.value = safeImageSrc(typeof value === 'string' ? value : '') ?? ''
      if (!resolvedSrc.value) {
        failed.value = true
        emit('asset-failed', t('mini.lowcode.assetResolveFailed', { assetId }))
      }
    } catch {
      if (currentRequestId !== requestId) return
      failed.value = true
      emit('asset-failed', t('mini.lowcode.assetResolveFailed', { assetId }))
    }
  },
  { immediate: true },
)

function onError(): void {
  failed.value = true
  emit('asset-failed', t('mini.lowcode.assetLoadFailed', { assetId: props.asset?.assetId ?? 'unknown' }))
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
  background: var(--feige-surface-muted);
  color: var(--feige-text-tertiary);
  font-size: calc(24rpx * var(--feige-font-scale, 1));
}
</style>
