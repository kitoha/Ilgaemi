import { statusNames, taskStatus } from '../../ui/taskStatus'

const finalConsonantDigits = new Set(['0', '1', '3', '6', '7', '8'])

function topicParticle(taskId: string): string {
  return finalConsonantDigits.has(taskId.slice(-1)) ? '은' : '는'
}

export function answeredMessage(taskId: string, state: string): string {
  return taskStatus(state).name === statusNames.todo ? `답했어요. ${taskId}${topicParticle(taskId)} ${statusNames.todo}로 돌아갔어요.` : '답했어요.'
}
