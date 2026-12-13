// World units are metres. X points east, negative Z points north, Y points up.
export const clamp = (x, a, b) => Math.max(a, Math.min(b, x))
export const norm = (a) => {
  const l = Math.hypot(...a) || 1
  return a.map((v) => v / l)
}
export const cross = (a, b) => [
  a[1] * b[2] - a[2] * b[1],
  a[2] * b[0] - a[0] * b[2],
  a[0] * b[1] - a[1] * b[0],
]
const minus = (a, b) => a.map((v, i) => v - b[i])
const dot = (a, b) => a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
const up = [0, 1, 0]
const light = norm([-0.85, 1.12, 0.56])
const east = norm(cross(up, light)),
  north = cross(light, east)
const shadowRadius = 128
export const TREE = 216,
  GRASS = TREE + 6,
  WATER = TREE + 9,
  GLASS = TREE + 10,
  SIGN = TREE + 11

// A single indexed, interleaved stream per spatial cell. No per-building draw calls.
export class Geometry {
  cells = new Map()
  materials = new Set()
  detail = false
  quad(a, b, c, d, tex, tint = 0xffffff, u = 1, v = 1, n = null, uv0 = 0, uv1 = 0, base = 1) {
    const cutout = tex >= TREE && tex < WATER
    const span = Math.abs(a[0]) > 112 || Math.abs(a[2]) > 110 ? 80 : 24
    const key = [cutout, Math.floor(a[0] / span), Math.floor(a[2] / span), span, this.detail].join(',')
    let cell = this.cells.get(key)
    if (!cell) {
      cell = {
        cutout,
        count: 0,
        data: new Float32Array(3072),
        min: a.slice(),
        max: a.slice(),
        detail: this.detail,
      }
      this.cells.set(key, cell)
    }
    this.materials.add(tex)
    if (cell.count * 12 === cell.data.length) {
      const temp = new Float32Array(cell.data.length * 2)
      temp.set(cell.data)
      cell.data = temp
    }
    const normal = n || norm(cross(minus(b, a), minus(d, a)))
    const color =
      typeof tint === 'number' ? [(tint >> 16) / 255, ((tint >> 8) & 255) / 255, (tint & 255) / 255] : tint
    let k = cell.count * 12
    const pts = [a, b, c, d]
    for (let j = 0; j < 4; j++) {
      const p = pts[j],
        data = cell.data,
        shade = j < 2 ? base : 1
      for (let i = 0; i < 3; i++) {
        cell.min[i] = Math.min(cell.min[i], p[i])
        cell.max[i] = Math.max(cell.max[i], p[i])
        data[k++] = p[i]
      }
      data[k++] = uv0 + (j === 1 || j === 2 ? u : 0)
      data[k++] = uv1 + (j < 2 ? v : 0)
      data[k++] = tex
      for (let i = 0; i < 3; i++) data[k++] = normal[i]
      for (let i = 0; i < 3; i++) data[k++] = color[i] * shade
    }
    cell.count += 4
  }
}

