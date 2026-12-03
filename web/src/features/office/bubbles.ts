export interface BubbleBox {
  id: string
  x: number
  y: number
  width: number
  height: number
}

interface PlacedBubble {
  box: BubbleBox
  top: number
}

const GAP = 4

function overlapsHorizontally(left: BubbleBox, right: BubbleBox): boolean {
  return Math.abs(left.x - right.x) < (left.width + right.width) / 2
}

function clashing(box: BubbleBox, bottom: number, other: PlacedBubble): boolean {
  return overlapsHorizontally(box, other.box) && bottom > other.top - GAP && bottom - box.height < other.top + other.box.height + GAP
}

function stackUp(box: BubbleBox, placed: readonly PlacedBubble[]): number {
  let bottom = box.y
  let moved = true
  while (moved) {
    moved = false
    for (const other of placed) {
      if (clashing(box, bottom, other)) {
        bottom = other.top - GAP
        moved = true
      }
    }
  }
  return bottom
}

function stackDown(box: BubbleBox, placed: readonly PlacedBubble[]): number {
  let bottom = box.y
  let moved = true
  while (moved) {
    moved = false
    for (const other of placed) {
      if (clashing(box, bottom, other)) {
        bottom = other.top + other.box.height + GAP + box.height
        moved = true
      }
    }
  }
  return bottom
}

export function stackBubbles(boxes: readonly BubbleBox[]): Map<string, number> {
  const lifts = new Map<string, number>()
  const placed: PlacedBubble[] = []
  for (const box of boxes) {
    const raised = stackUp(box, placed)
    const bottom = raised - box.height >= 0 ? raised : stackDown(box, placed)
    placed.push({ box, top: bottom - box.height })
    lifts.set(box.id, box.y - bottom)
  }
  return lifts
}
