<template>
  <!-- ══════ 顶部壳（低代码可配区） start ══════ -->
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <!-- ══════ 顶部壳 end ══════ -->
  <view class="v2-mv">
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

      <!-- 好评率：与买家评价分开展示；无评价显示"暂无评价"而不是 0% -->
      <view class="v2-mv__card">
        <text class="v2-mv__title">{{ t('mini.tpl.secondhand-rating') }}</text>
        <text v-if="rating && rating.totalCount > 0" class="v2-mv__score">
          {{ t('mini.growth.ratingValue', { rate: Math.round(rating.rate), n: rating.totalCount }) }}
        </text>
        <text v-else-if="rating" class="v2-mv__meta">{{ t('mini.growth.noRating') }}</text>
        <text v-else class="v2-mv__meta">{{ t('mini.tpl.loading-2') }}</text>
      </view>

      <!-- 二手信用分（交易事件驱动，0~100）：与好评率是两套事实；数据不足时不把初始分当满分展示 -->
      <view class="v2-mv__card">
        <text class="v2-mv__title">{{ t('mini.membership.creditTitle') }}</text>
        <text v-if="creditScore && creditScore.sufficientData" class="v2-mv__score">
          {{ t('mini.membership.creditValue', { score: creditScore.score }) }}
        </text>
        <text v-else-if="creditScore" class="v2-mv__meta">{{ t('mini.membership.creditInsufficient') }}</text>
        <text v-else class="v2-mv__meta">{{ t('mini.tpl.loading-2') }}</text>
        <text v-if="creditScore?.updatedAt" class="v2-mv__meta">
          {{ t('mini.membership.creditUpdated', { time: formatDate(creditScore.updatedAt) }) }}
        </text>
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
      <text v-for="line in errorLines" :key="line" class="v2-mv__error">{{ line }}</text>
      <!-- ══════ 底部壳 end ══════ -->
    </view>
  </view>
</template>

<script setup lang="ts">
import { useMiniI18n } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'
import { useFontScale } from '../../shared/theme'

/**
 * V2 平行实现：二手会员（GET /secondhand/membership + POST /secondhand/membership/orders）
 * 与好评率（GET /secondhand/rating）。
 *
 * 口径（执行文档 §1.3/§4.3）：
 *  - 周期与价格全部来自后台配置（响应的 plans），页面不写死任何周期或价格；
 *  - 购买只创建支付意图（PaymentOrder），成功 ≠ 已开通：生效由渠道回调与 PAYMENT_SUCCEEDED 决定；
 *  - 好评率 totalCount=0 时显示"暂无评价"，不把 0% 当事实展示。
 */
import { computed, ref } from 'vue'
import Taro from '@tarojs/taro'
import { V2ApiError } from '../../services/api/client'
import { getExpiryPreview, getMembership, getMyRating, getMySecondhandCreditScore, purchaseMembership } from '../../services/api/trade'
import { runPaymentFlow } from '../../payments/payment-flow'
import type { SecondhandCreditScore, SecondhandExpiryPreview, SecondhandMembershipView, UserRatingSummary } from '../../services/api/trade'
import { errorTextOf, describePageError, type PageErrorKind } from '../../pages/shared/page-utils'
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
const creditScore = ref<SecondhandCreditScore | null>(null)
const expiryPreview = ref<SecondhandExpiryPreview | null>(null)

const selectedPlan = ref<string>('')
const purchasing = ref(false)
const purchaseNotice = ref('')
const errorLines = ref<string[]>([])

const purchasablePlans = computed(() => (view.value?.plans ?? []).filter((plan) => plan.enabled))
/** 当前生效权益：到期后服务端不再返回，前端不自行判断会员状态。 */
const entitlement = computed(() => view.value?.entitlement ?? null)
/**
 * 到期影响清单（7.补.81）：模板直接吃 `expiryPreview.affected.length`，
 * 只要响应里少了这个数组（老服务端 / 灰度期 / 部分字段缺失），渲染就抛 TypeError，
 * 整页被 app.ts 的崩溃遮罩盖住。这里统一兜底成空数组，最坏也只是不显示清单。
 */
const expiryAffected = computed(() => expiryPreview.value?.affected ?? [])

async function load(): Promise<void> {
  state.value = 'loading'
  errorText.value = ''
  try {
    const [membership, myRating, preview, credit] = await Promise.all([getMembership(), getMyRating(),
      getExpiryPreview().catch(() => null), getMySecondhandCreditScore().catch(() => null)])
    view.value = membership
    rating.value = myRating
    // 信用分是旁路事实：读取失败不挡会员页
    creditScore.value = credit
    // 预览失败不挡会员页（纯提示性信息），如实置空
    expiryPreview.value = preview
    if (purchasablePlans.value.length > 0 && !selectedPlan.value) {
      selectedPlan.value = purchasablePlans.value[0]?.planCode ?? ''
    }
    state.value = 'ready'
  } catch (cause) {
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

async function purchase(): Promise<void> {
  if (purchasing.value || !selectedPlan.value) return
  const plan = purchasablePlans.value.find((item) => item.planCode === selectedPlan.value)
  if (!plan) return
  // 确认框期间就要占住 purchasing：否则用户连点两次会弹两次确认、建两笔支付意图。
  purchasing.value = true
  const confirmed = await Taro.showModal({
    title: t('mini.tpl.buy-now-2'),
    content: t('mini.membership.purchaseConfirm', {
      plan: PLAN_LABELS[plan.planCode] ?? plan.planCode,
      price: formatYuan(plan.priceAmountMinor),
      days: plan.durationDays,
    }),
  })
  if (!confirmed.confirm) {
    purchasing.value = false
    return
  }
  purchaseNotice.value = ''
  errorLines.value = []
  try {
    let created: Awaited<ReturnType<typeof purchaseMembership>> | null = null
    const flow = await runPaymentFlow({
      bizKey: `membership:${selectedPlan.value}`,
      h5: isH5,
      createIntent: async () => {
        created = await purchaseMembership({ planCode: selectedPlan.value as 'MONTHLY' | 'QUARTERLY' | 'SEMESTER' | 'YEARLY' })
        return {
          paymentId: created.id,
          status: created.status,
          channel: created.channel,
          gatewayParams: created.gatewayParams,
        }
      },
    })
    const intent = flow.order ?? created
    if (flow.outcome === 'paid') {
      purchaseNotice.value = t('mini.tpl.payment-invoked-membership-activates-after-payme')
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
    const lines = [errorTextOf(cause, t('mini.tpl.purchase-failed-try-again-later'))]
    if (cause instanceof V2ApiError) {
      for (const [key, value] of Object.entries(cause.details ?? {})) {
        if (typeof value === 'string' && value !== '') lines.push(`${key}: ${value}`)
      }
    }
    errorLines.value = lines
  } finally {
    purchasing.value = false
  }
}

void load()

defineExpose({ state, errorText, view, entitlement, rating, creditScore, expiryPreview, expiryAffected, selectedPlan, purchasablePlans, load, purchase, formatYuan, formatDate })
</script>

<style lang="scss">
.v2-mv {
  min-height: 100vh;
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
}
</style>
