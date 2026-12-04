const SAFE_SHELL_WORD = /^[\p{L}\p{N}._-]+$/u

function shellWord(value: string): string {
  return SAFE_SHELL_WORD.test(value) ? value : `'${value.replaceAll("'", "'\\''")}'`
}

export function startCommand(taskId: string, projectId: string): string {
  return `ilgaemi start ${taskId} --project ${shellWord(projectId)}`
}
