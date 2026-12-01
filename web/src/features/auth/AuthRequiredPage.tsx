import { CopyButton } from '../setup/CopyButton'
import styles from './AuthRequiredPage.module.css'

export const openCommand = 'ilgaemi open'

function LockIcon() {
  return (
    <svg width="28" height="28" viewBox="0 0 28 28" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      <rect x="6" y="12.5" width="16" height="11" rx="2.5" />
      <path d="M9.5 12.5V9.5a4.5 4.5 0 0 1 9 0v3" />
    </svg>
  )
}

export function AuthRequiredPage() {
  return (
    <main className={styles.page}>
      <section className={styles.card} aria-labelledby="auth-title">
        <span className={styles.icon}>
          <LockIcon />
        </span>
        <h1 id="auth-title" className={styles.title}>
          다시 열어 주세요
        </h1>
        <p className={styles.text}>보안을 위해 이 화면은 터미널에서 열어야 해요. 아래 명령을 실행하면 브라우저가 다시 열려요.</p>
        <div className={styles.command}>
          <code>{openCommand}</code>
          <CopyButton text={openCommand} label="복사" />
        </div>
      </section>
    </main>
  )
}
