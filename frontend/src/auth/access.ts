import type { CurrentUser } from '../api/archive'

export function canManageOntology(user: CurrentUser | null | undefined): boolean {
  if (!user) {
    return false
  }
  return user.roles.includes('ADMIN')
    || user.permissions.includes('*')
    || user.permissions.includes('ontology:manage')
}

export function canWriteArchives(user: CurrentUser | null | undefined): boolean {
  if (!user) {
    return false
  }
  return user.roles.includes('ADMIN')
    || user.permissions.includes('*')
    || user.permissions.includes('archive:write')
}

export function resolveOntologyNavigation(
  to: { name?: string | symbol | null; fullPath?: string },
  user: CurrentUser | null | undefined
): true | { name: string } {
  if (to.name === 'ontology' && !canManageOntology(user)) {
    return { name: 'persons' }
  }
  return true
}
