<template>
  <div class="v2-sh-catalog">
    <el-card>
      <template #header>
        <div class="v2-sh-catalog__bar">
          <span class="v2-sh-catalog__title">{{ t('admin.v2.secondhandCatalog.title') }}</span>
          <div>
            <el-button :disabled="busy" @click="reload">{{ t('admin.v2.common.refresh') }}</el-button>
            <el-button type="primary" :disabled="busy" @click="openCreate">{{ t('admin.v2.secondhandCatalog.createBtn') }}</el-button>
          </div>
        </div>
      </template>

      <el-tabs v-model="activeTab" @tab-change="onTabChange">
        <el-tab-pane :label="t('admin.v2.secondhandCatalog.tabCategories')" name="categories" />
        <el-tab-pane :label="t('admin.v2.secondhandCatalog.tabConditions')" name="conditions" />
      </el-tabs>

      <!-- 口径诚实：category 在契约里是自由文本标签，服务端发布不按此表校验；停用只影响客户端选择器。 -->
      <el-alert type="info" :closable="false" class="v2-sh-catalog__scope" data-test="catalog-enabled-scope"
        :title="t('admin.v2.secondhandCatalog.enabledScopeHint')" />

      <div v-if="phase === 'loading'" class="v2-sh-catalog__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="phase === 'error'" class="v2-sh-catalog__phase v2-sh-catalog__phase--error">
        <p>{{ errorText }}</p>
        <el-button @click="reload">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <el-empty v-else-if="items.length === 0" :description="t('admin.v2.secondhandCatalog.empty')" />

      <template v-else>
        <el-table :data="items" size="small">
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
    </el-card>

    <el-dialog v-model="dialogVisible" :close-on-click-modal="false" :title="editing ? t('admin.v2.secondhandCatalog.editTitle') : t('admin.v2.secondhandCatalog.createTitle')" width="480px">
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
        <el-button :disabled="busy" @click="dialogVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :disabled="busy" @click="submit">{{ t('admin.v2.common.save') }}</el-button>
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
import { onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  listSecondhandCategories, createSecondhandCategory, updateSecondhandCategory, deleteSecondhandCategory,
  listSecondhandConditions, createSecondhandCondition, updateSecondhandCondition, deleteSecondhandCondition,
  type AdminCatalogItem,
} from '@/v2/api/admin'
import { describeActionFailure, describeLoadFailure } from '@/v2/views/shared/errors'

const { t } = useI18n()

type Row = AdminCatalogItem & { _saving?: boolean }

const activeTab = ref<'categories' | 'conditions'>('categories')
const phase = ref<'loading' | 'ready' | 'error'>('loading')
const errorText = ref('')
const busy = ref(false)
const items = ref<Row[]>([])

const dialogVisible = ref(false)
const editing = ref<Row | null>(null)
const dialogError = ref('')
const form = ref({ code: '', name: '', sortOrder: 0, enabled: true })

function isCategories(): boolean {
  return activeTab.value === 'categories'
}

async function reload(): Promise<void> {
  phase.value = 'loading'
  errorText.value = ''
  try {
    const fetcher = isCategories() ? listSecondhandCategories : listSecondhandConditions
    const view = await fetcher()
    items.value = (view.items ?? []).map((row) => ({ ...row, _saving: false }))
    phase.value = 'ready'
  } catch (cause) {
    phase.value = 'error'
    errorText.value = describeLoadFailure(cause)
  }
}

function onTabChange(): void {
  void reload()
}

function openCreate(): void {
  editing.value = null
  form.value = { code: '', name: '', sortOrder: items.value.length, enabled: true }
  dialogError.value = ''
  dialogVisible.value = true
}

function openEdit(row: Row): void {
  editing.value = row
  form.value = { code: row.code, name: row.name, sortOrder: row.sortOrder, enabled: row.enabled }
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

onMounted(() => { void reload() })

defineExpose({ phase, items, activeTab, reload, openCreate, openEdit, submit, toggleEnabled, remove })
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
