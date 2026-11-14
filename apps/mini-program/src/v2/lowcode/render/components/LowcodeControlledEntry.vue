<template>
  <view
    class="lowcode-controlled-entry"
    :class="`lowcode-controlled-entry--${variant}`"
    @tap.stop="onPress"
  >
    <view v-if="requireVerified" class="lowcode-controlled-entry__verify">{{ t('mini.lowcode.requireVerifiedLabel') }}</view>
    <text v-if="hint" class="lowcode-controlled-entry__hint">{{ hint }}</text>
    <text class="lowcode-controlled-entry__label">{{ label }}</text>
  </view>
</template>
<script setup lang="ts">
/**
 * 受控入口：登录/报名/购买等运营位按钮。
 * - 点击上抛 press（携带 actionKey），由分发器决定动作：
 *   事件系统 events(tap) 的 actionId 优先，否则回退组件 actionKey 预设动作。
 * - requireVerified 显示实名校验角标（运营位需实名才可参与时的可见提示）。
 */
import { useMiniI18n } from '../../../i18n'

const { t } = useMiniI18n()

const props = withDefaults(
  defineProps<{
    variant: 'login' | 'signup' | 'purchase'
    label: string
    hint?: string
    /** 组件预设动作 key（页面动作表存在对应 id 时点击执行）。 */
    actionKey?: string
    /** 实名校验角标。 */
    requireVerified?: boolean
  }>(),
  { hint: '', actionKey: undefined, requireVerified: false },
)

const emit = defineEmits<{
  (e: 'press', actionKey: string | undefined): void
}>()

function onPress(): void {
  emit('press', props.actionKey)
}
</script>
<style>
.lowcode-controlled-entry { position: relative; display: flex; flex-direction: column; gap: 8rpx; align-items: center; justify-content: center; min-height: 72rpx; padding: 16rpx 24rpx; border-radius: var(--feige-radius-md); background: var(--feige-cta); color: var(--feige-on-cta); text-align: center; }
.lowcode-controlled-entry--login { background: var(--feige-surface-muted); color: var(--feige-text-secondary); }
.lowcode-controlled-entry--purchase { background: var(--feige-cta); color: var(--feige-on-cta); }
.lowcode-controlled-entry__verify { position: absolute; top: -10rpx; right: -6rpx; padding: 2rpx 10rpx; border-radius: var(--feige-radius-sm); background: var(--feige-warning-bg); color: var(--feige-warning); font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600; }
.lowcode-controlled-entry__hint { font-size: calc(24rpx * var(--feige-font-scale, 1)); opacity: .82; }
.lowcode-controlled-entry__label { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700; }
</style>
