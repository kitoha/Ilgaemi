import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useMemo } from 'react'
import { installHooks, queryKeys, queryOptions } from '../../api/queries'
import { readSetup } from '../setup/steps'
import type { Banner } from './banners'

export const hooksOffMessage = 'Claude Code 훅이 꺼져 있어요. 지금은 개미의 작업이 기록되지 않아요.'
export const hooksInstallFailedMessage = '훅을 다시 설치하지 못했어요. 터미널에서 `ilgaemi install-hooks`를 실행해 주세요.'

export function useHooksOffBanner(enabled: boolean): Banner | null {
  const queryClient = useQueryClient()
  const setup = readSetup(useQuery(queryOptions.setup()).data)
  const install = useMutation({
    mutationFn: () => installHooks(),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: queryKeys.setup() }),
  })
  const hooksOff = enabled && setup !== null && setup.projects.length > 0 && !setup.hooks.installed && setup.hooks.error === null
  const failed = install.isError
  const installing = install.isPending
  const reinstall = install.mutate

  return useMemo(
    () =>
      hooksOff
        ? {
            id: 'hooks-off',
            tone: 'danger',
            message: failed ? hooksInstallFailedMessage : hooksOffMessage,
            dismissible: true,
            action: installing ? undefined : { label: '다시 설치', onAction: () => reinstall() },
          }
        : null,
    [hooksOff, failed, installing, reinstall],
  )
}
