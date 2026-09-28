import type { BlockData, BlockType, PageSchema } from '@feige/page-renderer-schema'
import { BLOCK_DEFAULTS, getBlockDefaults, parsePageSchema } from '@feige/page-renderer-schema'

export type EditorScope = 'global' | 'page' | 'block'
export type EditorDevice = 'mobile' | 'tablet' | 'desktop'
export type DraftStatus = 'clean' | 'dirty' | 'saving' | 'local-only' | 'conflict'
export type EditablePropKind = 'text' | 'number' | 'color' | 'boolean'
export type EditablePropGroup = 'content' | 'style' | 'behavior'

export interface GlobalDesignTokens {
  primaryColor: string
  accentColor: string
  surfaceColor: string
  pageBackground: string
  radius: number
  density: 'comfortable' | 'compact'
  fontFamily: string
}

export interface EditorDocument {
  global: GlobalDesignTokens
  pages: Record<string, PageSchema>
}

export interface EditorSnapshot {
  id: string
  createdAt: string
  label: string
  document: EditorDocument
}

export interface EditableProp {
  key: string
  label: string
  kind: EditablePropKind
  group: EditablePropGroup
}

export const DEFAULT_GLOBAL_TOKENS: GlobalDesignTokens = {
  primaryColor: '#4f46e5',
  accentColor: '#ec4899',
  surfaceColor: '#ffffff',
  pageBackground: '#f5f6fa',
  radius: 16,
  density: 'comfortable',
  fontFamily: 'Inter, -apple-system, BlinkMacSystemFont, "Segoe UI", sans-serif',
}

export const DEFAULT_PAGE_KEY = 'home'
export const DOCUMENT_STORAGE_KEY = 'document'
export const SNAPSHOTS_STORAGE_KEY = 'snapshots'
const EDITOR_STORAGE_PREFIX = 'feige-admin-page-editor:'
const RESERVED_PROP_KEYS = new Set(['id', 'children', 'items', 'list', 'tabs', 'images', 'actions'])
const PROP_LABELS: Record<string, string> = {
  text: '文本',
  content: '内容',
  title: '标题',
  subtitle: '副标题',
  subTitle: '副标题',
  description: '描述',
  label: '标签',
  columns: '列数',
  fontSize: '字号',
  color: '文字颜色',
  bgColor: '背景颜色',
  accentColor: '强调色',
  textColor: '文字颜色',
  borderColor: '边框颜色',
  showTitle: '显示标题',
  showAuthor: '显示作者',
  showStats: '显示数据',
  visible: '显示',
  _hidden: '隐藏',
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return Boolean(value) && typeof value === 'object' && !Array.isArray(value)
}

