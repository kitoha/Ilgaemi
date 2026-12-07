import { useMutation } from '@tanstack/react-query'
import { useState, type FormEvent } from 'react'
import { vaultPath, type VaultChoice, type VaultMode } from './paths'
import { StepError } from './StepError'
import styles from './SetupPage.module.css'

interface VaultStepProps {
  root: string
  name: string
  initial: VaultChoice
  initialExclude: boolean
  submitLabel: string
  saved: boolean
  onChosen: (choice: VaultChoice, excludeFromGit: boolean) => Promise<void>
}

const modeLabels: Record<VaultMode, string> = { outside: '프로젝트 밖', inside: '프로젝트 안', other: '다른 폴더' }

export function VaultStep({ root, name, initial, initialExclude, submitLabel, saved, onChosen }: VaultStepProps) {
  const [mode, setMode] = useState<VaultMode>(initial.mode)
  const [other, setOther] = useState(initial.other)
  const [exclude, setExclude] = useState(initialExclude)
  const choose = useMutation({ mutationFn: () => onChosen({ mode, other }, exclude) })
  const missing = mode === 'other' && other.trim() === ''

  function submit(event: FormEvent) {
    event.preventDefault()
    if (!missing) {
      choose.mutate()
    }
  }

  return (
    <form onSubmit={submit}>
      <p className={styles.text}>업무 문서와 설계 문서를 둘 폴더예요.</p>
      <fieldset className={styles.choices}>
        <legend className={styles.hidden}>문서 위치</legend>
        {(['outside', 'inside', 'other'] as const).map((option) => (
          <label key={option} className={styles.choice}>
            <input type="radio" name="vault-mode" checked={mode === option} onChange={() => setMode(option)} />
            <span className={styles.choiceName}>{modeLabels[option]}</span>
            {option === 'other' ? null : <span className={styles.choicePath}>{vaultPath({ mode: option, other: '' }, root, name)}</span>}
          </label>
        ))}
      </fieldset>
      {mode === 'inside' ? (
        <label className={styles.check}>
          <input type="checkbox" checked={exclude} onChange={(event) => setExclude(event.target.checked)} />
          git에 올리지 않기
        </label>
      ) : null}
      {mode === 'other' ? (
        <label className={styles.field}>
          <span className={styles.label}>폴더 경로</span>
          <input className={styles.input} value={other} spellCheck={false} onChange={(event) => setOther(event.target.value)} />
        </label>
      ) : null}
      {saved ? <p className={styles.hint}>폴더를 바꿔도 지금 있는 문서는 옮기지 않아요.</p> : null}
      <StepError error={choose.error} />
      <div className={styles.actions}>
        <button type="submit" className={styles.primary} disabled={missing || choose.isPending}>
          {submitLabel}
        </button>
      </div>
    </form>
  )
}
