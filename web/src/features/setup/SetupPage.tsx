import type { ReactNode } from 'react'
import { Navigate } from 'react-router'
import type { SetupReport } from '../../api/queries'
import { useSetup } from '../../api/queries'
import { CopyButton } from './CopyButton'
import { buildSteps, configExample, daemonAddress, installHooksCommand, isSetupComplete, readSetup, type SetupStep } from './steps'
import styles from './SetupPage.module.css'

function Marker({ step }: { step: SetupStep }) {
  if (step.status === 'done') {
    return (
      <span className={styles.marker} data-status="done" aria-hidden="true">
        <svg width="14" height="14" viewBox="0 0 14 14" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round">
          <path d="M3 7.4 5.8 10 11 4.4" />
        </svg>
      </span>
    )
  }
  return (
    <span className={styles.marker} data-status={step.status} aria-hidden="true">
      {step.number}
    </span>
  )
}

function StepCard({ step, action, children }: { step: SetupStep; action?: ReactNode; children: ReactNode }) {
  return (
    <li className={styles.step} data-status={step.status} aria-current={step.status === 'current' ? 'step' : undefined}>
      <Marker step={step} />
      <div className={styles.stepBody}>
        <div className={styles.stepHead}>
          <h2 className={styles.stepTitle}>{step.title}</h2>
          {step.status === 'done' ? <span className={styles.badgeDone}>완료</span> : null}
          {step.status === 'current' ? <span className={styles.badgeCurrent}>지금 할 일</span> : null}
          {action === undefined ? null : <span className={styles.stepAction}>{action}</span>}
        </div>
        {children}
      </div>
    </li>
  )
}

function ProjectStep({ step, report }: { step: SetupStep; report: SetupReport }) {
  if (step.status === 'done') {
    const [first] = report.projects
    const rest = report.projects.length - 1
    return (
      <StepCard step={step}>
        <p className={styles.text}>
          <code>{first?.name}</code>
          {rest > 0 ? ` 외 ${rest}개` : ''}를 등록했어요.
        </p>
      </StepCard>
    )
  }
  return (
    <StepCard step={step} action={step.status === 'current' ? <CopyButton text={report.config.path} label="경로 복사" /> : null}>
      <p className={styles.text}>
        <code>{report.config.path}</code>에 프로젝트를 적어 주세요. 아직 등록된 프로젝트가 없어요.
      </p>
      {report.config.error === null ? null : (
        <p className={styles.error} role="alert">
          설정 파일을 읽지 못했어요: {report.config.error}
        </p>
      )}
      <pre className={styles.code}>{configExample}</pre>
    </StepCard>
  )
}

function HooksStep({ step, report }: { step: SetupStep; report: SetupReport }) {
  if (step.status === 'done') {
    return (
      <StepCard step={step}>
        <p className={styles.text}>Claude Code에 일개미 훅이 설치돼 있어요.</p>
      </StepCard>
    )
  }
  return (
    <StepCard step={step}>
      <p className={styles.text}>Claude Code에 일개미 훅을 추가해요. 기존 훅은 그대로 두고, 원래 파일은 백업해요.</p>
      {report.hooks.error === null ? null : (
        <p className={styles.error} role="alert">
          설정을 확인하지 못했어요: {report.hooks.error}
        </p>
      )}
      <div className={styles.command}>
        <code>{installHooksCommand}</code>
        <CopyButton text={installHooksCommand} label="복사" />
      </div>
    </StepCard>
  )
}

export function SetupPage() {
  const { data, isPending, isError } = useSetup()
  const report = readSetup(data)

  if (report !== null && isSetupComplete(report)) {
    return <Navigate to="/" replace />
  }
  if (report === null) {
    return (
      <section className={styles.page}>
        <p className={styles.status} role={isError ? 'alert' : 'status'}>
          {isPending ? '설정을 불러오고 있어요.' : '설정을 불러오지 못했어요. 데몬이 켜져 있는지 확인해 주세요.'}
        </p>
      </section>
    )
  }

  const [daemon, project, hooks] = buildSteps(report)
  return (
    <section className={styles.page} aria-labelledby="setup-title">
      <div className={styles.card}>
        <h1 id="setup-title" className={styles.title}>
          일개미를 시작해요
        </h1>
        <p className={styles.subtitle}>세 단계를 마치면 개미들의 작업이 여기 보여요.</p>
        <ol className={styles.steps}>
          {daemon === undefined ? null : (
            <StepCard step={daemon}>
              <p className={styles.text}>
                <code>{daemonAddress(report)}</code>에서 실행 중이에요.
              </p>
            </StepCard>
          )}
          {project === undefined ? null : <ProjectStep step={project} report={report} />}
          {hooks === undefined ? null : <HooksStep step={hooks} report={report} />}
        </ol>
        <p className={styles.footnote}>설정 파일을 저장하면 자동으로 다시 읽어요.</p>
      </div>
    </section>
  )
}
