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
      <!-- P0-6: 申诉进度同步展示 — 申诉中显示原因与等待提示；仲裁完成后显示判定结果 -->
      <view v-if="detail.orderState === 7 && detail.appealReason" class="detail__appeal">
        <text class="detail__appeal-title">🗣 {{ t('申诉处理中') }}</text>
        <text class="detail__appeal-reason">{{ detail.appealReason }}</text>
        <text class="detail__appeal-tip">{{ t('客服正在仲裁，结果将通过消息通知双方') }}</text>
      </view>
      <!-- BUG-3修复: 按钮对齐后端状态机
           - 接单: state=PAID(1)（acceptErrand CAS 要求 PAID→ACCEPTED），发布者不可见（后端禁止接自己的单）
           - 确认完成: state=ACCEPTED(2)，仅发布者可见（confirmFinish 校验发布者身份） -->
      <button v-if="detail.orderState === 1 && !isPublisher" class="detail__btn" @tap="handleAccept">{{ t('接单') }}</button>
      <button v-if="detail.orderState === 2 && isPublisher" class="detail__btn" @tap="handleFinish">{{ t('确认完成') }}</button>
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
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { errandApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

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
}

const { t } = useI18n()
const auth = useAuthStore()
const detail = ref<ErrandDetail | null>(null)
const loading = ref(true)
const orderId = ref('')

// 发布者身份：用于隐藏"接单"（后端禁止接自己的单）、仅对发布者展示"确认完成"
const isPublisher = computed(() => !!auth.user?.id && auth.user.id === detail.value?.publisherId)

useLoad((options) => { orderId.value = options?.id || ''; if (orderId.value) loadDetail(); else { Taro.showToast({ title: t('参数错误'), icon: 'none' }); loading.value = false } })
const loadDetail = async () => { if (!orderId.value) return; try { detail.value = await errandApi.detail(orderId.value) as unknown as ErrandDetail } catch { Taro.showToast({ title: t('加载失败'), icon: 'none' }) } finally { loading.value = false } }
// BUG-3修复: 状态码对齐后端 ErrandOrderState（0/1/2/5/7/10）
const stateText = (s: number) => ({ 0: t('待接单'), 1: t('已支付'), 2: t('已接单'), 5: t('已完成'), 7: t('申诉中'), 10: t('已取消') }[s] || t('未知'))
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
.detail__btn { width: 100%; height: 88rpx; background: #4f46e5; color: #fff; border-radius: 44rpx; font-size: 32rpx; border: none; margin-top: 32rpx; }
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
/* M8修复: 空状态样式 */
.detail-empty { display: flex; flex-direction: column; align-items: center; justify-content: center; height: 60vh; gap: 16rpx; }
.detail-empty__text { font-size: 28rpx; color: #999; }
.detail-empty__btn { margin-top: 24rpx; width: 240rpx; height: 72rpx; background: #4f46e5; color: #fff; border-radius: 36rpx; font-size: 28rpx; border: none; }
</style>
