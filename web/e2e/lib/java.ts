import { execFileSync, spawnSync } from 'node:child_process'

const REQUIRED_MAJOR = 25

function majorOf(javaBinary: string): number | null {
  const result = spawnSync(javaBinary, ['-version'], { encoding: 'utf8' })
  return result.error ? null : parseMajor(`${result.stdout}${result.stderr}`)
}

function parseMajor(versionOutput: string): number | null {
  const match = /version "(\d+)/.exec(versionOutput)
  return match === null ? null : Number(match[1])
}

function candidates(): string[] {
  const found: string[] = []
  if (process.env.ILGAEMI_JAVA) found.push(process.env.ILGAEMI_JAVA)
  if (process.env.JAVA_HOME) found.push(`${process.env.JAVA_HOME}/bin/java`)
  found.push('java')
  if (process.platform === 'darwin') {
    try {
      const home = execFileSync('/usr/libexec/java_home', ['-v', String(REQUIRED_MAJOR)], { encoding: 'utf8', stdio: ['ignore', 'pipe', 'ignore'] }).trim()
      if (home) found.push(`${home}/bin/java`)
    } catch {
      found.push('java')
    }
  }
  return found
}

export function findJava(): string {
  for (const candidate of candidates()) {
    const major = majorOf(candidate)
    if (major !== null && major >= REQUIRED_MAJOR) {
      return candidate
    }
  }
  throw new Error(
    `Java ${REQUIRED_MAJOR} 이상을 찾지 못했어요. Temurin ${REQUIRED_MAJOR}을 설치한 뒤 JAVA_HOME을 맞추거나 ILGAEMI_JAVA에 java 실행 파일 경로를 알려 주세요.`,
  )
}
