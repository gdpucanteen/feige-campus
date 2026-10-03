<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-lp">
    <!-- 发布资格闸门（V41）：认证与额度全部服务端口径，前端只渲染与引导 -->
    <view v-if="policyError" class="v2-lp__card v2-lp__card--error">
      <text class="v2-lp__error">{{ policyError }}</text>
      <button class="v2-lp__option-btn" @tap="loadPolicy">重试</button>
    </view>
    <view v-else-if="policy && !policy.canPublish" class="v2-lp__card v2-lp__card--gate">
      <text class="v2-lp__label">{{ policyGateTitle }}</text>
      <text class="v2-lp__hint">{{ policyGateHint }}</text>
      <button v-if="policy.reasonCode === 'NOT_CERTIFIED'" class="v2-lp__primary" @tap="goVerification">去学生认证</button>
      <button v-if="policy.reasonCode === 'MEMBERSHIP_REQUIRED'" class="v2-lp__primary" @tap="goMembership">了解会员权益</button>
    </view>
    <view v-else-if="policy" class="v2-lp__card v2-lp__card--gate">
      <text class="v2-lp__hint">{{ quotaSummary }}</text>
      <text v-if="policy.quota.graduationSeasonActive && policy.quota.graduationTitle" class="v2-lp__graduation-title">{{ policy.quota.graduationTitle }}</text>
      <text v-if="policy.quota.graduationSeasonActive && policy.quota.graduationAnnouncement" class="v2-lp__hint">{{ policy.quota.graduationAnnouncement }}</text>
    </view>
    <view v-else class="v2-lp__card v2-lp__card--gate">
      <text class="v2-lp__hint">&#27491;&#22312;&#26680;&#39564;&#23398;&#29983;&#35748;&#35777;&#19982;&#21457;&#24067;&#39069;&#24230;&#8230;</text>
    </view>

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
        <view v-for="(path, index) in imagePaths" :key="`${path}-${index}`" class="v2-lp__image-row">
          <image class="v2-lp__thumbnail" :src="path" mode="aspectFill" />
          <text class="v2-lp__image">{{ index + 1 }}{{ imageMediaIds[index] ? '' : '&#65288;&#24453;&#19978;&#20256;&#65289;' }}</text>
          <button class="v2-lp__mini-btn" :disabled="index === 0 || uploadingImage" @tap="moveImage(index, -1)">&#21069;&#31227;</button>
          <button class="v2-lp__mini-btn" :disabled="index === imagePaths.length - 1 || uploadingImage" @tap="moveImage(index, 1)">&#21518;&#31227;</button>
          <button class="v2-lp__mini-btn" :disabled="uploadingImage" @tap="removeImage(index)">&#21024;&#38500;</button>
        </view>
        <text v-if="imagePaths.length === 0" class="v2-lp__hint">&#36824;&#27809;&#26377;&#22270;&#29255;&#65292;&#25293;&#29031;&#21363;&#21487;&#24555;&#36895;&#24320;&#22987;&#21457;&#24067;</text>
      </view>
      <view class="v2-lp__row">
        <button class="v2-lp__option-btn v2-lp__camera-btn" :disabled="uploadingImage || imagePaths.length >= IMAGE_MAX_COUNT" @tap="pickAndUploadImages">{{ uploadingImage ? UPLOADING_LABEL : CAMERA_LABEL }}</button>
        <button class="v2-lp__option-btn" :disabled="uploadingImage || imagePaths.length >= IMAGE_MAX_COUNT" @tap="pickFromAlbum">&#20174;&#30456;&#20876;&#36873;&#25321;</button>
        <button v-if="imageMediaIds.some((id) => !id) && !uploadingImage" class="v2-lp__option-btn" @tap="retryFailedUploads">&#37325;&#35797;&#22833;&#36133;&#22270;&#29255;</button>
      </view>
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

      <text class="v2-lp__label">匿名发布</text>
      <view class="v2-lp__row">
        <text
          class="v2-lp__option"
          :class="{ 'v2-lp__option--active': anonymous }"
          @tap="anonymous = !anonymous"
        >{{ anonymous ? '匿名（对外展示稳定别名）' : '实名（展示昵称）' }}</text>
      </view>
      <text class="v2-lp__hint">匿名只隐藏前台展示身份，交易与风控仍按真实账号记录，后台可按权限追溯。</text>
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
import { useFontScale } from '../../shared/theme'

