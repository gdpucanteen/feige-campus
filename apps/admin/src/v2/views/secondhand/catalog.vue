<template>
  <div class="v2-sh-catalog">
    <el-card>
      <template #header>
        <div class="v2-sh-catalog__bar">
          <span class="v2-sh-catalog__title">{{ t('admin.v2.secondhandCatalog.title') }}</span>
          <div>
            <el-button :disabled="busy" @click="refreshCatalog">{{ t('admin.v2.common.refresh') }}</el-button>
            <el-button v-if="activeTab !== 'disclosure'" type="primary" :disabled="busy" @click="openCreate">{{ t('admin.v2.secondhandCatalog.createBtn') }}</el-button>
          </div>
        </div>
      </template>

      <el-tabs v-model="activeTab" :before-leave="canLeaveDisclosure" @tab-change="onTabChange">
        <el-tab-pane :label="t('admin.v2.secondhandCatalog.tabCategories')" name="categories" />
        <el-tab-pane :label="t('admin.v2.secondhandCatalog.tabConditions')" name="conditions" />
        <el-tab-pane :label="t('admin.v2.secondhandCatalog.tabDisclosure')" name="disclosure" />
      </el-tabs>

      <!-- 口径诚实：category 在契约里是自由文本标签，服务端发布不按此表校验；停用只影响客户端选择器。 -->
      <el-alert v-if="activeTab !== 'disclosure'" type="info" :closable="false" class="v2-sh-catalog__scope" data-test="catalog-enabled-scope"
        :title="t('admin.v2.secondhandCatalog.enabledScopeHint')" />

      <div v-if="phase === 'loading'" class="v2-sh-catalog__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="phase === 'error'" class="v2-sh-catalog__phase v2-sh-catalog__phase--error">
        <p>{{ errorText }}</p>
        <el-button @click="reload">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <template v-else-if="activeTab !== 'disclosure'">
        <el-empty v-if="items.length === 0" :description="t('admin.v2.secondhandCatalog.empty')" />
        <el-table v-else :data="items" size="small">
          <el-table-column :label="t('admin.v2.secondhandCatalog.colCode')" min-width="160">
            <template #default="{ row }">{{ row.code }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colName')" min-width="180">
            <template #default="{ row }">{{ row.name }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandCatalog.colSort')" width="100">
            <template #default="{ row }">{{ row.sortOrder }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandCatalog.colEnabled')" width="120">
            <template #default="{ row }">
              <el-switch
                :model-value="row.enabled"
                :loading="row._saving"
                @change="(val: boolean) => toggleEnabled(row, val)"
              />
            </template>
          </el-table-column>
          <el-table-column fixed="right" :label="t('admin.v2.common.colActions')" width="160">
            <template #default="{ row }">
              <el-button size="small" text type="primary" @click="openEdit(row)">{{ t('admin.v2.common.edit') }}</el-button>
              <el-button size="small" text type="danger" @click="remove(row)">{{ t('admin.v2.common.delete') }}</el-button>
            </template>
          </el-table-column>
        </el-table>
      </template>

      <section v-else class="v2-sh-catalog__disclosure" data-test="disclosure-editor">
        <div class="v2-sh-catalog__disclosure-toolbar">
          <el-select :model-value="selectedDisclosureCategoryCode" :placeholder="t('admin.v2.secondhandCatalog.selectDisclosureCategory')"
                     :aria-label="t('admin.v2.secondhandCatalog.selectDisclosureCategory')"
                     :disabled="busy" @update:model-value="selectDisclosureCategory">
            <el-option v-for="category in disclosureCategories" :key="category.code"
                       :label="category.name" :value="category.code" />
          </el-select>
          <el-switch v-if="selectedTemplateDraft" v-model="selectedTemplateDraft.enabled" :disabled="busy"
                     :aria-label="t('admin.v2.secondhandCatalog.disclosureEnabled')"
                     :active-text="t('admin.v2.secondhandCatalog.disclosureEnabled')" />
          <el-button v-if="selectedTemplateDraft" :disabled="busy" @click="openFieldCreate">
            {{ t('admin.v2.secondhandCatalog.addDisclosureField') }}
          </el-button>
          <el-button v-if="selectedTemplateDraft" type="primary" :disabled="busy || !templateDirty"
                     @click="saveDisclosureTemplate">
            {{ t('admin.v2.common.save') }}
          </el-button>
        </div>
        <el-alert v-if="!selectedDisclosureCategoryCode" type="info" :closable="false"
                  :title="t('admin.v2.secondhandCatalog.selectDisclosureCategory')" />
        <template v-else-if="selectedTemplateDraft">
          <el-alert type="info" :closable="false"
                    :title="t('admin.v2.secondhandCatalog.disclosureScopeHint')" />
          <el-table :data="selectedTemplateDraft.fields" size="small">
            <el-table-column prop="code" :label="t('admin.v2.secondhandCatalog.disclosureCode')" min-width="130" />
            <el-table-column prop="label" :label="t('admin.v2.secondhandCatalog.disclosureLabel')" min-width="130" />
            <el-table-column :label="t('admin.v2.secondhandCatalog.disclosureType')" min-width="120">
              <template #default="{ row }">{{ t(`admin.v2.secondhandCatalog.fieldType.${row.type}`) }}</template>
            </el-table-column>
            <el-table-column :label="t('admin.v2.secondhandCatalog.disclosureRequired')" width="90">
              <template #default="{ row }">{{ row.required ? t('admin.v2.common.yes') : t('admin.v2.common.no') }}</template>
            </el-table-column>
            <el-table-column :label="t('admin.v2.secondhandCatalog.disclosurePhoto')" width="110">
              <template #default="{ row }">{{ row.requiresPhoto ? t('admin.v2.common.yes') : t('admin.v2.common.no') }}</template>
            </el-table-column>
            <el-table-column fixed="right" :label="t('admin.v2.common.colActions')" width="150">
              <template #default="{ row, $index }">
                <el-button size="small" text type="primary" :disabled="busy" @click="openFieldEdit(row, $index)">{{ t('admin.v2.common.edit') }}</el-button>
                <el-button size="small" text type="danger" :disabled="busy" @click="removeField($index)">{{ t('admin.v2.common.delete') }}</el-button>
              </template>
            </el-table-column>
          </el-table>
          <p v-if="selectedTemplateDraft.version > 0" class="v2-sh-catalog__hint">{{ t('admin.v2.secondhandCatalog.disclosureTemplateVersion', { version: selectedTemplateDraft.version }) }}</p>
          <p v-if="disclosureSaveError" class="v2-sh-catalog__error">{{ disclosureSaveError }}</p>
        </template>
      </section>
    </el-card>

    <el-dialog v-model="dialogVisible" :close-on-click-modal="false" :before-close="beforeDialogClose" :title="editing ? t('admin.v2.secondhandCatalog.editTitle') : t('admin.v2.secondhandCatalog.createTitle')" width="480px">
      <el-form label-width="96px">
        <el-form-item :label="t('admin.v2.secondhandCatalog.colCode')" required>
          <el-input v-model="form.code" :disabled="!!editing" maxlength="32" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.common.colName')" required>
          <el-input v-model="form.name" maxlength="64" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandCatalog.colSort')">
          <el-input-number v-model="form.sortOrder" :min="0" :max="9999" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandCatalog.colEnabled')">
          <el-switch v-model="form.enabled" />
        </el-form-item>
      </el-form>
      <p v-if="dialogError" class="v2-sh-catalog__error">{{ dialogError }}</p>
      <template #footer>
        <el-button :disabled="busy" @click="closeDialog">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :disabled="busy" @click="submit">{{ t('admin.v2.common.save') }}</el-button>
      </template>
    </el-dialog>
    <el-dialog v-model="fieldDialogVisible" :title="fieldEditingIndex === null
      ? t('admin.v2.secondhandCatalog.addDisclosureField')
      : t('admin.v2.secondhandCatalog.editDisclosureField')" width="560px" :close-on-click-modal="false"
      :before-close="beforeFieldDialogClose" @closed="fieldDialogFocus.restore()">
      <el-form label-width="120px">
        <el-form-item :label="t('admin.v2.secondhandCatalog.disclosureCode')" required>
          <el-input v-model="fieldForm.code" maxlength="32" :disabled="fieldEditingIndex !== null" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandCatalog.disclosureLabel')" required>
          <el-input v-model="fieldForm.label" maxlength="32" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandCatalog.disclosureType')">
          <el-select v-model="fieldForm.type">
            <el-option v-for="type in disclosureFieldTypes" :key="type"
                       :label="t(`admin.v2.secondhandCatalog.fieldType.${type}`)" :value="type" />
          </el-select>
        </el-form-item>
        <el-form-item v-if="fieldForm.type === 'TEXT' || fieldForm.type === 'TEXTAREA'"
                      :label="t('admin.v2.secondhandCatalog.disclosureMaxLength')">
          <el-input-number v-model="fieldForm.maxLength" :min="1" :max="500" />
        </el-form-item>
        <el-form-item v-if="fieldForm.type === 'SINGLE_SELECT'"
                      :label="t('admin.v2.secondhandCatalog.disclosureOptions')">
          <el-input v-model="fieldForm.optionLines" type="textarea" :rows="5"
                    :placeholder="t('admin.v2.secondhandCatalog.disclosureOptionsHint')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandCatalog.disclosureHint')">
          <el-input v-model="fieldForm.hint" maxlength="160" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandCatalog.disclosureRequired')">
          <el-switch v-model="fieldForm.required" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandCatalog.disclosurePhoto')">
          <el-switch v-model="fieldForm.requiresPhoto" />
        </el-form-item>
      </el-form>
      <p v-if="fieldDialogError" class="v2-sh-catalog__error">{{ fieldDialogError }}</p>
      <template #footer>
        <el-button @click="closeFieldDialog">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" @click="submitField">{{ t('admin.v2.common.save') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * 二手类目/成色字典维护（P2-5，V118）。
 *
 * 两个 tab 共用同一组 CRUD：categories / conditions 路由同形。
 * code 是业务主键，创建后不可改（编辑弹窗禁用 code 输入）。
 * 启停开关直接调 PUT（sortOrder/name 回带原值），不另开"单独启停"端点。
 */
