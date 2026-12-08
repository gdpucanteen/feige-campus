<template>
  <FeigeBottomSheet :visible="visible" @close="close">
    <view
      v-for="(action, index) in actions"
      :key="action.key"
      class="feige-sheet__item"
      :class="{ 'feige-sheet__item--danger': action.danger }"
      :style="{ animationDelay: `${Math.min(index, MAX_STAGGER_INDEX) * (stagger ?? 50)}ms` }"
      @tap="pick(action)"
    >
      <view v-if="action.icon" class="feige-i feige-sheet__icon" :class="action.icon" />
      <text class="feige-sheet__label">{{ action.label }}</text>
    </view>
    <view class="feige-sheet__cancel" @tap="close"><text>{{ t('mini.common.cancel') }}</text></view>
  </FeigeBottomSheet>
</template>

<script setup lang="ts">
/**
 * Threads 式底部动作抽屉：动作由调用方声明（key/label/icon/danger），
 * 选中后 emit('select', key) 并自动关闭。容器复用 FeigeBottomSheet。
 * 菜单项在面板滑入基础上自下而上依次浮现（默认每项 50ms、最多 7 档，见 MAX_STAGGER_INDEX）；
 * 取消栏与菜单项之间留白分隔，danger 项红色高亮。
 */
import FeigeBottomSheet from './FeigeBottomSheet.vue'
import { useMiniI18n } from '../../i18n'

const { t } = useMiniI18n()

export interface SheetAction {
  key: string
  label: string
  icon?: string
  danger?: boolean
}

defineProps<{ visible: boolean; actions: SheetAction[]; stagger?: number }>()
const emit = defineEmits<{ select: [key: string]; close: [] }>()

/**
 * 级联延迟上限：12 项菜单按 index*50ms 排会拖到 550ms 才全部可点（2026-11-07 审查 P1-性能）。
 * 只让前 7 项有呼吸差，之后同批出现——既保留自下而上的手感，又把最坏等待压到 300ms。
 * 管理面板这类"要快"的场景传 stagger=0，零级联直出。
 */
const MAX_STAGGER_INDEX = 6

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
  border-radius: var(--feige-radius-sm);
  /* 逐项浮现：延迟由内联 animationDelay 控制（前 7 项 0/50/…/300ms）。
     只做透明度、不做位移：本仓库实测过"动画整体被冻结在 currentTime=0"的环境，
     from 里的 translateY(28rpx) 会永远留在原地——最后一项被顶到取消键上，
     看起来就是"最底下那项点不进去"（28rpx≈14px 正好压住分割线）。改为 0.75→1 淡入，
     冻结时只是略淡，位置与命中区完全不动。
     基础态不能写 opacity:0——动画播完会落回基础态，整盘菜单播完即隐。 */
  animation: feige-action-in 240ms cubic-bezier(0.32, 0.72, 0, 1) backwards;
  transition: background 120ms ease;
  &:active { background: var(--feige-surface-muted); }
}
@keyframes feige-action-in {
  from { opacity: 0.75; }
  to { opacity: 1; }
}
.feige-sheet__label { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text); }
.feige-sheet__item--danger .feige-sheet__label { color: var(--feige-danger-text); }
.feige-sheet__icon { width: 36rpx; height: 36rpx; }
.feige-sheet__cancel {
  margin-top: 24rpx;
  padding: 26rpx;
  border-top: var(--feige-divider-width) solid var(--feige-divider-color);
  text-align: center;
  transition: background 120ms ease, border-radius 120ms ease;
  border-radius: var(--feige-radius-sm);
  &:active { background: var(--feige-surface-muted); }
  text { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text-secondary); }
}
</style>
