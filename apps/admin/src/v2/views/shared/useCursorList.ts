/**
 * 管理端列表页共用状态机：五态分离 + 游标翻页 + 动作期互斥。
 *
 * 五态是 `loading / empty / error / success / submitting`，其中 `submitting` 与
 * `loading` 分开是有意的：读请求可以被"加载更多"打断重入，而危险动作进行中必须把
 * 整页控件按住（否则同一个幂等键会被点成两次动作）。
 *
 * `local` 分支是本项目的一条红线：服务端某些列表**不参与过滤**（见 shared/capability.ts），
 * 此时下拉筛选框只能过滤已加载行。假成功发生在**显示**环节——把未过滤的结果显示成
 * "已按状态筛选"，所以本 composable 强制调用方在传 `local` 时给出 label，页面把它显示出来。
 * 过滤条件仍照常发给服务端（本 composable 不知道哪些键是本地专用的，也不该猜）：
 * 服务端补上过滤后，删掉登记条目即可切回服务端筛选，页面无需二次改查询串。
 */
import { computed, ref, shallowRef, type ComputedRef, type Ref } from 'vue'
import { ElMessage } from 'element-plus'
import type { CursorPage } from '../../api/client'
import { describeLoadFailure } from './errors'

export type ListPhase = 'loading' | 'empty' | 'error' | 'success' | 'submitting'

export interface CursorListOptions<T, F> {
  /** 一次游标读取：入参是已合并好的查询串（含 cursor/limit）。 */
  fetchPage: (query: F & { cursor?: string; limit: number }) => Promise<CursorPage<T>>
  /**
   * 取当前过滤条件快照（发请求那一刻读，避免闭包捕获旧值）。
   * 注意：本地筛选时它也在 `rows` 这个 computed 里被调用，因此**必须读响应式状态**
   * （ref / computed）——读一个普通变量的话条件变了筛选不会重算。
   */
  filter: () => F
  /** 本地筛选谓词：服务端不参与过滤时唯一诚实的做法。 */
  local?: (row: T, filter: F) => boolean
  /** 本地筛选生效时给管理员看的说明文案（必填：没有 label 就不许有 local）。 */
  localLabel?: string
  limit?: number
}

export interface CursorList<T> {
  phase: Ref<ListPhase>
  errorText: Ref<string>
  /** 已从服务端加载到的原始行（未过滤）。 */
  loaded: Ref<T[]>
  /** 页面表格实际绑定的行：传了 local 就是本地筛选后的结果。 */
  rows: ComputedRef<T[]>
  hasMore: Ref<boolean>
  nextCursor: Ref<string | null>
  /** 「加载更多」按钮自己的加载态：相位在 v-else 分支里已被排除 'loading'，不能拿它当按钮 loading。 */
  loadingMore: Ref<boolean>
  busy: ComputedRef<boolean>
  /** 本地筛选说明；未启用本地筛选时为 ''。 */
  localNote: ComputedRef<string>
  reload: () => Promise<void>
  loadMore: () => Promise<void>
  /** 动作期把整页按住；异常按"列表是否还有行"回落，绝不留在 submitting。 */
  runAction: <R>(action: () => Promise<R>) => Promise<{ ok: true; value: R } | { ok: false; cause: unknown }>
  /** 动作成功后统一收口：关弹窗 + 重拉列表。 */
  settleAfterAction: () => ListPhase
  // ---- 页码式翻页（2026-11-28，可选启用）----
  /** 当前页（1 起）。翻页只是内存切片；越过已加载末端才向后端续拉。 */
  page: Ref<number>
  /** 每页行数（10~100）。 */
  limit: Ref<number>
  /** 当前页应显示的行（本地筛选之后切片）。 */
  pagedRows: ComputedRef<T[]>
  /** 已加载总行数（本地筛选后）。 */
  loadedCount: ComputedRef<number>
  /** 翻页：越过已加载末端时自动续拉（代次闸沿用 loadMore）。 */
  setPage: (next: number) => Promise<void>
  /** 换每页行数：回到第 1 页并重拉。 */
  setLimit: (next: number) => Promise<void>
}

const DEFAULT_LIMIT = 20

