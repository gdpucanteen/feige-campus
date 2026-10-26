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
          <el-table-column :label="t('admin.v2.secondhandReview.colMedia')" width="90">
            <template #default="{ row }">
              <el-image
                v-if="row.mediaUrls && row.mediaUrls.length"
                class="v2-sh-review__thumb"
                :src="row.mediaUrls[0]"
                :preview-src-list="row.mediaUrls.filter(Boolean)"
                fit="cover"
                hide-on-click-modal
                preview-teleported
              />
              <span v-else class="v2-sh-review__thumb--none">—</span>
            </template>
          </el-table-column>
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
          <el-table-column :label="t('admin.v2.common.colActions')" width="260">
            <template #default="{ row }">
              <template v-if="row.state === 'REVIEWING'">
                <el-button size="small" type="primary" :disabled="busy" @click="openDecision(row as ListingRow, 'APPROVE')">
                  {{ t('admin.v2.secondhandReview.approveBtn') }}
                </el-button>
                <el-button size="small" type="danger" :disabled="busy" @click="openDecision(row as ListingRow, 'REJECT')">
                  {{ t('admin.v2.secondhandReview.rejectBtn') }}
                </el-button>
              </template>
              <el-button
                v-else-if="row.state === 'ON_SALE' || row.state === 'LOCKED'"
                size="small" type="warning" :disabled="busy"
                @click="openTakedown(row as ListingRow)"
              >
                {{ t('admin.v2.secondhandReview.takedownBtn') }}
              </el-button>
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
import { listSecondhandReviewQueue, reviewSecondhandListing, takedownSecondhandListing, getAdminMediaDownloadUrl } from '@/v2/api/admin'
import { presentError } from '@/v2/views/shared/errors'
import { SECONDHAND_LISTING_STATE_DOMAIN, formatMoneyMinor, formatRfc3339 } from '@/v2/views/shared/format'
import type { components } from '@api-schema'

const { t } = useI18n()

type Schemas = components['schemas']

/**
 * 审核队列行 = 契约行 `SecondhandListing` + 本页签发的媒体直链。
 * 此前本地复刻了整行（枚举放宽成 string、seller 内联成松形状），契约改格页面不会红，
 * `as unknown as` 又绕过类型检查。绑定契约后 `mediaUrls` 是唯一的本端增补字段，显式声明。
 */
type ListingRow = Schemas['SecondhandListing'] & {
  /** 已签发的媒体直链（缩略图 + 图集预览用）；解析失败或缺图时为空数组。 */
  mediaUrls?: string[]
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
 * 为每行签发媒体直链：审核队列原先只显示标题价格，运营看不到商品图。
 * 逐行把 mediaIds 换成短时效签名 URL（封面取 [0]，预览走整组）。单图签发失败不阻断列表，
 * 该图落空串即可。skipCache 拿新签名（旧的可能已临期）。
 */
async function attachMediaUrls(list: ListingRow[], generation: number): Promise<void> {
  await Promise.all(list.map(async (row) => {
    if (generation !== reloadGeneration) return
    if (!row.mediaIds?.length) { row.mediaUrls = []; return }
    row.mediaUrls = await Promise.all(row.mediaIds.map(async (mediaId) => {
      try {
        return (await getAdminMediaDownloadUrl(mediaId, { skipCache: true })).url
      } catch {
        return ''
      }
    }))
  }))
}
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
    rows.value = page.items
    nextCursor.value = page.nextCursor ?? null
    phase.value = 'ready'
    await attachMediaUrls(rows.value, generation)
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
    rows.value = [...rows.value, ...page.items]
    nextCursor.value = page.nextCursor ?? null
    await attachMediaUrls(rows.value, generation)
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

/** 管理员违规下架（V2 PM 审查 C 新增）：ON_SALE/LOCKED → REMOVED，必带理由。 */
async function openTakedown(row: ListingRow): Promise<void> {
  let reason: string
  try {
    const result = await ElMessageBox.prompt(
      t('admin.v2.secondhandReview.takedownMessage', { title: row.title }),
      t('admin.v2.secondhandReview.takedownConfirmTitle'),
      { inputPlaceholder: t('admin.v2.secondhandReview.takedownReasonPlaceholder'), inputPattern: /^.{4,200}$/, inputErrorMessage: t('admin.v2.secondhandReview.reasonLengthInvalid') },
    )
    reason = String(result.value ?? '').trim()
  } catch {
    return
  }
  busy.value = true
  try {
    await takedownSecondhandListing(row.id, { reason })
    await ElMessageBox.alert(t('admin.v2.secondhandReview.takedownToast'), t('admin.v2.secondhandReview.decidedTitle'))
    await reload()
  } catch (cause) {
    await ElMessageBox.alert(errorTextOf(cause, t('admin.v2.secondhandReview.takedownFailedToast')), t('admin.v2.secondhandReview.decisionFailedTitle'))
  } finally {
    busy.value = false
  }
}

defineExpose({ phase, errorText, rows, nextCursor, stateFilter, reload, loadMore, openDecision, openTakedown })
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
.v2-sh-review__thumb {
  width: 64px;
  height: 64px;
  border-radius: 6px;
  border: 1px solid #ebeef5;
}
.v2-sh-review__thumb--none {
  color: #bbb;
  font-size: 12px;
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
