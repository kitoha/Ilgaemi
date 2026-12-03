import { useQueries } from '@tanstack/react-query'
import { queryOptions } from '../../../api/queries'
import { parseDiff, skipMarkerLines } from './diff'
import type { ChangedFile } from './types'

export interface SkipMarker {
  path: string
  line: number | null
  text: string
}

const MAX_SCANNED_FILES = 20
const testFilePath = /test|spec/i

export function useSkipMarkers(taskId: string, projectId: string, files: readonly ChangedFile[], enabled: boolean): SkipMarker[] {
  const scanned = files.filter((file) => !file.binary && testFilePath.test(file.path)).slice(0, MAX_SCANNED_FILES)
  const results = useQueries({
    queries: scanned.map((file) => ({ ...queryOptions.taskDiff(taskId, file.path, projectId), enabled })),
  })
  return results.flatMap((result, index) => {
    const path = scanned[index]?.path
    if (path === undefined || result.data === undefined) {
      return []
    }
    return skipMarkerLines(parseDiff(result.data.text)).map((line) => ({ path, line: line.newNumber, text: line.text.trim() }))
  })
}
