<template>
  <view class="plate-detail">
    <CustomNavBar :title="plate.name || t('板块')" show-back transparent />

    <!-- 板块头部 -->
    <view class="plate-detail__header">
      <image v-if="plate.backImgUrl" class="plate-detail__bg" :src="plate.backImgUrl" mode="aspectFill" />
      <view v-else class="plate-detail__bg plate-detail__bg--fallback" />
      <view class="plate-detail__head-content">
        <image class="plate-detail__avatar" :src="plate.portraitUrl || defaultIcon" mode="aspectFill" />
        <view class="plate-detail__info">
          <text class="plate-detail__name">{{ plate.name }}</text>
          <text class="plate-detail__desc">{{ plate.introduction || t('暂无介绍') }}</text>
        <view class="plate-detail__meta">
          <text>{{ plate.userNum || 0 }} {{ t('成员') }}</text>
          <text>{{ plate.contentNum || 0 }} {{ t('内容') }}</text>
        </view>
        <!-- P2-16b: 版主展示 -->
        <view v-if="moderators.length > 0" class="plate-detail__mods">
          <text class="plate-detail__mods-label">{{ t('版主') }}：</text>
          <text
            v-for="m in moderators"
            :key="m.userId"
            class="plate-detail__mod t-press"
            hover-class="h-pill" :hover-start-time="0" :hover-stay-time="90" @tap="goUserHome(m.userId)">{{ m.isCreator ? '👑 ' : '' }}{{ m.nickName }}</text>
        </view>
      </view>
        <view
          :class="['plate-detail__join', { 'plate-detail__join--active': joined }]"
          class="t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="handleToggleJoin">{{ joined ? t('已加入') : t('+ 加入') }}</view>
      </view>
    </view>

    <!-- 板块内容流 -->
    <view class="plate-detail__feed-head">
      <text class="plate-detail__feed-title">{{ t('板块内容') }}</text>
      <text
        :class="['plate-detail__sort', { 'plate-detail__sort--active': sort === 'new' }]"
        class="t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="switchSort('new')">{{ t('最新') }}</text>
      <text class="plate-detail__sort-sep">|</text>
      <text
        :class="['plate-detail__sort', { 'plate-detail__sort--active': sort === 'hot' }]"
        class="t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="switchSort('hot')">{{ t('热门') }}</text>
    </view>
    <!-- P2-4: 失物招领板块的分类筛选 -->
    <view v-if="isLostFound" class="plate-detail__lf-tabs">
      <text
        v-for="tab in lfTabs"
        :key="tab.value"
        :class="['plate-detail__lf-tab', { 'plate-detail__lf-tab--active': lfFilter === tab.value }]"
        class="t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="switchLfFilter(tab.value)">{{ tab.label }}</text>
    </view>

    <view v-if="loading && posts.length === 0" class="plate-detail__loading">
      <Skeleton :loading="true" type="post-list" :count="3" />
    </view>
    <view v-else-if="posts.length === 0" class="plate-detail__empty">
      <view class="medal"><view class="fi fi--xl fi-inbox" /></view>
      <text class="plate-detail__empty-text">{{ t('板块还没有内容，来发第一帖吧~') }}</text>
    </view>
    <view v-else class="plate-detail__list">
      <PostCard v-for="post in posts" :key="post.contentId" :content="post" @like="onLike" @collect="onCollect" />
      <view v-if="!hasMore" class="plate-detail__end"><text>{{ t('没有更多了') }}</text></view>
      <view v-else class="plate-detail__load-more t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="loadMore">
        <text>{{ loading ? t('加载中...') : t('加载更多') }}</text>
      </view>
    </view>

    <!-- 发帖到本板块 -->
    <view class="plate-detail__fab t-press" hover-class="h-pill" :hover-start-time="0" :hover-stay-time="90" @tap="goPublish">
      <view class="plate-detail__fab-icon u-inline-row"><view class="fi fi--xs fi-pen" /></view>
      <text class="plate-detail__fab-text">{{ t('发帖') }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, computed } from 'vue'
import Taro, { useLoad, usePullDownRefresh, useShareAppMessage, useShareTimeline } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import PostCard from '@/components/PostCard.vue'
import Skeleton from '@/components/Skeleton.vue'
import { contentApi } from '@/services/api'
import type { PostCardContent } from '@/components/PostCard.vue'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const auth = useAuthStore()

interface PlateInfo {
  plateId?: string
  name?: string
  introduction?: string
  portraitUrl?: string
  backImgUrl?: string
  userNum?: number
  contentNum?: number
}

const plate = ref<PlateInfo>({})
const joined = ref(false)
const posts = ref<PostCardContent[]>([])
const sort = ref<'new' | 'hot'>('new')
const page = ref(1)
const pageSize = 10
const hasMore = ref(true)
const loading = ref(false)
const plateId = ref('')
// 竞态防护：排序切换/快速翻页时丢弃过期响应
let requestSeq = 0

