import router from './router'

test('import review tags and search routes are registered', () => {
  const paths = router.getRoutes().map((route) => route.path)
  expect(paths).toContain('/import')
  expect(paths).toContain('/reviews')
  expect(paths).toContain('/tags')
  expect(paths).toContain('/search')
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
