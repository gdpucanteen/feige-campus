<template>
  <view
    class="lowcode-page-footer"
    :class="{ 'lowcode-page-footer--safe': showSafeArea }"
    :style="rootStyle"
  >
    <view
      v-for="(btn, index) in buttons"
      :key="index"
      class="lowcode-page-footer__button"
      :class="[
        `lowcode-page-footer__button--${btn.type === 'secondary' ? 'secondary' : 'primary'}`,
        { 'lowcode-page-footer__button--grow': btn.type !== 'secondary' && buttons.length > 1 },
      ]"
      hover-class="lowcode-page-footer__button--hover"
      @tap.stop="onPress(btn)"
    >
      <text v-if="btn.icon" class="lowcode-page-footer__icon">{{ btn.icon }}</text>
      <text>{{ btn.label }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * 底部固定操作栏：1-3 个按钮横向排列，primary = CTA 蓝胶囊，secondary = 灰色胶囊。
 * 每个按钮自带 actionId，按压上抛 press(actionId)，由分发器 fire(tap)。
 * showSafeArea 默认 true，底部叠加 env(safe-area-inset-bottom) 适配全面屏。
 */
import { computed } from 'vue'

export interface FooterButton {
  label: string
  type: 'primary' | 'secondary'
  icon?: string
  actionId?: string
}

const props = defineProps<{
  buttons?: FooterButton[]
  bgColor?: string
  showSafeArea?: boolean
}>()

const emit = defineEmits<{
  (e: 'press', actionId: string): void
}>()

const buttons = props.buttons ?? []
const showSafeArea = props.showSafeArea !== false

const rootStyle = computed(() => ({
  backgroundColor: props.bgColor || 'var(--feige-bg)',
}))

function onPress(btn: FooterButton): void {
  if (btn.actionId) emit('press', btn.actionId)
}
</script>

<style>
.lowcode-page-footer {
  display: flex;
  flex-direction: row;
  align-items: center;
  gap: 20rpx;
  padding: 20rpx 24rpx;
  border-top: var(--feige-divider-width) solid var(--feige-divider-color);
}
.lowcode-page-footer--safe {
  padding-bottom: calc(20rpx + env(safe-area-inset-bottom));
}
.lowcode-page-footer__button {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 8rpx;
  height: 80rpx;
  padding: 0 40rpx;
  border-radius: var(--feige-radius-full);
  font-size: calc(28rpx * var(--feige-font-scale, 1));
  font-weight: 600;
  line-height: 1;
}
.lowcode-page-footer__button--grow {
  flex: 1;
}
.lowcode-page-footer__button--primary {
  background: var(--feige-cta);
  color: var(--feige-on-cta);
}
.lowcode-page-footer__button--secondary {
  background: var(--feige-surface-muted);
  color: var(--feige-text-secondary);
}
.lowcode-page-footer__button--hover { opacity: 0.85; }
.lowcode-page-footer__icon {
  font-size: calc(28rpx * var(--feige-font-scale, 1));
}
</style>
