import Taro from '@tarojs/taro'

/**
 * 微信小程序订阅消息授权工具（V111 渠道配置的客户端侧配套）。
 *
 * 背景：后端 NotificationDelivery 已带 route 字段、推送配置表（V111，每个 kind 的模板 ID
 * 可在管理端配置）。本模块把 `Taro.requestSubscribeMessage` 包成一个"绝不阻塞主流程"的
 * 触发点：关键业务动作成功后静默调起一次授权窗口，用户接受/拒绝/失败都不影响已经成功的业务。
 *
 * 模板 ID 来源：后端渠道配置端点 `GET /api/v2/admin/notification-channels` 是管理员接口，
 * 小程序用户端没有可读的配置读取端点。这里先用本地常量占位——值为空串表示"该渠道未配置模板"，
 * 触发时静默跳过、不弹窗。等后端补一个用户可读的公开配置端点（返回各 kind 的 subscribeTemplateId）
 * 后，把 SUBSCRIBE_TEMPLATE_IDS 的取值换成运行时拉取即可，调用点不变。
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
 * 本地模板 ID 占位表。空串 = 该渠道未配置，requestSubscribe 静默跳过不弹窗。
 * TODO(backend): 等用户可读的渠道配置端点上线后改为运行时拉取，不要硬编码真实模板 ID。
 */
const SUBSCRIBE_TEMPLATE_IDS: Readonly<Record<SubscribeKind, string>> = {
  SOCIAL_COMMENT: '',
  TRADE_ORDER: '',
  ERRAND_ACCEPTED: '',
  SOCIAL_INTERACTION: '',
}

export interface SubscribeRequestResult {
  /** 用户点"允许"的类型（模板 ID 已配置且 accept）。 */
  accepted: SubscribeKind[]
  /** 用户拒绝/关闭弹窗/渠道未配置的类型（静默，不 toast）。 */
  rejected: SubscribeKind[]
}

const EMPTY_RESULT: SubscribeRequestResult = { accepted: [], rejected: [] }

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

  // 只对"已配置模板 ID"的类型真正弹窗；未配置的归到 rejected（事实：本次没拿到授权）。
  const configured: Array<{ kind: SubscribeKind; templateId: string }> = []
  const rejected: SubscribeKind[] = []
  for (const kind of kinds) {
    const templateId = SUBSCRIBE_TEMPLATE_IDS[kind]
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
