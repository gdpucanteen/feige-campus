<template>
  <div class="v2-sh-review">
    <el-card>
      <template #header>
        <div class="v2-sh-review__bar">
          <span class="v2-sh-review__title">{{ t('admin.v2.secondhandReview.title') }}</span>
          <div>
            <el-radio-group v-model="stateFilter" :disabled="busy" @change="reload">
              <!-- 值域从契约派生的 domain 渲染：手写按钮会漏态（LOCKED/SOLD 就这样漏过） -->
              <el-radio-button v-for="value in SECONDHAND_LISTING_STATE_DOMAIN" :key="value" :value="value">
                {{ STATE_LABELS[value] ? t(STATE_LABELS[value]) : value }}
              </el-radio-button>
            </el-radio-group>
            <el-button :disabled="busy" @click="reload">{{ t('admin.v2.common.refresh') }}</el-button>
          </div>
        </div>
      </template>

      <el-alert
        class="v2-sh-review__note"
        type="info"
        :closable="false"
        :title="t('admin.v2.secondhandReview.note')"
      />

      <div v-if="phase === 'loading'" class="v2-sh-review__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="phase === 'error'" class="v2-sh-review__phase v2-sh-review__phase--error">
        <p>{{ errorText }}</p>
        <el-button @click="reload">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <template v-else>
        <el-table v-loading="busy" :data="rows">
          <el-table-column :label="t('admin.v2.secondhandReview.colListing')" min-width="220">
            <template #default="{ row }">
              <div class="v2-sh-review__item">
                <span class="v2-sh-review__item-title">{{ row.title }}</span>
                <span class="v2-sh-review__item-meta">
                  {{ formatMoneyMinor(row.priceAmountMinor) }} · {{ CONDITION_LABELS[row.conditionLevel] ? t(CONDITION_LABELS[row.conditionLevel]) : row.conditionLevel }}
                  <el-tag v-if="row.anonymous" size="small" type="info">{{ t('admin.v2.secondhandReview.tagAnonymous') }}</el-tag>
                </span>
                <span class="v2-sh-review__item-meta">{{ t('admin.v2.secondhandReview.sellerPrefix', { seller: row.seller?.handle || row.seller?.authorId }) }}</span>
              </div>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colState')" width="110">
            <template #default="{ row }">{{ STATE_LABELS[row.state] ? t(STATE_LABELS[row.state]) : row.state }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandReview.colPublishedAt')" min-width="160">
            <template #default="{ row }">{{ formatRfc3339(row.createdAt) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colActions')" width="200">
            <template #default="{ row }">
              <template v-if="row.state === 'REVIEWING'">
                <el-button size="small" type="primary" :disabled="busy" @click="openDecision(row as ListingRow, 'APPROVE')">
                  {{ t('admin.v2.secondhandReview.approveBtn') }}
                </el-button>
                <el-button size="small" type="danger" :disabled="busy" @click="openDecision(row as ListingRow, 'REJECT')">
                  {{ t('admin.v2.secondhandReview.rejectBtn') }}
                </el-button>
              </template>
              <span v-else class="v2-sh-review__done">{{ t('admin.v2.secondhandReview.done') }}</span>
            </template>
          </el-table-column>
        </el-table>
        <div v-if="nextCursor" class="v2-sh-review__more">
          <el-button :disabled="busy" @click="loadMore">{{ t('admin.v2.common.loadMore') }}</el-button>
        </div>
        <el-empty v-if="rows.length === 0 && phase === 'ready'" :description="t('admin.v2.secondhandReview.emptyListings')" />
      </template>
    </el-card>
  </div>
</template>

<script setup lang="ts">
/**
 * 二手商品审核队列（GET /admin/secondhand/listings + POST .../{id}/review，V43）。
 * 决策恰好一次在服务端（状态 CAS）；审核说明两种决策都必填（驳回理由展示给卖家）。
 */
import { onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessageBox } from 'element-plus'
import { listSecondhandReviewQueue, reviewSecondhandListing } from '@/v2/api/admin'
import { presentError } from '@/v2/views/shared/errors'
import { SECONDHAND_LISTING_STATE_DOMAIN, formatMoneyMinor, formatRfc3339 } from '@/v2/views/shared/format'

const { t } = useI18n()

type ListingRow = {
  id: string
  title: string
  state: string
  anonymous?: boolean
  priceAmountMinor: number
  conditionLevel: string
  createdAt?: string
  seller?: { authorId?: string; handle?: string }
}

function errorTextOf(cause: unknown, fallback: string): string {
  return presentError(cause).text || fallback
}

