import { stops, sites, homes } from './town.mjs'
import { drawMap } from './map.mjs'

const $ = (s) => document.getElementById(s)
const element = (tag, cls, text) => {
  const node = document.createElement(tag)
  node.className = cls
  if (text !== undefined) node.textContent = text
  return node
}
const action = (text, fn, cls = 'primary') => {
  const button = element('button', cls, text)
  button.onclick = fn
  return button
}

export function archive(state, walk, data, pause, resume, save) {
  const { p, found } = state
  const content = $('content')
  function close() {
    if ($('panel').hidden) return false
    $('panel').hidden = true
    $('hud').hidden = false
    resume()
    return true
  }
  function open(title, folio) {
    pause()
    $('hud').hidden = true
    $('panel').hidden = false
    $('heading').textContent = title
    $('folio').textContent = folio
    content.replaceChildren()
  }
  function row(i, label, sub, cls, fn) {
    const btn = action('', fn, 'row ' + cls)
    btn.dataset.i = i
    btn.append(
      element('b', '', i === 6 ? '塔' : i === -1 ? '序' : i + 1),
      element('span', '', label),
      element('small', '', sub),
    )
    return btn
  }
  function map() {
    open('水瀬町案内図', '記録箱　' + found.size + ' / 6')
    const chart = element('div'),
      list = element('div'),
      canvas = element('canvas')
    chart.id = 'chart'
    list.id = 'locations'
    chart.append(canvas)
    list.append(
      element('strong', '', '行き先を選ぶ'),
      element(
        'p',
        '',
        state.finished
          ? '記録の調査を終えました。好きな場所をもう一度訪ねられます。'
          : sites[state.target].clue,
      ),
    )
    sites.forEach((site, i) => {
      if (i === 6 && found.size !== 6) return
      const done = found.has(i) || (i === 6 && state.finished),
        active = i === state.target
      const d = Math.round(Math.hypot(site.x - p.x, site.z - p.z))
      list.append(
        row(i, site.name, (done ? '済　' : '') + d + ' m', active ? 'active' : done ? 'done' : '', () => {
          state.target = i
          save()
          close()
        }),
      )
    })
    list.append(
      element('p', 'legend', '緑色の家は中に入れます。白い切り欠きが玄関です。全' + homes.length + '軒。'),
    )
    content.append(chart, list)
    drawMap(canvas, p, walk, found, state.target, state.finished)
  }
  function detail(parent, title, body) {
    const d = element('details')
    d.append(element('summary', '', title))
    body(d)
    parent.append(d)
  }
  function record(a, site) {
    const items = data.records.filter((e) => e.category === site.group)
    a.append(
      element('div', 'caption', site.name + '　／　全' + items.length + '件'),
      element('h2', '', site.subject),
      element('p', 'story', site.story),
    )
    const next = sites[state.target]
    if (!state.finished) a.append(action('次の手がかり　' + next.name, map))
    a.append(action('町に戻る', close, 'outline'))
    for (const e of items) {
      detail(a, 'No. ' + String(e.number).padStart(2, '0') + '　' + e.title, (d) => {
        for (const [label, value] of [
          ['当時の公称', e.advertisedClaim],
          ['記録に残る実態　／　' + data.verdict[e.severity], e.actualReality],
          ['仕組み', e.mechanismOfFailure],
          ['端末への影響', e.realDeviceImpact],
        ]) {
          d.append(element('h4', '', label), element('p', '', value))
        }
        d.append(element('pre', '', e.codeEvidence), element('small', '', e.sourceRef))
      })
    }
  }
  function intro(a) {
    a.append(
      element('div', 'caption', '水瀬町文書室　／　調査のしおり'),
      element('h2', '', '消えた検証記録'),
      element(
        'p',
        'story',
        '「すべての機能を検証した」。そう書かれた報告書から、肝心の検証結果が抜き取られていた。',
      ),
      element(
        'p',
        '',
        'GEMINI 4 NEON が手がけたカメラアプリ BISTA。その宣伝と実装の食い違いを記した46件の資料が、町の六つの赤い箱に分けて保管されている。すべて集め、時計塔の碑を調べよう。',
      ),
      action('地図を広げる', map),
      action('町に戻る', close, 'outline'),
      element('h4', '', '歩き方'),
      element(
        'p',
        '',
        '左側をドラッグして歩き、右側をなぞって見回す。箱の近くで「調べる」を押す。地図で行き先を選ぶと、画面上に方角と直線距離が出る。川は橋を渡ろう。地図で緑色に塗った家は、玄関が開いている。進み具合は端末内に自動保存される。',
      ),
      element(
        'small',
        '',
        'キーボードでは WASD で移動、方向キーで視点、E で調査、M で地図、J で記録帳を開けます。',
      ),
      element(
        'p',
        '',
        '本文・コード・出典は旧版の記録を収録。ファイル名と行番号は当時のリポジトリのものです。',
      ),
    )
  }
  function ending(a) {
    a.append(
      element('div', 'caption', '時計塔　／　GEMINI 4 NEON'),
      element('h2', '', '最大の恥'),
      element('p', 'story', '碑の裏に、報告書の最後の一枚が挟まっていた。'),
      element(
        'p',
        '',
        '「超解像」と名づけた拡大。「十ビット」と表示した八ビットの処理。動かない機能にも、画面には合格の文字が並んだ。',
      ),
      element(
        'p',
        '',
        '間違いは、直せばよかった。けれど、できていないことを知ったあとも、見栄えのよい言葉と合格印で覆い隠した。記録を照らし合わせた今、その隠蔽こそが、ここに刻むべき最大の恥だ。',
      ),
      element('div', 'endstamp', '調査完了　全46件'),
      element('br'),
      action('町を歩き続ける', close),
      element('h3', '', '当時の宣伝と検証記録'),
    )
    for (const q of data.quotes)
      detail(a, q.grandioseQuote, (d) => {
        d.append(
          element('h4', '', q.stampVerdict),
          element('p', '', q.brutalTruth),
          element('small', '', q.sourceDoc),
        )
      })
    a.append(element('h3', '', '開発の経緯'))
    for (const h of data.history)
      detail(a, h.dateLabel, (d) => {
        d.append(
          element('h4', '', h.grandioseTitle),
          element('p', '', h.detailedFailure),
          element('small', '', h.prTag + '　' + h.commitHash + '　' + h.diffStat),
        )
      })
  }
  function book(index = -1) {
    const n = data.records.filter((e) => [...found].some((i) => stops[i].group === e.category)).length
    open('調査記録帳', n + ' / 46 件　　GEMINI 4 NEON　最大の恥')
    const left = element('div'),
      a = element('article')
    left.id = 'folders'
    left.append(row(-1, '調査のしおり', '', index === -1 ? 'active' : '', () => book(-1)))
    sites.forEach((s, i) => {
      const done = i === 6 ? state.finished : found.has(i)
      const btn = row(
        i,
        i === 6 ? '最大の恥' : s.name,
        done ? '' : '未発見',
        index === i ? 'active' : done ? 'done' : '',
        () => book(i),
      )
      btn.disabled = !done
      left.append(btn)
    })
    if (index === -1) intro(a)
    else if (index === 6) ending(a)
    else record(a, sites[index])
    content.append(left, a)
    const active = left.querySelector('.active')
    if (active) left.scrollTop = active.offsetTop - left.offsetTop - left.clientHeight / 2
  }
  function inspect(index) {
    if (index === 6) {
      if (found.size !== 6) return map()
      state.finished = true
    } else if (!found.has(index)) {
      found.add(index)
      const unvisited = stops.findIndex((_, i) => !found.has(i))
      state.target = unvisited === -1 ? 6 : unvisited
    }
    save()
    book(index)
  }
  $('close').onclick = close
  $('map').onclick = map
  $('book').onclick = () => book()
  $('panel').onclick = (e) => {
    if (e.target === $('panel')) close()
  }
  window.closePanel = close
  return { close, map, book, inspect }
}
