<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-epub">
    <!-- ══════ 顶部壳（低代码可配区） start ══════ -->
    <!-- Threads 顶栏三段式：取消 | 居中标题 | 占位；发布键沉到底栏 -->
    <view class="v2-epub__topbar">
      <text class="v2-epub__cancel" @tap="cancelCompose">{{ t('mini.common.cancel') }}</text>
      <text class="v2-epub__title">{{ t('mini.common.publishErrand') }}</text>
      <view class="v2-epub__topbar-spacer" />
    </view>
    <!-- 预览开关：原生表单 ⇄ 低代码模板预览（预览态只做展示与提交预填，真实下单仍回原生表单） -->
    <view class="v2-epub__mode-switch">
      <text class="v2-epub__mode-label" :class="{ 'is-active': !previewLowcode }" @tap="previewLowcode = false">{{ t('mini.errandPublish.modeNative') }}</text>
      <text class="v2-epub__mode-divider">|</text>
      <text class="v2-epub__mode-label" :class="{ 'is-active': previewLowcode }" @tap="previewLowcode = true">{{ t('mini.errandPublish.modePreview') }}</text>
    </view>
    <!-- ══════ 顶部壳 end ══════ -->

    <!-- ══════ 低代码模板预览（form-submit 提交预填原生表单） start ══════ -->
    <template v-if="previewLowcode">
      <view class="v2-epub__preview">
        <view
          v-for="region in previewRegions"
          :key="region.id"
          class="lowcode-page__region"
          :style="previewRegionStyle(region.layout)"
        >
          <lowcode-node
            v-for="node in region.nodes"
            :key="String(node.id)"
            :node="node"
            :theme="previewTheme"
            :resolve-asset="previewResolveAsset"
            @action="onPreviewAction"
            @form-field="onPreviewFormField"
          />
        </view>
      </view>
    </template>
    <!-- ══════ 低代码模板预览 end ══════ -->

    <template v-if="!previewLowcode">
    <!-- ══════ 业务芯（硬编码） start ══════ -->
    <view class="v2-epub__notice">
      <text class="v2-epub__hint">{{ t('mini.errandPublish.introHint') }}</text>
      <text v-if="campusName" class="v2-epub__hint">{{ t('mini.errandPublish.currentCampus') }}{{ campusName }}</text>
    </view>

    <view class="v2-epub__panel">
      <!-- 路线 -->
      <view class="v2-epub__section-head"><text class="v2-epub__label">{{ t('mini.errandPublish.pickupLabel') }}</text></view>
      <view class="v2-epub__addr-row">
        <input v-model="pickUpPoint" class="v2-epub__input v2-epub__input--addr" :placeholder="t('mini.errandPublish.pickupPlaceholder')" :maxlength="120" />
        <text class="v2-epub__link feige-press" @tap="openAddressPicker('pickup')">{{ t('mini.common.addressBook') }}</text>
      </view>

      <view class="v2-epub__swap feige-press" @tap="swapPoints">
        <view class="v2-epub__swap-icon">⇅</view>
        <text class="v2-epub__swap-text">{{ t('mini.errandPublish.swap') }}</text>
      </view>

      <view class="v2-epub__section-head"><text class="v2-epub__label">{{ t('mini.errandPublish.dropoffLabel') }}</text></view>
      <view class="v2-epub__addr-row">
        <input v-model="deliverToPoint" class="v2-epub__input v2-epub__input--addr" :placeholder="t('mini.errandPublish.dropoffPlaceholder')" :maxlength="120" />
        <text class="v2-epub__link feige-press" @tap="openAddressPicker('dropoff')">{{ t('mini.common.addressBook') }}</text>
      </view>

      <!-- 物品信息 -->
      <view class="v2-epub__section-head"><text class="v2-epub__label">{{ t('mini.errandPublish.itemTypeLabel') }}<i class="v2-epub__req">*</i></text></view>
      <view class="v2-epub__chips">
        <text
          v-for="t in ITEM_TYPES"
          :key="t.value"
          class="v2-epub__chip"
          :class="{ 'v2-epub__chip--active': itemType === t.value }"
          @tap="itemType = t.value"
        >{{ t.label }}</text>
      </view>

      <view class="v2-epub__section-head"><text class="v2-epub__label">{{ t('mini.errandPublish.itemDescLabel') }}</text></view>
      <input v-model="itemDescription" class="v2-epub__input" :placeholder="t('mini.errandPublish.itemDescPlaceholder')" :maxlength="120" />

      <view class="v2-epub__section-head"><text class="v2-epub__label">{{ t('mini.errandPublish.valueLabel') }}</text></view>
      <input v-model="itemValueYuanText" class="v2-epub__input" type="digit" :placeholder="t('mini.errandPublish.valuePlaceholder')" />
      <text class="v2-epub__hint">{{ t('mini.errandPublish.valueHint') }}</text>

      <!-- 送达要求 -->
      <view class="v2-epub__section-head"><text class="v2-epub__label">{{ t('mini.errandPublish.deadlineLabel') }}<i class="v2-epub__req">*</i></text></view>
      <view class="v2-epub__chips">
        <text
          v-for="opt in WINDOW_OPTIONS"
          :key="opt.hours"
          class="v2-epub__chip"
          :class="{ 'v2-epub__chip--active': windowHours === opt.hours }"
          @tap="windowHours = opt.hours"
        >{{ opt.label }}</text>
      </view>
      <text class="v2-epub__hint">
        {{ t('mini.tpl.order-time') }} {{ issuedAtText }}{{ t('mini.tpl.required-delivery-by') }} {{ requiredDeliveryText }} {{ t('mini.tpl.late-delivery-may-be-declined-or-appealed') }}
      </text>

      <view class="v2-epub__section-head"><text class="v2-epub__label">{{ t('mini.errandPublish.distanceLabel') }}</text></view>
      <view class="v2-epub__chips">
        <text
          v-for="opt in DISTANCE_OPTIONS"
          :key="opt.meters"
          class="v2-epub__chip"
          :class="{ 'v2-epub__chip--active': distanceMeters === opt.meters }"
          @tap="distanceMeters = opt.meters"
        >{{ opt.label }}</text>
      </view>
      <text class="v2-epub__hint">{{ t('mini.errandPublish.distanceHint') }}</text>

      <!-- 价格 -->
      <view class="v2-epub__section-head"><text class="v2-epub__label">{{ t('mini.errandPublish.feeLabel') }}<i class="v2-epub__req">*</i></text></view>
      <input v-model="feeYuanText" class="v2-epub__input v2-epub__price-input" type="digit" :placeholder="t('mini.errandPublish.feePlaceholder')" />
      <text class="v2-epub__hint">{{ feeHint }}</text>
      <text class="v2-epub__hint">{{ suggestedFeeText }}</text>
      <text v-if="suggestedEtaText" class="v2-epub__hint">{{ suggestedEtaText }}</text>
    </view>

    <text v-if="submitError" class="v2-epub__error">{{ submitError }}</text>
    <!-- ══════ 业务芯 end ══════ -->

    <!-- ══════ 底部壳（低代码可配区） start ══════ -->
    <!-- Threads 式底部固定创作栏：右侧胶囊 CTA -->
    <view class="v2-epub__bottombar" :class="{ 'v2-epub__bottombar--h5nav': h5Runtime }">
      <button class="v2-epub__submit" :disabled="submitting" @tap="submit">
        {{ submitting ? t('mini.tpl.publishing') : t('mini.tpl.post-errand') }}
      </button>
    </view>
    <!-- ══════ 底部壳 end ══════ -->
    </template>

    <FeigeAddressPicker :visible="addressPickerVisible" @close="addressPickerVisible = false" @select="onAddressPicked" />
  </view>
