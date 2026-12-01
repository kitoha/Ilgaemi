import type { TaskDetail } from '../../board/columns'
import { shortTree } from '../detail'
import type { ChangedFile } from './types'

export type DiffLineKind = 'hunk' | 'add' | 'delete' | 'context'

export interface DiffLine {
  kind: DiffLineKind
  text: string
  oldNumber: number | null
  newNumber: number | null
}

const hunkHeader = /^@@ -(\d+)(?:,\d+)? \+(\d+)(?:,\d+)? @@/
const skipMarker = /@Disabled|@Ignore|\.skip\(|\bxit\(|\bxdescribe\(/

export function parseDiff(text: string): DiffLine[] {
  const lines: DiffLine[] = []
  let oldNumber = 0
  let newNumber = 0
  let inHunk = false
  for (const raw of text.split('\n')) {
    const header = hunkHeader.exec(raw)
    if (header !== null) {
      inHunk = true
      oldNumber = Number(header[1])
      newNumber = Number(header[2])
      lines.push({ kind: 'hunk', text: raw, oldNumber: null, newNumber: null })
      continue
    }
    if (!inHunk || raw === '\\ No newline at end of file') {
      continue
    }
    const marker = raw[0]
    const body = raw.slice(1)
    if (marker === '+') {
      lines.push({ kind: 'add', text: body, oldNumber: null, newNumber: newNumber++ })
    } else if (marker === '-') {
      lines.push({ kind: 'delete', text: body, oldNumber: oldNumber++, newNumber: null })
    } else if (marker === ' ') {
      lines.push({ kind: 'context', text: body, oldNumber: oldNumber++, newNumber: newNumber++ })
    }
  }
  return lines
}

export function skipMarkerLines(lines: readonly DiffLine[]): DiffLine[] {
  return lines.filter((line) => line.kind === 'add' && skipMarker.test(line.text))
}

export function summarizeFiles(files: readonly ChangedFile[]): { added: number; deleted: number; count: number } {
  return {
    added: files.reduce((sum, file) => sum + (file.added ?? 0), 0),
    deleted: files.reduce((sum, file) => sum + (file.deleted ?? 0), 0),
    count: files.length,
  }
}

export interface VerificationRow {
  id: string
  kind: string
  grade: string
  startedAt: number
  finishedAt: number | null
  duration: string | null
  testCount: number | null
  testDelta: string | null
  tree: string | null
}

function formatSeconds(milliseconds: number): string {
  const seconds = Math.max(0, Math.round(milliseconds / 1000))
  const minutes = Math.floor(seconds / 60)
  return minutes === 0 ? `${seconds}초` : `${minutes}분 ${seconds % 60}초`
}

export function verificationRows(records: TaskDetail['verifications']): VerificationRow[] {
  return records.map((record, index) => {
    const previous = records.slice(index + 1).find((candidate) => candidate.kind === record.kind && candidate.testCount !== null && candidate.testCount !== undefined)
    const current = record.testCount ?? null
    const delta = current !== null && previous?.testCount !== undefined && previous.testCount !== null ? current - previous.testCount : null
    return {
      id: record.id,
      kind: record.kind,
      grade: record.grade,
      startedAt: record.startedAt,
      finishedAt: record.finishedAt ?? null,
      duration: record.finishedAt === null || record.finishedAt === undefined ? null : formatSeconds(record.finishedAt - record.startedAt),
      testCount: current,
      testDelta: delta === null || delta === 0 ? null : delta > 0 ? `+${delta}` : `${delta}`,
      tree: shortTree(record.treeHash),
    }
  })
}
