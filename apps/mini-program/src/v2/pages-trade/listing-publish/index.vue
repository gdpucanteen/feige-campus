<template>
  <view class="v2-lp">
    <view class="v2-lp__card">
      <text class="v2-lp__label">标题（必填）</text>
      <input v-model="title" class="v2-lp__input" placeholder="例如：九成新山地自行车" maxlength="64" />
      <text v-if="fieldErrors.title" class="v2-lp__error">{{ fieldErrors.title }}</text>

      <text class="v2-lp__label">描述（必填）</text>
      <textarea v-model="description" class="v2-lp__textarea" placeholder="购买渠道、使用时长、转手原因等" maxlength="2000" />
      <text v-if="fieldErrors.description" class="v2-lp__error">{{ fieldErrors.description }}</text>

      <text class="v2-lp__label">成色（必填）</text>
      <view class="v2-lp__row">
        <text
          v-for="option in CONDITION_OPTIONS"
          :key="option.value"
          class="v2-lp__option"
          :class="{ 'v2-lp__option--active': conditionLevel === option.value }"
          @tap="conditionLevel = option.value"
        >{{ option.label }}</text>
      </view>

      <text class="v2-lp__label">价格（元，必填）</text>
      <input v-model="priceYuan" class="v2-lp__input" type="digit" placeholder="0.01 - 999999.99" />
      <text class="v2-lp__hint">提交时换算为 amountMinor 整数（分），服务端按商品价托管，不信任客户端改价。</text>
      <text v-if="fieldErrors.priceYuan" class="v2-lp__error">{{ fieldErrors.priceYuan }}</text>

      <text class="v2-lp__label">分类（选填）</text>
      <input v-model="category" class="v2-lp__input" placeholder="例如：数码 / 图书 / 生活用品" maxlength="32" />

      <text class="v2-lp__label">图片（选填，最多 {{ IMAGE_MAX_COUNT }} 张）</text>
      <view class="v2-lp__images">
        <text v-for="(path, index) in imagePaths" :key="path" class="v2-lp__image">图{{ index + 1 }}：{{ path.split('/').pop() }}</text>
        <text v-if="imagePaths.length === 0" class="v2-lp__hint">未选择图片</text>
      </view>
      <button
        class="v2-lp__option-btn"
        :disabled="uploadingImage || imagePaths.length >= IMAGE_MAX_COUNT"
        @tap="pickAndUploadImages"
      >{{ uploadingImage ? '上传中…' : '拍照/选图上传' }}</button>
      <text v-if="imageError" class="v2-lp__error">{{ imageError }}</text>

      <text class="v2-lp__label">联系方式</text>
      <view class="v2-lp__row">
        <text
          v-for="option in CONTACT_OPTIONS"
          :key="option.value"
          class="v2-lp__option"
          :class="{ 'v2-lp__option--active': contactPolicy === option.value }"
          @tap="contactPolicy = option.value"
        >{{ option.label }}</text>
      </view>
      <text class="v2-lp__hint">{{ contactPolicy === 'DM_ONLY' ? '仅允许私信联系，不公开其他联系方式。' : '允许私信或线下当面验货交易。' }}</text>
    </view>

    <view v-for="line in serverErrorLines" :key="line" class="v2-lp__card v2-lp__card--error">
      <text class="v2-lp__error">{{ line }}</text>
    </view>

    <button class="v2-lp__primary" :disabled="submitting" @tap="submit">
      {{ submitting ? '发布中…' : '发布商品' }}
    </button>
  </view>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：发布二手商品（POST /api/v2/secondhand/listings）。
 * 契约约束（SecondhandListingCreateRequest）：
 *  - title/description/conditionLevel/priceAmountMinor/currency/contactPolicy 为必填骨架，
 *    category 与 mediaIds 可选；图片走 /media 三步直传（purpose=CONTENT_IMAGE）拿真实 mediaId；
 *  - 价格输入用元字符串，提交前整数化成 minor（分）：全程字符串解析 + 整数运算，不让浮点参与金额；
 *  - 发布成功返回 201 的商品并退回上一页；服务端校验失败（400 VALIDATION_FAILED）逐条如实展示。
 */
