<template>
  <view class="feige-post-card" :class="`feige-post-card--${shape}`" @tap="emit('open')">
    <!-- 页面自拼的作者/板块 meta 行（头像+昵称+认证+匿名+时间，或板块名+@handle） -->
    <slot name="head" />
    <!-- 内容状态标签（F3 §5.1 第 8 条）：非 PUBLISHED 只对作者/审核视角可见，
         判定与文案取 shared/content-status 唯一出口，与 feed 卡片同一枚工具 -->
    <text v-if="stateTagVisible" class="feige-post-card__state-tag">{{ stateTagLabel }}</text>
    <text v-if="titleVisible" class="feige-post-card__title">
      <template v-if="titleSegments">
        <text v-for="(seg, i) in titleSegments" :key="i" :class="{ 'feige-post-card__hit': seg.hit }">{{ seg.text }}</text>
      </template>
      <template v-else>{{ item.title }}</template>
    </text>
    <text v-if="bodyVisible" class="feige-post-card__body" :class="`feige-post-card__body--clamp-${bodyClampOf}`">
      <template v-if="bodySegments">
        <text v-for="(seg, i) in bodySegments" :key="i" :class="{ 'feige-post-card__hit': seg.hit }">{{ seg.text }}</text>
      </template>
      <template v-else>{{ bodyText }}</template>
    </text>
    <!-- 访问策略受限（accessGranted=false）：正文已替换为认证引导，封面图一并不渲染，避免图照看（topic-feed 同口径） -->
    <FeigeImage v-if="coverVisible" class="feige-post-card__cover" :src="coverSrc" mode="aspectFill" />
    <view v-if="showTopics && topicCount > 0" class="feige-post-card__topics" @tap.stop>
      <text
        v-for="topic in item.topics"
        :key="topic.id"
        class="feige-post-card__topics-chip"
        @tap.stop="emit('topicTap', topic)"
      ># {{ topic.name }}</text>
    </view>
    <!-- 页面自拼的互动行/统计行 -->
    <slot name="foot" />
  </view>
</template>

<script setup lang="ts">
/**
 * 帖子简卡（2026-11-15 帖子卡抽取批次）：topic-feed / search 内容域 / board / user-profile
 * 四页此前各写一遍同一张 Content 简卡（作者行/标题/正文/封面/状态 pill/话题 chips），
 * 本组件收口重复度最高的标题/正文/封面/状态/话题五块；作者行与互动行是各页自己的
 * 版式（#head/#foot 插槽），feed 的富卡（双击点赞/媒体轮播/乐观互动）不在此列。
 *
 * <p>正文口径（四页原判定同款，topic-feed L165-169 与 search L402-405 的同款判定）：
 * `accessGranted === false`（prop 或 item 字段任一为 false）→ {@link studentVerifyGuideText}；
 * 否则 `excerpt || body`。受限时封面一并隐藏，避免图照看。
 * 状态标签判定取 shared/content-status 的 isPublicContentState/contentStateLabel 唯一出口。
 *
 * <p>关于 `topicTap`：锁定 API 只约定 `open` 一个事件，但 search 的结果卡话题 chips
 * 现状可点进话题流（结果卡 chips tap → openTopic）——"页面行为不变"要求保留它，
 * 故补这个可选事件：未监听的用法里 chips 行整体 @tap.stop，不会误开详情卡。
 */
import { computed } from 'vue'
import type { Content } from '../../services/api/content'
// 认证引导文案唯一出口（语言包 mini.shared.studentVerifyGuide，字面量不在组件里）
import { studentVerifyGuideText } from './page-utils'
import { contentStateLabel, isPublicContentState } from './content-status'
import FeigeImage from './FeigeImage.vue'

type HighlightSegment = { text: string; hit?: boolean }

const props = withDefaults(defineProps<{
  /** 契约 Content（与四页同款导入出口 services/api/content） */
  item: Content
  /** 页面批量换链后的封面直链；组件不做换链，不退化成逐条请求 */
  coverSrc?: string | null
  /** 是否渲染封面（默认 false；topic-feed / user-profile 不出封面） */
  showCover?: boolean
  /** 正文高亮段（search）；null 时用 item.excerpt || item.body */
  bodySegments?: HighlightSegment[] | null
  /** 标题高亮段（search）；null 时直接渲染 item.title 纯文本 */
  titleSegments?: HighlightSegment[] | null
  /** 正文行数钳制（2|3|4），默认 3 */
  bodyClamp?: number
  /** 状态 pill 开关（默认 true；board 无状态列传 false 保持原状） */
  showStateTag?: boolean
  /** 话题 chips 行开关（默认 false） */
  showTopics?: boolean
  /** flat = 平铺分隔线行（topic-feed/search 现状）；boxed = 卡盒（board 现状） */
  shape?: 'flat' | 'boxed'
  /** 访问策略：false 时正文替换为认证引导、封面不渲染（topic-feed 语义） */
  accessGranted?: boolean
}>(), {
  coverSrc: null,
  showCover: false,
  bodySegments: null,
  titleSegments: null,
  bodyClamp: 3,
  showStateTag: true,
  showTopics: false,
  shape: 'flat',
  accessGranted: true,
})

