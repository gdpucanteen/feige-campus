<template>
  <div class="v2-agreements">
    <el-card>
      <template #header>
        <div class="v2-agreements__bar">
          <span class="v2-agreements__title">{{ t('admin.v2.agreements.title') }}</span>
          <div class="v2-agreements__actions">
            <el-button v-if="canPublish" type="primary" :disabled="saving || acting" @click="openCreate">
              {{ t('admin.v2.agreements.actionCreate') }}
            </el-button>
            <el-button v-if="canPublish" :disabled="saving || acting" @click="openActionPolicy()">
              {{ t('admin.v2.agreements.actionPolicy') }}
            </el-button>
            <el-button :disabled="list.busy.value" @click="list.reload()">{{ t('admin.v2.common.refresh') }}</el-button>
          </div>
        </div>
      </template>

      <el-alert
        class="v2-agreements__alert"
        type="info"
        :closable="false"
        :title="t('admin.v2.agreements.notice')"
      />
      <el-alert
        v-if="!canPublish"
        class="v2-agreements__alert"
        type="warning"
        :closable="false"
        show-icon
        data-test="agreements-no-publish-permission"
        :title="t('admin.v2.agreements.noPublishPermission')"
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
            <template #default="{ row }">
              {{ asRow(row).title }}
              <div v-if="asRow(row).directory">
                <span v-if="asRow(row).directory?.category">{{ asRow(row).directory?.category }}</span>
                <el-tag v-if="asRow(row).directory?.pinned" size="small">{{ t('admin.v2.agreements.directoryPinned') }}</el-tag>
                <el-tag v-if="asRow(row).directory?.listed === false" size="small" type="info">{{ t('admin.v2.agreements.directoryUnlisted') }}</el-tag>
              </div>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.agreements.colVersion')" width="110">
            <template #default="{ row }">{{ asRow(row).version }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colState')" width="180">
            <template #default="{ row }">
              <el-tag :type="agreementStatusTag(asRow(row).status)">{{ agreementStatusText(asRow(row).status) }}</el-tag>
              <el-tag v-if="asRow(row).hasDraft" type="info">{{ t('admin.v2.agreements.draftPending') }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.agreements.colUpdatedAt')" min-width="160">
            <template #default="{ row }">{{ formatRfc3339(asRow(row).updatedAt) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.agreements.colOperator')" min-width="140">
            <template #default="{ row }">{{ asRow(row).operator ?? '—' }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colActions')" width="440" fixed="right">
            <template #default="{ row }">
              <el-button size="small" @click="openHistory(asRow(row))">{{ t('admin.v2.agreements.actionHistory') }}</el-button>
              <el-button v-if="canPublish" size="small" @click="openEdit(asRow(row))">
                {{ t(asRow(row).status === 'PUBLISHED' ? 'admin.v2.agreements.actionEditNext' : 'admin.v2.agreements.actionEdit') }}
              </el-button>
              <el-button v-if="canPublish" size="small" @click="openSchedule(asRow(row))">
                {{ t('admin.v2.agreements.actionSchedule') }}
              </el-button>
              <el-button
                v-if="canPublish && (asRow(row).status !== 'PUBLISHED' || asRow(row).hasDraft)"
                size="small"
                type="primary"
                :disabled="list.busy.value || acting"
                @click="onPublish(asRow(row))"
              >
                {{ t('admin.v2.agreements.actionPublish') }}
              </el-button>
              <el-button
                v-if="canPublish && asRow(row).status === 'PUBLISHED'"
                size="small"
                type="warning"
                :disabled="list.busy.value || acting"
                @click="onOffline(asRow(row))"
              >
                {{ t('admin.v2.agreements.actionOffline') }}
              </el-button>
            </template>
          </el-table-column>
        </el-table>
        <div v-if="list.hasMore.value" class="v2-agreements__load-more">
          <div>
            <p v-if="list.errorText.value" class="v2-agreements__phase--error">{{ list.errorText.value }}</p>
            <el-button :loading="list.loadingMore.value" :disabled="list.loadingMore.value" @click="list.loadMore()">
              {{ t(list.errorText.value ? 'admin.v2.common.retry' : 'admin.v2.agreements.actionMore') }}
            </el-button>
          </div>
        </div>
      </template>
    </el-card>

    <el-dialog v-model="offlineVisible" :title="t('admin.v2.agreements.offlineTitle')" width="560px"
      :close-on-click-modal="false" :close-on-press-escape="!acting" :show-close="!acting"
      @closed="offlineFocus.restore()">
      <template v-if="offlineRow">
        <p>{{ t('admin.v2.agreements.offlineConfirm', { docKey: offlineRow.docKey, title: offlineRow.title }) }}</p>
        <section class="v2-agreements__offline-references" aria-live="polite">
          <strong>{{ t('admin.v2.agreements.offlineReferences') }}</strong>
          <ul v-if="offlineReferences.length">
            <li v-for="reference in offlineReferences" :key="reference.pageId">
              <router-link :to="{ path: '/v2/editor-v3', query: { pageId: reference.pageId } }">{{ reference.name }}</router-link>
              <span> · {{ reference.slug }} · #{{ reference.revision }} · {{ reference.actionIds.join('、') }}</span>
            </li>
          </ul>
          <p v-if="offlineReferencesError" role="alert">{{ t('admin.v2.agreements.offlineReferencesError') }}</p>
          <p v-else-if="offlineReferencesLoading">{{ t('admin.v2.agreements.offlineReferencesLoading') }}</p>
          <p v-else-if="!offlineReferences.length && !offlineReferencesCursor">{{ t('admin.v2.agreements.offlineReferencesEmpty') }}</p>
          <el-button v-if="offlineReferencesCursor || offlineReferencesError" text :loading="offlineReferencesLoading"
            @click="loadOfflineReferences">{{ t(offlineReferencesError ? 'admin.v2.common.retry' : 'admin.v2.agreements.actionMore') }}</el-button>
        </section>
        <el-form label-position="top" :disabled="acting">
          <el-form-item :label="t('admin.v2.agreements.replacementArticle')">
            <el-select v-model="offlineReplacement" filterable clearable class="v2-agreements__policy-select"
              :loading="offlineOptionsLoading">
              <el-option v-for="item in offlineOptions" :key="item.docKey" :value="item.docKey"
                :label="`${item.title} · ${item.version}`" />
            </el-select>
            <span>{{ t('admin.v2.agreements.replacementArticleHelp') }}</span>
            <el-button v-if="offlineOptionsHasMore || offlineOptionsError" text :loading="offlineOptionsLoading"
              @click="loadOfflineOptions">{{ t(offlineOptionsError ? 'admin.v2.common.retry' : 'admin.v2.agreements.actionMore') }}</el-button>
          </el-form-item>
          <el-form-item :label="t('admin.v2.agreements.labelReason')">
            <el-input v-model="offlineReason" type="textarea" maxlength="200" show-word-limit />
          </el-form-item>
        </el-form>
      </template>
      <template #footer>
        <el-button :disabled="acting" @click="offlineVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="danger" :loading="acting" :disabled="offlineReason.trim().length < 2"
          @click="submitOffline">{{ t('admin.v2.agreements.actionOffline') }}</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="actionPolicyVisible" :title="t('admin.v2.agreements.actionPolicy')" width="720px"
      :close-on-click-modal="false" @closed="actionPolicyFocus.restore()">
      <el-form-item :label="t('admin.v2.agreements.actionPolicyAction')">
        <el-select v-model="selectedPolicyAction" :disabled="actionPolicySaving || actionPolicyLoading" @change="loadActionPolicy">
          <el-option value="SECONDHAND_ORDER_CREATE" :label="t('admin.v2.agreements.actionPolicyTitle')" />
          <el-option value="SECONDHAND_LISTING_PUBLISH" :label="t('admin.v2.agreements.actionPolicySellerTitle')" />
        </el-select>
      </el-form-item>
      <div v-if="actionPolicyLoading" class="v2-agreements__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="actionPolicyError" class="v2-agreements__phase v2-agreements__phase--error">
        {{ actionPolicyError }}
        <el-button @click="loadActionPolicy">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <el-form v-else label-width="130px">
        <p v-if="selectedPolicyAction === 'SECONDHAND_LISTING_PUBLISH'">{{ t('admin.v2.agreements.actionPolicySellerHint') }}</p>
        <el-form-item :label="t('admin.v2.agreements.actionPolicyClauses')">
          <el-select v-model="actionPolicySelectedKeys" multiple filterable class="v2-agreements__policy-select">
            <el-option v-for="row in publishedOptions" :key="row.docKey" :label="`${row.title} · ${row.version}`"
              :value="row.docKey" />
          </el-select>
        </el-form-item>
        <el-form-item v-for="row in selectedPolicyRows" :key="row.docKey" :label="row.title">
          <el-checkbox v-model="actionPolicyConsent[row.docKey]">
            {{ t('admin.v2.agreements.actionPolicyConsent') }}
          </el-checkbox>
        </el-form-item>
        <el-form-item :label="t('admin.v2.agreements.labelReason')">
          <el-input v-model="actionPolicyReason" type="textarea" :rows="2" maxlength="200" show-word-limit />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="actionPolicySaving" @click="actionPolicyVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :loading="actionPolicySaving" :disabled="actionPolicySaving || actionPolicyLoading || !!actionPolicyError"
          @click="saveActionPolicy">{{ t('admin.v2.common.save') }}</el-button>
      </template>
    </el-dialog>

    <!-- 新建/编辑弹窗：新文章由服务端生成稳定 docKey -->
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
          <el-input :model-value="editingDocKey || t('admin.v2.agreements.docKeyGenerated')" disabled />
        </el-form-item>
        <el-form-item :label="t('admin.v2.agreements.labelTitle')">
          <el-input v-model="form.title" maxlength="128" show-word-limit />
        </el-form-item>
        <el-form-item :label="t('admin.v2.agreements.labelVersion')">
          <el-input v-model="form.version" maxlength="32" :placeholder="t('admin.v2.agreements.versionPlaceholder')" />
        </el-form-item>
        <template v-if="canPublish && editVisible">
          <el-form-item :label="t('admin.v2.agreements.directorySummary')">
            <el-input v-model="form.directory.summary" type="textarea" :rows="2" maxlength="280" show-word-limit />
          </el-form-item>
          <el-form-item :label="t('admin.v2.agreements.directoryCategory')">
            <el-input v-model="form.directory.category" maxlength="48" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.agreements.directoryOrder')">
            <el-input-number v-model="form.directory.displayOrder" :min="0" :max="9999" :precision="0"
              :value-on-clear="1000" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.agreements.directoryListed')">
            <el-switch v-model="form.directory.listed" />
            <span class="v2-agreements__directory-hint">{{ t('admin.v2.agreements.directoryListedHelp') }}</span>
          </el-form-item>
          <el-form-item :label="t('admin.v2.agreements.directoryPinned')">
            <el-switch v-model="form.directory.pinned" :disabled="!form.directory.listed" />
          </el-form-item>
        </template>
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

    <el-dialog v-model="historyVisible" :title="t('admin.v2.agreements.historyTitle')" width="720px" @closed="historyFocus.restore()">
      <div v-if="historyLoading" class="v2-agreements__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="historyError" class="v2-agreements__phase v2-agreements__phase--error">
        {{ historyError }}
        <el-button @click="reloadHistory">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <el-empty v-else-if="historyRows.length === 0" :description="t('admin.v2.agreements.historyEmpty')" />
      <template v-else>
        <el-table :data="historyRows" max-height="260">
          <el-table-column prop="version" :label="t('admin.v2.agreements.colVersion')" width="110" />
          <el-table-column prop="title" :label="t('admin.v2.common.colTitle')" />
          <el-table-column :label="t('admin.v2.agreements.colUpdatedAt')" width="180">
            <template #default="{ row }">{{ formatRfc3339(asHistoryRow(row).publishedAt) }}</template>
          </el-table-column>
          <el-table-column width="110">
            <template #default="{ row }">
              <el-button size="small" @click="openRevision(asHistoryRow(row))">{{ t('admin.v2.agreements.actionView') }}</el-button>
            </template>
          </el-table-column>
        </el-table>
        <el-button v-if="historyHasMore" :loading="historyLoading" @click="loadMoreHistory">
          {{ t('admin.v2.agreements.actionMore') }}
        </el-button>
        <div v-if="selectedRevisionLoading" class="v2-agreements__phase">{{ t('admin.v2.common.loading') }}</div>
        <div v-else-if="selectedRevisionError" class="v2-agreements__phase v2-agreements__phase--error">{{ selectedRevisionError }}</div>
        <div v-else-if="selectedRevision" class="v2-agreements__history-body">
          <h3>{{ selectedRevision.title }} · {{ selectedRevision.version }}</h3>
          <div v-html="selectedRevision.previewContent ?? selectedRevision.content" />
          <el-button
            v-if="canPublish"
            type="primary"
            :loading="restoring"
            :disabled="restoring"
            @click="prepareRestore"
          >{{ t('admin.v2.agreements.actionRestore') }}</el-button>
        </div>
      </template>
    </el-dialog>

    <el-dialog v-model="scheduleVisible" :title="t('admin.v2.agreements.scheduleTitle')" width="560px"
      @closed="scheduleFocus.restore()">
      <div v-if="scheduleLoading" class="v2-agreements__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="scheduleError" class="v2-agreements__phase v2-agreements__phase--error">
        {{ scheduleError }}
        <el-button @click="reloadSchedule">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <template v-else>
        <p v-if="schedulingRow" class="v2-agreements__schedule-doc">{{ schedulingRow.title }} · {{ schedulingRow.docKey }}</p>
        <p v-if="scheduleDraft" class="v2-agreements__schedule-draft">
          {{ t('admin.v2.agreements.scheduleDraftVersion') }}：{{ scheduleDraft.title }} · {{ scheduleDraft.version }} · #{{ scheduleDraft.editRevision }}
        </p>
        <template v-if="scheduleCurrent">
          <p>{{ t('admin.v2.agreements.scheduleStatus') }}：{{ scheduleStatusText(scheduleCurrent.status) }}</p>
          <p>{{ t('admin.v2.agreements.scheduleEffectiveAt') }}：{{ formatRfc3339(scheduleCurrent.effectiveAt) }}</p>
          <p v-if="scheduleCurrent.resolvedBy">{{ t('admin.v2.agreements.scheduleResolvedBy') }}：{{ scheduleCurrent.resolvedBy }}</p>
          <p v-if="scheduleCurrent.status === 'FAILED'" class="v2-agreements__phase--error">
            {{ t('admin.v2.agreements.scheduleFailed') }}
          </p>
        </template>
        <el-alert v-if="scheduleCurrent?.status === 'SCHEDULED'" type="info" :closable="false"
          :title="t('admin.v2.agreements.schedulePendingNotice')" />
        <el-form v-else-if="scheduleRevision !== null" label-width="108px">
          <el-form-item :label="t('admin.v2.agreements.scheduleEffectiveAt')">
            <el-date-picker v-model="scheduleForm.effectiveAt" type="datetime"
              value-format="YYYY-MM-DDTHH:mm:ss" format="YYYY-MM-DD HH:mm"
              :placeholder="t('admin.v2.agreements.scheduleTimePlaceholder')" />
          </el-form-item>
          <p class="v2-agreements__schedule-zone">{{ t('admin.v2.agreements.scheduleTimeZone', { zone: scheduleTimeZone }) }}</p>
          <el-form-item :label="t('admin.v2.agreements.labelReason')">
            <el-input v-model="scheduleForm.reason" type="textarea" :rows="2" maxlength="200" show-word-limit />
          </el-form-item>
        </el-form>
        <el-empty v-else :description="t('admin.v2.agreements.scheduleNoDraft')" />
      </template>
      <template #footer>
        <el-button @click="scheduleVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button v-if="scheduleCurrent?.status === 'SCHEDULED' && canPublish" type="warning"
          :loading="scheduleSaving" :disabled="scheduleSaving" @click="cancelSchedule">
          {{ t('admin.v2.agreements.scheduleCancel') }}
        </el-button>
        <el-button v-else-if="scheduleRevision !== null && canPublish" type="primary"
          :loading="scheduleSaving" :disabled="scheduleSaving || scheduleLoading" @click="submitSchedule">
          {{ t('admin.v2.agreements.scheduleSubmit') }}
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
 *  - PUT 允许编辑草稿/下线文章；编辑 PUBLISHED 时生成独立草稿，线上正文仍可读。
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
import { completeMediaUpload, createMedia, getAdminMediaDownloadUrlsBatch } from '../../api/admin'
import {
  getAgreement,
  getAgreementSchedule,
  scheduleAgreement,
  cancelAgreementSchedule,
  createAgreement,
  getAgreementRevision,
  listAgreements,
  listAgreementPageReferences,
  listAgreementRevisions,
  offlineAgreement,
  publishAgreement,
  getAgreementActionPolicy,
  updateAgreementActionPolicy,
  updateAgreement,
  type AgreementDocKey,
  type AgreementDocument,
  type AgreementCreateRequest,
  type AgreementStatus,
  type AgreementSummary,
  type AgreementRevisionSummary,
  type AgreementRevision,
  type AgreementPublicationSchedule,
  type AgreementActionPolicy,
  type AgreementPageReference,
} from '../../api/agreements'
import { formatRfc3339, type TagType } from '../shared/format'
import { V2ApiError } from '../../api/client'
import { usePermissions } from '../../shared/permissions'
import { useDialogFocusReturn } from '../../shared/dialog-focus'

const { t } = useI18n()
const { has: hasPermission } = usePermissions()
/** 协议表是 GLOBAL：改写、发布和下线都只由平台管理员操作。 */
const canPublish = computed(() => hasPermission('miniapp.agreements.publish'))

const actionPolicyVisible = ref(false)
const actionPolicyFocus = useDialogFocusReturn()
const offlineFocus = useDialogFocusReturn()
const offlineVisible = ref(false)
const offlineRow = ref<AgreementSummary | null>(null)
const offlineReplacement = ref<AgreementDocKey | ''>('')
const offlineReason = ref('')
const offlineOptions = ref<AgreementSummary[]>([])
const offlineOptionsCursor = ref<string>()
const offlineOptionsHasMore = ref(false)
const offlineOptionsError = ref(false)
const offlineOptionsLoading = ref(false)
const offlineReferences = ref<AgreementPageReference[]>([])
const offlineReferencesCursor = ref<string>()
const offlineReferencesError = ref(false)
const offlineReferencesLoading = ref(false)
let offlineGeneration = 0
const actionPolicyLoading = ref(false)
const actionPolicySaving = ref(false)
const actionPolicyError = ref('')
const actionPolicyReason = ref('')
const actionPolicySelectedKeys = ref<string[]>([])
const actionPolicyConsent = ref<Record<string, boolean>>({})
const selectedPolicyAction = ref<AgreementActionPolicy['actionKey']>('SECONDHAND_ORDER_CREATE')
const actionPolicyForm = ref<AgreementActionPolicy>({
  actionKey: 'SECONDHAND_ORDER_CREATE', editRevision: 0, clauses: [], updatedBy: null, updatedAt: null,
})
const publishedOptions = ref<AgreementSummary[]>([])
const selectedPolicyRows = computed(() => publishedOptions.value
  .filter((row) => actionPolicySelectedKeys.value.includes(row.docKey)))

async function loadActionPolicy(): Promise<void> {
  actionPolicyLoading.value = true
  actionPolicyError.value = ''
  try {
    const [policy, options] = await Promise.all([
      getAgreementActionPolicy(selectedPolicyAction.value, { skipCache: true }),
      loadPublishedOptions(),
    ])
    actionPolicyForm.value = policy
    actionPolicySelectedKeys.value = policy.clauses.map((clause) => clause.docKey)
    actionPolicyConsent.value = Object.fromEntries(policy.clauses.map((clause) =>
      [clause.docKey, clause.explicitConsentRequired]))
    publishedOptions.value = options
  } catch (error) {
    actionPolicyError.value = error instanceof Error ? error.message : String(error)
  } finally {
    actionPolicyLoading.value = false
  }
}

async function loadPublishedOptions(): Promise<AgreementSummary[]> {
  const rows: AgreementSummary[] = []
  let cursor: string | undefined
  let hasMore = true
  while (hasMore) {
    const page = await listAgreements(cursor, { skipCache: true })
    rows.push(...page.items.filter((row) => row.status === 'PUBLISHED'))
    cursor = page.nextCursor ?? undefined
    if (page.hasMore && !cursor) throw new Error(t('admin.v2.agreements.revisionMissing'))
    hasMore = page.hasMore
  }
  return rows
}

function openActionPolicy(): void {
  actionPolicyFocus.remember()
  actionPolicyVisible.value = true
  actionPolicyReason.value = ''
  selectedPolicyAction.value = 'SECONDHAND_ORDER_CREATE'
  void loadActionPolicy()
}

async function saveActionPolicy(): Promise<void> {
  const reason = actionPolicyReason.value.trim()
  if (reason.length < 2 || (selectedPolicyAction.value === 'SECONDHAND_ORDER_CREATE' && actionPolicySelectedKeys.value.length === 0)) {
    ElMessage.warning(t('admin.v2.agreements.actionPolicyValidation'))
    return
  }
  actionPolicySaving.value = true
  try {
    actionPolicyForm.value = await updateAgreementActionPolicy(actionPolicyForm.value.actionKey, {
      editRevision: actionPolicyForm.value.editRevision,
      clauses: actionPolicySelectedKeys.value.map((docKey) => ({
        docKey,
        explicitConsentRequired: actionPolicyConsent.value[docKey] ?? false,
      })),
      reason,
    })
    ElMessage.success(t('admin.v2.agreements.saved'))
    actionPolicyVisible.value = false
  } catch (error) {
    actionPolicyError.value = error instanceof Error ? error.message : String(error)
    ElMessage.error(actionPolicyError.value)
  } finally {
    actionPolicySaving.value = false
  }
}

// ---------- 列表 ----------

interface ListState {
  phase: Ref<'loading' | 'error' | 'empty' | 'ready'>
  rows: Ref<AgreementSummary[]>
  busy: Ref<boolean>
  loadingMore: Ref<boolean>
  hasMore: Ref<boolean>
  errorText: Ref<string>
  reload: () => Promise<void>
  loadMore: () => Promise<void>
}

const list = createListState()

const historyVisible = ref(false)
const historyFocus = useDialogFocusReturn()
const historyDocKey = ref<AgreementDocKey | null>(null)
const historyRow = ref<AgreementSummary | null>(null)
const historyRows = ref<AgreementRevisionSummary[]>([])
const historyCursor = ref<string | null>(null)
const historyHasMore = ref(false)
const historyLoading = ref(false)
const historyError = ref('')
const selectedRevision = ref<AgreementRevision | null>(null)
const selectedRevisionLoading = ref(false)
const selectedRevisionError = ref('')
const restoring = ref(false)
let historyGeneration = 0
let revisionGeneration = 0

function asHistoryRow(row: unknown): AgreementRevisionSummary { return row as AgreementRevisionSummary }

function openHistory(row: AgreementSummary): void {
  historyFocus.remember()
  ++revisionGeneration
  historyDocKey.value = row.docKey
  historyRow.value = row
  historyVisible.value = true
  selectedRevision.value = null
  void reloadHistory()
}

async function prepareRestore(): Promise<void> {
  const key = historyDocKey.value
  const revision = selectedRevision.value
  if (!key || !revision || restoring.value || !canPublish.value) return
  const generation = historyGeneration
  restoring.value = true
  try {
    const current = await getAgreement(key, { skipCache: true })
    if (generation !== historyGeneration || historyDocKey.value !== key
      || selectedRevision.value?.revisionId !== revision.revisionId) return
    const editorGeneration = ++editGeneration
    editingRow.value = { docKey: current.docKey, title: current.title, version: current.version,
      status: current.status, operator: current.updatedBy, updatedAt: current.updatedAt,
      editRevision: current.editRevision, hasDraft: current.status === 'DRAFT' }
    editingDocKey.value = key
    editingRevision.value = current.editRevision
    imagePreviewSources.clear()
    directoryBeforeEdit.value = current.directory ?? defaultDirectory()
    form.value = { title: revision.title, content: '', version: '', reason: '',
      directory: { ...(revision.directory ?? directoryBeforeEdit.value) } }
    historyVisible.value = false
    editVisible.value = true
    await loadImagePreviews(revision.content, editorGeneration)
  } catch (cause) {
    ElMessage.error(cause instanceof V2ApiError ? cause.message : String(cause))
  } finally {
    restoring.value = false
  }
}

async function reloadHistory(): Promise<void> {
  const key = historyDocKey.value
  if (!key) return
  const generation = ++historyGeneration
  historyLoading.value = true
  historyError.value = ''
  historyRows.value = []
  historyCursor.value = null
  historyHasMore.value = false
  try {
    const response = await listAgreementRevisions(key, undefined, { skipCache: true })
    if (generation === historyGeneration) {
      historyRows.value = response.items ?? []
      historyCursor.value = response.nextCursor ?? null
      historyHasMore.value = response.hasMore
    }
  } catch (cause) {
    if (generation === historyGeneration) historyError.value = cause instanceof V2ApiError ? cause.message : String(cause)
  } finally {
    if (generation === historyGeneration) historyLoading.value = false
  }
}

async function loadMoreHistory(): Promise<void> {
  const key = historyDocKey.value
  const cursor = historyCursor.value
  if (!key || !cursor || !historyHasMore.value || historyLoading.value) return
  const generation = ++historyGeneration
  historyLoading.value = true
  historyError.value = ''
  try {
    const response = await listAgreementRevisions(key, cursor, { skipCache: true })
    if (generation === historyGeneration) {
      historyRows.value = [...historyRows.value, ...(response.items ?? [])]
      historyCursor.value = response.nextCursor ?? null
      historyHasMore.value = response.hasMore
    }
  } catch (cause) {
    if (generation === historyGeneration) historyError.value = cause instanceof V2ApiError ? cause.message : String(cause)
  } finally {
    if (generation === historyGeneration) historyLoading.value = false
  }
}

async function openRevision(row: AgreementRevisionSummary): Promise<void> {
  const key = historyDocKey.value
  if (!key) return
  const generation = ++revisionGeneration
  selectedRevision.value = null
  selectedRevisionLoading.value = true
  selectedRevisionError.value = ''
  try {
    const response = await getAgreementRevision(key, row.revisionId, { skipCache: true })
    if (generation === revisionGeneration) selectedRevision.value = response
  } catch (cause) {
    if (generation === revisionGeneration) selectedRevisionError.value = cause instanceof V2ApiError ? cause.message : String(cause)
  } finally {
    if (generation === revisionGeneration) selectedRevisionLoading.value = false
  }
}

function asRow(row: unknown): AgreementSummary {
  return row as AgreementSummary
}

function createListState(): ListState {
  const phase = ref<'loading' | 'error' | 'empty' | 'ready'>('loading')
  const rows = ref<AgreementSummary[]>([])
  const busy = ref(false)
  const loadingMore = ref(false)
  const hasMore = ref(false)
  const errorText = ref('')
  let cursor: string | null = null

  async function reload(): Promise<void> {
    busy.value = true
    errorText.value = ''
    try {
      const response = await listAgreements(undefined, { skipRetry: false })
      rows.value = response.items ?? []
      cursor = response.nextCursor ?? null
      hasMore.value = response.hasMore ?? false
      phase.value = rows.value.length === 0 ? 'empty' : 'ready'
    } catch (cause) {
      errorText.value = cause instanceof V2ApiError ? cause.message : String(cause)
      phase.value = 'error'
    } finally {
      busy.value = false
    }
  }

  async function loadMore(): Promise<void> {
    if (!cursor || !hasMore.value || loadingMore.value || busy.value) return
    loadingMore.value = true
    errorText.value = ''
    try {
      const response = await listAgreements(cursor, { skipRetry: false })
      rows.value = [...rows.value, ...(response.items ?? [])]
      cursor = response.nextCursor ?? null
      hasMore.value = response.hasMore
    } catch (cause) {
      errorText.value = cause instanceof V2ApiError ? cause.message : String(cause)
    } finally {
      loadingMore.value = false
    }
  }

  return { phase, rows, busy, loadingMore, hasMore, errorText, reload, loadMore }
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
const editingRevision = ref<number | null>(null)
const editingRow = ref<AgreementSummary | null>(null)
function defaultDirectory() {
  return { summary: '', category: '', displayOrder: 1000, pinned: false, listed: true }
}
const directoryBeforeEdit = ref(defaultDirectory())
const form = ref({ title: '', content: '', version: '', reason: '', directory: defaultDirectory() })
const imagePreviewSources = new Map<string, string>()
const hostedImagePath = /^\/api\/v2\/agreements\/images\/([0-9a-f-]{36})\/preview$/

async function requestImagePreviews(ids: string[]) {
  try {
    return (await getAdminMediaDownloadUrlsBatch(ids, { skipCache: true })).urls
  } catch {
    return {}
  }
}

async function loadImagePreviews(content: string, generation: number): Promise<void> {
  const fragment = document.createElement('template')
  fragment.innerHTML = content
  const images = [...fragment.content.querySelectorAll('img[src]')]
  const ids = [...new Set(images.flatMap((image) => {
    const id = hostedImagePath.exec(image.getAttribute('src') ?? '')?.[1]
    return id ? [id] : []
  }))]
  const previews = ids.length ? await requestImagePreviews(ids) : {}
  if (generation !== editGeneration || !editVisible.value) return
  for (const image of images) {
    const stable = image.getAttribute('src') ?? ''
    const id = hostedImagePath.exec(stable)?.[1]
    const preview = id ? previews[id]?.url : undefined
    if (preview) {
      imagePreviewSources.set(preview, stable)
      image.setAttribute('src', preview)
    }
  }
  form.value.content = images.length ? fragment.innerHTML : content
}

function contentWithStableImages(content: string): string {
  if (!imagePreviewSources.size) return content
  const fragment = document.createElement('template')
  fragment.innerHTML = content
  for (const image of fragment.content.querySelectorAll('img[src]')) {
    const stable = imagePreviewSources.get(image.getAttribute('src') ?? '')
    if (stable) image.setAttribute('src', stable)
  }
  return fragment.innerHTML
}

// wangeditor 实例用 shallowRef 持有（避免 Vue 深度响应化编辑器内部 DOM 引用）
const editorRef = shallowRef<IDomEditor | null>(null)
const toolbarConfig = computed(() => ({
  excludeKeys: ['fullScreen', 'group-video', 'insertVideo', 'uploadVideo', 'insertImage'],
}))
const editorConfig = computed(() => ({
  placeholder: t('admin.v2.agreements.editorPlaceholder'),
  MENU_CONF: {
    uploadImage: {
      maxFileSize: 8 * 1024 * 1024,
      maxNumberOfFiles: 1,
      allowedFileTypes: ['image/jpeg', 'image/png', 'image/webp', 'image/gif'],
      customUpload: uploadAgreementImage,
    },
  },
}))

async function uploadAgreementImage(file: File, insert: (url: string, alt: string, href: string) => void): Promise<void> {
  const generation = editGeneration
  try {
    const prompt = await ElMessageBox.prompt(t('admin.v2.agreements.imageAlt'), t('admin.v2.agreements.imageTitle'), {
      inputPattern: /\S/,
      inputErrorMessage: t('admin.v2.agreements.imageAlt'),
    })
    const alt = String(prompt.value).trim().slice(0, 160)
    if (!alt) return
    const digest = await crypto.subtle.digest('SHA-256', await file.arrayBuffer())
    const checksumSha256 = Array.from(new Uint8Array(digest), (byte) => byte.toString(16).padStart(2, '0')).join('')
    const media = await createMedia({
      fileName: file.name, mimeType: file.type, sizeBytes: file.size, checksumSha256, purpose: 'AGREEMENT_IMAGE',
    })
    if (media.uploadUrl) {
      const result = await fetch(media.uploadUrl, { method: 'PUT', body: file })
      if (!result.ok) throw new Error(t('admin.v2.agreements.imageUploadFailed'))
    }
    const completed = media.state === 'AVAILABLE' ? media : await completeMediaUpload(media.id)
    if (generation !== editGeneration || !editVisible.value) return
    if (completed.state === 'REJECTED' || completed.state === 'DELETED') {
      ElMessage.error(t('admin.v2.agreements.imageUploadFailed'))
      return
    }
    const stable = `/api/v2/agreements/images/${media.id}/preview`
    const previews = completed.state === 'AVAILABLE' ? await requestImagePreviews([media.id]) : {}
    if (generation !== editGeneration || !editVisible.value) return
    const preview = previews[media.id]?.url
    if (preview) imagePreviewSources.set(preview, stable)
    insert(preview ?? stable, alt, '')
    if (completed.state !== 'AVAILABLE') ElMessage.info(t('admin.v2.agreements.imagePending'))
  } catch (error) {
    if (generation === editGeneration && editVisible.value && error !== 'cancel' && error !== 'close') {
      ElMessage.error(t('admin.v2.agreements.imageUploadFailed'))
    }
  }
}

function handleEditorCreated(editor: IDomEditor): void {
  editorRef.value = editor
}

/** 编辑弹窗的代次计数：管理员改点另一行时，上一行的慢响应不得回填当前弹窗。 */
let editGeneration = 0

async function openEdit(row: AgreementSummary): Promise<void> {
  const generation = ++editGeneration
  imagePreviewSources.clear()
  editingRow.value = row
  editingDocKey.value = row.docKey
  editingRevision.value = null
  form.value = { title: row.title, content: '', version: row.status === 'PUBLISHED' && !row.hasDraft ? '' : row.version,
    reason: '', directory: { ...(row.directory ?? defaultDirectory()) } }
  editVisible.value = true
  // 弹窗打开后再拉正文（列表行不含 content，避免首屏拉全文）
  try {
    const detail: AgreementDocument = await getAgreement(row.docKey, { skipCache: true })
    if (generation !== editGeneration || !editVisible.value) return
    form.value.title = detail.title
    form.value.version = detail.status === 'PUBLISHED' ? '' : detail.version
    directoryBeforeEdit.value = detail.directory ?? defaultDirectory()
    form.value.directory = { ...directoryBeforeEdit.value }
    editingRevision.value = Number.isSafeInteger(detail.editRevision) && detail.editRevision >= 0
      ? detail.editRevision : null
    await loadImagePreviews(detail.content, generation)
  } catch (cause) {
    if (generation !== editGeneration) return
    ElMessage.error(cause instanceof V2ApiError ? cause.message : String(cause))
    editVisible.value = false
  }
}

function openCreate(): void {
  if (!canPublish.value || saving.value) return
  ++editGeneration
  imagePreviewSources.clear()
  editingRow.value = null
  editingDocKey.value = ''
  editingRevision.value = null
  directoryBeforeEdit.value = defaultDirectory()
  form.value = { title: '', content: '', version: 'v1.0', reason: '', directory: defaultDirectory() }
  editVisible.value = true
}

async function save(): Promise<void> {
  if (saving.value || (!editingDocKey.value && editingRow.value !== null)) return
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
  if (editingDocKey.value && editingRevision.value === null) {
    ElMessage.error(t('admin.v2.agreements.revisionMissing'))
    return
  }
  saving.value = true
  try {
    const directory = {
      ...form.value.directory,
      summary: form.value.directory.summary.trim(),
      category: form.value.directory.category.trim(),
    }
    const original = directoryBeforeEdit.value
    const directoryChanged = directory.summary !== original.summary || directory.category !== original.category
      || directory.displayOrder !== original.displayOrder || directory.pinned !== original.pinned || directory.listed !== original.listed
    const body = {
      title: form.value.title.trim(),
      content: contentWithStableImages(form.value.content),
      version: form.value.version.trim(),
      reason: form.value.reason.trim(),
      ...(directoryChanged ? { directory } : {}),
    }
    if (editingDocKey.value) {
      await updateAgreement(editingDocKey.value, {
        ...body,
        editRevision: editingRevision.value!,
      })
    } else {
      await createAgreement(body satisfies AgreementCreateRequest)
    }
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

/** 发布/下线的统一在途锁：按钮只绑了 list.busy，重入双击会叠两发请求，本地先闸住。 */
const acting = ref(false)

const scheduleVisible = ref(false)
const scheduleFocus = useDialogFocusReturn()
const scheduleLoading = ref(false)
const scheduleSaving = ref(false)
const scheduleError = ref('')
const schedulingRow = ref<AgreementSummary | null>(null)
const scheduleCurrent = ref<AgreementPublicationSchedule | null>(null)
const scheduleDraft = ref<AgreementDocument | null>(null)
const scheduleRevision = ref<number | null>(null)
const scheduleForm = ref({ effectiveAt: '', reason: '' })
const scheduleTimeZone = Intl.DateTimeFormat().resolvedOptions().timeZone || 'UTC'
let scheduleLoadSequence = 0

function scheduleStatusText(status: AgreementPublicationSchedule['status']): string {
  const key = status === 'SCHEDULED' ? 'scheduleStatusScheduled'
    : status === 'APPLIED' ? 'scheduleStatusApplied'
      : status === 'CANCELLED' ? 'scheduleStatusCancelled' : 'scheduleStatusFailed'
  return t(`admin.v2.agreements.${key}`)
}

async function openSchedule(row: AgreementSummary): Promise<void> {
  scheduleFocus.remember()
  schedulingRow.value = row
  scheduleVisible.value = true
  scheduleCurrent.value = null
  scheduleDraft.value = null
  scheduleRevision.value = null
  scheduleForm.value = { effectiveAt: '', reason: '' }
  await reloadSchedule()
}

async function reloadSchedule(): Promise<void> {
  const row = schedulingRow.value
  if (!row) return
  const sequence = ++scheduleLoadSequence
  scheduleLoading.value = true
  scheduleError.value = ''
  try {
    const [response, draft] = await Promise.all([
      getAgreementSchedule(row.docKey, { skipCache: true }),
      row.status === 'DRAFT' || row.hasDraft ? getAgreement(row.docKey, { skipCache: true }) : Promise.resolve(null),
    ])
    if (sequence !== scheduleLoadSequence) return
    scheduleCurrent.value = response.schedule ?? null
    scheduleDraft.value = draft
    const expectedRevision = row.hasDraft ? row.draftEditRevision : row.editRevision
    if (draft && draft.status === 'DRAFT' && draft.editRevision === expectedRevision
      && typeof expectedRevision === 'number' && Number.isSafeInteger(expectedRevision)) {
      scheduleRevision.value = expectedRevision
    } else if (draft) {
      ElMessage.warning(t('admin.v2.agreements.draftChanged'))
      await list.reload()
    }
  } catch (cause) {
    if (sequence === scheduleLoadSequence) scheduleError.value = cause instanceof V2ApiError ? cause.message : String(cause)
  } finally {
    if (sequence === scheduleLoadSequence) scheduleLoading.value = false
  }
}

async function submitSchedule(): Promise<void> {
  const row = schedulingRow.value
  if (!row || scheduleSaving.value || scheduleRevision.value === null || scheduleCurrent.value?.status === 'SCHEDULED') return
  const effectiveAt = new Date(scheduleForm.value.effectiveAt)
  if (!scheduleForm.value.effectiveAt || !Number.isFinite(effectiveAt.getTime()) || effectiveAt.getTime() <= Date.now()) {
    ElMessage.warning(t('admin.v2.agreements.scheduleTimeInvalid'))
    return
  }
  const reason = scheduleForm.value.reason.trim()
  if (reason.length < 2 || reason.length > 200) {
    ElMessage.warning(t('admin.v2.agreements.reasonRequired'))
    return
  }
  scheduleSaving.value = true
  try {
    const latestDraft = await getAgreement(row.docKey, { skipCache: true })
    if (latestDraft.status !== 'DRAFT' || latestDraft.editRevision !== scheduleRevision.value) {
      ElMessage.warning(t('admin.v2.agreements.draftChanged'))
      await list.reload()
      await reloadSchedule()
      return
    }
    const response = await scheduleAgreement(row.docKey, {
      editRevision: scheduleRevision.value, effectiveAt: effectiveAt.toISOString(), reason,
    })
    scheduleCurrent.value = response.schedule ?? null
    ElMessage.success(t('admin.v2.agreements.scheduleSaved'))
    await list.reload()
  } catch (cause) {
    ElMessage.error(cause instanceof V2ApiError ? cause.message : String(cause))
    await reloadSchedule()
  } finally {
    scheduleSaving.value = false
  }
}

async function cancelSchedule(): Promise<void> {
  const row = schedulingRow.value
  const current = scheduleCurrent.value
  if (!row || !current || current.status !== 'SCHEDULED' || scheduleSaving.value) return
  const reason = await promptReason('cancelSchedule', row)
  if (!reason) return
  scheduleSaving.value = true
  try {
    const response = await cancelAgreementSchedule(row.docKey, current.id, { reason })
    scheduleCurrent.value = response.schedule ?? null
    ElMessage.success(t('admin.v2.agreements.scheduleCancelled'))
    await list.reload()
  } catch (cause) {
    ElMessage.error(cause instanceof V2ApiError ? cause.message : String(cause))
    await reloadSchedule()
  } finally {
    scheduleSaving.value = false
  }
}

async function promptReason(action: 'publish' | 'cancelSchedule', row: AgreementSummary): Promise<string | null> {
  const title = action === 'publish' ? t('admin.v2.agreements.publishTitle')
    : t('admin.v2.agreements.scheduleCancel')
  const message = action === 'publish'
    ? t('admin.v2.agreements.publishConfirm', { docKey: row.docKey, title: row.title, version: row.version })
    : t('admin.v2.agreements.scheduleCancelConfirm', { title: row.title })
  try {
    const value = await ElMessageBox.prompt(message, title, {
      confirmButtonText: t('admin.v2.common.confirm'),
      cancelButtonText: t('admin.v2.common.cancel'),
      inputPlaceholder: t('admin.v2.agreements.reasonPlaceholder'),
      inputValidator: (input: string) => {
        const reason = (input ?? '').trim()
        // 契约 reason 上限 200（占位符同口径"2-200 字"）：只拦下限会让超长理由原样发出、被 400 打回；
        // 上限暂复用同一条提示文案，不另开键。
        if (reason.length < 2 || reason.length > 200) return t('admin.v2.agreements.reasonRequired')
        return true
      },
      type: 'warning',
    })
    return value.value?.trim() ?? null
  } catch {
    return null
  }
}

async function onPublish(row: AgreementSummary): Promise<void> {
  if (acting.value) return
  acting.value = true
  try {
    const detail = row.hasDraft ? await getAgreement(row.docKey, { skipCache: true }) : null
    if (detail && (detail.status !== 'DRAFT' || row.draftEditRevision !== detail.editRevision)) {
      ElMessage.error(t('admin.v2.agreements.draftChanged'))
      await list.reload()
      return
    }
    const reason = await promptReason('publish', detail
      ? { ...row, title: detail.title, version: detail.version } : row)
    if (!reason) return
    const revision = detail?.editRevision ?? row.editRevision
    if (!Number.isSafeInteger(revision) || revision < 0) {
      ElMessage.error(t('admin.v2.agreements.revisionMissing'))
      return
    }
    await publishAgreement(row.docKey, { reason, editRevision: revision })
    ElMessage.success(t('admin.v2.agreements.published'))
    await list.reload()
  } catch (cause) {
    ElMessage.error(cause instanceof V2ApiError ? cause.message : String(cause))
  } finally {
    acting.value = false
  }
}

async function onOffline(row: AgreementSummary): Promise<void> {
  if (!canPublish.value || acting.value) return
  offlineFocus.remember()
  offlineGeneration++
  offlineRow.value = row
  offlineReason.value = ''
  offlineReplacement.value = ''
  offlineOptions.value = []
  offlineOptionsCursor.value = undefined
  offlineOptionsHasMore.value = false
  offlineOptionsError.value = false
  offlineOptionsLoading.value = false
  offlineReferences.value = []
  offlineReferencesCursor.value = undefined
  offlineReferencesError.value = false
  offlineReferencesLoading.value = false
  offlineVisible.value = true
  await Promise.all([loadOfflineOptions(), loadOfflineReferences()])
}

async function loadOfflineReferences(): Promise<void> {
  const row = offlineRow.value
  if (!row || !offlineVisible.value || offlineReferencesLoading.value) return
  const generation = offlineGeneration
  offlineReferencesLoading.value = true
  offlineReferencesError.value = false
  try {
    const result = await listAgreementPageReferences(row.docKey, offlineReferencesCursor.value)
    if (generation !== offlineGeneration || !offlineVisible.value) return
    offlineReferences.value.push(...result.items)
    offlineReferencesCursor.value = result.nextCursor ?? undefined
  } catch {
    if (generation === offlineGeneration) offlineReferencesError.value = true
  } finally {
    if (generation === offlineGeneration) offlineReferencesLoading.value = false
  }
}

async function loadOfflineOptions(): Promise<void> {
  if (!offlineVisible.value || offlineOptionsLoading.value) return
  const generation = offlineGeneration
  offlineOptionsLoading.value = true
  offlineOptionsError.value = false
  try {
    const next = await listAgreements(offlineOptionsCursor.value, { skipCache: true })
    if (generation !== offlineGeneration || !offlineVisible.value) return
    offlineOptions.value.push(...next.items.filter(item => item.status === 'PUBLISHED'
      && item.docKey !== offlineRow.value?.docKey && !offlineOptions.value.some(previous => previous.docKey === item.docKey)))
    offlineOptionsCursor.value = next.nextCursor ?? undefined
    offlineOptionsHasMore.value = next.hasMore
  } catch {
    if (generation === offlineGeneration) offlineOptionsError.value = true
  } finally {
    if (generation === offlineGeneration) offlineOptionsLoading.value = false
  }
}

async function submitOffline(): Promise<void> {
  const row = offlineRow.value
  const reason = offlineReason.value.trim()
  if (!canPublish.value || !offlineVisible.value || !row || acting.value || reason.length < 2 || reason.length > 200) return
  acting.value = true
  try {
    if (!Number.isSafeInteger(row.editRevision) || row.editRevision < 0) {
      ElMessage.error(t('admin.v2.agreements.revisionMissing'))
      return
    }
    await offlineAgreement(row.docKey, { reason, editRevision: row.editRevision,
      ...(offlineReplacement.value ? { replacementDocKey: offlineReplacement.value } : {}) })
    offlineVisible.value = false
    ElMessage.success(t('admin.v2.agreements.offlined'))
    await list.reload()
  } catch (cause) {
    ElMessage.error(cause instanceof V2ApiError ? cause.message : String(cause))
  } finally {
    acting.value = false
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
  &__actions { display: flex; align-items: center; gap: 8px; }
  &__title { font-size: 16px; font-weight: 600; }
  &__alert { margin-bottom: 12px; }
  &__phase { padding: 48px 0; text-align: center; color: var(--el-text-color-secondary); &--error { color: var(--el-color-danger); } }
  &__table { width: 100%; }
  &__policy-select { width: 100%; }
  &__offline-references {
    margin-block: 12px;
    padding: 12px;
    background: var(--el-fill-color-light);
    border-radius: 4px;
    ul { max-height: 160px; margin-block: 8px 0; padding-inline-start: 20px; overflow: auto; }
    li { margin-block: 4px; overflow-wrap: anywhere; }
    p { margin-block: 8px 0; }
  }
  &__directory-hint { margin-inline-start: 12px; color: var(--el-text-color-secondary); }
  &__load-more { display: flex; justify-content: center; padding: 16px 0; }
  &__editor { border: 1px solid var(--el-border-color); border-radius: 4px; z-index: 1; }
  &__toolbar { border-bottom: 1px solid var(--el-border-color); }
  &__editor-body { height: 420px; overflow-y: hidden; }
  &__history-body { max-height: 400px; overflow: auto; padding: 16px 0; border-top: 1px solid var(--el-border-color); }
  &__schedule-doc { font-weight: 600; overflow-wrap: anywhere; }
  &__schedule-zone { margin: -8px 0 16px 108px; color: var(--el-text-color-secondary); font-size: 12px; }
}
</style>