import { computed, onMounted, onUnmounted, ref, toRaw } from 'vue'
import { useI18n } from 'vue-i18n'
import { onBeforeRouteLeave } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  listSecondhandCategories, createSecondhandCategory, updateSecondhandCategory, deleteSecondhandCategory,
  listSecondhandConditions, createSecondhandCondition, updateSecondhandCondition, deleteSecondhandCondition,
  getSecondhandGlobalSettings, updateSecondhandGlobalSettings, type AdminCatalogItem,
  type SecondhandGlobalSettings,
} from '@/v2/api/admin'
import { describeActionFailure, describeLoadFailure } from '@/v2/views/shared/errors'
import { useUnsavedDialogGuard } from '@/v2/views/shared/useUnsavedDialogGuard'
import { useDialogFocusReturn } from '@/v2/shared/dialog-focus'

const { t } = useI18n()

type Row = AdminCatalogItem & { _saving?: boolean }

const activeTab = ref<'categories' | 'conditions' | 'disclosure'>('categories')
const phase = ref<'loading' | 'ready' | 'error'>('loading')
const errorText = ref('')
const busy = ref(false)
const items = ref<Row[]>([])
let loadRequest = 0

const dialogVisible = ref(false)
const editing = ref<Row | null>(null)
const dialogError = ref('')
const form = ref({ code: '', name: '', sortOrder: 0, enabled: true })
const formBaseline = ref('')
type DisclosureTemplate = SecondhandGlobalSettings['categoryDisclosureTemplates']['categories'][number]
type DisclosureField = DisclosureTemplate['fields'][number]
const disclosureCategories = ref<Array<{ code: string; name: string }>>([])
const disclosureTemplates = ref<DisclosureTemplate[]>([])
const disclosureSettings = ref<SecondhandGlobalSettings | null>(null)
const selectedDisclosureCategoryCode = ref('')
const selectedTemplateDraft = ref<DisclosureTemplate | null>(null)
const selectedTemplateBaseline = ref('')
const disclosureSaveError = ref('')
const templateDirty = computed(() => selectedTemplateDraft.value !== null
  && JSON.stringify(selectedTemplateDraft.value) !== selectedTemplateBaseline.value)
