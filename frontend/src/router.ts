import { createRouter, createWebHistory } from 'vue-router'
import { fetchMe, loadSession } from './api/archive'
import { resolveOntologyNavigation } from './auth/access'
import LoginPage from './pages/LoginPage.vue'
import ArchiveListPage from './pages/ArchiveListPage.vue'
import OrgStructurePage from './pages/OrgStructurePage.vue'
import PersonListPage from './pages/PersonListPage.vue'
import ArchiveDetailPage from './pages/ArchiveDetailPage.vue'
import OntologyAdminPage from './pages/OntologyAdminPage.vue'
import TagAdminPage from './pages/TagAdminPage.vue'
import ImportPage from './pages/ImportPage.vue'
import ReviewPage from './pages/ReviewPage.vue'

const router = createRouter({
  history: createWebHistory(import.meta.env.BASE_URL),
  routes: [
    { path: '/login', name: 'login', component: LoginPage },
    { path: '/', redirect: '/persons' },
    { path: '/home', redirect: '/persons' },
    { path: '/persons', name: 'persons', component: PersonListPage },
    { path: '/orgs', name: 'orgs', component: OrgStructurePage },
    { path: '/archives/:iri(.*)', name: 'archive-detail', component: ArchiveDetailPage, props: true },
    { path: '/ontology', name: 'ontology', component: OntologyAdminPage },
    { path: '/tags', name: 'tags', component: TagAdminPage },
    { path: '/import', name: 'import', component: ImportPage },
    { path: '/reviews', name: 'reviews', component: ReviewPage },
    {
      path: '/search',
      name: 'search',
      component: ArchiveListPage,
      props: (route) => ({
        type: route.query.type === 'Organization' ? 'Organization' : 'Person'
      })
    }
  ]
})

router.beforeEach(async (to) => {
  if (to.name !== 'login' && !loadSession()) {
    return { name: 'login', query: { redirect: to.fullPath } }
  }
  if (to.name === 'login' && loadSession()) {
    return { name: 'persons' }
  }
  if (to.name === 'ontology') {
    try {
      const user = await fetchMe()
      return resolveOntologyNavigation(to, user)
    } catch {
      return { name: 'login', query: { redirect: to.fullPath } }
    }
  }
  return true
})

export default router
