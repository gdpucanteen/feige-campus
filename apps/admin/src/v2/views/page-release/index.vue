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
        <!-- 还有未加载的页：这三个数只数已加载行，不注明会被读成全量 -->
        <span v-if="list.hasMore.value" class="v2-pages__note" data-test="pages-summary-loaded-only">
          {{ t('admin.v2.pageRelease.summaryLoadedOnly', { n: list.loaded.value.length }) }}
        </span>
        <span class="v2-pages__note">
          {{ t('admin.v2.pageRelease.notAppliedHint') }}
        </span>
      </div>

      <p v-if="list.localNote.value" class="v2-pages__note">{{ list.localNote.value }}</p>
      <p v-if="overviewError" class="v2-pages__note" data-test="release-overview-error">{{ t('admin.v2.pageRelease.sloLoadFailed') }} {{ overviewError }}</p>
      <div v-else class="v2-pages__slo" data-test="release-overview">
        <div class="v2-pages__slo-card">
          <strong>{{ releaseOverview.total }}</strong>
          <span>{{ t('admin.v2.pageRelease.sloRecent') }}</span>
        </div>
        <div class="v2-pages__slo-card">
          <strong>{{ releaseOverview.successRate === null ? '—' : releaseOverview.successRate + '%' }}</strong>
          <span>{{ t('admin.v2.pageRelease.sloSuccessRate') }}</span>
        </div>
        <div class="v2-pages__slo-card">
          <strong>{{ releaseOverview.published }}</strong>
          <span>{{ t('admin.v2.pageRelease.sloPublished') }}</span>
        </div>
        <div class="v2-pages__slo-card">
          <strong>{{ releaseOverview.failed }}</strong>
          <span>{{ t('admin.v2.pageRelease.sloFailed') }}</span>
        </div>
        <div class="v2-pages__slo-card">
          <strong>{{ releaseOverview.pending }}</strong>
          <span>{{ t('admin.v2.pageRelease.sloPending') }}</span>
        </div>
        <div class="v2-pages__slo-card">
          <strong>{{ releaseOverview.rolledBack }}</strong>
          <span>{{ t('admin.v2.pageRelease.sloRolledBack') }}</span>
        </div>
      </div>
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
                <code data-test="page-key">{{ asRow(row).pageKey || asRow(row).key }}</code>
                <span v-if="asRow(row).pageKey && asRow(row).pageKey !== asRow(row).key" class="v2-pages__scheme">
                  {{ t('admin.v2.pageRelease.schemeLabel') }} <code>{{ asRow(row).key }}</code>
                </span>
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
              <el-button size="small" :loading="cloning" :disabled="list.busy.value || cloning" @click="cloneVariant(asRow(row))">
                {{ t('admin.v2.pageRelease.cloneScheme') }}
              </el-button>
              <el-button size="small" :disabled="list.busy.value" data-test="page-release-history" @click="openHistory(asRow(row))">
                {{ t('admin.v2.pageRelease.historyAction') }}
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

    <el-dialog v-model="dialogVisible" :close-on-click-modal="false" :title="dialogTitle" width="560px">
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

    <el-drawer v-model="historyVisible" :title="t('admin.v2.pageRelease.historyTitle')" size="760px"
               data-test="page-release-history-drawer">
      <p class="v2-pages__note">
        {{ historyRow?.name }} <code>{{ historyRow?.pageKey || historyRow?.key }}</code>
      </p>
      <p v-if="historyError" class="v2-pages__phase v2-pages__phase--error">{{ historyError }}</p>
      <div v-else-if="historyLoading" class="v2-pages__phase">{{ t('admin.v2.common.loading') }}</div>
      <el-empty v-else-if="historyRows.length === 0" :description="t('admin.v2.pageRelease.historyEmpty')" />
      <el-table v-else :data="historyRows" row-key="id" size="small">
        <el-table-column :label="t('admin.v2.pageRelease.historyState')" width="120">
          <template #default="{ row }">
            <el-tag :type="releaseStateTag(row.state)">{{ releaseReceiptStateText(row.state) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column :label="t('admin.v2.pageRelease.historyRevision')" width="90">
          <template #default="{ row }">v{{ row.revision }}</template>
        </el-table-column>
        <el-table-column :label="t('admin.v2.pageRelease.historyKind')" width="100">
          <template #default="{ row }">
            {{ row.rollbackOf ? t('admin.v2.pageRelease.historyRollback') : t('admin.v2.pageRelease.historyPublish') }}
          </template>
        </el-table-column>
        <el-table-column :label="t('admin.v2.pageRelease.historyTime')" min-width="170">
          <template #default="{ row }">{{ formatRfc3339(row.publishedAt) || '—' }}</template>
        </el-table-column>
        <el-table-column :label="t('admin.v2.pageRelease.historyReason')" min-width="200">
          <template #default="{ row }">{{ row.failureReason || '—' }}</template>
        </el-table-column>
      </el-table>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：页面模板发布与回滚（Admin 端）。
 *
 * 契约现状（openapi.yaml PageReleaseRequest）：expectedVersion 已列入 required（三种动作缺位
 * 皆 400，与服务端 releasePage 行为一致）；targetVersion 仍可选（OFFLINE 不读该分量）。
 * 本页维持 fail-closed：行里的 `version` 当作 expectedVersion 原样回填，行缺 version 时
 * 依旧拦住操作（契约兜底之上多一层本地防线），而不是发一次必然 400 的请求。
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
import { createPageDraft, getPageDraft, listPageReleases, listPages, listPageRevisions, listRecentPageReleases, releasePage } from '../../api/admin'
import { capabilityNotice, pageActionKey } from '../shared/capability'
import { PAGE_STATE_DOMAIN, formatRfc3339, maskedOrDash, releaseReceiptStateText, releaseStateTag, releaseStateText } from '../shared/format'
import { describeActionFailure } from '../shared/errors'
import { V2ApiError } from '../../api/client'
import { useCursorList } from '../shared/useCursorList'
import type { LowcodePageTemplate, LowcodeShellTemplate } from '../../../../../../packages/api-contract/src/lowcode/templates'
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

/** 从模板新建：整页模板 + 原生页壳模板共用同一张契约表（壳模板发布后挂到原生页槽位）。
 *  2026-11-28：改成进入本页后再异步拉取。templates.ts 约 170KB，原先静态 import 会被
 *  Rollup 并进 31 个 chunk 共享的 `client` chunk——不做低代码的后台页也在下载它。
 *  懒加载后只让本页和编辑器路由付这份体积。加载失败就空列表，不拖垮发布页。 */
const templateCatalogRows = ref<Array<LowcodePageTemplate | LowcodeShellTemplate>>([])
async function loadTemplateCatalog(): Promise<void> {
  const { LOWCODE_TEMPLATES, LOWCODE_SHELL_TEMPLATES } = await import(
    '../../../../../../packages/api-contract/src/lowcode/templates'
  )
  templateCatalogRows.value = [...LOWCODE_TEMPLATES, ...LOWCODE_SHELL_TEMPLATES]
}
onMounted(() => {
  loadTemplateCatalog().catch(() => {
    templateCatalogRows.value = []
  })
  // 编辑器是发布中心的主要去向：列表空闲时预取编辑器路由（188KB）与模板目录，
  // 点"新建/编辑"不再等 chunk 下载。用 idle 回调避免和列表首屏抢带宽；
  // import 失败静默（用户真点进去时路由会再取一次并正常报错）。
  const prefetchEditor = (): void => { void import('../page-editor-v3/index.vue').catch(() => undefined) }
  const idle = (window as unknown as { requestIdleCallback?: (cb: () => void) => number }).requestIdleCallback
  if (typeof idle === 'function') idle(prefetchEditor)
  else window.setTimeout(prefetchEditor, 1500)
})
const createVisible = ref(false)

function pickTemplate(templateKey: string): void {
  createVisible.value = false
  void router.push({ path: '/v2/editor-v3', query: { templateKey } })
}

function openEditor(row: PageRow): void {
  void router.push({ path: '/v2/editor-v3', query: { pageId: row.id } })
}

/**
 * 复制为新方案：同一逻辑页共用 pageKey，slug 只标识这一套方案。
 * 取当前 head 草稿的完整 schema 原样复制，不改内容——运营在编辑器里改的是新方案，
 * 旧方案的历史修订和线上状态都不受影响；新方案发布后服务端自动把兄弟方案置为未应用。
 */
const cloning = ref(false)

async function cloneVariant(row: PageRow): Promise<void> {
  if (cloning.value) return // 在飞互斥：复制是三连请求（读草稿→建草稿→重拉列表），连点会叠出重复方案
  cloning.value = true
  const pageKey = row.pageKey || row.key
  try {
    const draft = await getPageDraft(row.id)
    if (typeof draft.schema !== 'string' || draft.schema.length === 0) {
      throw new Error(t('admin.v2.pageRelease.cloneNoSchema', { key: row.key }))
    }
    let created: Schemas['PageDraft'] | null = null
    let createdSlug = ''
    let conflict: V2ApiError | null = null
    // slug 只靠时间戳后 6 位，同毫秒并发复制会撞 uk_page_slug。冲突时换一段随机后缀重试，
    // 而不是把 409 丢给运营——复制方案本身不需要人介入。
    for (let attempt = 0; attempt < 3 && created === null; attempt += 1) {
      const suffix = Date.now().toString(36).slice(-6)
        + Math.random().toString(36).slice(2, 6)
        + (attempt === 0 ? '' : attempt.toString(36))
      const slug = `${pageKey.slice(0, 48)}-s${suffix}`
      try {
        created = await createPageDraft({
          slug,
          name: `${row.name || pageKey} · ${t('admin.v2.pageRelease.schemeLabel')}`,
          schema: draft.schema,
        })
        createdSlug = slug
      } catch (cause) {
        if (cause instanceof V2ApiError && cause.httpStatus === 409 && attempt < 2) {
          conflict = cause
          continue
        }
        throw cause
      }
    }
    if (created === null) {
      throw conflict ?? new Error(t('admin.v2.pageRelease.cloneSlugConflict'))
    }
    await list.reload()
    ElMessage.success(t('admin.v2.pageRelease.cloneSchemeCreated', { key: createdSlug }))
    void router.push({ path: '/v2/editor-v3', query: { pageId: created.pageId } })
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    cloning.value = false
  }
}

const dialogVisible = ref(false)
const activeRow = ref<PageRow | null>(null)
const activeAction = ref<PageAction | null>(null)
const targetVersion = ref('')
const reason = ref('')

// 发布历史抽屉：只读 page_release 事实；失败原因/被回滚单由服务端返回，不在前端猜。
const historyVisible = ref(false)
const historyLoading = ref(false)
const historyError = ref('')
const historyRow = ref<PageRow | null>(null)
const historyRows = ref<Schemas['PageReleaseReceipt'][]>([])

// 本租户发布 SLO 概览：最近 50 条发布单的状态分布，不按单个页面过滤。
const overviewRows = ref<Schemas['PageReleaseReceipt'][]>([])
const overviewError = ref('')

const releaseOverview = computed(() => {
  const rows = overviewRows.value
  const count = (state: string) => rows.filter((row) => row.state === state).length
  const published = count('PUBLISHED')
  const failed = count('FAILED')
  const pending = count('PENDING') + count('RENDERING')
  const rolledBack = count('ROLLED_BACK')
  const terminal = published + failed + rolledBack
  return {
    total: rows.length,
    published,
    failed,
    pending,
    rolledBack,
    successRate: terminal === 0 ? null : Math.round((published / terminal) * 100),
  }
})

async function loadReleaseOverview(): Promise<void> {
  overviewError.value = ''
  try {
    overviewRows.value = await listRecentPageReleases(50)
  } catch (cause) {
    overviewRows.value = []
    overviewError.value = describeActionFailure(cause)
  }
}

async function openHistory(row: PageRow): Promise<void> {
  historyRow.value = row
  historyRows.value = []
  historyError.value = ''
  historyVisible.value = true
  historyLoading.value = true
  try {
    historyRows.value = await listPageReleases(row.id, 50)
  } catch (cause) {
    historyError.value = describeActionFailure(cause)
  } finally {
    historyLoading.value = false
  }
}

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
  // 下线与回滚是高后果动作（线上入口立即消失/版本回退）：强制留痕，说明至少 2 个字。
  // PUBLISH 维持可选（labelReason 口径不变），由服务端审计侧按动作落 PAGE_OFFLINE/PAGE_ROLLBACK。
  if ((action === 'OFFLINE' || action === 'ROLLBACK') && text.length < 2) {
    return { ok: false as const, warning: t('admin.v2.pageRelease.reasonRequired') }
  }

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
  cloneVariant,
  cloning,
})

