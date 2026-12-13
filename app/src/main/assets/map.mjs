import { river, streets, lanes, banks, sites, homes } from './town.mjs'

export function drawMap(canvas, p, walk, found, target, finished) {
  const ratio = Math.min(devicePixelRatio, 2)
  const w = (canvas.width = canvas.clientWidth * ratio),
    h = (canvas.height = canvas.clientHeight * ratio)
  const g = canvas.getContext('2d')
  const scale = Math.min((w - 16) / 195, (h - 6) / 175)
  const ox = w / 2 + 5 * scale,
    oz = h / 2
  const X = (x) => ox + x * scale,
    Z = (z) => oz + z * scale
  function line(points, color, width) {
    g.beginPath()
    for (const [x, z] of points) g.lineTo(X(x), Z(z))
    g.strokeStyle = color
    g.lineWidth = width * scale
    g.stroke()
  }
  function label(txt, x, z, s, color) {
    g.fillStyle = color
    g.font = 'bold ' + s * scale + 'px serif'
    g.textAlign = 'center'
    g.textBaseline = 'middle'
    g.fillText(txt, X(x), Z(z))
  }
  function spot(x, z, r, color) {
    g.fillStyle = color
    g.beginPath()
    g.arc(X(x), Z(z), r * scale, 0, Math.PI * 2)
    g.fill()
  }
  g.fillStyle = '#d4d8b7'
  g.fillRect(0, 0, w, h)
  for (let j = 0; j < 35; j++) {
    const points = []
    for (let i = -100; i < 100; i += 2)
      points.push([j * 9 - 151 + 3 * Math.sin(i * 0.07 + j * 0.48) + 2 * Math.cos(i * 0.1 + j * 0.12), i])
    line(points, '#94a17366', 0.35)
  }
  g.fillStyle = '#e6dfc9'
  g.fillRect(X(-41), Z(-78), 83 * scale, 156 * scale)
  const riverLine = Array.from({ length: 104 }, (_, i) => [river(i * 2 - 104), i * 2 - 104])
  line(riverLine, '#ada991', 17)
  line(riverLine, '#78aeb4', 14)
  for (const z of streets) {
    const pts = banks.includes(z)
      ? [
          [-94, z],
          [80, z],
        ]
      : [
          [-36, z],
          [76, z],
        ]
    line(pts, '#c5bca2', 6.5)
    line(pts, '#fffbed', 5.5)
  }
  for (const x of lanes) {
    line(
      [
        [x, -75],
        [x, 78],
      ],
      '#fffbed',
      x === 0 ? 7 : 4,
    )
  }
  for (const [x, z, r, b] of walk.buildings) {
    g.fillStyle = '#b9ac91'
    g.fillRect(X(x), Z(z), scale * (r - x), scale * (b - z))
  }
  for (const home of homes) {
    const { x, z, face } = home
    g.fillStyle = '#41695d'
    g.fillRect(X(x - 3.6), Z(z - 4.22), scale * 7.2, scale * 8.44)
    g.fillStyle = '#fff4d7'
    g.fillRect(X(x + face * 3.35 - 1.02), Z(z - 1.1), scale * 2.04, scale * 2.2)
  }
  label('水瀬川', -54, 62, 5, '#33565d')
  label('東町', 76, 9, 6, '#69704b')
  label('本町', -17, 1, 5, '#67604c')
  label('柳橋', -54, -16, 5, '#334c48')
  label('駅前通り', 16, 66, 5.2, '#67604c')
  label('時計塔', 0, -80, 5, '#60584d')
  const markers = []
  sites.forEach(({ x, z }, i) => {
    if (i === 6 && found.size < 6) return
    const active = i === target
    if (active) spot(x, z, 8, '#a642293e')
    spot(x, z, 6, '#ffffef')
    spot(x, z, 5, active ? '#9b4028' : found.has(i) || (i === 6 && finished) ? '#395b4a' : '#786b52')
    label(i === 6 ? '塔' : i + 1, x, z + 0.32, 6.3, '#fffdf0')
    markers.push([X(x), Z(z), i])
  })
  function arrow(x, y, a, size) {
    g.save()
    g.translate(x, y)
    g.rotate(a)
    g.scale(size, size)
    g.beginPath()
    g.moveTo(0, -1.15)
    g.lineTo(0.77, 0.85)
    g.lineTo(0, 0.53)
    g.lineTo(-0.77, 0.85)
    g.closePath()
    g.strokeStyle = '#fff'
    g.lineWidth = 0.32
    g.stroke()
    g.fillStyle = '#183e55'
    g.fill()
    g.restore()
  }
  arrow(X(p.x), Z(p.z), p.yaw, 5.7 * scale)
  arrow(10 * scale, 17 * scale, 0, 5 * scale)
  label('N', 10 - ox / scale, 7 - oz / scale, 6, '#183e55')
  canvas.onclick = (e) => {
    const sorted = markers
      .map(([x, y, i]) => [Math.hypot(x - e.offsetX * ratio, y - e.offsetY * ratio), i])
      .sort((a, b) => a[0] - b[0])
    if (sorted[0][0] < 11 * scale)
      document.querySelector('#locations [data-i="' + sorted[0][1] + '"]').click()
  }
}
