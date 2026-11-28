import styles from './pages.module.css'

export function HomePage() {
  return (
    <section>
      <h1 className={styles.title}>오늘 볼 것</h1>
      <p className={styles.empty}>지금 볼 것이 없어요.</p>
    </section>
  )
}

export function SessionsPage() {
  return (
    <section>
      <h1 className={styles.title}>세션</h1>
      <p className={styles.empty}>
        연결된 세션이 없어요. <code>ilgaemi start &lt;업무ID&gt;</code>로 시작해 보세요.
      </p>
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
