<template>
  <div class="v2-sh-profile">
    <el-card>
      <template #header>
        <span class="v2-sh-profile__title">{{ t('admin.v2.secondhandProfile.title') }}</span>
      </template>

      <el-alert
        class="v2-sh-profile__note"
        type="warning"
        :closable="false"
        :title="t('admin.v2.secondhandProfile.note')"
      />

      <el-form inline>
        <el-form-item :label="t('admin.v2.secondhandProfile.phoneLabel')">
          <el-input v-model="phone" :placeholder="t('admin.v2.secondhandProfile.phonePlaceholder')" style="width: 220px" maxlength="11" />
        </el-form-item>
        <el-form-item>
          <el-button :disabled="busy" @click="lookupByPhone">{{ t('admin.v2.secondhandProfile.lookupByPhone') }}</el-button>
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandProfile.userIdLabel')">
          <el-input v-model="userId" placeholder="UUIDv7" style="width: 340px" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandProfile.reasonLabel')">
          <el-input v-model="reason" :placeholder="t('admin.v2.secondhandProfile.reasonPlaceholder')" style="width: 320px" maxlength="200" />
        </el-form-item>
        <el-form-item>
          <el-button type="primary" :disabled="busy" @click="load">{{ t('admin.v2.secondhandProfile.viewProfile') }}</el-button>
        </el-form-item>
      </el-form>

      <p v-if="notice" class="v2-sh-profile__notice">{{ notice }}</p>

      <div v-if="phase === 'loading'" class="v2-sh-profile__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="phase === 'error'" class="v2-sh-profile__phase v2-sh-profile__phase--error">
        <p>{{ errorText }}</p>
      </div>
      <template v-else-if="profile">
        <h4>{{ t('admin.v2.secondhandProfile.identityTitle') }}</h4>
        <el-descriptions :column="3" border>
          <el-descriptions-item :label="t('admin.v2.secondhandProfile.userIdLabel')">{{ profile.identity.userId }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhandProfile.realNameLabel')">{{ profile.identity.displayName }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhandProfile.phoneLabel')">{{ profile.identity.phone || t('admin.v2.secondhandProfile.notRegistered') }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhandProfile.studentVerificationLabel')">
            <el-tag :type="verificationStatusTag(profile.verification)">
              {{ verificationStatusText(profile.verification) }}
            </el-tag>
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhandProfile.auditedAtLabel')">{{ formatRfc3339(profile.auditedAt) }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhandProfile.ratingLabel')">
            {{ ratingText }}
          </el-descriptions-item>
        </el-descriptions>

        <h4>{{ t('admin.v2.secondhandProfile.listingStatsTitle') }}</h4>
        <el-descriptions :column="5" border>
          <el-descriptions-item :label="t('admin.v2.secondhandProfile.statTotal')">{{ profile.listingStats.total }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhandProfile.statOnSale')">{{ profile.listingStats.onSale }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhandProfile.statReviewing')">{{ profile.listingStats.reviewing }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhandProfile.statRejected')">{{ profile.listingStats.rejected }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhandProfile.statSold')">{{ profile.listingStats.sold }}</el-descriptions-item>
        </el-descriptions>

        <h4>{{ t('admin.v2.secondhandProfile.orderStatsTitle') }}</h4>
        <el-descriptions :column="4" border>
          <el-descriptions-item :label="t('admin.v2.secondhandProfile.statBuyerTotal')">{{ profile.orderStats.buyerTotal }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhandProfile.statBuyerCompleted')">{{ profile.orderStats.buyerCompleted }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhandProfile.statSellerTotal')">{{ profile.orderStats.sellerTotal }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhandProfile.statSellerCompleted')">{{ profile.orderStats.sellerCompleted }}</el-descriptions-item>
        </el-descriptions>

        <h4>{{ t('admin.v2.secondhandProfile.allListingsTitle') }}</h4>
        <el-table :data="profile.listings" size="small">
          <el-table-column prop="id" :label="t('admin.v2.secondhandProfile.colListingId')" min-width="220" />
          <el-table-column prop="title" :label="t('admin.v2.common.colTitle')" min-width="200" />
          <el-table-column prop="state" :label="t('admin.v2.common.colState')" width="120">
            <template #default="{ row }">{{ mapText(LISTING_STATE_TEXT, row.state) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandProfile.colPublishedAt')" min-width="180">
            <template #default="{ row }">{{ formatRfc3339(row.createdAt) }}</template>
          </el-table-column>
        </el-table>
        <el-empty v-if="profile.listings.length === 0" :description="t('admin.v2.secondhandProfile.emptyListings')" />

        <h4>{{ t('admin.v2.secondhandProfile.recentListingsTitle') }}</h4>
        <el-table :data="profile.recentListings" size="small">
          <el-table-column prop="title" :label="t('admin.v2.common.colTitle')" min-width="200" />
          <el-table-column prop="state" :label="t('admin.v2.common.colState')" width="120">
            <template #default="{ row }">{{ mapText(LISTING_STATE_TEXT, row.state) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandProfile.colPublishedAt')" min-width="180">
            <template #default="{ row }">{{ formatRfc3339(row.createdAt) }}</template>
          </el-table-column>
        </el-table>

        <h4>{{ t('admin.v2.secondhandProfile.ordersTitle') }}</h4>
        <el-table :data="profile.orders" size="small">
          <el-table-column prop="orderNo" :label="t('admin.v2.secondhandProfile.colOrderNo')" width="160" />
          <el-table-column prop="role" :label="t('admin.v2.common.colRole')" width="100">
            <template #default="{ row }">{{ mapText(ORDER_ROLE_TEXT, row.role) }}</template>
          </el-table-column>
          <el-table-column prop="state" :label="t('admin.v2.common.colState')" width="140">
            <template #default="{ row }">{{ orderStateText(row.state) }}</template>
          </el-table-column>
          <el-table-column align="right" prop="amountMinor" :label="t('admin.v2.secondhandProfile.colAmountMinor')" width="120" />
          <el-table-column prop="pickupAddress" :label="t('admin.v2.secondhandProfile.colPickupAddress')" min-width="180" />
          <el-table-column prop="carrierCode" :label="t('admin.v2.secondhandProfile.colCarrierCode')" width="110" />
          <el-table-column prop="trackingNo" :label="t('admin.v2.secondhandProfile.colTrackingNo')" width="140" />
          <!-- 案号是管理端"订单处置"里裁决/执行的寻址键；案卷是密文列，订单列表下不了它，
               这里（授权档案视图）是它在页面内唯一的可发现来源，因此如实展示、方便复制 -->
          <el-table-column prop="arbitrationCaseId" :label="t('admin.v2.secondhandProfile.colArbitrationCaseId')" min-width="230" show-overflow-tooltip>
            <template #default="{ row }">{{ row.arbitrationCaseId || '—' }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colCreatedAt')" min-width="180">
            <template #default="{ row }">{{ formatRfc3339(row.createdAt) }}</template>
          </el-table-column>
        </el-table>

        <h4>{{ t('admin.v2.secondhandProfile.errandOrdersTitle') }}</h4>
        <el-table :data="profile.errandOrders" size="small">
          <el-table-column prop="id" :label="t('admin.v2.secondhandProfile.colOrderId')" min-width="220" />
          <el-table-column prop="role" :label="t('admin.v2.common.colRole')" width="110">
            <template #default="{ row }">{{ mapText(ERRAND_ROLE_TEXT, row.role) }}</template>
          </el-table-column>
          <el-table-column prop="state" :label="t('admin.v2.common.colState')" width="150">
            <template #default="{ row }">{{ orderStateText(row.state) }}</template>
          </el-table-column>
          <el-table-column prop="itemType" :label="t('admin.v2.secondhandProfile.colItemType')" width="110">
            <template #default="{ row }">{{ errandItemTypeText(row.itemType) }}</template>
          </el-table-column>
          <el-table-column prop="pickupPoint" :label="t('admin.v2.secondhandProfile.colPickupPoint')" min-width="160" />
          <el-table-column prop="deliverToPoint" :label="t('admin.v2.secondhandProfile.colDeliverToPoint')" min-width="160" />
          <el-table-column align="right" prop="itemValueMinor" :label="t('admin.v2.secondhandProfile.colItemValueMinor')" width="130" />
          <el-table-column :label="t('admin.v2.common.colCreatedAt')" min-width="180">
            <template #default="{ row }">{{ formatRfc3339(row.createdAt) }}</template>
          </el-table-column>
        </el-table>

        <h4>{{ t('admin.v2.secondhandProfile.imTitle') }}</h4>
        <el-alert type="info" :closable="false" :title="t('admin.v2.secondhandProfile.imNote')" />
        <div v-for="conversation in profile.conversations" :key="conversation.conversationId" class="v2-sh-profile__conversation">
          <strong>{{ t('admin.v2.secondhandProfile.listingRef', { id: conversation.listingId }) }}</strong>
          <el-table :data="conversation.messages" size="small">
            <el-table-column :label="t('admin.v2.secondhandProfile.colSentAt')" width="190">
              <template #default="{ row }">{{ formatRfc3339(row.sentAt) }}</template>
            </el-table-column>
            <el-table-column prop="readStatus" :label="t('admin.v2.secondhandProfile.colReadStatus')" width="100">
              <template #default="{ row }">{{ mapText(READ_STATUS_TEXT, row.readStatus) }}</template>
            </el-table-column>
            <el-table-column :label="t('admin.v2.secondhandProfile.colReadAt')" width="190">
              <template #default="{ row }">{{ formatRfc3339(row.readAt) }}</template>
            </el-table-column>
            <el-table-column prop="contentState" :label="t('admin.v2.secondhandProfile.colContentState')" width="110">
              <template #default="{ row }">{{ contentStateText(row.contentState) }}</template>
            </el-table-column>
          </el-table>
        </div>
        <el-empty v-if="profile.conversations.length === 0" :description="t('admin.v2.secondhandProfile.emptyConversations')" />

        <h4>{{ t('admin.v2.secondhandProfile.creditEventsTitle') }}</h4>
        <el-table :data="profile.creditEvents" size="small">
          <el-table-column prop="delta" :label="t('admin.v2.secondhandProfile.colDelta')" width="80" />
          <el-table-column prop="reasonCode" :label="t('admin.v2.secondhandProfile.colReasonCode')" width="180" />
          <el-table-column prop="sourceRef" :label="t('admin.v2.secondhandProfile.colSourceRef')" min-width="180" />
          <el-table-column :label="t('admin.v2.secondhandProfile.colOccurredAt')" width="180">
            <template #default="{ row }">{{ formatRfc3339(row.occurredAt) }}</template>
          </el-table-column>
        </el-table>
        <el-empty v-if="profile.creditEvents.length === 0" :description="t('admin.v2.secondhandProfile.emptyCreditEvents')" />

        <h4>{{ t('admin.v2.secondhandProfile.ratingsTitle') }}</h4>
        <el-empty v-if="!profile.ratings.available" :description="t('admin.v2.secondhandProfile.emptyRatings')" />
        <el-table v-else :data="profile.ratings.items" size="small">
          <el-table-column align="right" prop="score" :label="t('admin.v2.secondhandProfile.colScore')" width="80" />
          <el-table-column prop="role" :label="t('admin.v2.common.colRole')" width="100">
            <template #default="{ row }">{{ mapText(ORDER_ROLE_TEXT, row.role) }}</template>
          </el-table-column>
          <el-table-column prop="comment" :label="t('admin.v2.secondhandProfile.colComment')" min-width="240" />
          <el-table-column :label="t('admin.v2.secondhandProfile.colRatingAt')" width="180">
            <template #default="{ row }">{{ formatRfc3339(row.createdAt) }}</template>
          </el-table-column>
        </el-table>
      </template>
      <el-empty v-else-if="phase === 'ready'" :description="t('admin.v2.secondhandProfile.promptFill')" />
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { getSecondhandUserProfile, getUserRating, lookupSecondhandUserByPhone } from '@/v2/api/admin'
import type { SecondhandUserProfile } from '@/v2/api/admin'
import { presentError } from '@/v2/views/shared/errors'
import {
  verificationStatusText,
  verificationStatusTag,
  orderStateText,
  errandItemTypeText,
  contentStateText,
  formatRfc3339,
} from '@/v2/views/shared/format'

const { t } = useI18n()

/**
 * 好评率来自 V115 的用户域聚合（GET /users/{id}/rating）：档案里的 credit 是已下线的信用分，
 * ratings 是逐条明细，都不含好评率合计；取不到合计时显示"—"，不把缺数据说成"暂无评价"。
 */
const rating = ref<Awaited<ReturnType<typeof getUserRating>> | null>(null)

const ratingText = computed(() => {
  if (!profile.value) return '—'
  if (!rating.value) return '—'
  if (rating.value.totalCount <= 0) return t('admin.v2.growth.noRating')
  return t('admin.v2.growth.ratingValue', {
    rate: Math.round(rating.value.rate * 100),
    n: rating.value.totalCount,
  })
})

/**
 * 档案视图里直接摊给运营看的英文枚举，集中映射成中文。
 * 能复用 shared/format 的（认证态/订单态/跑腿物品类型/内容态）就复用；本视图独有的
 * 二手商品状态、订单/跑腿角色、消息已读态在这张本地表里登记。未登记的值原样直出
 * （与 shared/format 同口径），不替服务端编它写不出的说法。
 */
const LISTING_STATE_TEXT: Record<string, string> = {
  DRAFT: 'admin.v2.secondhandProfile.stateDraft',
  REVIEWING: 'admin.v2.secondhandReview.stateReviewing',
  ON_SALE: 'admin.v2.secondhandReview.stateOnSale',
  LOCKED: 'admin.v2.secondhandReview.stateLocked',
  SOLD: 'admin.v2.secondhandReview.stateSold',
  REMOVED: 'admin.v2.secondhandReview.stateRemoved',
  REJECTED: 'admin.v2.secondhandReview.stateRejected',
}
const ORDER_ROLE_TEXT: Record<string, string> = {
  BUYER: 'admin.v2.secondhandProfile.roleBuyer',
  SELLER: 'admin.v2.secondhandProfile.roleSeller',
}
const ERRAND_ROLE_TEXT: Record<string, string> = {
  PUBLISHER: 'admin.v2.secondhandProfile.rolePublisher',
  RIDER: 'admin.v2.secondhandProfile.roleRider',
}
const READ_STATUS_TEXT: Record<string, string> = {
  SENT: 'admin.v2.secondhandProfile.readSent',
  READ: 'admin.v2.secondhandProfile.readRead',
}

function mapText(map: Record<string, string>, value?: string): string {
  if (!value) return '—'
  return map[value] ? t(map[value]) : value
}

function errorTextOf(cause: unknown, fallback: string): string {
  return presentError(cause).text || fallback
}

const phase = ref<'ready' | 'loading' | 'error'>('ready')
const errorText = ref('')
const busy = ref(false)
const phone = ref('')
const userId = ref('')
const reason = ref('')
const profile = ref<SecondhandUserProfile | null>(null)

/** 前置校验提示（独立于 phase：校验失败不打断已加载的档案视图，只在表单下给可行动文案）。 */
const notice = ref('')

async function lookupByPhone(): Promise<void> {
  if (busy.value) return
  notice.value = ''
  // 前置校验失败不再静默返回（此前按钮可点、点了没反应）：给可行动的提示。
  if (!/^\d{11}$/.test(phone.value.trim())) {
    notice.value = t('admin.v2.secondhandProfile.phoneFormatInvalid')
    return
  }
  if (reason.value.trim().length < 4) {
    notice.value = t('admin.v2.secondhandProfile.reasonTooShort')
    return
  }
  busy.value = true
  phase.value = 'loading'
  errorText.value = ''
  try {
    const lookup = await lookupSecondhandUserByPhone(phone.value.trim(), reason.value.trim())
    // 换人查询先清掉上一份档案与好评率：表单马上要指向新用户，
    // 屏上却还挂着上一个人的完整画像（身份/订单/评价全串号），比空屏危险得多。
    profile.value = null
    rating.value = null
    userId.value = lookup.userId
    phase.value = 'ready'
  } catch (cause) {
    phase.value = 'error'
    errorText.value = errorTextOf(cause, t('admin.v2.secondhandProfile.phoneLookupFailed'))
  } finally {
    busy.value = false
  }
}

async function load(): Promise<void> {
  if (busy.value) return
  notice.value = ''
  if (!userId.value.trim()) {
    notice.value = t('admin.v2.secondhandProfile.userIdRequired')
    return
  }
  if (reason.value.trim().length < 4) {
    notice.value = t('admin.v2.secondhandProfile.reasonTooShort')
    return
  }
  busy.value = true
  phase.value = 'loading'
  errorText.value = ''
  try {
    const [profileResult, ratingResult] = await Promise.allSettled([
      getSecondhandUserProfile(userId.value.trim(), reason.value.trim()),
      getUserRating(userId.value.trim()),
    ])
    if (profileResult.status !== 'fulfilled') throw profileResult.reason
    profile.value = profileResult.value
    rating.value = ratingResult.status === 'fulfilled' ? ratingResult.value : null
    phase.value = 'ready'
  } catch (cause) {
    phase.value = 'error'
    errorText.value = errorTextOf(cause, t('admin.v2.secondhandProfile.profileLoadFailed'))
  } finally {
    busy.value = false
  }
}

defineExpose({ phase, errorText, notice, phone, userId, reason, profile, load, lookupByPhone })
</script>

<style scoped>
.v2-sh-profile__title {
  font-weight: 600;
}
.v2-sh-profile__note {
  margin-bottom: 16px;
}
.v2-sh-profile__notice {
  margin: 0 0 8px;
  color: var(--feige-warning, #b8860b);
  font-size: 13px;
}
.v2-sh-profile__phase {
  padding: 48px 0;
  text-align: center;
}
.v2-sh-profile__phase--error {
  color: var(--feige-danger-text);
}
.v2-sh-profile__conversation {
  margin-top: 16px;
}
</style>
