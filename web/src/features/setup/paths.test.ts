import { vaultChoiceOf, vaultPath } from './paths'

describe('문서 위치', () => {
  it('고른 방식에 따라 문서 폴더 경로를 정한다', () => {
    expect(vaultPath({ mode: 'outside', other: '' }, '/work/demo', 'demo')).toBe('~/ilgaemi/demo')
    expect(vaultPath({ mode: 'inside', other: '' }, '/work/demo', 'demo')).toBe('/work/demo/ilgaemi')
    expect(vaultPath({ mode: 'other', other: '  ~/notes/demo ' }, '/work/demo', 'demo')).toBe('~/notes/demo')
  })

  it('저장된 문서 폴더가 어떤 방식인지 읽는다', () => {
    expect(vaultChoiceOf('/work/demo/ilgaemi', '/work/demo', 'demo').mode).toBe('inside')
    expect(vaultChoiceOf('/Users/me/ilgaemi/demo', '/work/demo', 'demo').mode).toBe('outside')
    expect(vaultChoiceOf('/home/me/ilgaemi/demo', '/work/demo', 'demo').mode).toBe('outside')
    expect(vaultChoiceOf('/work/demo/vault', '/work/demo', 'demo')).toEqual({ mode: 'other', other: '/work/demo/vault' })
  })
})
