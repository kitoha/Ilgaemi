import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { queryOptions, useSetup, type SetupReport } from '../../api/queries'
import { DirectionStep } from './DirectionStep'
import { chosenBundleLabels, HooksStep } from './HooksStep'
import { ProjectSteps } from './ProjectSteps'
import { SetupFrame } from './SetupFrame'
import { StepCard } from './StepCard'
import type { StepId, StepStatus } from './steps'
import { useProjectDraft } from './useProjectDraft'
import styles from './SetupPage.module.css'

interface ProjectSettingsProps {
  report: SetupReport
  projectName: string | null
  onRegistered: (name: string) => void
}

function ProjectSettings({ report, projectName, onRegistered }: ProjectSettingsProps) {
  const [editing, setEditing] = useState<StepId | null>(null)
  const project = report.projects.find((candidate) => candidate.name === projectName) ?? null
  const flow = useProjectDraft(project, onRegistered)
  const expandedStep = editing ?? flow.currentStep
  const installed = report.hooks.installed
  const hooksStatus: StepStatus = installed ? 'done' : 'waiting'

  return (
    <ol className={styles.steps}>
      <ProjectSteps project={project} flow={flow} editing={editing} onEdit={setEditing} />
      <StepCard
        id="hooks"
        status={hooksStatus}
        expanded={expandedStep === 'hooks'}
        summary={<p>{installed ? chosenBundleLabels(report.hooks) : '아직 설치하지 않았거나 빠진 훅이 있어요.'}</p>}
        onChange={() => setEditing('hooks')}
        onCancel={editing === 'hooks' ? () => setEditing(null) : undefined}
      >
        <HooksStep hooks={report.hooks} onInstalled={() => setEditing(null)} />
      </StepCard>
    </ol>
  )
}

function AddedDirection({ projectId }: { projectId: string }) {
  const direction = useQuery({ ...queryOptions.directionTask(projectId), retry: false })

  if (direction.data === undefined || direction.data.state !== '할 일') {
    return null
  }
  return (
    <ol className={styles.steps}>
      <StepCard
        id="direction"
        status={direction.data.answered ? 'done' : 'current'}
        expanded={!direction.data.answered}
        summary={<p>답을 첫 업무에 적었어요.</p>}
      >
        <DirectionStep projectId={projectId} />
      </StepCard>
    </ol>
  )
}

function Settings({ report }: { report: SetupReport }) {
  const [selected, setSelected] = useState<string | null>(null)
  const [adding, setAdding] = useState(false)
  const [addedName, setAddedName] = useState<string | null>(null)
  const names = report.projects.map((project) => project.name)
  const current = selected !== null && names.includes(selected) ? selected : (names[0] ?? null)
  const showingAdd = adding || current === null

  return (
    <>
      <div className={styles.toolbar}>
        {!adding && names.length > 1 ? (
          <label className={styles.selector}>
            <span className={styles.label}>프로젝트</span>
            <select
              className={styles.input}
              value={current ?? ''}
              onChange={(event) => {
                setSelected(event.target.value)
                setAddedName(null)
              }}
            >
              {names.map((name) => (
                <option key={name} value={name}>
                  {name}
                </option>
              ))}
            </select>
          </label>
        ) : null}
        {names.length === 0 ? null : (
          <button type="button" className={`${styles.button} ${styles.stepAction}`} onClick={() => setAdding((value) => !value)}>
            {adding ? '더하기 그만두기' : '프로젝트 더하기'}
          </button>
        )}
      </div>
      <ProjectSettings
        key={showingAdd ? 'add' : current}
        report={report}
        projectName={showingAdd ? null : current}
        onRegistered={(name) => {
          setAdding(false)
          setSelected(name)
          setAddedName(name)
        }}
      />
      {addedName === null || showingAdd ? null : <AddedDirection key={addedName} projectId={addedName} />}
    </>
  )
}

export function SettingsPage() {
  const setup = useSetup()

  return (
    <SetupFrame title="설정" subtitle="바꿀 항목의 바꾸기를 눌러 주세요." setup={setup}>
      {(report) => <Settings report={report} />}
    </SetupFrame>
  )
}
