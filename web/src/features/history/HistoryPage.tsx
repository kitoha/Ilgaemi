import { Link, useLocation, useParams, useSearchParams } from 'react-router'
import { isApiError } from '../../api/client'
import { describeError } from '../../api/errors'
import { useHistory } from '../../api/queries'
import { mostSpecificStatus } from '../../ui/taskStatus'
import { taskPath } from '../home/inbox'
import { useNow } from '../sessions/useNow'
import { originState } from '../shell/origin'
import { ChevronRightIcon } from '../shell/icons'
import {
  actorLabel,
  filterDefinitions,
  groupByDay,
  historyDays,
  historyGrade,
  historySummary,
  readHistory,
  recordLines,
  timeLabel,
  type HistoryFilterCode,
  type HistoryItem,
  type HistoryTone,
} from './history'
import styles from './HistoryPage.module.css'

const CLOCK_TICK_MS = 60_000

function parseFilter(value: string | null): HistoryFilterCode {
  return filterDefinitions.find((filter) => filter.code === value)?.code ?? 'all'
}

function Badge({ tone, children }: { tone: HistoryTone; children: string }) {
  return (
    <span className={styles.badge} data-tone={tone}>
      <span className={styles.dot} aria-hidden="true" />
      {children}
    </span>
  )
}

function StateChange({ entry }: { entry: HistoryItem }) {
  const from = mostSpecificStatus(entry.from).label
  const to = mostSpecificStatus(entry.to)
  return (
    <p className={styles.change}>
      <span>{from}</span>
      <span aria-label="에서">→</span>
      {to.tone === 'neutral' ? <span className={styles.changeTo}>{to.label}</span> : <Badge tone={to.tone}>{to.label}</Badge>}
    </p>
  )
}

function HistoryRow({ entry, projectId, backTo }: { entry: HistoryItem; projectId: string; backTo: string }) {
  const actor = actorLabel(entry)
  const grade = historyGrade(entry)
  const lines = recordLines(entry)
  const isDirector = entry.actor === 'director'
  return (
    <li className={styles.row}>
      <span className={styles.avatar} data-director={isDirector} aria-hidden="true">
        {isDirector ? '디' : null}
      </span>
      <div className={styles.main}>
        <p className={styles.headline}>
          <strong className={styles.actor}>{actor}</strong>
          <Link to={taskPath({ projectId, id: entry.taskId })} state={originState('기록', backTo)} className={styles.rowLink}>
            <span className={styles.taskId}>{entry.taskId}</span>
            {entry.taskTitle === null ? null : <span className={styles.taskTitle}>{entry.taskTitle}</span>}
          </Link>
        </p>
        <StateChange entry={entry} />
        {lines.map((line) => (
          <p key={line.label} className={styles.line}>
            <span className={styles.lineLabel}>{line.label}</span>
            <span>
              {line.text}
              {line.commit === null ? null : <span className={styles.commit}> · {line.commit}</span>}
            </span>
          </p>
        ))}
      </div>
      <div className={styles.side}>
        <span className={styles.time}>
          {timeLabel(entry.at)}
          <ChevronRightIcon />
        </span>
        {grade === null ? null : <Badge tone={grade.tone}>{grade.label}</Badge>}
        {grade?.tone === 'warn' && entry.gradeReason ? <span className={styles.gradeReason}>{entry.gradeReason}</span> : null}
      </div>
    </li>
  )
}

function Toggle({ projectId }: { projectId: string }) {
  return (
    <div className={styles.toggle} role="group" aria-label="보기 전환">
      <Link to={`/projects/${encodeURIComponent(projectId)}/board`} className={styles.toggleLink}>
        보드
      </Link>
      <span className={styles.toggleActive} aria-current="page">
        기록
      </span>
    </div>
  )
}

export function HistoryPage() {
  const { projectId = '' } = useParams()
  const location = useLocation()
  const [searchParams, setSearchParams] = useSearchParams()
  const filter = parseFilter(searchParams.get('filter'))
  const now = useNow(CLOCK_TICK_MS)
  const query = useHistory(projectId, filter, historyDays)
  const history = readHistory(query.data)
  const backTo = `${location.pathname}${location.search}`

  function chooseFilter(code: HistoryFilterCode) {
    setSearchParams(code === 'all' ? {} : { filter: code }, { replace: true })
  }

  if (query.isError) {
    return (
      <section>
        <header className={styles.header}>
          <h1 className={styles.title}>업무 기록</h1>
        </header>
        <div className={styles.empty} role="alert">
          <p className={styles.emptyTitle}>기록을 불러오지 못했어요</p>
          <p className={styles.emptyText}>{describeHistoryError(query.error)}</p>
          <button type="button" className={styles.retry} onClick={() => void query.refetch()}>
            다시 불러오기
          </button>
        </div>
      </section>
    )
  }

  const loading = query.isPending
  const groups = groupByDay(history.items, now)
  const neverRecorded = !loading && history.counts.all === 0
  return (
    <section aria-busy={loading}>
      <header className={styles.header}>
        <div>
          <h1 className={styles.title}>업무 기록</h1>
          <p className={styles.summary}>{loading ? '불러오는 중이에요.' : historySummary(history.counts, historyDays)}</p>
        </div>
        <Toggle projectId={projectId} />
      </header>
      {history.error === null ? null : (
        <p className={styles.notice} role="alert">
          {history.error}
        </p>
      )}
      <div className={styles.filters} role="group" aria-label="기록 거르기">
        {filterDefinitions.map((definition) => (
          <button
            key={definition.code}
            type="button"
            className={styles.chip}
            aria-pressed={filter === definition.code}
            onClick={() => chooseFilter(definition.code)}
          >
            {definition.label}
            {definition.code === 'all' || loading ? null : <span className={styles.chipCount}>{history.counts[definition.code]}</span>}
          </button>
        ))}
      </div>
      {loading ? null : neverRecorded ? (
        <div className={styles.empty}>
          <p className={styles.emptyTitle}>최근 {historyDays}일 동안 기록이 없어요</p>
          <p className={styles.emptyText}>개미가 퇴근하거나 디렉터가 승인하면 여기 보여요.</p>
        </div>
      ) : groups.length === 0 ? (
        <div className={styles.empty}>
          <p className={styles.emptyTitle}>이 조건에 맞는 기록이 없어요</p>
          <p className={styles.emptyText}>다른 조건을 고르거나 전체 기록을 확인해 보세요.</p>
          <button type="button" className={styles.retry} onClick={() => chooseFilter('all')}>
            전체 보기
          </button>
        </div>
      ) : (
        groups.map((group) => (
          <section key={group.key} className={styles.group} aria-label={group.label}>
            <div className={styles.groupHead}>
              <h2 className={styles.groupTitle}>{group.label}</h2>
              <span className={styles.groupCount}>{group.items.length}건</span>
            </div>
            <ul className={styles.list}>
              {group.items.map((entry) => (
                <HistoryRow key={entry.id} entry={entry} projectId={projectId} backTo={backTo} />
              ))}
            </ul>
          </section>
        ))
      )}
    </section>
  )
}

function describeHistoryError(error: unknown): string {
  return isApiError(error) && error.status === 404 ? '이 프로젝트를 찾을 수 없어요.' : describeError(error)
}
