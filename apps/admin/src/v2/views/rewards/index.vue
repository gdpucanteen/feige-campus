<template>
  <div class="v2-rewards">
    <el-card>
      <template #header>
        <div class="v2-rewards__bar">
          <span class="v2-rewards__title">{{ t('admin.v2.rewards.title') }}</span>
          <el-radio-group v-model="tab" data-testid="reward-tab">
            <el-radio-button v-if="canCatalog" value="catalog">{{ t('admin.v2.rewards.tabCatalog') }}</el-radio-button>
            <el-radio-button v-if="canRedemptions" value="redemptions">{{ t('admin.v2.rewards.tabRedemptions') }}</el-radio-button>
          </el-radio-group>
        </div>
      </template>

      <!-- 目录管理 -->
      <template v-if="tab === 'catalog' && canCatalog">
        <p class="v2-rewards__note">{{ t('admin.v2.rewards.note') }}</p>
        <div class="v2-rewards__toolbar">
          <el-select v-model="catalogState" clearable :placeholder="t('admin.v2.common.allStates')"
                     class="v2-rewards__select" data-testid="reward-state-filter"
                     @change="() => void loadCatalog()">
            <el-option v-for="value in REWARD_STATE_DOMAIN" :key="value" :value="value"
                       :label="rewardStateText(value)" />
          </el-select>
          <el-button :disabled="catalogBusy" @click="() => void loadCatalog()">
            {{ t('admin.v2.common.refresh') }}
          </el-button>
          <el-button type="primary" :disabled="catalogBusy" data-testid="reward-create" @click="openCreate">
            {{ t('admin.v2.rewards.create') }}
          </el-button>
        </div>

        <p v-if="catalogError" class="v2-rewards__error" data-testid="reward-catalog-error">{{ catalogError }}</p>
        <el-empty v-else-if="catalogRows.length === 0 && !catalogBusy" :description="t('admin.v2.rewards.emptyCatalog')" />

        <el-table v-else v-loading="catalogBusy" :data="catalogRows" class="v2-rewards__table">
          <el-table-column :label="t('admin.v2.rewards.colCode')" prop="code" min-width="120" />
          <el-table-column :label="t('admin.v2.common.colName')" min-width="160">
            <template #default="{ row }">{{ asReward(row).name }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.rewards.colCost')" min-width="100">
            <template #default="{ row }">{{ asReward(row).costPoints }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.rewards.colStock')" min-width="140">
            <template #default="{ row }">
              <span v-if="asReward(row).stockTotal === undefined || asReward(row).stockTotal === null"
                    data-testid="reward-stock-unlimited">{{ t('admin.v2.rewards.unlimited') }}</span>
              <span v-else :class="{ 'v2-rewards__sold-out': soldOut(asReward(row)) }"
                    data-testid="reward-stock-count">
                {{ asReward(row).stockUsed }} / {{ asReward(row).stockTotal }}
              </span>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.rewards.colLimit')" min-width="110">
            <template #default="{ row }">{{ t('admin.v2.rewards.limitValue',
              { value: asReward(row).perAccountLimit }) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.rewards.colWindow')" min-width="200">
            <template #default="{ row }">
              {{ windowText(asReward(row)) }}
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colState')" min-width="100">
            <template #default="{ row }">{{ rewardStateText(asReward(row).state) }}</template>
          </el-table-column>
          <el-table-column fixed="right" :label="t('admin.v2.common.colActions')" min-width="200">
            <template #default="{ row }">
              <el-button link type="primary" @click="openEdit(asReward(row))">
                {{ t('admin.v2.common.edit') }}
              </el-button>
              <el-button v-if="asReward(row).state === 'ACTIVE'" link type="warning"
                         data-testid="reward-off-shelf" @click="toggleShelf(asReward(row), 'CLOSED')">
                {{ t('admin.v2.rewards.offShelf') }}
              </el-button>
              <el-button v-else link type="success" data-testid="reward-on-shelf"
                         @click="toggleShelf(asReward(row), 'ACTIVE')">
                {{ t('admin.v2.rewards.onShelf') }}
              </el-button>
            </template>
          </el-table-column>
        </el-table>
      </template>

      <!-- 兑换与核销（P1-08：独立键 growth.redemptions；无权时整个 tab 不可见） -->
      <template v-else-if="tab === 'redemptions' && canRedemptions">
        <p class="v2-rewards__note">{{ t('admin.v2.rewards.noteRedemptions') }}</p>

        <div class="v2-rewards__fulfill" data-testid="reward-fulfill-form">
          <span class="v2-rewards__fulfill-title">{{ t('admin.v2.rewards.fulfillTitle') }}</span>
          <el-input v-model="fulfillForm.claimCode" :placeholder="t('admin.v2.rewards.formClaimCode')"
                    maxlength="16" class="v2-rewards__input" data-testid="fulfill-claim-input" />
          <el-input v-model="fulfillForm.reason" :placeholder="t('admin.v2.rewards.formReason')"
                    maxlength="512" class="v2-rewards__input v2-rewards__input--wide" />
          <el-button type="primary" :loading="fulfillBusy" data-testid="fulfill-submit" @click="fulfill">
            {{ t('admin.v2.rewards.fulfill') }}
          </el-button>
        </div>

        <div class="v2-rewards__toolbar">
          <el-select v-model="redemptionState" clearable :placeholder="t('admin.v2.common.allStates')"
                     class="v2-rewards__select" data-testid="redemption-state-filter"
                     @change="() => void list.reload()">
            <el-option v-for="value in REWARD_REDEMPTION_STATE_DOMAIN" :key="value" :value="value"
                       :label="redemptionStateText(value)" />
          </el-select>
          <el-button :disabled="list.busy.value" @click="() => void list.reload()">
            {{ t('admin.v2.common.refresh') }}
          </el-button>
        </div>

        <div v-if="list.phase.value === 'loading' && list.loaded.value.length === 0" class="v2-rewards__phase">
          {{ t('admin.v2.common.loading') }}
        </div>
        <div v-else-if="list.phase.value === 'error' && list.loaded.value.length === 0"
             class="v2-rewards__phase v2-rewards__phase--error">
          <p>{{ list.errorText.value }}</p>
          <el-button @click="() => void list.reload()">{{ t('admin.v2.common.retry') }}</el-button>
        </div>
        <el-empty v-else-if="list.phase.value === 'empty'" :description="t('admin.v2.rewards.emptyRedemptions')" />

        <template v-else>
          <el-table v-loading="list.phase.value === 'loading'" :data="list.rows.value" class="v2-rewards__table">
            <el-table-column :label="t('admin.v2.rewards.colReward')" min-width="180">
              <template #default="{ row }">{{ asRedemption(row).rewardName }}（{{ asRedemption(row).rewardCode }}）</template>
            </el-table-column>
            <el-table-column :label="t('admin.v2.rewards.colCost')" min-width="100">
              <template #default="{ row }">{{ asRedemption(row).costPoints }}</template>
            </el-table-column>
            <el-table-column :label="t('admin.v2.rewards.colClaimCode')" min-width="120">
              <template #default="{ row }">
                <span class="v2-rewards__claim" data-testid="redemption-claim">{{ asRedemption(row).claimCode }}</span>
              </template>
            </el-table-column>
            <el-table-column :label="t('admin.v2.rewards.colRedeemer')" min-width="120">
              <template #default="{ row }">{{ shortId(asRedemption(row).accountId) }}</template>
            </el-table-column>
            <el-table-column :label="t('admin.v2.common.colState')" min-width="110">
              <template #default="{ row }">{{ redemptionStateText(asRedemption(row).state) }}</template>
            </el-table-column>
            <el-table-column :label="t('admin.v2.common.colCreatedAt')" min-width="160">
              <template #default="{ row }">{{ formatRfc3339(asRedemption(row).createdAt) }}</template>
            </el-table-column>
            <el-table-column :label="t('admin.v2.rewards.colFulfilledAt')" min-width="160">
              <template #default="{ row }">{{ asRedemption(row).fulfilledAt ?
                formatRfc3339(asRedemption(row).fulfilledAt!) : t('admin.v2.common.notSet') }}</template>
            </el-table-column>
            <el-table-column fixed="right" :label="t('admin.v2.common.colActions')" min-width="110">
              <template #default="{ row }">
                <!-- 只有待核销可撤：已核销意味着东西已经给出去，服务端也会拒绝，页面不许摆一个必然失败的按钮 -->
                <el-button v-if="asRedemption(row).state === 'REDEEMED'" link type="warning"
                           data-testid="redemption-cancel" @click="cancel(asRedemption(row))">
                  {{ t('admin.v2.rewards.cancelRedeem') }}
                </el-button>
              </template>
            </el-table-column>
          </el-table>

          <el-button v-if="list.hasMore.value" :loading="list.loadingMore.value" class="v2-rewards__more"
                     data-testid="redemption-more" @click="() => void list.loadMore()">
            {{ t('admin.v2.common.loadMore') }}
          </el-button>
        </template>
      </template>
    </el-card>

    <!-- 新建 / 改写目录 -->
    <el-dialog v-model="formVisible" :close-on-click-modal="false" :before-close="beforeFormClose" :title="formMode === 'create' ? t('admin.v2.rewards.createTitle')
                                                             : t('admin.v2.rewards.editTitle')"
               width="560px" data-testid="reward-form">
      <el-form label-position="top">
        <el-form-item v-if="formMode === 'create'" :label="t('admin.v2.rewards.colCode')">
          <el-input v-model="form.code" maxlength="32" placeholder="MUG" data-testid="form-code" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.common.colName')">
          <el-input v-model="form.name" maxlength="64" data-testid="form-name" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.rewards.formDescription')">
          <el-input v-model="form.description" type="textarea" maxlength="255" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.rewards.colCost')">
          <el-input v-model="form.costPoints" type="number" data-testid="form-cost" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.rewards.colStock')">
          <el-input v-model="form.stockTotal" type="number" :disabled="form.stockUnlimited"
                    data-testid="form-stock" />
          <el-checkbox v-model="form.stockUnlimited" data-testid="form-stock-unlimited">
            {{ t('admin.v2.rewards.formStockUnlimited') }}
          </el-checkbox>
        </el-form-item>
        <el-form-item :label="t('admin.v2.rewards.colLimit')">
          <el-input v-model="form.perAccountLimit" type="number" />
        </el-form-item>
        <el-form-item v-if="formMode === 'create'" :label="t('admin.v2.rewards.colWindow')">
          <el-date-picker v-model="form.startsAt" type="datetime" value-format="YYYY-MM-DDTHH:mm:ssZ" />
          <el-date-picker v-model="form.expiresAt" type="datetime" value-format="YYYY-MM-DDTHH:mm:ssZ" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.common.colState')">
          <el-select v-model="form.state" clearable class="v2-rewards__select">
            <el-option v-for="value in REWARD_STATE_DOMAIN" :key="value" :value="value"
                       :label="rewardStateText(value)" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('admin.v2.rewards.formReason')">
          <el-input v-model="form.reason" type="textarea" maxlength="512" data-testid="form-reason" />
        </el-form-item>
      </el-form>
      <p v-if="formError" class="v2-rewards__error" data-testid="form-error">{{ formError }}</p>
      <template #footer>
        <el-button @click="closeForm">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :loading="formBusy" data-testid="form-submit" @click="submitForm">
          {{ t('admin.v2.common.save') }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  cancelRewardRedemption, createReward, fulfillReward, listRewardRedemptions, listRewards, updateReward,
  type AdminRewardCreateRequest, type AdminRewardEntry, type AdminRewardRedemptionEntry,
  type AdminRewardRedemptionState, type AdminRewardState, type AdminRewardUpdateRequest,
} from '../../api/admin'
import { REWARD_REDEMPTION_STATE_DOMAIN, REWARD_STATE_DOMAIN, formatRfc3339 } from '../shared/format'
import { describeActionFailure } from '../shared/errors'
import { useCursorList } from '../shared/useCursorList'
import { useUnsavedDialogGuard } from '../shared/useUnsavedDialogGuard'
import { usePermissions } from '../../shared/permissions'

