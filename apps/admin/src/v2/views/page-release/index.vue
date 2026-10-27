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
          <el-button type="primary" :disabled="list.busy.value" @click="createVisible = true">
            {{ t('admin.v2.pageRelease.createFromTemplate') }}
          </el-button>
        </div>
      </template>

      <div class="v2-pages__stats">
        <span class="v2-pages__stats-item v2-pages__stats-item--live">
          {{ t('admin.v2.pageRelease.summaryPublished') }} <b>{{ summaryCounts.published }}</b>
        </span>
        <span class="v2-pages__stats-item">
          {{ t('admin.v2.pageRelease.summaryDraft') }} <b>{{ summaryCounts.draft }}</b>
        </span>
        <span class="v2-pages__stats-item v2-pages__stats-item--muted">
          {{ t('admin.v2.pageRelease.summaryOffline') }} <b>{{ summaryCounts.offline }}</b>
        </span>
        <span class="v2-pages__note">
          {{ t('admin.v2.pageRelease.notAppliedHint') }}
        </span>
      </div>

      <p v-if="list.localNote.value" class="v2-pages__note">{{ list.localNote.value }}</p>
      <p class="v2-pages__note">
        {{ t('admin.v2.pageRelease.asyncNote') }}
      </p>

      <div v-if="list.phase.value === 'loading' && list.loaded.value.length === 0" class="v2-pages__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="list.phase.value === 'error'" class="v2-pages__phase v2-pages__phase--error">
        <p>{{ list.errorText.value }}</p>
        <el-button @click="list.reload()">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <el-empty v-else-if="list.phase.value === 'empty'" :description="t('admin.v2.pageRelease.empty')" />

      <template v-else>
        <div class="v2-pages__grid">
          <div v-for="row in list.rows.value" :key="asRow(row).id"
               class="v2-pages__card"
               :class="{ 'v2-pages__card--live': asRow(row).state === 'PUBLISHED', 'v2-pages__card--muted': asRow(row).state !== 'PUBLISHED' }">
            <div class="v2-pages__card-head">
              <div class="v2-pages__card-title">
                <strong>{{ maskedOrDash(asRow(row).name) }}</strong>
                <code>{{ maskedOrDash(asRow(row).key) }}</code>
              </div>
              <div class="v2-pages__card-state">
                <el-tag :type="releaseStateTag(asRow(row).state)">{{ releaseStateText(asRow(row).state) }}</el-tag>
                <el-tag v-if="asRow(row).state === 'PUBLISHED'" type="success" effect="dark" class="v2-pages__applied">
                  {{ t('admin.v2.pageRelease.applied') }}
                </el-tag>
              </div>
            </div>
            <p class="v2-pages__card-meta">
              {{ t('admin.v2.pageRelease.revisionLine', { head: asRow(row).headRevision ?? '—', published: asRow(row).publishedRevision ?? '—' }) }}
            </p>
            <p class="v2-pages__card-meta">
              {{ formatRfc3339(asRow(row).publishedAt) || t('admin.v2.common.notPublished') }}
            </p>
            <div class="v2-pages__card-actions">
              <el-button size="small" :disabled="list.busy.value" @click="openEditor(asRow(row))">
                {{ t('admin.v2.pageRelease.edit') }}
              </el-button>
              <el-button size="small" type="primary" :disabled="list.busy.value" @click="openAction(asRow(row), 'PUBLISH')">{{ t('admin.v2.pageRelease.publish') }}</el-button>
              <el-button size="small" type="warning" :disabled="list.busy.value" @click="openAction(asRow(row), 'ROLLBACK')">{{ t('admin.v2.pageRelease.rollback') }}</el-button>
              <el-button size="small" type="danger" :disabled="list.busy.value" @click="openAction(asRow(row), 'OFFLINE')">{{ t('admin.v2.pageRelease.offline') }}</el-button>
            </div>
          </div>
        </div>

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
        <!-- 回滚目标版本列表：点选回填 targetVersion；拉取失败时降级为手输（上面输入框兜底） -->
        <el-form-item v-if="activeAction === 'ROLLBACK'" :label="t('admin.v2.pageRelease.rollbackRevisionsTitle')">
          <div class="v2-pages__revlist">
            <p v-if="rollbackRevisionsLoading" class="v2-pages__note" data-test="rollback-revisions-loading">
              {{ t('admin.v2.pageRelease.rollbackRevisionsLoading') }}
            </p>
            <p v-else-if="rollbackRevisionsError" class="v2-pages__note" data-test="rollback-revisions-error">
              {{ t('admin.v2.pageRelease.rollbackRevisionsError') }}
            </p>
            <p v-else-if="rollbackRevisions.length === 0" class="v2-pages__note" data-test="rollback-revisions-empty">
              {{ t('admin.v2.pageRelease.rollbackRevisionsEmpty') }}
            </p>
            <button
              v-for="item in rollbackRevisions"
              :key="item.revision"
              type="button"
              class="v2-pages__revitem"
              :class="{ 'is-active': String(item.revision) === targetVersion }"
              :data-test="`rollback-revision-${item.revision}`"
              @click="pickRollbackRevision(item.revision)"
            >
              <strong>r{{ item.revision }}</strong>
              <span>{{ formatRfc3339(item.createdAt) || '—' }}</span>
            </button>
          </div>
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

    <el-dialog v-model="createVisible" :title="t('admin.v2.pageRelease.createFromTemplate')" width="720px">
      <p class="v2-pages__note">
        {{ t('admin.v2.pageRelease.createHint') }}
      </p>
      <div class="v2-pages__templates">
        <div v-for="tpl in templateCatalogRows" :key="tpl.templateKey" class="v2-pages__template"
             :data-template="tpl.templateKey" @click="pickTemplate(tpl.templateKey)">
          <strong>{{ tpl.displayName }}</strong>
          <code>{{ tpl.templateKey }}</code>
          <span>{{ tpl.description }}</span>
        </div>
      </div>
      <template #footer>
        <el-button @click="createVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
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
 *
 * 2026-10-24 重构为卡片式「页面模板中心」：每个模板一张卡，已应用（PUBLISHED）高亮并带
 * 「当前应用」标，其余置灰；提供 编辑 → 从模板新建（深链编辑器 ?templateKey=）→ 保存 → 发布 闭环。
 * 发布/回滚/下线交互逻辑与乐观锁构造保持不变（spec 暴露面不变）。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { listPages, listPageRevisions, releasePage } from '../../api/admin'
