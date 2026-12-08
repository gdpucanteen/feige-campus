<template>
  <!-- ══════ 顶部壳（低代码可配区） start ══════ -->
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <!-- ══════ 顶部壳 end ══════ -->
  <view class="v2-mv">
    <!-- 顶部运营位槽 membership-slot：未发布时为空，会员卡片与费率区保持原生。 -->
    <LowcodeShell page-key="membership-slot" />
    <!-- ══════ 业务芯（硬编码） start ══════ -->
    <feige-loading v-if="state === 'loading'" :text="t('mini.tpl.loading-2')" />

    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="load" />

    <view v-else class="v2-mv__body">
      <!-- 当前权益：到期即不展示（服务端按时间判定），前端不做会员状态推导 -->
      <view v-if="entitlement" class="v2-mv__card v2-mv__card--active">
        <text class="v2-mv__title">{{ PLAN_LABELS[entitlement.planCode] ?? entitlement.planCode }}{{ t('mini.tpl.active') }}</text>
        <text class="v2-mv__meta">{{ t('mini.tpl.valid-until') }} {{ formatDate(entitlement.expiresAt) }}</text>
      </view>
      <view v-else class="v2-mv__card">
        <text class="v2-mv__title">{{ t('mini.membership.noMembershipTitle') }}</text>
        <text class="v2-mv__meta">{{ t('mini.membership.noMembershipMeta') }}</text>
      </view>

      <!-- 会员费率减免权益（2026-11-15 C 端展示补齐）：后台配的"会员服务费/佣金减免 bps"
           此前只在下单时默默生效，会员在 C 端看不到任何说明；0 = 该项未配置减免，如实显示"未配置"。 -->
      <view class="v2-mv__card">
        <text class="v2-mv__title">{{ t('mini.membership.benefitsTitle') }}</text>
        <text class="v2-mv__meta">{{ t('mini.membership.benefitServiceFee', { bps: benefits?.memberServiceFeeDiscountBps ?? 0 }) }}</text>
        <text class="v2-mv__meta">{{ t('mini.membership.benefitCommission', { bps: benefits?.memberCommissionDiscountBps ?? 0 }) }}</text>
      </view>

      <!-- {{ t('mini.membership.expiryPreviewTitle') }}（§8.8 提前通知）：无会员不展示；KEEP_ALL 恒无受影响清单 -->
      <view v-if="expiryPreview && expiryPreview.membershipExpiresAt !== '1970-01-01T00:00:00Z'"
            class="v2-mv__card">
        <text class="v2-mv__title">{{ t('mini.membership.expiryPreviewTitle') }}</text>
        <text class="v2-mv__meta">{{ t('mini.tpl.free-quota-after-expiry') }} {{ expiryPreview.freeQuotaAfterExpiry }} {{ t('mini.tpl.items-currently-online') }}
          {{ expiryPreview.onlineCount }} {{ t('mini.tpl.items-3') }}</text>
        <text v-if="expiryPreview.strategy === 'KEEP_ALL'" class="v2-mv__meta">
          {{ t('mini.tpl.over-quota-items-are-kept-new-posting-stops-noth') }}
        </text>
        <template v-else>
          <text class="v2-mv__meta">
            {{ t('mini.tpl.after-expiry-items-are-delisted-oldest-first') }} {{ expiryAffected.length }} {{ t('mini.tpl.items-items-in-active-trades-excluded') }}
          </text>
          <text v-for="item in expiryAffected" :key="item.id" class="v2-mv__meta">
            · {{ item.title }}
          </text>
        </template>
      </view>

      <!-- 好评率：与买家评价分开展示；无评价/拉取失败都显示"暂无评价"而不是 0% 或永远"加载中" -->
      <view class="v2-mv__card">
        <text class="v2-mv__title">{{ t('mini.tpl.secondhand-rating') }}</text>
        <text v-if="rating && rating.totalCount > 0" class="v2-mv__score">
          {{ t('mini.growth.ratingValue', { rate: Math.round(rating.rate), n: rating.totalCount }) }}
        </text>
        <text v-else-if="rating || ratingFailed" class="v2-mv__meta">{{ t('mini.growth.noRating') }}</text>
        <text v-else class="v2-mv__meta">{{ t('mini.tpl.loading-2') }}</text>
      </view>

      <text class="v2-mv__section">{{ t('mini.tpl.membership-plans') }}</text>
      <view
        v-for="plan in purchasablePlans"
        :key="plan.planCode"
        class="v2-mv__card v2-mv__card--plan feige-press"
        :class="{ 'v2-mv__card--selected': selectedPlan === plan.planCode }"
        @tap="selectedPlan = plan.planCode"
      >
        <text class="v2-mv__plan-name">{{ PLAN_LABELS[plan.planCode] ?? plan.planCode }}</text>
        <text class="v2-mv__price">¥{{ formatYuan(plan.priceAmountMinor) }}</text>
        <text class="v2-mv__meta">{{ t('mini.tpl.duration') }} {{ plan.durationDays }} {{ t('mini.tpl.days-online-quota') }}{{ plan.bonusQuota }} {{ t('mini.tpl.items-3') }}</text>
      </view>
      <!-- ══════ 业务芯 end ══════ -->

      <!-- ══════ 底部壳（低代码可配区） start ══════ -->
      <button class="v2-mv__primary feige-press" :disabled="purchasing || !selectedPlan" @tap="purchase">
        {{ purchasing ? t('mini.tpl.creating-payment') : t('mini.tpl.buy-now-2') }}
      </button>
      <text v-if="purchaseNotice" class="v2-mv__meta">{{ purchaseNotice }}</text>
    <view v-for="row in recoveryRows" :key="row.bizKey">
      <button v-if="row.paymentId" class="feige-btn feige-btn--ghost" @tap="openPayment(row.paymentId)">{{ t('mini.wallet.paymentsCta') }} · {{ row.paymentId }}</button>
      <button v-else class="feige-btn feige-btn--ghost" @tap="selectUnresolved(row.bizKey)">{{ t('mini.common.retry') }} · {{ row.bizKey.split(':')[1] }}</button>
    </view>
      <text v-for="line in errorLines" :key="line" class="v2-mv__error">{{ line }}</text>
      <button v-if="purchaseRemedy" class="v2-mv__remedy feige-press" @tap="openPurchaseRemedy">{{ purchaseRemedy.label }}</button>
      <!-- ══════ 底部壳 end ══════ -->
    </view>
    <LowcodeShell page-key="membership-bottom-slot" />
  </view>
