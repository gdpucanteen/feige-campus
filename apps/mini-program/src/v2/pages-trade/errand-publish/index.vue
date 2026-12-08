<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-epub">
    <!-- ══════ 顶部壳（低代码可配区） start ══════ -->
    <!-- 公共页头：H5 全局返回栏对这页退让，否则上下两行标题；发布键沉到底栏，取消放右槽 -->
    <FeigeTopbar :title="t('mini.common.publishErrand')" fallback="/v2/pages/feed/index">
      <template #right>
        <text class="v2-epub__cancel" @tap="cancelCompose">{{ t('mini.common.cancel') }}</text>
      </template>
    </FeigeTopbar>
    <!-- 顶部运营位：跑腿发布页公告 / 计价说明，由后台按 errand-publish-slot 配置；未发布为空。 -->
    <LowcodeShell page-key="errand-publish-slot" />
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
            @navigate="onPreviewNavigate"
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
      <!-- 来源联动（V154）：从二手订单"叫跑腿送"进来时明示来源，避免用户以为是普通发单 -->
      <text v-if="sourceOrderId" class="v2-epub__hint">{{ t('mini.errandPublish.sourceSecondhandHint') }}</text>
      <text v-if="pendingPlacement" class="v2-epub__hint">{{ t('mini.errandPublish.recoveryHint') }}</text>
    </view>

    <view v-if="pendingPlacement" class="v2-epub__panel v2-epub__recovery">
      <text class="v2-epub__label">{{ t('mini.errandPublish.pickupLabel') }}</text>
      <text class="v2-epub__hint">{{ pendingPlacement.body.pickUpPoint }}</text>
      <text class="v2-epub__label">{{ t('mini.errandPublish.dropoffLabel') }}</text>
      <text class="v2-epub__hint">{{ pendingPlacement.body.deliverToPoint }}</text>
      <text class="v2-epub__label">{{ t('mini.errandPublish.feeLabel') }}</text>
      <text class="v2-epub__price-input">{{ formatMoney(pendingPlacement.body.feeAmountMinor, pendingPlacement.body.currency) }}</text>
      <text class="v2-epub__hint">{{ t('mini.errandPublish.deadlineLabel') }} {{ formatDateTime(pendingPlacement.body.serviceWindowEnd) }}</text>
    </view>
    <view v-else class="v2-epub__panel">
      <!-- 路线 -->
      <view class="v2-epub__section-head"><text class="v2-epub__label">{{ t('mini.errandPublish.pickupLabel') }}</text></view>
      <view class="v2-epub__addr-row">
        <input v-model="pickUpPoint" placeholder-class="feige-ph" cursor-spacing="20" class="v2-epub__input v2-epub__input--addr" :placeholder="t('mini.errandPublish.pickupPlaceholder')" :maxlength="120" />
        <text class="v2-epub__link feige-press" @tap="openAddressPicker('pickup')">{{ t('mini.common.addressBook') }}</text>
      </view>

      <view class="v2-epub__swap feige-press" @tap="swapPoints">
        <view class="v2-epub__swap-icon">⇅</view>
        <text class="v2-epub__swap-text">{{ t('mini.errandPublish.swap') }}</text>
      </view>

      <view class="v2-epub__section-head"><text class="v2-epub__label">{{ t('mini.errandPublish.dropoffLabel') }}</text></view>
      <view class="v2-epub__addr-row">
        <input v-model="deliverToPoint" placeholder-class="feige-ph" cursor-spacing="20" class="v2-epub__input v2-epub__input--addr" :placeholder="t('mini.errandPublish.dropoffPlaceholder')" :maxlength="120" />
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
      <input v-model="itemDescription" placeholder-class="feige-ph" cursor-spacing="20" class="v2-epub__input" :placeholder="t('mini.errandPublish.itemDescPlaceholder')" :maxlength="120" />

      <view class="v2-epub__section-head"><text class="v2-epub__label">{{ t('mini.errandPublish.valueLabel') }}</text></view>
      <input v-model="itemValueYuanText" placeholder-class="feige-ph" cursor-spacing="20" class="v2-epub__input" type="digit" :placeholder="t('mini.errandPublish.valuePlaceholder')" />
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
      <!-- 二手来源（V172）：运费不再由卖家自报，一律取后台按重量配好的档位价 -->
      <template v-if="sourceOrderId">
        <text class="v2-epub__price-input v2-epub__price-input--locked">{{ secondhandFeeText }}</text>
        <text v-if="secondhandFeeEstimate && !sourceFeeFrozen" class="v2-epub__hint">{{ estimateTierText }}</text>
        <text v-if="secondhandFeeEstimate" class="v2-epub__hint">
          {{ t(sourceFeeFrozen ? 'mini.errandPublish.sourceFeeFrozenHint' : 'mini.errandPublish.sourceFeeCurrentHint',
            { p1: formatMoney(secondhandFeeEstimate.feeMinor ?? 0) }) }}
        </text>
        <text v-if="secondhandFeeBlocked" class="v2-epub__error">{{ secondhandFeeBlocked }}</text>
        <button v-if="secondhandFeeRemedy" class="v2-epub__remedy v2-epub__fee-remedy" @tap="openRemedy(secondhandFeeRemedy)">{{ secondhandFeeRemedy.label }}</button>
      </template>
      <template v-else>
        <input v-model="feeYuanText" placeholder-class="feige-ph" cursor-spacing="20" class="v2-epub__input v2-epub__price-input" type="digit" :placeholder="t('mini.errandPublish.feePlaceholder')" />
        <text v-if="feeHint" class="v2-epub__hint">{{ feeHint }}</text>
        <text class="v2-epub__hint">{{ suggestedFeeText }}</text>
        <text v-if="suggestedEtaText" class="v2-epub__hint">{{ suggestedEtaText }}</text>
        <text v-if="quoteError && !submitError" class="v2-epub__error">{{ quoteError }}</text>
        <button v-if="quoteRemedy && !submitError" class="v2-epub__remedy v2-epub__quote-remedy" @tap="openRemedy(quoteRemedy)">{{ quoteRemedy.label }}</button>
      </template>
    </view>

    <text v-if="submitError" class="v2-epub__error">{{ submitError }}</text>
    <button v-if="submitRemedy" class="v2-epub__remedy v2-epub__submit-remedy" @tap="openRemedy(submitRemedy)">{{ submitRemedy.label }}</button>
    <!-- ══════ 业务芯 end ══════ -->

    <!-- ══════ 底部壳（低代码可配区） start ══════ -->
    <!-- Threads 式底部固定创作栏：右侧胶囊 CTA -->
    <view class="v2-epub__bottombar" :class="{ 'v2-epub__bottombar--h5nav': h5Runtime }">
      <button class="v2-epub__submit" :disabled="submitting" @tap="submit">
        {{ submitting ? t('mini.tpl.publishing') : pendingPlacement ? t('mini.errandPublish.recoverOrder') : t('mini.tpl.post-errand') }}
      </button>
    </view>
    <!-- ══════ 底部壳 end ══════ -->
    </template>

    <FeigeAddressPicker :visible="addressPickerVisible" @close="addressPickerVisible = false" @select="onAddressPicked" />
  </view>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import LowcodeShell from '../../lowcode/render/LowcodeShell.vue'
