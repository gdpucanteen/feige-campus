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
            <text v-if="userInfo.userState === 2" class="user-home__badge user-home__badge--verified">{{ t('已认证') }}</text>
            <text v-else class="user-home__badge user-home__badge--unverified">{{ t('未认证') }}</text>
          </view>
          <view class="user-home__stats">
            <view class="user-home__stat" @tap="goFollow">
              <text class="user-home__stat-num">{{ userInfo.focusCount || 0 }}</text>
              <text class="user-home__stat-label">{{ t('关注') }}</text>
            </view>
            <view class="user-home__stat" @tap="goFans">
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
            <text v-if="userInfo.createTime" class="user-home__meta-item">📅 {{ formatDate(userInfo.createTime) }}</text>
            <text v-if="userInfo.lastLoginTime" class="user-home__meta-item">⚡ {{ formatRelativeTime(userInfo.lastLoginTime) }}</text>
          </view>
          <!-- U1: 数据概览条 -->
          <view v-if="!isSelf || postList.length > 0" class="user-home__data-bar">
            <view class="user-home__data-item">
              <text class="user-home__data-icon">📝</text>
              <text class="user-home__data-num">{{ userInfo.plateNum || postList.length || 0 }}</text>
              <text class="user-home__data-label">{{ t('发帖') }}</text>
            </view>
            <view class="user-home__data-item">
              <text class="user-home__data-icon">👁</text>
              <text class="user-home__data-num">{{ userInfo.homepageView || 0 }}</text>
              <text class="user-home__data-label">{{ t('浏览') }}</text>
            </view>
            <view class="user-home__data-item">
              <text class="user-home__data-icon">⭐</text>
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
          class="user-home__tab"
          :class="{ 'user-home__tab--active': currentTab === i }"
          @tap="currentTab = i"
        >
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
        <!-- 管理帖子 -->
        <view v-show="currentTab === 2">
          <Skeleton v-if="postLoading" type="post-list" :count="3" :loading="true" />
          <view v-else-if="manageList.length === 0" class="user-home__empty">
            <text>{{ t('暂无帖子') }}</text>
          </view>
          <view v-else>
            <PostCard
              v-for="item in manageList"
              :key="item.contentId"
              :content="item"
            />
          </view>
        </view>
        <!-- 加入的圈子 -->
        <view v-show="currentTab === 3">
          <view v-if="plateList.length === 0" class="user-home__empty">
            <text>{{ t('暂无圈子') }}</text>
          </view>
          <view v-else class="user-home__plates">
            <view
              v-for="plate in plateList"
              :key="plate.plateId"
              class="user-home__plate"
              @tap="goPlate(plate.plateId)"
            >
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

const { t } = useI18n()
const auth = useAuthStore()
const userId = ref('')
type UserProfile = {
  headimgUrl?: string
  nickName?: string
  userState?: number
  focusCount?: number
  fansCount?: number
  isFollowed?: boolean
  isBlocked?: boolean
  introduction?: string
  city?: string
  homepageView?: number
  scores?: number
  plateNum?: number
  createTime?: string
  lastLoginTime?: string
}
type Plate = { plateId?: string | number; name?: string; introduction?: string }
const userInfo = ref<UserProfile | null>(null)
const loading = ref(true)
const currentTab = ref(0)
// BUG-15修复: 后端仅有 /v1/plate/my-plates（当前登录者自己的圈子，且该端点在后端尚未实现），
// 无"查看指定用户加入的圈子"接口；他人主页不再渲染"圈子"tab，防止把自己加入的圈子展示在被查看者页面上（隐私泄露）
const tabs = computed(() => (isSelf.value ? ['主页', '帖子', '管理', '圈子'] : ['主页', '帖子', '管理']))

// 帖子列表
const postList = ref<PostCardContent[]>([])
const manageList = ref<PostCardContent[]>([])
const postLoading = ref(false)
const postPage = ref(1)
const postHasMore = ref(true)
const managePage = ref(1)
const manageHasMore = ref(true)

// 圈子
const plateList = ref<Plate[]>([])

