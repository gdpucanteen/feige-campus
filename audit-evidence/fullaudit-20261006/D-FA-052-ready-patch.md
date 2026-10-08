# D-FA-052 即贴即用补丁（content-detail 评论排序切换竞态）

> **状态**：待应用。`apps/mini-program/src/v2/pages/content-detail/index.vue` 与 `index.spec.ts`
> 此刻在并行会话 UI 批的在制集里，为避免冲突本补丁不直接落盘。
> **文件释放后：按下面三段原样粘贴 → `npx vitest run src/v2/pages/content-detail/index.spec.ts`（新用例红→绿）
> → `npx vue-tsc --noEmit` → 台账本条改 ✅。** 预计 15 分钟。
>
> 原始 finding：切换排序不取消在途「加载更多」，旧序页 items 混入新序列表、nextCursor 被旧序游标覆写。
> 修复模式与已合入的 dm-list D-FA-082 完全同款（代际守卫），其 spec 用例（dm-list/index.spec.ts
> 「静默刷新与在途加载更多竞态」）可对照。

## 一、index.vue：评论加载加代际守卫

定位：`const commentSort = ref<'HOTTEST' | 'NEWEST'>('HOTTEST')` 一带（约 :1153）。

**改前：**

```ts
async function loadComments(): Promise<void> {
  const page = await listComments(contentId.value, { limit: 20, sort: commentSort.value })
  comments.value = page.items
  nextCursor.value = page.nextCursor
  hasMoreComments.value = page.hasMore && page.nextCursor !== null
}
```

**改后：**

```ts
/** 代际守卫（fullaudit-20261006 D-FA-052）：排序切换/重载使在途的旧序页作废——
 *  旧序 items 混入新序列表、nextCursor 被旧序游标覆写都会让评论区错序。 */
let commentGeneration = 0

async function loadComments(): Promise<void> {
  const generation = ++commentGeneration
  const page = await listComments(contentId.value, { limit: 20, sort: commentSort.value })
  if (generation !== commentGeneration) return // 已被更新的排序切换作废
  comments.value = page.items
  nextCursor.value = page.nextCursor
  hasMoreComments.value = page.hasMore && page.nextCursor !== null
}
```

**loadMoreComments**（约 :1186）在 `state.value = 'submitting'` 之后捕获代际，返回后比对：

```ts
async function loadMoreComments(): Promise<void> {
  if (!nextCursor.value || state.value === 'submitting') return
  const generation = commentGeneration
  state.value = 'submitting'
  try {
    const page = await listComments(contentId.value, { limit: 20, cursor: nextCursor.value })
    if (generation !== commentGeneration) return // 排序已切换：旧序页不得混入新序列表
    // ……（后续 merge/nextCursor/hasMore 原样不动）
```

## 二、index.spec.ts：追加减序竞态用例

（`emptyComments()` 辅助已存在；放在评论相关 describe 内。）

```ts
  it('排序切换与在途加载更多竞态（D-FA-052）：旧序页不得混入新序列表', async () => {
    let releaseStalePage: (page: { items: Array<Record<string, unknown>>; nextCursor: string | null; hasMore: boolean }) => void = () => {}
    let listCall = 0
    // 第 1 次 listComments：HOTTEST 首屏（立即返回，hasMore=true）；
    // 第 2 次：在途的 HOTTEST 第 2 页（挂住）；第 3 次：切换后的 NEWEST 首屏。
    contentApi.listComments.mockImplementation((_id: string, opts: { sort?: string; cursor?: string }) => {
      listCall += 1
      if (listCall === 1) {
        return Promise.resolve({
          items: [{ id: 'cm-hot-1', body: '热评', author: { authorId: 'u-1' }, likeCount: 9 }],
          nextCursor: 'cursor-hot-2',
          hasMore: true,
        })
      }
      if (listCall === 2) {
        return new Promise((resolve) => {
          releaseStalePage = resolve
        })
      }
      return Promise.resolve({
        items: [{ id: 'cm-new-1', body: '最新评论', author: { authorId: 'u-2' }, likeCount: 0 }],
        nextCursor: null,
        hasMore: false,
      })
    })

    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      comments: Array<{ id: string }>
      commentSort: string
      switchCommentSort: () => void
      loadMoreComments: () => Promise<void>
    }
    expect(vm.comments.map((item) => item.id)).toEqual(['cm-hot-1'])

    const pendingMore = vm.loadMoreComments()
    await flushPromises()
    vm.switchCommentSort() // 切到 NEWEST：重载首屏（第 3 次调用）
    await flushPromises()
    expect(vm.comments.map((item) => item.id)).toEqual(['cm-new-1'])

    // 在途的 HOTTEST 第 2 页此刻回来：代际守卫必须丢弃
    releaseStalePage({
      items: [{ id: 'cm-hot-2', body: '热评第二页', author: { authorId: 'u-3' }, likeCount: 5 }],
      nextCursor: 'cursor-hot-3',
      hasMore: false,
    })
    await pendingMore
    await flushPromises()

    expect(vm.comments.map((item) => item.id)).toEqual(['cm-new-1'])
    wrapper.unmount()
  })
```

## 三、口径备注

- `loadMoreComments` 里 `state.value === 'submitting'` 的入口守卫不拦 `switchCommentSort`
  （切换不置 submitting），这正是竞态入口——代际守卫是唯一防线。
- 丢弃分支的 `finally { state.value = 'success' }` 无害：视图所有权归最新的 loadComments。
- 发评论/楼中楼回复若走 `retryComments()` 刷新，同样被代际保护（旧序在途回来不会覆盖新列表）。
