import { TREE, GRASS, SIGN, GLASS, WATER } from './renderer.mjs'

export const shops = [
  ['三葉写真館', 'MITSUBA   PHOTO   STUDIO', '#244055'],
  ['青葉印刷所', '活版印刷 ・ 製本 ・ 名刺', '#365447'],
  ['水瀬映写館', 'MINASE   THEATER', '#772f26'],
  ['東町電機', '家電販売　　修理承ります', '#314869'],
  ['水瀬町役場', '水 瀬 町　 旧 庁 舎', '#53483b'],
  ['柏屋商店', '創業昭和二十一年　　食品・雑貨', '#373933'],
  ['みやび理容室', 'B A R B E R　 M I Y A B I', '#3e666b'],
  ['そば処　松川', '手 打 ち　 そ ば　・　う ど ん', '#463226'],
  ['香 月 堂', '季 節 の 和 菓 子　　御 贈 答', '#68392f'],
  ['喫茶こだま', 'C O F F E E　　 K O D A M A', '#66362d'],
  ['丸越米店', '産 地 直 送　　精 米 い た し ま す', '#61513a'],
  ['若葉薬局', 'く す り　　 保 険 調 剤', '#385c4b'],
  ['さくら書房', '本　・　文 房 具　・　雑 誌', '#263f4a'],
  ['ひなた食堂', '昼 定 食 　 お 持 ち 帰 り', '#8d4e26'],
  ['水瀬郵便局', 'M I N A S E　 P O S T', '#893426'],
  ['渓谷旅館', '天然温泉　　日帰り入浴', '#444234'],
]
export const CLOCK = SIGN + shops.length,
  ARCHIVE = CLOCK + 1,
  VEND = CLOCK + 2,
  FAN = CLOCK + 3,
  COVER = CLOCK + 4,
  STOP = CLOCK + 5,
  BANNER = CLOCK + 6,
  POSTER = CLOCK + 7,
  STONE = CLOCK + 8,
  SPEED = CLOCK + 9,
  BOARD = CLOCK + 10

