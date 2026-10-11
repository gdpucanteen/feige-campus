<template>
  <div class="v2-topic-admin">
    <el-card shadow="never" class="v2-topic-admin__card">
      <template #header>
        <div class="v2-topic-admin__head">
          <span>话题管理</span>
          <el-button size="small" :disabled="list.busy.value" @click="list.reload()">刷新</el-button>
        </div>
      </template>

      <el-form :inline="true" class="v2-topic-admin__form" @submit.prevent>
        <el-form-item label="话题名">
          <el-input v-model="name" maxlength="64" show-word-limit placeholder="1~64 字，创建后不可改名"
                    @keyup.enter="submit" />
        </el-form-item>
        <el-form-item>
          <el-button type="primary" :loading="creating" :disabled="!name.trim()" @click="submit">创建话题</el-button>
        </el-form-item>
      </el-form>

      <div v-if="list.phase.value === 'loading'" class="v2-topic-admin__empty">加载中…</div>
      <div v-else-if="list.phase.value === 'error'" class="v2-topic-admin__empty v2-topic-admin__empty--error">
        <p>{{ list.errorText.value }}</p>
        <el-button size="small" @click="list.reload()">重试</el-button>
      </div>
      <div v-else-if="list.phase.value === 'empty'" class="v2-topic-admin__empty">暂无话题</div>
      <template v-else>
        <el-table :data="list.rows.value" size="small">
          <el-table-column prop="name" label="话题名" min-width="200" />
          <el-table-column prop="contentCount" label="内容数" width="110" />
          <el-table-column prop="id" label="ID" min-width="280" />
        </el-table>
        <div v-if="list.hasMore.value" class="v2-topic-admin__more">
          <el-button size="small" :loading="list.loadingMore.value" @click="list.loadMore()">加载更多</el-button>
        </div>
      </template>
    </el-card>
  </div>
</template>

<script setup lang="ts">
/**
 * 管理端话题管理（2026-10-06 话题管理）：列表（与 C 端广场同投影）+ 幂等创建。
 * created=false（同名 ACTIVE 已存在）如实提示"已存在"，不是错误。
 *
 * 分页自 2026-10-12 改走 {@link useCursorList}（与 boards/announcements 视图同构）：
 * 后端 {@code adminListTopics} 本就支持游标分页（V2AdminTopicController#list：cursor + limit →
 * nextCursor/hasMore）。此前本页写死 {@code limit: 100} 且无游标、无"加载更多"，导致第 100 条
 * 之后的话题在治理台不可达（论坛审查 2026-10-12 P2-9）。
 */
import { onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { createAdminTopic, listAdminTopics, type AdminTopicSummary } from '@/v2/api/admin'
import { describeActionFailure } from '../shared/errors'
import { useCursorList } from '../shared/useCursorList'

const name = ref('')
const creating = ref(false)

const list = useCursorList<AdminTopicSummary, Record<string, never>>({
  fetchPage: (query) => listAdminTopics(query),
  filter: () => ({}),
})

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
      ? `已创建「${result.value.topic.name}」`
      : `「${result.value.topic.name}」已存在（幂等）`)
    name.value = ''
    await list.reload()
  } finally {
    creating.value = false
  }
}

onMounted(() => { void list.reload() })

// 测试与上层透视图：列表状态机、输入与创建动作
defineExpose({ list, name, creating, submit })
</script>

<style scoped>
.v2-topic-admin__card { max-width: 860px; }
.v2-topic-admin__head { display: flex; justify-content: space-between; align-items: center; }
.v2-topic-admin__form { margin-bottom: 8px; }
.v2-topic-admin__id { color: var(--el-text-color-secondary); font-size: 12px; word-break: break-all; }
.v2-topic-admin__empty { padding: 16px 0; text-align: center; color: var(--el-text-color-secondary); }
.v2-topic-admin__empty--error { color: var(--el-color-danger); }
.v2-topic-admin__more { display: flex; justify-content: center; padding-top: 12px; }
</style>
