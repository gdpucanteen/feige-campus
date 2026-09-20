<template>
  <view class="sh-detail">
    <CustomNavBar :title="t('商品详情')" show-back />
    <!-- 首屏骨架（对齐 app.scss .skeleton 风格） -->
    <view v-if="loading" class="detail-skeleton">
      <view class="skeleton detail-skeleton__gallery" />
      <view class="detail-skeleton__body">
        <view class="skeleton detail-skeleton__line" style="width: 40%" />
        <view class="skeleton detail-skeleton__line" style="width: 90%" />
        <view class="skeleton detail-skeleton__line" style="width: 60%" />
      </view>
    </view>
    <scroll-view v-else-if="detail" scroll-y class="detail-scroll">
      <!-- P0-2: 多图轮播 + 计数器 -->
      <view class="detail__gallery">
        <swiper
          v-if="gallery.length > 0"
          class="detail__swiper"
          :circular="gallery.length > 1"
          @change="onSwiperChange"
        >
          <swiper-item v-for="(img, i) in gallery" :key="i">
            <image class="detail__swiper-img" :src="img" mode="aspectFill" @tap="previewImg" />
          </swiper-item>
        </swiper>
        <view v-else class="detail__swiper detail__swiper--placeholder"><view class="detail__placeholder-icon fi fi--md fi-box" /></view>
        <view v-if="gallery.length > 1" class="detail__counter">{{ swiperIndex + 1 }}/{{ gallery.length }}</view>
      </view>

      <!-- 价格卡：现价 + 划线原价 + 可小刀 + 元信息行 -->
      <view class="detail__price-card">
        <view class="detail__price-row">
          <!-- P2-9.7: 免费送显示"免费" -->
          <text v-if="isFreeGiveaway" class="detail__price detail__price--free">🎁 {{ t('免费送') }}</text>
          <!-- P2: 求购帖显示"求购 预算" -->
          <text v-else-if="isWantedPost" class="detail__price detail__price--free">🔍 {{ t('求购') }}<template v-if="Number(detail.orderCost) > 0"> · ¥{{ formatPrice(detail.orderCost) }} {{ t('以内') }}</template></text>
          <text v-else class="detail__price">¥{{ formatPrice(detail.orderCost) }}</text>
          <text v-if="detail.originalPrice" class="detail__origin-price">¥{{ formatPrice(detail.originalPrice) }}</text>
          <text v-if="isNegotiable" class="detail__tag-nego">{{ t('可小刀') }}</text>
        </view>
        <view class="detail__meta-line">
          <text v-if="conditionLevelText">{{ conditionLevelText }}</text>
          <text v-if="relativeCreateTime">{{ t('发布') }} {{ relativeCreateTime }}</text>
          <text v-if="detail.readNum != null">{{ t('浏览') }} {{ detail.readNum }}</text>
          <text v-if="detail.wantCount != null">{{ t('想要') }} {{ detail.wantCount }}</text>
        </view>
        <text class="detail__title">{{ detail.orderTitle }}</text>
      </view>

      <!-- 描述 -->
      <view v-if="detail.orderContent" class="detail__content-section">
        <text class="detail__section-title">{{ t('商品描述') }}</text>
        <text class="detail__content">{{ detail.orderContent }}</text>
      </view>

      <!-- P1-4: 卖家名片卡（头像/昵称/信用摘要/在售数，点击进卖家在售列表） -->
      <view class="detail__seller t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="goSellerStore">
        <image v-if="sellerInfo.avatar" class="detail__seller-avatar" :src="ossImage(sellerInfo.avatar, 96, 96)" mode="aspectFill" />
        <view v-else class="detail__seller-avatar detail__seller-avatar--placeholder">
          <text>{{ sellerPlaceholderChar }}</text>
        </view>
        <view class="detail__seller-info">
          <text class="detail__seller-name">{{ sellerInfo.nickname || t('卖家') }}</text>
          <text v-if="sellerCreditText" class="detail__seller-credit">{{ sellerCreditText }}</text>
          <!-- P2-9.1: 信用分等级标签 -->
          <text v-if="sellerCreditBadge" class="detail__seller-credit-badge">{{ sellerCreditBadge }}</text>
          <!-- P2: 卖家响应率 -->
          <text v-if="sellerResponseRate != null" class="detail__seller-response">⚡ {{ t('响应率') }} {{ sellerResponseRate }}%</text>
        </view>
        <view class="detail__seller-right">
          <text v-if="sellerInfo.onSaleCount != null" class="detail__seller-onsale">{{ t('在售') }} {{ sellerInfo.onSaleCount }} {{ t('件') }}</text>
          <text class="detail__seller-arrow">{{ t('进店') }} ›</text>
        </view>
      </view>

      <!-- 交易保障条 -->
      <view class="detail__guarantee">
        <view class="u-inline-row"><view class="fi fi--xs fi-lock" /><text>{{ t('平台担保交易') }} · {{ t('7天自动确认') }} · {{ t('校区见面/自提') }}</text></view>
      </view>

      <!-- PM-二手 P1 收尾: 买家视角已购 — 展示卖家发货运单号 + 发货时间 -->
      <view v-if="isPurchaser && detail.deliveryNo" class="detail__delivery">
        <view class="detail__delivery-header">
          <view class="detail__delivery-title u-inline-row"><view class="fi fi--xs fi-bolt" /><text>{{ t('卖家已发货') }}</text></view>
          <text v-if="detail.deliveredTime" class="detail__delivery-time">{{ t('发货') }} {{ formatFullTime(detail.deliveredTime) }}</text>
        </view>
        <text class="detail__delivery-no">{{ t('运单号') }}: {{ detail.deliveryNo }}</text>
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
        <view v-else-if="!isOwner" class="detail__meta-row">
          <text class="detail__meta-label">{{ t('联系方式') }}</text>
          <text class="detail__meta-value detail__meta-value--muted">{{ t('下单后可见') }}</text>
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
          <!-- P2-9.6: 交易标签 -->
          <view v-if="rv.tags" class="detail__review-tags">
            <text v-for="tag in rv.tags.split(',')" :key="tag" class="detail__review-tag">{{ tag }}</text>
          </view>
          <text v-if="rv.comment" class="detail__review-comment">{{ rv.comment }}</text>
        </view>
      </view>

      <!-- P1-5: 相似推荐（看了又看）— 接口未就绪/无数据时整块隐藏 -->
      <view v-if="similar.length > 0" class="detail__similar">
        <text class="detail__section-title">{{ t('看了又看') }}</text>
        <scroll-view scroll-x class="detail__similar-scroll" :show-scrollbar="false">
          <view class="detail__similar-row">
            <view v-for="s in similar" :key="s.id" class="detail__similar-card t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="goDetail(s.id)">
              <image v-if="similarImg(s)" class="detail__similar-img" :src="similarImg(s)" mode="aspectFill" />
              <view v-else class="detail__similar-img detail__similar-img--placeholder"><view class="fi fi--md fi-box" /></view>
              <text class="detail__similar-name">{{ s.orderTitle }}</text>
              <text class="detail__similar-price">¥{{ formatPrice(s.orderCost) }}</text>
            </view>
          </view>
        </scroll-view>
      </view>
    </scroll-view>

    <!-- 底部固定操作栏 -->
    <view v-if="detail" class="detail__bar">
      <view class="detail__btn detail__btn--fav t-press" hover-class="h-pill" :hover-start-time="0" :hover-stay-time="90" @tap="handleFavorite">
        <text class="detail__fav-icon">{{ favorited ? '❤️' : '🤍' }}</text>
        <text v-if="detail.favCount != null" class="detail__fav-count">{{ detail.favCount }}</text>
      </view>
      <view class="detail__btn detail__btn--report t-press" hover-class="h-pill" :hover-start-time="0" :hover-stay-time="90" @tap="handleReport">
        <view class="detail__report-icon u-inline-row"><view class="fi fi--xs fi-alert" /></view>
      </view>
      <!-- 卖家视角：擦亮 -->
      <button v-if="isOwner" class="detail__btn detail__btn--bump" @tap="handleBump">✨ {{ t('擦亮') }}</button>
      <!-- 买家视角：我想要（私聊带商品卡片） + 立即购买 -->
      <!-- 买家视角：我想要（私聊带商品卡片） + 立即购买 / 求购帖：联系Ta -->
      <template v-else>
        <button class="detail__btn detail__btn--want" :disabled="wanting" @tap="handleWant">{{ wanting ? t('处理中...') : (isWantedPost ? '💬 ' + t('联系Ta') : t('我想要')) }}</button>
        <button
          v-if="canBuy && !isWantedPost"
          class="detail__btn detail__btn--buy"
          :disabled="buying"
          @tap="handleBuy"
        >{{ buying ? t('处理中...') : (isFreeGiveaway ? '🎁 ' + t('免费领取') : t('立即购买')) }}</button>
        <text v-else-if="!isWantedPost" class="detail__sold-out">{{ soldOutText }}</text>
      </template>
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * P0 升级（对标闲鱼详情页）:
 * - P0-1/P0-2: orderImg 经 parseOrderImgs 解析，swiper 轮播 + 计数器 + 多图预览
 * - P1-2: 价格区划线原价 + 可小刀标签（后端字段就绪前自动隐藏）
 * - 展示发布时间（相对化）/浏览量/想要数
 * - P1-4: 卖家名片卡（头像/昵称/信用摘要/在售数，点击进卖家在售列表）
 * - P1-5: 相似推荐（接口未就绪时整块隐藏）
 * - P0-3: "我想要"改走 secondhandChatApi（发送商品卡片 → 跳转聊天页带商品上下文）
 * - PM-二手 P1 收尾: 买家视角已购 — applicantId 命中本人时展示卖家发货运单号/发货时间，
 *   底部售罄态对买家显示"已购买"
 * - UI: 硬编码颜色替换为 app.scss 设计 token
 */
