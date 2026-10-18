<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-mv">
    <view v-if="state === 'loading'" class="feige-phase"><view class="feige-spinner" /><text>{{ t('common.loading') }}</text></view>

    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="load" />

    <view v-else class="v2-mv__body">
      <!-- 当前权益：到期即不展示（服务端按时间判定），前端不做会员状态推导 -->
      <view v-if="entitlement" class="v2-mv__card v2-mv__card--active">
        <text class="v2-mv__title">{{ t('trade.membership.activeTitle', { plan: PLAN_LABELS[entitlement.planCode] ?? entitlement.planCode }) }}</text>
        <text class="v2-mv__meta">{{ t('trade.membership.validUntil', { date: formatDate(entitlement.expiresAt) }) }}</text>
      </view>
      <view v-else class="v2-mv__card">
        <text class="v2-mv__title">{{ t('trade.membership.noActive') }}</text>
        <text class="v2-mv__meta">{{ t('trade.membership.noActiveHint') }}</text>
      </view>

      <!-- 到期影响预览（§8.8 提前通知）：无会员不展示；KEEP_ALL 恒无受影响清单 -->
      <view v-if="expiryPreview && expiryPreview.membershipExpiresAt !== '1970-01-01T00:00:00Z'"
            class="v2-mv__card">
        <text class="v2-mv__title">{{ t('trade.membership.expiryTitle') }}</text>
        <text class="v2-mv__meta">{{ t('trade.membership.expiryQuota', { quota: expiryPreview.freeQuotaAfterExpiry, online: expiryPreview.onlineCount }) }}</text>
        <text v-if="expiryPreview.strategy === 'KEEP_ALL'" class="v2-mv__meta">
          {{ t('trade.membership.expiryKeepAll') }}
        </text>
        <template v-else>
          <text class="v2-mv__meta">
            {{ t('trade.membership.expiryDelist', { n: expiryPreview.affected.length }) }}
          </text>
          <text v-for="item in expiryPreview.affected" :key="item.id" class="v2-mv__meta">
            · {{ item.title }}
          </text>
        </template>
      </view>

      <!-- 信用分：与买家评价分开展示；数据不足显示提示而不是初始分 -->
      <view class="v2-mv__card">
        <text class="v2-mv__title">{{ t('trade.membership.creditTitle') }}</text>
        <text v-if="credit" class="v2-mv__score">{{ credit.sufficientData ? credit.score : t('trade.membership.noEnoughData') }}</text>
        <text v-else class="v2-mv__meta">{{ t('common.loading') }}</text>
      </view>

      <text class="v2-mv__section">{{ t('trade.membership.plansSection') }}</text>
      <view
        v-for="plan in purchasablePlans"
        :key="plan.planCode"
        class="v2-mv__card v2-mv__card--plan"
        :class="{ 'v2-mv__card--selected': selectedPlan === plan.planCode }"
        @tap="selectedPlan = plan.planCode"
      >
        <text class="v2-mv__plan-name">{{ PLAN_LABELS[plan.planCode] ?? plan.planCode }}</text>
        <text class="v2-mv__price">¥{{ formatYuan(plan.priceAmountMinor) }}</text>
        <text class="v2-mv__meta">{{ t('trade.membership.planMeta', { days: plan.durationDays, bonus: plan.bonusQuota }) }}</text>
      </view>

      <button class="v2-mv__primary" :disabled="purchasing || !selectedPlan" @tap="purchase">
        {{ purchasing ? t('trade.membership.purchasing') : t('trade.membership.buyNow') }}
      </button>
      <text v-if="purchaseNotice" class="v2-mv__meta">{{ purchaseNotice }}</text>
      <text v-for="line in errorLines" :key="line" class="v2-mv__error">{{ line }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { useFontScale } from '../../shared/theme'

/**
 * V2 平行实现：二手会员（GET /secondhand/membership + POST /secondhand/membership/orders）
 * 与信用分（GET /secondhand/credit-score）。
 *
 * 口径（执行文档 §1.3/§4.3）：
 *  - 周期与价格全部来自后台配置（响应的 plans），页面不写死任何周期或价格；
 *  - 购买只创建支付意图（PaymentOrder），成功 ≠ 已开通：生效由渠道回调与 PAYMENT_SUCCEEDED 决定；
 *  - 信用分 sufficientData=false 时显示"暂无足够交易数据"，不把初始分当满分展示。
 */
import { computed, ref } from 'vue'
import { V2ApiError } from '../../services/api/client'
import { getCreditScore, getExpiryPreview, getMembership, purchaseMembership } from '../../services/api/trade'
import type { SecondhandCreditScore, SecondhandExpiryPreview, SecondhandMembershipView } from '../../services/api/trade'
import { errorTextOf, describePageError, type PageErrorKind } from '../../pages/shared/page-utils'
import FeigeErrorPhase from '../../pages/shared/FeigeErrorPhase.vue'

// weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（H5 由 theme.ts 写 documentElement）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

const PLAN_LABELS: Record<string, string> = {
  MONTHLY: '月度会员',
  QUARTERLY: '季度会员',
  SEMESTER: '学期会员',
  YEARLY: '年度会员',
}

const state = ref<'loading' | 'ready' | 'error'>('loading')
const errorText = ref('')
const errorKind = ref<PageErrorKind>('error')
const view = ref<SecondhandMembershipView | null>(null)
const credit = ref<SecondhandCreditScore | null>(null)
const expiryPreview = ref<SecondhandExpiryPreview | null>(null)

const selectedPlan = ref<string>('')
const purchasing = ref(false)
const purchaseNotice = ref('')
const errorLines = ref<string[]>([])

const purchasablePlans = computed(() => (view.value?.plans ?? []).filter((plan) => plan.enabled))
/** 当前生效权益：到期后服务端不再返回，前端不自行判断会员状态。 */
const entitlement = computed(() => view.value?.entitlement ?? null)

async function load(): Promise<void> {
  state.value = 'loading'
  errorText.value = ''
  try {
    const [membership, score, preview] = await Promise.all([getMembership(), getCreditScore(),
      getExpiryPreview().catch(() => null)])
    view.value = membership
    credit.value = score
    // 预览失败不挡会员页（纯提示性信息），如实置空
    expiryPreview.value = preview
    if (purchasablePlans.value.length > 0 && !selectedPlan.value) {
      selectedPlan.value = purchasablePlans.value[0]?.planCode ?? ''
    }
    state.value = 'ready'
  } catch (cause) {
    const info = describePageError(cause, '会员信息加载失败，请重试')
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
  return value.slice(0, 10)
}

async function purchase(): Promise<void> {
  if (purchasing.value || !selectedPlan.value) return
  purchasing.value = true
  purchaseNotice.value = ''
  errorLines.value = []
  try {
    const intent = await purchaseMembership({ planCode: selectedPlan.value as 'MONTHLY' | 'QUARTERLY' | 'SEMESTER' | 'YEARLY' })
    // 支付意图已建：状态以服务端为准（通常 PAYING），页面不假装已开通
    purchaseNotice.value = `支付意图已创建（单号 ${intent.id}，状态 ${intent.status ?? 'PAYING'}）。完成支付后会员自动生效。`
    await load()
  } catch (cause) {
    const lines = [errorTextOf(cause, '购买失败，请稍后重试')]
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

defineExpose({ state, errorText, view, entitlement, credit, expiryPreview, selectedPlan, purchasablePlans, load, purchase, formatYuan, formatDate })
</script>

<style lang="scss">
.v2-mv {
  min-height: 100vh;
  padding: 24rpx 28rpx calc(48rpx + env(safe-area-inset-bottom));
  box-sizing: border-box;
  background: var(--feige-bg);

  &__body { display: flex; flex-direction: column; }

  &__retry {
    margin: 8rpx auto 0; width: 240rpx;
  }

  &__card {
    background: var(--feige-surface);
    border: 1rpx solid var(--feige-border);
    border-radius: var(--feige-radius-lg);
    box-shadow: var(--feige-shadow-soft);
    padding: 30rpx;
    margin-bottom: 20rpx;
    display: flex;
    flex-direction: column;
    gap: 10rpx;
    transition: transform 120ms ease, border-color 120ms ease;

    &--active {
      border: 2rpx solid var(--feige-primary);
      background: var(--feige-primary-soft);
    }

    &--selected {
      border: 2rpx solid var(--feige-primary);
      box-shadow: 0 8rpx 24rpx rgba(79, 70, 229, 0.18);
      transform: translateY(-2rpx);
    }

    &:active { transform: scale(0.99); }
  }

  &__title {
    font-size: calc(30rpx * var(--feige-font-scale, 1));
    font-weight: 700;
    color: var(--feige-text);
  }

  &__section {
    font-size: calc(28rpx * var(--feige-font-scale, 1));
    font-weight: 700;
    color: var(--feige-text);
    margin: 16rpx 0 14rpx 6rpx;
  }

  &__plan-name {
    font-size: calc(30rpx * var(--feige-font-scale, 1));
    font-weight: 700;
    color: var(--feige-text);
  }

  &__price {
    font-size: calc(36rpx * var(--feige-font-scale, 1));
    color: #ef4444;
    font-weight: 700;
    font-variant-numeric: tabular-nums;
  }

  &__score {
    font-size: calc(48rpx * var(--feige-font-scale, 1));
    font-weight: 700;
    color: var(--feige-success);
    font-variant-numeric: tabular-nums;
  }

  &__meta {
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    color: var(--feige-text-tertiary);
    line-height: 1.6;
  }

  &__error {
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    color: var(--feige-danger);
    margin-top: 8rpx;
  }

  &__primary {
    margin-top: 20rpx;
    height: 92rpx;
    line-height: 92rpx;
    background: var(--feige-text);
    color: var(--feige-bg);
    border: 0;
    border-radius: var(--feige-radius-lg);
    font-size: calc(30rpx * var(--feige-font-scale, 1));
    font-weight: 600;
    &::after { border: 0; }
    &:active { transform: scale(0.98); }
    &[disabled] { opacity: 0.45; }
  }
}
</style>
