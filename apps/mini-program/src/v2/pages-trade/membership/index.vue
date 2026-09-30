<template>
  <view class="v2-mv">
    <view v-if="state === 'loading'" class="v2-mv__phase">加载中…</view>

    <view v-else-if="state === 'error'" class="v2-mv__phase v2-mv__phase--error">
      <text>{{ errorText }}</text>
      <button class="v2-mv__retry" @tap="load">重试</button>
    </view>

    <view v-else class="v2-mv__body">
      <!-- 当前权益：到期即不展示（服务端按时间判定），前端不做会员状态推导 -->
      <view v-if="entitlement" class="v2-mv__card v2-mv__card--active">
        <text class="v2-mv__title">{{ PLAN_LABELS[entitlement.planCode] ?? entitlement.planCode }}会员生效中</text>
        <text class="v2-mv__meta">有效期至 {{ formatDate(entitlement.expiresAt) }}</text>
      </view>
      <view v-else class="v2-mv__card">
        <text class="v2-mv__title">当前无生效会员</text>
        <text class="v2-mv__meta">会员提供更高在线商品额度与权益，到期不静默删除商品。</text>
      </view>

      <!-- 到期影响预览（§8.8 提前通知）：无会员不展示；KEEP_ALL 恒无受影响清单 -->
      <view v-if="expiryPreview && expiryPreview.membershipExpiresAt !== '1970-01-01T00:00:00Z'"
            class="v2-mv__card">
        <text class="v2-mv__title">到期影响预览</text>
        <text class="v2-mv__meta">会员到期后免费额度 {{ expiryPreview.freeQuotaAfterExpiry }} 件，当前在线
          {{ expiryPreview.onlineCount }} 件</text>
        <text v-if="expiryPreview.strategy === 'KEEP_ALL'" class="v2-mv__meta">
          超额商品将全部保留（停止新增发布，不静默删除）。
        </text>
        <template v-else>
          <text class="v2-mv__meta">
            到期后按策略从旧到新下架 {{ expiryPreview.affected.length }} 件（交易占用除外）。
          </text>
          <text v-for="item in expiryPreview.affected" :key="item.id" class="v2-mv__meta">
            · {{ item.title }}
          </text>
        </template>
      </view>

      <!-- 信用分：与买家评价分开展示；数据不足显示提示而不是初始分 -->
      <view class="v2-mv__card">
        <text class="v2-mv__title">二手信用分</text>
        <text v-if="credit" class="v2-mv__score">{{ credit.sufficientData ? credit.score : '暂无足够交易数据' }}</text>
        <text v-else class="v2-mv__meta">加载中…</text>
      </view>

      <text class="v2-mv__section">会员套餐</text>
      <view
        v-for="plan in purchasablePlans"
        :key="plan.planCode"
        class="v2-mv__card v2-mv__card--plan"
        :class="{ 'v2-mv__card--selected': selectedPlan === plan.planCode }"
        @tap="selectedPlan = plan.planCode"
      >
        <text class="v2-mv__plan-name">{{ PLAN_LABELS[plan.planCode] ?? plan.planCode }}</text>
        <text class="v2-mv__price">¥{{ formatYuan(plan.priceAmountMinor) }}</text>
        <text class="v2-mv__meta">时长 {{ plan.durationDays }} 天 · 在线额度 +{{ plan.bonusQuota }} 件</text>
      </view>

      <button class="v2-mv__primary" :disabled="purchasing || !selectedPlan" @tap="purchase">
        {{ purchasing ? '创建支付中…' : '立即购买' }}
      </button>
      <text v-if="purchaseNotice" class="v2-mv__meta">{{ purchaseNotice }}</text>
      <text v-for="line in errorLines" :key="line" class="v2-mv__error">{{ line }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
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
import { errorTextOf } from '../../pages/shared/page-utils'

const PLAN_LABELS: Record<string, string> = {
  MONTHLY: '月度会员',
  QUARTERLY: '季度会员',
  SEMESTER: '学期会员',
  YEARLY: '年度会员',
}

const state = ref<'loading' | 'ready' | 'error'>('loading')
const errorText = ref('')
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
    state.value = 'error'
    errorText.value = errorTextOf(cause, '会员信息加载失败，请重试')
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
  padding: 24rpx;
  box-sizing: border-box;
  background: #f6f7fb;

  &__phase {
    padding: 96rpx 32rpx;
    text-align: center;
    color: #666;

    &--error {
      color: #c0392b;
    }
  }

  &__retry {
    margin-top: 24rpx;
  }

  &__card {
    background: #fff;
    border-radius: 16rpx;
    padding: 28rpx;
    margin-bottom: 20rpx;
    display: flex;
    flex-direction: column;
    gap: 8rpx;

    &--active {
      border: 2rpx solid #2f80ed;
    }

    &--selected {
      border: 2rpx solid #2f80ed;
    }
  }

  &__title {
    font-size: 30rpx;
    font-weight: 600;
  }

  &__section {
    font-size: 28rpx;
    font-weight: 600;
    color: #333;
    margin: 12rpx 0 8rpx 8rpx;
  }

  &__plan-name {
    font-size: 30rpx;
    font-weight: 600;
  }

  &__price {
    font-size: 34rpx;
    color: #e67e22;
    font-weight: 600;
  }

  &__score {
    font-size: 44rpx;
    font-weight: 700;
    color: #27ae60;
  }

  &__meta {
    font-size: 24rpx;
    color: #888;
  }

  &__error {
    font-size: 24rpx;
    color: #c0392b;
    margin-top: 8rpx;
  }

  &__primary {
    margin-top: 16rpx;
    background: #2f80ed;
    color: #fff;
  }
}
</style>