onMounted(() => {
  void list.reload()
  void loadReleaseOverview()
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
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-pages__slo {
  display: grid;
  grid-template-columns: repeat(6, minmax(0, 1fr));
  gap: 8px;
  margin: 0 0 12px;
}
.v2-pages__slo-card {
  padding: 10px 12px;
  border: 1px solid var(--feige-border-color);
  border-radius: 8px;
  background: var(--feige-surface);
}
.v2-pages__slo-card strong {
  display: block;
  font-size: 20px;
  line-height: 1.2;
}
.v2-pages__slo-card span {
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-pages__scheme {
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-pages__scheme code {
  color: var(--feige-text-secondary);
}
.v2-pages__stats {
  display: flex;
  align-items: center;
  gap: 18px;
  margin-bottom: 8px;
}
.v2-pages__stats-item {
  font-size: 12px;
  color: var(--feige-text-secondary);
}
.v2-pages__stats-item b {
  color: var(--feige-text-primary);
  font-size: 15px;
}
.v2-pages__stats-item--live b {
  color: var(--feige-success-text);
}
.v2-pages__stats-item--muted b {
  color: var(--feige-text-secondary);
}
.v2-pages__phase {
  padding: 48px 0;
  text-align: center;
  color: var(--feige-text-secondary);
}
.v2-pages__phase--error {
  color: var(--feige-danger-text);
}
.v2-pages__more {
  display: flex;
  justify-content: center;
  padding-top: 12px;
}
.v2-pages__dialog-fact {
  margin: 0 0 12px;
  color: var(--feige-text-secondary);
  font-size: 13px;
}
.v2-pages__revlist { display: flex; flex-direction: column; gap: 6px; width: 100%; max-height: 220px; overflow: auto; }
.v2-pages__revitem {
  display: flex; align-items: center; justify-content: space-between; gap: 10px;
  padding: 7px 10px; border: 1px solid var(--feige-border-color); border-radius: 8px; background: var(--feige-surface);
  font-size: 12px; cursor: pointer; text-align: left; transition: border-color 0.15s ease;
}
.v2-pages__revitem:hover { border-color: var(--feige-primary); }
.v2-pages__revitem.is-active { border-color: var(--feige-success); background: var(--feige-surface); }
.v2-pages__revitem span { color: var(--feige-text-secondary); }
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
  border: 1px solid var(--feige-border-color);
  border-radius: 14px;
  background: var(--feige-surface);
  transition: border-color 0.18s ease, opacity 0.18s ease, transform 0.18s ease;
}
.v2-pages__card--live {
  border-color: var(--feige-success);
  box-shadow: 0 0 0 1px var(--feige-border-color);
}
.v2-pages__card--muted {
  border-style: dashed;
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
  color: var(--feige-text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.v2-pages__card-title code {
  font-size: 11px;
  color: var(--feige-text-secondary);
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
  color: var(--feige-text-secondary);
}
.v2-pages__card-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: auto;
  padding-top: 10px;
  border-top: 1px dashed var(--feige-border-color);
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
  border: 1px solid var(--feige-border-color);
  border-radius: 12px;
  background: var(--feige-surface);
  cursor: pointer;
  transition: border-color 0.18s ease, transform 0.18s ease;
}
.v2-pages__template:hover {
  border-color: var(--feige-primary);
  transform: translateY(-2px);
}
.v2-pages__template strong {
  font-size: 13px;
  color: var(--feige-text-primary);
}
.v2-pages__template code {
  font-size: 11px;
  color: var(--feige-text-secondary);
}
.v2-pages__template span {
  font-size: 12px;
  line-height: 1.6;
  color: var(--feige-text-secondary);
}
</style>
