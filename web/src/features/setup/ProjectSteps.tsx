import { useQuery } from '@tanstack/react-query'
import { queryOptions, type SetupProject } from '../../api/queries'
import { ChecksStep, type VerifyArgv } from './ChecksStep'
import { formatCommand } from './commands'
import { vaultChoiceOf, vaultPath } from './paths'
import { ProjectStep } from './ProjectStep'
import { StepCard } from './StepCard'
import type { StepId, StepStatus } from './steps'
import type { ProjectDraft } from './useProjectDraft'
import { VaultStep } from './VaultStep'
import styles from './SetupPage.module.css'

interface ProjectStepsProps {
  project: SetupProject | null
  flow: ProjectDraft
  editing: StepId | null
  onEdit: (step: StepId | null) => void
}

const order: StepId[] = ['project', 'vault', 'checks']

function checksSummary(verify: VerifyArgv) {
  if (verify.fast.length === 0 && verify.full.length === 0) {
    return <p>검사 없이 올라와요.</p>
  }
  return (
    <>
      {verify.fast.length === 0 ? null : (
        <p>
          빠른 검사 <code>{formatCommand(verify.fast)}</code>
        </p>
      )}
      {verify.full.length === 0 ? null : (
        <p>
          전체 검사 <code>{formatCommand(verify.full)}</code>
        </p>
      )}
    </>
  )
}

export function ProjectSteps({ project, flow, editing, onEdit }: ProjectStepsProps) {
  const { draft, currentStep } = flow
  const expandedStep = editing ?? currentStep
  const root = project?.root ?? draft.folder?.path ?? null
  const name = project?.name ?? draft.folder?.suggestedName ?? null
  const savedFolder = useQuery({
    ...queryOptions.projectFolder(project?.root ?? ''),
    enabled: project !== null && expandedStep === 'checks',
  })

  function cardProps(id: StepId) {
    const done = project !== null || (currentStep !== null && order.indexOf(id) < order.indexOf(currentStep))
    const status: StepStatus = done ? 'done' : id === currentStep ? 'current' : 'waiting'
    return {
      id,
      status,
      expanded: expandedStep === id,
      onChange: done ? () => onEdit(id) : undefined,
      onCancel: editing === id ? () => onEdit(null) : undefined,
    }
  }

  function closing<T extends unknown[]>(choose: (...args: T) => Promise<void>) {
    return async (...args: T) => {
      await choose(...args)
      onEdit(null)
    }
  }

  const saveLabel = project === null ? null : '저장'

  return (
    <>
      <StepCard
        {...cardProps('project')}
        summary={
          root === null ? undefined : (
            <p>
              <strong>{name}</strong> <code>{root}</code>
            </p>
          )
        }
      >
        <ProjectStep
          projectName={project?.name ?? null}
          chosenPath={root}
          submitLabel={saveLabel ?? '다음'}
          onChosen={closing(flow.chooseFolder)}
        />
      </StepCard>
      <StepCard
        {...cardProps('vault')}
        summary={
          project !== null ? (
            <p>
              <code>{project.vault}</code>
            </p>
          ) : draft.vaultChosen && root !== null && name !== null ? (
            <p>
              <code>{vaultPath(draft.choice, root, name)}</code>
            </p>
          ) : undefined
        }
      >
        {root === null || name === null ? null : (
          <VaultStep
            key={root}
            root={root}
            name={name}
            initial={project === null ? draft.choice : vaultChoiceOf(project.vault, project.root, project.name)}
            initialExclude={draft.exclude}
            submitLabel={saveLabel ?? '다음'}
            saved={project !== null}
            onChosen={closing(flow.chooseVault)}
          />
        )}
      </StepCard>
      <StepCard {...cardProps('checks')} summary={project === null ? undefined : checksSummary(project.verify)}>
        {project !== null && savedFolder.isPending ? (
          <p className={styles.text} role="status">
            불러오는 중이에요.
          </p>
        ) : (
          <ChecksStep
            key={root}
            candidates={(project === null ? draft.folder?.checks : savedFolder.data?.checks) ?? []}
            current={project?.verify ?? null}
            submitLabel={saveLabel ?? '이대로 쓰기'}
            onChosen={closing(flow.chooseChecks)}
          />
        )}
      </StepCard>
    </>
  )
}
