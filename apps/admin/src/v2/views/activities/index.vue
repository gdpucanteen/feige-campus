<template>
  <div class="v2-activities">
    <el-card>
      <template #header>
        <div class="v2-activities__bar">
          <span class="v2-activities__title">{{ t('admin.v2.activities.title') }}</span>
          <el-select v-model="stateFilter" class="v2-activities__select"
                     :placeholder="t('admin.v2.common.allStates')">
            <el-option :label="t('admin.v2.common.allStates')" value="" />
            <el-option v-for="value in ACTIVITY_STATE_DOMAIN" :key="value" :value="value"
                       :label="releaseStateText(value)" />
          </el-select>
          <el-button :disabled="list.busy.value" @click="list.reload()">{{ t('admin.v2.common.refresh') }}</el-button>
          <el-button type="primary" :disabled="list.busy.value" @click="openCreate">{{ t('admin.v2.activities.create') }}</el-button>
        </div>
      </template>

      <p v-if="list.localNote.value" class="v2-activities__note">{{ list.localNote.value }}</p>

      <div v-if="list.phase.value === 'loading' && list.loaded.value.length === 0" class="v2-activities__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="list.phase.value === 'error'" class="v2-activities__phase v2-activities__phase--error">
        <p>{{ list.errorText.value }}</p>
        <el-button @click="list.reload()">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <el-empty v-else-if="list.phase.value === 'empty'" :description="t('admin.v2.activities.empty')" />

      <template v-else>
        <el-table :data="list.rows.value" class="v2-activities__table" :fit="true">
          <!-- 2026-11-13：9 列最小合计 1460 对 1082，横向滚 378px。ID 缩短、时间双列改两行、
               低频动作收进「更多操作」，结果 9 列 1080，一屏无横滚。 -->
          <el-table-column :label="t('admin.v2.activities.colId')" width="118">
            <template #default="{ row }">
              <span class="v2-activities__id" :title="asRow(row).id">{{ shortId(asRow(row).id) }}</span>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colTitle')" min-width="117">
            <template #default="{ row }">{{ maskedOrDash(asRow(row).title) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colState')" width="100">
            <template #default="{ row }">
              <el-tag :type="releaseStateTag(asRow(row).state)">{{ releaseStateText(asRow(row).state) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.activities.colSignup')" width="104">
            <template #default="{ row }">{{ optional(asRow(row).signedUpCount) }} / {{ optional(asRow(row).capacity) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.activities.colTicket')" width="84">
            <template #default="{ row }">{{ ticketText(asRow(row)) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.activities.colTimeRange')" min-width="150">
            <template #default="{ row }">
              <div class="v2-activities__time">
                <span>{{ formatRfc3339(asRow(row).startsAt) }}</span>
                <span class="v2-activities__time-end">→ {{ formatRfc3339(asRow(row).endsAt) }}</span>
              </div>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.activities.colSettledAt')" width="104">
            <template #default="{ row }">
              <span v-if="timeParts(asRow(row).settledAt)" class="v2-activities__time">
                <span>{{ timeParts(asRow(row).settledAt)!.date }}</span>
                <span class="v2-activities__time-end">{{ timeParts(asRow(row).settledAt)!.time }}</span>
              </span>
              <span v-else>—</span>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.activities.colLocation')" width="125">
            <template #default="{ row }">{{ optional(asRow(row).location) }}</template>
          </el-table-column>
          <el-table-column fixed="right" :label="t('admin.v2.activities.colAction')" width="180"
                           class-name="v2-activities__actions-col">
            <template #default="{ row }">
              <div class="v2-activities__row-actions">
                <el-button size="small" @click="openSignups(asRow(row))">{{ t('admin.v2.activities.actionSignups') }}</el-button>
                <!-- 编辑/结算/取消按状态各自出现，不渲染永远点不动的灰按钮 -->
                <el-dropdown
                  v-if="editable(asRow(row)) || settleable(asRow(row)) || cancellable(asRow(row))"
                  trigger="click"
                  :disabled="list.busy.value"
                  @command="(command: string) => rowCommand(asRow(row), command)"
                >
                  <el-button size="small" class="v2-activities__more-btn">{{ t('admin.v2.common.moreActions') }}</el-button>
                  <template #dropdown>
                    <el-dropdown-menu>
                      <el-dropdown-item v-if="editable(asRow(row))" command="EDIT">{{ t('admin.v2.activities.actionEdit') }}</el-dropdown-item>
                      <el-dropdown-item v-if="settleable(asRow(row))" command="SETTLE" data-test="activity-settle">{{ t('admin.v2.activities.actionSettle') }}</el-dropdown-item>
                      <el-dropdown-item v-if="cancellable(asRow(row))" command="CANCEL" class="v2-activities__menu-danger" data-test="activity-cancel">{{ t('admin.v2.activities.actionCancel') }}</el-dropdown-item>
                    </el-dropdown-menu>
                  </template>
                </el-dropdown>
              </div>
            </template>
          </el-table-column>
        </el-table>

        <div v-if="list.hasMore.value" class="v2-activities__more">
          <el-button :loading="list.loadingMore.value" @click="list.loadMore()">{{ t('admin.v2.common.loadMore') }}</el-button>
        </div>
      </template>
    </el-card>

    <el-dialog v-model="createVisible" :close-on-click-modal="false" :before-close="beforeCreateClose" :title="t('admin.v2.activities.create')" width="560px">
      <el-form>
        <el-form-item :label="t('admin.v2.activities.labelTitle')" required>
          <el-input v-model="createForm.title" maxlength="120" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.activities.labelDescription')">
          <el-input v-model="createForm.description" type="textarea" :rows="3" maxlength="20000"
                    data-test="activity-description" :placeholder="t('admin.v2.activities.descriptionPlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.activities.labelLocation')">
          <el-input v-model="createForm.location" maxlength="200" show-word-limit
                    data-test="activity-location" :placeholder="t('admin.v2.activities.locationPlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.activities.labelCover')">
          <div class="v2-activities__cover">
            <img v-if="createCoverPreview" :src="createCoverPreview" class="v2-activities__cover-img" alt="" />
            <span v-else class="v2-activities__cover-empty">{{ t('admin.v2.activities.coverEmpty') }}</span>
            <div class="v2-activities__cover-actions">
              <el-button size="small" :loading="createCoverUploading" data-test="activity-cover-upload"
                         @click="triggerCoverInput('create')">
                {{ createCoverMediaId ? t('admin.v2.activities.coverReplace') : t('admin.v2.activities.coverUpload') }}
              </el-button>
              <el-button v-if="createCoverMediaId" size="small" plain @click="clearCover('create')">
                {{ t('admin.v2.activities.coverClear') }}
              </el-button>
            </div>
            <input ref="createCoverInput" type="file" accept="image/*" hidden
                   @change="onCoverFileChange($event, 'create')" />
          </div>
          <p class="v2-activities__cover-hint">{{ t('admin.v2.activities.coverHint') }}</p>
        </el-form-item>
        <el-form-item :label="t('admin.v2.activities.labelCapacity')">
          <el-input-number v-model="createForm.capacity" :min="0" :max="100000" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.activities.labelTicket')">
          <el-input-number v-model="createForm.ticketAmountMinor" :min="0" :step="100" />
          <span class="v2-activities__unit">{{ t('admin.v2.activities.feeUnit') }}</span>
        </el-form-item>
        <el-form-item :label="t('admin.v2.activities.labelStartsAt')" required>
          <el-date-picker v-model="createForm.startsAt" type="datetime" value-format="YYYY-MM-DDTHH:mm:ssZ" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.activities.labelEndsAt')" required>
          <el-date-picker v-model="createForm.endsAt" type="datetime" value-format="YYYY-MM-DDTHH:mm:ssZ" />
        </el-form-item>
      </el-form>
      <p class="v2-activities__hint">{{ t('admin.v2.activities.createHint') }}</p>
      <p v-if="createError" class="v2-activities__error">{{ createError }}</p>

      <template #footer>
        <el-button :disabled="list.busy.value" @click="closeCreate">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :disabled="list.busy.value" @click="submitCreate">{{ t('admin.v2.activities.create') }}</el-button>
      </template>
    </el-dialog>

    <!-- V158 编辑活动文案：标题/正文/地点。时间、容量、票价是用户已据此报名的承诺条件，不给编辑入口。 -->
    <el-dialog v-model="editVisible" :close-on-click-modal="false" :before-close="beforeEditClose"
               :title="t('admin.v2.activities.editTitle', { title: editActivityTitle || editForm.id })" width="560px">
      <el-form>
        <el-form-item :label="t('admin.v2.activities.labelTitle')" required>
          <el-input v-model="editForm.title" maxlength="120" data-test="activity-edit-title" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.activities.labelDescription')">
          <el-input v-model="editForm.description" type="textarea" :rows="4" maxlength="20000"
                    data-test="activity-edit-description" :placeholder="t('admin.v2.activities.descriptionPlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.activities.labelLocation')">
          <el-input v-model="editForm.location" maxlength="200" show-word-limit
                    data-test="activity-edit-location" :placeholder="t('admin.v2.activities.locationPlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.activities.labelCover')">
          <div class="v2-activities__cover">
            <img v-if="editCoverPreview" :src="editCoverPreview" class="v2-activities__cover-img" alt="" />
            <span v-else class="v2-activities__cover-empty">{{ t('admin.v2.activities.coverEmpty') }}</span>
            <div class="v2-activities__cover-actions">
              <el-button size="small" :loading="editCoverUploading" data-test="activity-edit-cover-upload"
                         @click="triggerCoverInput('edit')">
                {{ editCoverMediaId ? t('admin.v2.activities.coverReplace') : t('admin.v2.activities.coverUpload') }}
              </el-button>
              <el-button v-if="editCoverMediaId" size="small" plain data-test="activity-edit-cover-clear"
                         @click="clearCover('edit')">
                {{ t('admin.v2.activities.coverClear') }}
              </el-button>
            </div>
            <input ref="editCoverInput" type="file" accept="image/*" hidden
                   @change="onCoverFileChange($event, 'edit')" />
          </div>
          <p class="v2-activities__cover-hint">{{ t('admin.v2.activities.coverHint') }}</p>
        </el-form-item>
      </el-form>
      <p class="v2-activities__hint">{{ t('admin.v2.activities.editHint') }}</p>
      <p v-if="editError" class="v2-activities__error">{{ editError }}</p>

      <template #footer>
        <el-button :disabled="list.busy.value" @click="closeEdit">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :disabled="list.busy.value" @click="submitEdit">{{ t('admin.v2.common.save') }}</el-button>
      </template>
    </el-dialog>
    <el-drawer v-model="signupDrawerVisible" size="640px"
               :title="t('admin.v2.activities.signupTitle', { title: signupActivityTitle || signupActivityId })">
      <div v-if="signups.phase.value === 'loading' && signups.loaded.value.length === 0" class="v2-activities__phase">
        {{ t('admin.v2.common.loading') }}
      </div>
      <div v-else-if="signups.phase.value === 'error'" class="v2-activities__phase v2-activities__phase--error">
        <p>{{ signups.errorText.value }}</p>
        <el-button @click="signups.reload()">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <el-empty v-else-if="signups.phase.value === 'empty'" :description="t('admin.v2.activities.signupEmpty')" />
      <template v-else>
        <el-table :data="signups.rows.value" size="small">
          <el-table-column :label="t('admin.v2.activities.colAccount')" prop="accountId" min-width="220" />
          <el-table-column :label="t('admin.v2.activities.colSignupState')" width="100">
            <template #default="{ row }">
              <el-tag :type="row.state === 'CHECKED_IN' ? 'success' : row.state === 'CANCELLED' ? 'info' : 'warning'">
                {{ signupStateText(row.state) }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.activities.colSignedUpAt')" width="180">
            <template #default="{ row }">{{ formatRfc3339(row.createdAt) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.activities.colCheckedInAt')" width="180">
            <template #default="{ row }">{{ row.checkedInAt ? formatRfc3339(row.checkedInAt) : '—' }}</template>
          </el-table-column>
          <el-table-column fixed="right" :label="t('admin.v2.activities.colAction')" width="90">
            <template #default="{ row }">
              <el-button v-if="row.state === 'SIGNED_UP'" size="small" type="primary" @click="checkIn(row)">
                {{ t('admin.v2.activities.actionCheckIn') }}
              </el-button>
            </template>
          </el-table-column>
        </el-table>
        <div v-if="signups.hasMore.value" class="v2-activities__more">
          <el-button :loading="signups.loadingMore.value" @click="signups.loadMore()">
            {{ t('admin.v2.common.loadMore') }}
          </el-button>
        </div>
      </template>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：活动列表 + 新建（Admin 端）。
 *
 * `POST /api/v2/admin/activities` 已装配（ActivityApplicationService）：起期在未来即 OPEN
 * （报名型活动"建单即开报"，服务端拒绝过去的起期——没有独立的开报路由，DRAFT 是空壳）。
 * location 自 V155 起、description 自 V158 起、coverMediaId 自 V161 起是真实可写字段：表单可填、
 * 列表/详情回显，用户端有值才渲染（封面存 mediaId，用户端按 mediaId 现签 URL）。
 * V158 另加 PUT /activities/{id} 编辑文案三格（标题/介绍/地点），V161 同一入口支持换封面/清空；
 * 时间/容量/票价是已成立的报名承诺条件，本迭代没有变更通知/退款链路，刻意不给入口。
 * 报名/签到/取消/结算四个动作都有真实路由：报名名单与扫码核销走 V94，取消走 V159（同事务作废报名+退款），
 * 结算走 V161（活动结束后封账，返回报名/候补/签到/取消/失效快照）。开奖仍无契约路由，不做按钮。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { createActivity, getActivity, listActivities, listAdminActivitySignups, checkInActivitySignup, updateActivityCopy, cancelActivity, settleActivity, completeMediaUpload, createMedia, getAdminMediaDownloadUrl, type AdminActivitySignup } from '../../api/admin'
import { ACTIVITY_STATE_DOMAIN, formatMoneyMinor, formatRfc3339, maskedOrDash, releaseStateTag, releaseStateText } from '../shared/format'
import { describeActionFailure } from '../shared/errors'
import { useUnsavedDialogGuard } from '../shared/useUnsavedDialogGuard'
import { useCursorList } from '../shared/useCursorList'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type ActivityRow = Schemas['Activity']

const { t } = useI18n()

const stateFilter = ref<'' | Schemas['AdminActivityState']>('')


const list = useCursorList<ActivityRow, { state?: Schemas['AdminActivityState'] }>({
  fetchPage: (query) => listActivities(query),
  filter: () => ({ state: stateFilter.value === '' ? undefined : stateFilter.value }),
})

/** state 现在真的进 SQL 了：换筛选必须重新打一次服务端，否则下拉框改的是一个没人读的本地响应式值——点了没反应，比假筛选更难发现。 */
watch(stateFilter, () => void list.reload())

function asRow(row: unknown): ActivityRow {
  return row as ActivityRow
}

function optional(value: unknown): string {
  return value === undefined || value === null || value === '' ? t('admin.v2.activities.notIssued') : String(value)
}

/** 0 与"没下发"是两件事：0 = 免费活动（契约注明），缺字段 = 管理端行视图无此事实。 */
function ticketText(row: ActivityRow): string {
  if (row.ticketAmountMinor === undefined) return t('admin.v2.activities.notIssued')
  return row.ticketAmountMinor === 0 ? t('admin.v2.activities.free') : formatMoneyMinor(row.ticketAmountMinor, row.currency)
}

// ---------- V94 报名名单 / 现场签到（名单含取消与候补行） ----------
const signupDrawerVisible = ref(false)
const signupActivityId = ref('')
const signupActivityTitle = ref('')
const signups = useCursorList<AdminActivitySignup, { activityId: string }>({
  fetchPage: (query) => listAdminActivitySignups(query.activityId,
    { cursor: query.cursor, limit: query.limit }),
  filter: () => ({ activityId: signupActivityId.value }),
})

function openSignups(row: ActivityRow): void {
  signupActivityId.value = row.id
  signupActivityTitle.value = row.title ?? ''
  signupDrawerVisible.value = true
  void signups.reload()
}

function signupStateText(state: string): string {
  if (state === 'SIGNED_UP') return t('admin.v2.activities.signupStateSignedUp')
  if (state === 'WAITLISTED') return t('admin.v2.activities.signupStateWaitlisted')
  if (state === 'CHECKED_IN') return t('admin.v2.activities.signupStateCheckedIn')
  if (state === 'CANCELLED') return t('admin.v2.activities.signupStateCancelled')
  if (state === 'PENDING_PAYMENT') return t('admin.v2.activities.signupStatePendingPayment')
  if (state === 'EXPIRED') return t('admin.v2.activities.signupStateExpired')
  return state
}

async function checkIn(row: AdminActivitySignup): Promise<void> {
  if (signups.phase.value === 'submitting') return
  const result = await signups.runAction(() => checkInActivitySignup(row.id))
  if (!result.ok) {
    ElMessage.warning(describeActionFailure(result.cause))
    return
  }
  ElMessage.success(t('admin.v2.activities.checkedIn'))
  await signups.reload()
}

const createVisible = ref(false)
const createError = ref('')
const createCoverMediaId = ref<string | null>(null)
const createCoverPreview = ref('')
const createCoverUploading = ref(false)
const createCoverInput = ref<HTMLInputElement | null>(null)
const createForm = ref({
  title: '',
  description: '',
  location: '',
  capacity: 0,
  ticketAmountMinor: 0,
  startsAt: '',
  endsAt: '',
})
const createBaseline = ref('')

const createSnapshot = () => JSON.stringify({ form: createForm.value, cover: createCoverMediaId.value })
const createDirty = computed(() => createVisible.value && createSnapshot() !== createBaseline.value)
const { guardClose: guardCreateClose } = useUnsavedDialogGuard(() => createDirty.value)

function beforeCreateClose(done: () => void): void {
  guardCreateClose(done)
}

function closeCreate(): void {
  guardCreateClose(() => { createVisible.value = false })
}

function openCreate(): void {
  createError.value = ''
  createCoverMediaId.value = null
  createCoverPreview.value = ''
  createForm.value = { title: '', description: '', location: '', capacity: 0, ticketAmountMinor: 0, startsAt: '', endsAt: '' }
  createBaseline.value = createSnapshot()
  createVisible.value = true
}

// ---------- V161 封面：与 contact-config 同一套媒体三步（createMedia → PUT 直传 → complete） ----------
type CoverScope = 'create' | 'edit'

function setCoverMediaId(scope: CoverScope, mediaId: string | null): void {
  if (scope === 'create') createCoverMediaId.value = mediaId
  else editCoverMediaId.value = mediaId
}

function setCoverPreview(scope: CoverScope, url: string): void {
  if (scope === 'create') createCoverPreview.value = url
  else editCoverPreview.value = url
}

function triggerCoverInput(scope: CoverScope): void {
  (scope === 'create' ? createCoverInput.value : editCoverInput.value)?.click()
}

/** 现签短时效预览 URL；签名失败空置但保留 mediaId，保存能力不受影响。 */
async function ensureCoverPreview(mediaId: string, scope: CoverScope): Promise<void> {
  try {
    const res = await getAdminMediaDownloadUrl(mediaId)
    setCoverPreview(scope, res.url)
  } catch {
    setCoverPreview(scope, '')
  }
}

function clearCover(scope: CoverScope): void {
  setCoverMediaId(scope, null)
  setCoverPreview(scope, '')
}

async function onCoverFileChange(event: Event, scope: CoverScope): Promise<void> {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  if (!file) return
  if (scope === 'create') createCoverUploading.value = true
  else editCoverUploading.value = true
  try {
    const buffer = await file.arrayBuffer()
    const digest = await crypto.subtle.digest('SHA-256', buffer)
    const sha256Hex = Array.from(new Uint8Array(digest)).map((b) => b.toString(16).padStart(2, '0')).join('')
    const media = await createMedia({
      fileName: file.name,
      mimeType: file.type || 'application/octet-stream',
      sizeBytes: file.size,
      checksumSha256: sha256Hex,
      purpose: 'CONTENT_IMAGE',
    })
    if (!media.uploadUrl) throw new Error('no upload url')
    const put = await fetch(media.uploadUrl, { method: 'PUT', body: file })
    if (!put.ok) throw new Error(`PUT ${put.status}`)
    const completed = await completeMediaUpload(media.id)
    // fail-closed：未过审/隔离的图不进活动封面。封面面向全校，必须先 AVAILABLE
    if (completed.state !== 'AVAILABLE') {
      ElMessage.warning(t('admin.v2.activities.coverNotAvailable', { state: completed.state }))
      return
    }
    const mediaId = String(completed.id)
    setCoverMediaId(scope, mediaId)
    await ensureCoverPreview(mediaId, scope)
    ElMessage.success(t('admin.v2.activities.coverUploaded'))
  } catch {
    ElMessage.error(t('admin.v2.activities.coverUploadFailed'))
  } finally {
    if (scope === 'create') createCoverUploading.value = false
    else editCoverUploading.value = false
    input.value = ''
  }
}

async function submitCreate(): Promise<void> {
  if (list.phase.value === 'submitting') return
  const title = createForm.value.title.trim()
  if (title === '' || title.length > 120) {
    createError.value = t('admin.v2.activities.titleRequired')
    return
  }
  if (createForm.value.startsAt === '' || createForm.value.endsAt === '') {
    createError.value = t('admin.v2.activities.timeRangeRequired')
    return
  }
  const startsAt = new Date(createForm.value.startsAt)
  const endsAt = new Date(createForm.value.endsAt)
  if (!(endsAt > startsAt)) {
    createError.value = t('admin.v2.activities.endAfterStart')
    return
  }
  if (!(startsAt > new Date())) {
    createError.value = t('admin.v2.activities.startInFuture')
    return
  }
  createError.value = ''
  const body: Schemas['ActivityCreateRequest'] = {
    title,
    capacity: createForm.value.capacity,
    ticketAmountMinor: createForm.value.ticketAmountMinor,
    currency: 'CNY',
    startsAt: startsAt.toISOString().replace(/\.\d{3}Z$/, 'Z'),
    endsAt: endsAt.toISOString().replace(/\.\d{3}Z$/, 'Z'),
  }
  // 地点/正文留空即"未填"：契约允许缺省，不把空串写进库（空串会在客户端渲染成空标签而不是「—」）
  const location = createForm.value.location.trim()
  if (location !== '') body.location = location
  const description = createForm.value.description.trim()
  if (description !== '') body.description = description
  if (createCoverMediaId.value) body.coverMediaId = createCoverMediaId.value
  const result = await list.runAction(() => createActivity(body))
  if (!result.ok) {
    createError.value = describeActionFailure(result.cause)
    return
  }
  createVisible.value = false
  ElMessage.success(t('admin.v2.activities.created', { title: result.value.title }))
  await list.reload()
}

// ---------- V158 编辑文案三格 + V161 封面 ----------
const editVisible = ref(false)
const editError = ref('')
const editActivityTitle = ref('')
const editCoverMediaId = ref<string | null>(null)
const editCoverPreview = ref('')
const editCoverUploading = ref(false)
const editCoverInput = ref<HTMLInputElement | null>(null)
const editForm = ref({ id: '', title: '', description: '', location: '' })
const editBaseline = ref('')

const editSnapshot = () => JSON.stringify({ form: editForm.value, cover: editCoverMediaId.value })
const editDirty = computed(() => editVisible.value && editSnapshot() !== editBaseline.value)
const { guardClose: guardEditClose } = useUnsavedDialogGuard(() => editDirty.value)

function beforeEditClose(done: () => void): void {
  guardEditClose(done)
}

function closeEdit(): void {
  guardEditClose(() => { editVisible.value = false })
}

async function openEdit(row: ActivityRow): Promise<void> {
  editError.value = ''
  editActivityTitle.value = row.title ?? ''
  editCoverMediaId.value = row.coverMediaId ?? null
  editCoverPreview.value = ''
  editForm.value = { id: row.id, title: row.title ?? '', description: '', location: row.location ?? '' }
  try {
    // 列表行的 description 是加密列投影（不可读），必须按 id 取一次解密后的详情，
    // 否则这里回填空串，保存时会把已有正文覆盖成 null
    const detail = await getActivity(row.id)
    editForm.value = {
      id: detail.id,
      title: detail.title,
      description: detail.description ?? '',
      location: detail.location ?? '',
    }
    editCoverMediaId.value = detail.coverMediaId ?? null
    if (editCoverMediaId.value) void ensureCoverPreview(editCoverMediaId.value, 'edit')
    editBaseline.value = editSnapshot()
    editVisible.value = true
  } catch (error) {
    ElMessage.warning(describeActionFailure(error))
  }
}

async function submitEdit(): Promise<void> {
  if (list.phase.value === 'submitting') return
  const title = editForm.value.title.trim()
  if (title === '' || title.length > 120) {
    editError.value = t('admin.v2.activities.titleRequired')
    return
  }
  editError.value = ''
  const body: Schemas['ActivityUpdateCopyRequest'] = { title }
  const description = editForm.value.description.trim()
  // 清空正文要显式传 null：optional 字段缺席 = 不改，不传就等于"删不掉"
  body.description = description === '' ? null : description
  const location = editForm.value.location.trim()
  body.location = location === '' ? null : location
  // 封面 PUT 是完整替换：null 即清空，不能省略（省略就变成"永远删不掉"）
  body.coverMediaId = editCoverMediaId.value ?? null
  const result = await list.runAction(() => updateActivityCopy(editForm.value.id, body))
  if (!result.ok) {
    editError.value = describeActionFailure(result.cause)
    return
  }
  editVisible.value = false
  ElMessage.success(t('admin.v2.activities.updated', { title: result.value.title }))
  await list.reload()
}

// ---------- V159 取消活动（同事务作废报名 + 已支付票退款） ----------
function cancellable(row: ActivityRow): boolean {
  if (row.state !== 'OPEN' && row.state !== 'FULL') return false
  const startsAt = Date.parse(row.startsAt)
  return Number.isFinite(startsAt) && startsAt > Date.now()
}

async function cancelEvent(row: ActivityRow): Promise<void> {
  try {
    await ElMessageBox.confirm(
      t('admin.v2.activities.cancelConfirmBody'),
      t('admin.v2.activities.cancelConfirmTitle'),
      { type: 'warning' })
  } catch {
    return
  }
  const result = await list.runAction(() => cancelActivity(row.id))
  if (!result.ok) {
    ElMessage.warning(describeActionFailure(result.cause))
    return
  }
  ElMessage.success(t('admin.v2.activities.cancelled', {
    cancelled: result.value.cancelledSignups,
    refunds: result.value.refunds,
  }))
  await list.reload()
}

// ---------- V161 结算封账（活动结束后冻结名单，返回报名/签到/候补快照） ----------
function editable(row: ActivityRow): boolean {
  return row.state !== 'SETTLED'
}

/** 只有已闭（CLOSED）且确已过结束时刻才显示结算：OPEN/FULL 的时间闸由清扫器先落 CLOSED。 */
function settleable(row: ActivityRow): boolean {
  // 与服务端四道闸同源：OPEN/FULL 在结束时刻后同样可封账（清扫器尚未转 CLOSED 时不能把入口藏掉）；
  // 取消/草案/已结算由状态直接排除，待支付锁座与跨校由服务端继续裁决。
  if (row.state !== 'OPEN' && row.state !== 'FULL' && row.state !== 'CLOSED') return false
  const endsAt = Date.parse(row.endsAt)
  return Number.isFinite(endsAt) && endsAt <= Date.now()
}

async function settleEvent(row: ActivityRow): Promise<void> {
  try {
    await ElMessageBox.confirm(
      t('admin.v2.activities.settleConfirmBody'),
      t('admin.v2.activities.settleConfirmTitle'),
      { type: 'warning' })
  } catch {
    return
  }
  const result = await list.runAction(() => settleActivity(row.id))
  if (!result.ok) {
    ElMessage.warning(describeActionFailure(result.cause))
    return
  }
  ElMessage.success(t('admin.v2.activities.settled', {
    checkedIn: result.value.checkedIn,
    signedUp: result.value.signedUp,
    waitlisted: result.value.waitlisted,
    cancelled: result.value.cancelled,
    expired: result.value.expired,
    total: result.value.totalSignups,
  }))
  await list.reload()
}

function rowCommand(row: ActivityRow, command: string): void {
  if (command === 'EDIT') {
    if (editable(row)) openEdit(row)
    return
  }
  if (command === 'SETTLE') {
    if (settleable(row)) void settleEvent(row)
    return
  }
  if (command === 'CANCEL') {
    if (cancellable(row)) void cancelEvent(row)
  }
}

/** 36 位 UUID 缩到 14 字符，全值挂 title；列表只做识别，复制走详情/审计。 */
function shortId(value?: string): string {
  if (!value) return '—'
  return value.length > 16 ? `${value.slice(0, 8)}…${value.slice(-4)}` : value
}

/** 110px 列放不下完整时间戳：日期一行、时刻一行，避免被浏览器从中间硬折。 */
function timeParts(value?: string): { date: string; time: string } | null {
  const text = formatRfc3339(value)
  if (!text) return null
  const [date, time = ''] = text.split(' ')
  return { date, time }
}

defineExpose({ list, stateFilter, optional, ticketText, openCreate, submitCreate, createVisible, createError,
  createForm, createCoverMediaId, createCoverPreview, createCoverUploading, triggerCoverInput, clearCover,
  onCoverFileChange, createDirty, closeCreate, beforeCreateClose, signups, signupDrawerVisible, openSignups, signupStateText, checkIn,
  editVisible, editError, editForm, openEdit, submitEdit, editCoverMediaId, editCoverPreview,
  editDirty, closeEdit, beforeEditClose,
  editCoverUploading, cancellable, cancelEvent, editable, settleable, settleEvent, rowCommand })

onMounted(() => {
  void list.reload()
})
</script>

<style scoped>
.v2-activities__bar {
  display: flex;
  align-items: center;
  gap: 12px;
}
.v2-activities__title {
  font-weight: 600;
}
.v2-activities__select {
  width: 140px;
}
.v2-activities__note {
  margin: 0 0 8px;
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-activities__unit {
  margin-left: 8px;
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-activities__hint {
  margin: 4px 0 0;
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-activities__phase {
  padding: 48px 0;
  text-align: center;
  color: var(--feige-text-secondary);
}
.v2-activities__phase--error {
  color: var(--feige-danger-text);
}
.v2-activities__time {
  display: flex;
  flex-direction: column;
  line-height: 1.5;
  font-variant-numeric: tabular-nums;
}
.v2-activities__time-end {
  color: var(--feige-text-secondary);
}
/* 180px 单行：面上只留「报名名单 + 更多操作」，低频动作进下拉；不再用 260px 盖住地点列。 */
.v2-activities__table :deep(.v2-activities__actions-col .cell) {
  white-space: nowrap;
  padding: 6px 8px;
}
.v2-activities__row-actions {
  display: flex;
  align-items: center;
  gap: 6px;
  white-space: nowrap;
}
.v2-activities__more-btn {
  padding: 5px 9px;
}
.v2-activities__table :deep(.v2-activities__menu-danger) {
  color: var(--feige-danger-text);
}
.v2-activities__id {
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 12px;
  white-space: nowrap;
}
.v2-activities__more {
  display: flex;
  justify-content: center;
  padding-top: 12px;
}
.v2-activities__error {
  margin: 8px 0 0;
  color: var(--feige-danger-text);
  font-size: 13px;
}
.v2-activities__cover {
  display: flex;
  align-items: center;
  gap: 12px;
}
.v2-activities__cover-img {
  width: 148px;
  height: 84px;
  object-fit: cover;
  border-radius: 6px;
  border: 1px solid var(--el-border-color);
  background: var(--el-fill-color-lighter);
}
.v2-activities__cover-empty {
  width: 148px;
  height: 84px;
  display: flex;
  align-items: center;
  justify-content: center;
  border: 1px dashed var(--el-border-color);
  border-radius: 6px;
  color: var(--el-text-color-placeholder);
  font-size: 12px;
}
.v2-activities__cover-actions {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.v2-activities__cover-hint {
  margin: 2px 0 0;
  color: var(--feige-text-secondary);
  font-size: 12px;
  line-height: 1.5;
}
</style>
