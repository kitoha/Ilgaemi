import { useEffect, useRef, type ReactNode } from 'react'
import { mostSpecificStatus, type Tone } from '../../ui/taskStatus'
import { gradeBadge } from '../home/inbox'
import { Inline } from '../task/Rich'
import { areaName, checkLines, checkSymbols, type VerdictCard } from './verdict'
import styles from './Verdict.module.css'

function Badge({ tone, children }: { tone: Tone; children: string }) {
  return (
    <span className={styles.badge} data-tone={tone}>
      <span className={styles.dot} aria-hidden="true" />
      {children}
    </span>
  )
}

function Part({ title, children }: { title: string; children: ReactNode }) {
  return (
    <section className={styles.part} aria-label={title}>
      <h2 className={styles.partTitle}>{title}</h2>
      {children}
    </section>
  )
}

function Changes({ changes }: { changes: VerdictCard['changes'] }) {
  if (changes.problem) {
    return <p className={styles.muted}>{changes.problem}</p>
  }
  if (changes.total === 0) {
    return <p className={styles.muted}>바뀐 파일이 없어요</p>
  }
  const most = Math.max(...changes.areas.map((area) => area.files))
  return (
    <ul className={styles.areas}>
      {changes.areas.map((area) => (
        <li key={area.path} className={styles.area}>
          <code className={styles.areaPath}>{areaName(area.path)}</code>
          <span className={styles.areaCount}>{area.files}개</span>
          <span className={styles.areaBar} aria-hidden="true">
            <span className={styles.areaFill} style={{ width: `${Math.round((area.files / most) * 100)}%` }} />
          </span>
        </li>
      ))}
    </ul>
  )
}

export function VerdictCardView({ card }: { card: VerdictCard }) {
  const { task } = card
  const titleRef = useRef<HTMLHeadingElement>(null)
  const status = mostSpecificStatus(task.state)
  const grade = gradeBadge(task)

  useEffect(() => {
    titleRef.current?.focus()
  }, [])

  return (
    <article className={styles.card} aria-labelledby="verdict-title">
      <header className={styles.head}>
        <div className={styles.badges}>
          <Badge tone={status.tone}>{status.label}</Badge>
          {grade === null ? null : <Badge tone={grade.tone}>{grade.label}</Badge>}
          <span className={styles.project}>{task.projectId}</span>
        </div>
        <h1 id="verdict-title" ref={titleRef} tabIndex={-1} className={styles.title}>
          <span className={styles.titleId}>{task.id}</span> {task.title}
        </h1>
      </header>
      <Part title="해결">
        {card.solutions.length === 0 ? <p className={styles.muted}>개미가 적은 해결이 없어요</p> : null}
        <ul className={styles.lines}>
          {card.solutions.map((solution, index) => (
            <li key={index}>
              <Inline text={solution.text} />
              {solution.commit ? (
                <>
                  {' '}
                  <code className={styles.commit} aria-label={`커밋 ${solution.commit.slice(0, 7)}`}>
                    {solution.commit.slice(0, 7)}
                  </code>
                </>
              ) : null}
            </li>
          ))}
        </ul>
        {card.confirmations.map((confirmation, index) => (
          <p key={index} className={styles.confirmation}>
            개미가 적은 확인: <Inline text={confirmation} />
          </p>
        ))}
      </Part>
      <Part title="바뀐 곳">
        <Changes changes={card.changes} />
      </Part>
      <Part title="근거 (기계가 확인)">
        <ul className={styles.checks}>
          {checkLines(card).map((line) => (
            <li key={line.key} className={styles.check} data-tone={line.tone}>
              <span className={styles.symbol} aria-hidden="true">
                {checkSymbols[line.tone]}
              </span>
              <span>
                {line.text}
                {line.detail === null ? null : <span className={styles.checkDetail}>{line.detail}</span>}
              </span>
            </li>
          ))}
        </ul>
      </Part>
      {card.next.length === 0 ? null : (
        <Part title="남은 일">
          <ul className={styles.nextList}>
            {card.next.map((step, index) => (
              <li key={index}>
                <span aria-hidden="true">☐ </span>
                <Inline text={step.text} />
              </li>
            ))}
          </ul>
        </Part>
      )}
    </article>
  )
}
