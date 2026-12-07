import { useEffect, useMemo, useRef, useState, type ReactNode } from 'react'
import { Link, useParams } from 'react-router'
import { useMutation, useQuery } from '@tanstack/react-query'
import { isApiError } from '../../api/client'
import { describeError } from '../../api/errors'
import { queryOptions, reverifyTask } from '../../api/queries'
import { useAnswer, useApprove } from '../board/actions'
import { pendingDeps, type TaskDetail } from '../board/columns'
import { RejectDialog } from '../board/RejectDialog'
import { taskStatus, type Tone } from '../../ui/taskStatus'
import { gradeBadge } from '../home/inbox'
import { readSessions } from '../sessions/grouping'
import type { SessionSummary } from '../sessions/types'
import { useNow } from '../sessions/useNow'
import { StartButton } from '../start/StartButton'
import { AnswerPanel } from './AnswerPanel'
import { checklistProgress, mergeSameTitle, parseBody, splitSolution, type Section } from './body'
import { approvalGate, buildTimeline, machineLine } from './detail'
import { FilesCard, VerificationCard } from './evidence/Evidence'
import { useSkipMarkers } from './evidence/useSkipMarkers'
import { Blocks } from './Rich'
import { InfoPanel, TimelinePanel } from './SidePanels'
import styles from './TaskDetailPage.module.css'

const CLOCK_TICK_MS = 60_000
const recordTitles = ['문제', '해결', '다음', '완료 기준']
const startableStates = ['할 일', '선행 대기', '진행 중', '막힘']

function Badge({ tone, children }: { tone: Tone; children: string }) {
  return (
    <span className={styles.badge} data-tone={tone}>
      <span className={styles.dot} aria-hidden="true" />
      {children}
    </span>
  )
}

function pickSession(sessions: readonly SessionSummary[], projectId: string, taskId: string): SessionSummary | null {
  const linked = sessions.filter((session) => session.projectId === projectId && session.taskId === taskId)
  const active = linked.find((session) => session.state === 'active')
  return active ?? [...linked].sort((left, right) => right.startedAt.localeCompare(left.startedAt))[0] ?? null
}

function isQuestionNote(section: Section): boolean {
  return section.title.startsWith('의견')
}

function RecordSection({ title, children, aside }: { title: string; children: ReactNode; aside?: string }) {
  return (
    <section className={styles.record}>
      <div className={styles.recordHead}>
        <h2 className={styles.recordTitle}>{title}</h2>
        {aside === undefined ? null : <span className={styles.progress}>{aside}</span>}
      </div>
      {children}
    </section>
  )
}

function Empty() {
  return <p className={styles.recordEmpty}>아직 없어요.</p>
}

function NotFound({ projectId }: { projectId: string }) {
  return (
    <section>
      <h1 className={styles.notFoundTitle}>이 업무를 찾을 수 없어요</h1>
      <p className={styles.recordEmpty}>
        <Link to={`/projects/${encodeURIComponent(projectId)}/board`}>보드로 돌아가기</Link>
      </p>
    </section>
  )
}

export function TaskDetailPage() {
  const { projectId = '', taskId = '' } = useParams()
  return <TaskDetailView key={`${projectId}/${taskId}`} projectId={projectId} taskId={taskId} />
}

