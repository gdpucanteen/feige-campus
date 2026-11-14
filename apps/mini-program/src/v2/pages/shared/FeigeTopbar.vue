/**
 * 公共页头（标题 / 返回 / 右侧动作）——「每个页面一套页头」的唯一实现。
 *
 * 背景：my-posts / errand-order / secondhand-order 各自手写了一份 topbar，
 * 与 H5 全局返回栏叠成上下两行标题；页内返回键在 H5 又是 `Taro.navigateBack()`，
 * 对 hash 直跳进入的页面不生效也不进 catch（点了没反应）。
 *
 * 这里把三件事收成一处：
 * 1) 视觉口径：88rpx 高 / 标题 32rpx 700 居中 / 返回热区 64×64 / 左右等宽占位；
 * 2) 返回行为：H5 走外壳维护的 routeStack（`window.__feigeBack`），栈空回 `#/home`；
 *    weapp 走 `Taro.navigateBack()`，失败回退到指定页；
 * 3) 右侧动作：默认空占位保持标题居中，页面可用 `right` 插槽放按钮。
 */
<template>
  <view class="feige-topbar" :class="{ 'feige-topbar--sticky': sticky, 'feige-topbar--inset': inset }">
    <view
      v-if="showBack"
      class="feige-topbar__back feige-press"
      hover-class="none"
      :aria-label="backLabel || title"
      @tap="handleBack"
    >
      <view class="feige-i feige-i-chevron-back feige-topbar__back-icon" />
    </view>
    <view v-else class="feige-topbar__side" />
    <text class="feige-topbar__title">{{ title }}</text>
    <view class="feige-topbar__side">
      <slot name="right" />
    </view>
  </view>
</template>

<script setup lang="ts">
import Taro from '@tarojs/taro'

const props = withDefaults(
  defineProps<{
    title: string
    showBack?: boolean
    backLabel?: string
    /** 返回失败（栈里没有上一页）时的回退页；默认回「我的」 */
    fallback?: string
    /** 滚动时吸顶（长列表页用；默认开，与改造前各页 `position: sticky` 行为一致） */
    sticky?: boolean
    /** 左右内缩 28rpx：给"根容器没有左右 padding"的页面用，保证页头文字不贴边 */
    inset?: boolean
  }>(),
  { showBack: true, backLabel: '', fallback: '/v2/pages/profile/index', sticky: true, inset: false },
)

const emit = defineEmits<{ (e: 'back'): void }>()

/**
 * 返回：H5 优先交给外壳（它维护 routeStack，栈空时回 #/home，不会把用户困在页内）；
 * weapp 无全局 DOM，走原生栈，失败再回退 fallback。
 */
function handleBack(): void {
  emit('back')
  if (process.env.TARO_ENV === 'h5') {
    const shellBack = (globalThis as { __feigeBack?: () => void }).__feigeBack
    if (typeof shellBack === 'function') {
      shellBack()
      return
    }
  }
  const task = Taro.navigateBack()
  void Promise.resolve(task).catch(() => {
    /* 个别宿主 / 单测桩里 Taro.switchTab 返回 undefined（无 Promise），
       直接 .catch 会抛 TypeError，这里统一包一层 Promise.resolve。 */
    void Promise.resolve(Taro.switchTab({ url: props.fallback })).catch(() => {
      void Promise.resolve(Taro.redirectTo({ url: props.fallback })).catch(() => undefined)
    })
  })
}
</script>

<style lang="scss">
.feige-topbar {
  display: flex;
  align-items: center;
  height: 88rpx;
  gap: 16rpx;
  /* 吸顶：长列表滚动时标题/返回不跟着滚走；底色取页面底色，避免滚动穿透 */
  &--sticky {
    position: sticky;
    top: 0;
    z-index: 20;
    background: var(--feige-bg);
    padding-top: env(safe-area-inset-top, 0px);
    box-sizing: content-box;
    /* 与 H5 全局返回栏（#h5-page-chrome）同皮肤：底部 1PX 分隔线，滚动时标题与内容有分界 */
    border-bottom: 1PX solid var(--feige-border);
    /* 分隔线通栏：页内页头通常落在页面左右留白里（390 下宽 361），直接画 border 会在右侧
       留一道 29px 的断口，和通栏页头（topics / topic-feed / browse-history）看起来不是一套。
       用等量负外边距把盒子撑出留白、再用等量内边距把内容推回原位——文字与返回键坐标不变。 */
    margin-left: calc(-1 * min(28rpx, 26PX));
    margin-right: calc(-1 * min(28rpx, 26PX));
    padding-left: min(28rpx, 26PX);
    padding-right: min(28rpx, 26PX);
  }
  /* 根容器无左右 padding 的页面（topics / topic-feed）：页头自己留 28rpx，文字不贴边 */
  &--inset {
    padding-left: 28rpx;
    padding-right: 28rpx;
    /* 这两页页头本来就通栏（390），再撑出去就会溢出，把通栏负边距收回来 */
    margin-left: 0;
    margin-right: 0;
  }

  &__back {
    /* 热区：高度吃满 88rpx 行高，宽度 88rpx（≈45.8px×45.8px），对齐 iOS 44pt 最小可点尺寸；
       此前 72rpx（≈37.5px）宽，是页头里最容易点空的一个元素。 */
    width: 88rpx;
    height: 88rpx;
    display: flex;
    align-items: center;
    justify-content: center;
    flex-shrink: 0;
    /* 与 H5 全局返回栏（#h5-page-chrome-back）同一套交互反馈：
       鼠标端 hover 铺一层 surface-muted，键盘 focus-visible 给实心描边。
       weapp 端 :hover 不触发，等于无影响。 */
    @media (hover: hover) {
      &:hover {
        background: var(--feige-surface-muted);
      }
    }
    &:focus-visible {
      outline: 2PX solid var(--feige-text);
      outline-offset: -2PX;
    }
  }
  &__back-icon {
    width: 36rpx;
    height: 36rpx;
    /* 图标集里只有右向 chevron（列表项用），返回键镜像成左向，与 H5 返回栏的 ‹ 同向；
       颜色走 chevron-back 档（#767676），与全局返回栏同一档，白底 4.58 / 暗底 4.24 都过 3:1 */
    transform: rotate(180deg);
  }
  /* 无返回键时左侧同样保底 88rpx，标题才真居中；右侧有动作时按内容宽度展开 */
  &__side {
    min-width: 88rpx;
    flex-shrink: 0;
    display: flex;
    align-items: center;
    justify-content: flex-end;
  }
  &__title {
    flex: 1;
    min-width: 0;
    text-align: center;
    font-size: calc(32rpx * var(--feige-font-scale, 1));
    font-weight: 700;
    color: var(--feige-text);
    overflow: hidden;
    white-space: nowrap;
    text-overflow: ellipsis;
  }
}
</style>
