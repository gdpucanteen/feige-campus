<template>
  <div class="v2-topic-admin">
    <el-card shadow="never" class="v2-topic-admin__card">
      <template #header>
        <div class="v2-topic-admin__head">
          <span>话题管理</span>
          <el-button size="small" @click="load">刷新</el-button>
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

      <el-table v-loading="loading" :data="items" size="small">
        <el-table-column prop="name" label="话题名" min-width="200" />
        <el-table-column prop="contentCount" label="内容数" width="110" />
        <el-table-column prop="id" label="ID" min-width="280" />
      </el-table>
      <div v-if="items.length === 0 && !loading" class="v2-topic-admin__empty">暂无话题</div>
    </el-card>
  </div>
</template>

<script setup lang="ts">
/**
 * 管理端话题管理（2026-10-06 话题管理）：列表（与 C 端广场同投影）+ 幂等创建。
 * created=false（同名 ACTIVE 已存在）如实提示"已存在"，不是错误。
 */
import { onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { createAdminTopic, listAdminTopics, type AdminTopicSummary } from '@/v2/api/admin'
import { describeActionFailure } from '../shared/errors'

const items = ref<AdminTopicSummary[]>([])
const name = ref('')
const loading = ref(false)
const creating = ref(false)

async function load(): Promise<void> {
  loading.value = true
  try {
    const first = await listAdminTopics({ limit: 100 })
    items.value = first.items
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    loading.value = false
  }
}

async function submit(): Promise<void> {
  const trimmed = name.value.trim()
  if (!trimmed || creating.value) return
  creating.value = true
  try {
    const result = await createAdminTopic(trimmed)
    ElMessage.success(result.created ? `已创建「${result.topic.name}」` : `「${result.topic.name}」已存在（幂等）`)
    name.value = ''
    await load()
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    creating.value = false
  }
}

onMounted(() => { void load() })

// 测试与上层透视图：列表数据、输入与刷新动作
defineExpose({ items, name, loading, load })
</script>

<style scoped>
.v2-topic-admin__card { max-width: 860px; }
.v2-topic-admin__head { display: flex; justify-content: space-between; align-items: center; }
.v2-topic-admin__form { margin-bottom: 8px; }
.v2-topic-admin__id { color: var(--el-text-color-secondary); font-size: 12px; word-break: break-all; }
.v2-topic-admin__empty { padding: 16px 0; text-align: center; color: var(--el-text-color-secondary); }
</style>