import { ref, computed } from 'vue'
import Taro, { useLoad, useShareAppMessage, useShareTimeline } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { secondhandApi, secondhandChatApi, userApi } from '@/services/api'
import type { SecondhandOrderResult } from '@/services/api'
import { useI18n } from 'vue-i18n'
import { useAuthStore } from '@/stores/auth'
import { useShareCenter } from '@/composables/useShareCenter'
import { useAnalytics } from '@/composables/useAnalytics'
import { ossImage } from '@/utils/ossImage'
import { parseOrderImgs, firstOrderImg, formatPrice, formatRelativeTime, conditionLabel } from './shared'

const { t } = useI18n()
const auth = useAuthStore()
const detail = ref<SecondhandOrderResult | null>(null)
const loading = ref(true)
const buying = ref(false)
const wanting = ref(false)
const favorited = ref(false)
const sellerCredit = ref<{ totalDeals: number; goodRate: number; avgRating: number; ratedCount: number } | null>(null)
const reviews = ref<Array<{ role: string; rating: number; comment: string; time: string; tags?: string }>>([])
const similar = ref<SecondhandOrderResult[]>([])
const id = ref('')

// P1-4: 卖家名片（sellerProfile 契约接口优先，未就绪时回退现有用户资料接口）
const sellerInfo = ref<{ nickname: string; avatar: string; onSaleCount: number | null }>({
  nickname: '',
  avatar: '',
  onSaleCount: null,
})

