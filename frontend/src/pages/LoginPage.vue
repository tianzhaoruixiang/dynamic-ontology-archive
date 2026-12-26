<template>
  <div class="login-wrap page-card">
    <h2>本地登录</h2>
    <p>选择 mock 用户后进入档案系统。请求头会携带 userId、loginName、tgt。</p>
    <a-form layout="vertical" @submit.prevent="submit">
      <a-form-item label="用户">
        <a-select v-model:value="loginName" :options="userOptions" />
      </a-form-item>
      <a-alert v-if="error" type="error" :message="error" show-icon style="margin-bottom: 16px" />
      <a-button type="primary" html-type="button" :loading="loading" block @click="submit">登录</a-button>
    </a-form>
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
