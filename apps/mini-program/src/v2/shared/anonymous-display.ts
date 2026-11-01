/**
 * 匿名/实名作者的统一展示口径（匿名功能 §3.4/§4.6：守卫统一到共享 helper）。
 *
 * 单一事实源是契约 {@link AuthorSnapshotPublic}：
 *  - `anonymous`/`masked` → 展示层按"匿名"处理（masked 是访问策略脱敏，authorId 同样
 *    是别名不可互动，与详情页既有 isAnonymousAuthor 口径一致）；
 *  - `anonymousName` → persona 昵称；**缺席时回落 i18n 文案（"匿名同学"），绝不回落
 *    真实 handle**（存量数据旧服务端未下发 persona 的兜底）；
 *  - `anonymousAvatar` → 契约枚举 key，经 {@link ./anonymous-avatars} 映射到打包内
 *    png；未知/缺席 → null，调用方回落字母头像（匿名回落"匿"）；
 *  - `ownedByViewer`（Content/Comment 顶层，不在快照上）→ "是否本人内容"由页面判，
 *    本模块只管"作者长什么样、能不能互动"。
 *
 * i18n 约定（定案）：本模块**只返回结构化结果与资产映射**，不持有 t()——文案一律由
 * 调用方用既有 i18n key 渲染后经 {@link AuthorDisplayLabels} 传入。页面侧在模板/
 * computed 里现取 t() 传参，语言切换保持响应式。
 */
import type { components } from '@api-schema'
import { anonymousAvatarSrcByKey } from './anonymous-avatars'

export type AuthorSnapshotPublic = components['schemas']['AuthorSnapshotPublic']

/** 调用方传入的文案（全部来自既有 i18n key，见各页面包装函数）。 */
export interface AuthorDisplayLabels {
  /** 匿名 persona 缺席时的回落名：`mini.tpl.anonymous-classmate`（"匿名同学"）。 */
  anonymousFallbackName: string
  /** 非匿名作者 handle 缺席时的占位名：`mini.common.campusClassmate`（"校园同学"）。 */
  unknownName: string
  /** 匿名头像缺席时的首字母占位：`mini.tpl.avatar-fallback-anonymous`（"匿"）。 */
  anonymousFallbackInitial: string
  /** 实名作者无 handle 时的首字母占位：`mini.tpl.avatar-fallback`（"同"）。 */
  initialFallback: string
}

/** 统一展示出口：作者行/转发引用块/串文链/海报共用同一份判定。 */
export interface AuthorDisplay {
  /** 展示名：匿名 → persona 名（缺席回落"匿名同学"，绝不回落 handle）；实名 → handle。 */
  name: string
  /** 头像图 URL：匿名 → 本地卡通 png；实名 → avatarUrl；都无 → null（回落 initial）。 */
  avatarSrc: string | null
  /** 字母头像兜底：匿名无图 → "匿"；实名 → handle 首字母大写。avatarSrc 非 null 时忽略。 */
  initial: string
  isAnonymous: boolean
  /** 点头像/昵称可否进主页/关注/私信：匿名（含 masked）一律 false。 */
  canInteract: boolean
}

/**
 * 匿名或脱敏作者：authorId 是稳定别名而非真实用户 ID。
 * 判定只认契约布尔（anonymous/masked），不用 anonymousName 的在场性反推——
 * 那会把"服务端多下发了一个字段"误当身份信号。
 */
export function isAnonymousAuthor(author?: AuthorSnapshotPublic | null): boolean {
  return Boolean(author && (author.anonymous || author.masked))
}

/**
 * 匿名 persona 昵称：anonymousName 优先，回落调用方传入的 i18n 文案（"匿名同学"）。
 * 回落场景：后端未下发 persona（存量匿名数据/旧服务端）。回落名**只用于展示**，
 * 绝不回落真实 handle；对非匿名作者恒返回回落文案（防误用泄漏 handle）。
 */
export function anonymousNameOf(author?: AuthorSnapshotPublic | null, fallbackName = ''): string {
  if (!isAnonymousAuthor(author)) return fallbackName
  return author?.anonymousName || fallbackName
}

/**
 * 匿名 persona 头像：契约枚举 key → 本地 png URL；非匿名/未知/缺席 → null
 * （调用方回落字母头像，匿名场景回落"匿"）。
 */
export function anonymousAvatarSrcOf(author?: AuthorSnapshotPublic | null): string | null {
  if (!isAnonymousAuthor(author)) return null
  return anonymousAvatarSrcByKey(author?.anonymousAvatar)
}

/**
 * 点头像/昵称能否进主页/关注/私信：匿名或 masked（authorId 是别名）→ false，
 * 实名按 authorId 在场。feed 的 canOpenAuthor、详情页的 authorInteractable、
 * 评论的 commentAuthorInteractable 都收口到这里。
 */
export function canInteractWithAuthor(author?: AuthorSnapshotPublic | null): boolean {
  return Boolean(author && !isAnonymousAuthor(author) && author.authorId)
}

/**
 * 统一出口：作者行渲染只需要这一个函数。
 * 匿名 → persona 名 + 卡通头像 + canInteract=false；实名 → handle + avatarUrl/首字母。
 * labels 必传：文案键由调用方决定是页面的显式责任，漏传在 type-check 就该报错，
 * 而不是在界面上静默渲染成空名。
 */
export function authorDisplay(author: AuthorSnapshotPublic | null | undefined, labels: AuthorDisplayLabels): AuthorDisplay {
  // 作者缺席（注销/身份域读不到/旧数据）：按"不可识别"处理——占位用匿名回落文案（"匿名
  // 同学"+"匿"），绝不呈现成可识别的实名同学，也没有互动入口；但不标 isAnonymous
  // （缺席 ≠ 匿名，不渲染「匿名」角标，避免把数据缺席说成作者选择匿名）。
  if (!author) {
    return {
      name: labels.anonymousFallbackName,
      avatarSrc: null,
      initial: labels.anonymousFallbackInitial,
      isAnonymous: false,
      canInteract: false,
    }
  }
  if (isAnonymousAuthor(author)) {
    const avatarSrc = anonymousAvatarSrcOf(author)
    return {
      name: anonymousNameOf(author, labels.anonymousFallbackName),
      avatarSrc,
      initial: avatarSrc ? '' : labels.anonymousFallbackInitial,
      isAnonymous: true,
      canInteract: false,
    }
  }
  const handle = author?.handle || ''
  return {
    name: handle || labels.unknownName,
    avatarSrc: author?.avatarUrl || null,
    initial: (handle || labels.initialFallback).slice(0, 1).toUpperCase(),
    isAnonymous: false,
    canInteract: Boolean(author?.authorId),
  }
}
