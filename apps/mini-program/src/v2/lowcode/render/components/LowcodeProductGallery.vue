<template>
  <view v-if="images.length" class="lowcode-product-gallery">
    <view v-for="image in images" :key="image.assetId" class="lowcode-product-gallery__item">
      <lowcode-image :asset="image" fit="cover" :resolve-asset="resolveAsset" @asset-failed="onAssetFailed" />
    </view>
  </view>
  <view v-else class="lowcode-product-gallery__empty"><text>{{ t('mini.lowcode.galleryEmpty') }}</text></view>
</template>
<script setup lang="ts">
import LowcodeImage from './LowcodeImage.vue'
import { useMiniI18n } from '../../../i18n'

const { t } = useMiniI18n()
type Asset = { assetId: string; alt?: string }
const props = withDefaults(defineProps<{ images?: Asset[]; showThumbs?: boolean; autoplay?: boolean; resolveAsset?: (assetId: string) => string | Promise<string> }>(), { images: () => [], showThumbs: true, autoplay: false })
const emit = defineEmits<{ (e: 'asset-failed', message: string): void }>()
const images = props.images ?? []
function onAssetFailed(message: string): void { emit('asset-failed', message) }
</script>
<style>
.lowcode-product-gallery { display: grid; grid-template-columns: repeat(2, 1fr); gap: 16rpx; }
.lowcode-product-gallery__item { height: 240rpx; overflow: hidden; border-radius: var(--feige-radius-md); }
.lowcode-product-gallery__empty { display: flex; align-items: center; justify-content: center; min-height: 240rpx; background: var(--feige-surface-muted); color: var(--feige-text-tertiary); }
</style>