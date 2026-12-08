import { t } from '../../i18n'
/**
 * 内容状态展示：状态标签与详情路径的唯一抄本（F2 §4.1 第 7 条）。
 *
 * <p>词汇表用**公开读路径**的契约枚举 `ContentState`（5 值），不是领域 `ContentStatus`（6 值）。
 * 交付层在下发前做过折叠：`DRAFT`/`UNDER_REVIEW` → `PENDING_REVIEW`，
 * `HIDDEN`/`ARCHIVED` → `REMOVED`，其余同名（见 `V2ContentController#stateOf`，526 行）。
 * 按领域 6 值建标签会画出客户端永远收不到的两格（DRAFT / ARCHIVED）。
 *
 * <p>非 `PUBLISHED` 的内容只对作者与审核视角可见——`ContentAccessPolicy#statusGate` 放行
 * `requestIsAuthor`、其余读者一律 `CONTENT_VISIBILITY_DENIED`。所以这些标签天然只会出现在
 * 「作者看自己的内容」这一面；他人视角拿到的一定是 `PUBLISHED`，模板无需再判身份。
 */

/** 公开读路径的内容状态（契约 `ContentState`）。 */
export type ContentState = 'PENDING_REVIEW' | 'PUBLISHED' | 'FOLDED' | 'REMOVED' | 'DELETED'

/** 状态 → 中文标签。主帖只会产出 PENDING_REVIEW / PUBLISHED / REMOVED / DELETED；
 *  FOLDED 属评论折叠语境，同枚枚举共用，故一并建表。 */
const CONTENT_STATE_LABELS: Record<ContentState, string> = {
  PENDING_REVIEW: t('mini.common.pendingReview'),
  PUBLISHED: t('mini.enums.contentState.published'),
  FOLDED: t('mini.enums.contentState.folded'),
  REMOVED: t('mini.enums.contentState.removed'),
  DELETED: t('mini.common.deleted'),
}

/** 状态标签：域外取值如实回显原文，不编造一个服务端没下发过的状态名。 */
export function contentStateLabel(state: string | null | undefined): string {
  if (!state) return ''
  return CONTENT_STATE_LABELS[state as ContentState] ?? state
}

/** 是否公开可读态：只有 PUBLISHED 对普通读者可见，其余仅作者与审核视角可见。 */
export function isPublicContentState(state: string | null | undefined): boolean {
  return state === 'PUBLISHED'
}

/**
 * 内容详情路径：全端唯一构造点，避免各处拼串漂移。
 *
 * 这条"唯一"不是口号而是判据：`content-status.spec.ts` 会巡 src/v2 全树，
 * 任何文件再抄一份 `/v2/pages/content-detail/index?id=` 拼串即红（2026-10-15 一次归一 14 处）。
 */
export function contentDetailPath(contentId: string, commentId?: string, focus?: 'actors'): string {
  const base = `/v2/pages/content-detail/index?id=${contentId}`
  // 评论/回复通知要"点进去就定位到那一楼"（2026-11-22）：锚点必须以**查询参数**带过去。
  // 服务端 route 给的是 `/…/index?id=x#c-{commentId}`，但 H5 是 hash 路由，`#c-` 会被路由吃掉；
  // weapp 的 navigateTo 也不认 `#` 片段。统一转成 `commentId=`，由详情页自己滚动+闪一下。
  let path = commentId ? `${base}&commentId=${encodeURIComponent(commentId)}` : base
  // 赞/表态通知直达"谁赞过"面板，不必进详情后再找入口
  if (focus) path += `&focus=${focus}`
  return path
}
