import { Geometry, cross, norm, GRASS, TREE } from './renderer.mjs'
import { height, Walk } from './town.mjs'

export const UP = [0, 1, 0],
  pi = Math.PI
export function makeKit(ao) {
  const g = new Geometry(),
    walk = new Walk()
  let seed = 709
  const rand = () => (seed = (Math.imul(1664525, seed) + 1013904223) >>> 0) / 4294967296
  const pick = (a) => a[Math.floor(rand() * a.length)]
  const q = g.quad.bind(g)
  // Local facade axes: a positive local Z faces the street.
  function frame(x = 0, y = 0, z = 0, turn = 0) {
    const a = Math.cos(turn),
      b = Math.sin(turn)
    function pt(u, h, d) {
      return [x + u * a + d * b, y + h, z + d * a - u * b]
    }
    function face(u, h, d, w, v, t, col, U = 1, V = 1, base = 1) {
      q(
        pt(u - w / 2, h, d),
        pt(u + w / 2, h, d),
        pt(u + w / 2, h + v, d),
        pt(u - w / 2, h + v, d),
        t,
        col,
        U,
        V,
        null,
        0,
        0,
        base,
      )
    }
    function box(u, h, s, w, v, d, t = 45, col = 0xffffff, scale = 2, base = 0.85) {
      const l = u - w * 0.5,
        r = u + w * 0.5,
        e = s - d * 0.5,
        f = s + d * 0.5,
        H = h + v
      const p = pt(l, h, f),
        o = pt(r, h, f),
        k = pt(r, h, e),
        m = pt(l, h, e)
      const P = pt(l, H, f),
        O = pt(r, H, f),
        K = pt(r, H, e),
        M = pt(l, H, e)
      const U = w / scale,
        V = v / scale,
        D = d / scale
      q(p, o, O, P, t, col, U, V, null, 0, 0, base)
      q(o, k, K, O, t, col, D, V, null, 0, 0, base)
      q(k, m, M, K, t, col, U, V, null, 0, 0, base)
      q(m, p, P, M, t, col, D, V, null, 0, 0, base)
      q(P, O, K, M, t, col, U, D)
      if (h > 0.08) q(m, k, o, p, t, col, U, D)
    }
    function block(u, d, w, v, building = false) {
      const [X, , Z] = pt(u, 0, d)
      walk.add(X, Z, Math.abs(a) * w + Math.abs(b) * v, Math.abs(a) * v + Math.abs(b) * w, building)
    }
    return { pt, face, box, block }
  }
  function beam(p, r, w, t = 76, col = 0x554b42, sides = 5, taper = 1) {
    const diff = r.map((v, i) => v - p[i]),
      dir = norm(diff),
      l = Math.hypot(...diff)
    const side = norm(cross(dir, Math.abs(dir[1]) < 0.9 ? UP : [1, 0, 0])),
      other = cross(dir, side)
    let a, b
    for (let j = 0; j <= sides; j++) {
      const an = (2 * pi * j) / sides
      const d = side.map((v, i) => w * (v * Math.cos(an) + other[i] * Math.sin(an)))
      const c = p.map((v, i) => v + d[i]),
        e = r.map((v, i) => v + taper * d[i])
      if (j) q(a, c, e, b, t, col, 0.38, l / 1.5, null, 0, 0, 0.8)
      a = c
      b = e
    }
  }
  // Contact darkening baked into a separate top-down texture for walls and crowns.
  function contact(x, z, w, d, strength = 0.6) {
    if (!ao) return
    ao.save()
    ao.translate(x, z)
    ao.scale(w, d)
    const grad = ao.createRadialGradient(0, 0, 0.13, 0, 0, 1)
    grad.addColorStop(0, 'rgba(0,0,0,' + strength + ')')
    grad.addColorStop(1, 'rgba(0,0,0,0)')
    ao.fillStyle = grad
    ao.fillRect(-1, -1, 2, 2)
    ao.restore()
  }
  const global = frame()
  function patch(x, z, w, d, id, col = 0xffffff, tile = 2, offset = 0.06, step = 2) {
    const nx = Math.ceil(w / step),
      nz = Math.ceil(d / step)
    const a = w / nx,
      b = d / nz
    function at(i, j) {
      const X = x - w / 2 + i * a,
        Z = z + d / 2 - j * b
      return [X, height(X, Z) + offset, Z]
    }
    for (let i = 0; i < nx; i++)
      for (let j = 0; j < nz; j++) {
        q(
          at(i, j),
          at(i + 1, j),
          at(i + 1, j + 1),
          at(i, j + 1),
          id,
          col,
          a / tile,
          b / tile,
          UP,
          (i * a) / tile,
          (-(j + 1) * b) / tile,
        )
      }
  }
  function shrub(x, z, h = 1.1, w = h * 1.6) {
    const y = height(x, z)
    const c = pick([0xd8ccae, 0xf3e6c3, 0xebe6c8, 0xcecca5])
    for (let i = 0; i < 3; i++)
      frame(x, y - 0.07, z, (pi / 3) * i + 0.21).face(0, 0, 0, w, h, TREE + 5, c, 1, 1, 0.48)
    contact(x, z, 0.65 * w, 0.65 * w)
  }
  function tree(x, z, h, id = 0, far = false, y = height(x, z)) {
    const w = h * [1.1, 0.58, 1.03, 0.95, 1.02][id],
      an = rand() * pi
    const c = pick([0xffefcd, 0xe2dfbd, 0xede9db, 0xdce6cd])
    const n = far ? 2 : 3
    for (let i = 0; i < n; i++) {
      const f = frame(x, y - 0.08, z, an + (pi * i) / n)
      f.face(0, 0, 0, w * (1 - rand() * 0.14), h * (1 - rand() * 0.055), TREE + id, c, 1, 1, 0.66)
    }
    if (!far) {
      const bark = pick([5, 63, 64, 65, 66, 67, 68, 69, 70, 71])
      beam([x, y - 0.28, z], [x, y + h * 0.47, z], h * 0.022, bark, 0xd9ccbb, 7, 0.48)
      for (let i = 0; i < 4; i++) {
        const r = an + 1.57 * i
        beam(
          [x, y + h * 0.24, z],
          [x + Math.sin(r) * w * 0.24, y + h * 0.54, z + Math.cos(r) * w * 0.24],
          h * 0.011,
          bark,
          0xb4a187,
          4,
          0.15,
        )
      }
      contact(x, z, w * 0.51, w * 0.51, 0.52)
      contact(x, z, 0.75, 0.75, 0.71)
      walk.add(x, z, 0.04 * h, 0.04 * h)
    }
  }
  function grass(x, z, size = 0.44) {
    const a = rand() * pi,
      t = pick([0, 0, 0, 0, 1, 2]),
      y = height(x, z)
    g.detail = true
    for (let i = 0; i < 2; i++)
      frame(x, y + 0.012, z, a + i * 1.57).face(0, 0, 0, size * 1.8, size, GRASS + t, 0xe3dcbe, 1, 1, 0.53)
    g.detail = false
  }
  return { g, q, walk, rand, pick, frame, beam, contact, patch, tree, shrub, grass, ...global }
}
