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
        <view class="u-inline-row"><view class="fi fi--xs fi-location" /><text>{{ detail.orderStartPlace }} → {{ detail.orderEndPlace }}</text></view>
        <view class="u-inline-row"><view class="fi fi--xs fi-person" /><text>{{ detail.orderContact }}</text></view>
        <view class="u-inline-row"><view class="fi fi--xs fi-clock" /><text>{{ t('截止') }}: {{ detail.orderDeadline }}</text></view>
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
        <view class="detail__appeal-title u-inline-row"><view class="fi fi--xs fi-megaphone" /><text>{{ t('申诉处理中') }}</text></view>
        <text class="detail__appeal-reason">{{ detail.appealReason }}</text>
        <text class="detail__appeal-tip">{{ t('客服正在仲裁，结果将通过消息通知双方') }}</text>
      </view>
      <!-- V40: 取送凭证照片 — 发布者与骑手可见缩略图，点击预览；骑手可上传/补传 -->
      <view v-if="canSeeEvidence" class="detail__evidence">
        <text class="detail__section-title">{{ t('取送凭证') }}</text>
        <view class="evidence">
          <view class="evidence__item">
            <text class="evidence__label">{{ t('取件凭证') }}</text>
            <image
              v-if="detail.pickupPhotoUrl"
              :src="detail.pickupPhotoUrl"
              class="evidence__thumb"
              mode="aspectFill"
              @tap="previewEvidence(detail.pickupPhotoUrl!)"
            />
            <text v-else class="evidence__empty">{{ t('未上传') }}</text>
            <button
              v-if="isRider && canUploadEvidence"
              class="evidence__upload"
              :disabled="uploading"
              @tap="handleUploadEvidence('pickup')"
            >{{ detail.pickupPhotoUrl ? t('重传') : t('上传') }}</button>
          </view>
          <view class="evidence__item">
            <text class="evidence__label">{{ t('送达凭证') }}</text>
            <image
              v-if="detail.deliverPhotoUrl"
              :src="detail.deliverPhotoUrl"
              class="evidence__thumb"
              mode="aspectFill"
              @tap="previewEvidence(detail.deliverPhotoUrl!)"
            />
            <text v-else class="evidence__empty">{{ t('未上传') }}</text>
            <button
              v-if="isRider && canUploadEvidence"
              class="evidence__upload"
              :disabled="uploading"
              @tap="handleUploadEvidence('deliver')"
            >{{ detail.deliverPhotoUrl ? t('重传') : t('上传') }}</button>
          </view>
        </view>
      </view>
      <!-- P1-1: 历史评价展示（V40 起双向: 发布者评骑手 / 骑手评发布者） -->
      <view v-if="ratings.length > 0" class="detail__ratings">
        <text class="detail__section-title">{{ t('订单评价') }}</text>
        <view v-for="r in ratings" :key="r.id" class="rating-item">
          <view class="rating-item__head">
            <text class="rating-item__role">{{ raterRoleLabel(r) }}</text>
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
           - P1-1 评价: state=FINISHED(5)，发布者评骑手；V40 起骑手也可评发布者（后端按身份推断方向） -->
      <button v-if="detail.orderState === 1 && !isPublisher" class="detail__btn" @tap="handleAccept">{{ t('接单') }}</button>
      <button v-if="detail.orderState === 2 && isPublisher" class="detail__btn" @tap="handleFinish">{{ t('确认完成') }}</button>
      <button v-if="detail.orderState === 5 && isPublisher && !hasRated" class="detail__btn" @tap="goRate('publisher')">{{ t('评价骑手') }}</button>
      <button v-if="detail.orderState === 5 && isRider && !hasRated" class="detail__btn" @tap="goRate('rider')">{{ t('评价发布者') }}</button>
      <!-- P1-5: 显式分享入口（open-type=share 触发 onShareAppMessage） -->
      <ShareButton type="card" :title="t('分享给同学')" class="detail__share" />
    </view>
    <!-- M8修复: 添加空状态分支，API 返回 null 时显示提示 -->
    <view v-else class="detail-empty">
      <view class="medal"><view class="fi fi--xl fi-box" /></view>
      <text class="detail-empty__text">{{ t('订单不存在或已被删除') }}</text>
      <button class="detail-empty__btn" @tap="goBack">{{ t('返回列表') }}</button>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, computed } from 'vue'
import Taro, { useLoad, useDidShow, useShareAppMessage, useShareTimeline } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import ShareButton from '@/components/ShareButton.vue'
import { errandApi, ossApi } from '@/services/api'
import type { ErrandEvidenceType, ErrandRatingVO } from '@/services/api/errand'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'
import { buildErrandTimeline, buildErrandShareTitle } from './timeline'
import { canSeeEvidence as canSeeEvidenceFor, canUploadEvidence as canUploadEvidenceFor, resolveEvidenceRole } from './evidence'

interface ErrandDetail {
  // BUG-1修复: 后端 ErrandOrder 主键序列化为 id（非 orderId）
  id: string
  publisherId?: string
  // V40: 接单骑手ID — 骑手视角判断（上传凭证/评价发布者）
  applicantId?: string | null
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
  // V40: 取送凭证照片URL（后端对非订单双方脱敏置空）
  pickupPhotoUrl?: string | null
  deliverPhotoUrl?: string | null
}