/**
 * V2 平行实现：发布二手商品（POST /api/v2/secondhand/listings）。
 * 契约约束（SecondhandListingCreateRequest）：
 *  - title/description/conditionLevel/priceAmountMinor/currency/contactPolicy 为必填骨架，
 *    category 与 mediaIds 可选；图片走 /media 三步直传（purpose=CONTENT_IMAGE）拿真实 mediaId；
 *  - 价格输入用元字符串，提交前整数化成 minor（分）：全程字符串解析 + 整数运算，不让浮点参与金额；
 *  - 发布成功返回 201 的商品并退回上一页；服务端校验失败（400 VALIDATION_FAILED）逐条如实展示。
 */
import { onMounted, ref, watch } from 'vue'
import Taro from '@tarojs/taro'
import { V2ApiError } from '../../services/api/client'
import { uploadMediaFile } from '../../services/api/media'
import { createListing, getPublishPolicy } from '../../services/api/trade'
import type { SecondhandListing, SecondhandPublishPolicy } from '../../services/api/trade'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'
import { errorTextOf } from '../../pages/shared/page-utils'
import { readListingPublishDraft, reorderListingImages, type ListingPublishDraft } from './index.utils'

// weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（H5 由 theme.ts 写 documentElement）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

type ListingCreateInput = components['schemas']['SecondhandListingCreateRequest']

const IMAGE_MAX_COUNT = 9
const DRAFT_STORAGE_KEY = 'v2:secondhand:listing-publish:draft'
const CAMERA_LABEL = '\uD83D\uDCF7 \u62CD\u7167\u53D1\u5E03'
const UPLOADING_LABEL = '\u6B63\u5728\u4E0A\u4F20?'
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

// 发布资格（V41）：认证/额度服务端唯一解释，页面只渲染闸门与引导
const anonymous = ref(false)
const policy = ref<SecondhandPublishPolicy | null>(null)
const policyError = ref('')

const policyGateTitle = ref('')
const policyGateHint = ref('')
const quotaSummary = ref('')

async function loadPolicy(): Promise<void> {
  policyError.value = ''
  try {
    const result = await getPublishPolicy()
    policy.value = result
    if (!result.canPublish) {
      if (result.reasonCode === 'NOT_CERTIFIED') {
        policyGateTitle.value = '需要完成学生认证'
        policyGateHint.value = '二手交易仅对广东药科大学中山校区认证学生开放；认证通过后即可发布。'
      } else if (result.reasonCode === 'MEMBERSHIP_REQUIRED') {
        policyGateTitle.value = '免费在线额度已用完'
        policyGateHint.value = `当前在线 ${result.quota.onlineCount} 件（额度 ${result.quota.effectiveQuota} 件）。开通会员可获得更高在线额度。`
      } else {
        policyGateTitle.value = '发布额度已用完'
        policyGateHint.value = `当前在线 ${result.quota.onlineCount} 件（额度 ${result.quota.effectiveQuota} 件）。先下架或售出部分商品后再试。`
      }
    } else {
      policyGateTitle.value = ''
      policyGateHint.value = ''
      quotaSummary.value = result.quota.unlimited
        ? `当前在线 ${result.quota.onlineCount} 件（不限制额度${result.quota.graduationSeasonActive ? ` · ${result.quota.graduationTitle ?? '毕业季活动'}` : ''}）`
        : `当前在线 ${result.quota.onlineCount}/${result.quota.effectiveQuota} 件${result.quota.graduationSeasonActive ? ` · ${result.quota.graduationTitle ?? '毕业季活动'}` : ''}`
    }
  } catch (cause) {
    // 配置读取失败服务端 fail-closed，这里如实给出失败态，不放行发布
    policy.value = null
    policyError.value = errorTextOf(cause, '发布资格读取失败，请重试')
  }
}

function goVerification(): void {
  void Taro.navigateTo?.({ url: '/v2/pages/auth/index' }).catch(() => undefined)
}

function goMembership(): void {
  void Taro.navigateTo?.({ url: '/v2/pages-trade/membership/index' }).catch(() => undefined)
}


const imagePaths = ref<string[]>([])
const imageMediaIds = ref<string[]>([])
const uploadingImage = ref(false)
const imageError = ref('')

const draftFields = (): ListingPublishDraft => ({
  title: title.value, description: description.value, conditionLevel: conditionLevel.value,
  priceYuan: priceYuan.value, category: category.value, contactPolicy: contactPolicy.value,
  anonymous: anonymous.value, imagePaths: imagePaths.value, imageMediaIds: imageMediaIds.value,
})

