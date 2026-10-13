<template>
  <view class="v2-follows feige-page">
    <!-- ══════ 顶部壳（低代码可配区） start ══════ -->
    <view class="v2-follows__tabs">
      <text
        class="v2-follows__tab"
        :class="{ 'v2-follows__tab--active': relation === 'FOLLOWING' }"
        @tap="switchRelation('FOLLOWING')"
      >关注</text>
      <text
        class="v2-follows__tab"
        :class="{ 'v2-follows__tab--active': relation === 'FOLLOWERS' }"
        @tap="switchRelation('FOLLOWERS')"
      >粉丝</text>
    </view>
    <!-- ══════ 顶部壳 end ══════ -->

    <!-- ══════ 业务芯（硬编码） start ══════ -->
    <view v-if="state === 'loading'" class="feige-phase"><view class="feige-spinner" /><text>加载中…</text></view>

    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="load" />

    <view v-else-if="items.length === 0" class="feige-phase">
      <view class="feige-empty__icon"><view class="feige-i feige-i-user-indigo v2-follows__empty-glyph" /></view>
      <text class="feige-empty__title">{{ relation === 'FOLLOWING' ? '还没有关注任何人' : '还没有粉丝' }}</text>
      <text class="feige-empty__copy">{{ relation === 'FOLLOWING' ? '你关注的同学会出现在这里' : '关注你的同学会出现在这里' }}</text>
    </view>

    <view v-else class="v2-follows__list">
      <view v-for="entry in items" :key="entry.userId" class="v2-follows__row feige-press" @tap="openProfile(entry.userId)">
        <view class="feige-avatar feige-avatar--md">{{ (entry.handle || '?').slice(0, 1).toUpperCase() }}</view>
        <view class="v2-follows__main">
          <view class="v2-follows__name-row">
            <text class="v2-follows__handle">{{ entry.handle }}</text>
            <view v-if="entry.verification === 'VERIFIED'" class="feige-i feige-i-verified-blue v2-follows__verified" />
          </view>
          <text class="v2-follows__meta">{{ followTimeOf(entry.followedAt) }}</text>
        </view>
        <button
          v-if="relation === 'FOLLOWING' && canUnfollow(entry.userId)"
          class="v2-follows__unfollow"
          :disabled="pendingId !== ''"
          @tap.stop="unfollow(entry)"
        >{{ pendingId === entry.userId ? '处理中…' : '已关注' }}</button>
      </view>
      <view v-if="loadingMore" class="feige-more">正在加载更多…</view>
      <view v-else-if="moreError" class="feige-more feige-more--error" @tap="loadMore">{{ moreError }} · 点击重试</view>
      <view v-else-if="hasMore" class="feige-more" @tap="loadMore">加载更多</view>
      <view v-else-if="items.length > 0" class="feige-more feige-more--end">没有更多了</view>
    </view>
    <!-- ══════ 业务芯 end ══════ -->
  </view>
</template>

<script setup lang="ts">
/**
 * V2 关注/粉丝列表（GET /api/v2/follows?relation=&userId=，游标分页）。
 * 从 user-profile 的"N 关注 / N 粉丝"行进入；列表行点头像/昵称进对方主页。
 * 取关：POST /follows {targetUserId, follow:false}——契约没有"查关系"读端点，
 * 按钮初始一律"已关注"（FOLLOWING 列表里的人必然已关注），动作结果以服务端为准。
 */
import { computed, onMounted, ref } from 'vue'
import Taro, { useReachBottom } from '@tarojs/taro'
import { listFollows, setFollow } from '../../services/api/content'
import type { components } from '@api-schema'
import { me } from '../../services/api/identity'

type Follow = components['schemas']['Follow']
import { errorTextOf, describePageError, type PageErrorKind, type PagePhase } from '../../pages/shared/page-utils'
import FeigeErrorPhase from '../../pages/shared/FeigeErrorPhase.vue'

const relation = ref<'FOLLOWING' | 'FOLLOWERS'>('FOLLOWING')
const state = ref<PagePhase>('loading')
const errorText = ref('')
const errorKind = ref<PageErrorKind>('error')
const items = ref<Follow[]>([])
const loadingMore = ref(false)
const moreError = ref('')
const hasMore = ref(false)
const pendingId = ref('')
const selfUserId = ref('')
let nextCursor: string | null = null
let loadGeneration = 0

const userId = computed(() => {
  const params = Taro.getCurrentInstance?.().router?.params as Record<string, string | undefined> | undefined
  return params?.userId ?? ''
})

/** FOLLOWING 列表只对自己的关注展示取关按钮；他人列表只读。 */
function canUnfollow(targetUserId: string): boolean {
  return Boolean(selfUserId.value) && userId.value === selfUserId.value && targetUserId !== selfUserId.value
}

