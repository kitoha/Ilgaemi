import { stackBubbles } from './bubbles'

const box = (id: string, x: number, y: number, width = 100, height = 30) => ({ id, x, y, width, height })

describe('말풍선 쌓기', () => {
  it('겹치지 않는 말풍선은 그대로 둔다', () => {
    const lifts = stackBubbles([box('a', 0, 100), box('b', 150, 100), box('c', 0, 300)])
    expect([...lifts.values()]).toEqual([0, 0, 0])
  })

  it('가로로 겹치는 말풍선은 위로 쌓아 서로 가리지 않는다', () => {
    const boxes = [box('a', 100, 100), box('b', 130, 100), box('c', 110, 105)]
    const lifts = stackBubbles(boxes)
    const placed = boxes.map((item) => ({ top: item.y - (lifts.get(item.id) ?? 0) - item.height, bottom: item.y - (lifts.get(item.id) ?? 0) }))
    for (const [index, first] of placed.entries()) {
      for (const second of placed.slice(index + 1)) {
        expect(first.bottom <= second.top || second.bottom <= first.top).toBe(true)
      }
    }
    expect(lifts.get('a')).toBe(0)
  })

  it('세로로 멀리 떨어져 겹치지 않으면 옆 말풍선과 가로로 겹쳐도 올리지 않는다', () => {
    expect(stackBubbles([box('a', 100, 100), box('b', 100, 200)]).get('b')).toBe(0)
  })

  it('올라간 말풍선의 원래 자리가 아니라 올라간 자리를 기준으로 겹침을 본다', () => {
    const lifts = stackBubbles([box('a', 100, 100), box('b', 170, 100), box('c', 240, 118)])
    expect(lifts.get('a')).toBe(0)
    expect(lifts.get('b')).toBe(34)
    expect(lifts.get('c')).toBe(0)
  })

  it('위로 쌓으면 무대 위로 넘어갈 때는 아래로 쌓아 모두 보이게 한다', () => {
    const boxes = [box('a', 100, 60), box('b', 110, 60), box('c', 120, 60)]
    const lifts = stackBubbles(boxes)
    const placed = boxes.map((item) => ({ top: item.y - (lifts.get(item.id) ?? 0) - item.height, bottom: item.y - (lifts.get(item.id) ?? 0) }))
    for (const [index, first] of placed.entries()) {
      expect(first.top).toBeGreaterThanOrEqual(0)
      for (const second of placed.slice(index + 1)) {
        expect(first.bottom <= second.top || second.bottom <= first.top).toBe(true)
      }
    }
    expect(lifts.get('a')).toBe(0)
  })
})
