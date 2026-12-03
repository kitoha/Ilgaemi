import { characterOf, faceStyle, pendingRoles, readRoleCharacters, type RoleCharacter } from './roleCharacters'

const roles: RoleCharacter[] = [
  { projectId: 'a', role: '백엔드', character: 'cat', chosen: false, pending: true },
  { projectId: 'a', role: '프런트', character: 'penguin', chosen: true, pending: false },
  { projectId: 'b', role: '백엔드', character: 'shiba', chosen: true, pending: false },
]

describe('역할 캐릭터 읽기', () => {
  it('서버 응답에서 모양이 맞는 역할만 읽는다', () => {
    const data = {
      options: ['cat', 'penguin', 'shiba'],
      roles: [...roles, { projectId: 'a', role: '개미', character: 'ant', chosen: true, pending: false }, null, { role: 'x' }],
    }

    expect(readRoleCharacters(data)).toEqual(roles)
    expect(readRoleCharacters(null)).toEqual([])
    expect(readRoleCharacters({ roles: 'x' })).toEqual([])
  })

  it('같은 역할 이름도 프로젝트마다 따로 찾는다', () => {
    expect(characterOf(roles, 'a', '백엔드')).toBe('cat')
    expect(characterOf(roles, 'b', '백엔드')).toBe('shiba')
    expect(characterOf(roles, 'a', '문서')).toBeNull()
    expect(characterOf(roles, 'a', null)).toBeNull()
  })

  it('아직 정하지 않은 역할만 모은다', () => {
    expect(pendingRoles(roles).map((role) => role.role)).toEqual(['백엔드'])
  })
})

describe('캐릭터 얼굴 자르기', () => {
  it('프레임의 머리 쪽을 상자 크기에 맞게 확대해 보여 준다', () => {
    const atlas = { image: 'sheet.png', size: { w: 512, h: 410 }, tile: 48, characterHeight: 70, frames: {} }
    const frame = { group: 'characters', x: 2, y: 2, w: 80, h: 85 }

    const style = faceStyle(frame, atlas, '/office/sheet.png', 28)

    expect(style.backgroundImage).toBe('url(/office/sheet.png)')
    expect(style.backgroundSize).toBe('256px 205px')
    expect(style.backgroundPosition).toBe('-7px -3px')
  })
})
