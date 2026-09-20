<template>
  <view class="publish-page">
    <CustomNavBar :title="t('发布二手')" show-back />
    <scroll-view scroll-y class="publish-scroll">
      <view class="form">
        <!-- 商品图片（P0-1: 多图 JSON 数组存储；首图角标"封面"） -->
        <view class="form__section">
          <view class="form__label-row">
            <text class="form__label">{{ t('商品图片') }} ({{ images.length }}/9)</text>
            <text v-if="images.length > 0 && images.length < 3" class="form__label-hint">{{ t('3 张以上成交率更高') }}</text>
          </view>
          <view class="form__images">
            <view v-for="(img, i) in images" :key="i" class="form__image-item">
              <image class="form__image-thumb" :src="img" mode="aspectFill" @tap="previewImage(i)" />
              <view v-if="i === 0" class="form__image-cover">{{ t('封面') }}</view>
              <view class="form__image-del t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap.stop="removeImage(i)"><text>×</text></view>
            </view>
            <view v-if="images.length < 9" class="form__image-add t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="chooseImages">
              <text class="form__image-add-icon">+</text>
              <text class="form__image-add-text">{{ t('添加图片') }}</text>
            </view>
          </view>
        </view>

        <!-- 标题（P0-5: 违禁词即时红字提示） -->
        <view class="form__section">
          <input v-model="form.orderTitle" class="form__input" :placeholder="t('商品标题（最多50字）')" maxlength="50" />
          <text v-if="prohibitedHit" class="form__warn">⚠️ {{ t('可能包含违禁品') }}「{{ prohibitedHit }}」，{{ t('校园禁售') }}</text>
        </view>

        <!-- 描述 -->
        <view class="form__section">
          <view class="form__label-row">
            <text class="form__label">{{ t('描述') }}</text>
            <!-- P2-9.8: AI 文案生成（需标题+分类，Coze 未配置时提示） -->
            <text
              v-if="form.orderTitle"
              class="form__label-hint t-press"
              style="color: #4f46e5"
              hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="generateAiCopy">{{ copyLoading ? t('AI 生成中...') : '✨ AI 生成描述' }}</text>
          </view>
          <textarea v-model="form.orderContent" class="form__textarea" :placeholder="t('详细描述商品成色、使用情况等')" maxlength="2000" />
        </view>

        <!-- 分类 picker -->
        <view class="form__section">
          <text class="form__label">{{ t('商品分类') }}</text>
          <picker :range="categoryNames" :value="categoryIndex" @change="onCategoryChange">
            <view class="form__picker">
              <text :class="['form__picker-value', { 'form__picker-value--empty': !form.orderKind }]">{{ form.orderKind || t('请选择分类') }}</text>
              <text class="form__picker-arrow">›</text>
            </view>
          </picker>
        </view>

        <!-- 成色选择 -->
        <view class="form__section">
          <text class="form__label">{{ t('成色') }}</text>
          <view class="form__condition-row">
            <text
              v-for="opt in conditionOptions"
              :key="opt.value"
              :class="['form__condition-chip', { 'form__condition-chip--active': form.conditionLevel === opt.value }]"
              class="t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="selectCondition(opt.value)">{{ t(opt.label) }}</text>
          </view>
        </view>

        <!-- 联系方式 -->
        <view class="form__section">
          <text class="form__label">{{ t('联系方式') }}</text>
          <input v-model="form.orderContact" class="form__input" :placeholder="t('手机号或微信号（仅交易对方可见）')" />
        </view>

        <!-- 价格卡：现价 + 原价(划线，选填) + 可小刀开关（P1-2） -->
        <view class="form__section">
          <!-- P2: 求购/免费送 快捷模式 -->
          <view class="form__mode-row">
            <text
              :class="['form__mode-chip', { 'form__mode-chip--active': form.orderKind === '求购' }]"
              class="t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="toggleWantMode">🔍 {{ t('我是求购') }}</text>
            <text
              :class="['form__mode-chip', { 'form__mode-chip--active': isFreeGiveaway }]"
              class="t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="toggleFreeMode">🎁 {{ t('免费送') }}</text>
          </view>
          <view class="form__price-line">
            <text class="form__label">{{ isWantedMode ? t('预算') : t('价格') }}</text>
            <!-- P3: 智能定价建议入口 -->
            <text v-if="!isWantedMode" class="form__price-ai t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="fetchPriceSuggestion">✨ {{ priceSuggestionText || t('同款行情') }}</text>
            <view class="form__price-input">
              <text class="form__price-symbol">¥</text>
              <input v-model="form.orderCost" class="form__price" type="digit" placeholder="0.00" />
            </view>
          </view>
          <view v-if="priceSuggestionText && !isWantedMode" class="form__price-suggest">
            <text>{{ priceSuggestionText }}</text>
            <text class="form__price-suggest-apply t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="applySuggestedPrice">{{ t('采用中位数') }}</text>
          </view>
          <view class="form__price-line">
            <text class="form__label">{{ t('原价') }}（{{ t('选填') }}）</text>
            <view class="form__price-input">
              <text class="form__origin-symbol">¥</text>
              <input v-model="form.originalPrice" class="form__origin-price" type="digit" :placeholder="t('用于划线展示')" />
            </view>
          </view>
          <view class="form__price-line">
            <text class="form__label">{{ t('可小刀') }}（{{ t('接受议价') }}）</text>
            <switch :checked="form.negotiable === 1" color="#4F46E5" @change="onNegotiableChange" />
          </view>
        </view>

        <!-- 防诈骗提示 -->
        <view class="form__notice">
          <view class="u-inline-row"><view class="fi fi--xs fi-alert" /><text>{{ t('请勿发布违禁品（电动车电池、药品、代考代写等）。平台担保交易，请勿线下转账。') }}</text></view>
        </view>

        <!-- 底部常驻发布按钮的占位（滚动内不重复放按钮） -->
        <view class="form__bottom-space" />
      </view>
    </scroll-view>

    <!-- 底部常驻「发布」（UI专项 3.4） -->
    <view class="publish-footer">
      <button class="form__submit" :loading="submitting" :disabled="submitting" @tap="handleSubmit">{{ submitting ? t('发布中...') : t('发布') }}</button>
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * P0 升级:
 * - P0-5: 发布失败透出后端具体原因（ApiError.message）；违禁词本地预检即时红字提示（词表对齐后端）
 * - P0-1: 存储格式保持不变（单图=URL / 多图=JSON 数组串），首图"封面"角标；渲染端统一 parseOrderImgs 解析
 * - P1-2: 原价(划线) + 可小刀开关（契约 §四.11，后端就绪前字段被忽略不报错）
 * - UI: 硬编码颜色替换为 app.scss 设计 token；底部常驻发布按钮
 */
