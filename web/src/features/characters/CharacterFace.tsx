import { useQuery } from '@tanstack/react-query'
import { officeAssetsQuery } from '../office/assetsQuery'
import { faceStyle, type CharacterCode } from './roleCharacters'
import styles from './CharacterFace.module.css'

interface CharacterFaceProps {
  character: CharacterCode
  size?: number
}

export function CharacterFace({ character, size = 38 }: CharacterFaceProps) {
  const assets = useQuery(officeAssetsQuery)
  const frame = assets.data?.atlas.frames[`${character}_idle`]
  const sprite =
    assets.data !== undefined && frame !== undefined ? faceStyle(frame, assets.data.atlas, `/office/${assets.data.atlas.image}`, size) : undefined
  return <span className={styles.face} data-character={character} style={{ width: size, height: size, ...sprite }} aria-hidden="true" />
}
