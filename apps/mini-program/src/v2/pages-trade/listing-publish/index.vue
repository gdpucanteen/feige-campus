<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-listing">
    <!-- ══════ 顶部壳（低代码可配区） start ══════ -->
    <!-- 公共页头：H5 全局返回栏对这页退让，否则上下两行标题；发布键沉到底栏，取消放右槽 -->
    <FeigeTopbar
      :title="editing ? t('mini.tpl.edit-listing') : t('mini.profile.publishSecondhand')"
      fallback="/v2/pages/feed/index"
    >
      <template #right>
        <text class="v2-listing__cancel" @tap="cancelCompose">{{ t('mini.common.cancel') }}</text>
      </template>
    </FeigeTopbar>
    <!-- ══════ 顶部壳 end ══════ -->

    <!-- ══════ 业务芯（硬编码） start ══════ -->
    <!-- 编辑模式（#2）：以服务端商品为真源回填表单；发布资格闸门不适用于编辑 -->
    <view v-if="editing" class="v2-listing__notice">
      <text class="v2-listing__notice-title">{{ t('mini.listingPublish.editingTitle') }}</text>
      <text class="v2-listing__hint">{{ t('mini.listingPublish.editingHint') }}</text>
      <text v-if="editState === 'loading'" class="v2-listing__hint">{{ t('mini.listingPublish.loadingListing') }}</text>
      <template v-else-if="editState === 'error'">
        <text class="v2-listing__error">{{ editError }}</text>
        <button class="v2-listing__pill-btn" @tap="loadForEdit">{{ t('mini.common.retry') }}</button>
      </template>
    </view>

    <template v-else>
    <!-- 发布资格闸门（V41）：认证与额度全部服务端口径，前端只渲染与引导 -->
    <view v-if="policyError" class="v2-listing__notice v2-listing__notice--error">
      <text class="v2-listing__error">{{ policyError }}</text>
      <button class="v2-listing__pill-btn" @tap="loadPolicy">{{ t('mini.common.retry') }}</button>
    </view>
    <view v-else-if="policy && !policy.canPublish" class="v2-listing__notice">
      <text class="v2-listing__notice-title">{{ policyGateTitle }}</text>
      <text class="v2-listing__hint">{{ policyGateHint }}</text>
      <button v-if="policy.reasonCode === 'NOT_CERTIFIED'" class="v2-listing__cta-btn" @tap="goVerification">{{ t('mini.tpl.verify-student-status') }}</button>
      <button v-if="policy.reasonCode === 'MEMBERSHIP_REQUIRED'" class="v2-listing__cta-btn" @tap="goMembership">{{ t('mini.tpl.view-membership-benefits') }}</button>
    </view>
    <view v-else-if="policy" class="v2-listing__notice">
      <!-- 额度行 quotaSummary 的 p3 已拼过「· 毕业季标题」，这里若再单独渲染标题，
           同一串活动名会连续出现两次（7.补.81 实拍）。公告文案仍独立一行。 -->
      <text class="v2-listing__hint">{{ quotaSummary }}</text>
      <text v-if="policy.quota.graduationSeasonActive && policy.quota.graduationAnnouncement" class="v2-listing__hint">{{ policy.quota.graduationAnnouncement }}</text>
    </view>
    <view v-else class="v2-listing__notice">
      <text class="v2-listing__hint">{{ t('mini.tpl.verifying-student-status-and-listing-quota') }}</text>
    </view>
    </template>

    <view v-if="!editing || editState === 'ready'" class="v2-listing__panel">
      <!-- 图片（闲鱼式发布流：先图后文，第一张即封面；Threads/IG 缩略图网格口径） -->
      <view class="v2-listing__section-head">
        <text class="v2-listing__label">{{ t('mini.tpl.images') }}</text>
        <text class="v2-listing__counter">{{ imageTiles.length }}/{{ IMAGE_MAX_COUNT }}</text>
      </view>
      <view class="v2-listing__media">
        <view v-for="(tile, index) in imageTiles" :key="tile.key" class="v2-listing__media-item">
          <FeigeImage v-if="tile.path" class="v2-listing__media-thumb" :src="tile.path" mode="aspectFill" />
          <view v-else class="v2-listing__media-thumb v2-listing__media-thumb--placeholder">
            <text>{{ t('mini.tpl.uploaded') }}</text>
          </view>
          <view v-if="index === 0" class="v2-listing__media-cover">{{ t('mini.tpl.cover') }}</view>
          <view v-if="tile.status === 'uploading'" class="v2-listing__media-mask">
            <view class="feige-spinner v2-listing__media-spinner" />
          </view>
          <view v-else-if="tile.status === 'failed'" class="v2-listing__media-mask" @tap="retryOne(index)">
            <text>{{ t('mini.tpl.failed-retry') }}</text>
          </view>
          <view class="v2-listing__media-remove feige-press" @tap="removeImage(index)"><text>×</text></view>
        </view>
        <view
          v-if="imageTiles.length < IMAGE_MAX_COUNT"
          class="v2-listing__media-item v2-listing__media-add"
          @tap="pickFromAlbum"
        >
          <text class="v2-listing__media-plus">＋</text>
          <text class="v2-listing__media-add-label">{{ t('mini.tpl.album') }}</text>
        </view>
        <!-- 拍照与相册并列成同一形制的虚线方块：原先它是网格下方一行孤立的小字链，
             看着像散落的标签，也没能传达"这里可以点" -->
        <view
          v-if="imageTiles.length < IMAGE_MAX_COUNT"
          class="v2-listing__media-item v2-listing__media-add"
          @tap="pickAndUploadImages"
        >
          <text class="v2-listing__media-add-label">{{ t('mini.tpl.camera') }}</text>
        </view>
      </view>
      <view class="v2-listing__media-actions">
        <text v-if="hasFailedImage" class="v2-listing__link v2-listing__link--warn" @tap="retryFailedUploads">{{ t('mini.tpl.retry-all-failed-images') }}</text>
      </view>
      <text v-if="imageError" class="v2-listing__error">{{ imageError }}</text>
      <text class="v2-listing__hint">{{ t('mini.tpl.the-first-image-is-the-list-cover-show-the-whole') }}</text>

      <view class="v2-listing__section-head">
        <text class="v2-listing__label">{{ t('mini.tpl.title') }}</text>
        <text class="v2-listing__counter">{{ title.length }}/80</text>
      </view>
      <view class="v2-listing__field">
        <input v-model="title" class="v2-listing__input" :placeholder="t('mini.tpl.e-g-like-new-mountain-bike-campus-pickup')" maxlength="80" />
        <text v-if="title.length === 0" class="v2-listing__input-hint">{{ t('mini.tpl.e-g-like-new-mountain-bike-campus-pickup') }}</text>
      </view>
      <text v-if="fieldErrors.title" class="v2-listing__error">{{ fieldErrors.title }}</text>

      <view class="v2-listing__section-head">
        <text class="v2-listing__label">{{ t('mini.tpl.description') }}</text>
        <text class="v2-listing__counter">{{ description.length }}/2000</text>
      </view>
      <view class="v2-listing__field-area">
        <textarea v-model="description" class="v2-listing__textarea" placeholder="" maxlength="2000" />
        <text
          v-if="description.length === 0"
          class="v2-listing__area-hint"
        >{{ t('mini.tpl.where-bought-how-long-used-why-selling-etc') }}</text>
      </view>
      <text v-if="fieldErrors.description" class="v2-listing__error">{{ fieldErrors.description }}</text>

      <view class="v2-listing__section-head">
        <text class="v2-listing__label">{{ t('mini.tpl.price') }}</text>
      </view>
      <view class="v2-listing__price-row">
        <text class="v2-listing__price-symbol">¥</text>
        <!-- 占位只有自绘层可见：Taro H5 未聚焦时不渲染原生 placeholder，但聚焦后会再画一遍，
             两层同一句"0.00"错开 20 多像素叠在一起，屏幕上就成了「¥ CCOOO」。 -->
        <view class="v2-listing__price-field">
          <input :value="priceYuan" class="v2-listing__price-input" type="digit" placeholder="0.00" @input="onPriceInput" />
          <text v-if="!priceYuan" class="v2-listing__price-hint">0.00</text>
        </view>
      </view>
      <text v-if="fieldErrors.priceYuan" class="v2-listing__error">{{ fieldErrors.priceYuan }}</text>
      <text class="v2-listing__hint">{{ t('mini.tpl.converted-to-integer-minor-units-cents-on-submit') }}</text>

      <view class="v2-listing__section-head">
        <text class="v2-listing__label">{{ t('mini.secondhandV2.originalPriceLabel') }}</text>
      </view>
      <view class="v2-listing__price-row">
        <text class="v2-listing__price-symbol">¥</text>
        <view class="v2-listing__price-field">
          <input v-model="originalPriceYuan" class="v2-listing__price-input" type="digit" :placeholder="t('mini.secondhandV2.originalPricePlaceholder')" />
          <text v-if="!originalPriceYuan" class="v2-listing__price-hint">{{ t('mini.secondhandV2.originalPricePlaceholder') }}</text>
        </view>
      </view>
      <text v-if="fieldErrors.originalPriceYuan" class="v2-listing__error">{{ fieldErrors.originalPriceYuan }}</text>
      <text class="v2-listing__hint">{{ t('mini.secondhandV2.originalPriceHint') }}</text>

      <view class="v2-listing__section-head">
        <text class="v2-listing__label">{{ t('mini.tpl.category-optional') }}</text>
      </view>
      <view class="v2-listing__chips">
        <text
          v-for="preset in (dynamicCategories.length ? dynamicCategories : CATEGORY_PRESETS)"
          :key="preset"
          class="v2-listing__chip"
          :class="{ 'v2-listing__chip--on': category === preset }"
          @tap="category = category === preset ? '' : preset"
        >{{ preset }}</text>
      </view>
      <input v-model="category" class="v2-listing__input" :placeholder="t('mini.tpl.or-enter-a-custom-category-up-to-32-chars')" maxlength="32" />

      <view class="v2-listing__section-head">
        <text class="v2-listing__label">{{ t('mini.tpl.trade-location-optional') }}</text>
      </view>
      <view class="v2-listing__addr-row">
        <input v-model="tradeLocation" class="v2-listing__input v2-listing__input--flex" :placeholder="t('mini.tpl.e-g-east-campus-teaching-building-1-lobby')" maxlength="120" />
        <text class="v2-listing__link" @tap="addressPickerVisible = true">{{ t('mini.common.addressBook') }}</text>
      </view>
      <text class="v2-listing__hint">{{ t('mini.tpl.shown-to-buyers-as-an-in-person-trade-reference-') }}</text>

      <view class="v2-listing__section-head">
        <text class="v2-listing__label">{{ t('mini.tpl.condition') }}</text>
      </view>
      <view class="v2-listing__chips">
        <text
          v-for="option in (dynamicConditions.length ? dynamicConditions : CONDITION_OPTIONS)"
          :key="option.value"
          class="v2-listing__chip"
          :class="{ 'v2-listing__chip--on': conditionLevel === option.value }"
          @tap="conditionLevel = option.value as ListingCreateInput['conditionLevel']"
        >{{ option.label }}</text>
      </view>

      <view class="v2-listing__section-head">
        <text class="v2-listing__label">{{ t('mini.secondhandV2.tradeModeLabel') }}</text>
      </view>
      <view class="v2-listing__chips">
        <text
          v-for="option in TRADE_MODE_OPTIONS"
          :key="option.value"
          class="v2-listing__chip"
          :class="{ 'v2-listing__chip--on': tradeMode === option.value }"
          @tap="tradeMode = option.value"
        >{{ option.label }}</text>
      </view>

      <!-- 二手闲置叫跑腿（V164/V166）：后台配价，这里只显示"智能估算运费"并让卖家选谁承担 -->
      <view v-if="errandPricing?.enabled" class="v2-listing__section-head">
        <text class="v2-listing__label">{{ t('mini.secondhandV2.errandFeeTitle') }}</text>
      </view>
      <view v-if="errandPricing?.enabled" class="v2-listing__price-row">
        <input
          v-model="weightInput"
          class="v2-listing__price-input"
          type="number"
          :placeholder="t('mini.secondhandV2.errandWeightPlaceholder')"
        />
        <text class="v2-listing__price-symbol">{{ t('mini.secondhandV2.errandWeightUnit') }}</text>
      </view>
      <text v-if="errandPricing?.enabled" class="v2-listing__hint">{{ errandEstimateText }}</text>
      <view v-if="errandPricing?.enabled" class="v2-listing__chips">
        <text
          v-for="option in ERRAND_BEARER_OPTIONS"
          :key="option.value"
          class="v2-listing__chip"
          :class="{ 'v2-listing__chip--on': feeBearer === option.value }"
          @tap="feeBearer = option.value"
        >{{ option.label }}</text>
      </view>
      <text v-if="errandPricing?.enabled" class="v2-listing__hint">{{ t('mini.secondhandV2.errandFeeBearerHint') }}</text>

      <view class="v2-listing__section-head">
        <text class="v2-listing__label">{{ t('mini.tpl.contact-info') }}</text>
      </view>
      <view class="v2-listing__chips">
        <text
          v-for="option in CONTACT_OPTIONS"
          :key="option.value"
          class="v2-listing__chip"
          :class="{ 'v2-listing__chip--on': contactPolicy === option.value }"
          @tap="contactPolicy = option.value"
        >{{ option.label }}</text>
      </view>
      <text class="v2-listing__hint">{{ contactPolicy === 'DM_ONLY' ? t('mini.tpl.only-direct-messages-other-contact-info-is-hidde') : t('mini.tpl.direct-messages-or-in-person-inspection-are-allo') }}</text>

      <view class="v2-listing__section-head">
        <text class="v2-listing__label">{{ t('mini.publish.anonymousLabel') }}</text>
      </view>
      <view class="v2-listing__chips">
        <text
          class="v2-listing__chip"
          :class="{ 'v2-listing__chip--on': anonymous }"
          @tap="anonymous = !anonymous"
        >{{ anonymous ? t('mini.tpl.anonymous-stable-alias-shown') : t('mini.tpl.real-name-nickname-shown') }}</text>
      </view>
      <text class="v2-listing__hint">{{ t('mini.tpl.anonymous-only-hides-the-displayed-identity-trad') }}</text>
    </view>

    <!-- 服务端错误：保留表单内容，就地逐条展示，不跳全屏错误页 -->
    <view v-if="serverErrorLines.length" class="v2-listing__server-errors">
      <text v-for="line in serverErrorLines" :key="line" class="v2-listing__error">{{ line }}</text>
    </view>
    <!-- ══════ 业务芯 end ══════ -->

    <!-- ══════ 底部壳（低代码可配区） start ══════ -->
    <!-- Threads 式底部固定创作栏：右侧胶囊 CTA，必填缺失/上传中/编辑未就绪即置灰 -->
    <view class="v2-listing__bottombar" :class="{ 'v2-listing__bottombar--h5nav': h5Runtime }">
      <button class="v2-listing__submit" :disabled="submitDisabled" @tap="submit">
        {{ submitting ? (editing ? t('mini.common.saving') : t('mini.common.publishing')) : (editing ? t('mini.tpl.save-changes') : t('mini.tpl.publish')) }}
      </button>
    </view>
    <!-- ══════ 底部壳 end ══════ -->

    <FeigeAddressPicker :visible="addressPickerVisible" @close="addressPickerVisible = false" @select="onAddressPicked" />
  </view>
