<template>
  <view class="mine-page">
    <CustomNavBar :title="t('我的')" transparent />
    <!-- 用户信息卡片 -->
    <view class="mine-page__profile">
      <template v-if="auth.isAuthenticated">
        <view class="mine-page__avatar">
          <image v-if="auth.user?.avatarUrl" class="mine-page__avatar-img" :src="auth.user.avatarUrl" mode="aspectFill" />
          <text v-else class="mine-page__avatar-default">{{ auth.user?.nickname?.[0] || t('肥') }}</text>
        </view>
        <view class="mine-page__info">
          <view class="mine-page__name-row">
            <text class="mine-page__nickname">{{ auth.user?.nickname || t('校园用户') }}</text>
            <view v-if="levelInfo" class="mine-page__badge">
              <text class="mine-page__badge-icon">{{ levelInfo.icon }}</text>
              <text class="mine-page__badge-text">Lv.{{ levelInfo.level }} {{ levelInfo.title }}</text>
            </view>
          </view>
          <text class="mine-page__score">{{ t('积分') }}: {{ auth.user?.score || 0 }}</text>
          <!-- 等级进度条 -->
          <view v-if="levelInfo && !levelInfo.maxLevel" class="mine-page__progress">
            <view class="mine-page__progress-bar">
              <view class="mine-page__progress-fill" :style="{ width: levelInfo.progressPercent + '%' }" />
            </view>
            <text class="mine-page__progress-text">{{ t('还差') }} {{ levelInfo.nextLevelNeeded }} {{ t('积分升级') }}</text>
          </view>
          <view v-else-if="levelInfo && levelInfo.maxLevel" class="mine-page__max-level">
            <text>🏆 {{ t('已达到最高等级') }}</text>
          </view>
        </view>
      </template>
      <template v-else>
        <view class="mine-page__avatar"><text class="mine-page__avatar-default">?</text></view>
        <view class="mine-page__info">
          <button class="mine-page__login-btn" @tap="goLogin">{{ t('点击登录') }}</button>
        </view>
      </template>
    </view>
    <!-- K1: 成就徽章 -->
    <view v-if="auth.isAuthenticated && achievements.length > 0" class="mine-page__achievements">
      <text class="mine-page__achievements-title">🏆 {{ t('成就徽章') }}</text>
      <scroll-view scroll-x class="mine-page__achievements-scroll">
        <view
          v-for="badge in achievements"
          :key="badge.id"
          :class="['mine-page__badge', { 'mine-page__badge--locked': !badge.unlocked }]"
        >
          <text class="mine-page__badge-icon">{{ badge.icon }}</text>
          <text class="mine-page__badge-name">{{ badge.name }}</text>
          <text class="mine-page__badge-desc">{{ badge.desc }}</text>
        </view>
      </scroll-view>
    </view>
    <!-- Z1: 签到卡片 -->
    <view v-if="auth.isAuthenticated" class="mine-page__checkin">
      <view class="mine-page__checkin-info">
        <view class="mine-page__checkin-streak">
          <text class="mine-page__checkin-streak-num">{{ checkinStreak }}</text>
          <text class="mine-page__checkin-streak-label">{{ t('连续签到') }}</text>
        </view>
        <view class="mine-page__checkin-days">
          <view
            v-for="(day, i) in checkinWeek"
            :key="i"
            :class="['mine-page__checkin-day', { 'mine-page__checkin-day--done': day.checked, 'mine-page__checkin-day--today': day.isToday }]"
          >
            <text class="mine-page__checkin-day-label">{{ day.label }}</text>
            <text class="mine-page__checkin-day-icon">{{ day.checked ? '✓' : '·' }}</text>
          </view>
        </view>
      </view>
      <button
        :class="['mine-page__checkin-btn', { 'mine-page__checkin-btn--done': checkinDone }]"
        :disabled="checkinDone"
        @tap="handleCheckin"
      >{{ checkinDone ? t('已签到') : t('签到') }}</button>
    </view>

    <!-- 功能列表 -->
    <view class="mine-page__menu">
      <view v-for="item in menuItems" :key="item.text" class="mine-page__menu-item" @tap="() => item.url && Taro.navigateTo({ url: item.url })">
        <text style="font-size: 40rpx">{{ item.icon }}</text>
        <text class="mine-page__menu-text">{{ item.text }}</text>
        <text class="mine-page__menu-arrow">›</text>
      </view>
    </view>

    <!-- 内容 Tab: 我的发布 / 收藏 / 点赞 -->
    <view v-if="auth.isAuthenticated" class="mine-page__content">
      <view class="mine-page__content-tabs">
        <text
          v-for="tab in contentTabs"
          :key="tab.value"
          :class="['mine-page__content-tab', { 'mine-page__content-tab--active': activeTab === tab.value }]"
          @tap="switchTab(tab.value)"
        >{{ tab.label }}</text>
      </view>
      <view v-if="tabLoading" class="mine-page__tab-loading">
        <Skeleton :loading="true" type="post-list" :count="3" />
      </view>
      <view v-else-if="tabContents.length > 0" class="mine-page__tab-list">
        <view
          v-for="item in tabContents"
          :key="item.contentId"
          class="mine-page__tab-item"
          @tap="goDetail(item.contentId)"
        >
          <text class="mine-page__tab-item-title">{{ item.title }}</text>
          <view class="mine-page__tab-item-meta">
            <text>❤ {{ item.upNum || 0 }}</text>
            <text>💬 {{ item.commentNum || 0 }}</text>
            <text v-if="item.plateName" class="mine-page__tab-item-plate">{{ item.plateName }}</text>
          </view>
        </view>
      </view>
      <view v-else class="mine-page__tab-empty">
        <text style="font-size: 60rpx">{{ activeTab === 'posts' ? '📝' : activeTab === 'collects' ? '🔖' : '❤️' }}</text>
        <text class="mine-page__tab-empty-text">{{ activeTab === 'posts' ? t('还没有发布过帖子') : activeTab === 'collects' ? t('还没有收藏过帖子') : t('还没有点赞过帖子') }}</text>
      </view>
    </view>
    <view v-if="auth.isAuthenticated" class="mine-page__logout">
      <button class="mine-page__logout-btn" @tap="handleLogout">{{ t('退出登录') }}</button>
    </view>
  </view>
