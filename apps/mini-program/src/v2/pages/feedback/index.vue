<template>
  <!-- ══════ 顶部壳（低代码可配区） start ══════ -->
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <!-- ══════ 顶部壳 end ══════ -->
  <!-- 整页低代码宿主：feedback-lowcode 已发布 → 渲染整页；未发布/失败 → 原生兜底 -->
  <LowcodeShell page-key="feedback-lowcode">
  <view class="v2-fb feige-page">
    <LowcodeShell page-key="feedback-shell" />
    <!-- ══════ 业务芯（硬编码） start ══════ -->
    <!-- 提交成功：如实展示受理回执（201 Feedback：刚提交的工单没有 reply/repliedAt 可回） -->
    <view v-if="receipt" class="v2-fb__receipt">
      <text class="v2-fb__receipt-title">{{ t('mini.feedback.submittedTitle') }}</text>
      <view class="v2-fb__receipt-card">
        <view class="v2-fb__receipt-row">
          <text class="v2-fb__receipt-label">{{ t('mini.feedback.ticketNo') }}</text>
          <text class="v2-fb__receipt-value">{{ receipt.id }}</text>
        </view>
        <view class="v2-fb__receipt-row">
          <text class="v2-fb__receipt-label">{{ t('mini.feedback.statusLabel') }}</text>
          <text class="v2-fb__receipt-value">{{ stateLabel(receipt.state) }}</text>
        </view>
        <view class="v2-fb__receipt-row">
          <text class="v2-fb__receipt-label">{{ t('mini.feedback.submittedAt') }}</text>
          <text class="v2-fb__receipt-value">{{ formatDateTime(receipt.createdAt) }}</text>
        </view>
      </view>
      <!-- 契约事实：用户侧只有提交端点，没有"我的反馈"查询端点，不承诺进度查询 -->
      <text class="v2-fb__receipt-note">{{ t('mini.feedback.receiptNote') }}</text>
      <button class="v2-fb__submit feige-press" @tap="resetForm">{{ t('mini.feedback.submitAnother') }}</button>
    </view>

    <view v-else class="v2-fb__form">
      <text class="v2-fb__label">{{ t('mini.feedback.category') }}</text>
      <view class="v2-fb__options">
        <view
          v-for="option in CATEGORY_OPTIONS"
          :key="option.value"
          class="v2-fb__option feige-press"
          :class="{ 'v2-fb__option--active': category === option.value }"
          @tap="category = option.value"
        >
          <text>{{ option.label }}</text>
        </view>
      </view>

      <text class="v2-fb__label">{{ t('mini.feedback.body') }}</text>
      <view class="v2-fb__field">
        <view v-if="h5Runtime" class="v2-fb__editor">
          <textarea
            v-model="body"
            class="v2-fb__textarea"
            :maxlength="BODY_MAX"
            :placeholder="t('mini.feedback.bodyPlaceholder')"
            :focus="false"
          />
          <!-- H5 兜底占位（同发布页）：Taro 的 H5 textarea 未聚焦时不实例化内层 <textarea>，
               原生 placeholder 不渲染，屏幕上就是一块没有提示语的空白。 -->
          <text
            v-if="body.length === 0"
            class="v2-fb__editor-hint"
          >{{ t('mini.feedback.bodyPlaceholder') }}</text>
        </view>
        <textarea
          v-else
          v-model="body"
          class="v2-fb__textarea"
          :maxlength="BODY_MAX"
          :placeholder="t('mini.feedback.bodyPlaceholder')"
        />
      </view>
      <view class="v2-fb__counter-row">
        <text class="v2-fb__counter">{{ body.length }}/{{ BODY_MAX }}</text>
      </view>

      <text v-if="submitError" class="v2-fb__error">{{ submitError }}</text>
      <button class="v2-fb__submit feige-press" :disabled="!canSubmit || submitting" @tap="submit">
        {{ submitting ? t('mini.tpl.submitting') : t('mini.tpl.send-feedback') }}
      </button>
    </view>

    <!-- 我的反馈：管理员回复必须回到用户眼前（GET /api/v2/feedback，只取签名账号） -->
    <view class="v2-fb__history">
      <text class="v2-fb__history-title">{{ t('mini.feedback.historyTitle') }}</text>
      <view v-if="historyState === 'loading'" class="v2-fb__history-note">{{ t('mini.common.loading') }}</view>
      <view v-else-if="historyState === 'error'" class="v2-fb__history-error">
        <text>{{ historyError }}</text>
        <text class="v2-fb__history-retry feige-press" @tap="loadHistory">{{ t('mini.feedback.historyRetry') }}</text>
      </view>
      <view v-else-if="history.length === 0" class="v2-fb__history-note">{{ t('mini.feedback.historyEmpty') }}</view>
      <view v-else class="v2-fb__history-list">
        <view v-for="item in history" :key="item.id" class="v2-fb__history-card">
          <view class="v2-fb__history-head">
            <text v-if="item.category" class="v2-fb__history-category">{{ categoryLabel(item.category) }}</text>
            <text class="v2-fb__history-state">{{ stateLabel(item.state) }}</text>
          </view>
          <text class="v2-fb__history-content">{{ item.content }}</text>
          <text class="v2-fb__history-time">{{ formatDateTime(item.createdAt) }}</text>
          <view v-if="item.reply" class="v2-fb__history-reply">
            <text class="v2-fb__history-reply-label">{{ t('mini.feedback.replyLabel') }}</text>
            <text class="v2-fb__history-reply-text">{{ item.reply }}</text>
            <text v-if="item.repliedAt" class="v2-fb__history-time">{{ formatDateTime(item.repliedAt) }}</text>
          </view>
          <text v-else class="v2-fb__history-note">{{ t('mini.feedback.noReply') }}</text>
        </view>
      </view>
    </view>
    <!-- ══════ 业务芯 end ══════ -->
  </view>
  </LowcodeShell>
