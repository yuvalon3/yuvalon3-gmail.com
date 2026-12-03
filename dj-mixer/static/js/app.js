import { analyze } from './analysis.js';
import { Deck } from './deck.js';
import { drawZoomed, drawOverview, renderOverview } from './waveform.js';

// ---------------------------------------------------------------- audio graph
const ctx = new (window.AudioContext || window.webkitAudioContext)({ latencyHint: 'interactive' });
const masterGain = ctx.createGain();
const limiter = ctx.createDynamicsCompressor();
limiter.threshold.value = -1; limiter.knee.value = 0; limiter.ratio.value = 20;
limiter.attack.value = 0.002; limiter.release.value = 0.1;
const masterAnalyser = ctx.createAnalyser(); masterAnalyser.fftSize = 1024;
const recDest = ctx.createMediaStreamDestination();
masterGain.connect(limiter); limiter.connect(ctx.destination); limiter.connect(masterAnalyser); limiter.connect(recDest);
const masterBuf = new Float32Array(masterAnalyser.fftSize);

const decks = { A: new Deck(ctx, masterGain, 'A'), B: new Deck(ctx, masterGain, 'B') };
const other = (d) => (d.id === 'A' ? decks.B : decks.A);
const ACCENT = { A: '#ff8a3d', B: '#3dc6ff' };
const overviews = { A: null, B: null };
const resume = () => { if (ctx.state !== 'running') ctx.resume(); };
// iOS only unlocks audio inside certain gestures, so listen to all of them.
for (const ev of ['pointerdown', 'touchend', 'click', 'keydown']) document.addEventListener(ev, resume, true);
// iOS: keep playing even when the ringer switch is on silent.
try { if (navigator.audioSession) navigator.audioSession.type = 'playback'; } catch (_) { /* older browsers */ }

// ---------------------------------------------------------------- helpers
const $ = (sel, root = document) => root.querySelector(sel);
const $$ = (sel, root = document) => [...root.querySelectorAll(sel)];
const h = (html) => { const t = document.createElement('template'); t.innerHTML = html.trim(); return t.content.firstElementChild; };
const fmtTime = (s) => {
  s = Math.max(0, s);
  const m = Math.floor(s / 60), r = Math.floor(s % 60);
  return `${m}:${String(r).padStart(2, '0')}`;
};
let statusTimer;
function status(msg, kind = '') {
  const el = $('#status');
  el.textContent = msg;
  el.className = 'status show ' + kind;
  clearTimeout(statusTimer);
  statusTimer = setTimeout(() => (el.className = 'status'), kind === 'err' ? 7000 : 3500);
}

/** Rotary knob. Drag up/down (or wheel) to turn, double-click resets. */
function knob(label, { min, max, value, def = value, onChange, fmt = (v) => v.toFixed(1), cls = '' }) {
  const el = h(`<div class="knob ${cls}" tabindex="0"><div class="dial"><div class="ind"></div></div><div class="klabel">${label}</div><div class="kval"></div></div>`);
  const dial = $('.dial', el), val = $('.kval', el);
  let v = value;
  // 0..1 position on the dial; the default value always sits at 12 o'clock
  const toFrac = (x) => (x <= def ? 0.5 * (x - min) / (def - min || 1) : 0.5 + 0.5 * (x - def) / (max - def || 1));
  const fromFrac = (f) => (f <= 0.5 ? min + (f / 0.5) * (def - min) : def + ((f - 0.5) / 0.5) * (max - def));
  const set = (nv, fire = true) => {
    v = Math.max(min, Math.min(max, nv));
    if (Math.abs(v - def) < (max - min) * 0.015) v = def; // gentle detent at the centre
    const frac = toFrac(v);
    dial.style.setProperty('--rot', `${-135 + frac * 270}deg`);
    val.textContent = fmt(v);
    el.classList.toggle('off-center', Math.abs(v - def) > (max - min) * 0.01);
    if (fire) onChange(v);
  };
  let startY = 0, startV = 0;
  dial.addEventListener('pointerdown', (e) => {
    e.preventDefault(); dial.setPointerCapture(e.pointerId); startY = e.clientY; startV = v;
  });
  dial.addEventListener('pointermove', (e) => {
    if (!dial.hasPointerCapture(e.pointerId)) return;
    const sens = e.shiftKey ? 600 : 160;
    set(fromFrac(Math.max(0, Math.min(1, toFrac(startV) + (startY - e.clientY) / sens))));
  });
  el.addEventListener('dblclick', () => set(def));
  el.addEventListener('wheel', (e) => { e.preventDefault(); set(fromFrac(Math.max(0, Math.min(1, toFrac(v) - Math.sign(e.deltaY) / 40)))); }, { passive: false });
  el.addEventListener('keydown', (e) => {
    if (e.key === 'ArrowUp') { e.preventDefault(); e.stopPropagation(); set(fromFrac(Math.min(1, toFrac(v) + 1 / 40))); }
    if (e.key === 'ArrowDown') { e.preventDefault(); e.stopPropagation(); set(fromFrac(Math.max(0, toFrac(v) - 1 / 40))); }
  });
  el.set = set;
  el.get = () => v;
  set(value, false);
  return el;
}