</template>

<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import Taro from '@tarojs/taro'
import { generateIdempotencyKey, V2ApiError } from '../../services/api/client'
import { createErrandOrder, getErrandCampus, getErrandQuote } from '../../services/api/trade'
import type { AddressBookEntry, ErrandOrder } from '../../services/api/trade'
import { errorTextOf, formatDateTime, formatMoney, formatYuanMinor, parseYuanToMinor } from '../../pages/shared/page-utils'
import { useFontScale } from '../../shared/theme'
import { useMiniI18n } from '../../i18n'
import { requestSubscribe } from '../../shared/subscribe'
import FeigeAddressPicker from '../../pages/shared/FeigeAddressPicker.vue'
import LowcodeNode from '../../lowcode/render/LowcodeNode.vue'
import { resolveThemeTokens } from '../../lowcode/render/theme'
import { regionStyle } from '../../lowcode/render/region-style'
import { createActionRunner } from '../../lowcode/action/action-executor'
import { instantiateTemplate } from '../../../../../../packages/api-contract/src/lowcode/templates'

/**
 * 发布跑腿单（POST /api/v2/errand/orders，契约 201 = UNPAID 待支付）。
 * 下单信息完备性口径（对标美团发单的"物品/价格/送达要求"，只做普通配送）：
 *  - 物品类型必填（契约受控词表），价值声明选填——仅作丢损参考，平台不提供保价；
 *  - 价格声明（悬赏）发单人自主定价，起送价 ¥2 服务端强制（低于 400 VALIDATION_FAILED）；
 *  - "送达要求"= serviceWindowEnd（发单时冻结的绝对时限），页面同时展示发单时间与要求送达时间；
 *  - 履约策略快照/租户/发布者全部服务端裁决：本校未发布履约策略 503 如实呈现；
 *  - 支付渠道接入前订单保持 UNPAID：发布成功后跳订单详情并明示待支付状态。
 */
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { t } = useMiniI18n()
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()
/* H5 端全局底栏（61PX）避让标记：weapp 无全局底栏不启用 */
const h5Runtime = process.env.TARO_ENV === 'h5'

