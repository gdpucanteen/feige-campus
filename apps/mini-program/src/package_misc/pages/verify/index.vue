<template>
  <view class="verify-page">
    <CustomNavBar :title="t('校友认证')" show-back />

    <view class="verify-page__form">
      <!-- 当前学校 -->
      <view class="verify-page__item">
        <text class="verify-page__item-label">{{ t('当前认证院校') }}</text>
        <text class="verify-page__item-value">{{ schoolName || t('未选择学校') }}</text>
      </view>

      <!-- 姓名 -->
      <view class="verify-page__item">
        <text class="verify-page__item-label">{{ t('真实姓名') }}</text>
        <input v-model="form.realName" class="verify-page__item-input" :placeholder="t('请输入真实姓名')" />
      </view>

      <!-- 学号 -->
      <view class="verify-page__item">
        <text class="verify-page__item-label">{{ t('学号/工号') }}</text>
        <input v-model="form.stuNum" class="verify-page__item-input" :placeholder="t('请输入学号或工号')" />
      </view>

      <!-- 性别 -->
      <view class="verify-page__item">
        <text class="verify-page__item-label">{{ t('性别') }}</text>
        <picker :value="sexIndex" :range="sexPicker" @change="onSexChange">
          <view class="verify-page__item-picker">{{ sexPicker[sexIndex] }}</view>
        </picker>
      </view>

      <!-- 邮箱 -->
      <view class="verify-page__item">
        <text class="verify-page__item-label">{{ t('邮箱（选填）') }}</text>
        <input v-model="form.email" class="verify-page__item-input" :placeholder="t('请输入邮箱')" />
      </view>

      <!-- 上传证件照 -->
      <view class="verify-page__upload-title">
        <text>{{ t('请上传校友身份证明（需要清晰露出姓名或学号）') }}</text>
        <text>{{ imgList.length }}/1</text>
      </view>
      <view class="verify-page__upload-area">
        <view v-for="(img, i) in imgList" :key="i" class="verify-page__upload-img">
          <image :src="img" mode="aspectFill" @tap="previewImg(i)" />
          <view class="verify-page__upload-del t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap.stop="delImg(i)">✕</view>
        </view>
        <view v-if="imgList.length < 1" class="verify-page__upload-add t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="chooseImg">+</view>
      </view>
    </view>

    <!-- 隐私说明 -->
    <view class="verify-page__privacy">
      <text class="verify-page__privacy-title">{{ t('隐私说明') }}</text>
      <text class="verify-page__privacy-text">您好！作为一款针对中国高校用户的论坛社区类产品，根据2017年网信办《互联网论坛社区服务管理规定》的要求，我们必须要求所有用户后台实名，即授权我们获取用户手机号来保证用户提供真实身份信息。您的相关信息仅用于后台实名认证，并受到相关法律法规的保护。除法律法规的要求外，我们不会泄露给任何第三方、发布营销广告或有其他使用用途。</text>
      <text class="verify-page__privacy-text">{{ t('作为一款半私密性社区，所有用户需要统一的身份认同。所有用户使用本产品必须提交证明其校园学生/教职工等身份的证明。您的相关信息仅用作身份证明，并受到相关法律法规的保护。除法律法规的要求外，我们不会数字化采集其中任何敏感信息、泄露给任何第三方或有其他使用用途。') }}</text>
      <text class="verify-page__privacy-tip">{{ t('点击提交，即表示您同意并接受上述隐私说明。') }}</text>
    </view>

    <!-- 认证状态 -->
    <view v-if="verifyStatus" class="verify-page__status">
      <view class="verify-page__status-icon" :class="verifyStatusClass">{{ verifyStatusText }}</view>
      <text class="verify-page__status-desc">{{ verifyStatusDesc }}</text>
    </view>

    <!-- 提交按钮 -->
    <view class="verify-page__submit-wrap">
      <button class="verify-page__submit" :loading="submitting" :disabled="!!verifyStatus" @tap="handleSubmit">
        {{ verifyStatus ? t('已提交认证') : t('提交认证') }}
      </button>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, reactive, computed, onMounted } from 'vue'