import { ref } from 'vue'
import Taro from '@tarojs/taro'
import { V2ApiError } from '../../services/api/client'
import { uploadMediaFile } from '../../services/api/media'
import { createListing } from '../../services/api/trade'
import type { SecondhandListing } from '../../services/api/trade'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'
import { errorTextOf } from '../../pages/shared/page-utils'

type ListingCreateInput = components['schemas']['SecondhandListingCreateRequest']

const IMAGE_MAX_COUNT = 9
/** 契约 CurrencyCode 是开放 string，业务现役只有人民币计价。 */
const CURRENCY_CNY = 'CNY'

const CONDITION_OPTIONS = [
  { value: 'NEW', label: '全新' },
  { value: 'LIKE_NEW', label: '九成新' },
  { value: 'GOOD', label: '轻微使用痕迹' },
  { value: 'FAIR', label: '明显使用痕迹' },
  { value: 'BROKEN', label: '需要维修' },
] as const

const CONTACT_OPTIONS = [
  { value: 'DM_ONLY', label: '仅私信' },
  { value: 'DM_OR_VERIFY', label: '可当面验货' },
] as const

const title = ref('')
const description = ref('')
const conditionLevel = ref<ListingCreateInput['conditionLevel']>('GOOD')
const priceYuan = ref('')
const category = ref('')
const contactPolicy = ref<ListingCreateInput['contactPolicy']>('DM_ONLY')

const fieldErrors = ref<Record<string, string>>({})
const serverErrorLines = ref<string[]>([])
const submitting = ref(false)
const published = ref<SecondhandListing | null>(null)

const imagePaths = ref<string[]>([])
const imageMediaIds = ref<string[]>([])
const uploadingImage = ref(false)
const imageError = ref('')

/**
 * 元字符串 → minor 整数：只接受最多 2 位小数的非负数，其余一律拒绝。
 * 返回 null 表示输入不合法；不抛错、不做四舍五入（分以下的输入本就不该出现）。
 */
function parseYuanToMinor(input: string): number | null {
  const trimmed = input.trim()
  if (!/^\d{1,6}(\.\d{1,2})?$/.test(trimmed)) return null
  const [yuanPart, fractionPart = ''] = trimmed.split('.')
  return Number(yuanPart) * 100 + Number(`${fractionPart}00`.slice(0, 2))
}

/** 服务端 400 的信封 details 里所有字符串事实逐条展示，不整形成猜测的字段结构。 */
function collectServerErrorLines(cause: unknown, fallback: string): string[] {
  const lines = [errorTextOf(cause, fallback)]
  if (cause instanceof V2ApiError) {
    for (const [key, value] of Object.entries(cause.details ?? {})) {
      if (typeof value === 'string' && value !== '') lines.push(`${key}: ${value}`)
      else if (Array.isArray(value)) {
        for (const item of value) {
          if (typeof item === 'string' && item !== '') lines.push(`${key}: ${item}`)
        }
      }
    }
  }
  return lines
}

function pickAndUploadImages(): void {
  if (uploadingImage.value) return
  const remaining = IMAGE_MAX_COUNT - imagePaths.value.length
  if (remaining <= 0) return
  Taro.chooseMedia({
    count: remaining,
    mediaType: ['image'],
    sizeType: ['compressed'],
    success: (result) => {
      void uploadImages(result.tempFiles.map((file) => file.tempFilePath))
    },
    fail: () => {
      imageError.value = '未选择图片'
    },
  })
}

async function uploadImages(filePaths: string[]): Promise<void> {
  if (filePaths.length === 0) return
  uploadingImage.value = true
  imageError.value = ''
  try {
    for (const filePath of filePaths) {
      if (imagePaths.value.length >= IMAGE_MAX_COUNT) break
      // 图片必须走 /media 三步直传换真实 mediaId，绝不上送本地临时路径
      const media = await uploadMediaFile({ filePath, purpose: 'CONTENT_IMAGE' })
      imageMediaIds.value = [...imageMediaIds.value, media.id]
      imagePaths.value = [...imagePaths.value, filePath]
    }
  } catch (cause) {
    imageError.value = errorTextOf(cause, '图片上传失败，请重试')
  } finally {
    uploadingImage.value = false
  }
}