/** 过滤条件快照 + 游标参数 → 一次请求的查询串。类型收窄集中在这一个 cast 上。 */
function mergeQuery<F>(filter: F, limit: number, cursor?: string): F & { cursor?: string; limit: number } {
  const query = { ...(filter as Record<string, unknown>), limit } as F & { cursor?: string; limit: number }
  if (cursor !== undefined) (query as Record<string, unknown>).cursor = cursor
  return query
}

export function useCursorList<T, F>(options: CursorListOptions<T, F>): CursorList<T> {
  const limit = ref(options.limit ?? DEFAULT_LIMIT)
  const phase = ref<ListPhase>('loading')
  const errorText = ref('')
  /** 行是只读展示数据：shallowRef 既保住 `T[]` 的原类型（不被 UnwrapRef 改写），也不给每行建代理。 */
  const loaded = shallowRef<T[]>([])
  const hasMore = ref(false)
  const nextCursor = ref<string | null>(null)
  const loadingMore = ref(false)
  // ---- 页码式翻页状态（向后兼容：不接 pagedRows 的页面行为完全不变）----
  const page = ref(1)

  const local = options.local
  if (local && !options.localLabel) {
    // 构造期就拦住：允许无说明的本地筛选，等于允许页面把"未过滤"显示成"已过滤"。
    throw new Error('useCursorList: 启用本地筛选必须提供 localLabel（管理员必须看见筛选只作用于已加载行）')
  }

  const rows = computed(() => {
    if (!local) return loaded.value
    const snapshot = options.filter()
    return loaded.value.filter((row) => local(row, snapshot))
  })

  /** 当前页切片：本地筛选之后的行再按页大小切。页码越界时钳回最后一页。 */
  const pagedRows = computed<T[]>(() => {
    const size = Math.max(1, limit.value)
    const maxPage = Math.max(1, Math.ceil(rows.value.length / size))
    const current = Math.min(page.value, maxPage)
    const start = (current - 1) * size
    return rows.value.slice(start, start + size)
  })

  const loadedCount = computed(() => rows.value.length)

  /**
   * 翻页：目标页范围在内存里就直接切；越过已加载末端时用游标续拉（沿用 loadMore 的
   * 代次闸与失败语义）。连续续拉有 50 页护栏——游标链异常时宁可停在缺数据的页，
   * 也不能无限打服务端。
   */
  async function setPage(next: number): Promise<void> {
    const target = Math.max(1, Math.floor(next))
    if (target === page.value) return
    let guard = 0
    while (loaded.value.length < target * limit.value && hasMore.value && guard < 50) {
      guard += 1
      await loadMore()
    }
    page.value = target
  }

  /** 换每页行数：页码回 1 并重拉（游标分页下旧页码没有意义）。 */
  async function setLimit(next: number): Promise<void> {
    const bounded = Math.min(100, Math.max(10, Math.floor(next)))
    if (bounded === limit.value) return
    limit.value = bounded
    page.value = 1
    await reload()
  }

  const localNote = computed(() => {
    if (!local || !options.localLabel) return ''
    return `${options.localLabel}（已加载 ${loaded.value.length} 行，命中 ${rows.value.length} 行）`
  })

  const busy = computed(() => phase.value === 'loading' || phase.value === 'submitting')

  /**
   * 请求代次：**每一次 reload 发起就 +1**，读请求回来时校验自己出发时的代次是否仍是当前代次。
   *
   * 为什么必须有它（原先的缺口）：`loadMore()` 拿的是**发请求那一刻**的游标与筛选条件，回来却
   * 无条件 `loaded = [...loaded, ...page.items]` 并覆盖 `nextCursor`。于是"点加载更多 → 慢网期间
   * 改筛选触发 reload"会把**旧条件的那一页**追加到**新结果**尾部，游标也被旧条件覆盖 ⇒ 表格出现
   * 混合条件的行、后续翻页错页（11 个列表页的筛选控件都没绑 busy，所以这条路径在管理端真实可达）。
   * 同一个洞也能被"连续两次 reload"触发：先发的请求后回，会把后发的结果盖掉。
   *
   * 用代次而不是 AbortController：`fetchPage` 是页面注入的普通 Promise，未必透传 signal；
   * 代次判定在 composable 内一处收口，11 个页面无需各自改造。
   */
  let generation = 0

  function restorePhaseAfterLoad(page: CursorPage<T>): void {
    hasMore.value = page.hasMore && page.nextCursor !== null
    // Local filtering can hide every row from the current page while the
    // server still has more pages. Keep the success branch so the load-more
    // control remains reachable and a later page can produce a match.
    phase.value = rows.value.length === 0 && !(loaded.value.length > 0 && hasMore.value)
      ? 'empty'
      : 'success'
  }

  async function reload(): Promise<void> {
    const gen = ++generation
    phase.value = 'loading'
    errorText.value = ''
    nextCursor.value = null
    hasMore.value = false
    // 换条件重拉后旧页码没有意义（游标链是按旧条件排的）：页码回 1。
    page.value = 1
    // 在途的 loadMore 结果马上会被代次判定丢掉，这里的按钮加载态也随之作废；
    // 不清掉的话它永远停在下一次 loadMore 的 finally 里（那个 finally 属于旧代次，不该再动状态）。
    loadingMore.value = false
    try {
      const page = await options.fetchPage(mergeQuery(options.filter(), limit.value))
      // 已被更新的请求取代（又一次 reload）：整页丢弃，绝不覆盖新结果与新游标。
      if (gen !== generation) return
      loaded.value = page.items
      nextCursor.value = page.nextCursor
      restorePhaseAfterLoad(page)
    } catch (cause) {
      if (gen !== generation) return
      loaded.value = []
      errorText.value = describeLoadFailure(cause)
      phase.value = 'error'
    }
  }

  async function loadMore(): Promise<void> {
    const cursor = nextCursor.value
    if (!cursor || phase.value === 'submitting' || phase.value === 'loading') return
    const gen = generation
    const previous = phase.value
    phase.value = 'loading'
    loadingMore.value = true
    try {
      const page = await options.fetchPage(mergeQuery(options.filter(), limit.value, cursor))
      // 在途期间有 reload 触发（代次已 +1）⇒ 这一页属于**旧筛选条件 + 旧游标**：整页丢弃，
      // 既不追加到 loaded，也**不碰 nextCursor**（否则旧游标会把新条件的翻页链带错）。
      if (gen !== generation) return
      loaded.value = [...loaded.value, ...page.items]
      nextCursor.value = page.nextCursor
      restorePhaseAfterLoad(page)
    } catch (cause) {
      if (gen !== generation) return
      // 追加失败不能把已经看到的行清空：保留原列表，只在顶部提示。
      // 这里必须主动 toast：所有页面的 errorText 只在 phase === 'error' 分支渲染，
      // 而本分支刻意不进 error 相位（保住已有行），不提示的话“加载更多”失败完全不可见。
      const message = describeLoadFailure(cause)
      errorText.value = message
      ElMessage.warning(message)
      phase.value = previous === 'empty' ? 'empty' : 'success'
      hasMore.value = nextCursor.value !== null && hasMore.value
    } finally {
      // 只有自己的代次还是当前代次时才收按钮加载态；否则它已被 reload 作废，
      // 且可能已经有新一代 loadMore 正在跑 —— 旧代次不许去动新一代的状态。
      if (gen === generation) loadingMore.value = false
    }
  }

  async function runAction<R>(action: () => Promise<R>): Promise<{ ok: true; value: R } | { ok: false; cause: unknown }> {
    phase.value = 'submitting'
    try {
      const value = await action()
      return { ok: true as const, value }
    } catch (cause) {
      return { ok: false as const, cause }
    } finally {
      // 成功与失败都要收口：把"按住"的生命周期限定在这一次动作内。
      // 动作后紧跟 reload() 的页面会立刻进入 loading，不会在这里闪出可重复点的窗口。
      phase.value = settleAfterAction()
    }
  }

  function settleAfterAction(): ListPhase {
    return loaded.value.length > 0 ? 'success' : 'empty'
  }

  return {
    phase,
    errorText,
    loaded,
    rows,
    hasMore,
    nextCursor,
    loadingMore,
    busy,
    localNote,
    reload,
    loadMore,
    runAction,
    settleAfterAction,
    page,
    limit,
    pagedRows,
    loadedCount,
    setPage,
    setLimit,
  }
}