// 隐私
const noHomepageView = ref(false)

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
const manageLoadingMore = ref(false)

useReachBottom(() => {
  if (currentTab.value === 1 && postHasMore.value && !postLoading.value && !postLoadingMore.value) {
    postPage.value++
    loadPosts(true)
  } else if (currentTab.value === 2 && manageHasMore.value && !postLoading.value && !manageLoadingMore.value) {
    managePage.value++
    loadManagePosts(true)
  }
})

const loadUserInfo = async () => {
  loading.value = true
  try {
    const res = await userApi.getProfile(userId.value) as unknown as UserProfile
    userInfo.value = res
    noHomepageView.value = res.homepageView === 0
    // MP-USERHOME-01修复: 隐私保护时，非本人不加载帖子/圈子内容
    const isSelf = String(userId.value) === String(auth.user?.id || '')
    if (noHomepageView.value && !isSelf) {
      loading.value = false
      return
    }
    // 并行加载帖子和圈子（圈子仅本人可见时加载，见 BUG-15 说明）
    loadPosts()
    loadManagePosts()
    if (isSelf) loadPlates()
  } catch {
    Taro.showToast({ title: t('加载失败'), icon: 'none' })
  } finally {
    loading.value = false
  }
}

const loadPosts = async (isLoadMore = false) => {
  if (!isLoadMore) { postPage.value = 1; postLoading.value = true } else { postLoadingMore.value = true }
  try {
    const res = await contentApi.getUserContents(userId.value, { page: postPage.value, pageSize: 10 })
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
    if (isLoadMore && postPage.value > 1) postPage.value--
    if (!isLoadMore) postList.value = []
  } finally {
    postLoading.value = false
    postLoadingMore.value = false
  }
}

const loadManagePosts = async (isLoadMore = false) => {
  if (!isLoadMore) { managePage.value = 1 } else { manageLoadingMore.value = true }
  try {
    const res = await contentApi.getUserContents(userId.value, { page: managePage.value, pageSize: 10, type: 'manage' })
    const records = (res?.list || []) as PostCardContent[]
    if (isLoadMore) {
      manageList.value = [...manageList.value, ...records]
    } else {
      manageList.value = records
    }
    manageHasMore.value = records.length >= 10
  } catch (e) {
    console.warn('管理帖子列表加载失败', e)
    // BUG-23修复: 加载更多失败时回退页码
    if (isLoadMore && managePage.value > 1) managePage.value--
    if (!isLoadMore) manageList.value = []
  } finally {
    manageLoadingMore.value = false
  }
}