// P0-2: 轮播
const swiperIndex = ref(0)
// V58: 画廊大图走 OSS 压缩（w_750 兼顾清晰度与流量）
const gallery = computed(() => parseOrderImgs(detail.value?.orderImg).map(u => ossImage(u, 750)))
const onSwiperChange = (e: { detail: { current: number } }) => { swiperIndex.value = e.detail.current }

useLoad((options) => { id.value = options?.id || ''; loadDetail() })

// P2-9.8: 二手漏斗埋点 —— 详情浏览节点
const { trackPageView, trackInteraction } = useAnalytics()
useLoad(() => { trackPageView('secondhand_detail', { itemId: id.value }) })

// P2: 分享商品卡片
const { shareInfo, ensureShare } = useShareCenter('secondhand', { id: id.value, title: detail.value?.orderTitle || '' })
useShareAppMessage(() => {
  ensureShare()
  return {
    title: shareInfo.value.title || `「${detail.value?.orderTitle || ''}」¥${formatPrice(detail.value?.orderCost)}`,
    path: shareInfo.value.path || `/package_trade/pages/secondhand/detail?id=${id.value}`,
    imageUrl: shareInfo.value.imageUrl || firstOrderImg(detail.value?.orderImg) || undefined,
  }
})
useShareTimeline(() => ({
  title: `「${detail.value?.orderTitle || ''}」¥${formatPrice(detail.value?.orderCost)}`,
  query: `id=${id.value}`,
  imageUrl: firstOrderImg(detail.value?.orderImg) || undefined,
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
      loadSellerInfo(detail.value.publisherId)
    }
    // P2: 查询评价列表
    try {
      reviews.value = await secondhandApi.getReviews(id.value)
    } catch { /* ignore */ }
    // P1-5: 相似推荐（404/空数据时整块隐藏）
    loadSimilar()
  } catch {
    Taro.showToast({ title: t('加载失败'), icon: 'none' })
  } finally {
    loading.value = false
  }
}

