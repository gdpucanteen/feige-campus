<template>
  <view class="errand-detail-page">
    <CustomNavBar :title="t('跑腿详情')" show-back />
    <view v-if="loading" class="detail-loading"><text>{{ t('加载中...') }}</text></view>
    <view v-else-if="detail" class="detail">
      <text class="detail__title">{{ detail.orderTitle }}</text>
      <view class="detail__info">
        <text class="detail__price">¥{{ detail.orderCost }}</text>
        <text class="detail__state">{{ stateText(detail.orderState) }}</text>
      </view>
      <text class="detail__content">{{ detail.orderContent }}</text>
      <view class="detail__meta">
        <text>📍 {{ detail.orderStartPlace }} → {{ detail.orderEndPlace }}</text>
        <text>👤 {{ detail.orderContact }}</text>
        <text>⏰ {{ t('截止') }}: {{ detail.orderDeadline }}</text>
      </view>
      <!-- P1-3: 订单时间线（发布→支付→接单→完成，字段缺失的时间点显示 "—"） -->
      <view class="detail__timeline">
        <text class="detail__section-title">{{ t('订单进度') }}</text>
        <view class="timeline">
          <view
            v-for="(node, idx) in timeline"
            :key="node.key"
            :class="['timeline__node', { 'timeline__node--last': idx === timeline.length - 1 }]"
          >
            <view class="timeline__marker-wrap">
              <view :class="['timeline__dot', { 'timeline__dot--done': node.done }]" />
              <view v-if="idx !== timeline.length - 1" :class="['timeline__line', { 'timeline__line--done': timeline[idx + 1].done }]" />
            </view>
            <view class="timeline__body">
              <text :class="['timeline__label', { 'timeline__label--done': node.done }]">{{ t(node.label) }}</text>
              <text class="timeline__time">{{ node.time || '—' }}</text>
            </view>
          </view>
        </view>
      </view>
      <!-- P0-6: 申诉进度同步展示 — 申诉中显示原因与等待提示；仲裁完成后显示判定结果 -->
      <view v-if="detail.orderState === 7 && detail.appealReason" class="detail__appeal">
        <text class="detail__appeal-title">🗣 {{ t('申诉处理中') }}</text>
        <text class="detail__appeal-reason">{{ detail.appealReason }}</text>
        <text class="detail__appeal-tip">{{ t('客服正在仲裁，结果将通过消息通知双方') }}</text>
      </view>
      <!-- P1-1: 历史评价展示（发布者对骑手的评价） -->
      <view v-if="ratings.length > 0" class="detail__ratings">
        <text class="detail__section-title">{{ t('订单评价') }}</text>
        <view v-for="r in ratings" :key="r.id" class="rating-item">
          <view class="rating-item__head">
            <text class="rating-item__stars">{{ starsOf(r.score) }}</text>
            <text class="rating-item__time">{{ r.createTime || '—' }}</text>
          </view>
          <view v-if="parseRatingTags(r.tags).length" class="rating-item__tags">
            <text v-for="tag in parseRatingTags(r.tags)" :key="tag" class="rating-item__tag">{{ tag }}</text>
          </view>
          <text v-if="r.content" class="rating-item__content">{{ r.content }}</text>
        </view>
      </view>
      <!-- BUG-3修复: 按钮对齐后端状态机
           - 接单: state=PAID(1)（acceptErrand CAS 要求 PAID→ACCEPTED），发布者不可见（后端禁止接自己的单）
           - 确认完成: state=ACCEPTED(2)，仅发布者可见（confirmFinish 校验发布者身份）
           - P1-1 评价: state=FINISHED(5)，仅发布者可见且未评价过（rateErrand 服务端双重校验） -->
      <button v-if="detail.orderState === 1 && !isPublisher" class="detail__btn" @tap="handleAccept">{{ t('接单') }}</button>
      <button v-if="detail.orderState === 2 && isPublisher" class="detail__btn" @tap="handleFinish">{{ t('确认完成') }}</button>
      <button v-if="detail.orderState === 5 && isPublisher && !hasRated" class="detail__btn" @tap="goRate">{{ t('评价骑手') }}</button>
      <!-- P1-5: 显式分享入口（open-type=share 触发 onShareAppMessage） -->
      <ShareButton type="card" :title="t('分享给同学')" class="detail__share" />
    </view>
    <!-- M8修复: 添加空状态分支，API 返回 null 时显示提示 -->
    <view v-else class="detail-empty">
      <text style="font-size: 80rpx">📦</text>
      <text class="detail-empty__text">{{ t('订单不存在或已被删除') }}</text>
      <button class="detail-empty__btn" @tap="goBack">{{ t('返回列表') }}</button>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, computed } from 'vue'
import Taro, { useLoad, useShareAppMessage, useShareTimeline } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import ShareButton from '@/components/ShareButton.vue'
import { errandApi } from '@/services/api'
import type { ErrandRatingVO } from '@/services/api/errand'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'
import { buildErrandTimeline, buildErrandShareTitle } from './timeline'

