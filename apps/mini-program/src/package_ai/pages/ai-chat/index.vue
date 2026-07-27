<template>
  <view class="ai-page">
    <CustomNavBar :title="t('AI助手')" show-back />
    <scroll-view scroll-y class="ai-msgs" :scroll-top="scrollTop">
      <view v-for="(msg, i) in messages" :key="i" :class="['ai-msg', msg.role === 'user' ? 'ai-msg--user' : 'ai-msg--bot']">
        <text>{{ msg.content }}</text>
      </view>
      <view v-if="thinking" class="ai-msg ai-msg--bot"><text>思考中...</text></view>
    </scroll-view>
    <view class="ai-input">
      <input v-model="input" class="ai-input__field" :placeholder="t('问点什么...')" @confirm="send" />
      <button class="ai-input__btn" @tap="send">{{ t('发送') }}</button>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, nextTick } from 'vue'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { aiApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const auth = useAuthStore()

const messages = ref<{ role: string; content: string }[]>([{ role: 'bot', content: t('你好！我是肥哥校园AI助手，有什么可以帮你的？') }])
const input = ref('')
const thinking = ref(false)
const scrollTop = ref(0)

const send = async () => {
  if (!input.value.trim() || thinking.value) return
  const text = input.value
  messages.value.push({ role: 'user', content: text })
  input.value = ''
  thinking.value = true
  await nextTick()
  scrollTop.value = 99999

  // M7修复: 调用真实 AI API 替代 setTimeout + 硬编码回复
  try {
    const res = await aiApi.search({ text, schoolId: auth.schoolId }) as string | { answer?: string; content?: string; message?: string }
    const reply = typeof res === 'string' ? res : (res?.answer || res?.content || res?.message || t('收到，请稍等...'))
    messages.value.push({ role: 'bot', content: reply })
  } catch (e: unknown) {
    // M7修复: 真实错误提示代替硬编码回复
    messages.value.push({ role: 'bot', content: `抱歉，AI 服务暂时不可用: ${(e as Error)?.message || t('网络错误')}` })
  } finally {
    thinking.value = false
    nextTick(() => { scrollTop.value = 99999 })
  }
}
</script>

<style lang="scss">
.ai-page { height: 100vh; display: flex; flex-direction: column; background: #f5f5f5; }
.ai-msgs { flex: 1; padding: 24rpx; }
.ai-msg { max-width: 80%; padding: 20rpx 24rpx; border-radius: 16rpx; margin-bottom: 16rpx; font-size: 28rpx; }
.ai-msg--user { background: #4f46e5; color: #fff; margin-left: auto; }
.ai-msg--bot { background: #fff; color: #333; }
.ai-input { display: flex; padding: 16rpx; background: #fff; border-top: 1rpx solid #f0f0f0; }
.ai-input__field { flex: 1; height: 72rpx; background: #f5f5f5; border-radius: 36rpx; padding: 0 24rpx; font-size: 28rpx; }
.ai-input__btn { margin-left: 16rpx; background: #4f46e5; color: #fff; border-radius: 36rpx; padding: 0 32rpx; font-size: 28rpx; border: none; }
</style>
