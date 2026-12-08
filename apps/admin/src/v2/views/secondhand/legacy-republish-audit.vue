<template>
  <div class="v2-sh-republish-audit">
    <el-card>
      <template #header>
        <div class="v2-sh-republish-audit__bar">
          <span class="v2-sh-republish-audit__title">{{ t('admin.v2.secondhandLegacyRepublishAudit.title') }}</span>
          <el-button :disabled="busy" @click="reload">{{ t('admin.v2.common.refresh') }}</el-button>
        </div>
      </template>

      <el-alert
        class="v2-sh-republish-audit__note"
        type="info"
        :closable="false"
        :title="t('admin.v2.secondhandLegacyRepublishAudit.note')"
      />

      <el-form inline @submit.prevent="reload">
        <el-form-item :label="t('admin.v2.secondhandLegacyRepublishAudit.reasonLabel')">
          <el-input
            v-model="reason"
            maxlength="200"
            show-word-limit
            :placeholder="t('admin.v2.secondhandLegacyRepublishAudit.reasonPlaceholder')"
          />
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandLegacyRepublishAudit.sellerLabel')">
          <el-input
            v-model="sellerId"
            clearable
            :placeholder="t('admin.v2.secondhandLegacyRepublishAudit.sellerPlaceholder')"
          />
        </el-form-item>
        <el-button type="primary" :disabled="busy" @click="reload">
          {{ t('admin.v2.secondhandLegacyRepublishAudit.search') }}
        </el-button>
      </el-form>

      <div v-if="phase === 'loading'" class="v2-sh-republish-audit__phase">
        {{ t('admin.v2.common.loading') }}
      </div>
      <div v-else-if="phase === 'error'" class="v2-sh-republish-audit__phase v2-sh-republish-audit__phase--error">
        <p>{{ errorText }}</p>
        <el-button @click="reload">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <div v-else-if="phase === 'idle'" class="v2-sh-republish-audit__phase">
        {{ t('admin.v2.secondhandLegacyRepublishAudit.idle') }}
      </div>
      <template v-else>
        <el-table v-loading="busy" :data="rows" size="small" row-key="sourceListingId">
          <el-table-column :label="t('admin.v2.secondhandLegacyRepublishAudit.colConsentedAt')" min-width="170">
            <template #default="{ row }">{{ formatRfc3339(row.consentedAt) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandLegacyRepublishAudit.colSource')" min-width="230">
            <template #default="{ row }"><code>{{ row.sourceListingId }}</code></template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandLegacyRepublishAudit.colTarget')" min-width="230">
            <template #default="{ row }"><code>{{ row.republishedListingId }}</code></template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandLegacyRepublishAudit.colSeller')" min-width="230">
            <template #default="{ row }"><code>{{ row.sellerId }}</code></template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandLegacyRepublishAudit.colSourceVersion')" width="120" align="right">
            <template #default="{ row }">{{ row.sourceVersion }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandLegacyRepublishAudit.colConsentVersion')" min-width="230">
            <template #default="{ row }">{{ row.consentVersion }}</template>
          </el-table-column>
        </el-table>
        <div v-if="nextCursor" class="v2-sh-republish-audit__more">
          <el-button :disabled="busy" @click="loadMore">{{ t('admin.v2.common.loadMore') }}</el-button>
        </div>
        <el-empty v-if="rows.length === 0" :description="t('admin.v2.secondhandLegacyRepublishAudit.empty')" />
      </template>
    </el-card>
  </div>
</template>

<script setup lang="ts">
/** 管理端查看历史匿名商品实名重发同意事实；每次请求都带理由，由服务端按当前学校授权并审计。 */
import { ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessageBox } from 'element-plus'
import { listSecondhandLegacyRepublishConsents } from '@/v2/api/admin'
import { presentError } from '@/v2/views/shared/errors'
import { formatRfc3339 } from '@/v2/views/shared/format'
import type { components } from '@api-schema'

const { t } = useI18n()
type Schemas = components['schemas']
type ConsentRow = Schemas['AdminSecondhandLegacyRepublishConsent']

function errorTextOf(cause: unknown, fallback: string): string {
  return presentError(cause).text || fallback
}

const phase = ref<'idle' | 'loading' | 'ready' | 'error'>('idle')
const errorText = ref('')
const busy = ref(false)
const reason = ref('')
const sellerId = ref('')
const appliedReason = ref('')
const appliedSellerId = ref('')
const rows = ref<ConsentRow[]>([])
const nextCursor = ref<string | null>(null)

async function reload(): Promise<void> {
  const normalizedReason = reason.value.trim()
  if (normalizedReason.length < 4 || normalizedReason.length > 200) {
    phase.value = 'error'
    errorText.value = t('admin.v2.secondhandLegacyRepublishAudit.reasonInvalid')
    return
  }
  appliedReason.value = normalizedReason
  appliedSellerId.value = sellerId.value.trim()
  phase.value = 'loading'
  errorText.value = ''
  busy.value = true
  try {
    const page = await listSecondhandLegacyRepublishConsents({
      limit: 50,
      reason: appliedReason.value,
      ...(appliedSellerId.value ? { sellerId: appliedSellerId.value } : {}),
    }, { skipCache: true })
    rows.value = page.items
    nextCursor.value = page.nextCursor ?? null
    phase.value = 'ready'
  } catch (cause) {
    phase.value = 'error'
    errorText.value = errorTextOf(cause, t('admin.v2.secondhandLegacyRepublishAudit.loadFailed'))
  } finally {
    busy.value = false
  }
}

async function loadMore(): Promise<void> {
  if (!nextCursor.value || busy.value) return
  busy.value = true
  try {
    const page = await listSecondhandLegacyRepublishConsents({
      limit: 50,
      cursor: nextCursor.value,
      reason: appliedReason.value,
      ...(appliedSellerId.value ? { sellerId: appliedSellerId.value } : {}),
    }, { skipCache: true })
    rows.value = [...rows.value, ...page.items]
    nextCursor.value = page.nextCursor ?? null
  } catch (cause) {
    await ElMessageBox.alert(
      errorTextOf(cause, t('admin.v2.secondhandLegacyRepublishAudit.loadMoreFailed')),
      t('admin.v2.common.noticeTitle'))
  } finally {
    busy.value = false
  }
}

defineExpose({ phase, errorText, reason, sellerId, rows, nextCursor, reload, loadMore })
</script>

<style scoped>
.v2-sh-republish-audit__bar {
  display: flex;
  justify-content: space-between;
  align-items: center;
}
.v2-sh-republish-audit__title {
  font-weight: 600;
}
.v2-sh-republish-audit__note {
  margin-bottom: 16px;
}
.v2-sh-republish-audit__phase {
  padding: 36px 0;
  text-align: center;
}
.v2-sh-republish-audit__phase--error {
  color: var(--feige-danger-text);
}
.v2-sh-republish-audit__more {
  display: flex;
  justify-content: center;
  padding-top: 16px;
}
code {
  font-size: 12px;
  overflow-wrap: anywhere;
}
</style>
