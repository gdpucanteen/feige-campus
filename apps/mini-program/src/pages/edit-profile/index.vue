<template>
  <view class="edit-profile">
    <CustomNavBar :title="t('编辑资料')" show-back />
    <view class="edit-profile__form">
      <!-- 头像 -->
      <view class="edit-profile__item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="chooseAvatar">
        <text class="edit-profile__label">{{ t('头像') }}</text>
        <view class="edit-profile__avatar-wrap">
          <image
            v-if="form.headimgUrl"
            class="edit-profile__avatar"
            :src="form.headimgUrl"
            mode="aspectFill"
          />
          <view v-else class="edit-profile__avatar edit-profile__avatar--placeholder">
            <text>{{ (form.nickName || t('肥'))[0] }}</text>
          </view>
          <text class="edit-profile__arrow">›</text>
        </view>
      </view>
      <!-- AI1: 昵称字数提示 -->
      <view class="edit-profile__item">
        <text class="edit-profile__label">{{ t('昵称') }}</text>
        <view class="edit-profile__input-wrap">
          <input
            v-model="form.nickName"
            class="edit-profile__input"
            :placeholder="t('请输入昵称')"
            :maxlength="20"
            @blur="validateNickName"
          />
          <text class="edit-profile__count">{{ form.nickName.length }}/20</text>
        </view>
        <text v-if="nickNameError" class="edit-profile__error">{{ nickNameError }}</text>
      </view>
      <!-- 简介 -->
      <view class="edit-profile__item">
        <text class="edit-profile__label">{{ t('简介') }}</text>
        <input
          v-model="form.introduction"
          class="edit-profile__input"
          :placeholder="t('一句话介绍自己')"
          :maxlength="50"
        />
      </view>
      <!-- 城市 -->
      <view class="edit-profile__item">
        <text class="edit-profile__label">{{ t('城市') }}</text>
        <input
          v-model="form.city"
          class="edit-profile__input"
          :placeholder="t('所在城市')"
          :maxlength="20"
        />
      </view>
      <!-- 性别 -->
      <view class="edit-profile__item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="showGenderPicker = true">
        <text class="edit-profile__label">{{ t('性别') }}</text>
        <view class="edit-profile__value-wrap">
          <text class="edit-profile__value">{{ genderText }}</text>
          <text class="edit-profile__arrow">›</text>
        </view>
      </view>
      <!-- BUG-20修复: 后端 UpdateProfileRequest 无 stuNum 字段且公开资料接口永远返回 stuNum=null
           （学号校验入口是 /v1/user/verification），此输入框为纯摆设，已移除 -->
      <!-- BUG-20修复: 后端 UpdateProfileRequest 无兴趣标签字段，selectedTags 选了也无法落库，假功能已移除 -->
      <!-- 隐私开关 -->
      <view class="edit-profile__item edit-profile__item--switch">
        <text class="edit-profile__label">{{ t('不允许别人访问我的主页') }}</text>
        <switch
          :checked="noHomepageView"
          color="#4F46E5"
          @change="handleHomepageViewChange"
        />
      </view>
    </view>

    <!-- 保存按钮 -->
    <view class="edit-profile__save-wrap">
      <button class="edit-profile__save-btn" :disabled="saving" @tap="handleSave">
        {{ saving ? t('保存中...') : t('保存') }}
      </button>
    </view>

    <!-- 注销账号 -->
    <view class="edit-profile__logout">
      <button class="edit-profile__logout-btn" @tap="handleLogout">{{ t('注销账号') }}</button>
    </view>

    <!-- 性别选择弹窗 -->
    <view v-if="showGenderPicker" class="edit-profile__mask t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="showGenderPicker = false">
      <view class="edit-profile__picker t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap.stop>
        <view class="edit-profile__picker-header">
          <text class="edit-profile__picker-title">{{ t('选择性别') }}</text>
          <text class="edit-profile__picker-close t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="showGenderPicker = false">✕</text>
        </view>
        <view
          v-for="opt in genderOptions"
          :key="opt.value"
          class="edit-profile__picker-item t-press"
          :class="{ 'edit-profile__picker-item--active': form.sex === opt.value }"
          hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="selectGender(opt.value)">
          <text>{{ opt.label }}</text>
        </view>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, reactive, computed } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { userApi, ossApi } from '@/services/api'
import { request } from '@/services/api/core'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
/** 后端实际返回的用户资料字段（与 UserVO 命名不同） */
interface ProfileResponse {
  headimgUrl?: string
  nickName?: string
  introduction?: string
  city?: string
  sex?: number
  homepageView?: number
  /** V57: 主页隐藏开关（0=公开, 1=隐藏），与 homepageView 访问计数器无关 */
  noHomepageView?: number
  /** V57: 禁止被关注开关（0=允许, 1=禁止） */
  banFollow?: number
}

