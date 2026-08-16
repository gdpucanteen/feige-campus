<template>
  <view class="edit-profile">
    <CustomNavBar :title="t('编辑资料')" show-back />
    <view class="edit-profile__form">
      <!-- 头像 -->
      <view class="edit-profile__item" @tap="chooseAvatar">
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
      <view class="edit-profile__item" @tap="showGenderPicker = true">
        <text class="edit-profile__label">{{ t('性别') }}</text>
        <view class="edit-profile__value-wrap">
          <text class="edit-profile__value">{{ genderText }}</text>
          <text class="edit-profile__arrow">›</text>
        </view>
      </view>
      <!-- 学号 -->
      <view class="edit-profile__item">
        <text class="edit-profile__label">{{ t('学号') }}</text>
        <input
          v-model="form.stuNum"
          class="edit-profile__input"
          :placeholder="t('学号（选填）')"
          :maxlength="20"
        />
      </view>
      <!-- AI1: 兴趣标签 -->
      <view class="edit-profile__item edit-profile__item--tags">
        <text class="edit-profile__label">{{ t('兴趣标签') }}</text>
        <view class="edit-profile__tags">
          <view
            v-for="tag in availableTags"
            :key="tag"
            :class="['edit-profile__tag', { 'edit-profile__tag--active': selectedTags.includes(tag) }]"
            @tap="toggleTag(tag)"
          >{{ tag }}</view>
        </view>
      </view>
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
    <view v-if="showGenderPicker" class="edit-profile__mask" @tap="showGenderPicker = false">
      <view class="edit-profile__picker" @tap.stop>
        <view class="edit-profile__picker-header">
          <text class="edit-profile__picker-title">{{ t('选择性别') }}</text>
          <text class="edit-profile__picker-close" @tap="showGenderPicker = false">✕</text>
        </view>
        <view
          v-for="opt in genderOptions"
          :key="opt.value"
          class="edit-profile__picker-item"
          :class="{ 'edit-profile__picker-item--active': form.sex === opt.value }"
          @tap="selectGender(opt.value)"
        >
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
  stuNum?: string
  homepageView?: number
}

const auth = useAuthStore()
const saving = ref(false)
const showGenderPicker = ref(false)
const noHomepageView = ref(false)

const form = reactive({
  headimgUrl: '',
  nickName: '',
  introduction: '',
  city: '',
  sex: 0,
  stuNum: '',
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
    const res = await userApi.getProfile(auth.user?.id || '') as unknown as ProfileResponse
    form.headimgUrl = res.headimgUrl || ''
    form.nickName = res.nickName || ''
    form.introduction = res.introduction || ''
    form.city = res.city || ''
    form.sex = res.sex || 0
    form.stuNum = res.stuNum || ''
    noHomepageView.value = res.homepageView === 0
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

// AI1: 兴趣标签
const availableTags = [
  t('学习'), t('运动'), t('音乐'), t('游戏'), t('美食'),
  t('旅行'), t('摄影'), t('动漫'), t('电影'), t('读书'),
]
const selectedTags = ref<string[]>([])
const toggleTag = (tag: string) => {
  const idx = selectedTags.value.indexOf(tag)
  if (idx >= 0) {
    selectedTags.value.splice(idx, 1)
  } else if (selectedTags.value.length < 5) {
    selectedTags.value.push(tag)
  } else {
    Taro.showToast({ title: t('最多选择5个标签'), icon: 'none' })
  }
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
    await userApi.updateProfile({
      nickName: form.nickName.trim(),
      headimgUrl: form.headimgUrl,
      introduction: form.introduction,
      city: form.city,
      sex: form.sex,
      stuNum: form.stuNum,
    })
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
          await userApi.logout()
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
  min-height: 100vh; background: #f5f5f5;

  &__form {
    margin: 24rpx; background: #fff; border-radius: 16rpx; overflow: hidden;
  }

  &__item {
    display: flex; align-items: center; padding: 24rpx;
    border-bottom: 1px solid #f5f5f5;
    &--switch { justify-content: space-between; }
  }

  &__label { font-size: 28rpx; color: #333; width: 200rpx; flex-shrink: 0; }

  &__input { flex: 1; font-size: 28rpx; color: #333; text-align: right; }

  &__value-wrap { flex: 1; display: flex; align-items: center; justify-content: flex-end; gap: 8rpx; }
  &__value { font-size: 28rpx; color: #999; }
  &__arrow { font-size: 36rpx; color: #ccc; }

  &__avatar-wrap { flex: 1; display: flex; align-items: center; justify-content: flex-end; gap: 8rpx; }
  &__avatar {
    width: 80rpx; height: 80rpx; border-radius: 50%;
    &--placeholder {
      background: #4f46e5; color: #fff;
      display: flex; align-items: center; justify-content: center;
      font-size: 32rpx;
    }
  }

  &__save-wrap { padding: 32rpx 24rpx 16rpx; }
  &__save-btn {
    width: 100%; height: 88rpx; border-radius: 44rpx;
    background: #4f46e5; color: #fff; font-size: 30rpx;
    border: none; line-height: 88rpx;
    &[disabled] { opacity: 0.6; }
  }

  &__logout { padding: 16rpx 24rpx; }
  &__logout-btn {
    width: 100%; height: 80rpx; border-radius: 40rpx;
    background: #fff; color: #ff4d4f; font-size: 28rpx;
    border: 1px solid #ff4d4f; line-height: 80rpx;
  }

  &__mask {
    position: fixed; top: 0; left: 0; right: 0; bottom: 0;
    background: rgba(0,0,0,0.5); z-index: 999;
    display: flex; align-items: flex-end;
  }

  &__picker {
    width: 100%; background: #fff; border-radius: 24rpx 24rpx 0 0;
    padding: 24rpx; padding-bottom: env(safe-area-inset-bottom);
  }

  &__picker-header {
    display: flex; justify-content: space-between; align-items: center;
    margin-bottom: 16rpx;
  }
  &__picker-title { font-size: 30rpx; font-weight: 600; color: #333; }
  &__picker-close { font-size: 36rpx; color: #999; }

  &__picker-item {
    padding: 28rpx 24rpx; text-align: center; font-size: 30rpx;
    border-bottom: 1px solid #f5f5f5; color: #333;
    &--active { color: #4f46e5; font-weight: 600; }
  }
}

@media (prefers-color-scheme: dark) {
  .edit-profile {
    background: #121212;
    &__form { background: #1e1e1e; }
    &__item { border-bottom-color: #333; }
    &__label { color: #f5f5f5; }
    &__input { color: #f5f5f5; }
    &__value { color: #aaa; }
    &__logout-btn { background: #1e1e1e; }
    &__picker { background: #1e1e1e; }
    &__picker-item { color: #f5f5f5; border-bottom-color: #333; }
    &__picker-title { color: #f5f5f5; }
  }
}
</style>