// ---------------------------------------------------------------- deck UI
function buildDeck(deck) {
  const root = $(`#deck${deck.id}`);
  root.style.setProperty('--accent', ACCENT[deck.id]);
  root.innerHTML = `
    <div class="deck-head">
      <div class="platter" title="התקליט מסתובב לפי מיקום השיר"><img class="vinyl" src="img/vinyl.webp" alt="" draggable="false"><span class="deck-letter">${deck.id}</span></div>
      <div class="track">
        <div class="title" dir="auto">אין שיר</div>
        <div class="sub mono"><span class="t-el">0:00</span> <span class="muted">/</span> <span class="t-rem">-0:00</span></div>
      </div>
      <div class="bpm-box" title="BPM נוכחי (BPM מקורי למטה)">
        <div class="bpm mono">---.-</div>
        <div class="bpm-sub mono muted"><span class="obpm">---</span> · <span class="tempo-pct">0.0%</span></div>
      </div>
    </div>
    <form class="load-row">
      <input class="url" dir="auto" placeholder="קישור YouTube / YouTube Music" autocomplete="off">
      <button class="btn primary" type="submit">טען</button>
      <button class="btn search" type="button" title="חיפוש">🔍</button>
      <label class="btn" title="טעינת קובץ מהמחשב">📁<input class="file" type="file" accept="audio/*,video/*" hidden></label>
    </form>
    <div class="overview-wrap"><canvas class="overview"></canvas><div class="loading"><div class="spinner"></div><span class="ltext">טוען…</span></div></div>
    <div class="deck-body">
      <div class="controls">
        <div class="section-label">HOT CUES</div>
        <div class="pads">
          ${[0, 1, 2, 3].map((i) => `<button class="pad hc" data-i="${i}" title="לחיצה: שמירה / קפיצה · Shift+לחיצה: מחיקה">${i + 1}</button>`).join('')}
        </div>
        <div class="section-label">LOOP <span class="muted">(ביטים)</span></div>
        <div class="row loops">
          ${[0.25, 0.5, 1, 2, 4, 8, 16, 32].map((b) => `<button class="btn sm lp" data-b="${b}">${b < 1 ? '1/' + 1 / b : b}</button>`).join('')}
        </div>
        <div class="row">
          <button class="btn sm" data-act="halve" title="חצי לופ">½</button>
          <button class="btn sm" data-act="double" title="לופ כפול">×2</button>
          <button class="btn sm" data-act="exit" title="יציאה מלופ / חזרה ללופ האחרון">EXIT/RELOOP</button>
          <span class="sep"></span>
          <button class="btn sm" data-act="jb" title="קפיצה אחורה בביטים">◀◀</button>
          <select class="jump" title="גודל קפיצה (ביטים)">${[1, 2, 4, 8, 16, 32].map((n) => `<option ${n === 4 ? 'selected' : ''}>${n}</option>`).join('')}</select>
          <button class="btn sm" data-act="jf" title="קפיצה קדימה בביטים">▶▶</button>
        </div>
        <div class="section-label">BEAT GRID</div>
        <div class="row">
          <button class="btn sm tap" data-act="tap" title="הקישו בקצב השיר לפחות 4 פעמים">TAP</button>
          <button class="btn sm" data-act="bpmHalf" title="BPM חלקי 2">½</button>
          <button class="btn sm" data-act="bpmDouble" title="BPM כפול 2">×2</button>
          <input class="bpm-edit mono" type="number" step="0.01" min="40" max="300" title="BPM מקורי של השיר">
          <button class="btn sm" data-act="gridL" title="הזזת הרשת שמאלה">◀</button>
          <button class="btn sm" data-act="gridR" title="הזזת הרשת ימינה">▶</button>
          <button class="btn sm" data-act="gridHere" title="ביט בדיוק בנקודה הנוכחית">⌖</button>
        </div>
        <div class="transport">
          <button class="btn big cue" data-act="cue" title="CUE: עצירה וחזרה לנקודת ה-Cue / שמירת Cue כשעצור">CUE</button>
          <button class="btn big play" data-act="play" title="נגן / השהה">▶︎ ❚❚</button>
          <div class="tcol">
            <button class="btn sync" data-act="sync" title="התאמת טמפו וביטים לדק השני">SYNC</button>
            <button class="btn sm quant" data-act="quant" title="Quantize: Hot cues נצמדים לביט">Q</button>
          </div>
        </div>
      </div>
      <div class="tempo">
        <button class="btn sm range" data-act="range" title="טווח הטמפו">±8%</button>
        <input class="tempo-slider" type="range" min="-8" max="8" step="0.01" value="0" title="טמפו (דאבל-קליק לאיפוס)">
        <button class="btn sm" data-act="reset" title="איפוס טמפו">0</button>
        <div class="bend">
          <button class="btn sm" data-bend="-1" title="האטה זמנית">−</button>
          <button class="btn sm" data-bend="1" title="האצה זמנית">+</button>
        </div>
      </div>
    </div>`;

  const ui = {
    root,
    title: $('.title', root), el: $('.t-el', root), rem: $('.t-rem', root),
    bpm: $('.bpm', root), obpm: $('.obpm', root), pct: $('.tempo-pct', root),
    slider: $('.tempo-slider', root), range: $('.range', root),
    overview: $('.overview', root), loading: $('.overview-wrap', root),
    bpmEdit: $('.bpm-edit', root),
    vinyl: $('.vinyl', root), platter: $('.platter', root),
  };
  deck.ui = ui;

  // load
  $('.load-row', root).addEventListener('submit', (e) => {
    e.preventDefault();
    const v = $('.url', root).value.trim();
    if (v) loadFromYouTube(deck, v);
  });
  $('.search', root).addEventListener('click', () => openSearch(deck, $('.url', root).value.trim()));
  $('.file', root).addEventListener('change', (e) => { const f = e.target.files[0]; if (f) loadFromFile(deck, f); e.target.value = ''; });
  root.addEventListener('dragover', (e) => { e.preventDefault(); root.classList.add('drop'); });
  root.addEventListener('dragleave', () => root.classList.remove('drop'));
  root.addEventListener('drop', (e) => {
    e.preventDefault(); root.classList.remove('drop');
    const f = e.dataTransfer.files[0];
    if (f) return loadFromFile(deck, f);
    const text = e.dataTransfer.getData('text/uri-list') || e.dataTransfer.getData('text/plain');
    if (text) loadFromYouTube(deck, text.trim());
  });

  // overview seek
  const seekFromOverview = (e) => {
    if (!deck.loaded) return;
    const r = ui.overview.getBoundingClientRect();
    deck.seek(((e.clientX - r.left) / r.width) * deck.duration);
  };
  ui.overview.addEventListener('pointerdown', (e) => { ui.overview.setPointerCapture(e.pointerId); seekFromOverview(e); });
  ui.overview.addEventListener('pointermove', (e) => { if (ui.overview.hasPointerCapture(e.pointerId)) seekFromOverview(e); });

  // hot cues
  $$('.hc', root).forEach((b) => b.addEventListener('click', (e) => deck.hotCue(+b.dataset.i, e.shiftKey)));
  // loops
  $$('.lp', root).forEach((b) => b.addEventListener('click', () => deck.setLoop(+b.dataset.b)));

  // actions
  const taps = [];
  const act = {
    halve: () => deck.resizeLoop(0.5),
    double: () => deck.resizeLoop(2),
    exit: () => (deck.loop.on ? deck.exitLoop() : deck.reloop()),
    jb: () => deck.beatJump(-+$('.jump', root).value),
    jf: () => deck.beatJump(+$('.jump', root).value),
    tap: () => {
      const now = performance.now();
      if (taps.length && now - taps[taps.length - 1] > 2000) taps.length = 0;
      taps.push(now);
      if (taps.length > 12) taps.shift();
      if (taps.length >= 4) {
        const iv = (taps[taps.length - 1] - taps[0]) / (taps.length - 1);
        const heard = 60000 / iv;
        deck.setBpm(heard / deck.rate);
        deck.gridHere();
        status(`דק ${deck.id}: BPM ${deck.bpm.toFixed(2)}`);
      }
    },
    bpmHalf: () => deck.setBpm(deck.bpm / 2),
    bpmDouble: () => deck.setBpm(deck.bpm * 2),
    gridL: () => deck.nudgeGrid(-0.005),
    gridR: () => deck.nudgeGrid(0.005),
    gridHere: () => deck.gridHere(),
    play: () => {
      if (!deck.playing && autoSync.on && canQuantize(deck)) return quantizedStart(deck, other(deck));
      deck.toggle(); afterPlay(deck);
    },
    sync: () => toggleSync(deck),
    quant: () => { deck.quantize = !deck.quantize; },
    range: () => {
      const r = { 8: 16, 16: 50, 50: 8 }[deck.range];
      if (Math.abs(deck.tempo) > r) return status('הטמפו הנוכחי מחוץ לטווח הזה');
      deck.range = r;
    },
    reset: () => { deck.syncOn = false; deck.setTempo(0); },
  };
  $$('[data-act]', root).forEach((b) => {
    if (b.dataset.act === 'cue') return;
    b.addEventListener('click', () => act[b.dataset.act]());
  });
  // grid nudge buttons auto-repeat while held
  ['gridL', 'gridR'].forEach((name) => {
    const b = $(`[data-act="${name}"]`, root);
    let t;
    b.addEventListener('pointerdown', () => { t = setTimeout(function rep() { act[name](); t = setTimeout(rep, 40); }, 350); });
    ['pointerup', 'pointerleave'].forEach((ev) => b.addEventListener(ev, () => clearTimeout(t)));
  });
  const cueBtn = $('.cue', root);
  cueBtn.addEventListener('pointerdown', () => deck.cuePress());
  cueBtn.addEventListener('pointerup', () => deck.cueRelease());
  cueBtn.addEventListener('pointerleave', () => deck.cueRelease());

  ui.bpmEdit.addEventListener('change', () => { deck.setBpm(+ui.bpmEdit.value); ui.bpmEdit.blur(); });

  // tempo
  ui.slider.addEventListener('input', () => { deck.syncOn = false; deck.setTempo(+ui.slider.value); });
  ui.slider.addEventListener('dblclick', () => act.reset());
  $$('[data-bend]', root).forEach((b) => {
    const dir = +b.dataset.bend;
    const on = (e) => { e.preventDefault(); deck.userBend = true; deck.setBend(dir * (e.shiftKey ? 0.08 : 0.03)); b.classList.add('on'); };
    const off = () => { deck.userBend = false; if (deck.bend) deck.setBend(0); b.classList.remove('on'); };
    b.addEventListener('pointerdown', on);
    b.addEventListener('pointerup', off);
    b.addEventListener('pointerleave', off);
  });

  deck.onEnded = () => status(`דק ${deck.id}: השיר נגמר`);
  ui.act = act;
}

