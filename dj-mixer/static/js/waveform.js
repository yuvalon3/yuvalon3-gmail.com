// Waveform drawing: a zoomed, scrolling view with the beat grid and a full-track overview.
import { FPS } from './analysis.js';

function fit(canvas) {
  const dpr = window.devicePixelRatio || 1;
  const w = Math.round(canvas.clientWidth * dpr), h = Math.round(canvas.clientHeight * dpr);
  if (canvas.width !== w || canvas.height !== h) { canvas.width = w; canvas.height = h; }
  return { w, h, dpr };
}

const css = (name) => getComputedStyle(document.documentElement).getPropertyValue(name).trim();

/** Scrolling waveform centred on the playhead. `seconds` = visible span. */
export function drawZoomed(canvas, deck, seconds, accent) {
  const ctx = canvas.getContext('2d');
  const { w, h, dpr } = fit(canvas);
  ctx.clearRect(0, 0, w, h); // the background is translucent: never paint over the last frame
  ctx.fillStyle = css('--wave-bg');
  ctx.fillRect(0, 0, w, h);
  const mid = h / 2;
  if (!deck.loaded) {
    ctx.fillStyle = css('--muted');
    ctx.font = `${13 * dpr}px system-ui, sans-serif`;
    ctx.textAlign = 'center';
    ctx.fillText(`דק ${deck.id} ריק – טענו שיר`, w / 2, mid + 4 * dpr);
    return;
  }
  const a = deck.analysis;
  const pos = deck.position;
  const spp = seconds / w; // seconds per device pixel
  const t0 = pos - seconds / 2;

  // loop region
  if (deck.loop.on || deck.loop.end > deck.loop.start) {
    const x1 = (deck.loop.start - t0) / spp, x2 = (deck.loop.end - t0) / spp;
    ctx.fillStyle = deck.loop.on ? 'rgba(80,220,120,0.18)' : 'rgba(150,150,150,0.08)';
    ctx.fillRect(x1, 0, x2 - x1, h);
  }

  // waveform bars
  const { peak, colors, frames } = a;
  for (let x = 0; x < w; x++) {
    const ta = t0 + x * spp;
    if (ta < 0 || ta > a.duration) continue;
    let fa = Math.floor(ta * FPS), fb = Math.max(fa + 1, Math.floor((ta + spp) * FPS));
    if (fb > frames) fb = frames;
    let m = 0, mi = fa;
    for (let f = fa; f < fb; f++) if (peak[f] > m) { m = peak[f]; mi = f; }
    const bh = m * (mid - 2 * dpr);
    const past = ta < pos;
    const k = past ? 0.45 : 1;
    ctx.fillStyle = `rgb(${colors[mi * 3] * k | 0},${colors[mi * 3 + 1] * k | 0},${colors[mi * 3 + 2] * k | 0})`;
    ctx.fillRect(x, mid - bh, 1, bh * 2);
  }

  // beat grid
  if (deck.bpm) {
    const bl = deck.beatLen;
    let k = Math.ceil((t0 - deck.grid) / bl);
    for (let t = deck.grid + k * bl; t < t0 + seconds; t += bl, k++) {
      const x = Math.round((t - t0) / spp);
      const bar = ((k % 4) + 4) % 4 === 0;
      const phrase = ((k % 16) + 16) % 16 === 0;
      ctx.fillStyle = phrase ? 'rgba(255,80,80,0.95)' : bar ? 'rgba(255,255,255,0.75)' : 'rgba(255,255,255,0.28)';
      ctx.fillRect(x, 0, bar ? 2 * dpr : dpr, bar ? h : h * 0.18);
      if (!bar) ctx.fillRect(x, h - h * 0.18, dpr, h * 0.18);
      if (bar) {
        ctx.fillStyle = 'rgba(255,255,255,0.55)';
        ctx.font = `${9 * dpr}px system-ui, sans-serif`;
        ctx.textAlign = 'left';
        ctx.fillText(String(Math.floor(k / 4) + 1), x + 3 * dpr, 10 * dpr);
      }
    }
  }

  // cue + hot cues
  const marker = (t, color, label) => {
    const x = (t - t0) / spp;
    if (x < -20 || x > w + 20) return;
    ctx.fillStyle = color;
    ctx.fillRect(x - dpr, 0, 2 * dpr, h);
    ctx.beginPath();
    ctx.moveTo(x - 6 * dpr, h); ctx.lineTo(x + 6 * dpr, h); ctx.lineTo(x, h - 8 * dpr); ctx.fill();
    if (label) {
      ctx.font = `bold ${10 * dpr}px system-ui, sans-serif`;
      ctx.fillText(label, x + 4 * dpr, h - 10 * dpr);
    }
  };
  marker(deck.cue, '#ffb020', 'CUE');
  const hc = ['#ff4d6d', '#4dabff', '#7dff6b', '#c77dff'];
  deck.hotCues.forEach((t, i) => t != null && marker(t, hc[i], String(i + 1)));

  // playhead
  ctx.fillStyle = accent;
  ctx.fillRect(w / 2 - dpr, 0, 2 * dpr, h);
  ctx.beginPath();
  ctx.moveTo(w / 2 - 6 * dpr, 0); ctx.lineTo(w / 2 + 6 * dpr, 0); ctx.lineTo(w / 2, 7 * dpr); ctx.fill();
}

