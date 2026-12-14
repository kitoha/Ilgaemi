import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useState, type FormEvent } from 'react'
import { installHooks, previewHooks, queryKeys, type SetupReport } from '../../api/queries'
import { StepError } from './StepError'
import { bundleTexts } from './steps'
import styles from './SetupPage.module.css'

export function chosenBundleLabels(hooks: SetupReport['hooks']): string {
  return hooks.bundles
    .filter((bundle) => bundle.chosen)
    .map((bundle) => bundleTexts[bundle.id]?.label ?? bundle.id)
    .join(' · ')
}

export function HooksStep({ hooks, onInstalled }: { hooks: SetupReport['hooks']; onInstalled: () => void }) {
  const queryClient = useQueryClient()
  const [chosen, setChosen] = useState(() => hooks.bundles.filter((bundle) => bundle.chosen || bundle.required).map((bundle) => bundle.id))
  const [previewing, setPreviewing] = useState(false)
  const selected = hooks.bundles.map((bundle) => bundle.id).filter((id) => chosen.includes(id))
  const preview = useQuery({
    queryKey: ['hooks-preview', ...selected],
    queryFn: () => previewHooks(selected),
    enabled: previewing,
  })
  const install = useMutation({
    mutationFn: () => installHooks(selected),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: queryKeys.setup() })
      onInstalled()
    },
  })

  function submit(event: FormEvent) {
    event.preventDefault()
    install.mutate()
  }

  return (
    <form onSubmit={submit}>
      <p className={styles.text}>
        일개미 훅을 따로 둔 파일에 써요. ilgaemi start로 띄운 세션에만 넘기고, 그냥 claude로 띄운 세션에는 훅이 돌지 않아요.
      </p>
      {hooks.error === null ? null : (
        <p className={styles.error} role="alert">
          설정을 확인하지 못했어요: {hooks.error}
        </p>
      )}
      <ul className={styles.bundles}>
        {hooks.bundles.map((bundle) => (
          <li key={bundle.id}>
            <label className={styles.check}>
              <input
                type="checkbox"
                checked={chosen.includes(bundle.id)}
                disabled={bundle.required}
                aria-describedby={`bundle-${bundle.id}`}
                onChange={(event) =>
                  setChosen((current) => (event.target.checked ? [...current, bundle.id] : current.filter((id) => id !== bundle.id)))
                }
              />
              {bundleTexts[bundle.id]?.label ?? bundle.id}
              {bundle.required ? <span className={styles.required}>(필수, 끌 수 없음)</span> : null}
            </label>
            <p id={`bundle-${bundle.id}`} className={styles.effect}>
              {bundleTexts[bundle.id]?.effect}
            </p>
          </li>
        ))}
      </ul>
      <button type="button" className={styles.disclosure} aria-expanded={previewing} onClick={() => setPreviewing((open) => !open)}>
        <span aria-hidden="true">{previewing ? '▾' : '▸'}</span> {hooks.settingsPath}에 더할 내용 보기
      </button>
      {!previewing ? null : preview.isPending ? (
        <p className={styles.text} role="status">
          불러오는 중이에요.
        </p>
      ) : preview.isError ? (
        <StepError error={preview.error} />
      ) : (
        <pre className={styles.code} tabIndex={0} aria-label="더할 내용">
          {preview.data.addition}
        </pre>
      )}
      <p className={styles.hint}>원래 파일은 백업해요.</p>
      <StepError error={install.error} />
      <div className={styles.actions}>
        <button type="submit" className={styles.primary} disabled={install.isPending}>
          {install.isError ? '다시 설치' : '설치'}
        </button>
      </div>
    </form>
  )
}
