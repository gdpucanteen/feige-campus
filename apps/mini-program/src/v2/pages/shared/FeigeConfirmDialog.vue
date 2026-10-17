<template>
  <!-- Threads 式确认框（2026-10-13 实测 threads.com 移动端）：底部滑出面板 + 问句标题 +
       一行后果说明 + 取消/动词钮（破坏性动作用危险红）。点背景关闭 = 取消。
       桌面居中模态在小程序中无对应形态，统一 bottom sheet 与全站弹层一致。 -->
  <FeigeBottomSheet :visible="visible" @close="close">
    <view class="feige-confirm">
      <text class="feige-confirm__title">{{ title }}</text>
      <text v-if="content" class="feige-confirm__content">{{ content }}</text>
      <view class="feige-confirm__actions">
        <view class="feige-confirm__btn feige-confirm__btn--cancel feige-press" @tap="close"><text>取消</text></view>
        <view
          class="feige-confirm__btn feige-press"
          :class="danger ? 'feige-confirm__btn--danger' : 'feige-confirm__btn--primary'"
          @tap="confirm"
        ><text>{{ confirmText }}</text></view>
      </view>
    </view>
  </FeigeBottomSheet>
</template>

<script setup lang="ts">
/**
 * 破坏性/关系操作的统一确认框（Threads 实测口径）：
 * - 标题必须是问句（"删除这条内容？"），不能是陈述句；
 * - 内容一行后果说明（"删除后不可恢复。"），不堆叠技术细节；
 * - 取消（左）与动词（右）：破坏性动词危险红，中性动作用主色；
 * - 点遮罩关闭等同取消（不触发 confirm）。
 */
import FeigeBottomSheet from './FeigeBottomSheet.vue'

defineProps<{
  visible: boolean
  title: string
  content?: string
  confirmText?: string
  danger?: boolean
}>()
const emit = defineEmits<{ confirm: []; close: [] }>()

function close(): void {
  emit('close')
}

function confirm(): void {
  emit('confirm')
}
</script>

<style lang="scss">
.feige-confirm {
  display: flex;
  flex-direction: column;
  gap: 16rpx;
  padding: 12rpx 8rpx calc(8rpx + env(safe-area-inset-bottom));

  &__title {
    font-size: calc(30rpx * var(--feige-font-scale, 1));
    font-weight: 700;
    color: var(--feige-text);
    text-align: center;
    line-height: 1.4;
  }
  &__content {
    font-size: calc(25rpx * var(--feige-font-scale, 1));
    color: var(--feige-text-secondary);
    text-align: center;
    line-height: 1.5;
  }
  &__actions { display: flex; gap: 20rpx; margin-top: 12rpx; }
  &__btn {
    flex: 1;
    height: 84rpx;
    border-radius: var(--feige-radius-full);
    display: flex;
    align-items: center;
    justify-content: center;
    text {
      font-size: calc(27rpx * var(--feige-font-scale, 1));
      font-weight: 700;
    }
    &--cancel {
      background: var(--feige-surface-muted);
      text { color: var(--feige-text); }
    }
    &--primary {
      background: var(--feige-cta);
      text { color: #ffffff; }
    }
    &--danger {
      background: var(--feige-danger);
      text { color: #ffffff; }
    }
    &:active { transform: scale(0.97); }
  }
}
</style>
