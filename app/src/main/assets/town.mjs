// Coordinates are shared between simulation, meshes, the survey map and tests.
export const start = { x: -1.3, z: 58, yaw: 0.135, pitch: -0.03 }
export const stops = [
  {
    x: 4.45,
    z: 48,
    name: '三葉写真館',
    subject: '高解像・超解像',
    group: 'HIGH_RES',
    clue: '駅前通りの右手。青い日よけの下に、最初の記録がある。',
    story: '引き伸ばした一枚に、「超解像」と書き添えた。捨てられた試し刷りの裏に、元の画素数が残っている。',
  },
  {
    x: -4.6,
    z: 17,
    name: '青葉印刷所',
    subject: '階調と色',
    group: 'COLOR_DEPTH',
    clue: '写真館から北へ。最初の交差点を過ぎた左手に、緑の看板がある。',
    story:
      '校正刷りの端に並ぶ、黒から白への小さな矩形。十ビットのはずの紙には、百二十三段の灰色しかなかった。',
  },
  {
    x: -39,
    z: -5.1,
    name: '柳橋のたもと',
    subject: '手ぶれと光学',
    group: 'GIMBAL_OPTICS',
    clue: '中央の交差点を西へ。川を渡る手前、赤い欄干のそば。',
    story:
      '橋の欄干を水平に保つはずの目盛りは、端末をどれだけ傾けても零を示した。帳面には、その一行が写されている。',
  },
  {
    x: -77,
    z: -12,
    name: '水瀬映写館',
    subject: '録画と同期',
    group: 'VULKAN_REC',
    clue: '柳橋を渡った先、山側に残る赤れんがの映写館。',
    story:
      '映写室から音が消えた。映像に重なるはずの声は、録画を始める直前の、わずかな時間に押し込められていた。',
  },
  {
    x: 29,
    z: 30.3,
    name: '東町電機',
    subject: '検証と判定',
    group: 'BENCH_FRAUD',
    clue: '駅前通りの南の交差点から東へ。畑に抜ける四つ角の電機店。',
    story: '「合格」。表紙に押された印の下で、試験に使った配列は、端から端まで零で埋まっていた。',
  },
  {
    x: 16,
    z: -43.5,
    name: '旧町役場',
    subject: '設計と開発史',
    group: 'ARCH_SHAME',
    clue: '時計塔の一つ手前の通りを東へ。白い旧庁舎の玄関前。',
    story: '八十件の修正を告げる紙が一枚。隣の綴じひもには、自動テストの結果が一枚も通っていない。',
  },
]
export const finalSite = {
  x: 0,
  z: -67,
  name: '時計塔',
  clue: '六つの記録を持って、駅前通りを北へ。時計塔の石碑を調べる。',
}
export const sites = [...stops, finalSite]
export const streets = [-47, -8, 34, 70]
export const lanes = [-39, -24, 0, 32, 55]
export const banks = [-8, 34]
export const river = (z) => -54 + Math.sin(z * 0.066) * 1.85 + 0.014 * z
export const limits = [-94, 82, -79, 77]
export const bridge = (x, z) => Math.abs(x - river(z)) < 11 && banks.some((b) => Math.abs(z - b) < 3.4)

function land(x, z) {
  const h = 1.4 - z * 0.024 + 1.75 * Math.sin(x * 0.022 + 0.23) + 0.29 * Math.sin(z * 0.09 + x * 0.046)
  const east = Math.max(0, x - 38),
    west = Math.max(0, -x - 69)
  return (
    h +
    0.0036 * east * east +
    0.0045 * west * west +
    0.0023 * Math.max(0, -z - 43) ** 2 +
    Math.min(1, (east + west) * 0.035) * 0.49 * Math.sin(x * 0.23) * Math.cos(z * 0.151)
  )
}
// The sign of 'face' specifies the road-facing side along the X axis.
export const homes = [
  [-10.45, 60, 1],
  [10.48, -0.9, -1],
  [10.46, -30, -1],
  ...[-67, -56, -36, -24, -1, 11, 23, 45, 56].map((z) => [62.1, z, -1]),
  ...[-61, -30, 4, 19, 49, 61].map((z) => [47.6, z, 1]),
  ...[-74, -49, 3, 26, 44, 67].map((z) => [-81, z, 1]),
].map(([x, z, face], i) => ({ x, z, face, y: land(x, z), style: i % 4 }))

export function houseAt(x, z, border = 0) {
  return homes.find((h) => Math.abs(x - h.x) < 3.56 + border && Math.abs(z - h.z) < 4.23 + border)
}

export function height(x, z) {
  const base = land(x, z)
  for (const home of homes) {
    const dx = Math.abs(x - home.x),
      dz = Math.abs(z - home.z)
    if (dx > 6.6 || dz > 7.32) continue
    const r = Math.max(dx - 3.87, dz - 4.59, 0) / 2.73
    return home.y + (base - home.y) * r * r * (3 - 2 * r)
  }
  return base
}

export function eyeLevel(x, z) {
  const h = houseAt(x, z, 1.34)
  if (!h) return height(x, z) + 1.79
  const distance = Math.max(Math.abs(x - h.x), Math.abs(z - h.z) - 0.67)
  const step = Math.max(0, Math.min(1, (4.57 - distance) / 1.22))
  return height(x, z) + 1.79 + 0.34 * step
}

export function district(x, z) {
  const home = houseAt(x, z)
  if (home) return ['町家', '農家の座敷', '織屋の家', '古い平屋'][home.style]
  if (x < -63) return '川向こう'
  if (x < -33) return '柳橋河畔'
  if (x > 41) return '東の畑道'
  if (z < -53) return '時計塔広場'
  if (z < -29) return '北町'
  if (x > 17) return '東町'
  if (z < 30) return '本町商店街'
  return '駅前通り'
}

export class Walk {
  blocks = []
  buildings = []
  add(x, z, w, d, building = false) {
    const box = [x - w / 2, z - d / 2, x + w / 2, z + d / 2]
    this.blocks.push(box)
    if (building) this.buildings.push(box)
  }
  free(x, z) {
    const [l, r, n, s] = limits
    if (x < l || x > r || z < n || z > s) return false
    if (Math.abs(x - river(z)) < 9.1 && !bridge(x, z)) return false
    const pad = 0.265
    for (const b of this.blocks) {
      if (x > b[0] - pad && x < b[2] + pad && z > b[1] - pad && z < b[3] + pad) return false
    }
    return true
  }
  move(p, dx, dz) {
    const steps = Math.ceil(Math.hypot(dx, dz) / 0.16)
    for (let i = 0; i < steps; i++) {
      if (this.free(p.x + dx / steps, p.z)) p.x += dx / steps
      if (this.free(p.x, p.z + dz / steps)) p.z += dz / steps
    }
  }
  visible(p, site) {
    const steps = Math.ceil(Math.hypot(site.x - p.x, site.z - p.z) * 2)
    for (let i = 1; i < steps; i++) {
      const x = p.x + ((site.x - p.x) * i) / steps,
        z = p.z + ((site.z - p.z) * i) / steps
      for (const b of this.buildings) if (x > b[0] && x < b[2] && z > b[1] && z < b[3]) return false
    }
    return true
  }
}
