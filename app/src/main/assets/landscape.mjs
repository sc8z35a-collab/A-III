import { height, river, banks, houseAt } from './town.mjs'
import { WATER, TREE } from './renderer.mjs'
import { pi, UP } from './mesh.mjs'

export function landscape(k) {
  const { q, pick, rand, beam, patch, walk, tree, shrub, grass } = k
  // Curved banks and the two bridge decks meet the same analytic height field.
  const bank = (side, b, z, drop = 0) => {
    const x = river(z) + side * b
    return [x, height(x, z) - drop, z]
  }
  const level = (z) => height(river(z), z) - 1.52
  for (let z = -104; z < 104; z += 2) {
    q(
      [river(z) - 6.6, level(z), z],
      [river(z) + 6.6, level(z), z],
      [river(z + 2) + 6.6, level(z + 2), z + 2],
      [river(z + 2) - 6.6, level(z + 2), z + 2],
      WATER,
      0xffffff,
      2.2,
      0.34,
      UP,
      0,
      -z * 0.17,
    )
    for (const side of [-1, 1]) {
      const section = (a, b, h1, h2, id, col, s) => {
        const v = bank(side, a, z, h1),
          w = bank(side, b, z, h2)
        q(
          v,
          w,
          bank(side, b, z + 2, h2),
          bank(side, a, z + 2, h1),
          id,
          col,
          Math.hypot(a - b, h1 - h2) / s,
          2 / s,
          [side * -0.62, 0.78, 0],
          0,
          -(z + 2) / s,
        )
      }
      section(4, 6.7, 2.07, 1.28, z % 10 ? 97 : 95, 0xb0b395, 1.6)
      section(6.7, 7.5, 1.28, 1.03, pick([55, 28, 6, 59, 27, 96]), 0xb1b296, 1.5)
      section(7.5, 8.9, 1.03, 0, z < 13 ? 30 : 56, 0xe1dbba, 2.3)
      const stop = side > 0 ? 109 : -112
      const begin = river(z) + side * 8.9
      const count = Math.ceil(Math.abs(stop - begin) / 2)
      function point(j, Z) {
        const X = river(Z) + side * 8.9
        const x = X + (stop - X) * (j / count)
        return [x, height(x, Z), Z]
      }
      for (let j = 0; j < count; j++) {
        const a = point(j, z),
          b = point(j + 1, z),
          c = point(j + 1, z + 2),
          d = point(j, z + 2)
        const x = a[0]
        let t = 99,
          col = 0xb0a77e
        if (x > -36 && x < 42 && z < 78 && z > -72) {
          t = 12
          col = 0xa8a39b
        }
        if (x > 43 || x < -66 || z < -75 || z > 78) {
          t = 0
          col = 0xbaba8d
        }
        if (j < 2) {
          t = 8
          col = 0xaba684
        }
        q(a, b, c, d, t, col, 0.8, 0.8, UP, j * 0.8, -(z + 2) * 0.4)
      }
      if (!banks.some((b) => Math.abs(z - b) < 5)) {
        const p = bank(side, 9.16, z),
          r = bank(side, 9.16, z + 2)
        beam(p, [p[0], p[1] + 0.9, z], 0.067, 37, 0x99958b)
        for (const h of [0.48, 0.85]) beam([p[0], p[1] + h, z], [r[0], r[1] + h, z + 2], 0.04, 48, 0x6b6d66)
        if (z % 4 === 0) {
          const [x, y] = bank(side, 5.4 + rand() * 1.3, z)
          const s = 0.3 + rand() * 0.65
          k.frame(x, level(z), z, rand() * pi).box(
            0,
            -0.46,
            0,
            s,
            0.5 + rand() * 0.26,
            s * 0.71,
            pick([9, 10, 14, 29, 31, 32, 35, 90, 91, 92, 97, 93, 33, 11]),
            0xb3b5a4,
          )
          if (z % 12 === 0)
            q(
              [x - 1, level(z) + 0.031, z],
              [x, level(z) + 0.031, z],
              [x, level(z - 1) + 0.031, z - 1],
              [x - 1, level(z - 1) + 0.031, z - 1],
              54,
            )
        }
        if (z % 10 === 0) tree(p[0] + side * 2, z, 6.8 + rand() * 4, pick([0, 3, 3, 4]))
        else grass(p[0] + side * 0.65, z, 0.7)
      }
    }
  }
  for (const b of banks)
    for (const z of [b - 3.55, b + 3.55]) {
      const h = b === -8 ? 60 : 44
      for (let i = -12; i <= 12; i++) {
        const x = river(b) + i,
          y = height(x, z)
        if (i % 2 === 0) {
          k.box(x, y - 0.42, z, 0.2, 1.66, 0.27, h, 0xbe9076)
          k.box(x, y + 1.23, z, 0.245, 0.07, 0.32, 75, 0xb8ac89)
        }
        if (i === 12) continue
        for (const v of [-0.23, 0.33, 0.96])
          beam([x, y + v, z], [x + 1, height(x + 1, z) + v, z], v < 0 ? 0.39 : 0.095, h, 0xc4a088, 4)
        for (let j = 0; j < 3; j++) k.box(x + (j + 0.5) / 3, y + 0.3, z, 0.054, 0.65, 0.054, h, 0xe9b9a0)
      }
      walk.add(river(b), z, 24, 0.2)
    }
  // Terraced fields, planted furrows and uncultivated corners.
  for (let z = -61, i = 0; z < 68; z += 13, i++) {
    if ([34, -8, -47].some((s) => Math.abs(z - s) < 8)) continue
    for (const [x, w] of [
      [46, 12],
      [62, 10],
      [75, 12],
    ]) {
      if (x < 70 && houseAt(x < 55 ? 47.6 : 62.1, z, 5.8)) continue
      const t = pick([1, 2, 18, 19, 23, 7, 8, 58, 99, 102, 103, 105, 106, 107])
      patch(x, z, w, 10, t, 0xc4b796, 2.1, 0.076, 1)
      for (let j = 0; j < 10; j++) {
        const Z = z - 4.6 + j
        patch(x, Z, w - 0.3, 0.58, [2, 4, 18, 58, 23, 26][i % 6], 0xb2b294, 1.48, 0.105, 1)
        if (i % 6 !== 0)
          for (let a = 0; a < w; a += 1.3) grass(x - w / 2 + a + 0.5, Z, 0.45 + rand() * 0.26)
      }
    }
  }
  for (let i = 0; i < 275; i++) {
    const x = rand() < 0.5 ? 80 + rand() * 26 : -110 + rand() * 21,
      z = rand() * 196 - 98
    if ((banks.every((b) => Math.abs(b - z) > 4) || x > 82 || x < -95) && !houseAt(x, z, 3))
      tree(x, z, 6 + rand() * 11, pick([0, 1, 1, 1, 2, 4]), true)
  }
  for (const z of [-87, 85])
    for (let i = 0; i < 103; i++) {
      const x = rand() * 205 - 105
      if (Math.abs(x - river(z)) > 7)
        tree(x, z + (rand() - 0.5) * 10, 6 + rand() * 12, pick([0, 1, 1, 2, 4]), true)
    }
  for (let i = 0; i < 95; i++) {
    const z = rand() * 149 - 74
    if (banks.every((b) => Math.abs(z - b) > 5))
      shrub(river(z) + (rand() < 0.5 ? 1 : -1) * (9.7 + rand()), z, 0.5 + rand())
  }
  // Four independent mountain ranges. Detail diminishes with distance.
  for (let j = 0; j < 4; j++) {
    const n = 324,
      rad = 121 + j * 54
    function mountain(i, k) {
      const a = (i / n) * 2 * pi
      const r = rad + k * 33 + 12 * Math.cos(7 * a + 1.4 * j)
      const h =
        8 +
        10 * j +
        8 * Math.sin(5 * a + 3 * j) +
        4 * Math.cos(13 * a + j) +
        2 * Math.cos(30 * a) +
        Math.sin(59 * a) +
        0.75 * Math.sin(103 * a + j) +
        0.47 * Math.sin(140 * a)
      return [
        Math.sin(a) * r,
        k === 0 ? -14 : h * (0.65 * k + 0.41) + Math.sin(4 * a + k) * 3,
        Math.cos(a) * r,
      ]
    }
    for (let i = 0; i < n; i++) {
      for (let k = 0; k < 2; k++) {
        const a = mountain(i, k),
          b = mountain(i + 1, k),
          c = mountain(i + 1, k + 1),
          d = mountain(i, k + 1)
        q(a, b, c, d, 4, [0x485a4a, 0x435659, 0x385466, 0x36465a][j], 0.62, 2, [0.18, 0.62, 0.54])
        if (k === 1 && j < 3)
          for (let l = 0; l < 2; l++) {
            const t = l * 0.5,
              x = d[0] + (c[0] - d[0]) * t,
              z = d[2] + (c[2] - d[2]) * t
            const h = 4 + rand() * 6
            kFar(x, d[1] * (1 - t) + c[1] * t - 0.9, z, h)
          }
      }
    }
  }
  function kFar(x, y, z, h) {
    k.frame(x, y, z, Math.atan2(-x, -z)).face(0, 0, 0, h * 0.81, h, TREE + 1, 0x797f73)
  }
}