</template>

<script setup lang="ts">
import { useFontScale } from '../../shared/theme'
import { useMiniI18n } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'

/**
 * V2 平行实现：发布二手商品（POST /api/v2/secondhand/listings）。
 * 契约约束（SecondhandListingCreateRequest）：
 *  - title/description/conditionLevel/priceAmountMinor/currency/contactPolicy 为必填骨架，
 *    category 与 mediaIds 可选；图片走 /media 三步直传（purpose=CONTENT_IMAGE）拿真实 mediaId；
 *  - 价格输入用元字符串，提交前整数化成 minor（分）：全程字符串解析 + 整数运算，不让浮点参与金额；
 *  - 发布成功返回 201 的商品并退回上一页；服务端校验失败（400 VALIDATION_FAILED）逐条如实展示。
 * 体验与内容发布页（/v2/pages/publish）对齐：Threads 顶栏 + 固定底栏胶囊 CTA、图片逐张带状态
 * （上传中转圈 / 成功缩略图 / 失败点按重试）、最多 2 路并发上传、校验错误就地红字不弹 toast。
 */
import { computed, onMounted, ref, watch } from 'vue'
import Taro from '@tarojs/taro'
import { feigeToast } from '../../shared/toast'
import { V2ApiError } from '../../services/api/client'
import { uploadMediaFile } from '../../services/api/media'
import { getMediaDownloadUrl } from '../../services/api/content'
import { createListing, getListing, getPublishPolicy, getSecondhandErrandFee, updateListing, listPublicCategories, listPublicConditions } from '../../services/api/trade'
import type { SecondhandListing, SecondhandPublishPolicy } from '../../services/api/trade'
import type { components } from '@api-schema'
import { errorTextOf } from '../../pages/shared/page-utils'
import FeigeAddressPicker from '../../pages/shared/FeigeAddressPicker.vue'
import FeigeTopbar from '../../pages/shared/FeigeTopbar.vue'
import FeigeImage from '../../pages/shared/FeigeImage.vue'
import { readListingPublishDraft, type ListingPublishDraft } from './index.utils'

// weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（H5 由 theme.ts 写 documentElement）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { t } = useMiniI18n()
usePageTitle('mini.page.listingPublish')
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()
/* H5 端全局底栏（61PX）避让标记：weapp 无全局底栏不启用 */
const h5Runtime = process.env.TARO_ENV === 'h5'

type ListingCreateInput = components['schemas']['SecondhandListingCreateRequest']

const IMAGE_MAX_COUNT = 9
const DRAFT_STORAGE_KEY = 'v2:secondhand:listing-publish:draft'
/** 图片并发上传上限：与内容发布页一致，固定 2 路 worker，既不打满上行又比串行快近一倍。 */
const MAX_CONCURRENT_UPLOADS = 2
/** 契约 CurrencyCode 是开放 string，业务现役只有人民币计价。 */
const CURRENCY_CNY = 'CNY'

/** 分类快捷预设：点选即填入 category 自由文本（契约仍是 32 字字符串，不发明枚举能力），可再手改。 */
const CATEGORY_PRESETS = ['教材教辅', '数码电子', '生活用品', '美妆个护', '服饰鞋包', '运动户外', '乐器', '其他'] as const

const CONDITION_OPTIONS = [
  { value: 'NEW', get label() { return t('mini.enums.data.brand-new') } },
  { value: 'LIKE_NEW', get label() { return t('mini.enums.data.like-new') } },
  { value: 'GOOD', get label() { return t('mini.enums.data.minor-wear') } },
  { value: 'FAIR', get label() { return t('mini.enums.data.visible-wear') } },
  { value: 'BROKEN', get label() { return t('mini.enums.data.needs-repair') } },
] as const

const CONTACT_OPTIONS = [
  { value: 'DM_ONLY', label: t('mini.tpl.dm-only') },
  { value: 'DM_OR_VERIFY', label: t('mini.tpl.in-person-inspection-allowed') },
] as const

const title = ref('')
const description = ref('')
const conditionLevel = ref<ListingCreateInput['conditionLevel']>('GOOD')
const priceYuan = ref('')
// P2-3 原价/划线价（选填，元字符串；填写时必须严格高于售价）
const originalPriceYuan = ref('')
const category = ref('')
const tradeLocation = ref('')
const contactPolicy = ref<ListingCreateInput['contactPolicy']>('DM_ONLY')
// P2-8 交易方式：F2F=面交 / EXPRESS=快递运费自理 / EXPRESS_PAID=包邮
type TradeMode = 'F2F' | 'EXPRESS' | 'EXPRESS_PAID'
const tradeMode = ref<TradeMode>('F2F')

