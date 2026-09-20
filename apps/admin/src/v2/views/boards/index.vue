<template>
  <div class="v2-boards">
    <el-card>
      <template #header>
        <div class="v2-boards__bar">
          <span class="v2-boards__title">板块（V2）</span>
          <el-input v-model="nameFilter" class="v2-boards__name" placeholder="板块名本地过滤" clearable />
          <el-button :disabled="list.busy.value" @click="list.reload()">刷新</el-button>
          <el-tooltip :content="CREATE_NOTICE">
            <el-button type="primary" disabled>新建板块</el-button>
          </el-tooltip>
        </div>
      </template>

      <p class="v2-boards__note">{{ CREATE_NOTICE }}</p>
      <p v-if="list.localNote.value" class="v2-boards__note">{{ list.localNote.value }}</p>

      <div v-if="list.phase.value === 'loading'" class="v2-boards__phase">加载中…</div>
      <div v-else-if="list.phase.value === 'error'" class="v2-boards__phase v2-boards__phase--error">
        <p>{{ list.errorText.value }}</p>
        <!-- 真进程复现：这条列表路由在任何已提交 schema 上都必然 500，重试不会改变结果 -->
        <p v-if="LIST_NOTICE" class="v2-boards__note">{{ LIST_NOTICE }}</p>
        <el-button @click="list.reload()">重试</el-button>
      </div>
      <el-empty v-else-if="list.phase.value === 'empty'" description="当前学校还没有板块" />

      <template v-else>
        <el-table :data="list.rows.value" class="v2-boards__table">
          <el-table-column label="板块 ID" min-width="200">
            <template #default="{ row }">{{ asRow(row).id }}</template>
          </el-table-column>
          <el-table-column label="名称" min-width="140">
            <template #default="{ row }">{{ maskedOrDash(asRow(row).name) }}</template>
          </el-table-column>
          <el-table-column label="排序" width="90">
            <template #default="{ row }">{{ asRow(row).sortIndex }}</template>
          </el-table-column>
          <el-table-column label="状态" width="100">
            <template #default="{ row }">
              <el-tag :type="releaseStateTag(asRow(row).state)">{{ releaseStateText(asRow(row).state) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="学校（租户）" min-width="100">
            <template #default="{ row }">{{ asRow(row).tenantId ?? '—' }}</template>
          </el-table-column>
          <el-table-column label="需认证 / 标识 / 说明" min-width="160">
            <template #default="{ row }">
              <!-- 服务端行视图只有 id/tenantId/name/state/sortIndex：这三项没有事实源，如实显示未下发 -->
              {{ optional(asRow(row).requiresVerification) }} · {{ optional(asRow(row).slug) }} · {{ optional(asRow(row).description) }}
            </template>
          </el-table-column>
        </el-table>

        <div v-if="list.hasMore.value" class="v2-boards__more">
          <el-button :loading="list.loadingMore.value" @click="list.loadMore()">加载更多</el-button>
        </div>
      </template>
    </el-card>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：板块列表（Admin 端）。
 *
 * 只读一页是有意的：`POST /api/v2/admin/boards` 恒返回 503 CAPABILITY_NOT_CONFIGURED
 * （BoardApplicationService 未落地，出处登记在 shared/capability.ts），
 * 建了表单就等于挂一个必然失败的按钮。契约里的 slug/description/requiresVerification
 * 在管理端行视图里没有对应列，页面显示「未下发」而不是补默认值。
 *
 * 真进程冒烟（2026-09-20）补一条：`GET /api/v2/admin/boards` 自己也是必然 500
 * （投影引用 board.created_at，schema 里没有这一列），所以本页在修好之前只会停在错误态。
 */
import { onMounted, ref } from 'vue'
import { listBoards } from '../../api/admin'
import { capabilityNotice } from '../shared/capability'
import { maskedOrDash, releaseStateTag, releaseStateText } from '../shared/format'
import { useCursorList } from '../shared/useCursorList'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'

type Schemas = components['schemas']
type BoardRow = Schemas['Board']

const CREATE_NOTICE = capabilityNotice('POST /api/v2/admin/boards') ?? ''
const LIST_NOTICE = capabilityNotice('GET /api/v2/admin/boards') ?? ''

const nameFilter = ref('')

const list = useCursorList<BoardRow, Record<string, never>>({
  fetchPage: (query) => listBoards(query),
  filter: () => ({}),
  local: (row) => (row.name ?? '').toLowerCase().includes(nameFilter.value.trim().toLowerCase()),
  localLabel: '本地筛选（名称过滤只作用于已加载行）',
})

function asRow(row: unknown): BoardRow {
  return row as BoardRow
}

function optional(value: unknown): string {
  return value === undefined || value === null || value === '' ? '未下发' : String(value)
}

defineExpose({ list, nameFilter, optional, CREATE_NOTICE, LIST_NOTICE })

onMounted(() => {
  void list.reload()
})
</script>

<style scoped>
.v2-boards__bar {
  display: flex;
  align-items: center;
  gap: 12px;
}
.v2-boards__title {
  font-weight: 600;
}
.v2-boards__name {
  width: 220px;
}
.v2-boards__note {
  margin: 0 0 8px;
  color: #646a73;
  font-size: 12px;
}
.v2-boards__phase {
  padding: 48px 0;
  text-align: center;
  color: #646a73;
}
.v2-boards__phase--error {
  color: #d03050;
}
.v2-boards__more {
  display: flex;
  justify-content: center;
  padding-top: 12px;
}
</style>
