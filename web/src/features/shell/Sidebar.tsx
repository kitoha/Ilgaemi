import type { ReactNode } from 'react'
import { Link, useLocation } from 'react-router'
import type { StreamStatus } from '../../api/stream'
import { HistoryIcon, OfficeIcon, SessionsIcon, SettingsIcon, TasksIcon, TodayIcon } from './icons'
import styles from './Sidebar.module.css'

export type MenuId = 'today' | 'sessions' | 'tasks' | 'history' | 'office' | 'settings'

export const connectionLabels: Record<StreamStatus, string> = {
  idle: '연결 대기 중',
  connecting: '연결 대기 중',
  paused: '연결 대기 중',
  open: '연결됨',
  reconnecting: '다시 연결 중',
  unauthorized: '인증 필요',
}

interface MenuItem {
  id: MenuId
  label: string
  icon: ReactNode
  to: string | null
  active: boolean
}

interface SidebarProps {
  projectId: string | null
  counts: Partial<Record<MenuId, number>>
  connection: StreamStatus
  directorName?: string
}

function projectPath(projectId: string | null, section: 'board' | 'history'): string | null {
  return projectId === null ? null : `/projects/${encodeURIComponent(projectId)}/${section}`
}

export function Sidebar({ projectId, counts, connection, directorName }: SidebarProps) {
  const { pathname } = useLocation()
  const items: MenuItem[] = [
    { id: 'today', label: '오늘 볼 것', icon: <TodayIcon />, to: '/', active: pathname === '/' },
    { id: 'sessions', label: '세션', icon: <SessionsIcon />, to: '/sessions', active: pathname.startsWith('/sessions') },
    {
      id: 'tasks',
      label: '업무',
      icon: <TasksIcon />,
      to: projectPath(projectId, 'board'),
      active: /^\/projects\/[^/]+\/(board|tasks)(\/|$)/.test(pathname),
    },
    {
      id: 'history',
      label: '기록',
      icon: <HistoryIcon />,
      to: projectPath(projectId, 'history'),
      active: /^\/projects\/[^/]+\/history(\/|$)/.test(pathname),
    },
    { id: 'office', label: '오피스', icon: <OfficeIcon />, to: '/office', active: pathname.startsWith('/office') },
    { id: 'settings', label: '설정', icon: <SettingsIcon />, to: '/settings', active: pathname.startsWith('/settings') },
  ]

  return (
    <aside className={styles.sidebar}>
      <div className={styles.brand}>
        <span className={styles.logo} aria-hidden="true" />
        <span>
          <span className={styles.brandName}>일개미</span>
          <span className={styles.brandSub}>ilgaemi</span>
        </span>
      </div>
      <nav aria-label="주요 메뉴" className={styles.nav}>
        {items.map((item) => {
          const count = counts[item.id]
          const content = (
            <>
              <span className={styles.icon}>{item.icon}</span>
              <span className={styles.label}>{item.label}</span>
              {count === undefined ? null : <span className={styles.count}>{count}</span>}
            </>
          )
          return item.to === null ? (
            <span key={item.id} className={`${styles.link} ${styles.disabled}`} aria-disabled="true">
              {content}
            </span>
          ) : (
            <Link
              key={item.id}
              to={item.to}
              className={item.active ? `${styles.link} ${styles.active}` : styles.link}
              aria-current={item.active ? 'page' : undefined}
            >
              {content}
            </Link>
          )
        })}
      </nav>
      <div className={styles.footer}>
        <div className={styles.connection} data-status={connection} role="status">
          <span className={styles.dot} aria-hidden="true" />
          {connectionLabels[connection]}
        </div>
        {directorName === undefined ? null : (
          <div className={styles.director}>
            <span className={styles.avatar} aria-hidden="true">
              {directorName.slice(0, 1).toUpperCase()}
            </span>
            <span>
              <span className={styles.directorName}>{directorName}</span>
              <span className={styles.directorRole}>디렉터</span>
            </span>
          </div>
        )}
      </div>
    </aside>
  )
}
