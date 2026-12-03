// One deck: playback, tempo, cue points, loops and its mixer channel strip.
import { FPS } from './analysis.js';

export class Deck {
  constructor(ctx, out, id) {
    this.ctx = ctx;
    this.id = id;
    this.buffer = null;
    this.analysis = null;
    this.title = '';
    this.bpm = 0;          // track's native BPM
    this.grid = 0;         // time (s) of a beat; grid = grid + k * 60/bpm
    this.tempo = 0;        // tempo slider, percent
    this.range = 8;        // slider range, ±percent
    this.bend = 0;         // temporary pitch bend (fraction)
    this.playing = false;
    this.anchorPos = 0;    // track position at anchorTime
    this.anchorTime = 0;
    this.cue = 0;
    this.hotCues = [null, null, null, null];
    this.loop = { on: false, start: 0, end: 0, beats: 0 };
    this.syncOn = false;
    this.source = null;
    this.onEnded = null;

    // Channel strip: trim -> EQ (3 band) -> filter -> fader -> crossfader -> out
    this.trim = ctx.createGain();
    this.low = ctx.createBiquadFilter(); this.low.type = 'lowshelf'; this.low.frequency.value = 220;
    this.mid = ctx.createBiquadFilter(); this.mid.type = 'peaking'; this.mid.frequency.value = 1000; this.mid.Q.value = 0.8;
    this.high = ctx.createBiquadFilter(); this.high.type = 'highshelf'; this.high.frequency.value = 3800;
    this.lpf = ctx.createBiquadFilter(); this.lpf.type = 'lowpass'; this.lpf.frequency.value = 22050; this.lpf.Q.value = 1;
    this.hpf = ctx.createBiquadFilter(); this.hpf.type = 'highpass'; this.hpf.frequency.value = 10; this.hpf.Q.value = 1;
    this.fader = ctx.createGain();
    this.xf = ctx.createGain();
    this.analyser = ctx.createAnalyser(); this.analyser.fftSize = 1024;
    this.trim.connect(this.low); this.low.connect(this.mid); this.mid.connect(this.high);
    this.high.connect(this.lpf); this.lpf.connect(this.hpf); this.hpf.connect(this.fader);
    this.fader.connect(this.xf); this.xf.connect(out);
    this.fader.connect(this.analyser);
    this._meterBuf = new Float32Array(this.analyser.fftSize);
    this.eqDb = { low: 0, mid: 0, high: 0 };
    this.kill = { low: false, mid: false, high: false };
  }

  get loaded() { return !!this.buffer; }
  get duration() { return this.buffer ? this.buffer.duration : 0; }
  get rate() { return Math.max(0.05, (1 + this.tempo / 100) * (1 + this.bend)); }
  get beatLen() { return this.bpm ? 60 / this.bpm : 0; }
  get currentBpm() { return this.bpm * (1 + this.tempo / 100); }

  load(buffer, analysis, title) {
    this.stop();
    this.buffer = buffer;
    this.analysis = analysis;
    this.title = title;
    this.bpm = analysis.bpm;
    this.grid = analysis.offset;
    this.anchorPos = 0;
    this.cue = analysis.offset; // first beat is a handy default cue
    this.hotCues = [null, null, null, null];
    this.loop = { on: false, start: 0, end: 0, beats: 0 };
    this.syncOn = false;
    this.anchorPos = this.cue;
  }

  // ---- transport -----------------------------------------------------
  get position() {
    if (!this.playing) return this.anchorPos;
    // max(0,…): a start scheduled for a moment in the future hasn't moved yet
    let p = this.anchorPos + Math.max(0, this.ctx.currentTime - this.anchorTime) * this.rate;
    if (this.loop.on && p >= this.loop.end) {
      const len = this.loop.end - this.loop.start;
      p = this.loop.start + ((p - this.loop.start) % len);
    }
    return Math.min(p, this.duration);
  }

  _reanchor() {
    if (this.anchorTime > this.ctx.currentTime) return; // scheduled start pending
    this.anchorPos = this.position;
    this.anchorTime = this.ctx.currentTime;
  }