import { ref, reactive, computed } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { secondhandApi, ossApi, aiApi, ApiError } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'
import { detectProhibitedWords } from './shared'
import { useAnalytics } from '@/composables/useAnalytics'

const { t } = useI18n()
const auth = useAuthStore()
// 漏斗埋点: 发布链路
const { trackInteraction } = useAnalytics()
const submitting = ref(false)
const images = ref<string[]>([])

const form = reactive({
  orderTitle: '',
  orderContent: '',
  orderKind: '',
  orderContact: '',
  orderCost: '' as string | number,
  conditionLevel: 0 as number,
  originalPrice: '' as string | number,
  negotiable: 0 as 0 | 1,
})

// P2: 发布模式 —— 求购（买家发帖征商品）/ 免费送（0元赠送），均以 orderKind 标记
const isWantedMode = computed(() => form.orderKind === '求购')
const isFreeGiveaway = computed(() => form.orderKind === '免费送')
const toggleWantMode = () => {
  form.orderKind = isWantedMode.value ? '' : '求购'
}
const toggleFreeMode = () => {
  if (isFreeGiveaway.value) {
    form.orderKind = ''
  } else {
    form.orderKind = '免费送'
    form.orderCost = 0
  }
}

// P3: 智能定价建议 —— 同分类成交价中位数/区间（后端聚合已成交数据）
const priceSuggestionText = ref('')
let priceSuggestTimer: ReturnType<typeof setTimeout> | null = null

