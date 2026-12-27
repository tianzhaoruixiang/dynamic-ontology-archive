import { API_BASE, APP_BASE, apiUrl, appHref } from './paths'

test('frontend public path is dynamicontologyarchive', () => {
  expect(APP_BASE).toBe('/dynamicontologyarchive/')
  expect(appHref('/persons')).toBe('/dynamicontologyarchive/persons')
  expect(appHref('/archives/https%3A%2F%2Farchive.local%2Fid%2Fperson%2F1')).toBe(
    '/dynamicontologyarchive/archives/https%3A%2F%2Farchive.local%2Fid%2Fperson%2F1'
  )
})

test('backend requests use DynamicOntologyArchiveService rest base path', () => {
  expect(API_BASE).toBe('/DynamicOntologyArchiveService/rest')
  expect(apiUrl('/api/me')).toBe('/DynamicOntologyArchiveService/rest/api/me')
  expect(apiUrl('/api/avatars/avatar-1')).toBe('/DynamicOntologyArchiveService/rest/api/avatars/avatar-1')
  expect(apiUrl('/DynamicOntologyArchiveService/rest/api/health')).toBe(
    '/DynamicOntologyArchiveService/rest/api/health'
  )
})
