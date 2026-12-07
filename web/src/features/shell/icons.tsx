import type { ReactNode } from 'react'

function Icon({ children }: { children: ReactNode }) {
  return (
    <svg
      width="16"
      height="16"
      viewBox="0 0 16 16"
      fill="none"
      stroke="currentColor"
      strokeWidth="1.4"
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
    >
      {children}
    </svg>
  )
}

export function TodayIcon() {
  return (
    <Icon>
      <circle cx="8" cy="8" r="2.6" />
      <path d="M8 1.8v1.4M8 12.8v1.4M1.8 8h1.4M12.8 8h1.4M3.6 3.6l1 1M11.4 11.4l1 1M12.4 3.6l-1 1M4.6 11.4l-1 1" />
    </Icon>
  )
}

export function SessionsIcon() {
  return (
    <Icon>
      <rect x="1.8" y="2.8" width="12.4" height="10.4" rx="2" />
      <path d="M4.6 6.4l1.8 1.6-1.8 1.6M8 10h2.8" />
    </Icon>
  )
}

export function TasksIcon() {
  return (
    <Icon>
      <rect x="2" y="2" width="12" height="12" rx="3" />
      <path d="M5.4 8.2l1.8 1.8 3.4-3.6" />
    </Icon>
  )
}

export function HistoryIcon() {
  return (
    <Icon>
      <path d="M2.4 8a5.6 5.6 0 1 0 1.8-4.1M2.4 2.6v2.6h2.6M8 5v3.2l2 1.2" />
    </Icon>
  )
}

export function OfficeIcon() {
  return (
    <Icon>
      <rect x="2" y="2.6" width="12" height="10.8" rx="2" />
      <path d="M8 2.6v10.8M2 8h12" />
    </Icon>
  )
}

export function SettingsIcon() {
  return (
    <Icon>
      <path d="M2 4.8h7M12 4.8h2M2 11.2h2M7 11.2h7" />
      <circle cx="10.5" cy="4.8" r="1.5" />
      <circle cx="5.5" cy="11.2" r="1.5" />
    </Icon>
  )
}

export function ChevronLeftIcon() {
  return (
    <Icon>
      <path d="M9.6 3.4L5 8l4.6 4.6" />
    </Icon>
  )
}

export function ChevronRightIcon() {
  return (
    <Icon>
      <path d="M6 3.5 10.5 8 6 12.5" />
    </Icon>
  )
}

export function CloseIcon() {
  return (
    <Icon>
      <path d="M4 4l8 8M12 4l-8 8" />
    </Icon>
  )
}

export function WarningIcon() {
  return (
    <Icon>
      <path d="M8 2.2l6 10.6H2L8 2.2z" />
      <path d="M8 6.6v2.8M8 11.2v.1" />
    </Icon>
  )
}

export function InfoIcon() {
  return (
    <Icon>
      <circle cx="8" cy="8" r="6" />
      <path d="M8 7.2v3.4M8 5v.1" />
    </Icon>
  )
}