/** 顶栏"取消"：直接退出发单器（表单已防抖落草稿，下次进入可恢复）。 */
function cancelCompose(): void {
  void Promise.resolve(Taro.navigateBack?.()).catch(() => undefined)
}

/** 起送价（与后端 ErrandApplicationService.MIN_FEE_MINOR 同一口径，¥2）。 */
const MIN_FEE_YUAN = 2

/**
 * 跑腿费上限（与后端 ErrandApplicationService.MAX_FEE_MINOR / 契约 feeAmountMinor.maximum 同一口径，¥100000）。
 * 服务端对越界金额回 400 VALIDATION_FAILED；这里先拦只为体验，不替代服务端裁决。
 */
const MAX_FEE_YUAN = 100_000

const ITEM_TYPES = [
  { value: 'CATERING', get label() { return t('mini.enums.data.food-delivery') } },
  { value: 'DOCUMENT', get label() { return t('mini.enums.data.documents') } },
  { value: 'FRESH', get label() { return t('mini.enums.data.fresh-food') } },
  { value: 'CAKE', get label() { return t('mini.enums.data.cake') } },
  { value: 'FLOWER', get label() { return t('mini.enums.data.flowers') } },
  { value: 'DIGITAL', get label() { return t('mini.enums.data.digital') } },
  { value: 'CLOTHING', get label() { return t('mini.enums.data.apparel') } },
  { value: 'EXPRESS', get label() { return t('mini.enums.data.parcel-pickup-2') } },
  { value: 'OTHER', get label() { return t('mini.enums.data.other') } },
] as const

const WINDOW_OPTIONS = [
  { hours: 2, label: t('mini.tpl.within-2-hours') },
  { hours: 4, label: t('mini.tpl.within-4-hours') },
  { hours: 8, label: t('mini.tpl.today') },
  { hours: 24, label: t('mini.tpl.within-24-hours') },
] as const

/**
 * 预估距离档与参考价一一对应（公开透明的简单口径：近距离 ¥3 起，每满 1 公里 +¥1）。
 * 参考价只是发单建议，悬赏金额最终由发单人自主定价；服务端只强制起送价 ¥2。
 */
const DISTANCE_OPTIONS = [
  { meters: 500, label: t('mini.tpl.500-m'), suggestedYuan: 3 },
  { meters: 1000, label: t('mini.tpl.1-km'), suggestedYuan: 4 },
  { meters: 2000, label: t('mini.tpl.2-km'), suggestedYuan: 5 },
  { meters: 5000, label: t('mini.tpl.5-km'), suggestedYuan: 8 },
] as const

/**
 * 校区不再由客户端硬编码（M2-2）：campusId 由服务端按租户派生并经
 * `GET /api/v2/errand/campus` 下发，发单请求省略该字段。本页只读取校区名做展示，
 * 拉取失败就不显示，不编造校区。
 */
const campusName = ref('')

