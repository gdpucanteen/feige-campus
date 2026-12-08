<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-topics feige-page">
    <!-- ══════ 顶部壳（低代码可配区） start ══════ -->
    <FeigeTopbar inset :title="t('mini.topics.title')" fallback="/v2/pages/feed/index" />
    <!-- 顶部运营位槽 topics-slot：未发布时为空，标题栏与话题列表保持原生。 -->
    <LowcodeShell page-key="topics-slot" />
    <!-- ══════ 顶部壳 end ══════ -->

    <!-- ══════ 业务芯（硬编码） start ══════ -->
    <FeigeSkeleton v-if="state === 'loading'" />
    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="load" />
    <FeigeEmpty
      v-else-if="state === 'empty'"
      icon="feige-i-comment-gray"
      :title="t('mini.topics.emptyTitle')"
      :copy="t('mini.topics.emptyCopy')"
    />
    <view v-else class="v2-topics__list">
      <view v-for="topic in items" :key="topic.id" class="v2-topics__row feige-press" @tap="openTopic(topic)">
        <view class="v2-topics__hash"><text>#</text></view>
        <view class="v2-topics__row-main">
          <text class="v2-topics__name">{{ topic.name }}</text>
          <!-- contentCount 缺席守卫（F3-P3-003）：契约必填，但畸形响应/旧服务端缺席时不渲染裸 undefined -->
          <text class="v2-topics__count">{{ topic.contentCount ?? 0 }} {{ t('mini.tpl.items') }}</text>
        </view>
        <view class="feige-i feige-i-chevron-gray v2-topics__chevron" />
      </view>
      <view v-if="loadingMore" class="feige-more">{{ t('mini.common.loadingMore') }}</view>
      <view v-else-if="moreError" class="feige-more feige-more--error" @tap="loadMore">{{ moreError }} {{ t('mini.tpl.tap-to-retry') }}</view>
      <view v-else-if="!exhausted" class="feige-more" @tap="loadMore">{{ t('mini.common.loadMore') }}</view>
      <view v-else class="feige-more feige-more--end">{{ t('mini.common.exhausted') }}</view>
    </view>
    <!-- ══════ 业务芯 end ══════ -->
    <!-- 底部第二运营位（topics-bottom-slot）：独立发布，未发布为空 -->
    <LowcodeShell page-key="topics-bottom-slot" />
  </view>
</template>

<script setup lang="ts">
import { useMiniI18n } from '../../i18n'
import { useFontScale } from '../../shared/theme'
import LowcodeShell from '../../lowcode/render/LowcodeShell.vue'

/**
 * V2 话题广场（Threads 式 #话题 行列表）。
 * 只读浏览：话题由管理侧维护，本页没有创建/关注动作；contentCount 是展示计数。
 * 计数为 0 的话题照常展示（新话题需要入口）。
 */
import { onMounted, ref } from 'vue'
import Taro, { usePullDownRefresh, useReachBottom } from '@tarojs/taro'
import { topicsPager, type TopicSummary } from '../../services/api/content'
import type { CursorPager } from '../../services/api/client'
import { errorTextOf, describePageError, type PageErrorKind, type PagePhase } from '../shared/page-utils'
import FeigeErrorPhase from '../shared/FeigeErrorPhase.vue'
import FeigeEmpty from '../shared/FeigeEmpty.vue'
import FeigeSkeleton from '../shared/FeigeSkeleton.vue'
import FeigeTopbar from '../shared/FeigeTopbar.vue'

const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { t } = useMiniI18n()
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()
const state = ref<PagePhase>('loading'); const errorText = ref(''); const errorKind = ref<PageErrorKind>('error')
const items = ref<TopicSummary[]>([]); const loadingMore = ref(false); const moreError = ref(''); const exhausted = ref(false)
let pager: CursorPager<TopicSummary> | null = null
let loadGeneration = 0

async function load(options?: { fresh?: boolean }) {
  const generation = ++loadGeneration
  state.value = 'loading'; moreError.value = ''; exhausted.value = false
  // fresh：下拉刷新要真回源，不能被翻页器首页的 5 秒读缓存吞掉（论坛 P2-8）。
  pager = topicsPager({ limit: 20 }, options?.fresh ? { skipCache: true } : undefined)
  try {
    const page = await pager.next()
    if (generation !== loadGeneration) return
    items.value = page?.items ?? []
    exhausted.value = !page?.hasMore
    state.value = items.value.length === 0 ? 'empty' : 'success'
  } catch (error) {
    if (generation !== loadGeneration) return
    const info = describePageError(error)
    errorText.value = info.text; errorKind.value = info.kind
    state.value = 'error'
  }
}

async function loadMore() {
  if (!pager || loadingMore.value || exhausted.value || state.value !== 'success') return
  const generation = loadGeneration
  loadingMore.value = true; moreError.value = ''
  try {
    const page = await pager.next()
    if (generation !== loadGeneration || !page) return
    items.value = [...items.value, ...page.items]
    exhausted.value = !page.hasMore
  } catch (error) {
    if (generation === loadGeneration) moreError.value = errorTextOf(error, t('mini.common.loadMoreFailed'))
  } finally {
    loadingMore.value = false
  }
}

function openTopic(topic: TopicSummary) {
  Taro.navigateTo({ url: `/v2/pages/topic-feed/index?id=${topic.id}&name=${encodeURIComponent(topic.name)}` })
}

usePullDownRefresh(async () => {
  await load({ fresh: true })
  Taro.stopPullDownRefresh()
})
useReachBottom(() => { loadMore() })
onMounted(() => { load() })
</script>

<style lang="scss">

.v2-topics {
  padding-bottom: calc(env(safe-area-inset-bottom, 0PX) + 60rpx);
}

/* 顶栏改走公共 FeigeTopbar（页头样式见 pages/shared/FeigeTopbar.vue） */

.v2-topics__empty-glyph { width: 72rpx; height: 72rpx; }

.v2-topics__list { padding: 12rpx 28rpx; }

.v2-topics__row {
  display: flex; align-items: center; gap: 24rpx;
  padding: 28rpx 8rpx; border-bottom: var(--feige-divider-width) solid var(--feige-divider-color);
}

.v2-topics__hash {
  display: flex; align-items: center; justify-content: center;
  width: 72rpx; height: 72rpx; border-radius: 50%;
  background: var(--feige-surface-muted); color: var(--feige-text-secondary);
  font-size: calc(40rpx * var(--feige-font-scale, 1)); font-weight: 700;
}

.v2-topics__row-main { display: flex; flex-direction: column; gap: 4rpx; flex: 1; min-width: 0; }
.v2-topics__name { font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.v2-topics__count { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }

.v2-topics__chevron { width: 32rpx; height: 32rpx; opacity: 0.5; }
</style>
