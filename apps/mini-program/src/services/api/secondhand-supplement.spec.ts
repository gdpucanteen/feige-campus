/**
 * Secondhand API 补充测试
 * 覆盖: confirm, purchased, requestRefund, approveRefund, rejectRefund, toggleFavorite,
 *       want, checkFavorite, favorites, submitReview, getReviews, hasReviewed, getSellerCredit,
 *       reportItem, toggleBlock, checkBlocked, resell, search, getFishtanks, getFishtankItems,
 *       createDelivery, getPickupPoints, setPickupPoint, getPriceSuggestion, bump, recommend,
 *       income, spending, sendOffer, acceptOffer, sendItemCard
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

const requestMock = vi.fn<(config: Record<string, unknown>) => Promise<unknown>>()
requestMock.mockResolvedValue(undefined)

vi.mock('./core', () => ({
  request: (config: Record<string, unknown>) => requestMock(config),
}))

import { secondhandApi, secondhandChatApi } from './secondhand'

describe('Secondhand API 补充测试', () => {
  beforeEach(() => {
    requestMock.mockClear()
    requestMock.mockResolvedValue(undefined)
  })

  describe('secondhandApi 补充方法', () => {
    it('confirm 应发起 PUT 确认收货', async () => {
      await secondhandApi.confirm('sh001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand/sh001/confirm',
        method: 'PUT',
      })
    })

    it('purchased 应查询买家订单', async () => {
      await secondhandApi.purchased({ page: 1, size: 5, status: 1 })
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand/purchased',
        params: { page: 1, size: 5, status: 1 },
      })
    })

    it('requestRefund 应发起 PUT 退款请求', async () => {
      await secondhandApi.requestRefund('sh001', '商品损坏')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand/sh001/refund/request',
        method: 'PUT',
        data: { reason: '商品损坏' },
      })
    })

    it('approveRefund 应发起 PUT 同意退款', async () => {
      await secondhandApi.approveRefund('sh001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand/sh001/refund/approve',
        method: 'PUT',
      })
    })

    it('rejectRefund 应发起 PUT 拒绝退款', async () => {
      await secondhandApi.rejectRefund('sh001', '商品无问题')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand/sh001/refund/reject',
        method: 'PUT',
        data: { reason: '商品无问题' },
      })
    })

    it('toggleFavorite 应发起 POST 收藏/取消', async () => {
      await secondhandApi.toggleFavorite('sh001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand/sh001/favorite',
        method: 'POST',
      })
    })

    it('want 应发起幂等的 POST 想要请求', async () => {
      await secondhandApi.want('sh001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand/sh001/want',
        method: 'POST',
      })
    })

    it('checkFavorite 应发起 GET 检查收藏状态', async () => {
      await secondhandApi.checkFavorite('sh001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand/sh001/favorite',
      })
    })

    it('favorites 应查询收藏列表', async () => {
      await secondhandApi.favorites({ page: 1, size: 10 })
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand/favorites',
        params: { page: 1, size: 10 },
      })
    })

    it('submitReview 应发起 POST 提交评价', async () => {
      await secondhandApi.submitReview('sh001', 'buyer', 5, '好评')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand/sh001/review',
        method: 'POST',
        data: { role: 'buyer', rating: 5, comment: '好评' },
      })
    })

    it('submitReview 不带 comment 也应正常调用', async () => {
      await secondhandApi.submitReview('sh001', 'seller', 4)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand/sh001/review',
        method: 'POST',
        data: { role: 'seller', rating: 4, comment: undefined },
      })
    })

    it('getReviews 应获取评价列表', async () => {
      await secondhandApi.getReviews('sh001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand/sh001/reviews',
      })
    })

    it('hasReviewed 应查询是否已评价', async () => {
      await secondhandApi.hasReviewed('sh001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand/sh001/reviewed',
      })
    })

    it('getSellerCredit 应获取卖家信用', async () => {
      await secondhandApi.getSellerCredit('u001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand/credit/u001',
      })
    })

    it('reportItem 应发起 POST 举报', async () => {
      await secondhandApi.reportItem('sh001', '虚假商品', '描述不符')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand/sh001/report',
        method: 'POST',
        data: { reason: '虚假商品', description: '描述不符' },
      })
    })

    it('toggleBlock 应发起 POST 拉黑', async () => {
      await secondhandApi.toggleBlock('u002')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand/block/u002',
        method: 'POST',
      })
    })

    it('checkBlocked 应检查拉黑状态', async () => {
      await secondhandApi.checkBlocked('u002')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand/block/check/u002',
      })
    })

    it('resell 应获取转卖信息', async () => {
      await secondhandApi.resell('sh001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand/sh001/resell',
      })
    })

    it('search 应携带搜索参数', async () => {
      await secondhandApi.search('手机', 1, 0, 20)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand/search',
        params: { keyword: '手机', schoolId: 1, page: 0, size: 20 },
      })
    })

    it('search 不传可选参数应使用默认值', async () => {
      await secondhandApi.search('电脑')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand/search',
        params: { keyword: '电脑', schoolId: 0, page: 0, size: 10 },
      })
    })

    it('getFishtanks 应获取鱼塘列表', async () => {
      await secondhandApi.getFishtanks(1)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand/fishtanks',
        params: { schoolId: 1 },
      })
    })

    it('getFishtanks 不传 schoolId 应使用默认值', async () => {
      await secondhandApi.getFishtanks()
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand/fishtanks',
        params: { schoolId: 0 },
      })
    })

    it('getFishtankItems 应获取鱼塘内商品', async () => {
      await secondhandApi.getFishtankItems('ft001', 2, 15)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand/fishtanks/ft001/items',
        params: { page: 2, size: 15 },
      })
    })

    it('createDelivery 应创建跑腿配送', async () => {
      await secondhandApi.createDelivery('sh001', '北门', 5)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand/sh001/delivery',
        method: 'POST',
        data: { deliveryAddress: '北门', deliveryFee: 5 },
      })
    })

    it('getPickupPoints 应获取自提点列表', async () => {
      await secondhandApi.getPickupPoints(1)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand/pickup-points',
        params: { schoolId: 1 },
      })
    })

    it('setPickupPoint 应设置自提点', async () => {
      await secondhandApi.setPickupPoint('sh001', 'pp001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand/sh001/pickup-point',
        method: 'PUT',
        params: { pickupPointId: 'pp001' },
      })
    })

    it('getPriceSuggestion 应获取定价建议', async () => {
      await secondhandApi.getPriceSuggestion('phone', 1)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand/price-suggestion',
        params: { orderKind: 'phone', schoolId: 1 },
      })
    })

    it('bump 应擦亮商品', async () => {
      await secondhandApi.bump('sh001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand/sh001/bump',
        method: 'PUT',
      })
    })

    it('recommend 应获取推荐商品', async () => {
      await secondhandApi.recommend(1, 20)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand/recommend',
        params: { schoolId: 1, size: 20 },
      })
    })

    it('income 应获取收入明细', async () => {
      await secondhandApi.income(1, 10)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand/income',
        params: { page: 1, size: 10 },
      })
    })

    it('spending 应获取支出明细', async () => {
      await secondhandApi.spending(2, 20)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand/spending',
        params: { page: 2, size: 20 },
      })
    })
  })

  describe('secondhandChatApi 补充方法', () => {
    it('sendOffer 应发送出价（V3-R2-1: content 由后端构造，客户端仅传金额/商品）', async () => {
      await secondhandChatApi.sendOffer('u002', 50, 'sh001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand-chat/offer',
        method: 'POST',
        data: { receiverId: 'u002', messageContent: '', offerPrice: 50, itemId: 'sh001' },
      })
    })

    it('sendOffer 备注仅作占位透传', async () => {
      await secondhandChatApi.sendOffer('u002', 50, 'sh001', '出价50')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand-chat/offer',
        method: 'POST',
        data: { receiverId: 'u002', messageContent: '出价50', offerPrice: 50, itemId: 'sh001' },
      })
    })

    it('acceptOffer 应接受出价并改价', async () => {
      await secondhandChatApi.acceptOffer('chat001', 45, 'sh001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand-chat/offer/accept/chat001',
        method: 'PUT',
        params: { newPrice: 45, itemId: 'sh001' },
      })
    })

    it('sendItemCard 应发送商品卡片', async () => {
      await secondhandChatApi.sendItemCard('u002', 'sh001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand-chat/item-card',
        method: 'POST',
        params: { receiverId: 'u002', itemId: 'sh001' },
      })
    })
  })
})
