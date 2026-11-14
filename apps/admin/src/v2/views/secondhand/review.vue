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
        <el-table v-loading="busy" :data="rows" class="v2-sh-review__table">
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
                <span class="v2-sh-review__item-meta">
                  <img v-if="sellerAvatar(row.seller)" :src="sellerAvatar(row.seller) ?? undefined"
                       class="v2-sh-review__anon-avatar" alt="" />
                  {{ t('admin.v2.secondhandReview.sellerPrefix', { seller: sellerLabel(row.seller) }) }}
                </span>
              </div>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colState')" width="110">
            <template #default="{ row }">{{ STATE_LABELS[row.state] ? t(STATE_LABELS[row.state]) : row.state }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandReview.colPublishedAt')" min-width="160">
            <template #default="{ row }">{{ formatRfc3339(row.createdAt) }}</template>
          </el-table-column>
          <el-table-column fixed="right" :label="t('admin.v2.common.colActions')" width="210"
                           class-name="v2-sh-review__actions-col">
            <template #default="{ row }">
              <el-button size="small" :disabled="busy" @click="openDetail(row as ListingRow)">
                {{ t('admin.v2.secondhandReview.actionDetail') }}
              </el-button>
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

    <el-drawer
      v-model="detailVisible"
      :title="t('admin.v2.secondhandReview.detailTitle')"
      size="720px"
      destroy-on-close
    >
      <div v-if="detailLoading" class="v2-sh-review__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="detailError" class="v2-sh-review__phase v2-sh-review__phase--error">
        <p>{{ detailError }}</p>
        <el-button @click="reloadDetail">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <template v-else-if="detail">
        <!-- 商品主体：全字段直读契约行，不在页面上再复刻一份形状 -->
        <el-descriptions :column="2" border size="small">
          <el-descriptions-item :label="t('admin.v2.common.colTitle')" :span="2">
            {{ detail.listing.title }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhandReview.detailSeller')">
            <img v-if="sellerAvatar(detail.listing.seller)" :src="sellerAvatar(detail.listing.seller) ?? undefined"
                 class="v2-sh-review__anon-avatar" alt="" />
            {{ sellerLabel(detail.listing.seller) }}
            <el-tag v-if="detail.listing.anonymous" size="small" type="info">
              {{ t('admin.v2.secondhandReview.tagAnonymous') }}
            </el-tag>
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.common.colVerification')">
            {{ detail.listing.seller.verification || t('admin.v2.common.notSet') }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhandReview.detailPrice')">
            {{ formatMoneyMinor(detail.listing.priceAmountMinor) }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhandReview.detailOriginalPrice')">
            {{ detail.listing.originalPriceMinor != null ? formatMoneyMinor(detail.listing.originalPriceMinor) : t('admin.v2.secondhandReview.detailNoValue') }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhandReview.detailCondition')">
            {{ CONDITION_LABELS[detail.listing.conditionLevel ?? ''] ? t(CONDITION_LABELS[detail.listing.conditionLevel ?? '']) : detail.listing.conditionLevel }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhandReview.detailCategory')">
            {{ detail.listing.category || t('admin.v2.secondhandReview.detailNoValue') }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.common.colState')">
            {{ STATE_LABELS[detail.listing.state] ? t(STATE_LABELS[detail.listing.state]) : detail.listing.state }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhandReview.detailViewCount')">
            {{ detail.listing.viewCount ?? 0 }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhandReview.detailTradeMode')">
            {{ tradeModeLabel(detail.listing.tradeMode) }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhandReview.detailTradeLocation')">
            {{ detail.listing.tradeLocation || t('admin.v2.secondhandReview.detailNoValue') }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhandReview.detailContactPolicy')">
            {{ contactPolicyLabel(detail.listing.contactPolicy) }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhandReview.detailEscrow')">
            {{ detail.listing.escrowSupported ? t('admin.v2.secondhandReview.escrowYes') : t('admin.v2.secondhandReview.detailNoValue') }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhandReview.detailCreatedAt')">
            {{ formatRfc3339(detail.listing.createdAt) }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhandReview.detailUpdatedAt')">
            {{ detail.listing.updatedAt ? formatRfc3339(detail.listing.updatedAt) : t('admin.v2.secondhandReview.detailNoValue') }}
          </el-descriptions-item>
        </el-descriptions>

        <h4 class="v2-sh-review__section">{{ t('admin.v2.secondhandReview.detailDescription') }}</h4>
        <p class="v2-sh-review__desc">{{ detail.listing.description || t('admin.v2.secondhandReview.detailNoValue') }}</p>

        <h4 class="v2-sh-review__section">{{ t('admin.v2.secondhandReview.detailMedia') }}</h4>
        <div v-if="detailMediaUrls.length" class="v2-sh-review__gallery">
          <el-image
            v-for="(url, index) in detailMediaUrls"
            :key="url || index"
            class="v2-sh-review__gallery-img"
            :src="url"
            :preview-src-list="detailMediaUrls.filter(Boolean)"
            :initial-index="index"
            fit="cover"
            hide-on-click-modal
            preview-teleported
          />
        </div>
        <p v-else class="v2-sh-review__desc">{{ t('admin.v2.secondhandReview.detailNoValue') }}</p>

        <h4 class="v2-sh-review__section">
          {{ t('admin.v2.secondhandReview.detailComments', { count: detail.comments.length }) }}
        </h4>
        <el-table v-if="detail.comments.length" :data="detail.comments" size="small">
          <el-table-column :label="t('admin.v2.secondhandReview.commentAuthor')" min-width="150">
            <template #default="{ row }">
              <span class="v2-sh-review__comment-author">{{ row.authorId }}</span>
              <el-tag v-if="row.anonymous" size="small" type="info">
                {{ t('admin.v2.secondhandReview.commentAnonymous') }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colBody')" min-width="240">
            <template #default="{ row }"><span class="v2-sh-review__comment-body">{{ row.body }}</span></template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colVerification')" width="120">
            <template #default="{ row }">{{ row.verification || t('admin.v2.common.notSet') }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colCreatedAt')" width="160">
            <template #default="{ row }">{{ formatRfc3339(row.createdAt) }}</template>
          </el-table-column>
          <el-table-column fixed="right" :label="t('admin.v2.common.colActions')" width="90">
            <template #default="{ row }">
              <el-button size="small" type="danger" :disabled="commentBusy" @click="openDeleteComment(row)">
                {{ t('admin.v2.secondhandReview.commentDeleteBtn') }}
              </el-button>
            </template>
          </el-table-column>
        </el-table>
        <p v-else class="v2-sh-review__desc">{{ t('admin.v2.secondhandReview.detailCommentsEmpty') }}</p>
        <div v-if="detail.commentsHasMore" class="v2-sh-review__more">
          <el-button :disabled="commentBusy" @click="loadMoreComments">
            {{ t('admin.v2.secondhandReview.commentsMore') }}
          </el-button>
        </div>
      </template>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
/**
 * 二手商品审核队列（GET /admin/secondhand/listings + POST .../{id}/review，V43）。
 * 决策恰好一次在服务端（状态 CAS）；审核说明两种决策都必填（驳回理由展示给卖家）。
 */
import { onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  adminDeleteListingComment,
  getAdminSecondhandListingDetail,
  getAdminMediaDownloadUrl,
  listSecondhandReviewQueue,
  reviewSecondhandListing,
  takedownSecondhandListing,
} from '@/v2/api/admin'
import type { AdminSecondhandListingDetail } from '@/v2/api/admin'
import { presentError } from '@/v2/views/shared/errors'
import { anonymousAvatarSrc, anonNameOr, isAnonAuthor } from '@/v2/views/shared/anonymous-display'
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

/** 匿名卖家：persona 昵称在前、真实昵称/ID 在后；非匿名卖家一字不改。 */
function sellerLabel(seller: ListingRow['seller'] | null | undefined): string {
  const real = seller?.handle || seller?.authorId || ''
  if (!isAnonAuthor(seller)) return real
  return `${anonNameOr(seller, t('admin.v2.secondhandReview.tagAnonymous'))} · ${real}`
}

function sellerAvatar(seller: ListingRow['seller'] | null | undefined): string | null {
  return isAnonAuthor(seller) ? anonymousAvatarSrc(seller?.anonymousAvatar) : null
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

// ---------------------------------------------------------------- 详情抽屉（2026-11-07）
// 队列只能看行；时间线/档案里点开一件商品时此前无端点可走。抽屉直读单条详情 + 留言首屏，
// 留言删除的入口也在这里（服务端 adminDeleteComment 早已存在，此前没有页面可达）。
const detailVisible = ref(false)
const detailLoading = ref(false)
const detailError = ref('')
const detailId = ref('')
const detail = ref<AdminSecondhandListingDetail | null>(null)
const detailMediaUrls = ref<string[]>([])
const commentBusy = ref(false)
/** 详情请求代次：换商品/重试时旧响应迟到不得覆盖新抽屉。 */
let detailGeneration = 0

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

// ---------------------------------------------------------------- 详情 / 留言治理

function tradeModeLabel(value: string | null | undefined): string {
  const map: Record<string, string> = {
    F2F: 'admin.v2.secondhandReview.tradeModeF2F',
    EXPRESS: 'admin.v2.secondhandReview.tradeModeExpress',
    EXPRESS_PAID: 'admin.v2.secondhandReview.tradeModeExpressPaid',
  }
  if (!value) return t('admin.v2.secondhandReview.detailNoValue')
  return map[value] ? t(map[value]) : value
}

function contactPolicyLabel(value: string | null | undefined): string {
  const map: Record<string, string> = {
    DM_ONLY: 'admin.v2.secondhandReview.contactPolicyDmOnly',
    DM_OR_VERIFY: 'admin.v2.secondhandReview.contactPolicyDmOrVerify',
  }
  if (!value) return t('admin.v2.secondhandReview.detailNoValue')
  return map[value] ? t(map[value]) : value
}

/** 逐张签发媒体直链（与队列缩略图同一口径：单张失败落空串，不阻断详情）。 */
async function signDetailMedia(mediaIds: string[] | undefined): Promise<string[]> {
  if (!mediaIds?.length) return []
  return Promise.all(mediaIds.map(async (mediaId) => {
    try {
      return (await getAdminMediaDownloadUrl(mediaId, { skipCache: true })).url
    } catch {
      return ''
    }
  }))
}

async function openDetail(row: ListingRow): Promise<void> {
  detailId.value = row.id
  detail.value = null
  detailError.value = ''
  detailMediaUrls.value = []
  detailVisible.value = true
  await reloadDetail()
}

async function reloadDetail(): Promise<void> {
  if (!detailId.value) return
  const generation = ++detailGeneration
  detailLoading.value = true
  detailError.value = ''
  try {
    const response = await getAdminSecondhandListingDetail(detailId.value, { limit: 20 })
    if (generation !== detailGeneration) return
    detail.value = response
    detailMediaUrls.value = await signDetailMedia(response.listing.mediaIds)
  } catch (cause) {
    if (generation !== detailGeneration) return
    // 失败就把 detail 置空：不拿列表行冒充详情（列表行没有描述/留言/交易口径）
    detail.value = null
    detailError.value = errorTextOf(cause, t('admin.v2.secondhandReview.detailLoadFailed'))
  } finally {
    if (generation === detailGeneration) detailLoading.value = false
  }
}

async function loadMoreComments(): Promise<void> {
  const cursor = detail.value?.commentsNextCursor
  if (!cursor || commentBusy.value) return
  const generation = detailGeneration
  commentBusy.value = true
  try {
    const response = await getAdminSecondhandListingDetail(detailId.value, { limit: 20, cursor })
    if (generation !== detailGeneration || !detail.value) return
    detail.value = {
      ...response,
      comments: [...detail.value.comments, ...response.comments],
    }
  } catch (cause) {
    if (generation !== detailGeneration) return
    await ElMessageBox.alert(errorTextOf(cause, t('admin.v2.secondhandReview.detailLoadFailed')),
      t('admin.v2.secondhandReview.noticeTitle'))
  } finally {
    if (generation === detailGeneration) commentBusy.value = false
  }
}

/** 删除违规留言：理由必填（4~200 字），软删由服务端幂等裁决；成功后重读详情让列表即刻收敛。 */
async function openDeleteComment(comment: AdminSecondhandListingDetail['comments'][number]): Promise<void> {
  let reason: string
  try {
    const result = await ElMessageBox.prompt(
      t('admin.v2.secondhandReview.commentDeleteMessage'),
      t('admin.v2.secondhandReview.commentDeleteTitle'),
      {
        inputPlaceholder: t('admin.v2.secondhandReview.commentDeleteReasonPlaceholder'),
        inputPattern: /^.{4,200}$/,
        inputErrorMessage: t('admin.v2.secondhandReview.commentDeleteInvalid'),
      },
    )
    reason = String(result.value ?? '').trim()
  } catch {
    return
  }
  commentBusy.value = true
  try {
    await adminDeleteListingComment(comment.id, reason)
    ElMessage.success(t('admin.v2.secondhandReview.commentDeletedToast'))
    await reloadDetail()
  } catch (cause) {
    await ElMessageBox.alert(errorTextOf(cause, t('admin.v2.secondhandReview.commentDeleteFailed')),
      t('admin.v2.secondhandReview.noticeTitle'))
  } finally {
    commentBusy.value = false
  }
}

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

defineExpose({
  phase, errorText, rows, nextCursor, stateFilter, reload, loadMore, openDecision, openTakedown,
  detailVisible, detailLoading, detailError, detailId, detail, detailMediaUrls, commentBusy,
  openDetail, reloadDetail, loadMoreComments, openDeleteComment,
})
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
  color: var(--feige-danger-text);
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
  border: 1px solid var(--feige-border-color);
}
.v2-sh-review__thumb--none {
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-sh-review__item-title {
  font-weight: 600;
}
.v2-sh-review__item-meta {
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-sh-review__anon-avatar {
  width: 16px;
  height: 16px;
  border-radius: 50%;
  vertical-align: -3px;
  margin-right: 4px;
}
.v2-sh-review__done {
  color: var(--feige-text-secondary);
  font-size: 12px;
}
/* 210px 单行：详情 + 通过/驳回（或下架）刚好一排，不再用 330px 盖住发布时间。 */
.v2-sh-review__table :deep(.v2-sh-review__actions-col .cell) {
  white-space: nowrap;
  padding: 6px 8px;
}
.v2-sh-review__table :deep(.v2-sh-review__actions-col .cell .el-button) {
  margin: 0 0 0 6px;
  padding: 5px 9px;
}
.v2-sh-review__table :deep(.v2-sh-review__actions-col .cell .el-button:first-child) {
  margin-left: 0;
}
.v2-sh-review__more {
  margin-top: 12px;
  text-align: center;
}
.v2-sh-review__section {
  margin: 20px 0 8px;
  font-weight: 600;
  font-size: 14px;
}
.v2-sh-review__desc {
  margin: 0;
  white-space: pre-wrap;
  color: var(--feige-text-secondary);
  font-size: 13px;
  line-height: 1.6;
}
.v2-sh-review__gallery {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.v2-sh-review__gallery-img {
  width: 96px;
  height: 96px;
  border-radius: 6px;
  border: 1px solid var(--feige-border-color);
}
.v2-sh-review__comment-author {
  margin-right: 6px;
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: 12px;
  color: var(--feige-text-secondary);
  word-break: break-all;
}
.v2-sh-review__comment-body {
  white-space: pre-wrap;
  word-break: break-word;
}
</style>