const TRADE_MODE_OPTIONS = [
  { value: 'F2F', get label() { return t('mini.secondhandV2.tradeModeMeetup') } },
  { value: 'EXPRESS', get label() { return t('mini.secondhandV2.tradeModeShippingBuyer') } },
  { value: 'EXPRESS_PAID', get label() { return t('mini.secondhandV2.tradeModeFreeShipping') } },
] as const

// ---- 二手闲置叫跑腿（V164/V166）：价格全由后台价目表决定，页面只做估算展示 + 谁承担的选择 ----
type ErrandFeeBearer = 'SELLER' | 'BUYER'
type ErrandPricing = {
  enabled: boolean
  priceable: boolean
  feeMinor?: number | null
  tierNo?: number | null
  tierMaxWeightGrams?: number | null
  defaultedWeight: boolean
  overHeaviest: boolean
  heaviestGrams: number
  defaultFeeBearer?: string
}
const weightInput = ref('')
const feeBearer = ref<ErrandFeeBearer>('SELLER')
const errandPricing = ref<ErrandPricing | null>(null)

const ERRAND_BEARER_OPTIONS = [
  { value: 'SELLER', get label() { return t('mini.secondhandV2.errandFeeBearerSeller') } },
  { value: 'BUYER', get label() { return t('mini.secondhandV2.errandFeeBearerBuyer') } },
] as const

/** 估算运费文案：能报价就给"约 ¥X（重量 · 第N档）"；超重/未开启如实说清楚，不假装有价。 */
const errandEstimateText = computed(() => {
  const pricing = errandPricing.value
  if (!pricing || !pricing.enabled) return ''
  if (!pricing.priceable || pricing.feeMinor === null || pricing.feeMinor === undefined) {
    return pricing.overHeaviest
      ? t('mini.secondhandV2.errandFeeOverweight').replace('{kg}', String(pricing.heaviestGrams / 1000))
      : t('mini.secondhandV2.errandFeeDisabled')
  }
  const yuan = (pricing.feeMinor / 100).toFixed(2)
  const grams = pricing.defaultedWeight ? 3000 : Number(weightInput.value || 0)
  return t('mini.secondhandV2.errandFeeEstimate')
    .replace('{fee}', `¥${yuan}`)
    .replace('{kg}', (grams / 1000).toFixed(grams % 1000 === 0 ? 0 : 1))
    + (pricing.tierNo ? ` · #${pricing.tierNo}` : '')
})

async function loadErrandPricing(weightGrams?: number): Promise<void> {
  try {
    const view = await getSecondhandErrandFee(weightGrams)
    errandPricing.value = view as ErrandPricing
    // 只在卖家还没改过选择时回填后台默认，避免重算价格把用户的选择悄悄重置
    if (!bearerTouched.value && (view.defaultFeeBearer === 'BUYER' || view.defaultFeeBearer === 'SELLER')) {
      feeBearer.value = view.defaultFeeBearer
    }
  } catch {
    // 估算拿不到就整块不显示：宁可不展示，也不编一个价格出来
    errandPricing.value = null
  }
}

const bearerTouched = ref(false)
watch(feeBearer, () => { bearerTouched.value = true })

let errandEstimateTimer: ReturnType<typeof setTimeout> | undefined
watch(weightInput, (raw) => {
  if (errandEstimateTimer) clearTimeout(errandEstimateTimer)
  const grams = Number(raw)
  errandEstimateTimer = setTimeout(() => {
    void loadErrandPricing(Number.isFinite(grams) && grams > 0 ? Math.round(grams) : undefined)
  }, 250)
})

// P2-5 动态类目/成色：从公开目录拉取（enabled=1），失败降级本地枚举
const dynamicCategories = ref<string[]>([])
const dynamicConditions = ref<Array<{ value: string; label: string }>>([])

async function loadCatalog(): Promise<void> {
  try {
    const [cats, conds] = await Promise.all([listPublicCategories(), listPublicConditions()])
    dynamicCategories.value = (cats.items ?? []).map((item) => item.name).filter((name) => name)
    dynamicConditions.value = (conds.items ?? []).map((item) => ({ value: item.code, label: item.name }))
  } catch {
    // 目录拉取失败：保持空数组，模板回落到 CATEGORY_PRESETS / CONDITION_OPTIONS
  }
}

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
      editError.value = t('mini.tpl.only-on-sale-items-can-be-edited-current-status') + listing.state + '）'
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
    // P2-3/P2-8：原价划线价与交易方式同样回显当前选择，避免 PATCH 静默降回默认
    originalPriceYuan.value = listing.originalPriceMinor ? minorToYuanInput(listing.originalPriceMinor) : ''
    tradeMode.value = (listing.tradeMode ?? 'F2F') as TradeMode
    anonymous.value = Boolean(listing.anonymous)
    const ids = listing.mediaIds ?? []
    imageMediaIds.value = [...ids]
    imagePaths.value = ids.map(() => '')
    // 编辑态图片全部已有服务端 mediaId：不进上传/失败态
    imageFailedFlags.value = ids.map(() => false)
    editState.value = 'ready'
    // 封面回显：逐张取短时效直链；失败的留空占位（tile 走"已上传"占位），不阻塞编辑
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
    editError.value = errorTextOf(cause, t('mini.tpl.item-load-failed'))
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
        policyGateTitle.value = t('mini.tpl.student-verification-required')
        policyGateHint.value = t('mini.tpl.secondhand-trading-is-limited-to-verified-studen')
      } else if (result.reasonCode === 'MEMBERSHIP_REQUIRED') {
        policyGateTitle.value = t('mini.tpl.free-online-quota-used-up')
        policyGateHint.value = t('mini.tpl.p1-online-quota-p2-membership-offers-a-higher-qu', { p1: (result.quota.onlineCount), p2: (result.quota.effectiveQuota) })
      } else {
        policyGateTitle.value = t('mini.tpl.listing-quota-used-up')
        policyGateHint.value = t('mini.tpl.p1-online-quota-p2-unlist-or-sell-some-items-fir', { p1: (result.quota.onlineCount), p2: (result.quota.effectiveQuota) })
      }
    } else {
      policyGateTitle.value = ''
      policyGateHint.value = ''
      quotaSummary.value = result.quota.unlimited
        ? t('mini.tpl.quota-unlimited', { p1: result.quota.onlineCount, p2: result.quota.graduationSeasonActive ? ` · ${result.quota.graduationTitle ?? t('mini.tpl.graduation-season')}` : '' })
        : t('mini.tpl.quota-limited', { p1: result.quota.onlineCount, p2: result.quota.effectiveQuota, p3: result.quota.graduationSeasonActive ? ` · ${result.quota.graduationTitle ?? t('mini.tpl.graduation-season')}` : '' })
    }
  } catch (cause) {
    // 配置读取失败服务端 fail-closed，这里如实给出失败态，不放行发布
    policy.value = null
    policyError.value = errorTextOf(cause, t('mini.tpl.failed-to-load-publishing-eligibility-retry'))
  }
}

