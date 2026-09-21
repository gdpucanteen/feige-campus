<template>
  <div class="v2-announcements">
    <el-card>
      <template #header>
        <div class="v2-announcements__bar">
          <span class="v2-announcements__title">公告管理（V2）</span>
          <el-select v-model="stateFilter" class="v2-announcements__select">
            <el-option label="全部状态" value="" />
            <el-option label="草稿" value="DRAFT" />
            <el-option label="已发布" value="PUBLISHED" />
            <el-option label="已下线" value="OFFLINE" />
          </el-select>
          <el-button :disabled="list.busy.value" @click="list.reload()">刷新</el-button>
          <el-button type="primary" :disabled="list.busy.value" @click="openCreate">新建并发布</el-button>
        </div>
      </template>

      <p v-if="list.localNote.value" class="v2-announcements__note">{{ list.localNote.value }}</p>

      <div v-if="list.phase.value === 'loading'" class="v2-announcements__phase">加载中…</div>
      <div v-else-if="list.phase.value === 'error'" class="v2-announcements__phase v2-announcements__phase--error">
        <p>{{ list.errorText.value }}</p>
        <el-button @click="list.reload()">重试</el-button>
      </div>
      <el-empty v-else-if="list.phase.value === 'empty'" description="当前学校还没有公告" />

      <template v-else>
        <el-table :data="list.rows.value" class="v2-announcements__table">
          <el-table-column label="公告 ID" min-width="200">
            <template #default="{ row }">{{ asRow(row).id }}</template>
          </el-table-column>
          <el-table-column label="标题" min-width="180">
            <template #default="{ row }">{{ maskedOrDash(asRow(row).title) }}</template>
          </el-table-column>
          <el-table-column label="状态" width="100">
            <template #default="{ row }">
              <el-tag :type="releaseStateTag(asRow(row).state)">{{ releaseStateText(asRow(row).state) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="正文" min-width="120">
            <template #default="{ row }">
              <span v-if="asRow(row).body">已下发</span>
              <span v-else class="v2-announcements__absent">列表不下发正文</span>
            </template>
          </el-table-column>
          <el-table-column label="受众" width="100">
            <template #default="{ row }">
              <span v-if="asRow(row).audience">{{ asRow(row).audience }}</span>
              <span v-else class="v2-announcements__absent">未下发</span>
            </template>
          </el-table-column>
          <el-table-column label="发布时间" min-width="140">
            <template #default="{ row }">{{ formatRfc3339(asRow(row).publishedAt) }}</template>
          </el-table-column>
          <el-table-column label="下线时间" min-width="140">
            <template #default="{ row }">{{ formatRfc3339(asRow(row).offlineAt) || '未设定' }}</template>
          </el-table-column>
        </el-table>

        <div v-if="list.hasMore.value" class="v2-announcements__more">
          <el-button :loading="list.loadingMore.value" @click="list.loadMore()">加载更多</el-button>
        </div>
      </template>
    </el-card>

    <el-dialog v-model="dialogVisible" title="新建公告（V2）" width="560px">
      <el-alert
        class="v2-announcements__alert"
        type="info"
        :closable="false"
        :title="AUDIENCE_NOTICE"
      />
      <el-alert
        class="v2-announcements__alert"
        type="warning"
        :closable="false"
        :title="DEDUPE_NOTICE"
      />
      <el-form>
        <el-form-item label="标题（必填，≤120 字）">
          <el-input v-model="form.title" maxlength="120" show-word-limit />
        </el-form-item>
        <el-form-item label="正文（必填）">
          <el-input v-model="form.body" type="textarea" :rows="4" maxlength="4000" />
        </el-form-item>
        <el-form-item label="下线时刻（可选，RFC3339 带时区）">
          <el-input v-model="form.offlineAt" placeholder="例如 2026-10-01T16:00:00Z；留空表示不自动下线" />
        </el-form-item>
        <el-form-item label="立即发布">
          <el-switch v-model="form.publishImmediately" />
        </el-form-item>
      </el-form>
      <p class="v2-announcements__dialog-note">
        关掉「立即发布」只会落一条草稿事实；受众与板块定向当前没有投递落点，本页固定发送 ALL。
      </p>

      <template #footer>
        <el-button :disabled="list.busy.value" @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :disabled="list.busy.value" @click="confirm">{{ form.publishImmediately ? '发布' : '存为草稿' }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：公告管理（Admin 端）。
 *
 * 服务端事实（`V2AdminOperationController#publishAnnouncement`，出处登记在 shared/capability.ts）：
 *  - 只有 title / body / publishImmediately / offlineAt 参与裁决；`audience` 与 `boardId`
 *    没有任何投递落点，所以本页**不提供受众下拉**，按契约缺省发 `ALL`——
 *    给管理员一个"能选定向推送"的错觉，比少一个功能更糟。
 *  - 契约的 `version` 只在响应侧下发（乐观锁留给后续的编辑用例），列表行原样呈现。
 *  - 列表不返回正文（Admin 侧只按标题巡检），因此这里显示"列表不下发正文"而不是空白。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { createAnnouncement, listAnnouncements } from '../../api/admin'
import { capabilityGap, capabilityNotice } from '../shared/capability'
import { formatRfc3339, isRfc3339, maskedOrDash, releaseStateTag, releaseStateText } from '../shared/format'
import { describeActionFailure } from '../shared/errors'
import { useCursorList } from '../shared/useCursorList'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'

type Schemas = components['schemas']
type AnnouncementRow = Schemas['Announcement']

const AUDIENCE_NOTICE = capabilityNotice('POST /api/v2/admin/announcements#audience') ?? ''
const DEDUPE_NOTICE = capabilityNotice('POST /api/v2/admin/announcements#Idempotency-Key') ?? ''
/** 真进程复现：服务端忽略 Idempotency-Key，所以"重复点击会不会多一条"只能由本页自己回答。 */
const published = ref(0)

const stateFilter = ref('')

/** 登记表是唯一开关：服务端补上这条筛选后删掉登记条目，本地筛选与口径说明会一起撤掉，不会留下"看起来在筛"的空壳。 */
const LOCAL_FILTER = capabilityGap('GET /api/v2/admin/announcements#state') !== undefined

const list = useCursorList<AnnouncementRow, { state?: string }>({
  fetchPage: (query) => listAnnouncements(query),
  filter: () => ({ state: stateFilter.value || undefined }),
  local: LOCAL_FILTER ? (row, filter) => !filter.state || row.state === filter.state : undefined,
  localLabel: LOCAL_FILTER ? '本地筛选（服务端不按 state 过滤，只作用于已加载行）' : undefined,
})

/** state 现在真的进 SQL 了：换筛选必须重新打一次服务端，否则下拉框改的是一个没人读的本地响应式值——点了没反应，比假筛选更难发现。 */
watch(stateFilter, () => void list.reload())

function asRow(row: unknown): AnnouncementRow {
  return row as AnnouncementRow
}

const dialogVisible = ref(false)
const form = ref({ title: '', body: '', offlineAt: '', publishImmediately: true })

const createTitle = computed(() => (form.value.publishImmediately ? '发布' : '存为草稿'))

function openCreate(): void {
  form.value = { title: '', body: '', offlineAt: '', publishImmediately: true }
  dialogVisible.value = true
}

function prepare(): { ok: true; body: Schemas['AnnouncementCreateRequest'] } | { ok: false; warning: string } {
  const title = form.value.title.trim()
  const body = form.value.body.trim()
  if (title === '') return { ok: false as const, warning: '标题不能为空' }
  if (title.length > 120) return { ok: false as const, warning: '标题最长 120 个字符' }
  if (body === '') return { ok: false as const, warning: '正文不能为空' }

  const offlineAt = form.value.offlineAt.trim()
  if (offlineAt !== '' && !isRfc3339(offlineAt)) {
    return { ok: false as const, warning: '下线时刻必须是带时区偏移的 RFC3339，例如 2026-10-01T16:00:00Z' }
  }
  return {
    ok: true as const,
    body: {
      title,
      body,
      audience: 'ALL',
      publishImmediately: form.value.publishImmediately,
      ...(offlineAt !== '' ? { offlineAt } : {}),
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
  const result = await list.runAction(() => createAnnouncement(prepared.body))
  if (!result.ok) {
    ElMessage.error(describeActionFailure(result.cause))
    return
  }
  dialogVisible.value = false
  published.value += 1
  // 服务端不按 Idempotency-Key 去重（真进程复现：同键两次提交 = 列表两行），
  // 所以同一会话里第二次之后的提交必须把条数说出来，管理员才知道自己发了几条。
  const repeat = published.value > 1
    ? `；本页已提交 ${published.value} 条（服务端不合并重放，多一条就是一条事实）`
    : ''
  ElMessage.success(`公告已提交（${releaseStateText(result.value.state)}）：${createTitle.value === '发布' ? '发布事件走 Outbox，异步生效' : '草稿事实已落地'}${repeat}`)
  await list.reload()
}

defineExpose({
  LOCAL_FILTER,
  list,
  stateFilter,
  dialogVisible,
  published,
  form,
  AUDIENCE_NOTICE,
  DEDUPE_NOTICE,
  openCreate,
  prepare,
  confirm,
})

onMounted(() => {
  void list.reload()
})
</script>

<style scoped>
.v2-announcements__bar {
  display: flex;
  align-items: center;
  gap: 12px;
}
.v2-announcements__title {
  font-weight: 600;
}
.v2-announcements__select {
  width: 140px;
}
.v2-announcements__note {
  margin: 0 0 8px;
  color: #646a73;
  font-size: 12px;
}
.v2-announcements__phase {
  padding: 48px 0;
  text-align: center;
  color: #646a73;
}
.v2-announcements__phase--error {
  color: #d03050;
}
.v2-announcements__absent {
  color: #a8abb2;
  font-size: 12px;
}
.v2-announcements__more {
  display: flex;
  justify-content: center;
  padding-top: 12px;
}
.v2-announcements__alert {
  margin-bottom: 12px;
}
.v2-announcements__dialog-note {
  margin: 8px 0 0;
  color: #a8abb2;
  font-size: 12px;
}
</style>
