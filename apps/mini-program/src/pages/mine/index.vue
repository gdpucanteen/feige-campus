<template>
  <view class="mine-page">
    <CustomNavBar :title="t('我的')" />
    <!-- 用户信息卡片 -->
    <view class="mine-page__profile">
      <template v-if="auth.isAuthenticated">
        <view class="mine-page__avatar">
          <image v-if="auth.user?.avatarUrl" class="mine-page__avatar-img" :src="auth.user.avatarUrl" mode="aspectFill" lazy-load />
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
            <view class="u-inline-row"><view class="fi fi--xs fi-trophy" /><text>{{ t('已达到最高等级') }}</text></view>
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
    <!-- P1-16: 资产聚合条 — 钱包余额 / 积分 / AI 资源点（接口失败显示 —） -->
    <view v-if="auth.isAuthenticated" class="mine-page__assets">
      <view class="mine-page__asset-card t-press" hover-class="h-card" :hover-start-time="0" :hover-stay-time="90" @tap="goAsset(ASSET_ROUTES.wallet)">
        <text class="mine-page__asset-value num">{{ walletDisplay }}</text>
        <text class="mine-page__asset-label">{{ t('钱包余额') }}</text>
      </view>
      <view class="mine-page__asset-card t-press" hover-class="h-card" :hover-start-time="0" :hover-stay-time="90" @tap="goAsset(ASSET_ROUTES.score)">
        <text class="mine-page__asset-value num">{{ scoreDisplay }}</text>
        <text class="mine-page__asset-label">{{ t('积分') }}</text>
      </view>
      <view class="mine-page__asset-card t-press" hover-class="h-card" :hover-start-time="0" :hover-stay-time="90" @tap="goAsset(ASSET_ROUTES.ai)">
        <text class="mine-page__asset-value num">{{ aiDisplay }}</text>
        <text class="mine-page__asset-label">{{ t('AI资源点') }}</text>
      </view>
    </view>
    <!-- K1: 成就徽章 -->
    <view v-if="auth.isAuthenticated && achievements.length > 0" class="mine-page__achievements">
      <view class="mine-page__achievements-title u-inline-row"><view class="fi fi--xs fi-trophy" /><text>{{ t('成就徽章') }}</text></view>
      <scroll-view scroll-x class="mine-page__achievements-scroll" enhanced :show-scrollbar="false">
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

    <!-- P1-16: 功能分组菜单（内容管理/交易订单/社区互动/设置支持，路由与原 22 项一致） -->
    <view v-for="group in menuGroups" :key="group.title" class="mine-page__menu-group">
      <view class="mine-page__menu-group-title">
        <text>{{ t(group.title) }}</text>
      </view>
      <view class="mine-page__menu-grid">
        <view v-for="item in group.items" :key="item.text" class="mine-page__menu-item t-press" hover-class="h-pill" :hover-start-time="0" :hover-stay-time="80" @tap="() => item.url && Taro.navigateTo({ url: item.url })">
          <text class="mine-page__menu-icon">{{ item.icon }}</text>
          <text class="mine-page__menu-text">{{ t(item.text) }}</text>
        </view>
      </view>
    </view>

    <!-- 内容 Tab: 我的发布 / 收藏 / 点赞 -->
    <view v-if="auth.isAuthenticated" class="mine-page__content">
      <view class="mine-page__content-tabs">
        <view class="seg" style="--seg-part: 0.333333">
          <view class="seg__thumb" :style="contentSegThumbStyle" />
          <text
            v-for="tab in contentTabs"
            :key="tab.value"
            :class="['seg__item', { 'seg__item--on': activeTab === tab.value }]"
            :hover-class="activeTab === tab.value ? 'none' : 'h-pill'" :hover-stay-time="80"
            @tap="switchTab(tab.value)"
          >{{ tab.label }}</text>
        </view>
      </view>
      <view v-if="tabLoading" class="mine-page__tab-loading">
        <Skeleton :loading="true" type="post-list" :count="3" />
      </view>
      <view v-else-if="tabContents.length > 0" class="mine-page__tab-list">
        <view
          v-for="item in tabContents"
          :key="item.contentId"
          class="mine-page__tab-item t-press"
          hover-class="h-row" :hover-start-time="0" :hover-stay-time="100"
          @tap="goDetail(item.contentId)"
        >
          <text class="mine-page__tab-item-title">{{ item.title }}</text>
          <view class="mine-page__tab-item-meta">
            <view class="mine-page__tab-item-stat"><view class="fi fi--xs fi-heart" /><text class="num">{{ item.upNum || 0 }}</text></view>
            <view class="mine-page__tab-item-stat"><view class="fi fi--xs fi-comment" /><text class="num">{{ item.commentNum || 0 }}</text></view>
            <text v-if="item.plateName" class="mine-page__tab-item-plate">{{ item.plateName }}</text>
          </view>
        </view>
      </view>
      <view v-else class="mine-page__tab-empty">
        <text class="fs-60">{{ activeTab === 'posts' ? '📝' : activeTab === 'collects' ? '🔖' : '❤️' }}</text>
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
import { ref, computed } from 'vue'
import CustomNavBar from '@/components/CustomNavBar.vue'
import Skeleton from '@/components/Skeleton.vue'
import { useAuthStore } from '@/stores/auth'
import { authApi } from '@/services/api/auth'
import { userApi, contentApi, userLevelApi, walletApi, scoreApi, aiApi } from '@/services/api'
import type { LevelInfo as UserLevelInfo, BadgeDetail, BadgeItem } from '@/services/api'
import { useI18n } from 'vue-i18n'
import { MENU_GROUPS, ASSET_ROUTES, formatAssetValue } from './mine-menu'

