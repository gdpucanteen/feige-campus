/**
 * 表态档位设置（论坛 B7-2）：reaction.publicKinds / reaction.primaryKind 的客户端消费面。
 *
 * 单飞加载 + 会话内缓存；端点失败按全默认降级——表态是核心互动，配置拉不到
 * 绝不能让面板/主按钮失效。档位值域以共享 REACTIONS 为唯一事实源，
 * 服务端下发的未知档位一律过滤（两端值域分叉时客户端不渲染未知键）。
 */
import { getForumSettingsClient } from '../../services/api/content'
import { REACTIONS, type ReactionKind } from './reactions'

const KIND_DOMAIN = REACTIONS.map((entry) => entry.kind)

export const DEFAULT_PUBLIC_KINDS: readonly ReactionKind[] = KIND_DOMAIN

export interface ReactionKindSettings {
  /** 面板可见档位（保序，即服务端 CSV 顺序） */
  publicKinds: ReactionKind[]
  /** 主按钮档（tap = 此档，长按弹面板选其余档） */
  primaryKind: ReactionKind
}

const DEFAULTS: ReactionKindSettings = { publicKinds: [...DEFAULT_PUBLIC_KINDS], primaryKind: 'LIKE' }

let cached: ReactionKindSettings | null = null
let inflight: Promise<ReactionKindSettings> | null = null

/** 同步取当前生效设置：未加载完成时返回全默认（渲染永不等待配置）。 */
export function reactionKindSettings(): ReactionKindSettings {
  return cached ?? { publicKinds: [...DEFAULT_PUBLIC_KINDS], primaryKind: 'LIKE' }
}

export function loadReactionKindSettings(): Promise<ReactionKindSettings> {
  if (cached) return Promise.resolve(cached)
  if (!inflight) {
    inflight = getForumSettingsClient()
      .then((res) => {
        const raw = String(res.values['reaction.publicKinds'] ?? '')
        const publicKinds = raw.split(',')
          .map((token) => token.trim())
          .filter((kind): kind is ReactionKind => (KIND_DOMAIN as string[]).includes(kind))
        const visible = publicKinds.length ? publicKinds : [...DEFAULT_PUBLIC_KINDS]
        const primaryRaw = String(res.values['reaction.primaryKind'] ?? '').trim()
        const primaryKind = (KIND_DOMAIN as string[]).includes(primaryRaw) && visible.includes(primaryRaw as ReactionKind)
          ? primaryRaw as ReactionKind
          : visible[0]
        cached = { publicKinds: visible, primaryKind }
        return cached
      })
      .catch(() => {
        // 拉取失败不写缓存（论坛审查 2026-10-12 P3-7）：此前把默认值写进 cached 后整个会话永不重试，
        // 一次瞬时故障会让面板/主按钮永久停留在默认档位。这里只对本次调用降级，并清掉 inflight 让下一次
        // 调用重新拉取；reactionKindSettings() 的 `cached ?? 默认` 兜底保证本次渲染照常。
        inflight = null
        return { ...DEFAULTS, publicKinds: [...DEFAULT_PUBLIC_KINDS] }
      })
  }
  return inflight
}

/** 测试隔离用：清空会话内缓存（生产代码不得调用）。 */
export function resetReactionKindSettings(): void {
  cached = null
  inflight = null
}
