<template>
  <view class="cc-page">
    <CustomNavBar :title="t('创作中心')" show-back />

    <!-- 数据总览 -->
    <view class="cc-page__hero">
      <view class="cc-page__stat">
        <text class="cc-page__stat-num">{{ formatNum(stats?.postCount ?? 0) }}</text>
        <text class="cc-page__stat-label">{{ t('作品') }}</text>
      </view>
      <view class="cc-page__stat">
        <text class="cc-page__stat-num">{{ formatNum(stats?.totalRead ?? 0) }}</text>
        <text class="cc-page__stat-label">{{ t('阅读') }}</text>
      </view>
      <view class="cc-page__stat">
        <text class="cc-page__stat-num">{{ formatNum(stats?.totalUp ?? 0) }}</text>
        <text class="cc-page__stat-label">{{ t('点赞') }}</text>
      </view>
      <view class="cc-page__stat">
        <text class="cc-page__stat-num">{{ formatNum(stats?.followerCount ?? 0) }}</text>
        <text class="cc-page__stat-label">{{ t('粉丝') }}</text>
      </view>
    </view>

    <!-- 次级数据 -->
    <view class="cc-page__sub">
      <view class="u-inline-row"><view class="fi fi--xs fi-comment" /><text>{{ stats?.totalComment ?? 0 }} {{ t('评论') }}</text></view>
      <view class="u-inline-row"><view class="fi fi--xs fi-refresh" /><text>{{ stats?.totalForward ?? 0 }} {{ t('转发') }}</text></view>
    </view>

    <!-- 热门作品 -->
    <view class="cc-page__section">
      <text class="cc-page__section-title">🔥 {{ t('热门作品') }}</text>
      <view v-if="loading" class="cc-page__loading">
        <Skeleton :loading="true" type="default" :count="3" />
      </view>
      <view v-else-if="(stats?.topPosts?.length ?? 0) === 0" class="cc-page__empty">
        <view class="medal medal--sm medal--accent"><view class="fi fi--lg fi-pen" /></view>
        <text class="cc-page__empty-text">{{ t('还没有作品，去发布第一帖吧') }}</text>
      </view>
      <view v-else class="cc-page__list">
        <view v-for="(post, i) in stats?.topPosts" :key="post.contentId" class="cc-page__item t-press" hover-class="h-card" :hover-start-time="0" :hover-stay-time="90" @tap="goDetail(post.contentId)">
          <text class="cc-page__item-rank">{{ i + 1 }}</text>
          <view class="cc-page__item-body">
            <text class="cc-page__item-title">{{ post.title || t('无标题') }}</text>
            <text class="cc-page__item-meta">👁 {{ post.readNum ?? 0 }} · 👍 {{ post.upNum ?? 0 }} · 💬 {{ post.commentNum ?? 0 }}<template v-if="post.isSpecial"> · ⭐{{ t('精华') }}</template></text>
          </view>
        </view>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import Taro, { useDidShow } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import Skeleton from '@/components/Skeleton.vue'
import { creatorApi } from '@/services/api'
import type { CreatorStats } from '@/services/api/creator'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const auth = useAuthStore()
const loading = ref(true)
const stats = ref<CreatorStats | null>(null)

const formatNum = (n: number): string => {
  if (n >= 10000) return (n / 10000).toFixed(1) + 'w'
  if (n >= 1000) return (n / 1000).toFixed(1) + 'k'
  return String(n)
}

const loadData = async () => {
  if (!auth.isAuthenticated) {
    Taro.showToast({ title: t('请先登录'), icon: 'none' })
    setTimeout(() => Taro.navigateBack(), 800)
    return
  }
  loading.value = true
  try {
    stats.value = await creatorApi.stats()
  } catch {
    Taro.showToast({ title: t('加载失败'), icon: 'none' })
  } finally {
    loading.value = false
  }
}

useDidShow(() => { loadData() })

const goDetail = (contentId: string) => {
  if (contentId) Taro.navigateTo({ url: `/pages/content-detail/index?id=${contentId}` })
}
</script>

<style lang="scss">
.cc-page { min-height: 100vh; background: var(--bg-primary); padding-bottom: 40rpx; }

.cc-page__hero {
  display: flex;
  margin: 16rpx; padding: 32rpx 16rpx;
  background: linear-gradient(135deg, var(--accent), var(--secondary));
  border-radius: 20rpx;
}
.cc-page__stat { flex: 1; display: flex; flex-direction: column; align-items: center; gap: 8rpx; }
.cc-page__stat-num { font-size: var(--fs-36); font-weight: 700; color: #fff; }
.cc-page__stat-label { font-size: var(--fs-22); color: rgba(255,255,255,0.8); }

.cc-page__sub {
  display: flex; justify-content: center; gap: 48rpx;
  margin: 0 16rpx 16rpx; padding: 20rpx;
  background: var(--bg-card); border-radius: 16rpx;
  font-size: var(--fs-26); color: var(--text-secondary);
}

.cc-page__section { padding: 16rpx; }
.cc-page__section-title { font-size: var(--fs-30); font-weight: 600; color: var(--text-primary); display: block; margin-bottom: 16rpx; }
.cc-page__loading { padding: 8rpx; }

.cc-page__item {
  display: flex; align-items: center; gap: 20rpx;
  background: var(--bg-card); border-radius: 12rpx; padding: 24rpx; margin-bottom: 12rpx;
}
.cc-page__item-rank {
  width: 44rpx; height: 44rpx; border-radius: 8rpx;
  background: var(--accent-bg); color: var(--accent);
  display: flex; align-items: center; justify-content: center;
  font-size: var(--fs-24); font-weight: 700; flex-shrink: 0;
}
.cc-page__item-body { flex: 1; display: flex; flex-direction: column; gap: 6rpx; }
.cc-page__item-title { font-size: var(--fs-28); color: var(--text-primary); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.cc-page__item-meta { font-size: var(--fs-22); color: var(--text-tertiary); }

.cc-page__empty { display: flex; flex-direction: column; align-items: center; padding: 100rpx 0; }
.cc-page__empty-text { font-size: var(--fs-26); color: var(--text-tertiary); margin-top: 16rpx; }

/* 暗色不再单列覆盖块：基样式已令牌化，由 app.scss 的 :root/.theme-dark 双通道切换。 */
</style>