</template>

<script setup lang="ts">
import { useMiniI18n } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'
import { useFontScale } from '../../shared/theme'
import LowcodeShell from '../../lowcode/render/LowcodeShell.vue'

/**
 * V2 平行实现：二手会员（GET /secondhand/membership + POST /secondhand/membership/orders）
 * 与好评率（GET /secondhand/rating）。
 *
 * 口径（执行文档 §1.3/§4.3）：
 *  - 周期与价格全部来自后台配置（响应的 plans），页面不写死任何周期或价格；
 *  - 购买只创建支付意图（PaymentOrder），成功 ≠ 已开通：生效由渠道回调与 PAYMENT_SUCCEEDED 决定；
 *  - 好评率 totalCount=0 时显示"暂无评价"，不把 0% 当事实展示。
 */
import { onUnmounted, computed, ref } from 'vue'
import Taro from '@tarojs/taro'
import { V2ApiError } from '../../services/api/client'
import { getExpiryPreview, getMembership, getMyRating, purchaseMembership } from '../../services/api/trade'
import { onTokensLifecycle, currentIdentityGeneration } from '../../services/api/client'
import { recoverLatestPayment, paymentOutcomeText, runPaymentFlow } from '../../payments/payment-flow'
import type { SecondhandExpiryPreview, SecondhandMembershipView, UserRatingSummary } from '../../services/api/trade'
import { errorTextOf, describePageError, schoolActionRemedy, type PageErrorKind } from '../../pages/shared/page-utils'
import FeigeErrorPhase from '../../pages/shared/FeigeErrorPhase.vue'
import FeigeLoading from '../../pages/shared/FeigeLoading.vue'

// weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（H5 由 theme.ts 写 documentElement）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { t } = useMiniI18n()
usePageTitle('mini.page.membership')
const isH5 = process.env.TARO_ENV === 'h5'
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

const PLAN_LABELS: Record<string, string> = {
  get MONTHLY() { return t('mini.enums.data.monthly-membership') },
  get QUARTERLY() { return t('mini.enums.data.quarterly-membership') },
  get SEMESTER() { return t('mini.enums.data.semester-membership') },
  get YEARLY() { return t('mini.enums.data.annual-membership') },
}

