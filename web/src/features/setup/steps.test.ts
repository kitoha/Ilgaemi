import type { SetupReport } from '../../api/queries'
import { buildSteps, isSetupComplete, readSetup } from './steps'

function report(overrides: { projects?: SetupReport['projects']; installed?: boolean }): SetupReport {
  return {
    daemon: { url: 'http://127.0.0.1:7420', port: 7420 },
    config: { path: '/home/me/.ilgaemi/config.yml', error: null, restartRequired: [] },
    projects: overrides.projects ?? [],
    hooks: { settingsPath: '/home/me/.claude/settings.json', installed: overrides.installed ?? false, missingEvents: [], error: null },
  }
}

const project = { name: 'ilgaemi', root: '/r', vault: '/v', problems: [] }

describe('첫 실행 단계', () => {
  it('프로젝트가 없으면 프로젝트 등록이 지금 할 일이다', () => {
    expect(buildSteps(report({})).map((step) => step.status)).toEqual(['done', 'current', 'waiting'])
  })

  it('프로젝트가 있고 훅이 없으면 훅 설치가 지금 할 일이다', () => {
    expect(buildSteps(report({ projects: [project] })).map((step) => step.status)).toEqual(['done', 'done', 'current'])
  })

  it('프로젝트 없이 훅만 설치돼도 프로젝트 등록이 지금 할 일이다', () => {
    expect(buildSteps(report({ installed: true })).map((step) => step.status)).toEqual(['done', 'current', 'done'])
  })

  it('프로젝트와 훅이 모두 있어야 끝난 것이다', () => {
    expect(isSetupComplete(report({ projects: [project], installed: true }))).toBe(true)
    expect(isSetupComplete(report({ projects: [project] }))).toBe(false)
    expect(isSetupComplete(report({ installed: true }))).toBe(false)
  })

  it('설정 응답 모양이 아니면 읽지 않는다', () => {
    expect(readSetup([])).toBeNull()
    expect(readSetup(undefined)).toBeNull()
    expect(readSetup(report({}))).not.toBeNull()
  })
})
