<template>
  <div class="login">
    <!-- 品牌区 -->
    <div class="brand">
      <span class="brand-name">Knows</span>
      <span class="brand-dot"></span>
      <p class="brand-line">秋招 AI 面试助手 · AI 模拟面试 · 语音作答 · 面试复盘</p>
    </div>

    <!-- 居中登录卡片 -->
    <div class="login-card">
      <el-form ref="loginRef" :model="loginForm" :rules="loginRules" class="login-form">
        <h3 class="title">登录</h3>
        <p class="subtitle">欢迎回来，继续你的面试准备</p>

        <el-form-item prop="username">
          <el-input
            v-model="loginForm.username"
            type="text"
            size="large"
            auto-complete="off"
            placeholder="账号"
          >
            <template #prefix><svg-icon icon-class="user" class="el-input__icon input-icon" /></template>
          </el-input>
        </el-form-item>

        <el-form-item prop="password">
          <el-input
            v-model="loginForm.password"
            type="password"
            size="large"
            auto-complete="off"
            placeholder="密码"
            @keyup.enter="handleLogin"
          >
            <template #prefix><svg-icon icon-class="password" class="el-input__icon input-icon" /></template>
          </el-input>
        </el-form-item>

        <!-- 验证码：横向弹性一行 -->
        <el-form-item prop="code" v-if="captchaEnabled" class="code-item">
          <div class="code-row">
            <el-input
              v-model="loginForm.code"
              size="large"
              auto-complete="off"
              placeholder="验证码"
              @keyup.enter="handleLogin"
            >
              <template #prefix><svg-icon icon-class="validCode" class="el-input__icon input-icon" /></template>
            </el-input>
            <img :src="codeUrl" @click="getCode" class="login-code-img" alt="验证码" title="点击刷新验证码" />
          </div>
        </el-form-item>

        <el-checkbox v-model="loginForm.rememberMe" class="remember-box">记住密码</el-checkbox>

        <el-button
          :loading="loading"
          size="large"
          type="primary"
          class="login-btn"
          @click.prevent="handleLogin"
        >
          <span v-if="!loading">登 录</span>
          <span v-else>登 录 中...</span>
        </el-button>

        <div class="login-actions">
          <router-link v-if="register" class="link-type" :to="'/register'">立即注册</router-link>
        </div>

        <div class="agreement">
          登录即代表同意<a href="#">《用户协议》</a>与<a href="#">《隐私政策》</a>
        </div>
      </el-form>
    </div>

    <!-- 底部版权 -->
    <div class="el-login-footer">
      <span>{{ footerContent }}</span>
    </div>
  </div>
</template>

<script setup>
import { getCodeImg } from "@/api/login"
import Cookies from "js-cookie"
import { encrypt, decrypt } from "@/utils/jsencrypt"
import useUserStore from '@/store/modules/user'
import defaultSettings from '@/settings'

const footerContent = defaultSettings.footerContent
const userStore = useUserStore()
const route = useRoute()
const router = useRouter()
const { proxy } = getCurrentInstance()

const loginForm = ref({
  username: "",
  password: "",
  rememberMe: false,
  code: "",
  uuid: ""
})

const loginRules = {
  username: [{ required: true, trigger: "blur", message: "请输入您的账号" }],
  password: [{ required: true, trigger: "blur", message: "请输入您的密码" }],
  code: [{ required: true, trigger: "change", message: "请输入验证码" }]
}

const codeUrl = ref("")
const loading = ref(false)
// 验证码开关
const captchaEnabled = ref(true)
// 注册开关：外部开放，固定显示「立即注册」入口。
// 真正的闸门在后端：sys.account.registerUser=false 时 /register 接口会拦截。
const register = ref(true)
const redirect = ref(undefined)

watch(route, (newRoute) => {
    redirect.value = newRoute.query && newRoute.query.redirect
}, { immediate: true })

