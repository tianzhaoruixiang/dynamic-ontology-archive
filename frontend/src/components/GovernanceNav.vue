<template>
  <nav class="sub-nav" aria-label="治理">
    <router-link
      v-if="showBack"
      class="sub-nav-link"
      :class="{ active: route.path.startsWith('/persons') }"
      to="/persons"
    >人物档案</router-link>
    <router-link
      v-for="item in items"
      :key="item.to"
      class="sub-nav-link"
      :class="{ active: route.path.startsWith(item.to) }"
      :to="item.to"
    >{{ item.label }}</router-link>
  </nav>
</template>
<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { fetchMe, type CurrentUser } from '../api/archive'
import { canManageOntology, canOpenReviews } from '../auth/access'

withDefaults(defineProps<{ showBack?: boolean }>(), { showBack: false })

const route = useRoute()
const currentUser = ref<CurrentUser | null>(null)

const items = computed(() => {
  const links = [
    { to: '/tags', label: '标签授权' },
    { to: '/import', label: '导入抽取' }
  ]
  if (canOpenReviews(currentUser.value)) {
    links.push({ to: '/reviews', label: '审核中心' })
  }
  if (canManageOntology(currentUser.value)) {
    links.push({ to: '/ontology', label: '本体管理' })
  }
  return links
})

onMounted(async () => {
  try {
    const user = await fetchMe()
    currentUser.value = user && Array.isArray(user.roles) ? user : null
  } catch {
    currentUser.value = null
  }
})
</script>
