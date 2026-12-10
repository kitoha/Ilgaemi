import { useState } from 'react'
import { ErrorState } from '../../ui/ErrorState'
import { CharacterDialog } from '../characters/CharacterDialog'
import { CharacterFace } from '../characters/CharacterFace'
import { characterLabel, type RoleCharacter } from '../characters/roleCharacters'
import { doneCount, type ProjectSummary } from '../home/inbox'
import { OfficeStage } from './OfficeStage'
import { prefersReducedMotion, useOfficeScene } from './useOfficeScene'
import styles from './OfficePage.module.css'

interface ProjectCardProps {
  project: ProjectSummary
  index: number
  working: number
  paused: boolean
  onTogglePause: () => void
}

function ProjectCard({ project, index, working, paused, onTogglePause }: ProjectCardProps) {
  const done = doneCount(project)
  const ratio = project.total === 0 ? 0 : Math.round((done / project.total) * 100)
  return (
    <li className={styles.card}>
      <span className={styles.cardIndex}>{String(index + 1).padStart(2, '0')}</span>
      <strong className={styles.cardName}>{project.id}</strong>
      <span className={styles.cardMeta}>
        진행률 {ratio}% · {project.total}개 중 {done}개 끝
      </span>
      <span className={styles.cardMeta}>{working > 0 ? `${working}마리 일하는 중` : '지금 일하는 개미가 없어요'}</span>
      <button type="button" className={styles.pause} aria-pressed={paused} onClick={onTogglePause}>
        {paused ? '다시 움직이기' : '일시정지'}
      </button>
    </li>
  )
}

function RoleStrip({ roles, onPick }: { roles: RoleCharacter[]; onPick: (role: RoleCharacter) => void }) {
  if (roles.length === 0) {
    return null
  }
  return (
    <ul className={styles.roles} aria-label="역할 캐릭터">
      {roles.map((role) => (
        <li key={`${role.projectId}/${role.role}`}>
          <button type="button" className={styles.roleButton} onClick={() => onPick(role)}>
            <CharacterFace character={role.character} size={32} />
            <span className={styles.roleText}>
              <strong>{role.role} 개미</strong>
              <span className={styles.roleMeta}>
                {role.projectId} · {characterLabel(role.character)}
              </span>
            </span>
          </button>
        </li>
      ))}
    </ul>
  )
}

export function OfficePage() {
  const { roles, assets, projects, sessions, placements, ready, roomTitle } = useOfficeScene()
  const [changing, setChanging] = useState<RoleCharacter | null>(null)
  const [pausedProjects, setPausedProjects] = useState<ReadonlySet<string>>(new Set())

  function togglePause(projectId: string) {
    setPausedProjects((current) => {
      const next = new Set(current)
      if (!next.delete(projectId)) {
        next.add(projectId)
      }
      return next
    })
  }

  return (
    <section>
      <header className={styles.header}>
        <h1 className={styles.title}>라이브 오피스</h1>
        <p className={styles.summary}>프로젝트마다 방이 하나예요. 각 방에서 개미들이 지금 무슨 일을 하는지 한눈에 볼 수 있어요.</p>
      </header>
      {assets.isError ? (
        <ErrorState title="오피스 그림을 불러오지 못했어요" message="잠시 뒤 다시 시도해 주세요." onRetry={() => void assets.refetch()} />
      ) : (
        <OfficeStage
          assets={assets.data}
          placements={placements}
          frozenProjects={pausedProjects}
          reducedMotion={prefersReducedMotion()}
          ready={ready}
          roomTitle={roomTitle}
        />
      )}
      <RoleStrip roles={roles} onPick={setChanging} />
      <ul className={styles.cards} aria-label="프로젝트">
        {projects.length === 0 ? <li className={styles.cardsEmpty}>등록된 프로젝트가 없어요. 프로젝트를 등록하면 방과 카드가 여기 나타나요.</li> : null}
        {projects.map((project, index) => (
          <ProjectCard
            key={project.id}
            project={project}
            index={index}
            working={sessions.filter((session) => session.projectId === project.id && session.state === 'active' && session.taskId !== null).length}
            paused={pausedProjects.has(project.id)}
            onTogglePause={() => togglePause(project.id)}
          />
        ))}
      </ul>
      {changing === null ? null : <CharacterDialog mode="change" roles={[changing]} onClose={() => setChanging(null)} />}
    </section>
  )
}
