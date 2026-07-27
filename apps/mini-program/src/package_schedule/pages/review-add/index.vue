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

    <!-- 评价 -->
    <view class="review-add-page__section">
      <view class="review-add-page__section-title">{{ t('评价') }}</view>
      <view v-for="(item, index) in commentArr" :key="index" class="review-add-page__form-item">
        <text class="review-add-page__label">
          <text v-if="item.name === '综合评价'" class="review-add-page__req">*</text>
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

const form = reactive({ name: '', teacher: '' })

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
  const overall = commentArr.find(c => c.name === '综合评价')
  if (!overall?.text) { Taro.showToast({ title: t('请填写综合评价'), icon: 'none' }); return }

  // D13修复: 构造完整的多维评价数据，不再丢弃其他维度
  const scores = commentArr
    .filter(c => c.text.trim())
    .map(c => ({ dimension: c.key, score: 5, comment: c.text.trim() }))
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
        scores,
        comment: combinedComment,
      })
    } else {
      // 新课程，先创建评分对象
      const createRes = await ratingApi.objectCreate({
        objectName: form.name,
        schoolId: auth.schoolId,
        teacher: form.teacher,
      } as Record<string, string | number | boolean | undefined>) as { objectId?: number; id?: number }
      const newId = createRes?.objectId || createRes?.id
      if (newId) {
        await ratingApi.score({
          objectId: newId,
          scores,
          comment: combinedComment,
        })
      }
    }
    Taro.showToast({ title: t('评价成功'), icon: 'success' })
    setTimeout(() => Taro.navigateBack({ delta: 2 }), 1500)
  } catch (e: unknown) {
    Taro.showToast({ title: (e as Error)?.message || t('提交失败'), icon: 'none' })
  } finally {
    submitting.value = false
  }
}
</script>

<style lang="scss">
.review-add-page { min-height: 100vh; background: #f5f5f5; padding-bottom: 160rpx; }
.review-add-page__section { background: #fff; border-radius: 16rpx; padding: 24rpx; margin: 16rpx; }
.review-add-page__section-title { font-size: 30rpx; font-weight: 700; color: #333; margin-bottom: 20rpx; }
.review-add-page__form-item { margin-bottom: 20rpx; }
.review-add-page__label { font-size: 28rpx; color: #333; display: flex; align-items: center; margin-bottom: 8rpx; font-weight: 500; }
.review-add-page__req { color: #ff4d4f; margin-right: 4rpx; }
.review-add-page__input { width: 100%; height: 72rpx; background: #f5f5f5; border-radius: 12rpx; padding: 0 24rpx; font-size: 28rpx; box-sizing: border-box; }
.review-add-page__textarea { width: 100%; min-height: 120rpx; background: #f5f5f5; border-radius: 12rpx; padding: 20rpx; font-size: 28rpx; box-sizing: border-box; }
.review-add-page__submit { width: calc(100% - 32rpx); height: 88rpx; background: #ff4d4f; color: #fff; border-radius: 44rpx; font-size: 32rpx; border: none; margin: 32rpx 16rpx; position: fixed; bottom: 24rpx; left: 16rpx; right: 16rpx; width: calc(100% - 32rpx); }
</style>