const { t } = useI18n()
const auth = useAuthStore()
const detail = ref<ErrandDetail | null>(null)
const loading = ref(true)
const orderId = ref('')
// P1-1: 订单评价列表
const ratings = ref<ErrandRatingVO[]>([])

// 发布者身份：用于隐藏"接单"（后端禁止接自己的单）、仅对发布者展示"确认完成"
const isPublisher = computed(() => evidenceRole.value === 'publisher')
// V40: 骑手身份 — 上传凭证/评价发布者入口仅本单骑手可见（后端同样校验 applicantId）
const isRider = computed(() => evidenceRole.value === 'rider')
// V40: 凭证身份/可见性/上传资格（纯函数见 evidence.ts，与后端校验链一致）
const evidenceRole = computed(() =>
  resolveEvidenceRole(auth.user?.id, detail.value as { publisherId?: string | null; applicantId?: string | null } | null),
)
// P1-1: 当前用户是否已评价过该订单（前端提示用，后端仍有幂等校验）
const hasRated = computed(() => !!auth.user?.id && ratings.value.some((r) => r.raterId === auth.user?.id))
// V40: 凭证可见性 — 后端对非订单双方脱敏置空，前端按是否有 URL 展示；
// 骑手侧上传按钮仅 ACCEPTED(2)/FINISHED(5) 展示（与后端 uploadEvidence 状态白名单一致）
const canSeeEvidence = computed(() => canSeeEvidenceFor(evidenceRole.value))
const canUploadEvidence = computed(() => canUploadEvidenceFor(evidenceRole.value, detail.value?.orderState))
// V40: 上传中标记（防重复点击）
const uploading = ref(false)
// P1-3: 时间线节点
const timeline = computed(() => buildErrandTimeline({
  orderState: detail.value?.orderState ?? 0,
  createTime: detail.value?.createTime,
  startTime: detail.value?.startTime,
  finishTime: detail.value?.finishTime,
}))

useLoad((options) => { orderId.value = options?.id || ''; if (orderId.value) loadDetail(); else { Taro.showToast({ title: t('参数错误'), icon: 'none' }); loading.value = false } })
// M-1 修复（v7-r2）: 双向评价在 errand-rate 页提交后仅 navigateBack，本页此前无 useDidShow
// → 返回后 hasRated（基于 ratings）与评价区块展示陈旧。每次回到页面重拉详情+评价列表；
// 首次进入的 show 与 useLoad 的 loadDetail 重叠（此时 loading 仍为 true），用 loading 守卫天然去重。
useDidShow(() => { if (orderId.value && !loading.value) loadDetail() })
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
// P1-1: 评价入口（订单已完成 + 本人为订单双方 + 未评价过；role 参数供评价页区分文案）
const goRate = (role: 'publisher' | 'rider') =>
  Taro.navigateTo({ url: `/package_errand/pages/errand-rate/index?id=${orderId.value}&role=${role}` })
