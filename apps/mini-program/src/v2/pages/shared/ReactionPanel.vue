<template>
  <view v-if="visible" class="v2-reaction-panel__mask" @tap="emit('close')">
    <view class="v2-reaction-panel" @tap.stop>
      <button
        v-for="r in REACTIONS"
        :key="r.kind"
        class="v2-reaction-panel__item"
        :class="{ 'v2-reaction-panel__item--on': activeKinds[r.kind] }"
        :disabled="disabled"
        @tap="emit('pick', r.kind)"
      >
        <text class="v2-reaction-panel__emoji">{{ r.emoji }}</text>
        <text class="v2-reaction-panel__name">{{ r.name }}</text>
        <text v-if="activeKinds[r.kind]" class="v2-reaction-panel__check">✓</text>
      </button>
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * 五档表态面板（论坛 B7，详情页/feed 共用）：长按点赞键弹出；
 * 已选档位打勾，再点同档 = 取消。计数与网络调用由宿主页处理，本组件只管呈现。
 */
import { REACTIONS, type ReactionKind } from './reactions'

defineProps<{
  visible: boolean
  activeKinds: Record<ReactionKind, boolean>
  disabled?: boolean
}>()

const emit = defineEmits<{ pick: [kind: ReactionKind]; close: [] }>()
</script>

<style lang="scss">
.v2-reaction-panel__mask {
  position: fixed;
  inset: 0;
  background: rgba(0, 0, 0, 0.45);
  z-index: 1200;
}
.v2-reaction-panel {
  position: fixed;
  left: 50%;
  bottom: 180rpx;
  transform: translateX(-50%);
  display: flex;
  gap: 8rpx;
  padding: 16rpx 20rpx;
  background: var(--feige-surface);
  border-radius: 48rpx;
  box-shadow: var(--feige-shadow-hover);
  animation: v2-reaction-pop 0.15s ease-out;
}
@keyframes v2-reaction-pop {
  from { transform: translateX(-50%) scale(0.85); opacity: 0; }
  to { transform: translateX(-50%) scale(1); opacity: 1; }
}
.v2-reaction-panel__item {
  position: relative;
  display: flex;
  flex-direction: column;
  align-items: center;
  padding: 8rpx 16rpx;
  background: transparent;
  line-height: 1.2;
}
.v2-reaction-panel__emoji { font-size: calc(44rpx * var(--feige-font-scale, 1)); }
.v2-reaction-panel__name { font-size: calc(20rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-reaction-panel__item--on { background: var(--feige-primary-soft); border-radius: 24rpx; }
.v2-reaction-panel__check {
  position: absolute;
  top: 0;
  right: 4rpx;
  font-size: calc(20rpx * var(--feige-font-scale, 1));
  color: var(--feige-danger);
}
</style>
