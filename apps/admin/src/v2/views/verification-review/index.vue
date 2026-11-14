<template>
  <div class="v2-verification-review">
    <el-card>
      <template #header>
        <div class="v2-verification-review__bar">
          <span class="v2-verification-review__title">{{ t('admin.v2.verification.title') }}</span>
          <el-select v-model="statusFilter" class="v2-verification-review__select" @change="reload">
            <el-option :label="t('admin.v2.verification.pending')" value="PENDING" />
            <el-option :label="t('admin.v2.verification.verified')" value="VERIFIED" />
            <el-option :label="t('admin.v2.verification.rejected')" value="REJECTED" />
            <el-option :label="t('admin.v2.verification.expired')" value="EXPIRED" />
            <el-option :label="t('admin.v2.verification.revoked')" value="REVOKED" />
            <el-option :label="t('admin.v2.verification.all')" value="" />
          </el-select>
          <el-button :disabled="phase === 'loading' || phase === 'submitting'" @click="reload">{{ t('admin.v2.common.refresh') }}</el-button>
        </div>
      </template>

      <div v-if="phase === 'loading'" class="v2-verification-review__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="phase === 'error'" class="v2-verification-review__phase v2-verification-review__phase--error">
        <p>{{ errorText }}</p>
        <el-button @click="reload">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <el-empty v-else-if="phase === 'empty'" :description="t('admin.v2.verification.empty')" />

      <template v-else>
        <el-table :data="rows" class="v2-verification-review__table">
          <!-- 2026-11-13：11 列 1740 压进 1082 会把「审核时限 / 结论」整块切在固定列底下。
               不删事实，改合并同义列：版本并入学号、审核结论并入状态、认证有效期并入审核时限。
               结果 8 列 1075，全部单行可读。 -->
          <el-table-column :label="t('admin.v2.verification.colStudentNumber')" min-width="130">
            <template #default="{ row }">
              <div class="v2-verification-review__stack">
                <span>{{ asRow(row).studentNumberMasked ?? '—' }}</span>
                <span class="v2-verification-review__sub" :title="t('admin.v2.verification.colVersion')">
                  v{{ asRow(row).version ?? '—' }}
                </span>
              </div>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.verification.colType')" width="168" show-overflow-tooltip>
            <template #default="{ row }">{{ verificationTypeText(asRow(row).verificationType) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.verification.colEvidence')" width="80">
            <!-- V69：hasEvidence=true 才有可读的凭证材料（一次性上传槽）；免材料通道与 V69 之前的历史行
                 恒为 false——显示 '—' 是事实，不是缺功能。 -->
            <template #default="{ row }">
              <el-button v-if="asRow(row).hasEvidence" link type="primary" size="small"
                         :disabled="phase === 'submitting'" @click="openEvidence(asRow(row))">{{ t('admin.v2.verification.viewEvidence') }}</el-button>
              <span v-else class="v2-verification-review__noop">—</span>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colState')" min-width="156">
            <template #default="{ row }">
              <div class="v2-verification-review__stack">
                <el-tag :type="verificationStatusTag(asRow(row).status)">{{ verificationStatusText(asRow(row).status) }}</el-tag>
                <span
                  v-if="reviewOutcomeText(asRow(row)) !== '—'"
                  class="v2-verification-review__sub v2-verification-review__outcome"
                  :title="reviewOutcomeText(asRow(row))"
                >{{ reviewOutcomeText(asRow(row)) }}</span>
              </div>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colTenant')" min-width="110">
            <!-- 跨校可见性由服务端决定，本页不下发任何租户入参，只呈现响应里的 tenantId -->
            <template #default="{ row }">{{ asRow(row).tenantId ?? '—' }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.verification.colSubmittedAt')" min-width="135">
            <template #default="{ row }">{{ formatRfc3339(asRow(row).submittedAt) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.verification.colDeadline')" min-width="132">
            <!-- 认证审核 SLA 到期（服务端下发，默认 14 天窗口）：超时红色、剩不足 24 小时橙色、
                 其余常规色。倒计时按 now 重算（60s 步进），时刻仅供参考——列表响应没有 serverTime。
                 2026-11-13：有效期（DateOnly，按 UTC 日末落库）并到本列第二行，不再单独占 120px。 -->
            <template #default="{ row }">
              <div class="v2-verification-review__stack">
                <el-tag v-if="deadlineCell(asRow(row))" :type="deadlineCell(asRow(row))?.type ?? 'info'">
                  {{ deadlineCell(asRow(row))?.text ?? '—' }}
                </el-tag>
                <span v-else class="v2-verification-review__noop">—</span>
                <span class="v2-verification-review__sub" :title="t('admin.v2.verification.colExpiresAt')">
                  {{ asRow(row).expiresAt?.slice(0, 10) ?? '—' }}
                </span>
              </div>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colActions')" width="150" fixed="right"
                           class-name="v2-verification-review__actions-col">
            <template #default="{ row }">
              <template v-if="asRow(row).status === 'PENDING'">
                <el-button link type="success" size="small" :disabled="phase === 'submitting'" @click="openAction(asRow(row), 'APPROVE')">{{ t('admin.v2.contentReview.approve') }}</el-button>
                <el-button link type="warning" size="small" :disabled="phase === 'submitting'" @click="openAction(asRow(row), 'REJECT')">{{ t('admin.v2.contentReview.reject') }}</el-button>
              </template>
              <el-button
                v-else-if="asRow(row).status === 'VERIFIED'"
                link
                size="small"
                type="danger"
                :disabled="phase === 'submitting'"
                @click="openAction(asRow(row), 'REVOKE')"
              >{{ t('admin.v2.verification.revoke') }}</el-button>
              <span v-else class="v2-verification-review__noop">{{ t('admin.v2.contentReview.noAction') }}</span>
            </template>
          </el-table-column>
        </el-table>

        <div v-if="hasMore" class="v2-verification-review__more">
          <el-button :disabled="phase === 'submitting'" :loading="phase === 'submitting'" @click="loadMore">{{ t('admin.v2.common.loadMore') }}</el-button>
        </div>
      </template>
    </el-card>

    <el-dialog v-model="dialogVisible" :close-on-click-modal="false" :title="dialogTitle" width="560px">
      <p class="v2-verification-review__dialog-fact">
        {{ t('admin.v2.verification.colStudentNumber') }} {{ activeRow?.studentNumberMasked ?? '—' }} · {{ t('admin.v2.feedback.dialogSubmittedAt') }} {{ formatRfc3339(activeRow?.submittedAt) }} ·
        {{ t('admin.v2.verification.dialogLockVersion') }} v{{ activeRow?.version ?? '—' }}（{{ t('admin.v2.verification.dialogLockNote') }}）
      </p>

      <el-form>
        <el-form-item v-if="activeAction === 'APPROVE'" :label="t('admin.v2.contentReview.labelReason')">
          <el-input v-model="form.note" type="textarea" :rows="3" maxlength="512" :placeholder="t('admin.v2.verification.notePlaceholder')" />
        </el-form-item>

        <el-form-item v-if="showExpiresInput" :label="t('admin.v2.verification.labelExpiresAt')">
          <el-date-picker v-model="form.expiresAt" type="date" value-format="YYYY-MM-DD" :placeholder="t('admin.v2.verification.expiresPlaceholder')" />
        </el-form-item>


        <el-form-item v-if="activeAction === 'REJECT'" :label="t('admin.v2.verification.labelRejectReason')">
          <el-select v-model="form.reason" class="v2-verification-review__reason">
            <el-option v-for="item in REJECT_REASONS" :key="item.value" :label="item.label" :value="item.value" />
          </el-select>
          <!-- reason 是封闭枚举：把五个候选值摆出来，避免"为什么只有这几项"的猜测 -->
          <p class="v2-verification-review__dialog-note">
            {{ t('admin.v2.verification.rejectReasonsNote') }}
          </p>
        </el-form-item>

        <el-form-item v-if="activeAction === 'REVOKE'" :label="t('admin.v2.verification.labelRevokeReason')">
          <el-select v-model="form.reason" class="v2-verification-review__reason">
            <el-option v-for="item in REVOKE_REASONS" :key="item.value" :label="item.label" :value="item.value" />
          </el-select>
        </el-form-item>

        <el-form-item v-if="activeAction !== 'APPROVE'" :label="t('admin.v2.verification.labelNote')">
          <el-input v-model="form.note" type="textarea" :rows="3" maxlength="512" :placeholder="t('admin.v2.verification.noteOptionalPlaceholder')" />
        </el-form-item>

        <el-form-item :label="t('admin.v2.users.labelOtp')">
          <el-input v-model="form.otpCode" maxlength="16" :placeholder="t('admin.v2.verification.otpPlaceholder')" />
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button :disabled="phase === 'submitting'" @click="cancelAction">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :disabled="phase === 'submitting'" @click="confirmAction">{{ confirmButtonText }}</el-button>
      </template>
    </el-dialog>

    <!-- 凭证原图（V69）：短时签名 URL 按请求签发；点大图预览，有效期如实展示，绝不把 URL 落日志 -->
    <el-dialog v-model="evidenceVisible" :title="t('admin.v2.verification.evidenceTitle')" width="560px">
      <p v-if="evidenceLoading" class="v2-verification-review__note">{{ t('admin.v2.common.loading') }}</p>
      <template v-else-if="evidenceUrl">
        <el-image :src="evidenceUrl" fit="contain" :preview-src-list="[evidenceUrl]" hide-on-click-modal
                  class="v2-verification-review__evidence" />
        <p class="v2-verification-review__dialog-note">{{ t('admin.v2.verification.evidenceExpiresHint', { time: formatRfc3339(evidenceExpiresAt) }) }}</p>
      </template>
      <template #footer>
        <el-button :disabled="evidenceLoading" @click="evidenceVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：学生认证审核（Admin 端）。
 *
 * 三个危险动作（通过/驳回/撤销）的契约要点（packages/api-contract/openapi.yaml）：
 *  - `expectedVersion` 必填：必须携带列表行快照里的 `version` 原值，服务端比对不一致返回
 *    409 OPTIMISTIC_LOCK_CONFLICT——本页把它与行数据绑定，行缺 version 时宁可拦下操作也不发请求
 *    （fail-closed），并发冲突时明确提示并刷新列表，绝不静默重试。
 *  - 通过（AdminReviewRequest）：note 必填（minLength 2，进审计），otpCode 可选；
 *    `expiresAt`（YYYY-MM-DD）可选：传入则把认证有效期缩短到该 UTC 日末，服务端拒绝晚于默认有效期
 *    上限的日期；不传则走学校默认有效期。列表同步展示 `expiresAt`，设置完能在原行看到结果；
 *  - 驳回（AdminRejectRequest）/撤销（AdminRevokeRequest）：reason 是封闭枚举必填，note/otpCode 可选；
 *  - otpCode 不是"可选增强"：真进程复现（2026-09-20）表明审核/驳回/撤销三条都走
 *    {@code AdminMfaService#requireSecondFactor}，管理员未绑定 MFA 直接 403 AUTH_MFA_REQUIRED，
 *    缺码同样 403；同一个 30 秒步的码只能用一次，第二次提交是 401 AUTH_MFA_INVALID。
 *    客户端仍不强制填写（服务端才是裁决方），但把这条前置说清楚。
 * 租户上下文取会话（access token），本页不接受任何 schoolId 入参（客户端会直接拒绝）；
 * 幂等键由 V2 客户端生成并在重试中复用，同一动作不会二次提交。
 */
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { approveVerification, getVerificationEvidenceUrl, listAdminVerifications, rejectVerification, revokeVerification } from '../../api/admin'
import type { StudentVerification } from '../../api/admin'
import { V2ApiError } from '../../api/client'
import { formatRfc3339, verificationStatusTag, verificationStatusText } from '../shared/format'
import type { TagType } from '../shared/format'
import { describeFailure, describeLoadFailure, presentError } from '../shared/errors'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type ReviewAction = 'APPROVE' | 'REJECT' | 'REVOKE'
type RejectReason = Schemas['AdminRejectRequest']['reason']
type RevokeReason = Schemas['AdminRevokeRequest']['reason']

const OPTIMISTIC_LOCK_CONFLICT_CODE = 'OPTIMISTIC_LOCK_CONFLICT'

const { t } = useI18n()

const REJECT_REASONS: Array<{ value: RejectReason; label: string }> = [
  { value: 'MATERIAL_UNCLEAR', label: t('admin.v2.verificationReview.rejectMaterialUnclear') },
  { value: 'NOT_STUDENT_OF_SCHOOL', label: t('admin.v2.verificationReview.rejectNotOurStudent') },
  { value: 'DUPLICATED', label: t('admin.v2.verificationReview.rejectDuplicate') },
  { value: 'STALE_PROOF', label: t('admin.v2.verificationReview.rejectMaterialExpired') },
  { value: 'OTHER', label: t('admin.v2.verificationReview.reasonOther') },
]

const REVOKE_REASONS: Array<{ value: RevokeReason; label: string }> = [
  { value: 'GRADUATED', label: t('admin.v2.verificationReview.revokeGraduated') },
  { value: 'WITHDRAWN', label: t('admin.v2.verificationReview.revokeEnrollmentCancelled') },
  { value: 'VIOLATION', label: t('admin.v2.verificationReview.revokeFraudulent') },
  { value: 'MISTAKE', label: t('admin.v2.verificationReview.revokeIncorrect') },
  { value: 'OTHER', label: t('admin.v2.verificationReview.reasonOther') },
]

const VERIFICATION_TYPE_TEXT: Record<string, string> = {
  STUDENT_CARD: t('admin.v2.verificationReview.typeStudentCard'),
  // V69 新增：校园卡自助上传，与学信网截图同批
  CAMPUS_CARD: t('admin.v2.verificationReview.typeCampusCard'),
  ENROLLMENT_PROOF: t('admin.v2.verificationReview.typeAdmissionLetter'),
  OFFLINE_COUNTER: t('admin.v2.verificationReview.typeOfflineDesk'),
  EDU_EMAIL: t('admin.v2.verificationReview.typeEduEmail'),
  ACADEMIC_NETWORK: t('admin.v2.verificationReview.typeChsiScreenshot'),
}

function verificationTypeText(value: string | undefined): string {
  if (!value) return '—'
  return VERIFICATION_TYPE_TEXT[value] ?? value
}

/** 审核结论列：撤销原因（枚举）/ 驳回原因（枚举）/ 审核备注，按事实出现顺序展示。 */
function reviewOutcomeText(row: StudentVerification): string {
  return row.revokeReason ?? row.rejectReason ?? row.reviewNote ?? '—'
}

// ---------- 认证截止倒计时：deadline 由服务端下发（默认 14 天审核窗口） ----------

/**
 * "现在"取浏览器时钟（列表响应没有 serverTime），60s 推进一步让倒计时跟着走。
 * 分层：超时红色、剩不足 24 小时橙色、其余常规色；行上没有 deadline 就不参与（渲染 '—'）。
 */
const now = ref(Date.now())
let deadlineTimer: ReturnType<typeof setInterval> | undefined

onMounted(() => {
  deadlineTimer = setInterval(() => {
    now.value = Date.now()
  }, 60_000)
})

onBeforeUnmount(() => {
  if (deadlineTimer !== undefined) clearInterval(deadlineTimer)
})

/** 天/小时/分钟的短口径（14 天窗口用小时级粒度足够，分钟只在最后一段出现）。 */
function spanText(millis: number): string {
  const totalMinutes = Math.floor(millis / 60_000)
  const days = Math.floor(totalMinutes / 1_440)
  const hours = Math.floor((totalMinutes % 1_440) / 60)
  const minutes = totalMinutes % 60
  if (days > 0) return t('admin.v2.domain.durationDaysHours', { days: days, hours: hours })
  if (hours > 0) return t('admin.v2.domain.durationHoursMinutes', { hours: hours, minutes: minutes })
  return t('admin.v2.domain.durationMinutes', { minutes: Math.max(1, minutes) })
}

function deadlineCell(row: StudentVerification): { text: string; type: TagType } | null {
  if (!row.reviewDeadlineAt) return null
  const millis = Date.parse(row.reviewDeadlineAt) - now.value
  if (!Number.isFinite(millis)) return null
  if (millis <= 0) return { text: t('admin.v2.verificationReview.overdue', { span: spanText(-millis) }), type: 'danger' }
  if (millis < 24 * 3_600_000) return { text: t('admin.v2.verificationReview.remaining', { span: spanText(millis) }), type: 'warning' }
  return { text: t('admin.v2.verificationReview.remaining', { span: spanText(millis) }), type: 'info' }
}

// ---------- 凭证原图（V69）：短时签名 URL 按请求签发，绝不进日志 ----------

const evidenceVisible = ref(false)
const evidenceLoading = ref(false)
const evidenceUrl = ref('')
const evidenceExpiresAt = ref('')

async function openEvidence(row: StudentVerification): Promise<void> {
  evidenceVisible.value = true
  evidenceLoading.value = true
  evidenceUrl.value = ''
  evidenceExpiresAt.value = ''
  try {
    const view = await getVerificationEvidenceUrl(row.id, { skipCache: true })
    evidenceUrl.value = view.url
    evidenceExpiresAt.value = view.expiresAt
  } catch (cause) {
    evidenceVisible.value = false
    if (presentError(cause).kind === 'capability') {
      // 503 说的是这套房没有对象存储出口（默认部署 OSS_ENABLED=false 就落在这一格），
      // 不是"这条记录没有材料"。并到后面那句，管理员会去追问学生到底传没传。
      ElMessage.error(t('admin.v2.verificationReview.evidenceNotConfigured'))
    } else {
      // 404/403 同一个事实：这条记录没有可读的凭证材料（免材料通道、过期清理或越权），不区分码
      ElMessage.error(t('admin.v2.verificationReview.evidenceMissing'))
    }
  } finally {
    evidenceLoading.value = false
  }
}

type Phase = 'loading' | 'empty' | 'error' | 'success' | 'submitting'

const phase = ref<Phase>('loading')
const errorText = ref('')
const rows = ref<StudentVerification[]>([])
/**
 * el-table 的插槽作用域把行标成 `DefaultRow`（Element Plus 不泛型化插槽），
 * 而本表的数据源恒为 `StudentVerification[]`。在这一处收窄，保住动作函数的真实签名
 * （缺字段直接编译不过），比在每个按钮里各写一次 `as` 更省。
 */
function asRow(row: unknown): StudentVerification {
  return row as StudentVerification
}
const hasMore = ref(false)
const nextCursor = ref<string | null>(null)
/** '' 表示不过滤（契约里 status 是可选查询参数）。 */
const statusFilter = ref('PENDING')

/** 行内缺 version 的拦截计数：契约保证下发 version，出现该计数即服务端违约，必须暴露。 */
const blockedMissingVersionCount = ref(0)
/** 乐观锁冲突计数：409 OPTIMISTIC_LOCK_CONFLICT 的发生次数（测试与排查用）。 */
const conflictCount = ref(0)

const dialogVisible = ref(false)
const activeAction = ref<ReviewAction | null>(null)
/** 打开弹窗那一刻的行快照：expectedVersion 与之绑定，列表刷新不影响已打开的提交语义。 */
const activeRow = ref<StudentVerification | null>(null)
const form = ref({
  note: '',
  reason: '',
  expiresAt: '',
  otpCode: '',
})

const dialogTitle = computed(() => {
  if (activeAction.value === 'APPROVE') return t('admin.v2.verificationReview.actionApprove')
  if (activeAction.value === 'REJECT') return t('admin.v2.verificationReview.actionReject')
  if (activeAction.value === 'REVOKE') return t('admin.v2.verificationReview.actionRevoke')
  return ''
})

/** 通过时可选填认证有效期；留空走学校默认有效期，填写也只允许缩短。 */
const showExpiresInput = computed(() => activeAction.value === 'APPROVE')

const confirmButtonText = computed(() => {
  if (activeAction.value === 'APPROVE') return t('admin.v2.verificationReview.confirmApprove')
  if (activeAction.value === 'REJECT') return t('admin.v2.verificationReview.confirmReject')
  if (activeAction.value === 'REVOKE') return t('admin.v2.verificationReview.confirmRevoke')
  return t('admin.v2.common.confirm')
})

async function reload(): Promise<void> {
  phase.value = 'loading'
  errorText.value = ''
  nextCursor.value = null
  try {
    const page = await listAdminVerifications({ status: statusFilter.value || undefined, limit: 20 })
    rows.value = page.items
    nextCursor.value = page.nextCursor
    hasMore.value = page.hasMore && page.nextCursor !== null
    phase.value = page.items.length === 0 ? 'empty' : 'success'
  } catch (cause) {
    errorText.value = describeLoadFailure(cause)
    phase.value = 'error'
  }
}

async function loadMore(): Promise<void> {
  if (!nextCursor.value || phase.value === 'submitting') return
  phase.value = 'submitting'
  try {
    const page = await listAdminVerifications({ status: statusFilter.value || undefined, limit: 20, cursor: nextCursor.value })
    rows.value = [...rows.value, ...page.items]
    nextCursor.value = page.nextCursor
    hasMore.value = page.hasMore && page.nextCursor !== null
  } catch (cause) {
    ElMessage.error(describeLoadFailure(cause))
  } finally {
    phase.value = rows.value.length > 0 ? 'success' : 'empty'
  }
}

function openAction(row: StudentVerification, action: ReviewAction): void {
  // fail-closed：行内没有乐观锁版本号就绝不发起审核动作——没有 version 的请求要么被服务端拒绝，
  // 要么退化成"后写覆盖先写"，两者都比明确拦截更糟。
  if (row.version === undefined) {
    blockedMissingVersionCount.value += 1
    ElMessage.warning(t('admin.v2.verificationReview.missingLockVersion'))
    return
  }
  // 状态守卫：通过/驳回只对 PENDING，撤销只对 VERIFIED（状态机的客户端兜底，服务端仍终审）。
  const allowed = action === 'REVOKE' ? row.status === 'VERIFIED' : row.status === 'PENDING'
  if (!allowed) {
    ElMessage.warning(t('admin.v2.verificationReview.stateNotActionable'))
    return
  }
  activeRow.value = row
  activeAction.value = action
  form.value = { note: '', reason: '', expiresAt: '', otpCode: '' }
  dialogVisible.value = true
}

function cancelAction(): void {
  dialogVisible.value = false
  activeAction.value = null
  activeRow.value = null
}

function isRejectReason(value: string): value is RejectReason {
  return REJECT_REASONS.some((item) => item.value === value)
}

function isRevokeReason(value: string): value is RevokeReason {
  return REVOKE_REASONS.some((item) => item.value === value)
}

/** 校验通过后待提交的请求体：三个动作的契约类型互不相同，用可辨识联合逐一钉死。 */
type PreparedRequest =
  | { kind: 'APPROVE'; body: Schemas['AdminReviewRequest'] }
  | { kind: 'REJECT'; body: Schemas['AdminRejectRequest'] }
  | { kind: 'REVOKE'; body: Schemas['AdminRevokeRequest'] }

/**
 * 本地校验并构造请求体。所有"必不合法"的分支都在进入提交态之前返回，
 * 保证任何早退都不会把页面留在 `submitting`（按钮永久禁用）。
 * `expectedVersion` 取打开弹窗时的行快照 `activeRow.version`，与契约一一对应。
 */
function prepareRequest(): PreparedRequest | null {
  const row = activeRow.value
  const action = activeAction.value
  if (!row || !action || phase.value === 'submitting') return null

  const version = row.version
  if (version === undefined) {
    blockedMissingVersionCount.value += 1
    ElMessage.warning(t('admin.v2.verificationReview.missingLockVersion'))
    dialogVisible.value = false
    return null
  }

  const note = form.value.note.trim()
  const otpCode = form.value.otpCode.trim()
  if (note.length > 512) {
    ElMessage.warning(t('admin.v2.verificationReview.noteTooLong'))
    return null
  }
  if (otpCode.length > 16) {
    ElMessage.warning(t('admin.v2.verificationReview.otpTooLong'))
    return null
  }

  if (action === 'APPROVE') {
    // AdminReviewRequest：note 必填（契约 minLength 2，进审计）
    if (note.length < 2) {
      ElMessage.warning(t('admin.v2.verificationReview.noteTooShort'))
      return null
    }
    const expiresAt = form.value.expiresAt.trim()
    if (expiresAt !== '' && !/^\d{4}-\d{2}-\d{2}$/.test(expiresAt)) {
      ElMessage.warning(t('admin.v2.verificationReview.expiresAtInvalid'))
      return null
    }
    return {
      kind: 'APPROVE',
      body: {
        note,
        expectedVersion: version,
        ...(expiresAt !== '' ? { expiresAt } : {}),
        ...(otpCode !== '' ? { otpCode } : {}),
      },
    }
  }

  const reason = form.value.reason
  if (action === 'REJECT') {
    // AdminRejectRequest：reason 是封闭枚举且必填
    if (!isRejectReason(reason)) {
      ElMessage.warning(t('admin.v2.verificationReview.rejectReasonRequired'))
      return null
    }
    return {
      kind: 'REJECT',
      body: {
        reason,
        expectedVersion: version,
        ...(note !== '' ? { note } : {}),
        ...(otpCode !== '' ? { otpCode } : {}),
      },
    }
  }

  if (!isRevokeReason(reason)) {
    // AdminRevokeRequest：reason 是封闭枚举且必填
    ElMessage.warning(t('admin.v2.verificationReview.revokeReasonRequired'))
    return null
  }
  return {
    kind: 'REVOKE',
    body: {
      reason,
      expectedVersion: version,
      ...(note !== '' ? { note } : {}),
      ...(otpCode !== '' ? { otpCode } : {}),
    },
  }
}

async function confirmAction(): Promise<void> {
  const row = activeRow.value
  if (!row) return
  const prepared = prepareRequest()
  if (!prepared) return

  phase.value = 'submitting'
  try {
    if (prepared.kind === 'APPROVE') {
      await approveVerification(row.id, prepared.body)
    } else if (prepared.kind === 'REJECT') {
      await rejectVerification(row.id, prepared.body)
    } else {
      await revokeVerification(row.id, prepared.body)
    }

    ElMessage.success(t('admin.v2.verificationReview.submittedToast', { action: confirmButtonText.value, version: String(prepared.body.expectedVersion) }))
    dialogVisible.value = false
    activeAction.value = null
    activeRow.value = null
    await reload()
  } catch (cause) {
    phase.value = rows.value.length > 0 ? 'success' : 'empty'
    if (cause instanceof V2ApiError && cause.code === OPTIMISTIC_LOCK_CONFLICT_CODE) {
      // 乐观锁冲突：别人的审核结论先落库了。明确告知、关掉弹窗、拉最新列表，
      // 绝不带着旧版本静默重试（那正是乐观锁要防的覆盖写）。
      conflictCount.value += 1
      dialogVisible.value = false
      activeAction.value = null
      activeRow.value = null
      ElMessage.error(t('admin.v2.verificationReview.conflictReloaded'))
      await reload()
      return
    }
    // 只呈现码与 trace：这条分支没刷新过列表，不能说"已刷新"那种话
    ElMessage.error(describeFailure(cause))
  }
}

defineExpose({
  phase,
  errorText,
  rows,
  hasMore,
  statusFilter,
  dialogVisible,
  activeAction,
  activeRow,
  form,
  blockedMissingVersionCount,
  conflictCount,
  reload,
  loadMore,
  openAction,
  cancelAction,
  confirmAction,
  verificationTypeText,
  deadlineCell,
  openEvidence,
  evidenceVisible,
  evidenceLoading,
  evidenceUrl,
  evidenceExpiresAt,
  now,
})

onMounted(() => {
  void reload()
})
</script>

<style scoped>
.v2-verification-review__bar {
  display: flex;
  align-items: center;
  gap: 12px;
}
.v2-verification-review__title {
  font-weight: 600;
}
.v2-verification-review__select {
  width: 140px;
}
.v2-verification-review__reason {
  width: 240px;
}
.v2-verification-review__phase {
  padding: 48px 0;
  text-align: center;
  color: var(--feige-text-secondary);
}
.v2-verification-review__phase--error {
  color: var(--feige-danger-text);
}
.v2-verification-review__more {
  display: flex;
  justify-content: center;
  padding-top: 12px;
}
.v2-verification-review__noop {
  color: var(--feige-text-secondary);
  font-size: 12px;
}
/* 合并列的上下两行：主事实在上、版本/结论/有效期在下；次级色 + 等宽数字便于对齐。 */
.v2-verification-review__stack {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 2px;
  line-height: 1.4;
}
.v2-verification-review__sub {
  color: var(--feige-text-secondary);
  font-size: 12px;
  font-variant-numeric: tabular-nums;
}
.v2-verification-review__outcome {
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.v2-verification-review__table :deep(.v2-verification-review__actions-col .cell) {
  white-space: nowrap;
  padding: 6px 8px;
}
.v2-verification-review__dialog-fact {
  margin: 0 0 12px;
  color: var(--feige-text-secondary);
  font-size: 13px;
}
.v2-verification-review__evidence {
  width: 100%;
  max-height: 420px;
  border-radius: 8px;
}
</style>
