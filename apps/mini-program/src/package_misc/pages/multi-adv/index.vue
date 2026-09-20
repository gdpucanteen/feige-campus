<template>
  <view class="multi-adv-page">
    <CustomNavBar :title="advInfo.formJson?.bussinessText || t('业务选择')" show-back />

    <view v-if="loading" class="multi-adv-page__loading">{{ t('加载中...') }}</view>

    <view v-else class="multi-adv-page__content">
      <!-- 业务选择（可多选） -->
      <view v-if="businessList.length > 0" class="multi-adv-page__section">
        <view class="multi-adv-page__section-title">
          {{ advInfo.formJson?.bussinessText || t('请选择业务') }}
          <text style="color: red;">{{ t('（可多选）') }}</text>
        </view>
        <view class="multi-adv-page__business-list">
          <template v-for="(item, i) in businessList" :key="i">
          <view
            v-if="item.business_name"
            class="multi-adv-page__business t-press"
            :class="{ selected: item.check === 1 }"
            hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="toggleBusiness(item)">
            <view class="multi-adv-page__business-header">
              <text class="multi-adv-page__business-icon">{{ item.check === 1 ? '☑' : '☐' }}</text>
              <text class="multi-adv-page__business-name">{{ item.business_name }}</text>
            </view>
            <view v-if="item.child_list && item.child_list.length > 0" class="multi-adv-page__business-children">
              <text v-for="(child, ci) in item.child_list" :key="ci" class="multi-adv-page__business-child">
                {{ child.business_name }}
              </text>
            </view>
          </view>
          </template>
        </view>
      </view>

      <!-- 表单填写 -->
      <view v-if="formFields.length > 0" class="multi-adv-page__section">
        <view class="multi-adv-page__section-title">
          {{ advInfo.formJson?.formText || t('请填写信息') }}
        </view>
        <view class="multi-adv-page__form-warn">{{ t('你的信息会严格受法律保护，仅被勾选的业务负责人会知晓。请勿恶意填写他人信息或无效信息，违者帐号将被处以封禁。') }}</view>
        <view class="multi-adv-page__form">
          <view v-for="(field, i) in formFields" :key="i" class="multi-adv-page__form-item">
            <text v-if="field.kind === 3 || field.kind === 4" class="multi-adv-page__form-required">*</text>
            <text class="multi-adv-page__form-label">{{ field.title }}</text>
            <input v-if="field.kind === 1 || field.kind === 3" v-model="field.value" class="multi-adv-page__form-input" :placeholder="field.placeholder" />
            <picker v-else-if="field.kind === 2 || field.kind === 4" :value="field.index || 0" :range="field.options" @change="(e: any) => onPickerChange(e, field)">
              <view class="multi-adv-page__form-picker">{{ field.value || field.placeholder }}</view>
            </picker>
          </view>
        </view>
      </view>

      <!-- 提交按钮 -->
      <button class="multi-adv-page__submit" :loading="submitting" @tap="handleSubmit">{{ t('提交') }}</button>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, onUnmounted } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { commonApi, request } from '@/services/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
// 类型定义（as-any 治理: 替代 any）
type FormField = { title: string; kind?: number; value: string; index: number; options?: string[]; placeholder?: string; [k: string]: unknown }
type BusinessItem = { business_name?: string; check: number; child_list?: BusinessItem[]; [k: string]: unknown }
type FormJson = { businessList?: BusinessItem[]; signInfo?: FormField[]; bussinessText?: string; formText?: string }
/** 对齐后端 Advertisement 实体（formJson 为后端扩展字段，当前接口不返回） */
type AdvInfo = { id?: string; title?: string; imageUrls?: string; content?: string; formJson?: FormJson; [k: string]: unknown }

const loading = ref(true)
const submitting = ref(false)
const advInfo = ref<AdvInfo>({})
const businessList = ref<BusinessItem[]>([])
const formFields = ref<FormField[]>([])

// BUG-29修复: 定时器句柄提到 setup 顶层，onUnmounted 在同步 setup 期间注册
// （原先在 await 之后的异步回调里注册 onUnmounted，钩子永不生效，用户手动返回后定时器仍会触发多退一页）
let backTimer: ReturnType<typeof setTimeout> | null = null
onUnmounted(() => {
  if (backTimer) { clearTimeout(backTimer); backTimer = null }
})

