export interface BubbleBox {
  id: string
  x: number
  y: number
  width: number
  height: number
}

const GAP = 4

function overlapsHorizontally(left: BubbleBox, right: BubbleBox): boolean {
  return Math.abs(left.x - right.x) < (left.width + right.width) / 2
}

export function stackBubbles(boxes: readonly BubbleBox[]): Map<string, number> {
  const lifts = new Map<string, number>()
  const placed: { box: BubbleBox; top: number }[] = []
  for (const box of boxes) {
    let bottom = box.y
    let moved = true
    while (moved) {
      moved = false
      for (const other of placed) {
        const clash = overlapsHorizontally(box, other.box) && bottom > other.top - GAP && bottom - box.height < other.box.y + GAP
        if (clash) {
          bottom = other.top - GAP
          moved = true
        }
      }
    }
    placed.push({ box, top: bottom - box.height })
    lifts.set(box.id, box.y - bottom)
  }
  return lifts
}
