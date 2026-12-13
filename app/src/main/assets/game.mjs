import { clamp, renderer } from './renderer.mjs'
import { materials } from './materials.mjs'
import { createWorld } from './world.mjs'
import { archive } from './archive.mjs'
import { start, height, eyeLevel, houseAt, district, sites, river } from './town.mjs'

const $ = (id) => document.getElementById(id)
const canvas = $('world')
const key = 'minase.walk.1'
const progress = (value) => {
  $('bar').value = value
}
const distance = (a, b) => Math.hypot(a.x - b.x, a.z - b.z)

function restore(walk) {
  const state = { p: { ...start }, found: new Set(), target: 0, finished: false }
  try {
    const saved = JSON.parse(localStorage.getItem(key))
    if (!saved) return state
    const p = saved.p
    if (p && Object.keys(start).every((k) => Number.isFinite(p[k])) && walk.free(p.x, p.z))
      Object.assign(state.p, p)
    for (const id of saved.found) if (Number.isInteger(id) && id >= 0 && id < 6) state.found.add(id)
    if (
      Number.isInteger(saved.target) &&
      saved.target >= 0 &&
      saved.target < (state.found.size === 6 ? 7 : 6)
    )
      state.target = saved.target
    state.finished = !!saved.finished && state.found.size === 6
  } catch {
    /* A restricted or empty DOM store starts a fresh walk. */
  }
  return state
}

