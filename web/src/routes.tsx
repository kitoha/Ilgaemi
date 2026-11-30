import { createBrowserRouter } from 'react-router'
import { App } from './App'
import { SessionsPage } from './features/sessions/SessionsPage'
import { AuthRequiredPage, HomePage } from './pages'

export const appRoutes = [
  {
    path: '/',
    element: <App />,
    children: [
      { index: true, element: <HomePage /> },
      { path: 'sessions', element: <SessionsPage /> },
      { path: 'auth-required', element: <AuthRequiredPage /> },
    ],
  },
]

export const router = createBrowserRouter(appRoutes)
