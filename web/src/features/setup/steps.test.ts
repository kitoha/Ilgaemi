import { setupReport, demoProject } from '../../test/setupReport'
import { ApiError } from '../../api/client'
import { isSetupComplete, readSetup, setupErrorMessage, startCommand } from './steps'

describe('첫 실행 판단', () => {
  it('프로젝트와 훅이 모두 있어야 끝난 것이다', () => {
    expect(isSetupComplete(setupReport({ projects: [demoProject], installed: true }))).toBe(true)
    expect(isSetupComplete(setupReport({ projects: [demoProject] }))).toBe(false)
    expect(isSetupComplete(setupReport({ installed: true }))).toBe(false)
  })

  it('설정 응답 모양이 아니면 읽지 않는다', () => {
    expect(readSetup([])).toBeNull()
    expect(readSetup(undefined)).toBeNull()
    expect(readSetup(setupReport())).not.toBeNull()
  })

  it('프로젝트가 여럿이면 출근 명령에 프로젝트 이름을 붙인다', () => {
    expect(startCommand('T01', 'demo', 1)).toBe('ilgaemi start T01')
    expect(startCommand('T01', 'my app', 2)).toBe("ilgaemi start T01 --project 'my app'")
  })

  it('프로젝트 이름에 셸 문법이 섞여 있으면 따옴표로 감싸 한 인자가 되게 한다', () => {
    const quoted = ['app(1)', 'a$(id)', 'x`id`', 'shop>old', '~old', 'a#b'].map((name) => startCommand('T01', name, 2))
    expect(quoted).toEqual(
      ['app(1)', 'a$(id)', 'x`id`', 'shop>old', '~old', 'a#b'].map((name) => `ilgaemi start T01 --project '${name}'`),
    )
    expect(startCommand('T01', "kim's", 2)).toBe(`ilgaemi start T01 --project 'kim'\\''s'`)
    expect(startCommand('T01', '가게-api_v1.2', 2)).toBe('ilgaemi start T01 --project 가게-api_v1.2')
  })

  it('서버가 알려준 이유를 그대로 보이고, 연결이 끊기면 데몬을 확인하라고 한다', () => {
    expect(setupErrorMessage(new ApiError(409, '/problems/project-conflict', '이미 있어요'))).toBe('이미 있어요')
    expect(setupErrorMessage(new ApiError(0, '/problems/unreachable', '연결 실패'))).toContain('데몬이 켜져 있는지')
    expect(setupErrorMessage(new Error('그 폴더를 찾지 못했어요.'))).toBe('그 폴더를 찾지 못했어요.')
  })
})