// P2-9.8: AI 出售文案生成
const copyLoading = ref(false)
const generateAiCopy = async () => {
  if (copyLoading.value) return
  if (!form.orderTitle.trim()) { Taro.showToast({ title: t('请先填写标题'), icon: 'none' }); return }
  copyLoading.value = true
  try {
    const condition = conditionOptions[form.conditionLevel]?.label
    const res = await aiApi.secondhandCopy(form.orderTitle.trim() + (condition ? `（${t(condition)}）` : ''))
    if (res?.available && res.copy) {
      form.orderContent = res.copy
      Taro.showToast({ title: t('文案已生成'), icon: 'success' })
    } else {
      Taro.showToast({ title: t('AI 暂时不可用，请手动填写'), icon: 'none' })
    }
  } catch (e) {
    Taro.showToast({ title: (e as Error)?.message || t('生成失败'), icon: 'none' })
  } finally {
    copyLoading.value = false
  }
}

const fetchPriceSuggestion = async () => {
  if (!form.orderKind) { Taro.showToast({ title: t('请先选择分类'), icon: 'none' }); return }
  if (priceSuggestTimer) { clearTimeout(priceSuggestTimer); priceSuggestTimer = null }
  priceSuggestTimer = setTimeout(async () => {
    try {
      const res = await secondhandApi.getPriceSuggestion(form.orderKind, auth.schoolId || 0)
      if (!res || !res.sampleSize) {
        priceSuggestionText.value = t('同分类暂无成交数据，可参考相似分类')
        return
      }
      priceSuggestionText.value = `${t('成交中位数')} ¥${res.median} · 区间 ¥${res.min}-${res.max}（${res.sampleSize}件）`
      if (!form.orderCost) {
        form.orderCost = String(res.median)
      }
    } catch {
      Taro.showToast({ title: t('行情获取失败'), icon: 'none' })
    }
  }, 300)
}

/** 采用行情中位数作为价格 */
const applySuggestedPrice = () => {
  const m = priceSuggestionText.value.match(/¥(\d+(\.\d+)?)/)
  if (m) {
    form.orderCost = m[1]
  }
}

/** P0-5: 违禁词即时提示（本地词表副本，最终以后端校验为准） */
const prohibitedHit = computed(() => detectProhibitedWords(form.orderTitle, form.orderContent))

// P1: 成色选项
const conditionOptions = [
  { value: 0, label: '全新' },
  { value: 1, label: '几乎全新' },
  { value: 2, label: '轻微使用痕迹' },
  { value: 3, label: '明显使用痕迹' },
]
const selectCondition = (val: number) => { form.conditionLevel = val }

// P1-2: 可小刀开关（switch change 事件在模板层为泛型 Event，内部安全取 detail.value）
const onNegotiableChange = (e: Event) => {
  const value = (e as unknown as { detail?: { value?: boolean } } | null)?.detail?.value
  form.negotiable = value ? 1 : 0
}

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

// 读取"一键转卖"通过 URL 传入的预填数据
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
  priceSuggestionText.value = '' // 分类变化后旧行情失效
}

/** 选择图片 */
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

/** 上传图片到OSS — 存储格式不变：多图 JSON 数组串，单图直接 URL */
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
  if (urls.length === 0) return ''
  if (urls.length === 1) return urls[0]
  return JSON.stringify(urls)
}

