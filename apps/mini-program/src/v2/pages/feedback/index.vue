<template>
  <view class="v2-fb">
    <!-- 提交成功：如实展示受理回执（201 Feedback：刚提交的工单没有 reply/repliedAt 可回） -->
    <view v-if="receipt" class="v2-fb__receipt">
      <text class="v2-fb__receipt-title">反馈已提交</text>
      <view class="v2-fb__receipt-card">
        <view class="v2-fb__receipt-row">
          <text class="v2-fb__receipt-label">工单编号</text>
          <text class="v2-fb__receipt-value">{{ receipt.id }}</text>
        </view>
        <view class="v2-fb__receipt-row">
          <text class="v2-fb__receipt-label">当前状态</text>
          <text class="v2-fb__receipt-value">{{ stateLabel(receipt.state) }}</text>
        </view>
        <view class="v2-fb__receipt-row">
          <text class="v2-fb__receipt-label">提交时间</text>
          <text class="v2-fb__receipt-value">{{ formatDateTime(receipt.createdAt) }}</text>
        </view>
      </view>
      <!-- 契约事实：用户侧只有提交端点，没有"我的反馈"查询端点，不承诺进度查询 -->
      <text class="v2-fb__receipt-note">工单已交由学校管理员处理。当前版本暂不支持在小程序内查询处理进度，请留意学校通知。</text>
      <button class="v2-fb__submit" @tap="resetForm">再提一条</button>
    </view>

    <view v-else class="v2-fb__form">
      <text class="v2-fb__label">问题分类</text>
      <view class="v2-fb__options">
        <view
          v-for="option in CATEGORY_OPTIONS"
          :key="option.value"
          class="v2-fb__option"
          :class="{ 'v2-fb__option--active': category === option.value }"
          @tap="category = option.value"
        >
          <text>{{ option.label }}</text>
        </view>
      </view>

      <text class="v2-fb__label">反馈正文</text>
      <textarea
        v-model="body"
        class="v2-fb__textarea"
        :maxlength="BODY_MAX"
        placeholder="请描述你遇到的问题或建议（必填）"
      />
      <view class="v2-fb__counter-row">
        <text class="v2-fb__counter">{{ body.length }}/{{ BODY_MAX }}</text>
      </view>

      <text v-if="submitError" class="v2-fb__error">{{ submitError }}</text>
      <button class="v2-fb__submit" :disabled="!canSubmit || submitting" @tap="submit">
        {{ submitting ? '提交中…' : '提交反馈' }}
      </button>
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：提交反馈（POST /api/v2/feedback → 201 Feedback）。
 * 契约事实（packages/api-contract/openapi.yaml）：
 *  - FeedbackCreateRequest 只有 category（必填枚举）、subject（maxLength 64）、body（minLength 1 /
 *    maxLength 4000）。subject 当前在工单表没有落点，服务端对非空值 400 响亮拒绝（不静默吞）——
 *    因此本表单不提供"主题"输入，提交体只带 category + body，不做注定失败的输入框。
 *  - 弱网双击由 client 自动复用 Idempotency-Key 去重；页面在提交中再禁用按钮防重复点击。
 *  - 用户侧只有提交端点，没有"我的反馈"查询端点（列表仅管理端），所以成功后只展示受理回执
 *    （id/state/createdAt），如实告知进度不可查询，不做假的"反馈列表"。
 *  - 本页无需首屏 GET，无加载状态机；分类/状态中文标签的枚举来源均已在常量处标注。
 */
import { computed, ref } from 'vue'
import { submitFeedback, type Feedback, type FeedbackCategory } from '../../services/api/campus'
import { errorTextOf, formatDateTime } from '../shared/page-utils'

// 枚举来源：schema FeedbackCreateRequest.category（与 feedback_ticket.kind 词表同源）
const CATEGORY_OPTIONS: Array<{ value: FeedbackCategory; label: string }> = [
  { value: 'BUG', label: '功能异常' },
  { value: 'SUGGESTION', label: '建议反馈' },
  { value: 'ABUSE', label: '违规举报' },
  { value: 'PAYMENT', label: '支付问题' },
  { value: 'OTHER', label: '其他' },
]

