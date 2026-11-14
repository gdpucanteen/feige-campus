<template>
  <div class="v2-login-logs">
    <el-card>
      <template #header>
        <div class="v2-login-logs__bar">
          <span class="v2-login-logs__title">{{ t('admin.v2.security.loginLogs.title') }}</span>
          <!--
            结果三态必须显式传 success：服务端"不传 = 全部 / true = 只看成功 / false = 只看失败"。
            旧实现从不传 success，而服务端当时 defaultValue=false，导致本页永远只显示失败登录
            （成功登录在安全审计里整片消失）。服务端已去掉 default（null=全部），这里补齐三态。
          -->
          <el-radio-group
            v-model="resultFilter"
            :disabled="list.busy.value"
            data-test="login-logs-result"
            @change="runQuery"
          >
            <!-- "全部" 复用全局唯一既有的 generic 全选文案键（i18n 包不在本任务写范围）。 -->
            <el-radio-button value="all">{{ t('admin.v2.verification.all') }}</el-radio-button>
            <el-radio-button value="success">{{ t('admin.v2.security.loginLogs.resultSuccess') }}</el-radio-button>
            <el-radio-button value="failed">{{ t('admin.v2.security.loginLogs.resultFailed') }}</el-radio-button>
          </el-radio-group>
          <el-input
            v-model="accountFilter"
            class="v2-login-logs__account"
            :placeholder="t('admin.v2.security.loginLogs.accountPlaceholder')"
            :disabled="list.busy.value"
            clearable
            data-test="login-logs-account"
            style="width: 320px"
            @change="runQuery"
            @clear="runQuery"
          />
          <el-switch
            v-model="anomalyOnly"
            :disabled="list.busy.value"
            :active-text="t('admin.v2.security.loginLogs.onlyAnomaly')"
            @change="runQuery"
          />
          <el-button
            :disabled="list.busy.value"
            data-test="login-logs-refresh"
            @click="runQuery"
          >
            {{ t('admin.v2.common.refresh') }}
          </el-button>
        </div>
      </template>

      <p class="v2-login-logs__note">{{ t('admin.v2.security.loginLogs.note') }}</p>

      <div
        v-if="list.phase.value === 'loading' && list.loaded.value.length === 0"
        class="v2-login-logs__phase"
      >{{ t('admin.v2.common.loading') }}</div>
      <div
        v-else-if="list.phase.value === 'error'"
        class="v2-login-logs__phase v2-login-logs__phase--error"
      >
        <p>{{ list.errorText.value }}</p>
        <el-button @click="runQuery">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <el-empty
        v-else-if="list.phase.value === 'empty'"
        :description="t('admin.v2.security.loginLogs.empty')"
      />

      <template v-else>
        <el-table
          :data="list.rows.value"
          :row-class-name="rowClassName"
          class="v2-login-logs__table"
        >
          <el-table-column :label="t('admin.v2.security.loginLogs.colAccount')" min-width="140">
            <template #default="{ row }">{{ asRow(row).identifier }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.security.loginLogs.colIp')" min-width="130">
            <template #default="{ row }">{{ maskedOrDash(asRow(row).ipPrefix ?? undefined) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.security.loginLogs.colDevice')" min-width="140">
            <template #default="{ row }">{{ maskedOrDash(asRow(row).deviceId ?? undefined) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.security.loginLogs.colUserAgent')" min-width="220">
            <template #default="{ row }">
              <el-tooltip
                :content="asRow(row).userAgent ?? '—'"
                placement="top"
                :disabled="!asRow(row).userAgent"
              >
                <span class="v2-login-logs__ua">{{ maskedOrDash(asRow(row).userAgent ?? undefined) }}</span>
              </el-tooltip>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.security.loginLogs.colTime')" min-width="150">
            <template #default="{ row }">{{ formatRfc3339(asRow(row).occurredAt) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.security.loginLogs.colResult')" width="100">
            <template #default="{ row }">
              <el-tag :type="asRow(row).success ? 'success' : 'danger'">
                {{ asRow(row).success ? t('admin.v2.security.loginLogs.resultSuccess') : t('admin.v2.security.loginLogs.resultFailed') }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.security.loginLogs.colAnomaly')" width="100">
            <template #default="{ row }">
              <el-tag v-if="asRow(row).anomaly" type="warning">
                {{ t('admin.v2.security.loginLogs.anomalyYes') }}
              </el-tag>
              <span v-else class="v2-login-logs__normal">{{ t('admin.v2.security.loginLogs.anomalyNo') }}</span>
            </template>
          </el-table-column>
        </el-table>

        <div v-if="list.hasMore.value" class="v2-login-logs__more">
          <el-button :loading="list.loadingMore.value" @click="list.loadMore()">
            {{ t('admin.v2.common.loadMore') }}
          </el-button>
        </div>
      </template>
    </el-card>
  </div>
</template>

<script setup lang="ts">
/**
 * 安全中心 · 登录日志（管理端）。
 *
 * 数据源：GET /api/v2/admin/security/login-logs（**游标分页**，服务端 V2AdminSecurityController#loginLogs）。
 * 列与异常高亮口径照产品要求：登录标识 / IP（脱敏前缀）/ 设备 / User-Agent / 时间 / 结果 / 是否异常；
 * `anomaly=true` 的整行加琥珀色底纹，便于在失败尝试里一眼揪出可疑登录。
 *
 * 分页与其余 11 个管理端列表同一口径（useCursorList + 游标"加载更多"）：服务端只提供 cursor/limit
 * 读取（返回 items/nextCursor/hasMore），不提供 offset/总数。此前本地占位用 page/pageSize + total，
 * 与真实接口不符——契约落地后改回游标，字段名亦照服务端（identifier/ipPrefix/deviceId/anomaly）。
 */
import { onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { listAdminLoginLogs, type AdminLoginLogRow, type AdminLoginLogQuery } from '../../../api/admin'
import { formatRfc3339, maskedOrDash } from '../../shared/format'
import { useCursorList } from '../../shared/useCursorList'

const { t } = useI18n()

/**
 * 结果筛选：all = 不传 success（服务端 null=全部）；success/failed 显式传布尔值。
 * 三态而不是一个开关，是因为"只看失败"和"全部"是两种审计动作，漏掉成功登录比多几条噪声严重。
 */
type ResultFilter = 'all' | 'success' | 'failed'
const resultFilter = ref<ResultFilter>('all')

const anomalyOnly = ref(false)

/** 按账号 UUID 精确检索（2026-11-08）：空 = 不限；非法 UUID 由服务端 400 形验，页面不做前置校验。 */
const accountFilter = ref('')

const list = useCursorList<AdminLoginLogRow, AdminLoginLogQuery>({
  fetchPage: (query) => listAdminLoginLogs(query),
  filter: () => ({
    anomalyOnly: anomalyOnly.value || undefined,
    success: resultFilter.value === 'all' ? undefined : resultFilter.value === 'success',
    accountId: accountFilter.value.trim() === '' ? undefined : accountFilter.value.trim(),
  }),
})

function asRow(row: unknown): AdminLoginLogRow {
  return row as AdminLoginLogRow
}

function rowClassName({ row }: { row: AdminLoginLogRow }): string {
  return row.anomaly ? 'v2-login-logs__row--anomaly' : ''
}

function runQuery(): void {
  void list.reload()
}

defineExpose({ list, anomalyOnly, resultFilter, asRow, rowClassName, runQuery })

onMounted(() => {
  void list.reload()
})
</script>

<style scoped>
.v2-login-logs__bar {
  display: flex;
  align-items: center;
  gap: 12px;
}
.v2-login-logs__title {
  flex: 1;
  font-weight: 600;
}
.v2-login-logs__note {
  margin: 0 0 12px;
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-login-logs__phase {
  padding: 48px 0;
  text-align: center;
  color: var(--feige-text-secondary);
}
.v2-login-logs__phase--error {
  color: var(--feige-danger-text);
}
.v2-login-logs__table {
  width: 100%;
}
.v2-login-logs__ua {
  display: inline-block;
  max-width: 220px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  vertical-align: bottom;
}
.v2-login-logs__normal {
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-login-logs__more {
  display: flex;
  justify-content: center;
  padding-top: 12px;
}
/* 异常登录行高亮：el-table 的行类名落在 <tr> 上，背景要穿透到单元格。 */
:deep(.v2-login-logs__row--anomaly) > td {
  background-color: var(--feige-warning-bg) !important;
}
</style>