</template>

<script setup lang="ts">
import Taro, { useDidShow, usePullDownRefresh } from '@tarojs/taro'
import { ref } from 'vue'
import CustomNavBar from '@/components/CustomNavBar.vue'
import Skeleton from '@/components/Skeleton.vue'
import { useAuthStore } from '@/stores/auth'
import { userApi, contentApi, userLevelApi } from '@/services/api'
import type { LevelInfo as UserLevelInfo, BadgeDetail, BadgeItem } from '@/services/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const auth = useAuthStore()

// 内容 Tab
interface TabContent {
  contentId: string
  title: string
  upNum?: number
  commentNum?: number
  plateName?: string
}
const contentTabs = [
  { label: t('我的发布'), value: 'posts' as const },
  { label: t('我的收藏'), value: 'collects' as const },
  { label: t('我的点赞'), value: 'likes' as const },
]
const activeTab = ref<'posts' | 'collects' | 'likes'>('posts')
const tabContents = ref<TabContent[]>([])
const tabLoading = ref(false)
// 修复: 请求 ID 追踪，防止快速切换 tab 时旧请求覆盖新数据
let tabRequestId = 0

const loadTabContents = async () => {
  if (!auth.user?.id) return
  // 修复: 竞态条件防护
  const currentRequestId = ++tabRequestId
  tabLoading.value = true
  try {
    if (activeTab.value === 'posts') {
      const res = await contentApi.getUserContents(auth.user.id, { page: 1, pageSize: 10 })
      if (currentRequestId !== tabRequestId) return
      tabContents.value = (res.list || []) as unknown as TabContent[]
    } else if (activeTab.value === 'collects') {
      const res = await contentApi.getMyCollects(1, 10)
      if (currentRequestId !== tabRequestId) return
      tabContents.value = (res.list || []) as unknown as TabContent[]
    } else {
      const res = await contentApi.getMyLikes(1, 10)
      if (currentRequestId !== tabRequestId) return
      tabContents.value = (res.list || []) as unknown as TabContent[]
    }
  } catch { if (currentRequestId === tabRequestId) tabContents.value = [] } finally { if (currentRequestId === tabRequestId) tabLoading.value = false }
}

const switchTab = (tab: 'posts' | 'collects' | 'likes') => {
  activeTab.value = tab
  loadTabContents()
}

const goDetail = (id: string) => {
  // 修复: id 参数校验，防止 URL 注入
  if (id && /^[a-zA-Z0-9\-_]+$/.test(id)) {
    Taro.navigateTo({ url: `/pages/content-detail/index?id=${id}` })
  }
}

// 用户等级信息 — P2-11: 改用新的 userLevelApi
interface LevelInfo {
  level: number
  title: string
  icon: string
  currentScore: number
  progressPercent: number
  nextLevelNeeded: number
  maxLevel: boolean
}
const levelInfo = ref<LevelInfo | null>(null)