const { t } = useI18n()
const permissions = usePermissions()
/** P1-08：目录与核销是两把独立权限键；tab 可见性必须与接口强制键一致。 */
const canCatalog = computed(() => permissions.has('growth.rewards'))
const canRedemptions = computed(() => permissions.has('growth.redemptions'))

const tab = ref<'catalog' | 'redemptions'>('catalog')

// ------------------------------------------------------------------ 目录（有界清单）

const catalogRows = ref<AdminRewardEntry[]>([])
const catalogState = ref<AdminRewardState | ''>('')
const catalogBusy = ref(false)
const catalogError = ref('')

async function loadCatalog() {
  catalogBusy.value = true
  catalogError.value = ''
  try {
    const response = await listRewards(catalogState.value || undefined)
    // 解包字段缺失时兜底成空目录：直接把 undefined 塞进 catalogRows 会让模板里的
    // catalogRows.length 抛 TypeError，整页变成"页面出错了 + 重试"，而重试必然同样失败。
    catalogRows.value = Array.isArray(response?.rewards) ? response.rewards : []
  } catch (error) {
    // 目录读失败就如实报错并把行清空：留着上一批行会让管理员以为改错了对象
    catalogRows.value = []
    catalogError.value = describeActionFailure(error)
  } finally {
    catalogBusy.value = false
  }
}