function goVerification(): void {
  // navigateTo 在部分宿主/测试环境可能不可用（返回 undefined）：统一包一层 Promise 再 catch
  void Promise.resolve(Taro.navigateTo?.({ url: '/v2/pages/auth/index' })).catch(() => undefined)
}

function goMembership(): void {
  void Promise.resolve(Taro.navigateTo?.({ url: '/v2/pages-trade/membership/index' })).catch(() => undefined)
}

/** 顶栏"取消"：直接退出编辑器（表单已防抖落草稿，下次进入可恢复）。
 *  H5 优先交给外壳的 routeStack（`__feigeBack`），栈空兜底回广场——否则 hash 直跳进来点了没反应。 */
function cancelCompose(): void {
  if (process.env.TARO_ENV === 'h5') {
    const shellBack = (globalThis as { __feigeBack?: () => void }).__feigeBack
    if (typeof shellBack === 'function') {
      shellBack()
      return
    }
  }
  void Promise.resolve(Taro.navigateBack()).catch(() => {
    void Promise.resolve(Taro.switchTab({ url: '/v2/pages/feed/index' })).catch(() => undefined)
  })
}

// ---- 图片（逐张直传，最多 2 路并发；状态：uploading / done / failed）----
const imagePaths = ref<string[]>([])
const imageMediaIds = ref<string[]>([])
/** 与 imagePaths/imageMediaIds 平行：仅标记"已尝试但失败"的待传项，done 项恒为 false。 */
const imageFailedFlags = ref<boolean[]>([])
const imageError = ref('')

/** 派生每格展示状态：有 mediaId 即 done，否则按失败标记分 failed / uploading。 */
const imageTiles = computed<Array<{ key: string; path: string; status: 'uploading' | 'done' | 'failed' }>>(() =>
  imagePaths.value.map((path, index) => ({
    key: `tile-${index}-${imageMediaIds.value[index] || path || index}`,
    path,
    status: imageMediaIds.value[index] ? 'done' : (imageFailedFlags.value[index] ? 'failed' : 'uploading'),
  })),
)
/** 仍在上传中的图片：提交按钮据此置灰，上传中不允许提交。 */
const imageUploading = computed(() => imageTiles.value.some((tile) => tile.status === 'uploading'))
const hasFailedImage = computed(() => imageTiles.value.some((tile) => tile.status === 'failed'))

const draftFields = (): ListingPublishDraft => ({
  title: title.value, description: description.value, conditionLevel: conditionLevel.value,
  priceYuan: priceYuan.value, originalPriceYuan: originalPriceYuan.value, category: category.value,
  contactPolicy: contactPolicy.value, tradeMode: tradeMode.value,
  anonymous: anonymous.value, tradeLocation: tradeLocation.value,
  // P2 修复（2026-11-07）：本地临时路径不落盘——重启后临时文件已失效，恢复出来是裂图。
  // 只落 mediaIds（服务端事实）；未传完的项与 publish 页同口径：从空开始重新选图。
  imagePaths: [],
  imageMediaIds: imageMediaIds.value,
})

function restoreDraft(): boolean {
  const draft = readListingPublishDraft(Taro.getStorageSync?.(DRAFT_STORAGE_KEY))
  if (!draft) return false
  title.value = draft.title
  description.value = draft.description
  conditionLevel.value = draft.conditionLevel
  priceYuan.value = draft.priceYuan
  originalPriceYuan.value = draft.originalPriceYuan
  category.value = draft.category
  contactPolicy.value = draft.contactPolicy
  tradeMode.value = draft.tradeMode
  anonymous.value = draft.anonymous
  tradeLocation.value = draft.tradeLocation
  // P2 修复（2026-11-07）：本地路径不还原；已传完（有 mediaId）的项以占位+done 态还原
  imagePaths.value = draft.imageMediaIds.map(() => '')
  imageMediaIds.value = draft.imageMediaIds
  // 草稿里 mediaId 为空的是"未传完"的项：本次会话临时路径多半已失效，按失败态渲染（可点按重试），
  // 而不是挂一个永不结束的上传圈
  imageFailedFlags.value = imageMediaIds.value.map((id) => !id)
  return true
}