const state = ref<'loading' | 'ready' | 'error'>('loading')
const errorText = ref('')
const errorKind = ref<PageErrorKind>('error')
const view = ref<SecondhandMembershipView | null>(null)
const rating = ref<UserRatingSummary | null>(null)
const expiryPreview = ref<SecondhandExpiryPreview | null>(null)
/** 旁路事实读取失败标记：null + ready 态 = 拉取失败，卡片如实显示"暂无法获取"而不是永远"加载中"。 */
const ratingFailed = ref(false)

const selectedPlan = ref<string>('')
const purchasing = ref(false)
const recoveryRows = ref<Array<{ bizKey: string; paymentId?: string }>>([])
function selectUnresolved(bizKey: string): void { selectedPlan.value = bizKey.slice('membership:'.length) }
function openPayment(paymentId: string): void {
  void Taro.navigateTo({ url: '/v2/pages-trade/payments-detail/index?id=' + encodeURIComponent(paymentId) })
}

const purchaseNotice = ref('')
const errorLines = ref<string[]>([])
const purchaseRemedy = ref<ReturnType<typeof schoolActionRemedy>>(null)

function openPurchaseRemedy(): void {
  if (purchaseRemedy.value) void Taro.navigateTo({ url: purchaseRemedy.value.url })
}

const purchasablePlans = computed(() => (view.value?.plans ?? []).filter((plan) => plan.enabled))
/** 当前生效权益：到期后服务端不再返回，前端不自行判断会员状态。 */
const entitlement = computed(() => view.value?.entitlement ?? null)
/** 费率减免权益（bps 只读展示）：0 = 该项未配置减免，模板如实显示"未配置"而不是 0 折。 */
const benefits = computed(() => view.value?.benefits ?? null)
/**
 * 到期影响清单（7.补.81）：模板直接吃 `expiryPreview.affected.length`，
 * 只要响应里少了这个数组（老服务端 / 灰度期 / 部分字段缺失），渲染就抛 TypeError，
 * 整页被 app.ts 的崩溃遮罩盖住。这里统一兜底成空数组，最坏也只是不显示清单。
 */
const expiryAffected = computed(() => expiryPreview.value?.affected ?? [])

let pageGeneration = currentIdentityGeneration()
onUnmounted(onTokensLifecycle(() => {
  const current = currentIdentityGeneration()
  if (current !== pageGeneration) {
    pageGeneration = current
    recoveryRows.value = []
    purchasing.value = false
    view.value = rating.value = expiryPreview.value = null
    selectedPlan.value = purchaseNotice.value = errorText.value = ''
    errorLines.value = []
    purchaseRemedy.value = null
    state.value = 'loading'
    void load()
  }
}))

async function load(): Promise<void> {
  const generation = currentIdentityGeneration()
  state.value = 'loading'
  errorText.value = ''
  try {
    const [membership, myRating, preview] = await Promise.all([getMembership(),
      getMyRating().catch(() => null),
      getExpiryPreview().catch(() => null)])
    if (generation !== currentIdentityGeneration()) return
    view.value = membership
    rating.value = myRating
    ratingFailed.value = myRating === null
    // 预览失败不挡会员页（纯提示性信息），如实置空
    expiryPreview.value = preview
    if (purchasablePlans.value.length > 0 && !selectedPlan.value) {
      selectedPlan.value = purchasablePlans.value[0]?.planCode ?? ''
    }
    state.value = 'ready'
  } catch (cause) {
    if (generation !== currentIdentityGeneration()) return
    const info = describePageError(cause, t('mini.tpl.failed-to-load-membership-info-retry'))
    state.value = 'error'
    errorText.value = info.text
    errorKind.value = info.kind
  }
}

/** minor（分）→ 元字符串：纯整数运算，不引入浮点。 */
function formatYuan(minor: number | undefined): string {
  if (minor === undefined) return '-'
  return `${Math.floor(minor / 100)}.${String(minor % 100).padStart(2, '0')}`
}