function handleLogin() {
  proxy.$refs.loginRef.validate(valid => {
    if (valid) {
      loading.value = true
      // 勾选了需要记住密码设置在 cookie 中设置记住用户名和密码
      if (loginForm.value.rememberMe) {
        Cookies.set("username", loginForm.value.username, { expires: 30 })
        Cookies.set("password", encrypt(loginForm.value.password), { expires: 30 })
        Cookies.set("rememberMe", loginForm.value.rememberMe, { expires: 30 })
      } else {
        // 否则移除
        Cookies.remove("username")
        Cookies.remove("password")
        Cookies.remove("rememberMe")
      }
      // 调用action的登录方法
      userStore.login(loginForm.value).then(() => {
        const query = route.query
        const otherQueryParams = Object.keys(query).reduce((acc, cur) => {
          if (cur !== "redirect") {
            acc[cur] = query[cur]
          }
          return acc
        }, {})
        router.push({ path: redirect.value || "/", query: otherQueryParams })
      }).catch(() => {
        loading.value = false
        // 重新获取验证码
        if (captchaEnabled.value) {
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
      // 后端 CaptchaController 用 ImageIO.write(...,"jpg",...) 编码，img 是纯 base64 → 声明 jpeg MIME（勿用 gif，浏览器会拒渲染）
      // res.img 为空时置空串，避免拼出 data:image/jpeg;base64,undefined 这种非法地址
      codeUrl.value = res.img ? "data:image/jpeg;base64," + res.img : ""
      loginForm.value.uuid = res.uuid
    }
  })
}

function getCookie() {
  const username = Cookies.get("username")
  const password = Cookies.get("password")
  const rememberMe = Cookies.get("rememberMe")
  loginForm.value = {
    username: username === undefined ? loginForm.value.username : username,
    password: password === undefined ? loginForm.value.password : decrypt(password),
    rememberMe: rememberMe === undefined ? false : Boolean(rememberMe)
  }
}

getCode()
getCookie()
</script>

<style lang='scss' scoped>
.login {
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

/* 居中登录卡片：深色磨砂玻璃拟态 */
.login-card {
  position: relative;
  z-index: 1;
  width: 440px;
  background: rgba(22, 30, 48, 0.52);
  -webkit-backdrop-filter: blur(16px);
  backdrop-filter: blur(16px);
  border: 1px solid rgba(255, 255, 255, 0.12);
  border-radius: 18px;
  padding: 40px 36px;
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

.login-form {
  .title {
    margin: 0;
    text-align: center;
    font-size: 26px;
    font-weight: 600;
    color: #fff;
  }
  .subtitle {
    margin: 10px 0 32px 0;
    text-align: center;
    font-size: 14px;
    color: rgba(255, 255, 255, 0.65);
  }
  .el-form-item {
    margin-bottom: 20px;
  }
  /* 输入框：彻底替换若依原生白色样式 */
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
  /* 输入框左侧图标浅白 */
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
    margin-bottom: 20px;
  }
  .code-row {
    display: flex;
    align-items: center;
    gap: 12px;
    width: 100%;
    .el-input {
      flex: 1;
    }
    .login-code-img {
      flex: none;
      width: 124px;
      height: 46px;
      border-radius: 8px;
      cursor: pointer;
      object-fit: cover;
    }
  }
  .remember-box {
    margin: 0 0 20px 0;
    :deep(.el-checkbox__label) {
      color: rgba(255, 255, 255, 0.85);
      font-size: 13px;
    }
  }
  .login-btn {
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
  .login-actions {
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
  .agreement {
    margin-top: 24px;
    padding-top: 18px;
    border-top: 1px solid rgba(255, 255, 255, 0.08);
    text-align: center;
    font-size: 12px;
    color: rgba(255, 255, 255, 0.55);
    a {
      color: rgba(255, 255, 255, 0.7);
      text-decoration: none;
      &:hover {
        color: #5b8cff;
      }
    }
  }
}

/* 底部版权 */
.el-login-footer {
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
  .login {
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
  .login-card {
    width: 90%;
    padding: 32px 22px 20px;
  }
  .code-row {
    gap: 8px;
    .login-code-img {
      width: 96px;
    }
  }
}
</style>
