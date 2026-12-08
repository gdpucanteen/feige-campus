/**
 * 敏感词库（V82）：发布链路的本地兜底过滤。
 *
 * 命中词的发布不自动发布也不静默丢弃——转人工审核，由人在审核台裁决。
 * 词按学校维护（本校词表只作用于本校发布），启停走版本 CAS。
 */
<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  addSensitiveWords, listSensitiveWords, removeSensitiveWord, setSensitiveWordState,
  type AdminSensitiveWordRecord,
} from '../../api/admin'
import { describeFailure } from '../shared/errors'

const { t } = useI18n()

const rows = ref<AdminSensitiveWordRecord[]>([])
const loading = ref(false)
const enabledFilter = ref<boolean | null>(null)
const addVisible = ref(false)
const addWordsText = ref('')
const addReason = ref('')
const adding = ref(false)
/** 行级启停/删除的统一在途锁：请求期间两颗行按钮都禁用，防双击重放（启停是版本 CAS，撞了就 409）。 */
const mutating = ref(false)

async function load(): Promise<void> {
  loading.value = true
  try {
    const query: { enabled?: boolean; limit?: number } = { limit: 200 }
    if (enabledFilter.value !== null) query.enabled = enabledFilter.value
    const data = await listSensitiveWords(query)
    rows.value = data.items
  } catch (cause) {
    ElMessage.error(describeFailure(cause))
  } finally {
    loading.value = false
  }
}

function onFilterChange(): void {
  void load()
}

async function submitAdd(): Promise<void> {
  const rawTokens = addWordsText.value
    .split(/[，,\n]/)
    .map((word) => word.trim())
  // 空 token（连续分隔符/首尾逗号）直接跳过，不计入长度不合规；单字/超长词单独计数并回告，不静默丢弃
  const invalidLength = rawTokens.filter((word) => word !== '' && (word.length < 2 || word.length > 64))
  let words = rawTokens.filter((word) => word.length >= 2 && word.length <= 64)
  // 契约单批上限 200：超出的部分本地截断并明说，而不是让整批请求被服务端 400 打回
  if (words.length > 200) {
    words = words.slice(0, 200)
    ElMessage.warning(t('admin.v2.sensitiveWords.batchCapped'))
  }
  const reason = addReason.value.trim()
  if (words.length === 0) {
    ElMessage.warning(invalidLength.length > 0
      ? t('admin.v2.sensitiveWords.warnAllInvalidLength')
      : t('admin.v2.sensitiveWords.warnEmpty'))
    return
  }
  if (reason.length < 2 || reason.length > 512) {
    ElMessage.warning(t('admin.v2.sensitiveWords.warnReason'))
    return
  }
  adding.value = true
  try {
    const result = await addSensitiveWords(words, reason)
    const skipped = result.duplicateWords.length
    let message = t('admin.v2.sensitiveWords.added', { count: result.items.length })
    if (skipped > 0) {
      message += t('admin.v2.sensitiveWords.skippedDuplicates', { count: skipped })
    }
    if (invalidLength.length > 0) {
      message += t('admin.v2.sensitiveWords.skippedInvalidLength', { count: invalidLength.length })
    }
    ElMessage.success(message)
    addVisible.value = false
    addWordsText.value = ''
    addReason.value = ''
    await load()
  } catch (cause) {
    ElMessage.error(describeFailure(cause))
  } finally {
    adding.value = false
  }
}

async function toggleEnabled(row: AdminSensitiveWordRecord): Promise<void> {
  const next = !row.enabled
  try {
    const { value: reason } = await ElMessageBox.prompt(
      t('admin.v2.sensitiveWords.togglePrompt', {
        verb: next ? t('admin.v2.sensitiveWords.toggleVerbOn') : t('admin.v2.sensitiveWords.toggleVerbOff'),
        word: row.word,
      }),
      t('admin.v2.sensitiveWords.reasonTitle'),
      { inputPattern: /^[\s\S]{2,512}$/, inputErrorMessage: t('admin.v2.sensitiveWords.reasonLengthError') },
    )
    mutating.value = true
    const saved = await setSensitiveWordState(row.id, next, row.revision, String(reason))
    row.enabled = saved.enabled
    row.revision = saved.revision
    ElMessage.success(next ? t('admin.v2.sensitiveWords.toggledOn') : t('admin.v2.sensitiveWords.toggledOff'))
  } catch (cause) {
    if (cause === 'cancel' || cause === 'close') return
    ElMessage.error(describeFailure(cause))
  } finally {
    mutating.value = false
  }
}