function afterPlay(deck) {
  // When a synced deck starts, snap it onto the other deck's beat.
  if (deck.playing && deck.syncOn && other(deck).playing) deck.alignPhase(other(deck));
}

function toggleSync(deck) {
  const o = other(deck);
  if (deck.syncOn) { deck.syncOn = false; return; }
  if (!deck.loaded || !o.loaded) return status('צריך שיר בשני הדקים כדי לסנכרן');
  if (!deck.bpm || !o.bpm) return status('לא זוהה BPM. השתמשו ב-TAP');
  o.syncOn = false;
  deck.syncTo(o);
  deck.syncOn = true;
}

// ---------------------------------------------------------------- loading
let serverOk = null;
async function checkServer() {
  try {
    const r = await fetch('api/health', { cache: 'no-store' });
    const j = await r.json();
    serverOk = !!j.youtube;
    if (j.lan_url && !matchMedia('(pointer: coarse), (max-width: 720px)').matches) {
      $('#phoneBtn').hidden = false;
      $('#phoneUrl').textContent = j.lan_url;
    }
    if (!j.youtube) status(android ? 'מנוע ההורדה לא עלה. בדקו חיבור לאינטרנט ופתחו את האפליקציה מחדש' : 'yt-dlp לא מותקן בשרת: pip install -U yt-dlp. אפשר לטעון קבצים מהמחשב.', 'err');
  } catch {
    serverOk = false;
    status(android ? 'מנוע ההורדה לא עלה. נסו לסגור ולפתוח את האפליקציה' : 'השרת המקומי לא רץ, ולכן טעינה מ-YouTube לא זמינה. הריצו python server.py. בינתיים אפשר לגרור קבצי שמע.', 'err');
  }
}

function setLoading(deck, text) {
  deck.ui.loading.classList.toggle('busy', !!text);
  if (text) $('.ltext', deck.ui.loading).textContent = text;
}

async function loadFromYouTube(deck, url) {
  if (serverOk === false) return status('טעינה מ-YouTube דורשת את השרת המקומי (python server.py)', 'err');
  if (deck.playing && !confirm(`דק ${deck.id} מנגן עכשיו. להחליף את השיר?`)) return;
  try {
    setLoading(deck, 'מוריד מ-YouTube…');
    const r = await fetch('api/load?url=' + encodeURIComponent(url));
    const j = await r.json();
    if (!r.ok) throw new Error(j.error || 'שגיאה');
    setLoading(deck, 'מוריד שמע…');
    const data = await (await fetch(j.url)).arrayBuffer();
    await finishLoad(deck, data, j.title);
  } catch (e) {
    setLoading(deck, '');
    status(e.message, 'err');
  }
}

async function loadFromFile(deck, file) {
  if (deck.playing && !confirm(`דק ${deck.id} מנגן עכשיו. להחליף את השיר?`)) return;
  try {
    setLoading(deck, 'קורא קובץ…');
    await finishLoad(deck, await file.arrayBuffer(), file.name.replace(/\.[^.]+$/, ''));
  } catch (e) {
    setLoading(deck, '');
    status('לא הצלחתי לפתוח את הקובץ: ' + e.message, 'err');
  }
}