function soldOut(row: AdminRewardEntry): boolean {
  return row.stockTotal !== null && row.stockTotal !== undefined && row.stockUsed >= row.stockTotal
}

function asReward(row: unknown): AdminRewardEntry {
  return row as AdminRewardEntry
}
function asRedemption(row: unknown): AdminRewardRedemptionEntry {
  return row as AdminRewardRedemptionEntry
}

function rewardStateText(value: string | undefined): string {
  switch (value) {
    case 'ACTIVE':
      return t('admin.v2.rewards.stateActive')
    case 'CLOSED':
      return t('admin.v2.rewards.stateClosed')
    default:
      return value ?? '—'
  }
}

function redemptionStateText(value: string | undefined): string {
  switch (value) {
    case 'REDEEMED':
      return t('admin.v2.rewards.stateRedeemed')
    case 'FULFILLED':
      return t('admin.v2.rewards.stateFulfilled')
    case 'CANCELLED':
      return t('admin.v2.rewards.stateCancelled')
    default:
      return value ?? '—'
  }
}

function windowText(row: AdminRewardEntry): string {
  if (!row.startsAt && !row.expiresAt) return t('admin.v2.rewards.windowAlways')
  const from = row.startsAt ? formatRfc3339(row.startsAt) : t('admin.v2.rewards.windowNow')
  const to = row.expiresAt ? formatRfc3339(row.expiresAt) : t('admin.v2.rewards.windowForever')
  return `${from} → ${to}`
}

