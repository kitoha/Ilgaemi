import { Link, Navigate, useParams } from 'react-router'
import { useSetup } from './api/queries'
import { isSetupComplete, readSetup } from './features/setup/steps'
import styles from './pages.module.css'

export function HomePage() {
  const report = readSetup(useSetup().data)
  if (report !== null && !isSetupComplete(report)) {
    return <Navigate to="/setup" replace />
  }
  return (
    <section>
      <h1 className={styles.title}>오늘 볼 것</h1>
      <p className={styles.empty}>지금 볼 것이 없어요.</p>
    </section>
  )
}

export function AuthRequiredPage() {
  return (
    <section>
      <h1 className={styles.title}>인증이 필요해요</h1>
      <p className={styles.empty}>
        <code>ilgaemi open</code>으로 다시 열어 주세요.
      </p>
    </section>
  )
}

export function TaskDetailPlaceholderPage() {
  const { taskId } = useParams()
  return (
    <section>
      <h1 className={styles.title}>{taskId}</h1>
      <p className={styles.empty}>업무 상세는 준비 중이에요.</p>
    </section>
  )
}

export function NotFoundPage() {
  return (
    <section>
      <h1 className={styles.title}>찾을 수 없어요</h1>
      <p className={styles.empty}>
        이 주소에는 보여 줄 화면이 없어요. <Link to="/">오늘 볼 것</Link>으로 돌아가 주세요.
      </p>
    </section>
  )
}
