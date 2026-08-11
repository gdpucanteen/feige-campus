<template>
  <view class="sh-detail">
    <CustomNavBar :title="t('商品详情')" show-back />
    <view v-if="loading" class="detail-loading"><text>{{ t('加载中...') }}</text></view>
    <view v-else-if="detail" class="detail">
      <image v-if="detail.orderImg" class="detail__img" :src="detail.orderImg" mode="aspectFill" />
      <view class="detail__body">
        <text class="detail__price">¥{{ detail.orderCost }}</text>
        <text class="detail__title">{{ detail.orderTitle }}</text>
        <text class="detail__content">{{ detail.orderContent }}</text>
        <view class="detail__meta">
          <text>{{ t('分类') }}: {{ detail.orderKind }}</text>
          <text>{{ t('联系方式') }}: {{ detail.orderContact }}</text>
        </view>
        <!-- T5.1: 操作按钮区 — 联系卖家 + 立即购买 -->
        <view class="detail__actions">
          <button class="detail__btn detail__btn--contact" @tap="handleContact">{{ t('联系卖家') }}</button>
          <button
            v-if="canBuy"
            class="detail__btn detail__btn--buy"
            :disabled="buying"
            @tap="handleBuy"
          >{{ buying ? t('处理中...') : t('立即购买') }}</button>
          <text v-else class="detail__sold-out">{{ t('已售出') }}</text>
        </view>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, computed } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { secondhandApi } from '@/services/api'
import type { SecondhandOrderResult } from '@/services/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const detail = ref<SecondhandOrderResult | null>(null)
const loading = ref(true)
const buying = ref(false)
const id = ref('')

useLoad((options) => { id.value = options?.id || ''; loadDetail() })

const loadDetail = async () => {
  try {
    detail.value = await secondhandApi.detail(id.value)
  } catch {
    Taro.showToast({ title: t('加载失败'), icon: 'none' })
  } finally {
    loading.value = false
  }
}

/** T5.1: 是否可购买 — orderState=0(在售) 才显示购买按钮 */
const canBuy = computed(() => {
  if (!detail.value) return false
  const state = detail.value.orderState
  // 0=在售, 其他状态(1已预订/2已售出/3已下架)不可购买
  return state === 0 || state === undefined
})

const handleContact = () => {
  Taro.showToast({ title: t('聊天功能开发中'), icon: 'none' })
}

/** T5.1: 立即购买 — 跳转支付页，仅传 itemId，金额由服务端产出 */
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
</script>

<style lang="scss">
.sh-detail { min-height: 100vh; background: #f5f5f5; }
.detail-loading { display: flex; align-items: center; justify-content: center; height: 60vh; color: #999; font-size: 28rpx; }
.detail { background: #fff; }
.detail__img { width: 100%; height: 500rpx; }
.detail__body { padding: 32rpx; }
.detail__price { font-size: 48rpx; color: #ff4d4f; font-weight: 700; }
.detail__title { display: block; font-size: 34rpx; font-weight: 600; margin: 16rpx 0; }
.detail__content { display: block; font-size: 28rpx; color: #666; line-height: 1.8; }
.detail__meta { display: flex; flex-direction: column; gap: 8rpx; margin: 24rpx 0; font-size: 24rpx; color: #999; }
.detail__actions { display: flex; gap: 20rpx; margin-top: 32rpx; }
.detail__btn {
  flex: 1; height: 88rpx; border-radius: 44rpx; font-size: 32rpx; border: none;
  display: flex; align-items: center; justify-content: center;
}
.detail__btn--contact { background: #f0f0f0; color: #333; }
.detail__btn--buy { background: #4f46e5; color: #fff; font-weight: 600; }
.detail__sold-out {
  flex: 1; text-align: center; height: 88rpx; line-height: 88rpx;
  font-size: 32rpx; color: #999; background: #f5f5f5; border-radius: 44rpx;
}
</style>
