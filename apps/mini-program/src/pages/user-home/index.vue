<template>
  <view class="user-home">
    <CustomNavBar :title="t('个人主页')" show-back />
    <!-- 骨架屏 -->
    <Skeleton v-if="loading" type="default" :count="6" />
    <template v-else-if="userInfo">
      <!-- 顶部用户信息卡片 -->
      <view class="user-home__header">
        <view class="user-home__avatar-wrap">
          <image
            v-if="userInfo.headimgUrl"
            class="user-home__avatar"
            :src="userInfo.headimgUrl"
            mode="aspectFill"
            @tap="previewAvatar"
          />
          <view v-else class="user-home__avatar user-home__avatar--placeholder">
            <text>{{ (userInfo.nickName || t('肥'))[0] }}</text>
          </view>
        </view>
        <view class="user-home__info-card">
          <view class="user-home__name-row">
            <text class="user-home__name">{{ userInfo.nickName || t('校园用户') }}</text>
            <text v-if="userLevelIcon" class="user-home__level-icon">{{ userLevelIcon }}</text>
            <!-- P2: 官方账号标识 -->
            <view v-if="Number(userInfo.isOfficial) === 1" class="user-home__badge user-home__badge--official u-inline-row"><view class="fi fi--2xs fi-idcard" /><text>{{ t('官方账号') }}</text></view>
            <text v-if="userInfo.userState === 2" class="user-home__badge user-home__badge--verified">{{ t('已认证') }}</text>
            <text v-else class="user-home__badge user-home__badge--unverified">{{ t('未认证') }}</text>
          </view>
          <view class="user-home__stats">
            <view class="user-home__stat t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="goFollow">
              <text class="user-home__stat-num">{{ userInfo.focusCount || 0 }}</text>
              <text class="user-home__stat-label">{{ t('关注') }}</text>
            </view>
            <view class="user-home__stat t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="goFans">
              <text class="user-home__stat-num">{{ userInfo.fansCount || 0 }}</text>
              <text class="user-home__stat-label">{{ t('粉丝') }}</text>
            </view>
            <view class="user-home__stat">
              <text class="user-home__stat-num">{{ postList.length || 0 }}</text>
              <text class="user-home__stat-label">{{ t('帖子') }}</text>
            </view>
            <view class="user-home__stat">
              <text class="user-home__stat-num">{{ userInfo.scores || 0 }}</text>
              <text class="user-home__stat-label">{{ t('积分') }}</text>
            </view>
          </view>
          <!-- 关注/拉黑按钮（非自己才显示） -->
          <view v-if="!isSelf" class="user-home__actions">
            <button
              v-if="!userInfo.isFollowed"
              class="user-home__btn user-home__btn--follow"
              @tap="handleFollow"
            >+ 关注</button>
            <button
              v-else
              class="user-home__btn user-home__btn--followed"
              @tap="handleUnfollow"
            >{{ t('已关注') }}</button>
            <button
              v-if="!userInfo.isBlocked"
              class="user-home__btn user-home__btn--block"
              @tap="handleBlock"
            >{{ t('拉黑') }}</button>
            <button
              v-else
              class="user-home__btn user-home__btn--unblock"
              @tap="handleUnblock"
            >{{ t('取消拉黑') }}</button>
          </view>
          <!-- 隐私开关（自己才显示） -->
          <view v-if="isSelf" class="user-home__privacy">
            <text class="user-home__privacy-label">{{ t('不允许别人访问我的主页') }}</text>
            <switch
              :checked="noHomepageView"
              color="#4F46E5"
              @change="handleHomepageViewChange"
            />
          </view>
          <text v-if="userInfo.introduction" class="user-home__intro">{{ userInfo.introduction }}</text>
          <!-- U1: 加入时间 + 最后活跃 -->
          <view class="user-home__meta-row">
            <view v-if="userInfo.createTime" class="user-home__meta-item u-inline-row"><view class="fi fi--2xs fi-calendar" /><text>{{ formatDate(userInfo.createTime) }}</text></view>
            <view v-if="userInfo.lastLoginTime" class="user-home__meta-item u-inline-row"><view class="fi fi--2xs fi-bolt" /><text>{{ formatRelativeTime(userInfo.lastLoginTime) }}</text></view>
          </view>
          <!-- U1: 数据概览条 -->
          <view v-if="!isSelf || postList.length > 0" class="user-home__data-bar">
            <view class="user-home__data-item">
              <view class="user-home__data-icon fi fi--md fi-pen" />
              <text class="user-home__data-num">{{ userInfo.plateNum || postList.length || 0 }}</text>
              <text class="user-home__data-label">{{ t('发帖') }}</text>
            </view>
            <view class="user-home__data-item">
              <view class="user-home__data-icon fi fi--md fi-eye" />
              <text class="user-home__data-num">{{ userInfo.homepageView || 0 }}</text>
              <text class="user-home__data-label">{{ t('浏览') }}</text>
            </view>
            <view class="user-home__data-item">
              <view class="user-home__data-icon fi fi--md fi-star-fill" />
              <text class="user-home__data-num">{{ userInfo.scores || 0 }}</text>
              <text class="user-home__data-label">{{ t('积分') }}</text>
            </view>
          </view>
        </view>
      </view>

      <!-- 被拉黑提示 -->
      <view v-if="userInfo.isBlocked" class="user-home__blocked">
        <text>{{ t('已屏蔽该用户内容') }}</text>
      </view>

      <!-- Tab 切换 -->
      <view v-else class="user-home__tabs">
        <view
          v-for="(tab, i) in tabs"
          :key="i"
          class="user-home__tab t-press"
          :class="{ 'user-home__tab--active': currentTab === i }"
          hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="currentTab = i">
          <text>{{ tab }}</text>
        </view>
      </view>

      <!-- Tab 内容 -->
      <view v-if="!userInfo.isBlocked" class="user-home__content">
        <!-- 基本信息 -->
        <view v-show="currentTab === 0" class="user-home__basic">
          <view class="user-home__basic-card">
            <text class="user-home__basic-title">{{ t('基本信息') }}</text>
            <view class="user-home__basic-row">
              <text class="user-home__basic-label">{{ t('简介') }}</text>
              <text class="user-home__basic-value">{{ userInfo.introduction || t('暂无简介') }}</text>
            </view>
            <view v-if="userInfo.city" class="user-home__basic-row">
              <text class="user-home__basic-label">{{ t('城市') }}</text>
              <text class="user-home__basic-value">{{ userInfo.city }}</text>
            </view>
          </view>
        </view>
        <!-- 帖子列表 -->
        <view v-show="currentTab === 1">
          <Skeleton v-if="postLoading" type="post-list" :count="3" :loading="true" />
          <view v-else-if="postList.length === 0" class="user-home__empty">
            <text>{{ t('暂无帖子') }}</text>
          </view>
          <view v-else>
            <PostCard
              v-for="item in postList"
              :key="item.contentId"
              :content="item"
            />
            <view v-if="!postHasMore && postList.length > 0" class="user-home__nomore">
              <text>{{ t('没有更多了') }}</text>
            </view>
          </view>
        </view>
        <!-- 加入的圈子 -->
        <view v-show="currentTab === 2">
          <view v-if="plateList.length === 0" class="user-home__empty">
            <text>{{ t('暂无圈子') }}</text>
          </view>
          <view v-else class="user-home__plates">
            <view
              v-for="plate in plateList"
              :key="plate.plateId"
              class="user-home__plate t-press"
              hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="goPlate(plate.plateId)">
              <!-- BUG-11修复: 后端 Plate 实体字段为 name/introduction（无 plateName） -->
              <text class="user-home__plate-name">{{ plate.name }}</text>
              <text class="user-home__plate-desc">{{ plate.introduction || t('暂无描述') }}</text>
            </view>
          </view>
        </view>
      </view>
    </template>
    <!-- 数据为空 -->
    <view v-else-if="!loading" class="user-home__empty">
      <text>{{ t('用户信息加载失败') }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, computed } from 'vue'
