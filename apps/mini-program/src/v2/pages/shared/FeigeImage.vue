<template>
  <view class="feige-img" :style="frameStyle">
    <image
      v-if="src && !failed"
      class="feige-img__img"
      :class="{ 'feige-img__img--loaded': loaded }"
      :src="src"
      :mode="mode"
      :lazy-load="lazy"
      @load="loaded = true"
      @error="failed = true"
    />
    <view v-else class="feige-img__fallback">
      <view class="feige-i feige-i-image-gray" />
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * 统一图片组件：占位底色 → @load 淡入 → @error 兜底图标。
 * weapp <image> 加载失败默认只留白块；此前全站仅 4 个文件自带 @error 处理，
 * 其余失败即白块/裂图。本组件把"占位/淡入/兜底"收口为标准件，默认懒加载。
 * 页面原有的尺寸/圆角样式直接挂在组件根节点（class/style fallthrough）。
 */
import { computed, ref } from 'vue'

const props = withDefaults(defineProps<{
  src?: string | null
  /** Taro image mode，默认 aspectFill */
  mode?: string
  /** 宽高比（高/宽，如 3:4 传 0.75）：以 padding-top 撑高，配合绝对定位图层；不传则容器高度交给页面布局 */
  ratio?: number
  /** 懒加载开关（默认 true，与 LowcodeImage 口径一致；显式传 false 可关闭） */
  lazy?: boolean
}>(), {
  lazy: true,
})

const loaded = ref(false)
const failed = ref(false)
const frameStyle = computed(() => (props.ratio ? { paddingTop: `${Math.round(props.ratio * 10000) / 100}%` } : undefined))
</script>

<style lang="scss">
.feige-img {
  position: relative;
  width: 100%;
  height: 100%;
  overflow: hidden;
  background: var(--feige-surface-muted);
}
.feige-img__img {
  position: absolute;
  top: 0; right: 0; bottom: 0; left: 0;
  width: 100%;
  height: 100%;
  opacity: 0;
  transition: opacity 0.25s ease;
}
.feige-img__img--loaded {
  opacity: 1;
}
.feige-img__fallback {
  position: absolute;
  top: 0; right: 0; bottom: 0; left: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  color: var(--feige-text-tertiary);
}
.feige-img__fallback .feige-i {
  width: 48rpx;
  height: 48rpx;
}
</style>