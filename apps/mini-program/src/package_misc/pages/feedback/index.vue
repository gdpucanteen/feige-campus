<template>
  <view class="feedback-page">
    <CustomNavBar :title="t('意见反馈')" show-back />

    <view class="feedback-page__form">
      <!-- 反馈类型 -->
      <view class="feedback-page__section">
        <text class="feedback-page__label">{{ t('反馈类型') }}</text>
        <view class="feedback-page__types">
          <view
            v-for="tp in feedbackTypes"
            :key="tp.value"
            :class="['feedback-page__type', { 'feedback-page__type--active': form.type === tp.value }]"
            class="t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="form.type = tp.value">{{ tp.label }}</view>
        </view>
      </view>

      <!-- 内容 -->
      <view class="feedback-page__section">
        <text class="feedback-page__label">{{ t('问题描述') }}</text>
        <textarea
          v-model="form.content"
          class="feedback-page__textarea"
          :placeholder="t('请详细描述您遇到的问题或建议...')"
          :maxlength="500"
          :auto-height="true"
        />
        <text class="feedback-page__count">{{ form.content.length }}/500</text>
      </view>

      <!-- 联系方式 -->
      <view class="feedback-page__section">
        <text class="feedback-page__label">{{ t('联系方式（选填）') }}</text>
        <input
          v-model="form.contact"
          class="feedback-page__input"
          :placeholder="t('QQ/微信/邮箱，方便我们回复您')"
          :maxlength="50"
        />
      </view>

      <!-- 提交 -->
      <button
        class="feedback-page__submit"
        :loading="submitting"
        :disabled="!form.content.trim()"
        @tap="handleSubmit"
      >{{ t('提交反馈') }}</button>

      <!-- 历史反馈 -->
      <view v-if="historyList.length > 0" class="feedback-page__history">
        <text class="feedback-page__history-title">{{ t('我的反馈') }}</text>
        <view v-for="item in historyList" :key="item.id" class="feedback-page__history-item">
          <view class="feedback-page__history-header">
            <text class="feedback-page__history-type">{{ getTypeLabel(item.type) }}</text>
            <text :class="['feedback-page__history-status', `feedback-page__history-status--${item.status}`]">{{ getStatusLabel(item.status) }}</text>
          </view>
          <text class="feedback-page__history-content">{{ item.content }}</text>
          <text v-if="item.reply" class="feedback-page__history-reply">📢 {{ item.reply }}</text>
          <text class="feedback-page__history-time">{{ item.createdAt || item.createTime }}</text>
        </view>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, reactive } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { request } from '@/services/api/core'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const submitting = ref(false)

const feedbackTypes = [
  { value: 'bug', label: '🐛 ' + t('Bug反馈') },
  { value: 'suggestion', label: '💡 ' + t('功能建议') },
  { value: 'complaint', label: '😤 ' + t('投诉') },
  { value: 'other', label: '📝 ' + t('其他') },
]

const form = reactive({
  type: 'bug',
  content: '',
  contact: '',
})

interface FeedbackItem {
  id: string
  type: string
  content: string
  contact?: string
  status: string
  reply?: string
  createdAt?: string
  /** Compatibility for older API payloads. */
  createTime?: string
}

const historyList = ref<FeedbackItem[]>([])

const getTypeLabel = (type: string) => {
  const found = feedbackTypes.find(tp => tp.value === type)
  return found ? found.label : t('其他')
}

const getStatusLabel = (status: string) => {
  const labels: Record<string, string> = {
    pending: t('待处理'),
    processing: t('处理中'),
    resolved: t('已解决'),
    closed: t('已关闭'),
  }
  return labels[status] || t('待处理')
}

useLoad(() => {
  loadHistory()
})

const loadHistory = async () => {
  try {
    const res = await request<FeedbackItem[] | { list?: FeedbackItem[] }>({ url: '/v1/feedback/list' })
    historyList.value = Array.isArray(res) ? res : (res?.list || [])
  } catch {
    historyList.value = []
  }
}

const handleSubmit = async () => {
  if (!form.content.trim()) return
  submitting.value = true
  try {
    await request<void>({
      url: '/v1/feedback/submit',
      method: 'POST',
      data: {
        type: form.type,
        content: form.content.trim(),
        contact: form.contact.trim() || undefined,
      },
    })
    Taro.showToast({ title: t('提交成功'), icon: 'success' })
    form.content = ''
    form.contact = ''
    loadHistory()
  } catch (e) {
    Taro.showToast({
      title: e instanceof Error && e.message ? `${t('提交失败')}: ${e.message}` : t('提交失败，请稍后重试'),
      icon: 'none',
      duration: 3000,
    })
  } finally {
    submitting.value = false
  }
}
</script>

<style lang="scss">
.feedback-page {
  min-height: 100vh; background: var(--bg-primary);

  &__form { padding: 24rpx; }
  &__section { background: var(--bg-card); border-radius: 16rpx; padding: 24rpx; margin-bottom: 24rpx; }
  &__label { font-size: var(--fs-28); font-weight: 600; color: var(--text-primary); display: block; margin-bottom: 16rpx; }

  &__types { display: flex; flex-wrap: wrap; gap: 16rpx; }
  &__type {
    padding: 12rpx 24rpx; font-size: var(--fs-26); color: var(--text-secondary);
    background: var(--bg-primary); border-radius: 8rpx;
  }
  &__type--active { color: #fff; background: var(--accent); font-weight: 600; }

  &__textarea {
    width: 100%; min-height: 200rpx; font-size: var(--fs-28); line-height: 1.6;
    padding: 16rpx; background: var(--bg-primary); border-radius: 12rpx; box-sizing: border-box;
  }
  &__count { font-size: var(--fs-22); color: var(--text-disabled); text-align: right; display: block; margin-top: 8rpx; }

  &__input {
    width: 100%; height: 80rpx; font-size: var(--fs-28);
    padding: 0 16rpx; background: var(--bg-primary); border-radius: 12rpx; box-sizing: border-box;
  }

  &__submit {
    width: 100%; height: 88rpx; line-height: 88rpx;
    background: var(--accent); color: #fff; font-size: var(--fs-30); font-weight: 600;
    border-radius: 12rpx; border: none; margin-bottom: 32rpx;
    &[disabled] { opacity: 0.5; }
  }

  &__history { background: var(--bg-card); border-radius: 16rpx; padding: 24rpx; }
  &__history-title { font-size: var(--fs-28); font-weight: 600; color: var(--text-primary); display: block; margin-bottom: 16rpx; }
  &__history-item { padding: 16rpx 0; border-bottom: 1rpx solid var(--border-light); }
  &__history-header { display: flex; justify-content: space-between; margin-bottom: 8rpx; }
  &__history-type { font-size: var(--fs-24); color: var(--text-tertiary); }
  &__history-status { font-size: var(--fs-22); padding: 2rpx 12rpx; border-radius: 4rpx;
    &--pending { color: var(--warning); background: var(--warning-bg); }
    &--processing { color: var(--info); background: var(--info-bg); }
    &--resolved { color: var(--success); background: var(--success-bg); }
    &--closed { color: var(--text-secondary); background: var(--bg-hover); }
  }
  &__history-content { font-size: var(--fs-28); color: var(--text-primary); display: block; margin-bottom: 8rpx; }
  &__history-reply { font-size: var(--fs-24); color: var(--accent); display: block; margin-bottom: 8rpx; background: var(--secondary-bg); padding: 8rpx 12rpx; border-radius: 8rpx; }
  &__history-time { font-size: var(--fs-22); color: var(--text-disabled); }
}
</style>
