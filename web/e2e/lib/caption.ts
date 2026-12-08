import type { Page } from '@playwright/test'
import { paced } from './pace.ts'

export async function showCaption(page: Page, text: string): Promise<void> {
  await page.evaluate((label) => {
    const id = 'e2e-caption'
    let element = document.getElementById(id)
    if (element === null) {
      element = document.createElement('div')
      element.id = id
      element.style.cssText =
        'position:fixed;left:50%;bottom:24px;transform:translateX(-50%);z-index:99999;padding:10px 18px;border-radius:9999px;' +
        'background:rgba(29,29,31,0.92);color:#fff;font:600 16px/1.2 system-ui,sans-serif;box-shadow:0 4px 16px rgba(0,0,0,.3);pointer-events:none'
      document.body.append(element)
    }
    element.textContent = label
  }, text)
}

export async function captionAndHold(page: Page, text: string, holdMs: number): Promise<void> {
  if (paced) {
    await showCaption(page, text)
    await page.waitForTimeout(holdMs)
  }
}
