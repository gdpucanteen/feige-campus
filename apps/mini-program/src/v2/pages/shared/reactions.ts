/**
 * 表态五档（论坛 B7）：与后端 reaction kind 枚举一一对应。
 * 详情页与 feed 共用同一份档位/文案/键位约定，UI 由 ReactionPanel.vue 承载。
 */
export type ReactionKind = 'LIKE' | 'AGREE' | 'INSIGHTFUL' | 'FUNNY' | 'SAD'

export const REACTIONS: ReadonlyArray<{ kind: ReactionKind; emoji: string; name: string }> = [
  { kind: 'LIKE', emoji: '❤️', name: '赞' },
  { kind: 'AGREE', emoji: '👍', name: '赞同' },
  { kind: 'INSIGHTFUL', emoji: '💡', name: '有料' },
  { kind: 'FUNNY', emoji: '😄', name: '乐了' },
  { kind: 'SAD', emoji: '😢', name: '心疼' },
]

/** 会话内反应表键位：契约无"我是否表态过"读端点，跨会话以服务端为准。 */
export function reactionKey(targetId: string, kind: ReactionKind): string {
  return `${targetId}:${kind}`
}
