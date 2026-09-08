<template>
  <view class="publish-page">
    <CustomNavBar :title="t('发布跑腿')" show-back />
    <view class="form">
      <input v-model="form.orderTitle" class="form__input" :placeholder="t('任务标题')" />
      <textarea v-model="form.orderContent" class="form__textarea" :placeholder="t('详细描述')" />
      <input v-model="form.orderStartPlace" class="form__input" :placeholder="t('取件地址')" />
      <input v-model="form.orderEndPlace" class="form__input" :placeholder="t('送达地址')" />
      <input v-model="form.orderContact" class="form__input" :placeholder="t('联系方式')" />
      <view class="form__row">
        <text>{{ t('费用') }}</text>
        <input v-model="form.orderCost" class="form__price" type="digit" placeholder="¥" />
      </view>
      <button class="form__submit" :loading="submitting" @tap="handleSubmit">{{ t('发布') }}</button>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, reactive } from 'vue'
import Taro from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { errandApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const auth = useAuthStore()
const submitting = ref(false)
const form = reactive({ orderTitle: '', orderContent: '', orderStartPlace: '', orderEndPlace: '', orderContact: '', orderCost: '' as string | number, schoolId: auth.schoolId })

const handleSubmit = async () => {
  // BUG-7修复: 防重复提交守卫，请求在途时忽略再次点击
  if (submitting.value) return
  if (!form.orderTitle) { Taro.showToast({ title: t('请输入标题'), icon: 'none' }); return }
  // BUG-7修复(附带): 前置校验费用，避免空/0/负数到达后端才被拒，用户只见笼统"发布失败"
  const cost = parseFloat(String(form.orderCost))
  if (isNaN(cost) || cost <= 0) { Taro.showToast({ title: t('请输入有效费用'), icon: 'none' }); return }
  submitting.value = true
  try { await errandApi.publish(form); Taro.showToast({ title: t('发布成功'), icon: 'success' }); setTimeout(() => Taro.navigateBack(), 1000) }
  catch { Taro.showToast({ title: t('发布失败'), icon: 'none' }) } finally { submitting.value = false }
}
</script>

<style lang="scss">
.publish-page { min-height: 100vh; background: #f5f5f5; }
.form { padding: 24rpx; }
.form__input { width: 100%; height: 80rpx; background: #fff; border-radius: 12rpx; padding: 0 24rpx; font-size: 28rpx; margin-bottom: 16rpx; }
.form__textarea { width: 100%; height: 200rpx; background: #fff; border-radius: 12rpx; padding: 24rpx; font-size: 28rpx; margin-bottom: 16rpx; }
.form__row { display: flex; align-items: center; background: #fff; border-radius: 12rpx; padding: 24rpx; margin-bottom: 32rpx; }
.form__price { flex: 1; margin-left: 16rpx; font-size: 32rpx; font-weight: 600; color: #ff4d4f; }
.form__submit { width: 100%; height: 88rpx; background: #4f46e5; color: #fff; border-radius: 44rpx; font-size: 32rpx; border: none; }
</style>
