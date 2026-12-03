export interface AtlasFrame {
  group: string
  x: number
  y: number
  w: number
  h: number
  anchor?: { x: number; y: number }
}

export interface Atlas {
  image: string
  size: { w: number; h: number }
  tile: number
  characterHeight: number
  frames: Record<string, AtlasFrame>
}

export const atlasUrl = '/office/office-atlas.json'

export function readAtlas(data: unknown): Atlas {
  const atlas = data as Partial<Atlas> | null
  if (typeof atlas?.image !== 'string' || typeof atlas.tile !== 'number' || typeof atlas.frames !== 'object' || atlas.frames === null) {
    throw new Error('오피스 에셋 목록 모양이 달라요')
  }
  return atlas as Atlas
}

export function loadImage(url: string): Promise<HTMLImageElement> {
  return new Promise((resolve, reject) => {
    const image = new Image()
    image.onload = () => resolve(image)
    image.onerror = () => reject(new Error('오피스 그림을 불러오지 못했어요'))
    image.src = url
  })
}

export async function loadOfficeAssets(): Promise<{ atlas: Atlas; image: HTMLImageElement }> {
  const response = await fetch(atlasUrl)
  if (!response.ok) {
    throw new Error('오피스 에셋 목록을 불러오지 못했어요')
  }
  const atlas = readAtlas(await response.json())
  const image = await loadImage(`/office/${atlas.image}`)
  return { atlas, image }
}
