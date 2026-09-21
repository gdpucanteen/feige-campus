<template>
  <div class="v2-pages">
    <el-card>
      <template #header>
        <div class="v2-pages__bar">
          <span class="v2-pages__title">页面模板发布（V2）</span>
          <el-select v-model="stateFilter" class="v2-pages__select">
            <el-option label="全部状态" value="" />
            <el-option label="草稿" value="DRAFT" />
            <el-option label="已发布" value="PUBLISHED" />
            <el-option label="已下线" value="OFFLINE" />
            <el-option label="已回滚" value="ROLLED_BACK" />
          </el-select>
          <el-button :disabled="list.busy.value" @click="list.reload()">刷新</el-button>
        </div>
      </template>

      <p v-if="list.localNote.value" class="v2-pages__note">{{ list.localNote.value }}</p>
      <p class="v2-pages__note">
        发布/回滚是异步生效：202 只代表发布单受理，实际状态由 page.releaseRequested 事件驱动，
        停在「受理中/渲染中」是正常中间态，不是失败。
      </p>

      <div v-if="list.phase.value === 'loading'" class="v2-pages__phase">加载中…</div>
      <div v-else-if="list.phase.value === 'error'" class="v2-pages__phase v2-pages__phase--error">
        <p>{{ list.errorText.value }}</p>
        <el-button @click="list.reload()">重试</el-button>
      </div>
      <el-empty v-else-if="list.phase.value === 'empty'" description="当前学校没有页面模板" />

      <template v-else>
        <el-table :data="list.rows.value" class="v2-pages__table">
          <el-table-column label="模板 ID" min-width="200">
            <template #default="{ row }">{{ asRow(row).id }}</template>
          </el-table-column>
          <el-table-column label="标识（key）" min-width="140">
            <template #default="{ row }">{{ maskedOrDash(asRow(row).key) }}</template>
          </el-table-column>
          <el-table-column label="名称" min-width="120">
            <template #default="{ row }">{{ maskedOrDash(asRow(row).name) }}</template>
          </el-table-column>
          <el-table-column label="当前修订" width="100">
            <template #default="{ row }">v{{ asRow(row).version }}</template>
          </el-table-column>
          <el-table-column label="状态" width="100">
            <template #default="{ row }">
              <el-tag :type="releaseStateTag(asRow(row).state)">{{ releaseStateText(asRow(row).state) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="发布时间" min-width="140">
            <template #default="{ row }">{{ formatRfc3339(asRow(row).publishedAt) || '未发布' }}</template>
          </el-table-column>
          <el-table-column label="操作" width="230" fixed="right">
            <template #default="{ row }">
              <el-button size="small" type="primary" :disabled="list.busy.value" @click="openAction(asRow(row), 'PUBLISH')">发布</el-button>
              <el-button size="small" type="warning" :disabled="list.busy.value" @click="openAction(asRow(row), 'ROLLBACK')">回滚</el-button>
              <el-tooltip content="页面下线走渲染 worker 回收，服务端没有同步用例入口（恒 503）">
                <el-button size="small" disabled>下线</el-button>
              </el-tooltip>
            </template>
          </el-table-column>
        </el-table>

        <div v-if="list.hasMore.value" class="v2-pages__more">
          <el-button :loading="list.loadingMore.value" @click="list.loadMore()">加载更多</el-button>
        </div>
      </template>
    </el-card>

    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="520px">
      <p class="v2-pages__dialog-fact">
        模板 {{ activeRow?.key }}（{{ activeRow?.id }}）· 当前 v{{ activeRow?.version }} ·
        乐观锁版本由列表行原样回填，不一致服务端返回 409
      </p>
      <el-form>
        <el-form-item :label="targetLabel">
          <el-input v-model="targetVersion" placeholder="修订号（整数）" />
        </el-form-item>
        <el-form-item label="说明（可选，≤500 字）">
          <el-input v-model="reason" type="textarea" :rows="2" maxlength="500" />
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button :disabled="list.busy.value" @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :disabled="list.busy.value" @click="confirm">提交发布单</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：页面模板发布与回滚（Admin 端）。
 *
 * 契约把 targetVersion/expectedVersion 都写成可选（注释只对 ROLLBACK 声明必填），
 * 但服务端 `releasePage` 两条都要求：缺 targetVersion → 400，缺 expectedVersion → 400。
 * 所以本页把两者都设为必填（比契约严、比服务端宽），并把行里的 `version` 当作
 * expectedVersion 原样回填；行缺 version 时 fail-closed 拦住操作，而不是发一次必然 400 的请求。
 * OFFLINE 显式 503（`page.offline` 无同步入口）⇒ 按钮禁用并给理由。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { listPages, releasePage } from '../../api/admin'
import { capabilityGap, capabilityNotice, pageActionKey } from '../shared/capability'
import { formatRfc3339, maskedOrDash, releaseReceiptStateText, releaseStateTag, releaseStateText } from '../shared/format'
import { describeActionFailure } from '../shared/errors'
import { useCursorList } from '../shared/useCursorList'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'

type Schemas = components['schemas']
type PageRow = Schemas['PageTemplate']
type PageAction = Schemas['PageReleaseRequest']['action']

const stateFilter = ref('')

/** 登记表是唯一开关：服务端补上这条筛选后删掉登记条目，本地筛选与口径说明会一起撤掉，不会留下"看起来在筛"的空壳。 */
const LOCAL_FILTER = capabilityGap('GET /api/v2/admin/pages#state') !== undefined

const list = useCursorList<PageRow, { state?: string }>({
  fetchPage: (query) => listPages(query),
  filter: () => ({ state: stateFilter.value || undefined }),
  local: LOCAL_FILTER ? (row, filter) => !filter.state || row.state === filter.state : undefined,
  localLabel: LOCAL_FILTER ? '本地筛选（服务端不按 state 过滤，只作用于已加载行）' : undefined,
})

/** state 现在真的进 SQL 了：换筛选必须重新打一次服务端，否则下拉框改的是一个没人读的本地响应式值——点了没反应，比假筛选更难发现。 */
watch(stateFilter, () => void list.reload())

function asRow(row: unknown): PageRow {
  return row as PageRow
}

const dialogVisible = ref(false)
const activeRow = ref<PageRow | null>(null)
const activeAction = ref<PageAction | null>(null)
const targetVersion = ref('')
const reason = ref('')

const dialogTitle = computed(() => (activeAction.value === 'ROLLBACK' ? '回滚页面版本（V2）' : '发布页面版本（V2）'))
const targetLabel = computed(() => (activeAction.value === 'ROLLBACK' ? '回滚到的修订号（必填）' : '要发布的修订号（必填）'))

function openAction(row: PageRow, action: PageAction): void {
  const blocked = capabilityNotice(pageActionKey(action))
  if (blocked) {
    ElMessage.warning(`该动作服务端未装配：${blocked}`)
    return
  }
  if (row.version === undefined) {
    // 没有乐观锁版本就无法构造合法请求：契约里 expectedVersion 可选，服务端却必填。
    ElMessage.warning('该行没有修订版本号（契约违约），已阻止操作，请刷新列表')
    return
  }
  activeRow.value = row
  activeAction.value = action
  targetVersion.value = action === 'ROLLBACK' ? '' : String(row.version)
  reason.value = ''
  dialogVisible.value = true
}

function prepare(): { ok: true; body: Schemas['PageReleaseRequest'] } | { ok: false; warning: string } {
  const row = activeRow.value
  const action = activeAction.value
  if (!row || !action) return { ok: false as const, warning: '未选中模板' }
  if (row.version === undefined) return { ok: false as const, warning: '该行没有修订版本号（契约违约），请刷新列表' }

  const raw = targetVersion.value.trim()
  if (!/^\d+$/.test(raw)) return { ok: false as const, warning: '目标修订号必须是整数字符串' }
  const target = Number(raw)
  if (target <= 0) return { ok: false as const, warning: '目标修订号必须为正整数' }
  if (action === 'PUBLISH' && target === row.version) {
    return { ok: false as const, warning: `v${target} 已经是当前修订号，无需重复发布` }
  }
  const text = reason.value.trim()
  if (text.length > 500) return { ok: false as const, warning: '说明最长 500 个字符' }

  return {
    ok: true as const,
    body: {
      pageId: row.id,
      action,
      targetVersion: target,
      expectedVersion: row.version,
      ...(text !== '' ? { reason: text } : {}),
    },
  }
}

async function confirm(): Promise<void> {
  if (list.phase.value === 'submitting') return
  const prepared = prepare()
  if (!prepared.ok) {
    ElMessage.warning(prepared.warning)
    return
  }
  const result = await list.runAction(() => releasePage(prepared.body))
  if (!result.ok) {
    ElMessage.error(describeActionFailure(result.cause))
    return
  }
  dialogVisible.value = false
  activeRow.value = null
  activeAction.value = null
  ElMessage.success(receiptText(result.value))
  await list.reload()
}

/** 发布单受理 ≠ 已生效：文案把两者分开，避免管理员把 202 读成"页面已经变了"。 */
function receiptText(receipt: Schemas['PageReleaseReceipt']): string {
  const at = formatRfc3339(receipt.publishedAt)
  return `发布单 ${receipt.id} 已受理，目标 v${receipt.revision}（${releaseReceiptStateText(receipt.state)}）${at ? ` · 生效时刻 ${at}` : ' · 生效时刻待事件回填'}`
}

defineExpose({
  LOCAL_FILTER,
  list,
  stateFilter,
  dialogVisible,
  activeRow,
  activeAction,
  targetVersion,
  reason,
  openAction,
  prepare,
  confirm,
  receiptText,
})

onMounted(() => {
  void list.reload()
})
</script>

<style scoped>
.v2-pages__bar {
  display: flex;
  align-items: center;
  gap: 12px;
}
.v2-pages__title {
  font-weight: 600;
}
.v2-pages__select {
  width: 140px;
}
.v2-pages__note {
  margin: 0 0 8px;
  color: #646a73;
  font-size: 12px;
}
.v2-pages__phase {
  padding: 48px 0;
  text-align: center;
  color: #646a73;
}
.v2-pages__phase--error {
  color: #d03050;
}
.v2-pages__more {
  display: flex;
  justify-content: center;
  padding-top: 12px;
}
.v2-pages__dialog-fact {
  margin: 0 0 12px;
  color: #646a73;
  font-size: 13px;
}
</style>
