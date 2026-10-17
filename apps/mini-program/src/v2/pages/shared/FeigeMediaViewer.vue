<template>
  <!-- Threads 式全屏媒体查看器（2026-10-13 实测 threads.com /post/…/media）：
       纯黑画布 + 左上圆形 ✕ 关闭；多图横向翻页、边界禁用箭头；**无计数器**（Threads 口径）。
       关闭仅经 ✕（点图不关，防误触）。 -->
  <view v-if="visible" class="feige-mv" @touchmove.stop.prevent>
    <view class="feige-mv__close feige-press" @tap.stop="close">
      <view class="feige-i feige-i-close-white feige-mv__close-icon" />
    </view>
    <scroll-view
      class="feige-mv__scroll"
      scroll-x
      :show-scrollbar="false"
      :scroll-into-view="anchorId"
      scroll-with-animation
      @scroll="onScroll"
    >
      <view
        v-for="(url, index) in urls"
        :id="`feige-mv-${index}`"
        :key="index"
        class="feige-mv__cell"
        @tap="onCellTap(index)"
      >
        <image class="feige-mv__img" :src="url" mode="aspectFit" />
      </view>
    </scroll-view>
    <template v-if="urls.length > 1">
      <view
        class="feige-mv__nav feige-mv__nav--prev feige-press"
        :class="{ 'feige-mv__nav--disabled': current === 0 }"
        @tap.stop="step(-1)"
      >
        <view class="feige-i feige-i-arrow-left-white feige-mv__nav-icon" />
      </view>
      <view
        class="feige-mv__nav feige-mv__nav--next feige-press"
        :class="{ 'feige-mv__nav--disabled': current >= urls.length - 1 }"
        @tap.stop="step(1)"
      >
        <view class="feige-i feige-i-arrow-right-white feige-mv__nav-icon" />
      </view>
    </template>
  </view>
</template>

<script setup lang="ts">
/**
 * 全屏媒体查看器（Threads 实测口径）：
 * - 单图：铺满、无导航；
 * - 多图：横向翻页 + 左右箭头，首/尾图对应箭头置灰不可点（边界禁用，不循环）；
 * - 不显示计数器（与 feed 卡片的「1/N」胶囊区分：查看器内不加）；
 * - 关闭仅经左上 ✕（点图不关，防误触）。
 * 说明：weapp 端为纯 WXSS + scroll-view，无 canvas/DOM 依赖。
 */
import { ref, watch } from 'vue'
import Taro from '@tarojs/taro'

const props = defineProps<{
  visible: boolean
  urls: string[]
  /** 打开时的起始图下标（越界自动收敛） */
  startIndex?: number
}>()
const emit = defineEmits<{ close: [] }>()

const current = ref(0)
const anchorId = ref('')
/** 单元格宽度（px）= 视口宽：scrollLeft / 视口宽 反推当前下标 */
const cellWidth = ref(0)

function readViewportWidth(): number {
  try {
    const info = Taro.getSystemInfoSync?.()
    if (info?.windowWidth) return info.windowWidth
  } catch {
    // 读取失败回退 0：仅影响滑动时下标同步，不影响翻页与关闭
  }
  return 0
}

watch(
  () => [props.visible, props.startIndex, props.urls.length] as const,
  ([nowVisible]) => {
    if (!nowVisible) return
    cellWidth.value = readViewportWidth()
    const safeStart = Math.min(Math.max(props.startIndex ?? 0, 0), Math.max(props.urls.length - 1, 0))
    current.value = safeStart
    // scroll-into-view 需在渲染后设置才生效；下一帧写入锚点
    anchorId.value = ''
    setTimeout(() => { anchorId.value = `feige-mv-${safeStart}` }, 0)
  },
  { immediate: true },
)

function close(): void {
  emit('close')
}

function step(delta: number): void {
  const next = current.value + delta
  if (next < 0 || next >= props.urls.length) return
  current.value = next
  // 先清空再下一帧写锚点：目标 id 与当前锚点相同时（如手动滑到该张后再点箭头），
  // 直接赋同值不会触发 scroll-into-view，故须先置空
  anchorId.value = ''
  setTimeout(() => { anchorId.value = `feige-mv-${next}` }, 0)
}

function onScroll(event: { detail?: { scrollLeft?: number } }): void {
  const left = event?.detail?.scrollLeft ?? 0
  if (cellWidth.value > 0) {
    const index = Math.round(left / cellWidth.value)
    if (index !== current.value && index >= 0 && index < props.urls.length) current.value = index
  }
}

/** 单元格点击：点图不关闭（防误触），仅同步下标；关闭经左上 ✕ */
function onCellTap(index: number): void {
  current.value = index
}

defineExpose({ current, step, onScroll, close })
</script>

<style lang="scss">
.feige-mv {
  position: fixed;
  inset: 0;
  background: #000000;
  /* 高于 H5 全局底栏（1200）与其它弹层（1300）：查看器为最高层级 */
  z-index: 1400;
  animation: feige-mv-fade 0.16s ease-out;
}
@keyframes feige-mv-fade {
  from { opacity: 0; }
  to { opacity: 1; }
}
.feige-mv__close {
  position: absolute;
  top: calc(24rpx + env(safe-area-inset-top));
  left: 24rpx;
  width: 64rpx;
  height: 64rpx;
  border-radius: 50%;
  background: rgba(0, 0, 0, 0.55);
  border: 1rpx solid rgba(255, 255, 255, 0.28);
  display: flex;
  align-items: center;
  justify-content: center;
  z-index: 3;
  &:active { opacity: 0.7; }
}
.feige-mv__close-icon { width: 34rpx; height: 34rpx; }
.feige-mv__scroll {
  width: 100%;
  height: 100%;
  white-space: nowrap;
}
.feige-mv__cell {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 100vw;
  height: 100%;
  box-sizing: border-box;
}
.feige-mv__img { width: 100%; height: 100%; display: block; }
.feige-mv__nav {
  position: absolute;
  top: 50%;
  transform: translateY(-50%);
  width: 72rpx;
  height: 72rpx;
  border-radius: 50%;
  background: rgba(0, 0, 0, 0.55);
  border: 1rpx solid rgba(255, 255, 255, 0.28);
  display: flex;
  align-items: center;
  justify-content: center;
  z-index: 3;
  &--prev { left: 20rpx; }
  &--next { right: 20rpx; }
  &--disabled { opacity: 0.28; }
  &:active { opacity: 0.7; }
}
.feige-mv__nav-icon { width: 36rpx; height: 36rpx; }
</style>
