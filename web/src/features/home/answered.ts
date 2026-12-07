import { withTopicParticle } from '../../ui/particle'
import { statusNames, taskStatus } from '../../ui/taskStatus'

export function answeredMessage(taskId: string, state: string): string {
  return taskStatus(state).name === statusNames.todo ? `답했어요. ${withTopicParticle(taskId)} ${statusNames.todo}로 돌아갔어요.` : '답했어요.'
}