useLoad(async (options) => {
  const advId = options?.id || ''
  if (!advId) { loading.value = false; return }

  try {
    // BUG-17修复: 使用现成的 /v1/operation/adv/{advId} 详情接口（原先拉全量列表前端 find，
    // 且读取的 advId/formJson 等字段在 Advertisement 实体中不存在）
    const res = await request<AdvInfo>({ url: `/v1/operation/adv/${advId}` })
    advInfo.value = res || {}
    // 解析 formJson（后端当前不返回该字段，此分支为运营扩展预留）
    const rawFormJson: unknown = advInfo.value.formJson
    if (rawFormJson) {
      try {
        const formJson = (typeof rawFormJson === 'string' ? JSON.parse(rawFormJson) : rawFormJson) as FormJson
        advInfo.value.formJson = formJson
        // 业务列表
        if (formJson.businessList) {
          businessList.value = formJson.businessList.map((b: BusinessItem) => ({ ...b, check: 0 }))
        }
        // 表单字段
        if (formJson.signInfo) {
          formFields.value = formJson.signInfo.map((f: FormField) => ({ ...f, value: '', index: -1 }))
        }
      } catch (e) {
        console.warn('表单JSON解析失败', e)
      }
    }
    if (advInfo.value.title) {
      Taro.setNavigationBarTitle({ title: advInfo.value.title })
    }
  } catch (e) {
    Taro.showToast({ title: e instanceof Error ? e.message : t('加载失败'), icon: 'none' })
  } finally {
    loading.value = false
  }
})

const toggleBusiness = (item: BusinessItem) => {
  item.check = item.check === 1 ? 0 : 1
}

const onPickerChange = (e: { detail: { value: number } }, field: FormField) => {
  field.index = e.detail.value
  field.value = field.options?.[e.detail.value] ?? ''
}

const handleSubmit = async () => {
  // BUG-17: 后端 Advertisement 无 formJson 字段时表单为空，禁止提交空数据
  if (businessList.value.length === 0 && formFields.value.length === 0) {
    Taro.showToast({ title: t('该广告未配置表单，请联系管理员'), icon: 'none' })
    return
  }
  // 验证必填
  const selected = businessList.value.filter(b => b.check === 1)
  if (businessList.value.length > 0 && selected.length === 0) {
    Taro.showToast({ title: t('请至少选择一个业务'), icon: 'none' })
    return
  }
  for (const f of formFields.value) {
    if ((f.kind === 3 || f.kind === 4) && !f.value) {
      Taro.showToast({ title: `请填写${f.title}`, icon: 'none' })
      return
    }
  }

  submitting.value = true
  try {
    // D10修复: 提交表单数据到后端
    const selectedBusinesses = businessList.value.filter(b => b.check === 1).map(b => b.business_name)
    const formData: Record<string, unknown> = {}
    formFields.value.forEach(f => { formData[f.title] = f.value })
    await commonApi.comment(Number(advInfo.value.id), {
      content: JSON.stringify({ businesses: selectedBusinesses, formData }),
      type: 'multi_adv_form',
      advId: advInfo.value.id,
    } as Record<string, string | number | boolean | undefined>)
    Taro.showToast({ title: t('提交成功'), icon: 'success' })
    backTimer = setTimeout(() => Taro.navigateBack(), 1500)
  } catch (e) {
    Taro.showToast({ title: e instanceof Error ? e.message : t('提交失败'), icon: 'none' })
  } finally {
    submitting.value = false
  }
}
</script>

<style lang="scss">
.multi-adv-page {
  min-height: 100vh; background: var(--bg-primary);

  &__loading { text-align: center; padding: 120rpx; color: var(--text-tertiary); font-size: var(--fs-28); }

  &__content { padding: 16rpx; }
  &__section { background: var(--bg-card); border-radius: 16rpx; padding: 24rpx; margin-bottom: 16rpx; }
  &__section-title { font-size: var(--fs-32); font-weight: 700; margin-bottom: 20rpx; color: var(--text-primary); }

  &__business-list { display: flex; flex-wrap: wrap; }
  &__business { width: 50%; padding: 16rpx; box-sizing: border-box; }
  &__business.selected { .multi-adv-page__business-name { color: var(--accent); } }
  &__business-header { display: flex; align-items: center; }
  &__business-icon { font-size: var(--fs-36); margin-right: 12rpx; }
  &__business-name { font-size: var(--fs-30); font-weight: 700; color: var(--text-primary); }
  &__business-children { display: flex; flex-wrap: wrap; font-size: var(--fs-24); color: var(--text-tertiary); margin-top: 8rpx; }
  &__business-child { margin-right: 8rpx; }

  &__form-warn { font-size: var(--fs-22); color: var(--danger); margin-bottom: 20rpx; line-height: 1.5; }
  &__form-item { display: flex; align-items: center; padding: 16rpx 0; border-bottom: 1rpx solid var(--separator); }
  &__form-required { color: var(--danger); margin-right: 4rpx; }
  &__form-label { width: 160rpx; font-size: var(--fs-28); font-weight: 600; color: var(--text-primary); flex-shrink: 0; }
  &__form-input { flex: 1; font-size: var(--fs-28); }
  &__form-picker { flex: 1; font-size: var(--fs-28); color: var(--text-secondary); }

  &__submit { width: 100%; height: 88rpx; background: var(--accent); color: #fff; border-radius: 44rpx; font-size: var(--fs-32); border: none; margin-top: 16rpx; }
}
</style>