// 草稿写入防抖：原来每个字符都同步写一次 storage，输入长文案时频繁 IO。
// 300ms 内连续改动合并为最后一次落盘；卸载/提交时由调用方直接写盘保证不丢。
let draftSaveTimer: ReturnType<typeof setTimeout> | undefined
watch([title, description, conditionLevel, priceYuan, originalPriceYuan, category, contactPolicy, tradeMode, anonymous, tradeLocation, imagePaths, imageMediaIds], () => {
  // 编辑模式不落草稿：商品事实以服务端为真源，本地草稿只服务"新发布"场景
  if (published.value || editing.value) return
  if (draftSaveTimer) clearTimeout(draftSaveTimer)
  draftSaveTimer = setTimeout(() => {
    Taro.setStorageSync?.(DRAFT_STORAGE_KEY, draftFields())
  }, 300)
}, { deep: true })
onMounted(() => {
  void loadCatalog()
  void loadErrandPricing()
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
/** 重量输入（克）：只接受正整数，空/非法一律 null（= 这件商品没填重量，买家看不到预估运费）。 */
function parseWeightGrams(input: string): number | null {
  const trimmed = input.trim()
  if (!/^\d{1,7}$/.test(trimmed)) return null
  const grams = Number(trimmed)
  if (grams <= 0 || grams > 1_000_000) return null
  return grams
}

function parseYuanToMinor(input: string): number | null {
  const trimmed = input.trim()
  if (!/^\d{1,6}(\.\d{1,2})?$/.test(trimmed)) return null
  const [yuanPart, fractionPart = ''] = trimmed.split('.')
  return Number(yuanPart) * 100 + Number(`${fractionPart}00`.slice(0, 2))
}

/**
 * 价格输入就地清洗（只作用于用户键盘输入，不碰程序化赋值）：只留数字与一个小数点，
 * 小数最多 2 位。受控 :value + @input，避免 watch 误把测试/编辑回填的合法样本二次改写。
 */
function onPriceInput(e: unknown): void {
  const value = (e as { detail: { value: string } }).detail.value
  const cleaned = value.replace(/[^\d.]/g, '')
  const match = cleaned.match(/^\d{0,6}(\.\d{0,2})?/)
  priceYuan.value = match ? match[0] : ''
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
  const remaining = IMAGE_MAX_COUNT - imagePaths.value.length
  if (remaining <= 0) return
  Taro.chooseMedia({
    count: remaining,
    mediaType: ['image'],
    sourceType: [source],
    sizeType: ['compressed'],
    success: (result) => { void uploadImages(result.tempFiles.map((file) => file.tempFilePath)) },
    fail: () => { imageError.value = t('mini.common.noImageSelected') },
  })
}

async function uploadImages(filePaths: string[]): Promise<void> {
  if (filePaths.length === 0) return
  const knownPaths = new Set(imagePaths.value)
  const newIndexes: number[] = []
  for (const path of filePaths) {
    if (imagePaths.value.length >= IMAGE_MAX_COUNT) break
    if (!knownPaths.has(path)) {
      knownPaths.add(path)
      imagePaths.value = [...imagePaths.value, path]
      imageMediaIds.value = [...imageMediaIds.value, '']
      imageFailedFlags.value = [...imageFailedFlags.value, false]
      newIndexes.push(imagePaths.value.length - 1)
    }
  }
  if (newIndexes.length > 0) await runUploads(newIndexes)
}

/** 固定 2 路 worker 的小并发上传池：既不打满上行带宽，又比串行快近一倍。 */
async function runUploads(indexes: number[]): Promise<void> {
  if (indexes.length === 0) return
  imageError.value = ''
  let cursor = 0
  const workers = Array.from(
    { length: Math.min(MAX_CONCURRENT_UPLOADS, indexes.length) },
    async () => {
      while (cursor < indexes.length) {
        const index = indexes[cursor]
        cursor += 1
        await uploadOne(index)
      }
    },
  )
  await Promise.all(workers)
}

async function uploadOne(index: number): Promise<void> {
  if (index < 0 || index >= imagePaths.value.length) return
  try {
    const media = await uploadMediaFile({ filePath: imagePaths.value[index], purpose: 'CONTENT_IMAGE' })
    const nextIds = [...imageMediaIds.value]
    nextIds[index] = media.id
    imageMediaIds.value = nextIds
    const nextFlags = [...imageFailedFlags.value]
    nextFlags[index] = false
    imageFailedFlags.value = nextFlags
  } catch (cause) {
    const nextFlags = [...imageFailedFlags.value]
    nextFlags[index] = true
    imageFailedFlags.value = nextFlags
    imageError.value = errorTextOf(cause, t('mini.common.imageUploadFailed'))
  }
}

/** 失败格点按：只重传该张，不动其它已传成功的图。 */
function retryOne(index: number): void {
  if (index < 0 || index >= imagePaths.value.length) return
  if (imageMediaIds.value[index]) return
  void uploadOne(index)
}

async function retryFailedUploads(): Promise<void> {
  const pendingIndexes = imagePaths.value.map((_, index) => index).filter((index) => !imageMediaIds.value[index])
  if (pendingIndexes.length > 0) await runUploads(pendingIndexes)
}

function moveImage(index: number, offset: -1 | 1): void {
  const target = index + offset
  if (index < 0 || index >= imagePaths.value.length) return
  if (target < 0 || target >= imagePaths.value.length || index === target) return
  const paths = [...imagePaths.value]
  const ids = [...imageMediaIds.value]
  const flags = [...imageFailedFlags.value]
  const [movedPath] = paths.splice(index, 1)
  paths.splice(target, 0, movedPath)
  const [movedId] = ids.splice(index, 1)
  ids.splice(target, 0, movedId)
  const [movedFlag] = flags.splice(index, 1)
  flags.splice(target, 0, movedFlag)
  imagePaths.value = paths
  imageMediaIds.value = ids
  imageFailedFlags.value = flags
}

function removeImage(index: number): void {
  if (index < 0 || index >= imagePaths.value.length) return
  imagePaths.value = imagePaths.value.filter((_, itemIndex) => itemIndex !== index)
  imageMediaIds.value = imageMediaIds.value.filter((_, itemIndex) => itemIndex !== index)
  imageFailedFlags.value = imageFailedFlags.value.filter((_, itemIndex) => itemIndex !== index)
}

/** 提交按钮禁用态：必填缺失 / 价格非法 / 仍有图片在传或失败 / 编辑未就绪 / 发布资格未放行。 */
const submitDisabled = computed(() => {
  if (submitting.value) return true
  if (editing.value && editState.value !== 'ready') return true
  if (!title.value.trim() || title.value.trim().length < 2) return true
  if (!description.value.trim()) return true
  const minor = parseYuanToMinor(priceYuan.value)
  if (minor === null || minor <= 0) return true
  if (imageTiles.value.some((tile) => tile.status !== 'done')) return true
  if (!editing.value && (policyError.value || !policy.value || !policy.value.canPublish)) return true
  return false
})

function validate(): boolean {
  const errors: Record<string, string> = {}
  if (!title.value.trim()) errors.title = t('mini.tpl.please-enter-a-title')
  // 契约 title 是 minLength 2：只查非空会让 1 字标题本地放行、到服务端必 400
  else if (title.value.trim().length < 2) errors.title = t('mini.tpl.title-must-be-at-least-2-characters')
  if (!description.value.trim()) errors.description = t('mini.tpl.please-enter-a-description')
  const minor = parseYuanToMinor(priceYuan.value)
  if (minor === null) errors.priceYuan = t('mini.tpl.invalid-price-format-up-to-2-decimals-e-g-12-50')
  else if (minor <= 0) errors.priceYuan = t('mini.tpl.price-must-be-greater-than-0')
  // P2-3 原价选填：填了才校验格式与"严格高于售价"，不填=不划线
  if (originalPriceYuan.value.trim()) {
    const originalMinor = parseYuanToMinor(originalPriceYuan.value)
    if (originalMinor === null) errors.originalPriceYuan = t('mini.tpl.invalid-price-format-up-to-2-decimals-e-g-12-50')
    else if (minor !== null && minor > 0 && originalMinor <= minor) errors.originalPriceYuan = t('mini.secondhandV2.originalPriceMustGreater')
  }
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
      feigeToast(t('mini.tpl.failed-to-load-publishing-eligibility-retry'))
      return
    }
    if (!policy.value.canPublish) {
      feigeToast(policyGateTitle.value || t('mini.tpl.publishing-requirements-not-met'))
      return
    }
  }
  if (imageMediaIds.value.some((id) => !id)) {
    feigeToast(t('mini.tpl.retry-or-remove-failed-images'))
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
        tradeMode: tradeMode.value,
        ...(originalPriceYuan.value.trim()
          ? { originalPriceMinor: parseYuanToMinor(originalPriceYuan.value) ?? 0 }
          : {}),
        ...(tradeLocation.value.trim() ? { tradeLocation: tradeLocation.value.trim() } : {}),
      })
      feigeToast(t('mini.tpl.changes-saved'), { icon: 'success' })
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
      tradeMode: tradeMode.value,
      ...(errandPricing.value?.enabled ? { feeBearer: feeBearer.value } : {}),
      // V169：重量是商品事实，不是"这一次估算的输入"——填了才带，不填就不带（服务端存 0）
      ...(parseWeightGrams(weightInput.value) !== null
        ? { weightGrams: parseWeightGrams(weightInput.value) as number }
        : {}),
      ...(originalPriceYuan.value.trim()
        ? { originalPriceMinor: parseYuanToMinor(originalPriceYuan.value) ?? 0 }
        : {}),
      ...(category.value.trim() ? { category: category.value.trim() } : {}),
      ...(imageMediaIds.value.length > 0 ? { mediaIds: imageMediaIds.value } : {}),
      ...(tradeLocation.value.trim() ? { tradeLocation: tradeLocation.value.trim() } : {}),
    }
    published.value = await createListing(body)
    // 先清掉未触发的防抖写盘，再删草稿：避免 remove 之后被挂起的 300ms 定时器回写一份旧草稿
    if (draftSaveTimer) { clearTimeout(draftSaveTimer); draftSaveTimer = undefined }
    Taro.removeStorageSync?.(DRAFT_STORAGE_KEY)
    // 开启商品审核时发布落的是 REVIEWING——校内列表看不见它，说"已发布"是骗人
    feigeToast(published.value.state === 'REVIEWING' ? t('mini.tpl.submitted-listed-after-approval') : t('mini.tpl.item-published'), { icon: 'success' })
    // 分享/扫码直达时本页可能是栈底：navigateBack 失败兜底回首页，别把用户困在已清空的表单页
    try {
      await Taro.navigateBack?.()
    } catch {
      await Taro.switchTab?.({ url: '/v2/pages/feed/index' })
    }
  } catch (cause) {
    // 发布/保存失败不退页不伪装成功：信封 message + details 字符串逐条展示，表单内容保留
    serverErrorLines.value = collectServerErrorLines(cause, editing.value ? t('mini.tpl.save-failed-try-again-later') : t('mini.tpl.publish-failed-try-again-later'))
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
  imageFailedFlags,
  imageTiles,
  imageUploading,
  hasFailedImage,
  imageError,
  parseYuanToMinor,
  minorToYuanInput,
  CATEGORY_PRESETS,
  pickAndUploadImages,
  pickFromAlbum,
  uploadImages,
  retryFailedUploads,
  retryOne,
  moveImage,
  removeImage,
  restoreDraft,
  validate,
  submit,
  onAddressPicked,
  editListingId,
  editing,
  editState,
  editError,
  editBaseline,
  loadForEdit,
})
</script>