interface ErrandDetail {
  // BUG-1修复: 后端 ErrandOrder 主键序列化为 id（非 orderId）
  id: string
  publisherId?: string
  orderTitle: string
  orderCost: number
  orderState: number
  orderContent: string
  orderStartPlace: string
  orderEndPlace: string
  orderContact: string
  orderDeadline: string
  // P0-6: 申诉进度展示（后端 appeal/appealErrand 写入）
  appealReason?: string
  appealTime?: string
  // P1-3: 时间线字段（发布=createTime / 接单=startTime / 完成=finishTime）
  createTime?: string
  startTime?: string
  finishTime?: string
}

const { t } = useI18n()
const auth = useAuthStore()
const detail = ref<ErrandDetail | null>(null)
const loading = ref(true)
const orderId = ref('')
// P1-1: 订单评价列表
const ratings = ref<ErrandRatingVO[]>([])

// 发布者身份：用于隐藏"接单"（后端禁止接自己的单）、仅对发布者展示"确认完成"
const isPublisher = computed(() => !!auth.user?.id && auth.user.id === detail.value?.publisherId)
// P1-1: 当前用户是否已评价过该订单（前端提示用，后端仍有幂等校验）
const hasRated = computed(() => !!auth.user?.id && ratings.value.some((r) => r.raterId === auth.user?.id))
// P1-3: 时间线节点
const timeline = computed(() => buildErrandTimeline({
  orderState: detail.value?.orderState ?? 0,
  createTime: detail.value?.createTime,
  startTime: detail.value?.startTime,
  finishTime: detail.value?.finishTime,
}))

useLoad((options) => { orderId.value = options?.id || ''; if (orderId.value) loadDetail(); else { Taro.showToast({ title: t('参数错误'), icon: 'none' }); loading.value = false } })
const loadDetail = async () => { if (!orderId.value) return; try { detail.value = await errandApi.detail(orderId.value) as unknown as ErrandDetail; loadRatings() } catch { Taro.showToast({ title: t('加载失败'), icon: 'none' }) } finally { loading.value = false } }
// P1-1: 评价列表加载失败静默（非核心信息，不打断详情展示）
const loadRatings = async () => {
  try { ratings.value = await errandApi.ratings(orderId.value) as unknown as ErrandRatingVO[] } catch { ratings.value = [] }
}
// BUG-3修复: 状态码对齐后端 ErrandOrderState（0/1/2/5/7/10）
const stateText = (s: number) => ({ 0: t('待接单'), 1: t('已支付'), 2: t('已接单'), 5: t('已完成'), 7: t('申诉中'), 10: t('已取消') }[s] || t('未知'))
const starsOf = (score: number) => '★'.repeat(Math.min(Math.max(score, 0), 5)) || '—'
// P1-1: tags 为 JSON 数组字符串（如 '["速度快"]'），解析失败时降级为单标签展示
const parseRatingTags = (tags?: string | null): string[] => {
  if (!tags) return []
  try {
    const arr = JSON.parse(tags)
    return Array.isArray(arr) ? arr.filter((x) => typeof x === 'string' && x) : []
  } catch {
    return [tags]
  }
}
// P1-1: 评价入口（订单已完成 + 仅发布者 + 未评价过）
const goRate = () => Taro.navigateTo({ url: `/package_errand/pages/errand-rate/index?id=${orderId.value}` })
const handleAccept = async () => {
  try {
    await errandApi.accept(orderId.value)
    Taro.showToast({ title: t('接单成功'), icon: 'success' })
    loadDetail()
  } catch (e) {
    // P0-1: 未认证骑手接单 → 引导去申请骑手
    // V3-R2-11备注（脆弱契约，暂保留文案匹配）: 后端三种骑手拦截（未申请/审核未过/封禁）与其它
    // 接单校验（接自己的单/未支付等）共用 ErrorCode.VALIDATION_ERROR(80001)，响应体无专用 code
    // 或标记可供前端分支；新增专用 ErrorCode 需改动 errand 后端（本轮修复范围仅限 trade 域）。
    // 后端若定义"未认证骑手"专用错误码，应改为按 ApiError.code 分支，勿依赖文案。
    const msg = e instanceof Error && e.message ? e.message : ''
    if (msg.includes('骑手') && !msg.includes('封禁')) {
      Taro.showModal({
        title: t('需要骑手认证'),
        content: msg || t('仅认证骑手可接单，请先申请成为骑手'),
        confirmText: t('去申请'),
        cancelText: t('取消'),
        success: (res) => {
          if (res.confirm) {
            Taro.navigateTo({ url: '/package_errand/pages/rider-apply/index' })
          }
        },
      })
      return
    }
    Taro.showToast({ title: msg || t('操作失败'), icon: 'none' })
  }
}
const handleFinish = async () => { try { await errandApi.finish(orderId.value); Taro.showToast({ title: t('已完成'), icon: 'success' }); loadDetail() } catch { Taro.showToast({ title: t('操作失败'), icon: 'none' }) } }
// M8修复: 添加返回函数
const goBack = () => Taro.navigateBack({ delta: 1 })

