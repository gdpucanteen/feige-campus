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
          @tap="selectKind(kind.value)"
        >{{ kind.label }}</text>
      </view>

      <!--
        图片类型：契约 ContentCreateRequest.mediaIds 已开放（maxItems 9，用途固定
        purpose=CONTENT_IMAGE）。选图 → 逐张 /media 三步直传拿真实 mediaId，
        提交时随 createContent 请求体带上；失败可重试/移除，绝不伪造 mediaId。
      -->
      <view v-if="form.kind === 'PHOTO'" class="v2-publish__media">
        <view v-for="item in mediaItems" :key="item.key" class="v2-publish__media-item">
          <text class="v2-publish__media-name">{{ fileName(item.filePath) }}</text>
          <text :class="item.status === 'failed' ? 'v2-publish__error' : 'v2-publish__hint'">
            {{ item.status === 'uploading' ? '上传中…' : item.status === 'done' ? '已上传' : `上传失败：${item.errorText}` }}
          </text>
          <view class="v2-publish__media-actions">
            <text
              v-if="item.status === 'failed'"
              class="v2-publish__media-btn"
              @tap="retryMediaItem(item.key)"
            >重试</text>
            <text
              v-if="item.status !== 'uploading'"
              class="v2-publish__media-btn v2-publish__media-btn--danger"
              @tap="removeMediaItem(item.key)"
            >移除</text>
          </view>
        </view>
        <button
          v-if="mediaItems.length < MAX_MEDIA_COUNT"
          class="v2-publish__option-btn"
          :disabled="mediaUploading"
          @tap="choosePublishImages"
        >添加图片（{{ mediaItems.length }}/{{ MAX_MEDIA_COUNT }}）</button>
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
 * "图片"类型：契约 ContentCreateRequest.mediaIds（maxItems 9，purpose 固定 CONTENT_IMAGE）
 * 承接媒体——选图后逐张走 /media 三步直传（uploadMediaFile），成功收集 mediaId，
 * 提交时放进 createContent 请求体；上传失败/仍在上传的图片不允许混进发布结果，
 * 必须重试或移除，避免"以为图发了其实没发"。图片附件不落草稿（小程序临时路径
 * 不保证跨进程存活），恢复草稿只还原文本。
 */
import { computed, onMounted, ref, watch } from 'vue'
import Taro from '@tarojs/taro'
import { createContent } from '../../services/api/content'
import { generateIdempotencyKey } from '../../services/api/client'
import type { Content } from '../../services/api/content'
import { uploadMediaFile } from '../../services/api/media'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'
import { errorTextOf, type PagePhase } from '../shared/page-utils'

type ContentKind = components['schemas']['ContentKind']
type ContentCreateInput = components['schemas']['ContentCreateRequest']

const DRAFT_KEY = 'v2_publish_draft_v2'
/** 待提交的幂等键与其载荷快照：失败重试同载荷复用同键（论坛 P1-21），载荷变化即换键。 */
let pendingIdempotencyKey = ''
let pendingPayloadSnapshot = ''

/** 契约上限：ContentCreateRequest.mediaIds maxItems=9。 */
const MAX_MEDIA_COUNT = 9

/** 单张待发布图片的本地状态：上传中 / 已上传（有真实 mediaId）/ 失败（可重试或移除）。 */
type PublishMediaItem = {
  key: string
  filePath: string
  status: 'uploading' | 'done' | 'failed'
  mediaId?: string
  errorText?: string
}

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
const mediaItems = ref<PublishMediaItem[]>([])
let mediaKeySeq = 0

const mediaUploading = computed(() => mediaItems.value.some((item) => item.status === 'uploading'))

function fileName(path: string): string {
  const slash = path.lastIndexOf('/')
  return slash >= 0 ? path.slice(slash + 1) : path
}

watch(form, () => {
  if (state.value === 'success') return
  Taro.setStorageSync(DRAFT_KEY, JSON.stringify(form.value))
}, { deep: true })

function selectKind(kind: ContentKind): void {
  if (form.value.kind === kind) return
  form.value.kind = kind
  // 媒体仅随图片类型提交：切换类型即放弃未发布的图片，不让它被静默丢弃进别的类型
  if (kind !== 'PHOTO') mediaItems.value = []
}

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
  // 图片附件不落草稿：临时文件跨进程不保证存活，恢复后一律从空列表开始
  mediaItems.value = []
}

// ---------- 图片上传（CONTENT_IMAGE → mediaIds） ----------

