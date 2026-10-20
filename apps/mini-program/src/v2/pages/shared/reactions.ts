import { t } from '../../i18n'

/**
 * 表态五档（论坛 B7）：与后端 reaction kind 枚举一一对应。
 * 详情页与 feed 共用同一份档位/文案/键位约定，UI 由 ReactionPanel.vue 承载。
 * 文案走 `mini.enums.reaction.*`（R-12 第六批），emoji 与键位保持不变。
 */
export type ReactionKind = 'LIKE' | 'AGREE' | 'INSIGHTFUL' | 'FUNNY' | 'SAD'

export const REACTIONS: ReadonlyArray<{ kind: ReactionKind; emoji: string }> = [
  { kind: 'LIKE', emoji: '❤️' },
  { kind: 'AGREE', emoji: '👍' },
  { kind: 'INSIGHTFUL', emoji: '💡' },
  { kind: 'FUNNY', emoji: '😄' },
  { kind: 'SAD', emoji: '😢' },
]

/** 档位 → 展示名（调用期取文案，语言切换后即时生效）。 */
export function reactionName(kind: ReactionKind): string {
  return t(`mini.enums.reaction.${kind.toLowerCase()}`)
}

/** 会话内反应表键位：契约无"我是否表态过"读端点，跨会话以服务端为准。 */
export function reactionKey(targetId: string, kind: ReactionKind): string {
  return `${targetId}:${kind}`
}
