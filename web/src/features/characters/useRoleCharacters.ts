import { useMemo } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { apiFetch } from '../../api/client'
import { queryKeys, queryOptions } from '../../api/queries'
import { readRoleCharacters, type CharacterDecision, type RoleCharacter } from './roleCharacters'

export function useRoleCharacters(): RoleCharacter[] {
  const data = useQuery(queryOptions.roleCharacters()).data
  return useMemo(() => readRoleCharacters(data), [data])
}

export function useDecideCharacters() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (decisions: CharacterDecision[]) =>
      apiFetch<unknown>('/api/role-characters', { method: 'PUT', json: { decisions } }),
    onSuccess: async (data) => {
      queryClient.setQueryData(queryKeys.roleCharacters(), data)
      await queryClient.invalidateQueries({ queryKey: queryKeys.roleCharacters() })
    },
  })
}