const handleSubmit = async () => {
  // 防重复提交守卫
  if (submitting.value) return
  // P0-5: 本地违禁词预检 — 输入时即时提示，提交时兜底拦截
  if (prohibitedHit.value) {
    Taro.showToast({ title: t('包含违禁品') + `「${prohibitedHit.value}」`, icon: 'none' })
    return
  }
  // 前端校验
  if (!form.orderTitle?.trim()) {
    Taro.showToast({ title: t('请输入标题'), icon: 'none' })
    return
  }
  if (!form.orderKind) {
    Taro.showToast({ title: t('请选择分类'), icon: 'none' })
    return
  }
  // P2: 求购/免费送模式 —— 0 元合法（求购=预算可面议，免费送=赠送）
  const specialMode = isWantedMode.value || isFreeGiveaway.value
  const price = typeof form.orderCost === 'string' ? parseFloat(form.orderCost) : form.orderCost
  if ((!specialMode || isWantedMode.value) && (isNaN(price) || price <= 0)) {
    Taro.showToast({ title: isWantedMode.value ? t('请输入预算') : t('请输入有效价格'), icon: 'none' })
    return
  }
  const originalPrice = form.originalPrice === '' ? undefined : parseFloat(String(form.originalPrice))
  if (originalPrice !== undefined && (isNaN(originalPrice) || originalPrice < 0)) {
    Taro.showToast({ title: t('原价格式不正确'), icon: 'none' })
    return
  }

  submitting.value = true
  try {
    // 上传图片
    const orderImg = await uploadImages()
    const created = await secondhandApi.publish({
      orderTitle: form.orderTitle,
      orderContent: form.orderContent,
      orderKind: form.orderKind,
      orderContact: form.orderContact,
      conditionLevel: form.conditionLevel,
      orderCost: price,
      orderImg,
      schoolId: auth.schoolId,
      // P1-2 契约字段（§四.11）：后端就绪前被忽略
      originalPrice: originalPrice,
      negotiable: form.negotiable,
    })
    // P2-9.1: 低信用先审后发 —— orderState=4 时明确告知审核中
    if ((created as unknown as Record<string, unknown>)?.orderState === 4) {
      Taro.showToast({ title: t('已提交，审核通过后上线'), icon: 'none', duration: 2000 })
    } else {
      Taro.showToast({ title: t('发布成功'), icon: 'success' })
    }
    // 漏斗埋点: 发布成功（区分求购/免费送/普通出售）
    trackInteraction('secondhand_published', { orderKind: form.orderKind })
    setTimeout(() => Taro.navigateBack(), 1000)
  } catch (err) {
    // P0-5: 透出后端具体原因（违禁品/敏感词拦截等），无 message 时兜底
    const message = err instanceof ApiError && err.message ? err.message : t('发布失败')
    Taro.showToast({ title: message, icon: 'none', duration: 3000 })
  } finally {
    submitting.value = false
  }
}
</script>

