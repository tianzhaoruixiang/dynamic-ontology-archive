<template>
  <a-config-provider :theme="theme">
  <router-view v-if="!session || route.name === 'login'" />
  <div v-else class="app-shell">
    <aside class="app-sidebar">
      <div class="brand-lockup">
        <div class="brand-mark">衡</div>
        <div>
          <div class="brand-name">衡鉴档案</div>
          <div class="brand-sub">人物与机构动态本体</div>
        </div>
      </div>
      <nav class="nav-group">
        <div class="nav-label">档案</div>
        <router-link class="nav-link" :class="{ active: selected === 'persons' }" to="/persons">人物档案</router-link>
        <router-link class="nav-link" :class="{ active: selected === 'orgs' }" to="/orgs">机构档案</router-link>
      </nav>
    </aside>
    <div class="app-main">
      <header class="app-topbar">
        <div class="topbar-search">
          <div class="topbar-kicker">组织级情报档案 · 公开层与私有补充层分权可见</div>
          <a-input-search
            v-model:value="topQuery"
            placeholder="检索人物、机构或可检索属性"
            style="width: 320px"
            @search="goSearch"
          />
        </div>
        <div class="session-chip">
          <div class="session-avatar">{{ avatarText }}</div>
          <div>
            <div>{{ currentUser?.trueName || session.loginName }}</div>
            <div class="muted">{{ currentUser?.roles?.join(' / ') || session.loginName }}</div>
          </div>
          <a-button type="link" @click="logout">退出</a-button>
        </div>
      </header>
      <main class="app-content">
        <router-view />
      </main>
    </div>
  </div>
  </a-config-provider>
</template>
<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { clearSession, fetchMe, loadSession, type CurrentUser, type Session } from './api/archive'

const theme = {
  token: {
    colorPrimary: '#16324f',
    colorInfo: '#16324f',
    colorLink: '#1d4e6b',
    borderRadius: 10,
    fontFamily: '"PingFang SC", "Hiragino Sans GB", "Noto Sans SC", sans-serif'
  }
}

const route = useRoute()
const router = useRouter()
const session = ref<Session | null>(loadSession())
const currentUser = ref<CurrentUser | null>(null)
const topQuery = ref('')

const selected = computed(() => {
  if (route.path.startsWith('/orgs')) return 'orgs'
  if (route.path.startsWith('/search')) {
    return route.query.type === 'Organization' ? 'orgs' : 'persons'
  }
  if (route.path.startsWith('/archives')) {
    return route.path.includes('/org/') || String(route.params.iri || '').includes('org') ? 'orgs' : 'persons'
  }
  return 'persons'
})

const avatarText = computed(() => (currentUser.value?.trueName || session.value?.loginName || '档').slice(0, 1))

async function refreshUser() {
  session.value = loadSession()
  if (!session.value) {
    currentUser.value = null
    return
  }
  try {
    currentUser.value = await fetchMe()
  } catch {
    currentUser.value = null
    session.value = loadSession()
  }
}

function goSearch(value: string) {
  router.push({ path: '/search', query: value ? { q: value } : {} })
}

function logout() {
  clearSession()
  session.value = null
  currentUser.value = null
  router.push('/login')
}

onMounted(refreshUser)
watch(() => route.fullPath, refreshUser)
</script>
