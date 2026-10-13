/**
 * 敏感词库（V82）：发布链路的本地兜底过滤。
 *
 * 命中词的发布不自动发布也不静默丢弃——转人工审核，由人在审核台裁决。
 * 词按学校维护（本校词表只作用于本校发布），启停走版本 CAS。
 */
<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  addSensitiveWords, listSensitiveWords, removeSensitiveWord, setSensitiveWordState,
  type AdminSensitiveWordRecord,
} from '../../api/admin'
import { V2ApiError } from '../../api/client'

const rows = ref<AdminSensitiveWordRecord[]>([])
const loading = ref(false)
const enabledFilter = ref<boolean | null>(null)
const addVisible = ref(false)
const addWordsText = ref('')
const addReason = ref('')
const adding = ref(false)

function describeFailure(cause: unknown): string {
  if (cause instanceof V2ApiError) {
    return [cause.message, cause.code].filter(Boolean).join('（') + (cause.code ? '）' : '')
  }
  return '操作失败，请稍后重试'
}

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
  const words = addWordsText.value
    .split(/[，,\n]/)
    .map((word) => word.trim())
    .filter((word) => word.length >= 2 && word.length <= 64)
  const reason = addReason.value.trim()
  if (words.length === 0) {
    ElMessage.warning('请输入至少一个敏感词（2-64 字，逗号或换行分隔）')
    return
  }
  if (reason.length < 2 || reason.length > 512) {
    ElMessage.warning('请填写理由（2-512 个字符），理由将进入审计')
    return
  }
  adding.value = true
  try {
    const result = await addSensitiveWords(words, reason)
    const skipped = result.duplicateWords.length
    ElMessage.success(`新增 ${result.items.length} 个敏感词` + (skipped > 0 ? `，跳过重复 ${skipped} 个` : ''))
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
      `${next ? '启用' : '停用'}敏感词「${row.word}」，请输入理由（审计必填）`,
      '理由', { inputPattern: /^[\s\S]{2,512}$/, inputErrorMessage: '理由 2-512 个字符' })
    const saved = await setSensitiveWordState(row.id, next, row.revision, String(reason))
    row.enabled = saved.enabled
    row.revision = saved.revision
    ElMessage.success(next ? '已启用' : '已停用')
  } catch (cause) {
    if (cause === 'cancel' || cause === 'close') return
    ElMessage.error(describeFailure(cause))
  }
}

async function removeRow(row: AdminSensitiveWordRecord): Promise<void> {
  try {
    const { value: reason } = await ElMessageBox.prompt(
      `删除敏感词「${row.word}」？删除后立即移出生效池。请输入理由（审计必填）`,
      '删除确认', { inputPattern: /^[\s\S]{2,512}$/, inputErrorMessage: '理由 2-512 个字符' })
    await removeSensitiveWord(row.id, String(reason))
    ElMessage.success('已删除')
    await load()
  } catch (cause) {
    if (cause === 'cancel' || cause === 'close') return
    ElMessage.error(describeFailure(cause))
  }
}

onMounted(() => { void load() })
</script>

<template>
  <div class="v2-sensitive" v-loading="loading">
    <el-alert type="info" :closable="false" class="v2-sensitive__intro"
      title="本地敏感词库（兜底过滤）"
      description="命中的发布不会自动公开，也不静默丢弃——一律转人工审核，由人在内容审核台裁决。词按学校维护，只作用于本校发布；微信机审可用时同样先过本地词表。" />
    <div class="v2-sensitive__bar">
      <el-select v-model="enabledFilter" placeholder="全部状态" clearable style="width: 140px"
        @change="onFilterChange">
        <el-option label="已启用" :value="true" />
        <el-option label="已停用" :value="false" />
      </el-select>
      <el-button type="primary" @click="addVisible = true">添加敏感词</el-button>
      <span class="v2-sensitive__count">共 {{ rows.length }} 个词</span>
    </div>
    <el-table :data="rows" style="width: 100%">
      <el-table-column prop="word" label="词" min-width="200" />
      <el-table-column label="状态" width="100">
        <template #default="{ row }">
          <el-tag :type="row.enabled ? 'success' : 'info'">{{ row.enabled ? '已启用' : '已停用' }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="revision" label="版本" width="90" />
      <el-table-column label="操作" width="160">
        <template #default="{ row }">
          <el-button link :type="row.enabled ? 'warning' : 'success'" @click="toggleEnabled(row)">
            {{ row.enabled ? '停用' : '启用' }}
          </el-button>
          <el-button link type="danger" @click="removeRow(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-dialog v-model="addVisible" title="添加敏感词" width="560px" :close-on-click-modal="false">
      <el-form label-width="90px">
        <el-form-item label="词列表" required>
          <el-input v-model="addWordsText" type="textarea" :rows="5" maxlength="8000"
            placeholder="每行一个词（2-64 字），或用逗号分隔" />
        </el-form-item>
        <el-form-item label="理由" required>
          <el-input v-model="addReason" maxlength="512" show-word-limit
            placeholder="2-512 个字符，整批一条审计" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="adding" @click="addVisible = false">取消</el-button>
        <el-button type="primary" :loading="adding" @click="submitAdd">添加</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.v2-sensitive__intro { margin-bottom: 16px; }
.v2-sensitive__bar { display: flex; gap: 12px; align-items: center; margin-bottom: 12px; }
.v2-sensitive__count { color: var(--el-text-color-secondary); font-size: 13px; margin-left: auto; }
</style>