const pickUpPoint = ref('')
const deliverToPoint = ref('')
type ItemTypeValue = (typeof ITEM_TYPES)[number]['value']
const itemType = ref<ItemTypeValue | ''>('')
const itemDescription = ref('')
const itemValueYuanText = ref('')
const windowHours = ref<number>(2)
const distanceMeters = ref<number>(1000)
const feeYuanText = ref('')
const submitting = ref(false)
const submitError = ref('')
/** 同一表单快照的幂等键：超时/失败重试复用，改了表单才换新键（避免"服务端已建单、客户端重试又建一单"）。 */
let pendingOrderKey: string | null = null
let pendingOrderSignature = ''

/**
 * 低代码 form-submit 预填：跑腿模板的提交动作把表单字段收集后带 query 跳到本页，
 * 这里在初始化时把可信参数写入对应输入框（地址/物品/费用），用户可继续编辑再下单。
 * 参数键白名单在 action-executor 的 trade:errand:order-create allowedParams；租户上下文键
 * 双端均被拒绝，此处只按声明键取值，不做任何透传。
 */
/** 由 query 预填的字段：草稿恢复不得覆盖它们（入口承诺的地址/金额优先于旧草稿）。 */
const prefilledFromQuery = new Set<string>()
{
  const params = Taro.useRouter().params ?? {}
  const prefill = (key: string): string => {
    const raw = params[key]
    const value = typeof raw === 'string' ? raw.trim().slice(0, 120) : ''
    if (value) prefilledFromQuery.add(key)
    return value
  }
  const prefillItemType = prefill('itemType')
  if (ITEM_TYPES.some((opt) => opt.value === prefillItemType)) {
    itemType.value = prefillItemType as ItemTypeValue
  }
  pickUpPoint.value = prefill('pickupPoint')
  deliverToPoint.value = prefill('deliverToPoint')
  itemDescription.value = prefill('itemDescription')
  itemValueYuanText.value = prefill('itemValueYuanText')
  feeYuanText.value = prefill('tipYuanText')
}

// ---------- 低代码版预览（顶部开关切换；提交经 form-submit 预填回本页原生表单） ----------

const previewLowcode = ref(false)
const previewSchema = computed(() => instantiateTemplate('errand-publish-v1'))
const previewTheme = computed(() => resolveThemeTokens(previewSchema.value.themeRef))
const previewRegions = computed(() => previewSchema.value.regions)
const previewFormValues = ref<Record<string, string>>({})
const previewRunner = computed(() => createActionRunner(previewSchema.value, {
  navigateTo: (path) => { void Taro.navigateTo({ url: path }) },
  currentPath: () => '/v2/pages-trade/errand-publish/index',
  navigateToLogin: () => { /* 预览态提交目标即本页原生表单，鉴权由原生下单链路负责 */ },
  isAuthenticated: () => true,
  showModal: (title, content) => Taro.showModal({ title, content }).then((r) => r.confirm),
  setClipboard: (text) => { void Taro.setClipboardData({ data: text }) },
  callPhone: (phoneNumber) => { void Taro.makePhoneCall({ phoneNumber }) },
  openExternal: (url) => { void Taro.navigateTo({ url }) },
  sharePage: () => { /* 预览态不触发分享面板 */ },
  track: (eventKey, params) => { void Taro.reportAnalytics(eventKey, params ?? {}) },
  toast: (message) => { void Taro.showToast({ title: message, icon: 'none' }) },
  getFormValues: () => previewFormValues.value,
}))

/** 预览区节点渲染与表单收集：模板节点静态渲染，输入实时写入 previewFormValues。 */
function previewResolveAsset(assetId: string): string {
  return assetId
}
function previewRegionStyle(layout: unknown): Record<string, string> {
  return regionStyle(layout as Parameters<typeof regionStyle>[0])
}
function onPreviewAction(payload: { actionId: string }): void {
  previewRunner.value.run(payload.actionId)
}
function onPreviewFormField(payload: { key: string; value: string }): void {
  if (payload.key) previewFormValues.value = { ...previewFormValues.value, [payload.key]: payload.value }
}

// ---------- 地址簿（对标美团跑腿：取/送两点都可从地址簿带入，支持一键交换） ----------

const addressPickerVisible = ref(false)
const addressPickerSlot = ref<'pickup' | 'dropoff'>('pickup')

function openAddressPicker(slot: 'pickup' | 'dropoff'): void {
  addressPickerSlot.value = slot
  addressPickerVisible.value = true
}

