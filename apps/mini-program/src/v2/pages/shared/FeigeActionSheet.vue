<template>
  <FeigeBottomSheet :visible="visible" @close="close">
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
  </FeigeBottomSheet>
</template>

<script setup lang="ts">
/**
 * Threads 式底部动作抽屉：动作由调用方声明（key/label/icon/danger），
 * 选中后 emit('select', key) 并自动关闭。容器复用 FeigeBottomSheet。
 */
import FeigeBottomSheet from './FeigeBottomSheet.vue'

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
.feige-sheet__item {
  display: flex;
  align-items: center;
  gap: 22rpx;
  padding: 28rpx 20rpx;
  border-radius: 16rpx;
  &:active { background: var(--feige-surface-muted); }
}
.feige-sheet__label { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text); }
.feige-sheet__item--danger .feige-sheet__label { color: var(--feige-danger); }
.feige-sheet__icon { width: 36rpx; height: 36rpx; }
.feige-sheet__cancel {
  margin-top: 10rpx;
  padding: 24rpx;
  border-top: 1rpx solid var(--feige-border);
  text-align: center;
  text { font-size: calc(27rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text-secondary); }
}
</style>
