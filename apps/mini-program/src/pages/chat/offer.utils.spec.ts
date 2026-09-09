import { describe, expect, it } from 'vitest'
import {
  canAcceptOffer,
  formatOfferPrice,
  offerItemId,
  parseOfferContent,
} from './offer.utils'

describe('parseOfferContent（出价消息 content 解析）', () => {
  it('合法出价 JSON 解析出价格与商品ID', () => {
    const payload = parseOfferContent('{"type":"offer","price":12.5,"itemId":"sh001"}')
    expect(payload).toEqual({ price: 12.5, itemId: 'sh001' })
  })

  it('无 itemId 的出价 JSON 返回 price、itemId 省略', () => {
    expect(parseOfferContent('{"type":"offer","price":8}')).toEqual({ price: 8 })
  })

  it('价格字符串数字也可解析', () => {
    expect(parseOfferContent('{"type":"offer","price":"30"}')).toEqual({ price: 30 })
  })

  it('非法 JSON / 空值回退 null（展示侧按普通文本兜底）', () => {
    expect(parseOfferContent('出价 ¥12.50')).toBeNull()
    expect(parseOfferContent('')).toBeNull()
    expect(parseOfferContent(undefined)).toBeNull()
    expect(parseOfferContent(null)).toBeNull()
    expect(parseOfferContent('not-json{')).toBeNull()
  })

  it('type 非 offer / 价格非法返回 null', () => {
    expect(parseOfferContent('{"type":"accept","price":12}')).toBeNull()
    expect(parseOfferContent('{"type":"offer","price":0}')).toBeNull()
    expect(parseOfferContent('{"type":"offer","price":-5}')).toBeNull()
    expect(parseOfferContent('{"type":"offer"}')).toBeNull()
    expect(parseOfferContent('[1,2,3]')).toBeNull()
    expect(parseOfferContent('"offer"')).toBeNull()
  })
})

describe('formatOfferPrice（出价展示金额）', () => {
  it('两位小数格式化', () => {
    expect(formatOfferPrice(12.5)).toBe('12.50')
    expect(formatOfferPrice(8)).toBe('8.00')
  })

  it('非法/非正数回退 0.00', () => {
    expect(formatOfferPrice(0)).toBe('0.00')
    expect(formatOfferPrice(-1)).toBe('0.00')
    expect(formatOfferPrice(Number.NaN)).toBe('0.00')
  })
})

describe('canAcceptOffer（卖家接受改价前置）', () => {
  const offerMsg = {
    senderId: 'buyer-1',
    messageType: 2,
    messageContent: '{"type":"offer","price":12.5,"itemId":"sh001"}',
  }

  it('对方发来的 type=2 出价消息可接受', () => {
    expect(canAcceptOffer(offerMsg, 'seller-1')).toBe(true)
  })

  it('自己的出价消息不可接受', () => {
    expect(canAcceptOffer(offerMsg, 'buyer-1')).toBe(false)
  })

  it('非出价消息/文本消息不可接受', () => {
    expect(canAcceptOffer({ ...offerMsg, messageType: 1 }, 'seller-1')).toBe(false)
    expect(canAcceptOffer({ ...offerMsg, messageContent: '你好' }, 'seller-1')).toBe(false)
  })

  it('消息缺 itemId 时可回退会话上下文商品，两者皆无则不可', () => {
    const noItem = { ...offerMsg, messageContent: '{"type":"offer","price":12.5}' }
    expect(canAcceptOffer(noItem, 'seller-1')).toBe(false)
    expect(canAcceptOffer(noItem, 'seller-1', 'sh001')).toBe(true)
    expect(canAcceptOffer(offerMsg, '', 'sh001')).toBe(false)
  })
})

describe('offerItemId（接受出价的商品ID取值）', () => {
  it('消息内 itemId 优先，回退上下文，皆无返回空串', () => {
    expect(offerItemId({ price: 1, itemId: 'sh001' }, 'sh002')).toBe('sh001')
    expect(offerItemId({ price: 1 }, 'sh002')).toBe('sh002')
    expect(offerItemId(null, 'sh002')).toBe('sh002')
    expect(offerItemId(null)).toBe('')
  })
})