const disclosureFieldTypes = ['TEXT', 'TEXTAREA', 'NUMBER', 'SINGLE_SELECT', 'BOOLEAN'] as const
const fieldDialogVisible = ref(false)
const fieldDialogError = ref('')
const fieldEditingIndex = ref<number | null>(null)
const fieldDialogFocus = useDialogFocusReturn()
const fieldFormBaseline = ref('')
const fieldForm = ref({
  code: '', label: '', type: 'TEXT' as DisclosureField['type'], required: false, hint: '',
  maxLength: 120, optionLines: '', requiresPhoto: false,
})

const dialogDirty = computed(() => dialogVisible.value
  && JSON.stringify(form.value) !== formBaseline.value)
const { guardClose: guardDialogClose } = useUnsavedDialogGuard(() => dialogDirty.value)
const fieldDialogDirty = computed(() => fieldDialogVisible.value
  && JSON.stringify(fieldForm.value) !== fieldFormBaseline.value)
const { guardClose: guardFieldDialogClose } = useUnsavedDialogGuard(() => fieldDialogDirty.value)
const hasUnsavedDisclosure = computed(() => activeTab.value === 'disclosure'
  && (templateDirty.value || fieldDialogDirty.value))
const { confirmDiscard: confirmTemplateDiscard } = useUnsavedDialogGuard(() => hasUnsavedDisclosure.value)

