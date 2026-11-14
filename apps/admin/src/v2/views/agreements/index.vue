<template>
  <div class="v2-agreements">
    <el-card>
      <template #header>
        <div class="v2-agreements__bar">
          <span class="v2-agreements__title">{{ t('admin.v2.agreements.title') }}</span>
          <el-button :disabled="list.busy.value" @click="list.reload()">{{ t('admin.v2.common.refresh') }}</el-button>
        </div>
      </template>

      <el-alert
        class="v2-agreements__alert"
        type="info"
        :closable="false"
        :title="t('admin.v2.agreements.notice')"
      />

      <div v-if="list.phase.value === 'loading' && list.rows.value.length === 0" class="v2-agreements__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="list.phase.value === 'error' && list.rows.value.length === 0" class="v2-agreements__phase v2-agreements__phase--error">
        <p>{{ list.errorText.value }}</p>
        <el-button @click="list.reload()">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <el-empty v-else-if="list.phase.value === 'empty'" :description="t('admin.v2.agreements.empty')" />

      <template v-else>
        <el-table :data="list.rows.value" class="v2-agreements__table">
          <el-table-column :label="t('admin.v2.agreements.colDocKey')" min-width="180">
            <template #default="{ row }">{{ asRow(row).docKey }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colTitle')" min-width="200">
            <template #default="{ row }">{{ asRow(row).title }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.agreements.colVersion')" width="110">
            <template #default="{ row }">{{ asRow(row).version }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colState')" width="110">
            <template #default="{ row }">
              <el-tag :type="agreementStatusTag(asRow(row).status)">{{ agreementStatusText(asRow(row).status) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.agreements.colUpdatedAt')" min-width="160">
            <template #default="{ row }">{{ formatRfc3339(asRow(row).updatedAt) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.agreements.colOperator')" min-width="140">
            <template #default="{ row }">{{ asRow(row).operator ?? '—' }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colActions')" width="240" fixed="right">
            <template #default="{ row }">
              <el-button size="small" :disabled="asRow(row).status === 'PUBLISHED'" @click="openEdit(asRow(row))">
                {{ t('admin.v2.agreements.actionEdit') }}
              </el-button>
              <el-button
                v-if="canPublish && asRow(row).status !== 'PUBLISHED'"
                size="small"
                type="primary"
                :disabled="list.busy.value"
                @click="onPublish(asRow(row))"
              >
                {{ t('admin.v2.agreements.actionPublish') }}
              </el-button>
              <el-button
                v-else-if="canPublish"
                size="small"
                type="warning"
                :disabled="list.busy.value"
                @click="onOffline(asRow(row))"
              >
                {{ t('admin.v2.agreements.actionOffline') }}
              </el-button>
            </template>
          </el-table-column>
        </el-table>
      </template>
    </el-card>

    <!-- 编辑弹窗：标题 + 版本 + 富文本正文 + 变更理由 -->
    <el-dialog
      v-model="editVisible"
      :title="t('admin.v2.agreements.dialogTitle')"
      width="860px"
      :close-on-click-modal="false"
      destroy-on-close
    >
      <el-alert
        v-if="editingRow && editingRow.status === 'PUBLISHED'"
        class="v2-agreements__alert"
        type="warning"
        :closable="false"
        :title="t('admin.v2.agreements.publishedFrozenNotice')"
      />
      <el-form label-width="96px">
        <el-form-item :label="t('admin.v2.agreements.labelDocKey')">
          <el-input :model-value="editingDocKey" disabled />
        </el-form-item>
        <el-form-item :label="t('admin.v2.agreements.labelTitle')">
          <el-input v-model="form.title" maxlength="128" show-word-limit />
        </el-form-item>
        <el-form-item :label="t('admin.v2.agreements.labelVersion')">
          <el-input v-model="form.version" maxlength="32" :placeholder="t('admin.v2.agreements.versionPlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.agreements.labelContent')">
          <div class="v2-agreements__editor">
            <Toolbar class="v2-agreements__toolbar" :editor="editorRef" :default-config="toolbarConfig" mode="default" />
            <Editor
              v-model="form.content"
              class="v2-agreements__editor-body"
              :default-config="editorConfig"
              mode="default"
              @on-created="handleEditorCreated"
            />
          </div>
        </el-form-item>
        <el-form-item :label="t('admin.v2.agreements.labelReason')">
          <el-input
            v-model="form.reason"
            type="textarea"
            :rows="2"
            maxlength="200"
            show-word-limit
            :placeholder="t('admin.v2.agreements.reasonPlaceholder')"
          />
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button :disabled="saving" @click="editVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :disabled="saving" :loading="saving" @click="save">
          {{ t('admin.v2.common.save') }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * V109 协议/政策文档管理（Admin 端）。
 *
 * 契约事实（packages/api-contract/openapi.yaml，2026-10）：
 *  - 列表走 GET /admin/agreements（瘦身行，不含正文）；编辑前再 GET /admin/agreements/{docKey} 拉正文。
 *  - PUT 仅 DRAFT/OFFLINE 态允许；PUBLISHED 行字段冻结（409），所以 PUBLISHED 行的"编辑"按钮禁用。
 *  - 发布/下线都是 POST，reason 必填（落 operation_audit）。
 *  - 公开读接口 GET /agreements/{docKey} 免登录只回 PUBLISHED；本页是管理端写侧。
 *
 * 富文本用 @wangeditor/editor（Vue3 适配 editor-for-vue@5）：只在编辑弹窗里挂载，
 * 弹窗 destroy-on-close，编辑器实例随弹窗销毁，不污染列表页。
 */
import { computed, defineAsyncComponent, onBeforeUnmount, onMounted, ref, shallowRef, type Component, type Ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
/**
 * 富文本编辑器按需加载。
 *
 * 原先 `import { Editor, Toolbar } from '@wangeditor/editor-for-vue'` 是静态引入，
 * 于是 editor + toolbar + 各自依赖在同一个页面块里，实测 `agreements-*.js` 808.8KB
 * （gzip 276KB）——而编辑器只在"编辑"弹窗里出现，列表页根本用不到。
 * 改异步组件后列表页不再下载编辑器，首次点"编辑"才拉那一块。
 *
 * suspensible: false 是必须的：弹窗内容用异步组件时，父级 Suspense（这里是
 * 路由/弹窗的渲染上下文）不该被编辑器加载拖住，否则点开弹窗整块空白。
 *
 * 样式仍静态引入（15KB，随路由 CSS 一起到）：编辑器挂载瞬间就该有骨架，
 * 不能等 JS 回来再补样式，否则会看到一次"裸工具栏"闪烁。
 */
/** 样式静态引入：编辑器挂载瞬间就该有骨架，不能等 JS 回来再补样式。 */
import '@wangeditor/editor/dist/css/style.css'

const loadEditorModule = () =>
  // @ts-expect-error wangeditor 无 Vue3 类型声明，运行时直出组件
  import('@wangeditor/editor-for-vue') as Promise<{ Editor: Component; Toolbar: Component }>

const Editor = defineAsyncComponent({
  loader: () => loadEditorModule().then((m) => m.Editor),
  suspensible: false,
  delay: 0,
})
const Toolbar = defineAsyncComponent({
  loader: () => loadEditorModule().then((m) => m.Toolbar),
  suspensible: false,
  delay: 0,
})
// 异步壳的组件名默认是 AsyncComponentWrapper；单测按 `Editor` / `Toolbar` 名字 stub，
// 显式命名才能让 stub 命中（见 index.spec.ts 的 config.stubs）。
;(Editor as { name?: string }).name = 'Editor'
;(Toolbar as { name?: string }).name = 'Toolbar'
import type { IDomEditor } from '@wangeditor/editor'
import {
  getAgreement,
  listAgreements,
  offlineAgreement,
  publishAgreement,
  updateAgreement,
  type AgreementDocKey,
  type AgreementDocument,
  type AgreementStatus,
  type AgreementSummary,
} from '../../api/agreements'
import { formatRfc3339, type TagType } from '../shared/format'
import { V2ApiError } from '../../api/client'
import { usePermissions } from '../../shared/permissions'

const { t } = useI18n()
const { has: hasPermission } = usePermissions()
/** 协议表是 GLOBAL：正式发布/下线是平台级动作，校级只保留起草与编辑。 */
const canPublish = computed(() => hasPermission('miniapp.agreements.publish'))

// ---------- 列表 ----------

interface ListState {
  phase: Ref<'loading' | 'error' | 'empty' | 'ready'>
  rows: Ref<AgreementSummary[]>
  busy: Ref<boolean>
  errorText: Ref<string>
  reload: () => Promise<void>
}

const list = createListState()

function asRow(row: unknown): AgreementSummary {
  return row as AgreementSummary
}

function createListState(): ListState {
  const phase = ref<'loading' | 'error' | 'empty' | 'ready'>('loading')
  const rows = ref<AgreementSummary[]>([])
  const busy = ref(false)
  const errorText = ref('')

  async function reload(): Promise<void> {
    busy.value = true
    errorText.value = ''
    try {
      const response = await listAgreements({ skipRetry: false })
      rows.value = response.items ?? []
      phase.value = rows.value.length === 0 ? 'empty' : 'ready'
    } catch (cause) {
      errorText.value = cause instanceof V2ApiError ? cause.message : String(cause)
      phase.value = 'error'
    } finally {
      busy.value = false
    }
  }

  return { phase, rows, busy, errorText, reload }
}

// ---------- 状态文案 ----------

function agreementStatusText(status: AgreementStatus | undefined): string {
  if (!status) return '—'
  return t(`admin.v2.domain.agreementStatus.${status}`)
}

function agreementStatusTag(status: AgreementStatus | undefined): TagType {
  if (status === 'PUBLISHED') return 'success'
  if (status === 'OFFLINE') return 'warning'
  return 'info'
}

// ---------- 编辑弹窗 ----------

const editVisible = ref(false)
const saving = ref(false)
const editingDocKey = ref<AgreementDocKey | ''>('')
const editingRow = ref<AgreementSummary | null>(null)
const form = ref({ title: '', content: '', version: '', reason: '' })

// wangeditor 实例用 shallowRef 持有（避免 Vue 深度响应化编辑器内部 DOM 引用）
const editorRef = shallowRef<IDomEditor | null>(null)
const toolbarConfig = computed(() => ({
  excludeKeys: ['fullScreen', 'group-video', 'insertVideo', 'uploadVideo'],
}))
const editorConfig = computed(() => ({
  placeholder: t('admin.v2.agreements.editorPlaceholder'),
  MENU_CONF: {},
}))

function handleEditorCreated(editor: IDomEditor): void {
  editorRef.value = editor
}

async function openEdit(row: AgreementSummary): Promise<void> {
  editingRow.value = row
  editingDocKey.value = row.docKey
  form.value = { title: row.title, content: '', version: row.version, reason: '' }
  editVisible.value = true
  // 弹窗打开后再拉正文（列表行不含 content，避免首屏拉全文）
  try {
    const detail: AgreementDocument = await getAgreement(row.docKey)
    form.value.title = detail.title
    form.value.content = detail.content
    form.value.version = detail.version
  } catch (cause) {
    ElMessage.error(cause instanceof V2ApiError ? cause.message : String(cause))
    editVisible.value = false
  }
}

async function save(): Promise<void> {
  if (!editingDocKey.value || saving.value) return
  if (!form.value.title.trim()) {
    ElMessage.warning(t('admin.v2.agreements.titleRequired'))
    return
  }
  if (!form.value.version.trim()) {
    ElMessage.warning(t('admin.v2.agreements.versionRequired'))
    return
  }
  if (!form.value.content || form.value.content === '<p><br></p>') {
    ElMessage.warning(t('admin.v2.agreements.contentRequired'))
    return
  }
  if (form.value.reason.trim().length < 2) {
    ElMessage.warning(t('admin.v2.agreements.reasonRequired'))
    return
  }
  saving.value = true
  try {
    await updateAgreement(editingDocKey.value, {
      title: form.value.title.trim(),
      content: form.value.content,
      version: form.value.version.trim(),
      reason: form.value.reason.trim(),
    })
    ElMessage.success(t('admin.v2.agreements.saved'))
    editVisible.value = false
    await list.reload()
  } catch (cause) {
    ElMessage.error(cause instanceof V2ApiError ? cause.message : String(cause))
  } finally {
    saving.value = false
  }
}

// ---------- 发布 / 下线（二次确认 + 理由） ----------

async function promptReason(action: 'publish' | 'offline', row: AgreementSummary): Promise<string | null> {
  const title = action === 'publish'
    ? t('admin.v2.agreements.publishTitle')
    : t('admin.v2.agreements.offlineTitle')
  const message = action === 'publish'
    ? t('admin.v2.agreements.publishConfirm', { docKey: row.docKey, title: row.title })
    : t('admin.v2.agreements.offlineConfirm', { docKey: row.docKey, title: row.title })
  try {
    const value = await ElMessageBox.prompt(message, title, {
      confirmButtonText: t('admin.v2.common.confirm'),
      cancelButtonText: t('admin.v2.common.cancel'),
      inputPlaceholder: t('admin.v2.agreements.reasonPlaceholder'),
      inputValidator: (input: string) => (input && input.trim().length >= 2) || t('admin.v2.agreements.reasonRequired'),
      type: 'warning',
    })
    return value.value?.trim() ?? null
  } catch {
    return null
  }
}

async function onPublish(row: AgreementSummary): Promise<void> {
  const reason = await promptReason('publish', row)
  if (!reason) return
  try {
    await publishAgreement(row.docKey, { reason })
    ElMessage.success(t('admin.v2.agreements.published'))
    await list.reload()
  } catch (cause) {
    ElMessage.error(cause instanceof V2ApiError ? cause.message : String(cause))
  }
}

async function onOffline(row: AgreementSummary): Promise<void> {
  const reason = await promptReason('offline', row)
  if (!reason) return
  try {
    await offlineAgreement(row.docKey, { reason })
    ElMessage.success(t('admin.v2.agreements.offlined'))
    await list.reload()
  } catch (cause) {
    ElMessage.error(cause instanceof V2ApiError ? cause.message : String(cause))
  }
}

onMounted(() => {
  void list.reload()
})

onBeforeUnmount(() => {
  // 弹窗 destroy-on-close 时编辑器已销毁；这里兜底防内存泄漏
  if (editorRef.value && !editorRef.value.isDestroyed) {
    editorRef.value.destroy()
  }
})
</script>

<style lang="scss" scoped>
.v2-agreements {
  padding: 0;

  &__bar { display: flex; align-items: center; justify-content: space-between; }
  &__title { font-size: 16px; font-weight: 600; }
  &__alert { margin-bottom: 12px; }
  &__phase { padding: 48px 0; text-align: center; color: var(--el-text-color-secondary); &--error { color: var(--el-color-danger); } }
  &__table { width: 100%; }
  &__editor { border: 1px solid var(--el-border-color); border-radius: 4px; z-index: 1; }
  &__toolbar { border-bottom: 1px solid var(--el-border-color); }
  &__editor-body { height: 420px; overflow-y: hidden; }
}
</style>
