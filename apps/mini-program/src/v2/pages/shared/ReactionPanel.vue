<template>
  <view v-if="visible" class="v2-reaction-panel__mask" @tap="emit('close')">
    <view class="v2-reaction-panel" @tap.stop>
      <button
        v-for="(r, index) in kinds"
        :key="r.kind"
        class="v2-reaction-panel__item"
        :class="{ 'v2-reaction-panel__item--on': activeKinds[r.kind] }"
        :style="{ animationDelay: `${index * 30}ms` }"
        :disabled="disabled"
        @tap="emit('pick', r.kind)"
      >
        <text class="v2-reaction-panel__emoji">{{ r.emoji }}</text>
        <view v-if="activeKinds[r.kind]" class="v2-reaction-panel__dot" />
      </button>
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * 表态 emoji 快捷条（Threads 式横排胶囊，论坛 B7 五档，详情页/feed 共用）：
 * 长按点赞键弹出；纯 emoji 无文字，选中=放大+下方彩点，再点同档 = 取消。
 * 表情自中心弹性弹出（scale 0.5→1，每项间隔 30ms），遮罩 200ms 淡入；
 * 长按松手即收（不等退出动画，保持跟手）。档位集合由宿主页按论坛设置下发
 * （B7-2 reaction.publicKinds，保序），缺省全五档；计数与网络调用由宿主页处理。
 */
import { REACTIONS, type ReactionKind } from './reactions'

withDefaults(defineProps<{
  visible: boolean
  activeKinds: Record<ReactionKind, boolean>
  disabled?: boolean
  /** 面板可见档位（保序）；缺省全五档 */
  kinds?: ReadonlyArray<{ kind: ReactionKind; emoji: string; name: string }>
}>(), { kinds: () => REACTIONS })

const emit = defineEmits<{ pick: [kind: ReactionKind]; close: [] }>()
</script>

<style lang="scss">
/* 遮罩淡入 200ms */
.v2-reaction-panel__mask {
  position: fixed;
  inset: 0;
  background: rgba(0, 0, 0, 0.25);
  z-index: 1200;
  opacity: 0;
  animation: v2-reaction-mask-in 200ms ease-out forwards;
}
@keyframes v2-reaction-mask-in {
  from { opacity: 0; }
  to { opacity: 1; }
}
.v2-reaction-panel {
  position: fixed;
  left: 50%;
  bottom: 200rpx;
  transform: translateX(-50%);
  display: flex;
  align-items: center;
  gap: 14rpx;
  padding: 14rpx 24rpx;
  background: var(--feige-surface);
  border: 1rpx solid var(--feige-border);
  border-radius: 999rpx;
  box-shadow: 0 8rpx 28rpx rgba(0, 0, 0, 0.28);
  animation: v2-reaction-rise 240ms cubic-bezier(0.32, 0.72, 0, 1);
}
@keyframes v2-reaction-rise {
  from { transform: translateX(-50%) translateY(24rpx); opacity: 0; }
  to { transform: translateX(-50%) translateY(0); opacity: 1; }
}
.v2-reaction-panel__item {
  position: relative;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 4rpx;
  width: 76rpx;
  height: 76rpx;
  padding: 0;
  background: transparent;
  border-radius: 50%;
  line-height: 1;
  /* 自中心弹性弹出：scale 0.5→1，带回弹，每项间隔由内联 animationDelay(30ms) 控制 */
  animation: v2-reaction-emoji-in 280ms cubic-bezier(0.34, 1.56, 0.64, 1) backwards;
}
@keyframes v2-reaction-emoji-in {
  from { transform: scale(0.5); opacity: 0; }
  to { transform: scale(1); opacity: 1; }
}
.v2-reaction-panel__emoji {
  font-size: calc(48rpx * var(--feige-font-scale, 1));
  transition: transform 150ms cubic-bezier(0.34, 1.56, 0.64, 1);
}
/* 选中高亮 + 轻微放大 */
.v2-reaction-panel__item--on .v2-reaction-panel__emoji {
  transform: scale(1.3);
}
.v2-reaction-panel__dot {
  width: 10rpx;
  height: 10rpx;
  border-radius: 50%;
  background: var(--feige-danger);
}
.v2-reaction-panel__item::after { border: 0; }
</style>