const defaultIcon = 'data:image/svg+xml,<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 100 100"><rect width="100" height="100" rx="20" fill="%234f46e5"/><text x="50" y="65" font-size="40" text-anchor="middle" fill="white">BBS</text></svg>'

useLoad((options) => {
  plateId.value = options?.plateId || ''
  if (!plateId.value) {
    Taro.showToast({ title: t('板块不存在'), icon: 'none' })
    setTimeout(() => Taro.navigateBack(), 800)
    return
  }
  loadPlate()
  loadPosts()
})

usePullDownRefresh(() => {
  // V2-4修复: 刷新前重置页码（与 topic-detail BUG-39 同型）— 原实现用当前 page.value，
  // 翻到第 N 页后下拉会把第 N 页数据追加到列表尾部，且永远回不到第 1 页内容
  page.value = 1
  hasMore.value = true
  Promise.all([loadPlate(), loadPosts()]).finally(() => Taro.stopPullDownRefresh())
})

const loadPlate = async () => {
  try {
    const userId = auth.isAuthenticated ? auth.user?.id : undefined
    const res = await contentApi.getPlateInfo(plateId.value, userId) as unknown as PlateInfo & { joined?: boolean }
    if (res) {
      plate.value = res
      // BUG-33: 后端 getPlateInfo 计算了 joined 却未放进返回值（恒 undefined），
      // 前端不应依赖不存在的字段做初值；保留读取以便后端补字段后自动生效（待主控处理后端修复）
      joined.value = res.joined === true
    }
  } catch { /* 头部加载失败不阻塞内容流 */ }
  // P2-16b: 版主展示（失败静默）
  try {
    moderators.value = (await contentApi.getPlateModerators(plateId.value)) || []
  } catch { moderators.value = [] }
}

// P2-16b: 版主列表
const moderators = ref<Array<{ userId: string; nickName?: string; headimgUrl?: string; isCreator?: boolean }>>([])
const goUserHome = (userId?: string) => {
  if (userId) Taro.navigateTo({ url: `/pages/user-home/index?userId=${userId}` })
}

const loadPosts = async () => {
  const seq = ++requestSeq
  loading.value = true
  try {
    const res = await contentApi.getHome({
      page: page.value,
      pageSize,
      plateId: plateId.value,
      requestType: sort.value,
      // P2-4: 失物招领分类筛选（-1=全部）
      contentType: isLostFound.value ? lfFilter.value : undefined,
    }) as unknown as { list?: PostCardContent[]; hasMore?: boolean }
    if (seq !== requestSeq) return
    const list = res?.list || []
    posts.value = page.value === 1 ? list : [...posts.value, ...list]
    hasMore.value = !!res?.hasMore
  } catch {
    if (page.value > 1) page.value--
    if (seq === requestSeq) Taro.showToast({ title: t('加载失败'), icon: 'none' })
  } finally {
    if (seq === requestSeq) loading.value = false
  }
}

const switchSort = (s: 'new' | 'hot') => {
  if (sort.value === s) return
  sort.value = s
  page.value = 1
  hasMore.value = true
  loadPosts()
}

// P2-4: 失物招领分类筛选（约定：板块名含"失物/招领/寻物"）
const isLostFound = computed(() => /失物|招领|寻物/.test(plate.value.name || ''))
const lfFilter = ref<-1 | 3 | 4>(-1)
const lfTabs = [
  { label: t('全部'), value: -1 as const },
  { label: t('丢失'), value: 3 as const },
  { label: t('捡到'), value: 4 as const },
]
const switchLfFilter = (v: -1 | 3 | 4) => {
  if (lfFilter.value === v) return
  lfFilter.value = v
  page.value = 1
  hasMore.value = true
  loadPosts()
}

const loadMore = () => {
  if (hasMore.value && !loading.value) {
    page.value++
    loadPosts()
  }
}

const handleToggleJoin = async () => {
  if (!auth.isAuthenticated) { Taro.showToast({ title: t('请先登录'), icon: 'none' }); return }
  try {
    const nowJoined = await contentApi.toggleJoinPlate(plateId.value)
    joined.value = !!nowJoined
    if (plate.value.userNum !== null && plate.value.userNum !== undefined) {
      plate.value.userNum += joined.value ? 1 : -1
    }
    Taro.showToast({ title: joined.value ? t('已加入板块') : t('已退出板块'), icon: 'none', duration: 800 })
  } catch {
    Taro.showToast({ title: t('操作失败'), icon: 'none' })
  }
}

const goPublish = () => {
  if (!auth.isAuthenticated) { Taro.showToast({ title: t('请先登录'), icon: 'none' }); return }
  Taro.navigateTo({ url: `/pages/publish/index?plateId=${plateId.value}` })
}

// PostCard 互动事件冒泡：刷新对应帖子的本地计数
const onLike = () => { /* PostCard 内部已乐观更新 */ }
const onCollect = () => { /* PostCard 内部已乐观更新 */ }

