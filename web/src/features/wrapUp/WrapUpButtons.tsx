import { useCallback, useEffect, useState } from 'react'
import { DailySummaryResult, DirectionCheckResult, WrapUpDialog } from './WrapUpDialog'
import { useDailySummary, useDirectionCheck, wrapUpNames, type WrapUpKind } from './wrapUp'
import styles from './WrapUp.module.css'

interface Selection {
  kind: WrapUpKind
  projectId: string
}

const kinds: WrapUpKind[] = ['daily', 'direction']

export function WrapUpButtons({ projectIds }: { projectIds: readonly string[] }) {
  const daily = useDailySummary()
  const direction = useDirectionCheck()
  const [choosing, setChoosing] = useState<WrapUpKind | null>(null)
  const [opened, setOpened] = useState<Selection | null>(null)
  const close = useCallback(() => setOpened(null), [])

  useEffect(() => {
    if (choosing === null) {
      return
    }
    function onKey(event: KeyboardEvent) {
      if (event.key === 'Escape') {
        setChoosing(null)
      }
    }
    window.addEventListener('keydown', onKey)
    return () => {
      window.removeEventListener('keydown', onKey)
    }
  }, [choosing])

  if (projectIds.length === 0) {
    return null
  }

  function run({ kind, projectId }: Selection) {
    setChoosing(null)
    setOpened({ kind, projectId })
    const mutation = kind === 'daily' ? daily : direction
    mutation.mutate(projectId)
  }

  function press(kind: WrapUpKind) {
    const only = projectIds.length === 1 ? projectIds[0] : undefined
    if (only === undefined) {
      setChoosing(choosing === kind ? null : kind)
    } else {
      run({ kind, projectId: only })
    }
  }

  const mutation = opened?.kind === 'direction' ? direction : daily
  return (
    <>
      {kinds.map((kind) => (
        <div key={kind} className={styles.chooser}>
          <button type="button" className={styles.button} aria-expanded={projectIds.length > 1 ? choosing === kind : undefined} onClick={() => press(kind)}>
            {wrapUpNames[kind]}
          </button>
          {choosing === kind ? (
            <div className={styles.menu} role="group" aria-label={`${wrapUpNames[kind]}할 프로젝트`}>
              {projectIds.map((projectId) => (
                <button key={projectId} type="button" className={styles.menuItem} onClick={() => run({ kind, projectId })}>
                  {projectId}
                </button>
              ))}
            </div>
          ) : null}
        </div>
      ))}
      {opened === null ? null : (
        <WrapUpDialog
          title={wrapUpNames[opened.kind]}
          projectName={projectIds.length > 1 ? opened.projectId : null}
          pending={mutation.isPending}
          error={mutation.error}
          onRetry={() => run(opened)}
          onClose={close}
        >
          {opened.kind === 'daily' && daily.data !== undefined ? <DailySummaryResult summary={daily.data} /> : null}
          {opened.kind === 'direction' && direction.data !== undefined ? <DirectionCheckResult check={direction.data} /> : null}
        </WrapUpDialog>
      )}
    </>
  )
}