/** 逐字段客户端校验：只挡明显缺漏，最终以服务端裁决为准。 */
function validate(): boolean {
  const errors: Record<string, string> = {}
  if (!title.value.trim()) errors.title = '请填写标题'
  if (!description.value.trim()) errors.description = '请填写描述'
  const minor = parseYuanToMinor(priceYuan.value)
  if (minor === null) errors.priceYuan = '价格格式不正确（最多两位小数，例如 12.50）'
  else if (minor <= 0) errors.priceYuan = '价格必须大于 0'
  fieldErrors.value = errors
  return Object.keys(errors).length === 0
}

async function submit(): Promise<void> {
  if (submitting.value) return
  serverErrorLines.value = []
  if (!validate()) return
  submitting.value = true
  try {
    const body: ListingCreateInput = {
      title: title.value.trim(),
      description: description.value.trim(),
      conditionLevel: conditionLevel.value,
      priceAmountMinor: parseYuanToMinor(priceYuan.value) ?? 0,
      currency: CURRENCY_CNY,
      contactPolicy: contactPolicy.value,
      ...(category.value.trim() ? { category: category.value.trim() } : {}),
      ...(imageMediaIds.value.length > 0 ? { mediaIds: imageMediaIds.value } : {}),
    }
    published.value = await createListing(body)
    Taro.showToast({ title: '商品已发布', icon: 'success' })
    // 分享/扫码直达时本页可能是栈底：navigateBack 失败兜底回首页，别把用户困在已清空的表单页
    try {
      await Taro.navigateBack?.()
    } catch {
      await Taro.switchTab?.({ url: '/v2/pages/feed/index' })
    }
  } catch (cause) {
    // 发布失败不退页不伪装成功：信封 message + details 字符串逐条展示
    serverErrorLines.value = collectServerErrorLines(cause, '发布失败，请稍后重试')
  } finally {
    submitting.value = false
  }
}

defineExpose({
  title,
  description,
  conditionLevel,
  priceYuan,
  category,
  contactPolicy,
  fieldErrors,
  serverErrorLines,
  submitting,
  published,
  imagePaths,
  imageMediaIds,
  uploadingImage,
  imageError,
  parseYuanToMinor,
  pickAndUploadImages,
  uploadImages,
  validate,
  submit,
})
</script>

<style lang="scss">
.v2-lp {
  min-height: 100vh;
  background: #f5f6fa;
  padding: 32rpx;
  box-sizing: border-box;

  &__card {
    background: #fff; border-radius: 16rpx; padding: 32rpx; margin-bottom: 24rpx;
    display: flex; flex-direction: column; gap: 16rpx;
    &--error { border: 2rpx solid #d03050; }
  }
  &__label { font-size: 26rpx; color: #646a73; }
  &__input {
    height: 80rpx; padding: 0 24rpx;
    border: 2rpx solid #e5e6eb; border-radius: 12rpx; font-size: 28rpx; box-sizing: border-box;
  }
  &__textarea {
    width: 100%; height: 200rpx; padding: 20rpx 24rpx;
    border: 2rpx solid #e5e6eb; border-radius: 12rpx; font-size: 28rpx; box-sizing: border-box;
  }
  &__row { display: flex; flex-wrap: wrap; gap: 16rpx; }
  &__option {
    padding: 8rpx 28rpx; border-radius: 999rpx; background: #fff;
    border: 2rpx solid #e5e6eb; font-size: 26rpx; color: #4e5969;
    &--active { background: #4f46e5; border-color: #4f46e5; color: #fff; }
  }
  &__option-btn {
    height: 76rpx; line-height: 76rpx; background: #fff; color: #4f46e5;
    border: 2rpx solid #4f46e5; border-radius: 12rpx; font-size: 28rpx;
    &[disabled] { opacity: 0.5; }
  }
  &__images { display: flex; flex-direction: column; gap: 8rpx; }
  &__image { font-size: 24rpx; color: #4f46e5; }
  &__primary {
    height: 88rpx; line-height: 88rpx; background: #4f46e5; color: #fff;
    border-radius: 12rpx; font-size: 30rpx;
    &[disabled] { opacity: 0.5; }
  }
  &__error { font-size: 26rpx; color: #d03050; }
  &__hint { font-size: 24rpx; color: #8f959e; }
}
</style>
