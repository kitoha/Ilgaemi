import { setupErrorMessage } from './steps'
import styles from './SetupPage.module.css'

export function StepError({ error }: { error: unknown }) {
  if (error === null || error === undefined) {
    return null
  }
  return (
    <p className={styles.error} role="alert">
      {setupErrorMessage(error)}
    </p>
  )
}
