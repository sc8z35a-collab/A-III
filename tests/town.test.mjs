import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { start, sites, stops, homes, eyeLevel, river } from '../app/src/main/assets/town.mjs'
import { secondaryLayers, BOARD } from '../app/src/main/assets/materials.mjs'
import { TREE } from '../app/src/main/assets/renderer.mjs'
import { createWorld } from '../app/src/main/assets/world.mjs'
const { geo, walk } = createWorld()
const evidence = JSON.parse(readFileSync(new URL('../app/src/main/assets/evidence.json', import.meta.url)))

test('each original exhibit belongs to exactly one of six folders', () => {
  assert.deepEqual(
    evidence.records.map((e) => e.number),
    Array.from({ length: 46 }, (_, i) => i + 1),
  )
  assert.deepEqual(
    stops.map((s) => evidence.records.filter((e) => e.category === s.group).length),
    [8, 7, 7, 9, 9, 6],
  )
  for (const e of evidence.records) {
    for (const key of [
      'title',
      'advertisedClaim',
      'actualReality',
      'mechanismOfFailure',
      'realDeviceImpact',
      'sourceRef',
      'codeEvidence',
    ])
      assert.ok(e[key])
    assert.ok(evidence.verdict[e.severity])
  }
})

test('mesh and material references are finite', () => {
  for (const cell of geo.cells.values()) {
    assert.equal(cell.count % 4, 0)
    assert.ok(cell.data.every(Number.isFinite))
  }
  assert.ok(Math.max(...geo.materials) <= BOARD && BOARD < 256)
  const used = new Set([...geo.materials].filter((i) => i < TREE).concat(secondaryLayers))
  console.log('Active source textures', used.size, 'of', TREE)
  for (let id = 0; id < TREE; id += 9) {
    assert.ok(Array.from({ length: 9 }, (_, j) => id + j).some((i) => used.has(i)))
    const file = String(id / 9).padStart(2, '0') + '.webp'
    const sheet = readFileSync(new URL('../app/src/main/assets/art/' + file, import.meta.url))
    assert.equal(sheet.toString('ascii', 8, 12), 'WEBP')
  }
  assert.ok(used.size > 195)
})

test('check every route from spawn on foot, respecting collisions and bridge rails', () => {
  const p = { x: Math.round(start.x), z: Math.round(start.z) }
  assert.ok(walk.free(start.x, start.z) && walk.free(p.x, p.z))
  const paths = [p],
    seen = new Set([p.x + ',' + p.z])
  for (const pt of paths) {
    for (const [dx, dz] of [
      [1, 0],
      [0, 1],
      [-1, 0],
      [0, -1],
    ]) {
      const x = pt.x + dx,
        z = pt.z + dz,
        key = x + ',' + z
      if (seen.has(key)) continue
      const next = { ...pt }
      walk.move(next, dx, dz)
      if (Math.hypot(next.x - x, next.z - z) > 0.01) continue
      seen.add(key)
      paths.push({ x, z })
    }
  }
  for (const h of homes) {
    const door = { x: h.x + h.face * 4.7, z: h.z }
    assert.ok(
      paths.some((p) => Math.hypot(door.x - p.x, door.z - p.z) < 1.1),
      JSON.stringify(h),
    )
  }
  for (const s of sites) {
    assert.ok(
      paths.some((p) => Math.hypot(s.x - p.x, s.z - p.z) < 2 && walk.visible(p, s)),
      s.name,
    )
  }
  assert.equal(walk.free(river(0), 0), false)
  for (const z of [-8, 34]) assert.ok(walk.free(river(z), z))
})

test('each residence is open from the front, level inside, with solid back and side walls', () => {
  assert.equal(homes.length, 24)
  for (const h of homes) {
    const p = { x: h.x + h.face * 5.25, z: h.z }
    assert.ok(walk.free(p.x, p.z))
    for (let i = 0; i < 53; i++) {
      const y = eyeLevel(p.x, p.z)
      walk.move(p, -0.1 * h.face, 0)
      assert.ok(Math.abs(eyeLevel(p.x, p.z) - y) < 0.072)
    }
    assert.ok(Math.abs(p.x - h.x) < 0.1, JSON.stringify(h))
    assert.ok(eyeLevel(p.x, p.z) > h.y + 2)
    for (const [dx, dz] of [
      [-8 * h.face, 0],
      [0, -9],
      [0, 9],
    ]) {
      const a = { ...p }
      walk.move(a, dx, dz)
      assert.ok(Math.abs(a.x - h.x) < 3.55 && Math.abs(a.z - h.z) < 4.23)
    }
  }
})