import Taro from '@tarojs/taro'
import { feigeToast } from '../../shared/toast'
import { copyTextWithToast } from '../../shared/clipboard'
import { currentIdentityGeneration, onTokensLifecycle, V2ApiError } from '../../services/api/client'
import { errandComposeScope, type PlacementAttempt } from './draft'
import { createErrandOrder, getErrandCampus, getErrandQuote, getListing, getSecondhandErrandFee,
  getSecondhandOrder } from '../../services/api/trade'
import type { AddressBookEntry, ErrandOrder, ErrandQuoteView, SecondhandErrandFeeEstimate,
  SecondhandOrder } from '../../services/api/trade'
import { errorTextOf, formatDateTime, formatMoney, formatYuanMinor, parseYuanToMinor, schoolActionRemedy } from '../../pages/shared/page-utils'
import { useFontScale } from '../../shared/theme'
import { useMiniI18n } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'
import { requestSubscribe } from '../../shared/subscribe'
import FeigeAddressPicker from '../../pages/shared/FeigeAddressPicker.vue'
import FeigeTopbar from '../../pages/shared/FeigeTopbar.vue'
import LowcodeNode from '../../lowcode/render/LowcodeNode.vue'
import { resolveThemeTokens } from '../../lowcode/render/theme'
import { regionStyle } from '../../lowcode/render/region-style'
import { createActionRunner } from '../../lowcode/action/action-executor'
import { ERRAND_PUBLISH_SCHEMA } from '../../../../../../packages/api-contract/src/lowcode/templates/errand-publish'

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
usePageTitle('mini.common.publishErrand')
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()
/* H5 端全局底栏（61PX）避让标记：weapp 无全局底栏不启用 */
const h5Runtime = process.env.TARO_ENV === 'h5'

/** 顶栏"取消"：直接退出发单器（表单已防抖落草稿，下次进入可恢复）。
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

/** 契约/金额内核的绝对安全上限；普通单真正可用范围始终取自学校最新报价。 */
const MAX_PLATFORM_FEE_MINOR = 10_000_000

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
 * 本地距离档只为报价接口不可用时保留静态展示提示，不参与金额校验或授权提交。
 * 普通单范围与建议金额来自当前服务端 quote，服务端下单时再按本校实时配置复验。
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
const submitRemedy = ref<ReturnType<typeof schoolActionRemedy>>(null)
const quoteRemedy = ref<ReturnType<typeof schoolActionRemedy>>(null)
const quoteError = ref('')
const secondhandFeeRemedy = ref<ReturnType<typeof schoolActionRemedy>>(null)

