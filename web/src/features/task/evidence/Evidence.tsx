import { useEffect, useMemo, useRef } from 'react'
import { isApiError, problemTypes } from '../../../api/client'
import { describeError } from '../../../api/errors'
import { useTaskDiff } from '../../../api/queries'
import type { TaskDetail } from '../../board/columns'
import { CopyButton } from '../../setup/CopyButton'
import { formatMoment } from '../detail'
import styles from '../TaskDetailPage.module.css'
import { cleanOutput } from './output'
import { parseDiff, skipMarkerLines, summarizeFiles, verificationRows } from './diff'
import type { SkipMarker } from './useSkipMarkers'
import type { ChangedFile, TaskFileList } from './types'

const kindLabels: Record<string, string> = { fast: '빠른 검증', full: '전체 검증' }
const gradeBadges: Record<string, { label: string; tone: string }> = {
  verified: { label: '통과', tone: 'done' },
  failed: { label: '실패', tone: 'blocked' },
  insufficient: { label: '근거 부족', tone: 'warn' },
  none: { label: '결과 없음', tone: 'neutral' },
}

interface VerificationCardProps {
  records: TaskDetail['verifications']
  gradeRecordId: string | null | undefined
  now: Date
  stopBlocks: number
  reviewHold?: string | null
}

export function VerificationCard({ records, gradeRecordId, now, stopBlocks, reviewHold }: VerificationCardProps) {
  const rows = verificationRows(records)
  return (
    <section className={styles.card} aria-labelledby="verification-title">
      <div className={styles.recordHead}>
        <h2 className={styles.recordTitle} id="verification-title">
          검증 기록
        </h2>
        {rows.length === 0 ? null : <span className={styles.progress}>{rows.length}회</span>}
      </div>
      {stopBlocks > 0 ? (
        <p className={styles.runReason} data-tone="blocked">
          Stop 관문이 퇴근을 막았어요 ({stopBlocks}회). 개미가 이어서 고쳤는지 확인해 주세요.
        </p>
      ) : null}
      {reviewHold ? (
        <p className={styles.runReason} data-tone="blocked">
          {reviewHold}
        </p>
      ) : null}
      {rows.length === 0 ? (
        <div className={styles.emptyBox}>
          <p className={styles.emptyTitle}>아직 검증하지 않았어요</p>
          <p>개미가 퇴근하거나 Stop 관문이 돌면 결과가 남아요.</p>
        </div>
      ) : (
        <ul className={styles.runs}>
          {rows.map((row, index) => {
            const record = records[index]
            const output = row.grade === 'verified' ? null : cleanOutput(record?.outputTail, record?.reason)
            const badge = row.finishedAt === null ? { label: '검증 중', tone: 'neutral' } : (gradeBadges[row.grade] ?? gradeBadges.none)
            return (
              <li key={row.id} className={styles.run}>
                <div className={styles.runHead}>
                  <span className={styles.badge} data-tone={badge?.tone}>
                    <span className={styles.dot} aria-hidden="true" />
                    {badge?.label}
                  </span>
                  <strong>{kindLabels[row.kind] ?? row.kind}</strong>
                  {row.id === gradeRecordId ? <span className={styles.afterTag}>등급 기준</span> : null}
                  {row.kind === 'fast' ? <span className={styles.runNote}>퇴근 확인용 · 등급에 안 들어가요</span> : null}
                  <time className={styles.runTime} dateTime={new Date(row.startedAt).toISOString()}>
                    {formatMoment(row.startedAt, now)}
                  </time>
                </div>
                <p className={styles.runFacts}>
                  {row.duration === null ? null : <span>{row.duration}</span>}
                  {row.testCount === null ? null : (
                    <span>
                      테스트 {row.testCount}개{row.testDelta === null ? '' : ` (${row.testDelta})`}
                    </span>
                  )}
                  {row.tree === null ? null : <span className={styles.mono}>트리 {row.tree}</span>}
                </p>
                {record?.reason ? <p className={styles.runReason} data-tone="warn">{record.reason}</p> : null}
                {output === null ? null : (
                  <div className={styles.output}>
                    <div className={styles.outputHead}>
                      <span>출력 끝부분</span>
                      {output.truncated ? <span>앞부분이 잘렸어요 (마지막 64KB)</span> : null}
                      <CopyButton text={output.text} label="복사" />
                    </div>
                    <pre className={styles.outputBody} tabIndex={0} aria-label="검증 출력 끝부분">{output.text}</pre>
                  </div>
                )}
              </li>
            )
          })}
        </ul>
      )}
    </section>
  )
}

function splitPath(path: string): { directory: string; name: string } {
  const slash = path.lastIndexOf('/')
  return slash < 0 ? { directory: '', name: path } : { directory: path.slice(0, slash + 1), name: path.slice(slash + 1) }
}