const loadLevelInfo = async () => {
  if (!auth.isAuthenticated) return
  try {
    const res = await userLevelApi.getMyLevelInfo()
    const apiData = res as unknown as UserLevelInfo
    const maxLevel = apiData.nextLevel === null
    levelInfo.value = {
      level: apiData.level,
      title: apiData.levelTitle || '',
      icon: '🎖️',
      currentScore: apiData.growthValue || 0,
      progressPercent: apiData.progressPercent || 0,
      nextLevelNeeded: maxLevel ? 0 : ((apiData.nextLevelGrowth || 0) - apiData.growthValue),
      maxLevel,
    }
  } catch { /* ignore */ }
}

// K1: 成就徽章 — P2-12: 改用新的 userLevelApi
interface Achievement {
  id: string
  name: string
  icon: string
  desc: string
  unlocked: boolean
  category: string
}
const achievements = ref<Achievement[]>([])

const loadAchievements = async () => {
  if (!auth.isAuthenticated) return
  try {
    const res = await userLevelApi.getMyBadges() as unknown as BadgeDetail
    const earned = (res.earned || []) as BadgeItem[]
    const unearned = (res.unearned || []) as BadgeItem[]
    achievements.value = [
      ...earned.map((b: BadgeItem) => ({
        id: b.id, name: b.name, icon: '🏅', desc: b.description || '', unlocked: true, category: b.category,
      })),
      ...unearned.map((b: BadgeItem) => ({
        id: b.id, name: b.name, icon: '🔒', desc: b.description || '', unlocked: false, category: b.category,
      })),
    ]
  } catch { /* ignore */ }
}

// Z1: 签到功能
const checkinStreak = ref(0)
const checkinDone = ref(false)
const checkinWeek = ref<{ label: string; checked: boolean; isToday: boolean }[]>([])
const weekdayLabels = ['一', '二', '三', '四', '五', '六', '日']
const initCheckinWeek = () => {
  const today = new Date().getDay()
  const todayIdx = today === 0 ? 6 : today - 1
  checkinWeek.value = weekdayLabels.map((label, i) => ({
    label,
    checked: false,
    isToday: i === todayIdx,
  }))
}
const handleCheckin = async () => {
  try {
    const res = await userApi.checkIn() as unknown as { points?: number }
    checkinDone.value = true
    checkinStreak.value++
    // 更新本周签到状态
    const today = new Date().getDay()
    const todayIdx = today === 0 ? 6 : today - 1
    if (checkinWeek.value[todayIdx]) checkinWeek.value[todayIdx].checked = true
    Taro.showToast({ title: t('签到成功') + ` +${res?.points || 1}`, icon: 'success' })
  } catch {
    Taro.showToast({ title: t('签到失败'), icon: 'none' })
  }
}
const loadCheckinStatus = async () => {
  try {
    const res = await userApi.getCheckinStatus() as unknown as { streak: number; checkedToday: boolean; weekChecked: boolean[] }
    checkinStreak.value = res.streak || 0
    checkinDone.value = res.checkedToday || false
    if (res.weekChecked) {
      res.weekChecked.forEach((checked, i) => {
        if (checkinWeek.value[i]) checkinWeek.value[i].checked = checked
      })
    }
  } catch { /* ignore */ }
}

useDidShow(() => { loadLevelInfo(); loadTabContents(); initCheckinWeek(); loadCheckinStatus(); loadAchievements() })

// BUG-19修复: app.config.ts 全局 enablePullDownRefresh: true 且本页未覆写关闭，
// 此前无 usePullDownRefresh 处理器，下拉刷新动画永不停止
usePullDownRefresh(() => {
  Promise.all([
    loadLevelInfo(),
    loadTabContents(),
    loadCheckinStatus(),
    loadAchievements(),
  ]).finally(() => Taro.stopPullDownRefresh())
})

