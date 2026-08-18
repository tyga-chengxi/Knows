<template>
  <div class="register">
    <!-- 品牌区 -->
    <div class="brand">
      <span class="brand-name">Knows</span>
      <span class="brand-dot"></span>
      <p class="brand-line">秋招 AI 面试助手 · 注册即开始模拟面试</p>
    </div>

    <!-- 注册卡片 -->
    <div class="register-card">
      <el-form ref="registerRef" :model="registerForm" :rules="registerRules" class="register-form" autocomplete="off">
        <h3 class="title">注册账号</h3>
        <p class="subtitle">创建你的专属面试账号，注册即绑定求职用户角色</p>

        <el-form-item prop="username">
          <el-input
            v-model="registerForm.username"
            type="text"
            size="large"
            autocomplete="off"
            placeholder="账号"
          >
            <template #prefix><svg-icon icon-class="user" class="el-input__icon input-icon" /></template>
          </el-input>
        </el-form-item>

        <el-form-item prop="password" :rules="registerPwdValidator">
          <el-input
            v-model="registerForm.password"
            type="password"
            size="large"
            autocomplete="new-password"
            placeholder="密码"
          >
            <template #prefix><svg-icon icon-class="password" class="el-input__icon input-icon" /></template>
          </el-input>
        </el-form-item>

        <el-form-item prop="confirmPassword">
          <el-input
            v-model="registerForm.confirmPassword"
            type="password"
            size="large"
            autocomplete="new-password"
            placeholder="确认密码"
            @keyup.enter="handleRegister"
          >
            <template #prefix><svg-icon icon-class="password" class="el-input__icon input-icon" /></template>
          </el-input>
        </el-form-item>

        <!-- 验证码：横向弹性一行 -->
        <el-form-item prop="code" v-if="captchaEnabled" class="code-item">
          <div class="code-row">
            <el-input
              v-model="registerForm.code"
              size="large"
              autocomplete="off"
              placeholder="验证码"
              @keyup.enter="handleRegister"
            >
              <template #prefix><svg-icon icon-class="validCode" class="el-input__icon input-icon" /></template>
            </el-input>
            <img :src="codeUrl" @click="getCode" class="register-code-img" alt="验证码" title="点击刷新验证码" />
          </div>
        </el-form-item>

        <el-button
          :loading="loading"
          size="large"
          type="primary"
          class="register-btn"
          @click.prevent="handleRegister"
        >
          <span v-if="!loading">注 册</span>
          <span v-else>注 册 中...</span>
        </el-button>

        <div class="register-actions">
          <router-link class="link-type" :to="'/login'">已有账号？返回登录</router-link>
        </div>
      </el-form>
    </div>

    <!-- 底部版权 -->
    <div class="el-register-footer">
      <span>{{ footerContent }}</span>
    </div>
  </div>
</template>

<script setup>
import { ElMessageBox } from "element-plus"
import { getCodeImg, register } from "@/api/login"
import defaultSettings from '@/settings'
import { usePasswordRule } from "@/utils/passwordRule"

const footerContent = defaultSettings.footerContent
const router = useRouter()
const { proxy } = getCurrentInstance()
const { registerPwdValidator } = usePasswordRule()

const registerForm = ref({
  username: "",
  password: "",
  confirmPassword: "",
  code: "",
  uuid: ""
})

const equalToPassword = (rule, value, callback) => {
  if (registerForm.value.password !== value) {
    callback(new Error("两次输入的密码不一致"))
  } else {
    callback()
  }
}

const registerRules = {
  username: [
    { required: true, trigger: "blur", message: "请输入您的账号" },
    { min: 2, max: 20, message: "用户账号长度必须介于 2 和 20 之间", trigger: "blur" }
  ],
  confirmPassword: [
    { required: true, trigger: "blur", message: "请再次输入您的密码" },
    { required: true, validator: equalToPassword, trigger: "blur" }
  ],
  code: [{ required: true, trigger: "change", message: "请输入验证码" }]
}

const codeUrl = ref("")
const loading = ref(false)
const captchaEnabled = ref(true)

