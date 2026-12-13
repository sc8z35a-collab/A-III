import { homes, height } from './town.mjs'
import { pi, UP } from './mesh.mjs'
import { POSTER } from './materials.mjs'

// Each house has its own level pad. Doorways and windows are openings in the
// actual walls, so the world, shadows and collisions stay continuous indoors.
export function residences(k) {
  const { frame, walk, q, beam, contact, patch, grass, shrub, g } = k
  for (const [i, { x, z, y, face: sign, style }] of homes.entries()) {
    const f = frame(x, y + 0.47, z, sign * pi * 0.5)
    const { pt, box, block, face } = f
    const wood = [154, 166, 200, 160, 201, 206, 208, 213][i % 8]
    const wall = [165, 169, 182, 170, 209, 210, 211, 215, 181, 180][i % 10]
    const trim = [0x936f4c, 0x826443, 0xb69265, 0x755b47][style]
    const thatched = x < -65
    const ridge = thatched ? 6.44 : 4.75 + style * 0.29
    const roof = thatched
      ? 189 + (i % 2)
      : [171, 172, 173, 175, 176, 177, 178, 179, 191, 192, 193, 194, 195, 197][i % 14]
    const palette = [0xfff8dc, 0xe8debb, 0xe7d3a9, 0xdec8a4]
    const garden = (u, v, w, d, id, t) => patch(x + v * sign, z - u * sign, d, w, id, 0xd3c5aa, t, 0.083, 1)
    const wallPiece = (u, v, w, d, id = wall) => {
      box(u, 0, v, w, 2.82, d, id, palette[style], 2.84, 0.82)
      block(u, v, w, d, true)
      const [X, , Z] = pt(u, 0, v)
      contact(X, Z, d + 0.34, w + 0.34, 0.36)
    }
    // Foundation, raised planks and three entry steps.
    box(0, -1.22, 0, 8.52, 1.196, 7.21, [157, 158, 161, 186][style], 0xb8ac96, 1.9)
    box(0, -0.055, 0, 8.54, 0.055, 7.25, wood, 0xdfc59e, 2.16)
    for (let j = 0; j < 3; j++)
      box(0, -0.55, 4.53 - j * 0.39, 2.36, 0.275 + 0.13 * j, 0.425, j === 2 ? wood : 157, 0xe0d1b2)
    garden(0, 5.11, 2.58, 1.28, [134, 143, 156, 202, 203, 204, 43, 94][i % 8], 1.49)
    for (const s of [-1, 1]) {
      // Front windows with partially drawn shoji.
      box(s * 2.57, -0.02, 3.5, 3.24, 0.76, 0.19, thatched ? 207 : wood, 0xbaa98a)
      block(s * 2.57, 3.5, 3.24, 0.19, true)
      box(s * 2.57, 2.05, 3.5, 3.24, 0.785, 0.19, wall)
      for (const h of [0.73, 2.013]) box(s * 2.57, h, 3.5, 3.28, 0.095, 0.32, wood, trim)
      box(s * 3.61, 0.8, 3.52, 0.98, 1.22, 0.075, thatched ? 205 : 168, 0xfff6e5, 1.07)
      for (let j = 0; j < (style === 2 ? 12 : 4); j++) {
        box(s * (1.16 + j * (style === 2 ? 0.165 : 0.49)), 0.79, 3.537, 0.04, 1.27, 0.057, wood, trim)
      }
      // Back wall and lateral high windows.
      wallPiece(s * 2.1, -3.5, 4.2, 0.2)
      for (const side of [-1, 1]) wallPiece(s * 4.11, side * 2.4, 0.22, 2.22)
      block(s * 4.11, 0, 0.22, 2.64, true)
      box(s * 4.11, -0.03, 0, 0.22, 1.03, 2.7, wood, 0xbfa47a)
      box(s * 4.11, 2.18, 0, 0.22, 0.66, 2.68, wall)
      for (const h of [0.97, 2.17]) box(s * 4.11, h, 0, 0.4, 0.088, 2.68, wood, trim)
      box(s * 4.11, 1.03, -0.79, 0.068, 1.17, 1.03, 168, 0xfff0d6, 1.1)
      for (let j = 0; j < 4; j++) box(s * 4.11, 0.98, j * 0.44 - 0.2, 0.102, 1.18, 0.05, wood, trim)
      for (const u of [s * 4.13, s * 1.01]) box(u, -0.096, 3.5, 0.171, 2.99, 0.285, wood, trim)
      for (const v of [-3.45, -1.34, 1.34, 3.5]) box(s * 4.08, 0, v, 0.276, 2.9, 0.18, wood, trim)
      for (const h of [0.02, 2.15, 2.62]) {
        box(s * 4.04, h, 0, 0.21, 0.114, 7.07, wood, trim)
        box(0, h, s * -3.43, 8.47, 0.112, 0.18, wood, trim)
      }
      if (s === 1) for (const u of [-3.94, -2, 0, 2, 3.94]) box(u, 0, -3.394, 0.13, 2.81, 0.13, wood, trim)
      box(s * 1.45, 0, 3.29, 1, 2.17, 0.093, 167, 0xbba483, 1)
      box(s * 2.6, -0.09, 3.92, 3.38, 0.13, 0.86, 153, 0xb8a78a, 1.77)
      for (const u of [s * 1.13, s * 4]) {
        box(u, -0.52, 4.21, 0.127, 3.02, 0.13, wood, trim)
        block(u, 4.21, 0.127, 0.13)
      }
      const [sx, , sz] = pt(s * 3.6, 0, 4.91)
      shrub(sx, sz, 0.68 + (i % 3) * 0.23, 1.43)
      garden(s * 3.5, 4.87, 1.68, 1.15, 135 + ((i + s + 10) % 18), 1.6)
      for (let j = 0; j < 4; j++) grass(sx + 0.22 * Math.sin(j), sz + j * 0.42 - 0.6, 0.36)
    }
    box(0, 2.2, 3.5, 2.1, 0.69, 0.19, style === 1 ? 163 : 162, 0xe3cba1)
    box(0, 2.42, 4.22, 8.86, 0.15, 0.17, wood, trim)
    // Roof planes, tiled ridges, fascia and the underside of the eaves.
    for (const s of [-1, 1]) {
      const a = pt(-4.92 * s, 2.79, 4.86 * s),
        b = pt(4.92 * s, 2.79, 4.86 * s)
      const c = pt(4.92 * s, ridge, 0),
        d = pt(-4.92 * s, ridge, 0)
      q(a, b, c, d, roof, 0xb9b0a2, 6.3, 3.6)
      beam(a, b, thatched ? 0.19 : 0.093, roof, 0x9a917b)
      box(0, 2.645, s * 4.73, 9.78, 0.17, 0.19, 164)
      q(
        pt(s * 4.13, 2.75, 4 * s),
        pt(s * 4.13, 2.75, -4 * s),
        pt(s * 4.13, ridge - 0.06, 0),
        pt(s * 4.13, ridge - 0.06, 0),
        thatched ? 215 : style === 3 ? 184 : 166,
        0x9a8d77,
        4,
        1.4,
      )
      beam(pt(s * 4.88, 2.76, -4.9), c, 0.11, wood, trim, 4)
      beam(pt(s * 4.88, 2.76, 4.9), c, 0.11, wood, trim, 4)
    }
    box(
      0,
      ridge - 0.07,
      0,
      10,
      thatched ? 0.42 : 0.19,
      thatched ? 0.6 : 0.24,
      thatched ? 207 : roof,
      0x908d85,
    )
    if (thatched) {
      for (let j = -3; j <= 3; j++) {
        const u = j * 1.43
        for (const s of [-1, 1])
          beam(pt(u, ridge + 0.54, 0.41 * s), pt(u, ridge - 0.45, -0.92 * s), 0.07, 208, 0xbda47f, 5)
      }
    }
    box(0, 2.79, 0, 9.67, 0.08, 9.56, 153, 0xc4b194, 2.5)
    for (let j = -4; j <= 4; j++) box(j, 2.55, 0, 0.145, 0.26, 9.44, 154, trim)
    // Actual walkable rooms start here. Cull their smaller props in the far distance.
    g.detail = true
    const side = style % 2 === 0 ? 1 : -1
    const mat = (u, v, w, d, id, col = 0xffffff) => {
      q(
        pt(u - w / 2, 0.018, v + d / 2),
        pt(u + w / 2, 0.018, v + d / 2),
        pt(u + w / 2, 0.018, v - d / 2),
        pt(u - w / 2, 0.018, v - d / 2),
        id,
        col,
        1,
        1,
        UP,
      )
    }
    // A six-mat washitsu with a low table, cushions and a paper lantern.
    for (let j = 0; j < 3; j++)
      for (let a = 0; a < 2; a++) {
        const u = side * (1.39 + j * 1.016),
          v = -1.91 + a * 2.12
        mat(u, v, 1.009, 2.112, thatched && j === 1 && a === 0 ? 199 : i % 3 === 1 ? 198 : 155, 0xffedbf)
        box(u + side * 0.503, 0.019, v, 0.037, 0.012, 2.12, 46, 0x7e8b67)
      }
    for (const v of [-2.39, 1.75]) {
      box(side * 0.74, 0.03, v, 0.086, 2.22, 1.49, 168, 0xf3e5c9, 1.36)
      block(side * 0.74, v, 0.09, 1.49)
      for (const e of [-1, 1]) box(side * 0.74, 0.01, v + 0.73 * e, 0.13, 2.38, 0.083, wood, trim)
    }
    box(side * 0.74, 2.27, 0, 0.16, 0.29, 6.76, wood, trim)
    box(side * 0.74, 0, 0, 0.084, 0.026, 6.76, wood, trim)
    const desk = side * 2.48
    box(desk, 0.363, -0.71, 1.61, 0.071, 1.09, 154, 0xe6c6a2, 1.3)
    block(desk, -0.71, 1.58, 1.09)
    const [tx, , tz] = pt(desk, 0, -0.71)
    contact(tx, tz, 1.38, 1.49, 0.57)
    for (const a of [-1, 1]) {
      for (const b of [-1, 1]) box(desk + 0.7 * a, 0.026, -0.71 + b * 0.43, 0.085, 0.35, 0.085, 154, trim)
      box(desk, 0.037, -0.71 + 0.996 * a, 0.61, 0.093, 0.59, 45, style < 2 ? 0x475759 : 0x864939)
    }
    box(desk, 0.436, -0.76, 0.47, 0.043, 0.32, 52, 0xcca469)
    box(desk, 0.481, -0.76, 0.438, 0.009, 0.29, 45, 0xfff7dd)
    beam(pt(desk + 0.42, 0.44, -0.68), pt(desk + 0.42, 0.567, -0.68), 0.072, 50, 0xebf5e1, 9)
    box(desk + 0.42, 0.565, -0.68, 0.1, 0.01, 0.1, 46)
    box(desk, 2.02, -0.71, 0.035, 0.69, 0.035, 46)
    box(desk, 1.92, -0.71, 0.54, 0.35, 0.54, 45, 0xffd89b)
    for (const h of [1.89, 2.24]) box(desk, h, -0.71, 0.57, 0.038, 0.57, 154, trim)
    // Partition, cupboards and the tokonoma.
    box(desk, 0.03, -3.15, 2.72, 0.16, 0.49, 154, trim)
    block(desk, -3.15, 2.72, 0.49)
    box(desk, 0.68, -3.34, 0.78, 1.43, 0.061, 163, 0xe7cea5)
    face(desk, 0.81, -3.3, 0.66, 1.15, i % 3 === 0 ? POSTER : i % 3 === 1 ? 168 : 91, 0xf8e8c5)
    box(desk + 0.85, 0.191, -3.031, 0.41, 0.34, 0.31, i % 2 ? 50 : 51, 0xb3b8a1)
    for (let j = -2; j <= 2; j++) {
      const b = desk + 0.85 + j * 0.135
      const top = 1.04 - j * j * 0.05
      for (let v = 0; v < 4; v++) {
        const t = v * pi * 0.5
        q(
          pt(b, top - 0.055, -3.04),
          pt(b + 0.04, top - 0.014, -3.02),
          pt(b + Math.cos(t) * 0.108, top + 0.072, -3.04 + Math.sin(t) * 0.104),
          pt(b - 0.052, top + 0.023, -3.04),
          i % 2 ? 4 : 104,
          0xd7deb8,
        )
      }
    }
    for (let j = -2; j < 3; j++)
      beam(pt(desk + 0.85, 0.52, -3), pt(desk + 0.85 + j * 0.135, 1.04 - j * j * 0.05, -3.04), 0.015, 62)
    // One half of the house alternates between a kitchen, a workshop,
    // a store room and a sleeping room.
    const room = -side * 2.49
    const furniture = (u, v, w, d, h, id, col = 0xe2c8a8) => {
      box(u, 0, v, w, h, d, id, col, 1.47)
      block(u, v, w, d)
      const [X, , Z] = pt(u, 0, v)
      contact(X, Z, d, w, 0.46)
    }
    furniture(room, -3.04, 2.87, 0.681, style === 3 ? 1.81 : 0.82, 167)
    if (style === 0 || style === 1) {
      box(room, 0.823, -3.04, 3, 0.06, 0.74, 121)
      box(room + 0.53, 0.885, -3.04, 0.77, 0.019, 0.51, 76, 0x505d5e)
      box(room + 0.53, 0.9, -3.3, 0.047, 0.26, 0.048, 121)
      box(room + 0.53, 1.13, -3.16, 0.047, 0.042, 0.35, 121)
      for (const u of [-1, -0.53]) box(room + u, 0.9, -3.035, 0.36, 0.02, 0.35, 46)
      box(room, 1.62, -3.14, 2.88, 0.724, 0.42, 166)
      for (let j = 0; j < 5; j++) box(room + j * 0.55 - 1.1, 1.76, -2.912, 0.048, 0.155, 0.036, 75)
      if (style === 0) {
        furniture(-side * 3.61, -2.0, 0.754, 0.74, 1.75, 45, 0xc9c7be)
        box(-side * 3.61, 1.19, -1.61, 0.74, 0.056, 0.06, 121)
      } else {
        for (const v of [-2.1, -1.38, -0.63]) furniture(-side * 3.56, v, 0.71, 0.66, 1.18, 159)
      }
      furniture(room, 0.4, 1.25, 1.55, 0.73, 166, 0xb79c78)
      box(room, 0.732, 0.4, 1.37, 0.072, 1.69, 153)
      for (let j = 0; j < 4; j++)
        box(
          room - 0.35,
          0.81 + j * 0.068,
          0.38,
          0.41,
          0.063,
          0.29,
          45,
          [0x576659, 0xd4c299, 0x833735, 0xdfdbbf][j],
        )
    } else if (style === 2) {
      furniture(room, -1.18, 1.68, 1.05, 0.79, 160)
      for (let j = 0; j < 6; j++) {
        beam(
          pt(room - 0.6 + 0.236 * j, 0.8, -1.11),
          pt(room - 0.6 + 0.236 * j, 1.07, -1.11),
          0.084,
          45,
          pickThread(j),
          8,
        )
      }
      for (let j = 0; j < 3; j++) furniture(room + 0.49 * j - 0.49, 1.52, 0.45, 0.52, 0.61 + j * 0.19, 154)
    } else {
      mat(room, -0.23, 2.53, 3.39, 155)
      furniture(room, -0.18, 1.28, 2.09, 0.21, 45, 0xead9bb)
      box(room, 0.211, 0.11, 1.34, 0.15, 1.52, 45, 0x747368)
      box(room, 0.21, -0.98, 0.69, 0.15, 0.35, 45, 0xfaf2e0)
    }
    furniture(-side * 3.48, 2.381, 0.88, 1.5, 1.14, 167)

    g.detail = false
  }
}
function pickThread(j) {
  return [0xbd7342, 0x556646, 0xe3c8a9, 0x3f585e, 0x9b423a, 0xb6825b][j]
}