function restoreDraft(): boolean {
  const draft = readListingPublishDraft(Taro.getStorageSync?.(DRAFT_STORAGE_KEY))
  if (!draft) return false
  title.value = draft.title
  description.value = draft.description
  conditionLevel.value = draft.conditionLevel
  priceYuan.value = draft.priceYuan
  category.value = draft.category
  contactPolicy.value = draft.contactPolicy
  anonymous.value = draft.anonymous
  imagePaths.value = draft.imagePaths
  imageMediaIds.value = draft.imageMediaIds
  return true
}

watch([title, description, conditionLevel, priceYuan, category, contactPolicy, anonymous, imagePaths, imageMediaIds], () => {
  if (!published.value) Taro.setStorageSync?.(DRAFT_STORAGE_KEY, draftFields())
}, { deep: true })
onMounted(() => {
  restoreDraft()
  void loadPolicy()
})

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
  chooseImages('camera')
}

function pickFromAlbum(): void {
  chooseImages('album')
}

function chooseImages(source: 'camera' | 'album'): void {
  if (uploadingImage.value) return
  const remaining = IMAGE_MAX_COUNT - imagePaths.value.length
  if (remaining <= 0) return
  Taro.chooseMedia({
    count: remaining,
    mediaType: ['image'],
    sourceType: [source],
    sizeType: ['compressed'],
    success: (result) => { void uploadImages(result.tempFiles.map((file) => file.tempFilePath)) },
    fail: () => { imageError.value = '\u672a\u9009\u62e9\u56fe\u7247' },
  })
}

async function uploadImages(filePaths: string[]): Promise<void> {
  if (filePaths.length === 0) return
  const knownPaths = new Set(imagePaths.value)
  for (const path of filePaths) {
    if (imagePaths.value.length >= IMAGE_MAX_COUNT) break
    if (!knownPaths.has(path)) {
      knownPaths.add(path)
      imagePaths.value = [...imagePaths.value, path]
      imageMediaIds.value = [...imageMediaIds.value, '']
    }
  }
  await retryFailedUploads()
}

async function retryFailedUploads(): Promise<void> {
  if (uploadingImage.value) return
  const pendingIndexes = imagePaths.value.map((_, index) => index).filter((index) => !imageMediaIds.value[index])
  if (pendingIndexes.length === 0) return
  uploadingImage.value = true
  imageError.value = ''
  try {
    for (const index of pendingIndexes) {
      try {
        const media = await uploadMediaFile({ filePath: imagePaths.value[index], purpose: 'CONTENT_IMAGE' })
        const next = [...imageMediaIds.value]
        next[index] = media.id
        imageMediaIds.value = next
      } catch (cause) {
        imageError.value = errorTextOf(cause, '\u56fe\u7247\u4e0a\u4f20\u5931\u8d25\uff0c\u8bf7\u91cd\u8bd5')
      }
    }
  } finally {
    uploadingImage.value = false
  }
}

function moveImage(index: number, offset: -1 | 1): void {
  const moved = reorderListingImages(imagePaths.value, imageMediaIds.value, index, index + offset)
  imagePaths.value = moved.imagePaths
  imageMediaIds.value = moved.imageMediaIds
}

function removeImage(index: number): void {
  if (index < 0 || index >= imagePaths.value.length) return
  imagePaths.value = imagePaths.value.filter((_, itemIndex) => itemIndex !== index)
  imageMediaIds.value = imageMediaIds.value.filter((_, itemIndex) => itemIndex !== index)
}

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
  // 闸门未放行不发请求：认证与额度以服务端策略为准，失败态下引导用户先处理
  if (policyError.value || !policy.value) {
    Taro.showToast({ title: '发布资格读取失败，请重试', icon: 'none' })
    return
  }
  if (imageMediaIds.value.some((id) => !id)) {
    Taro.showToast({ title: '\u8BF7\u91CD\u8BD5\u6216\u79FB\u9664\u4E0A\u4F20\u5931\u8D25\u7684\u56FE\u7247', icon: 'none' })
    return
  }
  if (!policy.value.canPublish) {
    Taro.showToast({ title: policyGateTitle.value || '当前不满足发布条件', icon: 'none' })
    return
  }
  submitting.value = true
  try {
    const body: ListingCreateInput = {
      title: title.value.trim(),
      description: description.value.trim(),
      conditionLevel: conditionLevel.value,
      priceAmountMinor: parseYuanToMinor(priceYuan.value) ?? 0,
      currency: CURRENCY_CNY,
      contactPolicy: contactPolicy.value,
      anonymous: anonymous.value,
      ...(category.value.trim() ? { category: category.value.trim() } : {}),
      ...(imageMediaIds.value.length > 0 ? { mediaIds: imageMediaIds.value } : {}),
    }
    published.value = await createListing(body)
    Taro.removeStorageSync?.(DRAFT_STORAGE_KEY)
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
  anonymous,
  policy,
  policyError,
  policyGateTitle,
  policyGateHint,
  quotaSummary,
  loadPolicy,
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
  pickFromAlbum,
  uploadImages,
  retryFailedUploads,
  moveImage,
  removeImage,
  restoreDraft,
  validate,
  submit,
})
</script>