/** 选中地址 → 文本快照写入对应输入框（订单契约只收地点文本，联系人由履约联系方式窗口按需可见）。 */
function onAddressPicked(entry: AddressBookEntry): void {
  const text = entry.doorDetail ? `${entry.pointName} ${entry.doorDetail}` : entry.pointName
  const trimmed = text.slice(0, 120)
  if (addressPickerSlot.value === 'pickup') pickUpPoint.value = trimmed
  else deliverToPoint.value = trimmed
  addressPickerVisible.value = false
}

function swapPoints(): void {
  const pickup = pickUpPoint.value
  pickUpPoint.value = deliverToPoint.value
  deliverToPoint.value = pickup
}

// ---------- 本地草稿（参照二手发布页：字段级存取，发布成功即清；时限/距离不落草稿——它们是"这次下单的当下选择"） ----------

const DRAFT_STORAGE_KEY = 'v2:errand:publish:draft'

type ErrandPublishDraft = {
  pickUpPoint: string
  deliverToPoint: string
  itemType: string
  itemDescription: string
  itemValueYuanText: string
  feeYuanText: string
}

function draftFields(): ErrandPublishDraft {
  return {
    pickUpPoint: pickUpPoint.value,
    deliverToPoint: deliverToPoint.value,
    itemType: itemType.value,
    itemDescription: itemDescription.value,
    itemValueYuanText: itemValueYuanText.value,
    feeYuanText: feeYuanText.value,
  }
}

function restoreDraft(): void {
  let draft: unknown
  try {
    draft = JSON.parse(String(Taro.getStorageSync?.(DRAFT_STORAGE_KEY) ?? '')) as unknown
  } catch {
    return
  }
  if (draft === null || typeof draft !== 'object') return
  const source = draft as Record<string, unknown>
  const text = (key: string): string => (typeof source[key] === 'string' ? (source[key] as string) : '')
  if (!prefilledFromQuery.has('pickupPoint')) pickUpPoint.value = text('pickUpPoint')
  if (!prefilledFromQuery.has('deliverToPoint')) deliverToPoint.value = text('deliverToPoint')
  if (!prefilledFromQuery.has('itemType') && ITEM_TYPES.some((t) => t.value === source.itemType)) {
    itemType.value = source.itemType as ItemTypeValue
  }
  if (!prefilledFromQuery.has('itemDescription')) itemDescription.value = text('itemDescription')
  if (!prefilledFromQuery.has('itemValueYuanText')) itemValueYuanText.value = text('itemValueYuanText')
  if (!prefilledFromQuery.has('tipYuanText')) feeYuanText.value = text('feeYuanText')
}

function clearDraft(): void {
  Taro.removeStorageSync?.(DRAFT_STORAGE_KEY)
}

// P2 修复（2026-11-07）：落盘加 500ms 防抖（此前每键击直写 storage，注释自称"防抖"名不副实）
let draftPersistTimer: ReturnType<typeof setTimeout> | null = null
watch([pickUpPoint, deliverToPoint, itemType, itemDescription, itemValueYuanText, feeYuanText], () => {
  if (draftPersistTimer !== null) clearTimeout(draftPersistTimer)
  draftPersistTimer = setTimeout(() => {
    Taro.setStorageSync?.(DRAFT_STORAGE_KEY, JSON.stringify(draftFields()))
  }, 500)
})

// 发单时刻在进入页面时冻结：展示的"发单时间/要求送达时间"与提交的 serviceWindowStart/End
// 都以这个冻结值为基准——用户停留越久，展示的截止时间不会提前漂移，提交也不会按当下重算。
const issuedAtMs = ref(0)

onMounted(() => {
  issuedAtMs.value = Date.now()
  restoreDraft()
  void refreshSuggestedFee()
  // 校区名是展示事实：拉不到就不显示，发单本身仍由服务端解析 campusId。
  void getErrandCampus()
    .then((campus) => {
      campusName.value = campus.name ?? ''
    })
    .catch(() => {
      campusName.value = ''
    })
})

// ---------- 时间与金额的展示口径 ----------

function windowEndAt(hours: number): Date {
  const base = issuedAtMs.value > 0 ? issuedAtMs.value : Date.now()
  return new Date(base + hours * 3_600_000)
}

const issuedAtText = computed(() =>
  issuedAtMs.value > 0 ? formatDateTime(new Date(issuedAtMs.value).toISOString()) : '')

const requiredDeliveryText = computed(() => formatDateTime(windowEndAt(windowHours.value).toISOString()))

