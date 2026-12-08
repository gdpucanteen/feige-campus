<template>
  <div class="v2-sanction-appeals">
    <el-card>
      <template #header>
        <div class="v2-sanction-appeals__bar">
          <span class="v2-sanction-appeals__title">{{ t('admin.v2.sanctionAppeals.title') }}</span>
          <el-button :disabled="list.busy.value" @click="list.reload()">{{ t('admin.v2.common.refresh') }}</el-button>
        </div>
      </template>

      <p class="v2-sanction-appeals__note">{{ t('admin.v2.sanctionAppeals.scope') }}</p>
      <div v-if="list.phase.value === 'loading' && !list.loaded.value.length" class="v2-sanction-appeals__phase">
        {{ t('admin.v2.common.loading') }}
      </div>
      <div v-else-if="list.phase.value === 'error'" class="v2-sanction-appeals__phase v2-sanction-appeals__phase--error">
        <p>{{ list.errorText.value }}</p>
        <el-button @click="list.reload()">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <el-empty v-else-if="list.phase.value === 'empty'" :description="t('admin.v2.sanctionAppeals.empty')" />
      <template v-else>
        <el-table :data="list.rows.value" class="v2-sanction-appeals__table">
          <el-table-column :label="t('admin.v2.sanctionAppeals.subject')" min-width="135">
            <template #default="{ row }">{{ shortId(row.subjectId) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.sanctionAppeals.actions')" min-width="155">
            <template #default="{ row }">{{ formatActionLabels(row) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.sanctionAppeals.publicReason')" min-width="170" show-overflow-tooltip>
            <template #default="{ row }">{{ row.publicReason }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.sanctionAppeals.appealReason')" min-width="220" show-overflow-tooltip>
            <template #default="{ row }">{{ row.reason }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.sanctionAppeals.submittedAt')" min-width="155">
            <template #default="{ row }">{{ formatRfc3339(row.submittedAt) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colActions')" width="205" fixed="right">
            <template #default="{ row }">
              <el-button size="small" type="success" :disabled="list.busy.value"
                         data-test="appeal-uphold" data-action="APPEAL_UPHELD"
                         @click="openDecision(row, true)">{{ t('admin.v2.sanctionAppeals.uphold') }}</el-button>
              <el-button size="small" type="warning" :disabled="list.busy.value"
                         data-test="appeal-reject" data-action="APPEAL_REJECTED"
                         @click="openDecision(row, false)">{{ t('admin.v2.sanctionAppeals.reject') }}</el-button>
            </template>
          </el-table-column>
        </el-table>
        <div v-if="list.hasMore.value" class="v2-sanction-appeals__more">
          <el-button :loading="list.loadingMore.value" @click="list.loadMore()">{{ t('admin.v2.common.loadMore') }}</el-button>
        </div>
      </template>
    </el-card>

    <el-dialog v-model="dialogVisible" :title="dialogTitle" :close-on-click-modal="false" width="560px" @closed="decisionFocus.restore">
      <p class="v2-sanction-appeals__fact">{{ t('admin.v2.sanctionAppeals.subject') }} {{ shortId(activeRow?.subjectId) }}</p>
      <p class="v2-sanction-appeals__fact">{{ t('admin.v2.sanctionAppeals.publicReason') }} {{ activeRow?.publicReason }}</p>
      <p class="v2-sanction-appeals__fact">{{ t('admin.v2.sanctionAppeals.appealReason') }} {{ activeRow?.reason }}</p>
      <p class="v2-sanction-appeals__fact">{{ t('admin.v2.sanctionAppeals.versions', {
        appeal: activeRow?.appealVersion, sanction: activeRow?.sanctionVersion,
      }) }}</p>
      <el-form>
        <el-form-item :label="t('admin.v2.sanctionAppeals.reviewReason')">
          <el-input v-model="reviewReason" type="textarea" :rows="3" maxlength="512"
                    :placeholder="t('admin.v2.sanctionAppeals.reviewReasonPlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.sanctionAppeals.otp')">
          <el-input v-model="otpCode" maxlength="16" autocomplete="one-time-code"
                    :placeholder="t('admin.v2.sanctionAppeals.otpPlaceholder')" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="list.busy.value" @click="dialogVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :loading="list.phase.value === 'submitting'" :disabled="list.busy.value"
                   data-test="appeal-confirm" @click="confirm">{{ t('admin.v2.sanctionAppeals.confirm') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { useI18n } from 'vue-i18n'
import { decideSchoolSanctionAppeal, listSchoolSanctionAppeals, type AdminSchoolSanctionAppeal } from '../../api/admin'
import { formatRfc3339 } from '../shared/format'
import { describeActionFailure } from '../shared/errors'
import { useCursorList } from '../shared/useCursorList'
import { useDialogFocusReturn } from '../../shared/dialog-focus'

const { t } = useI18n()
const list = useCursorList<AdminSchoolSanctionAppeal, Record<string, never>>({
  fetchPage: query => listSchoolSanctionAppeals({ cursor: query.cursor, limit: query.limit }),
  filter: () => ({}),
})

const dialogVisible = ref(false)
const activeRow = ref<AdminSchoolSanctionAppeal | null>(null)
const uphold = ref<boolean | null>(null)
const reviewReason = ref('')
const otpCode = ref('')

const dialogTitle = computed(() => uphold.value
  ? t('admin.v2.sanctionAppeals.uphold')
  : t('admin.v2.sanctionAppeals.reject'))

function shortId(id: string | undefined): string {
  return id ? `${id.slice(0, 8)}…` : '—'
}

function formatActionLabels(row: AdminSchoolSanctionAppeal): string {
  return row.actionLabels.map(action => action.label).join('、')
}

/** 裁决弹窗焦点归还：关闭后回到触发的「维持/驳回」按钮。 */
const decisionFocus = useDialogFocusReturn()

function openDecision(row: AdminSchoolSanctionAppeal, shouldUphold: boolean): void {
  decisionFocus.remember()
  activeRow.value = row
  uphold.value = shouldUphold
  reviewReason.value = ''
  otpCode.value = ''
  dialogVisible.value = true
}

async function confirm(): Promise<void> {
  const row = activeRow.value
  const decision = uphold.value
  const reason = reviewReason.value.trim()
  if (!row || decision === null || list.phase.value === 'submitting') return
  if (reason.length < 2) {
    ElMessage.warning(t('admin.v2.sanctionAppeals.reasonTooShort'))
    return
  }
  const result = await list.runAction(() => decideSchoolSanctionAppeal(row.appealId, {
    expectedAppealVersion: row.appealVersion,
    expectedSanctionVersion: row.sanctionVersion,
    uphold: decision,
    reviewReason: reason,
    otpCode: otpCode.value.trim() || null,
  }))
  if (!result.ok) {
    ElMessage.error(describeActionFailure(result.cause))
    await list.reload()
    const refreshed = list.loaded.value.find(item => item.appealId === row.appealId)
    if (refreshed) activeRow.value = refreshed
    else dialogVisible.value = false
    return
  }
  dialogVisible.value = false
  activeRow.value = null
  uphold.value = null
  ElMessage.success(t(result.value.status === 'UPHELD'
    ? 'admin.v2.sanctionAppeals.upheld'
    : 'admin.v2.sanctionAppeals.rejected'))
  await list.reload()
}

defineExpose({ list, dialogVisible, activeRow, uphold, reviewReason, otpCode, openDecision, confirm, shortId })

onMounted(() => { void list.reload() })
</script>

<style scoped>
.v2-sanction-appeals__bar { display: flex; align-items: center; gap: 12px; }
.v2-sanction-appeals__title { font-weight: 600; }
.v2-sanction-appeals__note, .v2-sanction-appeals__fact { color: var(--feige-text-secondary); font-size: 13px; }
.v2-sanction-appeals__phase { padding: 48px 0; text-align: center; }
.v2-sanction-appeals__phase--error { color: var(--feige-danger-text); }
.v2-sanction-appeals__more { display: flex; justify-content: center; padding-top: 12px; }
</style>
