import { useMutation } from '@tanstack/react-query'
import { useState, type FormEvent } from 'react'
import type { ProjectFolder } from '../../api/queries'
import { formatCommand, parseCommand } from './commands'
import { StepError } from './StepError'
import styles from './SetupPage.module.css'

export interface VerifyArgv {
  fast: string[]
  full: string[]
}

interface ChecksStepProps {
  candidates: ProjectFolder['checks']
  current: VerifyArgv | null
  submitLabel: string
  onChosen: (verify: VerifyArgv) => Promise<void>
}

function readCommand(line: string, label: string): string[] {
  const parsed = parseCommand(line)
  if ('error' in parsed) {
    throw new Error(`${label}: ${parsed.error}`)
  }
  return parsed.argv
}

export function ChecksStep({ candidates, current, submitLabel, onChosen }: ChecksStepProps) {
  const start = current ?? candidates[0] ?? { fast: [], full: [] }
  const [fast, setFast] = useState(formatCommand(start.fast))
  const [full, setFull] = useState(formatCommand(start.full))
  const choose = useMutation({
    mutationFn: async () => onChosen({ fast: readCommand(fast, '빠른 검사'), full: readCommand(full, '전체 검사') }),
  })

  function submit(event: FormEvent) {
    event.preventDefault()
    choose.mutate()
  }

  return (
    <form onSubmit={submit}>
      {current === null && candidates.length === 0 ? (
        <p className={styles.text}>찾은 명령이 없어요. 직접 적거나 비워 두세요. 비워 두면 검사 없이 올라와요.</p>
      ) : null}
      {candidates.length > 1 ? (
        <div className={styles.chips} role="group" aria-label="찾은 명령">
          {candidates.map((candidate) => (
            <button
              key={candidate.tool}
              type="button"
              className={styles.button}
              onClick={() => {
                setFast(formatCommand(candidate.fast))
                setFull(formatCommand(candidate.full))
              }}
            >
              {candidate.tool}
            </button>
          ))}
        </div>
      ) : null}
      <label className={styles.field}>
        <span className={styles.label}>빠른 검사</span>
        <input className={styles.input} value={fast} spellCheck={false} onChange={(event) => setFast(event.target.value)} />
      </label>
      <label className={styles.field}>
        <span className={styles.label}>전체 검사</span>
        <input className={styles.input} value={full} spellCheck={false} onChange={(event) => setFull(event.target.value)} />
      </label>
      <p className={styles.hint}>개미가 끝났다고 할 때 이 명령으로 확인해요. 여기서는 실행하지 않아요.</p>
      <StepError error={choose.error} />
      <div className={styles.actions}>
        <button type="submit" className={styles.primary} disabled={choose.isPending}>
          {submitLabel}
        </button>
      </div>
    </form>
  )
}
