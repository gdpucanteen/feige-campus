<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-topics feige-page">
    <!-- ══════ 顶部壳（低代码可配区） start ══════ -->
    <view class="v2-topics__topbar">
      <view class="v2-topics__back feige-press" @tap="goBack"><view class="feige-i feige-i-chevron-gray v2-topics__back-icon" /></view>
      <text class="v2-topics__title">{{ t('mini.topics.title') }}</text>
    </view>
    <!-- ══════ 顶部壳 end ══════ -->

    <!-- ══════ 业务芯（硬编码） start ══════ -->
    <view v-if="state === 'loading'" class="feige-phase"><view class="feige-spinner" /><text>{{ t('mini.topics.loading') }}</text></view>
    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="load" />
    <view v-else-if="state === 'empty'" class="feige-phase">
      <view class="feige-empty__icon"><view class="feige-i feige-i-comment-gray v2-topics__empty-glyph" /></view>
      <text class="feige-empty__title">{{ t('mini.topics.emptyTitle') }}</text>
      <text class="feige-empty__copy">{{ t('mini.topics.emptyCopy') }}</text>
    </view>
    <view v-else class="v2-topics__list">
      <view v-for="topic in items" :key="topic.id" class="v2-topics__row feige-press" @tap="openTopic(topic)">
        <view class="v2-topics__hash"><text>#</text></view>
        <view class="v2-topics__row-main">
          <text class="v2-topics__name">{{ topic.name }}</text>
          <text class="v2-topics__count">{{ topic.contentCount }} {{ t('mini.tpl.items') }}</text>
        </view>
        <view class="feige-i feige-i-chevron-gray v2-topics__chevron" />
      </view>
      <view v-if="loadingMore" class="feige-more">{{ t('mini.common.loadingMore') }}</view>
      <view v-else-if="moreError" class="feige-more feige-more--error" @tap="loadMore">{{ moreError }} {{ t('mini.tpl.tap-to-retry') }}</view>
      <view v-else-if="!exhausted" class="feige-more" @tap="loadMore">{{ t('mini.common.loadMore') }}</view>
      <view v-else class="feige-more feige-more--end">{{ t('mini.common.exhausted') }}</view>
    </view>
    <!-- ══════ 业务芯 end ══════ -->
  </view>
</template>

<script setup lang="ts">
import { useMiniI18n } from '../../i18n'
import { useFontScale } from '../../shared/theme'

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
    errorText.value = errorTextOf(error); errorKind.value = describePageError(error).kind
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

function goBack() {
  Taro.navigateBack().catch(() => Taro.switchTab({ url: '/v2/pages/feed/index' }))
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
  padding-bottom: calc(env(safe-area-inset-bottom, 0px) + 60rpx);
}

.v2-topics__topbar {
  position: sticky; top: 0; z-index: 20;
  display: flex; align-items: center; gap: 20rpx;
  padding: calc(env(safe-area-inset-top, 0px) + 20rpx) 28rpx 20rpx;
  background: var(--feige-bg); border-bottom: 1rpx solid var(--feige-hairline);
}

.v2-topics__back { display: flex; padding: 8rpx; }
/* chevron 基础字形朝右（❯）：返回键转 180° 成 ‹ */
.v2-topics__back-icon { width: 40rpx; height: 40rpx; transform: rotate(180deg); }
.v2-topics__title { font-size: calc(36rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }

.v2-topics__empty-glyph { width: 72rpx; height: 72rpx; }

.v2-topics__list { padding: 12rpx 28rpx; }

.v2-topics__row {
  display: flex; align-items: center; gap: 24rpx;
  padding: 28rpx 8rpx; border-bottom: 1rpx solid var(--feige-hairline);
}

.v2-topics__hash {
  display: flex; align-items: center; justify-content: center;
  width: 72rpx; height: 72rpx; border-radius: 50%;
  background: var(--feige-surface-muted); color: var(--feige-text-secondary);
  font-size: calc(40rpx * var(--feige-font-scale, 1)); font-weight: 700;
}

.v2-topics__row-main { display: flex; flex-direction: column; gap: 4rpx; flex: 1; min-width: 0; }
.v2-topics__name { font-size: calc(30rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.v2-topics__count { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }

.v2-topics__chevron { width: 32rpx; height: 32rpx; opacity: 0.5; }
</style>
