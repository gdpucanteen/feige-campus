<template>
  <view class="school-list-page">
    <CustomNavBar :title="t('选择学校')" show-back />
    <!-- 搜索 -->
    <view class="school-list-page__search">
      <input class="school-list-page__search-input" :placeholder="t('搜索学校名称...')" :value="keyword"
        @input="(e: any) => keyword = e.detail.value" @confirm="search" />
      <button class="school-list-page__search-btn" @tap="search">{{ t('搜索') }}</button>
    </view>
    <!-- 学校列表 -->
    <scroll-view scroll-y class="school-list-page__scroll">
      <view v-for="school in list" :key="school.schoolId || school.id" class="school-list-page__card t-press"
        hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="selectSchool(school)">
        <view class="school-list-page__logo">
          <image v-if="school.logo" :src="school.logo" mode="aspectFill" class="school-list-page__logo-img" />
          <view class="medal medal--xs medal--accent"><view class="fi fi--md fi-cap" /></view>
        </view>
        <view class="school-list-page__info">
          <text class="school-list-page__name">{{ school.schoolName || school.name }}</text>
          <text class="school-list-page__desc">{{ school.province || '' }}{{ school.city ? ' · ' + school.city : '' }}</text>
        </view>
        <text v-if="selectedId === (school.schoolId || school.id)" class="school-list-page__check">✓</text>
      </view>
      <view v-if="list.length === 0 && !loading" class="school-list-page__empty">
        <text>{{ t('暂无学校数据') }}</text>
      </view>
    </scroll-view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { contentApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

interface SchoolItem {
  schoolId?: number
  id?: number
  schoolName?: string
  name?: string
  logo?: string
  province?: string
  city?: string
}

const { t } = useI18n()
const auth = useAuthStore()
const keyword = ref('')
const list = ref<SchoolItem[]>([])
const loading = ref(true)
const selectedId = ref(auth.schoolId)

useLoad(() => loadSchools())

const loadSchools = async () => {
  loading.value = true
  try {
    const res = await contentApi.getSchools()
    list.value = (res || []) as SchoolItem[]
  } catch { Taro.showToast({ title: t('加载失败'), icon: 'none' }) }
  finally { loading.value = false }
}

const search = async () => {
  if (!keyword.value) { loadSchools(); return }
  try {
    // BUG-13修复: 后端 searchSchool(appId, keyword) 的 appId 是微信 AppID 字符串（eq School::getAppId），
    // 传学校数字 ID 永远匹配不到 → 搜索恒为空；与 change-school 页一致传空串由后端全量检索
    const res = await contentApi.searchSchool('', keyword.value)
    list.value = (res || []) as SchoolItem[]
  } catch { Taro.showToast({ title: t('搜索失败'), icon: 'none' }) }
}

const selectSchool = (school: SchoolItem) => {
  const id = school.schoolId || school.id
  const name = school.schoolName || school.name
  // 通过 eventCenter 通知广场页刷新
  Taro.eventCenter.trigger('cross:schoolChanged', { schoolId: id, schoolName: name })
  Taro.navigateBack()
}
</script>

<style lang="scss">
.school-list-page {
  min-height: 100vh; background: var(--bg-primary);
  &__search { display: flex; gap: 12rpx; padding: 16rpx 24rpx; background: var(--bg-card); }
  &__search-input { flex: 1; height: 64rpx; background: var(--bg-primary); border-radius: 32rpx; padding: 0 24rpx; font-size: var(--fs-26); }
  &__search-btn { width: 120rpx; height: 64rpx; background: var(--accent); color: #fff; border-radius: 32rpx; font-size: var(--fs-26); border: none; line-height: 64rpx; }
  &__scroll { height: calc(100vh - 220rpx); }
  &__card { display: flex; align-items: center; background: var(--bg-card); margin: 12rpx 16rpx; border-radius: 16rpx; padding: 24rpx; }
  &__logo { width: 80rpx; height: 80rpx; border-radius: 16rpx; background: var(--border-light); display: flex; align-items: center; justify-content: center; flex-shrink: 0; overflow: hidden; }
  &__logo-img { width: 100%; height: 100%; }
  &__info { flex: 1; margin-left: 20rpx; }
  &__name { font-size: var(--fs-30); font-weight: 600; color: var(--text-primary); display: block; }
  &__desc { font-size: var(--fs-24); color: var(--text-tertiary); }
  &__check { font-size: var(--fs-40); color: var(--accent); }
  &__empty { text-align: center; padding: 80rpx; font-size: var(--fs-28); color: var(--text-disabled); }
}
</style>