</template>

<script setup lang="ts">
import { useMiniI18n } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'
import { useFontScale } from '../../shared/theme'
import LowcodeShell from '../../lowcode/render/LowcodeShell.vue'

/**
 * V2 平行实现：提交反馈（POST /api/v2/feedback → 201 Feedback）。
 * 契约事实（packages/api-contract/openapi.yaml）：
 *  - FeedbackCreateRequest 只有 category（必填枚举）、subject（maxLength 64）、body（minLength 1 /
 *    maxLength 4000）。subject 当前在工单表没有落点，服务端对非空值 400 响亮拒绝（不静默吞）——
 *    因此本表单不提供"主题"输入，提交体只带 category + body，不做注定失败的输入框。
 *  - 弱网双击由 client 自动复用 Idempotency-Key 去重；页面在提交中再禁用按钮防重复点击。
 *  - 用户侧已有 GET /api/v2/feedback（我的反馈）：列表保留管理员回复（reply/repliedAt），
 *    但不回传联系方式；本页首屏加载历史，失败不阻断提交表单。
 *  - 提交成功后刷新历史列表；回执仍展示 id/state/createdAt，进度以下方列表为准。
 */
import { computed, onMounted, ref } from 'vue'
import Taro from '@tarojs/taro'
import { listFeedback, submitFeedback, type Feedback, type FeedbackCategory } from '../../services/api/campus'
import { errorTextOf, formatDateTime } from '../shared/page-utils'
// 提交反馈统一通道（B 包收尾）：showLoading(mask) → fn → finally hideLoading 兜底。
import { withSubmitFeedback } from '../../shared/toast'

// weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（H5 由 theme.ts 写 documentElement）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
// H5 的 Taro textarea 未聚焦时不实例化内层 <textarea>，原生 placeholder 不渲染 →
// 需要一层文本兜底（同发布页 v2-publish__editor-hint）
const h5Runtime = process.env.TARO_ENV === 'h5'
const { t } = useMiniI18n()
usePageTitle('mini.page.feedback')
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

// 枚举来源：schema FeedbackCreateRequest.category（与 feedback_ticket.kind 词表同源）
const CATEGORY_OPTIONS: Array<{ value: FeedbackCategory; label: string }> = [
  { value: 'BUG', get label() { return t('mini.enums.data.bug') } },
  { value: 'SUGGESTION', label: t('mini.tpl.suggestion') },
  { value: 'ABUSE', label: t('mini.tpl.violation-report') },
  { value: 'PAYMENT', get label() { return t('mini.enums.data.payment-issue') } },
  { value: 'OTHER', get label() { return t('mini.enums.data.other') } },
]

