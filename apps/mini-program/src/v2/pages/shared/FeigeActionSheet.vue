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
  /* 逐项滑入：面板入场后菜单项自下而上级联浮现（延迟由内联 animationDelay 控制）。
     注意基础态不能写 opacity:0——backwards 只覆盖"延迟期间"，动画播完会落回基础态，
     基础态透明=整盘菜单播完即隐（2026-11-01 实测：菜单弹出后文字集体消失，条目仍可点）。
     from 里也不写 opacity：动画在当前环境下会被整体冻结（currentTime 停在 0），
     from 的 opacity:0 就会让整个菜单（或后几项）保持不可见。位移冻结只偏 28rpx。 */
  animation: feige-action-in 240ms cubic-bezier(0.32, 0.72, 0, 1) backwards;
  transition: background 120ms ease;
  &:active { background: var(--feige-surface-muted); }
}
@keyframes feige-action-in {
  from { transform: translateY(28rpx); }
  to { transform: translateY(0); }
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
