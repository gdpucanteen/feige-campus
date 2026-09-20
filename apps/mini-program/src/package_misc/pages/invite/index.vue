<template>
  <view class="invite-page">
    <CustomNavBar :title="t('邀请好友')" show-back />

    <view class="invite-page__hero">
      <view class="invite-page__hero-title u-inline-row"><view class="fi fi--xs fi-gift" /><text>{{ t('邀请好友，赚积分') }}</text></view>
      <text class="invite-page__hero-desc">{{ t('好友注册时填入你的邀请码，你获得 20 积分奖励') }}</text>
    </view>

    <!-- 我的邀请码 -->
    <view class="invite-page__card">
      <text class="invite-page__card-label">{{ t('我的邀请码') }}</text>
      <view class="invite-page__code-row">
        <text class="invite-page__code">{{ myInviteCode || '—' }}</text>
        <text class="invite-page__copy t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="handleCopy">{{ t('复制') }}</text>
      </view>
      <text class="invite-page__tip">{{ t('好友在登录页填入邀请码完成注册即生效') }}</text>
    </view>

    <!-- 邀请方式 -->
    <view class="invite-page__card">
      <text class="invite-page__card-label">{{ t('邀请方式') }}</text>
      <view class="invite-page__ways">
        <button class="invite-page__way" open-type="share">
          <view class="medal medal--xs"><view class="fi fi--md fi-forward" /></view>
          <text class="invite-page__way-text">{{ t('分享给好友') }}</text>
        </button>
        <view class="invite-page__way t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="handleCopyLink">
          <view class="medal medal--xs"><view class="fi fi--md fi-link" /></view>
          <text class="invite-page__way-text">{{ t('复制邀请链接') }}</text>
        </view>
      </view>
    </view>

    <!-- 规则 -->
    <view class="invite-page__card">
      <text class="invite-page__card-label">{{ t('活动规则') }}</text>
      <view class="invite-page__rules">
        <text class="invite-page__rule">1. {{ t('将邀请码分享给未注册的同学') }}</text>
        <text class="invite-page__rule">2. {{ t('好友在登录页的"邀请码"栏填入你的邀请码') }}</text>
        <text class="invite-page__rule">3. {{ t('好友注册成功后，你的账户自动到账 20 积分') }}</text>
        <text class="invite-page__rule">4. {{ t('积分可在积分商城兑换好物，邀请人数不限') }}</text>
      </view>
    </view>

    <!-- P2-7: 邀请排行榜 -->
    <view v-if="rank.length > 0" class="invite-page__card">
      <view class="invite-page__card-label u-inline-row"><view class="fi fi--xs fi-trophy" /><text>{{ t('邀请排行榜') }}</text></view>
      <view class="invite-page__rank">
        <view v-for="(item, i) in rank" :key="item.userId" class="invite-page__rank-item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="goUserHome(item.userId)">
          <text :class="['invite-page__rank-no', { 'invite-page__rank-no--top': i < 3 }]">{{ i + 1 }}</text>
          <image class="invite-page__rank-avatar" :src="item.headimgUrl || ''" mode="aspectFill" />
          <text class="invite-page__rank-name">{{ item.nickName }}<text v-if="Number(item.isOfficial) === 1"> 🏛</text></text>
          <text class="invite-page__rank-count">{{ item.inviteCount }} {{ t('人') }}</text>
        </view>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import Taro, { useDidShow, useShareAppMessage } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { authApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const auth = useAuthStore()

// 邀请码 = 本人 userId（注册时作为 inviteCode 传入）
const myInviteCode = computed(() => auth.user?.id || '')

// P2-7: 邀请排行榜
const rank = ref<Array<{ userId: string; nickName?: string; headimgUrl?: string; isOfficial?: number; inviteCount: number }>>([])
const loadRank = async () => {
  try {
    rank.value = (await authApi.inviteRank(20)) || []
  } catch { /* 排行榜加载失败静默 */ }
}
useDidShow(() => { loadRank() })

const goUserHome = (userId: string) => {
  if (userId) Taro.navigateTo({ url: `/pages/user-home/index?userId=${userId}` })
}

const handleCopy = () => {
  if (!myInviteCode.value) { Taro.showToast({ title: t('请先登录'), icon: 'none' }); return }
  Taro.setClipboardData({
    data: myInviteCode.value,
    success: () => Taro.showToast({ title: t('邀请码已复制'), icon: 'success', duration: 800 }),
  })
}

const handleCopyLink = () => {
  if (!myInviteCode.value) { Taro.showToast({ title: t('请先登录'), icon: 'none' }); return }
  const path = `/pages/login/index?inviteCode=${myInviteCode.value}`
  Taro.setClipboardData({
    data: path,
    success: () => Taro.showToast({ title: t('邀请链接已复制'), icon: 'success', duration: 800 }),
  })
}

// 分享卡片携带邀请码，好友从小程序消息进入登录页自动填充
useShareAppMessage(() => ({
  title: t('快来肥哥校园，和我一起校园生活！'),
  path: `/pages/login/index?inviteCode=${myInviteCode.value}`,
}))
</script>

<style lang="scss">
.invite-page { min-height: 100vh; background: var(--bg-primary); padding-bottom: 40rpx; }

.invite-page__hero {
  margin: 16rpx; padding: 40rpx 32rpx;
  background: linear-gradient(135deg, var(--accent), var(--secondary));
  border-radius: 20rpx;
  display: flex; flex-direction: column; gap: 12rpx;
}
.invite-page__hero-title { font-size: var(--fs-36); font-weight: 700; color: #fff; }
.invite-page__hero-desc { font-size: var(--fs-24); color: rgba(255,255,255,0.85); }

.invite-page__card {
  margin: 0 16rpx 16rpx; padding: 28rpx;
  background: var(--bg-card); border-radius: 16rpx;
  display: flex; flex-direction: column; gap: 16rpx;
}
.invite-page__card-label { font-size: var(--fs-28); font-weight: 600; color: var(--text-primary); }

.invite-page__code-row {
  display: flex; align-items: center; justify-content: space-between;
  background: var(--accent-bg); border-radius: 12rpx; padding: 24rpx;
}
.invite-page__code { font-size: var(--fs-32); font-weight: 700; color: var(--accent); letter-spacing: 2rpx; word-break: break-all; }
.invite-page__copy { color: var(--accent); font-size: var(--fs-26); font-weight: 600; padding: 8rpx 16rpx; }
.invite-page__tip { font-size: var(--fs-22); color: var(--text-tertiary); }

.invite-page__ways { display: flex; gap: 16rpx; }
.invite-page__way {
  flex: 1;
  display: flex; flex-direction: column; align-items: center; gap: 10rpx;
  background: var(--accent-bg); border-radius: 12rpx; padding: 28rpx 0;
  border: none; line-height: 1.4;
  &::after { border: none; }
}
.invite-page__way-text { font-size: var(--fs-24); color: var(--text-primary); }

.invite-page__rules { display: flex; flex-direction: column; gap: 10rpx; }
.invite-page__rule { font-size: var(--fs-24); color: var(--text-secondary); line-height: 1.6; }

/* P2-7: 邀请排行榜 */
.invite-page__rank { display: flex; flex-direction: column; gap: 4rpx; }
.invite-page__rank-item { display: flex; align-items: center; gap: 16rpx; padding: 14rpx 0; }
.invite-page__rank-no { width: 44rpx; text-align: center; font-size: var(--fs-26); font-weight: 700; color: var(--text-tertiary); flex-shrink: 0; }
.invite-page__rank-no--top { color: var(--warning); }
.invite-page__rank-avatar { width: 60rpx; height: 60rpx; border-radius: 50%; background: var(--border-light); flex-shrink: 0; }
.invite-page__rank-name { flex: 1; font-size: var(--fs-26); color: var(--text-primary); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.invite-page__rank-count { font-size: var(--fs-24); color: var(--accent); font-weight: 600; }

/* 暗色不再单列覆盖块：基样式已令牌化，由 app.scss 的 :root/.theme-dark 双通道切换。 */
</style>