async function finishLoad(deck, data, title) {
  setLoading(deck, 'מפענח…');
  const buffer = await ctx.decodeAudioData(data);
  setLoading(deck, 'מנתח BPM וצורת גל…');
  await new Promise((r) => setTimeout(r, 20)); // let the spinner paint
  const a = await analyze(buffer);
  deck.load(buffer, a, title);
  overviews[deck.id] = renderOverview(deck);
  deck.ui.title.textContent = title;
  deck.ui.title.title = title;
  deck.ui.bpmEdit.value = deck.bpm ? deck.bpm.toFixed(2) : '';
  deck.ui.slider.value = 0;
  setLoading(deck, '');
  status(`דק ${deck.id}: נטען · ${deck.bpm ? deck.bpm.toFixed(2) + ' BPM' : 'BPM לא זוהה'}`);
  window.__djDebug && window.__djDebug(deck);
}

// ---------------------------------------------------------------- search
let searchTarget = null;
function openSearch(deck, prefill = '') {
  if (serverOk === false) return status('חיפוש ב-YouTube דורש את השרת המקומי (python server.py)', 'err');
  searchTarget = deck;
  const dlg = $('#searchDlg');
  $('#searchInput').value = prefill && !/^https?:/.test(prefill) ? prefill : '';
  dlg.showModal();
  $('#searchInput').focus();
}
$('#searchForm').addEventListener('submit', async (e) => {
  e.preventDefault();
  const q = $('#searchInput').value.trim();
  if (!q) return;
  const box = $('#searchResults');
  box.innerHTML = '<div class="muted pad1">מחפש…</div>';
  try {
    const r = await fetch('api/search?q=' + encodeURIComponent(q));
    const j = await r.json();
    if (!r.ok) throw new Error(j.error);
    box.innerHTML = '';
    if (!j.results.length) box.innerHTML = '<div class="muted pad1">אין תוצאות</div>';
    for (const it of j.results) {
      const row = h(`<div class="result">
        <img loading="lazy" alt="">
        <div class="rinfo"><div class="rtitle" dir="auto"></div><div class="muted rsub"></div></div>
        <div class="rbtns"><button class="btn sm deckA">→ A</button><button class="btn sm deckB">→ B</button></div>
      </div>`);
      $('img', row).src = it.thumb;
      $('.rtitle', row).textContent = it.title;
      $('.rsub', row).textContent = [it.channel, it.duration ? fmtTime(it.duration) : ''].filter(Boolean).join(' · ');
      const go = (d) => { $('#searchDlg').close(); loadFromYouTube(d, `https://www.youtube.com/watch?v=${it.id}`); };
      $('.deckA', row).addEventListener('click', () => go(decks.A));
      $('.deckB', row).addEventListener('click', () => go(decks.B));
      $('.rinfo', row).addEventListener('click', () => go(searchTarget || decks.A));
      box.appendChild(row);
    }
  } catch (err) {
    box.innerHTML = '';
    box.appendChild(h(`<div class="err pad1"></div>`)).textContent = err.message;
  }
});

// ---------------------------------------------------------------- mixer UI
const xf = { pos: 0.5, curve: 'smooth' };
function applyCrossfader() {
  const x = xf.pos;
  let a, b;
  if (xf.curve === 'smooth') { a = Math.cos((x * Math.PI) / 2); b = Math.sin((x * Math.PI) / 2); }
  else if (xf.curve === 'linear') { a = Math.min(1, 2 * (1 - x)); b = Math.min(1, 2 * x); }
  else { a = Math.min(1, (1 - x) / 0.06); b = Math.min(1, x / 0.06); }
  decks.A.xf.gain.setTargetAtTime(a, ctx.currentTime, 0.005);
  decks.B.xf.gain.setTargetAtTime(b, ctx.currentTime, 0.005);
  $('#xfader').value = x;
  $('#dockXf').value = x;
}

const knobs = { A: {}, B: {} };
function buildChannel(deck) {
  const col = h(`<div class="ch" style="--accent:${ACCENT[deck.id]}"><div class="ch-letter">${deck.id}</div></div>`);
  const k = knobs[deck.id];
  k.trim = knob('GAIN', { min: -12, max: 12, value: 0, onChange: (v) => deck.setTrim(v), fmt: (v) => `${v > 0 ? '+' : ''}${v.toFixed(0)}dB` });
  col.appendChild(k.trim);
  for (const band of ['high', 'mid', 'low']) {
    const wrap = h(`<div class="eq"></div>`);
    k[band] = knob(band.toUpperCase(), { min: -26, max: 6, value: 0, def: 0, onChange: (v) => deck.setEq(band, v), fmt: (v) => `${v > 0 ? '+' : ''}${v.toFixed(0)}`, cls: 'eqk' });
    const kill = h(`<button class="btn xs kill" title="Kill: השתקת התדר">✕</button>`);
    kill.addEventListener('click', () => kill.classList.toggle('on', deck.toggleKill(band)));
    wrap.append(k[band], kill);
    col.appendChild(wrap);
  }
  k.filter = knob('FILTER', { min: -1, max: 1, value: 0, def: 0, onChange: (v) => deck.setFilter(v), fmt: (v) => (Math.abs(v) < 0.02 ? '—' : v < 0 ? 'LP' : 'HP'), cls: 'filter' });
  col.appendChild(k.filter);
  const fw = h(`<div class="fader-wrap"><canvas class="vu"></canvas><input class="fader" type="range" min="0" max="1" step="0.001" value="1" title="ווליום ערוץ"></div>`);
  const fader = $('.fader', fw);
  fader.addEventListener('input', () => deck.setFader(+fader.value));
  fader.addEventListener('dblclick', () => { fader.value = 1; deck.setFader(1); });
  k.fader = fader;
  col.appendChild(fw);
  deck.vu = $('.vu', fw);
  return col;
}