function drawSign(c, id) {
  const rect = (color, ...r) => {
    c.fillStyle = color
    c.fillRect(...r)
  }
  const circle = (color, x, y, r) => {
    c.fillStyle = color
    c.beginPath()
    c.arc(x, y, r, 0, Math.PI * 2)
    c.fill()
  }
  const label = (t, x, y, w, h, color = '#fff4d8', face = 'serif') => {
    c.save()
    c.font = 'bold 80px ' + face
    c.translate(x, y)
    c.scale(w / c.measureText(t).width, h / 80)
    c.textBaseline = 'middle'
    c.fillStyle = color
    c.fillText(t, 0, 0)
    c.restore()
  }
  const fill = (color) => rect(color, 0, 0, 256, 256)
  if (id < CLOCK) {
    const [title, caption, bg] = shops[id - SIGN]
    fill(bg)
    for (const y of [10, 242]) rect('#e4d7ac', 3, y, 250, 3)
    label(title, 17, 97, 222, 115)
    label(caption, 39, 195, 178, 40, '#f7e3bd', 'sans-serif')
  } else if (id === CLOCK) {
    fill('#504739')
    for (const [r, color] of [
      [126, '#232621'],
      [116, '#d3b675'],
      [109, '#f1e7cb'],
    ])
      circle(color, 128, 128, r)
    c.save()
    c.translate(128, 128)
    for (let k = 0; k < 60; k++) {
      rect('#31342d', -2, -103, k % 5 ? 2 : 6, k % 5 ? 7 : 19)
      c.rotate(Math.PI / 30)
    }
    c.rotate(1.8)
    rect('#191d1e', -4, -62, 8, 69)
    c.rotate(-2.77)
    rect('#191d1e', -3, -95, 6, 105)
    c.restore()
    circle('#232322', 128, 128, 9)
  } else if (id === ARCHIVE) {
    fill('#7e2919')
    rect('#bda163', 8, 8, 240, 240)
    rect('#85331f', 11, 11, 234, 234)
    label('記 録', 40, 108, 178, 91)
    label('水 瀬 町　文 書 室', 34, 195, 190, 26)
  } else if (id === VEND) {
    fill('#a72f22')
    rect('#dedcd5', 7, 5, 242, 147)
    const colors = ['#e54828', '#2b699a', '#3e8539', '#c67a22', '#ddc798', '#ac2b19']
    for (let i = 0; i < 3; i++) {
      rect('#293339', 12, 9 + 46 * i, 232, 40)
      for (let j = 0; j < 10; j++) {
        const x = 16 + j * 23,
          y = 13 + i * 46
        rect('#ddd8bf', x, y, 15, 24)
        rect(colors[(j + 3 * i) % 6], x, y + 3, 15, 18)
        rect('#faf7e6', x + 3, y + 6, 9, 4)
        rect('#c19b58', x + 3, y + 27, 9, 2)
      }
    }
    label('水瀬天然水', 15, 186, 132, 24)
    rect('#372f2d', 165, 160, 75, 44)
    circle('#c7bc92', 214, 177, 10)
    rect('#272426', 35, 212, 188, 31)
  } else if (id === FAN || id === COVER) {
    fill(id === FAN ? '#c2c3bf' : '#4a4842')
    circle('#292926', 128, 128, 122)
    for (let i = 0; i < 16; i++) {
      circle('#72716c', 128, 128, 118 - i * 7)
      circle('#2f3030', 128, 128, 115 - i * 7)
    }
    c.save()
    c.translate(128, 128)
    for (let i = 0; i < 12; i++) {
      rect('#868783', -1, -118, 3, 120)
      c.rotate(Math.PI / 6)
    }
    c.restore()
    circle('#6a6d6b', 128, 128, 18)
  } else if (id === BANNER || id === STOP || id === STONE) {
    fill(id === BANNER ? '#8f3222' : id === STOP ? '#555550' : '#383b38')
    const word = id === BANNER ? '営業中' : id === STOP ? '止まれ' : '記録之碑'
    Array.from(word).forEach((l, i) =>
      label(l, 56, ((i + 0.5) * 256) / word.length, 144, 206 / word.length),
    )
  } else if (id === POSTER) {
    fill('#eae0c7')
    rect('#427476', 12, 68, 232, 140)
    circle('#e9b157', 166, 119, 43)
    label('水瀬 夏まつり', 16, 36, 218, 34, '#264543')
    label('八月十六日　柳橋河畔', 22, 232, 210, 20, '#674b32')
  } else if (id === SPEED) {
    fill('#a33120')
    circle('#f5f3dc', 128, 128, 98)
    label('30', 55, 136, 146, 96, '#1e3953', 'sans-serif')
  } else {
    fill('#274c64')
    label('←　柳 橋　　 時計塔 ↑', 13, 71, 228, 61)
    rect('#f3ecce', 10, 119, 236, 3)
    label('水瀬町　　東町通り →', 16, 181, 224, 46)
  }
  for (let i = 0; i < 2800; i++)
    rect(i % 2 ? '#ddc79721' : '#27231726', Math.random() * 256, Math.random() * 256, 1, 1)
}

async function load(name) {
  const im = new Image()
  im.src = 'art/' + name
  await im.decode()
  return im
}

