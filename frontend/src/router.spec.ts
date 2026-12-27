import router from './router'
import PersonListPage from './pages/PersonListPage.vue'
import ArchiveListPage from './pages/ArchiveListPage.vue'
import OrgStructurePage from './pages/OrgStructurePage.vue'

test('import review tags and search routes are registered', () => {
  const paths = router.getRoutes().map((route) => route.path)
  expect(paths).toContain('/import')
  expect(paths).toContain('/reviews')
  expect(paths).toContain('/tags')
  expect(paths).toContain('/search')
})

test('person archive route uses the prototype list page', () => {
  const persons = router.getRoutes().find((route) => route.path === '/persons')
  expect(persons?.components?.default).toBe(PersonListPage)
})

test('organization archive route uses the prototype structure page', () => {
  const orgs = router.getRoutes().find((route) => route.path === '/orgs')
  expect(orgs?.components?.default).toBe(OrgStructurePage)
})

test('search route still uses the archive list page', () => {
  const search = router.getRoutes().find((route) => route.path === '/search')
  expect(search?.components?.default).toBe(ArchiveListPage)
})

test('root path redirects to person archives', async () => {
  localStorage.setItem('archive.session', JSON.stringify({
    userId: '1',
    loginName: 'admin',
    tgt: 'mock-tgt-admin'
  }))
  await router.push('/')
  await router.isReady()
  expect(router.currentRoute.value.path).toBe('/persons')
})
