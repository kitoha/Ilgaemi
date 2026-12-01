import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from 'react'

export type BannerTone = 'danger' | 'warn' | 'info'

export interface BannerAction {
  label: string
  onAction: () => void
}

export interface Banner {
  id: string
  tone: BannerTone
  message: string
  action?: BannerAction
  dismissible?: boolean
}

interface BannerRegistry {
  banners: Banner[]
  publish: (banner: Banner) => void
  retract: (id: string) => void
  dismiss: (id: string) => void
}

const toneOrder: Record<BannerTone, number> = { danger: 0, warn: 1, info: 2 }

const BannerContext = createContext<BannerRegistry | null>(null)

export function BannerProvider({ children }: { children: ReactNode }) {
  const [published, setPublished] = useState<Banner[]>([])
  const [dismissedIds, setDismissedIds] = useState<string[]>([])

  const publish = useCallback((banner: Banner) => {
    setPublished((current) =>
      current.some((item) => item.id === banner.id)
        ? current.map((item) => (item.id === banner.id ? banner : item))
        : [...current, banner],
    )
  }, [])

  const retract = useCallback((id: string) => {
    setPublished((current) => current.filter((item) => item.id !== id))
    setDismissedIds((current) => current.filter((item) => item !== id))
  }, [])

  const dismiss = useCallback((id: string) => {
    setDismissedIds((current) => (current.includes(id) ? current : [...current, id]))
  }, [])

  const value = useMemo<BannerRegistry>(() => {
    const banners = published
      .filter((banner) => !dismissedIds.includes(banner.id))
      .sort((a, b) => toneOrder[a.tone] - toneOrder[b.tone])
    return { banners, publish, retract, dismiss }
  }, [published, dismissedIds, publish, retract, dismiss])

  return <BannerContext.Provider value={value}>{children}</BannerContext.Provider>
}

function useBannerRegistry(): BannerRegistry {
  const registry = useContext(BannerContext)
  if (!registry) {
    throw new Error('BannerProvider가 필요해요')
  }
  return registry
}

export function useBanners(): Pick<BannerRegistry, 'banners' | 'dismiss'> {
  const { banners, dismiss } = useBannerRegistry()
  return { banners, dismiss }
}

export function useShellBanner(banner: Banner | null): void {
  const { publish, retract } = useBannerRegistry()
  const onAction = useRef<(() => void) | undefined>(undefined)

  useEffect(() => {
    onAction.current = banner?.action?.onAction
  })

  const id = banner?.id
  const tone = banner?.tone
  const message = banner?.message
  const actionLabel = banner?.action?.label
  const dismissible = banner?.dismissible

  useEffect(() => {
    if (id === undefined || tone === undefined || message === undefined) {
      return
    }
    publish({
      id,
      tone,
      message,
      dismissible,
      action: actionLabel === undefined ? undefined : { label: actionLabel, onAction: () => onAction.current?.() },
    })
  }, [id, tone, message, actionLabel, dismissible, publish])

  useEffect(() => {
    if (id === undefined) {
      return
    }
    return () => {
      retract(id)
    }
  }, [id, retract])
}