// V40: 评价方向标签 — 按 rater 与订单双方的关系展示"发布者评/骑手评"
const raterRoleLabel = (r: ErrandRatingVO) => (r.raterId === detail.value?.publisherId ? t('发布者评') : t('骑手评'))
// V40: 点击凭证缩略图全屏预览
const previewEvidence = (url: string) => Taro.previewImage({ urls: [url] })
// V40: 骑手上传承跑腿凭证 — chooseImage 选图 → ossApi.uploadImage 复用既有 OSS 安全控制 → errandApi.uploadEvidence 只回传 URL
const handleUploadEvidence = (type: ErrandEvidenceType) => {
  if (uploading.value) return
  Taro.chooseImage({
    count: 1,
    sizeType: ['compressed'],
    sourceType: ['album', 'camera'],
    success: async (res) => {
      const filePath = res.tempFilePaths?.[0]
      if (!filePath) return
      uploading.value = true
      Taro.showLoading({ title: t('上传中...'), mask: true })
      try {
        const url = await ossApi.uploadImage(filePath, 'errand/evidence')
        await errandApi.uploadEvidence(orderId.value, type, url)
        Taro.hideLoading()
        Taro.showToast({ title: t('上传成功'), icon: 'success' })
        loadDetail()
      } catch (e) {
        Taro.hideLoading()
        Taro.showToast({ title: e instanceof Error && e.message ? e.message : t('上传失败'), icon: 'none' })
      } finally {
        uploading.value = false
      }
    },
  })
}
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
.errand-detail-page { min-height: 100vh; background: var(--bg-primary); }
.detail-loading { display: flex; align-items: center; justify-content: center; height: 60vh; color: var(--text-tertiary); font-size: var(--fs-28); }
.detail { background: var(--bg-card); margin: 16rpx; border-radius: 16rpx; padding: 32rpx; }
.detail__title { font-size: var(--fs-36); font-weight: 700; }
.detail__info { display: flex; justify-content: space-between; align-items: center; margin: 16rpx 0; }
.detail__price { font-size: var(--fs-40); color: var(--danger); font-weight: 700; }
.detail__state { font-size: var(--fs-26); color: var(--accent); }
.detail__content { display: block; font-size: var(--fs-28); color: var(--text-primary); line-height: 1.8; margin: 16rpx 0; }
.detail__meta { display: flex; flex-direction: column; gap: 12rpx; font-size: var(--fs-24); color: var(--text-tertiary); }
.detail__section-title { display: block; font-size: var(--fs-28); font-weight: 600; color: var(--text-primary); margin-top: 32rpx; }
.detail__btn { width: 100%; height: 88rpx; background: var(--accent); color: #fff; border-radius: 44rpx; font-size: var(--fs-32); border: none; margin-top: 32rpx; }
.detail__share { margin-top: 20rpx; }
/* P1-3: 竖向时间线 */
.detail__timeline { margin-top: 8rpx; }
.timeline { margin-top: 20rpx; }
.timeline__node { display: flex; align-items: stretch; }
.timeline__marker-wrap { display: flex; flex-direction: column; align-items: center; width: 40rpx; }
.timeline__dot {
  width: 20rpx; height: 20rpx; border-radius: 50%; background: var(--border-color);
  margin-top: 8rpx; flex-shrink: 0;
}
.timeline__dot--done { background: var(--accent); }
.timeline__line { width: 3rpx; flex: 1; background: var(--border-color); margin: 4rpx 0; }
.timeline__line--done { background: var(--accent); }
.timeline__body { display: flex; flex-direction: column; gap: 4rpx; padding: 0 0 32rpx 16rpx; }
.timeline__label { font-size: var(--fs-26); color: var(--text-tertiary); }
.timeline__label--done { color: var(--text-primary); font-weight: 600; }
.timeline__time { font-size: var(--fs-22); color: var(--text-tertiary); }
/* P0-6: 申诉进度样式 */
.detail__appeal {
  margin-top: 24rpx;
  background: var(--secondary-bg);
  border-radius: 12rpx;
  padding: 24rpx;
  display: flex;
  flex-direction: column;
  gap: 8rpx;
}
.detail__appeal-title { font-size: var(--fs-28); font-weight: 600; color: var(--secondary); }
.detail__appeal-reason { font-size: var(--fs-26); color: var(--text-secondary); line-height: 1.6; }
.detail__appeal-tip { font-size: var(--fs-22); color: var(--text-tertiary); }
/* P1-1: 评价列表样式 */
.detail__ratings { margin-top: 8rpx; }
.rating-item {
  margin-top: 20rpx; padding: 20rpx; background: var(--bg-primary); border-radius: 12rpx;
  display: flex; flex-direction: column; gap: 10rpx;
}
.rating-item__head { display: flex; justify-content: space-between; align-items: center; gap: 12rpx; }
.rating-item__role { font-size: var(--fs-22); color: var(--accent); background: var(--accent-bg); padding: 4rpx 14rpx; border-radius: 14rpx; flex-shrink: 0; }
.rating-item__stars { font-size: var(--fs-28); color: #ffb400; letter-spacing: 4rpx; margin-right: auto; }
.rating-item__time { font-size: var(--fs-22); color: var(--text-tertiary); }
.rating-item__tags { display: flex; flex-wrap: wrap; gap: 10rpx; }
.rating-item__tag { font-size: var(--fs-22); color: var(--accent); background: var(--accent-bg); padding: 4rpx 16rpx; border-radius: 16rpx; }
.rating-item__content { font-size: var(--fs-26); color: var(--text-secondary); line-height: 1.6; }
/* V40: 取送凭证样式 */
.detail__evidence { margin-top: 8rpx; }
.evidence { margin-top: 20rpx; display: flex; gap: 24rpx; }
.evidence__item {
  flex: 1; background: var(--bg-primary); border-radius: 12rpx; padding: 20rpx;
  display: flex; flex-direction: column; align-items: center; gap: 12rpx;
}
.evidence__label { font-size: var(--fs-24); color: var(--text-secondary); }
.evidence__thumb { width: 200rpx; height: 200rpx; border-radius: 12rpx; background: var(--bg-primary); }
.evidence__empty { font-size: var(--fs-22); color: var(--text-tertiary); padding: 84rpx 0; }
.evidence__upload {
  width: 160rpx; height: 56rpx; line-height: 56rpx; font-size: var(--fs-24);
  color: var(--accent); background: var(--bg-card); border: 1rpx solid var(--accent); border-radius: 28rpx;
  padding: 0;
}
.evidence__upload[disabled] { opacity: 0.6; }
/* M8修复: 空状态样式 */
.detail-empty { display: flex; flex-direction: column; align-items: center; justify-content: center; height: 60vh; gap: 16rpx; }
.detail-empty__text { font-size: var(--fs-28); color: var(--text-tertiary); }
.detail-empty__btn { margin-top: 24rpx; width: 240rpx; height: 72rpx; background: var(--accent); color: #fff; border-radius: 36rpx; font-size: var(--fs-28); border: none; }
</style>