function shortId(value: string | null | undefined): string {
  return value ? value.slice(0, 8) : '—'
}

// ------------------------------------------------------------------ 目录表单

const formVisible = ref(false)
const formMode = ref<'create' | 'edit'>('create')
const formBusy = ref(false)
const formError = ref('')
const formTarget = ref<AdminRewardEntry | null>(null)
const form = reactive({
  code: '', name: '', description: '', costPoints: '', stockTotal: '', stockUnlimited: false,
  perAccountLimit: '1', startsAt: null as string | null, expiresAt: null as string | null,
  state: '' as AdminRewardState | '', reason: '',
})
const formBaseline = ref('')
const formDirty = computed(() => formVisible.value && JSON.stringify(form) !== formBaseline.value)
const { guardClose: guardFormClose } = useUnsavedDialogGuard(() => formDirty.value)

function beforeFormClose(done: () => void): void {
  guardFormClose(done)
}

function closeForm(): void {
  guardFormClose(() => { formVisible.value = false })
}

function openCreate() {
  formMode.value = 'create'
  formTarget.value = null
  Object.assign(form, {
    code: '', name: '', description: '', costPoints: '', stockTotal: '', stockUnlimited: false,
    perAccountLimit: '1', startsAt: null, expiresAt: null, state: '' as AdminRewardState | '', reason: '',
  })
  formError.value = ''
  formBaseline.value = JSON.stringify(form)
  formVisible.value = true
}

function openEdit(row: AdminRewardEntry) {
  formMode.value = 'edit'
  formTarget.value = row
  Object.assign(form, {
    code: row.code, name: row.name, description: row.description ?? '',
    costPoints: String(row.costPoints),
    stockTotal: row.stockTotal === null || row.stockTotal === undefined ? '' : String(row.stockTotal),
    stockUnlimited: row.stockTotal === null || row.stockTotal === undefined,
    perAccountLimit: String(row.perAccountLimit), startsAt: row.startsAt ?? null,
    expiresAt: row.expiresAt ?? null, state: row.state, reason: '',
  })
  formError.value = ''
  formBaseline.value = JSON.stringify(form)
  formVisible.value = true
}