const itemValueMinor = computed<number | null>(() => {
  const text = itemValueYuanText.value.trim()
  if (!text) return null
  // P2 修复（2026-11-07）：此前 Number(yuan)*100 浮点换算，"12.345" 被静默截断成 1234 分；
  // 改为字符串分段整数化（与 parseYuanToMinor 同口径；声明价值允许 0 元，故不用它本身）。
  const matched = /^(0|[1-9]\d*)(?:\.(\d{1,2}))?$/.exec(text)
  if (!matched) return null
  return Number(matched[1]) * 100 + Number((matched[2] ?? '0').padEnd(2, '0'))
})
const feeMinor = computed<number | null>(() => parseYuanToMinor(feeYuanText.value))

const feeHint = computed(() => {
  if (feeMinor.value === null) return t('mini.tpl.amount-must-be-0-minimum-p1-up-to-2-decimals', { p1: (MIN_FEE_YUAN) })
  if (feeMinor.value < MIN_FEE_YUAN * 100) return t('mini.tpl.below-minimum-p1-the-reward-will-not-appear-on-t', { p1: (MIN_FEE_YUAN) })
  if (feeMinor.value > MAX_FEE_YUAN * 100) return t('mini.tpl.amount-exceeds-the-p1-cap-lower-it-before-publis', { p1: (MAX_FEE_YUAN) })
  return t('mini.tpl.estimated-payment-p1-cny-platform-escrow-riders-', { p1: (formatMoney(feeMinor.value)) })
})

// 建议价（V100/P0-3）：优先取服务端配置系数的报价（运营可在配置中心调参、随费用区间夹取）；
// 服务端不可达/未发布策略时回退到前端静态档位参考价——显式降级，绝不阻塞发布主流程。
const suggestedFeeText = ref('')
const suggestedEtaText = ref('')
// 本校价值声明上限（V147）：随报价下发；报价不可达时按缺省 ¥5000 校验（与后端缺省同口径，
// 越界由服务端 400 兜底）。0 = 本校不收价值声明。
const itemValueCeilingMinor = ref(500_000)

async function refreshSuggestedFee(): Promise<void> {
  const fallback = (): string => {
    const option = DISTANCE_OPTIONS.find((item) => item.meters === distanceMeters.value) ?? DISTANCE_OPTIONS[1]
    return t('mini.errandPublish.suggestedFee', { amount: option.suggestedYuan })
  }
  try {
    const quote = await getErrandQuote(distanceMeters.value)
    suggestedFeeText.value = t('mini.errandPublish.suggestedFee',
      // P2 修复（2026-11-07）：浮点除法换算退出金额链路
      { amount: formatYuanMinor(quote.suggestedFeeMinor) })
    suggestedEtaText.value = t('mini.errandPublish.suggestedEta', { minutes: quote.etaMinutes })
    if (quote.itemValueCeilingMinor !== undefined) {
      itemValueCeilingMinor.value = quote.itemValueCeilingMinor
    }
  } catch {
    suggestedFeeText.value = fallback()
    suggestedEtaText.value = ''
  }
}

watch(distanceMeters, () => { void refreshSuggestedFee() })

function validate(): string {
  if (!pickUpPoint.value.trim()) return t('mini.errandPublish.pickupRequired')
  if (!deliverToPoint.value.trim()) return t('mini.errandPublish.dropoffRequired')
  if (!itemType.value) return t('mini.errandPublish.itemTypeRequired')
  if (itemValueYuanText.value.trim() && itemValueMinor.value === null) return t('mini.tpl.declared-value-must-be-a-non-negative-amount')
  // 校级上限（V147，随报价下发）：0 = 本校不收价值声明；报价未到手时按缺省 ¥5000 先拦，服务端同口径兜底
  if (itemValueMinor.value !== null && itemValueCeilingMinor.value === 0) {
    return t('mini.tpl.declared-value-not-accepted')
  }
  if (itemValueMinor.value !== null && itemValueMinor.value > itemValueCeilingMinor.value) {
    return t('mini.tpl.declared-value-cannot-exceed-p1', { p1: String(Math.round(itemValueCeilingMinor.value / 100)) })
  }
  if (feeMinor.value === null) return t('mini.tpl.enter-a-valid-errand-fee-greater-than-0')
  if (feeMinor.value < MIN_FEE_YUAN * 100) return t('mini.tpl.errand-fee-below-minimum-p1', { p1: (MIN_FEE_YUAN) })
  if (feeMinor.value > MAX_FEE_YUAN * 100) return t('mini.tpl.errand-fee-cannot-exceed-p1', { p1: (MAX_FEE_YUAN) })
  return ''
}

