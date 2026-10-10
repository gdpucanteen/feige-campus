<template>
  <view v-if="visible" class="feige-sheet-mask" @tap="close" @touchmove.stop.prevent>
    <view class="feige-sheet" :class="{ 'feige-sheet--raised': raised }" @tap.stop>
      <view class="feige-sheet__grip" />
      <text v-if="title" class="feige-sheet__title">{{ title }}</text>
      <slot />
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * Threads 式底部滑出面板（通用壳）：遮罩淡入 + 面板上滑 + 点背景关闭。
 * 所有移动端弹层的统一容器（实测：Threads 移动端一切弹层均为 bottom sheet）。
 * 内容用默认插槽自由组合；纯动作列表场景请直接用 FeigeActionSheet（内部即本壳）。
 * raised：H5 端面板内含底部操作钮时抬高避让全局底栏（publish 定时抽屉场景）。
 * 滚动穿透双端修复：weapp 靠 mask 的 catchtouchmove（面板内 scroll-view 滚动不受影响）；
 * H5 靠弹层期间锁定 body 滚动（计数式加锁，关闭/卸载恢复，多弹层叠加不提前解锁）。
 */
import { onUnmounted, watch } from 'vue'

const props = defineProps<{ visible: boolean; title?: string; raised?: boolean }>()
const emit = defineEmits<{ close: [] }>()

let h5LockCount = 0

function lockH5Scroll(): void {
  if (process.env.TARO_ENV !== 'h5') return
  h5LockCount += 1
  if (typeof document !== 'undefined' && document.body) {
    document.body.style.overflow = 'hidden'
  }
}

function unlockH5Scroll(): void {
  if (process.env.TARO_ENV !== 'h5') return
  h5LockCount = Math.max(0, h5LockCount - 1)
  if (h5LockCount === 0 && typeof document !== 'undefined' && document.body) {
    document.body.style.overflow = ''
  }
}

watch(
  () => props.visible,
  (nowVisible) => {
    if (nowVisible) lockH5Scroll()
    else unlockH5Scroll()
  },
)

onUnmounted(unlockH5Scroll)

function close(): void {
  emit('close')
}
</script>

<style lang="scss">
.feige-sheet-mask {
  position: fixed;
  inset: 0;
  background: rgba(0, 0, 0, 0.45);
  /* 高于 H5 全局底栏（#h5-bottomnav, 1200）：弹层打开时底栏一并压暗，不被浮在其上 */
  z-index: 1300;
  display: flex;
  align-items: flex-end;
  justify-content: center;
  animation: feige-sheet-fade 0.18s ease-out;
}
@keyframes feige-sheet-fade {
  from { opacity: 0; }
  to { opacity: 1; }
}
.feige-sheet {
  width: 100%;
  background: var(--feige-bg);
  border-radius: 32rpx 32rpx 0 0;
  padding: 16rpx 24rpx calc(20rpx + env(safe-area-inset-bottom));
  display: flex;
  flex-direction: column;
  animation: feige-sheet-rise 0.26s cubic-bezier(0.22, 1, 0.36, 1);
  /* raised：H5 全局底栏（#h5-bottomnav）覆盖面板底部，内含底部操作钮的面板需抬高避让 */
  &--raised { padding-bottom: calc(20rpx + 130rpx + env(safe-area-inset-bottom)); }
}
@keyframes feige-sheet-rise {
  from { transform: translateY(45%); opacity: 0.6; }
  to { transform: translateY(0); opacity: 1; }
}
.feige-sheet__grip { align-self: center; width: 72rpx; height: 8rpx; border-radius: 8rpx; background: var(--feige-border-strong); margin-bottom: 12rpx; }
.feige-sheet__title {
  align-self: center;
  font-size: calc(27rpx * var(--feige-font-scale, 1));
  font-weight: 700;
  color: var(--feige-text);
  margin-bottom: 8rpx;
}
</style>