async function removeRow(row: AdminSensitiveWordRecord): Promise<void> {
  try {
    const { value: reason } = await ElMessageBox.prompt(
      t('admin.v2.sensitiveWords.removePrompt', { word: row.word }),
      t('admin.v2.sensitiveWords.removeTitle'),
      { inputPattern: /^[\s\S]{2,512}$/, inputErrorMessage: t('admin.v2.sensitiveWords.reasonLengthError') },
    )
    mutating.value = true
    await removeSensitiveWord(row.id, String(reason))
    ElMessage.success(t('admin.v2.sensitiveWords.removed'))
    await load()
  } catch (cause) {
    if (cause === 'cancel' || cause === 'close') return
    ElMessage.error(describeFailure(cause))
  } finally {
    mutating.value = false
  }
}

onMounted(() => { void load() })
</script>

<template>
  <div v-loading="loading" class="v2-sensitive">
    <el-alert type="info" :closable="false" class="v2-sensitive__intro"
      :title="t('admin.v2.sensitiveWords.introTitle')"
      :description="t('admin.v2.sensitiveWords.introDesc')" />
    <div class="v2-sensitive__bar">
      <el-select v-model="enabledFilter" :placeholder="t('admin.v2.sensitiveWords.filterAll')" clearable
        style="width: 140px" @change="onFilterChange">
        <el-option :label="t('admin.v2.sensitiveWords.statusEnabled')" :value="true" />
        <el-option :label="t('admin.v2.sensitiveWords.statusDisabled')" :value="false" />
      </el-select>
      <el-button type="primary" @click="addVisible = true">
        {{ t('admin.v2.sensitiveWords.addButton') }}
      </el-button>
      <span class="v2-sensitive__count">
        {{ t('admin.v2.sensitiveWords.count', { count: rows.length }) }}
      </span>
    </div>
    <el-table :data="rows" style="width: 100%">
      <el-table-column prop="word" :label="t('admin.v2.sensitiveWords.colWord')" min-width="200" />
      <el-table-column :label="t('admin.v2.sensitiveWords.colStatus')" width="100">
        <template #default="{ row }">
          <el-tag :type="row.enabled ? 'success' : 'info'">
            {{ row.enabled ? t('admin.v2.sensitiveWords.statusEnabled') : t('admin.v2.sensitiveWords.statusDisabled') }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="revision" :label="t('admin.v2.sensitiveWords.colRevision')" width="90" />
      <el-table-column fixed="right" :label="t('admin.v2.sensitiveWords.colAction')" width="160">
        <template #default="{ row }">
          <el-button link :type="row.enabled ? 'warning' : 'success'" :disabled="mutating"
            @click="toggleEnabled(row as AdminSensitiveWordRecord)">
            {{ row.enabled ? t('admin.v2.sensitiveWords.actionToggleOff') : t('admin.v2.sensitiveWords.actionToggleOn') }}
          </el-button>
          <el-button link type="danger" :disabled="mutating" @click="removeRow(row as AdminSensitiveWordRecord)">
            {{ t('admin.v2.sensitiveWords.actionDelete') }}
          </el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-dialog v-model="addVisible" :title="t('admin.v2.sensitiveWords.dialogTitle')" width="560px"
      :close-on-click-modal="false">
      <el-form label-width="96px">
        <el-form-item :label="t('admin.v2.sensitiveWords.labelWordList')" required>
          <el-input v-model="addWordsText" type="textarea" :rows="5" maxlength="8000"
            :placeholder="t('admin.v2.sensitiveWords.wordPlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.sensitiveWords.labelReason')" required>
          <el-input v-model="addReason" maxlength="512" show-word-limit
            :placeholder="t('admin.v2.sensitiveWords.reasonPlaceholder')" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="adding" @click="addVisible = false">
          {{ t('admin.v2.sensitiveWords.cancel') }}
        </el-button>
        <el-button type="primary" :loading="adding" @click="submitAdd">
          {{ t('admin.v2.sensitiveWords.confirmAdd') }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.v2-sensitive__intro { margin-bottom: 16px; }
.v2-sensitive__bar { display: flex; gap: 12px; align-items: center; margin-bottom: 12px; }
.v2-sensitive__count { color: var(--el-text-color-secondary); font-size: 13px; margin-left: auto; }
</style>
