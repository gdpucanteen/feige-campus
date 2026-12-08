import { describe, expect, it } from 'vitest'
import { readListingPublishDraft, reorderListingImages, type ListingPublishDraft } from './index.utils'

const draft: ListingPublishDraft = {
  title: '自行车',
  description: '九成新',
  conditionLevel: 'LIKE_NEW',
  priceYuan: '120',
  freeGiftMode: false,
  stockQuantity: 3,
  originalPriceYuan: '180',
  category: '数码',
  contactPolicy: 'DM_ONLY',
  tradeMode: 'EXPRESS',
  anonymous: true,
  tradeLocation: '东区教学楼一层大厅',
  imagePaths: ['wxfile://a.jpg', 'wxfile://b.jpg'],
  imageMediaIds: ['media-a', ''],
}

describe('二手发布页专属 helper', () => {
  it('从本地存储恢复有效草稿，保留匿名及未完成上传的图片路径', () => {
    expect(readListingPublishDraft(JSON.stringify(draft))).toEqual(draft)
  })

  it('旧草稿没有新字段：交易地点为空串且库存默认单件', () => {
    const legacy = JSON.parse(JSON.stringify(draft)) as Record<string, unknown>
    delete legacy.tradeLocation
    delete legacy.stockQuantity
    expect(readListingPublishDraft(JSON.stringify(legacy)))?.toEqual({ ...draft, tradeLocation: '', stockQuantity: 1 })
  })

  it('忽略损坏或字段不完整的草稿，不把不可信对象恢复进表单', () => {
    expect(readListingPublishDraft('{broken')).toBeNull()
    expect(readListingPublishDraft(JSON.stringify({ ...draft, imagePaths: 'not-an-array' }))).toBeNull()
    expect(readListingPublishDraft(JSON.stringify({ ...draft, stockQuantity: 1001 }))).toBeNull()
    expect(readListingPublishDraft(null)).toBeNull()
  })

  it('图片排序时路径与已上传 mediaId 成对移动，空 mediaId 表示待重试', () => {
    expect(reorderListingImages(draft.imagePaths, draft.imageMediaIds, 1, 0)).toEqual({
      imagePaths: ['wxfile://b.jpg', 'wxfile://a.jpg'],
      imageMediaIds: ['', 'media-a'],
    })
  })

  it('拒绝无效排序索引，并将 mediaId 对齐到图片列表', () => {
    expect(reorderListingImages(['a', 'b'], ['media-a'], -1, 1)).toEqual({
      imagePaths: ['a', 'b'],
      imageMediaIds: ['media-a', ''],
    })
  })
})
