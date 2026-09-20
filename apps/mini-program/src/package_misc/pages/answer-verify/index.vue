<template>
  <view class="answer-verify-page">
    <CustomNavBar :title="t('答题认证')" show-back />

    <view v-if="!showResult" class="answer-verify-page__content">
      <view class="answer-verify-page__tip">{{ t('请回答以下问题，答对3题即可通过认证') }}</view>

      <view v-for="(q, qi) in questions" :key="qi" class="answer-verify-page__question">
        <view class="answer-verify-page__question-title">
          <text class="answer-verify-page__question-num">{{ qi + 1 }}.</text>
          <text class="answer-verify-page__question-text">{{ q.title }}</text>
        </view>
        <radio-group @change="answerHandler(qi)">
          <label v-for="(opt, oi) in q.options" :key="oi" class="answer-verify-page__option">
            <radio :value="opt.key" style="transform:scale(0.7)" color="#4f46e5" />
            <text class="answer-verify-page__option-text">{{ opt.content }}</text>
          </label>
        </radio-group>
      </view>

      <button class="answer-verify-page__submit" :loading="submitting" @tap="handleSubmit">{{ t('提 交') }}</button>
    </view>

    <!-- 结果弹窗 -->
    <view v-if="showResult" class="answer-verify-page__result">
      <view class="answer-verify-page__result-card">
        <view class="answer-verify-page__result-header" :class="{ success: correctNum >= 3, fail: correctNum < 3 }">
          <text class="answer-verify-page__result-title">{{ correctNum >= 3 ? t('认证成功') : t('认证失败') }}</text>
        </view>
        <view class="answer-verify-page__result-body">
          <text v-if="correctNum >= 3" class="answer-verify-page__result-text">
            你答对了{{ correctNum }}道题，认证成功
          </text>
          <text v-else class="answer-verify-page__result-text">
            你答对了{{ correctNum }}道题，认证未通过
          </text>

          <view v-if="correctNum < 3 && usedCount < 3" class="answer-verify-page__result-actions">
            <button class="answer-verify-page__result-btn retry" @tap="retry">{{ t('再次答题') }}</button>
          </view>
          <view v-if="correctNum < 3 && usedCount >= 3" class="answer-verify-page__result-actions">
            <text class="answer-verify-page__result-warn">{{ t('答题机会已用完，请尝试人工认证') }}</text>
            <button class="answer-verify-page__result-btn manual" @tap="goManualVerify">{{ t('人工认证') }}</button>
          </view>

          <button class="answer-verify-page__result-btn home" @tap="goHome">{{ t('返回首页') }}</button>
        </view>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, reactive, onMounted } from 'vue'