// Low garden boundaries leave the front door and the side paths accessible.
export function gardens(k) {
  const masonry = [126, 127, 128, 129, 130, 131, 132, 133, 183, 185, 187, 38, 39, 188]
  for (const [i, { x, z, face: direction, y }] of homes.entries()) {
    const yard = k.frame(x, y, z, direction * pi * 0.5)
    if (i < 3) continue
    for (const s of [-1, 1]) {
      const t = masonry[(i * 2 + (s > 0 ? 1 : 0)) % masonry.length]
      const u = s * 3.05
      // The top of each wall follows the plot while its foot sits in the ground.
      const [bx, , bz] = yard.pt(u, 0, 5.57)
      const h = height(bx, bz) - y
      yard.box(u, h - 0.58, 5.57, 2.96, 1.24, 0.26, t, 0xc9b596, 1.3)
      yard.box(u, h + 0.645, 5.57, 3.06, 0.097, 0.32, 157, 0xbda98d)
      yard.box(s * 1.65, h - 0.25, 5.57, 0.33, 1.21, 0.35, 161, 0xccc1a7)
      yard.block(u, 5.57, 3, 0.28)
      k.contact(bx, bz, 0.88, 2.42, 0.54)
      const [X, , Z] = yard.pt(s * 2.76, 0, 5.96)
      for (let j = 0; j < 6; j++) k.grass(X, Z + (j - 2.5) * 0.43, 0.16 + 0.16 * Math.sin(i + j) ** 2)
      if (s < 0) {
        yard.box(-1.66, h + 0.682, 5.76, 0.351, 0.243, 0.128, 15, 0xd4845a)
        yard.box(-1.66, h + 0.828, 5.83, 0.232, 0.027, 0.038, 46)
      }
    }
    const [X, , Z] = yard.pt(0.16, 0, -4.07)
    k.patch(X, Z, 0.95, 6.54, [7, 34, 61, 103, 106, 107][i % 6], 0xb3ad90, 1.13, 0.093, 0.67)
  }
}