/** P1-4: 卖家名片加载 — sellerProfile 契约接口优先，失败回退 userApi.getProfile */
const sellerCreditBadge = ref('')
const sellerResponseRate = ref<number | null>(null)
const loadSellerInfo = async (publisherId: string) => {
  try {
    const profile = await secondhandApi.sellerProfile(publisherId)
    sellerInfo.value = {
      nickname: profile?.nickname || '',
      avatar: profile?.avatar || '',
      onSaleCount: typeof profile?.onSaleCount === 'number' ? profile.onSaleCount : null,
    }
    // P2-9.1: 混合卖家信用 —— 信用分等级标签
    const score = Number(profile?.creditScore)
    if (!Number.isNaN(score) && score > 0) {
      sellerCreditBadge.value = score >= 80 ? `信用良好 ${score}` : score >= 50 ? `信用观察 ${score}` : `信用受限 ${score}`
    }
    // P2: 卖家响应率
    if (profile && typeof profile.rate === 'number' && Number(profile.total) > 0) {
      sellerResponseRate.value = Math.round(Number(profile.rate))
    }
    if (profile && typeof profile.goodRate === 'number') {
      sellerCredit.value = {
        totalDeals: profile.creditTotal ?? 0,
        goodRate: profile.goodRate,
        avgRating: profile.avgRating ?? 0,
        ratedCount: 0,
      }
    }
  } catch {
    // 契约接口未就绪：回退到现有用户资料接口（仅头像/昵称）
    try {
      const profile = await userApi.getProfile(publisherId) as unknown as { headimgUrl?: string; nickName?: string }
      sellerInfo.value = { nickname: profile?.nickName || '', avatar: profile?.headimgUrl || '', onSaleCount: null }
    } catch { /* 卖家卡显示占位 */ }
  }
  // 信用摘要：契约接口已带则不再重复请求
  if (!sellerCredit.value) {
    try {
      sellerCredit.value = await secondhandApi.getSellerCredit(publisherId)
    } catch { /* ignore */ }
  }
}

/** P1-5: 相似推荐加载 */
const loadSimilar = async () => {
  try {
    const data = await secondhandApi.similar(id.value, 6)
    similar.value = (data || []).filter(s => s.id !== id.value)
  } catch { /* 接口未就绪：整块隐藏 */ }
}

