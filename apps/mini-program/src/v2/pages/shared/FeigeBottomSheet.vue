<template>
  <view
    v-if="rendered"
    class="feige-sheet-mask"
    :class="{ 'feige-sheet-mask--closing': closing }"
    @tap="close"
    @touchmove.stop.prevent
  >
    <view
      class="feige-sheet"
      :class="{ 'feige-sheet--raised': raised, 'feige-sheet--closing': closing }"
      role="dialog"
      aria-modal="true"
      :aria-label="title || undefined"
      @tap.stop
    >
      <view class="feige-sheet__grip" />
      <view v-if="title || showClose" class="feige-sheet__head">
        <text
          v-if="title"
          class="feige-sheet__title"
          :class="{ 'feige-sheet__title--left': titleAlign === 'left' }"
        >{{ title }}</text>
        <view v-if="showClose" class="feige-sheet__close" @tap.stop="close">
          <text class="feige-sheet__close-x">✕</text>
        </view>
      </view>
      <slot />
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * Threads 式底部滑出面板（通用壳）：统一动画体系。
 * 打开：遮罩淡入 200ms + 面板自底部 translateY(100%)→0，300ms，cubic-bezier(0.32,0.72,0,1)（末段减速回弹）。
 * 关闭：面板反向滑出 200ms（稍快），遮罩同步淡出；点遮罩/✕ 关闭。
 * 所有移动端弹层的统一容器；内容用默认插槽自由组合；纯动作列表请用 FeigeActionSheet（内部即本壳）。
 *
 * 实现要点：v-if 只会"挂载即播放入场"，无法播退出。这里用 rendered/closing 双状态：
 * visible→false 时先打 closing 类播放退出动画，200ms 后再卸载 DOM。
 * 初始 rendered=props.visible，保证 visible=false 首屏不渲染遮罩（与既有挂载断言一致）。
 * raised：H5 端面板内含底部操作钮时抬高避让全局底栏（publish 定时抽屉场景）。
 * 滚动穿透双端修复：weapp 靠 mask 的 catchtouchmove（面板内 scroll-view 不受影响）；
 * H5 靠弹层期间锁定 body 滚动（计数式加锁，关闭/卸载恢复，多弹层叠加不提前解锁）。
 */
import { nextTick, onUnmounted, ref, watch } from 'vue'

const props = withDefaults(
  defineProps<{
    visible: boolean
    title?: string
    raised?: boolean
    /** 右上角关闭按钮（✕），默认关闭以保持既有外观 */
    showClose?: boolean
    /** 标题对齐：默认居中，'left' 左对齐 */
    titleAlign?: 'center' | 'left'
  }>(),
  { showClose: false, titleAlign: 'center' },
)
const emit = defineEmits<{ close: [] }>()

const CLOSE_MS = 200

const rendered = ref(props.visible)
const closing = ref(false)
let closeTimer: ReturnType<typeof setTimeout> | null = null

let h5LockCount = 0
/** 加锁前的 body.overflow 原值：解锁时还原而不是清空，避免踩掉其他库设置的滚动策略。 */
let h5PrevOverflow = ''

function lockH5Scroll(): void {
  if (process.env.TARO_ENV !== 'h5') return
  h5LockCount += 1
  if (h5LockCount === 1 && typeof document !== 'undefined' && document.body) {
    h5PrevOverflow = document.body.style.overflow
    document.body.style.overflow = 'hidden'
  }
}

function unlockH5Scroll(): void {
  if (process.env.TARO_ENV !== 'h5') return
  h5LockCount = Math.max(0, h5LockCount - 1)
  if (h5LockCount === 0 && typeof document !== 'undefined' && document.body) {
    document.body.style.overflow = h5PrevOverflow
    h5PrevOverflow = ''
  }
}

/** H5 键盘可达性：Esc 关闭。小程序无键盘事件，guard 掉。 */
function onH5Keydown(event: KeyboardEvent): void {
  if (event.key === 'Escape') close()
}

function bindH5Escape(): void {
  if (process.env.TARO_ENV !== 'h5' || typeof document === 'undefined') return
  document.addEventListener('keydown', onH5Keydown)
}

function unbindH5Escape(): void {
  if (process.env.TARO_ENV !== 'h5' || typeof document === 'undefined') return
  document.removeEventListener('keydown', onH5Keydown)
}