import Taro from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { userApi, ossApi, contentApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'
import { applyVerificationImage } from './verify-upload.utils'

const { t } = useI18n()
const auth = useAuthStore()
const submitting = ref(false)
const uploadingImage = ref(false)
let uploadGeneration = 0
const sexIndex = ref(0)
const sexPicker = ['请选择', '男', '女']
const imgList = ref<string[]>([])
const schoolName = ref('')
type VerifyStatus = { state?: number; rejectReason?: string }
type School = { schoolId?: number; schoolName?: string }
const verifyStatus = ref<VerifyStatus | null>(null)

const form = reactive({
  realName: '',
  stuNum: '',
  email: '',
  sex: 0,
  idCardUrl: '',
})

onMounted(async () => {
  await checkVerifyStatus()
})

const checkVerifyStatus = async () => {
  try {
    // BUG-22修复: profile 接口返回公开 User 实体（无 userSchoolVO），
    // 认证状态改用现成的 GET /v1/user/verification（UserSchool: 0=待审核 1=已通过 2=已拒绝）
    const res = await userApi.getVerification() as unknown as (VerifyStatus & { schoolId?: number }) | null
    if (res && res.state !== null && res.state !== undefined) {
      verifyStatus.value = { state: res.state, rejectReason: res.rejectReason }
    }
  } catch (e) { console.warn('加载认证状态失败', e) }
  // 当前学校名从学校列表 fallback（profile 无 schoolName）
  try {
    const schools = await contentApi.getSchools() as School[]
    const found = Array.isArray(schools) ? schools.find((s) => s.schoolId === auth.schoolId) : null
    if (found) schoolName.value = found.schoolName || ''
  } catch (e) { console.warn('加载学校信息失败', e) }
}

const verifyStatusText = computed(() => {
  if (!verifyStatus.value) return ''
  const state = verifyStatus.value.state
  if (state === 0) return '审核中'
  if (state === 1) return '已认证'
  if (state === 2) return '认证失败'
  return ''
})

const verifyStatusClass = computed(() => {
  if (!verifyStatus.value) return ''
  const state = verifyStatus.value.state
  if (state === 0) return 'pending'
  if (state === 1) return 'success'
  if (state === 2) return 'fail'
  return ''
})

const verifyStatusDesc = computed(() => {
  if (!verifyStatus.value) return ''
  const state = verifyStatus.value.state
  if (state === 0) return '您的认证申请正在审核中，请耐心等待'
  if (state === 1) return '恭喜！您已通过校友认证'
  if (state === 2) return `认证未通过：${verifyStatus.value.rejectReason || t('请重新提交')}`
  return ''
})

const onSexChange = (e: { detail: { value: number | string | number[] } }) => {
  const v = Number(e.detail.value)
  sexIndex.value = v
  form.sex = v
}

const chooseImg = () => {
  if (uploadingImage.value) return
  uploadingImage.value = true
  try {
    Taro.chooseImage({
      count: 1,
      sizeType: ['compressed'],
      fail: () => {
        uploadingImage.value = false
      },
      success: async (res) => {
        const generation = ++uploadGeneration
        try {
          const tempPath = res.tempFilePaths?.[0]
          if (!tempPath) return
          Taro.showLoading({ title: t('上传中...') })
          const url = await ossApi.uploadImage(tempPath, 'verify')
          if (generation === uploadGeneration) {
            const next = applyVerificationImage(imgList.value, url)
            imgList.value = next.images
            form.idCardUrl = next.idCardUrl
          }
        } catch {
          Taro.showToast({ title: t('上传失败'), icon: 'none' })
        } finally {
          if (generation === uploadGeneration) {
            uploadingImage.value = false
            Taro.hideLoading()
          }
        }
      }
    })
  } catch {
    uploadingImage.value = false
  }
}

const delImg = (index: number) => {
  uploadGeneration++
  uploadingImage.value = false
  Taro.hideLoading()
  imgList.value.splice(index, 1)
  form.idCardUrl = imgList.value[0] || ''
}

const previewImg = (index: number) => {
  Taro.previewImage({ urls: imgList.value, current: imgList.value[index] })
}

const handleSubmit = async () => {
  if (!form.realName) { Taro.showToast({ title: t('请输入真实姓名'), icon: 'none' }); return }
  if (!form.stuNum) { Taro.showToast({ title: t('请输入学号/工号'), icon: 'none' }); return }
  if (!form.idCardUrl) { Taro.showToast({ title: t('请上传身份证明'), icon: 'none' }); return }

  submitting.value = true
  try {
    // D16修复: 先调用认证接口（主操作），成功后再更新资料（次要操作）
    // 避免认证失败但资料已修改的不一致状态
    await userApi.submitVerification({
      stuNum: form.stuNum,
      realName: form.realName,
      idCardUrl: form.idCardUrl,
      email: form.email,
      sex: form.sex,
    })

    // 认证提交成功后，更新用户资料（非关键操作，失败不影响认证流程）
    try {
      await userApi.updateProfile({
        email: form.email,
        sex: form.sex,
      } as Record<string, string | number | boolean | undefined>)
    } catch (profileErr) {
      console.warn('资料更新失败（不影响认证流程）', profileErr)
    }

    Taro.showToast({ title: t('认证申请已提交'), icon: 'success' })
    verifyStatus.value = { state: 0 }
    await checkVerifyStatus()
  } catch (e) {
    Taro.showToast({ title: e instanceof Error ? e.message : t('提交失败'), icon: 'none' })
  } finally {
    submitting.value = false
  }
}
</script>

<style lang="scss">
.verify-page {
  min-height: 100vh; background: var(--bg-primary); padding-bottom: 60rpx;

  &__form { background: var(--bg-card); margin: 16rpx; border-radius: 16rpx; padding: 0 24rpx; }
  &__item { display: flex; align-items: center; padding: 28rpx 0; border-bottom: 1rpx solid var(--separator); }
  &__item:last-child { border: none; }
  &__item-label { width: 200rpx; font-size: var(--fs-28); color: var(--text-primary); font-weight: 500; flex-shrink: 0; }
  &__item-value { flex: 1; font-size: var(--fs-28); color: var(--text-secondary); }
  &__item-input { flex: 1; font-size: var(--fs-28); }
  &__item-picker { flex: 1; font-size: var(--fs-28); color: var(--text-primary); }

  &__upload-title { display: flex; justify-content: space-between; padding: 24rpx 0; font-size: var(--fs-26); color: var(--text-secondary); }
  &__upload-area { display: flex; flex-wrap: wrap; padding-bottom: 24rpx; gap: 16rpx; }
  &__upload-img { position: relative; width: 200rpx; height: 200rpx; }
  &__upload-img image { width: 100%; height: 100%; border-radius: 12rpx; }
  &__upload-del { position: absolute; top: -10rpx; right: -10rpx; width: 40rpx; height: 40rpx; background: var(--danger); color: #fff; border-radius: 50%; text-align: center; line-height: 40rpx; font-size: var(--fs-24); }
  &__upload-add { width: 200rpx; height: 200rpx; border: 2rpx dashed var(--border-color); border-radius: 12rpx; display: flex; align-items: center; justify-content: center; font-size: var(--fs-64); color: var(--text-disabled); }

  &__privacy { margin: 16rpx; padding: 24rpx; background: var(--bg-card); border-radius: 16rpx; }
  &__privacy-title { font-size: var(--fs-24); font-weight: 700; color: var(--text-secondary); display: block; margin-bottom: 12rpx; }
  &__privacy-text { font-size: var(--fs-24); color: var(--text-secondary); line-height: 1.8; display: block; margin-bottom: 12rpx; text-indent: 2em; }
  &__privacy-tip { font-size: var(--fs-24); color: var(--text-secondary); display: block; text-indent: 2em; }

  &__status { margin: 16rpx; padding: 32rpx; background: var(--bg-card); border-radius: 16rpx; text-align: center; }
  &__status-icon { font-size: var(--fs-32); font-weight: 700; padding: 16rpx 32rpx; border-radius: 12rpx; display: inline-block; }
  &__status-icon.pending { background: var(--warning-bg); color: var(--warning); }
  &__status-icon.success { background: var(--success-bg); color: var(--success); }
  &__status-icon.fail { background: var(--danger-bg); color: var(--danger); }
  &__status-desc { font-size: var(--fs-26); color: var(--text-tertiary); display: block; margin-top: 16rpx; }

  &__submit-wrap { padding: 24rpx; }
  &__submit { width: 100%; height: 88rpx; background: var(--accent); color: #fff; border-radius: 44rpx; font-size: var(--fs-32); border: none; }
  &__submit[disabled] { background: #ccc; }
}
</style>