  _startSource(pos, when = 0) {
    const src = this.ctx.createBufferSource();
    src.buffer = this.buffer;
    src.playbackRate.value = this.rate;
    if (this.loop.on) { src.loop = true; src.loopStart = this.loop.start; src.loopEnd = this.loop.end; }
    src.connect(this.trim);
    src.onended = () => {
      if (this.source !== src) return; // stopped by us
      this.source = null;
      this.playing = false;
      this.anchorPos = this.duration;
      this.onEnded && this.onEnded(this);
    };
    const now = this.ctx.currentTime;
    src.start(when > now ? when : 0, Math.max(0, Math.min(pos, this.duration - 0.001)));
    this.source = src;
    this.anchorPos = pos;
    this.anchorTime = when > now ? when : now;
  }

  _killSource() {
    if (this.source) {
      const s = this.source;
      this.source = null;
      try { s.stop(); } catch (_) { /* already stopped */ }
      s.disconnect();
    }
  }

  /** Start now, or sample-accurately at AudioContext time `when`, optionally from `pos`. */
  play(when = 0, pos = this.anchorPos) {
    if (!this.loaded || this.playing) return;
    if (pos >= this.duration - 0.05) pos = 0;
    this._startSource(pos, when);
    this.playing = true;
  }

  pause() {
    if (!this.playing) return;
    const p = this.position;
    this._killSource();
    this.playing = false;
    this.anchorPos = p;
  }

  stop() { this.pause(); }
  toggle() { this.playing ? this.pause() : this.play(); }

  seek(t) {
    if (!this.loaded) return;
    t = Math.max(0, Math.min(t, this.duration - 0.01));
    if (this.loop.on && (t < this.loop.start || t >= this.loop.end)) this.exitLoop();
    if (this.playing) { this._killSource(); this._startSource(t); }
    else this.anchorPos = t;
  }

  /** CUE button, CDJ style: while playing jump back to cue and stop;
   *  while paused set the cue at the current (beat-snapped) spot. */
  cuePress() {
    if (!this.loaded) return;
    if (this.playing) { this.pause(); this.anchorPos = this.cue; }
    else if (Math.abs(this.anchorPos - this.cue) < 0.01) { this.play(); this._cuePreview = true; }
    else this.cue = this.anchorPos;
  }
  cueRelease() {
    if (this._cuePreview) { this._cuePreview = false; this.pause(); this.anchorPos = this.cue; }
  }

  // ---- tempo ---------------------------------------------------------
  _applyRate() {
    if (this.playing) {
      if (this.anchorTime > this.ctx.currentTime) { // not started yet: just set the rate
        if (this.source) this.source.playbackRate.value = this.rate;
        return;
      }
      this._reanchor();
      if (this.source) this.source.playbackRate.setValueAtTime(this.rate, this.ctx.currentTime);
    }
  }
  setTempo(pct) {
    if (Math.abs(pct) > this.range) this.range = Math.abs(pct) <= 16 ? 16 : 50;
    this.tempo = Math.max(-50, Math.min(50, pct));
    this._applyRate();
  }
  setBend(frac) { this.bend = frac; this._applyRate(); }

  /** Phase of the current position within the beat, 0..1 */
  beatPhase(pos = this.position) {
    if (!this.bpm) return 0;
    const x = (pos - this.grid) / this.beatLen;
    return x - Math.floor(x);
  }

  /** Match tempo to `master`; align beats if both are playing. */
  syncTo(master) {
    if (!this.loaded || !master.loaded || !this.bpm || !master.bpm) return false;
    let target = master.currentBpm;
    // choose the closest of x1, x2, /2 relationships
    const cands = [target, target * 2, target / 2];
    target = cands.reduce((a, b) => (Math.abs(b / this.bpm - 1) < Math.abs(a / this.bpm - 1) ? b : a));
    this.setTempo((target / this.bpm - 1) * 100);
    if (this.playing && master.playing) this.alignPhase(master);
    return true;
  }

