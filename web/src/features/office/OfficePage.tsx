import { useQuery } from '@tanstack/react-query'
import { useEffect, useRef, useState } from 'react'
import { useProjects } from '../../api/queries'
import { ErrorState } from '../../ui/ErrorState'
import { CharacterDialog } from '../characters/CharacterDialog'
import { CharacterFace } from '../characters/CharacterFace'
import { characterLabel, type RoleCharacter } from '../characters/roleCharacters'
import { useRoleCharacters } from '../characters/useRoleCharacters'
import { doneCount, readProjects, type ProjectSummary } from '../home/inbox'
import { officeAssetsQuery } from './assetsQuery'
import { officeLayout, workspaceRooms, type Room } from './layout'
import { renderOffice } from './render'
import styles from './OfficePage.module.css'

function roomTitle(room: Room, projectIds: readonly string[]): string {
  if (room.kind !== 'workspace') {
    return room.label
  }
  const index = workspaceRooms(officeLayout).indexOf(room)
  return projectIds[index] ?? room.label
}

function roomNumber(room: Room): string {
  return String(officeLayout.rooms.indexOf(room) + 1).padStart(2, '0')
}

function ProjectCard({ project, index }: { project: ProjectSummary; index: number }) {
  const done = doneCount(project)
  const ratio = project.total === 0 ? 0 : Math.round((done / project.total) * 100)
  return (
    <li className={styles.card}>
      <span className={styles.cardIndex}>{String(index + 1).padStart(2, '0')}</span>
      <strong className={styles.cardName}>{project.id}</strong>
      <span className={styles.cardMeta}>
        진행률 {ratio}% · {project.total}개 중 {done}개 완료
      </span>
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
  const roles = useRoleCharacters()
  const [changing, setChanging] = useState<RoleCharacter | null>(null)
  const canvasRef = useRef<HTMLCanvasElement>(null)
  const assets = useQuery(officeAssetsQuery)
  const projects = readProjects(useProjects().data)
  const projectIds = projects.map((project) => project.id)
  const width = officeLayout.cols * officeLayout.tile
  const height = officeLayout.rows * officeLayout.tile

  useEffect(() => {
    const canvas = canvasRef.current
    const context = canvas?.getContext('2d')
    if (assets.data === undefined || context === null || context === undefined) {
      return
    }
    renderOffice(context, assets.data.image, assets.data.atlas, officeLayout)
  }, [assets.data])

  return (
    <section>
      <header className={styles.header}>
        <h1 className={styles.title}>라이브 오피스</h1>
        <p className={styles.summary}>프로젝트마다 방이 하나예요. 각 방에서 개미들이 지금 무슨 일을 하는지 한눈에 볼 수 있어요.</p>
      </header>
      {assets.isError ? (
        <ErrorState title="오피스 그림을 불러오지 못했어요" message="잠시 뒤 다시 시도해 주세요." onRetry={() => void assets.refetch()} />
      ) : (
        <div className={styles.stage} aria-busy={assets.isPending}>
          <canvas ref={canvasRef} className={styles.canvas} width={width} height={height} aria-label="라이브 오피스 그림. 방 네 개: 업무 공간 둘, 회의실, 휴게실" role="img" />
          {officeLayout.rooms.map((room) => (
            <span
              key={room.id}
              className={styles.roomLabel}
              style={{ left: `${((room.x * officeLayout.tile) / width) * 100}%`, top: `${((room.y * officeLayout.tile) / height) * 100}%` }}
            >
              {roomNumber(room)} {roomTitle(room, projectIds)}
            </span>
          ))}
        </div>
      )}
      <RoleStrip roles={roles} onPick={setChanging} />
      <ul className={styles.cards} aria-label="프로젝트">
        {projects.length === 0 ? <li className={styles.cardsEmpty}>등록된 프로젝트가 없어요. 프로젝트를 등록하면 방과 카드가 여기 나타나요.</li> : null}
        {projects.map((project, index) => (
          <ProjectCard key={project.id} project={project} index={index} />
        ))}
      </ul>
      {changing === null ? null : <CharacterDialog mode="change" roles={[changing]} onClose={() => setChanging(null)} />}
    </section>
  )
}
