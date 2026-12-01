import { useEffect, useRef, useState } from 'react'
import { describeError } from '../../api/errors'
import { CharacterFace } from './CharacterFace'
import {
  characterLabel,
  characterOptions,
  roleKey,
  type CharacterCode,
  type CharacterDecision,
  type RoleCharacter,
} from './roleCharacters'
import { useDecideCharacters } from './useRoleCharacters'
import styles from './CharacterDialog.module.css'

interface CharacterDialogProps {
  mode: 'new' | 'change'
  roles: RoleCharacter[]
  onClose: () => void
}

function title(mode: CharacterDialogProps['mode'], roles: RoleCharacter[]): string {
  if (mode === 'change') {
    return `${roles[0]?.role ?? ''} 캐릭터 바꾸기`
  }
  return `새 역할 ${roles.length}개가 왔어요`
}

export function CharacterDialog({ mode, roles, onClose }: CharacterDialogProps) {
  const decide = useDecideCharacters()
  const [picks, setPicks] = useState<Record<string, CharacterCode>>({})
  const firstOption = useRef<HTMLButtonElement>(null)
  const isNew = mode === 'new'

  function decisions(useChoices: boolean): CharacterDecision[] {
    return roles.map((role) => {
      const picked = useChoices ? picks[roleKey(role.projectId, role.role)] : undefined
      return { projectId: role.projectId, role: role.role, character: picked ?? (role.chosen ? role.character : null) }
    })
  }

  function dismiss() {
    if (!isNew) {
      onClose()
      return
    }
    decide.mutate(decisions(false), { onSuccess: onClose })
  }

  function save() {
    decide.mutate(decisions(true), { onSuccess: onClose })
  }

  useEffect(() => {
    firstOption.current?.focus()
  }, [])

  const dismissRef = useRef(dismiss)
  useEffect(() => {
    dismissRef.current = dismiss
  })
  useEffect(() => {
    function onKey(event: KeyboardEvent) {
      if (event.key === 'Escape') {
        dismissRef.current()
      }
    }
    window.addEventListener('keydown', onKey)
    return () => {
      window.removeEventListener('keydown', onKey)
    }
  }, [])

  return (
    <div className={styles.backdrop}>
      <div className={styles.dialog} role="dialog" aria-modal="true" aria-labelledby="character-title">
        <h2 id="character-title" className={styles.title}>
          {title(mode, roles)}
        </h2>
        <p className={styles.text}>역할마다 캐릭터를 한 번만 정해요. 고르지 않으면 기본 캐릭터로 일해요.</p>
        <ul className={styles.roles}>
          {roles.map((role, index) => {
            const key = roleKey(role.projectId, role.role)
            const current = picks[key] ?? role.character
            return (
              <li key={key} className={styles.role}>
                <div className={styles.roleHead}>
                  <CharacterFace character={current} size={44} />
                  <div className={styles.roleName}>
                    <strong>{role.role} 개미</strong>
                    <span className={styles.roleMeta}>
                      {isNew ? '처음 보는 역할' : '역할'} · {role.projectId}
                    </span>
                  </div>
                  <span className={styles.roleState}>{picks[key] !== undefined || role.chosen ? `${characterLabel(current)} 고름` : '기본 캐릭터'}</span>
                </div>
                <div className={styles.options} role="group" aria-label={`${role.role} 캐릭터`}>
                  {characterOptions.map((option, optionIndex) => (
                    <button
                      key={option.code}
                      ref={index === 0 && optionIndex === 0 ? firstOption : undefined}
                      type="button"
                      className={styles.option}
                      aria-pressed={current === option.code}
                      onClick={() => {
                        setPicks((previous) => ({ ...previous, [key]: option.code }))
                      }}
                    >
                      <CharacterFace character={option.code} size={40} />
                      <span>{option.label}</span>
                    </button>
                  ))}
                </div>
              </li>
            )
          })}
        </ul>
        {decide.isError ? (
          <p className={styles.error} role="alert">
            {describeError(decide.error)}
          </p>
        ) : null}
        <div className={styles.footer}>
          <p className={styles.hint}>{isNew ? '닫으면 다시 묻지 않아요. 오피스에서 캐릭터를 누르면 바꿀 수 있어요.' : '이 역할의 모든 세션에 같은 캐릭터가 써요.'}</p>
          <div className={styles.actions}>
            <button type="button" className={styles.secondary} disabled={decide.isPending} onClick={dismiss}>
              {isNew ? '나중에' : '취소'}
            </button>
            <button type="button" className={styles.primary} disabled={decide.isPending} onClick={save}>
              저장
            </button>
          </div>
        </div>
      </div>
    </div>
  )
}