function beforeDialogClose(done: () => void): void {
  guardDialogClose(done)
}

function closeDialog(): void {
  guardDialogClose(() => { dialogVisible.value = false })
}

function beforeFieldDialogClose(done: () => void): void {
  guardFieldDialogClose(done)
}

function closeFieldDialog(): void {
  guardFieldDialogClose(() => { fieldDialogVisible.value = false })
}

function isCategories(): boolean {
  return activeTab.value === 'categories'
}

async function reload(): Promise<void> {
  const request = ++loadRequest
  phase.value = 'loading'
  errorText.value = ''
  try {
    if (activeTab.value === 'disclosure') {
      const [categories, settings] = await Promise.all([
        listSecondhandCategories({ skipCache: true }),
        getSecondhandGlobalSettings({ skipCache: true }),
      ])
      if (request !== loadRequest) return
      disclosureCategories.value = categories.items.map(({ code, name }) => ({ code, name }))
      disclosureSettings.value = settings
      disclosureTemplates.value = settings.categoryDisclosureTemplates.categories
      if (!disclosureCategories.value.some(({ code }) => code === selectedDisclosureCategoryCode.value)) {
        selectedDisclosureCategoryCode.value = disclosureCategories.value[0]?.code ?? ''
      }
      loadSelectedTemplate()
    } else {
      const fetcher = isCategories() ? listSecondhandCategories : listSecondhandConditions
      const view = await fetcher()
      if (request !== loadRequest) return
      items.value = (view.items ?? []).map((row) => ({ ...row, _saving: false }))
    }
    phase.value = 'ready'
  } catch (cause) {
    if (request !== loadRequest) return
    phase.value = 'error'
    errorText.value = describeLoadFailure(cause)
  }
}

function onTabChange(): void {
  void reload()
}

async function canLeaveDisclosure(): Promise<boolean> {
  if (activeTab.value !== 'disclosure') return true
  return !busy.value && await confirmTemplateDiscard()
}

async function refreshCatalog(): Promise<void> {
  if (await canLeaveDisclosure()) await reload()
}

async function selectDisclosureCategory(code: string): Promise<void> {
  if (code === selectedDisclosureCategoryCode.value || !(await canLeaveDisclosure())) return
  selectedDisclosureCategoryCode.value = code
  loadSelectedTemplate()
}

function loadSelectedTemplate(): void {
  disclosureSaveError.value = ''
  if (!selectedDisclosureCategoryCode.value) {
    selectedTemplateDraft.value = null
    selectedTemplateBaseline.value = ''
    return
  }
  const current = disclosureTemplates.value.find(
    (template) => template.categoryCode === selectedDisclosureCategoryCode.value,
  )
  selectedTemplateDraft.value = current ? structuredClone(toRaw(current)) : {
    categoryCode: selectedDisclosureCategoryCode.value,
    enabled: false,
    version: 0,
    fields: [],
  }
  selectedTemplateBaseline.value = JSON.stringify(selectedTemplateDraft.value)
}

