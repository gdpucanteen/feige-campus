/**
 * P1-3: 跑腿订单时间线构建 单元测试
 * P1-5: 跑腿单分享标题 单元测试
 */
import { describe, it, expect } from 'vitest'
import { buildErrandTimeline, buildErrandShareTitle } from './timeline'

const FULL = {
  orderState: 5,
  createTime: '2026-09-01 10:00:00',
  startTime: '2026-09-01 10:10:00',
  finishTime: '2026-09-01 11:00:00',
}

describe('buildErrandTimeline', () => {
  it('已完成订单: 四节点全部点亮，时间对齐实体字段', () => {
    const nodes = buildErrandTimeline(FULL)
    expect(nodes.map((n) => n.key)).toEqual(['publish', 'pay', 'accept', 'finish'])
    expect(nodes.map((n) => n.done)).toEqual([true, true, true, true])
    expect(nodes[0].time).toBe('2026-09-01 10:00:00')
    expect(nodes[2].time).toBe('2026-09-01 10:10:00')
    expect(nodes[3].time).toBe('2026-09-01 11:00:00')
  })

  it('支付节点无独立时间字段，恒显示 null（页面渲染 "—"）', () => {
    const nodes = buildErrandTimeline(FULL)
    expect(nodes[1].time).toBeNull()
  })

  it('待支付订单: 仅发布节点点亮，缺失时间显示 null', () => {
    const nodes = buildErrandTimeline({ orderState: 0, createTime: '2026-09-01 10:00:00' })
    expect(nodes.map((n) => n.done)).toEqual([true, false, false, false])
    expect(nodes[1].time).toBeNull()
    expect(nodes[2].time).toBeNull()
    expect(nodes[3].time).toBeNull()
  })

  it('已支付未接单: 发布/支付点亮，接单/完成未点亮', () => {
    const nodes = buildErrandTimeline({ orderState: 1, createTime: '2026-09-01 10:00:00' })
    expect(nodes.map((n) => n.done)).toEqual([true, true, false, false])
  })

  it('已接单: startTime 存在则接单节点时间对齐', () => {
    // 不带 finishTime 的进行中订单
    const nodes = buildErrandTimeline({
      orderState: 2,
      createTime: FULL.createTime,
      startTime: FULL.startTime,
    })
    expect(nodes.map((n) => n.done)).toEqual([true, true, true, false])
    expect(nodes[2].time).toBe('2026-09-01 10:10:00')
  })

  it('完成后申诉又回退/带 finishTime 的订单: finishTime 存在即点亮完成节点', () => {
    const nodes = buildErrandTimeline({ ...FULL, orderState: 2 })
    expect(nodes[3].done).toBe(true)
    expect(nodes[3].time).toBe('2026-09-01 11:00:00')
  })

  it('申诉中订单: 发布/支付/接单点亮，完成不点亮', () => {
    const nodes = buildErrandTimeline({ orderState: 7, startTime: '2026-09-01 10:10:00' })
    expect(nodes.map((n) => n.done)).toEqual([true, true, true, false])
  })

  it('已取消订单: 支付节点不点亮（无法推断是否支付过）', () => {
    const nodes = buildErrandTimeline({ orderState: 10, createTime: '2026-09-01 10:00:00', startTime: 'x' })
    expect(nodes[1].done).toBe(false)
    expect(nodes[0].done).toBe(true)
  })

  it('字段缺失时间点应显示 null 而非报错', () => {
    const nodes = buildErrandTimeline({ orderState: 5 })
    expect(nodes[0].time).toBeNull()
    expect(nodes[2].time).toBeNull()
    expect(nodes[3].time).toBeNull()
    expect(nodes[3].done).toBe(true) // 状态已完成即点亮，时间显示 "—"
  })
})

describe('buildErrandShareTitle', () => {
  it('无数据应返回兜底标题', () => {
    expect(buildErrandShareTitle(null)).toBe('肥哥校园 · 跑腿订单')
  })
  it('应带订单摘要与金额', () => {
    expect(buildErrandShareTitle({ orderTitle: '代取快递', orderCost: 3.5 })).toBe('【跑腿】代取快递 ¥3.5')
  })
  it('金额为0/缺失时只带标题', () => {
    expect(buildErrandShareTitle({ orderTitle: '代取快递' })).toBe('【跑腿】代取快递')
    expect(buildErrandShareTitle({ orderTitle: '代取快递', orderCost: 0 })).toBe('【跑腿】代取快递')
  })
  it('超长标题应截断到20字', () => {
    const title = buildErrandShareTitle({ orderTitle: '长'.repeat(25), orderCost: 2 })
    expect(title).toBe(`【跑腿】${'长'.repeat(20)}… ¥2`)
  })
})
