import { createBrowserRouter } from 'react-router'
import { App } from './App'
import { SessionsPage } from './features/sessions/SessionsPage'
import { BoardPage } from './features/board/BoardPage'
import { HomePage } from './features/home/HomePage'
import { SetupPage } from './features/setup/SetupPage'
import { TaskDetailPage } from './features/task/TaskDetailPage'
import { TaskRedirectPage } from './features/task/TaskRedirectPage'
import { AuthRequiredPage, NotFoundPage } from './pages'

export const appRoutes = [
  {
    path: '/',
    element: <App />,
    children: [
      { index: true, element: <HomePage /> },
      { path: 'setup', element: <SetupPage /> },
      { path: 'sessions', element: <SessionsPage /> },
      { path: 'projects/:projectId/board', element: <BoardPage /> },
      { path: 'projects/:projectId/tasks/:taskId', element: <TaskDetailPage /> },
      { path: 'tasks/:taskId', element: <TaskRedirectPage /> },
      { path: 'auth-required', element: <AuthRequiredPage /> },
      { path: '*', element: <NotFoundPage /> },
    ],
  },
]

export const router = createBrowserRouter(appRoutes)
