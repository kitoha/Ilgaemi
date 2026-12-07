import { createBrowserRouter } from 'react-router'
import { App } from './App'
import { SessionsPage } from './features/sessions/SessionsPage'
import { BoardPage } from './features/board/BoardPage'
import { HistoryPage } from './features/history/HistoryPage'
import { HomePage } from './features/home/HomePage'
import { SettingsPage } from './features/setup/SettingsPage'
import { SetupPage } from './features/setup/SetupPage'
import { TaskDetailPage } from './features/task/TaskDetailPage'
import { TaskRedirectPage } from './features/task/TaskRedirectPage'
import { AuthRequiredPage } from './features/auth/AuthRequiredPage'
import { NotFoundPage } from './pages'

export const appRoutes = [
  { path: '/auth-required', element: <AuthRequiredPage /> },
  {
    path: '/',
    element: <App />,
    children: [
      { index: true, element: <HomePage /> },
      { path: 'setup', element: <SetupPage /> },
      { path: 'settings', element: <SettingsPage /> },
      { path: 'office', lazy: async () => ({ Component: (await import('./features/office/OfficePage')).OfficePage }) },
      { path: 'sessions', element: <SessionsPage /> },
      { path: 'projects/:projectId/board', element: <BoardPage /> },
      { path: 'projects/:projectId/history', element: <HistoryPage /> },
      { path: 'projects/:projectId/tasks/:taskId', element: <TaskDetailPage /> },
      { path: 'tasks/:taskId', element: <TaskRedirectPage /> },
      { path: '*', element: <NotFoundPage /> },
    ],
  },
]

export const router = createBrowserRouter(appRoutes)