// schema 上限：body minLength 1 / maxLength 4000
const BODY_MAX = 4000

// 枚举来源：schema AdminFeedbackState（feedback_ticket.state：OPEN/HANDLING/CLOSED）
const STATE_LABELS: Record<Feedback['state'], string> = {
  OPEN: '已受理',
  HANDLING: '处理中',
  CLOSED: '已结单',
}

const category = ref<FeedbackCategory | null>(null)
const body = ref('')
const submitting = ref(false)
const submitError = ref('')
const receipt = ref<Feedback | null>(null)

const canSubmit = computed(() => category.value !== null && body.value.trim().length > 0)

function stateLabel(state: Feedback['state']): string {
  return STATE_LABELS[state] ?? state
}

async function submit(): Promise<void> {
  if (submitting.value || !canSubmit.value) return
  submitting.value = true
  submitError.value = ''
  try {
    // 契约：subject 非空值服务端 400，这里不发 subject；body 去掉首尾空白后提交
    receipt.value = await submitFeedback({
      category: category.value as FeedbackCategory,
      body: body.value.trim(),
    })
  } catch (cause) {
    submitError.value = errorTextOf(cause, '反馈提交失败')
  } finally {
    submitting.value = false
  }
}

function resetForm(): void {
  category.value = null
  body.value = ''
  submitError.value = ''
  receipt.value = null
}

defineExpose({
  category,
  body,
  submitting,
  submitError,
  receipt,
  canSubmit,
  submit,
  resetForm,
  stateLabel,
  BODY_MAX,
  CATEGORY_OPTIONS,
})
</script>

<style lang="scss">
.v2-fb {
  min-height: 100vh;
  background: #f5f6fa;
  padding: 32rpx;
  box-sizing: border-box;

  &__form { display: flex; flex-direction: column; gap: 16rpx; }
  &__label { font-size: 26rpx; color: #1f2329; font-weight: 600; margin-top: 12rpx; }
  &__options { display: flex; flex-wrap: wrap; gap: 16rpx; }
  &__option {
    padding: 12rpx 28rpx; border-radius: 28rpx; font-size: 25rpx;
    border: 2rpx solid #e5e6eb; color: #4e5969; background: #fff;
    &--active { border-color: #4f46e5; color: #4f46e5; background: #eef0ff; }
  }
  &__textarea {
    width: 100%; min-height: 320rpx; padding: 24rpx; box-sizing: border-box;
    border: 2rpx solid #e5e6eb; border-radius: 12rpx; font-size: 28rpx; background: #fff;
  }
  &__counter-row { display: flex; justify-content: flex-end; }
  &__counter { font-size: 22rpx; color: #c9cdd4; }
  &__error { font-size: 24rpx; color: #d03050; }
  &__submit {
    margin-top: 24rpx; height: 88rpx; line-height: 88rpx; padding: 0;
    background: #4f46e5; color: #fff; border-radius: 12rpx; font-size: 30rpx;
    &[disabled] { opacity: 0.5; }
  }
  &__receipt {
    display: flex; flex-direction: column; gap: 24rpx; padding-top: 60rpx;
  }
  &__receipt-title { text-align: center; font-size: 36rpx; font-weight: 700; color: #1f2329; }
  &__receipt-card {
    background: #fff; border-radius: 16rpx; padding: 28rpx 32rpx;
    display: flex; flex-direction: column; gap: 20rpx;
  }
  &__receipt-row { display: flex; align-items: flex-start; gap: 24rpx; }
  &__receipt-label { width: 140rpx; flex-shrink: 0; font-size: 25rpx; color: #8f959e; }
  &__receipt-value { flex: 1; min-width: 0; font-size: 25rpx; color: #1f2329; word-break: break-all; }
  &__receipt-note { font-size: 24rpx; color: #8f959e; line-height: 1.6; text-align: center; }
}
</style>