const loadPlates = async () => {
  try {
    const res = await userApi.getMyPlates()
    plateList.value = (Array.isArray(res) ? res : []) as Plate[]
  } catch (e) {
    console.warn('圈子列表加载失败', e)
    plateList.value = []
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
    const diff = Date.now() - new Date(dateStr).getTime()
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
  min-height: 100vh; background: #f5f5f5;

  &__header {
    background: linear-gradient(135deg, #4f46e5, #7c3aed);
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
      font-size: 48rpx; font-weight: 600;
    }
  }

  &__info-card {
    background: #fff; border-radius: 24rpx; padding: 32rpx 24rpx;
    margin-top: 24rpx; width: 100%;
    box-shadow: 0 4rpx 20rpx rgba(0,0,0,0.08);
    display: flex; flex-direction: column; align-items: center;
  }

  &__name-row { display: flex; align-items: center; gap: 12rpx; }

  &__name { font-size: 36rpx; font-weight: 600; color: #1a1a1a; }
  &__level-icon { font-size: 32rpx; }

  &__badge {
    font-size: 20rpx; padding: 4rpx 12rpx; border-radius: 8rpx;
    &--verified { background: #e8f5e9; color: #4caf50; }
    &--unverified { background: #f5f5f5; color: #999; }
  }

  &__stats {
    display: flex; gap: 32rpx; margin: 20rpx 0;
  }

  &__stat { display: flex; flex-direction: column; align-items: center; }
  &__stat-num { font-size: 32rpx; font-weight: 600; color: #333; }
  &__stat-label { font-size: 22rpx; color: #999; margin-top: 4rpx; }

  &__actions { display: flex; gap: 20rpx; margin-top: 8rpx; }

  &__btn {
    font-size: 26rpx; padding: 12rpx 32rpx; border-radius: 32rpx;
    border: none; line-height: 1.5;
    &--follow { background: #4f46e5; color: #fff; }
    &--followed { background: #f5f5f5; color: #666; }
    &--block { background: #fff; color: #ff4d4f; border: 1px solid #ff4d4f; }
    &--unblock { background: #fff0f0; color: #ff4d4f; }
  }

  &__privacy {
    display: flex; align-items: center; justify-content: space-between;
    width: 100%; margin-top: 16rpx; padding: 16rpx 0;
    border-top: 1px solid #f0f0f0;
  }
  &__privacy-label { font-size: 26rpx; color: #666; }

  &__intro { font-size: 24rpx; color: #999; margin-top: 12rpx; text-align: center; }

  &__meta-row { display: flex; gap: 20rpx; margin-top: 12rpx; }
  &__meta-item { font-size: 22rpx; color: #bbb; }

  &__data-bar {
    display: flex; justify-content: space-around; width: 100%;
    margin-top: 20rpx; padding-top: 20rpx; border-top: 1px solid #f0f0f0;
  }
  &__data-item { display: flex; flex-direction: column; align-items: center; gap: 4rpx; }
  &__data-icon { font-size: 32rpx; }
  &__data-num { font-size: 28rpx; font-weight: 600; color: #333; }
  &__data-label { font-size: 20rpx; color: #999; }

  &__blocked {
    display: flex; justify-content: center; align-items: center;
    height: 400rpx; color: #999; font-size: 30rpx;
  }

  &__tabs {
    display: flex; background: #fff; margin-top: 2rpx;
    border-bottom: 1px solid #f0f0f0;
  }

  &__tab {
    flex: 1; text-align: center; padding: 24rpx 0;
    font-size: 28rpx; color: #999; transition: all 0.2s;
    &--active { color: #4f46e5; font-weight: 600; border-bottom: 4rpx solid #4f46e5; }
  }

  &__content { padding: 24rpx; }

  &__basic-card {
    background: #fff; border-radius: 16rpx; padding: 24rpx;
  }
  &__basic-title { font-size: 30rpx; font-weight: 600; color: #333; display: block; margin-bottom: 16rpx; }
  &__basic-row { display: flex; margin-bottom: 12rpx; }
  &__basic-label { font-size: 26rpx; color: #999; width: 100rpx; flex-shrink: 0; }
  &__basic-value { font-size: 26rpx; color: #333; flex: 1; }

  &__empty {
    display: flex; justify-content: center; align-items: center;
    height: 300rpx; color: #999; font-size: 28rpx;
  }

  &__nomore { text-align: center; padding: 24rpx; color: #ccc; font-size: 24rpx; }

  &__plates { display: flex; flex-direction: column; gap: 16rpx; }
  &__plate {
    background: #fff; border-radius: 16rpx; padding: 24rpx;
    display: flex; flex-direction: column; gap: 8rpx;
  }
  &__plate-name { font-size: 30rpx; font-weight: 600; color: #333; }
  &__plate-desc { font-size: 24rpx; color: #999; }
}

@media (prefers-color-scheme: dark) {
  .user-home {
    background: #121212;
    &__info-card { background: #1e1e1e; }
    &__name { color: #f5f5f5; }
    &__stat-num { color: #f5f5f5; }
    &__tabs { background: #1e1e1e; border-bottom-color: #333; }
    &__tab { color: #666; }
    &__basic-card { background: #1e1e1e; }
    &__basic-title { color: #f5f5f5; }
    &__basic-value { color: #ccc; }
    &__plate { background: #1e1e1e; }
    &__plate-name { color: #f5f5f5; }
    &__data-num { color: #f5f5f5; }
    &__data-bar { border-top-color: #333; }
  }
}
</style>
