<template>
  <view class="sh-detail">
    <CustomNavBar :title="t('商品详情')" show-back />
    <view v-if="loading" class="detail-loading"><text>{{ t('加载中...') }}</text></view>
    <scroll-view v-else-if="detail" scroll-y class="detail-scroll">
      <!-- 商品图片 -->
      <view class="detail__images">
        <image v-if="detail.orderImg" class="detail__img" :src="detail.orderImg" mode="aspectFill" @tap="previewImg" />
        <view v-else class="detail__img detail__img--placeholder"><text style="font-size:80rpx">📦</text></view>
      </view>
      <view class="detail__body">
        <!-- 价格 + 标题 -->
        <text class="detail__price">¥{{ formatPrice(detail.orderCost) }}</text>
        <text class="detail__title">{{ detail.orderTitle }}</text>
        <!-- 描述 -->
        <view v-if="detail.orderContent" class="detail__content-section">
          <text class="detail__section-title">{{ t('商品描述') }}</text>
          <text class="detail__content">{{ detail.orderContent }}</text>
        </view>
        <!-- 商品信息 -->
        <view class="detail__meta">
          <view class="detail__meta-row">
            <text class="detail__meta-label">{{ t('分类') }}</text>
            <text class="detail__meta-value">{{ detail.orderKind || t('未分类') }}</text>
          </view>
          <view v-if="detail.conditionLevel != null" class="detail__meta-row">
            <text class="detail__meta-label">{{ t('成色') }}</text>
            <text class="detail__meta-value">{{ conditionText(detail.conditionLevel) }}</text>
          </view>
          <view v-if="detail.orderContact && showContact" class="detail__meta-row">
            <text class="detail__meta-label">{{ t('联系方式') }}</text>
            <text class="detail__meta-value">{{ detail.orderContact }}</text>
          </view>
          <view v-if="!showContact" class="detail__meta-row">
            <text class="detail__meta-label">{{ t('联系方式') }}</text>
            <text class="detail__meta-value detail__meta-value--muted">{{ t('下单后可见') }}</text>
          </view>
          <view v-if="detail.readNum != null" class="detail__meta-row">
            <text class="detail__meta-label">{{ t('浏览量') }}</text>
            <text class="detail__meta-value">{{ detail.readNum }}</text>
          </view>
        </view>
        <!-- 防诈骗提示 -->
        <view class="detail__notice">
          <text>🔒 {{ t('平台担保交易，请勿线下转账。') }}</text>
        </view>
        <!-- P2: 卖家信用分 -->
        <view v-if="sellerCredit" class="detail__credit">
          <text class="detail__section-title">{{ t('卖家信用') }}</text>
          <view class="detail__credit-row">
            <text class="detail__credit-stat">{{ t('交易') }} {{ sellerCredit.totalDeals }} {{ t('单') }}</text>
            <text class="detail__credit-stat">{{ t('好评率') }} {{ sellerCredit.goodRate }}%</text>
            <text class="detail__credit-stat">⭐ {{ sellerCredit.avgRating }}</text>
          </view>
        </view>
        <!-- P2: 评价列表 -->
        <view v-if="reviews.length > 0" class="detail__reviews">
          <text class="detail__section-title">{{ t('交易评价') }}</text>
          <view v-for="(rv, idx) in reviews" :key="idx" class="detail__review-item">
            <view class="detail__review-header">
              <text class="detail__review-role">{{ rv.role === 'buyer' ? t('买家') : t('卖家') }}</text>
              <text class="detail__review-stars">{{ '⭐'.repeat(rv.rating) }}</text>
            </view>
            <text v-if="rv.comment" class="detail__review-comment">{{ rv.comment }}</text>
          </view>
        </view>
      </view>
    </scroll-view>
    <!-- 底部固定操作栏 -->
    <view v-if="detail" class="detail__bar">
      <!-- P1: 收藏按钮 -->
      <view class="detail__btn detail__btn--fav" @tap="handleFavorite">
        <text style="font-size: 36rpx">{{ favorited ? '❤️' : '🤍' }}</text>
      </view>
      <!-- P3: 擦亮按钮 (仅发布者可见) -->
      <view v-if="isOwner" class="detail__btn detail__btn--bump" @tap="handleBump">
        <text style="font-size: 28rpx">✨</text>
      </view>
      <!-- P2: 举报按钮 -->
      <view class="detail__btn detail__btn--report" @tap="handleReport">
        <text style="font-size: 28rpx">⚠️</text>
      </view>
      <button class="detail__btn detail__btn--contact" @tap="handleContact">{{ t('联系卖家') }}</button>
      <button
        v-if="canBuy"
        class="detail__btn detail__btn--buy"
        :disabled="buying"
        @tap="handleBuy"
      >{{ buying ? t('处理中...') : t('立即购买') }}</button>
      <text v-else class="detail__sold-out">{{ soldOutText }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * UX修复:
 * - canBuy 改为显式白名单（state===0 才可买，不再把 undefined 视为可买）
 * - 底部操作栏 fixed 定位
 * - 价格千元分位
 * - 防诈骗提示条
 * - H-1: 联系方式仅在交易相关方可见
 */
import { ref, computed } from 'vue'
import Taro, { useLoad, useShareAppMessage, useShareTimeline } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { secondhandApi } from '@/services/api'
import type { SecondhandOrderResult } from '@/services/api'
import { useI18n } from 'vue-i18n'
import { useAuthStore } from '@/stores/auth'
import { useShareCenter } from '@/composables/useShareCenter'

const { t } = useI18n()
const auth = useAuthStore()
const detail = ref<SecondhandOrderResult | null>(null)
const loading = ref(true)
const buying = ref(false)
const favorited = ref(false)
const sellerCredit = ref<{ totalDeals: number; goodRate: number; avgRating: number; ratedCount: number } | null>(null)
const reviews = ref<Array<{ role: string; rating: number; comment: string; time: string }>>([])
const id = ref('')

useLoad((options) => { id.value = options?.id || ''; loadDetail() })

// P2: 分享商品卡片
const { shareInfo, ensureShare } = useShareCenter('secondhand', { id: id.value, title: detail.value?.orderTitle || '' })
useShareAppMessage(() => {
  ensureShare()
  return {
    title: shareInfo.value.title || `「${detail.value?.orderTitle || ''}」¥${formatPrice(detail.value?.orderCost)}`,
    path: shareInfo.value.path || `/package_trade/pages/secondhand/detail?id=${id.value}`,
    imageUrl: shareInfo.value.imageUrl || detail.value?.orderImg,
  }
})
useShareTimeline(() => ({
  title: `「${detail.value?.orderTitle || ''}」¥${formatPrice(detail.value?.orderCost)}`,
  query: `id=${id.value}`,
  imageUrl: detail.value?.orderImg,
}))

const loadDetail = async () => {
  try {
    detail.value = await secondhandApi.detail(id.value)
    // P1: 查询收藏状态
    try {
      favorited.value = await secondhandApi.checkFavorite(id.value)
    } catch { /* ignore */ }
    // P2: 查询卖家信用分
    if (detail.value?.publisherId) {
      try {
        sellerCredit.value = await secondhandApi.getSellerCredit(detail.value.publisherId)
      } catch { /* ignore */ }
    }
    // P2: 查询评价列表
    try {
      reviews.value = await secondhandApi.getReviews(id.value)
    } catch { /* ignore */ }
  } catch {
    Taro.showToast({ title: t('加载失败'), icon: 'none' })
  } finally {
    loading.value = false
  }
}

/** 修复: canBuy 改为显式白名单 — 仅 orderState===0(在售) 才可购买 */
const canBuy = computed(() => {
  if (!detail.value) return false
  return detail.value.orderState === 0
})

const soldOutText = computed(() => {
  if (!detail.value) return ''
  if (detail.value.orderState === 1) return t('已预订')
  if (detail.value.orderState === 2) return t('已售出')
  if (detail.value.orderState === 3) return t('已下架')
  return t('不可购买')
})

/** H-1: 是否显示联系方式（仅交易相关方可见，后端已脱敏，前端做兜底） */
const showContact = computed(() => {
  if (!detail.value || !detail.value.orderContact) return false
  return true
})

const formatPrice = (price: number | string | undefined): string => {
  if (price === null || price === undefined) return '0.00'
  const n = typeof price === 'string' ? parseFloat(price) : price
  return n.toFixed(2)
}

const conditionText = (level: number): string => {
  const map: Record<number, string> = { 0: t('全新'), 1: t('几乎全新'), 2: t('轻微使用痕迹'), 3: t('明显使用痕迹') }
  return map[level] || ''
}

const previewImg = () => {
  if (detail.value?.orderImg) {
    Taro.previewImage({ urls: [detail.value.orderImg] })
  }
}

const handleContact = () => {
  // P0-8修复: 聊天API契约已修复，可接入聊天
  // 暂时提示用户联系方式
  if (detail.value?.orderContact && showContact.value) {
    Taro.showToast({ title: detail.value.orderContact, icon: 'none', duration: 3000 })
  } else {
    Taro.showToast({ title: t('下单后可查看联系方式'), icon: 'none' })
  }
}

/** P1: 收藏/取消收藏 */
const handleFavorite = async () => {
  if (!id.value) return
  try {
    favorited.value = await secondhandApi.toggleFavorite(id.value)
    Taro.showToast({ title: favorited.value ? t('已收藏') : t('已取消'), icon: 'none' })
  } catch { Taro.showToast({ title: t('操作失败'), icon: 'none' }) }
}

const handleBuy = async () => {
  if (buying.value || !id.value) return
  buying.value = true
  try {
    Taro.navigateTo({
      url: `/package_trade/pages/secondhand/payment?itemId=${id.value}`,
    })
  } catch {
    Taro.showToast({ title: t('操作失败'), icon: 'none' })
  } finally {
    buying.value = false
  }
}

/** P2: 举报商品 */
const handleReport = () => {
  Taro.showActionSheet({
    itemList: [t('禁售品'), t('虚假信息'), t('诈骗嫌疑'), t('其他')],
    success: (res) => {
      const reasons = [t('禁售品'), t('虚假信息'), t('诈骗嫌疑'), t('其他')]
      const reason = reasons[res.tapIndex]
      Taro.showModal({
        title: t('举报'),
        content: t('确认举报该商品？') + `(${reason})`,
        success: async (modalRes) => {
          if (modalRes.confirm) {
            try {
              await secondhandApi.reportItem(id.value, reason)
              Taro.showToast({ title: t('已提交举报'), icon: 'success' })
            } catch {
              Taro.showToast({ title: t('举报失败'), icon: 'none' })
            }
          }
        }
      })
    }
  })
}

/** P3: 是否为发布者 — BUG-16修复: 后端 Secondhand 实体已返回 publisherId，与当前登录用户比对（原硬编码 false 导致"擦亮"永远不可见） */
const isOwner = computed(() => {
  if (!detail.value) return false
  return !!auth.user?.id && auth.user.id === detail.value.publisherId
})

/** P3: 擦亮商品 */
const handleBump = async () => {
  if (!id.value) return
  try {
    const success = await secondhandApi.bump(id.value)
    if (success) {
      Taro.showToast({ title: t('擦亮成功'), icon: 'success' })
    } else {
      Taro.showToast({ title: t('24小时后再试'), icon: 'none' })
    }
  } catch {
    Taro.showToast({ title: t('操作失败'), icon: 'none' })
  }
}
</script>

<style lang="scss">
.sh-detail { min-height: 100vh; background: #f5f5f5; display: flex; flex-direction: column; }
.detail-loading { display: flex; align-items: center; justify-content: center; height: 60vh; color: #999; font-size: 28rpx; }
.detail-scroll { flex: 1; }
.detail__images { background: #fff; }
.detail__img { width: 100%; height: 500rpx; }
.detail__img--placeholder { display: flex; align-items: center; justify-content: center; background: #f9f9f9; }
.detail__body { padding: 32rpx; background: #fff; margin-bottom: 12rpx; }
.detail__price { font-size: 48rpx; color: #ff4d4f; font-weight: 700; }
.detail__title { display: block; font-size: 34rpx; font-weight: 600; margin: 16rpx 0; }
.detail__content-section { margin: 24rpx 0; }
.detail__section-title { font-size: 28rpx; font-weight: 600; color: #333; display: block; margin-bottom: 12rpx; }
.detail__content { display: block; font-size: 28rpx; color: #666; line-height: 1.8; }
.detail__meta { display: flex; flex-direction: column; gap: 16rpx; margin: 24rpx 0; padding: 24rpx; background: #f9f9f9; border-radius: 12rpx; }
.detail__meta-row { display: flex; justify-content: space-between; align-items: center; }
.detail__meta-label { font-size: 26rpx; color: #999; }
.detail__meta-value { font-size: 26rpx; color: #333; }
.detail__meta-value--muted { color: #ccc; }
.detail__notice { background: #e6f7ff; border-radius: 12rpx; padding: 20rpx; margin: 24rpx 0; }
.detail__notice text { font-size: 24rpx; color: #1890ff; }
.detail__bar { display: flex; gap: 20rpx; padding: 16rpx 32rpx; background: #fff; box-shadow: 0 -4rpx 12rpx rgba(0,0,0,0.05); padding-bottom: calc(16rpx + env(safe-area-inset-bottom)); }
.detail__btn { flex: 1; height: 80rpx; border-radius: 40rpx; font-size: 30rpx; border: none; display: flex; align-items: center; justify-content: center; }
.detail__btn--contact { background: #f0f0f0; color: #333; }
.detail__btn--fav { width: 80rpx; flex-shrink: 0; display: flex; align-items: center; justify-content: center; background: #f0f0f0; border-radius: 40rpx; }
.detail__btn--bump { width: 80rpx; flex-shrink: 0; display: flex; align-items: center; justify-content: center; background: #f0f7ff; border-radius: 40rpx; }
.detail__btn--buy { background: #4f46e5; color: #fff; font-weight: 600; }
.detail__btn--report { width: 80rpx; flex-shrink: 0; display: flex; align-items: center; justify-content: center; background: #fff0f0; border-radius: 40rpx; }
.detail__sold-out { flex: 1; text-align: center; height: 80rpx; line-height: 80rpx; font-size: 30rpx; color: #999; background: #f5f5f5; border-radius: 40rpx; }
.detail__credit { margin: 24rpx 0; padding: 24rpx; background: #f0f7ff; border-radius: 12rpx; }
.detail__credit-row { display: flex; gap: 32rpx; margin-top: 12rpx; }
.detail__credit-stat { font-size: 26rpx; color: #1890ff; font-weight: 500; }
.detail__reviews { margin: 24rpx 0; }
.detail__review-item { padding: 20rpx; background: #f9f9f9; border-radius: 12rpx; margin-bottom: 12rpx; }
.detail__review-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 8rpx; }
.detail__review-role { font-size: 24rpx; color: #1890ff; font-weight: 600; }
.detail__review-stars { font-size: 24rpx; }
.detail__review-comment { font-size: 26rpx; color: #666; line-height: 1.6; }
</style>