function openRemedy(remedy: ReturnType<typeof schoolActionRemedy>): void {
  if (remedy) void Taro.navigateTo({ url: remedy.url })
}
/**
 * 来源事实（V154，只读）：从二手订单页"叫跑腿送"带过来的来源单号。
 * 只传「类型 + 来源单号」——归属（买卖双方）、时机（已付款待发货）、对手方全部由服务端按来源单
 * 事实裁决，客户端不参与，也不提供任何可编辑入口。
 */
const sourceOrderId = ref('')
const secondhandFeeEstimate = ref<SecondhandErrandFeeEstimate | null>(null)
const sourceFeeFrozen = ref(false)
/** 取不到价的原因（没填重量 / 未开启计价 / 超最重档）：非空即禁止提交，绝不退回手填价。 */
const secondhandFeeBlocked = ref('')
let composeScope: Awaited<ReturnType<typeof errandComposeScope>> | null = null
const pendingPlacement = ref<PlacementAttempt | null>(null)
let pageActive = true
let pageGeneration = currentIdentityGeneration()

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
  // 来源单号：不截断到 120 以外的语义约束，只按"非空字符串"采信（合法性由服务端裁决）
  const rawSource = params.sourceOrderId
  const sourceValue = typeof rawSource === 'string' ? rawSource.trim() : ''
  if (/^[A-Za-z0-9_-]{8,64}$/.test(sourceValue)) {
    sourceOrderId.value = sourceValue
  }
}

// ---------- 低代码版预览（顶部开关切换；提交经 form-submit 预填回本页原生表单） ----------

