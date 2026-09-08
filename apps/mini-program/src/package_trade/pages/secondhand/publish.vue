<template>
  <view class="publish-page">
    <CustomNavBar :title="t('发布二手')" show-back />
    <scroll-view scroll-y class="publish-scroll">
      <view class="form">
        <!-- P0-10: 图片上传区 -->
        <view class="form__section">
          <text class="form__label">{{ t('商品图片') }} ({{ images.length }}/9)</text>
          <view class="form__images">
            <view v-for="(img, i) in images" :key="i" class="form__image-item">
              <image class="form__image-thumb" :src="img" mode="aspectFill" @tap="previewImage(i)" />
              <view class="form__image-del" @tap.stop="removeImage(i)"><text>×</text></view>
            </view>
            <view v-if="images.length < 9" class="form__image-add" @tap="chooseImages">
              <text class="form__image-add-icon">+</text>
              <text class="form__image-add-text">{{ t('添加图片') }}</text>
            </view>
          </view>
        </view>

        <!-- 商品标题 -->
        <view class="form__section">
          <input v-model="form.orderTitle" class="form__input" :placeholder="t('商品标题（最多50字）')" maxlength="50" />
        </view>

        <!-- 商品描述 -->
        <view class="form__section">
          <textarea v-model="form.orderContent" class="form__textarea" :placeholder="t('详细描述商品成色、使用情况等')" maxlength="2000" />
        </view>

        <!-- P0-10: 分类 picker -->
        <view class="form__section">
          <text class="form__label">{{ t('商品分类') }}</text>
          <picker :range="categoryNames" :value="categoryIndex" @change="onCategoryChange">
            <view class="form__picker">
              <text>{{ form.orderKind || t('请选择分类') }}</text>
              <text class="form__picker-arrow">›</text>
            </view>
          </picker>
        </view>

        <!-- P1: 成色选择 -->
        <view class="form__section">
          <text class="form__label">{{ t('成色') }}</text>
          <view class="form__condition-row">
            <text
              v-for="opt in conditionOptions"
              :key="opt.value"
              :class="['form__condition-chip', { 'form__condition-chip--active': form.conditionLevel === opt.value }]"
              @tap="selectCondition(opt.value)"
            >{{ opt.label }}</text>
          </view>
        </view>

        <!-- 联系方式 -->
        <view class="form__section">
          <text class="form__label">{{ t('联系方式') }}</text>
          <input v-model="form.orderContact" class="form__input" :placeholder="t('手机号或微信号（仅交易对方可见）')" />
        </view>

        <!-- 价格 -->
        <view class="form__section form__price-row">
          <text class="form__label">{{ t('价格') }}</text>
          <view class="form__price-input">
            <text class="form__price-symbol">¥</text>
            <input v-model="form.orderCost" class="form__price" type="digit" placeholder="0.00" />
          </view>
        </view>

        <!-- 防诈骗提示 -->
        <view class="form__notice">
          <text>⚠️ {{ t('请勿发布违禁品（电动车电池、药品、代考代写等）。平台担保交易，请勿线下转账。') }}</text>
        </view>

        <button class="form__submit" :loading="submitting" @tap="handleSubmit">{{ t('发布') }}</button>
      </view>
    </scroll-view>
  </view>
</template>

<script setup lang="ts">
/**
 * P0-10: 发布页补齐图片上传 + 分类picker
 * UX修复: 价格校验、防诈骗提示
 */