const phase = ref<'loading' | 'ready' | 'error'>('loading')
const errorText = ref('')
const busy = ref(false)
const stateFilter = ref('REVIEWING')
/** 状态与成色都不把后端枚原本样摊给运营：词表与筛选值域同源，改枚举时这里红而不是静默外显。 */
const STATE_LABELS: Record<string, string> = {
  REVIEWING: 'admin.v2.secondhandReview.stateReviewing', ON_SALE: 'admin.v2.secondhandReview.stateOnSale', LOCKED: 'admin.v2.secondhandReview.stateLocked', SOLD: 'admin.v2.secondhandReview.stateSold', REMOVED: 'admin.v2.secondhandReview.stateRemoved', REJECTED: 'admin.v2.secondhandReview.stateRejected',
}
const CONDITION_LABELS: Record<string, string> = {
  NEW: 'admin.v2.secondhandReview.conditionNew', LIKE_NEW: 'admin.v2.secondhandReview.conditionLikeNew', GOOD: 'admin.v2.secondhandReview.conditionGood', FAIR: 'admin.v2.secondhandReview.conditionFair', BROKEN: 'admin.v2.secondhandReview.conditionBroken',
}
const rows = ref<ListingRow[]>([])
const nextCursor = ref<string | null>(null)
/**
 * 请求代次令牌：reload/loadMore 共用。快速切筛选时，先发的旧档响应会**迟到**——
 * 无令牌就会按到达顺序覆盖 rows，出现「列表是旧档、标签已是新档」的错档渲染，
 * 运营可能对错档商品点"通过上架"。令牌保证只有最新一次请求的结果被采纳。
 */
let reloadGeneration = 0

async function reload(): Promise<void> {
  const generation = ++reloadGeneration
  phase.value = 'loading'
  errorText.value = ''
  // 置 busy：筛选按钮与刷新按钮据此禁用，杜绝在途时的第二次并发 reload。
  busy.value = true
  try {
    const page = await listSecondhandReviewQueue({ limit: 20, state: stateFilter.value as 'REVIEWING' })
    if (generation !== reloadGeneration) return
    rows.value = page.items as unknown as ListingRow[]
    nextCursor.value = page.nextCursor ?? null
    phase.value = 'ready'
  } catch (cause) {
    if (generation !== reloadGeneration) return
    phase.value = 'error'
    errorText.value = errorTextOf(cause, t('admin.v2.secondhandReview.loadFailed'))
  } finally {
    if (generation === reloadGeneration) busy.value = false
  }
}

async function loadMore(): Promise<void> {
  if (!nextCursor.value || busy.value) return
  const generation = reloadGeneration
  busy.value = true
  try {
    const page = await listSecondhandReviewQueue({
      limit: 20, cursor: nextCursor.value, state: stateFilter.value as 'REVIEWING',
    })
    // 期间发生过 reload（切了筛选）=> 本页是旧档的续页，丢弃，不能追加到新档列表上。
    if (generation !== reloadGeneration) return
    rows.value = [...rows.value, ...(page.items as unknown as ListingRow[])]
    nextCursor.value = page.nextCursor ?? null
  } catch (cause) {
    if (generation !== reloadGeneration) return
    await ElMessageBox.alert(errorTextOf(cause, t('admin.v2.secondhandReview.loadMoreFailed')), t('admin.v2.secondhandReview.noticeTitle'))
  } finally {
    if (generation === reloadGeneration) busy.value = false
  }
}

async function openDecision(row: ListingRow, decision: 'APPROVE' | 'REJECT'): Promise<void> {
  const title = decision === 'APPROVE' ? t('admin.v2.secondhandReview.approveConfirmTitle') : t('admin.v2.secondhandReview.rejectConfirmTitle')
  const placeholder = decision === 'APPROVE' ? t('admin.v2.secondhandReview.approveReasonPlaceholder') : t('admin.v2.secondhandReview.rejectReasonPlaceholder')
  let reason: string
  try {
    const result = await ElMessageBox.prompt(
      t('admin.v2.secondhandReview.decisionMessage', {
        title: row.title,
        seller: decision === 'REJECT' ? t('admin.v2.secondhandReview.shownToSeller') : '',
      }),
      title,
      { inputPlaceholder: placeholder, inputPattern: /^.{4,200}$/, inputErrorMessage: t('admin.v2.secondhandReview.reasonLengthInvalid') },
    )
    reason = String(result.value ?? '').trim()
  } catch {
    return
  }
  busy.value = true
  try {
    await reviewSecondhandListing(row.id, { decision, reason })
    await ElMessageBox.alert(decision === 'APPROVE' ? t('admin.v2.secondhandReview.approvedToast') : t('admin.v2.secondhandReview.rejectedToast'), t('admin.v2.secondhandReview.decidedTitle'))
    await reload()
  } catch (cause) {
    await ElMessageBox.alert(errorTextOf(cause, t('admin.v2.secondhandReview.decisionFailedToast')), t('admin.v2.secondhandReview.decisionFailedTitle'))
  } finally {
    busy.value = false
  }
}

onMounted(() => { void reload() })

defineExpose({ phase, errorText, rows, nextCursor, stateFilter, reload, loadMore, openDecision })
</script>

<style scoped>
.v2-sh-review__bar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
}
.v2-sh-review__title {
  font-weight: 600;
}
.v2-sh-review__note {
  margin-bottom: 16px;
}
.v2-sh-review__phase {
  padding: 48px 0;
  text-align: center;
}
.v2-sh-review__phase--error {
  color: #c0392b;
}
.v2-sh-review__item {
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.v2-sh-review__item-title {
  font-weight: 600;
}
.v2-sh-review__item-meta {
  color: #888;
  font-size: 12px;
}
.v2-sh-review__done {
  color: #999;
  font-size: 12px;
}
.v2-sh-review__more {
  margin-top: 12px;
  text-align: center;
}
</style>