function buildMixer() {
  const m = $('#mixer');
  const cols = h(`<div class="mix-cols"></div>`);
  cols.appendChild(buildChannel(decks.A));
  const mid = h(`<div class="master-col"><div class="ch-letter">M</div></div>`);
  const mk = knob('MASTER', { min: 0, max: 1.5, value: 1, def: 1, onChange: (v) => masterGain.gain.setTargetAtTime(v, ctx.currentTime, 0.01), fmt: (v) => `${Math.round(v * 100)}%` });
  mid.appendChild(mk);
  mid.appendChild(h(`<canvas id="masterVu" class="vu master"></canvas>`));
  mid.appendChild(h(`<div class="master-bpm"><div class="muted">BPM</div><div id="masterBpm" class="mono">--</div></div>`));
  const as = h(`<button class="btn autosync" title="AUTO SYNC (T): נועל את הדק הנכנס על הטמפו והביטים של הדק שמנגן, מתקן סטיות לאורך השיר, ו-Play נכנס בדיוק בתחילת תיבה">AUTO<br>SYNC</button>`);
  as.addEventListener('click', () => toggleAutoSync());
  mid.appendChild(as);
  cols.appendChild(mid);
  cols.appendChild(buildChannel(decks.B));
  m.appendChild(cols);

  m.appendChild(h(`<div class="xf-row"><span class="xa">A</span><input id="xfader" type="range" min="0" max="1" step="0.001" value="0.5" title="Crossfader (דאבל-קליק למרכז)"><span class="xb">B</span></div>`));
  m.appendChild(h(`<div class="row center automix">
      <select id="curve" title="עקומת ה-Crossfader">
        <option value="smooth">עקומה: חלקה</option>
        <option value="linear">עקומה: ליניארית</option>
        <option value="cut">עקומה: חיתוך (סקרץ')</option>
      </select>
      <select id="mixLen" title="אורך המעבר האוטומטי">
        <option value="8">8 ביטים</option><option value="16" selected>16 ביטים</option>
        <option value="32">32 ביטים</option><option value="64">64 ביטים</option>
      </select>
      <button id="autoMix" class="btn primary" title="מעבר אוטומטי לדק השני: סנכרון, מעבר בסים ו-crossfade על הביט">AUTO MIX</button>
    </div>`));

  const x = $('#xfader');
  x.addEventListener('input', () => { cancelAutoMix(); xf.pos = +x.value; applyCrossfader(); });
  x.addEventListener('dblclick', () => { xf.pos = 0.5; applyCrossfader(); });
  $('#curve').addEventListener('change', (e) => { xf.curve = e.target.value; applyCrossfader(); });
  $('#autoMix').addEventListener('click', () => (autoMix.active ? cancelAutoMix() : startAutoMix()));
}

// ---------------------------------------------------------------- auto sync
// Keeps the incoming deck locked to the one the crowd hears: tempo match, beat grid
// that follows the real kicks, gentle pitch corrections against drift, and starts
// that land exactly on the next bar.
const autoSync = { on: false, master: null, lastTrack: 0, locked: false, integ: 0, lastT: 0, follower: null };

function canQuantize(d) {
  const o = other(d);
  return d.loaded && o.loaded && d.bpm && o.bpm && o.playing;
}

/** Start `f` sample-accurately on the next downbeat of `m`, from a bar start of its own. */
function quantizedStart(f, m) {
  f.syncTo(m); // tempo first (f is stopped, so no seek)
  if (f.id !== m.id) f.syncOn = true;
  const now = ctx.currentTime;
  const mi = m.beatIndex();
  let wait = (Math.ceil(mi / 4 + 1e-3) * 4 - mi) * m.beatLen / m.rate;
  if (wait < 0.12) wait += (4 * m.beatLen) / m.rate;
  const fi = f.beatIndex(f.anchorPos);
  const pos = Math.max(0, f.grid + Math.round(fi / 4) * 4 * f.beatLen);
  f.play(now + wait, pos);
  status(`דק ${f.id} ייכנס בדיוק בתחילת התיבה הבאה`);
  return wait;
}

function pickMaster() {
  const A = decks.A, B = decks.B;
  const live = [A, B].filter((d) => d.playing && d.bpm && d.anchorTime <= ctx.currentTime);
  if (!live.length) return autoSync.master && autoSync.master.loaded ? autoSync.master : null;
  if (live.length === 1) return live[0];
  // both audible: the crossfader decides, with some hysteresis so it doesn't flap mid-fade
  const cur = autoSync.master;
  if (cur && live.includes(cur)) {
    if (cur.id === 'A' && xf.pos > 0.6) return B;
    if (cur.id === 'B' && xf.pos < 0.4) return A;
    return cur;
  }
  return xf.pos <= 0.5 ? A : B;
}

function toggleAutoSync(force) {
  autoSync.on = force ?? !autoSync.on;
  autoSync.integ = 0;
  if (!autoSync.on) {
    for (const d of [decks.A, decks.B]) { d.syncOn = false; if (!d.userBend && d.bend) d.setBend(0); }
    autoSync.master = null;
  } else {
    autoSync.master = pickMaster();
    const m = autoSync.master;
    if (m && other(m).loaded && other(m).bpm && m.bpm) other(m).syncTo(m);
    status('AUTO SYNC פעיל: הדק הנכנס נעול על הביט של הדק שמנגן');
  }
  for (const b of $$('.autosync')) b.classList.toggle('on', autoSync.on);
}

function autoSyncTick() {
  autoSync.locked = false;
  if (!autoSync.on) return;
  const m = pickMaster();
  autoSync.master = m;
  if (!m) return;
  const f = other(m);
  // 1) follow the real kicks (twice a second)
  if (performance.now() - autoSync.lastTrack > 500) {
    autoSync.lastTrack = performance.now();
    for (const d of [m, f]) if (d.playing && d.anchorTime <= ctx.currentTime) d.trackGrid();
  }
  if (!f.loaded || !f.bpm || !m.bpm) return;
  // 2) tempo lock
  m.syncOn = false;
  f.syncOn = true;
  if (m.bend && !m.userBend) m.setBend(0);
  // 3) phase lock: a PI controller on small pitch corrections. The integral part learns
  //    how fast the master's real beat is drifting, so the lock doesn't trail behind it.
  const now = performance.now();
  const dt = Math.min(0.1, (now - autoSync.lastT) / 1000);
  autoSync.lastT = now;
  if (autoSync.follower !== f) { autoSync.follower = f; autoSync.integ = 0; }
  if (!(m.playing && f.playing) || f.anchorTime > ctx.currentTime || f.userBend) return;
  const d = f.phaseError(m);
  if (Math.abs(d) > 0.3) { autoSync.integ = 0; f.setBend(0); f.alignPhase(m); return; }
  autoSync.integ = Math.max(-0.3, Math.min(0.3, autoSync.integ + d * dt));
  const bend = Math.max(-0.03, Math.min(0.03, d * 0.3 + autoSync.integ * 0.1));
  if (Math.abs(bend - f.bend) > 0.0003) f.setBend(bend);
  autoSync.locked = Math.abs(d) < 0.02;
}

