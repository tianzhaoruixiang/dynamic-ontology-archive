<template>
  <a-layout class="app-layout">
    <a-layout-header v-if="session" class="app-header">
      <div class="brand">动态本体档案</div>
      <a-menu theme="dark" mode="horizontal" :selected-keys="selectedKeys">
        <a-menu-item key="persons">
          <router-link to="/persons">人物档案</router-link>
        </a-menu-item>
        <a-menu-item key="orgs">
          <router-link to="/orgs">机构档案</router-link>
        </a-menu-item>
        <a-menu-item key="search">
          <router-link to="/search">检索</router-link>
        </a-menu-item>
        <a-menu-item v-if="canManageOntology" key="ontology">
          <router-link to="/ontology">本体管理</router-link>
        </a-menu-item>
        <a-menu-item key="tags">
          <router-link to="/tags">标签</router-link>
        </a-menu-item>
        <a-menu-item key="import">
          <router-link to="/import">导入</router-link>
        </a-menu-item>
        <a-menu-item v-if="canOpenReviews" key="reviews">
          <router-link to="/reviews">审核</router-link>
        </a-menu-item>
      </a-menu>
      <div class="session">
        <span>{{ currentUser?.trueName || session.loginName }}</span>
        <a-button type="link" @click="logout">退出</a-button>
      </div>
    </a-layout-header>
    <a-layout-content class="app-content">
      <router-view />
    </a-layout-content>
  </a-layout>
</template>
<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { clearSession, fetchMe, loadSession, type CurrentUser, type Session } from './api/archive'
import { canManageOntology as userCanManageOntology, canOpenReviews as userCanOpenReviews } from './auth/access'

const route = useRoute()
const router = useRouter()
const session = ref<Session | null>(loadSession())
const currentUser = ref<CurrentUser | null>(null)

const selectedKeys = computed(() => {
  if (route.path.startsWith('/orgs')) return ['orgs']
  if (route.path.startsWith('/search')) return ['search']
  if (route.path.startsWith('/ontology')) return ['ontology']
  if (route.path.startsWith('/tags')) return ['tags']
  if (route.path.startsWith('/import')) return ['import']
  if (route.path.startsWith('/reviews')) return ['reviews']
  return ['persons']
})

const canManageOntology = computed(() => userCanManageOntology(currentUser.value))
const canOpenReviews = computed(() => userCanOpenReviews(currentUser.value))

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

function logout() {
  clearSession()
  session.value = null
  currentUser.value = null
  router.push('/login')
}

onMounted(refreshUser)
watch(() => route.fullPath, refreshUser)
</script>