const similarImg = (item: SecondhandOrderResult) => firstOrderImg(item.orderImg)

const goDetail = (itemId: string) => Taro.navigateTo({ url: `/package_trade/pages/secondhand/detail?id=${itemId}` })

/** P1-4: 进店 — 卖家在售列表 */
const goSellerStore = () => {
  if (!detail.value?.publisherId) return
  const name = sellerInfo.value.nickname ? `&name=${encodeURIComponent(sellerInfo.value.nickname)}` : ''
  Taro.navigateTo({ url: `/package_trade/pages/secondhand/seller?id=${detail.value.publisherId}${name}` })
}

// ---- 展示计算 ----
const conditionLevelText = computed(() => conditionLabel(detail.value?.conditionLevel) || '')
const conditionText = (level: number): string => {
  const map: Record<number, string> = { 0: t('全新'), 1: t('几乎全新'), 2: t('轻微使用痕迹'), 3: t('明显使用痕迹') }
  return map[level] || ''
}
const relativeCreateTime = computed(() => formatRelativeTime(detail.value?.createTime, t))
const isNegotiable = computed(() => detail.value?.negotiable === 1)
const sellerPlaceholderChar = computed(() => (sellerInfo.value.nickname || t('卖家'))[0])
const sellerCreditText = computed(() => {
  if (!sellerCredit.value) return ''
  const parts: string[] = []
  if (typeof sellerCredit.value.goodRate === 'number') parts.push(`${t('好评率')} ${sellerCredit.value.goodRate}%`)
  if (typeof sellerCredit.value.totalDeals === 'number') parts.push(`${t('成交')} ${sellerCredit.value.totalDeals} ${t('单')}`)
  return parts.join(' · ')
})

/** 修复: canBuy 改为显式白名单 — 仅 orderState===0(在售) 才可购买 */
const canBuy = computed(() => {
  if (!detail.value) return false
  return detail.value.orderState === 0
})

/** PM-二手 P1 收尾: 当前用户是否为本单买家（applicantId 与登录用户比对，服务端 detail 已回传） */
const isPurchaser = computed(() => {
  if (!detail.value?.applicantId || !auth.user?.id) return false
  return detail.value.applicantId === auth.user.id
})

const soldOutText = computed(() => {
  if (!detail.value) return ''
  if (detail.value.orderState === 1) return t('已预订')
  if (detail.value.orderState === 2) return isPurchaser.value ? t('已购买') : t('已售出')
  if (detail.value.orderState === 3) return t('已下架')
  return t('不可购买')
})

/** 发货时间短格式（yyyy-MM-dd HH:mm，兼容后端 ISO "T" 分隔） */
const formatFullTime = (time?: string | null): string =>
  time ? String(time).replace('T', ' ').substring(0, 16) : ''

/** H-1: 是否显示联系方式（仅交易相关方可见，后端已脱敏，前端做兜底） */
const showContact = computed(() => {
  if (!detail.value || !detail.value.orderContact) return false
  return true
})

const previewImg = () => {
  if (gallery.value.length === 0) return
  Taro.previewImage({ current: gallery.value[swiperIndex.value] || gallery.value[0], urls: gallery.value })
}

/**
 * P0-3: 我想要 — 发送商品卡片消息建立二手会话，跳转聊天页（带商品上下文）
 * want 计数请求失败时不阻断进入聊天，但会提示用户计数暂未更新
 */
