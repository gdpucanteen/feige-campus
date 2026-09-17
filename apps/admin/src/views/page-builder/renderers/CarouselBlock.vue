<template>
  <div
    :style="frameStyle"
  >
    <template v-if="parsedImages.length">
      <img
        :src="parsedImages[carouselIndex]?.src || parsedImages[0]?.src"
        style="width:100%;height:100%;object-fit:cover;transition:opacity 0.5s"
        loading="lazy"
      >
      <div style="position:absolute;bottom:8px;left:50%;transform:translateX(-50%);display:flex;gap:4px">
        <span
          v-for="(_, i) in parsedImages"
          :key="i"
          :style="{ width:'6px', height:'6px', borderRadius:'50%', background: i===carouselIndex ? 'var(--accent, var(--feige-primary))' : 'rgba(255,255,255,0.6)', cursor: isInteractive ? 'pointer' : 'default' }"
          @click="handleCarouselIndicator(i)"
        />
      </div>
    </template>
    <div
      v-else
      style="display:flex;align-items:center;justify-content:center;height:100%;color:#ccc;font-size:13px"
    >{{ t('请添加轮播图') }}</div>
  </div>
</template>

<script setup lang="ts">
import { computed, ref, watch, onUnmounted } from 'vue'
import type { TableRecord } from '@/api'
import { toNumber, parseJson } from './shared'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const props = defineProps<{ data: TableRecord; preview?: boolean }>()

// P2-30: 预览模式下禁用所有交互（仅展示效果，不响应点击）
const isInteractive = computed(() => !props.preview)
const parsedImages = computed(() => parseJson(props.data.images))

const frameStyle = computed(() => ({
  height: toNumber(props.data.height, 160) + 'px',
  borderRadius: toNumber(props.data.borderRadius, 12) + 'px',
  overflow: 'hidden',
  background: '#f5f5f5',
  position: 'relative' as const,
}))

// P2-29: 自动轮播 + 手动切换
const carouselIndex = ref(0)
let carouselTimer: ReturnType<typeof setInterval> | null = null

const startCarousel = () => {
  if (carouselTimer) { clearInterval(carouselTimer); carouselTimer = null }
  if (parsedImages.value.length <= 1) return
  carouselTimer = setInterval(() => {
    if (parsedImages.value.length > 0) {
      carouselIndex.value = (carouselIndex.value + 1) % parsedImages.value.length
    }
  }, 3000)
}

const handleCarouselIndicator = (i: number) => {
  if (!isInteractive.value) return
  carouselIndex.value = i
  // 手动切换后重启定时器
  startCarousel()
}

watch(parsedImages, () => {
  if (carouselIndex.value >= parsedImages.value.length) {
    carouselIndex.value = 0
  }
  startCarousel()
}, { immediate: true })

onUnmounted(() => {
  if (carouselTimer) clearInterval(carouselTimer)
})

// 暴露内部状态供测试与父级调试（script setup 默认封闭）
defineExpose({ carouselIndex })
</script>
