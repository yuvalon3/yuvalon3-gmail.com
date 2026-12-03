// Track analysis: colored waveform peaks + BPM / beat-grid detection.
// Everything runs on the decoded AudioBuffer in the browser.

export const FPS = 200; // analysis frames per second (5 ms per frame)

/** Render low-passed and high-passed copies of the track so the waveform can be
 *  colored by frequency (bass = warm, highs = cool) and the kick drum found. */
async function splitBands(buffer) {
  const sr = buffer.sampleRate;
  const ctx = new OfflineAudioContext(2, buffer.length, sr);
  const src = ctx.createBufferSource();
  src.buffer = buffer;
  const lp = ctx.createBiquadFilter();
  lp.type = 'lowpass'; lp.frequency.value = 180; lp.Q.value = 0.7;
  const hp = ctx.createBiquadFilter();
  hp.type = 'highpass'; hp.frequency.value = 3000; hp.Q.value = 0.7;
  const merge = ctx.createChannelMerger(2);
  // Down-mix to mono before filtering.
  const mono = ctx.createGain();
  mono.channelCount = 1; mono.channelCountMode = 'explicit'; mono.channelInterpretation = 'speakers';
  src.connect(mono);
  mono.connect(lp); mono.connect(hp);
  lp.connect(merge, 0, 0); hp.connect(merge, 0, 1);
  merge.connect(ctx.destination);
  src.start();
  const out = await ctx.startRendering();
  return [out.getChannelData(0), out.getChannelData(1)];
}

export async function analyze(buffer) {
  const sr = buffer.sampleRate;
  const hop = sr / FPS;
  const frames = Math.floor(buffer.length / hop);
  const chans = [];
  for (let c = 0; c < buffer.numberOfChannels; c++) chans.push(buffer.getChannelData(c));
  const [low, high] = await splitBands(buffer);

  const peak = new Float32Array(frames);   // full-band peak (bar height)
  const lowE = new Float32Array(frames);   // bass peak
  const highE = new Float32Array(frames);  // treble peak
  const lowRms = new Float32Array(frames); // for onset detection
  const fullRms = new Float32Array(frames);
  for (let f = 0; f < frames; f++) {
    const a = Math.floor(f * hop), b = Math.min(buffer.length, Math.floor((f + 1) * hop));
    let p = 0, pl = 0, ph = 0, sl = 0, sf = 0;
    for (let i = a; i < b; i++) {
      let s = 0;
      for (let c = 0; c < chans.length; c++) s += chans[c][i];
      s /= chans.length;
      const as = s < 0 ? -s : s;
      if (as > p) p = as;
      const l = low[i], h = high[i];
      const al = l < 0 ? -l : l, ah = h < 0 ? -h : h;
      if (al > pl) pl = al;
      if (ah > ph) ph = ah;
      sl += l * l; sf += s * s;
    }
    const n = Math.max(1, b - a);
    peak[f] = p; lowE[f] = pl; highE[f] = ph;
    lowRms[f] = Math.sqrt(sl / n); fullRms[f] = Math.sqrt(sf / n);
  }

  // Normalise so quiet uploads still draw a full-height waveform.
  let max = 1e-6;
  for (let f = 0; f < frames; f++) if (peak[f] > max) max = peak[f];
  for (let f = 0; f < frames; f++) { peak[f] /= max; lowE[f] /= max; highE[f] /= max; }

  // Pre-compute an RGB color per frame.
  const colors = new Uint8Array(frames * 3);
  for (let f = 0; f < frames; f++) {
    const p = peak[f] + 1e-6;
    const lr = Math.min(1, lowE[f] / p), hr = Math.min(1, (highE[f] / p) * 1.8);
    // bass -> orange/red, mids -> green-ish white, highs -> cyan/blue
    const r = 255 * Math.min(1, 0.35 + lr * 0.75 - hr * 0.25);
    const g = 255 * Math.min(1, 0.35 + (1 - lr) * 0.35 + hr * 0.25);
    const b = 255 * Math.min(1, 0.25 + hr * 0.85 - lr * 0.3);
    colors[f * 3] = Math.max(0, r); colors[f * 3 + 1] = Math.max(0, g); colors[f * 3 + 2] = Math.max(0, b);
  }

  const { bpm, offset, env } = detectBeat(lowRms, fullRms);
  // env (onset strength per frame) lets AUTO SYNC follow the real kicks while playing
  return { peak, colors, frames, bpm, offset, env, duration: buffer.duration };
}

