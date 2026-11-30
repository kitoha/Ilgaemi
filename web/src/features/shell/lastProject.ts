const storageKey = 'ilgaemi.lastProjectId'

export function readLastProjectId(): string | null {
  try {
    return window.localStorage.getItem(storageKey)
  } catch {
    return null
  }
}

export function rememberProjectId(projectId: string): void {
  try {
    window.localStorage.setItem(storageKey, projectId)
  } catch {
    return
  }
}

export function firstProjectId(projects: unknown): string | null {
  const list: unknown =
    typeof projects === 'object' && projects !== null && 'projects' in projects ? projects.projects : projects
  if (!Array.isArray(list)) {
    return null
  }
  for (const item of list as unknown[]) {
    if (typeof item === 'object' && item !== null && 'id' in item && typeof item.id === 'string' && item.id !== '') {
      return item.id
    }
  }
  return null
}
