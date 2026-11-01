<template>
  <div class="v2-activities">
    <el-card>
      <template #header>
        <div class="v2-activities__bar">
          <span class="v2-activities__title">{{ t('admin.v2.activities.title') }}</span>
          <el-select v-model="stateFilter" class="v2-activities__select">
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
        <el-table :data="list.rows.value" class="v2-activities__table">
          <el-table-column :label="t('admin.v2.activities.colId')" min-width="200">
            <template #default="{ row }">{{ asRow(row).id }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colTitle')" min-width="150">
            <template #default="{ row }">{{ maskedOrDash(asRow(row).title) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colState')" width="100">
            <template #default="{ row }">
              <el-tag :type="releaseStateTag(asRow(row).state)">{{ releaseStateText(asRow(row).state) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.activities.colSignup')" width="120">
            <template #default="{ row }">{{ optional(asRow(row).signedUpCount) }} / {{ optional(asRow(row).capacity) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.activities.colTicket')" width="110">
            <template #default="{ row }">{{ ticketText(asRow(row)) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.activities.colTimeRange')" min-width="230">
            <template #default="{ row }">
              {{ formatRfc3339(asRow(row).startsAt) }} → {{ formatRfc3339(asRow(row).endsAt) }}
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.activities.colLocation')" min-width="120">
            <template #default="{ row }">{{ optional(asRow(row).location) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.activities.colAction')" width="120">
            <template #default="{ row }">
              <el-button size="small" @click="openSignups(asRow(row))">{{ t('admin.v2.activities.actionSignups') }}</el-button>
            </template>
          </el-table-column>
        </el-table>

        <div v-if="list.hasMore.value" class="v2-activities__more">
          <el-button :loading="list.loadingMore.value" @click="list.loadMore()">{{ t('admin.v2.common.loadMore') }}</el-button>
        </div>
      </template>
    </el-card>

    <el-dialog v-model="createVisible" :title="t('admin.v2.activities.create')" width="560px">
      <el-form>
        <el-form-item :label="t('admin.v2.activities.labelTitle')" required>
          <el-input v-model="createForm.title" maxlength="120" />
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
        <el-button :disabled="list.busy.value" @click="createVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :disabled="list.busy.value" @click="submitCreate">{{ t('admin.v2.activities.create') }}</el-button>
      </template>
    </el-dialog>

    <!-- V94 报名名单 + 现场签到：名单含取消/候补行，现场要能回答“这个人为什么不在座位上”。 -->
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
          <el-table-column :label="t('admin.v2.activities.colAction')" width="90">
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
 * location/coverMediaId 在 activity 表上没有列：表单不提供这两个输入框，非空值服务端 400
 * （能力登记表各有一条 field 登记）。报名/签到/开奖/结算四个动作契约没有路由，这一页不做那四个按钮。
 */
import { onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { createActivity, listActivities, listAdminActivitySignups, checkInActivitySignup, type AdminActivitySignup } from '../../api/admin'
import { ACTIVITY_STATE_DOMAIN, formatMoneyMinor, formatRfc3339, maskedOrDash, releaseStateTag, releaseStateText } from '../shared/format'
import { describeActionFailure } from '../shared/errors'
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
const createForm = ref({
  title: '',
  capacity: 0,
  ticketAmountMinor: 0,
  startsAt: '',
  endsAt: '',
})

function openCreate(): void {
  createError.value = ''
  createForm.value = { title: '', capacity: 0, ticketAmountMinor: 0, startsAt: '', endsAt: '' }
  createVisible.value = true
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
  const result = await list.runAction(() => createActivity(body))
  if (!result.ok) {
    createError.value = describeActionFailure(result.cause)
    return
  }
  createVisible.value = false
  ElMessage.success(t('admin.v2.activities.created', { title: result.value.title }))
  await list.reload()
}

defineExpose({ list, stateFilter, optional, ticketText, openCreate, submitCreate, createVisible, createError,
  createForm, signups, signupDrawerVisible, openSignups, signupStateText, checkIn })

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
  color: #646a73;
  font-size: 12px;
}
.v2-activities__unit {
  margin-left: 8px;
  color: #646a73;
  font-size: 12px;
}
.v2-activities__hint {
  margin: 4px 0 0;
  color: #646a73;
  font-size: 12px;
}
.v2-activities__phase {
  padding: 48px 0;
  text-align: center;
  color: #646a73;
}
.v2-activities__phase--error {
  color: #d03050;
}
.v2-activities__more {
  display: flex;
  justify-content: center;
  padding-top: 12px;
}
.v2-activities__error {
  margin: 8px 0 0;
  color: #d03050;
  font-size: 13px;
}
</style>