  /** How far (in my beats, -0.5..0.5) I am behind `master`; positive = I should move forward. */
  phaseError(master) {
    const ratio = master.currentBpm / this.currentBpm;
    const mult = ratio > 1.5 ? 2 : ratio < 0.67 ? 0.5 : 1; // beats of mine per master beat
    let mp = master.beatPhase() * mult;
    mp = mp - Math.floor(mp); // with a half-tempo master each of its beats spans two of mine
    let d = mp - this.beatPhase();
    if (d > 0.5) d -= 1;
    if (d < -0.5) d += 1;
    return d;
  }

  alignPhase(master) {
    const d = this.phaseError(master);
    if (Math.abs(d) < 0.002) return;
    this.seek(this.position + d * this.beatLen);
  }

  /** Beat number at a position (fractional); beat 0, 4, 8… start bars. */
  beatIndex(pos = this.position) { return this.bpm ? (pos - this.grid) / this.beatLen : 0; }

  /** Nudge the grid toward the real kicks around the playhead, so tracks whose
   *  tempo wanders (live drums, old records) stay on the grid. Returns the shift (s). */
  trackGrid() {
    const env = this.analysis && this.analysis.env;
    if (!env || !this.bpm || !this.playing) return 0;
    const pos = this.position, bl = this.beatLen;
    // centred on the playhead: the whole track is analysed, so we can look ahead as well as back
    const k0 = Math.ceil((pos - 4 * bl - this.grid) / bl), k1 = Math.floor((pos + 4 * bl - this.grid) / bl);
    const S = Math.floor(0.4 * bl * FPS); // search up to ±0.4 beat (never onto the off-beat)
    let best = -1, bestS = 0, base = 0;
    for (let s = -S; s <= S; s++) {
      let sc = 0;
      for (let k = k0; k <= k1; k++) {
        const f = Math.round((this.grid + k * bl) * FPS) + s;
        if (f > 0 && f < env.length - 1) sc += env[f] + 0.5 * (env[f - 1] + env[f + 1]);
      }
      sc *= 1 - 0.3 * Math.abs(s) / S; // prefer the nearest match
      if (s === 0) base = sc;
      if (sc > best) { best = sc; bestS = s; }
    }
    // only follow a clear, consistent offset; move part of the way so it stays smooth
    // (a big jump needs clear evidence; a small correction only needs to be better)
    if (bestS === 0 || best <= 0 || best < base * (Math.abs(bestS) > 6 ? 1.2 : 1.03)) return 0;
    const shift = (bestS / FPS) * (Math.abs(bestS) > 6 ? 0.6 : 0.5);
    this.grid += shift;
    return shift;
  }

  // ---- beat grid -----------------------------------------------------
  setBpm(bpm) {
    if (!(bpm > 20 && bpm < 400)) return;
    // keep the grid anchored around the current position
    const pos = this.position;
    const k = this.bpm ? Math.round((pos - this.grid) / this.beatLen) : 0;
    const anchorBeat = this.grid + k * this.beatLen;
    this.bpm = Math.round(bpm * 100) / 100;
    this.grid = anchorBeat - k * this.beatLen;
    this.grid = ((this.grid % this.beatLen) + this.beatLen) % this.beatLen;
  }
  nudgeGrid(sec) {
    if (!this.bpm) return;
    this.grid = (((this.grid + sec) % this.beatLen) + this.beatLen) % this.beatLen;
  }
  /** Put a grid line on the current playhead position. */
  gridHere() {
    if (!this.bpm) return;
    this.grid = ((this.position % this.beatLen) + this.beatLen) % this.beatLen;
  }
  snap(t) {
    if (!this.bpm) return t;
    return this.grid + Math.round((t - this.grid) / this.beatLen) * this.beatLen;
  }

  // ---- hot cues ------------------------------------------------------
  hotCue(i, del = false) {
    if (!this.loaded) return;
    if (del) { this.hotCues[i] = null; return; }
    if (this.hotCues[i] == null) this.hotCues[i] = this.quantize ? this.snap(this.position) : this.position;
    else { this.seek(this.hotCues[i]); if (!this.playing) this.play(); }
  }

