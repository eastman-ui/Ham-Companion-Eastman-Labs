import { Map, Marker, MercatorCoordinate } from './maplibre-gl.mjs';

const note = document.getElementById('note');
const spin = document.getElementById('spin');
const compass = document.getElementById('compass');
const fail = (m) => { note.textContent = m; console.error(m); };

/** The line of sight and a see-through curtain down to the ground, at their real heights above the hills. */
function sightLayer(points, exaggeration) {
  const at = (p, alt) => { const c = MercatorCoordinate.fromLngLat([p.lon, p.lat], alt * exaggeration); return [c.x, c.y, c.z]; };
  const o = at(points[0], 0); // small numbers relative to the start keep 32-bit floats exact enough
  const rel = (v) => [v[0] - o[0], v[1] - o[1], v[2] - o[2]];
  const line = [], curtain = [];
  for (let i = 1; i < points.length; i++) {
    const p = points[i - 1], q = points[i], color = q.color;
    const a = rel(at(p, p.sight)), b = rel(at(q, q.sight)), ga = rel(at(p, p.ground)), gb = rel(at(q, q.ground));
    // position, the segment's other end, which side of the line, color
    const put = (to, v, w, side) => to.push(...v, ...w, side, ...color);
    put(line, a, b, 1); put(line, a, b, -1); put(line, b, a, -1);
    put(line, b, a, -1); put(line, a, b, -1); put(line, b, a, 1);
    for (const v of [a, ga, b, b, ga, gb]) put(curtain, v, v, 0);
  }
  let program, buffer, loc;
  const lines = line.length / 10;
  return {
    id: 'sight', type: 'custom', renderingMode: '3d',
    onAdd(map, gl) {
      const shader = (type, src) => {
        const s = gl.createShader(type); gl.shaderSource(s, src); gl.compileShader(s);
        if (!gl.getShaderParameter(s, gl.COMPILE_STATUS)) throw new Error(gl.getShaderInfoLog(s));
        return s;
      };
      program = gl.createProgram();
      gl.attachShader(program, shader(gl.VERTEX_SHADER, `
        uniform mat4 m; uniform vec2 px; attribute vec3 a, b; attribute float side; attribute vec3 color; varying vec3 c;
        void main() {
          vec4 p = m * vec4(a, 1.0), q = m * vec4(b, 1.0);
          if (side != 0.0) {
            vec2 d = (q.xy / q.w - p.xy / p.w) / px;
            vec2 n = length(d) > 0.0 ? normalize(vec2(-d.y, d.x)) : vec2(0.0, 1.0);
            p.xy += n * side * px * p.w;
          }
          c = color; gl_Position = p;
        }`));
      gl.attachShader(program, shader(gl.FRAGMENT_SHADER, 'precision mediump float; varying vec3 c; uniform float alpha; void main() { gl_FragColor = vec4(c * alpha, alpha); }'));
      gl.linkProgram(program);
      if (!gl.getProgramParameter(program, gl.LINK_STATUS)) throw new Error(gl.getProgramInfoLog(program));
      loc = Object.fromEntries(['a', 'b', 'side', 'color'].map((n) => [n, gl.getAttribLocation(program, n)]));
      buffer = gl.createBuffer(); gl.bindBuffer(gl.ARRAY_BUFFER, buffer);
      gl.bufferData(gl.ARRAY_BUFFER, new Float32Array([...line, ...curtain]), gl.STATIC_DRAW);
    },
    render(gl, args) {
      const m = Array.from(args.defaultProjectionData.mainMatrix);
      for (let r = 0; r < 4; r++) m[12 + r] += m[r] * o[0] + m[4 + r] * o[1] + m[8 + r] * o[2];
      gl.useProgram(program); gl.bindVertexArray(null); gl.bindBuffer(gl.ARRAY_BUFFER, buffer);
      let at = 0;
      for (const [n, size] of [['a', 3], ['b', 3], ['side', 1], ['color', 3]]) {
        gl.enableVertexAttribArray(loc[n]); gl.vertexAttribPointer(loc[n], size, gl.FLOAT, false, 40, at * 4); at += size;
      }
      const u = (n) => gl.getUniformLocation(program, n);
      gl.uniformMatrix4fv(u('m'), false, new Float32Array(m));
      const width = 2.5 * devicePixelRatio; // half the line, in pixels
      gl.uniform2f(u('px'), 2 * width / gl.drawingBufferWidth, 2 * width / gl.drawingBufferHeight);
      gl.enable(gl.BLEND); gl.blendFunc(gl.ONE, gl.ONE_MINUS_SRC_ALPHA); gl.depthMask(false); gl.disable(gl.CULL_FACE);
      const draw = (alpha, from, count) => { gl.uniform1f(u('alpha'), alpha); gl.drawArrays(gl.TRIANGLES, from, count); };
      gl.disable(gl.DEPTH_TEST); draw(0.4, 0, lines); // faint where a hill hides it
      gl.enable(gl.DEPTH_TEST); gl.depthFunc(gl.LEQUAL); draw(0.22, lines, curtain.length / 10); draw(1, 0, lines);
      for (const n in loc) gl.disableVertexAttribArray(loc[n]);
    },
  };
}