// ---------------------------------------------------------------- auto mix
const autoMix = { active: false };
function cancelAutoMix() {
  if (!autoMix.active) return;
  autoMix.active = false;
  for (const b of [$('#autoMix'), $('#dockAuto')]) { b.classList.remove('on'); b.textContent = 'AUTO MIX'; }
}
function startAutoMix() {
  const from = xf.pos <= 0.5 ? decks.A : decks.B;
  const to = other(from);
  if (!to.loaded) return status(`טענו שיר לדק ${to.id} קודם`);
  if (!from.playing) {
    // nothing playing on this side: just play the target and slide over
    from.loaded || status(`מנגן את דק ${to.id}`);
  }
  if (from.playing && from.bpm && to.bpm) {
    to.syncTo(from); to.syncOn = true;
  }
  let waitStart = 0;
  if (!to.playing) {
    if (from.playing && from.bpm && to.bpm) {
      // start on the next bar of the playing deck, from the incoming deck's cue (a beat)
      to.seek(to.cue);
      waitStart = quantizedStart(to, from);
    } else to.play();
  }
  const beats = +$('#mixLen').value;
  const bpm = (from.playing && from.bpm ? from.currentBpm : to.currentBpm) || 120;
  const dur = (beats * 60) / bpm;
  const start = performance.now() + waitStart * 1000;
  const x0 = xf.pos, x1 = to.id === 'A' ? 0 : 1;
  const kTo = knobs[to.id], kFrom = knobs[from.id];
  const toLow = kTo.low.get(), fromLow = kFrom.low.get();
  kTo.low.set(-26); // incoming bass out until the swap
  let swapped = false;
  autoMix.active = true;
  for (const b of [$('#autoMix'), $('#dockAuto')]) { b.classList.add('on'); b.textContent = 'STOP'; }
  const step = () => {
    if (!autoMix.active) return;
    const p = Math.max(0, Math.min(1, (performance.now() - start) / (dur * 1000)));
    xf.pos = x0 + (x1 - x0) * (0.5 - 0.5 * Math.cos(Math.PI * p));
    applyCrossfader();
    if (!swapped && p >= 0.5) { swapped = true; kTo.low.set(toLow === -26 ? 0 : toLow); kFrom.low.set(-26); }
    if (p >= 1) {
      cancelAutoMix();
      from.pause();
      kFrom.low.set(fromLow);
      to.syncOn = false;
      status(`המעבר לדק ${to.id} הושלם`);
      return;
    }
    requestAnimationFrame(step);
  };
  requestAnimationFrame(step);
}

// ---------------------------------------------------------------- recording
let recorder = null, recStart = 0;
const android = window.DJAndroid; // present inside the Android app
const toB64 = (buf) => {
  const bytes = new Uint8Array(buf);
  let bin = '';
  for (let i = 0; i < bytes.length; i += 0x8000) bin += String.fromCharCode.apply(null, bytes.subarray(i, i + 0x8000));
  return btoa(bin);
};
$('#recBtn').addEventListener('click', () => {
  const btn = $('#recBtn');
  if (recorder) { recorder.stop(); return; }
  const chunks = [];
  const mime = ['audio/webm;codecs=opus', 'audio/mp4', 'audio/webm'].find((m) => window.MediaRecorder && MediaRecorder.isTypeSupported(m));
  if (!mime) return status('הדפדפן לא תומך בהקלטה', 'err');
  const d = new Date();
  const stamp = `${d.getFullYear()}${String(d.getMonth() + 1).padStart(2, '0')}${String(d.getDate()).padStart(2, '0')}-${String(d.getHours()).padStart(2, '0')}${String(d.getMinutes()).padStart(2, '0')}`;
  const fileName = `mix-${stamp}.${mime.includes('mp4') ? 'm4a' : 'webm'}`;
  // In the Android app a blob link can't be downloaded, so stream chunks to a file as they come.
  const toPhone = !!android && android.recBegin(fileName, mime);
  let written = Promise.resolve();
  recorder = new MediaRecorder(recDest.stream, { mimeType: mime, audioBitsPerSecond: 256000 });
  recorder.ondataavailable = (e) => {
    if (!e.data.size) return;
    if (toPhone) written = written.then(() => e.data.arrayBuffer()).then((b) => android.recChunk(toB64(b)));
    else chunks.push(e.data);
  };
  recorder.onstop = async () => {
    if (toPhone) {
      await written;
      status('המיקס נשמר: ' + android.recEnd());
    } else {
      const blob = new Blob(chunks, { type: mime });
      const a = document.createElement('a');
      a.href = URL.createObjectURL(blob);
      a.download = fileName;
      a.click();
      setTimeout(() => URL.revokeObjectURL(a.href), 60000);
      status('ההקלטה נשמרה');
    }
    recorder = null;
    btn.classList.remove('rec');
    btn.textContent = '⏺ הקלטה';
    $('#recTime').textContent = '';
  };
  recorder.start(1000);
  recStart = performance.now();
  btn.classList.add('rec');
  btn.textContent = '⏹ עצירה';
});

// ---------------------------------------------------------------- top bar
const ZOOMS = [2, 3, 4, 6, 8, 12, 16, 24, 32];
let zoomIdx = 4;
$$('[data-zoom]').forEach((b) => b.addEventListener('click', () => {
  zoomIdx = Math.max(0, Math.min(ZOOMS.length - 1, zoomIdx - +b.dataset.zoom));
}));
$('#helpBtn').addEventListener('click', () => $('#helpDlg').showModal());
$('#phoneBtn').addEventListener('click', () => {
  $('#phoneQr').src = 'api/qr?' + Date.now();
  $('#phoneDlg').showModal();
});

// ---------------------------------------------------------------- phone layout
function setTab(t) {
  document.body.dataset.tab = t;
  $$('.tab').forEach((b) => b.setAttribute('aria-selected', String(b.dataset.tab === t)));
  try { localStorage.setItem('dj.tab', t); } catch (_) { /* storage blocked */ }
}
$$('.tab').forEach((b) => b.addEventListener('click', () => setTab(b.dataset.tab)));
let savedTab = 'A';
try { savedTab = localStorage.getItem('dj.tab') || 'A'; } catch (_) { /* storage blocked */ }
setTab(savedTab);

