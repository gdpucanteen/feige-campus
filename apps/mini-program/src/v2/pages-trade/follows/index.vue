<template>
  <!-- ══════ 顶部壳（低代码可配区） start ══════ -->
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-follows feige-page">
    <!-- ══════ 顶部壳（低代码可配区） start ══════ -->
    <view class="v2-follows__tabs">
      <text
        class="v2-follows__tab"
        :class="{ 'v2-follows__tab--active': relation === 'FOLLOWING' }"
        @tap="switchRelation('FOLLOWING')"
      >{{ t('mini.common.followingLabel') }}</text>
      <text
        class="v2-follows__tab"
        :class="{ 'v2-follows__tab--active': relation === 'FOLLOWERS' }"
        @tap="switchRelation('FOLLOWERS')"
      >{{ t('mini.common.followersLabel') }}</text>
    </view>
    <!-- ══════ 顶部壳 end ══════ -->

    <!-- ══════ 业务芯（硬编码） start ══════ -->
    <FeigeSkeleton v-if="state === 'loading'" />

    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="load" />

    <FeigeEmpty
      v-else-if="items.length === 0"
      icon="feige-i-user-indigo"
      :title="relation === 'FOLLOWING' ? t('mini.tpl.not-following-anyone-yet') : t('mini.tpl.no-followers-yet')"
      :copy="relation === 'FOLLOWING' ? t('mini.tpl.classmates-you-follow-appear-here') : t('mini.tpl.classmates-who-follow-you-appear-here')"
    />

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
        >{{ pendingId === entry.userId ? t('mini.tpl.processing') : t('mini.tpl.following') }}</button>
        <button
          v-else-if="canFollowBack(entry.userId, entry.viewerFollows)"
          class="v2-follows__followback"
          :disabled="pendingId !== ''"
          @tap.stop="followBack(entry)"
        >{{ pendingId === entry.userId ? t('mini.tpl.processing') : t('mini.tpl.follow-back') }}</button>
        <text
          v-else-if="relation === 'FOLLOWERS' && ownProfile && (entry.viewerFollows === true || followedBackIds.has(entry.userId))"
          class="v2-follows__followedback"
        >{{ t('mini.follows.followed') }}</text>
      </view>
      <view v-if="loadingMore" class="feige-more">{{ t('mini.common.loadingMore') }}</view>
      <view v-else-if="moreError" class="feige-more feige-more--error" @tap="loadMore">{{ moreError }} {{ t('mini.tpl.tap-to-retry') }}</view>
      <view v-else-if="hasMore" class="feige-more" @tap="loadMore">{{ t('mini.common.loadMore') }}</view>
      <view v-else-if="items.length > 0" class="feige-more feige-more--end">{{ t('mini.common.noMore') }}</view>
    </view>
    <!-- ══════ 业务芯 end ══════ -->
  </view>
</template>

<script setup lang="ts">
/**
 * V2 关注/粉丝列表（GET /api/v2/follows?relation=&userId=，游标分页）。
 * 从 user-profile 的"N 关注 / N 粉丝"行进入；列表行点头像/昵称进对方主页。
 * 取关：POST /follows {targetUserId, follow:false}——FOLLOWING 列表里的人必然已关注，动作结果以服务端为准。
 * 回关初始态：契约 Follow.viewerFollows（走查 2026-11-27 新增）给出查看者真实关注态，
 * 粉丝列表不再依赖会话内本地标记（旧实现重进页面已回关的粉丝又显示「回关」，会失真）。
 */
import { computed, onMounted, ref } from 'vue'
import Taro, { useReachBottom } from '@tarojs/taro'
import { feigeToast } from '../../shared/toast'
import { listFollows, setFollow } from '../../services/api/content'
import type { components } from '@api-schema'
import { me } from '../../services/api/identity'
import { useMiniI18n } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'
import { useFontScale } from '../../shared/theme'

type Follow = components['schemas']['Follow']
import { errorTextOf, describePageError, type PageErrorKind, type PagePhase } from '../../pages/shared/page-utils'
import FeigeErrorPhase from '../../pages/shared/FeigeErrorPhase.vue'
import FeigeEmpty from '../../pages/shared/FeigeEmpty.vue'
import FeigeSkeleton from '../../pages/shared/FeigeSkeleton.vue'

// weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（H5 由 theme.ts 写 documentElement）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { t } = useMiniI18n()
usePageTitle('mini.page.follows')
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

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
/** 本次会话内的乐观标记：回关动作成功后立即置「已关注」，不等下次进页拉新列表（初始态以服务端 viewerFollows 为准） */
const followedBackIds = ref<Set<string>>(new Set())
let nextCursor: string | null = null
let loadGeneration = 0

const userId = computed(() => {
  const params = Taro.getCurrentInstance?.().router?.params as Record<string, string | undefined> | undefined
  return params?.userId ?? ''
})

/** 是否在看自己的关注/粉丝列表（他人列表只读，不展示关注/回关操作）。 */
const ownProfile = computed(() => Boolean(selfUserId.value) && userId.value === selfUserId.value)

/** FOLLOWING 列表只对自己的关注展示取关按钮；他人列表只读。 */
function canUnfollow(targetUserId: string): boolean {
  return ownProfile.value && targetUserId !== selfUserId.value
}