function formatDate(value: string | undefined): string {
  if (!value) return '-'
  // P2 修复（2026-11-06）：slice(0,10) 截的是 UTC 日期——东八区凌晨（UTC 前一天 16:00 后）
  // 到期日会显示成前一天。按本地时区格式化。
  const at = new Date(value)
  if (Number.isNaN(at.getTime())) return value.slice(0, 10)
  const y = at.getFullYear()
  const m = String(at.getMonth() + 1).padStart(2, '0')
  const d = String(at.getDate()).padStart(2, '0')
  return `${y}-${m}-${d}`
}

async function recoverPayment(): Promise<void> {
  const generation = currentIdentityGeneration()
  try {
    const attempt = await recoverLatestPayment('membership')
    if (!attempt || generation !== currentIdentityGeneration()) return
    recoveryRows.value = attempt.pendingAttempts
    const message = paymentOutcomeText(attempt.outcome, t)
    if (attempt.outcome === 'pending') selectedPlan.value = attempt.bizKey.slice('membership:'.length)
    purchaseNotice.value = message
    await load()
  } catch {
    if (generation !== currentIdentityGeneration()) return
    purchaseNotice.value = t('mini.payments.status.paying')
  }
}

async function purchase(): Promise<void> {
  if (purchasing.value || !selectedPlan.value) return
  const plan = purchasablePlans.value.find((item) => item.planCode === selectedPlan.value)
  if (!plan) return
  // 确认框期间就要占住 purchasing：否则用户连点两次会弹两次确认、建两笔支付意图。
  const generation = currentIdentityGeneration()
  purchasing.value = true
  let confirmed: { confirm: boolean }
  try {
    confirmed = await Taro.showModal({
      title: t('mini.tpl.buy-now-2'),
      content: t('mini.membership.purchaseConfirm', {
        plan: PLAN_LABELS[plan.planCode] ?? plan.planCode,
        price: formatYuan(plan.priceAmountMinor),
        days: plan.durationDays,
      }),
    })
  } catch {
    // showModal 自身异常（宿主/弱网）不能把 purchasing 永久锁死（2026-11-15 修复）
    confirmed = { confirm: false }
  }
  if (generation !== currentIdentityGeneration()) return
  if (!confirmed.confirm) {
    purchasing.value = false
    return
  }
  purchaseNotice.value = ''
  errorLines.value = []
  purchaseRemedy.value = null
  try {
    let created: Awaited<ReturnType<typeof purchaseMembership>> | null = null
    const flow = await runPaymentFlow({
      bizKey: `membership:${selectedPlan.value}`,
      h5: isH5,
      body: { planCode: selectedPlan.value as 'MONTHLY' | 'QUARTERLY' | 'SEMESTER' | 'YEARLY' },
      repeatPurchase: true,
      createIntent: async (idempotencyKey, body) => {
        created = await purchaseMembership(body, { skipRetry: true, idempotencyKey })
        return {
          paymentId: created.id,
          status: created.status,
          channel: created.channel,
          gatewayParams: created.gatewayParams,
        }
      },
    })
    const intent = flow.order ?? created
    if (generation !== currentIdentityGeneration()) return
    if (flow.outcome === 'refunded' || flow.outcome === 'partial-refunded' || flow.outcome === 'closed') {
      purchaseNotice.value = paymentOutcomeText(flow.outcome, t)
    } else if (flow.outcome === 'paid') {
      purchaseNotice.value = t('mini.tpl.payment-invoked-membership-activates-after-payme')
    } else if (flow.outcome === 'pending') {
      purchaseNotice.value = t('mini.tpl.payment-invoked-check-the-server-order-status-fo')
    } else if (flow.outcome === 'cancelled') {
      purchaseNotice.value = t('mini.tpl.payment-incomplete-p1-payment-intent-created-no-', {
        p1: flow.reason && flow.reason !== 'cancelled'
          ? flow.reason
          : t('mini.tpl.cancelled-by-user-or-payment-channel-failure'),
        p2: intent?.id ?? flow.paymentId,
      })
    } else {
      // 支付意图已建：状态以服务端为准（通常 PAYING），页面不假装已开通
      purchaseNotice.value = t('mini.tpl.payment-intent-created-no-p1-status-p2-membershi', {
        p1: intent?.id ?? flow.paymentId,
        p2: intent?.status ?? 'PAYING',
      })
    }
    await load()
  } catch (cause) {
    if (generation !== currentIdentityGeneration()) return
    purchaseRemedy.value = schoolActionRemedy(cause)
    const lines = [errorTextOf(cause, t('mini.tpl.purchase-failed-try-again-later'))]
    if (cause instanceof V2ApiError && !purchaseRemedy.value) {
      for (const [key, value] of Object.entries(cause.details ?? {})) {
        if (typeof value === 'string' && value !== '') lines.push(`${key}: ${value}`)
        // 数组型 details（服务端逐字段错误清单）逐项入行，与发布页 collectServerErrorLines 同口径
        else if (Array.isArray(value)) {
          for (const item of value) {
            if (typeof item === 'string' && item !== '') lines.push(`${key}: ${item}`)
          }
        }
      }
    }
    errorLines.value = lines
  } finally {
    if (generation === currentIdentityGeneration()) purchasing.value = false
  }
}