  // ---- loops ---------------------------------------------------------
  setLoop(beats) {
    if (!this.loaded || !this.bpm) return;
    if (this.loop.on && this.loop.beats === beats) { this.exitLoop(); return; }
    const pos = this.position;
    const len = beats * this.beatLen;
    // start on the beat at/just before the playhead
    let start = this.grid + Math.floor((pos - this.grid) / this.beatLen + 1e-6) * this.beatLen;
    if (beats < 1) start = pos - ((pos - start) % len);
    if (this.loop.on) start = this.loop.start; // resizing an active loop keeps its start
    this._setLoopRegion(start, start + len, beats);
  }

  _setLoopRegion(start, end, beats) {
    start = Math.max(0, start);
    end = Math.min(this.duration, end);
    if (end - start < 0.01) return;
    this._reanchor();
    this.loop = { on: true, start, end, beats };
    let pos = this.anchorPos;
    if (pos >= end || pos < start) {
      pos = start + ((pos - start) % (end - start) + (end - start)) % (end - start);
    }
    if (this.playing) {
      this._killSource();
      this._startSource(pos);
    } else this.anchorPos = pos;
  }

  resizeLoop(factor) {
    if (!this.loop.on) return;
    const beats = this.loop.beats * factor;
    if (beats < 1 / 16 || beats > 64) return;
    this._setLoopRegion(this.loop.start, this.loop.start + beats * this.beatLen, beats);
  }

  exitLoop() {
    if (!this.loop.on) return;
    this._reanchor();
    this.loop.on = false;
    if (this.source) this.source.loop = false;
  }

  reloop() {
    if (this.loop.end > this.loop.start) this._setLoopRegion(this.loop.start, this.loop.end, this.loop.beats);
  }

  beatJump(beats) {
    if (!this.bpm) return;
    const d = beats * this.beatLen;
    if (this.loop.on) {
      const { start, end, beats: b } = this.loop;
      const pos = this.position + d;
      this.loop.on = false;
      this.seek(pos);
      this._setLoopRegion(start + d, end + d, b);
    } else this.seek(this.position + d);
  }

  // ---- mixer ---------------------------------------------------------
  setEq(band, db) {
    this.eqDb[band] = db;
    this._applyEq(band);
  }
  toggleKill(band) {
    this.kill[band] = !this.kill[band];
    this._applyEq(band);
    return this.kill[band];
  }
  _applyEq(band) {
    const g = this.kill[band] ? -40 : this.eqDb[band];
    this[band].gain.setTargetAtTime(g, this.ctx.currentTime, 0.01);
  }
  setTrim(db) { this.trim.gain.setTargetAtTime(Math.pow(10, db / 20), this.ctx.currentTime, 0.01); }
  setFader(v) { this.fader.gain.setTargetAtTime(v * v, this.ctx.currentTime, 0.01); }

  /** One-knob filter: -1..0 = low-pass sweeping down, 0..1 = high-pass sweeping up. */
  setFilter(v) {
    const t = this.ctx.currentTime;
    if (v < -0.02) {
      const f = 20000 * Math.pow(60 / 20000, -v);
      this.lpf.frequency.setTargetAtTime(f, t, 0.01);
      this.hpf.frequency.setTargetAtTime(10, t, 0.01);
    } else if (v > 0.02) {
      const f = 20 * Math.pow(8000 / 20, v);
      this.hpf.frequency.setTargetAtTime(f, t, 0.01);
      this.lpf.frequency.setTargetAtTime(22050, t, 0.01);
    } else {
      this.lpf.frequency.setTargetAtTime(22050, t, 0.01);
      this.hpf.frequency.setTargetAtTime(10, t, 0.01);
    }
    const q = Math.abs(v) > 0.02 ? 1 + Math.abs(v) * 5 : 0.7;
    this.lpf.Q.setTargetAtTime(q, t, 0.02);
    this.hpf.Q.setTargetAtTime(q, t, 0.02);
  }

  level() {
    this.analyser.getFloatTimeDomainData(this._meterBuf);
    let m = 0;
    for (let i = 0; i < this._meterBuf.length; i++) { const a = Math.abs(this._meterBuf[i]); if (a > m) m = a; }
    return m;
  }
}
