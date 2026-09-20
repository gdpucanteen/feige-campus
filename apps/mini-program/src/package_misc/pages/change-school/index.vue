<template>
  <view class="change-school-page">
    <CustomNavBar :title="t('选择学校')" show-back />

    <!-- 搜索栏 -->
    <view class="change-school-page__search">
      <input
        v-model="searchText"
        class="change-school-page__search-input"
        :placeholder="t('搜索我日常浏览的学校')"
        @confirm="handleSearch"
      />
      <view class="change-school-page__search-btn t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="handleSearch">{{ t('搜索') }}</view>
    </view>

    <!-- 搜索结果 -->
    <view v-if="showSearchResult" class="change-school-page__section">
      <view class="change-school-page__section-title">{{ t('搜索结果') }}</view>
      <view v-if="searchResults.length === 0" class="change-school-page__empty">{{ t('未找到相关学校') }}</view>
      <view
        v-for="school in searchResults"
        :key="school.schoolId"
        class="change-school-page__school t-press"
        hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="selectSchool(school)">
        <image v-if="school.schoolAddress" class="change-school-page__school-avatar" :src="school.schoolAddress" mode="aspectFill" />
        <view v-else class="change-school-page__school-avatar-placeholder">{{ school.schoolName?.[0] || '?' }}</view>
        <text class="change-school-page__school-name">{{ school.schoolName }}</text>
      </view>
    </view>

    <!-- 当前选择 -->
    <view v-else>
      <view v-if="currentSchool" class="change-school-page__section">
        <view class="change-school-page__section-title">{{ t('当前选择') }}</view>
        <view class="change-school-page__school t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="selectSchool(currentSchool)">
          <image v-if="currentSchool.schoolAddress" class="change-school-page__school-avatar" :src="currentSchool.schoolAddress" mode="aspectFill" />
          <view v-else class="change-school-page__school-avatar-placeholder">{{ currentSchool.schoolName?.[0] || '?' }}</view>
          <view>
            <text class="change-school-page__school-name">{{ currentSchool.schoolName }}</text>
            <text class="change-school-page__school-tag">{{ t('当前') }}</text>
          </view>
        </view>
      </view>

      <!-- 已开通院校 -->
      <view class="change-school-page__section">
        <view class="change-school-page__section-title">{{ t('已开通院校') }}</view>
        <view v-if="loading" class="change-school-page__loading">{{ t('加载中...') }}</view>
        <template v-for="school in schoolList" :key="school.schoolId">
          <view
            v-if="!currentSchool || school.schoolId !== currentSchool.schoolId"
            class="change-school-page__school t-press"
            hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="selectSchool(school)">
            <image v-if="school.schoolAddress" class="change-school-page__school-avatar" :src="school.schoolAddress" mode="aspectFill" />
            <view v-else class="change-school-page__school-avatar-placeholder">{{ school.schoolName?.[0] || '?' }}</view>
            <text class="change-school-page__school-name">{{ school.schoolName }}</text>
          </view>
        </template>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, onMounted, onUnmounted } from 'vue'
import Taro from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { contentApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const auth = useAuthStore()
const loading = ref(false)
const searchText = ref('')
const showSearchResult = ref(false)
type School = { schoolId?: number; schoolName?: string; schoolAddress?: string }
const schoolList = ref<School[]>([])
const searchResults = ref<School[]>([])
const currentSchool = ref<School | null>(null)

// BUG-29修复: 定时器句柄提到 setup 顶层
let navTimer: ReturnType<typeof setTimeout> | null = null
onUnmounted(() => {
  if (navTimer) { clearTimeout(navTimer); navTimer = null }
})

onMounted(async () => {
  await loadSchools()
})

const loadSchools = async () => {
  loading.value = true
  try {
    const res = await contentApi.getSchools() as School[]
    const list = Array.isArray(res) ? res : []
    schoolList.value = list
    // 找到当前学校
    currentSchool.value = list.find((s) => s.schoolId === auth.schoolId) || null
  } catch (e) {
    Taro.showToast({ title: e instanceof Error ? e.message : t('加载失败'), icon: 'none' })
  } finally {
    loading.value = false
  }
}

const handleSearch = async () => {
  if (!searchText.value.trim()) {
    showSearchResult.value = false
    return
  }

  try {
    const res = await contentApi.searchSchool('', searchText.value) as School[]
    searchResults.value = Array.isArray(res) ? res : []
    showSearchResult.value = true
  } catch {
    // 降级：本地搜索
    searchResults.value = schoolList.value.filter(s =>
      s.schoolName?.includes(searchText.value)
    )
    showSearchResult.value = true
  }
}

const selectSchool = (school: School) => {
  if (!school?.schoolId) return

  Taro.showModal({
    title: t('切换学校'),
    content: `${t('确定切换到')}「${school.schoolName}」${t('吗？')}`,
    success: (res) => {
      if (res.confirm) {
        auth.setSchoolId(Number(school.schoolId))
        currentSchool.value = school
        Taro.showToast({ title: t('切换成功'), icon: 'success' })
        // BUG-29修复: 定时器句柄提到 setup 顶层，onUnmounted 在同步 setup 期间注册
        // （原先在异步回调里注册 onUnmounted，钩子永不生效，重复确认会多次 reLaunch）
        navTimer = setTimeout(() => {
          Taro.reLaunch({ url: '/pages/index/index' })
        }, 1000)
      }
    }
  })
}
</script>

<style lang="scss">
.change-school-page {
  min-height: 100vh; background: var(--bg-primary);

  &__search {
    display: flex; align-items: center; padding: 16rpx 24rpx; background: var(--bg-card); gap: 16rpx;
  }
  &__search-input { flex: 1; height: 72rpx; background: var(--bg-primary); border-radius: 36rpx; padding: 0 32rpx; font-size: var(--fs-28); }
  &__search-btn { color: var(--accent); font-size: var(--fs-28); font-weight: 600; }

  &__section { background: var(--bg-card); margin-top: 16rpx; padding: 0 24rpx; }
  &__section-title { font-size: var(--fs-24); color: gray; font-weight: 700; padding: 24rpx 0 12rpx; }
  &__loading { text-align: center; padding: 60rpx; color: var(--text-tertiary); font-size: var(--fs-28); }
  &__empty { text-align: center; padding: 60rpx; color: var(--text-tertiary); font-size: var(--fs-28); }

  &__school {
    display: flex; align-items: center; padding: 24rpx 0; border-bottom: 1rpx solid var(--separator);
  }
  &__school:last-child { border: none; }
  &__school-avatar { width: 80rpx; height: 80rpx; border-radius: 50%; margin-right: 24rpx; background: var(--border-light); }
  &__school-avatar-placeholder { width: 80rpx; height: 80rpx; border-radius: 50%; margin-right: 24rpx; background: var(--accent-light); color: #fff; display: flex; align-items: center; justify-content: center; font-size: var(--fs-36); font-weight: 700; }
  &__school-name { font-size: var(--fs-30); font-weight: 700; color: var(--text-primary); }
  &__school-tag { font-size: var(--fs-22); color: var(--accent); background: var(--secondary-bg); padding: 4rpx 12rpx; border-radius: 6rpx; margin-left: 12rpx; }
}
</style>
