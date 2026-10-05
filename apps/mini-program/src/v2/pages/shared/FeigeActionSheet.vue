<template>
  <view v-if="visible" class="feige-sheet-mask" @tap="close">
    <view class="feige-sheet" @tap.stop>
      <view class="feige-sheet__grip" />
      <view
        v-for="action in actions"
        :key="action.key"
        class="feige-sheet__item"
        :class="{ 'feige-sheet__item--danger': action.danger }"
        @tap="pick(action)"
      >
        <view v-if="action.icon" class="feige-i feige-sheet__icon" :class="action.icon" />
        <text class="feige-sheet__label">{{ action.label }}</text>
      </view>
      <view class="feige-sheet__cancel" @tap="close"><text>取消</text></view>
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * Threads 式底部动作抽屉：遮罩淡入 + 面板上滑，danger 项红色。
 * 动作由调用方声明（key/label/icon/danger），选中后 emit('select', key) 并自动关闭。
 */
export interface SheetAction {
  key: string
  label: string
  icon?: string
  danger?: boolean
}

defineProps<{ visible: boolean; actions: SheetAction[] }>()
const emit = defineEmits<{ select: [key: string]; close: [] }>()

function pick(action: SheetAction): void {
  emit('select', action.key)
  emit('close')
}

function close(): void {
  emit('close')
}
</script>

<style lang="scss">
.feige-sheet-mask {
  position: fixed;
  inset: 0;
  background: rgba(0, 0, 0, 0.45);
  z-index: 60;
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
}
@keyframes feige-sheet-rise {
  from { transform: translateY(45%); opacity: 0.6; }
  to { transform: translateY(0); opacity: 1; }
}
.feige-sheet__grip { align-self: center; width: 72rpx; height: 8rpx; border-radius: 8rpx; background: var(--feige-border-strong); margin-bottom: 12rpx; }
.feige-sheet__item {
  display: flex;
  align-items: center;
  gap: 22rpx;
  padding: 28rpx 20rpx;
  border-radius: 16rpx;
  &:active { background: var(--feige-surface-muted); }
}
.feige-sheet__label { font-size: 28rpx; font-weight: 600; color: var(--feige-text); }
.feige-sheet__item--danger .feige-sheet__label { color: var(--feige-danger); }
.feige-sheet__icon { width: 36rpx; height: 36rpx; }
.feige-sheet__cancel {
  margin-top: 10rpx;
  padding: 24rpx;
  border-top: 1rpx solid var(--feige-border);
  text-align: center;
  text { font-size: 27rpx; font-weight: 600; color: var(--feige-text-secondary); }
}
</style>