function openFieldCreate(): void {
  fieldDialogFocus.remember()
  fieldEditingIndex.value = null
  fieldDialogError.value = ''
  fieldForm.value = {
    code: '', label: '', type: 'TEXT', required: false, hint: '', maxLength: 120,
    optionLines: '', requiresPhoto: false,
  }
  fieldFormBaseline.value = JSON.stringify(fieldForm.value)
  fieldDialogVisible.value = true
}

function openFieldEdit(field: DisclosureField, index: number): void {
  fieldDialogFocus.remember()
  fieldEditingIndex.value = index
  fieldDialogError.value = ''
  fieldForm.value = {
    code: field.code, label: field.label, type: field.type, required: field.required,
    hint: field.hint ?? '', maxLength: field.maxLength || 120,
    optionLines: field.options.map((option) => `${option.value}|${option.label}`).join('\n'),
    requiresPhoto: field.requiresPhoto,
  }
  fieldFormBaseline.value = JSON.stringify(fieldForm.value)
  fieldDialogVisible.value = true
}

function parseDisclosureOptions(lines: string): DisclosureField['options'] {
  return lines.split('\n').map((line) => line.trim()).filter(Boolean).map((line) => {
    const separator = line.indexOf('|')
    if (separator < 1) throw new Error(t('admin.v2.secondhandCatalog.disclosureOptionsHint'))
    return { value: line.slice(0, separator).trim(), label: line.slice(separator + 1).trim() }
  })
}

function submitField(): void {
  const code = fieldForm.value.code.trim()
  const label = fieldForm.value.label.trim()
  if (!/^[A-Z][A-Z0-9_]{0,31}$/.test(code) || !label) {
    fieldDialogError.value = t('admin.v2.secondhandCatalog.disclosureFieldInvalid')
    return
  }
  try {
    const field: DisclosureField = {
      code, label, type: fieldForm.value.type, required: fieldForm.value.required,
      ...(fieldForm.value.hint.trim() ? { hint: fieldForm.value.hint.trim() } : {}),
      maxLength: fieldForm.value.type === 'TEXT' || fieldForm.value.type === 'TEXTAREA'
        ? fieldForm.value.maxLength : 0,
      options: fieldForm.value.type === 'SINGLE_SELECT'
        ? parseDisclosureOptions(fieldForm.value.optionLines) : [],
      requiresPhoto: fieldForm.value.requiresPhoto,
    }
    const fields = [...(selectedTemplateDraft.value?.fields ?? [])]
    if (fieldEditingIndex.value === null) fields.push(field)
    else fields[fieldEditingIndex.value] = field
    if (fields.length > 20 || fields.some((item, index) =>
      fields.findIndex((candidate) => candidate.code === item.code) !== index)) {
      fieldDialogError.value = t('admin.v2.secondhandCatalog.disclosureFieldInvalid')
      return
    }
    if (selectedTemplateDraft.value) selectedTemplateDraft.value.fields = fields
    fieldDialogVisible.value = false
  } catch (error) {
    fieldDialogError.value = error instanceof Error ? error.message : String(error)
  }
}

function removeField(index: number): void {
  if (selectedTemplateDraft.value) {
    selectedTemplateDraft.value.fields.splice(index, 1)
  }
}

async function saveDisclosureTemplate(): Promise<void> {
  const draft = selectedTemplateDraft.value
  const current = disclosureSettings.value
  if (!draft || !current || busy.value) return
  if (draft.enabled && draft.fields.length === 0) {
    disclosureSaveError.value = t('admin.v2.secondhandCatalog.disclosureFieldInvalid')
    return
  }
  busy.value = true
  let reason: string
  try {
    const result = await ElMessageBox.prompt(t('admin.v2.secondhandCatalog.disclosureSaveReason'),
      t('admin.v2.secondhandCatalog.tabDisclosure'), {
        inputValidator: (value: string) => value.trim().length >= 4,
      })
    reason = result.value.trim()
  } catch {
    busy.value = false
    return
  }
  const { version, ...snapshot } = current
  delete snapshot.updatedAt
  const replacements = new Map(current.categoryDisclosureTemplates.categories.map((template) => [template.categoryCode, template]))
  replacements.set(draft.categoryCode, draft)
  disclosureSaveError.value = ''
  try {
    await updateSecondhandGlobalSettings({
      ...snapshot,
      expectedVersion: version,
      reason,
      categoryDisclosureTemplates: {
        categories: [...replacements.values()].map(({ categoryCode, enabled, fields }) => ({
          categoryCode, enabled, fields,
        })),
      },
    })
    ElMessage.success(t('admin.v2.common.saved'))
    await reload()
  } catch (cause) {
    disclosureSaveError.value = describeActionFailure(cause)
  } finally {
    busy.value = false
  }
}

