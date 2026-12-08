<template>
  <div class="v2-comments">
    <header class="comments-hero">
      <div class="comments-hero__main">
        <span class="comments-hero__eyebrow">{{ t('admin.v2.comments.eyebrow') }}</span>
        <h1 class="comments-hero__title">{{ t('admin.v2.comments.title') }}</h1>
        <p class="comments-hero__subtitle">{{ t('admin.v2.comments.subtitle') }}</p>
      </div>
      <div class="comments-hero__facts">
        <div class="comments-fact">
          <span>{{ t('admin.v2.comments.factLoaded') }}</span>
          <strong>{{ rows.length }}</strong>
        </div>
        <div class="comments-fact">
          <span>{{ t('admin.v2.comments.factScope') }}</span>
          <strong>{{ t('admin.v2.comments.factScopeValue') }}</strong>
        </div>
      </div>
    </header>

    <section class="comments-search">
      <el-radio-group v-model="mode" size="small" @change="onModeChange">
        <el-radio-button value="content">{{ t('admin.v2.comments.byContent') }}</el-radio-button>
        <el-radio-button value="author">{{ t('admin.v2.comments.byAuthor') }}</el-radio-button>
      </el-radio-group>
      <el-input
        v-model="keyword"
        class="comments-search__input"
        clearable
        :placeholder="mode === 'content' ? t('admin.v2.comments.contentPlaceholder') : t('admin.v2.comments.authorPlaceholder')"
        @keyup.enter="search"
      />
      <el-button type="primary" :loading="loading" @click="search">
        {{ t('admin.v2.comments.search') }}
      </el-button>
      <span class="comments-search__hint">{{ t('admin.v2.comments.uuidHint') }}</span>
    </section>

    <p v-if="!keyword.trim() && !rows.length" class="comments-note">{{ t('admin.v2.comments.idle') }}</p>
    <p v-else-if="errorText" class="comments-error">{{ errorText }}</p>

    <el-table v-else v-loading="loading" :data="rows" class="comments-table" empty-text="—">
      <el-table-column :label="t('admin.v2.comments.colBody')" min-width="320">
        <template #default="{ row }">
          <div class="comments-body">
            <span class="comments-body__text">{{ row.body || '—' }}</span>
            <span v-if="row.parentId" class="comments-body__reply">{{ t('admin.v2.comments.replyTag') }}</span>
          </div>
        </template>
      </el-table-column>
      <el-table-column :label="t('admin.v2.comments.colAuthor')" width="190">
        <template #default="{ row }">
          <span class="comments-mono">{{ shortId(row.authorId) }}</span>
          <el-tag v-if="row.anonymous" size="small" type="info" class="comments-anon">
            {{ t('admin.v2.comments.anonymous') }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column :label="t('admin.v2.comments.colContent')" width="160">
        <template #default="{ row }">
          <el-link type="primary" :underline="false" class="comments-mono" @click="openContent(row.contentId)">
            {{ shortId(row.contentId) }}
          </el-link>
        </template>
      </el-table-column>
      <el-table-column :label="t('admin.v2.comments.colState')" width="130">
        <template #default="{ row }">
          <el-tag size="small" :type="commentStateTag(row.status)">{{ commentStateText(row.status) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column :label="t('admin.v2.comments.engagement')" width="180">
        <template #default="{ row }">
          <div class="comments-engagement">
            <span>{{ t('admin.v2.comments.actualCount') }} {{ row.actualReactionCount ?? '—' }}</span>
            <span>{{ t('admin.v2.comments.displayCount') }} {{ row.reactionCount ?? '—' }}</span>
          </div>
        </template>
      </el-table-column>
      <el-table-column :label="t('admin.v2.comments.colCreated')" width="170">
        <template #default="{ row }">{{ formatRfc3339(row.createdAt) }}</template>
      </el-table-column>
      <el-table-column :label="t('admin.v2.comments.colActions')" width="180" fixed="right">
        <template #default="{ row }">
          <el-dropdown v-if="mode === 'content' && row.status === 'VISIBLE'" trigger="click">
            <el-button link size="small">{{ t('admin.v2.comments.engagementActions') }}</el-button>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item @click="openAdjustment(row)">{{ t('admin.v2.comments.adjustCount') }}</el-dropdown-item>
                <el-dropdown-item @click="openPinDialog(row, !row.adminPinned)">
                  {{ t(row.adminPinned ? 'admin.v2.comments.unpinComment' : 'admin.v2.comments.pinComment') }}
                </el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
          <el-button
            size="small"
            type="danger"
            link
            :disabled="row.status === 'DELETED'"
            @click="openHide(row)"
          >{{ t('admin.v2.comments.hide') }}</el-button>
        </template>
      </el-table-column>
    </el-table>

    <div v-if="hasMore" class="comments-more">
      <el-button :loading="loading" @click="loadMore">{{ t('admin.v2.common.loadMore') }}</el-button>
    </div>

    <el-dialog v-model="hideVisible" :title="t('admin.v2.comments.hideTitle')" width="480px" @closed="hideFocus.restore">
      <p class="comments-dialog__hint">{{ t('admin.v2.comments.hideHint') }}</p>
      <p class="comments-dialog__target">{{ hideTarget?.body }}</p>
      <el-input
        v-model="hideReason"
        type="textarea"
        :rows="3"
        maxlength="500"
        show-word-limit
        :placeholder="t('admin.v2.comments.hideReasonPlaceholder')"
      />
      <template #footer>
        <el-button @click="hideVisible = false">{{ t('admin.v2.comments.cancel') }}</el-button>
        <el-button type="danger" :loading="hiding" :disabled="hideReason.trim().length < 2" @click="confirmHide">
          {{ t('admin.v2.comments.hideConfirm') }}
        </el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="adjustmentVisible" :title="t('admin.v2.comments.adjustCount')" width="560px"
               @closed="adjustmentFocus.restore">
      <p class="comments-dialog__hint">
        {{ t('admin.v2.comments.countFacts', {
          actual: adjustmentForm.actualReactionCount,
          displayed: adjustmentForm.reactionCount,
        }) }}
      </p>
      <el-form v-loading="adjustmentLoading">
        <el-form-item :label="t('admin.v2.comments.adjustmentValue')">
          <el-input-number v-model="adjustmentForm.adjustment" :step="1" :precision="0" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.comments.reason')">
          <el-input v-model="adjustmentReason" type="textarea" :rows="3" maxlength="500"
                    :placeholder="t('admin.v2.comments.reasonPlaceholder')" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="adjustmentSaving" @click="adjustmentVisible = false">{{ t('admin.v2.comments.cancel') }}</el-button>
        <el-button type="primary" :loading="adjustmentSaving"
                   :disabled="adjustmentReason.trim().length < 2" @click="saveAdjustment">
          {{ t('admin.v2.comments.saveAdjustment') }}
        </el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="pinVisible" :title="t(pinDesired ? 'admin.v2.comments.pinComment' : 'admin.v2.comments.unpinComment')" width="560px"
               @closed="pinFocus.restore">
      <p class="comments-dialog__hint">{{ t('admin.v2.comments.pinHint') }}</p>
      <el-input v-model="pinReason" type="textarea" :rows="3" maxlength="500"
                :placeholder="t('admin.v2.comments.reasonPlaceholder')" />
      <template #footer>
        <el-button :disabled="pinSaving" @click="pinVisible = false">{{ t('admin.v2.comments.cancel') }}</el-button>
        <el-button type="primary" :loading="pinSaving" :disabled="pinReason.trim().length < 2" @click="savePin">
          {{ t('admin.v2.comments.confirm') }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * 评论治理台：评论没有"待审"状态机（VISIBLE / DELETED / HIDDEN_BY_REPORT），
 * 所以这里不是队列页，而是"检索 → 看原文 → 隐藏"的治理台：
 *  - 按内容 ID 检索：某条帖子下的全部楼层（契约 adminListContentComments，走评论域 adminThread，正文已解密）；
 *  - 按作者 ID 检索：某个人发过的评论（契约 adminUserTimeline type=comments）。
 * 两个入口都只读服务端已登记的路由，不另造"全局评论搜索"——那需要新的读模型与解密口径，
 * 没落地之前不假装有。
 */
import { ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import {
  listAdminContentComments, listUserTimeline, adminDeleteComment,
  getCommentReactionAdjustment, setCommentReactionAdjustment, pinComment, unpinComment,
  type AdminCommentRow,
} from '../../api/admin'
import { formatRfc3339 } from '../shared/format'
import type { TagType } from '../shared/format'
import { describeActionFailure, describeLoadFailure } from '../shared/errors'
import { useDialogFocusReturn } from '../../shared/dialog-focus'

const { t } = useI18n()
const router = useRouter()

type Mode = 'content' | 'author'

interface CommentRow {
  commentId: string
  contentId: string
  parentId?: string | null
  body: string
  authorId: string
  anonymous?: boolean
  status: string
  createdAt: string
  actualReactionCount?: number
  adjustment?: number
  reactionCount?: number
  authorPinned?: boolean
  adminPinned?: boolean
}

const mode = ref<Mode>('content')
const keyword = ref('')
const rows = ref<CommentRow[]>([])
const loading = ref(false)
const errorText = ref('')
const cursor = ref<string | undefined>(undefined)
const hasMore = ref(false)

const hideVisible = ref(false)
/** 隐藏弹窗焦点归还：关掉后回到触发的「隐藏」按钮，键盘动线不断。 */
const hideFocus = useDialogFocusReturn()
/** 互动数修正弹窗：三个弹窗各自记触发点，避免关一个把焦点还到另一个按钮上。 */
const adjustmentFocus = useDialogFocusReturn()
const pinFocus = useDialogFocusReturn()
const hideTarget = ref<CommentRow | null>(null)
const hideReason = ref('')
const hiding = ref(false)
const adjustmentVisible = ref(false)
const adjustmentLoading = ref(false)
const adjustmentSaving = ref(false)
const adjustmentTarget = ref<CommentRow | null>(null)
const adjustmentReason = ref('')
const adjustmentForm = ref({ actualReactionCount: 0, adjustment: 0, reactionCount: 0, revision: 0 })
const pinVisible = ref(false)
const pinSaving = ref(false)
const pinTarget = ref<CommentRow | null>(null)
const pinDesired = ref(true)
const pinReason = ref('')

const COMMENT_STATE_KEY: Record<string, string> = {
  VISIBLE: 'commentStateVisible',
  DELETED: 'commentStateDeleted',
  HIDDEN_BY_REPORT: 'commentStateHidden',
  HIDDEN: 'commentStateHidden',
}

function commentStateText(status: string): string {
  const key = COMMENT_STATE_KEY[status]
  return key ? t(`admin.v2.comments.${key}`) : status
}

function commentStateTag(status: string): TagType {
  if (status === 'VISIBLE') return 'success'
  if (status === 'HIDDEN_BY_REPORT' || status === 'HIDDEN') return 'warning'
  return 'info'
}

function shortId(value: string | undefined | null): string {
  return value ? value.slice(0, 8) : '—'
}

function onModeChange(): void {
  rows.value = []
  cursor.value = undefined
  hasMore.value = false
  errorText.value = ''
}

function requireKeyword(): string | null {
  const value = keyword.value.trim()
  if (!value) {
    ElMessage.warning(t('admin.v2.comments.needId'))
    return null
  }
  return value
}

async function fetchPage(reset: boolean): Promise<void> {
  const id = requireKeyword()
  if (id === null) return
  loading.value = true
  errorText.value = ''
  if (reset) {
    rows.value = []
    cursor.value = undefined
    hasMore.value = false
  }
  try {
    if (mode.value === 'content') {
      const page = await listAdminContentComments(id, { cursor: cursor.value, limit: 20 })
      const mapped: CommentRow[] = page.items.map((item: AdminCommentRow) => ({
        commentId: item.commentId,
        contentId: item.contentId,
        parentId: item.parentId,
        body: item.body,
        authorId: item.authorId,
        anonymous: item.anonymous,
        status: item.status,
        createdAt: item.createdAt,
        actualReactionCount: item.actualReactionCount,
        adjustment: item.adjustment,
        reactionCount: item.reactionCount,
        authorPinned: item.authorPinned,
        adminPinned: item.adminPinned,
      }))
      rows.value = reset ? mapped : [...rows.value, ...mapped]
      cursor.value = page.nextCursor ?? undefined
      hasMore.value = page.hasMore
    } else {
      const page = await listUserTimeline(id, 'comments', { cursor: cursor.value, limit: 20 })
      const mapped: CommentRow[] = page.items.map(item => ({
        commentId: item.id,
        contentId: item.refId ?? '',
        parentId: null,
        body: item.excerpt ?? '',
        authorId: id,
        anonymous: false,
        status: item.state,
        createdAt: item.createdAt,
      }))
      rows.value = reset ? mapped : [...rows.value, ...mapped]
      cursor.value = page.nextCursor ?? undefined
      hasMore.value = page.hasMore
    }
  } catch (error) {
    errorText.value = describeLoadFailure(error)
  } finally {
    loading.value = false
  }
}

function search(): void {
  void fetchPage(true)
}

function loadMore(): void {
  void fetchPage(false)
}

function openContent(contentId: string): void {
  if (!contentId) return
  void router.push({ path: '/v2/contents', query: { contentId } })
}

function openHide(row: CommentRow): void {
  hideFocus.remember()
  hideTarget.value = row
  hideReason.value = ''
  hideVisible.value = true
}

async function confirmHide(): Promise<void> {
  const target = hideTarget.value
  if (!target) return
  hiding.value = true
  try {
    await adminDeleteComment(target.commentId, hideReason.value.trim())
    target.status = 'DELETED'
    target.authorPinned = false
    target.adminPinned = false
    hideVisible.value = false
    ElMessage.success(t('admin.v2.comments.hideDone'))
  } catch (error) {
    ElMessage.error(describeActionFailure(error))
  } finally {
    hiding.value = false
  }
}

async function openAdjustment(row: CommentRow): Promise<void> {
  adjustmentFocus.remember()
  adjustmentTarget.value = row
  adjustmentReason.value = ''
  adjustmentVisible.value = true
  adjustmentLoading.value = true
  try {
    const value = await getCommentReactionAdjustment(row.commentId)
    adjustmentForm.value = {
      actualReactionCount: value.actualReactionCount,
      adjustment: value.adjustment,
      reactionCount: value.reactionCount,
      revision: value.revision,
    }
  } catch (error) {
    adjustmentVisible.value = false
    ElMessage.error(describeLoadFailure(error))
  } finally {
    adjustmentLoading.value = false
  }
}

async function saveAdjustment(): Promise<void> {
  const row = adjustmentTarget.value
  const form = adjustmentForm.value
  const reason = adjustmentReason.value.trim()
  if (!row || adjustmentSaving.value) return
  if (!Number.isSafeInteger(form.adjustment) || reason.length < 2 || reason.length > 500) {
    ElMessage.warning(t('admin.v2.comments.invalidAdjustment'))
    return
  }
  adjustmentSaving.value = true
  try {
    const result = await setCommentReactionAdjustment(row.commentId, {
      adjustment: form.adjustment, expectedRevision: form.revision, reason,
    })
    row.actualReactionCount = result.actualReactionCount
    row.adjustment = result.adjustment
    row.reactionCount = result.reactionCount
    adjustmentVisible.value = false
    ElMessage.success(t('admin.v2.comments.adjustmentSaved', { auditId: result.auditLogId ?? '—' }))
  } catch (error) {
    ElMessage.error(describeActionFailure(error))
  } finally {
    adjustmentSaving.value = false
  }
}

function openPinDialog(row: CommentRow, nextPinned: boolean): void {
  pinFocus.remember()
  pinTarget.value = row
  pinDesired.value = nextPinned
  pinReason.value = ''
  pinVisible.value = true
}

async function savePin(): Promise<void> {
  const row = pinTarget.value
  const reason = pinReason.value.trim()
  if (!row || pinSaving.value) return
  if (reason.length < 2 || reason.length > 500) {
    ElMessage.warning(t('admin.v2.comments.reasonTooShort'))
    return
  }
  pinSaving.value = true
  try {
    const body = { contentId: row.contentId, reason }
    const result = pinDesired.value
      ? await pinComment(row.commentId, body)
      : await unpinComment(row.commentId, body)
    row.adminPinned = pinDesired.value
    pinVisible.value = false
    // 置顶回执只带 revision（契约 CommentPinReceipt），没有审计号可展示——不编一个
    ElMessage.success(t('admin.v2.comments.pinSaved', { revision: result.revision }))
  } catch (error) {
    ElMessage.error(describeActionFailure(error))
  } finally {
    pinSaving.value = false
  }
}

defineExpose({ rows, mode, keyword, search, openAdjustment, adjustmentVisible, adjustmentForm,
  adjustmentReason, saveAdjustment, openPinDialog, pinVisible, pinReason, savePin })
</script>

<style scoped>
.v2-comments {
  display: flex;
  flex-direction: column;
  gap: 16px;
  padding: 4px 0 24px;
}

.comments-hero {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 24px;
  padding: 22px 24px;
  border-radius: 18px;
  border: 1px solid var(--feige-border, rgba(15, 23, 42, 0.08));
  background:
    radial-gradient(120% 160% at 0% 0%, rgba(59, 111, 224, 0.12), transparent 60%),
    var(--feige-surface, #fff);
}

.comments-hero__eyebrow {
  font-size: 12px;
  letter-spacing: 0.08em;
  color: var(--feige-text-muted, #64748b);
}

.comments-hero__title {
  margin: 6px 0 0;
  font-size: 22px;
  font-weight: 700;
  color: var(--feige-text, #0f172a);
}

.comments-hero__subtitle {
  margin: 8px 0 0;
  max-width: 760px;
  font-size: 13px;
  line-height: 1.6;
  color: var(--feige-text-muted, #64748b);
}

.comments-hero__facts {
  display: flex;
  gap: 10px;
  flex-shrink: 0;
}

.comments-fact {
  min-width: 106px;
  padding: 10px 14px;
  border-radius: 12px;
  border: 1px solid var(--feige-border, rgba(15, 23, 42, 0.08));
  background: var(--feige-bg, #f8fafc);
}

.comments-fact span {
  display: block;
  font-size: 12px;
  color: var(--feige-text-muted, #64748b);
}

.comments-fact strong {
  display: block;
  margin-top: 4px;
  font-size: 18px;
  font-variant-numeric: tabular-nums;
  color: var(--feige-text, #0f172a);
}

.comments-search {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
  padding: 14px 18px;
  border-radius: 14px;
  border: 1px solid var(--feige-border, rgba(15, 23, 42, 0.08));
  background: var(--feige-surface, #fff);
}

.comments-search__input {
  width: 320px;
}

.comments-search__hint {
  font-size: 12px;
  color: var(--feige-text-muted, #64748b);
}

.comments-note,
.comments-error {
  margin: 0;
  padding: 18px 20px;
  border-radius: 14px;
  border: 1px dashed var(--feige-border, rgba(15, 23, 42, 0.12));
  font-size: 13px;
  color: var(--feige-text-muted, #64748b);
}

.comments-error {
  border-style: solid;
  border-color: rgba(209, 67, 67, 0.35);
  color: #d14343;
  background: rgba(209, 67, 67, 0.04);
}

.comments-table {
  border-radius: 14px;
  overflow: hidden;
  border: 1px solid var(--feige-border, rgba(15, 23, 42, 0.08));
}

.comments-engagement { display: flex; flex-direction: column; gap: 2px; color: var(--feige-text-secondary, #64748b); font-size: 12px; }

.comments-body {
  display: flex;
  align-items: center;
  gap: 8px;
}

.comments-body__text {
  flex: 1;
  line-height: 1.5;
  color: var(--feige-text, #0f172a);
  word-break: break-word;
}

.comments-body__reply {
  flex-shrink: 0;
  padding: 1px 6px;
  border-radius: 6px;
  font-size: 11px;
  color: #3b6fe0;
  background: rgba(59, 111, 224, 0.1);
}

.comments-anon {
  margin-left: 6px;
}

.comments-mono {
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: 12px;
  color: var(--feige-text-muted, #64748b);
}

.comments-more {
  display: flex;
  justify-content: center;
}

.comments-dialog__hint {
  margin: 0 0 8px;
  font-size: 12px;
  color: var(--feige-text-muted, #64748b);
}

.comments-dialog__target {
  margin: 0 0 12px;
  padding: 10px 12px;
  border-radius: 10px;
  background: var(--feige-bg, #f8fafc);
  border: 1px solid var(--feige-border, rgba(15, 23, 42, 0.08));
  font-size: 13px;
  line-height: 1.6;
  color: var(--feige-text, #0f172a);
  max-height: 140px;
  overflow: auto;
}
</style>