import { ref, reactive } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { secondhandApi, ossApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const auth = useAuthStore()
const submitting = ref(false)
const images = ref<string[]>([])

const form = reactive({
  orderTitle: '',
  orderContent: '',
  orderKind: '',
  orderContact: '',
  orderCost: '' as string | number,
  conditionLevel: 0 as number,
})

// P1: 成色选项
const conditionOptions = [
  { value: 0, label: '全新' },
  { value: 1, label: '几乎全新' },
  { value: 2, label: '轻微使用痕迹' },
  { value: 3, label: '明显使用痕迹' },
]
const selectCondition = (val: number) => { form.conditionLevel = val }

// 分类列表
const categoryList = ref<{ name: string; icon: string }[]>([])
const categoryNames = ref<string[]>([])
const categoryIndex = ref(0)

// 加载分类
const loadCategories = async () => {
  try {
    const res = await secondhandApi.categories()
    categoryList.value = res || []
    categoryNames.value = categoryList.value.map(c => `${c.icon} ${c.name}`)
  } catch {
    // 降级使用默认分类
    categoryList.value = [
      { name: '数码电子', icon: '📱' },
      { name: '图书教材', icon: '📚' },
      { name: '服装鞋帽', icon: '👕' },
      { name: '生活用品', icon: '🛋️' },
      { name: '运动健身', icon: '⚽' },
      { name: '其他', icon: '📦' },
    ]
    categoryNames.value = categoryList.value.map(c => `${c.icon} ${c.name}`)
  }
}

loadCategories()

// BUG-12修复: 读取"一键转卖"通过 URL 传入的预填数据（后端 resell 返回 PublishCommand，
// 包含 orderTitle/orderContent/orderKind/orderContact/orderCost(8折)/conditionLevel）
useLoad((options) => {
  const raw = options?.resellData
  if (!raw) return
  try {
    const data = JSON.parse(decodeURIComponent(raw)) as Record<string, unknown>
    if (typeof data.orderTitle === 'string') form.orderTitle = data.orderTitle
    if (typeof data.orderContent === 'string') form.orderContent = data.orderContent
    if (typeof data.orderKind === 'string') form.orderKind = data.orderKind
    if (typeof data.orderContact === 'string') form.orderContact = data.orderContact
    if (data.orderCost !== undefined && data.orderCost !== null) form.orderCost = String(data.orderCost)
    if (typeof data.conditionLevel === 'number') form.conditionLevel = data.conditionLevel
    Taro.showToast({ title: t('已载入转卖信息'), icon: 'none' })
  } catch {
    // 预填数据解析失败时保持空白表单，不阻断发布
  }
})

const onCategoryChange = (e: { detail: { value: number } }) => {
  categoryIndex.value = e.detail.value
  form.orderKind = categoryList.value[e.detail.value]?.name || ''
}

/** P0-10: 选择图片 */
const chooseImages = async () => {
  try {
    const res = await Taro.chooseImage({
      count: 9 - images.value.length,
      sizeType: ['compressed'],
      sourceType: ['album', 'camera'],
    })
    images.value = [...images.value, ...res.tempFilePaths]
  } catch {
    // 用户取消选择
  }
}

const removeImage = (index: number) => {
  images.value.splice(index, 1)
}

const previewImage = (index: number) => {
  Taro.previewImage({
    current: images.value[index],
    urls: images.value,
  })
}

/** 上传图片到OSS */
const uploadImages = async (): Promise<string> => {
  if (images.value.length === 0) return ''
  const urls: string[] = []
  for (const img of images.value) {
    try {
      const url = await ossApi.uploadImage(img, 'secondhand')
      urls.push(url)
    } catch {
      Taro.showToast({ title: t('图片上传失败'), icon: 'none' })
    }
  }
  // 兼容旧单图字段: 多图用JSON数组，单图直接URL
  if (urls.length === 0) return ''
  if (urls.length === 1) return urls[0]
  return JSON.stringify(urls)
}

const handleSubmit = async () => {
  // BUG-7修复: 防重复提交守卫，请求在途时忽略再次点击
  if (submitting.value) return
  // 前端校验
  if (!form.orderTitle?.trim()) {
    Taro.showToast({ title: t('请输入标题'), icon: 'none' })
    return
  }
  if (!form.orderKind) {
    Taro.showToast({ title: t('请选择分类'), icon: 'none' })
    return
  }
  const price = typeof form.orderCost === 'string' ? parseFloat(form.orderCost) : form.orderCost
  if (isNaN(price) || price <= 0) {
    Taro.showToast({ title: t('请输入有效价格'), icon: 'none' })
    return
  }

  submitting.value = true
  try {
    // 上传图片
    const orderImg = await uploadImages()
    await secondhandApi.publish({
      ...form,
      orderCost: price,
      orderImg,
      schoolId: auth.schoolId,
      conditionLevel: form.conditionLevel,
    })
    Taro.showToast({ title: t('发布成功'), icon: 'success' })
    setTimeout(() => Taro.navigateBack(), 1000)
  } catch {
    Taro.showToast({ title: t('发布失败'), icon: 'none' })
  } finally {
    submitting.value = false
  }
}
</script>

<style lang="scss">
.publish-page { min-height: 100vh; background: #f5f5f5; }
.publish-scroll { height: calc(100vh - 100rpx); }
.form { padding: 24rpx; }
.form__section { background: #fff; border-radius: 12rpx; padding: 24rpx; margin-bottom: 16rpx; }
.form__label { font-size: 26rpx; color: #999; display: block; margin-bottom: 12rpx; }
.form__input { width: 100%; height: 72rpx; font-size: 28rpx; border: none; background: transparent; }
.form__textarea { width: 100%; min-height: 160rpx; font-size: 28rpx; border: none; background: transparent; }
.form__picker { display: flex; justify-content: space-between; align-items: center; height: 72rpx; font-size: 28rpx; }
.form__picker-arrow { font-size: 36rpx; color: #ccc; }
.form__images { display: flex; flex-wrap: wrap; gap: 16rpx; }
.form__image-item { position: relative; width: 160rpx; height: 160rpx; }
.form__image-thumb { width: 100%; height: 100%; border-radius: 12rpx; }
.form__image-del { position: absolute; top: -8rpx; right: -8rpx; width: 36rpx; height: 36rpx; background: rgba(0,0,0,0.6); border-radius: 50%; display: flex; align-items: center; justify-content: center; color: #fff; font-size: 24rpx; }
.form__image-add { width: 160rpx; height: 160rpx; background: #f5f5f5; border: 2rpx dashed #ddd; border-radius: 12rpx; display: flex; flex-direction: column; align-items: center; justify-content: center; }
.form__image-add-icon { font-size: 48rpx; color: #ccc; }
.form__image-add-text { font-size: 20rpx; color: #999; margin-top: 4rpx; }
.form__price-row { display: flex; align-items: center; }
.form__price-input { display: flex; align-items: center; flex: 1; }
.form__price-symbol { font-size: 36rpx; color: #ff4d4f; font-weight: 700; margin-right: 8rpx; }
.form__price { flex: 1; font-size: 32rpx; font-weight: 600; color: #ff4d4f; border: none; }
.form__notice { background: #fff7e6; border-radius: 12rpx; padding: 20rpx; margin-bottom: 24rpx; }
.form__notice text { font-size: 24rpx; color: #fa8c16; line-height: 1.6; }
.form__submit { width: 100%; height: 88rpx; background: #4f46e5; color: #fff; border-radius: 44rpx; font-size: 32rpx; border: none; font-weight: 600; margin-top: 16rpx; }
.form__condition-row { display: flex; flex-wrap: wrap; gap: 12rpx; }
.form__condition-chip { padding: 12rpx 24rpx; border-radius: 24rpx; font-size: 24rpx; background: #f5f5f5; color: #666; }
.form__condition-chip--active { background: #4f46e5; color: #fff; }
</style>
