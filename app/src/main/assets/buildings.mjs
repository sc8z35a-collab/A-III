import { height, sites, houseAt } from './town.mjs'
import { SIGN, GLASS } from './renderer.mjs'
import { CLOCK, BOARD, FAN, POSTER, BANNER, VEND, STONE, ARCHIVE } from './materials.mjs'
import { pi } from './mesh.mjs'

const wood = 0xa38368,
  eaves = 0x5c524c,
  steel = 0x827e71
const plaster = [0xf2ead2, 0xe1d7c4, 0xf4ead7, 0xbdb9ab, 0xe8d6b3, 0xcdd2c5]

export function buildings(k) {
  const { frame, q, pick, rand, beam, grass, tree, patch, shrub, walk, contact } = k
  function roof(f, h, w, d, tint, style = 0) {
    const a = w * 0.5 + 0.57,
      b = d * 0.5 + 0.74
    const rise = d * (style === 2 ? 0.38 : 0.215)
    const hip = style ? Math.min(a * 0.73, b * 0.73) : 0
    const p = f.pt
    const mat = style === 2 ? 73 : 74
    const top = h + rise
    for (const side of [-1, 1]) {
      const A = p(-a * side, h, b * side),
        B = p(a * side, h, b * side)
      const C = p((a - hip) * side, top, 0),
        D = p(-(a - hip) * side, top, 0)
      q(A, B, C, D, mat, tint, w * 0.83, b * 0.79, null, 0, 0, 0.8)
      f.box(0, h - 0.148, b * side, a * 2, 0.156, 0.14, 46, eaves)
      f.box(0, h - 0.12, b * side * 0.89, a * 2, 0.12, b * 0.22, 46, 0x786858)
      beam(A, B, 0.092, 74, tint, 6)
      if (hip) {
        q(B, p(a * side, h, -b * side), C, C, mat, tint, b * 1.6, b * 0.83)
        for (const e of [b, -b]) beam(p(a * side, h, e), C, 0.09, mat, tint)
      } else {
        const edge = side * (a - 0.6)
        q(
          p(edge, h - 0.16, b * side),
          p(edge, h - 0.16, -b * side),
          p(edge, top, 0),
          p(edge, top, 0),
          45,
          0xb4a690,
          w / 3,
          1,
        )
        for (const e of [b, -b]) beam(p(a * side, h, e), C, 0.105, 46, wood)
        f.box(edge, h - 0.09, 0, 0.13, 0.17, b * 1.96, 46, wood)
      }
      if (!style)
        for (let u = -a; u < a; u += 0.41) {
          beam(p(u, h, b * side), p(u, top, 0), 0.055, 48, tint, 4)
        }
    }
    f.box(0, top - 0.06, 0, (a - hip) * 2 + 0.28, 0.21, 0.26, 48, tint)
  }
  function panes(f, u, y, z, w, h, trim, rails = false) {
    const { box, face } = f
    const col = trim === 46 ? wood : 0xa3a298
    box(u, y, z, w + 0.16, h + 0.16, 0.14, trim, col)
    face(
      u,
      y + 0.065,
      z + 0.078,
      w,
      h,
      rand() < 0.52 ? pick([117, 118, 78, 80, 77]) : GLASS,
      pick([0x868a88, 0x717470, 0x8c8e86, 0x737677]),
    )
    box(u, y + 0.01, z + 0.092, w + 0.25, 0.082, 0.25, trim, col)
    box(u, y + h + 0.15, z + 0.13, w + 0.28, 0.082, 0.39, trim, 0x7f7567)
    box(u, y + 0.06, z + 0.095, 0.048, h, 0.065, trim, col)
    if (rails) {
      box(u, y - 0.05, z + 0.38, w + 0.52, 0.18, 0.81, 48, 0xada79a)
      box(u, y + 0.83, z + 0.78, w + 0.52, 0.068, 0.068, trim, col)
      for (let i = -w / 2 - 0.2; i <= w / 2 + 0.22; i += 0.229)
        box(u + i, y + 0.08, z + 0.78, 0.029, 0.76, 0.032, trim, col)
    }
  }
  function planters(f, u, z, n = 2) {
    for (let i = 0; i < n; i++) {
      const [x, , Z] = f.pt(u + 0.44 * i, 0, z),
        h = height(x, Z)
      k.box(x, h + 0.14, Z, 0.398, 0.29, 0.38, pick([49, 42, 44, 98]), 0x958578)
      k.box(x, h + 0.42, Z, 0.346, 0.035, 0.34, 2)
      const id = pick([4, 18, 19, 20, 21, 22, 99, 100, 101, 104])
      for (let s = 0; s < 3; s++) {
        const p = frame(x, h + 0.44, Z, (s * pi) / 3)
        p.face(0, 0, 0, 0.385, 0.235, id, 0xd4d6ae, 1, 1, 0.6)
      }
      grass(x, Z, 0.72)
    }
  }
  function house(x, z, w, d, turn, shop = -1, modern = false, levels = 2, remote = false) {
    const y = height(x, z) + 0.23,
      h = levels * 2.88 + 0.13 + rand() * 0.37
    const f = frame(x, y, z, turn),
      { pt, face, box, block } = f
    const v = d / 2
    block(0, 0, w, d, true)
    const sideways = Math.abs(Math.sin(turn)) > 0.8
    contact(x, z, (sideways ? d : w) * 1.19, (sideways ? w : d) * 1.19, 0.85)
    const wall = shop === 6 ? 119 : modern ? pick([45, 48, 113, 119, 44]) : pick([17, 45, 45, 44])
    const trim = modern ? 121 : 46
    const col = pick(plaster)
    box(0, -1.25, 0, w + 0.12, 1.62, d + 0.12, pick([36, 41, 48, 56, 111]), 0x9e9990)
    box(
      0,
      0.25,
      0,
      w,
      h - 0.25,
      d,
      shop === 2 ? 49 : wall,
      shop === 2 ? 0xebddce : col,
      modern ? 2.5 : 3.35,
      0.74,
    )
    if (!modern) {
      roof(f, h, w, d, pick([0x666565, 0x6c7277, 0x525661, 0x4d5052, 0x835d4a]), rand() < 0.37 ? 1 : 0)
      for (const u of [-1, 1]) box(u * (w / 2 - 0.08), 0.12, 0, 0.188, h - 0.12, d + 0.15, 46, wood)
      for (const H of [0.29, 2.72, h - 0.24]) box(0, H, 0, w + 0.18, 0.18, d + 0.16, 46, wood)
    } else {
      box(0, h, 0, w + 0.42, 0.25, d + 0.44, 48, 0xc1bdb1)
      box(0.19 * w, h + 0.22, -0.23 * d, w * 0.39, 0.59, d * 0.35, 72, 0xada797)
      box(0, 2.82, 0, w + 0.2, 0.18, d + 0.22, 113, 0xb9afa1)
    }
    // Rear and side walls remain visible from the farm lanes.
    const back = frame(x, y, z, turn + pi)
    for (const s of [-1, 1]) {
      for (let floor = 0; floor < levels; floor++) {
        const u = s * w * 0.252,
          h = 0.83 + floor * 2.92
        back.face(u, h, v + 0.025, w * 0.256, 1.14, 118, 0x848787)
        back.box(u, h - 0.056, v + 0.08, w * 0.276, 0.075, 0.19, 46, 0x837666)
        back.box(u, h + 1.17, v + 0.08, w * 0.286, 0.09, 0.235, 48, 0x948c80)
      }
    }
    back.box(0, 1.25, v + 0.104, 0.48, 0.7, 0.21, 121, 0xb0b1aa)
    back.face(0, 1.3, v + 0.22, 0.415, 0.544, 124)
    if (remote) {
      for (const s of [-1, 1])
        for (let j = 0; j < levels; j++)
          face(s * w * 0.24, 0.7 + j * 2.88, v + 0.103, w * 0.32, 1.44, 118, 0x737779)
      return
    }
    const hasShop = shop >= 0
    for (let j = hasShop ? 1 : 0; j < levels; j++) {
      const count = w > 8 ? 3 : 2
      for (let i = 0; i < count; i++) {
        const u = ((i - (count - 1) * 0.5) * (w - 0.57)) / count
        if (j === 0 && i === 0) {
          box(u, 0.1, v + 0.09, 1.44, 2.26, 0.145, 46, wood)
          face(u, 0.65, v + 0.17, 1.18, 1.5, 78, 0x999591)
          box(u, -0.45, v + 0.4, 1.75, 0.64, 0.81, 48)
          box(u, 2.39, v + 0.29, 2.05, 0.11, 0.77, 46, wood)
          for (let bar = 0; bar < 6; bar++) box(u - 0.5 + bar * 0.2, 0.33, v + 0.18, 0.038, 1.92, 0.04, 46)
        } else
          panes(
            f,
            u,
            j * 2.89 + 0.63,
            v + 0.04,
            ((w - 0.84) / count) * 0.78,
            1.39,
            trim,
            !!j && rand() < 0.48,
          )
      }
    }
    for (const s of [-1, 1]) {
      const [X, , Z] = pt(s * w * 0.5, 0, 0)
      const side = frame(X, y, Z, turn + s * pi * 0.5)
      for (let j = 0; j < levels; j++)
        for (const u of [-0.257 * d, 0.236 * d]) {
          side.face(u, 0.81 + 2.93 * j, 0.016, d * 0.26, 1.25, 118, 0x7e8582)
          side.box(u, 0.74 + 2.93 * j, 0.075, d * 0.26 + 0.16, 0.081, 0.22, trim, 0x949589)
        }
      beam(
        pt(s * (w * 0.5 - 0.18), -0.22, v + 0.175),
        pt(s * (w * 0.5 - 0.18), h, v + 0.175),
        0.057,
        48,
        steel,
        5,
      )
    }
    if (hasShop) {
      const board = shop === 0 ? 0x364d5a : pick([0x8e4839, 0x526653, 0x414443, 0xb08040, 0x454e58])
      const split = shop > 4 && rand() < 0.28
      box(0, 0.17, v + 0.09, w - 0.47, 2.36, 0.19, 46, 0x756355)
      if (split) {
        face(0, 0.15, v + 0.195, w - 0.7, 2.24, 125, 0xc1beb2, 2, 5)
      } else {
        const n = Math.round(w / 1.09)
        for (let i = 0; i < n; i++) {
          const W = (w - 0.69) / n,
            U = (i - (n - 1) * 0.5) * W
          face(U, 0.37, v + 0.205, W - 0.055, 1.99, GLASS, 0x939990)
          box(U - W / 2, 0.17, v + 0.22, 0.071, 2.26, 0.096, trim, steel)
          if (i !== 2) box(U, 0.29, v + 0.21, W - 0.04, 0.46, 0.075, 120, 0x766759)
        }
        box(0, 1.94, v + 0.24, w - 0.64, 0.067, 0.095, trim, steel)
        box(0, 0.19, v + 0.32, w - 0.4, 0.097, 0.51, 48, 0x827c73)
        face(w * 0.31, 0.86, v + 0.25, 0.59, 0.81, POSTER)
        face(w * 0.21, 0.86, v + 0.25, 0.52, 0.75, 53, 0xc7af91)
      }
      box(0, 2.64, v + 0.17, w - 0.19, 0.947, 0.21, 46)
      face(0, 2.68, v + 0.289, w - 0.4, 0.875, SIGN + shop)
      const a = w * 0.49
      q(
        pt(-a, 2.22, v + 1.33),
        pt(a, 2.22, v + 1.33),
        pt(a, 2.68, v + 0.16),
        pt(-a, 2.68, v + 0.16),
        45,
        board,
        w,
        1,
      )
      box(0, 2.04, v + 1.32, w * 0.98, 0.214, 0.054, 45, board)
      for (let i = 0; i < 5; i++) {
        const u = (i - 2) * w * 0.229
        beam(pt(u, 2.2, v + 1.32), pt(u, 2.61, v + 0.07), 0.032, 48, steel)
      }
      if (shop === 0 || shop === 3 || shop === 8 || shop === 12) {
        const U = w * 0.42
        box(U, -0.66, v + 0.73, 0.94, 0.83, 0.8, 48, 0x807c72)
        box(U, 0.108, v + 0.73, 0.91, 1.86, 0.78, 45, 0xebe8db)
        const [vx, , vz] = pt(U, 0, v + 0.73)
        contact(vx, vz, 1.16, 1.16, 0.76)
        face(U, 0.13, v + 1.13, 0.88, 1.82, VEND)
        block(U, v + 0.73, 0.94, 0.79)
      } else if (shop % 2 === 0) {
        const u = -w * 0.43
        box(u, 0.01, v + 1.12, 0.045, 2.75, 0.045, 48)
        face(u + 0.25, 0.61, v + 1.12, 0.47, 1.78, BANNER)
      }
      planters(f, -w * 0.38, v + 0.65, 3)
    }
    if (!hasShop || shop % 2) {
      const u = w * 0.34
      box(u, 0.01, v + 0.306, 0.84, 0.28, 0.42, 48, 0x7a766e)
      box(u, 0.27, v + 0.306, 0.94, 0.662, 0.522, 45, 0xd7d1c3)
      face(u + 0.115, 0.31, v + 0.58, 0.56, 0.56, FAN)
      box(u - 0.294, 0.397, v + 0.58, 0.21, 0.33, 0.03, 79, 0xded8cb)
    }
    if (hasShop) {
      // Utility cupboard, tile returns and an enamel address plaque.
      const u = -w * 0.5 + 0.26
      box(u, 1.09, v + 0.235, 0.36, 0.48, 0.126, 121, 0xa2998c)
      face(u, 1.125, v + 0.305, 0.32, 0.41, 124, 0xb3afa1)
      face(-u, 1.6, v + 0.245, 0.3, 0.138, BOARD)
      if (modern)
        for (const s of [-1, 1])
          box(
            s * (w * 0.5 - 0.104),
            0.16,
            v + 0.126,
            0.21,
            2.48,
            0.195,
            shop === 1 ? 50 : 57,
            0x878a7d,
            0.95,
          )
      if (shop !== 0) face(w * 0.079, 0.95, v + 0.28, 0.39, 0.635, 52)
    }
    if (!modern && rand() > 0.5) {
      const u = -w * 0.23
      beam(pt(u, h + 1.1, 0), pt(u, h + 3.8, 0), 0.025, 48)
      for (let i = 0; i < 6; i++)
        beam(pt(u - 0.51, h + 3.65, i * 0.15), pt(u + 0.51, h + 3.65, i * 0.15), 0.012, 48)
      beam(pt(u, h + 3.65, 0), pt(u, h + 3.65, 0.8), 0.025, 48)
    }
  }
  // Irregular gaps in the main street open onto gardens, alleys and side roads.
  for (const side of [-1, 1]) {
    const plots =
      side > 0
        ? [
            [60, 5],
            [48, 0],
            [22, 7],
            [11, -1],
            [-0.9, 8],
            [-17, 11],
            [-31, -1],
            [-39, 10],
            [-56, -1],
          ]
        : [
            [60, -1],
            [49, 9],
            [40.8, 6],
            [17, 1],
            [5, 14],
            [-18, 12],
            [-29, 13],
            [-39, -1],
            [-59, 15],
          ]
    for (const [z, shop] of plots) {
      const w = shop === 0 ? 9.7 : shop === 6 ? 6.75 : 7 + rand() * 1.4
      const d = 7 + rand() * 2
      const x = side * (6.1 + d / 2 + rand() * 0.65)
      if (!houseAt(x, z))
        house(
          x,
          z,
          w,
          d,
          (-side * pi) / 2,
          shop,
          [1, 6, 11, 14].includes(shop),
          shop === 8 || shop === 7 ? 1 : 2,
        )
    }
  }
  for (const [x, z] of [
    [-8, 26],
    [8, 39.8],
    [-9, -1],
    [8, -24],
    [9, 4],
    [9, -63],
    [-9, -48 + 1.5 + 4],
    [-7, -54],
    [-9, 34 + 2 + 2],
    [8, 55],
  ]) {
    if (!houseAt(x, z, 1.5) && walk.free(x, z) && Math.abs(z - 34) > 4.4) {
      patch(x, z, 4, 3.65, 18, 0xa4ac8c, 1.1, 0.09)
      tree(x, z, 6.6 + rand() * 3.95, pick([0, 4, 2]))
      for (let i = 0; i < 3; i++) shrub(x + (rand() - 0.5) * 4, z - 1 + rand(), 0.74 + rand() * 0.65)
    }
  }
  for (const x of [-31, -19, 22, 39]) {
    for (const z of [-61, -36, -20, 3, 16, 49, 61]) {
      if ((x === 22 && z === -36) || (x === 39 && z === 16) || (x === -19 && z === 16)) continue
      const sign = x > 32 || x === -19 ? -1 : 1
      const Z = z + rand() * 2 - 1
      house(x, Z, 7.45, 6.56, (sign * pi) / 2, -1, rand() < 0.37, rand() < 0.34 ? 1 : 2, Math.abs(x) > 30)
      tree(x - 3 * sign, Z + 4.83, 4.3 + rand() * 4, pick([0, 2, 4]))
      if (rand() > 0.33) {
        const X = x + sign * 3.87
        k.box(X, height(X, Z) - 0.32, Z - 1.8, 0.25, 1.5, 4.5, pick([30, 36, 40, 42, 56]), 0xb8b2a6)
        walk.add(X, Z - 1.8, 0.25, 4.5)
        shrub(X - 0.45 * sign, Z, 1.85)
      }
    }
  }
  house(26, 24.4, 9.8, 7.45, 0, 3, true, 2)
  house(18, -39.3, 13, 7, pi, 4, true, 2)
  house(-77, -18.54, 14.3, 10, 0, 2, true, 2)
  for (const x of [-86, -73]) {
    for (const z of [56, 17, -36, -61]) {
      house(x, z, 7.4, 7.16, pi * 0.5, -1, false, pick([1, 2]))
      tree(x + 1, z + 5.82, 8, pick([1, 2, 0]))
    }
  }
  for (const [x, z] of [
    [-16, 25],
    [-15, -60],
    [-31, 25],
    [18, 25],
    [16, -56],
    [-72, 2],
    [-90, 44],
  ]) {
    const f = frame(x, height(x, z), z)
    f.box(0, -0.63, 0, 5.3, 3.45, 5.3, z < 0 ? 196 : x < 0 ? 214 : 47, 0xbeb7a4)
    f.box(0, 2.8, 0, 5.9, 0.25, 5.9, z > 0 ? 174 : 115, steel)
    f.box(0, -0.63, 0, 5.38, 1.08, 5.39, x > 0 ? 212 : 188, 0xbaa789)
    f.face(0, 0.04, 2.668, 3.5, 2.42, 125, 0xb5ada2, 2, 4)
    f.box(0, 0.065, 2.87, 3.84, 0.125, 0.45, 122)
    patch(x, z + 3.91, 4.2, 1.84, 114, 0xada390, 1.18, 0.093)
    f.block(0, 0, 5.3, 5.3, true)
    contact(x, z, 6, 6)
  }
  for (const [x, z] of [
    [-18, 56],
    [-33, -53],
    [27, -33],
    [73, 16],
    [-72, 26],
    [11, 73],
    [-12, 76],
  ]) {
    patch(x, z, 6.7, 6.4, pick([1, 3, 24, 25, 27, 100, 105]), 0xbbae89, 1.75, 0.084)
    for (let i = 0; i < 12; i++) {
      const X = x + rand() * 5 - 2.5,
        Z = z + rand() * 5 - 2.5
      if (i < 2 && walk.free(X, Z)) tree(X, Z, 8, pick([0, 1, 2, 4]))
      else grass(X, Z, 0.66)
    }
  }
  // Town clock and the original archive monument.
  const y = height(0, -73)
  const f = frame(0, y, -73.3)
  patch(0, -65.45, 25, 9.88, 123, 0xd4c9b3, 2.5, 0.212)
  for (const side of [-1, 1]) {
    const wing = frame(side * 6.54, y, -74)
    wing.box(0, -1.5, 0, 9.6, 8.47, 7, 45, 0xdfd2b1)
    wing.block(0, 0, 9.6, 7, true)
    wing.box(0, 2.92, 0, 9.75, 0.26, 7.18, 48, 0xc3bcaa)
    roof(wing, 6.97, 9.66, 7, 0x586663, 1)
    for (let i = -1; i <= 1; i++)
      for (let j = 0; j < 2; j++) panes(wing, i * 3.05, 1 + j * 3.16, 3.53, 2.1, 1.84, 46)
    tree(12.7 * side, -65, 10, 2)
    for (let j = 0; j < 6; j++) shrub(side * (5 + j * 1.33), -68.32, 1.57)
  }
  f.box(0, -1.53, 0, 5.01, 13.4, 8, 45, 0xefe2c6)
  f.block(0, 0, 5, 8, true)
  f.face(0, -0.21, 4.02, 3.19, 3.68, 46)
  f.face(0, 3.8, 4.02, 2, 2.75, 78, 0x525452)
  for (const h of [3.27, 7.11, 11.62]) f.box(0, h, 0, 5.39, 0.36, 8.29, 48, 0xb5ac98)
  f.face(0, 7.78, 4.023, 3.43, 3.43, CLOCK)
  roof(f, 12, 5.7, 8, 0xbfbf9b, 2)
  f.box(0, 14.15, 0, 0.13, 2.76, 0.13, 75)
  contact(0, -74, 16, 9)
  sites.forEach(({ x, z }, i) => {
    const yaw = [-pi / 2, pi / 2, pi / 2, 0, 0, pi, 0][i]
    const frameSite = frame(x, height(x, z) + (i === 2 ? 0.08 : 0.18), z, yaw)
    const { block, box, face } = frameSite
    if (i === 6) {
      box(0, -0.19, 0, 2.3, 0.41, 1.32, 13)
      box(0, 0.211, 0, 1.74, 0.204, 1, 16)
      box(0, 0.415, 0, 1.22, 2.12, 0.68, 14, 0x918879)
      face(0, 0.63, 0.345, 0.66, 1.66, STONE)
      block(0, 0, 2.3, 1.32)
    } else {
      box(0, -0.11, 0, 0.76, 0.22, 0.56, 48, 0xcac7ba)
      box(0, 0.09, 0, 0.26, 0.66, 0.18, 46)
      box(0, 0.69, 0, 0.67, 0.74, 0.4, 60, 0xa0705d)
      box(0, 1.43, 0, 0.75, 0.058, 0.49, 75)
      face(0, 0.771, 0.205, 0.56, 0.463, ARCHIVE)
      box(0, 1.29, 0.22, 0.5, 0.066, 0.062, 46)
      box(0, 1.357, 0.22, 0.515, 0.036, 0.061, 75)
      block(0, 0, 0.73, 0.5)
    }
    contact(x, z, 1.3, 0.95)
  })
}
