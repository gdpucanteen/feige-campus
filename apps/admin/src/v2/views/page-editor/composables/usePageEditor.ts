import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import type { BlockData, BlockType, PageSchema } from '@feige/page-renderer-schema'
import { appendPageDraft, createPageDraft, getPageDraft } from '../../../api/admin'
import {
  cloneDocument,
  createBlock,
  createInitialDocument,
  createInitialPage,
  isValidDocument,
  normalizeDocument,
  snapshotKey,
  type DraftStatus,
  type EditorDevice,
  type EditorDocument,
  type EditorScope,
  type EditorSnapshot,
  type GlobalDesignTokens,
} from '../types'

const CHANNEL_NAME = 'feige-admin-page-editor'
const MAX_HISTORY = 50
const MAX_SNAPSHOTS = 30

type EditorChannelMessage = {
  document?: unknown
  origin?: string
}

function makeId(prefix: string): string {
  return `${prefix}-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`
}

function normalizePageKey(value: string): string {
  return value.trim().toLowerCase().replace(/[^a-z0-9-_]/g, '-').replace(/^-+|-+$/g, '').slice(0, 48)
}

function newPage(key: string, title = key): PageSchema {
  return {
    ...createInitialPage(),
    settings: {
      navTitle: title,
      bgColor: '#f5f6fa',
      accentColor: '#4f46e5',
    },
    blocks: [],
  }
}

type PageEditorOptions = { pageId?: string; slug?: string; name?: string }