async function boot() {
  const gl = canvas.getContext('webgl2', {
    antialias: true,
    alpha: false,
    stencil: false,
    powerPreference: 'high-performance',
  })
  if (!gl) throw Error('WebGL 2 が必要です。Android System WebView を更新してください。')
  const dataRequest = fetch('evidence.json').then((r) => r.json())
  const ao = document.createElement('canvas')
  ao.width = ao.height = 1536
  const a = ao.getContext('2d')
  a.fillStyle = 'white'
  a.fillRect(0, 0, 1536, 1536)
  a.scale(6.4, 6.4)
  a.translate(120, 120)
  progress(0.05)
  await new Promise((r) => requestAnimationFrame(r))
  const { geo, walk } = createWorld(a)
  await materials(gl, geo.materials, progress)
  const render = renderer(canvas, gl, geo, ao)
  const evidence = await dataRequest
  const state = restore(walk),
    { p, found } = state
  let dirty = true,
    paused = false,
    prev = 0,
    phase = 0,
    bob = 0,
    near = -1
  let lastSave = 0,
    changed = false,
    nextRiver = 0,
    scale = 1
  let moveId = null,
    lookId = null,
    cx = 0,
    cy = 0,
    lx = 0,
    ly = 0,
    mx = 0,
    my = 0
  let slow = 0,
    fast = 0
  const keys = new Set()
  const stick = $('stick'),
    thumb = $('thumb'),
    marker = $('marker'),
    inspect = $('inspect')
  const touch = navigator.maxTouchPoints > 0 || matchMedia('(pointer:coarse)').matches
  $('learn').textContent = touch
    ? '左で移動　・　右で見回す'
    : 'WASD  移動　・　ドラッグで視点　・　M  地図'
  if (found.size) $('intro').hidden = true
  function resize() {
    const ratio = Math.min(devicePixelRatio, Math.sqrt(1730000 / (innerWidth * innerHeight)), 2.35) * scale
    canvas.width = Math.floor(innerWidth * ratio)
    canvas.height = Math.floor(innerHeight * ratio)
    dirty = true
  }
  function save() {
    try {
      localStorage.setItem(key, JSON.stringify({ ...state, found: [...found] }))
    } catch {
      $('hint').hidden = false
      $('hint').textContent = 'この端末では進み具合を保存できません'
    }
    changed = false
  }
  function resetStick() {
    mx = my = 0
    moveId = null
    stick.style.left = stick.style.top = thumb.style.transform = ''
  }
  function reset() {
    resetStick()
    lookId = null
    keys.clear()
    prev = 0
  }
  function pause() {
    paused = true
    reset()
    save()
    $('intro').hidden = true
  }
  function resume() {
    paused = false
    prev = 0
    dirty = true
  }
  const menu = archive(state, walk, evidence, pause, resume, save)
  window.suspendGame = () => {
    reset()
    save()
  }
  window.addEventListener('blur', window.suspendGame)
  document.addEventListener('visibilitychange', () => {
    if (document.hidden) window.suspendGame()
    else dirty = true
  })
  window.addEventListener('pagehide', window.suspendGame)
  canvas.onwebglcontextlost = (e) => {
    e.preventDefault()
    pause()
    $('loading').hidden = false
    $('status').textContent = '描画を復旧しています'
  }
  canvas.onwebglcontextrestored = () => location.reload()
  window.addEventListener('resize', () => {
    resize()
    reset()
    if (paused && $('chart')) menu.map()
  })
  function interact() {
    if (!paused && near >= 0) menu.inspect(near)
  }
  inspect.onclick = interact
  marker.onclick = () => {
    if (near >= 0) interact()
    else menu.map()
  }
  function look(dx, dy) {
    p.yaw += dx
    p.pitch = clamp(p.pitch + dy, -1.31, 1.26)
    dirty = changed = true
  }
  window.addEventListener('keydown', (e) => {
    const k = e.key.toLowerCase()
    if (k === 'escape') {
      menu.close()
      return
    }
    if (e.repeat) return
    if (k === 'm' || k === 'j') {
      if (!menu.close()) k === 'm' ? menu.map() : menu.book()
      return
    }
    if (paused) return
    if (k === 'e') interact()
    else keys.add(k)
  })
  window.addEventListener('keyup', (e) => keys.delete(e.key.toLowerCase()))
  canvas.onpointerdown = (e) => {
    if (paused || e.button !== 0) return
    canvas.setPointerCapture(e.pointerId)
    if (
      ((e.pointerType !== 'mouse' && e.clientX < innerWidth * 0.44) ||
        (e.target === canvas && e.clientX < innerWidth * 0.25 && e.clientY > innerHeight * 0.58)) &&
      moveId === null
    ) {
      moveId = e.pointerId
      cx = e.clientX
      cy = e.clientY
      stick.style.left = cx - stick.offsetWidth / 2 + 'px'
      stick.style.top = cy - stick.offsetHeight / 2 + 'px'
    } else if (lookId === null) {
      lookId = e.pointerId
      lx = e.clientX
      ly = e.clientY
    }
  }
  canvas.onpointermove = (e) => {
    if (paused) return
    if (e.pointerId === moveId) {
      const length = stick.clientWidth * 0.37
      const dx = e.clientX - cx,
        dy = e.clientY - cy
      const scale = Math.max(length, Math.hypot(dx, dy))
      mx = dx / scale
      my = dy / scale
      thumb.style.transform = 'translate(' + mx * length * 0.84 + 'px,' + my * length * 0.84 + 'px)'
    } else if (e.pointerId === lookId) {
      look(((e.clientX - lx) * 3.98) / innerWidth, ((ly - e.clientY) * 1.79) / innerHeight)
      lx = e.clientX
      ly = e.clientY
    }
  }
  canvas.onpointerup =
    canvas.onlostpointercapture =
    canvas.onpointercancel =
      (e) => {
        if (e.pointerId === moveId) resetStick()
        if (e.pointerId === lookId) lookId = null
      }
  function hud(project) {
    $('north').style.transform = 'rotate(' + -p.yaw + 'rad)'
    $('district').textContent = district(p.x, p.z)
    $('count').textContent = '記録　' + found.size + ' / 6'
    let closest = 3.05
    near = -1
    for (let i = 0; i < sites.length; i++) {
      const d = distance(p, sites[i])
      if (d < closest && walk.visible(p, sites[i])) {
        near = i
        closest = d
      }
    }
    inspect.hidden = near === -1
    if (near !== -1) {
      $('intro').hidden = true
      inspect.querySelector('span').textContent =
        near === 6 && found.size < 6 ? '碑の手がかり' : found.has(near) ? '読み返す' : '調べる'
    }
    const i = near === -1 ? state.target : near,
      site = sites[i]
    const { x, z } = site,
      d = distance(p, site)
    const pos = project([x, height(x, z) + (i === 6 ? 3.18 : 1.92), z])
    const inView =
      pos && pos[0] > 0.1 && pos[0] < 0.9 && pos[1] > 0.18 && pos[1] < 0.88 && walk.visible(p, site)
    marker.hidden = state.finished && near < 0
    if (marker.hidden) return
    marker.classList.toggle('found', found.has(i))
    const label = marker.querySelector('span')
    if (inView) {
      label.textContent = site.name + '　' + Math.round(d) + ' m'
      marker.style.left = pos[0] * 100 + '%'
      marker.style.top = pos[1] * 100 + '%'
      marker.querySelector('i').hidden = false
    } else {
      const angle = Math.atan2(x - p.x, p.z - z) - p.yaw
      const t = Math.atan2(Math.sin(angle), Math.cos(angle))
      const dir = Math.abs(t) < 0.35 ? '↑' : Math.abs(t) > 2.65 ? '↓' : t > 0 ? '→' : '←'
      label.textContent = dir + '　' + site.name + '　' + Math.round(d) + ' m'
      marker.style.left = '50%'
      marker.style.top = '12%'
      marker.querySelector('i').hidden = true
    }
  }
  function loop(now) {
    requestAnimationFrame(loop)
    if (paused || document.hidden) return
    const raw = prev ? (now - prev) * 0.001 : 0
    const dt = Math.min(raw, 0.097)
    prev = now
    const active = (k) => (keys.has(k) ? 1 : 0)
    const horizontal = active('arrowright') - active('arrowleft')
    const vertical = active('arrowup') - active('arrowdown')
    if (horizontal || vertical) look(horizontal * dt * 1.74, vertical * dt * 1.47)
    const x = mx + active('d') - active('a'),
      z = my + active('s') - active('w')
    const input = Math.hypot(x, z)
    if (input > 0.08) {
      const speed =
        (dt * (houseAt(p.x, p.z, 1.4) ? 2.44 : keys.has('shift') ? 5.55 : 3.92)) / Math.max(input, 1)
      const a = p.x,
        b = p.z,
        co = Math.cos(p.yaw),
        si = Math.sin(p.yaw)
      walk.move(p, (x * co - z * si) * speed, (z * co + x * si) * speed)
      const step = Math.hypot(a - p.x, b - p.z)
      phase += step * 4.16
      bob = Math.sin(phase) * Math.min(1, step * 28) * 0.027
      changed = dirty = true
      $('intro').hidden = true
    } else if (Math.abs(bob) > 0.0002) {
      bob *= 0.49
      dirty = true
    }
    if (changed && now - lastSave > 1800) {
      save()
      lastSave = now
    }
    // Resting away from the moving water requires no new GPU commands.
    const waterVisible = Math.abs(p.x - river(p.z)) < 23 && !houseAt(p.x, p.z)
    if (!dirty && (!waterVisible || now < nextRiver)) return
    if (dirty && raw > 0 && raw < 0.25) {
      slow = raw > 0.032 ? slow + 1 : Math.max(0, slow - 1)
      fast = raw < 0.019 ? fast + 1 : 0
      if (slow > 32 && scale > 0.68) {
        scale *= 0.88
        resize()
        slow = 0
      }
      if (fast > 160 && scale < 0.99) {
        scale = Math.min(1, scale / 0.88)
        resize()
        fast = 0
      }
    }
    nextRiver = now + 41
    const project = render([p.x, eyeLevel(p.x, p.z) + bob, p.z], p.yaw, p.pitch, now * 0.001)
    if (dirty) hud(project)
    dirty = false
  }
  resize()
  progress(1)
  loop(performance.now())
  if (gl.getError() !== gl.NO_ERROR) throw Error('3D 描画を初期化できませんでした')
  $('loading').hidden = true
  $('hud').hidden = false
}

boot().catch((error) => {
  console.error(error)
  $('loading').hidden = false
  $('status').textContent = error.message
  const button = document.createElement('button')
  button.textContent = 'もう一度読み込む'
  button.onclick = () => location.reload()
  $('loading').append(button)
})
