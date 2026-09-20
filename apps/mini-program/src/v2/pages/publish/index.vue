<template>
  <view class="v2-publish">
    <view v-if="state === 'error'" class="v2-publish__phase v2-publish__phase--error">
      <text>{{ errorText }}</text>
      <button class="v2-publish__retry" @tap="retryPublish">重试发布</button>
      <text class="v2-publish__hint">草稿已保留，重试不会丢失内容</text>
    </view>

    <view v-else-if="state === 'success'" class="v2-publish__phase v2-publish__phase--ok">
      <text>发布成功</text>
      <button class="v2-publish__retry" @tap="resetForAnother">再发一篇</button>
    </view>

    <view v-else class="v2-publish__panel">
      <view class="v2-publish__kinds">
        <text
          v-for="kind in KIND_OPTIONS"
          :key="kind.value"
          class="v2-publish__kind"
          :class="{ 'v2-publish__kind--active': form.kind === kind.value }"
          @tap="form.kind = kind.value"
        >{{ kind.label }}</text>
      </view>

      <input
        v-if="form.kind !== 'POST'"
        v-model="form.title"
        :maxlength="120"
        class="v2-publish__input"
        placeholder="标题（选填）"
      />
      <textarea
        v-model="form.body"
        class="v2-publish__textarea"
        placeholder="正文（必填）"
        :maxlength="5000"
      />

      <view class="v2-publish__row" @tap="form.anonymous = !form.anonymous">
        <text>{{ form.anonymous ? '☑' : '☐' }} 匿名发布</text>
      </view>

      <text v-if="draftRestored" class="v2-publish__hint">已恢复上次未发布的草稿</text>
      <text v-if="validationText" class="v2-publish__error">{{ validationText }}</text>

      <button
        class="v2-publish__primary"
        :disabled="state === 'submitting' || !form.body.trim()"
        @tap="handlePublish"
      >{{ state === 'submitting' ? '发布中…' : '发布' }}</button>
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：发帖。
 * 草稿策略：表单每次变更即落 Taro storage（key 固定），发布成功才清除；
 * 发布失败（含组件重建/切后台被杀）重新进入时恢复草稿，正文不丢。
 */
import { onMounted, ref, watch } from 'vue'
import Taro from '@tarojs/taro'
import { createContent } from '../../services/api/content'
import type { Content } from '../../services/api/content'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'
import { errorTextOf, type PagePhase } from '../shared/page-utils'

type ContentKind = components['schemas']['ContentKind']
type ContentCreateInput = components['schemas']['ContentCreateRequest']

const DRAFT_KEY = 'v2_publish_draft_v2'

const KIND_OPTIONS: { value: ContentKind; label: string }[] = [
  { value: 'POST', label: '帖子' },
  { value: 'QUESTION', label: '提问' },
  { value: 'PHOTO', label: '图片' },
]

const state = ref<PagePhase>('loading')
const errorText = ref('')
const validationText = ref('')
const draftRestored = ref(false)
const published = ref<Content | null>(null)
const form = ref<{ kind: ContentKind; title: string; body: string; anonymous: boolean }>({
  kind: 'POST',
  title: '',
  body: '',
  anonymous: false,
})

watch(form, () => {
  if (state.value === 'success') return
  Taro.setStorageSync(DRAFT_KEY, JSON.stringify(form.value))
}, { deep: true })

function restoreDraft(): void {
  try {
    const raw = Taro.getStorageSync(DRAFT_KEY)
    if (typeof raw === 'string' && raw.length > 0) {
      const parsed: unknown = JSON.parse(raw)
      if (
        parsed !== null && typeof parsed === 'object'
        && 'kind' in parsed && 'title' in parsed && 'body' in parsed && 'anonymous' in parsed
      ) {
        const draft = parsed as { kind: ContentKind; title: string; body: string; anonymous: boolean }
        form.value = draft
        draftRestored.value = form.value.body.trim().length > 0
      }
    }
  } catch {
    // 草稿损坏时按空草稿处理，绝不阻塞发帖
    Taro.removeStorageSync(DRAFT_KEY)
  }
}

function validate(): string {
  if (!form.value.body.trim()) return '正文不能为空'
  return ''
}

async function handlePublish(): Promise<void> {
  const problem = validate()
  if (problem) {
    validationText.value = problem
    return
  }
  if (state.value === 'submitting') return
  validationText.value = ''
  state.value = 'submitting'
  try {
    const payload: ContentCreateInput = {
      kind: form.value.kind,
      body: form.value.body,
      anonymous: form.value.anonymous,
    }
    if (form.value.title.trim().length > 0) payload.title = form.value.title.trim()
    published.value = await createContent(payload, { skipRetry: true })
    // 发布成功才算草稿使命完成；失败一律保留
    Taro.removeStorageSync(DRAFT_KEY)
    state.value = 'success'
  } catch (cause) {
    errorText.value = errorTextOf(cause, '发布失败，草稿已保留')
    state.value = 'error'
  }
}

function retryPublish(): void {
  void handlePublish()
}

function resetForAnother(): void {
  form.value = { kind: 'POST', title: '', body: '', anonymous: false }
  draftRestored.value = false
  published.value = null
  state.value = 'empty'
}

defineExpose({
  state,
  errorText,
  validationText,
  draftRestored,
  form,
  published,
  handlePublish,
  restoreDraft,
  DRAFT_KEY,
})

onMounted(() => {
  restoreDraft()
  // 五态映射：草稿为空 → empty（待填写）；有草稿 → loading（就绪待发布）
  state.value = form.value.body.trim().length > 0 ? 'loading' : 'empty'
})
</script>

<style lang="scss">
.v2-publish {
  min-height: 100vh;
  background: #f5f6fa;
  padding: 32rpx;
  box-sizing: border-box;

  &__phase { padding: 120rpx 0; text-align: center; color: #666; display: flex; flex-direction: column; gap: 24rpx; align-items: center;
    &--error { color: #d03050; }
    &--ok { color: #18a058; font-size: 32rpx; } }
  &__panel { display: flex; flex-direction: column; gap: 24rpx; }
  &__kinds { display: flex; gap: 16rpx; }
  &__kind {
    padding: 8rpx 28rpx; border-radius: 999rpx; background: #fff;
    border: 2rpx solid #e5e6eb; font-size: 26rpx; color: #4e5969;
    &--active { background: #4f46e5; border-color: #4f46e5; color: #fff; }
  }
  &__input {
    height: 84rpx; padding: 0 24rpx; background: #fff;
    border: 2rpx solid #e5e6eb; border-radius: 12rpx; font-size: 30rpx; box-sizing: border-box;
  }
  &__textarea {
    width: 100%; height: 360rpx; padding: 24rpx; background: #fff;
    border: 2rpx solid #e5e6eb; border-radius: 12rpx; font-size: 30rpx; box-sizing: border-box;
  }
  &__row { font-size: 26rpx; color: #4f46e5; }
  &__hint { font-size: 24rpx; color: #8f959e; }
  &__error { font-size: 26rpx; color: #d03050; }
  &__primary {
    height: 88rpx; line-height: 88rpx; background: #4f46e5; color: #fff;
    border-radius: 12rpx; font-size: 30rpx;
    &[disabled] { opacity: 0.5; }
  }
  &__retry { margin: 0 48rpx; background: #4f46e5; color: #fff; border-radius: 12rpx; font-size: 28rpx; }
}
</style>
