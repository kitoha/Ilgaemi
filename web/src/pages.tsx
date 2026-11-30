import styles from './pages.module.css'

export function HomePage() {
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