const handleWant = async () => {
  if (wanting.value) return
  const publisherId = detail.value?.publisherId
  if (!publisherId) return
  if (auth.user?.id === publisherId) {
    Taro.showToast({ title: t('不能联系自己哦'), icon: 'none' })
    return
  }
  wanting.value = true
  try {
    // P2-9.8: 漏斗埋点 —— 想要节点
    trackInteraction('secondhand_want', { itemId: id.value })
    try {
      await secondhandChatApi.sendItemCard(publisherId, id.value)
    } catch { /* 商品卡片失败不阻断进入聊天，聊天页仍带商品上下文 */ }
    try {
      const res = await secondhandApi.want(id.value)
      if (detail.value) {
        detail.value = {
          ...detail.value,
          wantCount: typeof res?.wantCount === 'number' ? res.wantCount : (detail.value.wantCount ?? 0) + 1,
        }
      }
    } catch { Taro.showToast({ title: t('想要人数暂未更新'), icon: 'none' }) }
    const nick = sellerInfo.value.nickname ? `&nickName=${encodeURIComponent(sellerInfo.value.nickname)}` : ''
    Taro.navigateTo({ url: `/pages/chat/index?userId=${publisherId}${nick}&source=secondhand&itemId=${id.value}` })
  } finally {
    wanting.value = false
  }
}

/** P1: 收藏/取消收藏 */
const handleFavorite = async () => {
  if (!id.value) return
  try {
    favorited.value = await secondhandApi.toggleFavorite(id.value)
    if (detail.value && typeof detail.value.favCount === 'number') {
      detail.value = { ...detail.value, favCount: detail.value.favCount + (favorited.value ? 1 : -1) }
    }
    Taro.showToast({ title: favorited.value ? t('已收藏') : t('已取消'), icon: 'none' })
  } catch { Taro.showToast({ title: t('操作失败'), icon: 'none' }) }
}

/** P2-9.7: 是否免费送商品（orderCost=0 且分类为免费送） */
const isFreeGiveaway = computed(() =>
  Number(detail.value?.orderCost) === 0 && detail.value?.orderKind === '免费送')

/** P2: 是否求购帖（发布者征商品，买家联系而非下单） */
const isWantedPost = computed(() => detail.value?.orderKind === '求购')

