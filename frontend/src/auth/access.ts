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

export function canReviewExtract(user: CurrentUser | null | undefined): boolean {
  if (!user) {
    return false
  }
  return user.roles.includes('ADMIN')
    || user.permissions.includes('*')
    || user.permissions.includes('extract:review')
}

export function canReviewTags(user: CurrentUser | null | undefined): boolean {
  if (!user) {
    return false
  }
  return user.roles.includes('ADMIN')
    || user.permissions.includes('*')
    || user.permissions.includes('tag:review')
}

export function canOpenReviews(user: CurrentUser | null | undefined): boolean {
  return canReviewExtract(user) || canReviewTags(user)
}

export function canRunAgents(user: CurrentUser | null | undefined): boolean {
  if (!user) {
    return false
  }
  return user.roles.includes('ADMIN')
    || user.permissions.includes('*')
    || user.permissions.includes('agent:run')
}

export function canManageTags(user: CurrentUser | null | undefined): boolean {
  if (!user) {
    return false
  }
  return user.roles.includes('ADMIN')
    || user.permissions.includes('*')
    || user.permissions.includes('tag:manage')
}

export function canGrantTag(
  user: CurrentUser | null | undefined,
  tag: { ownerUserId: number } | null | undefined
): boolean {
  if (!user || !tag) {
    return false
  }
  return canManageTags(user) || tag.ownerUserId === user.userId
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
