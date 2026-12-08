<template>
  <div class="v2-funds-ledger">
    <el-card>
      <template #header>
        <div class="v2-funds-ledger__bar">
          <span class="v2-funds-ledger__title">{{ t('admin.v2.fundsLedger.title') }}</span>
          <el-button :disabled="list.busy.value" @click="refresh">{{ t('admin.v2.common.refresh') }}</el-button>
          <el-button type="primary" :loading="excel.busy.value" @click="excel.start('LEDGER')">{{ t('admin.v2.fundsLedger.exportExcelFull') }}</el-button>
          <el-button plain @click="openExportDrawer">{{ t('admin.v2.fundsLedger.exportRecords') }}</el-button>
        </div>
      </template>

      <el-alert
        type="info"
        :closable="false"
        show-icon
        class="v2-funds-ledger__alert"
        :title="t('admin.v2.fundsLedger.noteTitle')"
      />

      <div class="v2-funds-ledger__filters">
        <el-select v-model="sourceTypeFilter" class="v2-funds-ledger__select" data-testid="funds-source-filter">
          <el-option :label="t('admin.v2.common.allStates')" value="" />
          <el-option v-for="value in LEDGER_SOURCE_TYPE_DOMAIN" :key="value" :value="value"
                     :label="sourceTypeText(value)" />
        </el-select>
        <el-select v-model="directionFilter" class="v2-funds-ledger__select--narrow" data-testid="funds-direction-filter">
          <el-option :label="t('admin.v2.fundsLedger.allDirections')" value="" />
          <el-option v-for="value in LEDGER_DIRECTION_DOMAIN" :key="value" :value="value"
                     :label="directionText(value)" />
        </el-select>
      </div>

      <div v-if="list.phase.value === 'loading' && list.loaded.value.length === 0" class="v2-funds-ledger__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="list.phase.value === 'error' && list.loaded.value.length === 0" class="v2-funds-ledger__phase v2-funds-ledger__phase--error">
        <p>{{ list.errorText.value }}</p>
        <el-button @click="refresh">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <el-empty v-else-if="list.phase.value === 'empty'" :description="t('admin.v2.fundsLedger.emptyText')" />

      <template v-else>
        <el-table v-loading="list.phase.value === 'loading'" :data="list.rows.value" class="v2-funds-ledger__table">
          <el-table-column :label="t('admin.v2.fundsLedger.colOccurredAt')" min-width="160">
            <template #default="{ row }">{{ formatRfc3339(asRow(row).occurredAt) || '—' }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colState')" width="90">
            <template #default="{ row }">
              <el-tag :type="asRow(row).direction === 'CREDIT' ? 'success' : 'warning'">
                {{ directionText(asRow(row).direction) }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.fundsLedger.colSourceType')" width="150">
            <template #default="{ row }">{{ sourceTypeText(asRow(row).sourceType) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.fundsLedger.colSlot')" width="90">
            <template #default="{ row }">{{ slotText(asRow(row).slot) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.fundsLedger.colAmount')" width="130" align="right">
            <template #default="{ row }">{{ formatMoneyMinor(asRow(row).amountMinor, asRow(row).currency) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.fundsLedger.colBalanceAfter')" width="130" align="right">
            <template #default="{ row }">{{ formatMoneyMinor(asRow(row).balanceAfterMinor, asRow(row).currency) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.fundsLedger.colBusinessEvent')" min-width="260">
            <template #default="{ row }">
              <code class="v2-funds-ledger__code">{{ asRow(row).businessEventId }}</code>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.fundsLedger.colAccount')" width="110">
            <template #default="{ row }">{{ asRow(row).accountTail ? '…' + asRow(row).accountTail : '—' }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.fundsLedger.colReversalOf')" width="110">
            <template #default="{ row }">
              <span v-if="asRow(row).reversalOfTail" class="v2-funds-ledger__reversal">…{{ asRow(row).reversalOfTail }}</span>
              <span v-else>—</span>
            </template>
          </el-table-column>
        </el-table>

        <div v-if="list.hasMore.value" class="v2-funds-ledger__more">
          <el-button :loading="list.loadingMore.value" @click="list.loadMore()">{{ t('admin.v2.common.loadMore') }}</el-button>
        </div>
      </template>
    </el-card>

    <el-drawer v-model="exportDrawerVisible" :title="t('admin.v2.fundsLedger.exportRecords')" size="480px">
      <el-table v-if="exportDrawerVisible" :data="excel.records.value" size="small">
        <el-table-column :label="t('admin.v2.exportDrawer.resource')" prop="resource" width="100" />
        <el-table-column :label="t('admin.v2.exportDrawer.format')" width="70">
          <template #default="{ row }">{{ row.format }}</template>
        </el-table-column>
        <el-table-column :label="t('admin.v2.exportDrawer.state')" width="100">
          <template #default="{ row }">
            <el-tag size="small" :type="row.state === 'SUCCEEDED' ? 'success' : row.state === 'FAILED' ? 'danger' : 'info'">
              {{ exportStateText(row.state) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column align="right" :label="t('admin.v2.exportDrawer.rowCount')" prop="rowCount" width="70" />
        <el-table-column :label="t('admin.v2.exportDrawer.action')" width="80">
          <template #default="{ row }">
            <el-button v-if="row.state === 'SUCCEEDED'" size="small" @click="excel.pickUp(row.jobId)">{{ t('admin.v2.fundsLedger.download') }}</el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-empty v-if="excel.records.value.length === 0" :description="t('admin.v2.exportDrawer.empty')" :image-size="60" />
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 资金流水（契约 AdminFundsLedgerListResponse / AdminFundsLedgerEntry，只读）。
 *
 * 服务端事实（packages/api-contract/openapi.yaml，读码核对）：
 *  - GET /admin/funds/ledger：本校全账本分录（租户取自管理员令牌，跨校结构性不可达），
 *    时间倒序 keyset 游标；sourceType/direction 两枚筛选全部服务端消费（useCursorList 的 server 模式）。
 *  - 金额恒正，方向由 direction 表达（CREDIT/DEBIT），balanceAfterMinor 是该分录落账后的账户槽位余额。
 *  - 只读页：这里没有任何资金动作——提现裁决走提现队列，退款裁决走订单管理；
 *    分录是不可变追加事实，页面上看到的每一行都只能由领域写路径产生。
 */
import { onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { listAdminFundsLedger } from '../../api/admin'
import {
  LEDGER_DIRECTION_DOMAIN,
  LEDGER_SOURCE_TYPE_DOMAIN,
  exportStateText,
  formatMoneyMinor,
  formatRfc3339,
} from '../shared/format'
import { useCursorList } from '../shared/useCursorList'
import { useExportJob } from '../shared/useExportJob'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type LedgerRow = Schemas['AdminFundsLedgerEntry']
type SourceType = Schemas['LedgerSourceType']
type Direction = Schemas['LedgerDirection']
type Slot = Schemas['LedgerSlot']

const { t } = useI18n()

function sourceTypeText(value: SourceType): string {
  return t(`admin.v2.fundsLedger.source.${value}`)
}

function directionText(value: Direction): string {
  return value === 'CREDIT' ? t('admin.v2.fundsLedger.direction.credit') : t('admin.v2.fundsLedger.direction.debit')
}

function slotText(value: Slot): string {
  return value === 'FROZEN' ? t('admin.v2.fundsLedger.slot.frozen') : t('admin.v2.fundsLedger.slot.available')
}

// ---------------------------------------------------------------- 流水（服务端筛选 + 游标）

interface LedgerFilters {
  sourceType?: SourceType
  direction?: Direction
}

const sourceTypeFilter = ref<'' | SourceType>('')
const directionFilter = ref<'' | Direction>('')

const list = useCursorList<LedgerRow, LedgerFilters>({
  fetchPage: (query) => listAdminFundsLedger(query),
  filter: () => ({
    sourceType: sourceTypeFilter.value === '' ? undefined : sourceTypeFilter.value,
    direction: directionFilter.value === '' ? undefined : directionFilter.value,
  }),
})

/** 筛选进了服务端查询 ⇒ 改条件必须重新打服务端（游标属于旧条件）。 */
watch([sourceTypeFilter, directionFilter], () => void list.reload())

/** 全量 Excel 异步导出（LEDGER）+ 导出记录抽屉。 */
const excel = useExportJob()
const exportDrawerVisible = ref(false)
function openExportDrawer(): void {
  exportDrawerVisible.value = true
  void excel.refreshRecords()
}

function refresh(): void {
  void list.reload()
}

function asRow(row: unknown): LedgerRow {
  return row as LedgerRow
}

defineExpose({ list, sourceTypeFilter, directionFilter, refresh, sourceTypeText, directionText, slotText })

onMounted(() => {
  void list.reload()
})
</script>

<style scoped>
.v2-funds-ledger__bar {
  display: flex;
  align-items: center;
  gap: 12px;
}
.v2-funds-ledger__title {
  font-weight: 600;
}
.v2-funds-ledger__alert {
  margin-bottom: 12px;
}
.v2-funds-ledger__filters {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
  margin-bottom: 12px;
}
.v2-funds-ledger__select {
  width: 200px;
}
.v2-funds-ledger__select--narrow {
  width: 140px;
}
.v2-funds-ledger__phase {
  padding: 48px 0;
  text-align: center;
  color: var(--feige-text-secondary);
}
.v2-funds-ledger__phase--error {
  color: var(--feige-danger-text);
}
.v2-funds-ledger__more {
  display: flex;
  justify-content: center;
  padding-top: 12px;
}
.v2-funds-ledger__code {
  font-family: var(--el-font-family-mono, 'SFMono-Regular', Consolas, monospace);
  font-size: 12px;
  word-break: break-all;
}
.v2-funds-ledger__reversal {
  color: var(--feige-warning-text);
}
</style>