import { capabilityNotice, pageActionKey } from '../shared/capability'
import { PAGE_STATE_DOMAIN, formatRfc3339, maskedOrDash, releaseReceiptStateText, releaseStateTag, releaseStateText } from '../shared/format'
import { describeActionFailure } from '../shared/errors'
import { useCursorList } from '../shared/useCursorList'
import { LOWCODE_TEMPLATES } from '../../../../../../packages/api-contract/src/lowcode/templates'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type PageRow = Schemas['PageTemplate']
type PageAction = Schemas['PageReleaseRequest']['action']

const { t } = useI18n()
const router = useRouter()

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

/** 顶部概况：已应用（PUBLISHED）/ 草稿 / 已下线 各计数（服务端分页内统计，翻页后以当前页为准）。 */
const summaryCounts = computed(() => {
  const counts = { published: 0, draft: 0, offline: 0 }
  for (const row of list.rows.value) {
    const state = asRow(row).state
    if (state === 'PUBLISHED') counts.published += 1
    else if (state === 'DRAFT') counts.draft += 1
    else counts.offline += 1
  }
  return counts
})

/** 从模板新建：模板目录与编辑器共用同一张契约表。 */
const templateCatalogRows = LOWCODE_TEMPLATES
const createVisible = ref(false)

function pickTemplate(templateKey: string): void {
  createVisible.value = false
  void router.push({ path: '/v2/pages/page-editor-v3', query: { templateKey } })
}

function openEditor(row: PageRow): void {
  void router.push({ path: '/v2/pages/page-editor-v3', query: { pageId: row.id } })
}

const dialogVisible = ref(false)
const activeRow = ref<PageRow | null>(null)
const activeAction = ref<PageAction | null>(null)
const targetVersion = ref('')
const reason = ref('')

/**
 * 回滚目标修订列表：ROLLBACK 打开时由 listPageRevisions 拉取（服务端事实），
 * 点选即回填 targetVersion——替代原先纯手输修订号的盲填。
 * 拉取失败不阻塞对话框：手输修订号仍是兜底路径。
 */
