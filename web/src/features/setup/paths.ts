export type VaultMode = 'outside' | 'inside' | 'other'

export interface VaultChoice {
  mode: VaultMode
  other: string
}

const insideFolder = 'ilgaemi'
const homeFolder = /^\/(Users|home)\/[^/]+$/

export function vaultPath(choice: VaultChoice, root: string, name: string): string {
  if (choice.mode === 'outside') {
    return `~/${insideFolder}/${name}`
  }
  if (choice.mode === 'inside') {
    return `${root}/${insideFolder}`
  }
  return choice.other.trim()
}

export function vaultChoiceOf(vault: string, root: string, name: string): VaultChoice {
  if (vault === `${root}/${insideFolder}`) {
    return { mode: 'inside', other: '' }
  }
  const underHome = `/${insideFolder}/${name}`
  if (vault.endsWith(underHome) && homeFolder.test(vault.slice(0, -underHome.length))) {
    return { mode: 'outside', other: '' }
  }
  return { mode: 'other', other: vault }
}
