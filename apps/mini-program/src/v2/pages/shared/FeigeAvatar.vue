<template>
  <view class="feige-avatar" :style="sizeStyle">
    <image
      v-if="src && !failed"
      class="feige-avatar__img"
      :src="src"
      mode="aspectFill"
      :lazy-load="false"
      @error="failed = true"
  />
    <text v-else class="feige-avatar__initial">{{ initial }}</text>
  </view>
</template>

<script setup lang="ts">
/**
 * 统一头像组件：图片头像 → 加载失败回落首字母。
 * 各页手写的"有 src 渲染 image / 无 src 渲染字母"分叉由此收口；匿名头像路径由
 * anonymous-display 统一出口解析后传入 src，本组件不做业务解析。
 */
import { computed, ref, watch } from 'vue'

const props = defineProps<{
  src?: string | null
  /** 字母回退取名的首字符 */
  name?: string
  /** 尺寸（rpx，默认 88） */
  size?: number
}>()

const failed = ref(false)
// 换 src 时复位失败态（会话切换/头像更新后允许重新加载）
watch(() => props.src, () => { failed.value = false })

const initial = computed(() => {
  const trimmed = (props.name ?? '').trim()
  return trimmed ? trimmed.charAt(0).toUpperCase() : ''
})

const sizeStyle = computed(() => (props.size ? { width: `${props.size}rpx`, height: `${props.size}rpx` } : undefined))
</script>

<style lang="scss">
.feige-avatar {
  border-radius: 50%;
  overflow: hidden;
  background: var(--feige-surface-muted);
  display: flex;
  align-items: center;
  justify-content: center;
}
.feige-avatar__img {
  width: 100%;
  height: 100%;
  display: block;
}
.feige-avatar__initial {
  color: var(--feige-text-secondary);
  font-size: calc(36rpx * var(--feige-font-scale, 1));
  font-weight: 700;
}
</style>