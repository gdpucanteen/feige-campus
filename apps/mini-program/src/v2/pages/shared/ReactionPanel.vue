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
  kinds?: ReadonlyArray<{ kind: ReactionKind; emoji: string }>
}>(), { kinds: () => REACTIONS })

const emit = defineEmits<{ pick: [kind: ReactionKind]; close: [] }>()
</script>

<style lang="scss">
/* 遮罩淡入 200ms */
.v2-reaction-panel__mask {
  position: fixed;
  top: 0; right: 0; bottom: 0; left: 0;
  background: rgba(0, 0, 0, 0.25);
  /* 必须高于 H5 底栏（--feige-z-nav, 1200）：此前同为 1200，底栏在 DOM 里更晚插入
     就会盖住遮罩，点底栏直接跳页而不是先关面板。 */
  z-index: var(--feige-z-floating);
  /* 静态 1、动画只负责淡入：动画停摆时遮罩仍可见（否则会变成一层看不见却点得动的死区） */
  opacity: 1;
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
  /* 只做位移不做透明度：动画被冻结时 from 的 opacity:0 会让整块表情面板隐形 */
  from { transform: translateX(-50%) translateY(24rpx); }
  to { transform: translateX(-50%) translateY(0); }
}
.v2-reaction-panel__item {
  position: relative;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 4rpx;
  /* 76rpx=38px，低于 44px 触控基线；弹层本身是横条，加宽不会挤到内容（6 颗 88rpx + 间距 ≈ 323px < 375px 视口） */
  width: 88rpx;
  height: 88rpx;
  padding: 0;
  background: transparent;
  border-radius: 50%;
  line-height: 1;
  /* 自中心轻微弹出：scale 0.9→1。刻意不再从 scale(0.5)+opacity(0) 起、
     也不用 backwards 填首帧——动画一旦被冻结/禁用，表情会整排"看不见但仍可点"。
     现在最坏情况只是比终态小 10%，永远看得见。 */
  animation: v2-reaction-emoji-in 280ms cubic-bezier(0.34, 1.56, 0.64, 1) forwards;
}
@keyframes v2-reaction-emoji-in {
  from { transform: scale(0.9); }
  to { transform: scale(1); }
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