/** FOLLOWERS 列表里，自己尚未回关的粉丝显示"回关"按钮。
 *  初始态来自契约 Follow.viewerFollows（服务端真实关注态，随列表逐条下发）；
 *  回关动作成功后本地加入 followedBackIds 乐观标记为"已关注"；重复点 setFollow 幂等。 */
function canFollowBack(targetUserId: string, viewerFollows?: boolean): boolean {
  return relation.value === 'FOLLOWERS' && ownProfile.value
    && targetUserId !== selfUserId.value
    && viewerFollows !== true && !followedBackIds.value.has(targetUserId)
}

/** 相对时间（Threads 口径）。 */
function followTimeOf(iso: string | undefined): string {
  if (!iso) return ''
  const then = Date.parse(iso)
  if (!Number.isFinite(then)) return ''
  const diff = Date.now() - then
  if (diff < 60_000) return t('mini.tpl.just-now')
  if (diff < 3_600_000) return t('mini.tpl.followed-p1-min-ago', { p1: (Math.floor(diff / 60_000)) })
  if (diff < 86_400_000) return t('mini.tpl.followed-p1-h-ago', { p1: (Math.floor(diff / 3_600_000)) })
  if (diff < 7 * 86_400_000) return t('mini.tpl.followed-p1-days-ago', { p1: (Math.floor(diff / 86_400_000)) })
  const date = new Date(then)
  return t('mini.tpl.followed-on-p1-p2', { p1: (date.getMonth() + 1), p2: (date.getDate()) })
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
    const info = describePageError(cause, t('mini.tpl.failed-to-load-list'))
    errorText.value = info.text
    errorKind.value = info.kind
    state.value = 'error'
  }
}

async function loadMore(): Promise<void> {
  if (!nextCursor || loadingMore.value || !hasMore.value) return
  const generation = loadGeneration
  const relationAtStart = relation.value
  loadingMore.value = true
  moreError.value = ''
  try {
    const page = await listFollows({ userId: userId.value, relation: relationAtStart, cursor: nextCursor })
    // 在途期间切了关注/粉丝页签：旧关系的人不许拼进新列表，旧游标也不许覆写新游标。
    if (generation !== loadGeneration || relationAtStart !== relation.value) return
    items.value = [...items.value, ...page.items]
    nextCursor = page.nextCursor
    hasMore.value = page.hasMore && page.nextCursor !== null
  } catch (cause) {
    if (generation === loadGeneration && relationAtStart === relation.value) {
      moreError.value = errorTextOf(cause, t('mini.common.loadMoreFailed'))
    }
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
    feigeToast(t('mini.common.unfollowed'))
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.tpl.failed-to-unfollow')))
  } finally {
    pendingId.value = ''
  }
}

/** 回关粉丝：POST /follows {targetUserId, follow:true}，成功后本地标记为"已关注"。 */
async function followBack(entry: Follow): Promise<void> {
  if (pendingId.value) return
  pendingId.value = entry.userId
  try {
    await setFollow({ targetUserId: entry.userId, follow: true })
    followedBackIds.value = new Set([...followedBackIds.value, entry.userId])
    feigeToast(t('mini.tpl.followed-back'))
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.tpl.failed-to-follow-back')))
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
  min-height: 100dvh;
  background: var(--feige-bg);
  color: var(--feige-text);
  box-sizing: border-box;
  padding-bottom: calc(env(safe-area-inset-bottom) + 24rpx);
  &__empty-glyph { width: 48rpx; height: 48rpx; opacity: 0.8; }
  &__tabs {
    display: flex; gap: 40rpx; padding: 20rpx 28rpx 12rpx;
    border-bottom: var(--feige-divider-width) solid var(--feige-divider-color);
  }
  &__tab { color: var(--feige-text-tertiary); font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 600; }
  &__tab--active { color: var(--feige-text); font-weight: 800; }
  &__list { display: flex; flex-direction: column; }
  &__row {
    display: flex; align-items: center; gap: 20rpx;
    padding: 24rpx 28rpx;
    border-bottom: var(--feige-divider-width) solid var(--feige-divider-color);
    &:last-child { border-bottom: 0; }
    &:active { background: var(--feige-surface-muted); }
  }
  &__main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 4rpx; }
  &__name-row { display: flex; align-items: center; gap: 8rpx; }
  &__handle { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__verified { width: 26rpx; height: 26rpx; }
  &__meta { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__unfollow {
    margin: 0; padding: 0 30rpx; height: 58rpx; line-height: 58rpx;
    background: var(--feige-surface-muted); color: var(--feige-text-secondary);
    border: 0; border-radius: var(--feige-radius-full);
    font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 700;
    &::after { border: 0; }
    &[disabled] { opacity: 0.45; }
  }
  &__followback {
    margin: 0; padding: 0 30rpx; height: 58rpx; line-height: 58rpx;
    background: var(--feige-cta); color: var(--feige-on-cta);
    border: 0; border-radius: var(--feige-radius-full);
    font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 700;
    &::after { border: 0; }
    &[disabled] { opacity: 0.45; }
  }
  &__followedback {
    flex-shrink: 0; padding: 0 20rpx;
    font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary);
  }
}
</style>