// schema 上限：body minLength 1 / maxLength 4000
const BODY_MAX = 4000

// 枚举来源：schema AdminFeedbackState（feedback_ticket.state：OPEN/HANDLING/CLOSED）
const STATE_LABELS: Record<Feedback['state'], string> = {
  get OPEN() { return t('mini.enums.data.accepted') },
  get HANDLING() { return t('mini.enums.data.processing') },
  get CLOSED() { return t('mini.enums.data.closed') },
}

const category = ref<FeedbackCategory | null>(null)
const body = ref('')
const submitting = ref(false)
const submitError = ref('')
const receipt = ref<Feedback | null>(null)

const history = ref<Feedback[]>([])
const historyState = ref<'loading' | 'ready' | 'error'>('loading')
const historyError = ref('')

const canSubmit = computed(() => category.value !== null && body.value.trim().length > 0)

function stateLabel(state: Feedback['state']): string {
  return STATE_LABELS[state] ?? state
}

function categoryLabel(category: Feedback['category']): string {
  return CATEGORY_OPTIONS.find((option) => option.value === category)?.label ?? category ?? ''
}

async function loadHistory(): Promise<void> {
  historyState.value = 'loading'
  historyError.value = ''
  try {
    const page = await listFeedback({ limit: 20 })
    history.value = page.items
    historyState.value = 'ready'
  } catch (cause) {
    historyError.value = errorTextOf(cause, t('mini.feedback.historyError'))
    historyState.value = 'error'
  }
}

/**
 * 帮助中心/失败态的工单预填（M2-3）：category 必须是契约枚举，body 截到 4000 字。
 * query 只是表单初值，提交仍走正常校验；非法分类直接忽略，不猜。
 */
function applyQueryPrefill(): void {
  const params = Taro.useRouter().params ?? {}
  const rawCategory = typeof params.category === 'string' ? params.category : ''
  if (CATEGORY_OPTIONS.some((option) => option.value === rawCategory)) {
    category.value = rawCategory as FeedbackCategory
  }
  const rawBody = typeof params.body === 'string' ? params.body : ''
  if (rawBody) {
    body.value = rawBody.slice(0, BODY_MAX)
  }
}

onMounted(() => {
  applyQueryPrefill()
  void loadHistory()
})

async function submit(): Promise<void> {
  if (submitting.value || !canSubmit.value) return
  submitting.value = true
  submitError.value = ''
  try {
    // 契约：subject 非空值服务端 400，这里不发 subject；body 去掉首尾空白后提交。
    // 提交反馈统一通道：showLoading(mask) 防双击，finally hideLoading 兜底。
    receipt.value = await withSubmitFeedback(() => submitFeedback({
      category: category.value as FeedbackCategory,
      body: body.value.trim(),
    }))
    void loadHistory()
  } catch (cause) {
    submitError.value = errorTextOf(cause, t('mini.tpl.failed-to-submit-feedback'))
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
  history,
  historyState,
  historyError,
  canSubmit,
  submit,
  resetForm,
  loadHistory,
  stateLabel,
  categoryLabel,
  BODY_MAX,
  CATEGORY_OPTIONS,
})
</script>