const menuItems = [
  { icon: '🛵', text: t('跑腿大厅'), url: '/package_errand/pages/errand-list/index' },
  { icon: '🛍️', text: t('二手交易'), url: '/package_trade/pages/secondhand/index' },
  { icon: '📦', text: t('交易中心'), url: '/package_trade/pages/secondhand/my-center' },
  { icon: '🎉', text: t('组局'), url: '/package_trade/pages/party-list/index' },
  { icon: '🤖', text: t('AI助手'), url: '/package_ai/pages/ai-chat/index' },
  { icon: '📅', text: t('课程表'), url: '/package_schedule/pages/schedule/index' },
  { icon: '📊', text: t('评分系统'), url: '/package_rating/pages/category-list/index' },
  { icon: '🌐', text: t('跨校广场'), url: '/package_cross/pages/square/index' },
  { icon: '💰', text: t('悬赏大厅'), url: '/package_misc/pages/reward/index' },
  { icon: '🔥', text: t('热帖榜'), url: '/package_misc/pages/hot-posts/index' },
  { icon: '🏷️', text: t('板块广场'), url: '/package_misc/pages/plate-list/index' },
  { icon: '⏰', text: t('打卡活动'), url: '/package_misc/pages/clock-in/index' },
  { icon: '🎁', text: t('积分兑换'), url: '/package_misc/pages/exchange-center/index' },
  { icon: '🎉', text: t('活动中心'), url: '/package_misc/pages/activity-list/index' },
  { icon: '📋', text: t('我的发布'), url: '/pages/my-posts/index' },
  { icon: '❤️', text: t('我的关注'), url: '/pages/my-follow/index' },
  { icon: '👥', text: t('我的粉丝'), url: '/pages/my-fans/index' },
  { icon: '🎓', text: t('校友认证'), url: '/package_misc/pages/verify/index' },
  { icon: '💳', text: t('增值服务'), url: '/package_misc/pages/recharge/index' },
  { icon: '🏫', text: t('切换学校'), url: '/package_misc/pages/change-school/index' },
  { icon: '⚙️', text: t('设置'), url: '/pages/settings/index' },
  { icon: 'ℹ️', text: t('关于我们'), url: '/package_misc/pages/about/index' },
]

const goLogin = () => Taro.navigateTo({ url: '/pages/login/index' })
const handleLogout = () => {
  Taro.showModal({
    title: t('提示'), content: t('确定退出登录吗？'),
    success: (res) => { if (res.confirm) { auth.logout(); Taro.showToast({ title: t('已退出'), icon: 'success' }) } },
  })
}
</script>

