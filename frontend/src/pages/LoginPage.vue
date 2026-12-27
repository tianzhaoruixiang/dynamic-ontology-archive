<template>
  <div class="login-screen">
    <section class="login-brand">
      <div>
        <div class="brand-lockup">
          <div class="brand-mark">衡</div>
          <div>
            <div class="brand-name">衡鉴档案</div>
            <div class="brand-sub">HENGJIAN ARCHIVE</div>
          </div>
        </div>
        <h1>看见该看见的档案</h1>
        <p>面向组织的人物与机构情报库。公开档案共享，导入材料形成私有补充；标签按授权可见，属性随本体发布自动展开。</p>
      </div>
      <div class="brand-sub">Schema.org 本体 · 分层可见 · 标签授权 · 智能抽取</div>
    </section>
    <section class="login-panel">
      <div class="login-wrap">
        <h2>进入工作台</h2>
        <p class="page-lead">选择本地身份后进入系统。请求会携带平台票据完成登录校验。</p>
        <a-form layout="vertical" @submit.prevent="submit">
          <a-form-item label="用户">
            <a-select v-model:value="loginName" :options="userOptions" size="large" />
          </a-form-item>
          <a-alert v-if="error" type="error" :message="error" show-icon style="margin-bottom: 16px" />
          <a-button type="primary" html-type="button" :loading="loading" block size="large" @click="submit">登录</a-button>
        </a-form>
      </div>
    </section>
  </div>
</template>
<script setup lang="ts">
import { ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { fetchMe, saveSession } from '../api/archive'

const MOCK_USERS: Record<string, { userId: string; tgt: string }> = {
  admin: { userId: '1', tgt: 'mock-tgt-admin' },
  zhangsan: { userId: '2', tgt: 'mock-tgt-zhangsan' },
  lisi: { userId: '3', tgt: 'mock-tgt-lisi' }
}

const userOptions = [
  { value: 'admin', label: 'admin / 管理员' },
  { value: 'zhangsan', label: 'zhangsan / 张三' },
  { value: 'lisi', label: 'lisi / 李四' }
]

const router = useRouter()
const route = useRoute()
const loginName = ref('admin')
const loading = ref(false)
const error = ref('')

async function submit() {
  loading.value = true
  error.value = ''
  const mock = MOCK_USERS[loginName.value]
  saveSession({
    userId: mock.userId,
    loginName: loginName.value,
    tgt: mock.tgt
  })
  try {
    await fetchMe()
    const redirect = typeof route.query.redirect === 'string' ? route.query.redirect : '/persons'
    await router.replace(redirect)
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '登录失败'
  } finally {
    loading.value = false
  }
}
</script>