watch(
  () => props.visible,
  async (nowVisible) => {
    if (nowVisible) {
      if (closeTimer !== null) { clearTimeout(closeTimer); closeTimer = null }
      closing.value = false
      rendered.value = true
      lockH5Scroll()
      bindH5Escape()
      await nextTick()
    } else {
      unlockH5Scroll()
      unbindH5Escape()
      closing.value = true
      closeTimer = setTimeout(() => {
        rendered.value = false
        closing.value = false
        closeTimer = null
      }, CLOSE_MS)
    }
  },
)

onUnmounted(() => {
  if (closeTimer !== null) { clearTimeout(closeTimer); closeTimer = null }
  unbindH5Escape()
  unlockH5Scroll()
})

function close(): void {
  emit('close')
}
</script>

<style lang="scss">
/* 遮罩：rgba(0,0,0,0.5) 半透明黑（小程序无 backdrop-filter，直接用纯色），淡入淡出 200ms */
.feige-sheet-mask {
  position: fixed;
  inset: 0;
  background: rgba(0, 0, 0, 0.5);
  /* 高于 H5 全局底栏（--feige-z-nav, 1200）：弹层打开时底栏一并压暗，不被浮在其上。
     层级统一走令牌，禁止再写裸数字。 */
  z-index: var(--feige-z-sheet-mask);
  display: flex;
  align-items: flex-end;
  justify-content: center;
  opacity: 0;
  animation: feige-mask-in 200ms ease-out forwards;
}
.feige-sheet-mask--closing {
  animation: feige-mask-out 200ms ease-in forwards;
}
@keyframes feige-mask-in {
  from { opacity: 0; }
  to { opacity: 1; }
}
@keyframes feige-mask-out {
  from { opacity: 1; }
  to { opacity: 0; }
}

/* 面板：顶部左右圆角 28rpx，底部 0；自底部滑入，末段减速（cubic-bezier 自带轻微回弹感） */
.feige-sheet {
  width: 100%;
  background: var(--feige-bg);
  border-radius: var(--feige-radius-lg) var(--feige-radius-lg) 0 0;
  padding: 16rpx 24rpx calc(20rpx + env(safe-area-inset-bottom));
  display: flex;
  flex-direction: column;
  transform: translateY(100%);
  animation: feige-sheet-rise 300ms cubic-bezier(0.32, 0.72, 0, 1) forwards;
  /* raised：H5 全局底栏（#h5-bottomnav）覆盖面板底部，内含底部操作钮的面板需抬高避让 */
  &--raised { padding-bottom: calc(20rpx + 130rpx + env(safe-area-inset-bottom)); }
  &--closing {
    animation: feige-sheet-drop 200ms cubic-bezier(0.32, 0.72, 0, 1) forwards;
  }
}
@keyframes feige-sheet-rise {
  from { transform: translateY(100%); }
  to { transform: translateY(0); }
}
@keyframes feige-sheet-drop {
  from { transform: translateY(0); }
  to { transform: translateY(100%); }
}

.feige-sheet__grip { align-self: center; width: 72rpx; height: 8rpx; border-radius: var(--feige-radius-xs); background: var(--feige-border-strong); margin-bottom: 12rpx; }

.feige-sheet__head {
  position: relative;
  display: flex;
  align-items: center;
  justify-content: center;
  min-height: 48rpx;
  margin-bottom: 8rpx;
}
.feige-sheet__title {
  font-size: calc(28rpx * var(--feige-font-scale, 1));
  font-weight: 700;
  color: var(--feige-text);
  text-align: center;
}
.feige-sheet__title--left { align-self: flex-start; text-align: left; }
.feige-sheet__close {
  position: absolute;
  /* 热区 88rpx（44px）：原 56rpx 只有 28px，是全站图标按钮的普遍尺寸，
     手指点关闭经常点空。视觉上 ✕ 不放大，只把命中的圆撑开，
     并右移 16rpx 让 ✕ 的视觉中心仍与旧的 56rpx 圆重合。 */
  right: -16rpx;
  top: 50%;
  transform: translateY(-50%);
  width: 88rpx;
  height: 88rpx;
  display: flex;
  align-items: center;
  justify-content: center;
  border-radius: 50%;
  transition: background 120ms ease, transform 120ms ease;
  &:active { background: var(--feige-surface-muted); transform: translateY(-50%) scale(0.9); }
}
.feige-sheet__close-x { font-size: calc(32rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1; }
</style>