void load()
void recoverPayment()
Taro.useDidShow?.(() => { void recoverPayment() })

defineExpose({ state, errorText, view, entitlement, rating, expiryPreview, expiryAffected, selectedPlan, purchasablePlans, load, purchase, formatYuan, formatDate })
</script>

<style lang="scss">
.v2-mv {
  min-height: 100vh;
  min-height: 100dvh;
  padding: 28rpx 28rpx calc(48rpx + env(safe-area-inset-bottom));
  box-sizing: border-box;
  background: var(--feige-bg);

  &__body { display: flex; flex-direction: column; }

  &__retry {
    margin: 8rpx auto 0; width: 240rpx;
  }

  &__card {
    background: transparent;
    padding: 28rpx 0;
    margin-bottom: 0;
    border-bottom: var(--feige-divider-width) solid var(--feige-divider-color);
    display: flex;
    flex-direction: column;
    gap: 10rpx;
    transition: background-color 120ms ease;

    &--active {
      background: transparent;
      border-left: 0;
    }

    &--plan {
      padding: 28rpx 20rpx;
      border-radius: var(--feige-radius-md);
      border-bottom: 0;
      margin-bottom: 12rpx;
    }

    &--selected {
      background: var(--feige-surface-muted);
      /* 只换底色时，"选中"和"禁用"长得一模一样（灰底无边框）。
         用 inset 描边标出选中，且不引起 2rpx 的高度跳动。 */
      box-shadow: inset 0 0 0 2rpx var(--feige-text);
      transform: none;
    }

    &:active { transform: scale(0.99); }
  }

  &__title {
    font-size: calc(32rpx * var(--feige-font-scale, 1));
    font-weight: 700;
    color: var(--feige-text);
  }

  &__section {
    font-size: calc(28rpx * var(--feige-font-scale, 1));
    font-weight: 700;
    color: var(--feige-text);
    margin: 24rpx 0 6rpx 6rpx;
  }

  &__plan-name {
    font-size: calc(32rpx * var(--feige-font-scale, 1));
    font-weight: 700;
    color: var(--feige-text);
  }

  &__price {
    font-size: calc(36rpx * var(--feige-font-scale, 1));
    /* 价格是中性读数，不承载"危险/失败"语义：此前用 --feige-danger-text，
       与钱包/提现记录里的金额（正文色）不一致，也把整屏染成红色（7.补.81）。 */
    color: var(--feige-text);
    font-weight: 700;
    font-variant-numeric: tabular-nums;
  }

  &__score {
    font-size: calc(48rpx * var(--feige-font-scale, 1));
    font-weight: 700;
    color: var(--feige-success-text);
    font-variant-numeric: tabular-nums;
  }

  &__meta {
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    color: var(--feige-text-tertiary);
    line-height: 1.6;
  }

  &__error {
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    color: var(--feige-danger-text);
    margin-top: 8rpx;
  }

  &__primary {
    margin-top: 28rpx;
    height: 84rpx;
    line-height: 84rpx;
    background: var(--feige-cta);
    color: var(--feige-on-cta);
    border: 0;
    border-radius: var(--feige-radius-full);
    font-size: calc(28rpx * var(--feige-font-scale, 1));
    font-weight: 600;
    &::after { border: 0; }
    &:active { transform: scale(0.98); background: var(--feige-cta-press); }
    &[disabled] { opacity: 1; background: var(--feige-surface-muted); color: var(--feige-text-secondary); }
  }

  &__remedy {
    margin-top: 12rpx;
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
}
</style>
