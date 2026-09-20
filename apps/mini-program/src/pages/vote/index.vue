<template>
  <view class="vote-page">
    <CustomNavBar :title="t('发起投票')" show-back />

    <!-- 投票配置弹窗 -->
    <view v-if="showConfig" class="vote-config">
      <scroll-view scroll-y class="vote-config__scroll">
        <view class="vote-config__section">
          <input v-model="title" class="vote-config__title-input" :placeholder="t('添加标题')" />
        </view>

        <view class="vote-config__section">
          <view v-for="(item, index) in voteOptions" :key="index" class="vote-config__option">
            <input v-model="item.value" class="vote-config__option-input" :placeholder="'选项' + (index + 1)" />
            <view v-if="voteOptions.length > 2" class="vote-config__option-del t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="removeOption(index)">✕</view>
          </view>
          <view class="vote-config__add t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="addOption">
            <text class="vote-config__add-icon">+</text>
            <text>{{ t('添加选项') }}</text>
          </view>
        </view>

        <view class="vote-config__section">
          <text class="vote-config__label">{{ t('投票类型') }}</text>
          <view class="vote-config__choices">
            <view class="vote-config__choice t-press" :class="{ active: voteType === 1 }" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="voteType = 1">{{ t('单选') }}</view>
            <view class="vote-config__choice t-press" :class="{ active: voteType === 2 }" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="voteType = 2">{{ t('多选') }}</view>
          </view>
        </view>

        <view class="vote-config__section">
          <text class="vote-config__label">{{ t('投票有效期') }}</text>
          <view class="vote-config__choices">
            <view v-for="d in [1, 7, 30, 90]" :key="d" class="vote-config__choice t-press" :class="{ active: expireDays === d }" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="expireDays = d">
              {{ d === 1 ? t('一天') : d + '天' }}
            </view>
          </view>
          <!-- AJ1: 倍计时显示 -->
          <view class="vote-config__expire-hint u-inline-row"><view class="fi fi--xs fi-clock" /><text>{{ t('截止时间') }}: {{ getExpireDate() }}</text></view>
        </view>

        <button
          class="vote-config__next"
          :class="{ disabled: !canProceed }"
          :disabled="!canProceed"
          @tap="showConfig = false"
        >{{ t('下一步') }}</button>
      </scroll-view>
    </view>

    <!-- 投票内容编辑 -->
    <view v-else class="vote-content">
      <view class="vote-content__title">{{ title }}</view>
      <textarea v-model="contentText" class="vote-content__text" :placeholder="t('投票补充内容...')" :auto-height="true" maxlength="-1" />
      <view class="vote-content__preview t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="showConfig = true">
        <view class="vote-content__preview-type">{{ voteType === 1 ? t('单选') : t('多选') }}</view>
        <view v-for="(item, index) in voteOptions" :key="index" class="vote-content__preview-option">{{ item.value }}</view>
      </view>
      <button class="vote-content__submit" :loading="submitting" @tap="handleSubmit">{{ t('发布') }}</button>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, reactive, computed } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { contentApi, auxiliaryApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const auth = useAuthStore()
const showConfig = ref(true)
const submitting = ref(false)
const title = ref('')
const contentText = ref('')
const voteType = ref(1)
const expireDays = ref(1)
const voteOptions = reactive<Array<{ value: string }>>([{ value: '' }, { value: '' }])
let plateId = ''

useLoad((options) => {
  if (options?.plateId) plateId = options.plateId
})

const canProceed = computed(() => title.value && voteOptions[0]?.value && voteOptions[1]?.value)

// AJ1: 计算截止日期
const getExpireDate = () => {
  const d = new Date()
  d.setDate(d.getDate() + expireDays.value)
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
}

const addOption = () => voteOptions.push({ value: '' })
const removeOption = (index: number) => voteOptions.splice(index, 1)

const handleSubmit = async () => {
  if (!auth.isAuthenticated) { Taro.showToast({ title: t('请先登录'), icon: 'none' }); return }
  if (!canProceed.value) { Taro.showToast({ title: t('请完善投票信息'), icon: 'none' }); return }
  // BUG-12修复: 后端 ContentPublishDTO 的 contentText 为 @NotBlank（"内容不能为空"），
  // 投票补充内容留空提交会被后端 400 拒绝（且此时帖子尚未创建，两步流程第一步即失败）
  if (!contentText.value.trim()) { Taro.showToast({ title: t('请填写投票补充内容'), icon: 'none' }); return }

  submitting.value = true
  try {
    // 1. 发布帖子（contentType: 1 表示投票帖）
    const publishData = {
      title: title.value,
      contentText: contentText.value,
      contentType: 1,
      plateId,
      schoolId: auth.schoolId,
    }
    const result = await contentApi.publish(publishData)
    const contentId = result?.contentId || result?.id || ''

    // 2. 为帖子创建投票选项
    if (contentId) {
      for (const opt of voteOptions) {
        if (opt.value) {
          await auxiliaryApi.createVote(
            String(contentId),
            voteType.value === 2 ? 1 : 0,
            opt.value,
            expireDays.value
          )
        }
      }
    }

    Taro.showToast({ title: t('发布成功'), icon: 'success' })
    setTimeout(() => Taro.reLaunch({ url: '/pages/index/index' }), 1000)
  } catch (e: unknown) {
    Taro.showToast({ title: (e as Error)?.message || t('发布失败'), icon: 'none' })
  } finally {
    submitting.value = false
  }
}
</script>

<style lang="scss">
.vote-page { min-height: 100vh; background: var(--bg-primary); }

.vote-config {
  &__scroll { max-height: calc(100vh - 132rpx); }
  &__section { background: var(--bg-card); margin: 16rpx; border-radius: 16rpx; padding: 24rpx; }
  &__title-input { width: 100%; height: 72rpx; font-size: var(--fs-32); font-weight: 600; }
  &__option { display: flex; align-items: center; margin-bottom: 16rpx; }
  &__option-input { flex: 1; height: 72rpx; background: var(--bg-primary); border-radius: 12rpx; padding: 0 24rpx; font-size: var(--fs-28); }
  &__option-del { margin-left: 16rpx; color: var(--danger); font-size: var(--fs-32); }
  &__add { display: flex; align-items: center; justify-content: center; border: 2rpx dashed var(--border-color); border-radius: 12rpx; padding: 20rpx; color: var(--accent); }
  &__add-icon { font-size: var(--fs-36); margin-right: 8rpx; }
  &__label { font-size: var(--fs-28); font-weight: 600; color: var(--text-primary); display: block; margin-bottom: 16rpx; }
  &__expire-hint { font-size: var(--fs-24); color: var(--text-tertiary); margin-top: 12rpx; display: block; }
  &__choices { display: flex; flex-wrap: wrap; gap: 16rpx; }
  &__choice { padding: 16rpx 32rpx; background: var(--bg-primary); border-radius: 12rpx; font-size: var(--fs-26); color: var(--text-secondary); }
  &__choice.active { background: var(--accent); color: #fff; }
  &__next { width: calc(100% - 32rpx); margin: 32rpx 16rpx; height: 88rpx; background: var(--accent); color: #fff; border-radius: 44rpx; font-size: var(--fs-32); border: none; }
  &__next.disabled { background: #ccc; }
}

.vote-content {
  padding: 24rpx;
  &__title { font-size: var(--fs-36); font-weight: 700; margin-bottom: 16rpx; }
  &__text { width: 100%; min-height: 200rpx; background: var(--bg-card); border-radius: 16rpx; padding: 24rpx; font-size: var(--fs-28); margin-bottom: 16rpx; }
  &__preview { background: var(--bg-primary); border-radius: 16rpx; padding: 24rpx; margin-bottom: 32rpx; }
  &__preview-type { font-size: var(--fs-24); color: var(--text-tertiary); margin-bottom: 16rpx; }
  &__preview-option { background: var(--bg-card); border: 2rpx solid var(--border-color); border-radius: 12rpx; text-align: center; padding: 20rpx; margin-bottom: 16rpx; font-size: var(--fs-28); }
  &__submit { width: 100%; height: 88rpx; background: var(--accent); color: #fff; border-radius: 44rpx; font-size: var(--fs-32); border: none; }
}
</style>
