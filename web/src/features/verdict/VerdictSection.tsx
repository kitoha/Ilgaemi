import { useMutation, useQuery } from '@tanstack/react-query'
import { useEffect, useState } from 'react'
import { Link } from 'react-router'
import { describeError } from '../../api/errors'
import { queryOptions, reverifyTask, useInbox } from '../../api/queries'
import { ErrorState } from '../../ui/ErrorState'
import { withObjectParticle } from '../../ui/particle'
import { useApprove, type SendBack } from '../board/actions'
import { RejectDialog } from '../board/RejectDialog'
import { oldestFirst, readInbox, taskPath } from '../home/inbox'
import { originState } from '../shell/origin'
import { NextWorkDialog } from './NextWorkDialog'
import { VerdictCardView } from './VerdictCardView'
import styles from './Verdict.module.css'

export interface SkipWarning {
  path: string
  line: number | null
}

interface VerdictSectionProps {
  projectId: string
  taskId: string
  reviewing: boolean
  verifying: boolean
  skip: SkipWarning | undefined
  onShowSkip: () => void
}

type Dialog = SendBack | 'next' | null

const sendBackWording = {
  reject: { heading: '고쳐 오기', field: '메모', hint: '메모는 업무 문서에 남고 다음 개미가 먼저 읽어요.', submit: '고쳐 오기' },
  redirect: { heading: '방향 고치기', field: '메모', hint: '메모가 방향 문서에도 붙어서 앞으로 모든 개미가 읽어요.', submit: '방향 고치기' },
}

const sentBackMessages: Record<SendBack, string> = {
  reject: '고쳐 오라고 돌려보냈어요',
  redirect: '방향을 고치고 돌려보냈어요',
}

function Result({ message, note, projectId, taskId }: { message: string; note: string | null; projectId: string; taskId: string }) {
  const next = oldestFirst(readInbox(useInbox().data)).find(
    (task) => task.state === '리뷰 대기' && !(task.projectId === projectId && task.id === taskId),
  )
  return (
    <div className={styles.result} role="status">
      <p className={styles.resultText}>{message}</p>
      {note === null ? null : <p className={styles.muted}>{note}</p>}
      <p className={styles.resultLinks}>
        <Link to="/">홈으로</Link>
        {next === undefined ? null : (
          <Link to={taskPath(next)} state={originState('홈', '/')}>
            다음 판정 {next.id}
          </Link>
        )}
      </p>
    </div>
  )
}

export function VerdictSection({ projectId, taskId, reviewing, verifying, skip, onShowSkip }: VerdictSectionProps) {
  const card = useQuery({ ...queryOptions.verdictCard(taskId, projectId), enabled: reviewing })
  const approve = useApprove()
  const reverify = useMutation({ mutationFn: () => reverifyTask(taskId, projectId) })
  const [dialog, setDialog] = useState<Dialog>(null)
  const [result, setResult] = useState<{ message: string; note: string | null } | null>(null)
  const target = { projectId, taskId }
  const data = card.data?.task === undefined ? undefined : card.data
  const resetReverify = reverify.reset

  useEffect(() => {
    if (!verifying) {
      resetReverify()
    }
  }, [verifying, data?.evidence.verifiedTree, data?.blockedReason, resetReverify])

  function approveTask() {
    approve.mutate(
      { target, input: undefined },
      { onSuccess: () => setResult({ message: '승인했어요', note: '판정만 기록했어요. 코드는 아직 병합되지 않았으니 직접 병합해 주세요.' }) },
    )
  }

  const baseline = data?.approvable ? (data.task.approval?.newTestBaseline ?? null) : null

  return (
    <>
      {result === null ? null : <Result message={result.message} note={result.note} projectId={projectId} taskId={taskId} />}
      {!reviewing ? null : data === undefined ? (
        card.isError ? (
          <ErrorState title="판정 카드를 불러오지 못했어요" message={describeError(card.error)} onRetry={() => void card.refetch()} />
        ) : (
          <p className={styles.muted}>불러오는 중이에요.</p>
        )
      ) : (
        <div className={styles.verdict}>
          {data.approvable ? null : (
            <div className={styles.notice} role="status">
              <span>{data.blockedReason ?? '지금은 승인할 수 없어요.'}</span>
              <button type="button" className={styles.secondary} disabled={verifying || reverify.isPending || reverify.isSuccess} onClick={() => reverify.mutate()}>
                {verifying ? '검사 중' : reverify.isSuccess ? '검사 시작함' : '다시 검사'}
              </button>
            </div>
          )}
          {skip === undefined ? null : (
            <div className={styles.notice} role="status">
              <span>
                건너뛰기 표식이 추가됐어요 · {skip.path}
                {skip.line === null ? '' : ` ${skip.line}번 줄`}
              </span>
              <button type="button" className={styles.secondary} onClick={onShowSkip}>
                그 줄 보기
              </button>
            </div>
          )}
          {reverify.isSuccess ? <p className={styles.muted}>전체 검사를 시작했어요. 끝나면 이 화면이 바뀌어요.</p> : null}
          {reverify.isError ? (
            <p className={styles.error} role="alert">
              {describeError(reverify.error)}
            </p>
          ) : null}
          <VerdictCardView card={data} />
          <div className={styles.decisions} role="group" aria-label="판정">
            <button type="button" className={styles.secondary} disabled={approve.isPending} onClick={() => setDialog('redirect')}>
              방향 고치기
            </button>
            <button type="button" className={styles.rework} disabled={approve.isPending} onClick={() => setDialog('reject')}>
              고쳐 오기
            </button>
            <button type="button" className={styles.secondary} disabled={approve.isPending} onClick={() => setDialog('next')}>
              다음 일
            </button>
            <button type="button" className={styles.approve} disabled={!data.approvable || approve.isPending} onClick={approveTask}>
              승인
            </button>
          </div>
          {baseline === null ? null : <p className={styles.explain}>승인하면 테스트 {baseline}개가 새 기준이 돼요.</p>}
          <p className={styles.explain}>승인은 판정만 기록해요. 코드 병합은 직접 하세요.</p>
          {approve.isError ? (
            <p className={styles.error} role="alert">
              {describeError(approve.error)}
            </p>
          ) : null}
        </div>
      )}
      {dialog === 'reject' || dialog === 'redirect' ? (
        <RejectDialog
          projectId={projectId}
          taskId={taskId}
          title={data?.task.title ?? ''}
          action={dialog}
          wording={sendBackWording[dialog]}
          onDone={() => setResult({ message: sentBackMessages[dialog], note: null })}
          onClose={() => setDialog(null)}
        />
      ) : null}
      {dialog === 'next' ? (
        <NextWorkDialog
          projectId={projectId}
          drafts={data?.next ?? []}
          onCreated={(created) => setResult({ message: `${withObjectParticle(created)} 만들었어요`, note: null })}
          onClose={() => setDialog(null)}
        />
      ) : null}
    </>
  )
}