import Taro from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { userApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const auth = useAuthStore()
const submitting = ref(false)
const showResult = ref(false)
const correctNum = ref(0)
const usedCount = ref(0)
const answers = reactive<Record<number, string>>({})

// 修复V1: 题库从后端API获取，不再前端硬编码
type QuestionOption = { key?: string; content?: string }
type Question = { id?: string | number; title?: string; options: QuestionOption[] }
const questions = ref<Question[]>([])

onMounted(() => {
  loadQuestions()
})

const loadQuestions = async () => {
  try {
    const res = await Taro.request({
      url: `${process.env.TARO_APP_API || ''}/v1/examine/questions?count=5&schoolId=${auth.schoolId || ''}`,
      header: { Authorization: `Bearer ${auth.accessToken || ''}` },
    })
    if (res.data?.code === 200 && res.data.data) {
      questions.value = res.data.data.map((q: { id?: string | number; question?: string; options?: string }) => ({
        id: q.id,
        title: q.question,
        options: q.options ? JSON.parse(q.options) : [],
      }))
      questions.value.sort(() => Math.random() - 0.5)
    } else {
      Taro.showToast({ title: t('获取题目失败'), icon: 'none' })
    }
  } catch {
    Taro.showToast({ title: t('获取题目失败'), icon: 'none' })
  }
}

const onAnswerChange = (qi: number, value: string) => {
  answers[qi] = value
}
const answerHandler = (qi: number) => (e: unknown) => {
  onAnswerChange(qi, (e as { detail?: { value?: string } }).detail?.value ?? '')
}

const handleSubmit = async () => {
  if (Object.keys(answers).length < questions.value.length) {
    Taro.showToast({ title: t('请回答所有问题'), icon: 'none' })
    return
  }

  submitting.value = true
  try {
    // 修复V1: 提交答案到后端判分，不再前端本地判分
    const answerList = questions.value.map((q, i) => ({
      questionId: q.id,
      answer: answers[i] || '',
    }))
    const res = await Taro.request({
      url: `${process.env.TARO_APP_API || ''}/v1/examine/submit`,
      method: 'POST',
      header: {
        Authorization: `Bearer ${auth.accessToken || ''}`,
        'Content-Type': 'application/json',
      },
      data: { answers: answerList },
    })
    const result = res.data?.data || {}
    correctNum.value = result.correctCount || 0
    usedCount.value++
    showResult.value = true

    // 如果认证通过，调用后端认证接口
    if (result.passed) {
      try {
        await (userApi as unknown as Record<string, (data: Record<string, string | number | boolean | undefined>) => Promise<unknown>>).submitVerification({
          stuNum: 'ANSWER_VERIFY',
          realName: auth.user?.nickname || t('答题认证'),
          idCardUrl: '',
        })
      } catch (e) { console.warn('认证接口调用失败', e) }
    }
  } catch (e) {
    Taro.showToast({ title: e instanceof Error ? e.message : t('提交失败'), icon: 'none' })
  } finally {
    submitting.value = false
  }
}

const retry = () => {
  showResult.value = false
  Object.keys(answers).forEach(k => delete answers[parseInt(k)])
  loadQuestions()
}

const goManualVerify = () => {
  Taro.redirectTo({ url: '/package_misc/pages/verify/index' })
}

const goHome = () => {
  Taro.reLaunch({ url: '/pages/index/index' })
}
</script>

<style lang="scss">
.answer-verify-page {
  min-height: 100vh; background: var(--bg-primary);

  &__content { padding: 16rpx; }
  &__tip { font-size: var(--fs-26); color: var(--text-tertiary); padding: 24rpx; text-align: center; }

  &__question { background: var(--bg-card); border-radius: 16rpx; padding: 24rpx; margin-bottom: 16rpx; }
  &__question-title { display: flex; margin-bottom: 20rpx; }
  &__question-num { font-size: var(--fs-32); font-weight: 700; color: var(--accent); margin-right: 12rpx; }
  &__question-text { font-size: var(--fs-32); font-weight: 600; color: var(--text-primary); }
  &__option { display: flex; align-items: center; height: 80rpx; }
  &__option-text { font-size: var(--fs-28); color: var(--text-primary); }

  &__submit { width: 60%; height: 80rpx; background: var(--accent); color: #fff; border-radius: 40rpx; font-size: var(--fs-30); font-weight: 600; border: none; margin: 32rpx auto; display: block; }

  &__result { display: flex; align-items: center; justify-content: center; min-height: 80vh; }
  &__result-card { width: 80%; background: var(--bg-card); border-radius: 24rpx; overflow: hidden; }
  &__result-header { padding: 40rpx; text-align: center; }
  &__result-header.success { background: var(--success); }
  &__result-header.fail { background: var(--danger); }
  &__result-title { font-size: var(--fs-36); font-weight: 700; color: #fff; }
  &__result-body { padding: 40rpx; text-align: center; }
  &__result-text { font-size: var(--fs-28); color: var(--text-primary); display: block; margin-bottom: 32rpx; }
  &__result-actions { margin-bottom: 24rpx; }
  &__result-warn { font-size: var(--fs-26); color: var(--danger); display: block; margin-bottom: 16rpx; }
  &__result-btn { width: 50%; height: 72rpx; border-radius: 36rpx; font-size: var(--fs-28); font-weight: 600; border: none; margin: 12rpx auto; display: block; }
  &__result-btn.retry { background: var(--success); color: #fff; }
  &__result-btn.manual { background: var(--accent); color: #fff; }
  &__result-btn.home { background: var(--bg-primary); color: var(--text-primary); }
}
</style>
