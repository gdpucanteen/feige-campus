import { describe, expect, it } from 'vitest'
import {
  canAcceptOffer,
  formatOfferPrice,
  isOfferAccepted,
  offerItemId,
  parseOfferAcceptedPrice,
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

describe('parseOfferAcceptedPrice（"已接受"系统消息金额解析，V4-R2-1）', () => {
  it('新版服务端文案解析出金额（acceptOfferAndUpdatePrice 落库格式，两位小数）', () => {
    expect(parseOfferAcceptedPrice('卖家已接受出价 ¥12.50，请尽快下单。')).toBe(12.5)
    expect(parseOfferAcceptedPrice('卖家已接受出价 ¥8.00，请尽快下单。')).toBe(8)
  })

  it('兼容旧版文案"卖家已接受您的出价 ¥12.5，请尽快下单。"', () => {
    expect(parseOfferAcceptedPrice('卖家已接受您的出价 ¥12.5，请尽快下单。')).toBe(12.5)
  })

  it('无空格/无小数的金额也可解析', () => {
    expect(parseOfferAcceptedPrice('卖家已接受出价¥30')).toBe(30)
  })

  it('非接受通知文本 / 空值返回 null', () => {
    expect(parseOfferAcceptedPrice('你好，在吗')).toBeNull()
    expect(parseOfferAcceptedPrice('已接受了，改天说')).toBeNull()
    expect(parseOfferAcceptedPrice('出价 ¥12.50')).toBeNull()
    expect(parseOfferAcceptedPrice('')).toBeNull()
    expect(parseOfferAcceptedPrice(undefined)).toBeNull()
    expect(parseOfferAcceptedPrice(null)).toBeNull()
  })
})

describe('isOfferAccepted（出价已接受态纯前端推断，V4-R2-1）', () => {
  it('V45 server offerState=1 marks an offer accepted without a notice message', () => {
    const messages = [{
      id: 'offer-v45',
      senderId: 'buyer-1',
      messageType: 2,
      messageContent: '{"type":"offer","price":12.5,"itemId":"sh001"}',
      offerState: 1,
    }]
    expect(isOfferAccepted(messages, 0)).toBe(true)
  })

  const offer = (price: number, id = 'offer-1') => ({
    id,
    senderId: 'buyer-1',
    messageType: 2,
    messageContent: `{"type":"offer","price":${price},"itemId":"sh001"}`,
    createTime: '2026-01-01T10:00:00',
  })
  const acceptNotice = (price: number, id = 'sys-1') => ({
    id,
    senderId: 'seller-1',
    messageType: 1,
    messageContent: `卖家已接受出价 ¥${price.toFixed(2)}，请尽快下单。`,
    createTime: '2026-01-01T10:01:00',
  })

  it('出价之后存在金额匹配的"已接受"系统消息 → 已接受', () => {
    const messages = [offer(12.5), acceptNotice(12.5)]
    expect(isOfferAccepted(messages, 0)).toBe(true)
  })

  it('"已接受"消息在出价之前（更早位置）不构成已接受', () => {
    const messages = [acceptNotice(12.5, 'sys-earlier'), offer(12.5)]
    expect(isOfferAccepted(messages, 1)).toBe(false)
  })

  it('金额不匹配的接受通知不标记（两次出价金额不同）', () => {
    const messages = [offer(12.5), acceptNotice(30, 'sys-other'), offer(30), acceptNotice(30, 'sys-match')]
    // ¥12.5 出价之后只有 ¥30 的接受通知 → 不标记
    expect(isOfferAccepted(messages, 0)).toBe(false)
    // ¥30 出价之后存在金额匹配的接受通知 → 标记
    expect(isOfferAccepted(messages, 2)).toBe(true)
  })

  it('后随消息只是普通文本/出价消息时不标记', () => {
    expect(isOfferAccepted([offer(12.5), { senderId: 'seller-1', messageType: 1, messageContent: '考虑一下' }], 0)).toBe(false)
    expect(isOfferAccepted([offer(12.5), { senderId: 'seller-1', messageType: 2, messageContent: '{"type":"offer","price":12.5}' }], 0)).toBe(false)
  })

  it('同金额的多次出价在任一之后出现接受通知均标记（已知局限：纯文本推断）', () => {
    const messages = [offer(12.5, 'o1'), offer(12.5, 'o2'), acceptNotice(12.5)]
    expect(isOfferAccepted(messages, 0)).toBe(true)
    expect(isOfferAccepted(messages, 1)).toBe(true)
  })

  it('非出价消息/越界下标返回 false', () => {
    expect(isOfferAccepted([{ senderId: 'b', messageType: 1, messageContent: '出价 ¥12.5' }], 0)).toBe(false)
    expect(isOfferAccepted([offer(12.5)], 5)).toBe(false)
    expect(isOfferAccepted([], 0)).toBe(false)
  })

  it('12.50 与 12.5 数值等价匹配（服务端 setScale(2) 展示 vs 出价原始精度）', () => {
    const messages = [offer(12.5), acceptNotice(12.5)]
    expect(isOfferAccepted(messages, 0)).toBe(true)
  })
})