<style lang="scss">
.publish-page { min-height: 100vh; background: var(--bg-primary); }
.publish-scroll { height: calc(100vh - 100rpx - 140rpx); }
.form { padding: var(--space-md); }
.form__section { background: var(--bg-card); border-radius: var(--radius-md); padding: var(--space-md); margin-bottom: var(--space-sm); }
/* P2: 求购/免费送快捷模式 */
.form__mode-row { display: flex; gap: 12rpx; margin-bottom: var(--space-sm); }
.form__mode-chip {
  font-size: var(--fs-26); color: var(--text-secondary); background: var(--bg-page);
  border-radius: 28rpx; padding: 12rpx 28rpx; border: 2rpx solid transparent;
}
.form__mode-chip--active {
  color: var(--accent); background: var(--accent-bg);
  border-color: var(--accent); font-weight: 600;
}
.form__label-row { display: flex; align-items: center; justify-content: space-between; }
.form__label { font-size: var(--fs-26); color: var(--text-secondary); display: block; margin-bottom: var(--space-sm); }
.form__label-hint { font-size: var(--font-xs); color: var(--warning); }
.form__input { width: 100%; height: 72rpx; font-size: var(--font-md); border: none; background: transparent; color: var(--text-primary); }
.form__textarea { width: 100%; min-height: 160rpx; font-size: var(--font-md); border: none; background: transparent; color: var(--text-primary); }
.form__warn { display: block; margin-top: var(--space-xs); font-size: var(--font-xs); color: var(--danger); }
.form__picker { display: flex; justify-content: space-between; align-items: center; height: 72rpx; font-size: var(--font-md); }
.form__picker-value { color: var(--text-primary); }
.form__picker-value--empty { color: var(--text-disabled); }
.form__picker-arrow { font-size: var(--fs-36); color: var(--text-disabled); }
.form__images { display: flex; flex-wrap: wrap; gap: var(--space-sm); }
.form__image-item { position: relative; width: 160rpx; height: 160rpx; }
.form__image-thumb { width: 100%; height: 100%; border-radius: var(--radius-md); }
.form__image-cover {
  position: absolute; left: 0; bottom: 0;
  padding: 2rpx 12rpx; border-radius: 0 var(--radius-md) 0 0;
  background: var(--bg-overlay); color: var(--text-inverse); font-size: var(--fs-20);
}
.form__image-del { position: absolute; top: -8rpx; right: -8rpx; width: 36rpx; height: 36rpx; background: var(--bg-overlay); border-radius: 50%; display: flex; align-items: center; justify-content: center; color: var(--text-inverse); font-size: var(--font-xs); }
.form__image-add { width: 160rpx; height: 160rpx; background: var(--bg-primary); border: 2rpx dashed var(--border-dark); border-radius: var(--radius-md); display: flex; flex-direction: column; align-items: center; justify-content: center; }
.form__image-add-icon { font-size: var(--fs-48); color: var(--text-disabled); }
.form__image-add-text { font-size: var(--fs-20); color: var(--text-tertiary); margin-top: 4rpx; }

/* 价格卡（现价/原价/可小刀） */
.form__price-line { display: flex; align-items: center; justify-content: space-between; gap: var(--space-md); }
.form__price-line + .form__price-line { margin-top: var(--space-sm); }
.form__price-line .form__label { margin-bottom: 0; flex-shrink: 0; }
.form__price-input { display: flex; align-items: center; flex: 1; justify-content: flex-end; }
.form__price-symbol { font-size: var(--fs-36); color: var(--price, var(--price)); font-weight: 700; margin-right: var(--space-xs); }
.form__price { flex: 1; font-size: var(--font-lg); font-weight: 600; color: var(--price, var(--price)); border: none; text-align: right; }
.form__origin-symbol { font-size: var(--font-md); color: var(--price-stroke, var(--price-stroke)); margin-right: var(--space-xs); }
.form__origin-price { flex: 1; font-size: var(--font-md); color: var(--text-secondary); border: none; text-align: right; }

.form__notice { background: var(--warning-bg); border-radius: var(--radius-md); padding: var(--space-md); margin-bottom: var(--space-md); }
.form__notice text { font-size: var(--font-xs); color: var(--warning); line-height: 1.6; }
.form__bottom-space { height: var(--space-xs); }
.form__condition-row { display: flex; flex-wrap: wrap; gap: var(--space-sm); }
.form__condition-chip { padding: 12rpx 24rpx; border-radius: var(--radius-full); font-size: var(--font-xs); background: var(--bg-primary); color: var(--text-secondary); }
.form__condition-chip--active { background: var(--accent); color: var(--accent-contrast); }

/* 底部常驻发布按钮 */
.publish-footer {
  position: fixed; left: 0; right: 0; bottom: 0;
  padding: var(--space-sm) var(--space-lg) calc(var(--space-sm) + var(--safe-bottom));
  background: var(--bg-card); box-shadow: var(--shadow-md);
}
.form__submit {
  width: 100%; height: 88rpx; background: var(--accent); color: var(--accent-contrast);
  border-radius: var(--radius-full); font-size: var(--font-lg); border: none; font-weight: 600;
  &[disabled] { opacity: 0.7; color: var(--accent-contrast); background: var(--accent); }
}
</style>
