import { useEffect, useRef, useState } from 'react'
import styles from './SetupPage.module.css'

const copiedMessageMs = 2000

export function CopyButton({ text, label, copiedLabel = '복사했어요' }: { text: string; label: string; copiedLabel?: string }) {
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
    await navigator.clipboard.writeText(text)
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