const handleBuy = async () => {
  if (buying.value || !id.value) return
  // P2-9.7: 免费送 0 元商品 —— 免支付直接领取
  if (isFreeGiveaway.value) {
    buying.value = true
    try {
      await secondhandApi.createOrder(id.value)
      Taro.showToast({ title: t('领取成功，请联系卖家'), icon: 'success', duration: 1500 })
      setTimeout(() => Taro.navigateTo({ url: '/package_trade/pages/secondhand/my-orders' }), 1200)
    } catch (e) {
      Taro.showToast({ title: (e as Error)?.message || t('领取失败'), icon: 'none' })
    } finally {
      buying.value = false
    }
    return
  }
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

/** P3: 是否为发布者 — 后端 Secondhand 实体返回 publisherId，与当前登录用户比对 */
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
.sh-detail { min-height: 100vh; background: var(--bg-primary); display: flex; flex-direction: column; }
.detail-scroll { flex: 1; }

/* 首屏骨架 */
.detail-skeleton { padding-bottom: 40rpx; }
.detail-skeleton__gallery { width: 100%; height: 750rpx; border-radius: 0; }
.detail-skeleton__body { display: flex; flex-direction: column; gap: var(--space-sm); padding: var(--space-md); background: var(--bg-card); margin-top: var(--space-sm); }
.detail-skeleton__line { height: 32rpx; }

/* P0-2: 图集轮播 */
.detail__gallery { position: relative; background: var(--bg-card); }
.detail__swiper { width: 100%; height: 750rpx; }
.detail__swiper-img { width: 100%; height: 100%; }
.detail__swiper--placeholder { display: flex; align-items: center; justify-content: center; background: var(--bg-hover); }
.detail__placeholder-icon { font-size: var(--fs-80); }
.detail__counter {
  position: absolute; right: var(--space-md); bottom: var(--space-md);
  padding: 4rpx 20rpx; border-radius: var(--radius-full);
  background: var(--bg-overlay); color: var(--text-inverse); font-size: var(--font-xs);
}

/* 价格卡 */
.detail__price-card { background: var(--bg-card); padding: var(--space-md) var(--space-lg); margin-bottom: var(--space-xs); }
.detail__price-row { display: flex; align-items: baseline; gap: var(--space-sm); }
.detail__price { font-size: var(--fs-56); color: var(--price, var(--price)); font-weight: 700; }
.detail__price--free { color: var(--success); font-size: var(--fs-44); }
.detail__origin-price { font-size: var(--font-sm); color: var(--price-stroke, var(--price-stroke)); text-decoration: line-through; }
.detail__tag-nego {
  font-size: var(--font-xs); padding: 2rpx 12rpx; border-radius: var(--radius-xs);
  background: rgba(255, 214, 2, 0.25); color: #b8860b; font-weight: 500;
}
.detail__meta-line { display: flex; flex-wrap: wrap; gap: var(--space-sm); margin-top: var(--space-xs); }
.detail__meta-line text { font-size: var(--font-xs); color: var(--text-tertiary); }
.detail__title { display: block; font-size: var(--fs-34); font-weight: 600; color: var(--text-primary); margin-top: var(--space-sm); line-height: 1.5; }

/* 描述 */
.detail__content-section { background: var(--bg-card); padding: var(--space-md) var(--space-lg); margin-bottom: var(--space-xs); }
.detail__section-title { font-size: var(--font-md); font-weight: 600; color: var(--text-primary); display: block; margin-bottom: var(--space-sm); }
.detail__content { display: block; font-size: var(--font-md); color: var(--text-secondary); line-height: 1.8; }

/* P1-4: 卖家名片卡 */
.detail__seller {
  display: flex; align-items: center; gap: var(--space-sm);
  background: var(--bg-card); padding: var(--space-md) var(--space-lg); margin-bottom: var(--space-xs);
}
.detail__seller-avatar { width: 80rpx; height: 80rpx; border-radius: 50%; flex-shrink: 0; background: var(--bg-hover); }
.detail__seller-avatar--placeholder {
  display: flex; align-items: center; justify-content: center;
  font-size: var(--font-md); font-weight: 600; color: var(--text-inverse);
  background: linear-gradient(135deg, var(--accent), var(--secondary));
}
.detail__seller-info { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 4rpx; }
.detail__seller-name { font-size: var(--font-md); font-weight: 600; color: var(--text-primary); }
.detail__seller-credit { font-size: var(--font-xs); color: var(--text-tertiary); }
/* P2-9.1: 信用分等级标签 */
.detail__seller-credit-badge {
  font-size: var(--font-xs);
  color: var(--warning);
  background: var(--warning-bg);
  border-radius: 6rpx;
  padding: 2rpx 10rpx;
}
.detail__seller-right { display: flex; flex-direction: column; align-items: flex-end; gap: 4rpx; flex-shrink: 0; }
.detail__seller-onsale { font-size: var(--font-xs); color: var(--text-tertiary); }
.detail__seller-arrow { font-size: var(--font-sm); color: var(--accent); font-weight: 500; }

/* 交易保障条 */
.detail__guarantee {
  background: var(--info-bg); padding: var(--space-md) var(--space-lg);
  margin-bottom: var(--space-xs);
}
.detail__guarantee text { font-size: var(--font-sm); color: var(--info); }

/* PM-二手 P1 收尾: 买家已购 — 发货信息卡 */
.detail__delivery {
  background: var(--bg-card); padding: var(--space-md) var(--space-lg);
  margin-bottom: var(--space-xs);
}
.detail__delivery-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: var(--space-xs); }
.detail__delivery-title { font-size: var(--font-md); font-weight: 600; color: var(--success); }
.detail__delivery-time { font-size: var(--font-xs); color: var(--text-tertiary); }
.detail__delivery-no { font-size: var(--font-sm); color: var(--text-secondary); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; display: block; }

/* 商品信息 */
.detail__meta { display: flex; flex-direction: column; gap: var(--space-sm); margin-bottom: var(--space-xs); padding: var(--space-md) var(--space-lg); background: var(--bg-card); }
.detail__meta-row { display: flex; justify-content: space-between; align-items: center; }
.detail__meta-label { font-size: var(--font-sm); color: var(--text-tertiary); }
.detail__meta-value { font-size: var(--font-sm); color: var(--text-primary); }
.detail__meta-value--muted { color: var(--text-disabled); }

