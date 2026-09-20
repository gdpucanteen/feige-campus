<template>
  <view class="review-add-page">
    <CustomNavBar :title="t('添加评价')" show-back />

    <!-- 课程信息 -->
    <view class="review-add-page__section">
      <view class="review-add-page__section-title">{{ t('课程信息') }}</view>
      <view class="review-add-page__form-item">
        <text class="review-add-page__label"><text class="review-add-page__req">*</text>{{ t('课程名称') }}</text>
        <input v-model="form.name" class="review-add-page__input" :placeholder="t('请输入课程名称')" />
      </view>
      <view class="review-add-page__form-item">
        <text class="review-add-page__label"><text class="review-add-page__req">*</text>{{ t('老师') }}</text>
        <input v-model="form.teacher" class="review-add-page__input" :placeholder="t('请输入老师名')" />
      </view>
    </view>

    <!-- 评分 -->
    <view class="review-add-page__section">
      <view class="review-add-page__section-title">{{ t('评分') }}</view>
      <view class="review-add-page__form-item">
        <text class="review-add-page__label"><text class="review-add-page__req">*</text>{{ t('总分（1-10分）') }}</text>
        <picker mode="selector" :range="scoreOptions" :value="form.score > 0 ? form.score - 1 : 0" @change="(e: PickerEvent) => form.score = scoreOptions[Number(e.detail.value)]">
          <view class="review-add-page__input review-add-page__picker-value">{{ form.score > 0 ? `${form.score} ${t('分')}` : t('请选择总分') }}</view>
        </picker>
      </view>
    </view>

    <!-- 评价 -->
    <view class="review-add-page__section">
      <view class="review-add-page__section-title">{{ t('评价') }}</view>
      <view v-for="(item, index) in commentArr" :key="index" class="review-add-page__form-item">
        <text class="review-add-page__label">
          <text v-if="item.key === 'overall'" class="review-add-page__req">*</text>
          {{ item.name }}
        </text>
        <textarea v-model="item.text" class="review-add-page__textarea" :placeholder="t('请输入评价...')" maxlength="1500" :auto-height="true" />
      </view>
    </view>

    <button class="review-add-page__submit" :loading="submitting" @tap="handleSubmit">{{ t('提 交') }}</button>
  </view>
</template>

<script setup lang="ts">
import { ref, reactive } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { ratingApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const auth = useAuthStore()
const submitting = ref(false)
const objectId = ref('')

interface PickerEvent { detail: { value: string | number } }
const scoreOptions = Array.from({ length: 10 }, (_, i) => i + 1)

const form = reactive({ name: '', teacher: '', score: 0 })

const commentArr = reactive([
  { key: 'overall', name: t('综合评价'), text: '' },
  { key: 'difficulty', name: t('课程难度'), text: '' },
  { key: 'grading', name: t('考核方式'), text: '' },
  { key: 'homework', name: t('作业量'), text: '' },
  { key: 'experience', name: t('上课体验'), text: '' },
])

useLoad((options) => {
  if (options?.id) objectId.value = options.id
if (options?.name) { try { form.name = decodeURIComponent(options.name) } catch { form.name = options.name } }
if (options?.teacher) { try { form.teacher = decodeURIComponent(options.teacher) } catch { form.teacher = options.teacher } }
})

const handleSubmit = async () => {
  if (!form.name) { Taro.showToast({ title: t('请输入课程名称'), icon: 'none' }); return }
  if (!form.teacher) { Taro.showToast({ title: t('请输入老师名'), icon: 'none' }); return }
  // BUG-35修复: 按 key 匹配必填项（原先用中文字面量匹配 t() 后的文案，非中文语言下永远校验失败）
  const overall = commentArr.find(c => c.key === 'overall')
  if (!overall?.text) { Taro.showToast({ title: t('请填写综合评价'), icon: 'none' }); return }
  if (!form.score || form.score <= 0) { Taro.showToast({ title: t('请选择总分'), icon: 'none' }); return }

  // BUG-9修复: 后端 UserRating 实体只有 score(Double)/comment 字段，
  // 原先只发 scores 数组（被 Jackson 丢弃）触发"分数不能为空"校验，提交必失败。
  // 各维度文字合并进 comment；总分放入 score。
  const commentParts = commentArr
    .filter(c => c.text.trim())
    .map(c => `【${c.name}】${c.text.trim()}`)
  const combinedComment = commentParts.join('\n')

  submitting.value = true
  try {
    if (objectId.value) {
      // 已有课程，直接评分
      await ratingApi.score({
        objectId: parseInt(objectId.value),
        score: form.score,
        comment: combinedComment,
      })
    } else {
      // 新课程，先创建评分对象
      // 注: RatingObject 实体无 teacher 列，教师名放入 description（/v1/rating/search 会匹配 description，从而支持按老师名搜索）
      const createRes = await ratingApi.objectCreate({
        objectName: form.name,
        schoolId: auth.schoolId,
        description: `${t('任课老师')}：${form.teacher}`,
      })
      const newId = createRes?.objectId || createRes?.id
      if (newId) {
        await ratingApi.score({
          objectId: newId,
          score: form.score,
          comment: combinedComment,
        })
      }
    }
    Taro.showToast({ title: t('评价成功'), icon: 'success' })
    // BUG-35修复: 按实际页面栈深度返回，避免 FAB 直入口径下多退一页
    setTimeout(() => {
      const depth = Taro.getCurrentPages().length
      Taro.navigateBack({ delta: Math.min(2, Math.max(1, depth - 1)) })
    }, 1500)
  } catch (e: unknown) {
    Taro.showToast({ title: (e as Error)?.message || t('提交失败'), icon: 'none' })
  } finally {
    submitting.value = false
  }
}
</script>

<style lang="scss">
.review-add-page { min-height: 100vh; background: var(--bg-primary); padding-bottom: 160rpx; }
.review-add-page__section { background: var(--bg-card); border-radius: 16rpx; padding: 24rpx; margin: 16rpx; }
.review-add-page__section-title { font-size: var(--fs-30); font-weight: 700; color: var(--text-primary); margin-bottom: 20rpx; }
.review-add-page__form-item { margin-bottom: 20rpx; }
.review-add-page__label { font-size: var(--fs-28); color: var(--text-primary); display: flex; align-items: center; margin-bottom: 8rpx; font-weight: 500; }
.review-add-page__req { color: var(--danger); margin-right: 4rpx; }
.review-add-page__input { width: 100%; height: 72rpx; background: var(--bg-primary); border-radius: 12rpx; padding: 0 24rpx; font-size: var(--fs-28); box-sizing: border-box; }
.review-add-page__textarea { width: 100%; min-height: 120rpx; background: var(--bg-primary); border-radius: 12rpx; padding: 20rpx; font-size: var(--fs-28); box-sizing: border-box; }
.review-add-page__picker-value { display: flex; align-items: center; color: var(--text-primary); }
.review-add-page__submit { width: calc(100% - 32rpx); height: 88rpx; background: var(--danger); color: #fff; border-radius: 44rpx; font-size: var(--fs-32); border: none; margin: 32rpx 16rpx; position: fixed; bottom: 24rpx; left: 16rpx; right: 16rpx; width: calc(100% - 32rpx); }
</style>
