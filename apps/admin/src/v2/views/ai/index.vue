<template>
  <section class="ai-workspace">
    <header class="ai-workspace__header">
      <h1>{{ t('admin.v2.ai.title') }}</h1>
      <div class="ai-workspace__header-actions">
        <el-button :icon="DataLine" :title="t('admin.v2.ai.usageOpen')" @click="openUsage">
          {{ t('admin.v2.ai.usageOpen') }}
        </el-button>
        <el-button :icon="Plus" :title="t('admin.v2.ai.newConversation')" :disabled="phase === 'streaming'" @click="newConversation">
          {{ t('admin.v2.ai.newConversation') }}
        </el-button>
      </div>
    </header>

    <div class="ai-workspace__thread" role="log" aria-live="polite">
      <el-empty v-if="messages.length === 0" :description="t('admin.v2.ai.empty')" />
      <div v-for="(message, index) in messages" :key="index" class="ai-workspace__message" :class="`ai-workspace__message--${message.role}`">
        <span class="ai-workspace__speaker">{{ t(`admin.v2.ai.${message.role}`) }}</span>
        <p>{{ message.text }}</p>
      </div>
    </div>

    <div v-if="phase === 'error'" class="ai-workspace__error" role="alert">{{ errorText }}</div>
    <div v-if="phase === 'stopped'" class="ai-workspace__status" role="status">{{ t('admin.v2.ai.stopped') }}</div>
    <div v-if="phase === 'streaming'" class="ai-workspace__status" role="status">{{ t('admin.v2.ai.streaming') }}</div>

    <div class="ai-workspace__composer">
      <el-input v-model="draft" type="textarea" :rows="3" :maxlength="8000" show-word-limit :placeholder="t('admin.v2.ai.placeholder')" :disabled="phase === 'streaming'" />
      <div class="ai-workspace__actions">
        <el-checkbox v-model="ragEnabled" :disabled="phase === 'streaming'">{{ t('admin.v2.ai.rag') }}</el-checkbox>
        <div class="ai-workspace__commands">
          <el-button v-if="pending && phase !== 'streaming' && phase !== 'done'" :icon="RefreshRight" :title="t('admin.v2.ai.retry')" @click="retry">
            {{ t('admin.v2.ai.retry') }}
          </el-button>
          <el-button v-if="phase === 'streaming'" :icon="VideoPause" :title="t('admin.v2.ai.stop')" @click="stop">
            {{ t('admin.v2.ai.stop') }}
          </el-button>
          <el-button v-else type="primary" :icon="Promotion" :disabled="!draft.trim() || !!pending" @click="send">
            {{ t('admin.v2.ai.send') }}
          </el-button>
        </div>
      </div>
    </div>

    <el-drawer v-model="usageVisible" :title="t('admin.v2.ai.usageTitle')" size="880px">
      <div class="ai-workspace__usage-bar">
        <span class="ai-workspace__usage-hint">{{ t('admin.v2.ai.usageHint') }}</span>
        <el-button :disabled="usageLoading" @click="reloadUsage">{{ t('admin.v2.common.refresh') }}</el-button>
      </div>
      <div v-if="usageLoading && usageRows.length === 0" class="ai-workspace__usage-phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="usageError && usageRows.length === 0" class="ai-workspace__usage-phase ai-workspace__usage-phase--error">
        <p>{{ usageError }}</p>
        <el-button @click="reloadUsage">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <template v-else>
        <el-table v-loading="usageLoading" :data="usageRows" size="small">
          <el-table-column :label="t('admin.v2.ai.usageColTime')" width="170">
            <template #default="{ row }">{{ formatRfc3339(row.occurredAt) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.ai.usageColScene')" width="130">
            <template #default="{ row }">{{ sceneText(row.scene) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.ai.usageColModel')" min-width="140">
            <template #default="{ row }">{{ row.model || '—' }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.ai.usageColInput')" width="90" align="right">
            <template #default="{ row }">{{ row.inputUnits ?? 0 }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.ai.usageColOutput')" width="90" align="right">
            <template #default="{ row }">{{ row.outputUnits ?? 0 }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.ai.usageColCharged')" width="100" align="right">
            <template #default="{ row }">{{ row.chargedUnits ?? 0 }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.ai.usageColRefunded')" width="100" align="right">
            <template #default="{ row }">{{ row.refundedUnits ?? 0 }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.ai.usageColStatus')" width="110">
            <template #default="{ row }">
              <el-tag size="small" :type="usageStatusTag(row.status)">{{ usageStatusText(row.status) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.ai.usageColConversation')" min-width="140">
            <template #default="{ row }"><code class="ai-workspace__usage-id">{{ row.conversationId }}</code></template>
          </el-table-column>
        </el-table>
        <el-empty v-if="usageRows.length === 0" :description="t('admin.v2.ai.usageEmpty')" />
        <div v-if="usageNextCursor" class="ai-workspace__usage-more">
          <el-button :disabled="usageLoading" @click="loadMoreUsage">{{ t('admin.v2.common.loadMore') }}</el-button>
        </div>
      </template>
    </el-drawer>
  </section>
</template>

<script setup lang="ts">
import { onMounted, onUnmounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { DataLine, Plus, Promotion, RefreshRight, VideoPause } from '@element-plus/icons-vue'
import { createAiConversation, listAiUsage, streamAiMessage, type AiSseEvent } from '../../api/admin'
import { apiClient, generateIdempotencyKey, IDEMPOTENCY_KEY_PATTERN, V2ApiError } from '../../api/client'
import { describeActionFailure } from '../shared/errors'
import { formatRfc3339, isUuidV7 } from '../shared/format'
import type { components } from '@api-schema'

type Message = { role: 'user' | 'assistant'; text: string }
type PendingTurn = { body: components['schemas']['AiMessageRequest']; idempotencyKey: string; lastEventId?: string }
type Phase = 'idle' | 'streaming' | 'done' | 'error' | 'stopped'
type StoredSession = { conversationId: string | null; messages: Message[]; pending: PendingTurn | null; creationKey: string | null; savedAt: number }

const { t } = useI18n()
const draft = ref('')
const ragEnabled = ref(true)
const conversationId = ref<string | null>(null)
const messages = ref<Message[]>([])
const pending = ref<PendingTurn | null>(null)
const creationKey = ref<string | null>(null)
const phase = ref<Phase>('idle')
const errorText = ref('')
let activeController: AbortController | null = null
let mounted = true
const storageKey = `v2-ai:${apiClient.cacheScope()}`

function uuidV7(): string {
  const bytes = crypto.getRandomValues(new Uint8Array(16))
  const timestamp = Date.now()
  for (let index = 0; index < 6; index += 1) bytes[index] = Math.floor(timestamp / 256 ** (5 - index)) & 255
  bytes[6] = (bytes[6] & 15) | 0x70
  bytes[8] = (bytes[8] & 63) | 0x80
  const hex = Array.from(bytes, (byte) => byte.toString(16).padStart(2, '0')).join('')
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`
}

function persist(): void {
  const snapshot: StoredSession = {
    conversationId: conversationId.value,
    messages: messages.value.slice(-30),
    pending: pending.value,
    creationKey: creationKey.value,
    savedAt: Date.now(),
  }
  try { sessionStorage.setItem(storageKey, JSON.stringify(snapshot)) } catch { /* private mode or quota exceeded */ }
}

function restore(): void {
  try {
    const raw = sessionStorage.getItem(storageKey)
    if (!raw) return
    const saved = JSON.parse(raw) as StoredSession
    if (!Number.isFinite(saved.savedAt) || Date.now() - saved.savedAt > 30 * 60_000 || saved.savedAt > Date.now()) {
      sessionStorage.removeItem(storageKey)
      return
    }
    if (saved.conversationId !== null && !isUuidV7(saved.conversationId)) return
    conversationId.value = saved.conversationId
    messages.value = Array.isArray(saved.messages)
      ? saved.messages.filter((item) => (item.role === 'user' || item.role === 'assistant') && typeof item.text === 'string').slice(-30)
      : []
    creationKey.value = typeof saved.creationKey === 'string' && IDEMPOTENCY_KEY_PATTERN.test(saved.creationKey) ? saved.creationKey : null
    if (conversationId.value && saved.pending && isUuidV7(saved.pending.body?.clientMessageId)
      && typeof saved.pending.body.content === 'string' && saved.pending.body.content.length <= 8000
      && IDEMPOTENCY_KEY_PATTERN.test(saved.pending.idempotencyKey)) {
      pending.value = saved.pending
      phase.value = 'stopped'
      void runTurn()
    }
  } catch {
    sessionStorage.removeItem(storageKey)
  }
}

function handleEvent(event: AiSseEvent): void {
  if (!mounted) return
  if (event.eventId && pending.value) pending.value.lastEventId = event.eventId
  if (event.type === 'ai.chunk') {
    const last = messages.value.at(-1)
    if (last?.role === 'assistant') last.text += event.text ?? ''
    else messages.value.push({ role: 'assistant', text: event.text ?? '' })
  } else if (event.type === 'ai.done') {
    phase.value = 'done'
  } else if (event.type === 'ai.error') {
    phase.value = 'error'
    errorText.value = errorLabel(event.error?.code, event.error?.httpStatus)
  }
  persist()
}

function errorLabel(code?: string, status?: number): string {
  if (code === 'CAPABILITY_NOT_CONFIGURED') return t('admin.v2.ai.capability')
  if (status === 401) return t('admin.v2.ai.auth')
  if (status === 403) return t('admin.v2.ai.access')
  if (status === 429) return t('admin.v2.ai.rate')
  return t('admin.v2.ai.failed')
}

async function runTurn(): Promise<void> {
  if (!conversationId.value || !pending.value || activeController) return
  const turn = pending.value
  const controller = new AbortController()
  activeController = controller
  phase.value = 'streaming'
  errorText.value = ''
  try {
    const result = await streamAiMessage(conversationId.value, turn.body, {
      idempotencyKey: turn.idempotencyKey,
      lastEventId: turn.lastEventId,
      signal: controller.signal,
      onEvent: handleEvent,
    })
    if (!mounted) return
    const terminal = result.events.at(-1)?.type
    if (terminal === 'ai.done' || terminal === 'ai.error') {
      pending.value = null
    } else {
      phase.value = 'error'
      errorText.value = t('admin.v2.ai.failed')
    }
  } catch (error) {
    if (!mounted) return
    if (controller.signal.aborted) phase.value = 'stopped'
    else {
      phase.value = 'error'
      errorText.value = error instanceof V2ApiError ? errorLabel(error.code, error.httpStatus) : t('admin.v2.ai.network')
    }
  } finally {
    if (activeController === controller) activeController = null
    if (mounted) persist()
  }
}

async function send(): Promise<void> {
  const text = draft.value.trim()
  if (!text || text.length > 8000 || activeController || pending.value || phase.value === 'streaming') return
  phase.value = 'streaming'
  errorText.value = ''
  if (!conversationId.value) {
    creationKey.value ??= generateIdempotencyKey()
    persist()
    try {
      const conversation = await createAiConversation({ scene: 'RAG_QA', contextTargetType: 'NONE' }, { idempotencyKey: creationKey.value })
      if (!mounted) return
      conversationId.value = conversation.id
      creationKey.value = null
    } catch (error) {
      if (!mounted) return
      phase.value = 'error'
      errorText.value = error instanceof V2ApiError ? errorLabel(error.code, error.httpStatus) : t('admin.v2.ai.network')
      persist()
      return
    }
  }
  const body: PendingTurn['body'] = { clientMessageId: uuidV7(), content: text, ragEnabled: ragEnabled.value }
  pending.value = { body, idempotencyKey: generateIdempotencyKey() }
  messages.value.push({ role: 'user', text })
  draft.value = ''
  persist()
  await runTurn()
}

function stop(): void { activeController?.abort() }
async function retry(): Promise<void> { if (pending.value) await runTurn() }
function newConversation(): void {
  if (phase.value === 'streaming') return
  conversationId.value = null
  creationKey.value = null
  pending.value = null
  messages.value = []
  draft.value = ''
  phase.value = 'idle'
  errorText.value = ''
  sessionStorage.removeItem(storageKey)
}

type AiUsageRow = components['schemas']['AiUsageRecord']

// ------------------------------------------------------------------ 用量记录（2026-11-07）
// GET /admin/ai/usage 此前只有客户端函数、没有任何页面入口：AI 计费（AI_TOKEN 账本）与回补
// 都写在这张事实表上，运营却看不到扣了多少、哪些失败已回补。抽屉只做只读展示，不改账。

const usageVisible = ref(false)
const usageLoading = ref(false)
const usageError = ref('')
const usageRows = ref<AiUsageRow[]>([])
const usageNextCursor = ref<string | null>(null)
let usageGeneration = 0

async function reloadUsage(): Promise<void> {
  const generation = ++usageGeneration
  usageLoading.value = true
  usageError.value = ''
  try {
    const page = await listAiUsage({ limit: 20 })
    if (generation !== usageGeneration) return
    usageRows.value = page.items
    usageNextCursor.value = page.nextCursor ?? null
  } catch (cause) {
    if (generation !== usageGeneration) return
    usageRows.value = []
    usageNextCursor.value = null
    usageError.value = describeActionFailure(cause) || t('admin.v2.ai.usageLoadFailed')
  } finally {
    if (generation === usageGeneration) usageLoading.value = false
  }
}

async function openUsage(): Promise<void> {
  usageVisible.value = true
  await reloadUsage()
}

async function loadMoreUsage(): Promise<void> {
  if (!usageNextCursor.value || usageLoading.value) return
  const generation = usageGeneration
  usageLoading.value = true
  try {
    const page = await listAiUsage({ limit: 20, cursor: usageNextCursor.value })
    if (generation !== usageGeneration) return
    usageRows.value = [...usageRows.value, ...page.items]
    usageNextCursor.value = page.nextCursor ?? null
  } catch (cause) {
    if (generation !== usageGeneration) return
    usageError.value = describeActionFailure(cause) || t('admin.v2.ai.usageLoadFailed')
    // 表里已有行时 usageError 区块不渲染（它只挂在空态分支上），失败会完全不可见——
    // 追加一页失败必须同时弹一条 toast，否则管理员以为后面没有更多了。
    ElMessage.error(usageError.value)
  } finally {
    if (generation === usageGeneration) usageLoading.value = false
  }
}

function sceneText(value: string | undefined): string {
  switch (value) {
    case 'SUMMARY':
      return t('admin.v2.ai.usageSceneSummary')
    case 'RAG_QA':
      return t('admin.v2.ai.usageSceneRagQa')
    case 'SEARCH_EXPAND':
      return t('admin.v2.ai.usageSceneSearchExpand')
    case 'MODERATION_ASSIST':
      return t('admin.v2.ai.usageSceneModerationAssist')
    default:
      return value ?? '—'
  }
}

function usageStatusText(value: string | undefined): string {
  switch (value) {
    case 'CHARGED':
      return t('admin.v2.ai.usageStatusCharged')
    case 'REFUNDED':
      return t('admin.v2.ai.usageStatusRefunded')
    case 'FAILED':
      return t('admin.v2.ai.usageStatusFailed')
    default:
      return value ?? '—'
  }
}

function usageStatusTag(value: string | undefined): 'success' | 'warning' | 'danger' | 'info' {
  if (value === 'REFUNDED') return 'success'
  if (value === 'FAILED') return 'danger'
  if (value === 'CHARGED') return 'warning'
  return 'info'
}

defineExpose({
  draft, ragEnabled, messages, pending, phase, errorText, send, stop, retry, newConversation,
  usageVisible, usageRows, usageNextCursor, usageLoading, usageError, openUsage, reloadUsage, loadMoreUsage,
})

onMounted(restore)
onUnmounted(() => { mounted = false; activeController?.abort() })
</script>

<style scoped>
.ai-workspace { display: flex; flex-direction: column; max-width: 920px; min-height: min(76vh, 840px); margin: 0 auto; color: var(--el-text-color-primary); }
.ai-workspace__header-actions { display: flex; gap: 8px; }
.ai-workspace__header, .ai-workspace__actions, .ai-workspace__commands { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.ai-workspace__header { border-bottom: 1px solid var(--el-border-color); padding: 6px 0 18px; }
.ai-workspace__header h1 { margin: 0; font-size: 20px; font-weight: 600; }
.ai-workspace__thread { flex: 1; overflow-y: auto; padding: 24px 0; min-height: 280px; }
.ai-workspace__message { padding: 14px 16px; border-left: 3px solid var(--feige-primary); margin-bottom: 12px; background: var(--el-fill-color-light); white-space: pre-wrap; overflow-wrap: anywhere; }
.ai-workspace__message--user { border-left-color: var(--feige-primary); }
.ai-workspace__speaker { font-size: 12px; font-weight: 600; color: var(--el-text-color-secondary); }
.ai-workspace__message p { margin: 6px 0 0; line-height: 1.6; }
.ai-workspace__error { padding: 12px 0; color: var(--el-color-danger); }
.ai-workspace__status { padding: 12px 0; color: var(--el-text-color-secondary); }
.ai-workspace__composer { border-top: 1px solid var(--el-border-color); padding-top: 16px; }
.ai-workspace__actions { margin-top: 12px; }
.ai-workspace__usage-bar { display: flex; align-items: center; justify-content: space-between; gap: 12px; margin-bottom: 12px; }
.ai-workspace__usage-hint { color: var(--el-text-color-secondary); font-size: 12px; }
.ai-workspace__usage-phase { padding: 32px 0; text-align: center; color: var(--el-text-color-secondary); }
.ai-workspace__usage-phase--error { color: var(--el-color-danger); }
.ai-workspace__usage-more { margin-top: 12px; text-align: center; }
.ai-workspace__usage-id { font-size: 12px; color: var(--el-text-color-secondary); }
@media (max-width: 600px) { .ai-workspace__header, .ai-workspace__actions { flex-wrap: wrap; } .ai-workspace__commands { margin-left: auto; } }
</style>
