<template>
  <div class="v2-pages">
    <el-card>
      <template #header>
        <div class="v2-pages__bar">
          <span class="v2-pages__title">{{ t('admin.v2.pageRelease.title') }}</span>
          <el-select v-model="stateFilter" class="v2-pages__select">
            <el-option :label="t('admin.v2.common.allStates')" value="" />
            <el-option v-for="value in PAGE_STATE_DOMAIN" :key="value" :value="value"
                       :label="releaseStateText(value)" />
          </el-select>
          <el-button :disabled="list.busy.value" @click="list.reload()">{{ t('admin.v2.common.refresh') }}</el-button>
        </div>
      </template>

      <p v-if="list.localNote.value" class="v2-pages__note">{{ list.localNote.value }}</p>
      <p class="v2-pages__note">
        {{ t('admin.v2.pageRelease.asyncNote') }}
      </p>

      <div v-if="list.phase.value === 'loading'" class="v2-pages__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="list.phase.value === 'error'" class="v2-pages__phase v2-pages__phase--error">
        <p>{{ list.errorText.value }}</p>
        <el-button @click="list.reload()">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <el-empty v-else-if="list.phase.value === 'empty'" :description="t('admin.v2.pageRelease.empty')" />

      <template v-else>
        <el-table :data="list.rows.value" class="v2-pages__table">
          <el-table-column :label="t('admin.v2.pageRelease.colId')" min-width="200">
            <template #default="{ row }">{{ asRow(row).id }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.pageRelease.colKey')" min-width="140">
            <template #default="{ row }">{{ maskedOrDash(asRow(row).key) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colName')" min-width="120">
            <template #default="{ row }">{{ maskedOrDash(asRow(row).name) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.pageRelease.colRevision')" width="100">
            <template #default="{ row }">v{{ asRow(row).headRevision }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colState')" width="100">
            <template #default="{ row }">
              <el-tag :type="releaseStateTag(asRow(row).state)">{{ releaseStateText(asRow(row).state) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.announcements.colPublishedAt')" min-width="140">
            <template #default="{ row }">{{ formatRfc3339(asRow(row).publishedAt) || t('admin.v2.common.notPublished') }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colActions')" width="230" fixed="right">
            <template #default="{ row }">
              <el-button size="small" type="primary" :disabled="list.busy.value" @click="openAction(asRow(row), 'PUBLISH')">{{ t('admin.v2.pageRelease.publish') }}</el-button>
              <el-button size="small" type="warning" :disabled="list.busy.value" @click="openAction(asRow(row), 'ROLLBACK')">{{ t('admin.v2.pageRelease.rollback') }}</el-button>
              <el-button size="small" type="danger" :disabled="list.busy.value" @click="openAction(asRow(row), 'OFFLINE')">{{ t('admin.v2.pageRelease.offline') }}</el-button>
            </template>
          </el-table-column>
        </el-table>

        <div v-if="list.hasMore.value" class="v2-pages__more">
          <el-button :loading="list.loadingMore.value" @click="list.loadMore()">{{ t('admin.v2.common.loadMore') }}</el-button>
        </div>
      </template>
    </el-card>

    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="520px">
      <p class="v2-pages__dialog-fact">
        {{ t('admin.v2.pageRelease.dialogTemplate') }} {{ activeRow?.key }}（{{ activeRow?.id }}）· {{ t('admin.v2.ratings.dialogCurrent') }} v{{ activeRow?.publishedRevision ?? '—' }} ·
        {{ t('admin.v2.pageRelease.dialogLockNote') }}
      </p>
      <el-form>
        <el-form-item v-if="activeAction !== 'OFFLINE'" :label="targetLabel">
          <el-input v-model="targetVersion" :placeholder="t('admin.v2.pageRelease.revisionPlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.pageRelease.labelReason')">
          <el-input v-model="reason" type="textarea" :rows="2" maxlength="500" />
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button :disabled="list.busy.value" @click="dialogVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :disabled="list.busy.value" @click="confirm">{{ t('admin.v2.pageRelease.submitRelease') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：页面模板发布与回滚（Admin 端）。
 *
 * 契约把 targetVersion/expectedVersion 都写成可选（注释只对 ROLLBACK 声明必填），
 * 但服务端 `releasePage` 两条都要求：缺 targetVersion → 400，缺 expectedVersion → 400。
 * 所以本页把两者都设为必填（比契约严、比服务端宽），并把行里的 `version` 当作
 * expectedVersion 原样回填；行缺 version 时 fail-closed 拦住操作，而不是发一次必然 400 的请求。
 * OFFLINE 已装配（`PagePublisher#offline`）：下线的是当前线上版本，服务端只要求
 * expectedVersion；表单把行上的 version 原样回填成目标修订（服务端对 OFFLINE 不读该分量，
 * 请求仍合法）。下线动作落 operation_audit（PAGE_OFFLINE）。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { listPages, releasePage } from '../../api/admin'
import { capabilityNotice, pageActionKey } from '../shared/capability'
import { PAGE_STATE_DOMAIN, formatRfc3339, maskedOrDash, releaseReceiptStateText, releaseStateTag, releaseStateText } from '../shared/format'
import { describeActionFailure } from '../shared/errors'
import { useCursorList } from '../shared/useCursorList'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type PageRow = Schemas['PageTemplate']
type PageAction = Schemas['PageReleaseRequest']['action']

const { t } = useI18n()

const stateFilter = ref<'' | Schemas['AdminPageState']>('')


const list = useCursorList<PageRow, { state?: Schemas['AdminPageState'] }>({
  fetchPage: (query) => listPages(query),
  filter: () => ({ state: stateFilter.value === '' ? undefined : stateFilter.value }),
})

/** state 现在真的进 SQL 了：换筛选必须重新打一次服务端，否则下拉框改的是一个没人读的本地响应式值——点了没反应，比假筛选更难发现。 */
watch(stateFilter, () => void list.reload())

function asRow(row: unknown): PageRow {
  return row as PageRow
}

const dialogVisible = ref(false)
const activeRow = ref<PageRow | null>(null)
const activeAction = ref<PageAction | null>(null)
const targetVersion = ref('')
const reason = ref('')

const dialogTitle = computed(() => {
  if (activeAction.value === 'ROLLBACK') return t('admin.v2.pageRelease.actionRollback')
  if (activeAction.value === 'OFFLINE') return t('admin.v2.pageRelease.actionOffline')
  return t('admin.v2.pageRelease.actionPublish')
})
const targetLabel = computed(() => {
  if (activeAction.value === 'ROLLBACK') return t('admin.v2.pageRelease.rollbackRevisionPlaceholder')
  if (activeAction.value === 'OFFLINE') return t('admin.v2.pageRelease.currentRevisionHint')
  return t('admin.v2.pageRelease.publishRevisionPlaceholder')
})

function openAction(row: PageRow, action: PageAction): void {
  const blocked = capabilityNotice(pageActionKey(action))
  if (blocked) {
    ElMessage.warning(t('admin.v2.pageRelease.actionNotAssembled', { blocked: blocked }))
    return
  }
  if (row.version === undefined || row.headRevision === undefined) {
    // 没有乐观锁版本就无法构造合法请求：契约里 expectedVersion 可选，服务端却必填。
    ElMessage.warning(t('admin.v2.pageRelease.missingRevision'))
    return
  }
  activeRow.value = row
  activeAction.value = action
  targetVersion.value = action === 'PUBLISH' ? String(row.headRevision) : ''
  reason.value = ''
  dialogVisible.value = true
}

function prepare(): { ok: true; body: Schemas['PageReleaseRequest'] } | { ok: false; warning: string } {
  const row = activeRow.value
  const action = activeAction.value
  if (!row || !action) return { ok: false as const, warning: t('admin.v2.pageRelease.noSelection') }
  if (row.version === undefined || row.headRevision === undefined) return { ok: false as const, warning: t('admin.v2.pageRelease.missingLockOrDraft') }

  let target: number | undefined
  if (action !== 'OFFLINE') {
    const raw = targetVersion.value.trim()
    if (!/^\d+$/.test(raw)) return { ok: false as const, warning: t('admin.v2.pageRelease.revisionNotNumeric') }
    target = Number(raw)
    if (target <= 0) return { ok: false as const, warning: t('admin.v2.pageRelease.revisionNotPositive') }
    if (action === 'PUBLISH' && target === row.publishedRevision) {
      return { ok: false as const, warning: t('admin.v2.pageRelease.alreadyLive', { target: target }) }
    }
  }

  const text = reason.value.trim()
  if (text.length > 500) return { ok: false as const, warning: t('admin.v2.pageRelease.reasonTooLong') }

  return {
    ok: true as const,
    body: {
      pageId: row.id,
      action,
      ...(target !== undefined ? { targetVersion: target } : {}),
      expectedVersion: row.version,
      ...(text !== '' ? { reason: text } : {}),
    },
  }
}

async function confirm(): Promise<void> {
  if (list.phase.value === 'submitting') return
  const prepared = prepare()
  if (!prepared.ok) {
    ElMessage.warning(prepared.warning)
    return
  }
  const result = await list.runAction(() => releasePage(prepared.body))
  if (!result.ok) {
    ElMessage.error(describeActionFailure(result.cause))
    return
  }
  dialogVisible.value = false
  activeRow.value = null
  activeAction.value = null
  ElMessage.success(receiptText(result.value))
  await list.reload()
}

/** 发布单受理 ≠ 已生效：文案把两者分开，避免管理员把 202 读成"页面已经变了"。 */
function receiptText(receipt: Schemas['PageReleaseReceipt']): string {
  const at = formatRfc3339(receipt.publishedAt)
  return t('admin.v2.pageRelease.receiptAccepted', {
    id: receipt.id,
    revision: receipt.revision,
    state: releaseReceiptStateText(receipt.state),
  }) + (at
    ? t('admin.v2.pageRelease.effectiveAt', { at })
    : t('admin.v2.pageRelease.effectivePending'))
}

defineExpose({
  list,
  stateFilter,
  dialogVisible,
  activeRow,
  activeAction,
  targetVersion,
  reason,
  openAction,
  prepare,
  confirm,
  receiptText,
})

onMounted(() => {
  void list.reload()
})
</script>

<style scoped>
.v2-pages__bar {
  display: flex;
  align-items: center;
  gap: 12px;
}
.v2-pages__title {
  font-weight: 600;
}
.v2-pages__select {
  width: 140px;
}
.v2-pages__note {
  margin: 0 0 8px;
  color: #646a73;
  font-size: 12px;
}
.v2-pages__phase {
  padding: 48px 0;
  text-align: center;
  color: #646a73;
}
.v2-pages__phase--error {
  color: #d03050;
}
.v2-pages__more {
  display: flex;
  justify-content: center;
  padding-top: 12px;
}
.v2-pages__dialog-fact {
  margin: 0 0 12px;
  color: #646a73;
  font-size: 13px;
}
</style>