const { t } = useI18n()
const auth = useAuthStore()

// P1-16: 四组菜单（深链路径与原平铺 22 项完全一致）
const menuGroups = MENU_GROUPS

// ==================== P1-16: 资产聚合条 ====================
/** null = 接口失败/未加载，展示 "—" */
const walletBalance = ref<number | null>(null)
const scoreBalance = ref<number | null>(null)
const aiBalance = ref<number | null>(null)

const walletDisplay = computed(() => formatAssetValue(walletBalance.value, (v) => v.toFixed(2)))
const scoreDisplay = computed(() => formatAssetValue(scoreBalance.value))
const aiDisplay = computed(() => formatAssetValue(aiBalance.value))

const loadAssets = () => {
  if (!auth.isAuthenticated) return
  // 三个接口彼此独立，任一失败该卡显示 "—"，不互相阻塞
  walletApi.balance().then((v) => {
    const n = Number(v)
    walletBalance.value = Number.isFinite(n) ? n : null
  }).catch(() => { walletBalance.value = null })
  scoreApi.balance().then((v) => {
    const n = Number(v)
    scoreBalance.value = Number.isFinite(n) ? n : null
  }).catch(() => { scoreBalance.value = null })
  aiApi.getToken().then((v) => {
    const n = Number(v?.balance)
    aiBalance.value = Number.isFinite(n) ? n : null
  }).catch(() => { aiBalance.value = null })
}

const goAsset = (url: string) => {
  Taro.navigateTo({ url })
}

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
const contentSegThumbStyle = computed(
  () => `transform: translateX(${Math.max(0, contentTabs.findIndex(tab => tab.value === activeTab.value)) * 100}%)`)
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

useDidShow(() => {
  loadLevelInfo()
  loadTabContents()
  initCheckinWeek()
  loadCheckinStatus()
  loadAchievements()
  loadAssets()
})

// BUG-19修复: app.config.ts 全局 enablePullDownRefresh: true 且本页未覆写关闭，
// 此前无 usePullDownRefresh 处理器，下拉刷新动画永不停止
usePullDownRefresh(() => {
  Promise.all([
    loadLevelInfo(),
    loadTabContents(),
    loadCheckinStatus(),
    loadAchievements(),
    Promise.resolve().then(loadAssets),
  ]).finally(() => Taro.stopPullDownRefresh())
})

const goLogin = () => Taro.navigateTo({ url: '/pages/login/index' })
const handleLogout = () => {
  Taro.showModal({
    title: t('提示'), content: t('确定退出登录吗？'),
    success: (res) => {
      if (res.confirm) {
        // E1修复: 主动登出先通知服务端吊销 token（黑名单 access + 删 refresh），
        // 必须在本地清 token 前发起；失败不阻塞本地登出
        if (auth.isAuthenticated) {
          authApi.logout().catch(() => {
            console.warn('[Auth] 服务端登出失败，已保留本地登出')
          })
        }
        auth.logout()
        Taro.showToast({ title: t('已退出'), icon: 'success' })
      }
    },
  })
}
</script>