function choosePublishImages(): void {
  if (mediaUploading.value) return
  const remaining = MAX_MEDIA_COUNT - mediaItems.value.length
  if (remaining <= 0) return
  Taro.chooseMedia({
    count: remaining,
    mediaType: ['image'],
    sizeType: ['compressed'],
    success: (result) => {
      void uploadImages(result.tempFiles.map((file) => file.tempFilePath))
    },
    fail: () => {
      // 用户取消选图：不是失败，不打断表单
    },
  })
}

async function uploadImages(filePaths: string[]): Promise<void> {
  for (const filePath of filePaths) {
    if (mediaItems.value.length >= MAX_MEDIA_COUNT) return
    const key = `m-${Date.now()}-${mediaKeySeq += 1}`
    mediaItems.value = [...mediaItems.value, { key, filePath, status: 'uploading' }]
    await uploadOne(key, filePath)
  }
}

async function uploadOne(key: string, filePath: string): Promise<void> {
  updateItem(key, { status: 'uploading', errorText: undefined })
  try {
    const media = await uploadMediaFile({ filePath, purpose: 'CONTENT_IMAGE' })
    updateItem(key, { status: 'done', mediaId: media.id, errorText: undefined })
  } catch (cause) {
    updateItem(key, { status: 'failed', errorText: errorTextOf(cause, '图片上传失败，请重试') })
  }
}

function updateItem(key: string, patch: Partial<PublishMediaItem>): void {
  mediaItems.value = mediaItems.value.map((item) => (item.key === key ? { ...item, ...patch } : item))
}

function retryMediaItem(key: string): void {
  const item = mediaItems.value.find((entry) => entry.key === key)
  if (!item || item.status === 'uploading') return
  void uploadOne(item.key, item.filePath)
}

function removeMediaItem(key: string): void {
  mediaItems.value = mediaItems.value.filter((item) => item.key !== key)
}

// ---------- 发布 ----------

function validate(): string {
  if (!form.value.body.trim()) return '正文不能为空'
  if (form.value.kind === 'PHOTO') {
    if (mediaUploading.value) return '图片上传中，请稍候再发布'
    if (mediaItems.value.some((item) => item.status === 'failed')) return '有图片未上传成功，请重试或移除后再发布'
  }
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
    const mediaIds = mediaItems.value
      .filter((item) => item.status === 'done' && item.mediaId)
      .map((item) => item.mediaId as string)
    if (form.value.kind === 'PHOTO' && mediaIds.length > 0) payload.mediaIds = mediaIds

    // 幂等键跨重试复用（论坛 P1-21）：弱网下请求超时但服务端已落库时，"重试发布"若换新键
    // 会被当成新命令，产生重复帖子。口径：同一份载荷重试必须带同一个键（服务端按首次结果
    // 幂等重放）；用户改动了载荷再提交 = 新命令，换新键。
    const snapshot = JSON.stringify(payload)
    if (!pendingIdempotencyKey || snapshot !== pendingPayloadSnapshot) {
      pendingIdempotencyKey = generateIdempotencyKey()
      pendingPayloadSnapshot = snapshot
    }

    published.value = await createContent(payload, { skipRetry: true, idempotencyKey: pendingIdempotencyKey })
    // 发布成功才算草稿使命完成；失败一律保留
    pendingIdempotencyKey = ''
    pendingPayloadSnapshot = ''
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
  mediaItems.value = []
  draftRestored.value = false
  published.value = null
  pendingIdempotencyKey = ''
  pendingPayloadSnapshot = ''
  state.value = 'empty'
}

defineExpose({
  state,
  errorText,
  validationText,
  draftRestored,
  form,
  published,
  mediaItems,
  mediaUploading,
  MAX_MEDIA_COUNT,
  choosePublishImages,
  retryMediaItem,
  removeMediaItem,
  handlePublish,
  restoreDraft,
  selectKind,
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
  &__media { display: flex; flex-direction: column; gap: 16rpx; }
  &__media-item {
    background: #fff; border: 2rpx solid #e5e6eb; border-radius: 12rpx;
    padding: 16rpx 24rpx; display: flex; flex-direction: column; gap: 8rpx;
  }
  &__media-name { font-size: 26rpx; color: #1f2329; }
  &__media-actions { display: flex; gap: 24rpx; }
  &__media-btn { font-size: 24rpx; color: #4f46e5;
    &--danger { color: #d03050; } }
  &__option-btn {
    height: 76rpx; line-height: 76rpx; background: #fff; color: #4f46e5;
    border: 2rpx solid #4f46e5; border-radius: 12rpx; font-size: 26rpx;
    &[disabled] { opacity: 0.5; }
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
