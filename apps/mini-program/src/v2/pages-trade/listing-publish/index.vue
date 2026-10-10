<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-lp">
    <!-- 编辑模式（#2）：以服务端商品为真源回填表单；发布资格闸门不适用于编辑 -->
    <view v-if="editing" class="v2-lp__card v2-lp__card--gate">
      <text class="v2-lp__label">正在编辑在售商品</text>
      <text class="v2-lp__hint">改价 / 改图保存后立即生效；开启商品审核的学校会重新进入审核队列。</text>
      <text v-if="editState === 'loading'" class="v2-lp__hint">正在载入商品…</text>
      <template v-else-if="editState === 'error'">
        <text class="v2-lp__error">{{ editError }}</text>
        <button class="v2-lp__option-btn" @tap="loadForEdit">重试</button>
      </template>
    </view>
    <template v-else>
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
      <text class="v2-lp__hint">正在核验学生认证与发布额度…</text>
    </view>
    </template>

    <view v-if="!editing || editState === 'ready'" class="v2-lp__card">
      <!-- 图片优先（闲鱼式发布流：先图后文，第一张即封面） -->
      <view class="v2-lp__section-head">
        <text class="v2-lp__label">图片</text>
        <text class="v2-lp__counter">{{ imagePaths.length }}/{{ IMAGE_MAX_COUNT }}</text>
      </view>
      <view class="v2-lp__grid">
        <view v-for="(path, index) in imagePaths" :key="`${path}-${index}`" class="v2-lp__tile">
          <image class="v2-lp__tile-img" :src="path" mode="aspectFill" />
          <view v-if="index === 0" class="v2-lp__tile-flag">封面</view>
          <view v-if="!imageMediaIds[index]" class="v2-lp__tile-flag v2-lp__tile-flag--pending">{{ uploadingImage ? '上传中' : '待上传' }}</view>
          <view class="v2-lp__tile-actions">
            <view v-if="index > 0" class="v2-lp__tile-btn" @tap="moveImage(index, -1)">←</view>
            <view v-if="index < imagePaths.length - 1" class="v2-lp__tile-btn" @tap="moveImage(index, 1)">→</view>
            <view class="v2-lp__tile-btn v2-lp__tile-btn--del" @tap="removeImage(index)">×</view>
          </view>
        </view>
        <view
          v-if="imagePaths.length < IMAGE_MAX_COUNT"
          class="v2-lp__tile v2-lp__tile--add"
          @tap="pickAndUploadImages"
        >
          <text class="v2-lp__tile-plus">＋</text>
          <text class="v2-lp__tile-add-label">拍照</text>
        </view>
      </view>
      <view class="v2-lp__row">
        <button class="v2-lp__option-btn" :disabled="uploadingImage || imagePaths.length >= IMAGE_MAX_COUNT" @tap="pickFromAlbum">从相册选择</button>
        <button v-if="imageMediaIds.some((id) => !id) && !uploadingImage" class="v2-lp__option-btn" @tap="retryFailedUploads">重试失败图片</button>
      </view>
      <text v-if="imageError" class="v2-lp__error">{{ imageError }}</text>
      <text class="v2-lp__hint">第一张将作为列表封面图，建议展示商品整体外观。</text>

      <view class="v2-lp__section-head">
        <text class="v2-lp__label">标题（必填）</text>
        <text class="v2-lp__counter">{{ title.length }}/80</text>
      </view>
      <input v-model="title" class="v2-lp__input" placeholder="例如：九成新山地自行车，校内自提" maxlength="80" />
      <text v-if="fieldErrors.title" class="v2-lp__error">{{ fieldErrors.title }}</text>

      <view class="v2-lp__section-head">
        <text class="v2-lp__label">描述（必填）</text>
        <text class="v2-lp__counter">{{ description.length }}/2000</text>
      </view>
      <textarea v-model="description" class="v2-lp__textarea" placeholder="购买渠道、使用时长、转手原因等" maxlength="2000" />
      <text v-if="fieldErrors.description" class="v2-lp__error">{{ fieldErrors.description }}</text>

      <view class="v2-lp__section-head">
        <text class="v2-lp__label">价格（必填）</text>
      </view>
      <view class="v2-lp__price-field">
        <text class="v2-lp__price-symbol">¥</text>
        <input v-model="priceYuan" class="v2-lp__price-input" type="digit" placeholder="0.00" />
        <text class="v2-lp__price-unit">元</text>
      </view>
      <text class="v2-lp__hint">提交时换算为 amountMinor 整数（分），服务端按商品价托管，不信任客户端改价。</text>
      <text v-if="fieldErrors.priceYuan" class="v2-lp__error">{{ fieldErrors.priceYuan }}</text>

      <view class="v2-lp__section-head">
        <text class="v2-lp__label">分类（选填）</text>
      </view>
      <view class="v2-lp__row">
        <text
          v-for="preset in CATEGORY_PRESETS"
          :key="preset"
          class="v2-lp__option"
          :class="{ 'v2-lp__option--active': category === preset }"
          @tap="category = category === preset ? '' : preset"
        >{{ preset }}</text>
      </view>
      <input v-model="category" class="v2-lp__input" placeholder="或输入自定义分类（最多 32 字）" maxlength="32" />

      <view class="v2-lp__section-head">
        <text class="v2-lp__label">交易地点（选填）</text>
      </view>
      <view class="v2-lp__addr-row">
        <input v-model="tradeLocation" class="v2-lp__input v2-lp__input--addr" placeholder="如：东区教学楼一层大厅" maxlength="120" />
        <text class="v2-lp__addr-btn" @tap="addressPickerVisible = true">地址簿</text>
      </view>
      <text class="v2-lp__hint">展示给买家作当面交易参考；可从地址簿带入，买家下单时自行确认。</text>

      <view class="v2-lp__section-head">
        <text class="v2-lp__label">成色（必填）</text>
      </view>
      <view class="v2-lp__row">
        <text
          v-for="option in CONDITION_OPTIONS"
          :key="option.value"
          class="v2-lp__option"
          :class="{ 'v2-lp__option--active': conditionLevel === option.value }"
          @tap="conditionLevel = option.value"
        >{{ option.label }}</text>
      </view>

      <view class="v2-lp__section-head">
        <text class="v2-lp__label">联系方式</text>
      </view>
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

      <view class="v2-lp__section-head">
        <text class="v2-lp__label">匿名发布</text>
      </view>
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

    <button class="v2-lp__primary" :disabled="submitting || (editing && editState !== 'ready')" @tap="submit">
      {{ submitting ? (editing ? '保存中…' : '发布中…') : (editing ? '保存修改' : '发布商品') }}
    </button>

    <FeigeAddressPicker :visible="addressPickerVisible" @close="addressPickerVisible = false" @select="onAddressPicked" />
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
import { computed, onMounted, ref, watch } from 'vue'
import Taro from '@tarojs/taro'
import { V2ApiError } from '../../services/api/client'
import { uploadMediaFile } from '../../services/api/media'
import { getMediaDownloadUrl } from '../../services/api/content'
import { createListing, getListing, getPublishPolicy, updateListing } from '../../services/api/trade'
import type { SecondhandListing, SecondhandPublishPolicy } from '../../services/api/trade'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'
import { errorTextOf } from '../../pages/shared/page-utils'
import FeigeAddressPicker from '../../pages/shared/FeigeAddressPicker.vue'
import { readListingPublishDraft, reorderListingImages, type ListingPublishDraft } from './index.utils'

// weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（H5 由 theme.ts 写 documentElement）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

type ListingCreateInput = components['schemas']['SecondhandListingCreateRequest']

const IMAGE_MAX_COUNT = 9
const DRAFT_STORAGE_KEY = 'v2:secondhand:listing-publish:draft'
/** 契约 CurrencyCode 是开放 string，业务现役只有人民币计价。 */
const CURRENCY_CNY = 'CNY'

/** 分类快捷预设：点选即填入 category 自由文本（契约仍是 32 字字符串，不发明枚举能力），可再手改。 */
const CATEGORY_PRESETS = ['教材教辅', '数码电子', '生活用品', '美妆个护', '服饰鞋包', '运动户外', '乐器', '其他'] as const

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
const tradeLocation = ref('')
const contactPolicy = ref<ListingCreateInput['contactPolicy']>('DM_ONLY')

// ---- 地址簿（V70）：交易地点从常用地址带入，选中即触达 lastUsedAt（组件内处理） ----
const addressPickerVisible = ref(false)

function onAddressPicked(tradeLocationEntry: { pointName: string; doorDetail?: string }): void {
  tradeLocation.value = (tradeLocationEntry.doorDetail
    ? `${tradeLocationEntry.pointName} ${tradeLocationEntry.doorDetail}`
    : tradeLocationEntry.pointName).slice(0, 120)
  addressPickerVisible.value = false
}

