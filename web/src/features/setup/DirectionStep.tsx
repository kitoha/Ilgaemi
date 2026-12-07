import { useMutation, useQueryClient } from '@tanstack/react-query'
import { useState, type FormEvent } from 'react'
import { answerDirectionTask, queryKeys } from '../../api/queries'
import { StepError } from './StepError'
import styles from './SetupPage.module.css'

const maxAnswerLength = 2000

const questions = [
  { key: 'building', label: '무엇을 만드나요?' },
  { key: 'mustKeep', label: '꼭 지킬 것은?' },
  { key: 'mustNotDo', label: '하지 않을 것은?' },
] as const

interface DirectionStepProps {
  projectId: string
  submitLabel?: string
  onAnswered?: () => void
}

export function DirectionStep({ projectId, submitLabel = '첫 업무 만들기', onAnswered }: DirectionStepProps) {
  const queryClient = useQueryClient()
  const [answers, setAnswers] = useState({ building: '', mustKeep: '', mustNotDo: '' })
  const send = useMutation({
    mutationFn: () => answerDirectionTask(projectId, answers),
    onSuccess: (task) => {
      queryClient.setQueryData(queryKeys.directionTask(projectId), task)
      onAnswered?.()
    },
  })
  const missing = answers.building.trim() === ''

  function submit(event: FormEvent) {
    event.preventDefault()
    if (!missing) {
      send.mutate()
    }
  }

  return (
    <form onSubmit={submit}>
      <p className={styles.text}>답은 첫 업무에 적혀요. 개미가 이 답과 코드를 읽고 방향 문서 초안을 써요.</p>
      {questions.map((question) => (
        <label key={question.key} className={styles.field}>
          <span className={styles.label}>{question.label}</span>
          <textarea
            className={styles.input}
            rows={2}
            maxLength={maxAnswerLength}
            required={question.key === 'building'}
            value={answers[question.key]}
            onChange={(event) => setAnswers((current) => ({ ...current, [question.key]: event.target.value }))}
          />
        </label>
      ))}
      <p className={styles.hint}>첫 번째 질문만 답해도 돼요.</p>
      <StepError error={send.error} />
      <div className={styles.actions}>
        <button type="submit" className={styles.primary} disabled={missing || send.isPending}>
          {submitLabel}
        </button>
      </div>
    </form>
  )
}
