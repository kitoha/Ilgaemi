export interface ListItem {
  text: string
  checked: boolean | null
}

export type Block =
  | { kind: 'paragraph'; text: string }
  | { kind: 'list'; items: ListItem[] }
  | { kind: 'code'; text: string }

export interface Section {
  title: string
  blocks: Block[]
}

export interface ParsedBody {
  meta: string | null
  sections: Section[]
}

const fence = /^\s*(```|~~~)/
const heading = /^#{1,2}\s+(.*?)\s*#*\s*$/
const subheading = /^#{1}\s/
const listItem = /^\s*(?:[-*+]|\d+[.)])\s+(?:\[([ xX])\]\s+)?(.*)$/
const confirmation = /^확인\s*[:：]\s*(.*)$/

function parseBlocks(lines: readonly string[]): Block[] {
  const blocks: Block[] = []
  let paragraph: string[] = []
  let items: ListItem[] | null = null
  let code: string[] | null = null

  function flushParagraph() {
    if (paragraph.length > 0) {
      blocks.push({ kind: 'paragraph', text: paragraph.join(' ') })
      paragraph = []
    }
  }

  function flushList() {
    if (items !== null) {
      blocks.push({ kind: 'list', items })
      items = null
    }
  }

  for (const line of lines) {
    if (fence.test(line)) {
      if (code === null) {
        flushParagraph()
        flushList()
        code = []
      } else {
        blocks.push({ kind: 'code', text: code.join('\n') })
        code = null
      }
      continue
    }
    if (code !== null) {
      code.push(line)
      continue
    }
    if (line.trim() === '') {
      flushParagraph()
      flushList()
      continue
    }
    const item = listItem.exec(line)
    if (item !== null) {
      flushParagraph()
      const marker = item[1]
      const next: ListItem = { text: (item[2] ?? '').trim(), checked: marker === undefined ? null : marker !== ' ' }
      items = items === null ? [next] : [...items, next]
      continue
    }
    if (items !== null && /^\s+\S/.test(line)) {
      const last = items[items.length - 1]
      if (last !== undefined) {
        last.text = `${last.text} ${line.trim()}`
      }
      continue
    }
    flushList()
    paragraph.push(line.trim())
  }
  if (code !== null) {
    blocks.push({ kind: 'code', text: code.join('\n') })
  }
  flushParagraph()
  flushList()
  return blocks
}

export function parseBody(body: string): ParsedBody {
  const lines = body.split('\n').map((line) => line.replace(/\r$/, ''))
  const heads: { title: string; start: number }[] = []
  let insideFence = false
  lines.forEach((line, index) => {
    if (fence.test(line)) {
      insideFence = !insideFence
      return
    }
    if (insideFence) {
      return
    }
    const match = heading.exec(line)
    if (match !== null && !subheading.test(line)) {
      heads.push({ title: (match[1] ?? '').trim(), start: index })
    }
  })

  const firstSection = heads[0]?.start ?? lines.length
  const preface = lines.slice(0, firstSection).filter((line) => line.trim() !== '' && !subheading.test(line))
  const sections = heads.map((head, index) => ({
    title: head.title,
    blocks: parseBlocks(lines.slice(head.start + 1, heads[index + 1]?.start ?? lines.length)),
  }))
  return { meta: preface[0]?.trim() ?? null, sections }
}

export function checklistProgress(blocks: readonly Block[]): { done: number; total: number } {
  const items = blocks.flatMap((block) => (block.kind === 'list' ? block.items : [])).filter((item) => item.checked !== null)
  return { done: items.filter((item) => item.checked === true).length, total: items.length }
}

export function splitSolution(blocks: readonly Block[]): { blocks: Block[]; confirmation: string | null } {
  let found: string | null = null
  const rest: Block[] = []
  for (const block of blocks) {
    if (block.kind !== 'list') {
      rest.push(block)
      continue
    }
    const kept = block.items.filter((item) => {
      const match = confirmation.exec(item.text)
      if (match !== null) {
        found = (match[1] ?? '').trim()
        return false
      }
      return true
    })
    if (kept.length > 0) {
      rest.push({ kind: 'list', items: kept })
    }
  }
  return { blocks: rest, confirmation: found }
}

export function mergeSameTitle(sections: readonly Section[]): Section[] {
  const merged: Section[] = []
  for (const section of sections) {
    const existing = merged.find((candidate) => candidate.title === section.title)
    if (existing === undefined) {
      merged.push({ title: section.title, blocks: [...section.blocks] })
    } else {
      existing.blocks.push(...section.blocks)
    }
  }
  return merged
}
