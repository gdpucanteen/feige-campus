<template>
  <div class="v2-client-errors">
    <el-card>
      <template #header>
        <div class="v2-client-errors__bar">
          <span class="v2-client-errors__title">{{ t('admin.v2.clientErrors.title') }}</span>
          <el-select v-model="typeFilter" class="v2-client-errors__select" :placeholder="t('admin.v2.clientErrors.filterType')" clearable>
            <el-option v-for="value in ERROR_TYPE_DOMAIN" :key="value" :value="value" :label="typeText(value)" />
          </el-select>
          <el-select v-model="statusFilter" class="v2-client-errors__select" :placeholder="t('admin.v2.clientErrors.filterStatus')" clearable>
            <el-option v-for="value in STATUS_DOMAIN" :key="value" :value="value" :label="statusText(value)" />
          </el-select>
          <el-input v-model="pathFilter" class="v2-client-errors__input" :placeholder="t('admin.v2.clientErrors.filterPath')" clearable />
          <el-button type="primary" :disabled="list.busy.value" @click="applyFilter">{{ t('admin.v2.clientErrors.search') }}</el-button>
          <el-button :disabled="list.busy.value" @click="list.reload()">{{ t('admin.v2.common.refresh') }}</el-button>
        </div>
      </template>

      <div v-if="list.phase.value === 'loading' && list.loaded.value.length === 0" class="v2-client-errors__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="list.phase.value === 'error'" class="v2-client-errors__phase v2-client-errors__phase--error">
        <p>{{ list.errorText.value }}</p>
        <el-button @click="list.reload()">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <el-empty v-else-if="list.phase.value === 'empty'" :description="t('admin.v2.clientErrors.empty')" />

      <template v-else>
        <el-table :data="list.rows.value" row-key="id" class="v2-client-errors__table">
          <el-table-column :label="t('admin.v2.common.colCreatedAt')" width="170">
            <template #default="{ row }">{{ formatRfc3339(asRow(row).createdAt) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.clientErrors.colPagePath')" min-width="160" show-overflow-tooltip>
            <template #default="{ row }">{{ asRow(row).pagePath }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.clientErrors.colType')" width="150">
            <template #default="{ row }">
              <el-tag :type="typeTag(asRow(row).errorType)">{{ typeText(asRow(row).errorType) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.clientErrors.colMessage')" min-width="220" show-overflow-tooltip>
            <template #default="{ row }">{{ asRow(row).errorMessage }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colState')" width="110">
            <template #default="{ row }">
              <el-tag :type="asRow(row).status === 'OPEN' ? 'danger' : 'success'">{{ statusText(asRow(row).status) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colActions')" width="130" fixed="right">
            <template #default="{ row }">
              <el-button size="small" type="success" :disabled="list.busy.value || asRow(row).status !== 'OPEN'"
                         @click="openResolve(asRow(row))">{{ t('admin.v2.clientErrors.resolve') }}</el-button>
            </template>
          </el-table-column>
          <el-table-column type="expand">
            <template #default="{ row }">
              <div class="v2-client-errors__detail">
                <p><b>{{ t('admin.v2.clientErrors.colUserMasked') }}:</b> {{ asRow(row).userIdMasked || '—' }}</p>
                <p><b>{{ t('admin.v2.clientErrors.colNetwork') }}:</b> {{ asRow(row).networkStatus || '—' }}</p>
                <p><b>{{ t('admin.v2.clientErrors.colClientTime') }}:</b> {{ formatRfc3339(new Date(asRow(row).clientTime).toISOString()) }}</p>
                <p><b>{{ t('admin.v2.clientErrors.colStack') }}:</b></p>
                <pre class="v2-client-errors__stack">{{ asRow(row).stackSummary || t('admin.v2.clientErrors.stackAbsent') }}</pre>
              </div>
            </template>
          </el-table-column>
        </el-table>

        <div v-if="list.hasMore.value" class="v2-client-errors__more">
          <el-button :loading="list.loadingMore.value" @click="list.loadMore()">{{ t('admin.v2.common.loadMore') }}</el-button>
        </div>
      </template>
    </el-card>

    <el-dialog v-model="dialogVisible" :close-on-click-modal="false" :title="t('admin.v2.clientErrors.resolveTitle')" width="480px">
      <el-form>
        <el-form-item :label="t('admin.v2.clientErrors.labelReason')">
          <el-input v-model="reason" type="textarea" :rows="3" maxlength="200" :placeholder="t('admin.v2.clientErrors.reasonPlaceholder')" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="list.busy.value" @click="dialogVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :disabled="list.busy.value" @click="confirmResolve">{{ t('admin.v2.common.confirmAction') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * V120 客户端错误上报查看（monitoring/errors）。
 *
 * 安全边界（服务端已守，页面如实呈现）：
 *  - 只展示 stack_summary 截断列与 user_id_masked，不回全量堆栈/原始账号；
 *  - 标记已处理是唯一写动作（OPEN→RESOLVED，幂等，服务端落审计）。
 * 全部文案走 i18n（admin.v2.clientErrors.*），无硬编码中文。
 */
import { onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import {
  listClientErrors,
  resolveClientError,
  type ClientErrorReport,
  type ClientErrorQuery,
} from '../../../api/client-errors'
import { formatRfc3339, CLIENT_ERROR_TYPE_DOMAIN, CLIENT_ERROR_STATUS_DOMAIN } from '../../shared/format'
import { describeActionFailure } from '../../shared/errors'
import { useCursorList } from '../../shared/useCursorList'

const { t } = useI18n()

const ERROR_TYPE_DOMAIN = CLIENT_ERROR_TYPE_DOMAIN
const STATUS_DOMAIN = CLIENT_ERROR_STATUS_DOMAIN

const typeFilter = ref<ClientErrorReport['errorType'] | ''>('')
const statusFilter = ref<ClientErrorReport['status'] | ''>('')
const pathFilter = ref('')

const list = useCursorList<ClientErrorReport, ClientErrorQuery>({
  fetchPage: (query) => listClientErrors(query),
  filter: () => ({
    errorType: typeFilter.value === '' ? undefined : typeFilter.value,
    status: statusFilter.value === '' ? undefined : statusFilter.value,
    pagePath: pathFilter.value.trim() || undefined,
  }),
})

function applyFilter(): void {
  void list.reload()
}

function asRow(row: unknown): ClientErrorReport {
  return row as ClientErrorReport
}

function typeText(value: string): string {
  return t(`admin.v2.clientErrors.type_${value}`)
}
function typeTag(value: string): 'info' | 'warning' | 'danger' | 'primary' {
  if (value === 'API_FAILURE') return 'warning'
  if (value === 'RENDER_ERROR') return 'danger'
  return 'info'
}
function statusText(value: string): string {
  return t(`admin.v2.clientErrors.status_${value}`)
}

const dialogVisible = ref(false)
const activeRow = ref<ClientErrorReport | null>(null)
const reason = ref('')

function openResolve(row: ClientErrorReport): void {
  activeRow.value = row
  reason.value = ''
  dialogVisible.value = true
}

async function confirmResolve(): Promise<void> {
  const row = activeRow.value
  if (!row) return
  const text = reason.value.trim()
  if (text.length < 2) {
    ElMessage.warning(t('admin.v2.clientErrors.reasonRequired'))
    return
  }
  const result = await list.runAction(() => resolveClientError(row.id, text))
  if (!result.ok) {
    ElMessage.error(describeActionFailure(result.cause))
    return
  }
  dialogVisible.value = false
  activeRow.value = null
  ElMessage.success(t('admin.v2.clientErrors.resolved'))
  await list.reload()
}

defineExpose({ list, typeFilter, statusFilter, pathFilter, dialogVisible, activeRow, reason, openResolve, confirmResolve })

onMounted(() => {
  void list.reload()
})
</script>

<style scoped>
.v2-client-errors__bar {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}
.v2-client-errors__title {
  font-weight: 600;
}
.v2-client-errors__select {
  width: 160px;
}
.v2-client-errors__input {
  width: 200px;
}
.v2-client-errors__phase {
  padding: 48px 0;
  text-align: center;
  color: var(--feige-text-secondary);
}
.v2-client-errors__phase--error {
  color: var(--feige-danger-text);
}
.v2-client-errors__more {
  display: flex;
  justify-content: center;
  padding-top: 12px;
}
.v2-client-errors__detail {
  padding: 8px 24px;
  color: var(--feige-text-secondary);
  font-size: 13px;
}
.v2-client-errors__stack {
  white-space: pre-wrap;
  word-break: break-all;
  background: var(--feige-surface);
  padding: 8px;
  border-radius: 4px;
  font-size: 12px;
}
</style>
