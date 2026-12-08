<template>
  <div class="v2-announcements">
    <el-card>
      <template #header>
        <div class="v2-announcements__bar">
          <span class="v2-announcements__title">{{ t('admin.v2.announcements.title') }}</span>
          <el-select v-model="stateFilter" class="v2-announcements__select">
            <el-option :label="t('admin.v2.common.allStates')" value="" />
            <el-option v-for="value in ANNOUNCEMENT_STATE_DOMAIN" :key="value" :value="value"
                       :label="releaseStateText(value)" />
          </el-select>
          <el-button :disabled="list.busy.value" @click="list.reload()">{{ t('admin.v2.common.refresh') }}</el-button>
          <el-button type="primary" :disabled="list.busy.value" @click="openCreate">{{ t('admin.v2.announcements.createAndPublish') }}</el-button>
        </div>
      </template>

      <p v-if="list.localNote.value" class="v2-announcements__note">{{ list.localNote.value }}</p>

      <div v-if="list.phase.value === 'loading' && list.loaded.value.length === 0" class="v2-announcements__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="list.phase.value === 'error'" class="v2-announcements__phase v2-announcements__phase--error">
        <p>{{ list.errorText.value }}</p>
        <el-button @click="list.reload()">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <el-empty v-else-if="list.phase.value === 'empty'" :description="t('admin.v2.announcements.empty')" />

      <template v-else>
        <el-table :data="list.rows.value" class="v2-announcements__table">
          <el-table-column :label="t('admin.v2.announcements.colId')" min-width="200" show-overflow-tooltip>
            <template #default="{ row }">{{ asRow(row).id }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colTitle')" min-width="180">
            <template #default="{ row }">{{ maskedOrDash(asRow(row).title) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colState')" width="100">
            <template #default="{ row }">
              <el-tag :type="releaseStateTag(asRow(row).state)">{{ releaseStateText(asRow(row).state) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colBody')" min-width="120">
            <template #default="{ row }">
              <span v-if="asRow(row).body">{{ t('admin.v2.announcements.bodyPresent') }}</span>
              <span v-else class="v2-announcements__absent">{{ t('admin.v2.announcements.bodyAbsent') }}</span>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.announcements.colAudience')" width="100">
            <template #default="{ row }">
              <span v-if="asRow(row).audience">{{ asRow(row).audience }}</span>
              <span v-else class="v2-announcements__absent">{{ t('admin.v2.common.notIssued') }}</span>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.announcements.colPublishedAt')" min-width="140">
            <!-- 草稿没有发布时刻（事实列本就是 NULL，契约 §76 起也不再声称必发）：读成"未发布"而不是空白 -->
            <template #default="{ row }">{{ formatRfc3339(asRow(row).publishedAt) || t('admin.v2.common.notPublished') }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.announcements.colOfflineAt')" min-width="140">
            <template #default="{ row }">{{ formatRfc3339(asRow(row).offlineAt) || t('admin.v2.common.notSet') }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colActions')" width="200" fixed="right">
            <template #default="{ row }">
              <el-button
                size="small"
                plain
                :disabled="list.busy.value || (asRow(row).state !== 'DRAFT' && asRow(row).state !== 'WITHDRAWN')"
                @click="openEdit(asRow(row))"
              >{{ t('admin.v2.announcements.edit') }}</el-button>
              <el-button
                size="small"
                plain
                type="warning"
                :disabled="list.busy.value || asRow(row).state !== 'PUBLISHED'"
                @click="withdraw(asRow(row))"
              >{{ t('admin.v2.announcements.withdraw') }}</el-button>
            </template>
          </el-table-column>
        </el-table>

        <div v-if="list.hasMore.value" class="v2-announcements__more">
          <el-button :loading="list.loadingMore.value" @click="list.loadMore()">{{ t('admin.v2.common.loadMore') }}</el-button>
        </div>
      </template>
    </el-card>

    <el-dialog v-model="dialogVisible" :close-on-click-modal="false" :before-close="beforeDialogClose" :title="dialogTitle" width="560px">
      <el-form>
        <el-form-item :label="t('admin.v2.announcements.labelTitle')">
          <el-input v-model="form.title" maxlength="120" show-word-limit />
        </el-form-item>
        <el-form-item :label="t('admin.v2.announcements.labelBody')">
          <el-input v-model="form.body" type="textarea" :rows="4" maxlength="4000" />
        </el-form-item>
        <el-form-item v-if="dialogMode === 'create'" :label="t('admin.v2.announcements.labelAudience')">
          <el-select v-model="form.audience" class="v2-announcements__select">
            <el-option :label="t('admin.v2.announcements.audienceAll')" value="ALL" />
            <el-option :label="t('admin.v2.announcements.audienceVerifiedOnly')" value="VERIFIED_ONLY" />
          </el-select>
          <p class="v2-announcements__dialog-note">{{ t('admin.v2.announcements.audienceHint') }}</p>
        </el-form-item>
        <!-- 服务端只在发布路径收 offlineAt（草稿创建体根本没有该字段）：关掉立即发布就不渲染，
             否则管理员填了也会被静默丢弃，形成"看起来设置成功"的假象 -->
        <el-form-item v-if="dialogMode === 'create' && form.publishImmediately" :label="t('admin.v2.announcements.labelOfflineAt')">
          <el-input v-model="form.offlineAt" :placeholder="t('admin.v2.announcements.offlinePlaceholder')" />
        </el-form-item>
        <el-form-item v-if="dialogMode === 'create'" :label="t('admin.v2.announcements.labelPublishNow')">
          <el-switch v-model="form.publishImmediately" />
        </el-form-item>
      </el-form>
      <p class="v2-announcements__dialog-note">
        {{ t('admin.v2.announcements.dialogNote') }}
      </p>

      <template #footer>
        <el-button :disabled="list.busy.value" @click="closeDialog">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :disabled="list.busy.value" @click="confirm">{{ form.publishImmediately ? t('admin.v2.announcements.publish') : t('admin.v2.announcements.saveDraft') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：公告管理（Admin 端）。
 *
 * 服务端事实（`V2AdminOperationController#publishAnnouncement`）：
 *  - title / body / audience / publishImmediately / offlineAt 都真落库；`audience`
 *    只提供 ALL / VERIFIED_ONLY（board 级成员关系没有事实源，故不给 BOARD_ONLY）。
 *  - 契约的 `version` 只在响应侧下发（乐观锁留给后续的编辑用例），列表行原样呈现。
 *  - 列表不返回正文（Admin 侧只按标题巡检），因此这里显示"列表不下发正文"而不是空白。
 *  - 创建 / 编辑 / 撤回三条写路径都要求 `Idempotency-Key`：创建按同键同体重放返回首次公告，
 *    同键不同体 409；本页对一次创建重试复用同一个键，避免超时重试落两条公告。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { createAnnouncement, getAnnouncementDetail, listAnnouncements, updateAnnouncement, withdrawAnnouncement } from '../../api/admin'
import { generateIdempotencyKey } from '../../api/client'
import { ANNOUNCEMENT_STATE_DOMAIN, formatRfc3339, isRfc3339, maskedOrDash, releaseStateTag, releaseStateText } from '../shared/format'
import { describeActionFailure } from '../shared/errors'
import { useUnsavedDialogGuard } from '../shared/useUnsavedDialogGuard'
import { useCursorList } from '../shared/useCursorList'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type AnnouncementRow = Schemas['Announcement']

const { t } = useI18n()

/**
 * 一次性创建只持有一个幂等键：请求超时/失败后管理员再点提交（甚至关窗重开）仍复用同一个键，
 * 服务端同键同体重放返回首次公告，不会因为"重试一次"落两条。只有创建成功后才清空换新键。
 */
const createKey = ref('')
const editKey = ref('')

const stateFilter = ref<'' | Schemas['AdminAnnouncementState']>('')


const list = useCursorList<AnnouncementRow, { state?: Schemas['AdminAnnouncementState'] }>({
  fetchPage: (query) => listAnnouncements(query),
  filter: () => ({ state: stateFilter.value === '' ? undefined : stateFilter.value }),
})

/** state 现在真的进 SQL 了：换筛选必须重新打一次服务端，否则下拉框改的是一个没人读的本地响应式值——点了没反应，比假筛选更难发现。 */
watch(stateFilter, () => void list.reload())

function asRow(row: unknown): AnnouncementRow {
  return row as AnnouncementRow
}

const dialogVisible = ref(false)
const dialogMode = ref<'create' | 'edit'>('create')
const editingId = ref('')
const editLoading = ref(false)
const form = ref({
  title: '',
  body: '',
  audience: 'ALL' as 'ALL' | 'VERIFIED_ONLY',
  offlineAt: '',
  publishImmediately: true,
})
const formBaseline = ref('')
const dialogDirty = computed(() => dialogVisible.value
  && JSON.stringify(form.value) !== formBaseline.value)
const { guardClose: guardDialogClose } = useUnsavedDialogGuard(() => dialogDirty.value)

function beforeDialogClose(done: () => void): void {
  guardDialogClose(done)
}

function closeDialog(): void {
  guardDialogClose(() => { dialogVisible.value = false })
}

const dialogTitle = computed(() => dialogMode.value === 'edit'
  ? t('admin.v2.announcements.editTitle')
  : t('admin.v2.announcements.dialogTitle'))

function openCreate(): void {
  dialogMode.value = 'create'
  editingId.value = ''
  // 上次提交结果未知（超时/失败）时沿用同一个键：重开弹窗也不会把一次提交变成两条公告；
  // 只有创建成功后才清空，下一次创建才换新键。
  if (createKey.value === '') createKey.value = generateIdempotencyKey()
  form.value = { title: '', body: '', audience: 'ALL', offlineAt: '', publishImmediately: true }
  formBaseline.value = JSON.stringify(form.value)
  dialogVisible.value = true
}

/**
 * 编辑草稿/已撤回公告（M2 打磨）：列表不带正文，按 id 取详情回填。
 * 已发布/已过期不提供入口（必须先撤回），服务端另有 409 兜底。
 * 弹窗必须在详情取回之后再打开：先开窗后回填会和管理员正在输入的内容赛跑，
 * 慢到的响应会把已输入的标题/正文整个覆盖掉（对齐 activities openEdit 的做法）。
 */
async function openEdit(row: AnnouncementRow): Promise<void> {
  if (row.state !== 'DRAFT' && row.state !== 'WITHDRAWN') return
  dialogMode.value = 'edit'
  editingId.value = row.id
  editKey.value = generateIdempotencyKey()
  form.value = { title: row.title, body: '', audience: row.audience ?? 'ALL', offlineAt: '', publishImmediately: false }
  editLoading.value = true
  try {
    const detail = await getAnnouncementDetail(row.id)
    form.value = { ...form.value, title: detail.title, body: detail.body ?? '' }
    formBaseline.value = JSON.stringify(form.value)
    dialogVisible.value = true
  } catch (cause) {
    dialogVisible.value = false
    ElMessage.error(describeActionFailure(cause))
  } finally {
    editLoading.value = false
  }
}

function prepare(): { ok: true; body: Schemas['AnnouncementCreateRequest'] } | { ok: false; warning: string } {
  const title = form.value.title.trim()
  const body = form.value.body.trim()
  if (title === '') return { ok: false as const, warning: t('admin.v2.announcements.titleRequired') }
  if (title.length > 120) return { ok: false as const, warning: t('admin.v2.announcements.titleMax') }
  if (body === '') return { ok: false as const, warning: t('admin.v2.announcements.bodyRequired') }

  const offlineAt = form.value.offlineAt.trim()
  if (offlineAt !== '' && !isRfc3339(offlineAt)) {
    return { ok: false as const, warning: t('admin.v2.announcements.offlineAtFormat') }
  }
  // 下线时刻只在未来才有意义：过去时刻会被读者侧语义直接判死（刚发就下线），
  // 客户端先拦住，别让一条必然立即失效的公告悄悄落库。
  if (offlineAt !== '' && !(Date.parse(offlineAt) > Date.now())) {
    return { ok: false as const, warning: t('admin.v2.announcements.offlineMustBeFuture') }
  }
  return {
    ok: true as const,
    body: {
      title,
      body,
      audience: form.value.audience,
      publishImmediately: form.value.publishImmediately,
      ...(offlineAt !== '' ? { offlineAt } : {}),
    },
  }
}

async function confirm(): Promise<void> {
  if (list.phase.value === 'submitting' || editLoading.value) return
  const prepared = prepare()
  if (!prepared.ok) {
    ElMessage.warning(prepared.warning)
    return
  }
  if (dialogMode.value === 'edit') {
    if (editingId.value === '') return
    const result = await list.runAction(() => updateAnnouncement(editingId.value, {
      title: prepared.body.title,
      body: prepared.body.body,
    }, { idempotencyKey: editKey.value }))
    if (!result.ok) {
      ElMessage.error(describeActionFailure(result.cause))
      return
    }
    dialogVisible.value = false
    ElMessage.success(t('admin.v2.announcements.edited'))
    await list.reload()
    return
  }
  // 发布即触达全校：受众与标题必须回显在二次确认里，避免"以为存草稿、其实已发全体"
  // （W2-S-P1-001）。只有创建路径需要——编辑只改标题/正文，不重发。
  if (form.value.publishImmediately) {
    const audience = form.value.audience === 'ALL'
      ? t('admin.v2.announcements.audienceAll')
      : t('admin.v2.announcements.audienceVerifiedOnly')
    let answer: unknown
    try {
      answer = await ElMessageBox.confirm(
        t('admin.v2.announcements.publishConfirm', { audience, title: prepared.body.title }),
        t('admin.v2.announcements.publishConfirmTitle'),
        { type: 'warning' })
    } catch {
      return // 用户取消
    }
    if (answer !== 'confirm') return
  }
  const result = await list.runAction(() => createAnnouncement(prepared.body, {
    idempotencyKey: createKey.value,
  }))
  if (!result.ok) {
    ElMessage.error(describeActionFailure(result.cause))
    return
  }
  dialogVisible.value = false
  createKey.value = ''
  // 生效口径按本页自己的开关说（不拿"按钮标题文案"当判据：那是展示文本，换成别的语言就判不中了）
  const effect = form.value.publishImmediately
    ? t('admin.v2.announcements.outboxEffect')
    : t('admin.v2.announcements.draftEffect')
  ElMessage.success(t('admin.v2.announcements.submitted', {
    state: releaseStateText(result.value.state),
    effect,
  }))
  await list.reload()
}

/**
 * 撤回已发布公告（M2 打磨）：先二次确认——撤回会立即从读者列表消失。
 * 失败按服务端原文提示（409=状态已变，404=跨校/不存在），成功后重拉列表。
 */
async function withdraw(row: AnnouncementRow): Promise<void> {
  if (list.busy.value) return
  try {
    await ElMessageBox.confirm(t('admin.v2.announcements.withdrawConfirm'), t('admin.v2.announcements.withdraw'), {
      type: 'warning',
    })
  } catch {
    return
  }
  const result = await list.runAction(() => withdrawAnnouncement(row.id))
  if (!result.ok) {
    ElMessage.error(describeActionFailure(result.cause))
    return
  }
  ElMessage.success(t('admin.v2.announcements.withdrawn'))
  await list.reload()
}

defineExpose({
  withdraw,
  openEdit,
  dialogMode,
  editingId,
  editLoading,
  dialogTitle,
  list,
  stateFilter,
  dialogVisible,
  createKey,
  editKey,
  form,
  dialogDirty,
  closeDialog,
  beforeDialogClose,
  openCreate,
  prepare,
  confirm,
})

onMounted(() => {
  void list.reload()
})
</script>

<style scoped>
.v2-announcements__bar {
  display: flex;
  align-items: center;
  gap: 12px;
}
.v2-announcements__title {
  font-weight: 600;
}
.v2-announcements__select {
  width: 140px;
}
.v2-announcements__note {
  margin: 0 0 8px;
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-announcements__phase {
  padding: 48px 0;
  text-align: center;
  color: var(--feige-text-secondary);
}
.v2-announcements__phase--error {
  color: var(--feige-danger-text);
}
.v2-announcements__absent {
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-announcements__more {
  display: flex;
  justify-content: center;
  padding-top: 12px;
}
.v2-announcements__dialog-note {
  margin: 8px 0 0;
  color: var(--feige-text-secondary);
  font-size: 12px;
}
</style>
