<template>
  <view class="report-page">
    <CustomNavBar :title="t('举报')" show-back />
    <view class="report-page__form">
      <!-- 举报类型 -->
      <view class="report-page__section">
        <text class="report-page__label">{{ t('举报类型') }}</text>
        <view class="report-page__types">
          <view v-for="t in reportTypes" :key="t.value" class="report-page__type-item t-press"
            :class="{ 'report-page__type-item--active': selectedType === t.value }"
            hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="selectedType = t.value">
            <text>{{ t.label }}</text>
          </view>
        </view>
      </view>
      <!-- 举报描述 -->
      <view class="report-page__section">
        <text class="report-page__label">{{ t('详细描述') }}</text>
        <textarea class="report-page__textarea" :placeholder="t('请描述举报原因，提供必要细节...')" :value="description"
          maxlength="500" @input="(e: any) => description = e.detail.value" />
        <text class="report-page__count">{{ description.length }}/500</text>
      </view>
      <!-- 截图上传 -->
      <view class="report-page__section">
        <text class="report-page__label">{{ t('上传截图（可选）') }}</text>
        <view class="report-page__images">
          <view v-for="(img, idx) in images" :key="idx" class="report-page__image-item">
            <image :src="img" mode="aspectFill" class="report-page__image-preview" />
            <text class="report-page__image-remove t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="removeImage(idx)">✕</text>
          </view>
          <view v-if="images.length < 3" class="report-page__image-add t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="chooseImage">
            <text style="font-size: 48rpx; color: #ccc">+</text>
          </view>
        </view>
      </view>
      <!-- 提交 -->
      <view class="report-page__submit">
        <button class="report-page__submit-btn" :disabled="submitting" @tap="handleSubmit">
          {{ submitting ? t('提交中...') : t('提交举报') }}
        </button>
      </view>
      <view class="report-page__notice">
        <view class="u-inline-row"><view class="fi fi--xs fi-alert" /><text>恶意举报将受到平台处罚，请确保举报内容真实有效。</text></view>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import Taro, { useLoad, useRouter } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { informApi, ossApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const router = useRouter()
const auth = useAuthStore()
const targetId = ref(router.params.targetId || router.params.contentId || '')
const selectedType = ref(1)
const description = ref('')
const images = ref<string[]>([])
const submitting = ref(false)

const reportTypes = [
  { label: t('垃圾广告'), value: 1 },
  { label: t('违法违规'), value: 2 },
  { label: t('色情低俗'), value: 3 },
  { label: t('恶意刷屏'), value: 4 },
  { label: t('人身攻击'), value: 5 },
  { label: t('侵权抄袭'), value: 6 },
  { label: t('其他'), value: 99 },
]

useLoad(() => {
  if (!auth.isAuthenticated) {
    Taro.showModal({
      title: t('提示'), content: t('请先登录后再举报'),
      showCancel: false,
      success: () => Taro.navigateBack()
    })
  }
})

const chooseImage = () => {
  Taro.chooseImage({ count: 3 - images.value.length }).then(async (res) => {
    for (const path of res.tempFilePaths) {
      try {
        const url = await ossApi.uploadImage(path, 'report')
        images.value.push(url)
      } catch { Taro.showToast({ title: t('图片上传失败'), icon: 'none' }) }
    }
  }).catch(() => { /* 用户取消选图，忽略 */ })
}

const removeImage = (idx: number) => { images.value.splice(idx, 1) }

const handleSubmit = async () => {
  if (!description.value.trim()) { Taro.showToast({ title: t('请填写举报描述'), icon: 'none' }); return }
  if (!targetId.value) { Taro.showToast({ title: t('缺少举报目标'), icon: 'none' }); return }
  submitting.value = true
  try {
    // BUG-19修复: 对齐后端 InformSubmitDTO（contentId/targetId/targetText/informInfo/informUrl/isContent）。
    // 原先发 type/description/images/schoolId 全部被丢弃，informInfo 缺失触发 @Valid 400 → 举报 100% 失败。
    // 后端无举报类型枚举字段，类型并入 informInfo 描述。
    const typeLabel = reportTypes.find((r) => r.value === selectedType.value)?.label
    // 注: services 层 InformSubmitParams 类型未同步后端 DTO，此处按后端真实字段提交并断言
    const payload = {
      contentId: router.params.contentId || undefined,
      targetId: targetId.value,
      targetText: (router.params.targetText ? (() => { try { return decodeURIComponent(router.params.targetText) } catch { return router.params.targetText } })() : ''),
      informInfo: typeLabel ? `【${typeLabel}】${description.value.trim()}` : description.value.trim(),
      informUrl: images.value.join(','),
      isContent: router.params.contentId ? 1 : 0,
    }
    await informApi.submit(payload as unknown as Parameters<typeof informApi.submit>[0])
    Taro.showModal({
      title: t('举报成功'), content: t('我们将在24小时内处理你的举报，感谢你的贡献！'),
      showCancel: false,
      success: () => Taro.navigateBack()
    })
  } catch (e) { Taro.showToast({ title: e instanceof Error ? e.message : t('提交失败'), icon: 'none' }) }
  finally { submitting.value = false }
}
</script>

<style lang="scss">
.report-page {
  min-height: 100vh; background: var(--bg-primary); padding-bottom: env(safe-area-inset-bottom);
  &__form { padding: 16rpx; }
  &__section { background: var(--bg-card); border-radius: 16rpx; padding: 24rpx; margin-bottom: 16rpx; }
  &__label { font-size: var(--fs-28); font-weight: 600; color: var(--text-primary); display: block; margin-bottom: 16rpx; }
  &__types { display: flex; flex-wrap: wrap; gap: 16rpx; }
  &__type-item { padding: 12rpx 24rpx; background: var(--bg-primary); border-radius: 32rpx; font-size: var(--fs-26); color: var(--text-secondary); border: 2rpx solid transparent; }
  &__type-item--active { background: var(--accent-bg); border-color: var(--accent); color: var(--accent); font-weight: 600; }
  &__textarea { width: 100%; height: 200rpx; background: var(--bg-primary); border-radius: 12rpx; padding: 16rpx; font-size: var(--fs-26); box-sizing: border-box; }
  &__count { display: block; text-align: right; font-size: var(--fs-22); color: var(--text-disabled); margin-top: 8rpx; }
  &__images { display: flex; gap: 16rpx; flex-wrap: wrap; }
  &__image-item { position: relative; width: 160rpx; height: 160rpx; }
  &__image-preview { width: 100%; height: 100%; border-radius: 12rpx; }
  &__image-remove { position: absolute; top: -10rpx; right: -10rpx; width: 40rpx; height: 40rpx; background: var(--danger); color: #fff; border-radius: 50%; text-align: center; line-height: 40rpx; font-size: var(--fs-22); }
  &__image-add { width: 160rpx; height: 160rpx; background: var(--bg-primary); border: 2rpx dashed var(--separator); border-radius: 12rpx; display: flex; align-items: center; justify-content: center; }
  &__submit { padding: 16rpx 0; }
  &__submit-btn { width: 100%; height: 88rpx; background: var(--accent); color: #fff; border-radius: 44rpx; font-size: var(--fs-30); border: none; }
  &__notice { padding: 16rpx; }
  &__notice text { font-size: var(--fs-24); color: var(--warning); }
}
</style>