function TaskDetailView({ projectId, taskId }: { projectId: string; taskId: string }) {
  const now = useNow(CLOCK_TICK_MS)
  const task = useQuery(queryOptions.task(taskId, projectId))
  const sessions = useQuery(queryOptions.sessions())
  const approve = useApprove()
  const answer = useAnswer()
  const [rejecting, setRejecting] = useState(false)
  const [draft, setDraft] = useState('')
  const [selectedOption, setSelectedOption] = useState<number | null>(null)
  const titleRef = useRef<HTMLHeadingElement>(null)
  const loaded = task.data !== undefined
  const reviewable = task.data?.task.state === '리뷰 대기'
  const showFiles = task.data !== undefined && (task.data.verifications.length > 0 || !['질문 있음', '할 일', '선행 대기'].includes(task.data.task.state))
  const files = useQuery({ ...queryOptions.taskFiles(taskId, projectId), enabled: showFiles })
  const skips = useSkipMarkers(taskId, projectId, files.data?.files ?? [], reviewable)
  const [openPaths, setOpenPaths] = useState<ReadonlySet<string>>(new Set())
  const [jumpToSkip, setJumpToSkip] = useState(0)
  const reverify = useMutation({ mutationFn: () => reverifyTask(taskId, projectId) })
  const verificationCount = task.data?.verifications.length
  const seenVerificationCount = useRef(verificationCount)
  useEffect(() => {
    if (seenVerificationCount.current !== verificationCount) {
      seenVerificationCount.current = verificationCount
      reverify.reset()
    }
  })

  useEffect(() => {
    if (loaded) {
      titleRef.current?.focus()
    }
  }, [loaded, taskId])

  const detail: TaskDetail | undefined = task.data
  const parsed = useMemo(() => {
    const body = parseBody(detail?.body ?? '')
    return { ...body, sections: mergeSameTitle(body.sections) }
  }, [detail?.body])

  if (task.isError && detail === undefined) {
    if (isApiError(task.error) && task.error.status === 404) {
      return <NotFound projectId={projectId} />
    }
    return (
      <section>
        <h1 className={styles.notFoundTitle}>{taskId}</h1>
        <p className={styles.error} role="alert">
          {describeError(task.error)}
        </p>
      </section>
    )
  }
  if (detail === undefined) {
    return (
      <section aria-busy="true">
        <h1 className={styles.notFoundTitle}>{taskId}</h1>
        <p className={styles.recordEmpty}>불러오는 중이에요.</p>
      </section>
    )
  }

  const summary = detail.task
  const gate = approvalGate(detail)
  const grade = gradeBadge(summary)
  const status = taskStatus(summary.state)
  const target = { projectId: summary.projectId, taskId: summary.id }
  const asking = summary.state === '질문 있음'
  const showAnswer = asking || draft.trim() !== ''
  const section = (title: string) => parsed.sections.find((candidate) => candidate.title === title)
  const solution = splitSolution(section('해결')?.blocks ?? [])
  const criteria = section('완료 기준')
  const progress = checklistProgress(criteria?.blocks ?? [])
  const extras = parsed.sections.filter((candidate) => !recordTitles.includes(candidate.title) && !isQuestionNote(candidate))
  const session = pickSession(readSessions(sessions.data), summary.projectId, summary.id)
  const changedAfterVerification = (files.data?.files ?? []).filter((file) => file.changedAfterVerification === true).length
  const reasonText =
    gate.reason !== null && !gate.verifying && summary.grade === 'verified' && changedAfterVerification > 0
      ? gate.reason.replace('파일이 바뀌었어요', `파일 ${changedAfterVerification}개가 바뀌었어요`)
      : gate.reason
  const firstSkip = skips[0]
  const showConfirmation = solution.confirmation !== null || detail.verifications.length > 0

  function togglePath(path: string) {
    setOpenPaths((current) => {
      const next = new Set(current)
      if (!next.delete(path)) {
        next.add(path)
      }
      return next
    })
  }

  function showSkipLine() {
    const first = skips[0]
    if (first !== undefined) {
      setOpenPaths((current) => new Set(current).add(first.path))
      setJumpToSkip((count) => count + 1)
    }
  }

  function selectOption(index: number) {
    const previous = selectedOption === null ? null : `${selectedOption + 1}번으로 가요. `
    setSelectedOption(index)
    if (draft === '' || draft === previous) {
      setDraft(`${index + 1}번으로 가요. `)
    }
  }

  function sendAnswer() {
    answer.mutate(
      { target, input: draft.trim() },
      {
        onSuccess: () => {
          setDraft('')
          setSelectedOption(null)
        },
      },
    )
  }

  return (
    <div className={styles.layout}>
      <div className={styles.main}>
        {showAnswer ? (
          <AnswerPanel
            detail={detail}
            question={detail.question ?? null}
            draft={draft}
            onDraftChange={setDraft}
            onSubmit={sendAnswer}
            onDiscard={() => {
              setDraft('')
              setSelectedOption(null)
              answer.reset()
            }}
            answer={answer}
            answerable={asking}
            selectedOption={selectedOption}
            onSelectOption={selectOption}
          />
        ) : null}
        <article className={styles.card} aria-labelledby="task-title">
          <header className={styles.header}>
            <div className={styles.badges}>
              {summary.documentError ? (
                <Badge tone="blocked">문서 오류</Badge>
              ) : (
                <>
                  <Badge tone={status.tone}>{status.name}</Badge>
                  {status.badge === null ? null : <Badge tone={status.badge.tone}>{status.badge.label}</Badge>}
                </>
              )}
              {gate.verifying ? <Badge tone="neutral">검증 중</Badge> : grade === null ? null : <Badge tone={grade.tone}>{grade.label}</Badge>}
              {parsed.meta === null ? null : <span className={styles.meta}>{parsed.meta}</span>}
              <code className={styles.docPath}>{summary.docPath}</code>
            </div>
            <div className={styles.titleRow}>
              <h1 id="task-title" ref={titleRef} tabIndex={-1} className={styles.title}>
                <span className={styles.titleId}>{summary.id}</span> {summary.title}
              </h1>
              {gate.visible ? (
                <div className={styles.decision}>
                  <button type="button" className={styles.reject} disabled={approve.isPending} onClick={() => setRejecting(true)}>
                    반려
                  </button>
                  <button
                    type="button"
                    className={styles.approve}
                    disabled={!gate.allowed || approve.isPending}
                    onClick={() => approve.mutate({ target, input: undefined })}
                  >
                    승인
                  </button>
                </div>
              ) : null}
            </div>
            {!summary.documentError && startableStates.includes(summary.state) ? (
              <StartButton projectId={summary.projectId} taskId={summary.id} waitingOn={pendingDeps(summary).map((dep) => dep.id)} />
            ) : null}
            {gate.visible && gate.allowed ? (
              <p className={styles.gateLine} data-allowed="true">
                {gate.newTestBaseline === null
                  ? `검증한 트리와 지금 트리가 같아요 · ${gate.sameTree}`
                  : `승인하면 테스트 ${gate.newTestBaseline}개가 새 기준이 돼요`}
              </p>
            ) : null}
            {approve.isError ? (
              <p className={styles.error} role="alert">
                {describeError(approve.error)}
              </p>
            ) : null}
            {summary.documentError ? <p className={styles.error}>{summary.documentError}</p> : null}
          </header>

          {gate.visible && reasonText !== null ? (
            <div className={styles.reasonRow} role="status">
              <span>{reasonText}</span>
              <span className={styles.reasonActions}>
                {firstSkip === undefined ? null : (
                  <button type="button" className={styles.linkButton} onClick={showSkipLine}>
                    그 줄 보기
                  </button>
                )}
                <button type="button" className={styles.reverify} disabled={gate.verifying || reverify.isPending || reverify.isSuccess} onClick={() => reverify.mutate()}>
                  {gate.verifying ? '검증 중' : reverify.isSuccess ? '검증 시작함' : '다시 검증'}
                </button>
              </span>
            </div>
          ) : null}
          {gate.visible && gate.allowed && firstSkip !== undefined ? (
            <div className={styles.reasonRow} role="status">
              <span>
                건너뛰기 표식이 추가됐어요 · {firstSkip.path}
                {firstSkip.line === null ? '' : ` ${firstSkip.line}번 줄`}
              </span>
              <button type="button" className={styles.linkButton} onClick={showSkipLine}>
                그 줄 보기
              </button>
            </div>
          ) : null}
          {reverify.isError ? (
            <p className={styles.error} role="alert">
              {describeError(reverify.error)}
            </p>
          ) : null}
          {reverify.isSuccess ? <p className={styles.hint}>전체 검증을 시작했어요. 끝나면 이 화면이 바뀌어요.</p> : null}

          <RecordSection title="문제">{section('문제')?.blocks.length ? <Blocks blocks={section('문제')?.blocks ?? []} /> : <Empty />}</RecordSection>
          <RecordSection title="해결">
            {solution.blocks.length === 0 && solution.confirmation === null ? <Empty /> : <Blocks blocks={solution.blocks} />}
            {showConfirmation ? (
              <dl className={styles.confirmation}>
                <div className={styles.confirmRow}>
                  <dt className={styles.claimTag}>개미가 적음</dt>
                  <dd>{solution.confirmation === null ? '확인 줄이 없어요' : <><span className={styles.confirmLabel}>확인</span> {solution.confirmation}</>}</dd>
                </div>
                <div className={styles.confirmRow} data-tone={gate.allowed && gate.newTestBaseline === null ? 'done' : 'warn'}>
                  <dt className={styles.machineTag}>기계가 확인</dt>
                  <dd>{machineLine(detail)}</dd>
                </div>
              </dl>
            ) : null}
          </RecordSection>
          {section('다음') === undefined ? null : (
            <RecordSection title="다음">
              <Blocks blocks={section('다음')?.blocks ?? []} />
            </RecordSection>
          )}
          <RecordSection title="완료 기준" {...(progress.total > 0 ? { aside: `${progress.done} / ${progress.total}` } : {})}>
            {criteria?.blocks.length ? <Blocks blocks={criteria.blocks} /> : <Empty />}
          </RecordSection>
          {extras.map((extra) => (
            <RecordSection key={extra.title} title={extra.title}>
              <Blocks blocks={extra.blocks} />
            </RecordSection>
          ))}
        </article>
        <VerificationCard records={detail.verifications} gradeRecordId={detail.gradeVerificationId} now={now} stopBlocks={detail.stopBlocks} reviewHold={detail.reviewHold} />
        {showFiles ? (
          <FilesCard
            taskId={summary.id}
            projectId={summary.projectId}
            files={files.data}
            error={files.error}
            loading={files.isPending}
            done={summary.state === '완료'}
            skips={skips}
            openPaths={openPaths}
            onToggle={togglePath}
            jumpToSkip={jumpToSkip}
          />
        ) : null}
      </div>
      <aside className={styles.sidebar} aria-label="업무 정보와 진행 기록">
        <InfoPanel detail={detail} session={session} now={now} />
        <TimelinePanel entries={buildTimeline(detail)} now={now} />
      </aside>
      <p className={styles.srOnly} aria-live="polite">
        {`${summary.id} ${status.name}`}
      </p>
      {rejecting ? <RejectDialog projectId={summary.projectId} taskId={summary.id} title={summary.title} onClose={() => setRejecting(false)} /> : null}
    </div>
  )
}
