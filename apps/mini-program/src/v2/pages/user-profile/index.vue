<template>
  <view class="v2-user">
    <view v-if="state === 'loading'" class="v2-user__phase">加载中…</view>

    <view v-else-if="state === 'error'" class="v2-user__phase v2-user__phase--error">
      <text>{{ errorText }}</text>
      <button class="v2-user__retry" @tap="load">重试</button>
    </view>

    <view v-else class="v2-user__body">
      <!-- 作者信息：契约没有公开用户资料端点，只能从内容项的作者快照取；
           取不到的字段如实显示"——"，绝不伪造 -->
      <view class="v2-user__card v2-user__header">
        <view class="v2-user__avatar"><text>{{ avatarInitial }}</text></view>
        <view class="v2-user__who">
          <text class="v2-user__handle">{{ authorHandle }}</text>
          <view class="v2-user__tags">
            <text class="v2-user__tag">{{ verificationLabel }}</text>
            <text v-if="isSelf" class="v2-user__tag">这是你的主页</text>
          </view>
        </view>
        <template v-if="!isSelf">
          <button
            class="v2-user__pill"
            :class="{ 'v2-user__pill--on': following }"
            :disabled="followSubmitting"
            @tap="toggleFollow"
          >{{ following ? '已关注' : '关注' }}</button>
          <button class="v2-user__pill v2-user__pill--plain" :disabled="dmSubmitting" @tap="startDm">私信</button>
        </template>
      </view>

      <view v-if="items.length === 0" class="v2-user__card v2-user__empty">TA 还没有发布过内容</view>
      <view v-else class="v2-user__list">
        <view v-for="item in items" :key="item.id" class="v2-user__card v2-user__item" @tap="openDetail(item.id)">
          <text v-if="item.title" class="v2-user__item-title">{{ item.title }}</text>
          <text class="v2-user__item-body">{{ bodyOf(item) }}</text>
          <view class="v2-user__item-meta">
            <text>{{ item.boardName || '校园广场' }}</text>
            <text>赞 {{ item.stats?.reactionCount ?? 0 }} · 评 {{ item.stats?.commentCount ?? 0 }}</text>
            <text class="v2-user__item-time">{{ formatDateTime(item.createdAt) }}</text>
          </view>
        </view>
      </view>

      <view v-if="loadingMore" class="v2-user__more">正在加载更多…</view>
      <view v-else-if="moreError" class="v2-user__more v2-user__more--error" @tap="loadMore">{{ moreError }} · 点击重试</view>
      <view v-else-if="hasMore" class="v2-user__more" @tap="loadMore">加载更多</view>
      <view v-else-if="items.length > 0" class="v2-user__more v2-user__more--end">没有更多了</view>
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：用户主页（?userId=）。
 * 诚实口径：契约没有"公开用户资料"读端点，作者资料只能从其内容项的
 * AuthorSnapshotPublic 快照取得（取 authorId 与参数一致的那条）；列表为空或
 * 全是匿名内容时，昵称/认证等字段如实显示"—"，不伪造。
 * 关注状态契约里没有"查询与某人关系"的读端点：按钮初始一律"关注"，
 * 动作结果以 setFollow 返回的 FollowState.following 为准。
 */
import { computed, onMounted, ref } from 'vue'
import Taro from '@tarojs/taro'
import { createDmConversation, setFollow, userContentsPager } from '../../services/api/content'
import type { Content } from '../../services/api/content'
import type { CursorPager } from '../../services/api/client'
import { me } from '../../services/api/identity'
import { errorTextOf, formatDateTime, STUDENT_VERIFY_GUIDE_TEXT, type PagePhase } from '../shared/page-utils'

const state = ref<PagePhase>('loading')
const errorText = ref('')
const items = ref<Content[]>([])
const loadingMore = ref(false)
const moreError = ref('')
const hasMore = ref(false)
const selfUserId = ref('')
const following = ref(false)
const followSubmitting = ref(false)
const dmSubmitting = ref(false)

let pager: CursorPager<Content> | null = null
let loadGeneration = 0

const userId = computed(() => {
  const params = Taro.getCurrentInstance?.().router?.params as Record<string, string | undefined> | undefined
  return params?.userId ?? ''
})

const isSelf = computed(() => Boolean(selfUserId.value) && selfUserId.value === userId.value)

/** 只信任 authorId 与参数一致、且非匿名的作者快照（匿名内容带的是稳定别名）。 */
const authorSnapshot = computed(() => {
  for (const item of items.value) {
    const author = item.author
    if (author && !author.anonymous && author.authorId === userId.value) return author
  }
  return null
})

const authorHandle = computed(() => authorSnapshot.value?.handle ?? '—')
const avatarInitial = computed(() => {
  const handle = authorSnapshot.value?.handle
  return handle ? handle.slice(0, 1).toUpperCase() : '？'
})

const verificationLabel = computed(() => {
  if (!authorSnapshot.value) return '—'
  if (authorSnapshot.value.verification === 'VERIFIED') return '已认证'
  if (authorSnapshot.value.verification === 'PENDING') return '认证审核中'
  return '未认证'
})

function bodyOf(item: Content): string {
  if (item.accessGranted === false) return STUDENT_VERIFY_GUIDE_TEXT
  return item.excerpt || item.body || ''
}

async function loadSelf(): Promise<void> {
  try {
    const user = await me()
    selfUserId.value = user.userId
  } catch {
    selfUserId.value = ''
  }
}