<style lang="scss">
/*
 * P1-16: 布局全部走 app.scss 的 theme token（--bg-card / --text 系 / --border 系 / --accent 等），
 * 暗色模式由 :root media query + app.vue 根节点 .theme-dark class 自动切换，
 * 本页不再维护独立的 prefers-color-scheme 覆盖块。
 */
.mine-page {
  min-height: 100vh; background: var(--bg-primary);
  &__profile { display: flex; align-items: center; padding: 32rpx 24rpx; background: linear-gradient(135deg, var(--accent), var(--secondary)); }
  &__avatar { width: 100rpx; height: 100rpx; border-radius: 50%; background: rgba(255,255,255,0.3); display: flex; align-items: center; justify-content: center; overflow: hidden; }
  &__avatar-img { width: 100%; height: 100%; }
  &__avatar-default { font-size: var(--fs-40); color: #fff; font-weight: 600; }
  &__info { margin-left: 24rpx; display: flex; flex-direction: column; gap: 8rpx; flex: 1; }
  &__name-row { display: flex; align-items: center; gap: 12rpx; flex-wrap: wrap; }
  &__nickname { font-size: var(--fs-34); font-weight: 600; color: var(--text-inverse); }
  &__badge { display: inline-flex; align-items: center; gap: 4rpx; background: rgba(255,255,255,0.25); border-radius: 20rpx; padding: 4rpx 16rpx; }
  &__badge-icon { font-size: var(--fs-24); }
  &__badge-text { font-size: var(--fs-22); color: var(--text-inverse); font-weight: 600; }
  &__score { font-size: var(--fs-24); color: rgba(255,255,255,0.8); }
  &__progress { margin-top: 8rpx; }
  &__progress-bar { height: 12rpx; background: rgba(255,255,255,0.2); border-radius: 6rpx; overflow: hidden; }
  &__progress-fill { height: 100%; background: linear-gradient(90deg, var(--warning-light), var(--warning)); border-radius: 6rpx; transition: width 0.6s ease; }
  &__progress-text { font-size: var(--fs-20); color: rgba(255,255,255,0.7); margin-top: 4rpx; display: block; }
  &__max-level { margin-top: 8rpx; font-size: var(--fs-22); color: var(--warning-light); }
  &__login-btn { font-size: var(--fs-28); color: var(--text-inverse); background: transparent; border: 1px solid rgba(255,255,255,0.5); border-radius: 30rpx; padding: 8rpx 32rpx; }

  /* P1-16: 资产聚合条 — 钱包余额/积分/AI 资源点三卡 */
  &__assets { display: flex; gap: 16rpx; margin: 24rpx 24rpx 0; }
  &__asset-card {
    flex: 1; display: flex; flex-direction: column; align-items: center; gap: 8rpx;
    background: var(--bg-card); border-radius: 16rpx; padding: 24rpx 12rpx;
    box-shadow: var(--shadow-sm);
  }
  &__asset-value { font-size: var(--fs-34); font-weight: 700; color: var(--accent); }
  &__asset-label { font-size: var(--fs-22); color: var(--text-tertiary); }

  &__checkin {
    margin: 24rpx; background: linear-gradient(135deg, var(--accent-light), var(--secondary));
    border-radius: 16rpx; padding: 24rpx; display: flex; align-items: center; justify-content: space-between;
  }
  &__checkin-info { display: flex; align-items: center; gap: 32rpx; }
  &__checkin-streak { display: flex; flex-direction: column; align-items: center; }
  &__checkin-streak-num { font-size: var(--fs-48); font-weight: 700; color: #fff; }
  &__checkin-streak-label { font-size: var(--fs-20); color: rgba(255,255,255,0.8); }
  &__checkin-days { display: flex; gap: 8rpx; }
  &__checkin-day {
    width: 56rpx; height: 56rpx; border-radius: 50%; background: rgba(255,255,255,0.2);
    display: flex; flex-direction: column; align-items: center; justify-content: center;
    &--done { background: rgba(255,255,255,0.5); }
    &--today { border: 2rpx solid #fff; }
  }
  &__checkin-day-label { font-size: var(--fs-18); color: rgba(255,255,255,0.8); }
  &__checkin-day-icon { font-size: var(--fs-22); color: #fff; font-weight: 600; }
  &__checkin-btn {
    font-size: var(--fs-26); padding: 16rpx 40rpx; border-radius: 32rpx; border: none;
    background: var(--bg-card); color: var(--secondary); font-weight: 600; line-height: 1.5;
    &--done { background: rgba(255,255,255,0.3); color: rgba(255,255,255,0.6); }
  }

  /* P1-16: 分组菜单 — 每组一张卡 + 4 列网格 */
  &__menu-group { margin: 24rpx; background: var(--bg-card); border-radius: 16rpx; overflow: hidden; }
  &__menu-group-title { padding: 24rpx 24rpx 8rpx; font-size: var(--fs-26); font-weight: 600; color: var(--text-secondary); }
  &__menu-grid { display: grid; grid-template-columns: repeat(4, 1fr); padding: 8rpx 12rpx 20rpx; }
  &__menu-item {
    display: flex; flex-direction: column; align-items: center; gap: 10rpx;
    padding: 20rpx 4rpx; border-radius: 12rpx;
    &:active { background: var(--bg-hover); }
  }
  &__menu-icon { font-size: var(--fs-40); line-height: 1; }
  &__menu-text { font-size: var(--fs-24); color: var(--text-primary); text-align: center; }
  &__logout { margin: 32rpx 24rpx; }
  &__logout-btn { width: 100%; height: 88rpx; border-radius: 44rpx; background: var(--bg-card); color: var(--danger); font-size: var(--fs-30); border: none; }
  &__content {
    margin: 24rpx; padding-bottom: 8rpx;
    background: var(--bg-card);
    border: var(--hairline) solid var(--border-light);
    border-radius: var(--radius-xl);
    box-shadow: var(--shadow-sm);
    overflow: hidden;
  }
  /* 标签本体用 app.scss 的 .seg 全局分段控件，这里只给它在卡片里的留白 */
  &__content-tabs { padding: 16rpx 20rpx 8rpx; }
  &__tab-loading { padding: 16rpx; }
  &__tab-list { padding: 8rpx 24rpx 0; }
  &__tab-item {
    padding: 22rpx 8rpx;
    border-bottom: var(--hairline) solid var(--border-light);
    border-radius: var(--radius-md);
  }
  &__tab-item:last-child { border-bottom: none; }
  &__tab-item-title {
    font-size: var(--font-md); color: var(--text-primary); font-weight: 500;
    display: block; overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
    letter-spacing: -0.3rpx;
  }
  &__tab-item-meta {
    display: flex; align-items: center; gap: 24rpx; margin-top: 10rpx;
    margin-left: -8rpx; font-size: var(--font-2xs); color: var(--text-tertiary);
  }
  &__tab-item-stat { display: inline-flex; align-items: center; gap: 6rpx; }
  &__tab-item-plate { color: var(--accent); }
  &__tab-empty { display: flex; flex-direction: column; align-items: center; padding: 80rpx 0; }
  &__tab-empty-text { font-size: var(--fs-26); color: var(--text-tertiary); margin-top: 16rpx; }
  &__achievements { margin: 24rpx; background: var(--bg-card); border-radius: 16rpx; padding: 24rpx; }
  &__achievements-title { font-size: var(--fs-28); font-weight: 600; color: var(--text-primary); display: block; margin-bottom: 16rpx; }
  &__achievements-scroll { white-space: nowrap; }
  &__badge { display: inline-flex; flex-direction: column; align-items: center; width: 160rpx; margin-right: 16rpx; padding: 20rpx 8rpx; background: var(--accent-bg); border-radius: 12rpx; vertical-align: top; }
  &__badge--locked { opacity: 0.4; filter: grayscale(1); }
  &__badge-icon { font-size: var(--fs-48); }
  &__badge-name { font-size: var(--fs-22); font-weight: 600; color: var(--text-primary); margin-top: 8rpx; text-align: center; }
  &__badge-desc { font-size: var(--fs-18); color: var(--text-tertiary); margin-top: 4rpx; text-align: center; white-space: normal; }
}
</style>
