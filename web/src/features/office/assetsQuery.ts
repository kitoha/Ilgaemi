import { loadOfficeAssets } from './atlas'

export const officeAssetsQuery = {
  queryKey: ['office-assets'] as const,
  queryFn: () => loadOfficeAssets(),
  staleTime: Infinity,
  retry: false,
}