// 分享卡片：标题=板块名（超长截断 ≤40 字，空数据回退应用文案），path 带 plateId（落地页 useLoad 已接参）
const buildPlateShareTitle = (): string => {
  const name = (plate.value.name || '').trim()
  if (!name) return t('肥哥校园 · 精彩板块')
  const short = name.length > 20 ? `${name.slice(0, 20)}…` : name
  return `【板块】${short}`
}

useShareAppMessage(() => ({
  title: buildPlateShareTitle(),
  path: `/package_misc/pages/plate-detail/index?plateId=${plateId.value}`,
}))
useShareTimeline(() => ({
  title: buildPlateShareTitle(),
  query: `plateId=${plateId.value}`,
}))
</script>

<style lang="scss">
.plate-detail { min-height: 100vh; background: var(--bg-primary); padding-bottom: 120rpx; }

.plate-detail__header { position: relative; }
.plate-detail__bg {
  position: absolute; left: 0; top: 0; width: 100%; height: 100%;
  object-fit: cover;
  &--fallback { background: linear-gradient(135deg, var(--accent), var(--secondary)); }
}
.plate-detail__head-content {
  position: relative;
  display: flex; align-items: center;
  padding: 48rpx 32rpx 40rpx;
}
.plate-detail__avatar {
  width: 120rpx; height: 120rpx; border-radius: 24rpx;
  border: 4rpx solid rgba(255,255,255,0.8);
  background: var(--border-light); flex-shrink: 0;
}
.plate-detail__info { flex: 1; margin-left: 24rpx; display: flex; flex-direction: column; gap: 8rpx; }
.plate-detail__name { font-size: var(--fs-34); font-weight: 700; color: #fff; text-shadow: 0 1rpx 4rpx rgba(0,0,0,0.3); }
.plate-detail__desc {
  font-size: var(--fs-24); color: rgba(255,255,255,0.9);
  overflow: hidden; text-overflow: ellipsis; display: -webkit-box;
  -webkit-box-orient: vertical; -webkit-line-clamp: 2;
}
.plate-detail__meta { display: flex; gap: 24rpx; font-size: var(--fs-22); color: rgba(255,255,255,0.8); }
/* P2-16b: 版主展示 */
.plate-detail__mods {
  display: flex; flex-wrap: wrap; align-items: center; gap: 12rpx;
  margin-top: 4rpx; font-size: var(--fs-20); color: rgba(255,255,255,0.75);
}
.plate-detail__mods-label { color: rgba(255,255,255,0.6); }
.plate-detail__mod {
  background: rgba(255,255,255,0.2); color: #fff;
  border-radius: 18rpx; padding: 2rpx 14rpx;
}
.plate-detail__join {
  flex-shrink: 0;
  padding: 12rpx 32rpx; border-radius: 36rpx;
  background: var(--bg-card); color: var(--accent); font-size: var(--fs-26); font-weight: 600;
  &--active { background: rgba(255,255,255,0.25); color: #fff; }
}

.plate-detail__feed-head {
  display: flex; align-items: center; gap: 16rpx;
  padding: 24rpx 32rpx 8rpx;
}
.plate-detail__feed-title { font-size: var(--fs-30); font-weight: 600; color: var(--text-primary); margin-right: auto; }
.plate-detail__sort { font-size: var(--fs-26); color: var(--text-tertiary); }
.plate-detail__sort--active { color: var(--accent); font-weight: 600; }
.plate-detail__sort-sep { font-size: var(--fs-22); color: var(--text-disabled); }
/* P2-4: 失物招领分类筛选 */
.plate-detail__lf-tabs { display: flex; gap: 14rpx; padding: 8rpx 32rpx 12rpx; }
.plate-detail__lf-tab { font-size: var(--fs-24); color: var(--text-secondary); background: var(--bg-card); border-radius: 26rpx; padding: 8rpx 26rpx; }
.plate-detail__lf-tab--active { color: #fff; background: var(--accent); font-weight: 600; }

.plate-detail__loading, .plate-detail__empty {
  display: flex; flex-direction: column; align-items: center;
  padding: 120rpx 0;
}
.plate-detail__empty-text { font-size: var(--fs-26); color: var(--text-tertiary); margin-top: 16rpx; }
.plate-detail__list { padding: 16rpx; }
.plate-detail__end { text-align: center; padding: 24rpx; font-size: var(--fs-24); color: var(--text-disabled); }
.plate-detail__load-more { text-align: center; padding: 24rpx; font-size: var(--fs-26); color: var(--accent); }

.plate-detail__fab {
  position: fixed; right: 32rpx; bottom: 140rpx;
  display: flex; flex-direction: column; align-items: center; justify-content: center;
  width: 104rpx; height: 104rpx; border-radius: 50%;
  background: var(--accent); color: #fff;
  box-shadow: var(--shadow-fab);
  z-index: 100;
}
.plate-detail__fab-icon { font-size: var(--fs-32); line-height: 1.2; }
.plate-detail__fab-text { font-size: var(--fs-20); }

/* 暗色不再单列覆盖块：基样式已令牌化，由 app.scss 的 :root/.theme-dark 双通道切换。 */
</style>
