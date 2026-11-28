import { NavLink, Outlet } from 'react-router'
import { StreamProvider, useStreamState } from './api/StreamProvider'
import type { StreamStatus } from './api/stream'
import styles from './App.module.css'

const navigation = [
  { to: '/', label: '홈' },
  { to: '/sessions', label: '세션' },
]

const statusLabels: Record<StreamStatus, string> = {
  idle: '연결 안 됨',
  connecting: '연결 중',
  open: '연결됨',
  reconnecting: '다시 연결 중',
  paused: '일시 중지',
  unauthorized: '인증 필요',
}

function ConnectionStatus() {
  const { status, updateAvailable } = useStreamState()
  return (
    <>
      <div className={styles.connection} data-status={status}>
        <span className={styles.dot} aria-hidden="true" />
        {statusLabels[status]}
      </div>
      <div role="status" aria-live="polite">
        {updateAvailable ? (
          <p className={styles.update}>
            일개미가 업데이트됐어요. 새로고침해 주세요.{' '}
            <button type="button" className={styles.reload} onClick={() => window.location.reload()}>
              새로고침
            </button>
          </p>
        ) : null}
      </div>
    </>
  )
}

export function App() {
  return (
    <StreamProvider>
      <Shell />
    </StreamProvider>
  )
}

function Shell() {
  return (
    <div className={styles.shell}>
      <aside className={styles.sidebar}>
        <div className={styles.brand}>일개미</div>
        <nav aria-label="주요 메뉴" className={styles.nav}>
          {navigation.map((item) => (
            <NavLink
              key={item.to}
              to={item.to}
              end
              className={({ isActive }) => (isActive ? `${styles.link} ${styles.active}` : styles.link)}
            >
              {item.label}
            </NavLink>
          ))}
        </nav>
        <ConnectionStatus />
      </aside>
      <main className={styles.main}>
        <div className={styles.content}>
          <Outlet />
        </div>
      </main>
    </div>
  )
}
