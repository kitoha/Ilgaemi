import { useEffect, useRef, useState } from 'react'
import styles from './SetupPage.module.css'

const copiedMessageMs = 2000

interface CopyButtonProps {
  text: string
  label: string
  copiedLabel?: string
  onFailure?: () => void
  primary?: boolean
}

export function CopyButton({ text, label, copiedLabel = '복사했어요', onFailure, primary = false }: CopyButtonProps) {
  const [result, setResult] = useState<'copied' | 'failed' | null>(null)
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
      setResult('failed')
      onFailure?.()
      return
    }
    setResult('copied')
    if (timer.current !== null) {
      clearTimeout(timer.current)
    }
    timer.current = setTimeout(() => setResult(null), copiedMessageMs)
  }

  return (
    <button type="button" className={primary ? styles.primary : styles.button} onClick={() => void copy()}>
      {result === 'copied' ? copiedLabel : result === 'failed' ? '직접 복사해 주세요' : label}
    </button>
  )
}
