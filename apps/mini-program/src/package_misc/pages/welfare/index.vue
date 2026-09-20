<template>
  <view class="welfare-page">
    <CustomNavBar :title="t('资料干货')" show-back />

    <!-- 积分显示 -->
    <view class="welfare-page__score">
      <view class="welfare-page__score-num">
        <text>{{ t('现有') }}</text>
        <text class="welfare-page__score-icon">🏅</text>
        <text class="welfare-page__score-value">{{ myScore }}</text>
      </view>
    </view>

    <!-- 福利列表 -->
    <view class="welfare-page__list">
      <view v-if="loading && welfareList.length === 0" class="welfare-page__loading">{{ t('加载中...') }}</view>
      <view v-if="!loading && welfareList.length === 0" class="welfare-page__empty">{{ t('暂无可领取物品') }}</view>

      <view v-for="item in welfareList" :key="item.id" class="welfare-page__card">
        <view class="welfare-page__card-info">
          <text class="welfare-page__card-name">{{ item.name }}</text>
          <text class="welfare-page__card-desc">{{ t('介绍') }}：{{ item.introduction }}</text>
          <view class="welfare-page__card-meta">
            <text>{{ t('库存') }}：{{ (item.totalNum || 0) - (item.exchangedNum || 0) }}/{{ item.totalNum || 0 }}</text>
            <text v-if="item.deadline">{{ t('截止') }}：{{ item.deadline }}</text>
          </view>
        </view>
        <view class="welfare-page__card-action">
          <button
            v-if="item.welfareState === 1"
            class="welfare-page__claim-btn"
            @tap="showClaimModal(item)"
          >{{ t('领取') }}</button>
          <button
            v-else-if="item.welfareState === 2"
            class="welfare-page__coming-btn"
            disabled
          >{{ t('马上上线') }}</button>
        </view>
      </view>
    </view>

    <!-- 领取弹窗 -->
    <view v-if="claimModalVisible" class="welfare-page__modal t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="claimModalVisible = false">
      <view class="welfare-page__modal-content t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap.stop>
        <text class="welfare-page__modal-title">{{ t('领取') }}「{{ currentItem?.name }}」</text>
        <view class="welfare-page__modal-form">
          <view class="welfare-page__modal-item">
            <text>{{ t('收货人') }}</text>
            <input v-model="claimForm.name" :placeholder="t('请输入收货人姓名')" />
          </view>
          <view class="welfare-page__modal-item">
            <text>{{ t('手机号') }}</text>
            <input v-model="claimForm.phone" :placeholder="t('请输入手机号')" type="number" />
          </view>
          <view class="welfare-page__modal-item">
            <text>{{ t('地址') }}</text>
            <textarea v-model="claimForm.address" :placeholder="t('请输入收货地址')" />
          </view>
        </view>
        <view class="welfare-page__modal-actions">
          <button @tap="claimModalVisible = false">{{ t('取消') }}</button>
          <button class="welfare-page__modal-confirm" :loading="claiming" @tap="submitClaim">{{ t('确认领取') }}</button>
        </view>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, reactive } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { commonApi, scoreApi, request } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const auth = useAuthStore()
const loading = ref(true)
const myScore = ref(0)
type WelfareItem = {
  id?: string | number
  name?: string
  introduction?: string
  totalNum?: number
  exchangedNum?: number
  deadline?: string
  welfareState?: number
}
const welfareList = ref<WelfareItem[]>([])
const claimModalVisible = ref(false)
const claiming = ref(false)
const currentItem = ref<WelfareItem | null>(null)
const claimForm = reactive({ name: '', phone: '', address: '' })

useLoad(async () => {
  await loadData()
})

const loadData = async () => {
  loading.value = true
  try {
    // 加载积分
    const scoreRes: unknown = await scoreApi.balance()
    if (typeof scoreRes === 'number') myScore.value = scoreRes

    // BUG-21修复: 改调 GET /v1/common/config/{configKey}（返回的 data 即 configValue 字符串）。
    // 原先调 /v1/common/config 拿到的是全量配置 Map，顶层无 configJson 字段 → 列表永远为空。
    const res = await request<string>({ url: '/v1/common/config/welfareList', params: { schoolId: auth.schoolId } })
    const config = typeof res === 'string' ? JSON.parse(res) : res
    welfareList.value = (config?.data || []) as WelfareItem[]
  } catch (e) {
    Taro.showToast({ title: e instanceof Error ? e.message : t('加载失败'), icon: 'none' })
  } finally {
    loading.value = false
  }
}

