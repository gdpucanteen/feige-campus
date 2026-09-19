<template>
  <div class="v2-content-review">
    <el-card>
      <template #header>
        <div class="v2-content-review__bar">
          <span class="v2-content-review__title">内容审核（V2）</span>
          <el-select v-model="stateFilter" class="v2-content-review__select" @change="reload">
            <el-option label="待审核" value="PENDING_REVIEW" />
            <el-option label="已发布" value="PUBLISHED" />
            <el-option label="已折叠" value="FOLDED" />
            <el-option label="已移除" value="REMOVED" />
          </el-select>
          <el-button :disabled="phase === 'loading' || phase === 'submitting'" @click="reload">刷新</el-button>
        </div>
      </template>

      <div v-if="phase === 'loading'" class="v2-content-review__phase">加载中…</div>
      <div v-else-if="phase === 'error'" class="v2-content-review__phase v2-content-review__phase--error">
        <p>{{ errorText }}</p>
        <el-button @click="reload">重试</el-button>
      </div>
      <el-empty v-else-if="phase === 'empty'" description="当前过滤条件下没有内容" />

      <template v-else>
        <el-table :data="rows" class="v2-content-review__table">
          <el-table-column prop="contentId" label="内容 ID" min-width="220" />
          <el-table-column label="类型" width="90">
            <template #default="{ row }">{{ row.kind }}</template>
          </el-table-column>
          <el-table-column label="状态" width="100">
            <template #default="{ row }">
              <el-tag :type="contentStateTag(row.state)">{{ contentStateText(row.state) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="标题" min-width="160">
            <template #default="{ row }">{{ row.title ?? '（无标题）' }}</template>
          </el-table-column>
          <el-table-column label="作者" min-width="120">
            <template #default="{ row }">{{ row.author?.handle ?? '匿名' }}</template>
          </el-table-column>
          <el-table-column label="学校（租户）" min-width="140">
            <!-- 跨校可见性由服务端 viewScope 决定，本页不下发任何租户入参，只呈现响应里的 tenantId/tenantName -->
            <template #default="{ row }">{{ row.tenantName ?? row.tenantId }}</template>
          </el-table-column>
          <el-table-column label="被举报" width="80">
            <template #default="{ row }">{{ row.reportedCount ?? 0 }}</template>
          </el-table-column>
          <el-table-column label="提交时间" min-width="140">
            <template #default="{ row }">{{ formatRfc3339(row.submittedAt) }}</template>
          </el-table-column>
          <el-table-column label="操作" width="230" fixed="right">
            <template #default="{ row }">
              <el-button size="small" type="success" :disabled="phase === 'submitting'" @click="applyAction(asRow(row), 'APPROVE')">通过</el-button>
              <el-button size="small" type="warning" :disabled="phase === 'submitting'" @click="applyAction(asRow(row), 'REJECT')">拒绝</el-button>
              <el-button size="small" type="danger" :disabled="phase === 'submitting'" @click="applyAction(asRow(row), 'DELETE')">删除</el-button>
            </template>
          </el-table-column>
        </el-table>

        <div v-if="hasMore" class="v2-content-review__more">
          <el-button :disabled="phase === 'submitting'" :loading="phase === 'submitting'" @click="loadMore">加载更多</el-button>
        </div>
      </template>
    </el-card>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：内容审核列表（Admin 端）。
 * 租户上下文取会话（access token），绝不提交/查询任何 schoolId——客户端会直接拒绝；
 * 跨校数据只以服务端响应里的 tenantId/tenantName 呈现。
 * 治理动作全部走 POST /api/v2/admin/contents（幂等键由客户端生成并在失败重试中复用）。
 */
import { onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { listAdminContents, moderateContent } from '../../api/admin'
import type { AdminContentRecord } from '../../api/admin'
import { contentStateTag, contentStateText, formatRfc3339 } from '../shared/format'

type Phase = 'loading' | 'empty' | 'error' | 'success' | 'submitting'

const phase = ref<Phase>('loading')
const errorText = ref('')
const rows = ref<AdminContentRecord[]>([])
/**
 * el-table 的插槽作用域把行标成 `DefaultRow`（Element Plus 不泛型化插槽），
 * 而本表的数据源恒为 `AdminContentRecord[]`。在这一处收窄，比在每个按钮里各写一次
 * `as` 更省，也保住 `applyAction` 的真实签名（缺字段直接编译不过）。
 */
function asRow(row: unknown): AdminContentRecord {
  return row as AdminContentRecord
}
const hasMore = ref(false)
const nextCursor = ref<string | null>(null)
const stateFilter = ref('PENDING_REVIEW')

async function reload(): Promise<void> {
  phase.value = 'loading'
  errorText.value = ''
  nextCursor.value = null
  try {
    const page = await listAdminContents({ state: stateFilter.value, limit: 20 })
    rows.value = page.items
    nextCursor.value = page.nextCursor
    hasMore.value = page.hasMore && page.nextCursor !== null
    phase.value = page.items.length === 0 ? 'empty' : 'success'
  } catch (cause) {
    errorText.value = cause instanceof Error ? cause.message : '加载失败，请稍后重试'
    phase.value = 'error'
  }
}

async function loadMore(): Promise<void> {
  if (!nextCursor.value || phase.value === 'submitting') return
  phase.value = 'submitting'
  try {
    const page = await listAdminContents({ state: stateFilter.value, limit: 20, cursor: nextCursor.value })
    rows.value = [...rows.value, ...page.items]
    nextCursor.value = page.nextCursor
    hasMore.value = page.hasMore && page.nextCursor !== null
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : '加载更多失败')
  } finally {
    phase.value = 'success'
  }
}

/**
 * 治理动作：reason 必填（进审计日志）；notifyAuthor 默认 true。
 * 409 ADMIN_ACTION_REQUIRES_APPROVAL（高危动作缺审批单）单独提示，不做静默重试。
 */
async function applyAction(row: AdminContentRecord, action: 'APPROVE' | 'REJECT' | 'DELETE'): Promise<void> {
  try {
    const { value } = await ElMessageBox.prompt(`对内容 ${row.contentId} 执行「${action}」的审核说明（进审计日志）`, '审核确认', {
      inputPlaceholder: '必填审核说明',
      inputValidator: (input: string) => (input.trim().length > 0 ? true : '审核说明不能为空'),
    })
    phase.value = 'submitting'
    const receipt = await moderateContent({
      contentId: row.contentId,
      action,
      reason: value.trim(),
      notifyAuthor: true,
    })
    if (receipt.state === 'PENDING_APPROVAL') {
      ElMessage.warning('动作已登记，等待二次审批（ADMIN_ACTION_REQUIRES_APPROVAL 流程）')
    } else {
      ElMessage.success(`已执行：${receipt.action}（${receipt.state}）`)
    }
    await reload()
  } catch (cause) {
    // ElMessageBox 取消抛 'cancel' 字符串，不算失败
    if (cause === 'cancel' || cause === 'close') return
    phase.value = rows.value.length > 0 ? 'success' : 'empty'
    ElMessage.error(cause instanceof Error ? cause.message : '操作失败，请稍后重试')
  }
}

defineExpose({
  phase,
  errorText,
  rows,
  hasMore,
  stateFilter,
  reload,
  loadMore,
  applyAction,
})

onMounted(() => {
  void reload()
})
</script>

<style scoped>
.v2-content-review__bar {
  display: flex;
  align-items: center;
  gap: 12px;
}
.v2-content-review__title {
  font-weight: 600;
}
.v2-content-review__select {
  width: 140px;
}
.v2-content-review__phase {
  padding: 48px 0;
  text-align: center;
  color: #646a73;
}
.v2-content-review__phase--error {
  color: #d03050;
}
.v2-content-review__more {
  display: flex;
  justify-content: center;
  padding-top: 12px;
}
</style>
