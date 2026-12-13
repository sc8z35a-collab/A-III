import { height, streets, lanes, banks } from './town.mjs'
import { COVER, BOARD, SPEED } from './materials.mjs'
import { pi, UP } from './mesh.mjs'

const street = 108,
  cracked = 109,
  tactile = 110,
  curb = 111,
  paving = 112,
  grate = 116

export function roadwork(k) {
  const { q, patch, beam, box, walk, contact, frame } = k
  const paint = 0xe6deca
  const asphalt = 0xf5eddf
  function line(x, z, w, d, offset = 0.161, color = paint) {
    patch(x, z, w, d, 17, color, 1.8, offset, 1.2)
  }
  for (const z of streets) {
    const main = banks.includes(z)
    const x = main ? -7 : 20,
      w = main ? 174 : 112
    patch(x, z, w, main ? 6.85 : 5.3, street, asphalt, 2.22, 0.094, 1)
    for (let i = 0; i < 8; i++) {
      const X = x - w * 0.45 + i * w * 0.12
      patch(X, z + Math.cos(i * 7), 1.22 + i * 0.235, 1.33, cracked, 0xdbd6c9, 2.56, 0.105, 0.88)
    }
    for (const side of [-1, 1]) {
      if (main) {
        line(x, z + side * 2.75, w, 0.104, 0.112)
        patch(x, z + side * 3.23, w, 0.44, curb, 0xb5b3a8, 1.6, 0.12)
      }
      for (let i = 0; i < 4; i++) line(side * (3.72 + 0.72 * i), z, 0.38, 4.8, 0.178)
    }
  }
  for (const x of lanes) {
    if (x === 0) continue
    patch(
      x,
      1,
      x === 55 ? 3.4 : 4.75,
      155,
      x === 55 ? 102 : street,
      x === 55 ? 0xd8c7a9 : asphalt,
      2.1,
      0.135,
      1,
    )
    for (const z of streets.slice(0, -1)) {
      if (x !== 55) line(x, z + 4, 2.9, 0.19)
    }
  }
  patch(0, 7, 6.46, 147, street, asphalt, 2.55, 0.138, 1)
  for (const s of [-1, 1]) {
    for (const [a, b] of [
      [-66, -50.5],
      [-43.5, -11.5],
      [-4.5, 30.5],
      [37.5, 66.5],
      [73.5, 80],
    ]) {
      const mid = (b + a) * 0.5,
        d = b - a
      line(s * 2.9, mid, 0.125, d)
      patch(s * 3.14, mid, 0.22, d, curb, 0x959287, 1, 0.154)
      patch(s * 4.72, mid, 2.99, d, paving, 0xbdb9b3, 1.45, 0.211, 1)
      for (let j = a; j < b - 0.01; j += 1.5) {
        const len = Math.min(1.49, b - j - 0.007)
        const h0 = height(s * 3.3, j),
          h1 = height(s * 3.3, j + len)
        const p = [s * 3.3, h0 + 0.236, j],
          r = [s * 3.3, h1 + 0.236, j + len]
        q([s * 3.3, h0 + 0.1, j], [s * 3.3, h1 + 0.1, j + len], r, p, curb, 0x989491, 1, 0.5, [0, 0.4, 0.7])
        q(p, r, [s * 3.49, h1 + 0.236, j + len], [s * 3.49, h0 + 0.236, j], curb, 0xd6d3c9, 1, 0.14, UP)
        if (Math.round((j - a) / 1.5) % 4 === 1)
          patch(s * 3.13, j + 0.5, 0.235, 0.53, grate, 0xe3dbd4, 0.55, 0.176, 0.6)
      }
      for (const end of [a + 0.36, b - 0.36])
        patch(s * 3.96, end, 1.12, 0.34, tactile, 0xffeecc, 0.35, 0.235, 0.36)
    }
  }
  for (let j = -60; j < 75; j += 6.9) {
    if (streets.every((z) => Math.abs(z - j) > 7)) line(0, j, 0.103, 2.64, 0.158, 0xe7e1cd)
  }
  for (const z of [-47, -8, 34, 70]) {
    for (const side of [-1, 1]) {
      for (let j = 0; j < 9; j++) line((j - 4) * 0.677, z + side * 4.79, 0.385, 2.04, 0.171)
      line(-side * 1.37, z + side * 6.68, 2.72, 0.195, 0.164)
    }
    const x = 1.86,
      Z = z + 10
    const pt = (u, v) => [x + u, height(x + u, Z + v) + 0.177, Z + v]
    q(pt(-0.365, 0.365), pt(0.365, 0.365), pt(0.365, -0.365), pt(-0.365, -0.365), COVER)
  }
  // Telephone poles, crossarms, ceramic insulators, transformer cans and sagging cables.
  function row(points) {
    let prev = null
    for (const [x, z] of points) {
      const h = height(x, z)
      const f = frame(x, h, z)
      const p = f.pt
      const arms = []
      beam(p(0, -0.22, 0), p(0, 9.75, 0), 0.168, 48, 0xa7a294, 9, 0.67)
      for (const y of [5.85, 7.8, 9.23]) {
        f.box(0, y, 0, y === 5.85 ? 1.06 : 2.26, 0.082, 0.099, 76, 0x67686a)
        for (const a of [-1, 1]) {
          const l = y === 5.85 ? 0.44 : 0.98
          f.box(a * l, y + 0.064, 0, 0.094, 0.23, 0.1, 45, 0x999c98)
          arms.push(p(a * l, y + 0.295, 0))
          if (y > 6) beam(p(0, y - 0.71, 0), p(a * 0.77, y, 0), 0.024, 76, 0xa7a8a8)
        }
      }
      beam(p(0.39, 6.4, 0), p(0.39, 7.46, 0), 0.27, 48, 0x9d9e96, 10)
      f.box(0.36, 6.23, 0, 0.82, 0.1, 0.37, 76)
      for (const y of [1.17, 1.68, 3.86, 5.37, 6, 7.53])
        beam(p(0, y, 0), p(0, y + 0.075, 0), 0.171 - y * 0.004, 46, 0x888478, 8)
      for (let j = 0; j < 4; j++)
        beam(p(0, 0.4 + j * 0.18, 0), p(0, 0.49 + j * 0.18, 0), 0.177, 45, 0xd29340, 8)
      if (x > 0) {
        beam(p(0, 5.1, 0), p(-1.71, 5.48, 0), 0.053, 48, 0x7b8284)
        f.box(-1.83, 5.31, 0, 0.68, 0.15, 0.28, 48, 0x848989)
        f.box(-1.85, 5.26, 0, 0.56, 0.065, 0.235, 45)
      }
      if (prev) {
        for (let j = 0; j < arms.length; j++) {
          let from = prev[j]
          for (let seg = 1; seg <= 8; seg++) {
            const t = seg / 8
            const to = from.map(
              (v, i) =>
                prev[j][i] * (1 - t) + arms[j][i] * t - (i === 1 ? (2.2 + j * 0.17) * t * (1 - t) : 0),
            )
            beam(from, to, j === 0 ? 0.021 : 0.012, 46, 0x524d49, 3)
            from = to
          }
        }
      }
      walk.add(x, z, 0.31, 0.31)
      contact(x, z, 0.66, 0.66)
      prev = arms
    }
  }
  row([-62, -41, -21, 1, 23, 44, 63, 84].map((z) => [3.68, z]))
  row([-55, -30, -1, 24, 52, 76].map((z) => [-27.1, z]))
  row([-88, -69, -44, -27, -6, 13, 28, 47, 70].map((x) => [x, -12.35]))
  for (const z of [27, -15, -54]) {
    const f = frame(-3.68, height(-3.68, z), z)
    f.box(0, 0, 0, 0.085, 3.3, 0.085, 48)
    f.face(0, 2.73, 0.061, 0.64, 0.64, SPEED)
    f.face(0, 2, 0.06, 0.61, 0.53, BOARD)
    walk.add(-3.68, z, 0.1, 0.1)
  }
  box(-3.87, height(-3.87, 13), 13, 0.1, 5.12, 0.1, 76)
  box(-2.3, height(-3.87, 13) + 4.69, 13, 3.18, 0.112, 0.11, 76)
  k.face(-1.8, height(-3.87, 13) + 4.26, 13.09, 2.69, 1.05, BOARD)
}