$$('.dock-play').forEach((b) => b.addEventListener('click', () => {
  const d = decks[b.dataset.deck];
  if (!d.loaded) { setTab(d.id); return status(`טענו שיר לדק ${d.id}`); }
  d.ui.act.play();
}));
$$('.dock-sync').forEach((b) => b.addEventListener('click', () => toggleSync(decks[b.dataset.deck])));
$('#dockXf').addEventListener('input', (e) => { cancelAutoMix(); xf.pos = +e.target.value; applyCrossfader(); });
$('#dockXf').addEventListener('dblclick', () => { xf.pos = 0.5; applyCrossfader(); });
$('#dockAuto').addEventListener('click', () => $('#autoMix').click());
$('#dockAutoSync').addEventListener('click', () => toggleAutoSync());

// Keep the phone screen awake while music plays (works where the browser allows it).
let wakeLock = null, wakeBusy = false;
async function updateWakeLock(playing) {
  if (wakeBusy || !navigator.wakeLock) return;
  wakeBusy = true;
  try {
    if (playing && !wakeLock && navigator.wakeLock && document.visibilityState === 'visible') {
      wakeLock = await navigator.wakeLock.request('screen');
      wakeLock.addEventListener('release', () => { wakeLock = null; });
    } else if (!playing && wakeLock) { await wakeLock.release(); wakeLock = null; }
  } catch (_) { wakeLock = null; }
  wakeBusy = false;
}

// Dragging the big waveform scrubs the track, like a jog wheel.
for (const id of ['A', 'B']) {
  const c = $(`#wave${id}`), deck = decks[id];
  let lastX = 0, was = false;
  c.addEventListener('pointerdown', (e) => {
    if (!deck.loaded) return;
    c.setPointerCapture(e.pointerId); lastX = e.clientX; was = deck.playing; deck.pause();
  });
  c.addEventListener('pointermove', (e) => {
    if (!c.hasPointerCapture(e.pointerId)) return;
    const sec = ZOOMS[zoomIdx] / c.clientWidth;
    deck.seek(deck.position - (e.clientX - lastX) * sec);
    lastX = e.clientX;
  });
  c.addEventListener('pointerup', () => { if (was) { deck.play(); afterPlay(deck); } was = false; });
  c.addEventListener('wheel', (e) => {
    if (!deck.loaded) return;
    e.preventDefault();
    deck.seek(deck.position + Math.sign(e.deltaY) * (e.shiftKey ? 0.05 : 0.01));
  }, { passive: false });
}

// ---------------------------------------------------------------- keyboard
const KEYMAP = {
  q: ['A', 'play'], w: ['A', 'cue'], e: ['A', 'sync'], r: ['A', 'loop'], a: ['A', 'bend-'], s: ['A', 'bend+'],
  '1': ['A', 'hc0'], '2': ['A', 'hc1'], '3': ['A', 'hc2'], '4': ['A', 'hc3'],
  p: ['B', 'play'], o: ['B', 'cue'], i: ['B', 'sync'], u: ['B', 'loop'], k: ['B', 'bend-'], l: ['B', 'bend+'],
  '7': ['B', 'hc0'], '8': ['B', 'hc1'], '9': ['B', 'hc2'], '0': ['B', 'hc3'],
};
document.addEventListener('keydown', (e) => {
  if (e.target.closest('input:not([type=range]), select, textarea, dialog') || e.metaKey || e.ctrlKey || e.altKey) return;
  if (e.key === 'ArrowLeft' || e.key === 'ArrowRight') {
    e.preventDefault(); cancelAutoMix();
    xf.pos = e.shiftKey ? 0.5 : Math.max(0, Math.min(1, xf.pos + (e.key === 'ArrowLeft' ? -0.05 : 0.05)));
    return applyCrossfader();
  }
  const m = KEYMAP[e.code?.startsWith('Digit') ? e.code.slice(5) : e.key.toLowerCase()];
  if (e.key.toLowerCase() === 't' && !e.repeat) { e.preventDefault(); return toggleAutoSync(); }
  if (!m || e.repeat) return;
  e.preventDefault();
  const d = decks[m[0]], a = m[1];
  if (a === 'play') d.ui.act.play();
  else if (a === 'cue') d.cuePress();
  else if (a === 'sync') toggleSync(d);
  else if (a === 'loop') d.setLoop(4);
  else if (a === 'bend-') { d.userBend = true; d.setBend(-0.03); }
  else if (a === 'bend+') { d.userBend = true; d.setBend(0.03); }
  else if (a.startsWith('hc')) d.hotCue(+a[2], e.shiftKey);
});
document.addEventListener('keyup', (e) => {
  const m = KEYMAP[e.code?.startsWith('Digit') ? e.code.slice(5) : e.key.toLowerCase()];
  if (!m) return;
  const d = decks[m[0]];
  if (m[1] === 'cue') d.cueRelease();
  if (m[1].startsWith('bend')) { d.userBend = false; d.setBend(0); }
});

// ---------------------------------------------------------------- render loop
function drawVu(canvas, level) {
  const c = canvas.getContext('2d');
  const dpr = window.devicePixelRatio || 1;
  const w = Math.round(canvas.clientWidth * dpr), hh = Math.round(canvas.clientHeight * dpr);
  if (canvas.width !== w || canvas.height !== hh) { canvas.width = w; canvas.height = hh; }
  const horizontal = w > hh; // phone layout lays the meters on their side
  const prev = canvas._peak || 0;
  const peak = Math.max(level, prev * 0.92);
  canvas._peak = peak;
  c.clearRect(0, 0, w, hh);
  const segs = 16, gap = 2 * dpr, len = horizontal ? w : hh, sh = (len - gap * (segs - 1)) / segs;
  const db = 20 * Math.log10(Math.max(1e-5, peak));
  const lit = Math.round(((db + 42) / 42) * segs);
  for (let i = 0; i < segs; i++) {
    const on = i < lit;
    const col = i >= segs - 2 ? '255,60,60' : i >= segs - 5 ? '255,200,40' : '60,220,110';
    c.fillStyle = `rgba(${col},${on ? 0.95 : 0.12})`;
    if (horizontal) c.fillRect(i * (sh + gap), 0, sh, hh);
    else c.fillRect(0, hh - (i + 1) * sh - i * gap, w, sh);
  }
}

