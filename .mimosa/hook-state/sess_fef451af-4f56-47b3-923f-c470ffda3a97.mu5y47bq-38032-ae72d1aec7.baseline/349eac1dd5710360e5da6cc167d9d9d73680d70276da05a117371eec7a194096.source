/**
 * 云端模板库（pm-editor P1-6）— 与 usePageTemplates（localStorage 本地模板）并列的云端资产。
 *
 * 保存前 schema 必须先过 validateSchemaText（parsePageSchema 校验，与本地模板/JSON 导入同一入口），
 * 服务端入库前还会做 canonicalSchema 等价校验（≤500KB / ≤100 块 / URL 安全），双端拦截。
 * 删除权限由服务端裁决（仅创建者/平台管理员），前端只做体验性预判（isMine）。
 */
import { ref } from 'vue'
import { ElMessage } from 'element-plus'
import { useI18n } from 'vue-i18n'
import { pageBuilderApi } from '@/api/modules'
import type { PageBuilderTemplate } from '@/api/types'
import type { PageSettings } from '@feige/page-renderer-schema'
import { validateSchemaText, type PageBlockInput } from './usePageTemplates'

export function useCloudTemplates() {
  const { t } = useI18n()
  const cloudTemplates = ref<PageBuilderTemplate[]>([])
  const cloudLoading = ref(false)
  const cloudLoaded = ref(false)
  const cloudSaving = ref(false)
  /** 当前管理员账号标识（由 editor 注入，用于"我的模板"预判；仅体验性，权限以后端为准） */
  const currentActor = ref<string>('')

  /** 拉取模板列表（官方 + 本校 + 我的）。失败静默置空并在 UI 提示，可重试。 */
  const loadCloudTemplates = async (keyword?: string): Promise<void> => {
    cloudLoading.value = true
    try {
      const result = await pageBuilderApi.templates({
        page: 1,
        pageSize: 100,
        keyword: keyword || undefined,
      })
      cloudTemplates.value = result.list || []
      cloudLoaded.value = true
    } catch {
      cloudTemplates.value = []
      ElMessage.error(t('云端模板加载失败，请稍后重试'))
    } finally {
      cloudLoading.value = false
    }
  }

  /**
   * 保存到云端：本地先过 parsePageSchema 校验，不通过直接拦截不发请求。
   * @returns 保存成功返回模板，校验失败/请求失败返回 null
   */
  const saveAsCloudTemplate = async (
    name: string,
    blocks: PageBlockInput[],
    settings: PageSettings,
    description?: string,
  ): Promise<PageBuilderTemplate | null> => {
    const trimmed = name.trim()
    if (!trimmed) {
      ElMessage.warning(t('请输入模板名称'))
      return null
    }
    const raw = JSON.stringify({
      schemaVersion: 1,
      settings: settings.bgColor || settings.navTitle ? settings : undefined,
      blocks,
    })
    const validated = validateSchemaText(raw)
    if (!validated.ok) {
      ElMessage.error(t('页面数据未通过校验，无法保存为云端模板'))
      return null
    }
    cloudSaving.value = true
    try {
      const saved = await pageBuilderApi.createTemplate({
        name: trimmed,
        description: description?.trim() || undefined,
        schema: raw,
      })
      cloudTemplates.value.unshift(saved)
      ElMessage.success(t('已保存到云端模板库'))
      return saved
    } catch (e) {
      // 请求层抛 ApiError（message 为后端校验文案，如超限/非法 schema），原样透出
      ElMessage.error(e instanceof Error && e.message ? e.message : t('保存到云端失败，请稍后重试'))
      return null
    } finally {
      cloudSaving.value = false
    }
  }

  /** 删除云端模板。权限由服务端裁决（仅创建者/平台管理员）。 */
  const removeCloudTemplate = async (id: string): Promise<boolean> => {
    try {
      await pageBuilderApi.deleteTemplate(id)
      cloudTemplates.value = cloudTemplates.value.filter(tpl => tpl.id !== id)
      ElMessage.success(t('云端模板已删除'))
      return true
    } catch (e) {
      ElMessage.error(e instanceof Error && e.message ? e.message : t('删除失败，请稍后重试'))
      return false
    }
  }

  /** 体验性预判：是否本人创建（权限以后端裁决为准） */
  const isMine = (tpl: PageBuilderTemplate): boolean =>
    Boolean(currentActor.value) && tpl.creatorId === currentActor.value

  return {
    cloudTemplates,
    cloudLoading,
    cloudLoaded,
    cloudSaving,
    currentActor,
    loadCloudTemplates,
    saveAsCloudTemplate,
    removeCloudTemplate,
    isMine,
  }
}
