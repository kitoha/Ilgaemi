import { useEffect, useRef, useState } from 'react'
import styles from './SetupPage.module.css'

const copiedMessageMs = 2000

interface CopyButtonProps {
  text: string
  label: string
  copiedLabel?: string
  onFailure?: () => void
}

export function CopyButton({ text, label, copiedLabel = '복사했어요', onFailure }: CopyButtonProps) {
  const [copied, setCopied] = useState(false)
  const timer = useRef<ReturnType<typeof setTimeout> | null>(null)

  useEffect(
    () => () => {
      if (timer.current !== null) {
        clearTimeout(timer.current)
      }
    },
    [],
  )

  async function copy() {
    try {
      await navigator.clipboard.writeText(text)
    } catch {
      onFailure?.()
      return
    }
    setCopied(true)
    if (timer.current !== null) {
      clearTimeout(timer.current)
    }
    timer.current = setTimeout(() => setCopied(false), copiedMessageMs)
  }

  return (
    <button type="button" className={styles.copy} onClick={() => void copy()}>
      {copied ? copiedLabel : label}
    </button>
  )
}