const auth = useAuthStore()
const saving = ref(false)
const showGenderPicker = ref(false)
const noHomepageView = ref(false)

// BUG-20修复: 移除 stuNum（后端 UpdateProfileRequest 无此字段，发了也被忽略）
const form = reactive({
  headimgUrl: '',
  nickName: '',
  introduction: '',
  city: '',
  sex: 0,
})

const genderOptions = [
  { label: t('未知'), value: 0 },
  { label: t('男'), value: 1 },
  { label: t('女'), value: 2 },
]

const genderText = computed(() => {
  return genderOptions.find(g => g.value === form.sex)?.label || t('未知')
})

useLoad(() => {
  loadProfile()
})

const loadProfile = async () => {
  try {
    // BUG-20修复: 编辑自己的资料改用 getMyProfile()（GET /v1/user/me），
    // 此前走公开资料接口 GET /v1/user/profile/{id}，每次进入编辑页都给自己主页浏览量 +1
    const res = await userApi.getMyProfile() as unknown as ProfileResponse
    form.headimgUrl = res.headimgUrl || ''
    form.nickName = res.nickName || ''
    form.introduction = res.introduction || ''
    form.city = res.city || ''
    form.sex = res.sex || 0
    // V57修复: 改读专用隐私字段，原 homepageView===0 是把访问计数器误当开关
    noHomepageView.value = res.noHomepageView === 1
  } catch {
    Taro.showToast({ title: t('加载失败'), icon: 'none' })
  }
}

const chooseAvatar = () => {
  Taro.chooseImage({
    count: 1,
    sizeType: ['compressed'],
    sourceType: ['album', 'camera'],
    success: async (res) => {
      const tempPath = res.tempFilePaths[0]
      Taro.showLoading({ title: t('上传中...'), mask: true })
      try {
        const url = await ossApi.uploadImage(tempPath, 'user/headImg')
        form.headimgUrl = url
        Taro.hideLoading()
      } catch {
        Taro.hideLoading()
        Taro.showToast({ title: t('上传失败'), icon: 'none' })
      }
    }
  })
}

