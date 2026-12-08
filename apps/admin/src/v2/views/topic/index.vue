<template>
  <div class="v2-topic-admin">
    <el-card>
      <template #header>
        <div class="v2-topic-admin__head">
          <span class="v2-topic-admin__title">{{ t('admin.v2.topic.topicTitle') }}</span>
          <el-button :disabled="list.busy.value" @click="list.reload()">{{ t('admin.v2.common.refresh') }}</el-button>
        </div>
      </template>

      <p class="v2-topic-admin__note">{{ t('admin.v2.topic.manageNote') }}</p>

      <el-form :inline="true" class="v2-topic-admin__form" @submit.prevent>
        <el-form-item :label="t('admin.v2.topic.colName')">
          <el-input v-model="name" maxlength="64" show-word-limit :placeholder="t('admin.v2.topic.namePlaceholder')"
                    @keyup.enter="submit" />
        </el-form-item>
        <el-form-item>
          <el-button type="primary" :loading="creating" :disabled="!name.trim()" @click="submit">{{ t('admin.v2.topic.createTopic') }}</el-button>
        </el-form-item>
      </el-form>

      <div v-if="list.phase.value === 'loading' && list.loaded.value.length === 0" class="v2-topic-admin__empty">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="list.phase.value === 'error'" class="v2-topic-admin__empty v2-topic-admin__empty--error">
        <p>{{ list.errorText.value }}</p>
        <el-button @click="list.reload()">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <el-empty v-else-if="list.phase.value === 'empty'" :description="t('admin.v2.topic.empty')" />
      <template v-else>
        <el-table :data="list.rows.value">
          <el-table-column prop="name" :label="t('admin.v2.topic.colName')" min-width="180" />
          <el-table-column align="right" prop="contentCount" :label="t('admin.v2.topic.contentCount')" width="120" />
          <el-table-column prop="id" label="ID" min-width="260" />
          <el-table-column :label="t('admin.v2.common.colActions')" width="170" fixed="right">
            <template #default="{ row }">
              <el-button size="small" :disabled="list.busy.value" @click="openRename(asRow(row))">
                {{ t('admin.v2.topic.rename') }}
              </el-button>
              <el-button size="small" type="danger" plain :disabled="list.busy.value" @click="archive(asRow(row))">
                {{ t('admin.v2.topic.archive') }}
              </el-button>
            </template>
          </el-table-column>
        </el-table>
        <div v-if="list.hasMore.value" class="v2-topic-admin__more">
          <el-button :loading="list.loadingMore.value" @click="list.loadMore()">{{ t('admin.v2.common.loadMore') }}</el-button>
        </div>
      </template>
    </el-card>

    <!-- 改名对话框：409（同名 ACTIVE 已存在）由 describeActionFailure 原样透出 -->
    <el-dialog v-model="renameVisible" :close-on-click-modal="false" :title="t('admin.v2.topic.renameTitle')" width="480px">
      <el-form @submit.prevent>
        <el-form-item :label="t('admin.v2.topic.colName')" required>
          <el-input v-model="renameName" maxlength="64" show-word-limit @keyup.enter="confirmRename" />
        </el-form-item>
      </el-form>
      <p v-if="renameError" class="v2-topic-admin__error">{{ renameError }}</p>
      <template #footer>
        <el-button :disabled="renaming" @click="renameVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :loading="renaming" :disabled="!renameName.trim()" @click="confirmRename">
          {{ t('admin.v2.common.confirm') }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * 管理端话题管理（2026-10-06 创建；2026-10-24 补齐治理闭环）：列表 + 幂等创建 + 改名 + 停用。
 * created=false（同名 ACTIVE 已存在）如实提示"已存在"，不是错误。
 *
 * 停用是软删除（state=ARCHIVED）：C 端广场/详情/发布可选集立即不可见，理由必填随
 * TOPIC_ARCHIVE 审计落库——所以走 ElMessageBox.prompt 强制输入理由，不允许无理由停用。
 * 404（话题已停用/不存在）如实提示并刷新列表，不假装成功。
 *
 * 分页走 {@link useCursorList}（与 boards/announcements 同构）；卡片与表格规格与板块列表
 * 同一基准（此前 max-width 860px 让本页看起来像另一个系统）。
 */
import { onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { createAdminTopic, deleteAdminTopic, listAdminTopics, updateAdminTopic,
         type AdminTopicSummary } from '@/v2/api/admin'
import { describeActionFailure } from '../shared/errors'
import { useCursorList } from '../shared/useCursorList'

const { t } = useI18n()

const name = ref('')
const creating = ref(false)

const list = useCursorList<AdminTopicSummary, Record<string, never>>({
  fetchPage: (query) => listAdminTopics(query),
  filter: () => ({}),
})

/** el-table 插槽行收窄（Element Plus 不泛型化插槽）。 */
function asRow(row: unknown): AdminTopicSummary {
  return row as AdminTopicSummary
}

async function submit(): Promise<void> {
  const trimmed = name.value.trim()
  if (!trimmed || creating.value || list.phase.value === 'submitting') return
  creating.value = true
  try {
    const result = await list.runAction(() => createAdminTopic(trimmed))
    if (!result.ok) {
      ElMessage.error(describeActionFailure(result.cause))
      return
    }
    ElMessage.success(result.value.created
      ? t('admin.v2.topic.created', { name: result.value.topic.name })
      : t('admin.v2.topic.existed', { name: result.value.topic.name }))
    name.value = ''
    await list.reload()
  } finally {
    creating.value = false
  }
}

// ---------- 改名（2026-10-24） ----------

const renameVisible = ref(false)
const renaming = ref(false)
const renameTarget = ref<AdminTopicSummary | null>(null)
const renameName = ref('')
const renameError = ref('')

function openRename(row: AdminTopicSummary): void {
  renameTarget.value = row
  renameName.value = row.name
  renameError.value = ''
  renameVisible.value = true
}

async function confirmRename(): Promise<void> {
  const target = renameTarget.value
  const next = renameName.value.trim()
  if (!target || !next || renaming.value) return
  if (next === target.name) {
    // 改成现名是幂等空操作：直接收起，不发请求也不算一次"操作"。
    renameVisible.value = false
    return
  }
  renaming.value = true
  renameError.value = ''
  try {
    const result = await updateAdminTopic(target.id, next)
    renameVisible.value = false
    ElMessage.success(t('admin.v2.topic.renamed', { from: target.name, to: result.topic.name }))
    await list.reload()
  } catch (cause) {
    renameError.value = describeActionFailure(cause)
  } finally {
    renaming.value = false
  }
}

// ---------- 停用（软删除，理由必填进审计） ----------

async function archive(row: AdminTopicSummary): Promise<void> {
  if (list.busy.value) return
  let reason: string
  try {
    const answered = await ElMessageBox.prompt(
      t('admin.v2.topic.archivePrompt', { name: row.name }),
      t('admin.v2.topic.archiveTitle'),
      {
        confirmButtonText: t('admin.v2.topic.archive'),
        cancelButtonText: t('admin.v2.common.cancel'),
        inputPlaceholder: t('admin.v2.topic.archiveReasonPlaceholder'),
        inputValidator: (value: string) => {
          const reason = (value ?? '').trim()
          // 契约上限 512（对齐 sensitive-words 的理由输入）：只拦下限会让超长理由原样发出去、
          // 被服务端 400 打回；上限复用同一条提示文案，不另开键。
          if (reason.length < 2 || reason.length > 512) return t('admin.v2.topic.archiveReasonInvalid')
          return true
        },
        type: 'warning',
      },
    )
    reason = String(answered.value ?? '').trim()
  } catch {
    return // 用户取消
  }
  if (reason.length < 2) {
    ElMessage.warning(t('admin.v2.topic.archiveReasonInvalid'))
    return
  }
  try {
    const result = await deleteAdminTopic(row.id, reason)
    ElMessage.success(result.archived
      ? t('admin.v2.topic.archived', { name: result.topic.name })
      : t('admin.v2.topic.alreadyArchived', { name: result.topic.name }))
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    await list.reload()
  }
}

onMounted(() => { void list.reload() })

// 测试与上层透视图：列表状态机、输入、创建与治理动作
defineExpose({ list, name, creating, submit, renameVisible, renameTarget, renameName, openRename,
               confirmRename, archive })
</script>

<style scoped>
.v2-topic-admin__head { display: flex; justify-content: space-between; align-items: center; }
.v2-topic-admin__title { font-weight: 600; }
.v2-topic-admin__note {
  margin: 0 0 8px;
  color: var(--el-text-color-secondary);
  font-size: 12px;
}
.v2-topic-admin__form { margin-bottom: 8px; }
.v2-topic-admin__empty { padding: 16px 0; text-align: center; color: var(--el-text-color-secondary); }
.v2-topic-admin__empty--error { color: var(--el-color-danger); }
.v2-topic-admin__more { display: flex; justify-content: center; padding-top: 12px; }
.v2-topic-admin__error { margin: 4px 0 0; color: var(--el-color-danger); font-size: 13px; }
</style>