<style lang="scss">
.v2-fb {
  min-height: 100vh;
  background: var(--feige-bg);
  padding: 24rpx 28rpx;
  padding-bottom: calc(48rpx + env(safe-area-inset-bottom));
  box-sizing: border-box;

  &__form {
    display: flex; flex-direction: column; gap: 18rpx;
    padding: 8rpx 0;
  }
  &__label { font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); margin-top: 12rpx; }
  &__options { display: flex; flex-wrap: wrap; gap: 14rpx; }
  &__option {
    padding: 14rpx 30rpx; border-radius: var(--feige-radius-full); font-size: calc(26rpx * var(--feige-font-scale, 1));
    border: 0; color: var(--feige-text-secondary); background: var(--feige-surface-muted);
    transition: color 120ms ease, background-color 120ms ease;
    &--active { color: var(--feige-bg); background: var(--feige-text); font-weight: 600; }
  }
  &__field {
    border: 0; padding: 18rpx 24rpx;
    background: var(--feige-field-bg);
    border-radius: var(--feige-radius-md);
    box-sizing: border-box;
  }
  &__editor { position: relative; }
  &__editor-hint {
    position: absolute; top: 0; left: 0; right: 0;
    /* 这层兜底占位压在 #f2f2f2 输入面上：tertiary 只有 4.06:1，占位档 #6b6b6b = 4.60:1 */
    color: var(--feige-text-placeholder);
    font-size: calc(28rpx * var(--feige-font-scale, 1));
    line-height: 1.65;
    pointer-events: none;
  }
  &__textarea {
    width: 100%; min-height: 280rpx; padding: 0; box-sizing: border-box;
    background: transparent;
    border: 0;
    font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text); line-height: 1.65;
    /* H5：穿透内层原生 textarea（Taro 外壳类选择器够不到，UA 白底根因同发布页） */
    .taro-textarea {
      width: 100%; min-height: inherit; padding: 0; margin: 0;
      background: transparent; border: 0; outline: none; resize: none;
      font: inherit; color: var(--feige-text); line-height: inherit;
      &::placeholder { color: var(--feige-text-placeholder); }
    }
  }
  &__counter-row { display: flex; justify-content: flex-end; }
  &__counter { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__error { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-danger-text); }
  &__submit {
    margin-top: 24rpx; height: 84rpx; line-height: 84rpx; padding: 0;
    /* Taro H5 的原生 button 默认左对齐 + 宽度自适应：显式居中，文字才落在按钮正中 */
    display: block; width: 100%; box-sizing: border-box; text-align: center;
    background: var(--feige-cta); color: var(--feige-on-cta);
    border: 0; border-radius: var(--feige-radius-full); font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 600;
    &::after { border: 0; }
    &:active { transform: scale(0.98); background: var(--feige-cta-press); }
    &[disabled] { opacity: 1; background: var(--feige-surface-muted); color: var(--feige-text-secondary); }
  }
  &__receipt {
    display: flex; flex-direction: column; gap: 24rpx; padding-top: 60rpx;
  }
  &__receipt-title { text-align: center; font-size: calc(38rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__receipt-card {
    background: transparent;
    padding: 8rpx 0;
    display: flex; flex-direction: column;
  }
  &__receipt-row {
    display: flex; align-items: flex-start; gap: 24rpx;
    padding: 20rpx 0;
    border-bottom: var(--feige-divider-width) solid var(--feige-divider-color);
    &:last-child { border-bottom: 0; }
  }
  &__receipt-label { width: 150rpx; flex-shrink: 0; font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__receipt-value { flex: 1; min-width: 0; font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text); word-break: break-all; }
  &__receipt-note { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); line-height: 1.6; text-align: center; }
  &__history { margin-top: 56rpx; display: flex; flex-direction: column; gap: 16rpx; }
  &__history-title { font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__history-note { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); line-height: 1.6; }
  &__history-error { display: flex; flex-direction: column; align-items: flex-start; gap: 12rpx; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-danger-text); }
  /* 分区级重试：与申诉页同一口径的"文字链"（24rpx / 主色 / 600），
     不与整块错误态的软底胶囊、更不与提交主按钮抢视觉。
     热区补到 84rpx：文字链原来只有 25×20，手指点中率极低。 */
  &__history-retry {
    align-self: flex-start;
    display: inline-flex; align-items: center; min-height: 84rpx;
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    color: var(--feige-primary); font-weight: 600;
  }
  &__history-list { display: flex; flex-direction: column; gap: 8rpx; }
  &__history-card {
    display: flex; flex-direction: column; gap: 8rpx;
    padding: 20rpx 0; border-bottom: var(--feige-divider-width) solid var(--feige-divider-color);
    &:last-child { border-bottom: 0; }
  }
  &__history-head { display: flex; justify-content: space-between; align-items: center; gap: 16rpx; }
  &__history-category { font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text); }
  &__history-state { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
  &__history-content { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text); line-height: 1.6; white-space: pre-wrap; word-break: break-word; }
  &__history-time { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__history-reply {
    display: flex; flex-direction: column; gap: 6rpx;
    margin-top: 8rpx; padding: 16rpx;
    background: var(--feige-surface-muted); border-radius: var(--feige-radius-md);
  }
  &__history-reply-label { font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text); }
  &__history-reply-text { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text); line-height: 1.6; white-space: pre-wrap; word-break: break-word; }
}
</style>
