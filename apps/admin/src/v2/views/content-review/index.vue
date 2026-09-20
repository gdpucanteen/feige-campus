<template>
  <div class="v2-content-review">
    <el-card>
      <template #header>
        <div class="v2-content-review__bar">
          <span class="v2-content-review__title">内容审核与处置（V2）</span>
          <el-select v-model="stateFilter" class="v2-content-review__select">
            <el-option label="全部状态" value="" />
            <el-option label="待审核" value="PENDING_REVIEW" />
            <el-option label="已发布" value="PUBLISHED" />
            <el-option label="已折叠" value="FOLDED" />
            <el-option label="已移除" value="REMOVED" />
            <el-option label="已删除" value="DELETED" />
          </el-select>
          <el-checkbox v-model="reviewOnly">只看送审队列</el-checkbox>
          <el-button :disabled="list.busy.value" @click="list.reload()">刷新</el-button>
        </div>
      </template>

      <p v-if="list.localNote.value" class="v2-content-review__note">{{ list.localNote.value }}</p>
      <p class="v2-content-review__note">
        租户上下文取 V2 会话，本页不下发任何 schoolId；跨校可见性由服务端 viewScope 决定，
        列表只呈现服务端回传的 tenantId / tenantName。
      </p>

      <div v-if="list.phase.value === 'loading'" class="v2-content-review__phase">加载中…</div>
      <div v-else-if="list.phase.value === 'error'" class="v2-content-review__phase v2-content-review__phase--error">
        <p>{{ list.errorText.value }}</p>
        <el-button @click="list.reload()">重试</el-button>
      </div>
      <el-empty v-else-if="list.phase.value === 'empty'" description="当前可见范围内没有内容" />

      <template v-else>
        <el-table :data="list.rows.value" class="v2-content-review__table">
          <el-table-column label="内容 ID" min-width="200">
            <template #default="{ row }">{{ asRow(row).contentId }}</template>
          </el-table-column>
          <el-table-column label="类型" width="90">
            <template #default="{ row }">{{ contentKindText(asRow(row).kind) }}</template>
          </el-table-column>
          <el-table-column label="状态" width="100">
            <template #default="{ row }">
              <el-tag :type="contentStateTag(asRow(row).state)">{{ contentStateText(asRow(row).state) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="标题" min-width="150">
            <template #default="{ row }">{{ maskedOrDash(asRow(row).title) }}</template>
          </el-table-column>
          <el-table-column label="作者" min-width="150">
            <!-- 作者快照来自身份侧：handle 拿不到时显示账号 ID 前缀，不猜昵称 -->
            <template #default="{ row }">{{ authorText(asRow(row)) }}</template>
          </el-table-column>
          <el-table-column label="认证" width="90">
            <template #default="{ row }">{{ verificationStatusText(asRow(row).author?.verification) }}</template>
          </el-table-column>
          <el-table-column label="学校（租户）" min-width="120">
            <template #default="{ row }">{{ asRow(row).tenantName ?? asRow(row).tenantId }}</template>
          </el-table-column>
          <el-table-column label="被举报" width="80">
            <template #default="{ row }">{{ asRow(row).reportedCount ?? '未下发' }}</template>
          </el-table-column>
          <el-table-column label="送审时间" min-width="140">
            <template #default="{ row }">{{ formatRfc3339(asRow(row).submittedAt) || '未记录' }}</template>
          </el-table-column>
          <el-table-column label="操作" width="320" fixed="right">
            <template #default="{ row }">
              <el-button
                v-for="action in actionsFor(asRow(row))"
                :key="action"
                size="small"
                :type="buttonType(action)"
                :disabled="list.busy.value"
                @click="openAction(asRow(row), action)"
              >{{ ACTION_LABEL[action] }}</el-button>
              <span v-if="actionsFor(asRow(row)).length === 0" class="v2-content-review__noop">无可用操作</span>
            </template>
          </el-table-column>
        </el-table>

        <div v-if="list.hasMore.value" class="v2-content-review__more">
          <el-button :loading="list.loadingMore.value" @click="list.loadMore()">加载更多</el-button>
        </div>
      </template>
    </el-card>

    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="560px">
      <p class="v2-content-review__dialog-fact">
        内容 {{ activeRow?.contentId }} · {{ contentStateText(activeRow?.state) }} ·
        送审 {{ formatRfc3339(activeRow?.submittedAt) || '未记录' }}
      </p>
      <el-form>
        <el-form-item label="审核说明（必填，进审计）">
          <el-input v-model="reason" type="textarea" :rows="3" maxlength="500" placeholder="2~500 字符：依据与取证编号" />
        </el-form-item>
      </el-form>
      <p class="v2-content-review__dialog-note">
        notifyAuthor {{ NOTIFY_NOTICE || '服务端已消费' }}；补齐落点后这里要换成真开关，不是留着这句话。
        通过/拒绝会写入审核流水，其余六个动作走内容域的治理迁移。
      </p>

      <template #footer>
        <el-button :disabled="list.busy.value" @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :disabled="list.busy.value" @click="confirm">确认执行</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：内容审核与处置（Admin 端）。
 *
 * 服务端事实（出处见 shared/capability.ts）：
 *  - 八个动作全部有领域入口：APPROVE/REJECT → content.review 审核流水，
 *    TOP/UNTOP/FOLD/UNFOLD/DELETE/RESTORE → content.moderate 的 PIN/UNPIN/COLLAPSE/EXPAND/HIDE/UNHIDE。
 *    状态机最终裁决在服务端，本页只按当前状态**给出**合理的动作，不承诺客户端可越过它。
 *  - `state` / `reviewOnly` 不参与服务端查询 ⇒ 本地筛选并把口径显示出来。
 *  - `notifyAuthor` 无落点 ⇒ 不暴露复选框（暴露即假）。
 *  - 契约必填的 `reason` 与审计最小长度（2）在这里先把住。
 *  - 回执的 auditLogId 服务端现在会回填（W1 §27.3.3；真进程复现：APPROVE/TOP 都带审计行 ID），
 *    字段仍按可缺失处理 ⇒ 缺失时文案如实标注"未回填"。
 */
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { listAdminContents, moderateContent } from '../../api/admin'
import { capabilityGap, capabilityNotice } from '../shared/capability'
import {
  contentKindText,
  contentStateTag,
  contentStateText,
  formatRfc3339,
  maskedOrDash,
  verificationStatusText,
} from '../shared/format'
import { describeActionFailure } from '../shared/errors'
import { useCursorList } from '../shared/useCursorList'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'

type Schemas = components['schemas']
type ContentRow = Schemas['AdminContentRecord']
type ContentAction = Schemas['AdminContentModerationRequest']['action']
type ContentListFilter = { state?: string; reviewOnly?: boolean }

const ACTION_LABEL: Record<ContentAction, string> = {
  APPROVE: '通过',
  REJECT: '拒绝',
  FOLD: '折叠',
  UNFOLD: '取消折叠',
  TOP: '置顶',
  UNTOP: '取消置顶',
  DELETE: '强制删除',
  RESTORE: '恢复',
}

/** 按状态给出的动作集（服务端仍是终审；这里只负责不把明显无意义的按钮摆出来）。 */
const ACTION_BY_STATE: Record<string, readonly ContentAction[]> = {
  PENDING_REVIEW: ['APPROVE', 'REJECT', 'DELETE'],
  PUBLISHED: ['FOLD', 'TOP', 'UNTOP', 'DELETE'],
  FOLDED: ['UNFOLD', 'TOP', 'DELETE'],
  REMOVED: ['RESTORE'],
  DELETED: [],
}

const stateFilter = ref('')
/**
 * 登记表是唯一开关：W1 把 state/reviewOnly 接进 SQL 之后删掉那条登记，
 * 本页的本地筛选与口径说明会一起撤掉——不会留下一个"看起来在筛"的空壳。
 */
const CONTENT_STATE_GAP = 'GET /api/v2/admin/contents#state'
const LOCAL_FILTER = capabilityGap(CONTENT_STATE_GAP) !== undefined
const NOTIFY_NOTICE = capabilityNotice('POST /api/v2/admin/contents#notifyAuthor') ?? ''

const reviewOnly = ref(false)

const list = useCursorList<ContentRow, ContentListFilter>({
  fetchPage: (query) => listAdminContents({
    cursor: query.cursor,
    limit: query.limit,
    state: query.state,
    reviewOnly: query.reviewOnly,
  }),
  filter: () => ({
    state: stateFilter.value || undefined,
    reviewOnly: reviewOnly.value || undefined,
  }),
  local: LOCAL_FILTER
    ? (row, filter) => {
        if (filter.state && row.state !== filter.state) return false
        // "送审队列"= 有送审时刻或处于待审状态；submittedAt 未记录的历史行不能被判成"已送审"。
        if (filter.reviewOnly && row.state !== 'PENDING_REVIEW' && !row.submittedAt) return false
        return true
      }
    : undefined,
  localLabel: LOCAL_FILTER ? '本地筛选（服务端不按 state/reviewOnly 过滤，只作用于已加载行）' : undefined,
})

function asRow(row: unknown): ContentRow {
  return row as ContentRow
}

function actionsFor(row: ContentRow): readonly ContentAction[] {
  return ACTION_BY_STATE[row.state] ?? []
}

function buttonType(action: ContentAction): 'primary' | 'success' | 'warning' | 'danger' | 'info' {
  if (action === 'APPROVE' || action === 'RESTORE') return 'success'
  if (action === 'REJECT' || action === 'UNFOLD' || action === 'UNTOP') return 'warning'
  if (action === 'DELETE') return 'danger'
  return 'primary'
}

/** 作者快照缺 handle 时退回账号 ID 前缀，绝不显示空白让管理员以为无作者。 */
function authorText(row: ContentRow): string {
  const author = row.author
  if (!author) return '匿名/未下发'
  return author.handle ? `${author.handle}（${author.authorId.slice(0, 8)}…）` : `${author.authorId.slice(0, 8)}…（昵称未下发）`
}

const dialogVisible = ref(false)
const activeRow = ref<ContentRow | null>(null)
const activeAction = ref<ContentAction | null>(null)
const reason = ref('')

const dialogTitle = computed(() => `${activeAction.value ? ACTION_LABEL[activeAction.value] : ''}（V2）`)

function openAction(row: ContentRow, action: ContentAction): void {
  if (!actionsFor(row).includes(action)) {
    ElMessage.warning('当前状态下不可执行该操作')
    return
  }
  activeRow.value = row
  activeAction.value = action
  reason.value = ''
  dialogVisible.value = true
}

async function confirm(): Promise<void> {
  const row = activeRow.value
  const action = activeAction.value
  if (!row || !action || list.phase.value === 'submitting') return

  const text = reason.value.trim()
  if (text.length < 2) {
    ElMessage.warning('审核说明至少 2 个字符（进审计日志）')
    return
  }
  if (text.length > 500) {
    ElMessage.warning('审核说明最长 500 个字符')
    return
  }

  const body: Schemas['AdminContentModerationRequest'] = {
    contentId: row.contentId,
    action,
    reason: text,
    notifyAuthor: true,
  }
  const result = await list.runAction(() => moderateContent(body))
  if (!result.ok) {
    ElMessage.error(describeActionFailure(result.cause))
    return
  }
  dialogVisible.value = false
  activeRow.value = null
  activeAction.value = null
  ElMessage.success(receiptText(result.value))
  await list.reload()
}

function receiptText(receipt: Schemas['AdminActionReceipt']): string {
  const audit = receipt.auditLogId ?? ''
  const parts = [`已受理（${receipt.state}）`]
  if (receipt.message) parts.push(receipt.message)
  parts.push(audit === '' ? '审计日志 ID 未回填（管理端审计矩阵待接入）' : `审计 ${audit}`)
  return parts.join('；')
}

defineExpose({
  list,
  stateFilter,
  reviewOnly,
  LOCAL_FILTER,
  NOTIFY_NOTICE,
  dialogVisible,
  activeRow,
  activeAction,
  reason,
  actionsFor,
  buttonType,
  authorText,
  openAction,
  confirm,
  receiptText,
})

onMounted(() => {
  void list.reload()
})
</script>

<style scoped>
.v2-content-review__bar {
  display: flex;
  align-items: center;
  gap: 12px;
}
.v2-content-review__title {
  font-weight: 600;
}
.v2-content-review__select {
  width: 140px;
}
.v2-content-review__note {
  margin: 0 0 8px;
  color: #646a73;
  font-size: 12px;
}
.v2-content-review__phase {
  padding: 48px 0;
  text-align: center;
  color: #646a73;
}
.v2-content-review__phase--error {
  color: #d03050;
}
.v2-content-review__noop {
  color: #a8abb2;
  font-size: 12px;
}
.v2-content-review__more {
  display: flex;
  justify-content: center;
  padding-top: 12px;
}
.v2-content-review__dialog-fact {
  margin: 0 0 12px;
  color: #646a73;
  font-size: 13px;
}
.v2-content-review__dialog-note {
  margin: 8px 0 0;
  color: #a8abb2;
  font-size: 12px;
}
</style>
