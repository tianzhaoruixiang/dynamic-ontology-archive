import router from './router'

test('import review tags and search routes are registered', () => {
  const paths = router.getRoutes().map((route) => route.path)
  expect(paths).toContain('/import')
  expect(paths).toContain('/reviews')
  expect(paths).toContain('/tags')
  expect(paths).toContain('/search')
})