async function submit(): Promise<void> {
  if (submitting.value) return
  const invalid = validate()
  if (invalid) {
    submitError.value = invalid
    return
  }
  submitting.value = true
  submitError.value = ''
  // 与展示同基准：serviceWindowStart 也用冻结的发单时刻，不用提交当下重算
  const start = new Date(issuedAtMs.value > 0 ? issuedAtMs.value : Date.now())
  const end = windowEndAt(windowHours.value)
  // 成功到跳转之间有 600ms 窗口：此时若松开提交锁，第二次点击会带着新的幂等键再建一单。
  let created = false
  try {
    const body = {
      pickUpPoint: pickUpPoint.value.trim(),
      deliverToPoint: deliverToPoint.value.trim(),
      // validate() 已确保必选：非空断言与契约词表类型对齐
      itemType: itemType.value as ItemTypeValue,
      ...(itemDescription.value.trim() ? { itemDescription: itemDescription.value.trim() } : {}),
      ...(itemValueMinor.value !== null ? { itemValueMinor: itemValueMinor.value } : {}),
      serviceWindowStart: start.toISOString(),
      serviceWindowEnd: end.toISOString(),
      feeAmountMinor: feeMinor.value as number,
      distanceMeters: distanceMeters.value,
      requiredRiderTier: 1,
      currency: 'CNY' as const,
    }
    const signature = JSON.stringify(body)
    if (!pendingOrderKey || pendingOrderSignature !== signature) {
      pendingOrderKey = generateIdempotencyKey()
      pendingOrderSignature = signature
    }
    const order: ErrandOrder = await createErrandOrder(body, { idempotencyKey: pendingOrderKey })
    pendingOrderKey = null
    pendingOrderSignature = ''
    created = true
    void Taro.showToast({ title: t('mini.common.published'), icon: 'success' })
    clearDraft()
    // 发单成功后静默请求"跑腿订单/接单提醒"订阅授权（骑手接单后通知发布者；拒绝/失败不阻塞）
    void requestSubscribe(['ERRAND_ACCEPTED'])
    // 详情页如实显示 UNPAID 待支付；支付托管接入前不入接单广场
    setTimeout(() => {
      void Taro.redirectTo({ url: `/v2/pages-trade/errand-order/index?id=${order.id}` })
    }, 600)
  } catch (cause) {
    if (cause instanceof V2ApiError && cause.httpStatus === 503) {
      submitError.value = t('mini.tpl.errand-publishing-is-not-enabled-for-this-campus')
    } else if (cause instanceof V2ApiError && cause.code === 'VALIDATION_FAILED') {
      submitError.value = cause.message || t('mini.tpl.validation-failed-check-the-form-and-retry')
    } else if (cause instanceof V2ApiError && cause.httpStatus === 401) {
      submitError.value = t('mini.tpl.session-expired-sign-in-again-before-publishing')
    } else {
      submitError.value = errorTextOf(cause, t('mini.tpl.publish-failed-try-again-later'))
    }
  } finally {
    if (!created) submitting.value = false
  }
}
</script>

