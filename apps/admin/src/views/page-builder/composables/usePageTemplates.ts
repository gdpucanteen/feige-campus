/**
 * 用户模板库 + JSON 导入/导出（P1-6）
 *
 * 模板存储复用 localStorage（无需新后端接口；后端 PageBuilderController 仅提供
 * 页面级 CRUD，直接把模板存成页面会污染列表页与发布链路）。
 * 所有导入/存为模板的 schema 均先过 parsePageSchema 校验（与 P0-2 保存闭环同一入口）。
 */
import { getCurrentInstance, onUnmounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { parsePageSchema, type BlockData, type PageSettings, type SchemaIssue } from '@feige/page-renderer-schema'
import { useI18n } from 'vue-i18n'

const STORAGE_KEY = 'pb_user_templates'

export interface UserPageTemplate {
  id: string
  name: string
  /** 已通过 parsePageSchema 校验的完整 schema JSON 字符串 */
  schema: string
  createdAt: number
}

export interface SchemaLoadResult {
  ok: boolean
  blocks: BlockData[]
  settings: PageSettings
  issues: SchemaIssue[]
}

/** 结构化的块输入类型（兼容 admin 端宽化的 BlockData，type: string） */
export interface PageBlockInput {
  id: string
  type: string
  props: Record<string, unknown>
}

const loadStoredTemplates = (): UserPageTemplate[] => {
  try {
    const raw = localStorage.getItem(STORAGE_KEY)
    if (!raw) return []
    const parsed = JSON.parse(raw) as unknown
    return Array.isArray(parsed) ? (parsed as UserPageTemplate[]) : []
  } catch {
    return []
  }
}

/**
 * 持久化模板列表到 localStorage。
 * @returns true=写入成功；false=写入失败（QuotaExceededError 配额超限 / 隐私模式存储被禁用）。
 * 失败时模板只存在于内存态，刷新即丢——调用方必须把失败明确告知用户，不得假装成功
 * （V3-R3-6修复：此前 catch 吞掉异常仍提示「已保存为模板」）。
 */
const persistTemplates = (templates: UserPageTemplate[]): boolean => {
  try {
    localStorage.setItem(STORAGE_KEY, JSON.stringify(templates))
    return true
  } catch {
    return false
  }
}

/** Merge with the latest storage snapshot so concurrent tabs do not lose entries. */
const mergeAndPersistTemplates = (desired: UserPageTemplate[], removedIds: Set<string> = new Set()) => {
  const latest = loadStoredTemplates()
  const desiredIds = new Set(desired.map(template => template.id))
  const merged = [
    ...desired.filter(template => !removedIds.has(template.id)),
    ...latest.filter(template => !desiredIds.has(template.id) && !removedIds.has(template.id)),
  ]
  return { merged, ok: persistTemplates(merged) }
}

/**
 * 校验并归一 schema 文本（JSON 导入 / 模板应用共用入口）
 */
export function validateSchemaText(text: string): SchemaLoadResult {
  const empty: SchemaLoadResult = { ok: false, blocks: [], settings: {}, issues: [] }
  let input: unknown = text
  if (typeof text === 'string') {
    try {
      input = JSON.parse(text)
    } catch {
      return { ...empty, issues: [{ path: '$', code: 'invalid_json', message: '不是合法的 JSON' }] }
    }
  }
  const parsed = parsePageSchema(input)
  if (!parsed.ok) return { ...empty, issues: parsed.issues }
  return {
    ok: true,
    blocks: parsed.schema!.blocks,
    settings: parsed.schema!.settings ? { ...parsed.schema!.settings } : {},
    issues: [],
  }
}

export function usePageTemplates() {
  const { t } = useI18n()
  const userTemplates = ref<UserPageTemplate[]>(loadStoredTemplates())

  const onStorage = (event: StorageEvent) => {
    if (event.key !== STORAGE_KEY || event.newValue === null) return
    try {
      const parsed = JSON.parse(event.newValue) as unknown
      if (Array.isArray(parsed)) userTemplates.value = parsed as UserPageTemplate[]
    } catch {
      // Ignore malformed values written by an unrelated client.
    }
  }
  if (typeof window !== 'undefined') {
    window.addEventListener('storage', onStorage)
    if (getCurrentInstance()) {
      onUnmounted(() => window.removeEventListener('storage', onStorage))
    }
  }

  /** 把当前页面（blocks + settings）保存为本地模板；schema 先过校验 */
  const saveAsTemplate = (name: string, blocks: PageBlockInput[], settings: PageSettings): boolean => {
    const trimmed = name.trim()
    if (!trimmed) {
      ElMessage.warning(t('请输入模板名称'))
      return false
    }
    const raw = JSON.stringify({
      schemaVersion: 1,
      settings: settings.bgColor || settings.navTitle ? settings : undefined,
      blocks,
    })
    const validated = validateSchemaText(raw)
    if (!validated.ok) {
      ElMessage.error(t('页面数据未通过校验，无法保存为模板'))
      return false
    }
    const previous = userTemplates.value
    userTemplates.value = [{
      id: `tpl_${Date.now()}_${Math.random().toString(36).slice(2, 8)}`,
      name: trimmed,
      schema: raw,
      createdAt: Date.now(),
    }, ...previous]
    const persisted = mergeAndPersistTemplates(userTemplates.value)
    if (!persisted.ok) {
      // V3-R3-6修复: 写入失败（配额超限/存储禁用）时回滚内存态并明确报错，不再假成功
      userTemplates.value = previous
      ElMessage.error(t('本地存储空间不足，模板保存失败。请先导出 JSON 备份当前页面，再清理浏览器站点数据后重试'))
      return false
    }
    userTemplates.value = persisted.merged
    ElMessage.success(t('已保存为模板'))
    return true
  }

  const removeTemplate = (id: string) => {
    const previous = userTemplates.value
    userTemplates.value = previous.filter(tpl => tpl.id !== id)
    const persisted = mergeAndPersistTemplates(userTemplates.value, new Set([id]))
    if (!persisted.ok) {
      // 删除本身已在内存生效；仅提示持久化失败（刷新后该模板会重新出现）
      ElMessage.warning(t('本地存储不可用，删除仅本次会话生效'))
      return
    }
    userTemplates.value = persisted.merged
  }

  /** JSON 导入：读取文本并校验，返回归一后的 blocks/settings */
  const importSchemaText = (text: string): SchemaLoadResult => {
    const result = validateSchemaText(text)
    if (!result.ok) {
      result.issues.slice(0, 3).forEach(issue => ElMessage.error(issue.message))
      ElMessage.warning(t('导入失败：schema 校验未通过'))
    }
    return result
  }

  /** JSON 导出：下载 {schemaVersion, settings, blocks} 文件 */
  const exportSchemaJson = (blocks: PageBlockInput[], settings: PageSettings, filename = 'page-schema.json'): boolean => {
    try {
      const raw = JSON.stringify({
        schemaVersion: 1,
        settings: settings.bgColor || settings.navTitle ? settings : undefined,
        blocks,
      }, null, 2)
      const blob = new Blob([raw], { type: 'application/json' })
      const url = URL.createObjectURL(blob)
      const anchor = document.createElement('a')
      anchor.href = url
      anchor.download = filename
      anchor.click()
      URL.revokeObjectURL(url)
      ElMessage.success(t('已导出 JSON'))
      return true
    } catch {
      ElMessage.error(t('导出失败'))
      return false
    }
  }

  return {
    userTemplates,
    saveAsTemplate,
    removeTemplate,
    importSchemaText,
    exportSchemaJson,
  }
}