function openCreate(): void {
  editing.value = null
  form.value = { code: '', name: '', sortOrder: items.value.length, enabled: true }
  formBaseline.value = JSON.stringify(form.value)
  dialogError.value = ''
  dialogVisible.value = true
}

function openEdit(row: Row): void {
  editing.value = row
  form.value = { code: row.code, name: row.name, sortOrder: row.sortOrder, enabled: row.enabled }
  formBaseline.value = JSON.stringify(form.value)
  dialogError.value = ''
  dialogVisible.value = true
}

async function submit(): Promise<void> {
  if (busy.value) return
  if (form.value.code.trim().length < 1 || form.value.name.trim().length < 1) {
    dialogError.value = t('admin.v2.secondhandCatalog.validationRequired')
    return
  }
  busy.value = true
  dialogError.value = ''
  try {
    if (editing.value) {
      const updater = isCategories() ? updateSecondhandCategory : updateSecondhandCondition
      await updater(form.value.code, {
        name: form.value.name.trim(),
        sortOrder: form.value.sortOrder,
        enabled: form.value.enabled,
      })
    } else {
      const creator = isCategories() ? createSecondhandCategory : createSecondhandCondition
      await creator({
        code: form.value.code.trim(),
        name: form.value.name.trim(),
        sortOrder: form.value.sortOrder,
        enabled: form.value.enabled,
      })
    }
    dialogVisible.value = false
    ElMessage.success(t('admin.v2.secondhandCatalog.savedToast'))
    await reload()
  } catch (cause) {
    dialogError.value = describeActionFailure(cause)
  } finally {
    busy.value = false
  }
}

async function toggleEnabled(row: Row, val: boolean): Promise<void> {
  row._saving = true
  try {
    const updater = isCategories() ? updateSecondhandCategory : updateSecondhandCondition
    await updater(row.code, { name: row.name, sortOrder: row.sortOrder, enabled: val })
    row.enabled = val
    ElMessage.success(t('admin.v2.secondhandCatalog.savedToast'))
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
    // 失败时回滚开关显示
    row.enabled = !val
  } finally {
    row._saving = false
  }
}

async function remove(row: Row): Promise<void> {
  const confirmed = await ElMessageBox.confirm(
    t('admin.v2.secondhandCatalog.deleteConfirm', { code: row.code }),
    t('admin.v2.common.delete'),
    { type: 'warning' },
  ).then(() => true).catch(() => false)
  if (!confirmed) return
  busy.value = true
  try {
    const deleter = isCategories() ? deleteSecondhandCategory : deleteSecondhandCondition
    await deleter(row.code)
    ElMessage.success(t('admin.v2.secondhandCatalog.deletedToast'))
    await reload()
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    busy.value = false
  }
}

function protectUnsavedTemplate(event: BeforeUnloadEvent): void {
  if (!hasUnsavedDisclosure.value) return
  event.preventDefault()
  event.returnValue = ''
}

onMounted(() => {
  window.addEventListener('beforeunload', protectUnsavedTemplate)
  void reload()
})
onUnmounted(() => window.removeEventListener('beforeunload', protectUnsavedTemplate))
onBeforeRouteLeave(canLeaveDisclosure)

defineExpose({ phase, items, activeTab, reload, openCreate, openEdit, submit, toggleEnabled, remove,
  dialogVisible, dialogDirty, closeDialog, beforeDialogClose })
</script>

<style scoped>
.v2-sh-catalog__bar {
  display: flex;
  justify-content: space-between;
  align-items: center;
}
.v2-sh-catalog__title {
  font-weight: 600;
}
.v2-sh-catalog__phase {
  padding: 48px 0;
  text-align: center;
}
.v2-sh-catalog__phase--error {
  color: var(--feige-danger-text);
}
.v2-sh-catalog__error {
  color: var(--feige-danger-text);
  font-size: 13px;
  margin-top: 8px;
}
</style>
