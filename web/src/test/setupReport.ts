import type { SetupBundle, SetupProject, SetupReport } from '../api/queries'

export const demoProject: SetupProject = {
  name: 'demo',
  root: '/work/demo',
  vault: '/home/me/ilgaemi/demo',
  problems: [],
  verify: { fast: ['pnpm', 'test'], full: ['pnpm', 'build'] },
}

export function hookBundles(chosen: string[] = ['record', 'safety', 'gate'], installed = false): SetupBundle[] {
  return ['record', 'safety', 'gate'].map((id) => ({
    id,
    required: id === 'record',
    chosen: chosen.includes(id),
    installed: installed && chosen.includes(id),
    missingEvents: [],
  }))
}

export function setupReport(overrides: { projects?: SetupProject[]; installed?: boolean } = {}): SetupReport {
  const installed = overrides.installed ?? false
  return {
    daemon: { url: 'http://127.0.0.1:7420', port: 7420 },
    config: { path: '/home/me/.ilgaemi/config.yml', error: null, restartRequired: [] },
    projects: overrides.projects ?? [],
    hooks: {
      settingsPath: '/home/me/.ilgaemi/claude-settings.json',
      installed,
      missingEvents: [],
      error: null,
      bundles: hookBundles(undefined, installed),
    },
  }
}