const previewLowcode = ref(false)
const previewSchema = computed(() => JSON.parse(JSON.stringify(ERRAND_PUBLISH_SCHEMA)) as typeof ERRAND_PUBLISH_SCHEMA)
const previewTheme = computed(() => resolveThemeTokens(previewSchema.value.themeRef))
const previewRegions = computed(() => previewSchema.value.regions)
const previewFormValues = ref<Record<string, string>>({})
const previewRunner = computed(() => createActionRunner(previewSchema.value, {
  navigateTo: (path) => { void Taro.navigateTo({ url: path }) },
  navigateBack: () => { void Taro.navigateBack().catch(() => Taro.switchTab({ url: '/v2/pages/feed/index' })) },
  currentPath: () => '/v2/pages-trade/errand-publish/index',
  navigateToLogin: () => { /* 预览态提交目标即本页原生表单，鉴权由原生下单链路负责 */ },
  isAuthenticated: () => true,
  showModal: (title, content) => Taro.showModal({ title, content }).then((r) => r.confirm),
  // J-9：预览态剪贴板与线上 transports.setClipboard 同口径（统一出口 + 结局提示），
  // 不直调 Taro.setClipboardData——否则 http 预览下点了没反应，也没有"长按选择"的指引。
  setClipboard: (text) => { void copyTextWithToast(text) },
  callPhone: (phoneNumber) => { void Taro.makePhoneCall({ phoneNumber }) },
  openExternal: (url) => { void Taro.navigateTo({ url }) },
  sharePage: () => { /* 预览态不触发分享面板 */ },
  // 预览态埋点同低代码 transports 口径：空事件名丢弃、上报异常不外溢（见 transports.ts track）
  track: (eventKey, params) => {
    const key = typeof eventKey === 'string' ? eventKey.trim() : ''
    if (!key) return
    try {
      void Taro.reportAnalytics(key, params ?? {})
    } catch {
      /* 埋点失败不影响预览下单 */
    }
  },
  toast: (message) => { feigeToast(message) },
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
function onPreviewNavigate(payload: { url: string }): void {
  void Taro.navigateTo({ url: payload.url })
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
  const draft = composeScope?.readDraft()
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
  composeScope?.clearDraft()
}

// P2 修复（2026-11-07）：落盘加 500ms 防抖（此前每键击直写 storage，注释自称"防抖"名不副实）
let draftPersistTimer: ReturnType<typeof setTimeout> | null = null
// 发单成功后跳详情的延迟句柄（AK-04）：登记便于卸载时取消，避免到点在已卸载页面上路由。
let redirectTimer: ReturnType<typeof setTimeout> | null = null
watch([pickUpPoint, deliverToPoint, itemType, itemDescription, itemValueYuanText, feeYuanText], () => {
  if (draftPersistTimer !== null) clearTimeout(draftPersistTimer)
  const scope = composeScope
  if (!scope || pendingPlacement.value) return
  draftPersistTimer = setTimeout(() => {
    draftPersistTimer = null
    try { scope.saveDraft(draftFields()) } catch { /* Ordinary drafts are best effort; POST requests are fail closed. */ }
  }, 500)
})

// 发单时刻在进入页面时冻结：展示的"发单时间/要求送达时间"与提交的 serviceWindowStart/End
// 都以这个冻结值为基准——用户停留越久，展示的截止时间不会提前漂移，提交也不会按当下重算。
const issuedAtMs = ref(0)

/**
 * 二手订单叫跑腿：买家合票的金额读取订单冻结快照；没有已收运费时才读可信商品重量并按后台档位估算。
 * 取不到事实（订单、重量、价目未开启或超最重档）就停在原地，不用当前价目覆盖已收款快照。
 */
async function loadSecondhandFee(): Promise<void> {
  if (!sourceOrderId.value) return
  const generation = currentIdentityGeneration()
  const current = () => pageActive && generation === currentIdentityGeneration()
  try {
    const order: SecondhandOrder = await getSecondhandOrder(sourceOrderId.value, { skipCache: true })
    if (!current()) return
    if (order.state !== 'PAID') {
      secondhandFeeBlocked.value = t('mini.errandPublish.estimateNoListing')
      return
    }
    // 买家合票运费取二手订单的已付款费用快照，不用现价目重算，避免改价后错额或重复收取。
    const frozenFeeMinor = order.feeBreakdown?.errandFeeMinor ?? 0
    if (frozenFeeMinor > 0) {
      if (order.currency !== 'CNY') {
        secondhandFeeBlocked.value = t('mini.errandPublish.estimateFailed')
        return
      }
      sourceFeeFrozen.value = true
      secondhandFeeEstimate.value = {
        enabled: true,
        priceable: true,
        feeMinor: frozenFeeMinor,
        requestedGrams: 0,
        defaultedWeight: false,
        overHeaviest: false,
        heaviestGrams: 0,
        defaultFeeBearer: 'BUYER',
        currency: 'CNY',
      }
      secondhandFeeBlocked.value = ''
      return
    }
    // 没有买家已付的运费快照（卖家承担/历史单）时才按订单可信 listingId 取重量并查当前价目。
    const listing = await getListing(order.listingId)
    if (!current()) return
    const weightGrams = typeof listing.weightGrams === 'number' ? listing.weightGrams : 0
    if (weightGrams <= 0) {
      secondhandFeeBlocked.value = t('mini.errandPublish.estimateNoWeight')
      return
    }
    const estimate = await getSecondhandErrandFee(weightGrams)
    if (!current()) return
    if (!estimate.enabled) {
      secondhandFeeBlocked.value = t('mini.errandPublish.estimateDisabled')
      return
    }
    if (!estimate.priceable) {
      const heaviestKg = Math.round((estimate.heaviestGrams ?? 0) / 100) / 10
      secondhandFeeBlocked.value = t('mini.errandPublish.estimateOverweight', { p1: String(heaviestKg) })
      return
    }
    sourceFeeFrozen.value = false
    secondhandFeeEstimate.value = estimate
    secondhandFeeBlocked.value = ''
  } catch (cause) {
    if (!current()) return
    secondhandFeeBlocked.value = errorTextOf(cause, t('mini.errandPublish.estimateFailed'))
    secondhandFeeRemedy.value = schoolActionRemedy(cause)
  }
}

async function initializeCompose(): Promise<void> {
  const generation = currentIdentityGeneration()
  try {
    const scope = await errandComposeScope(sourceOrderId.value)
    if (!pageActive || generation !== currentIdentityGeneration()) { scope.close(); return }
    composeScope = scope
    restoreDraft()
    pendingPlacement.value = scope.attempt()
    if (pendingPlacement.value) {
      const body = pendingPlacement.value.body
      pickUpPoint.value = body.pickUpPoint
      deliverToPoint.value = body.deliverToPoint
      itemType.value = body.itemType
      itemDescription.value = body.itemDescription ?? ''
      itemValueYuanText.value = body.itemValueMinor === null || body.itemValueMinor === undefined ? '' : formatYuanMinor(body.itemValueMinor)
      feeYuanText.value = formatYuanMinor(body.feeAmountMinor)
      issuedAtMs.value = new Date(body.serviceWindowStart).getTime()
      windowHours.value = (new Date(body.serviceWindowEnd).getTime() - issuedAtMs.value) / 3_600_000
      distanceMeters.value = body.distanceMeters ?? 1000
    }
    if (!pendingPlacement.value) {
      void loadSecondhandFee()
      void refreshSuggestedFee()
    }
    void loadCampusName()
  } catch (cause) {
    if (pageActive && generation === currentIdentityGeneration()) submitError.value = errorTextOf(cause)
  }
}

const stopComposeLifecycle = onTokensLifecycle(() => {
  if (currentIdentityGeneration() === pageGeneration) return
  pageGeneration = currentIdentityGeneration()
  composeScope?.close()
  composeScope = null
  pendingPlacement.value = null
  if (draftPersistTimer !== null) { clearTimeout(draftPersistTimer); draftPersistTimer = null }
  if (redirectTimer !== null) { clearTimeout(redirectTimer); redirectTimer = null }
  quoteRequestVersion++
  latestQuote.value = null; quoteDistanceMeters.value = null; quoteError.value = ''; quoteRemedy.value = null
  pickUpPoint.value = ''; deliverToPoint.value = ''; itemType.value = ''; itemDescription.value = ''
  itemValueYuanText.value = ''; feeYuanText.value = ''; campusName.value = ''
  secondhandFeeEstimate.value = null; secondhandFeeBlocked.value = ''; sourceFeeFrozen.value = false
  submitting.value = false
  submitError.value = ''; submitRemedy.value = null
  if (pageActive) void initializeCompose()
})

function loadCampusName(): Promise<void> {
  const generation = currentIdentityGeneration()
  // 校区名是展示事实：拉不到就不显示，发单本身仍由服务端解析 campusId。
  return getErrandCampus()
    .then((campus) => {
      if (!pageActive || generation !== currentIdentityGeneration()) return
      campusName.value = campus.name ?? ''
    })
    .catch(() => {
      if (!pageActive || generation !== currentIdentityGeneration()) return
      campusName.value = ''
    })
}

onMounted(() => {
  issuedAtMs.value = Date.now()
  void initializeCompose()
})

// 卸载收口（AK-04）：清草稿防抖与跳转延迟句柄，退出页面后回调不再触碰已卸载状态。
onUnmounted(() => {
  pageActive = false
  composeScope?.close()
  stopComposeLifecycle()
  quoteRequestVersion++
  if (draftPersistTimer !== null) { clearTimeout(draftPersistTimer); draftPersistTimer = null }
  if (redirectTimer !== null) { clearTimeout(redirectTimer); redirectTimer = null }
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
const feeMinorFromInput = computed<number | null>(() => parseYuanToMinor(feeYuanText.value))
/**
 * 本单应交跑腿费：来源单一律由后台档位价决定，自定价只在"没有来源"的普通发单里使用。
 */
const feeMinor = computed<number | null>(() => (sourceOrderId.value
  ? (secondhandFeeEstimate.value?.feeMinor ?? null)
  : feeMinorFromInput.value))
/** 智能估算运费：来源模式下展示的唯一价格，卖家没有输入框。 */
const secondhandFeeText = computed(() => (secondhandFeeEstimate.value
  ? formatMoney(secondhandFeeEstimate.value.feeMinor ?? 0)
  : t('mini.errandPublish.estimatePending')))
const estimateTierText = computed(() => {
  const estimate = secondhandFeeEstimate.value
  if (!estimate) return ''
  const maxKg = Math.round((estimate.tierMaxWeightGrams ?? 0) / 100) / 10
  return t('mini.errandPublish.estimateTier', { p1: String(maxKg) })
})

const feeHint = computed(() => {
  if (quoteError.value) return ''
  if (feeMinor.value === null) return t('mini.tpl.enter-a-valid-errand-fee-greater-than-0')
  if (!sourceOrderId.value && (quoteDistanceMeters.value !== distanceMeters.value
      || !quoteMatchesDistance(latestQuote.value, distanceMeters.value))) {
    return t('mini.errandPublish.estimateFailed')
  }
  if (!sourceOrderId.value && latestQuote.value && feeMinor.value < latestQuote.value.minFeeMinor) {
    return t('mini.tpl.errand-fee-below-minimum-p1', { p1: formatYuanMinor(latestQuote.value.minFeeMinor) })
  }
  if (!sourceOrderId.value && latestQuote.value && feeMinor.value > latestQuote.value.maxFeeMinor) {
    return t('mini.tpl.errand-fee-cannot-exceed-p1', { p1: formatYuanMinor(latestQuote.value.maxFeeMinor) })
  }
  return t('mini.tpl.estimated-payment-p1-cny-platform-escrow-riders-', { p1: (formatMoney(feeMinor.value)) })
})

// 建议价（V100/P0-3）：优先取服务端配置系数的报价。静态档位只在引导位展示时降级，
// 不参与金额范围裁决；普通单提交前必须重新取到当前距离的可信服务端 quote。
const suggestedFeeText = ref('')
const suggestedEtaText = ref('')
const latestQuote = ref<ErrandQuoteView | null>(null)
const quoteDistanceMeters = ref<number | null>(null)
let quoteRequestVersion = 0
// 本校价值声明上限（V147）：随报价下发；报价不可达时按缺省 ¥5000 校验（与后端缺省同口径，
// 越界由服务端 400 兜底）。0 = 本校不收价值声明。
const itemValueCeilingMinor = ref(500_000)

function quoteMatchesDistance(quote: ErrandQuoteView | null, distanceMeters: number): quote is ErrandQuoteView {
  return quote !== null
    && quote.currency === 'CNY'
    && Number.isSafeInteger(quote.suggestedFeeMinor) && quote.suggestedFeeMinor > 0
    && Number.isSafeInteger(quote.minFeeMinor) && quote.minFeeMinor > 0
    && Number.isSafeInteger(quote.maxFeeMinor) && quote.maxFeeMinor >= quote.minFeeMinor
    && quote.maxFeeMinor <= MAX_PLATFORM_FEE_MINOR
    && quote.suggestedFeeMinor >= quote.minFeeMinor && quote.suggestedFeeMinor <= quote.maxFeeMinor
    && quote.distanceKmBilled === Math.max(1, Math.ceil(distanceMeters / 1000))
    && typeof quote.formulaVersion === 'string' && quote.formulaVersion.length > 0
    && Number.isSafeInteger(quote.etaMinutes) && quote.etaMinutes >= 0
}

async function refreshSuggestedFee(): Promise<ErrandQuoteView | null> {
  const requestVersion = ++quoteRequestVersion
  const requestedDistance = distanceMeters.value
  latestQuote.value = null
  quoteDistanceMeters.value = null
  quoteError.value = ''
  quoteRemedy.value = null
  const fallback = (): string => {
    const option = DISTANCE_OPTIONS.find((item) => item.meters === distanceMeters.value) ?? DISTANCE_OPTIONS[1]
    return t('mini.errandPublish.suggestedFee', { amount: option.suggestedYuan })
  }
  try {
    const quote = await getErrandQuote(requestedDistance)
    if (requestVersion !== quoteRequestVersion || requestedDistance !== distanceMeters.value) return null
    if (!quoteMatchesDistance(quote, requestedDistance)) {
      throw new Error(t('mini.errandPublish.estimateFailed'))
    }
    latestQuote.value = quote
    quoteDistanceMeters.value = requestedDistance
    suggestedFeeText.value = t('mini.errandPublish.suggestedFee',
      // P2 修复（2026-11-07）：浮点除法换算退出金额链路
      { amount: formatYuanMinor(quote.suggestedFeeMinor) })
    suggestedEtaText.value = t('mini.errandPublish.suggestedEta', { minutes: quote.etaMinutes })
    if (quote.itemValueCeilingMinor !== undefined) {
      itemValueCeilingMinor.value = quote.itemValueCeilingMinor
    }
    return quote
  } catch (cause) {
    if (requestVersion !== quoteRequestVersion || requestedDistance !== distanceMeters.value) return null
    quoteRemedy.value = schoolActionRemedy(cause)
    quoteError.value = quoteRemedy.value ? errorTextOf(cause, t('mini.errandPublish.estimateFailed')) : ''
    suggestedFeeText.value = quoteRemedy.value ? '' : fallback()
    suggestedEtaText.value = ''
    latestQuote.value = null
    quoteDistanceMeters.value = null
    return null
  }
}

watch(distanceMeters, () => { void refreshSuggestedFee() })

function validateBase(): string {
  if (sourceOrderId.value && secondhandFeeBlocked.value) return secondhandFeeBlocked.value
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
  return ''
}

function validate(): string {
  const baseError = validateBase()
  if (baseError) return baseError
  if (sourceOrderId.value) return ''
  const quote = latestQuote.value
  if (quoteDistanceMeters.value !== distanceMeters.value
      || !quoteMatchesDistance(quote, distanceMeters.value)) return t('mini.errandPublish.estimateFailed')
  if (feeMinor.value === null) return t('mini.tpl.enter-a-valid-errand-fee-greater-than-0')
  if (feeMinor.value < quote.minFeeMinor) {
    return t('mini.tpl.errand-fee-below-minimum-p1', { p1: formatYuanMinor(quote.minFeeMinor) })
  }
  if (feeMinor.value > quote.maxFeeMinor) {
    return t('mini.tpl.errand-fee-cannot-exceed-p1', { p1: formatYuanMinor(quote.maxFeeMinor) })
  }
  return ''
}

async function submit(): Promise<void> {
  if (submitting.value) return
  const scope = composeScope
  if (!scope) {
    submitError.value = t('mini.errandPublish.identityPending')
    return
  }
  const baseError = pendingPlacement.value ? '' : validateBase()
  if (baseError) {
    submitError.value = baseError
    return
  }
  submitting.value = true
  submitError.value = ''
  submitRemedy.value = null
  // 与展示同基准：serviceWindowStart 也用冻结的发单时刻，不用提交当下重算
  const start = new Date(issuedAtMs.value > 0 ? issuedAtMs.value : Date.now())
  const end = windowEndAt(windowHours.value)
  // 成功到跳转之间有 600ms 窗口：此时若松开提交锁，第二次点击会带着新的幂等键再建一单。
  let created = false
  let wasRecovering = false
  let prepared: PlacementAttempt | null = null
  try {
    scope.guard()
    prepared = scope.attempt()
    wasRecovering = prepared !== null
    if (!prepared) {
      if (!sourceOrderId.value && !(await refreshSuggestedFee())) {
        scope.guard()
        submitError.value = quoteRemedy.value ? '' : quoteError.value || t('mini.errandPublish.estimateFailed')
        submitRemedy.value = quoteRemedy.value
        if (quoteRemedy.value) quoteRemedy.value = null
        return
      }
      const invalid = validate()
      if (invalid) {
        submitError.value = invalid
        return
      }
      if (sourceOrderId.value) {
        // 卖家点这一下等于承诺"货已备好、在家等人上门取"——确认弹窗不可省：
        // 按下之后骑手就会真的上门，同时把"这钱我先垫着、结算从你货款里扣"再讲一遍。
        const estimateText = secondhandFeeEstimate.value
          ? formatMoney(secondhandFeeEstimate.value.feeMinor ?? 0) : ''
        const confirmed = await Taro.showModal({
          get title() { return t('mini.errandPublish.confirmTitle') },
          content: t(sourceFeeFrozen.value
            ? 'mini.errandPublish.confirmFrozenContent'
            : 'mini.errandPublish.confirmCurrentContent', { p1: estimateText }),
        })
        scope.guard()
        if (!confirmed.confirm) return
      }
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
        // V154 来源声明：只带类型 + 来源单号（直接发单时不带，与历史请求同形）
        ...(sourceOrderId.value
          ? { source: { kind: 'SECONDHAND_ORDER' as const, id: sourceOrderId.value } }
          : {}),
      }
      scope.guard()
      if (draftPersistTimer !== null) { clearTimeout(draftPersistTimer); draftPersistTimer = null }
      scope.saveDraft(draftFields())
      prepared = scope.prepare(body)
    }
    pendingPlacement.value = prepared
    const order: Pick<ErrandOrder, 'id'> = prepared.orderId ? { id: prepared.orderId }
      : await createErrandOrder(prepared.body, { idempotencyKey: prepared.key, skipRetry: true, assertCurrent: scope.guard })
    scope.guard()
    pendingPlacement.value = scope.remember(prepared.key, order.id)
    created = true
    feigeToast(t('mini.common.published'), { icon: 'success' })
    try { clearDraft() } catch { /* The saved receipt remains recoverable. */ }
    // 发单成功后静默请求"跑腿订单/接单提醒"订阅授权（骑手接单后通知发布者；拒绝/失败不阻塞）
    void requestSubscribe(['ERRAND_ACCEPTED'])
    // 详情页如实显示 UNPAID 待支付；支付托管接入前不入接单广场
    redirectTimer = setTimeout(() => {
      redirectTimer = null
      if (!pageActive || scope !== composeScope) return
      scope.guard()
      void Promise.resolve(Taro.redirectTo({ url: `/v2/pages-trade/errand-order/index?id=${order.id}` }))
        .then(() => scope.acknowledgeNavigation(prepared!.key))
        .catch((cause) => {
          if (!pageActive || scope !== composeScope) return
          submitError.value = errorTextOf(cause)
          submitting.value = false
        })
    }, 600)
  } catch (cause) {
    if (!pageActive || scope !== composeScope) return
    // Only a first, explicitly rejected POST is known not to have committed.
    // An unknown earlier result keeps its original body and key on any retry.
    if (!wasRecovering && prepared && cause instanceof V2ApiError
      && ['VALIDATION_FAILED', 'SCHOOL_ACTION_DENIED', 'CAPABILITY_NOT_CONFIGURED'].includes(cause.code)) {
      try { scope.clearAttempt(prepared.key); pendingPlacement.value = null } catch { /* Keep the saved request. */ }
    }
    submitRemedy.value = schoolActionRemedy(cause)
    if (cause instanceof V2ApiError && cause.httpStatus === 503) {
      submitError.value = t('mini.tpl.errand-publishing-is-not-enabled-for-this-campus')
    } else if (cause instanceof V2ApiError && cause.code === 'VALIDATION_FAILED') {
      submitError.value = cause.message || t('mini.tpl.validation-failed-check-the-form-and-retry')
    } else if (cause instanceof V2ApiError && cause.httpStatus === 409) {
      // 来源去重（V154）：同一笔二手订单在途只能有一张跑腿单
      submitError.value = cause.message || t('mini.errandPublish.sourceDuplicate')
    } else if (cause instanceof V2ApiError && cause.httpStatus === 401) {
      submitError.value = t('mini.tpl.session-expired-sign-in-again-before-publishing')
    } else {
      submitError.value = errorTextOf(cause, t('mini.tpl.publish-failed-try-again-later'))
    }
  } finally {
    if (pageActive && scope === composeScope && !created) submitting.value = false
  }
}
</script>

<style lang="scss">
.v2-epub {
  min-height: 100vh;
  min-height: 100dvh;
  background: var(--feige-bg);
  /* 左右边距 28rpx；底部留白 ≥ 固定创作栏高度 + 安全区 */
  padding: 0 28rpx calc(140rpx + env(safe-area-inset-bottom));
  box-sizing: border-box;

  /* 顶栏已换成公共页头 FeigeTopbar，这里只剩右槽的"取消"文字 */
  &__cancel { flex-shrink: 0; font-size: calc(36rpx * var(--feige-font-scale, 1)); font-weight: 400; color: var(--feige-text); }

  &__remedy {
    padding: 8rpx 24rpx;
    min-height: 80rpx;
    line-height: 1.5;
    display: flex;
    align-items: center;
    justify-content: center;
    background: transparent;
    color: var(--feige-text-secondary);
    border: 1rpx solid var(--feige-border-strong);
    border-radius: var(--feige-radius-full);
    font-size: calc(28rpx * var(--feige-font-scale, 1));
    &::after { border: 0; }
  }

  /* 预览开关：原生表单 ⇄ 低代码版预览（贴左的分段控件，弱化到不抢表单视觉） */
  &__mode-switch {
    display: inline-flex; align-items: center; gap: 0;
    margin: 12rpx 0 0; padding: 4rpx;
    background: var(--feige-surface-muted);
    border-radius: var(--feige-radius-full);
  }
  &__mode-label {
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    color: var(--feige-text-secondary);
    padding: 8rpx 22rpx;
    border-radius: var(--feige-radius-full);
    &.is-active { color: var(--feige-text); background: var(--feige-surface); font-weight: 600; }
  }
  &__mode-divider { display: none; }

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
  &__label { font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text-secondary); }
  &__req { font-style: normal; color: var(--feige-danger-text); margin-left: 4rpx; }

  /* 输入框：与全站表单同一口径（84rpx 高、28rpx 内边距、28rpx 字号、field-bg 底、md 圆角） */
  &__input {
    width: 100%; height: 84rpx; padding: 0 24rpx; box-sizing: border-box;
    background: var(--feige-field-bg); border: 0; border-radius: var(--feige-radius-md);
    font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text);
    &::placeholder { color: var(--feige-text-tertiary); }
  }
  &__input--addr { flex: 1; min-width: 0; }
  /* 费用：整行输入框 + 大号等宽金额 */
  &__price-input {
    height: 96rpx; padding: 0 24rpx; box-sizing: border-box;
    background: var(--feige-field-bg); border-radius: var(--feige-radius-md);
    font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 700;
    &::placeholder { font-weight: 400; color: var(--feige-text-tertiary); }
    &--locked { display: flex; align-items: center; color: var(--feige-text); }
  }

  /* 地址行 */
  &__addr-row { display: flex; align-items: center; gap: 14rpx; }
  &__link { flex-shrink: 0; font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-primary); font-weight: 600; }

  /* 交换取/送 */
  &__swap { display: flex; align-items: center; gap: 10rpx; align-self: flex-start; padding: 4rpx 6rpx; }
  &__swap-icon {
    width: 44rpx; height: 44rpx;
    display: flex; align-items: center; justify-content: center;
    background: var(--feige-surface-muted); color: var(--feige-text-secondary);
    border-radius: 50%; font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 700;
  }
  &__swap-text { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }

  /* 胶囊选择器：选中主色高亮，无描边 */
  &__chips { display: flex; flex-wrap: wrap; gap: 14rpx; }
  &__chip {
    padding: 12rpx 28rpx;
    background: var(--feige-surface-muted);
    border-radius: var(--feige-radius-full);
    font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary);
    transition: color 120ms ease, background-color 120ms ease;
    &--active { background: var(--feige-primary-soft); color: var(--feige-primary); font-weight: 600; }
  }

  &__hint { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-placeholder); line-height: 1.5; }
  &__error { display: block; margin-top: 16rpx; font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-danger-text); line-height: 1.5; }

  /* ── Threads 式底部固定创作栏：右侧全圆角胶囊 CTA ── */
  &__bottombar {
    position: fixed; left: 50%; right: auto; transform: translateX(-50%);
    width: 100%; max-width: var(--h5-app-w); box-sizing: border-box;
    bottom: 0; z-index: 20;
    background: var(--feige-bg);
    border-top: 1PX solid var(--feige-border);
    padding: 16rpx 28rpx calc(16rpx + env(safe-area-inset-bottom));
    display: flex;

    &--h5nav { bottom: var(--h5-bottomnav-h, 61PX); }
  }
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
}
</style>