const rgb = (hex) => [1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16) / 255);

try {
  const scene = await (await fetch('scene.json')).json();
  let style;
  try { style = await (await fetch(scene.style)).json(); }
  catch { style = { version: 8, sources: {}, layers: [{ id: 'background', type: 'background', paint: { 'background-color': '#1b2126' } }] }; } // no internet: hills only
  const online = style.layers.some((l) => l.id === 'water');
  // Height colors replace the flat land colors; the sea goes on top of them because the height data is patchy near the coast.
  style.layers = style.layers.filter((l) => !/^(landuse|landcover|building)/.test(l.id));
  for (const l of style.layers) {
    if (l.id === 'water') l.paint = { ...l.paint, 'fill-color': '#14263a' };
    if (l.id === 'background') l.paint = { 'background-color': online ? '#26322a' : '#14263a' };
  }
  const pts = scene.points.map(([lon, lat, sight, ground, c]) => ({ lon, lat, sight, ground, color: rgb(scene.colors[c]) }));
  const a = pts[0], b = pts[pts.length - 1];
  const rad = Math.PI / 180;
  const heading = Math.atan2(Math.sin((b.lon - a.lon) * rad) * Math.cos(b.lat * rad),
    Math.cos(a.lat * rad) * Math.sin(b.lat * rad) - Math.sin(a.lat * rad) * Math.cos(b.lat * rad) * Math.cos((b.lon - a.lon) * rad)) / rad;
  const map = new Map({
    container: 'map', style, maxPitch: 80, attributionControl: { compact: true }, pixelRatio: Math.min(devicePixelRatio, 2),
    bounds: [[Math.min(a.lon, b.lon), Math.min(a.lat, b.lat)], [Math.max(a.lon, b.lon), Math.max(a.lat, b.lat)]],
    // You on the left and the station on the right, like the side view.
    fitBoundsOptions: { bearing: heading - 90, pitch: 68, padding: 50 },
  });
  window.view = map;
  map.on('error', (e) => console.warn('map: ' + (e.error && e.error.message)));
  map.on('load', () => {
    const dem = { type: 'raster-dem', tiles: [location.origin + '/dem/{z}/{x}/{y}.png'], encoding: 'terrarium', tileSize: 256, minzoom: 5, maxzoom: 12, attribution: 'Heights: Mapzen, USGS' };
    map.addSource('dem', dem); map.addSource('shade', dem); map.addSource('tint', dem);
    const above = online ? 'water' : undefined;
    // The base map is nearly black: color the land by height so its shape shows. Sea level stays see-through.
    map.addLayer({ id: 'tint', type: 'color-relief', source: 'tint', paint: { 'color-relief-color': ['interpolate', ['linear'], ['elevation'],
      0, 'rgba(38,50,42,0)', 1, '#26322a', 60, '#35452f', 250, '#5a5a38', 700, '#7a6647', 1800, '#94877a', 3500, '#e4e4e4'] } }, above);
    map.addLayer({ id: 'shade', type: 'hillshade', source: 'shade',
      paint: { 'hillshade-exaggeration': 0.7, 'hillshade-highlight-color': 'rgba(255,255,255,0.35)', 'hillshade-shadow-color': 'rgba(0,0,0,0.8)' } }, above);
    map.setTerrain({ source: 'dem', exaggeration: scene.exaggeration });
    map.setSky({ 'sky-color': '#1c2a3a', 'horizon-color': '#33414f', 'fog-color': '#1b2126', 'sky-horizon-blend': 0.6, 'horizon-fog-blend': 0.6, 'fog-ground-blend': 0.8 });
    map.addSource('stations', { type: 'geojson', data: { type: 'FeatureCollection', features: scene.stations.map(([lon, lat, name, color]) =>
      ({ type: 'Feature', properties: { name, color }, geometry: { type: 'Point', coordinates: [lon, lat] } })) } });
    map.addLayer({ id: 'stations', type: 'circle', source: 'stations', paint: { 'circle-radius': 5, 'circle-color': ['get', 'color'], 'circle-stroke-width': 1.5, 'circle-stroke-color': '#101418' } });
    if (style.glyphs) map.addLayer({ id: 'station-names', type: 'symbol', source: 'stations', layout: { 'text-field': ['get', 'name'], 'text-size': 11, 'text-font': ['Noto Sans Regular'],
      'text-offset': [0, 1], 'text-anchor': 'top' }, paint: { 'text-color': '#e8ecef', 'text-halo-color': '#101418', 'text-halo-width': 1.2 } });
    map.addLayer(sightLayer(pts, scene.exaggeration));
    for (const [p, name] of [[a, 'You'], [b, scene.name]]) {
      const el = document.createElement('div'); el.className = 'end'; el.textContent = name;
      new Marker({ element: el, anchor: 'bottom', opacityWhenCovered: '0.6' }).setLngLat([p.lon, p.lat]).addTo(map);
    }
    note.remove(); spin.hidden = compass.hidden = false; document.getElementById('scale').hidden = false;
    // Credits are shown first, then fold to their (i) button.
    setTimeout(() => document.querySelector('.maplibregl-ctrl-attrib')?.classList.remove('maplibregl-compact-show'), 5000);
  });
  let stop = null;
  spin.onclick = () => {
    if (stop) { stop(); return; }
    // Turned by hand each frame: an animated 360 degree turn ends where it starts, so the map would skip it.
    const from = map.getBearing(), began = performance.now();
    stop = () => { stop = null; spin.textContent = 'Spin'; };
    const mine = stop;
    spin.textContent = 'Stop';
    const turn = () => {
      if (stop !== mine) return;
      const t = (performance.now() - began) / 20000;
      map.setBearing(from + 360 * Math.min(t, 1));
      if (t < 1) requestAnimationFrame(turn); else stop();
    };
    requestAnimationFrame(turn);
  };
  // The dial turns with the map, and its middle says which way you are looking: up the screen.
  const point = () => {
    const [short, long] = [['N', 'north'], ['NE', 'northeast'], ['E', 'east'], ['SE', 'southeast'], ['S', 'south'], ['SW', 'southwest'], ['W', 'west'], ['NW', 'northwest']][Math.round(map.getBearing() / 45 + 8) % 8];
    document.getElementById('dial').setAttribute('transform', `rotate(${-map.getBearing()})`);
    document.getElementById('facing').textContent = short;
    compass.setAttribute('aria-label', `Looking ${long}. Tap to look north`);
  };
  map.on('rotate', point); point();
  compass.onclick = () => { if (stop) stop(); map.easeTo({ bearing: 0 }); };
  map.getCanvasContainer().addEventListener('touchstart', () => stop && stop(), { passive: true }); // a finger on the map takes over
} catch (e) { fail("The 3D view couldn't start: " + e.message); }
