import { useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { queryKeys, registerProject, updateProject, type ProjectFolder, type ProjectRequest, type SetupProject } from '../../api/queries'
import type { VerifyArgv } from './ChecksStep'
import { vaultPath, type VaultChoice } from './paths'
import type { StepId } from './steps'

interface Draft {
  folder: ProjectFolder | null
  choice: VaultChoice
  exclude: boolean
  vaultChosen: boolean
}

const emptyDraft: Draft = { folder: null, choice: { mode: 'outside', other: '' }, exclude: true, vaultChosen: false }

export function useProjectDraft(project: SetupProject | null, onRegistered: (name: string) => void) {
  const queryClient = useQueryClient()
  const [draft, setDraft] = useState<Draft>(emptyDraft)

  async function refresh() {
    await Promise.all(
      [queryKeys.setup(), queryKeys.projects(), queryKeys.projectCandidates()].map((queryKey) => queryClient.invalidateQueries({ queryKey })),
    )
  }

  async function change(saved: SetupProject, changes: Partial<ProjectRequest>) {
    await updateProject(saved.name, { root: saved.root, vault: saved.vault, excludeFromGit: false, ...changes })
    await refresh()
  }

  const currentStep: StepId | null = project !== null ? null : draft.folder === null ? 'project' : !draft.vaultChosen ? 'vault' : 'checks'

  return {
    draft,
    currentStep,

    async chooseFolder(folder: ProjectFolder) {
      if (project !== null) {
        if (folder.path !== project.root) {
          await change(project, { root: folder.path })
        }
        return
      }
      setDraft((current) => ({ ...current, folder, vaultChosen: current.vaultChosen && current.folder?.path === folder.path }))
    },

    async chooseVault(choice: VaultChoice, exclude: boolean) {
      if (project !== null) {
        await change(project, {
          vault: vaultPath(choice, project.root, project.name),
          excludeFromGit: choice.mode === 'inside' && exclude,
        })
        return
      }
      setDraft((current) => ({ ...current, choice, exclude, vaultChosen: true }))
    },

    async chooseChecks(verify: VerifyArgv) {
      if (project !== null) {
        await change(project, { verify })
        return
      }
      const { folder, choice, exclude } = draft
      if (folder === null) {
        return
      }
      const registered = await registerProject({
        name: folder.suggestedName,
        root: folder.path,
        vault: vaultPath(choice, folder.path, folder.suggestedName),
        verify,
        excludeFromGit: choice.mode === 'inside' && exclude,
      })
      await refresh()
      onRegistered(registered.name)
    },
  }
}

export type ProjectDraft = ReturnType<typeof useProjectDraft>
