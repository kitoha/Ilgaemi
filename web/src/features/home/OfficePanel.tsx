import { ErrorState } from '../../ui/ErrorState'
import { OfficeStage } from '../office/OfficeStage'
import { prefersReducedMotion, useOfficeScene } from '../office/useOfficeScene'

const nothingFrozen: ReadonlySet<string> = new Set()

export default function OfficePanel() {
  const { assets, placements, ready, roomTitle } = useOfficeScene()
  if (assets.isError) {
    return <ErrorState title="오피스 그림을 불러오지 못했어요" message="잠시 뒤 다시 시도해 주세요." onRetry={() => void assets.refetch()} />
  }
  return (
    <OfficeStage assets={assets.data} placements={placements} frozenProjects={nothingFrozen} reducedMotion={prefersReducedMotion()} ready={ready} roomTitle={roomTitle} />
  )
}
