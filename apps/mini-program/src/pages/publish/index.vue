<template>
  <view class="publish-page">
    <CustomNavBar title="发帖" show-back />
    <view class="form">
      <input class="form__input" v-model="form.title" placeholder="请输入标题" />
      <textarea class="form__textarea" v-model="form.contentText" placeholder="分享你的想法..." />
      <view class="form__plate" @tap="goChoosePlate">
        <text>{{ selectedPlate ? selectedPlate.plateName : '选择板块' }}</text>
        <text>›</text>
      </view>
      <button class="form__submit" @tap="handleSubmit" :loading="submitting">发布</button>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, reactive, onUnmounted } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { contentApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const submitting = ref(false)
const selectedPlate = ref<any>(null)
const form = reactive({ title: '', contentText: '', plateId: '', schoolId: auth.schoolId, contentType: 0, visibleRange: 0 })

// 修复: 使用具名回调以便卸载时清理
const choosePlateCallback = (plate: any) => {
  selectedPlate.value = plate
  form.plateId = plate.plateId
}

useLoad(() => {
  // 接收选板块回调
  Taro.eventCenter.once('choosePlate', choosePlateCallback)
})

// 修复: 页面卸载时移除事件监听，防止内存泄漏
// M3修复: 同时清理 setTimeout，防止卸载后执行导航
let navTimer: ReturnType<typeof setTimeout> | null = null
onUnmounted(() => {
  Taro.eventCenter.off('choosePlate', choosePlateCallback)
  if (navTimer) clearTimeout(navTimer)
})

const goChoosePlate = () => Taro.navigateTo({ url: '/pages/choose-plate/index' })

const handleSubmit = async () => {
  if (!auth.isAuthenticated) { Taro.showToast({ title: '请先登录', icon: 'none' }); return }
  if (!form.title) { Taro.showToast({ title: '请输入标题', icon: 'none' }); return }
  // 修复Bug#59: 校验内容不能为空，防止发布空内容帖子
  if (!form.contentText || !form.contentText.trim()) { Taro.showToast({ title: '请输入内容', icon: 'none' }); return }
  if (form.contentText.length > 5000) { Taro.showToast({ title: '内容不能超过5000字', icon: 'none' }); return }
  if (!form.plateId) { Taro.showToast({ title: '请选择板块', icon: 'none' }); return }
  submitting.value = true
  try {
    await contentApi.publish(form)
    Taro.showToast({ title: '发布成功', icon: 'success' })
    // M3修复: 存储timer ID以便卸载时清理
    navTimer = setTimeout(() => Taro.navigateBack(), 1000)
  } catch { Taro.showToast({ title: '发布失败', icon: 'none' }) } finally { submitting.value = false }
}
</script>

<style lang="scss">
.publish-page { min-height: 100vh; background: #f5f5f5; }
.form { padding: 24rpx; }
.form__input { width: 100%; height: 80rpx; background: #fff; border-radius: 12rpx; padding: 0 24rpx; font-size: 30rpx; margin-bottom: 16rpx; }
.form__textarea { width: 100%; height: 300rpx; background: #fff; border-radius: 12rpx; padding: 24rpx; font-size: 28rpx; margin-bottom: 16rpx; }
.form__plate { display: flex; justify-content: space-between; align-items: center; background: #fff; border-radius: 12rpx; padding: 24rpx; font-size: 28rpx; color: #666; margin-bottom: 32rpx; }
.form__submit { width: 100%; height: 88rpx; background: #4f46e5; color: #fff; border-radius: 44rpx; font-size: 32rpx; border: none; }
</style>
