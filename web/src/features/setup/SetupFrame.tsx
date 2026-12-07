import type { ReactNode } from 'react'
import type { UseQueryResult } from '@tanstack/react-query'
import type { SetupReport } from '../../api/queries'
import { ErrorState } from '../../ui/ErrorState'
import { readSetup, setupErrorMessage } from './steps'
import styles from './SetupPage.module.css'

interface SetupFrameProps {
  title: string
  subtitle: string
  setup: UseQueryResult<SetupReport>
  children: (report: SetupReport) => ReactNode
}

export function SetupFrame({ title, subtitle, setup, children }: SetupFrameProps) {
  const report = readSetup(setup.data)

  if (report === null) {
    return (
      <section className={styles.page}>
        {setup.isPending ? (
          <p className={styles.status} role="status">
            불러오는 중이에요.
          </p>
        ) : (
          <ErrorState title="설정을 불러오지 못했어요" message={setupErrorMessage(setup.error)} onRetry={() => void setup.refetch()} />
        )}
      </section>
    )
  }
  return (
    <section className={styles.page} aria-labelledby="setup-title">
      <div className={styles.card}>
        <h1 id="setup-title" className={styles.title}>
          {title}
        </h1>
        <p className={styles.subtitle}>{subtitle}</p>
        {report.config.error === null ? null : (
          <p className={styles.error} role="alert">
            설정 파일을 읽지 못했어요: {report.config.error}
          </p>
        )}
        {children(report)}
      </div>
    </section>
  )
}
