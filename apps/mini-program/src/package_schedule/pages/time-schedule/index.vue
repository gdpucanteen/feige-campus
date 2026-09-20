<template>
  <view class="time-schedule-page">
    <CustomNavBar :title="t('时间表管理')" show-back />

    <!-- 当前学期提示 -->
    <view class="time-schedule-page__term-pill">
      <text>🗓️ 当前学期：{{ semester }}</text>
    </view>

    <!-- 时间表列表 -->
    <view class="time-schedule-page__list">
      <view
        v-for="item in timetables"
        :key="item.id"
        class="time-schedule-page__card"
        :class="{ active: item.active }"
      >
        <view class="time-schedule-page__card-top">
          <view class="time-schedule-page__card-title">{{ item.name }}</view>
          <view v-if="item.id !== 'default'" class="time-schedule-page__card-action t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="onViewEdit(item)">
            <text>{{ t('查看/修改') }}</text>
            <text class="time-schedule-page__arrow">›</text>
          </view>
        </view>
        <view class="time-schedule-page__divider" />
        <view v-if="!item.active" class="time-schedule-page__use-btn t-press" hover-class="h-pill" :hover-start-time="0" :hover-stay-time="90" @tap="onUse(item)">{{ t('使用') }}</view>
        <view v-else class="time-schedule-page__used-text">{{ t('已使用') }}</view>
      </view>
    </view>

    <!-- 底部创建按钮 -->
    <view class="time-schedule-page__bottom">
      <button class="time-schedule-page__create-btn" @tap="onCreate">{{ t('创建时间表') }}</button>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import Taro from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
// D34修复: 动态计算当前学期，不再硬编码
const computeSemester = (): string => {
  const now = new Date()
  const year = now.getFullYear()
  const month = now.getMonth() + 1 // 1-12
  // 第一学期: 8月-次年1月, 第二学期: 2月-7月
  if (month >= 8) {
    return `${year}-${year + 1}学年第一学期`
  } else if (month >= 2) {
    return `${year - 1}-${year}学年第二学期`
  } else {
    // 1月属于第一学期的尾部
    return `${year - 1}-${year}学年第一学期`
  }
}
const semester = ref(computeSemester())

const timetables = ref([
  { id: 'default', name: t('默认时间表'), active: true },
])

const onViewEdit = (_item: unknown) => {
  Taro.navigateTo({ url: '/package_schedule/pages/settings/index' })
}

const onUse = (item: { active?: boolean }) => {
  timetables.value.forEach(t => { t.active = false })
  item.active = true
  Taro.showToast({ title: t('已切换'), icon: 'success' })
}

const onCreate = () => {
  Taro.navigateTo({ url: '/package_schedule/pages/settings/index' })
}
</script>

<style lang="scss">
.time-schedule-page { min-height: 100vh; background: var(--bg-primary); padding-bottom: 160rpx; }
.time-schedule-page__term-pill { display: flex; align-items: center; padding: 24rpx; font-size: var(--fs-26); color: var(--text-secondary); }
.time-schedule-page__list { padding: 0 16rpx; }
.time-schedule-page__card { background: var(--bg-card); border-radius: 16rpx; padding: 24rpx; margin-bottom: 16rpx; }
.time-schedule-page__card.active { border: 2rpx solid var(--accent); }
.time-schedule-page__card-top { display: flex; justify-content: space-between; align-items: center; }
.time-schedule-page__card-title { font-size: var(--fs-30); font-weight: 700; color: var(--text-primary); }
.time-schedule-page__card-action { display: flex; align-items: center; gap: 8rpx; font-size: var(--fs-26); color: var(--accent); }
.time-schedule-page__arrow { font-size: var(--fs-32); }
.time-schedule-page__divider { height: 1rpx; background: var(--border-light); margin: 16rpx 0; }
.time-schedule-page__use-btn { display: inline-block; padding: 12rpx 32rpx; background: var(--accent); color: #fff; border-radius: 24rpx; font-size: var(--fs-26); }
.time-schedule-page__used-text { display: inline-block; padding: 12rpx 32rpx; background: var(--bg-primary); color: var(--text-tertiary); border-radius: 24rpx; font-size: var(--fs-26); }
.time-schedule-page__bottom { position: fixed; bottom: 0; left: 0; right: 0; padding: 24rpx; background: var(--bg-card); box-shadow: 0 -4rpx 16rpx rgba(0,0,0,0.06); }
.time-schedule-page__create-btn { width: 100%; height: 88rpx; background: var(--accent); color: #fff; border-radius: 44rpx; font-size: var(--fs-32); border: none; }
</style>