const rollbackRevisions = ref<Array<{ revision: number; createdAt: string }>>([])
const rollbackRevisionsLoading = ref(false)
const rollbackRevisionsError = ref(false)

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
  rollbackRevisions.value = []
  rollbackRevisionsError.value = false
  dialogVisible.value = true
  if (action === 'ROLLBACK') void loadRollbackRevisions(row.id)
}

/** 拉取该页的草稿修订线（最新在前），供回滚点选目标版本。失败仅置错误标记，不阻塞手输。 */
async function loadRollbackRevisions(pageId: string): Promise<void> {
  rollbackRevisionsLoading.value = true
  try {
    const items = await listPageRevisions(pageId)
    rollbackRevisions.value = (items ?? [])
      .map((item) => ({ revision: Number(item.revision), createdAt: String(item.createdAt ?? '') }))
      .sort((a, b) => b.revision - a.revision)
    rollbackRevisionsError.value = false
  } catch {
    rollbackRevisions.value = []
    rollbackRevisionsError.value = true
  } finally {
    rollbackRevisionsLoading.value = false
  }
}

/** 点选列表中的修订：回填目标版本号（与手输同字段，prepare 复用同一校验）。 */
function pickRollbackRevision(revision: number): void {
  targetVersion.value = String(revision)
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
  flex-wrap: wrap;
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
.v2-pages__stats {
  display: flex;
  align-items: center;
  gap: 18px;
  margin-bottom: 8px;
}
.v2-pages__stats-item {
  font-size: 12px;
  color: #646a73;
}
.v2-pages__stats-item b {
  color: #1d2433;
  font-size: 15px;
}
.v2-pages__stats-item--live b {
  color: #20a05c;
}
.v2-pages__stats-item--muted b {
  color: #909399;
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
.v2-pages__revlist { display: flex; flex-direction: column; gap: 6px; width: 100%; max-height: 220px; overflow: auto; }
.v2-pages__revitem {
  display: flex; align-items: center; justify-content: space-between; gap: 10px;
  padding: 7px 10px; border: 1px solid #e5e7eb; border-radius: 8px; background: #fff;
  font-size: 12px; cursor: pointer; text-align: left; transition: border-color 0.15s ease;
}
.v2-pages__revitem:hover { border-color: #4f46e5; }
.v2-pages__revitem.is-active { border-color: #20a05c; background: #f0faf4; }
.v2-pages__revitem span { color: #6b7280; }
.v2-pages__grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(300px, 1fr));
  gap: 14px;
}
.v2-pages__card {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 16px;
  border: 1px solid #e5e7eb;
  border-radius: 14px;
  background: #fff;
  transition: border-color 0.18s ease, opacity 0.18s ease, transform 0.18s ease;
}
.v2-pages__card--live {
  border-color: #20a05c;
  box-shadow: 0 0 0 1px rgba(32, 160, 92, 0.18), 0 8px 20px rgba(32, 160, 92, 0.10);
}
.v2-pages__card--muted {
  opacity: 0.62;
}
.v2-pages__card-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
}
.v2-pages__card-title {
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
}
.v2-pages__card-title strong {
  font-size: 14px;
  color: #1d2433;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.v2-pages__card-title code {
  font-size: 11px;
  color: #9ca3af;
}
.v2-pages__card-state {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 4px;
  flex-shrink: 0;
}
.v2-pages__applied {
  font-size: 11px;
}
.v2-pages__card-meta {
  margin: 0;
  font-size: 12px;
  color: #646a73;
}
.v2-pages__card-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: auto;
  padding-top: 10px;
  border-top: 1px dashed #e5e7eb;
}
.v2-pages__templates {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(200px, 1fr));
  gap: 12px;
  max-height: 420px;
  overflow: auto;
}
.v2-pages__template {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 14px;
  border: 1px solid #e5e7eb;
  border-radius: 12px;
  background: #fff;
  cursor: pointer;
  transition: border-color 0.18s ease, transform 0.18s ease;
}
.v2-pages__template:hover {
  border-color: #4f46e5;
  transform: translateY(-2px);
}
.v2-pages__template strong {
  font-size: 13px;
  color: #1d2433;
}
.v2-pages__template code {
  font-size: 11px;
  color: #9ca3af;
}
.v2-pages__template span {
  font-size: 12px;
  line-height: 1.6;
  color: #6b7280;
}
</style>