// These layers are sampled by shaders or copied into the glass/water layers.
export const secondaryLayers = [4, 44, 76, 81, 82, 86, 109]
export async function materials(gl, used, progress) {
  const size = 256
  const canvas = document.createElement('canvas')
  canvas.width = canvas.height = size
  const c = canvas.getContext('2d', { willReadFrequently: true })
  c.imageSmoothingQuality = 'high'
  const array = gl.TEXTURE_2D_ARRAY
  gl.activeTexture(gl.TEXTURE0)
  gl.bindTexture(array, gl.createTexture())
  gl.texStorage3D(array, 9, gl.RGBA8, size, size, BOARD + 1)
  gl.texParameteri(array, gl.TEXTURE_MIN_FILTER, gl.LINEAR_MIPMAP_LINEAR)
  gl.texParameteri(array, gl.TEXTURE_WRAP_S, gl.MIRRORED_REPEAT)
  gl.texParameteri(array, gl.TEXTURE_WRAP_T, gl.MIRRORED_REPEAT)
  const aniso = gl.getExtension('EXT_texture_filter_anisotropic')
  if (aniso)
    gl.texParameterf(
      array,
      aniso.TEXTURE_MAX_ANISOTROPY_EXT,
      Math.min(4, gl.getParameter(aniso.MAX_TEXTURE_MAX_ANISOTROPY_EXT)),
    )
  function upload(id) {
    gl.texSubImage3D(
      array,
      0,
      0,
      0,
      id,
      size,
      size,
      1,
      gl.RGBA,
      gl.UNSIGNED_BYTE,
      c.getImageData(0, 0, size, size).data,
    )
  }
  // Decode one sheet at a time. Trim the contact-sheet seams before mipmapping.
  const sheets = TREE / 9
  for (let i = 0; i < sheets; i++) {
    const im = await load(String(i).padStart(2, '0') + '.webp')
    const s = im.width / 3
    for (let j = 0; j < 9; j++) {
      const id = i * 9 + j
      if (!used.has(id) && !secondaryLayers.includes(id)) continue
      c.drawImage(im, (j % 3) * s + 4, Math.floor(j / 3) * s + 4, s - 8, s - 8, 0, 0, size, size)
      upload(id)
      if (id === 76) {
        upload(GLASS)
        upload(WATER)
      }
    }
    progress(0.1 + (0.67 * (i + 1)) / sheets)
  }
  const trees = await load('woods.webp')
  for (let i = 0; i < 6; i++) {
    c.clearRect(0, 0, size, size)
    c.drawImage(trees, 512 * (i % 3) + 2, Math.floor(i / 3) * 512 + 3, 508, 498, 0, 0, size, size)
    upload(TREE + i)
  }
  for (let k = 0; k < 3; k++) {
    c.clearRect(0, 0, 256, 256)
    for (let i = 0; i < 235; i++) {
      const x = 16 + Math.random() * 224,
        y = 9 + Math.random() * 170
      const dx = x + (Math.random() - 0.5) * 112
      c.beginPath()
      c.moveTo(x, 256)
      c.quadraticCurveTo((x + dx) / 2, y, dx, y)
      c.lineTo(x + 2.4, 256)
      c.fillStyle = ['#8b9142', '#525e32', '#93a147', '#74843b'][i % 4]
      c.fill()
      if (k && i % 5 === 0) {
        c.fillStyle = k === 1 ? '#f4ce56' : '#fff6df'
        c.fillRect(dx, y, 4, 4)
      }
    }
    upload(GRASS + k)
  }
  for (let i = SIGN; i <= BOARD; i++) {
    drawSign(c, i)
    upload(i)
  }
  gl.generateMipmap(array)
  progress(0.84)
  const sky = await load('sky.jpg')
  gl.activeTexture(gl.TEXTURE3)
  gl.bindTexture(gl.TEXTURE_2D, gl.createTexture())
  gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGB, gl.RGB, gl.UNSIGNED_BYTE, sky)
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.LINEAR)
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE)
  await reflection(gl, gl.TEXTURE4, 'village')
  await reflection(gl, gl.TEXTURE5, 'banks')
  progress(0.93)
}

// Six 90° raster captures per location, baked from this town, ordered ±X, ±Y, ±Z.
async function reflection(gl, unit, name) {
  const image = await load(name + '.jpg')
  const canvas = document.createElement('canvas')
  canvas.width = canvas.height = image.width / 3
  const c = canvas.getContext('2d', { willReadFrequently: true })
  gl.activeTexture(unit)
  gl.bindTexture(gl.TEXTURE_CUBE_MAP, gl.createTexture())
  for (let i = 0; i < 6; i++) {
    c.drawImage(image, -(i % 3) * canvas.width, -Math.floor(i / 3) * canvas.height)
    gl.texImage2D(gl.TEXTURE_CUBE_MAP_POSITIVE_X + i, 0, gl.RGB, gl.RGB, gl.UNSIGNED_BYTE, canvas)
  }
  gl.texParameteri(gl.TEXTURE_CUBE_MAP, gl.TEXTURE_MIN_FILTER, gl.LINEAR_MIPMAP_LINEAR)
  gl.generateMipmap(gl.TEXTURE_CUBE_MAP)
}
