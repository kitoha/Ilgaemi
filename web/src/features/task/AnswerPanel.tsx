import { describeError } from '../../api/errors'
import { taskStatus } from '../../ui/taskStatus'
import type { useAnswer } from '../board/actions'
import { CopyButton } from '../setup/CopyButton'
import type { TaskDetail } from '../board/columns'
import styles from './TaskDetailPage.module.css'

interface AnswerPanelProps {
  detail: TaskDetail
  question: NonNullable<TaskDetail['question']> | null
  draft: string
  onDraftChange: (value: string) => void
  onSubmit: () => void
  onDiscard: () => void
  answer: ReturnType<typeof useAnswer>
  answerable: boolean
  selectedOption: number | null
  onSelectOption: (index: number) => void
}

export function AnswerPanel({ detail, question, draft, onDraftChange, onSubmit, onDiscard, answer, answerable, selectedOption, onSelectOption }: AnswerPanelProps) {
  const failed = answer.isError
  const canSend = answerable && draft.trim() !== '' && !answer.isPending
  return (
    <section className={styles.answer} aria-labelledby="answer-title">
      {question === null ? null : (
        <>
          <h2 className={styles.questionText} id="question-title">
            {question.text}
          </h2>
          {question.options.length === 0 ? null : (
            <fieldset className={styles.options}>
              <legend className={styles.fieldLabel}>개미가 생각한 선택지</legend>
              {question.options.map((option, index) => (
                <label key={option} className={styles.option} data-selected={selectedOption === index}>
                  <input type="radio" name="option" checked={selectedOption === index} onChange={() => onSelectOption(index)} />
                  <span>
                    <span className={styles.optionNumber}>{index + 1}</span> {option}
                  </span>
                </label>
              ))}
            </fieldset>
          )}
        </>
      )}
      {answerable ? null : (
        <p className={styles.conflict} role="status">
          이 업무는 이제 질문 상태가 아니에요 ({taskStatus(detail.task.state).name}). 입력하던 답변은 그대로 남겨 뒀어요.
        </p>
      )}
      <h3 className={styles.fieldLabel} id="answer-title">
        답변
      </h3>
      <textarea
        aria-labelledby="answer-title"
        className={styles.textarea}
        value={draft}
        rows={4}
        onChange={(event) => onDraftChange(event.target.value)}
      />
      {failed ? (
        <p className={styles.error} role="alert">
          {describeError(answer.error)} 입력한 답변은 그대로 두었어요.
        </p>
      ) : null}
      <div className={styles.answerFooter}>
        <p className={styles.hint}>답변은 업무 문서의 &lsquo;답변&rsquo;에 남고, {detail.task.id}는 할 일로 돌아가요. 다음에 맡는 개미가 출근할 때 읽어요.</p>
        <div className={styles.answerActions}>
          {answerable ? null : (
            <>
              <CopyButton text={draft} label="답변 복사" />
              <button type="button" className={styles.secondary} onClick={onDiscard}>
                지우기
              </button>
            </>
          )}
          {answerable ? (
            <button type="button" className={styles.primary} disabled={!canSend} onClick={onSubmit}>
              {failed ? '다시 보내기' : '답변 보내기'}
            </button>
          ) : null}
        </div>
      </div>
    </section>
  )
}