function onsetEnvelope(lowRms, fullRms) {
  const n = lowRms.length;
  const env = new Float32Array(n);
  let prevL = 0, prevF = 0;
  for (let i = 0; i < n; i++) {
    const l = Math.log1p(lowRms[i] * 100), f = Math.log1p(fullRms[i] * 100);
    const d = Math.max(0, l - prevL) + 0.4 * Math.max(0, f - prevF);
    env[i] = d; prevL = l; prevF = f;
  }
  // Subtract a moving average so sustained loud parts don't dominate.
  const w = 20, out = new Float32Array(n);
  let acc = 0;
  for (let i = 0; i < n; i++) {
    acc += env[i];
    if (i >= w) acc -= env[i - w];
    out[i] = Math.max(0, env[i] - acc / Math.min(i + 1, w));
  }
  return out;
}

/** Returns { bpm, offset } where offset is the time (s) of the first downbeat-ish beat. */
export function detectBeat(lowRms, fullRms) {
  const env = onsetEnvelope(lowRms, fullRms);
  const n = env.length;
  if (n < FPS * 4) return { bpm: 0, offset: 0, env };

  // 1) Coarse tempo: autocorrelation over 60-200 BPM using up to 2 minutes from the middle.
  const span = Math.min(n, FPS * 120);
  const start = Math.max(0, Math.floor((n - span) / 2));
  const minLag = Math.floor((60 * FPS) / 200), maxLag = Math.ceil((60 * FPS) / 60);
  const ac = new Float32Array(maxLag + 2);
  for (let lag = minLag; lag <= maxLag + 1; lag++) {
    let s = 0;
    for (let i = start; i < start + span - lag; i++) s += env[i] * env[i + lag];
    ac[lag] = s / (span - lag);
  }
  // Score each lag together with its multiples (helps reject half/double errors).
  let bestLag = minLag, bestScore = -1;
  for (let lag = minLag; lag <= maxLag; lag++) {
    const bpm = (60 * FPS) / lag;
    // prefer the usual dance range
    const prior = Math.exp(-0.5 * Math.pow(Math.log2(bpm / 122) / 0.6, 2));
    let s = ac[lag];
    const l2 = lag * 2;
    if (l2 <= maxLag + 1) s += 0.5 * ac[l2];
    s *= prior;
    if (s > bestScore) { bestScore = s; bestLag = lag; }
  }
  let coarse = (60 * FPS) / bestLag;
  while (coarse < 75) coarse *= 2;
  while (coarse > 175) coarse /= 2;

  // 2) Fine search: comb filter over tempo & phase across the whole track.
  let best = { score: -1, bpm: coarse, phase: 0 };
  const tryBpm = (bpm) => {
    const period = (60 * FPS) / bpm;
    const steps = Math.ceil(period);
    for (let ph = 0; ph < steps; ph++) {
      let s = 0;
      for (let t = ph; t < n - 1; t += period) {
        const i = t | 0;
        s += env[i] > env[i + 1] ? env[i] : env[i + 1];
      }
      if (s > best.score) best = { score: s, bpm, phase: ph };
    }
  };
  for (let b = coarse - 3; b <= coarse + 3; b += 0.05) tryBpm(b);
  const c2 = best.bpm;
  for (let b = c2 - 0.05; b <= c2 + 0.05; b += 0.005) tryBpm(b);

  let bpm = best.bpm;
  const rounded = Math.round(bpm);
  if (Math.abs(bpm - rounded) < 0.12) bpm = rounded; // most electronic music is on integer BPMs
  else bpm = Math.round(bpm * 100) / 100;

  // 3) Phase for the final bpm (re-run quickly if we snapped).
  best.score = -1; tryBpm(bpm);
  const beatLen = 60 / bpm;
  let offset = best.phase / FPS;
  offset = ((offset % beatLen) + beatLen) % beatLen;
  return { bpm, offset, env };
}