/** Pre-render the full track overview once per load. */
export function renderOverview(deck) {
  const c = document.createElement('canvas');
  c.width = 1600; c.height = 120;
  const ctx = c.getContext('2d');
  const { peak, colors, frames } = deck.analysis;
  const per = frames / c.width, mid = c.height / 2;
  for (let x = 0; x < c.width; x++) {
    const fa = Math.floor(x * per), fb = Math.max(fa + 1, Math.floor((x + 1) * per));
    let m = 0, mi = fa;
    for (let f = fa; f < fb && f < frames; f++) if (peak[f] > m) { m = peak[f]; mi = f; }
    ctx.fillStyle = `rgb(${colors[mi * 3]},${colors[mi * 3 + 1]},${colors[mi * 3 + 2]})`;
    ctx.fillRect(x, mid - m * mid, 1, m * mid * 2);
  }
  return c;
}

export function drawOverview(canvas, deck, image, accent) {
  const ctx = canvas.getContext('2d');
  const { w, h, dpr } = fit(canvas);
  ctx.clearRect(0, 0, w, h); // the background is translucent: never paint over the last frame
  ctx.fillStyle = css('--wave-bg');
  ctx.fillRect(0, 0, w, h);
  if (!deck.loaded || !image) return;
  ctx.drawImage(image, 0, 0, w, h);
  const d = deck.duration;
  const px = (deck.position / d) * w;
  ctx.fillStyle = 'rgba(0,0,0,0.5)';
  ctx.fillRect(0, 0, px, h);
  if (deck.loop.end > deck.loop.start) {
    ctx.fillStyle = deck.loop.on ? 'rgba(80,220,120,0.35)' : 'rgba(150,150,150,0.2)';
    const x1 = (deck.loop.start / d) * w;
    ctx.fillRect(x1, 0, Math.max(2 * dpr, (deck.loop.end / d) * w - x1), h);
  }
  ctx.fillStyle = '#ffb020';
  ctx.fillRect((deck.cue / d) * w, 0, dpr, h);
  const hc = ['#ff4d6d', '#4dabff', '#7dff6b', '#c77dff'];
  deck.hotCues.forEach((t, i) => { if (t != null) { ctx.fillStyle = hc[i]; ctx.fillRect((t / d) * w, 0, 2 * dpr, h); } });
  ctx.fillStyle = accent;
  ctx.fillRect(px - dpr, 0, 2 * dpr, h);
  // last 30 seconds warning stripe
  if (deck.playing && d - deck.position < 30) {
    ctx.fillStyle = (Math.floor(performance.now() / 400) % 2) ? 'rgba(255,60,60,0.5)' : 'rgba(255,60,60,0.15)';
    ctx.fillRect(0, h - 3 * dpr, w, 3 * dpr);
  }
}