const attributes = `
layout(location=0) in vec3 pos;
layout(location=1) in vec3 uv;
layout(location=2) in vec3 normal;
layout(location=3) in vec3 tint;`
const shadowMatrix = `
uniform mat3 sunFrame;
vec3 solar(vec3 p) {
    return (sunFrame*p) / vec3(${shadowRadius}.0,${shadowRadius}.0,-215.0);
}`
const shadowVert = `#version 300 es
${attributes}
${shadowMatrix}
out vec3 st;
void main() {
    st=uv;
    gl_Position=vec4(solar(pos),1.);
}`
const alphaTest = `bool cutout(float id) {return id>=${TREE}. && id<${WATER}.;}`
const shadowFrag = `#version 300 es
precision highp float;
precision highp sampler2DArray;
uniform sampler2DArray tiles;
in vec3 st;
${alphaTest}
void main() {
    if (cutout(round(st.z)) && texture(tiles,st).a<.42) discard;
}`
const vertex = `#version 300 es
${attributes}
${shadowMatrix}
uniform vec3 eye;
uniform mat3 basis;
uniform vec2 lens;
out vec3 st, albedo, N, W, shadow;
void main() {
    vec3 p=basis*(pos-eye);
    gl_Position=vec4(p.xy*lens, p.z*1.00026-.14002,p.z);
    st=uv; albedo=tint; N=normal; W=pos;
    shadow=solar(pos+normal*.052)*.5+.5;
}`
const atmosphere = `
uniform sampler2D sky;
uniform vec3 sun;
const vec3 haze=vec3(.775,.84,.87);
vec3 skyColor(vec3 d) {
    vec2 p=vec2(.938+atan(d.x,-d.z)*.15915494,.5-asin(clamp(d.y,-1.,1.))*.31830989);
    vec3 c=texture(sky,p).rgb;
    c=mix(c,vec3(.25,.58,.8),.16);
    c=mix(haze,c,smoothstep(-.06,.24,d.y));
    return c+vec3(1.,.83,.55)*pow(max(0.,dot(d,sun)),24.)*.16;
}
vec3 finish(vec3 c) {
    c=(c-.37)*1.065+.38;
    return c-.40*max(c-.88,vec3(0.));
}`
const skyVert = `#version 300 es
out vec3 ray;
uniform mat3 basis;
uniform vec2 lens;
void main() {
    vec2 v=vec2(gl_VertexID==1?3.:-1.,gl_VertexID==2?3.:-1.);
    gl_Position=vec4(v,1.,1.);
    ray=vec3(v/lens,1.)*basis;
}`
const skyFrag = `#version 300 es
precision highp float;
in vec3 ray;
out vec4 frag;
${atmosphere}
void main(){frag=vec4(finish(skyColor(normalize(ray))),1.);}`
const fragment = (foliage) => `#version 300 es
precision highp float;
precision highp sampler2DArray;
precision highp sampler2DShadow;
uniform sampler2DArray tiles;
uniform sampler2DShadow depths;
uniform sampler2D occlusion;
uniform samplerCube village, banks;
uniform float time, texel;
uniform vec3 eye;
in vec3 st, albedo, N, W, shadow;
out vec4 frag;
${atmosphere}
${alphaTest}
float sunlight() {
    if (any(greaterThan(abs(shadow.xy-.5), vec2(.499)))) return 1.;
    vec3 p=shadow-vec3(0.,0.,.00019);
    vec2 o=texel*vec2(.76,.31);
    return .25*(texture(depths,p+vec3(o,0.))+texture(depths,p-vec3(o,0.))
        +texture(depths,p+vec3(o.y,-o.x,0.))+texture(depths,p-vec3(o.y,-o.x,0.)));
}
void main() {
    float id=round(st.z);
    vec3 view=W-eye;
    float dist=length(view);
    vec3 dir=view/dist;
    vec3 n=normalize(N);
    vec4 tex=texture(tiles,st);
    bool leaves=${foliage ? 'true' : 'false'};
    ${foliage ? 'if (tex.a<.305) discard;' : ''}
    vec3 base=tex.rgb*albedo;
    if (leaves && id<${GRASS}.) {
        vec3 leafDetail=texture(tiles,vec3(vec2(W.x+.42*W.z,W.y-.67*W.z)*.73,4.)).rgb;
        base*=.785+dot(leafDetail,vec3(.12,.305,.065));
    }
    float ndl=leaves?.65:max(0.,dot(n,sun));
    float sunlit=sunlight();
    if(id==108.) {
        vec3 wear=texture(tiles,vec3(W.xz*.158,109.)).rgb;
        base=mix(base,wear,.22);
        base*=1.-.076*cos(3.88*W.x)*step(abs(W.x),3.);
    }
    float shade=texture(occlusion,W.xz/240.+.5).r;
    vec3 ambient=mix(vec3(.42,.41,.425),vec3(.67,.748,.848),.5+.5*n.y);
    vec3 diffuse=vec3(.57,.514,.42)*ndl*sunlit;
    // Tinted skylight, ground contact and direct sun are evaluated separately.
    if(leaves) {
        base=mix(base,vec3(dot(base,vec3(.31,.54,.15))),.165);
        ambient=vec3(.61,.69,.715);
        sunlit=mix(.3,1.,sunlit);
        diffuse=vec3(.405,.368,.255)*sunlit;
    }
    // Diffuse bounce from the warm wood and plaster of the open houses.
    if((id>=153. && id<=188.) || (id>=198. && id<216.)) ambient+=vec3(.135,.092,.051);
    vec3 c=base*(ambient+diffuse);
    if(id==${WATER}.) {
        vec2 a=texture(tiles,vec3(st.xy+time*vec2(.024,-.042),81.)).rg;
        vec2 b=texture(tiles,vec3(st.yx*.71+time*.023,86.)).gr;
        vec3 ripple=normalize(vec3((a.x+b.x-.64)*.26,1.,(a.y+b.y-.64)*.19));
        float glint=pow(max(0.,dot(reflect(dir,ripple),sun)),160.);
        vec3 water=texture(tiles,vec3(st.xy*.27+a*.14,82.)).rgb;
        vec3 waterRay=reflect(dir,ripple);
        vec3 environment=textureLod(banks,waterRay,.9).rgb;
        environment=mix(environment,skyColor(waterRay),smoothstep(.42,.82,waterRay.y));
        c=mix(water*vec3(.51,.66,.56),environment,.27+.57*pow(1.-abs(dot(n,dir)),2.));
        c=c*(.65+sunlit*.38)+glint*sunlit;
    } else if(id==${GLASS}.) {
        vec3 r=reflect(dir,n);
        float f=pow(1.-abs(dot(dir,n)),3.);
        vec3 reflection=textureLod(village,r,1.18).rgb;
        reflection=mix(reflection,vec3(.225,.267,.275),.1);
        c=mix(base*vec3(.46,.51,.56),reflection,.57+.26*f);
    } else if(id<${TREE}. && n.y>.8) {
        // Larger patches break up the repetition of the 1–3 metre source tiles.
        float patina=texture(tiles,vec3(W.xz*.062,44.)).r;
        c*=.765+.375*patina;
        c+=.065*sunlit*pow(max(0.,dot(sun,reflect(dir,n))),12.);
        c*=shade;
    }
    float air=1.-exp(-dist*(.0025+.0000042*min(dist,300.)));
    vec3 fog=mix(haze,vec3(.995,.915,.76),.45*pow(max(0.,dot(dir,sun)),5.));
    c=mix(c,fog,air);
    frag=vec4(finish(c),1.);
}`