const showClaimModal = (item: WelfareItem) => {
  currentItem.value = item
  claimForm.name = ''
  claimForm.phone = ''
  claimForm.address = ''
  claimModalVisible.value = true
}

const submitClaim = async () => {
  if (!claimForm.name || !claimForm.phone) {
    Taro.showToast({ title: t('请填写收货信息'), icon: 'none' })
    return
  }
  claiming.value = true
  try {
    // D10修复: 提交福利领取请求到后端
    await commonApi.comment(Number(currentItem.value?.id), {
      content: JSON.stringify(claimForm),
      type: 'welfare_claim',
      itemId: currentItem.value?.id,
      itemName: currentItem.value?.name,
    } as Record<string, string | number | boolean | undefined>)
    Taro.showToast({ title: t('领取成功'), icon: 'success' })
    claimModalVisible.value = false
    loadData()
  } catch (e) {
    Taro.showToast({ title: e instanceof Error ? e.message : t('领取失败'), icon: 'none' })
  } finally {
    claiming.value = false
  }
}
</script>

<style lang="scss">
.welfare-page { min-height: 100vh; background: var(--bg-primary); }
.welfare-page__score { background: linear-gradient(135deg, var(--accent), var(--secondary)); padding: 32rpx; display: flex; justify-content: center; }
.welfare-page__score-num { display: flex; align-items: center; gap: 8rpx; color: #fff; font-size: var(--fs-28); }
.welfare-page__score-icon { font-size: var(--fs-36); }
.welfare-page__score-value { font-size: var(--fs-40); font-weight: 700; }
.welfare-page__list { padding: 16rpx; }
.welfare-page__loading, .welfare-page__empty { text-align: center; padding: 80rpx; color: var(--text-tertiary); font-size: var(--fs-28); }
.welfare-page__card { display: flex; align-items: center; justify-content: space-between; background: var(--bg-card); border-radius: 16rpx; padding: 24rpx; margin-bottom: 12rpx; }
.welfare-page__card-info { flex: 1; }
.welfare-page__card-name { font-size: var(--fs-30); font-weight: 700; color: var(--text-primary); display: block; }
.welfare-page__card-desc { font-size: var(--fs-26); color: var(--text-secondary); display: block; margin-top: 8rpx; }
.welfare-page__card-meta { display: flex; gap: 24rpx; margin-top: 8rpx; font-size: var(--fs-22); color: var(--text-tertiary); }
.welfare-page__card-action { margin-left: 16rpx; }
.welfare-page__claim-btn { background: #00b894; color: #fff; border: none; font-size: var(--fs-24); padding: 0 24rpx; height: 64rpx; line-height: 64rpx; border-radius: 12rpx; }
.welfare-page__coming-btn { background: #ccc; color: #fff; border: none; font-size: var(--fs-24); padding: 0 24rpx; height: 64rpx; line-height: 64rpx; border-radius: 12rpx; }
.welfare-page__modal { position: fixed; top: 0; left: 0; right: 0; bottom: 0; background: rgba(0,0,0,0.5); display: flex; align-items: center; justify-content: center; z-index: 999; }
.welfare-page__modal-content { width: 80%; background: var(--bg-card); border-radius: 24rpx; padding: 32rpx; }
.welfare-page__modal-title { font-size: var(--fs-32); font-weight: 700; text-align: center; display: block; margin-bottom: 24rpx; }
.welfare-page__modal-form { }
.welfare-page__modal-item { margin-bottom: 20rpx; }
.welfare-page__modal-item text { font-size: var(--fs-26); color: var(--text-primary); display: block; margin-bottom: 8rpx; }
.welfare-page__modal-item input, .welfare-page__modal-item textarea { width: 100%; background: var(--bg-primary); border-radius: 8rpx; padding: 16rpx; font-size: var(--fs-28); box-sizing: border-box; }
.welfare-page__modal-actions { display: flex; gap: 16rpx; margin-top: 24rpx; }
.welfare-page__modal-actions button { flex: 1; height: 72rpx; border-radius: 36rpx; font-size: var(--fs-28); }
.welfare-page__modal-confirm { background: #00b894; color: #fff; }
</style>