/** 数字输入框的文本 → 数字；空串/非法一律 null（= 不改写），绝不静默取 0。 */
function numberOf(value: string): number | null {
  const trimmed = value.trim()
  if (trimmed === '') return null
  const parsed = Number(trimmed)
  return Number.isInteger(parsed) && parsed > 0 ? parsed : null
}

/**
 * 库存输入：0 是事实（一件都不给），必须原样发出去。
 * 复用 numberOf（要求 >0）会把 0 判成"没填"，于是填 0 的行的语义翻成"不限量"——
 * 那是把管理员写的东西改成它的反面，所以库存单独走 >=0 的判据，非法值交回表单报错。
 */
function stockNumber(value: string): number | null {
  const trimmed = value.trim()
  if (trimmed === '') return null
  const parsed = Number(trimmed)
  return Number.isInteger(parsed) && parsed >= 0 ? parsed : null
}

/**
 * 窗口时间归一：date-picker 用带本地偏移（Z = ±HH:mm）的串，先按偏移还原绝对时刻，
 * 再转 UTC ISO；不再把本地墙钟字面量标成 Z。空值/无效日期按缺席处理。
 */
function toUtcIso(value: string | null): string | undefined {
  if (!value) return undefined
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? undefined : date.toISOString().replace(/\.\d{3}Z$/, 'Z')
}

function validateForm(): boolean {
  if (formMode.value === 'create' && !form.code.trim()) {
    formError.value = t('admin.v2.rewards.codeRequired')
    return false
  }
  if (!form.name.trim()) {
    formError.value = t('admin.v2.rewards.nameRequired')
    return false
  }
  if (numberOf(form.costPoints) === null) {
    formError.value = t('admin.v2.rewards.costRequired')
    return false
  }
  if (form.reason.trim().length < 2) {
    formError.value = t('admin.v2.rewards.reasonRequired')
    return false
  }
  if (!form.stockUnlimited && (form.stockTotal.trim() === '' || stockNumber(form.stockTotal) === null)) {
    formError.value = t('admin.v2.rewards.stockRequired')
    return false
  }
  return true
}

async function submitForm() {
  if (formBusy.value) return
  if (!validateForm()) return
  formBusy.value = true
  formError.value = ''
  try {
    const reason = form.reason.trim()
    if (formMode.value === 'create') {
      const body: AdminRewardCreateRequest = {
        code: form.code.trim().toUpperCase(), name: form.name.trim(),
        description: form.description.trim() ? form.description.trim() : undefined,
        costPoints: numberOf(form.costPoints)!,
        stockTotal: form.stockUnlimited ? undefined : (stockNumber(form.stockTotal) ?? undefined),
        perAccountLimit: numberOf(form.perAccountLimit) ?? undefined,
        startsAt: toUtcIso(form.startsAt), expiresAt: toUtcIso(form.expiresAt),
        state: form.state || undefined, reason,
      }
      await createReward(body)
      ElMessage.success(t('admin.v2.rewards.created'))
    } else {
      const target = formTarget.value
      if (!target) return
      const body: AdminRewardUpdateRequest = {
        name: form.name.trim(), description: form.description.trim() ? form.description.trim() : undefined,
        costPoints: numberOf(form.costPoints) ?? undefined,
        stockTotal: form.stockUnlimited ? undefined : (stockNumber(form.stockTotal) ?? undefined),
        stockUnlimited: form.stockUnlimited ? true : undefined,
        perAccountLimit: numberOf(form.perAccountLimit) ?? undefined,
        state: form.state || undefined, reason,
      }
      await updateReward(target.id, body)
      ElMessage.success(t('admin.v2.rewards.saved'))
    }
    formVisible.value = false
    await loadCatalog()
  } catch (error) {
    formError.value = describeActionFailure(error)
  } finally {
    formBusy.value = false
  }
}

async function toggleShelf(row: AdminRewardEntry, state: AdminRewardState) {
  const reason = await askReason(state === 'CLOSED' ? t('admin.v2.rewards.offShelf') : t('admin.v2.rewards.onShelf'))
  if (reason === null) return
  try {
    await updateReward(row.id, { state, reason })
    ElMessage.success(t('admin.v2.rewards.saved'))
    await loadCatalog()
  } catch (error) {
    ElMessage.error(describeActionFailure(error))
  }
}

