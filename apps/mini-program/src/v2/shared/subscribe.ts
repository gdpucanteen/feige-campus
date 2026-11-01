import Taro from '@tarojs/taro'
import { listNotificationSubscriptions } from '../services/api/content'

/**
 * 微信小程序订阅消息授权工具（V111 渠道配置的客户端侧配套）。
 *
 * 背景：后端 NotificationDelivery 已带 route 字段、推送配置表（V111，每个 kind 的模板 ID
 * 可在管理端配置）。本模块把 `Taro.requestSubscribeMessage` 包成一个"绝不阻塞主流程"的
 * 触发点：关键业务动作成功后静默调起一次授权窗口，用户接受/拒绝/失败都不影响已经成功的业务。
 *
 * 模板 ID 来源（M2-2）：`GET /api/v2/notification-subscriptions` 下发"订阅渠道已启用且模板非空"
 * 的 kind；此前这里是一张空串占位表，管理端填了模板也不会生效。未配置时静默跳过、不弹窗。
 *
 * 微信订阅消息是"一次性授权"：每 accept 一次只能下发一条。所以我们在关键动作成功后触发，
 * 而不是常驻弹窗；订阅管理页提供"重新授权"入口。
 */

/**
 * 订阅类型键，与后端 AdminNotificationChannelConfig.kind 对齐。
 * - SOCIAL_COMMENT：评论/回复提醒（发帖、评论成功后触发）
 * - TRADE_ORDER：二手订单状态提醒（下单成功后触发）
 * - ERRAND_ACCEPTED：跑腿订单/接单提醒（发跑腿单、骑手接单成功后触发）
 * - SOCIAL_INTERACTION：点赞/关注互动提醒（低频，仅订阅管理页手动授权，不自动触发）
 */
export type SubscribeKind = 'SOCIAL_COMMENT' | 'TRADE_ORDER' | 'ERRAND_ACCEPTED' | 'SOCIAL_INTERACTION'

/**
 * 已移除本地模板 ID 占位表：模板 ID 一律由服务端渠道配置下发（见 subscribeTemplateIds）。
 */

export interface SubscribeRequestResult {
  /** 用户点"允许"的类型（模板 ID 已配置且 accept）。 */
  accepted: SubscribeKind[]
  /** 用户拒绝/关闭弹窗/渠道未配置的类型（静默，不 toast）。 */
  rejected: SubscribeKind[]
}

const EMPTY_RESULT: SubscribeRequestResult = { accepted: [], rejected: [] }

/**
 * 运行时模板 ID 表：来自 `GET /api/v2/notification-subscriptions`（管理端配置的
 * notification_channel_config 中"订阅渠道已启用且模板非空"的 kind）。
 *
 * 一次会话只拉一次；失败不缓存（下次关键动作再试），且绝不影响已经成功的业务动作。
 * 模板 ID 是微信分配的公开标识；appsecret 与用户数据不在该端点。
 */
let templateCache: Record<string, string> | null = null
let templateInflight: Promise<Record<string, string>> | null = null

export async function subscribeTemplateIds(): Promise<Record<string, string>> {
  if (templateCache !== null) return templateCache
  if (templateInflight) return templateInflight
  // 订阅授权是业务动作后的增益步骤：模块被部分替身（测试/渐进装配）时按"未配置"处理，
  // 绝不让一个缺失的导出变成未处理拒绝，更不阻断已经成功的发帖/下单。
  let request: Promise<{ items?: Array<{ kind: string; subscribeTemplateId: string }> }>
  try {
    request = listNotificationSubscriptions()
  } catch {
    request = Promise.resolve({ items: [] })
  }
  templateInflight = request
    .then((response) => {
      const table: Record<string, string> = {}
      for (const item of response.items ?? []) {
        if (item.kind && item.subscribeTemplateId) table[item.kind] = item.subscribeTemplateId
      }
      templateCache = table
      return table
    })
    .catch(() => ({}))
    .finally(() => {
      templateInflight = null
    })
  return templateInflight
}

/**
 * 请求一次订阅消息授权。
 *
 * 设计原则：
 *  - 未配置模板 ID 的类型不弹窗（静默跳过）；
 *  - 用户拒绝/关闭弹窗/接口报错都不抛、不 toast——业务动作已经成功，订阅授权是附属增益；
 *  - H5/测试环境没有 requestSubscribeMessage 时直接返回空结果。
 *
 * @param kinds 要请求授权的订阅类型
 * @returns 哪些被 accept、哪些被拒绝（拒绝包含"未配置/失败"，调用方无需再分支）
 */
export async function requestSubscribe(kinds: readonly SubscribeKind[]): Promise<SubscribeRequestResult> {
  if (!kinds || kinds.length === 0) return EMPTY_RESULT

  const templateIds = await subscribeTemplateIds()
  // 只对"已配置模板 ID"的类型真正弹窗；未配置的归到 rejected（事实：本次没拿到授权）。
  const configured: Array<{ kind: SubscribeKind; templateId: string }> = []
  const rejected: SubscribeKind[] = []
  for (const kind of kinds) {
    const templateId = templateIds[kind]
    if (templateId) configured.push({ kind, templateId })
    else rejected.push(kind)
  }
  if (configured.length === 0) return { accepted: [], rejected }

  // 非 weapp 宿主（H5/测试）没有 requestSubscribeMessage：不报错，视为未授权。
  const api = (Taro as unknown as { requestSubscribeMessage?: (options: { tmplIds: string[] }) => Promise<Record<string, string>> }).requestSubscribeMessage
  if (typeof api !== 'function') return { accepted: [], rejected: [...rejected, ...configured.map((c) => c.kind)] }

  try {
    const res = await api({ tmplIds: configured.map((c) => c.templateId) })
    const accepted: SubscribeKind[] = []
    for (const { kind, templateId } of configured) {
      const state = res?.[templateId]
      // 微信：accept=允许；reject/ban/不允许 都算未拿到授权
      if (state === 'accept') accepted.push(kind)
      else rejected.push(kind)
    }
    return { accepted, rejected }
  } catch {
    // 弹窗被系统拦截/接口失败：不阻塞主流程，全部归为未授权。
    return { accepted: [], rejected: [...rejected, ...configured.map((c) => c.kind)] }
  }
}

/** 订阅管理页展示用：列出全部可授权类型（顺序即展示顺序）。 */
export const ALL_SUBSCRIBE_KINDS: readonly SubscribeKind[] = [
  'SOCIAL_COMMENT',
  'TRADE_ORDER',
  'ERRAND_ACCEPTED',
  'SOCIAL_INTERACTION',
]