// P1-5: 分享 — 跑腿单卡片（标题带订单摘要，落地页即详情页，用 id 参数现有 useLoad 可直接接住）
useShareAppMessage(() => ({
  title: buildErrandShareTitle(detail.value),
  path: `/package_errand/pages/errand-detail/index?id=${orderId.value}`,
}))
useShareTimeline(() => ({
  title: buildErrandShareTitle(detail.value),
  query: `id=${orderId.value}`,
}))
</script>

<style lang="scss">
.errand-detail-page { min-height: 100vh; background: #f5f5f5; }
.detail-loading { display: flex; align-items: center; justify-content: center; height: 60vh; color: #999; font-size: 28rpx; }
.detail { background: #fff; margin: 16rpx; border-radius: 16rpx; padding: 32rpx; }
.detail__title { font-size: 36rpx; font-weight: 700; }
.detail__info { display: flex; justify-content: space-between; align-items: center; margin: 16rpx 0; }
.detail__price { font-size: 40rpx; color: #ff4d4f; font-weight: 700; }
.detail__state { font-size: 26rpx; color: #4f46e5; }
.detail__content { display: block; font-size: 28rpx; color: #333; line-height: 1.8; margin: 16rpx 0; }
.detail__meta { display: flex; flex-direction: column; gap: 12rpx; font-size: 24rpx; color: #999; }
.detail__section-title { display: block; font-size: 28rpx; font-weight: 600; color: #333; margin-top: 32rpx; }
.detail__btn { width: 100%; height: 88rpx; background: #4f46e5; color: #fff; border-radius: 44rpx; font-size: 32rpx; border: none; margin-top: 32rpx; }
.detail__share { margin-top: 20rpx; }
/* P1-3: 竖向时间线 */
.detail__timeline { margin-top: 8rpx; }
.timeline { margin-top: 20rpx; }
.timeline__node { display: flex; align-items: stretch; }
.timeline__marker-wrap { display: flex; flex-direction: column; align-items: center; width: 40rpx; }
.timeline__dot {
  width: 20rpx; height: 20rpx; border-radius: 50%; background: #e0e0e0;
  margin-top: 8rpx; flex-shrink: 0;
}
.timeline__dot--done { background: #4f46e5; }
.timeline__line { width: 3rpx; flex: 1; background: #e0e0e0; margin: 4rpx 0; }
.timeline__line--done { background: #4f46e5; }
.timeline__body { display: flex; flex-direction: column; gap: 4rpx; padding: 0 0 32rpx 16rpx; }
.timeline__label { font-size: 26rpx; color: #999; }
.timeline__label--done { color: #333; font-weight: 600; }
.timeline__time { font-size: 22rpx; color: #bbb; }
/* P0-6: 申诉进度样式 */
.detail__appeal {
  margin-top: 24rpx;
  background: #fff0f6;
  border-radius: 12rpx;
  padding: 24rpx;
  display: flex;
  flex-direction: column;
  gap: 8rpx;
}
.detail__appeal-title { font-size: 28rpx; font-weight: 600; color: #eb2f96; }
.detail__appeal-reason { font-size: 26rpx; color: #666; line-height: 1.6; }
.detail__appeal-tip { font-size: 22rpx; color: #bbb; }
/* P1-1: 评价列表样式 */
.detail__ratings { margin-top: 8rpx; }
.rating-item {
  margin-top: 20rpx; padding: 20rpx; background: #fafafa; border-radius: 12rpx;
  display: flex; flex-direction: column; gap: 10rpx;
}
.rating-item__head { display: flex; justify-content: space-between; align-items: center; }
.rating-item__stars { font-size: 28rpx; color: #ffb400; letter-spacing: 4rpx; }
.rating-item__time { font-size: 22rpx; color: #bbb; }
.rating-item__tags { display: flex; flex-wrap: wrap; gap: 10rpx; }
.rating-item__tag { font-size: 22rpx; color: #4f46e5; background: rgba(79, 70, 229, 0.08); padding: 4rpx 16rpx; border-radius: 16rpx; }
.rating-item__content { font-size: 26rpx; color: #555; line-height: 1.6; }
/* M8修复: 空状态样式 */
.detail-empty { display: flex; flex-direction: column; align-items: center; justify-content: center; height: 60vh; gap: 16rpx; }
.detail-empty__text { font-size: 28rpx; color: #999; }
.detail-empty__btn { margin-top: 24rpx; width: 240rpx; height: 72rpx; background: #4f46e5; color: #fff; border-radius: 36rpx; font-size: 28rpx; border: none; }
</style>
