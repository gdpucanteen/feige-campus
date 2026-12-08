<template>
  <div class="v2-media-review">
    <el-card>
      <template #header>
        <div class="v2-media-review__bar">
          <span class="v2-media-review__title">{{ t('admin.v2.mediaReview.title') }}</span>
          <div>
            <el-select
              v-model="machineFilter"
              :disabled="busy"
              clearable
              :placeholder="t('admin.v2.mediaReview.machineFilterPlaceholder')"
              class="v2-media-review__filter"
              @change="reload"
            >
              <!-- 值域从契约派生的 domain 渲染：手写选项会漏格 -->
              <el-option v-for="value in MODERATION_MACHINE_DECISION_DOMAIN" :key="value" :value="value"
                         :label="machineDecisionText(value)" />
            </el-select>
            <el-button :disabled="busy" @click="reload">{{ t('admin.v2.common.refresh') }}</el-button>
          </div>
        </div>
      </template>

      <el-alert
        class="v2-media-review__note"
        type="info"
        :closable="false"
        :title="t('admin.v2.mediaReview.noteTitle')"
      />

      <div v-if="phase === 'loading'" class="v2-media-review__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="phase === 'error'" class="v2-media-review__phase v2-media-review__phase--error">
        <p>{{ errorText }}</p>
        <el-button @click="reload">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <template v-else>
        <el-table v-loading="busy" :data="rows">
          <el-table-column :label="t('admin.v2.mediaReview.colPreview')" width="200">
            <template #default="{ row }">
              <el-button size="small" :disabled="busy" @click="openPreview(row as QueueRow)">{{ t('admin.v2.mediaReview.actionView') }}</el-button>
              <el-button size="small" plain :disabled="busy" @click="openOriginal(row as QueueRow)">{{ t('admin.v2.mediaReview.actionDownload') }}</el-button>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.mediaReview.colPolicy')" min-width="140">
            <template #default="{ row }">
              <span class="v2-media-review__policy">{{ row.policyCode }}</span>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.mediaReview.colMachineDecision')" width="130">
            <template #default="{ row }">
              <el-tag :type="machineTagType(row.machineDecision)" size="small">
                {{ machineDecisionText(row.machineDecision) }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.mediaReview.colItemState')" width="110">
            <template #default="{ row }">
              <span>{{ itemStateText(row.state) }}</span>
              <el-tag v-if="row.escalationDepth > 0" size="small" type="warning">{{ t('admin.v2.mediaReview.escalated') }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.mediaReview.colQueuedAt')" min-width="170">
            <template #default="{ row }">{{ formatRfc3339(row.createdAt) }}</template>
          </el-table-column>
          <el-table-column fixed="right" :label="t('admin.v2.common.colActions')" width="180">
            <template #default="{ row }">
              <el-button size="small" type="primary" :disabled="busy" @click="openDecision(row as QueueRow, 'APPROVE')">
                {{ t('admin.v2.mediaReview.actionApprove') }}
              </el-button>
              <el-button size="small" type="danger" :disabled="busy" @click="openDecision(row as QueueRow, 'REJECT')">
                {{ t('admin.v2.mediaReview.actionReject') }}
              </el-button>
            </template>
          </el-table-column>
        </el-table>
        <div v-if="nextCursor" class="v2-media-review__more">
          <el-button :disabled="busy" @click="loadMore">{{ t('admin.v2.common.loadMore') }}</el-button>
        </div>
        <el-empty v-if="rows.length === 0 && phase === 'ready'" :description="t('admin.v2.mediaReview.emptyText')" />
      </template>
    </el-card>
  </div>
</template>

<script setup lang="ts">
/**
 * 媒体审核台（P0-4，GET /admin/media/moderation-queue + POST /admin/media/{id}/moderation）。
 *
 * <p>这个页面此前不存在，而服务端的三环（上传入队、队列决策、结论回写）一直都在，
 * 唯独没有把它们串起来的调用者——媒体恒停在 PENDING：证据策略设为 REQUIRED 时
 * 取货/送达 100% 阻断，且错误码不区分原因（用户无法归因为"平台没人审图"）。
 *
 * <p>预览走既有的 `getAdminMediaAuditUrl`（审核语境不限 APPROVED，且每次签发单独落审计），
 * 所以本页**不预取**签名地址：整页预取会在管理员点开任何一行之前就写出一批无用的审计行，
 * 而审计记录的是"谁看了哪张图"，不是"谁加载了这个页面"。
 */
import { onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessageBox } from 'element-plus'
import {
  decideAdminMediaModeration,
  getAdminMediaAuditUrl,
  getAdminMediaDownloadUrl,
  listAdminMediaModerationQueue,
} from '@/v2/api/admin'
import { presentError } from '@/v2/views/shared/errors'
import { MODERATION_MACHINE_DECISION_DOMAIN, machineDecisionText, formatRfc3339 } from '@/v2/views/shared/format'
import type { components } from '@api-schema'

type Schemas = components['schemas']

/**
 * 待审队列行直接取契约行 `AdminMediaModerationItem`：此前本地复刻了一版（把枚举放宽成 string），
 * 契约加格/改格页面不会红，`as unknown as` 又把类型检查一并绕过。绑定契约后由类型检查兜底。
 */
type QueueRow = Schemas['AdminMediaModerationItem']

function errorTextOf(cause: unknown, fallback: string): string {
  return presentError(cause).text || fallback
}

/** BLOCK 是"机审已命中"，视觉上要与 REVIEW（疑似）明显分开，否则两类行的处理紧迫度一样。 */
function machineTagType(decision: string): 'danger' | 'warning' | 'info' {
  if (decision === 'BLOCK') return 'danger'
  if (decision === 'REVIEW') return 'warning'
  return 'info'
}

const { t } = useI18n()

/** 审核条目状态中文映射（2026-10-24）：此前只翻 OPEN，CLOSED 等其余值英文直出。 */
function itemStateText(state: string): string {
  if (state === 'OPEN') return t('admin.v2.mediaReview.itemStatePending')
  if (state === 'CLOSED') return t('admin.v2.mediaReview.itemStateClosed')
  return state
}

const phase = ref<'loading' | 'ready' | 'error'>('loading')
const errorText = ref('')
const busy = ref(false)
const machineFilter = ref<string>('')
const rows = ref<QueueRow[]>([])
const nextCursor = ref<string | null>(null)
/**
 * 请求代次令牌：reload/loadMore 共用。快速切筛选时先发的旧档响应会**迟到**——
 * 无令牌就会按到达顺序覆盖 rows，运营可能对已被筛掉的媒体点"通过"。
 */
let reloadGeneration = 0

async function reload(): Promise<void> {
  const generation = ++reloadGeneration
  phase.value = 'loading'
  errorText.value = ''
  busy.value = true
  try {
    const page = await listAdminMediaModerationQueue({
      limit: 20,
      ...(machineFilter.value
        ? { machineDecision: machineFilter.value as 'PASS' | 'REVIEW' | 'BLOCK' }
        : {}),
    })
    if (generation !== reloadGeneration) return
    rows.value = page.items
    nextCursor.value = page.nextCursor ?? null
    phase.value = 'ready'
  } catch (cause) {
    if (generation !== reloadGeneration) return
    phase.value = 'error'
    errorText.value = errorTextOf(cause, t('admin.v2.mediaReview.loadFailed'))
  } finally {
    if (generation === reloadGeneration) busy.value = false
  }
}

async function loadMore(): Promise<void> {
  if (!nextCursor.value || busy.value) return
  const generation = reloadGeneration
  busy.value = true
  try {
    const page = await listAdminMediaModerationQueue({
      limit: 20,
      cursor: nextCursor.value,
      ...(machineFilter.value
        ? { machineDecision: machineFilter.value as 'PASS' | 'REVIEW' | 'BLOCK' }
        : {}),
    })
    // 期间发生过 reload（切了筛选）=> 本页是旧档的续页，丢弃，不能追加到新档列表上。
    if (generation !== reloadGeneration) return
    rows.value = [...rows.value, ...page.items]
    nextCursor.value = page.nextCursor ?? null
  } catch (cause) {
    if (generation !== reloadGeneration) return
    await ElMessageBox.alert(errorTextOf(cause, t('admin.v2.mediaReview.loadMoreFailed')), t('admin.v2.mediaReview.noticeTitle'))
  } finally {
    if (generation === reloadGeneration) busy.value = false
  }
}

/** 预览：按需签发审核语境地址（服务端单独记 media.audit-preview 审计，含当时审核态）。 */
async function openPreview(row: QueueRow): Promise<void> {
  busy.value = true
  try {
    const url = await getAdminMediaAuditUrl(row.mediaId)
    window.open(url.url, '_blank', 'noopener')
  } catch (cause) {
    await ElMessageBox.alert(errorTextOf(cause, t('admin.v2.mediaReview.previewSignFailed')), t('admin.v2.mediaReview.previewUnavailableTitle'))
  } finally {
    busy.value = false
  }
}

/**
 * 下载原件（2026-11-07）：本页此前只有审核语境预览（`audit-url` 会按当时审核态签发，
 * 不是原件语义）。管理员要留证/转交法务时需要原始字节，走 `admin/media/{id}/download-url`
 * ——每次签发单独落审计，所以仍然按行按需签发，不预取。
 */
async function openOriginal(row: QueueRow): Promise<void> {
  busy.value = true
  try {
    const url = await getAdminMediaDownloadUrl(row.mediaId, { skipCache: true })
    window.open(url.url, '_blank', 'noopener')
  } catch (cause) {
    await ElMessageBox.alert(errorTextOf(cause, t('admin.v2.mediaReview.downloadSignFailed')), t('admin.v2.mediaReview.downloadUnavailableTitle'))
  } finally {
    busy.value = false
  }
}

async function openDecision(row: QueueRow, decision: 'APPROVE' | 'REJECT'): Promise<void> {
  const title = decision === 'APPROVE' ? t('admin.v2.mediaReview.approveConfirmTitle') : t('admin.v2.mediaReview.rejectConfirmTitle')
  const placeholder = decision === 'APPROVE'
    ? t('admin.v2.mediaReview.approveReasonPlaceholder')
    : t('admin.v2.mediaReview.rejectReasonPlaceholder')
  let reason: string
  try {
    const result = await ElMessageBox.prompt(
      t('admin.v2.mediaReview.decisionMessage', { id: row.mediaId, policy: row.policyCode }),
      title,
      { inputPlaceholder: placeholder, inputPattern: /^.{4,500}$/, inputErrorMessage: t('admin.v2.mediaReview.reasonLengthInvalid') },
    )
    reason = String(result.value ?? '').trim()
  } catch {
    // 取消输入：直接返回，不置 busy、不动列表。理由框是一次性输入，不跨操作残留。
    return
  }
  busy.value = true
  try {
    const receipt = await decideAdminMediaModeration(row.mediaId, { decision, reason })
    await ElMessageBox.alert(t('admin.v2.mediaReview.closedToast', { state: receipt.moderationState }), t('admin.v2.mediaReview.closedTitle'))
    await reload()
  } catch (cause) {
    await ElMessageBox.alert(errorTextOf(cause, t('admin.v2.mediaReview.decisionFailedToast')), t('admin.v2.mediaReview.decisionFailedTitle'))
  } finally {
    busy.value = false
  }
}

onMounted(() => { void reload() })

defineExpose({ phase, errorText, rows, nextCursor, machineFilter, reload, loadMore, openPreview, openOriginal, openDecision })
</script>

<style scoped>
.v2-media-review__bar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
}
.v2-media-review__title {
  font-weight: 600;
}
.v2-media-review__filter {
  width: 180px;
  margin-right: 8px;
}
.v2-media-review__note {
  margin-bottom: 16px;
}
.v2-media-review__phase {
  padding: 48px 0;
  text-align: center;
}
.v2-media-review__phase--error {
  color: var(--feige-danger-text);
}
.v2-media-review__policy {
  font-family: monospace;
  font-size: 12px;
  color: var(--feige-text-secondary);
}
.v2-media-review__more {
  margin-top: 12px;
  text-align: center;
}
</style>