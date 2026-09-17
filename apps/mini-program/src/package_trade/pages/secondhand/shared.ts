import { ossImage } from '@/utils/ossImage'

/**
 * 二手模块共享工具 — P0-1 多图裂图修复 + 通用展示工具
 *
 * 背景（审查报告 P0-1）：发布端将多图 JSON.stringify 后存入 orderImg 单字段，
 * 渲染端必须统一经 parseOrderImgs 解析（JSON 数组串→数组；单 URL→单元素；空值→空数组）。
 * 发布端存储格式保持不变（单图=URL，多图=JSON 数组串）。
 */

/** 解析 orderImg 字段为图片 URL 数组（兼容 单 URL / JSON 数组串 / JSON 字符串标量 / 空值 / 脏数据） */
export function parseOrderImgs(orderImg?: string | null): string[] {
  if (typeof orderImg !== 'string') return []
  const raw = orderImg.trim()
  if (!raw) return []
  // 以 [ 或 " 开头才可能是 JSON 结构（数组串 / 双重编码的字符串标量），其余按单 URL
  if (!raw.startsWith('[') && !raw.startsWith('"')) {
    return [raw]
  }
  try {
    const parsed: unknown = JSON.parse(raw)
    if (Array.isArray(parsed)) {
      return parsed.filter((u): u is string => typeof u === 'string' && u.trim().length > 0).map(u => u.trim())
    }
    // JSON.parse 得到字符串（如 '"http://..."'）或其它标量
    if (typeof parsed === 'string' && parsed.trim()) return [parsed.trim()]
    return []
  } catch {
    // 非法 JSON：按单 URL 兜底
    return [raw]
  }
}

/** 取商品首图（列表卡/推荐卡用），无图返回空串（渲染端显示占位）。
 *  V58: 统一追加 OSS 压缩参数（列表卡 300px），降低商品图流量与解码开销 */
export function firstOrderImg(orderImg?: string | null): string {
  return ossImage(parseOrderImgs(orderImg)[0] || '', 300, 300)
}

/** 价格格式化（两位小数），非法输入返回 0.00 */
export function formatPrice(price: number | string | null | undefined): string {
  if (price === null || price === undefined) return '0.00'
  const n = typeof price === 'string' ? parseFloat(price) : price
  if (typeof n !== 'number' || Number.isNaN(n)) return '0.00'
  return n.toFixed(2)
}

/**
 * 发布时间相对化：刚刚 / N分钟前 / N小时前 / N天前 / YYYY-MM-DD
 * translate 可选，用于 i18n 单元词（"分钟前"等）
 */
export function formatRelativeTime(
  time?: string | null,
  translate?: (s: string) => string,
  now: number = Date.now(),
): string {
  if (!time) return ''
  // 兼容 "yyyy-MM-dd HH:mm:ss"（iOS Date 解析需要 T 分隔）
  const normalized = time.replace(' ', 'T')
  const ts = new Date(normalized).getTime()
  if (Number.isNaN(ts)) return ''
  const t = translate || ((s: string) => s)
  const diff = now - ts
  if (diff < 0) return ''
  const minute = 60 * 1000
  const hour = 60 * minute
  const day = 24 * hour
  if (diff < minute) return t('刚刚')
  if (diff < hour) return `${Math.floor(diff / minute)}${t('分钟前')}`
  if (diff < day) return `${Math.floor(diff / hour)}${t('小时前')}`
  if (diff < 7 * day) return `${Math.floor(diff / day)}${t('天前')}`
  const d = new Date(ts)
  const pad = (n: number) => (n < 10 ? `0${n}` : `${n}`)
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`
}

/** 成色文案（与后端 conditionLevel 0-3 对齐），未知档位返回空串 */
export function conditionLabel(level: number | null | undefined): string {
  if (level === null || level === undefined) return ''
  const map: Record<number, string> = { 0: '全新', 1: '几乎全新', 2: '轻微使用', 3: '明显使用' }
  return map[level] || ''
}

/**
 * P0-5: 发布前本地违禁词预检（词表副本对齐后端 SecondhandServiceImpl#detectProhibitedItems）
 * 命中返回原因，未命中返回 null。仅作即时提示，后端校验仍为准。
 */
const PROHIBITED_ITEMS = [
  '电动车电池', '锂电池', '蓄电池', '药品', '处方药', '医保卡',
  '代考', '代写', '论文代写', '作弊', '替考',
  '活体', '宠物', '枪支', '管制刀具', '爆炸物',
  '假证', '假学历', '伪造', '假钞',
  '烟草', '电子烟', '酒精', '白酒',
]

export function detectProhibitedWords(title?: string | null, content?: string | null): string | null {
  const text = `${title || ''} ${content || ''}`.toLowerCase()
  for (const item of PROHIBITED_ITEMS) {
    if (text.includes(item.toLowerCase())) return item
  }
  return null
}