<style lang="scss">
.mine-page {
  min-height: 100vh; background: #f5f5f5;
  &__profile { display: flex; align-items: center; padding: 32rpx 24rpx; background: linear-gradient(135deg, #4f46e5, #7c3aed); }
  &__avatar { width: 100rpx; height: 100rpx; border-radius: 50%; background: rgba(255,255,255,0.3); display: flex; align-items: center; justify-content: center; overflow: hidden; }
  &__avatar-img { width: 100%; height: 100%; }
  &__avatar-default { font-size: 40rpx; color: #fff; font-weight: 600; }
  &__info { margin-left: 24rpx; display: flex; flex-direction: column; gap: 8rpx; flex: 1; }
  &__name-row { display: flex; align-items: center; gap: 12rpx; flex-wrap: wrap; }
  &__nickname { font-size: 34rpx; font-weight: 600; color: #fff; }
  &__badge { display: inline-flex; align-items: center; gap: 4rpx; background: rgba(255,255,255,0.25); border-radius: 20rpx; padding: 4rpx 16rpx; }
  &__badge-icon { font-size: 24rpx; }
  &__badge-text { font-size: 22rpx; color: #fff; font-weight: 600; }
  &__score { font-size: 24rpx; color: rgba(255,255,255,0.8); }
  &__progress { margin-top: 8rpx; }
  &__progress-bar { height: 12rpx; background: rgba(255,255,255,0.2); border-radius: 6rpx; overflow: hidden; }
  &__progress-fill { height: 100%; background: linear-gradient(90deg, #fbbf24, #f59e0b); border-radius: 6rpx; transition: width 0.6s ease; }
  &__progress-text { font-size: 20rpx; color: rgba(255,255,255,0.7); margin-top: 4rpx; display: block; }
  &__max-level { margin-top: 8rpx; font-size: 22rpx; color: #fbbf24; }
  &__login-btn { font-size: 28rpx; color: #fff; background: transparent; border: 1px solid rgba(255,255,255,0.5); border-radius: 30rpx; padding: 8rpx 32rpx; }
  &__checkin {
    margin: 24rpx; background: linear-gradient(135deg, #667eea, #764ba2);
    border-radius: 16rpx; padding: 24rpx; display: flex; align-items: center; justify-content: space-between;
  }
  &__checkin-info { display: flex; align-items: center; gap: 32rpx; }
  &__checkin-streak { display: flex; flex-direction: column; align-items: center; }
  &__checkin-streak-num { font-size: 48rpx; font-weight: 700; color: #fff; }
  &__checkin-streak-label { font-size: 20rpx; color: rgba(255,255,255,0.8); }
  &__checkin-days { display: flex; gap: 8rpx; }
  &__checkin-day {
    width: 56rpx; height: 56rpx; border-radius: 50%; background: rgba(255,255,255,0.2);
    display: flex; flex-direction: column; align-items: center; justify-content: center;
    &--done { background: rgba(255,255,255,0.5); }
    &--today { border: 2rpx solid #fff; }
  }
  &__checkin-day-label { font-size: 18rpx; color: rgba(255,255,255,0.8); }
  &__checkin-day-icon { font-size: 22rpx; color: #fff; font-weight: 600; }
  &__checkin-btn {
    font-size: 26rpx; padding: 16rpx 40rpx; border-radius: 32rpx; border: none;
    background: #fff; color: #764ba2; font-weight: 600; line-height: 1.5;
    &--done { background: rgba(255,255,255,0.3); color: rgba(255,255,255,0.6); }
  }

  &__menu { margin: 24rpx; background: #fff; border-radius: 16rpx; overflow: hidden; }
  &__menu-item { display: flex; align-items: center; padding: 24rpx; border-bottom: 1rpx solid #f5f5f5; }
  &__menu-text { flex: 1; margin-left: 16rpx; font-size: 28rpx; color: #333; }
  &__menu-arrow { font-size: 32rpx; color: #ccc; }
  &__logout { margin: 32rpx 24rpx; }
  &__logout-btn { width: 100%; height: 88rpx; border-radius: 44rpx; background: #fff; color: #ff4d4f; font-size: 30rpx; border: none; }
  &__content { margin: 24rpx; background: #fff; border-radius: 16rpx; overflow: hidden; }
  &__content-tabs { display: flex; border-bottom: 1rpx solid #f0f0f0; }
  &__content-tab { flex: 1; text-align: center; padding: 24rpx 0; font-size: 28rpx; color: #999; position: relative; }
  &__content-tab--active { color: #4f46e5; font-weight: 600; &::after { content: ''; position: absolute; bottom: 0; left: 50%; transform: translateX(-50%); width: 48rpx; height: 4rpx; background: #4f46e5; border-radius: 2rpx; } }
  &__tab-loading { padding: 16rpx; }
  &__tab-list { padding: 0 24rpx; }
  &__tab-item { padding: 24rpx 0; border-bottom: 1rpx solid #f5f5f5; }
  &__tab-item-title { font-size: 28rpx; color: #333; display: block; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  &__tab-item-meta { display: flex; gap: 24rpx; margin-top: 8rpx; font-size: 22rpx; color: #999; }
  &__tab-item-plate { color: #4f46e5; }
  &__tab-empty { display: flex; flex-direction: column; align-items: center; padding: 80rpx 0; }
  &__tab-empty-text { font-size: 26rpx; color: #999; margin-top: 16rpx; }
  &__achievements { margin: 24rpx; background: #fff; border-radius: 16rpx; padding: 24rpx; }
  &__achievements-title { font-size: 28rpx; font-weight: 600; color: #333; display: block; margin-bottom: 16rpx; }
  &__achievements-scroll { white-space: nowrap; }
  &__badge { display: inline-flex; flex-direction: column; align-items: center; width: 160rpx; margin-right: 16rpx; padding: 20rpx 8rpx; background: #f9f9ff; border-radius: 12rpx; vertical-align: top; }
  &__badge--locked { opacity: 0.4; filter: grayscale(1); }
  &__badge-icon { font-size: 48rpx; }
  &__badge-name { font-size: 22rpx; font-weight: 600; color: #333; margin-top: 8rpx; text-align: center; }
  &__badge-desc { font-size: 18rpx; color: #999; margin-top: 4rpx; text-align: center; white-space: normal; }
}

@media (prefers-color-scheme: dark) {
  .mine-page {
    background: #121212;
    &__menu { background: #1e1e1e; }
    &__menu-item { border-bottom-color: #333; }
    &__menu-text { color: #ccc; }
    &__logout-btn { background: #1e1e1e; }
    &__content { background: #1e1e1e; }
    &__content-tabs { border-bottom-color: #333; }
    &__content-tab { color: #666; }
    &__content-tab--active { color: #818cf8; &::after { background: #818cf8; } }
    &__tab-item { border-bottom-color: #333; }
    &__tab-item-title { color: #ccc; }
    &__tab-item-meta { color: #888; }
    &__tab-item-plate { color: #818cf8; }
    &__tab-empty-text { color: #888; }
    &__achievements { background: #1e1e1e; }
    &__achievements-title { color: #f5f5f5; }
    &__badge { background: #2a2a2a; }
    &__badge-name { color: #ccc; }
    &__badge-desc { color: #666; }
  }
}
</style>