export function usePageEditor(initial?: unknown, options: PageEditorOptions = {}) {
  const document = ref<EditorDocument>(normalizeDocument(initial ?? createInitialDocument()))
  const pageKey = ref('home')
  const selectedId = ref<string | null>(null)
  const scope = ref<EditorScope>('page')
  const device = ref<EditorDevice>('mobile')
  const status = ref<DraftStatus>('clean')
  const lastSavedAt = ref<string | null>(null)
  const error = ref<string | null>(null)
  const snapshots = ref<EditorSnapshot[]>([])
  const history = ref<EditorDocument[]>([])
  const future = ref<EditorDocument[]>([])
  const channel = ref<BroadcastChannel | null>(null)
  let autosaveTimer: ReturnType<typeof setTimeout> | undefined
  let saveTimer: ReturnType<typeof setTimeout> | undefined
  const serverPageId = ref<string | null>(options.pageId ?? null)
  const serverVersion = ref<number | null>(null)
  const serverRevision = ref<number | null>(null)
  const saveInFlight = ref(false)

  const page = computed<PageSchema>(() => document.value.pages[pageKey.value] ?? Object.values(document.value.pages)[0] ?? createInitialPage())
  const blocks = computed(() => page.value.blocks)
  const selectedBlock = computed(() => blocks.value.find((block) => block.id === selectedId.value) ?? null)
  const isDirty = computed(() => ['dirty', 'saving', 'conflict'].includes(status.value))
  const canUndo = computed(() => history.value.length > 0)
  const canRedo = computed(() => future.value.length > 0)

  function broadcast(nextDocument = document.value, origin = 'local'): void {
    channel.value?.postMessage({
      document: cloneDocument(nextDocument),
      origin,
    } satisfies EditorChannelMessage)
  }

  function scheduleAutosave(): void {
    if (autosaveTimer) clearTimeout(autosaveTimer)
    autosaveTimer = setTimeout(() => { void saveDraft() }, 800)
  }

  function commit(mutator: (next: EditorDocument) => void): void {
    const before = cloneDocument(document.value)
    const next = cloneDocument(document.value)
    mutator(next)
    if (JSON.stringify(before) === JSON.stringify(next)) return

    history.value.push(before)
    if (history.value.length > MAX_HISTORY) history.value.shift()
    future.value = []
    document.value = normalizeDocument(next)
    status.value = 'dirty'
    error.value = null
    scheduleAutosave()
    broadcast(document.value)
  }

  function selectBlock(id: string | null): void {
    selectedId.value = id
    scope.value = id ? 'block' : 'page'
  }

  function setScope(next: EditorScope): void {
    scope.value = next
    if (next !== 'block') selectedId.value = null
  }

  function updateGlobal<K extends keyof GlobalDesignTokens>(key: K, value: GlobalDesignTokens[K]): void {
    commit((next) => {
      next.global[key] = value
    })
  }

  function updatePageSetting(key: string, value: unknown): void {
    commit((next) => {
      const target = next.pages[pageKey.value]
      if (target) target.settings = { ...(target.settings ?? {}), [key]: value }
    })
  }

  function updateBlockProp(key: string, value: unknown): void {
    if (!selectedId.value) return
    commit((next) => {
      const target = next.pages[pageKey.value]?.blocks.find((block) => block.id === selectedId.value)
      if (target) target.props[key] = value
    })
  }

  function addBlock(type: BlockType, index = blocks.value.length): void {
    const block = createBlock(type)
    commit((next) => {
      const list = next.pages[pageKey.value]?.blocks
      if (list) list.splice(Math.max(0, Math.min(index, list.length)), 0, block)
    })
    selectBlock(block.id)
  }

  function removeBlock(id = selectedId.value): void {
    if (!id) return
    commit((next) => {
      const target = next.pages[pageKey.value]
      if (target) target.blocks = target.blocks.filter((block) => block.id !== id)
    })
    if (selectedId.value === id) selectBlock(null)
  }

  function duplicateBlock(id = selectedId.value): void {
    const target = blocks.value.find((block) => block.id === id)
    if (!target) return
    const copy = JSON.parse(JSON.stringify(target)) as BlockData
    copy.id = makeId(`${target.type}-copy`)
    const index = blocks.value.findIndex((block) => block.id === id)
    commit((next) => {
      next.pages[pageKey.value]?.blocks.splice(index + 1, 0, copy)
    })
    selectBlock(copy.id)
  }

  function moveBlock(id: string, direction: -1 | 1): void {
    const index = blocks.value.findIndex((block) => block.id === id)
    const nextIndex = index + direction
    if (index < 0 || nextIndex < 0 || nextIndex >= blocks.value.length) return
    commit((next) => {
      const list = next.pages[pageKey.value]?.blocks
      if (list) [list[index], list[nextIndex]] = [list[nextIndex], list[index]]
    })
  }

  function undo(): void {
    const previous = history.value.pop()
    if (!previous) return
    future.value.push(cloneDocument(document.value))
    document.value = previous
    if (!document.value.pages[pageKey.value]) pageKey.value = Object.keys(document.value.pages)[0] ?? 'home'
    selectedId.value = null
    status.value = 'dirty'
    scheduleAutosave()
    broadcast(document.value, 'undo')
  }

  function redo(): void {
    const next = future.value.pop()
    if (!next) return
    history.value.push(cloneDocument(document.value))
    document.value = next
    if (!document.value.pages[pageKey.value]) pageKey.value = Object.keys(document.value.pages)[0] ?? 'home'
    selectedId.value = null
    status.value = 'dirty'
    scheduleAutosave()
    broadcast(document.value, 'redo')
  }

  function saveLocal(): void {
    if (!isValidDocument(document.value) || typeof window === 'undefined') {
      status.value = 'conflict'
      error.value = '草稿数据异常，已停止保存，请用快照恢复后再编辑'
      return
    }
    window.localStorage.setItem(snapshotKey('document'), JSON.stringify(document.value))
    lastSavedAt.value = new Date().toISOString()
    status.value = 'local-only'
  }

  async function saveDraft(): Promise<void> {
    if (saveInFlight.value) return
    saveLocal()
    if (!options.slug && !serverPageId.value) return
    saveInFlight.value = true
    status.value = 'saving'
    try {
      const schema = JSON.stringify(document.value)
      const result = serverPageId.value
        ? await appendPageDraft(serverPageId.value, { schema, expectedVersion: serverVersion.value ?? 0 })
        : await createPageDraft({ slug: options.slug!, name: options.name, schema })
      serverPageId.value = result.pageId
      serverVersion.value = result.version ?? null
      serverRevision.value = result.revision ?? null
      lastSavedAt.value = result.updatedAt ?? new Date().toISOString()
      status.value = 'clean'
      error.value = null
    } catch (cause: unknown) {
      const statusCode = (cause as { httpStatus?: number; status?: number })?.httpStatus ?? (cause as { status?: number })?.status
      status.value = statusCode === 409 ? 'conflict' : 'local-only'
      error.value = statusCode === 409 ? '??????????????????' : '???????????????'
    } finally {
      saveInFlight.value = false
    }
  }

  async function loadServerDraft(): Promise<boolean> {
    if (!serverPageId.value) return false
    try {
      const result = await getPageDraft(serverPageId.value)
      if (result.schema && !isDirty.value) {
        document.value = normalizeDocument(JSON.parse(result.schema))
        status.value = 'clean'
      }
      serverVersion.value = result.version ?? null
      serverRevision.value = result.revision ?? null
      lastSavedAt.value = result.updatedAt ?? lastSavedAt.value
      return true
    } catch (cause: unknown) {
      if ((cause as { status?: number })?.status !== 404) {
        status.value = 'local-only'
        error.value = '?????????????????'
      }
      return false
    }
  }

  function setServerTarget(pageId: string | null): void {
    serverPageId.value = pageId
    serverVersion.value = null
    serverRevision.value = null
  }

  function createSnapshot(label = '未命名快照'): string {
    const snapshot: EditorSnapshot = {
      id: makeId('snapshot'),
      createdAt: new Date().toISOString(),
      label: label.trim() || '未命名快照',
      document: cloneDocument(document.value),
    }
    snapshots.value = [snapshot, ...snapshots.value].slice(0, MAX_SNAPSHOTS)
    persistSnapshots()
    return snapshot.id
  }

  function restoreSnapshot(id: string): boolean {
    const snapshot = snapshots.value.find((item) => item.id === id)
    if (!snapshot) return false
    const before = cloneDocument(document.value)
    history.value.push(before)
    future.value = []
    document.value = normalizeDocument(snapshot.document)
    pageKey.value = document.value.pages[pageKey.value] ? pageKey.value : Object.keys(document.value.pages)[0] ?? 'home'
    selectedId.value = null
    scope.value = 'page'
    status.value = 'dirty'
    error.value = null
    scheduleAutosave()
    broadcast(document.value, 'restore-snapshot')
    return true
  }

  function deleteSnapshot(id: string): void {
    snapshots.value = snapshots.value.filter((item) => item.id !== id)
    persistSnapshots()
  }

  /** 快照与主文档分开落 localStorage（snapshotKey('snapshots')），互不覆盖。 */
  function persistSnapshots(): void {
    if (typeof window === 'undefined') return
    window.localStorage.setItem(snapshotKey('snapshots'), JSON.stringify(snapshots.value))
  }

  /**
   * 挂载时恢复快照列表。快照是辅助数据：条目缺字段或整体损坏时丢弃坏条目/按空列表起步，
   * 绝不因此拖垮主文档（主文档的读取失败才走 hydrateLocal 的 conflict 分支）。
   */
  function loadSnapshots(): void {
    if (typeof window === 'undefined') return
    try {
      const raw = window.localStorage.getItem(snapshotKey('snapshots'))
      if (!raw) return
      const parsed: unknown = JSON.parse(raw)
      if (!Array.isArray(parsed)) return
      snapshots.value = parsed
        .filter((item): item is EditorSnapshot => {
          const candidate = item as EditorSnapshot
          return Boolean(candidate)
            && typeof candidate.id === 'string'
            && typeof candidate.createdAt === 'string'
            && typeof candidate.label === 'string'
            && isValidDocument(candidate.document)
        })
        .slice(0, MAX_SNAPSHOTS)
        .map((item) => ({ ...item, document: normalizeDocument(item.document) }))
    } catch {
      snapshots.value = []
    }
  }

  function switchPage(next: string): void {
    if (!document.value.pages[next]) return
    pageKey.value = next
    selectedId.value = null
    scope.value = 'page'
  }

  function addPage(key: string, title = key): boolean {
    const normalized = normalizePageKey(key)
    if (!normalized || document.value.pages[normalized]) return false
    commit((next) => {
      next.pages[normalized] = newPage(normalized, title.trim() || normalized)
    })
    pageKey.value = normalized
    selectedId.value = null
    scope.value = 'page'
    return true
  }

  function renamePage(from: string, to: string, title?: string): boolean {
    const normalized = normalizePageKey(to)
    if (!document.value.pages[from] || !normalized || (normalized !== from && document.value.pages[normalized])) return false
    commit((next) => {
      const target = next.pages[from]
      if (!target) return
      delete next.pages[from]
      next.pages[normalized] = {
        ...target,
        settings: { ...(target.settings ?? {}), navTitle: title?.trim() || target.settings?.navTitle || normalized },
      }
    })
    if (pageKey.value === from) pageKey.value = normalized
    return true
  }

  function duplicatePage(source: string, key: string, title?: string): boolean {
    const normalized = normalizePageKey(key)
    const target = document.value.pages[source]
    if (!target || !normalized || document.value.pages[normalized]) return false
    commit((next) => {
      const copy = JSON.parse(JSON.stringify(target)) as PageSchema
      copy.settings = { ...(copy.settings ?? {}), navTitle: title?.trim() || `${copy.settings?.navTitle || normalized} 副本` }
      copy.blocks = copy.blocks.map((block) => ({ ...block, id: makeId(`${block.type}-copy`) }))
      next.pages[normalized] = copy
    })
    return true
  }

  function deletePage(key: string): boolean {
    const keys = Object.keys(document.value.pages)
    if (keys.length <= 1 || !document.value.pages[key]) return false
    commit((next) => {
      delete next.pages[key]
    })
    if (pageKey.value === key) switchPage(Object.keys(document.value.pages)[0] ?? 'home')
    return true
  }

  function hydrateLocal(): void {
    if (typeof window === 'undefined') return
    try {
      const raw = window.localStorage.getItem(snapshotKey('document'))
      if (!raw) return
      const next = normalizeDocument(JSON.parse(raw))
      document.value = next
      pageKey.value = next.pages[pageKey.value] ? pageKey.value : Object.keys(next.pages)[0] ?? 'home'
      status.value = 'local-only'
    } catch {
      error.value = '本地草稿读取失败'
      status.value = 'conflict'
    }
  }

  onMounted(() => {
    hydrateLocal()
    loadSnapshots()
    if ('BroadcastChannel' in window) {
      channel.value = new BroadcastChannel(CHANNEL_NAME)
      channel.value.onmessage = (event: MessageEvent<EditorChannelMessage>) => {
        if (!event.data?.document) return
        if (isDirty.value) {
          status.value = 'conflict'
          error.value = '检测到其他编辑窗口的更新，请确认后再继续'
          return
        }
        document.value = normalizeDocument(event.data.document)
        pageKey.value = document.value.pages[pageKey.value] ? pageKey.value : Object.keys(document.value.pages)[0] ?? 'home'
        selectedId.value = null
        status.value = 'local-only'
      }
    }
  })

  onBeforeUnmount(() => {
    if (autosaveTimer) clearTimeout(autosaveTimer)
    if (saveTimer) clearTimeout(saveTimer)
    channel.value?.close()
  })

  watch(pageKey, () => {
    selectedId.value = null
    scope.value = 'page'
  })

  return {
    document,
    pageKey,
    page,
    blocks,
    selectedId,
    selectedBlock,
    scope,
    device,
    status,
    lastSavedAt,
    error,
    snapshots,
    isDirty,
    canUndo,
    canRedo,
    selectBlock,
    setScope,
    updateGlobal,
    updatePageSetting,
    updateBlockProp,
    addBlock,
    removeBlock,
    duplicateBlock,
    moveBlock,
    undo,
    redo,
    saveLocal,
    saveDraft,
    loadServerDraft,
    setServerTarget,
    serverPageId,
    serverVersion,
    serverRevision,
    createSnapshot,
    restoreSnapshot,
    deleteSnapshot,
    switchPage,
    addPage,
    renamePage,
    duplicatePage,
    deletePage,
  }
}
