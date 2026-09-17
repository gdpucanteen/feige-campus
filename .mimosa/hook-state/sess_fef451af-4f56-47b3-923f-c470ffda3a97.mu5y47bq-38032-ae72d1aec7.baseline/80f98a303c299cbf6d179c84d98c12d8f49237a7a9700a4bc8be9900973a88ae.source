import { describe, expect, it } from 'vitest'
import { REMIND_ROUTES, resolveRemindRoute } from './remind-route'

/** P0-4: 两页（message/notification）共用的通知跳转映射 */
describe('resolveRemindRoute', () => {
  it('type=1 私信: 有 fromUserId 直达聊天页，缺失回落会话列表', () => {
    expect(resolveRemindRoute({ type: 1, relateId: 'chat1', fromUserId: 'u1' }))
      .toBe(`${REMIND_ROUTES.CHAT}?userId=u1`)
    expect(resolveRemindRoute({ type: 1, relateId: 'chat1' }))
      .toBe(REMIND_ROUTES.CHAT_LIST)
  })

  it('type=2/3 点赞与评论: relateId(内容ID) 直达帖子详情', () => {
    expect(resolveRemindRoute({ type: 2, relateId: 'c1', fromUserId: 'u1' }))
      .toBe(`${REMIND_ROUTES.CONTENT_DETAIL}?id=c1`)
    expect(resolveRemindRoute({ type: 3, relateId: 'c2' }))
      .toBe(`${REMIND_ROUTES.CONTENT_DETAIL}?id=c2`)
  })

  it('type=2/3 缺 relateId 时不跳转（不猜目标）', () => {
    expect(resolveRemindRoute({ type: 2 })).toBeNull()
    expect(resolveRemindRoute({ type: 3 })).toBeNull()
  })

  it('type=4 关注: 直达对方个人主页；缺 fromUserId 不跳转', () => {
    expect(resolveRemindRoute({ type: 4, relateId: 'u1', fromUserId: 'u2' }))
      .toBe(`${REMIND_ROUTES.USER_HOME}?userId=u2`)
    expect(resolveRemindRoute({ type: 4 })).toBeNull()
  })

  it('type=5 订单状态: relateId(二手商品ID) 直达二手详情页（P2-9.4 降价提醒）', () => {
    expect(resolveRemindRoute({ type: 5, relateId: 'sh1' }))
      .toBe(`${REMIND_ROUTES.SECONDHAND_DETAIL}?itemId=sh1`)
    expect(resolveRemindRoute({ type: 5 })).toBeNull()
  })

  it('type=6 支付结果: 无统一订单详情页，不跳转（仅标记已读）', () => {
    expect(resolveRemindRoute({ type: 6, relateId: 'order1' })).toBeNull()
  })

  it('type=7 @提及/系统: 有 relateId 直达帖子详情', () => {
    expect(resolveRemindRoute({ type: 7, relateId: 'c3', fromUserId: 'u1' }))
      .toBe(`${REMIND_ROUTES.CONTENT_DETAIL}?id=c3`)
  })

  it('type=8 跑腿: 回落跑腿"我的订单"列表页', () => {
    expect(resolveRemindRoute({ type: 8, relateId: 'rider1' }))
      .toBe(REMIND_ROUTES.ERRAND_MY_ORDERS)
  })

  it('未知类型不跳转', () => {
    expect(resolveRemindRoute({ type: 99, relateId: 'x' })).toBeNull()
    expect(resolveRemindRoute({} as { type: number })).toBeNull()
  })
})
