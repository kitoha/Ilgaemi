import type { ReactNode } from 'react'
import type { Block } from './body'
import styles from './TaskDetailPage.module.css'

const inlinePattern = /(`[^`]+`)|(\*\*[^*]+\*\*)|(?:[·,]\s*)?커밋\s+`?([0-9a-fA-F]{7,40})`?/g

export function Inline({ text }: { text: string }) {
  const nodes: ReactNode[] = []
  let last = 0
  for (const match of text.matchAll(inlinePattern)) {
    const start = match.index
    if (start > last) {
      nodes.push(text.slice(last, start))
    }
    if (match[1] !== undefined) {
      nodes.push(
        <code key={start} className={styles.inlineCode}>
          {match[1].slice(1, -1)}
        </code>,
      )
    } else if (match[2] !== undefined) {
      nodes.push(<strong key={start}>{match[2].slice(2, -2)}</strong>)
    } else if (match[3] !== undefined) {
      nodes.push(
        <span key={start}>
          {' '}
          <code className={styles.commit} aria-label={`커밋 ${match[3].slice(0, 7)}`}>
            {match[3].slice(0, 7)}
          </code>
        </span>,
      )
    }
    last = start + match[0].length
  }
  if (last < text.length) {
    nodes.push(text.slice(last))
  }
  return <>{nodes}</>
}

export function Blocks({ blocks }: { blocks: readonly Block[] }) {
  return (
    <>
      {blocks.map((block, index) => {
        if (block.kind === 'paragraph') {
          return (
            <p key={index} className={styles.paragraph}>
              <Inline text={block.text} />
            </p>
          )
        }
        if (block.kind === 'code') {
          return (
            <pre key={index} className={styles.code}>
              <code>{block.text}</code>
            </pre>
          )
        }
        const checklist = block.items.some((item) => item.checked !== null)
        return (
          <ul key={index} className={checklist ? styles.checklist : styles.list}>
            {block.items.map((item, itemIndex) => (
              <li key={itemIndex} className={styles.listItem}>
                {item.checked === null ? null : (
                  <span className={styles.check} data-checked={item.checked} role="img" aria-label={item.checked ? '완료' : '미완료'} />
                )}
                <span>
                  <Inline text={item.text} />
                </span>
              </li>
            ))}
          </ul>
        )
      })}
    </>
  )
}