/** 上下架/撤销都要理由：返回 null 表示管理员放弃操作。 */
async function askReason(title: string): Promise<string | null> {
  try {
    const input = await ElMessageBox.prompt(t('admin.v2.rewards.formReason'), title, {
      inputValidator: (value: string) => (value && value.trim().length >= 2 ? true : t('admin.v2.rewards.reasonRequired')),
    })
    return String(input.value ?? '').trim()
  } catch {
    return null
  }
}

// ------------------------------------------------------------------ 兑换队列

const redemptionState = ref<AdminRewardRedemptionState | ''>('')

const list = useCursorList<AdminRewardRedemptionEntry, { state?: AdminRewardRedemptionState }>({
  fetchPage: (query) => listRewardRedemptions(query),
  filter: () => (redemptionState.value ? { state: redemptionState.value } : {}),
})

const fulfillForm = reactive({ claimCode: '', reason: '' })
const fulfillBusy = ref(false)

async function fulfill() {
  if (fulfillBusy.value) return
  if (fulfillForm.claimCode.trim().length < 8 || fulfillForm.reason.trim().length < 2) {
    ElMessage.error(t('admin.v2.rewards.fulfillIncomplete'))
    return
  }
  // busy 先置位再 await：连点两次不会发两次核销
  fulfillBusy.value = true
  try {
    const row = await fulfillReward({ claimCode: fulfillForm.claimCode.trim().toUpperCase(),
      reason: fulfillForm.reason.trim() })
    ElMessage.success(t('admin.v2.rewards.fulfilled', { name: row.rewardName }))
    fulfillForm.claimCode = ''
    fulfillForm.reason = ''
    await list.reload()
  } catch (error) {
    ElMessage.error(describeActionFailure(error))
  } finally {
    fulfillBusy.value = false
  }
}

async function cancel(row: AdminRewardRedemptionEntry) {
  const reason = await askReason(t('admin.v2.rewards.cancelRedeem'))
  if (reason === null) return
  try {
    await cancelRewardRedemption(row.id, { reason })
    ElMessage.success(t('admin.v2.rewards.cancelled', { points: row.costPoints }))
    await list.reload()
  } catch (error) {
    ElMessage.error(describeActionFailure(error))
  }
}

onMounted(async () => {
  // 权限未知时 has() fail-open：先等键落地，再决定默认 tab 与加载哪一路，避免无权 tab 打 403。
  await permissions.reloadPermissions()
  if (!canCatalog.value && canRedemptions.value) {
    tab.value = 'redemptions'
  }
  if (canCatalog.value) void loadCatalog()
  if (canRedemptions.value) void list.reload()
})

defineExpose({
  tab, catalogRows, catalogState, catalogBusy, catalogError, loadCatalog, rewardStateText,
  redemptionStateText, redemptionState, list, fulfillForm, fulfillBusy, fulfill, cancel,
  formVisible, formMode, form, formError, formBusy, openCreate, openEdit, submitForm, toggleShelf,
  formDirty, closeForm, beforeFormClose,
  windowText, soldOut, numberOf, stockNumber, canCatalog, canRedemptions,
})
</script>

<style scoped>
.v2-rewards__bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}
.v2-rewards__title {
  font-size: calc(16px * var(--feige-font-scale));
  font-weight: 600;
}
.v2-rewards__note,
.v2-rewards__phase {
  color: var(--el-text-color-secondary);
  font-size: calc(13px * var(--feige-font-scale));
  margin: 8px 0;
}
.v2-rewards__toolbar,
.v2-rewards__fulfill {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 12px;
}
.v2-rewards__select {
  width: 180px;
}
.v2-rewards__input {
  width: 160px;
}
.v2-rewards__input--wide {
  width: 260px;
}
.v2-rewards__fulfill-title {
  font-size: calc(14px * var(--feige-font-scale));
}
.v2-rewards__error {
  color: var(--el-color-danger);
  font-size: calc(13px * var(--feige-font-scale));
}
.v2-rewards__phase--error {
  color: var(--el-color-danger);
}
.v2-rewards__sold-out {
  color: var(--feige-warning-text);
}
.v2-rewards__claim {
  font-family: var(--feige-font-mono, monospace);
  letter-spacing: 1px;
}
.v2-rewards__more {
  margin-top: 12px;
}
</style>