function handleRegister() {
  proxy.$refs.registerRef.validate(valid => {
    if (valid) {
      loading.value = true
      register(registerForm.value).then(res => {
        const username = registerForm.value.username
        ElMessageBox.alert(
          `<div class="knows-register-success">
            <div class="success-icon">✓</div>
            <p class="success-title">恭喜你，账号 <b>${username}</b> 注册成功！</p>
            <p class="success-tip">已为你绑定「普通求职用户」角色，马上开始模拟面试</p>
          </div>`,
          "注册成功",
          {
            dangerouslyUseHTMLString: true,
            showClose: false,
            confirmButtonText: "去 登 录",
            customClass: "knows-register-msgbox"
          }
        ).then(() => {
          router.push("/login")
        }).catch(() => {})
      }).catch(() => {
        loading.value = false
        if (captchaEnabled) {
          getCode()
        }
      })
    }
  })
}

function getCode() {
  getCodeImg().then(res => {
    captchaEnabled.value = res.captchaEnabled === undefined ? true : res.captchaEnabled
    if (captchaEnabled.value) {
      codeUrl.value = "data:image/gif;base64," + res.img
      registerForm.value.uuid = res.uuid
    }
  })
}

getCode()
</script>

<style lang='scss' scoped>
.register {
  position: relative;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  min-height: 100vh;
  background: url("../assets/images/login-bg.jpg") center / cover no-repeat;
  overflow: hidden;
  /* 深色遮罩：保证卡片与文字可读性 */
  &::before {
    content: '';
    position: absolute;
    inset: 0;
    background: rgba(15, 23, 42, 0.5);
  }
}

/* 品牌区 */
.brand {
  position: relative;
  z-index: 1;
  display: flex;
  align-items: center;
  justify-content: center;
  margin-bottom: 28px;
  color: #fff;
  animation: fade-in .6s ease-out;
}
.brand-name {
  font-size: 30px;
  font-weight: 700;
  letter-spacing: 1px;
}
.brand-dot {
  width: 8px;
  height: 8px;
  margin: 0 12px;
  border-radius: 2px;
  background: #7aa2ff;
}
.brand-line {
  margin: 0;
  font-size: 13px;
  color: rgba(255, 255, 255, 0.75);
}

/* 注册卡片：深色磨砂玻璃拟态 */
.register-card {
  position: relative;
  z-index: 1;
  width: 440px;
  background: rgba(22, 30, 48, 0.52);
  -webkit-backdrop-filter: blur(16px);
  backdrop-filter: blur(16px);
  border: 1px solid rgba(255, 255, 255, 0.12);
  border-radius: 18px;
  padding: 36px;
  box-shadow:
    0 12px 32px rgba(0, 0, 0, 0.25),
    0 4px 12px rgba(0, 0, 0, 0.18);
  animation: card-in .5s ease-out;
  /* 左上角微弱渐变光晕装饰 */
  &::before {
    content: '';
    position: absolute;
    top: 0;
    left: 0;
    width: 100%;
    height: 100%;
    border-radius: 18px;
    background: radial-gradient(circle at 15% 0%, rgba(22, 93, 255, 0.18), transparent 55%);
    pointer-events: none;
  }
}

/* 入场动画 */
@keyframes card-in {
  from {
    opacity: 0;
    transform: translateY(16px);
  }
  to {
    opacity: 1;
    transform: translateY(0);
  }
}
@keyframes fade-in {
  from {
    opacity: 0;
  }
  to {
    opacity: 1;
  }
}