function DiffView({ taskId, projectId, path, jumpToSkip }: { taskId: string; projectId: string; path: string; jumpToSkip: number }) {
  const diff = useTaskDiff(taskId, path, projectId)
  const lines = useMemo(() => parseDiff(diff.data?.text ?? ''), [diff.data?.text])
  const marked = useMemo(() => new Set(skipMarkerLines(lines)), [lines])
  const firstMarked = useRef<HTMLDivElement>(null)

  useEffect(() => {
    if (jumpToSkip > 0 && marked.size > 0) {
      firstMarked.current?.scrollIntoView?.({ block: 'center' })
    }
  }, [jumpToSkip, marked.size])

  if (diff.isError) {
    return (
      <p className={styles.error} role="alert">
        {describeError(diff.error)}
      </p>
    )
  }
  if (diff.data === undefined) {
    return <p className={styles.recordEmpty}>diff를 불러오는 중이에요.</p>
  }
  if (lines.length === 0) {
    return <p className={styles.recordEmpty}>보여 줄 변경이 없어요.</p>
  }
  let markerAssigned = false
  return (
    <div className={styles.diff} role="group" aria-label={`${path} 변경 내용`}>
      {lines.map((line, index) => {
        const isMarked = marked.has(line)
        const attach = isMarked && !markerAssigned
        if (attach) {
          markerAssigned = true
        }
        return (
          <div key={index} ref={attach ? firstMarked : undefined} className={styles.diffLine} data-kind={line.kind} data-skip={isMarked}>
            <span className={styles.diffSign} aria-hidden="true">
              {line.kind === 'add' ? '+' : line.kind === 'delete' ? '−' : ''}
            </span>
            <span className={styles.diffText}>{line.text}</span>
            {isMarked ? <span className={styles.diffNote}>건너뛰기 추가됨</span> : null}
            <span className={styles.srOnly}>{line.kind === 'add' ? '추가됨' : line.kind === 'delete' ? '삭제됨' : ''}</span>
          </div>
        )
      })}
      {diff.data.truncated ? <p className={styles.diffTruncated}>diff가 길어서 앞부분만 보여요.</p> : null}
    </div>
  )
}

interface FileRowProps {
  taskId: string
  projectId: string
  file: ChangedFile
  open: boolean
  onToggle: () => void
  hasSkip: boolean
  jumpToSkip: number
}

function FileRow({ taskId, projectId, file, open, onToggle, hasSkip, jumpToSkip }: FileRowProps) {
  const { directory, name } = splitPath(file.path)
  return (
    <li className={styles.file}>
      <button type="button" className={styles.fileHead} aria-expanded={open} onClick={onToggle} disabled={file.binary}>
        <span className={styles.chevron} aria-hidden="true" data-open={open} />
        <span className={styles.filePath}>
          <span className={styles.fileDirectory}>{directory}</span>
          <strong>{name}</strong>
        </span>
        {hasSkip ? (
          <span className={styles.badge} data-tone="warn">
            <span className={styles.dot} aria-hidden="true" />
            건너뛰기 추가
          </span>
        ) : null}
        {file.changedAfterVerification ? <span className={styles.afterTag}>검증 뒤 바뀜</span> : null}
        {file.binary ? (
          <span className={styles.fileCounts}>바이너리</span>
        ) : (
          <span className={styles.fileCounts}>
            <span className={styles.added}>+{file.added ?? 0}</span> <span className={styles.deleted}>−{file.deleted ?? 0}</span>
          </span>
        )}
      </button>
      {open && !file.binary ? <DiffView taskId={taskId} projectId={projectId} path={file.path} jumpToSkip={jumpToSkip} /> : null}
    </li>
  )
}

interface FilesCardProps {
  taskId: string
  projectId: string
  files: TaskFileList | undefined
  error: unknown
  loading: boolean
  done: boolean
  skips: readonly SkipMarker[]
  openPaths: ReadonlySet<string>
  onToggle: (path: string) => void
  jumpToSkip: number
}

export function FilesCard({ taskId, projectId, files, error, loading, done, skips, openPaths, onToggle, jumpToSkip }: FilesCardProps) {
  const summary = files === undefined ? null : summarizeFiles(files.files)
  const skipPaths = new Set(skips.map((marker) => marker.path))
  const firstSkipPath = skips[0]?.path
  const removedAfterDone = done && isApiError(error) && error.type === problemTypes.verificationFolderNotFound
  return (
    <section className={styles.card} aria-labelledby="files-title" aria-busy={loading}>
      <div className={styles.recordHead}>
        <h2 className={styles.recordTitle} id="files-title">
          변경 파일
        </h2>
        {summary === null ? null : (
          <span className={styles.progress}>
            <span className={styles.added}>+{summary.added}</span> <span className={styles.deleted}>−{summary.deleted}</span> · 파일 {summary.count}개
          </span>
        )}
      </div>
      {removedAfterDone ? (
        <p className={styles.recordEmpty}>완료한 업무의 작업 폴더가 없어서 변경 파일은 더 보여 주지 않아요.</p>
      ) : error !== null && error !== undefined ? (
        <p className={styles.error} role="alert">
          {describeError(error)}
        </p>
      ) : loading ? (
        <p className={styles.recordEmpty}>불러오는 중이에요.</p>
      ) : files === undefined || files.files.length === 0 ? (
        <p className={styles.recordEmpty}>변경된 파일이 없어요.</p>
      ) : (
        <ul className={styles.files}>
          {files.files.map((file) => (
            <FileRow
              key={file.path}
              taskId={taskId}
              projectId={projectId}
              file={file}
              open={openPaths.has(file.path)}
              onToggle={() => onToggle(file.path)}
              hasSkip={skipPaths.has(file.path)}
              jumpToSkip={file.path === firstSkipPath ? jumpToSkip : 0}
            />
          ))}
        </ul>
      )}
    </section>
  )
}
