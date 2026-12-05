import { spawnSync } from 'node:child_process'
import { existsSync, mkdirSync, readdirSync, rmSync, statSync } from 'node:fs'
import { basename, join, relative, resolve } from 'node:path'

const webRoot = resolve(import.meta.dirname, '..')
const resultsDirectory = join(webRoot, 'e2e-results')
const videosDirectory = join(resultsDirectory, 'videos')
const gifsDirectory = join(resultsDirectory, 'gifs')

const GIF_WIDTH = Number(process.env.GIF_WIDTH ?? 1000)
const GIF_FPS = Number(process.env.GIF_FPS ?? 12)

function run(command: string, args: string[], env: NodeJS.ProcessEnv = process.env): number {
  const result = spawnSync(command, args, { cwd: webRoot, stdio: 'inherit', env })
  return result.status ?? 1
}

function convert(video: string, gif: string): boolean {
  const filter = `fps=${GIF_FPS},scale=${GIF_WIDTH}:-1:flags=lanczos,split[a][b];[a]palettegen=max_colors=96:stats_mode=diff[p];[b][p]paletteuse=dither=bayer:bayer_scale=5:diff_mode=rectangle`
  const result = spawnSync('ffmpeg', ['-y', '-loglevel', 'error', '-i', video, '-vf', filter, '-loop', '0', gif], { stdio: 'inherit' })
  if (result.error !== undefined) {
    console.error('ffmpeg를 실행하지 못했어요. ffmpeg를 설치해 주세요 (macOS: brew install ffmpeg, Ubuntu: sudo apt-get install ffmpeg).')
    return false
  }
  return result.status === 0
}

rmSync(videosDirectory, { recursive: true, force: true })
rmSync(gifsDirectory, { recursive: true, force: true })

const testStatus = run('pnpm', ['exec', 'playwright', 'test', ...process.argv.slice(2)], { ...process.env, E2E_VIDEO: '1', E2E_PACE: '1' })

const videos = existsSync(videosDirectory) ? readdirSync(videosDirectory).filter((name) => name.endsWith('.webm')) : []
if (videos.length === 0) {
  console.error('녹화된 영상이 없어요. 시나리오 테스트가 영상을 남기기 전에 실패했을 수 있어요.')
  process.exit(testStatus === 0 ? 1 : testStatus)
}

mkdirSync(gifsDirectory, { recursive: true })
let converted = 0
for (const video of videos) {
  const gif = join(gifsDirectory, `${basename(video, '.webm')}.gif`)
  if (!convert(join(videosDirectory, video), gif)) {
    process.exit(1)
  }
  const megabytes = statSync(gif).size / (1024 * 1024)
  console.log(`GIF: ${relative(process.cwd(), gif)} (${megabytes.toFixed(1)}MB)`)
  converted += 1
}
console.log(`GIF ${converted}개를 ${relative(process.cwd(), gifsDirectory)}에 만들었어요.`)
process.exit(testStatus)