const fieldErrors = ref<Record<string, string>>({})
const serverErrorLines = ref<string[]>([])
const submitting = ref(false)
const published = ref<SecondhandListing | null>(null)

// ---- 编辑模式（#2 商品编辑/降价）：?listingId= 进入，PATCH 替代 POST ----
const editListingId = computed(() => {
  const params = (Taro.getCurrentInstance?.().router?.params ?? {}) as Record<string, string | undefined>
  return params.listingId ?? ''
})
const editing = computed(() => editListingId.value !== '')
/** 编辑态装载：loading 中禁止提交，装载失败如实报错并可重试。 */
const editState = ref<'idle' | 'loading' | 'ready' | 'error'>('idle')
const editError = ref('')
/** 编辑基线：mediaIds 以服务端现值为基线，未改动的图沿用原 id（避免无谓的重传）。 */
const editBaseline = ref<SecondhandListing | null>(null)

/** minor（分）→ 元字符串（两位小数内），供编辑态回填价格输入框。 */
function minorToYuanInput(minor: number): string {
  const yuan = Math.floor(minor / 100)
  const cents = minor % 100
  return cents === 0 ? String(yuan) : `${yuan}.${String(cents).padStart(2, '0')}`
}

async function loadForEdit(): Promise<void> {
  editState.value = 'loading'
  editError.value = ''
  try {
    const listing = await getListing(editListingId.value)
    if (listing.state !== 'ON_SALE') {
      // 契约只有 ON_SALE 可编辑：非在售（审核中/交易中/终态）如实报错，不给必败表单
      editState.value = 'error'
      editError.value = '只有"在售中"的商品可以编辑（当前状态：' + listing.state + '）'
      return
    }
    editBaseline.value = listing
    title.value = listing.title
    description.value = listing.description ?? ''
    conditionLevel.value = (listing.conditionLevel ?? 'GOOD') as ListingCreateInput['conditionLevel']
    priceYuan.value = minorToYuanInput(listing.priceAmountMinor)
    category.value = listing.category ?? ''
    tradeLocation.value = listing.tradeLocation ?? ''
    // contactPolicy 由契约回显，编辑态读回当前选择：回落默认值会让"保存一次文案"把
    // 卖家选过的「可当面验货」静默降回「仅私信」，而 PATCH 体总是带上表单当前值
    contactPolicy.value = (listing.contactPolicy ?? 'DM_ONLY') as ListingCreateInput['contactPolicy']
    anonymous.value = Boolean(listing.anonymous)
    const ids = listing.mediaIds ?? []
    imageMediaIds.value = [...ids]
    imagePaths.value = ids.map(() => '')
    editState.value = 'ready'
    // 封面回显：逐张取短时效直链；失败的留空占位（tile 走灰底），不阻塞编辑
    await Promise.all(ids.map(async (mediaId, index) => {
      try {
        const download = await getMediaDownloadUrl(mediaId)
        const next = [...imagePaths.value]
        next[index] = download.url
        imagePaths.value = next
      } catch {
        // 直链失败保持空串：该图仍以原 mediaId 提交，保存不受影响
      }
    }))
  } catch (cause) {
    editState.value = 'error'
    editError.value = errorTextOf(cause, '商品加载失败')
  }
}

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
  // navigateTo 在部分宿主/测试环境可能不可用（返回 undefined）：统一包一层 Promise 再 catch
  void Promise.resolve(Taro.navigateTo?.({ url: '/v2/pages/auth/index' })).catch(() => undefined)
}

function goMembership(): void {
  void Promise.resolve(Taro.navigateTo?.({ url: '/v2/pages-trade/membership/index' })).catch(() => undefined)
}