/** 相对时间（Threads 口径）。 */
function followTimeOf(iso: string | undefined): string {
  if (!iso) return ''
  const then = Date.parse(iso)
  if (!Number.isFinite(then)) return ''
  const diff = Date.now() - then
  if (diff < 60_000) return '刚刚'
  if (diff < 3_600_000) return `关注于 ${Math.floor(diff / 60_000)} 分钟前`
  if (diff < 86_400_000) return `关注于 ${Math.floor(diff / 3_600_000)} 小时前`
  if (diff < 7 * 86_400_000) return `关注于 ${Math.floor(diff / 86_400_000)} 天前`
  const date = new Date(then)
  return `关注于 ${date.getMonth() + 1} 月 ${date.getDate()} 日`
}

function openProfile(targetUserId: string): void {
  if (!targetUserId) return
  void Taro.navigateTo?.({ url: `/v2/pages/user-profile/index?userId=${targetUserId}` })
}

async function load(): Promise<void> {
  if (!userId.value) {
    state.value = 'empty'
    return
  }
  const generation = ++loadGeneration
  state.value = 'loading'
  errorText.value = ''
  nextCursor = null
  try {
    const page = await listFollows({ userId: userId.value, relation: relation.value })
    if (generation !== loadGeneration) return
    items.value = page.items
    nextCursor = page.nextCursor
    hasMore.value = page.hasMore && page.nextCursor !== null
    state.value = items.value.length > 0 ? 'success' : 'empty'
  } catch (cause) {
    if (generation !== loadGeneration) return
    const info = describePageError(cause, '列表加载失败')
    errorText.value = info.text
    errorKind.value = info.kind
    state.value = 'error'
  }
}

async function loadMore(): Promise<void> {
  if (!nextCursor || loadingMore.value || !hasMore.value) return
  loadingMore.value = true
  moreError.value = ''
  try {
    const page = await listFollows({ userId: userId.value, relation: relation.value, cursor: nextCursor })
    items.value = [...items.value, ...page.items]
    nextCursor = page.nextCursor
    hasMore.value = page.hasMore && page.nextCursor !== null
  } catch (cause) {
    moreError.value = errorTextOf(cause, '加载更多失败')
  } finally {
    loadingMore.value = false
  }
}

function switchRelation(next: 'FOLLOWING' | 'FOLLOWERS'): void {
  if (next === relation.value) return
  relation.value = next
  void load()
}

async function unfollow(entry: Follow): Promise<void> {
  if (pendingId.value) return
  pendingId.value = entry.userId
  try {
    await setFollow({ targetUserId: entry.userId, follow: false })
    items.value = items.value.filter((row) => row.userId !== entry.userId)
    Taro.showToast({ title: '已取消关注', icon: 'none' })
  } catch (cause) {
    Taro.showToast({ title: errorTextOf(cause, '取消关注失败'), icon: 'none' })
  } finally {
    pendingId.value = ''
  }
}

useReachBottom(() => void loadMore())

defineExpose({ state, relation, items, hasMore, loadingMore, moreError, load, loadMore, switchRelation, unfollow, canUnfollow })

onMounted(() => {
  const params = Taro.getCurrentInstance?.().router?.params as Record<string, string | undefined> | undefined
  if (params?.relation === 'FOLLOWERS') relation.value = 'FOLLOWERS'
  void load()
  void (async () => {
    try {
      selfUserId.value = (await me()).userId
    } catch {
      selfUserId.value = ''
    }
  })()
})
</script>

<style lang="scss">
.v2-follows {
  min-height: 100vh;
  background: var(--feige-bg);
  color: var(--feige-text);
  box-sizing: border-box;
  padding-bottom: calc(env(safe-area-inset-bottom) + 24rpx);
  &__empty-glyph { width: 48rpx; height: 48rpx; opacity: 0.8; }
  &__tabs {
    display: flex; gap: 40rpx; padding: 20rpx 28rpx 12rpx;
    border-bottom: 1rpx solid var(--feige-hairline);
  }
  &__tab { color: var(--feige-text-tertiary); font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 600; }
  &__tab--active { color: var(--feige-text); font-weight: 800; }
  &__list { display: flex; flex-direction: column; }
  &__row {
    display: flex; align-items: center; gap: 20rpx;
    padding: 24rpx 28rpx;
    border-bottom: 1rpx solid var(--feige-hairline);
    &:last-child { border-bottom: 0; }
    &:active { background: var(--feige-surface-muted); }
  }
  &__main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 4rpx; }
  &__name-row { display: flex; align-items: center; gap: 8rpx; }
  &__handle { font-size: calc(27rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__verified { width: 26rpx; height: 26rpx; }
  &__meta { font-size: calc(22rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__unfollow {
    margin: 0; padding: 0 30rpx; height: 58rpx; line-height: 58rpx;
    background: var(--feige-surface-muted); color: var(--feige-text-secondary);
    border: 0; border-radius: var(--feige-radius-full);
    font-size: calc(23rpx * var(--feige-font-scale, 1)); font-weight: 700;
    &::after { border: 0; }
    &[disabled] { opacity: 0.45; }
  }
}
</style>