const emit = defineEmits<{
  /** 卡整体 tap：页面自行接 contentDetailPath */
  open: []
  /** 话题 chip tap（可选）：search 结果卡 chips 进话题流；行级 @tap.stop 已挡住卡片 open */
  topicTap: [topic: NonNullable<Content['topics']>[number]]
}>()

/** 受限判定：prop（页面级开关）与契约字段（服务端下发）任一为 false 即受限。 */
const restricted = computed(() => props.accessGranted === false || props.item.accessGranted === false)

// 棘轮针（consistency-ratchet）：正文回退与状态 pill 判定只允许在本组件与 feed 出现，
// 两处 computed 保留四页原字面写法（item.excerpt || item.body / !isPublicContentState(item.state)），
// 使扫描针能命中本组件的定义点本身。
const bodyFallback = computed(() => {
  const item = props.item
  return item.excerpt || item.body || ''
})

const bodyText = computed(() => (restricted.value ? studentVerifyGuideText() : bodyFallback.value))

const bodyVisible = computed(() =>
  props.bodySegments ? props.bodySegments.some((seg) => seg.text) : Boolean(bodyText.value))

const titleVisible = computed(() =>
  props.titleSegments ? props.titleSegments.some((seg) => seg.text) : Boolean(props.item.title))

const stateTagVisible = computed(() => {
  const item = props.item
  return props.showStateTag && !isPublicContentState(item.state)
})
const stateTagLabel = computed(() => contentStateLabel(props.item.state))

const coverVisible = computed(() =>
  props.showCover
  && props.accessGranted !== false
  && props.item.accessGranted !== false
  && Boolean(props.coverSrc))

const topicCount = computed(() => props.item.topics?.length ?? 0)

/** 钳制档位只认 2|3|4，域外值回落默认 3（不给未定义的 clamp 类）。 */
const bodyClampOf = computed(() => ([2, 3, 4].includes(props.bodyClamp) ? props.bodyClamp : 3))
</script>

<style lang="scss">
/* 形制口径：
   - flat（默认）：Threads 式平铺分隔线行，与 topic-feed / search 结果卡现状一致
     （border-bottom 发丝线 + padding 26rpx 4rpx）；
   - boxed：板块流卡盒（board 7.补.85 定下的口径）——surface + 1PX border-strong +
     radius-md + --feige-card-pad。页面外壳类经 class fallthrough 落在组件根上，
     页面级上下文（如 user-profile 的通栏内边距）用后代选择器覆盖。 */
.feige-post-card {
  display: flex;
  flex-direction: column;
  gap: 12rpx;

  &--flat {
    padding: 26rpx 4rpx;
    border-bottom: var(--feige-divider-width) solid var(--feige-divider-color);
  }

  &--boxed {
    gap: 10rpx;
    padding: var(--feige-card-pad);
    border: 1PX solid var(--feige-border-strong);
    border-radius: var(--feige-radius-md);
    background: var(--feige-surface);
  }

  &__title { font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }

  &__body {
    font-size: calc(28rpx * var(--feige-font-scale, 1));
    line-height: 1.55;
    color: var(--feige-text);
    /* 多行截断前必须先允许长词折行：否则长 URL / 长 token 会把行宽撑爆，
       被 overflow:hidden 硬切（且不出"…"），卡片右侧看起来像文字被裁掉。 */
    word-break: break-word;
    display: -webkit-box;
    -webkit-box-orient: vertical;
    overflow: hidden;

    &--clamp-2 { -webkit-line-clamp: 2; }
    &--clamp-3 { -webkit-line-clamp: 3; }
    &--clamp-4 { -webkit-line-clamp: 4; }
  }

  /* 封面：420rpx 定高 + radius-md，与 topic-feed 现状一致（topic-feed 420rpx 同款） */
  &__cover {
    width: 100%;
    height: 420rpx;
    border-radius: var(--feige-radius-md);
    background: var(--feige-accent-soft);
  }

  /* 状态 pill：与 feed 卡片、内容详情横幅、个人主页条目标签同色同形（shared/content-status） */
  &__state-tag {
    align-self: flex-start;
    padding: 2rpx 14rpx;
    border-radius: var(--feige-radius-full);
    background: var(--feige-surface-muted);
    color: var(--feige-text-secondary);
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    font-weight: 600;
    white-space: nowrap;
  }

  /* 话题 chips：search 结果卡 chip 形状（accent-soft 底 + 主色字），行级 tap.stop */
  &__topics { display: flex; flex-wrap: wrap; gap: 12rpx; }

  &__topics-chip {
    padding: 6rpx 18rpx;
    background: var(--feige-accent-soft);
    border: 0;
    border-radius: var(--feige-radius-full);
    color: var(--feige-primary);
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    font-weight: 600;
  }

  /* 命中高亮段（search 方向 B）：品牌主色加粗 */
  &__hit { color: var(--feige-primary); font-weight: 700; }
}
</style>