<style lang="scss">
.v2-lp {
  min-height: 100vh;
  background: var(--feige-bg);
  padding: 28rpx;
  padding-bottom: calc(48rpx + env(safe-area-inset-bottom));
  box-sizing: border-box;

  &__card {
    background: var(--feige-surface);
    border: 1rpx solid var(--feige-border);
    border-radius: var(--feige-radius-lg);
    box-shadow: var(--feige-shadow-soft);
    padding: 32rpx; margin-bottom: 22rpx;
    display: flex; flex-direction: column; gap: 16rpx;
    &--error { border: 2rpx solid var(--feige-danger); }
    &--gate { border-left: 8rpx solid var(--feige-primary); }
  }
  &__graduation-title { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-primary); }
  &__label { font-size: calc(25rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text-secondary); }
  &__input {
    height: 84rpx; padding: 0 28rpx;
    background: var(--feige-surface-muted);
    border: 2rpx solid transparent; border-radius: var(--feige-radius-md);
    font-size: calc(28rpx * var(--feige-font-scale, 1)); box-sizing: border-box; color: var(--feige-text);
  }
  &__textarea {
    width: 100%; height: 220rpx; padding: 24rpx 28rpx;
    background: var(--feige-surface-muted);
    border: 2rpx solid transparent; border-radius: var(--feige-radius-md);
    font-size: calc(28rpx * var(--feige-font-scale, 1)); box-sizing: border-box; color: var(--feige-text); line-height: 1.6;
  }
  &__row { display: flex; flex-wrap: wrap; gap: 14rpx; }
  &__option {
    padding: 12rpx 30rpx; border-radius: var(--feige-radius-full);
    border: 1rpx solid var(--feige-border); font-size: calc(25rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); background: var(--feige-surface);
    transition: color 120ms ease, background-color 120ms ease;
    &--active { background: var(--feige-primary-soft); border-color: transparent; color: var(--feige-primary); font-weight: 600; }
  }
  &__option-btn {
    height: 76rpx; line-height: 76rpx; padding: 0 30rpx; background: var(--feige-primary-soft); color: var(--feige-primary);
    border: 0; border-radius: var(--feige-radius-md); font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600;
    &::after { border: 0; }
    &[disabled] { opacity: 0.45; }
  }
  &__images { display: flex; flex-direction: column; gap: 8rpx; }
  &__image-row { display: flex; align-items: center; gap: 10rpx; padding: 8rpx 0; }
  &__thumbnail { width: 112rpx; height: 112rpx; border-radius: 14rpx; background: var(--feige-surface-muted); flex-shrink: 0; }
  &__image { flex: 1; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-primary); }
  &__mini-btn {
    margin: 0; padding: 0 18rpx; height: 54rpx; line-height: 54rpx;
    font-size: calc(22rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-primary);
    background: var(--feige-primary-soft); border: 0; border-radius: var(--feige-radius-full);
    &::after { border: 0; }
    &[disabled] { opacity: 0.45; }
  }
  &__camera-btn { background: var(--feige-primary-grad); color: #fff; box-shadow: 0 6rpx 14rpx rgba(79, 70, 229, 0.24); }
  &__primary {
    height: 92rpx; line-height: 92rpx; background: var(--feige-primary-grad); color: #fff;
    border: 0; border-radius: var(--feige-radius-lg); font-size: calc(30rpx * var(--feige-font-scale, 1)); font-weight: 600;
    box-shadow: var(--feige-shadow-primary);
    &::after { border: 0; }
    &:active { transform: scale(0.98); }
    &[disabled] { opacity: 0.45; }
  }
  &__error { font-size: calc(25rpx * var(--feige-font-scale, 1)); color: var(--feige-danger); }
  &__hint { font-size: calc(23rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); line-height: 1.5; }
}
</style>