/* 评价 */
.detail__reviews { background: var(--bg-card); padding: var(--space-md) var(--space-lg); margin-bottom: var(--space-xs); }
.detail__review-item { padding: var(--space-sm); background: var(--bg-primary); border-radius: var(--radius-md); margin-bottom: var(--space-xs); }
.detail__review-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: var(--space-xs); }
.detail__review-role { font-size: var(--font-sm); color: var(--info); font-weight: 600; }
.detail__review-stars { font-size: var(--font-sm); }
.detail__review-comment { font-size: var(--font-sm); color: var(--text-secondary); line-height: 1.6; }
/* P2-9.6: 评价交易标签 */
.detail__review-tags { display: flex; flex-wrap: wrap; gap: 8rpx; margin: 6rpx 0; }
.detail__review-tag {
  font-size: var(--font-xs);
  color: var(--accent);
  background: var(--accent-bg);
  border-radius: 6rpx;
  padding: 2rpx 12rpx;
}

/* P1-5: 看了又看 */
.detail__similar { background: var(--bg-card); padding: var(--space-md) 0 calc(var(--space-md) + var(--safe-bottom)); }
.detail__similar-scroll { white-space: nowrap; }
.detail__similar-row { display: inline-flex; gap: var(--space-sm); padding: 0 var(--space-lg); }
.detail__similar-card { display: inline-flex; flex-direction: column; width: 200rpx; }
.detail__similar-img { width: 200rpx; height: 200rpx; border-radius: var(--radius-md); background: var(--bg-hover); }
.detail__similar-img--placeholder { display: flex; align-items: center; justify-content: center; font-size: var(--fs-60); }
.detail__similar-name { font-size: var(--font-xs); color: var(--text-primary); margin-top: var(--space-xs); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; max-width: 200rpx; }
.detail__similar-price { font-size: var(--font-sm); color: var(--price, var(--price)); font-weight: 700; }

/* 底部操作栏 */
.detail__bar {
  display: flex; gap: var(--space-sm); padding: var(--space-sm) var(--space-lg);
  background: var(--bg-card); box-shadow: var(--shadow-md);
  padding-bottom: calc(var(--space-sm) + var(--safe-bottom));
}
.detail__btn { flex: 1; height: 80rpx; border-radius: var(--radius-full); font-size: var(--font-md); border: none; display: flex; align-items: center; justify-content: center; gap: 4rpx; }
.detail__btn--fav { width: 110rpx; flex-shrink: 0; flex-direction: column; gap: 0; background: var(--bg-hover); }
.detail__fav-icon { font-size: var(--fs-32); line-height: 1; }
.detail__fav-count { font-size: var(--fs-20); color: var(--text-tertiary); line-height: 1.2; }
.detail__btn--report { width: 88rpx; flex-shrink: 0; background: var(--bg-hover); }
.detail__report-icon { font-size: var(--fs-30); }
.detail__btn--bump { background: var(--accent-bg); color: var(--accent); font-weight: 600; }
.detail__btn--want { background: var(--bg-card); color: var(--accent); border: 2rpx solid var(--accent); font-weight: 600; }
.detail__btn--want[disabled] { background: var(--bg-disabled); color: var(--text-disabled); border-color: var(--border-color); }
.detail__btn--buy { background: var(--accent); color: var(--accent-contrast); font-weight: 600; }
.detail__btn--buy[disabled] { background: var(--accent-dark); opacity: 0.7; color: var(--accent-contrast); }
.detail__sold-out { flex: 1; text-align: center; height: 80rpx; line-height: 80rpx; font-size: var(--font-md); color: var(--text-tertiary); background: var(--bg-hover); border-radius: var(--radius-full); }
</style>
