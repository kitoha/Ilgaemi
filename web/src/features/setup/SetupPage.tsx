import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { Link, Navigate } from 'react-router'
import { isApiError } from '../../api/client'
import { queryOptions, useSetup, type DirectionTask, type SetupReport } from '../../api/queries'
import { CopyButton } from './CopyButton'
import { DirectionStep } from './DirectionStep'
import { chosenBundleLabels, HooksStep } from './HooksStep'
import { ProjectSteps } from './ProjectSteps'
import { SetupFrame } from './SetupFrame'
import { StepCard } from './StepCard'
import { StepError } from './StepError'
import { isSetupComplete, startCommand, type StepId, type StepStatus } from './steps'
import { useProjectDraft } from './useProjectDraft'
import styles from './SetupPage.module.css'

function isWaitingForAnswers(task: DirectionTask): boolean {
  return task.state === '할 일' && !task.answered
}

function Finished({ taskId, command }: { taskId: string | null; command: string | null }) {
  return (
    <div className={styles.finished}>
      <p role="status">{taskId === null ? '준비됐어요.' : `준비됐어요. 첫 업무 ${taskId}을 개미에게 맡겨 보세요.`}</p>
      {command === null ? null : (
        <>
          <p className={styles.hint}>터미널에 붙여넣으면 개미가 출근해요.</p>
          <div className={styles.command}>
            <code>{command}</code>
            <CopyButton text={command} label="출근 명령 복사" primary />
          </div>
        </>
      )}
      <div className={styles.actions}>
        <Link to="/" className={command === null ? styles.primary : styles.button}>
          홈으로
        </Link>
      </div>
    </div>
  )
}

function SetupWizard({ report }: { report: SetupReport }) {
  const [registeredName, setRegisteredName] = useState<string | null>(null)
  const [editing, setEditing] = useState<StepId | null>(null)
  const project = report.projects.find((candidate) => candidate.name === registeredName) ?? report.projects[0] ?? null
  const flow = useProjectDraft(project, setRegisteredName)
  const hooksDone = report.hooks.installed
  const direction = useQuery({ ...queryOptions.directionTask(project?.name ?? ''), enabled: project !== null, retry: false })

  const noDirectionTask = isApiError(direction.error) && direction.error.status === 404
  const waitingForAnswers = direction.data !== undefined && isWaitingForAnswers(direction.data)
  const currentStep: StepId | null = flow.currentStep ?? (!hooksDone ? 'hooks' : waitingForAnswers ? 'direction' : null)
  const expandedStep = editing ?? currentStep
  const hooksStatus: StepStatus = hooksDone ? 'done' : currentStep === 'hooks' ? 'current' : 'waiting'
  const directionStatus: StepStatus =
    currentStep === 'direction' ? 'current' : hooksDone && direction.data !== undefined ? 'done' : 'waiting'
  const finished = project !== null && hooksDone && editing === null && (noDirectionTask || (direction.data !== undefined && !waitingForAnswers))

  return (
    <>
      <ol className={styles.steps}>
        <ProjectSteps project={project} flow={flow} editing={editing} onEdit={setEditing} />
        <StepCard
          id="hooks"
          status={hooksStatus}
          expanded={expandedStep === 'hooks'}
          summary={hooksDone ? <p>{chosenBundleLabels(report.hooks)}</p> : undefined}
          onChange={hooksDone ? () => setEditing('hooks') : undefined}
          onCancel={editing === 'hooks' ? () => setEditing(null) : undefined}
        >
          <HooksStep hooks={report.hooks} onInstalled={() => setEditing(null)} />
        </StepCard>
        {noDirectionTask ? null : (
          <StepCard
            id="direction"
            status={directionStatus}
            expanded={expandedStep === 'direction'}
            summary={directionStatus === 'done' && direction.data?.answered ? <p>답을 첫 업무에 적었어요.</p> : undefined}
          >
            {project === null ? null : <DirectionStep projectId={project.name} />}
          </StepCard>
        )}
      </ol>
      {hooksDone && direction.isError && !noDirectionTask ? <StepError error={direction.error} /> : null}
      {finished ? (
        <Finished
          taskId={direction.data?.taskId ?? null}
          command={direction.data?.state === '할 일' ? startCommand(direction.data.taskId, project.name, report.projects.length) : null}
        />
      ) : null}
    </>
  )
}

export function SetupPage() {
  const setup = useSetup()

  return (
    <SetupFrame title="일개미를 시작해요" subtitle="고르기만 하면 돼요. 나중에 설정에서 바꿀 수 있어요." setup={setup}>
      {(report) => <FirstRun report={report} />}
    </SetupFrame>
  )
}

function FirstRun({ report }: { report: SetupReport }) {
  const [completeOnEntry] = useState(() => isSetupComplete(report))
  return completeOnEntry ? <Navigate to="/" replace /> : <SetupWizard report={report} />
}
