import { isApiError, problemTypes } from './client'

export function describeError(error: unknown): string {
  if (!isApiError(error)) {
    return '알 수 없는 오류가 났어요. 잠시 뒤 다시 시도해 주세요.'
  }
  if (error.type === problemTypes.invalidTransition) {
    return '이 업무는 방금 다른 상태로 바뀌었어요.'
  }
  if (error.type === problemTypes.conflict) {
    return '문서가 방금 수정됐어요. 최신 내용을 확인하고 다시 보내 주세요.'
  }
  if (error.status === 401) {
    return '다시 인증이 필요해요. `ilgaemi open`으로 다시 열어 주세요.'
  }
  if (error.status === 404) {
    return '이 업무를 찾을 수 없어요. 보드로 돌아가 주세요.'
  }
  if (error.type === problemTypes.unreachable || error.status === 0) {
    return '일개미 데몬에 연결할 수 없어요. 데몬이 켜져 있는지 확인해 주세요.'
  }
  return error.detail || '요청을 처리하지 못했어요.'
}