<style lang="scss">
.v2-listing {
  min-height: 100vh;
  background: var(--feige-bg);
  /* 左右边距 28rpx；底部留白 ≥ 固定创作栏高度 + 安全区 */
  padding: 0 28rpx calc(140rpx + env(safe-area-inset-bottom));
  box-sizing: border-box;

  /* 顶栏已换成公共页头 FeigeTopbar，这里只剩右槽的"取消"文字 */
  &__cancel { flex-shrink: 0; font-size: calc(36rpx * var(--feige-font-scale, 1)); font-weight: 400; color: var(--feige-text); }

  /* 表单区块：块间间距 24rpx，无卡片容器，贴近 Threads 平铺流 */
  &__panel { display: flex; flex-direction: column; gap: 24rpx; padding-top: 12rpx; }

  /* 资格/编辑提示条：浅底通栏，不抢表单视觉 */
  &__notice {
    display: flex; flex-direction: column; gap: 10rpx;
    margin-top: 16rpx; padding: 20rpx 24rpx;
    background: var(--feige-surface-muted);
    border-radius: var(--feige-radius-md);
    &--error { border: 2rpx solid var(--feige-danger); }
  }
  &__notice-title { font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__graduation-title { font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-primary); }

  &__section-head {
    display: flex; align-items: baseline; justify-content: space-between; gap: 16rpx;
  }
  &__label { font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text-secondary); }
  &__counter {
    font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary);
    font-variant-numeric: tabular-nums;
  }

  /* 输入区：与全站表单同一口径（84rpx 高、28rpx 内边距、28rpx 字号、field-bg 底、md 圆角） */
  &__input {
    width: 100%; height: 84rpx; padding: 0 28rpx; box-sizing: border-box;
    background: var(--feige-field-bg); border: 0; border-radius: var(--feige-radius-md);
    font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text);
    /* 原生占位透明：可见占位只由 __input-hint / __price-hint 这一层提供，
       避免聚焦后原生 placeholder 与自绘层各画一遍、错位成重影。placeholder 属性仍保留给读屏。 */
    &::placeholder { color: transparent; }
  }
  &__input--flex { flex: 1; min-width: 0; }
  /* 多行框外观画在外层：Taro 的 textarea 本体被全局规则强制透明 */
  &__field { position: relative; }
  &__input-hint {
    position: absolute; left: 28rpx; right: 28rpx; top: 0; bottom: 0;
    display: flex; align-items: center;
    font-size: calc(28rpx * var(--feige-font-scale, 1));
    color: var(--feige-text-placeholder); pointer-events: none;
    overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
  }
  /* 价格占位与输入框同一个盒子里：不再靠 left:70rpx 猜 ¥ 的宽度，字体缩放后也不会错位 */
  &__price-field { position: relative; flex: 1; min-width: 0; display: flex; }
  &__price-hint {
    position: absolute; left: 0; right: 0; top: 0; bottom: 0;
    display: flex; align-items: center;
    font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 400;
    color: var(--feige-text-placeholder); pointer-events: none;
  }
  &__field-area {
    position: relative; width: 100%; box-sizing: border-box; padding: 18rpx 28rpx;
    background: var(--feige-field-bg); border-radius: var(--feige-radius-md);
  }
  &__textarea {
    width: 100%; min-height: 200rpx; padding: 0;
    background: transparent; border: 0;
    font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text); line-height: 1.55; box-sizing: border-box;
    /* Taro 把 textarea 标签改写成外层 taro-textarea-core，内层真正的 <textarea> 要穿透：
       不穿透的话 UA 的拉伸把手会留在右下角，屏幕上就是描述框角落里那个孤零零的小点 */
    .taro-textarea {
      width: 100%; min-height: inherit; padding: 0;
      background: transparent; border: 0; outline: none; resize: none;
      font: inherit; color: var(--feige-text); line-height: inherit;
      &::placeholder { color: transparent; }
    }
  }
  /* H5：textarea 未聚焦时不渲染原生 placeholder，补一层同文案提示 */
  &__area-hint {
    position: absolute; top: 18rpx; left: 28rpx; right: 28rpx;
    font-size: calc(28rpx * var(--feige-font-scale, 1)); line-height: 1.55;
    color: var(--feige-text-placeholder); pointer-events: none;
  }

  /* 价格行：¥ 前缀 + 大数字，整行做成输入框 */
  &__price-row {
    position: relative;
    display: flex; align-items: center; gap: 12rpx;
    height: 96rpx; padding: 0 28rpx; box-sizing: border-box;
    background: var(--feige-field-bg); border-radius: var(--feige-radius-md);
  }
  &__price-symbol { font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__price-input {
    flex: 1; min-width: 0; height: 64rpx;
    background: transparent; border: 0;
    font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text);
    &::placeholder { color: transparent; font-weight: 400; }
  }

  /* 胶囊选择器（分类/成色/联系方式/匿名）：选中主色高亮 */
  &__chips { display: flex; flex-wrap: wrap; gap: 14rpx; }
  &__chip {
    padding: 12rpx 28rpx; border-radius: var(--feige-radius-full);
    background: var(--feige-surface-muted);
    font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary);
    transition: color 120ms ease, background-color 120ms ease;
    &--on { background: var(--feige-primary-soft); color: var(--feige-primary); font-weight: 600; }
  }

  /* 地址行 */
  &__addr-row { display: flex; align-items: center; gap: 14rpx; }

  /* ── 图片缩略图网格（Threads/IG composer 口径）：132rpx 方块 ── */
  &__media { display: flex; flex-wrap: wrap; gap: 14rpx; }
  &__media-item {
    position: relative;
    width: 132rpx; height: 132rpx;
    border-radius: var(--feige-radius-md);
    overflow: hidden;
    background: var(--feige-surface-muted);
  }
  &__media-thumb { width: 100%; height: 100%; display: block; }
  &__media-thumb--placeholder {
    display: flex; align-items: center; justify-content: center;
    font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary);
  }
  &__media-cover {
    position: absolute; left: 0; top: 0;
    padding: 4rpx 14rpx;
    background: rgba(16, 16, 16, 0.62); color: var(--feige-on-cta);
    border-radius: 0 var(--feige-radius-md) 0 0;
    font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600;
  }
  &__media-mask {
    position: absolute; inset: 0;
    background: rgba(0, 0, 0, 0.45);
    display: flex; align-items: center; justify-content: center;
    text { color: var(--feige-on-cta); font-size: calc(24rpx * var(--feige-font-scale, 1)); }
  }
  &__media-spinner {
    width: 40rpx; height: 40rpx;
    border-width: 4rpx;
    border-color: rgba(255, 255, 255, 0.35);
    border-top-color: var(--feige-on-cta);
  }
  &__media-remove {
    position: absolute; top: 4rpx; right: 4rpx;
    width: 40rpx; height: 40rpx; border-radius: 50%;
    background: rgba(0, 0, 0, 0.55);
    display: flex; align-items: center; justify-content: center;
    text { color: var(--feige-on-cta); font-size: 32rpx; line-height: 1; margin-top: -4rpx; } /* a11y:fixed: 删除按钮图标固定 */
  }
  &__media-add {
    display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 6rpx;
    border: 2rpx dashed var(--feige-border-strong); background: var(--feige-surface);
    &:active { transform: scale(0.97); }
  }
  &__media-plus { font-size: calc(48rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); line-height: 1; }
  &__media-add-label { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__media-actions { display: flex; flex-wrap: wrap; gap: 24rpx; }

  /* 文字链接按钮（拍照 / 地址簿 / 重试全部） */
  &__link { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-primary); font-weight: 600; }
  &__link--warn { color: var(--feige-gold); }

  /* 次级小按钮（闸门重试）：浅底胶囊 */
  &__pill-btn {
    align-self: flex-start;
    height: 68rpx; line-height: 68rpx; padding: 0 36rpx;
    background: var(--feige-surface-muted); color: var(--feige-text);
    border: 0; border-radius: var(--feige-radius-full);
    font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600;
    &::after { border: 0; }
  }
  /* 闸门主行动（去认证 / 会员）：CTA 蓝胶囊 */
  &__cta-btn {
    align-self: flex-start;
    height: 68rpx; line-height: 68rpx; padding: 0 44rpx;
    background: var(--feige-cta); color: var(--feige-on-cta);
    border: 0; border-radius: var(--feige-radius-full);
    font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 700;
    &::after { border: 0; }
    &:active { transform: scale(0.97); }
  }

  &__server-errors { display: flex; flex-direction: column; gap: 6rpx; margin-top: 16rpx; }

  /* ── Threads 式底部固定创作栏：右侧全圆角胶囊 CTA ── */
  &__bottombar {
    position: fixed; left: 0; right: 0; bottom: 0; z-index: 20;
    background: var(--feige-bg);
    border-top: 1PX solid var(--feige-border);
    padding: 16rpx 28rpx calc(16rpx + env(safe-area-inset-bottom));
    display: flex;

    /* H5 全局底栏（61PX）避让：整条抬到其上方；weapp 不启用 */
    &--h5nav { bottom: var(--h5-bottomnav-h, 61PX); }
  }
  /* 主 CTA：可用态 CTA 蓝全圆角胶囊；禁用态灰底灰字（Threads composer 口径） */
  &__submit {
    /* 全站主 CTA 口径：底部全宽 88rpx（7.补.68 归位，此前是 Threads 式右侧 76rpx 胶囊） */
    box-sizing: border-box; width: 100%;
    margin: 0; padding: 0; height: 88rpx; line-height: 88rpx;
    background: var(--feige-cta); color: var(--feige-on-cta);
    border: 0; border-radius: var(--feige-radius-full);
    font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700;
    transition: transform 120ms ease;
    &::after { border: 0; }
    &:active { transform: scale(0.97); }
    &[disabled] { opacity: 1; background: var(--feige-surface-muted); color: var(--feige-text-secondary); transform: none; }
  }

  &__hint { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); line-height: 1.5; }
  &__error { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-danger-text); line-height: 1.4; }
}
</style>
