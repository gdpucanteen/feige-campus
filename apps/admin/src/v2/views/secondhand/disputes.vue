<template>
  <div class="v2-sh-disputes">
    <el-card>
      <template #header>
        <div class="v2-sh-disputes__bar">
          <span class="v2-sh-disputes__title">{{ t('admin.v2.secondhandDisputes.title') }}</span>
          <el-button :disabled="list.busy.value" @click="list.reload()">{{ t('admin.v2.common.refresh') }}</el-button>
        </div>
      </template>

      <el-alert
        type="info"
        :closable="false"
        show-icon
        class="v2-sh-disputes__alert"
        :title="t('admin.v2.secondhandDisputes.note')"
      />

      <div v-if="list.phase.value === 'loading' && list.loaded.value.length === 0" class="v2-sh-disputes__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="list.phase.value === 'error'" class="v2-sh-disputes__phase v2-sh-disputes__phase--error">
        <p>{{ list.errorText.value }}</p>
        <el-button @click="list.reload()">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <el-empty v-else-if="list.phase.value === 'empty'" :description="t('admin.v2.secondhandDisputes.empty')" />

      <template v-else>
        <el-table :data="list.rows.value" size="small">
          <el-table-column :label="t('admin.v2.secondhandDisputes.colOrderNo')" min-width="180">
            <template #default="{ row }">{{ asRow(row).orderNo }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandDisputes.colClaim')" min-width="220">
            <template #default="{ row }">{{ asRow(row).claim || '—' }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandDisputes.colBuyer')" min-width="120">
            <template #default="{ row }">{{ shortId(asRow(row).buyerId) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandDisputes.colSeller')" min-width="120">
            <template #default="{ row }">{{ shortId(asRow(row).sellerId) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colState')" width="100">
            <template #default="{ row }">
              <el-tag type="warning">{{ stateText(asRow(row).state) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandDisputes.colFiledAt')" min-width="160">
            <template #default="{ row }">{{ formatRfc3339(asRow(row).filedAt) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandDisputes.colEvidenceDeadline')" min-width="160">
            <template #default="{ row }">{{ formatRfc3339(asRow(row).evidenceDeadline) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colActions')" width="120" fixed="right">
            <template #default="{ row }">
              <el-button size="small" type="primary" :disabled="list.busy.value"
                         @click="openRuling(asRow(row))">{{ t('admin.v2.secondhandDisputes.actionRuling') }}</el-button>
            </template>
          </el-table-column>
        </el-table>

        <div v-if="list.hasMore.value" class="v2-sh-disputes__more">
          <el-button :loading="list.loadingMore.value" @click="list.loadMore()">{{ t('admin.v2.common.loadMore') }}</el-button>
        </div>
      </template>
    </el-card>

    <el-dialog v-model="rulingVisible" :title="t('admin.v2.secondhandDisputes.rulingTitle')" width="520px">
      <el-alert
        v-if="current"
        type="warning"
        :closable="false"
        class="v2-sh-disputes__ruling-alert"
        :title="t('admin.v2.secondhandDisputes.rulingHint', { orderNo: current.orderNo })"
      />
      <el-form label-width="120px" class="v2-sh-disputes__form">
        <el-form-item :label="t('admin.v2.secondhandDisputes.labelJudgement')" required>
          <el-radio-group v-model="rulingForm.judgement">
            <el-radio value="BUYER">{{ t('admin.v2.secondhandDisputes.judgementBuyer') }}</el-radio>
            <el-radio value="SELLER">{{ t('admin.v2.secondhandDisputes.judgementSeller') }}</el-radio>
            <el-radio value="PLATFORM">{{ t('admin.v2.secondhandDisputes.judgementPlatform') }}</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandDisputes.labelReason')" required>
          <el-input v-model="rulingForm.reason" type="textarea" :rows="4" maxlength="500" show-word-limit />
        </el-form-item>
      </el-form>
      <p v-if="rulingError" class="v2-sh-disputes__error">{{ rulingError }}</p>
      <template #footer>
        <el-button :disabled="submitting" @click="rulingVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :disabled="submitting" :loading="submitting" @click="submitRuling">
          {{ t('admin.v2.secondhandDisputes.confirmBtn') }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * 二手开放仲裁队列（P2-7，V117）。
 *
 * GET /admin/secondhand/disputes：只返回 state=FILED 的未决案件，游标分页。
 * POST /admin/secondhand/disputes/{orderId}/ruling：judgement=BUYER/SELLER/PLATFORM + reason 必填。
 * 裁决落审计与 Outbox，重复裁决被状态机拒绝（409）——本页对 409 明说"已被他人处置"并就地刷新。
 */
import { onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import {
  listSecondhandDisputes, ruleSecondhandDispute,
  type DisputeQueueItem,
} from '@/v2/api/admin'
import { describeActionFailure } from '@/v2/views/shared/errors'
import { formatRfc3339 } from '@/v2/views/shared/format'
import { useCursorList } from '@/v2/views/shared/useCursorList'

const { t } = useI18n()

function asRow(row: unknown): DisputeQueueItem {
  return row as DisputeQueueItem
}

/** UUIDv7 太长，表格里只显示前 8 位伪标识；缺失显示占位符。 */
function shortId(id: string | undefined): string {
  if (!id) return '—'
  return id.length > 8 ? `${id.slice(0, 8)}…` : id
}

function stateText(state: string): string {
  if (state === 'FILED') return t('admin.v2.secondhandDisputes.stateFiled')
  if (state === 'RULED') return t('admin.v2.secondhandDisputes.stateRuled')
  if (state === 'EXECUTED') return t('admin.v2.secondhandDisputes.stateExecuted')
  return state
}

const list = useCursorList<DisputeQueueItem, Record<string, never>>({
  fetchPage: (query) => listSecondhandDisputes(query),
  filter: () => ({}),
  limit: 20,
})

const rulingVisible = ref(false)
const submitting = ref(false)
const rulingError = ref('')
const current = ref<DisputeQueueItem | null>(null)
const rulingForm = ref<{ judgement: 'BUYER' | 'SELLER' | 'PLATFORM'; reason: string }>({
  judgement: 'BUYER',
  reason: '',
})

function openRuling(row: DisputeQueueItem): void {
  current.value = row
  rulingForm.value = { judgement: 'BUYER', reason: '' }
  rulingError.value = ''
  rulingVisible.value = true
}

async function submitRuling(): Promise<void> {
  if (!current.value) return
  if (rulingForm.value.reason.trim().length < 4) {
    rulingError.value = t('admin.v2.secondhandDisputes.reasonRequired')
    return
  }
  submitting.value = true
  rulingError.value = ''
  try {
    // runAction 把异常收进返回值而不是抛出：不读 ok 就会把 409/403/网络失败当成裁决成功。
    const outcome = await list.runAction(async () => {
      await ruleSecondhandDispute(current.value!.orderId, {
        judgement: rulingForm.value.judgement,
        reason: rulingForm.value.reason.trim(),
      })
    })
    if (!outcome.ok) {
      rulingError.value = describeActionFailure(outcome.cause)
      return
    }
    rulingVisible.value = false
    ElMessage.success(t('admin.v2.secondhandDisputes.ruledToast'))
    await list.reload()
  } catch (cause) {
    rulingError.value = describeActionFailure(cause)
  } finally {
    submitting.value = false
  }
}

onMounted(() => { void list.reload() })

defineExpose({ list, rulingVisible, current, rulingForm, openRuling, submitRuling, submitting })
</script>

<style scoped>
.v2-sh-disputes__bar {
  display: flex;
  justify-content: space-between;
  align-items: center;
}
.v2-sh-disputes__title {
  font-weight: 600;
}
.v2-sh-disputes__alert {
  margin-bottom: 12px;
}
.v2-sh-disputes__phase {
  padding: 48px 0;
  text-align: center;
}
.v2-sh-disputes__phase--error {
  color: #c0392b;
}
.v2-sh-disputes__more {
  margin-top: 12px;
  text-align: center;
}
.v2-sh-disputes__ruling-alert {
  margin-bottom: 16px;
}
.v2-sh-disputes__error {
  color: #c0392b;
  font-size: 13px;
  margin-top: 8px;
}
</style>