async function load(): Promise<void> {
  if (!userId.value) {
    state.value = 'empty'
    errorText.value = ''
    return
  }
  const generation = ++loadGeneration
  state.value = 'loading'
  errorText.value = ''
  try {
    pager = userContentsPager(userId.value, { limit: 10 })
    const page = await pager.next()
    if (generation !== loadGeneration) return
    items.value = page?.items ?? []
    hasMore.value = Boolean(page?.hasMore)
    state.value = items.value.length > 0 ? 'success' : 'empty'
  } catch (cause) {
    if (generation !== loadGeneration) return
    errorText.value = errorTextOf(cause, '用户内容加载失败')
    state.value = 'error'
  }
}

async function loadMore(): Promise<void> {
  if (!pager || loadingMore.value || !hasMore.value || state.value !== 'success') return
  const generation = loadGeneration
  loadingMore.value = true
  moreError.value = ''
  try {
    const page = await pager.next()
    if (generation !== loadGeneration || !page) return
    items.value = [...items.value, ...page.items]
    hasMore.value = page.hasMore
  } catch (cause) {
    if (generation === loadGeneration) moreError.value = errorTextOf(cause, '加载更多失败')
  } finally {
    loadingMore.value = false
  }
}

function openDetail(contentId: string): void {
  if (contentId) Taro.navigateTo({ url: `/v2/pages/content-detail/index?id=${contentId}` })
}

async function toggleFollow(): Promise<void> {
  if (!userId.value || followSubmitting.value) return
  followSubmitting.value = true
  try {
    const result = await setFollow({ targetUserId: userId.value, follow: !following.value })
    following.value = result.following
    Taro.showToast({ title: result.following ? '已关注' : '已取消关注', icon: 'none' })
  } catch (cause) {
    Taro.showToast({ title: errorTextOf(cause, '关注操作失败'), icon: 'none' })
  } finally {
    followSubmitting.value = false
  }
}

async function startDm(): Promise<void> {
  if (!userId.value || dmSubmitting.value) return
  dmSubmitting.value = true
  try {
    const conversation = await createDmConversation({ peerUserId: userId.value, source: 'PROFILE' })
    await Taro.navigateTo({ url: `/v2/pages/chat/index?id=${conversation.id}` })
  } catch (cause) {
    Taro.showToast({ title: errorTextOf(cause, '私信会话创建失败'), icon: 'none' })
  } finally {
    dmSubmitting.value = false
  }
}

defineExpose({
  state,
  errorText,
  userId,
  items,
  hasMore,
  loadingMore,
  moreError,
  selfUserId,
  isSelf,
  authorHandle,
  verificationLabel,
  following,
  load,
  loadMore,
  openDetail,
  toggleFollow,
  startDm,
  bodyOf,
})

onMounted(() => {
  void load()
  void loadSelf()
})
</script>

<style lang="scss">
.v2-user {
  min-height: 100vh;
  background: #f5f6fa;
  padding: 32rpx;
  box-sizing: border-box;

  &__phase {
    padding: 120rpx 0; text-align: center; color: #666;
    display: flex; flex-direction: column; gap: 24rpx; align-items: center;
    &--error { color: #d03050; }
  }
  &__body { display: flex; flex-direction: column; gap: 20rpx; }
  &__card { background: #fff; border-radius: 16rpx; padding: 32rpx; }
  &__header { display: flex; align-items: center; gap: 20rpx; }
  &__avatar {
    width: 96rpx; height: 96rpx; display: flex; align-items: center; justify-content: center;
    border-radius: 50%; background: #eef0ff; color: #4f46e5; font-size: 36rpx; font-weight: 700;
  }
  &__who { flex: 1; display: flex; flex-direction: column; gap: 10rpx; min-width: 0; }
  &__handle { font-size: 32rpx; font-weight: 700; color: #1f2329; }
  &__tags { display: flex; gap: 12rpx; flex-wrap: wrap; }
  &__tag {
    font-size: 20rpx; color: #4e5969; background: #f5f6fa;
    padding: 4rpx 14rpx; border-radius: 16rpx;
  }
  &__pill {
    margin: 0; padding: 0 24rpx; height: 56rpx; line-height: 56rpx;
    background: #4f46e5; color: #fff; font-size: 24rpx; border-radius: 28rpx;
    &[disabled] { opacity: 0.5; }
    &--on { background: #eef0ff; color: #4f46e5; }
    &--plain { background: #f5f6fa; color: #4e5969; }
  }
  &__list { display: flex; flex-direction: column; gap: 20rpx; }
  &__item { display: flex; flex-direction: column; gap: 12rpx; }
  &__item-title { font-size: 30rpx; font-weight: 700; color: #1f2329; }
  &__item-body {
    font-size: 27rpx; color: #4e5969; line-height: 1.55;
    display: -webkit-box; -webkit-box-orient: vertical; -webkit-line-clamp: 3; overflow: hidden;
  }
  &__item-meta { display: flex; gap: 20rpx; font-size: 22rpx; color: #8f959e; }
  &__item-time { margin-left: auto; }
  &__empty { text-align: center; color: #8f959e; font-size: 26rpx; }
  &__more { padding: 24rpx 0; text-align: center; color: #8f959e; font-size: 24rpx;
    &--error { color: #d03050; }
    &--end { color: #c9cdd4; }
  }
  &__retry { margin: 0 48rpx; background: #4f46e5; color: #fff; border-radius: 12rpx; font-size: 28rpx; }
}
</style>