const imagePaths = ref<string[]>([])
const imageMediaIds = ref<string[]>([])
const uploadingImage = ref(false)
const imageError = ref('')

const draftFields = (): ListingPublishDraft => ({
  title: title.value, description: description.value, conditionLevel: conditionLevel.value,
  priceYuan: priceYuan.value, category: category.value, contactPolicy: contactPolicy.value,
  anonymous: anonymous.value, tradeLocation: tradeLocation.value,
  imagePaths: imagePaths.value, imageMediaIds: imageMediaIds.value,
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
  tradeLocation.value = draft.tradeLocation
  imagePaths.value = draft.imagePaths
  imageMediaIds.value = draft.imageMediaIds
  return true
}

watch([title, description, conditionLevel, priceYuan, category, contactPolicy, anonymous, tradeLocation, imagePaths, imageMediaIds], () => {
  // 编辑模式不落草稿：商品事实以服务端为真源，本地草稿只服务"新发布"场景
  if (!published.value && !editing.value) Taro.setStorageSync?.(DRAFT_STORAGE_KEY, draftFields())
}, { deep: true })
onMounted(() => {
  if (editing.value) {
    void loadForEdit()
    return
  }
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
  // 契约 title 是 minLength 2：只查非空会让 1 字标题本地放行、到服务端必 400
  else if (title.value.trim().length < 2) errors.title = '标题至少 2 个字'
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
  // 编辑模式：发布资格闸门不适用（不改库存数量），授权全部交服务端 PATCH 裁决
  if (!editing.value) {
    if (policyError.value || !policy.value) {
      Taro.showToast({ title: '发布资格读取失败，请重试', icon: 'none' })
      return
    }
    if (!policy.value.canPublish) {
      Taro.showToast({ title: policyGateTitle.value || '当前不满足发布条件', icon: 'none' })
      return
    }
  }
  if (imageMediaIds.value.some((id) => !id)) {
    Taro.showToast({ title: '\u8BF7\u91CD\u8BD5\u6216\u79FB\u9664\u4E0A\u4F20\u5931\u8D25\u7684\u56FE\u7247', icon: 'none' })
    return
  }
  submitting.value = true
  try {
    if (editing.value) {
      // 编辑：全量快照 PATCH（契约 minProperties=1 恒满足）；成功后回退，列表页 useDidShow 自动重拉
      await updateListing(editListingId.value, {
        title: title.value.trim(),
        description: description.value.trim(),
        conditionLevel: conditionLevel.value,
        priceAmountMinor: parseYuanToMinor(priceYuan.value) ?? 0,
        ...(category.value.trim() ? { category: category.value.trim() } : {}),
        ...(imageMediaIds.value.length > 0 ? { mediaIds: imageMediaIds.value } : {}),
        contactPolicy: contactPolicy.value,
        anonymous: anonymous.value,
        ...(tradeLocation.value.trim() ? { tradeLocation: tradeLocation.value.trim() } : {}),
      })
      Taro.showToast({ title: '修改已保存', icon: 'success' })
      try {
        await Taro.navigateBack?.()
      } catch {
        await Taro.switchTab?.({ url: '/v2/pages/feed/index' })
      }
      return
    }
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
      ...(tradeLocation.value.trim() ? { tradeLocation: tradeLocation.value.trim() } : {}),
    }
    published.value = await createListing(body)
    Taro.removeStorageSync?.(DRAFT_STORAGE_KEY)
    // 开启商品审核时发布落的是 REVIEWING——校内列表看不见它，说"已发布"是骗人
    Taro.showToast({
      title: published.value.state === 'REVIEWING' ? '已提交，审核通过后上架' : '商品已发布',
      icon: 'success',
    })
    // 分享/扫码直达时本页可能是栈底：navigateBack 失败兜底回首页，别把用户困在已清空的表单页
    try {
      await Taro.navigateBack?.()
    } catch {
      await Taro.switchTab?.({ url: '/v2/pages/feed/index' })
    }
  } catch (cause) {
    // 发布/保存失败不退页不伪装成功：信封 message + details 字符串逐条展示
    serverErrorLines.value = collectServerErrorLines(cause, editing.value ? '保存失败，请稍后重试' : '发布失败，请稍后重试')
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
  minorToYuanInput,
  CATEGORY_PRESETS,
  pickAndUploadImages,
  pickFromAlbum,
  uploadImages,
  retryFailedUploads,
  moveImage,
  removeImage,
  restoreDraft,
  validate,
  submit,
  editListingId,
  editing,
  editState,
  editError,
  editBaseline,
  loadForEdit,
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
  &__section-head {
    display: flex; align-items: baseline; justify-content: space-between; gap: 16rpx;
    margin-top: 8rpx;
  }
  &__counter {
    font-size: calc(22rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary);
    font-variant-numeric: tabular-nums;
  }
  &__input {
    height: 84rpx; padding: 0 28rpx;
    background: var(--feige-surface-muted);
    border: 2rpx solid transparent; border-radius: var(--feige-radius-md);
    font-size: calc(28rpx * var(--feige-font-scale, 1)); box-sizing: border-box; color: var(--feige-text);
  }
  &__addr-row { display: flex; align-items: center; gap: 14rpx; }
  &__input--addr { flex: 1; min-width: 0; }
  &__addr-btn {
    flex-shrink: 0;
    padding: 12rpx 24rpx;
    background: var(--feige-primary-soft);
    color: var(--feige-primary);
    border-radius: var(--feige-radius-full);
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    font-weight: 600;
    &:active { opacity: 0.7; }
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
  /* 图片网格：三列方图，首张封面标，行内排序/删除 */
  &__grid { display: flex; flex-wrap: wrap; gap: 14rpx; }
  &__tile {
    position: relative;
    width: calc((100% - 28rpx) / 3);
    height: 190rpx;
    border-radius: var(--feige-radius-md);
    overflow: hidden;
    background: var(--feige-surface-muted);
  }
  &__tile-img { width: 100%; height: 100%; display: block; }
  &__tile-flag {
    position: absolute; left: 0; top: 0;
    padding: 4rpx 16rpx;
    border-radius: 0 0 var(--feige-radius-md) 0;
    background: rgba(16, 16, 16, 0.62); color: #ffffff;
    font-size: calc(19rpx * var(--feige-font-scale, 1)); font-weight: 600;
    &--pending { left: auto; right: 0; border-radius: 0 0 0 var(--feige-radius-md); background: rgba(180, 83, 9, 0.85); }
  }
  &__tile-actions {
    position: absolute; right: 6rpx; bottom: 6rpx;
    display: flex; gap: 8rpx;
  }
  &__tile-btn {
    width: 48rpx; height: 48rpx; line-height: 46rpx; text-align: center;
    border-radius: var(--feige-radius-full);
    background: rgba(16, 16, 16, 0.55); color: #ffffff;
    font-size: calc(26rpx * var(--feige-font-scale, 1));
    &:active { transform: scale(0.92); }
    &--del { background: rgba(237, 73, 86, 0.85); }
  }
  &__tile--add {
    display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 6rpx;
    border: 2rpx dashed var(--feige-border-strong); background: var(--feige-surface);
    &:active { transform: scale(0.97); }
  }
  &__tile-plus { font-size: calc(48rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); line-height: 1; }
  &__tile-add-label { font-size: calc(22rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  /* 价格输入：¥ 前缀 + 元 后缀 */
  &__price-field {
    display: flex; align-items: center; gap: 12rpx;
    height: 92rpx; padding: 0 28rpx;
    background: var(--feige-surface-muted);
    border: 2rpx solid transparent; border-radius: var(--feige-radius-md);
    box-sizing: border-box;
  }
  &__price-symbol { font-size: calc(36rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__price-input { flex: 1; height: 100%; font-size: calc(34rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__price-unit { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__primary {
    height: 92rpx; line-height: 92rpx; background: var(--feige-text); color: var(--feige-bg);
    border: 0; border-radius: var(--feige-radius-lg); font-size: calc(30rpx * var(--feige-font-scale, 1)); font-weight: 600;
    &::after { border: 0; }
    &:active { transform: scale(0.98); }
    &[disabled] { opacity: 0.45; }
  }
  &__error { font-size: calc(25rpx * var(--feige-font-scale, 1)); color: var(--feige-danger); }
  &__hint { font-size: calc(23rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); line-height: 1.5; }
}
</style>
