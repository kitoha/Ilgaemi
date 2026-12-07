import { useState } from 'react'
import { DirectionStep } from '../setup/DirectionStep'
import type { DirectionQuestion } from './useDirectionQuestions'
import styles from './HomePage.module.css'

interface DirectionRowProps {
  question: DirectionQuestion
  showProject: boolean
  onAnswered: () => void
}

export function DirectionRow({ question, showProject, onAnswered }: DirectionRowProps) {
  const [writing, setWriting] = useState(false)

  return (
    <li className={styles.row} data-expanded={writing}>
      <span className={styles.stateCell}>
        <span className={styles.badge} data-tone="question">
          <span className={styles.dot} aria-hidden="true" />
          질문
        </span>
      </span>
      <div className={styles.main}>
        <span className={styles.headline}>
          <span className={styles.taskId}>{question.taskId}</span>
          <span className={styles.taskTitle}>방향 질문에 답하기</span>
        </span>
        <span className={styles.reason}>
          {showProject ? `${question.projectId} · ` : ''}답하면 첫 업무에 적혀서 개미가 방향 문서 초안을 쓸 때 따라요.
        </span>
        {writing ? <DirectionStep projectId={question.projectId} submitLabel="답 보내기" onAnswered={onAnswered} /> : null}
      </div>
      <span className={styles.side}>
        <button type="button" className={styles.action} aria-expanded={writing} onClick={() => setWriting((open) => !open)}>
          {writing ? '닫기' : '답하기'}
        </button>
      </span>
    </li>
  )
}
