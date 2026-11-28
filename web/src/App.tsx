import { NavLink, Outlet } from 'react-router'
import styles from './App.module.css'

const navigation = [
  { to: '/', label: '홈' },
  { to: '/sessions', label: '세션' },
]

export function App() {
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
      </aside>
      <main className={styles.main}>
        <div className={styles.content}>
          <Outlet />
        </div>
      </main>
    </div>
  )
}
