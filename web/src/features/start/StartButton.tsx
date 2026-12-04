import { useState } from 'react'
import styles from './StartButton.module.css'

type CopyResult = 'idle' | 'copied' | 'failed'

export const startCommand = (taskId: string) => `ilgaemi start ${taskId}`

export function StartButton({ taskId }: { taskId: string }) {
  const [result, setResult] = useState<CopyResult>('idle')
  const command = startCommand(taskId)

  async function copy() {
    try {
      await navigator.clipboard.writeText(command)
      setResult('copied')
    } catch {
      setResult('failed')
    }
  }

  return (
    <div className={styles.start}>
      <button type="button" className={styles.button} onClick={() => void copy()}>
        출근시키기
      </button>
      <p className={styles.message} role="status">
        {result === 'copied' ? '명령을 복사했어요. 터미널에 붙여넣으면 개미가 출근해요.' : null}
        {result === 'failed' ? (
          <>
            직접 복사해 주세요. <code className={styles.command}>{command}</code>
          </>
        ) : null}
      </p>
    </div>
  )
}