const last = {};
const setText = (el, key, txt) => { if (last[key] !== txt) { last[key] = txt; el.textContent = txt; } };

function frame() {
  const zoom = ZOOMS[zoomIdx];
  autoSyncTick();
  for (const id of ['A', 'B']) {
    const d = decks[id], ui = d.ui;
    // keep a synced deck's tempo locked to the other deck
    const o = other(d);
    if (d.syncOn && o.loaded && d.bpm && o.bpm) {
      const want = o.currentBpm;
      const mine = d.currentBpm;
      const ratio = want / mine;
      const near = [1, 2, 0.5].reduce((a, b) => (Math.abs(ratio / b - 1) < Math.abs(ratio / a - 1) ? b : a));
      if (Math.abs(ratio / near - 1) > 0.0001) d.setTempo(((want / near) / d.bpm - 1) * 100);
    }
    drawZoomed($(`#wave${id}`), d, zoom, ACCENT[id]);
    drawOverview(ui.overview, d, overviews[id], ACCENT[id]);
    const pos = d.position;
    // 33⅓ RPM = 200°/s of track time, so scrubbing and pitch move the record too
    const deg = Math.round(pos * 200) % 360;
    if (ui.vinylDeg !== deg) { ui.vinylDeg = deg; ui.vinyl.style.transform = `rotate(${deg}deg)`; }
    ui.platter.classList.toggle('spinning', d.playing);
    ui.platter.classList.toggle('loaded', d.loaded);
    setText(ui.el, id + 'el', fmtTime(pos));
    setText(ui.rem, id + 'rem', '-' + fmtTime(d.duration - pos));
    setText(ui.bpm, id + 'bpm', d.bpm ? d.currentBpm.toFixed(1) : '---.-');
    setText(ui.obpm, id + 'obpm', d.bpm ? d.bpm.toFixed(2) : '---');
    setText(ui.pct, id + 'pct', `${d.tempo >= 0 ? '+' : ''}${d.tempo.toFixed(2)}%`);
    setText(ui.range, id + 'range', `±${d.range}%`);
    if (ui.slider.min != -d.range) { ui.slider.min = -d.range; ui.slider.max = d.range; }
    if (document.activeElement !== ui.slider && +ui.slider.value !== d.tempo) ui.slider.value = d.tempo;
    if (document.activeElement !== ui.bpmEdit && d.bpm && ui.bpmEdit.value !== d.bpm.toFixed(2)) ui.bpmEdit.value = d.bpm.toFixed(2);
    const r = ui.root;
    $('.play', r).classList.toggle('on', d.playing);
    $('.cue', r).classList.toggle('on', !d.playing && d.loaded && Math.abs(d.position - d.cue) < 0.01);
    $('.sync', r).classList.toggle('on', d.syncOn);
    $('.quant', r).classList.toggle('on', !!d.quantize);
    $$('.hc', r).forEach((b, i) => b.classList.toggle('set', d.hotCues[i] != null));
    $$('.lp', r).forEach((b) => b.classList.toggle('on', d.loop.on && +b.dataset.b === d.loop.beats));
    $('[data-act="exit"]', r).classList.toggle('on', d.loop.on);
    // beat flash on the BPM box
    const flash = d.playing && d.bpm && d.beatPhase(pos) < 0.12;
    ui.bpm.classList.toggle('flash', !!flash);
    drawVu(d.vu, d.level());
    $(`.dock-play[data-deck="${id}"]`).classList.toggle('on', d.playing);
    setText($(`.dock-play[data-deck="${id}"]`), id + 'dock', (d.playing ? '❚❚ ' : '▶︎ ') + id);
    $(`.dock-sync[data-deck="${id}"]`).classList.toggle('on', d.syncOn);
    $(`.tab[data-tab="${id}"]`).classList.toggle('playing', d.playing);
  }
  const anyPlaying = decks.A.playing || decks.B.playing;
  if (anyPlaying !== !!wakeLock) updateWakeLock(anyPlaying);
  masterAnalyser.getFloatTimeDomainData(masterBuf);
  let mm = 0; for (let i = 0; i < masterBuf.length; i++) mm = Math.max(mm, Math.abs(masterBuf[i]));
  drawVu($('#masterVu'), mm);

  // phase meter + master BPM
  const A = decks.A, B = decks.B;
  const dot = $('#phaseDot');
  if (A.loaded && B.loaded && A.bpm && B.bpm && A.playing && B.playing) {
    let dph = A.beatPhase() - B.beatPhase();
    dph -= Math.round(dph);
    dot.style.left = `${50 + dph * 100}%`;
    dot.className = 'phase-dot ' + (Math.abs(dph) < 0.03 ? 'good' : Math.abs(dph) < 0.1 ? 'ok' : 'bad');
  } else { dot.style.left = '50%'; dot.className = 'phase-dot idle'; }
  $('#lockTag').classList.toggle('on', autoSync.locked);
  $('#lockTag').hidden = !autoSync.on;
  const live = [A, B].filter((d) => d.playing && d.bpm);
  const mb = live.length ? (xf.pos <= 0.5 && A.playing ? A : live.find((d) => d.id === 'B') || live[0]).currentBpm.toFixed(1) : '--';
  setText($('#masterBpm'), 'mbpm', mb);
  if (recorder) setText($('#recTime'), 'rec', fmtTime((performance.now() - recStart) / 1000));
  requestAnimationFrame(frame);
}

// ---------------------------------------------------------------- init
buildDeck(decks.A);
buildDeck(decks.B);
buildMixer();
applyCrossfader();
checkServer();
requestAnimationFrame(frame);
/** A link shared into the Android app (e.g. from YouTube Music): load it into a free deck. */
function loadShared(text) {
  const d = [decks.A, decks.B].find((x) => !x.loaded) || [decks.A, decks.B].find((x) => !x.playing);
  if (!d) return status('שני הדקים מנגנים. עצרו אחד מהם וטענו את השיר מחדש', 'err');
  setTab(d.id);
  d.ui.root.querySelector('.url').value = text;
  loadFromYouTube(d, text);
}

window.dj = { decks, ctx, xf, applyCrossfader, loadFromFile, loadShared };
