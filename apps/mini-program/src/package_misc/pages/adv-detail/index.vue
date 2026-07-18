<template>
  <view class="adv-detail-page">
    <CustomNavBar :title="advInfo.title || '广告详情'" show-back />

    <view v-if="loading" class="adv-detail-page__loading">加载中...</view>

    <view v-else-if="advInfo.advId" class="adv-detail-page__content">
      <!-- 广告图片 -->
      <image v-if="advInfo.advImg" class="adv-detail-page__img" :src="advInfo.advImg" mode="widthFix" />

      <!-- 广告标题 -->
      <view class="adv-detail-page__title">{{ advInfo.title }}</view>

      <!-- 广告描述 -->
      <view v-if="advInfo.advDesc" class="adv-detail-page__desc">{{ advInfo.advDesc }}</view>

      <!-- 广告内容（富文本） -->
      <view v-if="advInfo.advContent" class="adv-detail-page__rich">
        <rich-text :nodes="advInfo.advContent" />
      </view>

      <!-- 表单 -->
      <view v-if="advInfo.formJson && advInfo.formJson.formText" class="adv-detail-page__form">
        <view class="adv-detail-page__form-title">{{ advInfo.formJson.formText }}</view>
        <view class="adv-detail-page__form-warn">
          你的信息会严格受法律保护，仅被广告方知晓。请勿恶意填写他人信息或无效信息，违者帐号将被处以封禁。
        </view>

        <view v-for="(field, i) in formFields" :key="i" class="adv-detail-page__form-item">
          <text v-if="field.kind === 3" class="adv-detail-page__form-required">*</text>
          <text class="adv-detail-page__form-label">{{ field.title }}</text>
          <input v-if="field.kind === 1 || field.kind === 3" class="adv-detail-page__form-input" v-model="field.value" :placeholder="field.placeholder" />
          <picker v-else-if="field.kind === 2 || field.kind === 4" @change="(e: any) => onPickerChange(e, field)" :value="field.index || 0" :range="field.options">
            <view class="adv-detail-page__form-picker">{{ field.value || field.placeholder }}</view>
          </picker>
        </view>

        <button class="adv-detail-page__form-submit" @tap="handleSubmit" :loading="submitting">提交</button>
      </view>

      <!-- 联系方式 -->
      <view v-if="advInfo.contactInfo" class="adv-detail-page__contact">
        <text class="adv-detail-page__contact-label">联系方式：</text>
        <text class="adv-detail-page__contact-value">{{ advInfo.contactInfo }}</text>
      </view>
    </view>

    <view v-else class="adv-detail-page__empty">广告内容不存在或已下架</view>
  </view>
</template>

<script setup lang="ts">
import { ref, reactive } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { operationApi, commonApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const loading = ref(true)
const submitting = ref(false)
const advInfo = ref<any>({})
const formFields = ref<any[]>([])

useLoad(async (options) => {
  const advId = options?.id || ''
  if (!advId) { loading.value = false; return }

  try {
    // 从广告列表中查找指定广告
    const list: any = await operationApi.advList(auth.schoolId)
    const found = Array.isArray(list) ? list.find((a: any) => String(a.advId || a.id) === String(advId)) : null
    if (found) {
      advInfo.value = found
      // 解析 formJson
      if (found.formJson) {
        try {
          const formJson = typeof found.formJson === 'string' ? JSON.parse(found.formJson) : found.formJson
          advInfo.value.formJson = formJson
          if (formJson.signInfo) {
            formFields.value = formJson.signInfo.map((f: any) => ({ ...f, value: '', index: -1 }))
          }
        } catch (e) {
          console.warn('表单JSON解析失败', e)
        }
      }
      // 动态设置导航栏标题
      if (found.title) {
        Taro.setNavigationBarTitle({ title: found.title })
      }
    }
  } catch (e: any) {
    console.warn('加载广告详情失败', e)
    Taro.showToast({ title: e?.message || '加载失败', icon: 'none' })
  } finally {
    loading.value = false
  }
})

const onPickerChange = (e: any, field: any) => {
  field.index = e.detail.value
  field.value = field.options[e.detail.value]
}

const handleSubmit = async () => {
  // 验证必填字段
  for (const f of formFields.value) {
    if (f.kind === 3 && !f.value) {
      Taro.showToast({ title: `请填写${f.title}`, icon: 'none' })
      return
    }
  }

  submitting.value = true
  try {
    // D10修复: 提交广告表单数据到后端
    const formData: Record<string, unknown> = {}
    formFields.value.forEach(f => { formData[f.title] = f.value })
    await commonApi.comment(advInfo.value.advId || advInfo.value.id, {
      content: JSON.stringify(formData),
      type: 'adv_form',
      advId: advInfo.value.advId || advInfo.value.id,
    } as Record<string, string | number | boolean | undefined>)
    Taro.showToast({ title: '提交成功', icon: 'success' })
    setTimeout(() => Taro.navigateBack(), 1500)
  } catch (e: any) {
    Taro.showToast({ title: e?.message || '提交失败', icon: 'none' })
  } finally {
    submitting.value = false
  }
}
</script>

<style lang="scss">
.adv-detail-page {
  min-height: 100vh; background: #f5f5f5;

  &__loading, &__empty { text-align: center; padding: 120rpx; color: #999; font-size: 28rpx; }

  &__content { background: #fff; margin: 16rpx; border-radius: 20rpx; overflow: hidden; }
  &__img { width: 100%; }
  &__title { font-size: 36rpx; font-weight: 700; padding: 24rpx; color: #333; }
  &__desc { font-size: 28rpx; color: #666; padding: 0 24rpx 24rpx; line-height: 1.6; }
  &__rich { padding: 0 24rpx 24rpx; font-size: 28rpx; }

  &__form { padding: 24rpx; border-top: 1rpx solid #f0f0f0; }
  &__form-title { font-size: 32rpx; font-weight: 700; margin-bottom: 12rpx; }
  &__form-warn { font-size: 22rpx; color: #ff4d4f; margin-bottom: 20rpx; line-height: 1.5; }
  &__form-item { display: flex; align-items: center; padding: 16rpx 0; border-bottom: 1rpx solid #f5f5f5; }
  &__form-required { color: #ff4d4f; margin-right: 4rpx; }
  &__form-label { width: 160rpx; font-size: 28rpx; font-weight: 600; color: #333; flex-shrink: 0; }
  &__form-input { flex: 1; font-size: 28rpx; }
  &__form-picker { flex: 1; font-size: 28rpx; color: #666; }
  &__form-submit { width: 100%; height: 80rpx; background: #4f46e5; color: #fff; border-radius: 40rpx; font-size: 30rpx; border: none; margin-top: 24rpx; }

  &__contact { display: flex; padding: 24rpx; margin-top: 16rpx; background: #fff; border-radius: 16rpx; }
  &__contact-label { font-size: 28rpx; color: #999; }
  &__contact-value { font-size: 28rpx; color: #4f46e5; }
}
</style>