function safeColor(value: unknown, fallback: string): string {
  return typeof value === 'string' && (/^#([0-9a-f]{3,8})$/i.test(value) || /^rgba?\(/i.test(value)) ? value : fallback
}

function safeNumber(value: unknown, fallback: number, min: number, max: number): number {
  return typeof value === 'number' && Number.isFinite(value) ? Math.min(max, Math.max(min, value)) : fallback
}

function normalizeGlobalTokens(input: unknown): GlobalDesignTokens {
  const raw = isRecord(input) ? input : {}
  return {
    primaryColor: safeColor(raw.primaryColor, DEFAULT_GLOBAL_TOKENS.primaryColor),
    accentColor: safeColor(raw.accentColor, DEFAULT_GLOBAL_TOKENS.accentColor),
    surfaceColor: safeColor(raw.surfaceColor, DEFAULT_GLOBAL_TOKENS.surfaceColor),
    pageBackground: safeColor(raw.pageBackground, DEFAULT_GLOBAL_TOKENS.pageBackground),
    radius: safeNumber(raw.radius, DEFAULT_GLOBAL_TOKENS.radius, 0, 40),
    density: raw.density === 'compact' ? 'compact' : 'comfortable',
    fontFamily: typeof raw.fontFamily === 'string' && raw.fontFamily.trim() ? raw.fontFamily : DEFAULT_GLOBAL_TOKENS.fontFamily,
  }
}

export function createInitialPage(): PageSchema {
  return {
    schemaVersion: 1,
    settings: {
      navTitle: '校园首页',
      bgColor: '#f5f6fa',
      accentColor: '#4f46e5',
    },
    blocks: [
      {
        id: 'hero-title',
        type: 'title',
        props: {
          content: '连接校园生活',
          subTitle: '让每一次发现、交易与互助都更简单',
        },
      },
      {
        id: 'home-feed',
        type: 'post-list',
        props: {
          title: '校园动态',
          layout: 'list',
          showAuthor: true,
          showStats: true,
        },
      },
      {
        id: 'quick-actions',
        type: 'grid',
        props: {
          title: '快捷服务',
          columns: 4,
          bgColor: '#ffffff',
        },
      },
    ],
  }
}

export function createInitialDocument(): EditorDocument {
  return {
    global: { ...DEFAULT_GLOBAL_TOKENS },
    pages: { [DEFAULT_PAGE_KEY]: createInitialPage() },
  }
}

export function cloneDocument(document: EditorDocument): EditorDocument {
  return JSON.parse(JSON.stringify(document)) as EditorDocument
}

export function normalizeDocument(input: unknown): EditorDocument {
  const raw = isRecord(input) ? input : {}
  const pages: Record<string, PageSchema> = {}
  const rawPages = isRecord(raw.pages) ? raw.pages : {}

  for (const [key, value] of Object.entries(rawPages)) {
    const normalizedKey = key.trim().toLowerCase().replace(/[^a-z0-9-_]/g, '-')
    const parsed = parsePageSchema(value)
    if (normalizedKey && parsed.ok && parsed.schema) pages[normalizedKey] = parsed.schema
  }

  if (!Object.keys(pages).length) pages[DEFAULT_PAGE_KEY] = createInitialPage()

  return {
    global: normalizeGlobalTokens(raw.global),
    pages,
  }
}

export function createBlock(type: BlockType): BlockData {
  const defaults = getBlockDefaults(type)
  return {
    id: `${type}-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`,
    type,
    props: {
      ...defaults,
      label: type.replaceAll('-', ' '),
      ...(type === 'text' ? { content: '请输入文本内容' } : {}),
      ...(type === 'title' ? { content: '页面标题' } : {}),
    },
  }
}

export function blockLabel(block: BlockData): string {
  const raw = block.props.title ?? block.props.text ?? block.props.content ?? block.props.label
  return typeof raw === 'string' && raw.trim() ? raw : block.type
}

function propGroup(key: string): EditablePropGroup {
  if (/color|font|size|radius|padding|margin|height|width|gap|shadow|background|border/i.test(key)) return 'style'
  if (/show|hide|auto|loop|action|url|interval|count|page|layout|columns|type|visible/i.test(key)) return 'behavior'
  return 'content'
}

export function editableProps(block: BlockData): EditableProp[] {
  const defaults = BLOCK_DEFAULTS[block.type] ?? {}
  return Object.keys({ ...defaults, ...block.props })
    .filter((key) => !RESERVED_PROP_KEYS.has(key))
    .filter((key) => {
      const value = block.props[key] ?? defaults[key]
      return ['string', 'number', 'boolean'].includes(typeof value)
    })
    .slice(0, 18)
    .map((key) => {
      const value = block.props[key] ?? defaults[key]
      const kind: EditablePropKind = typeof value === 'boolean'
        ? 'boolean'
        : typeof value === 'number'
          ? 'number'
          : /color/i.test(key)
            ? 'color'
            : 'text'
      return {
        key,
        label: PROP_LABELS[key] ?? key.replaceAll(/([A-Z])/g, ' $1').replace(/^./, (character) => character.toUpperCase()),
        kind,
        group: propGroup(key),
      }
    })
}

export function snapshotKey(namespace: 'document' | 'snapshots' = DOCUMENT_STORAGE_KEY): string {
  return `${EDITOR_STORAGE_PREFIX}${namespace}`
}

export function isValidDocument(document: unknown): document is EditorDocument {
  if (!isRecord(document) || !isRecord(document.pages) || !Object.keys(document.pages).length) return false
  return Object.values(document.pages).every((page) => parsePageSchema(page).ok)
}