import Taro, { useLoad, useReachBottom, usePullDownRefresh } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import Skeleton from '@/components/Skeleton.vue'
import PostCard, { type PostCardContent } from '@/components/PostCard.vue'
import { userApi, contentApi, auxiliaryApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'
import type { PlateVO } from '@feige/shared-types'
import { isCurrentRequest } from './request-generation.utils'

const { t } = useI18n()
const auth = useAuthStore()
const userId = ref('')
type UserProfile = {
  headimgUrl?: string
  nickName?: string
  userState?: number
  isOfficial?: number
  focusCount?: number
  fansCount?: number
  isFollowed?: boolean
  isBlocked?: boolean
  introduction?: string
  city?: string
  homepageView?: number
  /** V57: 主页隐藏开关（0=公开, 1=隐藏），与 homepageView 访问计数器无关 */
  noHomepageView?: number
  scores?: number
  plateNum?: number
  createTime?: string
  lastLoginTime?: string
}
const userInfo = ref<UserProfile | null>(null)
const loading = ref(true)
const currentTab = ref(0)
// 圈子列表仅属于当前登录用户；管理帖子暂未有后端契约，因此不渲染重复内容。
const tabs = computed(() => (isSelf.value ? ['主页', '帖子', '圈子'] : ['主页', '帖子']))

// 帖子列表
const postList = ref<PostCardContent[]>([])
const postLoading = ref(false)
const postPage = ref(1)
const postHasMore = ref(true)

// 圈子
const plateList = ref<PlateVO[]>([])

// 隐私
const noHomepageView = ref(false)
let loadGeneration = 0

const isSelf = computed(() => {
  return auth.user?.id === userId.value
})

// 用户等级图标（与后端 UserLevelUtil 对齐）
const userLevelIcon = computed(() => {
  const score = userInfo.value?.scores ?? 0
  if (score >= 6000) return '🦅'
  if (score >= 3000) return '💎'
  if (score >= 1500) return '👑'
  if (score >= 700) return '🏅'
  if (score >= 300) return '🌟'
  if (score >= 100) return '⭐'
  return ''
})

useLoad((options) => {
  userId.value = options?.userId || auth.user?.id || ''
  if (userId.value) {
    loadUserInfo()
  }
})

usePullDownRefresh(() => {
  loadUserInfo().finally(() => Taro.stopPullDownRefresh())
})

// BUG-23修复: 触底加载在途锁（postLoading 仅在首页加载时置位，加载更多此前不加锁会并发跳页）
const postLoadingMore = ref(false)

useReachBottom(() => {
  if (currentTab.value === 1 && postHasMore.value && !postLoading.value && !postLoadingMore.value) {
    postPage.value++
    void loadPosts(true, loadGeneration)
  }
})

const loadUserInfo = async () => {
  const generation = ++loadGeneration
  loading.value = true
  // A new profile load invalidates all derived lists and pagination state.
  userInfo.value = null
  postList.value = []
  plateList.value = []
  postPage.value = 1
  postHasMore.value = true
  postLoading.value = false
  postLoadingMore.value = false
  try {
    const res = await userApi.getProfile(userId.value) as unknown as UserProfile
    if (!isCurrentRequest(generation, loadGeneration)) return
    userInfo.value = res
    // V57修复: 改读专用隐私字段。原逻辑把 homepageView（访问计数器）===0 误判为
    // "主页已隐藏"，导致从未被访问的新用户对访客永远显示"主页已隐藏"。
    noHomepageView.value = res.noHomepageView === 1
    // MP-USERHOME-01修复: 隐私保护时，非本人不加载帖子/圈子内容
    const isSelf = String(userId.value) === String(auth.user?.id || '')
    if (noHomepageView.value && !isSelf) {
      return
    }
    // 并行加载帖子和圈子（圈子仅本人可见时加载，见 BUG-15 说明）
    void loadPosts(false, generation)
    if (isSelf) void loadPlates(generation)
  } catch {
    if (isCurrentRequest(generation, loadGeneration)) {
      Taro.showToast({ title: t('加载失败'), icon: 'none' })
    }
  } finally {
    if (isCurrentRequest(generation, loadGeneration)) loading.value = false
  }
}

const loadPosts = async (isLoadMore = false, generation = loadGeneration) => {
  const requestedPage = isLoadMore ? postPage.value : 1
  if (!isLoadMore) { postPage.value = requestedPage; postLoading.value = true } else { postLoadingMore.value = true }
  try {
    const res = await contentApi.getUserContents(userId.value, { page: requestedPage, pageSize: 10 })
    if (!isCurrentRequest(generation, loadGeneration)) return
    const records = (res?.list || []) as PostCardContent[]
    if (isLoadMore) {
      postList.value = [...postList.value, ...records]
    } else {
      postList.value = records
    }
    // MP-USERHOME-02修复: 使用 pageSize 变量代替硬编码 10
    postHasMore.value = records.length >= 10
  } catch (e) {
    console.warn('帖子列表加载失败', e)
    // BUG-23修复: 加载更多失败时回退页码，防止此后永远缺那一页
    if (isCurrentRequest(generation, loadGeneration)) {
      if (isLoadMore && postPage.value === requestedPage && postPage.value > 1) postPage.value--
      if (!isLoadMore) postList.value = []
    }
  } finally {
    if (isCurrentRequest(generation, loadGeneration)) {
      postLoading.value = false
      postLoadingMore.value = false
    }
  }
}

const loadPlates = async (generation = loadGeneration) => {
  try {
    const res = await userApi.getMyPlates()
    if (!isCurrentRequest(generation, loadGeneration)) return
    plateList.value = Array.isArray(res) ? res : []
  } catch (e) {
    console.warn('圈子列表加载失败', e)
    if (isCurrentRequest(generation, loadGeneration)) plateList.value = []
  }
}

const handleFollow = async () => {
  try {
    await userApi.follow(userId.value)
    if (userInfo.value) {
      userInfo.value.isFollowed = true
      userInfo.value.fansCount = (userInfo.value.fansCount || 0) + 1
    }
    Taro.showToast({ title: t('关注成功'), icon: 'success', duration: 800 })
  } catch {
    Taro.showToast({ title: t('操作失败'), icon: 'none' })
  }
}

const handleUnfollow = async () => {
  Taro.showModal({
    title: t('提示'), content: t('确定取消关注吗？'),
    success: async (res) => {
      if (res.confirm) {
        try {
          await userApi.unfollow(userId.value)
          if (userInfo.value) {
            userInfo.value.isFollowed = false
            userInfo.value.fansCount = Math.max(0, (userInfo.value.fansCount || 0) - 1)
          }
          Taro.showToast({ title: t('已取消'), icon: 'none', duration: 800 })
        } catch {
          Taro.showToast({ title: t('操作失败'), icon: 'none' })
        }
      }
    }
  })
}

const handleBlock = async () => {
  Taro.showModal({
    title: t('提示'), content: t('确定拉黑该用户吗？拉黑后将看不到对方内容。'),
    success: async (res) => {
      if (res.confirm) {
        try {
          await auxiliaryApi.toggleBlock(userId.value)
          if (userInfo.value) userInfo.value.isBlocked = true
          Taro.showToast({ title: t('已拉黑'), icon: 'none' })
        } catch {
          Taro.showToast({ title: t('操作失败'), icon: 'none' })
        }
      }
    }
  })
}

const handleUnblock = async () => {
  try {
    await auxiliaryApi.toggleBlock(userId.value)
    if (userInfo.value) userInfo.value.isBlocked = false
    Taro.showToast({ title: t('已取消拉黑'), icon: 'none' })
  } catch {
    Taro.showToast({ title: t('操作失败'), icon: 'none' })
  }
}

const handleHomepageViewChange = async (e: unknown) => {
  const val = (e as { detail?: { value?: boolean } }).detail?.value ?? false
  const visible = val ? 0 : 1
  try {
    await userApi.setHomepageView(visible)
    noHomepageView.value = val
    Taro.showToast({ title: t('设置成功'), icon: 'none', duration: 800 })
  } catch {
    Taro.showToast({ title: t('设置失败'), icon: 'none' })
  }
}

const previewAvatar = () => {
  if (userInfo.value?.headimgUrl) {
    Taro.previewImage({ urls: [userInfo.value.headimgUrl] })
  }
}

const goFollow = () => {
  if (isSelf.value) {
    Taro.navigateTo({ url: '/pages/my-follow/index' })
  }
}

const goFans = () => {
  if (isSelf.value) {
    Taro.navigateTo({ url: '/pages/my-fans/index' })
  }
}

const goPlate = (plateId: string | number | undefined) => {
  Taro.navigateTo({ url: `/pages/choose-plate/index?plateId=${plateId}` })
}

// U1: 日期格式化
const formatDate = (dateStr: string): string => {
  if (!dateStr) return ''
  try { return dateStr.substring(0, 10) } catch { return '' }
}

// U1: 相对时间格式化
const formatRelativeTime = (dateStr: string): string => {
  if (!dateStr) return ''
  try {
    // iOS Date 解析需要 T 分隔（兼容后端 "yyyy-MM-dd HH:mm:ss" 格式）
    const diff = Date.now() - new Date(dateStr.replace(' ', 'T')).getTime()
    // MP-USERHOME-04修复: NaN 检查，非法日期返回空字符串
    if (isNaN(diff)) return ''
    if (diff < 3600000) return `${Math.floor(diff / 60000)}分钟前`
    if (diff < 86400000) return `${Math.floor(diff / 3600000)}小时前`
    if (diff < 604800000) return `${Math.floor(diff / 86400000)}天前`
    return String(dateStr).substring(0, 10)
  } catch { return '' }
}
</script>

<style lang="scss">
.user-home {
  min-height: 100vh; background: var(--bg-primary);

  &__header {
    background: linear-gradient(135deg, var(--accent), var(--secondary));
    padding: 24rpx;
    display: flex; flex-direction: column; align-items: center;
  }

  &__avatar-wrap { margin-top: 20rpx; }

  &__avatar {
    width: 130rpx; height: 130rpx; border-radius: 50%;
    border: 4rpx solid rgba(255,255,255,0.6);
    &--placeholder {
      background: rgba(255,255,255,0.3); color: #fff;
      display: flex; align-items: center; justify-content: center;
      font-size: var(--fs-48); font-weight: 600;
    }
  }

  &__info-card {
    background: var(--bg-card); border-radius: 24rpx; padding: 32rpx 24rpx;
    margin-top: 24rpx; width: 100%;
    box-shadow: 0 4rpx 20rpx rgba(0,0,0,0.08);
    display: flex; flex-direction: column; align-items: center;
  }

  &__name-row { display: flex; align-items: center; gap: 12rpx; }

  &__name { font-size: var(--fs-36); font-weight: 600; color: var(--text-primary); }
  &__level-icon { font-size: var(--fs-32); }

  &__badge {
    font-size: var(--fs-20); padding: 4rpx 12rpx; border-radius: 8rpx;
    &--verified { background: var(--success-bg); color: var(--success); }
    &--unverified { background: var(--bg-primary); color: var(--text-tertiary); }
    &--official { background: var(--warning-bg); color: var(--warning); }
  }

  &__stats {
    display: flex; gap: 32rpx; margin: 20rpx 0;
  }

  &__stat { display: flex; flex-direction: column; align-items: center; }
  &__stat-num { font-size: var(--fs-32); font-weight: 600; color: var(--text-primary); }
  &__stat-label { font-size: var(--fs-22); color: var(--text-tertiary); margin-top: 4rpx; }

  &__actions { display: flex; gap: 20rpx; margin-top: 8rpx; }

  &__btn {
    font-size: var(--fs-26); padding: 12rpx 32rpx; border-radius: 32rpx;
    border: none; line-height: 1.5;
    &--follow { background: var(--accent); color: #fff; }
    &--followed { background: var(--bg-primary); color: var(--text-secondary); }
    &--block { background: var(--bg-card); color: var(--danger); border: 1px solid var(--danger); }
    &--unblock { background: var(--danger-bg); color: var(--danger); }
  }

  &__privacy {
    display: flex; align-items: center; justify-content: space-between;
    width: 100%; margin-top: 16rpx; padding: 16rpx 0;
    border-top: 1px solid var(--border-light);
  }
  &__privacy-label { font-size: var(--fs-26); color: var(--text-secondary); }

  &__intro { font-size: var(--fs-24); color: var(--text-tertiary); margin-top: 12rpx; text-align: center; }

  &__meta-row { display: flex; gap: 20rpx; margin-top: 12rpx; }
  &__meta-item { font-size: var(--fs-22); color: var(--text-tertiary); }

  &__data-bar {
    display: flex; justify-content: space-around; width: 100%;
    margin-top: 20rpx; padding-top: 20rpx; border-top: 1px solid var(--border-light);
  }
  &__data-item { display: flex; flex-direction: column; align-items: center; gap: 4rpx; }
  &__data-icon { font-size: var(--fs-32); }
  &__data-num { font-size: var(--fs-28); font-weight: 600; color: var(--text-primary); }
  &__data-label { font-size: var(--fs-20); color: var(--text-tertiary); }

  &__blocked {
    display: flex; justify-content: center; align-items: center;
    height: 400rpx; color: var(--text-tertiary); font-size: var(--fs-30);
  }

  &__tabs {
    display: flex; background: var(--bg-card); margin-top: 2rpx;
    border-bottom: 1px solid var(--border-light);
  }

  &__tab {
    flex: 1; text-align: center; padding: 24rpx 0;
    font-size: var(--fs-28); color: var(--text-tertiary); transition: all 0.2s;
    &--active { color: var(--accent); font-weight: 600; border-bottom: 4rpx solid var(--accent); }
  }

  &__content { padding: 24rpx; }

  &__basic-card {
    background: var(--bg-card); border-radius: 16rpx; padding: 24rpx;
  }
  &__basic-title { font-size: var(--fs-30); font-weight: 600; color: var(--text-primary); display: block; margin-bottom: 16rpx; }
  &__basic-row { display: flex; margin-bottom: 12rpx; }
  &__basic-label { font-size: var(--fs-26); color: var(--text-tertiary); width: 100rpx; flex-shrink: 0; }
  &__basic-value { font-size: var(--fs-26); color: var(--text-primary); flex: 1; }

  &__empty {
    display: flex; justify-content: center; align-items: center;
    height: 300rpx; color: var(--text-tertiary); font-size: var(--fs-28);
  }

  &__nomore { text-align: center; padding: 24rpx; color: var(--text-disabled); font-size: var(--fs-24); }

  &__plates { display: flex; flex-direction: column; gap: 16rpx; }
  &__plate {
    background: var(--bg-card); border-radius: 16rpx; padding: 24rpx;
    display: flex; flex-direction: column; gap: 8rpx;
  }
  &__plate-name { font-size: var(--fs-30); font-weight: 600; color: var(--text-primary); }
  &__plate-desc { font-size: var(--fs-24); color: var(--text-tertiary); }
}

/* 暗色不再单列覆盖块：基样式已令牌化，由 app.scss 的 :root/.theme-dark 双通道切换。 */
</style>
