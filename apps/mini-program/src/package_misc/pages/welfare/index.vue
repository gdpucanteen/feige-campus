<template>
  <view class="welfare-page">
    <CustomNavBar title="资料干货" show-back />

    <!-- 积分显示 -->
    <view class="welfare-page__score">
      <view class="welfare-page__score-num">
        <text>现有</text>
        <text class="welfare-page__score-icon">🏅</text>
        <text class="welfare-page__score-value">{{ myScore }}</text>
      </view>
    </view>

    <!-- 福利列表 -->
    <view class="welfare-page__list">
      <view v-if="loading && welfareList.length === 0" class="welfare-page__loading">加载中...</view>
      <view v-if="!loading && welfareList.length === 0" class="welfare-page__empty">暂无可领取物品</view>

      <view v-for="item in welfareList" :key="item.id" class="welfare-page__card">
        <view class="welfare-page__card-info">
          <text class="welfare-page__card-name">{{ item.name }}</text>
          <text class="welfare-page__card-desc">介绍：{{ item.introduction }}</text>
          <view class="welfare-page__card-meta">
            <text>库存：{{ (item.totalNum || 0) - (item.exchangedNum || 0) }}/{{ item.totalNum || 0 }}</text>
            <text v-if="item.deadline">截止：{{ item.deadline }}</text>
          </view>
        </view>
        <view class="welfare-page__card-action">
          <button
            v-if="item.welfareState === 1"
            class="welfare-page__claim-btn"
            @tap="showClaimModal(item)"
          >领取</button>
          <button
            v-else-if="item.welfareState === 2"
            class="welfare-page__coming-btn"
            disabled
          >马上上线</button>
        </view>
      </view>
    </view>

    <!-- 领取弹窗 -->
    <view v-if="claimModalVisible" class="welfare-page__modal" @tap="claimModalVisible = false">
      <view class="welfare-page__modal-content" @tap.stop>
        <text class="welfare-page__modal-title">领取「{{ currentItem?.name }}」</text>
        <view class="welfare-page__modal-form">
          <view class="welfare-page__modal-item">
            <text>收货人</text>
            <input v-model="claimForm.name" placeholder="请输入收货人姓名" />
          </view>
          <view class="welfare-page__modal-item">
            <text>手机号</text>
            <input v-model="claimForm.phone" placeholder="请输入手机号" type="number" />
          </view>
          <view class="welfare-page__modal-item">
            <text>地址</text>
            <textarea v-model="claimForm.address" placeholder="请输入收货地址" />
          </view>
        </view>
        <view class="welfare-page__modal-actions">
          <button @tap="claimModalVisible = false">取消</button>
          <button class="welfare-page__modal-confirm" @tap="submitClaim" :loading="claiming">确认领取</button>
        </view>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, reactive } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { commonApi, scoreApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const loading = ref(true)
const myScore = ref(0)
const welfareList = ref<any[]>([])
const claimModalVisible = ref(false)
const claiming = ref(false)
const currentItem = ref<any>(null)
const claimForm = reactive({ name: '', phone: '', address: '' })

useLoad(async () => {
  await loadData()
})

const loadData = async () => {
  loading.value = true
  try {
    // 加载积分
    const scoreRes: any = await scoreApi.balance()
    if (typeof scoreRes === 'number') myScore.value = scoreRes

    const res: any = await commonApi.getConfig(auth.schoolId, 'welfareList')
    if (res?.configJson) {
      const config = JSON.parse(res.configJson)
      welfareList.value = config.data || []
    }
  } catch (e: any) {
    Taro.showToast({ title: e?.message || '加载失败', icon: 'none' })
  } finally {
    loading.value = false
  }
}

const showClaimModal = (item: any) => {
  currentItem.value = item
  claimForm.name = ''
  claimForm.phone = ''
  claimForm.address = ''
  claimModalVisible.value = true
}

const submitClaim = async () => {
  if (!claimForm.name || !claimForm.phone) {
    Taro.showToast({ title: '请填写收货信息', icon: 'none' })
    return
  }
  claiming.value = true
  try {
    // D10修复: 提交福利领取请求到后端
    await commonApi.comment(currentItem.value.id, {
      content: JSON.stringify(claimForm),
      type: 'welfare_claim',
      itemId: currentItem.value.id,
      itemName: currentItem.value.name,
    } as Record<string, string | number | boolean | undefined>)
    Taro.showToast({ title: '领取成功', icon: 'success' })
    claimModalVisible.value = false
    loadData()
  } catch (e: any) {
    Taro.showToast({ title: e?.message || '领取失败', icon: 'none' })
  } finally {
    claiming.value = false
  }
}
</script>

<style lang="scss">
.welfare-page { min-height: 100vh; background: #f5f5f5; }
.welfare-page__score { background: linear-gradient(135deg, #4f46e5, #7c3aed); padding: 32rpx; display: flex; justify-content: center; }
.welfare-page__score-num { display: flex; align-items: center; gap: 8rpx; color: #fff; font-size: 28rpx; }
.welfare-page__score-icon { font-size: 36rpx; }
.welfare-page__score-value { font-size: 40rpx; font-weight: 700; }
.welfare-page__list { padding: 16rpx; }
.welfare-page__loading, .welfare-page__empty { text-align: center; padding: 80rpx; color: #999; font-size: 28rpx; }
.welfare-page__card { display: flex; align-items: center; justify-content: space-between; background: #fff; border-radius: 16rpx; padding: 24rpx; margin-bottom: 12rpx; }
.welfare-page__card-info { flex: 1; }
.welfare-page__card-name { font-size: 30rpx; font-weight: 700; color: #333; display: block; }
.welfare-page__card-desc { font-size: 26rpx; color: #666; display: block; margin-top: 8rpx; }
.welfare-page__card-meta { display: flex; gap: 24rpx; margin-top: 8rpx; font-size: 22rpx; color: #999; }
.welfare-page__card-action { margin-left: 16rpx; }
.welfare-page__claim-btn { background: #00b894; color: #fff; border: none; font-size: 24rpx; padding: 0 24rpx; height: 64rpx; line-height: 64rpx; border-radius: 12rpx; }
.welfare-page__coming-btn { background: #ccc; color: #fff; border: none; font-size: 24rpx; padding: 0 24rpx; height: 64rpx; line-height: 64rpx; border-radius: 12rpx; }
.welfare-page__modal { position: fixed; top: 0; left: 0; right: 0; bottom: 0; background: rgba(0,0,0,0.5); display: flex; align-items: center; justify-content: center; z-index: 999; }
.welfare-page__modal-content { width: 80%; background: #fff; border-radius: 24rpx; padding: 32rpx; }
.welfare-page__modal-title { font-size: 32rpx; font-weight: 700; text-align: center; display: block; margin-bottom: 24rpx; }
.welfare-page__modal-form { }
.welfare-page__modal-item { margin-bottom: 20rpx; }
.welfare-page__modal-item text { font-size: 26rpx; color: #333; display: block; margin-bottom: 8rpx; }
.welfare-page__modal-item input, .welfare-page__modal-item textarea { width: 100%; background: #f5f5f5; border-radius: 8rpx; padding: 16rpx; font-size: 28rpx; box-sizing: border-box; }
.welfare-page__modal-actions { display: flex; gap: 16rpx; margin-top: 24rpx; }
.welfare-page__modal-actions button { flex: 1; height: 72rpx; border-radius: 36rpx; font-size: 28rpx; }
.welfare-page__modal-confirm { background: #00b894; color: #fff; }
</style>
