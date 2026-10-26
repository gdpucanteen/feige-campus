/** Local-only draft and image-order helpers for the V2 secondhand publish page. */
export type ListingPublishDraft = {
  title: string
  description: string
  conditionLevel: 'NEW' | 'LIKE_NEW' | 'GOOD' | 'FAIR' | 'BROKEN'
  priceYuan: string
  /** P2-3 原价（元字符串，选填）；旧草稿没有该键，读回为空串。 */
  originalPriceYuan: string
  category: string
  contactPolicy: 'DM_ONLY' | 'DM_OR_VERIFY'
  /** P2-8 交易方式；旧草稿没有该键，读回为 F2F。 */
  tradeMode: 'F2F' | 'EXPRESS' | 'EXPRESS_PAID'
  anonymous: boolean
  /** V76 交易地点（可选）；旧草稿没有该键，读回为空串。 */
  tradeLocation: string
  imagePaths: string[]
  /** Same index as imagePaths; empty string means upload is pending and may be retried. */
  imageMediaIds: string[]
}

const CONDITION_LEVELS = new Set(['NEW', 'LIKE_NEW', 'GOOD', 'FAIR', 'BROKEN'])
const CONTACT_POLICIES = new Set(['DM_ONLY', 'DM_OR_VERIFY'])
const TRADE_MODES = new Set(['F2F', 'EXPRESS', 'EXPRESS_PAID'])

export function readListingPublishDraft(value: unknown): ListingPublishDraft | null {
  let candidate: unknown = value
  if (typeof candidate === 'string') {
    try {
      candidate = JSON.parse(candidate) as unknown
    } catch {
      return null
    }
  }
  if (candidate === null || typeof candidate !== 'object') return null
  const draft = candidate as Record<string, unknown>
  if (
    typeof draft.title !== 'string' || typeof draft.description !== 'string' ||
    typeof draft.conditionLevel !== 'string' || !CONDITION_LEVELS.has(draft.conditionLevel) ||
    typeof draft.priceYuan !== 'string' || typeof draft.category !== 'string' ||
    typeof draft.contactPolicy !== 'string' || !CONTACT_POLICIES.has(draft.contactPolicy) ||
    typeof draft.anonymous !== 'boolean' ||
    (draft.tradeLocation !== undefined && typeof draft.tradeLocation !== 'string') ||
    (draft.originalPriceYuan !== undefined && typeof draft.originalPriceYuan !== 'string') ||
    (draft.tradeMode !== undefined && (typeof draft.tradeMode !== 'string' || !TRADE_MODES.has(draft.tradeMode))) ||
    !Array.isArray(draft.imagePaths) ||
    !draft.imagePaths.every((path) => typeof path === 'string') ||
    !Array.isArray(draft.imageMediaIds) || !draft.imageMediaIds.every((id) => typeof id === 'string')
  ) return null

  const imagePaths = draft.imagePaths as string[]
  const imageMediaIds = draft.imageMediaIds as string[]
  return {
    title: draft.title,
    description: draft.description,
    conditionLevel: draft.conditionLevel as ListingPublishDraft['conditionLevel'],
    priceYuan: draft.priceYuan,
    category: draft.category,
    contactPolicy: draft.contactPolicy as ListingPublishDraft['contactPolicy'],
    anonymous: draft.anonymous,
    tradeLocation: typeof draft.tradeLocation === 'string' ? draft.tradeLocation : '',
    originalPriceYuan: typeof draft.originalPriceYuan === 'string' ? draft.originalPriceYuan : '',
    tradeMode: (typeof draft.tradeMode === 'string' && TRADE_MODES.has(draft.tradeMode)
      ? draft.tradeMode
      : 'F2F') as ListingPublishDraft['tradeMode'],
    imagePaths: imagePaths.slice(0, 9),
    imageMediaIds: imagePaths.slice(0, 9).map((_, index) => imageMediaIds[index] ?? ''),
  }
}

export function reorderListingImages(
  paths: string[],
  mediaIds: string[],
  fromIndex: number,
  toIndex: number,
): { imagePaths: string[]; imageMediaIds: string[] } {
  const imagePaths = [...paths]
  const imageMediaIds = imagePaths.map((_, index) => mediaIds[index] ?? '')
  if (
    fromIndex >= 0 && fromIndex < imagePaths.length &&
    toIndex >= 0 && toIndex < imagePaths.length && fromIndex !== toIndex
  ) {
    const [path] = imagePaths.splice(fromIndex, 1)
    const [mediaId] = imageMediaIds.splice(fromIndex, 1)
    imagePaths.splice(toIndex, 0, path)
    imageMediaIds.splice(toIndex, 0, mediaId)
  }
  return { imagePaths, imageMediaIds }
}