<style lang="scss">
.v2-epub {
  min-height: 100vh;
  background: var(--feige-bg);
  /* 左右边距 28rpx；底部留白 ≥ 固定创作栏高度 + 安全区 */
  padding: 0 28rpx calc(140rpx + env(safe-area-inset-bottom));
  box-sizing: border-box;

  /* ── Threads 顶栏三段式：取消 | 居中标题 | 占位 ── */
  &__topbar {
    display: flex; align-items: center; justify-content: space-between; gap: 16rpx;
    padding: 20rpx 0 8rpx;
  }
  &__cancel { flex-shrink: 0; font-size: calc(34rpx * var(--feige-font-scale, 1)); font-weight: 400; color: var(--feige-text); }
  &__title { flex: 1; text-align: center; font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__topbar-spacer { flex-shrink: 0; width: 68rpx; height: 1rpx; }

  /* 预览开关：原生表单 ⇄ 低代码版预览（胶囊分段，切换即时生效） */
  &__mode-switch {
    display: flex; align-items: center; justify-content: center; gap: 20rpx;
    padding: 16rpx 0 4rpx;
  }
  &__mode-label {
    font-size: calc(26rpx * var(--feige-font-scale, 1));
    color: var(--feige-text-tertiary);
    padding: 6rpx 4rpx;
    &.is-active { color: var(--feige-cta); font-weight: 600; }
  }
  &__mode-divider { color: var(--feige-border); }

  /* 低代码模板预览区：与运行时宿主同款平铺流 */
  &__preview { padding-top: 12rpx; }

  /* 说明提示条：浅底通栏，不抢表单视觉 */
  &__notice {
    display: flex; flex-direction: column; gap: 10rpx;
    margin-top: 16rpx; padding: 20rpx 24rpx;
    background: var(--feige-surface-muted);
    border-radius: var(--feige-radius-md);
  }

  /* 表单区块：块间间距 24rpx，无卡片容器，贴近 Threads 平铺流 */
  &__panel { display: flex; flex-direction: column; gap: 24rpx; padding-top: 12rpx; }

  &__section-head {
    display: flex; align-items: baseline; gap: 16rpx;
    margin-top: 8rpx;
  }
  &__label { font-size: calc(25rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text-secondary); }
  &__req { font-style: normal; color: var(--feige-danger); margin-left: 4rpx; }

  /* 透明底、无边框输入：与正文同排版风格（Threads composer 口径） */
  &__input {
    width: 100%; padding: 14rpx 0;
    background: transparent; border: 0;
    font-size: calc(30rpx * var(--feige-font-scale, 1)); box-sizing: border-box; color: var(--feige-text);
    &::placeholder { color: var(--feige-text-tertiary); }
  }
  &__input--addr { flex: 1; min-width: 0; }
  &__price-input {
    padding: 8rpx 0;
    font-size: calc(40rpx * var(--feige-font-scale, 1)); font-weight: 700;
    &::placeholder { font-weight: 400; }
  }

  /* 地址行 */
  &__addr-row { display: flex; align-items: center; gap: 14rpx; }
  &__link { flex-shrink: 0; font-size: calc(25rpx * var(--feige-font-scale, 1)); color: var(--feige-primary); font-weight: 600; }

  /* 交换取/送 */
  &__swap { display: flex; align-items: center; gap: 10rpx; align-self: flex-start; padding: 4rpx 6rpx; }
  &__swap-icon {
    width: 44rpx; height: 44rpx;
    display: flex; align-items: center; justify-content: center;
    background: var(--feige-surface-muted); color: var(--feige-text-secondary);
    border-radius: 50%; font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 700;
  }
  &__swap-text { font-size: calc(22rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }

  /* 胶囊选择器：选中主色高亮，无描边 */
  &__chips { display: flex; flex-wrap: wrap; gap: 14rpx; }
  &__chip {
    padding: 12rpx 28rpx;
    background: var(--feige-surface-muted);
    border-radius: var(--feige-radius-full);
    font-size: calc(25rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary);
    transition: color 120ms ease, background-color 120ms ease;
    &--active { background: var(--feige-primary-soft); color: var(--feige-primary); font-weight: 600; }
  }

  &__hint { font-size: calc(23rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); line-height: 1.5; }
  &__error { display: block; margin-top: 16rpx; font-size: calc(25rpx * var(--feige-font-scale, 1)); color: var(--feige-danger); line-height: 1.5; }

  /* ── Threads 式底部固定创作栏：右侧全圆角胶囊 CTA ── */
  &__bottombar {
    position: fixed; left: 0; right: 0; bottom: 0; z-index: 20;
    background: var(--feige-bg);
    border-top: 1rpx solid var(--feige-border);
    padding: 16rpx 28rpx calc(16rpx + env(safe-area-inset-bottom));
    display: flex; justify-content: flex-end;
    &--h5nav { bottom: 61PX; }
  }
  &__submit {
    margin: 0; padding: 0 56rpx; height: 76rpx; line-height: 76rpx;
    background: var(--feige-cta); color: #ffffff;
    border: 0; border-radius: var(--feige-radius-full);
    font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700;
    transition: transform 120ms ease;
    &::after { border: 0; }
    &:active { transform: scale(0.97); }
    &[disabled] { opacity: 1; background: var(--feige-surface-muted); color: var(--feige-text-tertiary); transform: none; }
  }
}
</style>
