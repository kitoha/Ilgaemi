import { useMutation } from '@tanstack/react-query'
import { useState, type FormEvent } from 'react'
import { isApiError } from '../../api/client'
import { findProjectFolder, useProjectCandidates, type GitProblem, type ProjectFolder } from '../../api/queries'
import { GitDialog } from './GitDialog'
import { StepError } from './StepError'
import styles from './SetupPage.module.css'

interface ProjectStepProps {
  projectName: string | null
  chosenPath: string | null
  submitLabel: string
  onChosen: (folder: ProjectFolder) => Promise<void>
}

async function readFolder(path: string): Promise<ProjectFolder> {
  try {
    return await findProjectFolder(path)
  } catch (error) {
    if (isApiError(error) && error.status === 400) {
      throw new Error('그 폴더를 찾지 못했어요.')
    }
    throw error
  }
}

export function ProjectStep({ projectName, chosenPath, submitLabel, onChosen }: ProjectStepProps) {
  const candidates = useProjectCandidates()
  const [picked, setPicked] = useState(chosenPath ?? '')
  const [typed, setTyped] = useState('')
  const [gitProblem, setGitProblem] = useState<GitProblem | null>(null)
  const path = typed.trim() === '' ? picked : typed.trim()

  const choose = useMutation({
    mutationFn: async (target: string) => {
      const folder = await readFolder(target)
      if (folder.registeredAs && folder.registeredAs !== projectName) {
        throw new Error(`이미 ${folder.registeredAs}(으)로 등록한 폴더예요.`)
      }
      if (folder.gitProblem) {
        setGitProblem(folder.gitProblem)
        return
      }
      setGitProblem(null)
      await onChosen(folder)
    },
  })

  function submit(event: FormEvent) {
    event.preventDefault()
    if (path !== '') {
      choose.mutate(path)
    }
  }

  const listed = (candidates.data ?? []).filter((candidate) => !candidate.registeredAs || candidate.registeredAs === projectName)

  return (
    <form onSubmit={submit}>
      {candidates.isPending ? (
        <p className={styles.text} role="status">
          불러오는 중이에요.
        </p>
      ) : listed.length === 0 ? (
        <p className={styles.text}>최근에 연 폴더를 찾지 못했어요. 경로를 붙여넣어 주세요.</p>
      ) : (
        <fieldset className={styles.choices}>
          <legend className={styles.label}>최근에 Claude Code로 연 폴더</legend>
          {listed.map((candidate) => (
            <label key={candidate.path} className={styles.choice}>
              <input
                type="radio"
                name="project-folder"
                checked={typed.trim() === '' && picked === candidate.path}
                onChange={() => {
                  setPicked(candidate.path)
                  setTyped('')
                }}
              />
              <span className={styles.choiceName}>{candidate.suggestedName}</span>
              <span className={styles.choicePath}>{candidate.path}</span>
            </label>
          ))}
        </fieldset>
      )}
      <label className={styles.field}>
        <span className={styles.label}>또는 경로 붙여넣기</span>
        <input className={styles.input} value={typed} placeholder="~/Projects/my-app" spellCheck={false} onChange={(event) => setTyped(event.target.value)} />
      </label>
      <StepError error={choose.error} />
      <div className={styles.actions}>
        <button type="submit" className={styles.primary} disabled={path === '' || choose.isPending}>
          {submitLabel}
        </button>
      </div>
      {gitProblem === null ? null : (
        <GitDialog problem={gitProblem} checking={choose.isPending} onRecheck={() => choose.mutate(path)} onClose={() => setGitProblem(null)} />
      )}
    </form>
  )
}