.register-form {
  .title {
    margin: 0;
    text-align: center;
    font-size: 26px;
    font-weight: 600;
    color: #fff;
  }
  .subtitle {
    margin: 10px 0 28px 0;
    text-align: center;
    font-size: 14px;
    color: rgba(255, 255, 255, 0.65);
  }
  .el-form-item {
    margin-bottom: 18px;
  }
  /* 输入框：与登录页一致 */
  :deep(.el-input__wrapper) {
    height: 46px;
    background: rgba(255, 255, 255, 0.07);
    border-radius: 10px;
    box-shadow: 0 0 0 1px rgba(255, 255, 255, 0.15) inset;
    --el-input-placeholder-color: rgba(255, 255, 255, 0.45);
    transition: box-shadow .2s ease, background .2s ease;
    &:hover {
      box-shadow: 0 0 0 1px rgba(255, 255, 255, 0.25) inset;
    }
  }
  :deep(.el-input__wrapper.is-focus) {
    background: rgba(255, 255, 255, 0.1);
    box-shadow:
      0 0 0 1px #165dff inset,
      0 4px 16px rgba(22, 93, 255, 0.3);
  }
  :deep(.el-input__inner) {
    height: 46px;
    line-height: 46px;
    color: #fff;
  }
  :deep(.el-input__icon) {
    color: rgba(255, 255, 255, 0.5);
  }
  .input-icon {
    height: 45px;
    width: 14px;
    margin-left: 0px;
  }
  /* 验证码：横向弹性一行 */
  .code-item {
    margin-bottom: 18px;
  }
  .code-row {
    display: flex;
    align-items: center;
    gap: 12px;
    width: 100%;
    .el-input {
      flex: 1;
    }
    .register-code-img {
      flex: none;
      width: 124px;
      height: 46px;
      border-radius: 8px;
      cursor: pointer;
      object-fit: cover;
    }
  }
  /* 注册按钮：品牌渐变，与登录页一致 */
  .register-btn {
    width: 100%;
    height: 48px;
    border: none;
    border-radius: 10px;
    font-size: 16px;
    font-weight: 500;
    color: #fff;
    background: linear-gradient(90deg, #165dff, #367bff);
    box-shadow: 0 8px 20px rgba(22, 93, 255, 0.3);
    transition: transform .15s ease, box-shadow .2s ease, filter .2s ease;
    &:hover {
      transform: translateY(-1px);
      filter: brightness(1.05);
      box-shadow: 0 10px 24px rgba(22, 93, 255, 0.4);
    }
    &:active {
      transform: scale(0.98);
    }
  }
  .register-actions {
    margin-top: 10px;
    text-align: right;
    .link-type {
      color: rgba(255, 255, 255, 0.7);
      font-size: 13px;
      &:hover {
        color: #5b8cff;
      }
    }
  }
}

/* 底部版权 */
.el-register-footer {
  position: absolute;
  left: 0;
  right: 0;
  bottom: 0;
  height: 40px;
  line-height: 40px;
  text-align: center;
  color: rgba(255, 255, 255, 0.6);
  font-size: 12px;
  letter-spacing: 1px;
  z-index: 2;
}

/* 移动端：卡片宽度自适应 */
@media (max-width: 768px) {
  .register {
    padding: 20px;
  }
  .brand {
    flex-wrap: wrap;
    text-align: center;
  }
  .brand-dot {
    display: none;
  }
  .brand-line {
    width: 100%;
  }
  .register-card {
    width: 90%;
    padding: 28px 22px 16px;
  }
  .code-row {
    gap: 8px;
    .register-code-img {
      width: 96px;
    }
  }
}
</style>

<!-- 注册成功弹窗：挂在 body 下，需非 scoped 全局样式 -->
<style lang="scss">
.knows-register-msgbox {
  width: 360px;
  border-radius: 16px;
  padding: 8px 4px;
  .el-message-box__header {
    padding-bottom: 0;
  }
  .el-message-box__title {
    color: #1d2129;
    font-size: 17px;
    font-weight: 600;
  }
  .el-message-box__content {
    padding: 16px 0 8px;
  }
  .knows-register-success {
    text-align: center;
    .success-icon {
      width: 56px;
      height: 56px;
      margin: 4px auto 14px;
      border-radius: 50%;
      background: linear-gradient(135deg, #165dff, #367bff);
      color: #fff;
      font-size: 30px;
      font-weight: 700;
      line-height: 56px;
      box-shadow: 0 8px 20px rgba(22, 93, 255, 0.35);
    }
    .success-title {
      margin: 0 0 8px;
      font-size: 15px;
      color: #1d2129;
      b {
        color: #165dff;
      }
    }
    .success-tip {
      margin: 0;
      font-size: 12px;
      color: #86909c;
    }
  }
  .el-message-box__btns {
    padding-top: 14px;
    .el-button--primary {
      border: none;
      background: linear-gradient(90deg, #165dff, #367bff);
      &:hover {
        background: linear-gradient(90deg, #165dff, #367bff);
        filter: brightness(1.05);
      }
    }
  }
}
</style>
