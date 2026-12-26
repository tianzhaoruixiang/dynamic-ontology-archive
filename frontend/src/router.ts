import { createRouter, createWebHistory } from 'vue-router'
import { loadSession } from './api/archive'
import LoginPage from './pages/LoginPage.vue'
import ArchiveListPage from './pages/ArchiveListPage.vue'
import ArchiveDetailPage from './pages/ArchiveDetailPage.vue'
import OntologyAdminPage from './pages/OntologyAdminPage.vue'

const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/login', name: 'login', component: LoginPage },
    { path: '/', redirect: '/persons' },
    { path: '/persons', name: 'persons', component: ArchiveListPage, props: { type: 'Person' } },
    { path: '/orgs', name: 'orgs', component: ArchiveListPage, props: { type: 'Organization' } },
    { path: '/archives/:iri(.*)', name: 'archive-detail', component: ArchiveDetailPage, props: true },
    { path: '/ontology', name: 'ontology', component: OntologyAdminPage }
  ]
})

router.beforeEach((to) => {
  if (to.name !== 'login' && !loadSession()) {
    return { name: 'login', query: { redirect: to.fullPath } }
  }
  if (to.name === 'login' && loadSession()) {
    return { name: 'persons' }
  }
  return true
})

export default router
