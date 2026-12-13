// Run with a local installation of Playwright. No live services are required.
const { chromium } = require('playwright')
const path = require('node:path')
const assert = require('node:assert/strict')

const root = process.env.GAME_ASSETS || path.join(__dirname, '../app/src/main/assets')
const origin = 'https://appassets.androidplatform.net/'
const key = 'minase.walk.1'
const positions = [
  [2.52, 48, Math.PI / 2],
  [-2.7, 17, -Math.PI / 2],
  [-37.1, -5.1, -Math.PI / 2],
  [-77, -10, 0],
  [29, 32.1, 0],
  [16, -45.6, Math.PI],
  [0, -64.8, 0],
]
async function run() {
  const browser = await chromium.launch({
    headless: true,
    executablePath: process.env.CHROME,
    args: ['--enable-unsafe-swiftshader', '--use-gl=angle', '--use-angle=swiftshader'],
  })
  try {
    const page = await browser.newPage({
      viewport: { width: 844, height: 390 },
      locale: 'ja-JP',
      hasTouch: true,
      isMobile: true,
    })
    const errors = []
    page.setDefaultTimeout(100000)
    page.on('pageerror', (e) => {
      errors.push(e.message)
      console.error(e)
    })
    page.on('console', (m) => {
      if (m.type() === 'error') {
        errors.push(m.text())
        console.error(m.text())
      }
    })
    await page.route('**/*', (route) => {
      const url = route.request().url()
      assert.ok(url.startsWith(origin))
      const file = url.slice(origin.length)
      assert.match(file, /^(art\/)?[A-Za-z0-9_-]+\.[a-z0-9]+$/)
      return route.fulfill({
        path: path.join(root, file),
        contentType: file.endsWith('.mjs') ? 'text/javascript' : undefined,
      })
    })
    const shot = async (name) => {
      if (process.env.CAPTURES)
        await page.screenshot({ path: path.join(process.env.CAPTURES, name + '.jpg'), quality: 93 })
    }
    const tap = async (selector) => page.locator(selector).first().tap()
    const saved = () => page.evaluate((k) => JSON.parse(localStorage.getItem(k)), key)
    await page.addInitScript((key) => {
      const next = localStorage.getItem('approach')
      if (next) {
        localStorage.setItem(key, next)
        localStorage.removeItem('approach')
      }
    }, key)
    await page.goto(origin + 'index.html')
    await page.waitForSelector('#hud')
    await shot('start-mobile')
    // Emulate two fingers, then cancel the look gesture independently.
    await page.evaluate(async () => {
      const control = document.getElementById('world')
      const fire = (type, id, x, y) =>
        control.dispatchEvent(
          new PointerEvent(type, { pointerId: id, clientX: x, clientY: y, pointerType: 'touch' }),
        )
      // Synthetic events have no browser pointer stream to capture.
      control.setPointerCapture = () => {}
      fire('pointerdown', 1, 125, 317)
      fire('pointerdown', 2, 600, 164)
      fire('pointermove', 1, 125, 266)
      fire('pointermove', 2, 661, 155)
      await new Promise((r) => requestAnimationFrame(() => requestAnimationFrame(r)))
      fire('pointercancel', 2, 661, 155)
      fire('pointerup', 1, 125, 266)
      window.suspendGame()
    })
    const moved = await saved()
    assert.ok(moved.p.z < 58 && moved.p.yaw > 0.15)
    await tap('#map')
    await shot('map-mobile')
    await tap('#locations [data-i="3"]')
    assert.equal((await saved()).target, 3)
    await tap('#book')
    assert.equal(await page.locator('#folders button:disabled').count(), 7)
    await page.keyboard.press('Escape')
    console.log('PASS movement, look, map and journal')
    // Test restore at each reachable approach. Continuous paths are covered by town.test.mjs.
    for (const index of [6, 2, 1, 3, 5, 4, 0, 6]) {
      const [x, z, yaw] = positions[index]
      await page.evaluate(
        ({ p, key }) => {
          const state = JSON.parse(localStorage.getItem(key))
          state.p = p
          localStorage.setItem('approach', JSON.stringify(state))
        },
        { p: { x, z, yaw, pitch: -0.18 }, key },
      )
      await page.reload()
      await page.waitForSelector('#hud')
      await tap('#inspect')
      const state = await saved()
      if (index === 6 && !state.finished) {
        assert.equal(state.found.length, 0)
        assert.ok(await page.locator('#chart').isVisible())
      } else if (index === 6) {
        assert.ok(state.finished)
        assert.equal(state.found.length, 6)
        assert.equal(await page.locator('article details').count(), 15)
        await shot('ending')
      } else {
        assert.ok(state.found.includes(index))
        assert.equal(await page.locator('article details').count(), [8, 7, 7, 9, 9, 6][index])
        await tap('article summary')
        assert.ok((await page.locator('article details[open] pre').innerText()).trim())
        await shot('folder-' + index)
      }
      console.log('PASS site', index, 'found', state.found.length, 'end', state.finished)
      assert.ok(await page.evaluate(() => window.closePanel()))
      assert.equal(await page.evaluate(() => window.closePanel()), false)
    }
    await tap('#book')
    assert.equal(await page.locator('#folders button:disabled').count(), 0)
    assert.deepEqual(errors, [])
  } finally {
    await browser.close()
  }
}
run().catch((e) => {
  console.error(e)
  process.exitCode = 1
})