// AI1: 昵称校验
const nickNameError = ref('')
const validateNickName = (): string => {
  const name = form.nickName.trim()
  if (!name) {
    nickNameError.value = t('请输入昵称')
    return nickNameError.value
  }
  if (name.length < 2) {
    nickNameError.value = t('昵称至少2个字符')
    return nickNameError.value
  }
  // 检查特殊字符
  if (/[<>{}\\|`~]/.test(name)) {
    nickNameError.value = t('昵称不能包含特殊字符')
    return nickNameError.value
  }
  nickNameError.value = ''
  return ''
}

const selectGender = (value: number) => {
  form.sex = value
  showGenderPicker.value = false
}

const handleHomepageViewChange = async (e: Event) => {
  const detail = (e as unknown as { detail: { value: boolean } }).detail
  const visible = detail.value ? 0 : 1
  try {
    await userApi.setHomepageView(visible)
    noHomepageView.value = detail.value
    Taro.showToast({ title: t('设置成功'), icon: 'none', duration: 800 })
  } catch {
    Taro.showToast({ title: t('设置失败'), icon: 'none' })
  }
}

const handleSave = async () => {
  // AI1: 昵称校验
  const nickError = validateNickName()
  if (nickError) {
    Taro.showToast({ title: nickError, icon: 'none' })
    return
  }
  if (!form.nickName.trim()) {
    Taro.showToast({ title: t('请输入昵称'), icon: 'none' })
    return
  }
  saving.value = true
  try {
    // BUG-20修复: 后端 UpdateProfileRequest 仅接受 nickName/sex/city/email/introduction/headimgUrl，
    // 移除被忽略的 stuNum；兴趣标签后端无对应字段一并移除
    await userApi.updateProfile({
      nickName: form.nickName.trim(),
      headimgUrl: form.headimgUrl,
      introduction: form.introduction,
      city: form.city,
      sex: form.sex,
    })
    // BUG-20修复: 保存成功后同步 auth store，返回"我的"页立即显示新昵称/头像
    // （auth store 无刷新 action，此处直接更新内存中的 user 对象，Pinia 响应式生效）
    if (auth.user) {
      auth.user.nickname = form.nickName.trim()
      auth.user.nickName = form.nickName.trim()
      if (form.headimgUrl) {
        auth.user.avatarUrl = form.headimgUrl
        auth.user.headimgUrl = form.headimgUrl
      }
      auth.user.introduction = form.introduction
      auth.user.city = form.city
    }
    Taro.showToast({ title: t('保存成功'), icon: 'success' })
    setTimeout(() => Taro.navigateBack(), 800)
  } catch {
    Taro.showToast({ title: t('保存失败'), icon: 'none' })
  } finally {
    saving.value = false
  }
}

const handleLogout = () => {
  Taro.showModal({
    title: t('账号注销'),
    content: t('注销将永久删除所有数据且不可恢复，确定继续吗？'),
    confirmText: t('确定注销'),
    confirmColor: '#ff4d4f',
    success: async (res) => {
      if (res.confirm) {
        Taro.showLoading({ title: t('处理中...'), mask: true })
        try {
          // BUG-13修复: "注销账号"必须调用专用端点 DELETE /v1/user/account（真实清理+冷静期），
          // 此前误调 POST /v1/user/logout（仅会话登出），账号数据并未删除
          await request<void>({ url: '/v1/user/account', method: 'DELETE' })
          Taro.hideLoading()
          auth.logout()
          Taro.showToast({ title: t('账号已注销'), icon: 'none' })
          setTimeout(() => Taro.reLaunch({ url: '/pages/login/index' }), 1000)
        } catch {
          Taro.hideLoading()
          // MP-EDITPROFILE-01修复: API 失败时（如 401 token 已过期），仍然清除本地状态并跳转登录页
          auth.logout()
          Taro.showToast({ title: t('注销失败，已退出登录'), icon: 'none' })
          setTimeout(() => Taro.reLaunch({ url: '/pages/login/index' }), 1000)
        }
      }
    }
  })
}
</script>

<style lang="scss">
.edit-profile {
  min-height: 100vh; background: var(--bg-primary);

  &__form {
    margin: 24rpx; background: var(--bg-card); border-radius: 16rpx; overflow: hidden;
  }

  &__item {
    display: flex; align-items: center; padding: 24rpx;
    border-bottom: var(--hairline) solid var(--border-light);
    &--switch { justify-content: space-between; }
  }

  &__label { font-size: var(--fs-28); color: var(--text-primary); width: 200rpx; flex-shrink: 0; }

  &__input { flex: 1; font-size: var(--fs-28); color: var(--text-primary); text-align: right; }

  &__value-wrap { flex: 1; display: flex; align-items: center; justify-content: flex-end; gap: 8rpx; }
  &__value { font-size: var(--fs-28); color: var(--text-tertiary); }
  &__arrow { font-size: var(--fs-36); color: var(--text-disabled); }

  &__avatar-wrap { flex: 1; display: flex; align-items: center; justify-content: flex-end; gap: 8rpx; }
  &__avatar {
    width: 80rpx; height: 80rpx; border-radius: 50%;
    &--placeholder {
      background: var(--accent); color: #fff;
      display: flex; align-items: center; justify-content: center;
      font-size: var(--fs-32);
    }
  }

  &__save-wrap { padding: 32rpx 24rpx 16rpx; }
  &__save-btn {
    width: 100%; height: 88rpx; border-radius: 44rpx;
    background: var(--accent); color: #fff; font-size: var(--fs-30);
    border: none; line-height: 88rpx;
    &[disabled] { opacity: 0.6; }
  }

  &__logout { padding: 16rpx 24rpx; }
  &__logout-btn {
    width: 100%; height: 80rpx; border-radius: 40rpx;
    background: var(--bg-card); color: var(--danger); font-size: var(--fs-28);
    border: 1px solid var(--danger); line-height: 80rpx;
  }

  &__mask {
    position: fixed; top: 0; left: 0; right: 0; bottom: 0;
    background: rgba(0,0,0,0.5); z-index: 999;
    display: flex; align-items: flex-end;
  }

  &__picker {
    width: 100%; background: var(--bg-card); border-radius: 24rpx 24rpx 0 0;
    padding: 24rpx; padding-bottom: env(safe-area-inset-bottom);
  }

  &__picker-header {
    display: flex; justify-content: space-between; align-items: center;
    margin-bottom: 16rpx;
  }
  &__picker-title { font-size: var(--fs-30); font-weight: 600; color: var(--text-primary); }
  &__picker-close { font-size: var(--fs-36); color: var(--text-tertiary); }

  &__picker-item {
    padding: 28rpx 24rpx; text-align: center; font-size: var(--fs-30);
    border-bottom: var(--hairline) solid var(--border-light); color: var(--text-primary);
    &--active { color: var(--accent); font-weight: 600; }
  }
}

/* 暗色不再单列覆盖块：基样式已令牌化，由 app.scss 的 :root/.theme-dark 双通道切换。 */
</style>