function compile(gl, vs, fs) {
  const p = gl.createProgram()
  for (const [type, src] of [
    [gl.VERTEX_SHADER, vs],
    [gl.FRAGMENT_SHADER, fs],
  ]) {
    const shader = gl.createShader(type)
    gl.shaderSource(shader, src)
    gl.compileShader(shader)
    if (!gl.getShaderParameter(shader, gl.COMPILE_STATUS)) throw Error(gl.getShaderInfoLog(shader))
    gl.attachShader(p, shader)
    gl.deleteShader(shader)
  }
  gl.linkProgram(p)
  if (!gl.getProgramParameter(p, gl.LINK_STATUS)) throw Error(gl.getProgramInfoLog(p))
  const uniforms = {}
  for (let i = 0; i < gl.getProgramParameter(p, gl.ACTIVE_UNIFORMS); i++) {
    const name = gl.getActiveUniform(p, i).name
    uniforms[name] = gl.getUniformLocation(p, name)
  }
  return { p, u: uniforms }
}

export function renderer(canvas, gl, geometry, ao) {
  const opaque = compile(gl, vertex, fragment(false))
  const foliage = compile(gl, vertex, fragment(true))
  const sky = compile(gl, skyVert, skyFrag)
  const shadow = compile(gl, shadowVert, shadowFrag)
  const size = Math.min(3072, gl.getParameter(gl.MAX_TEXTURE_SIZE))
  const cells = [...geometry.cells.values()]
  const indices = new Uint32Array((Math.max(...cells.map((c) => c.count)) / 4) * 6)
  for (let i = 0, j = 0; i < indices.length; i += 6, j += 4)
    indices.set([j, j + 1, j + 2, j, j + 2, j + 3], i)
  const buffer = gl.createBuffer()
  gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, buffer)
  gl.bufferData(gl.ELEMENT_ARRAY_BUFFER, indices, gl.STATIC_DRAW)
  for (const c of cells) {
    c.center = c.min.map((v, i) => (v + c.max[i]) * 0.5)
    c.radius = Math.hypot(...minus(c.center, c.min))
    c.vao = gl.createVertexArray()
    gl.bindVertexArray(c.vao)
    gl.bindBuffer(gl.ARRAY_BUFFER, gl.createBuffer())
    gl.bufferData(gl.ARRAY_BUFFER, c.data.subarray(0, c.count * 12), gl.STATIC_DRAW)
    gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, buffer)
    c.data = null
    for (let i = 0; i < 4; i++) {
      gl.enableVertexAttribArray(i)
      gl.vertexAttribPointer(i, 3, gl.FLOAT, false, 48, i * 12)
    }
  }
  const draw = (c) => {
    gl.bindVertexArray(c.vao)
    gl.drawElements(gl.TRIANGLES, c.count * 1.5, gl.UNSIGNED_INT, 0)
  }
  gl.activeTexture(gl.TEXTURE2)
  gl.bindTexture(gl.TEXTURE_2D, gl.createTexture())
  gl.texImage2D(gl.TEXTURE_2D, 0, gl.R8, gl.RED, gl.UNSIGNED_BYTE, ao)
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.LINEAR)
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE)
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE)
  const sunFrame = new Float32Array([0, 1, 2].flatMap((i) => [east[i], north[i], light[i]]))
  gl.activeTexture(gl.TEXTURE1)
  const depth = gl.createTexture()
  gl.bindTexture(gl.TEXTURE_2D, depth)
  gl.texStorage2D(gl.TEXTURE_2D, 1, gl.DEPTH_COMPONENT24, size, size)
  for (const param of [gl.TEXTURE_MIN_FILTER, gl.TEXTURE_MAG_FILTER])
    gl.texParameteri(gl.TEXTURE_2D, param, gl.LINEAR)
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_COMPARE_MODE, gl.COMPARE_REF_TO_TEXTURE)
  const frame = gl.createFramebuffer()
  gl.bindFramebuffer(gl.FRAMEBUFFER, frame)
  gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.DEPTH_ATTACHMENT, gl.TEXTURE_2D, depth, 0)
  gl.drawBuffers([gl.NONE])
  gl.readBuffer(gl.NONE)
  if (gl.checkFramebufferStatus(gl.FRAMEBUFFER) !== gl.FRAMEBUFFER_COMPLETE)
    throw Error('影の生成に失敗しました')
  gl.viewport(0, 0, size, size)
  gl.enable(gl.DEPTH_TEST)
  gl.clear(gl.DEPTH_BUFFER_BIT)
  gl.useProgram(shadow.p)
  gl.uniformMatrix3fv(shadow.u.sunFrame, false, sunFrame)
  gl.enable(gl.POLYGON_OFFSET_FILL)
  gl.polygonOffset(1.25, 1)
  for (const c of cells) if (!c.detail && Math.hypot(...c.center) < 156) draw(c)
  gl.disable(gl.POLYGON_OFFSET_FILL)
  gl.bindFramebuffer(gl.FRAMEBUFFER, null)
  gl.deleteFramebuffer(frame)
  for (const { p, u } of [opaque, foliage, sky]) {
    gl.useProgram(p)
    gl.uniform1i(u.sky, 3)
    gl.uniform3fv(u.sun, light)
  }
  for (const scene of [opaque, foliage]) {
    gl.useProgram(scene.p)
    gl.uniform1i(scene.u.depths, 1)
    gl.uniform1i(scene.u.occlusion, 2)
    gl.uniform1i(scene.u.village, 4)
    gl.uniform1i(scene.u.banks, 5)
    gl.uniform1f(scene.u.texel, 1 / size)
    gl.uniformMatrix3fv(scene.u.sunFrame, false, sunFrame)
  }
  gl.depthFunc(gl.LEQUAL)
  return (eye, yaw, pitch, t) => {
    const co = Math.cos(yaw),
      si = Math.sin(yaw),
      cp = Math.cos(pitch),
      sp = Math.sin(pitch)
    const f = [si * cp, sp, -co * cp],
      r = [co, 0, si],
      v = cross(r, f)
    const aspect = canvas.width / canvas.height
    const fy = Math.max(1.64, aspect * 0.817),
      fx = fy / aspect
    const basis = new Float32Array([0, 1, 2].flatMap((i) => [r[i], v[i], f[i]]))
    gl.viewport(0, 0, canvas.width, canvas.height)
    gl.clear(gl.DEPTH_BUFFER_BIT)
    for (const scene of [opaque, foliage]) {
      gl.useProgram(scene.p)
      gl.uniform3fv(scene.u.eye, eye)
      gl.uniform1f(scene.u.time, t % 8192)
      gl.uniformMatrix3fv(scene.u.basis, false, basis)
      gl.uniform2f(scene.u.lens, fx, fy)
      const queue = []
      for (const c of cells) {
        if (c.cutout !== (scene === foliage)) continue
        const d = minus(c.center, eye),
          z = dot(d, f),
          rad = c.radius
        if (z < -rad || (c.detail && z > 60 + rad)) continue
        if (Math.abs(dot(d, r)) * fx > z + rad * (1 + fx) || Math.abs(dot(d, v)) * fy > z + rad * (1 + fy))
          continue
        c.distance = z
        queue.push(c)
      }
      queue.sort((a, b) => a.distance - b.distance)
      for (const c of queue) draw(c)
    }
    gl.bindVertexArray(null)
    gl.useProgram(sky.p)
    gl.uniformMatrix3fv(sky.u.basis, false, basis)
    gl.uniform2f(sky.u.lens, fx, fy)
    gl.drawArrays(gl.TRIANGLES, 0, 3)
    return (point) => {
      const a = minus(point, eye),
        z = dot(a, f)
      return z > 0.1 ? [(1 + (dot(a, r) * fx) / z) * 0.5, (1 - (dot(a, v) * fy) / z) * 0.5] : null
    }
  }
}
