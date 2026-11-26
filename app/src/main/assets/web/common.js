/* Partybörse – gemeinsame Bausteine für Brett, Spieler und Gastgeber */
'use strict';

const PB = (() => {
  let ws = null;
  let helloFn = null;
  let offset = 0;
  let rid = 1;
  let retry = 0;
  let wanted = false;
  const pending = new Map();
  const listeners = {};

  function on(type, fn) {
    (listeners[type] = listeners[type] || []).push(fn);
  }

  function emit(type, msg) {
    for (const fn of listeners[type] || []) {
      try {
        fn(msg);
      } catch (e) {
        console.error(e);
      }
    }
  }

  function connect(hello) {
    helloFn = hello;
    wanted = true;
    open();
    document.addEventListener('visibilitychange', () => {
      if (document.visibilityState === 'visible' && (!ws || ws.readyState > 1)) open();
    });
  }

  function open() {
    if (ws && ws.readyState <= 1) return;
    const sock = new WebSocket((location.protocol === 'https:' ? 'wss://' : 'ws://') + location.host + '/ws');
    ws = sock;
    sock.onopen = () => {
      retry = 0;
      banner(false);
      send(helloFn());
      emit('open', {});
    };
    sock.onmessage = (e) => {
      let m;
      try {
        m = JSON.parse(e.data);
      } catch {
        return;
      }
      if (m.type === 'state' && m.pub) offset = m.pub.now - Date.now();
      if (m.rid && pending.has(m.rid)) {
        pending.get(m.rid)(m);
        pending.delete(m.rid);
      }
      emit(m.type, m);
    };
    sock.onclose = () => {
      if (ws !== sock) return;
      banner(true);
      emit('close', {});
      if (wanted) setTimeout(open, Math.min(3000, 300 + retry++ * 500));
    };
  }

  function send(m) {
    if (ws && ws.readyState === 1) ws.send(JSON.stringify(m));
  }

  /** Anfrage mit Antwort (Promise) */
  function req(m) {
    return new Promise((resolve) => {
      const id = rid++;
      m.rid = id;
      pending.set(id, resolve);
      if (!ws || ws.readyState !== 1) {
        pending.delete(id);
        resolve({ type: 'error', msg: 'Keine Verbindung – einen Moment …' });
        return;
      }
      send(m);
      setTimeout(() => {
        if (pending.has(id)) {
          pending.delete(id);
          resolve({ type: 'error', msg: 'Keine Antwort – Verbindung prüfen' });
        }
      }, 6000);
    });
  }

  let bannerEl = null;
  function banner(show) {
    if (!bannerEl) {
      bannerEl = document.createElement('div');
      bannerEl.className = 'conn-banner';
      bannerEl.textContent = 'Verbindung wird wiederhergestellt …';
      document.body.appendChild(bannerEl);
    }
    bannerEl.classList.toggle('show', show);
  }

  const now = () => Date.now() + offset;

  return { connect, send, req, on, now };
})();

// ---------- Formatierung ----------

const fmt = (n) => Math.round(n).toLocaleString('de-DE');
const pt = (n) => `${fmt(n)} PT`;
const signed = (n) => (n > 0 ? '+' : n < 0 ? '−' : '±') + fmt(Math.abs(n));
const esc = (s) =>
  String(s ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c]);

function mmss(ms) {
  const s = Math.max(0, Math.ceil(ms / 1000));
  const h = Math.floor(s / 3600);
  const m = Math.floor((s % 3600) / 60);
  const r = s % 60;
  if (h > 0) return `${h}:${String(m).padStart(2, '0')}:${String(r).padStart(2, '0')}`;
  return `${m}:${String(r).padStart(2, '0')}`;
}

/** Alle Elemente mit data-until="<ms>" zeigen die Restzeit (data-fmt="s" → Sekunden) */
function tickCountdowns() {
  const n = PB.now();
  document.querySelectorAll('[data-until]').forEach((el) => {
    const ms = +el.dataset.until - n;
    const t = el.dataset.fmt === 's' ? String(Math.max(0, Math.ceil(ms / 1000))) : mmss(ms);
    if (el.textContent !== t) el.textContent = t;
  });
}

const COLORS = ['#ff5d73', '#ffb020', '#36d399', '#3abff8', '#a78bfa', '#f472b6', '#facc15', '#2dd4bf', '#fb923c', '#60a5fa', '#c084fc', '#4ade80'];
const pcolor = (i) => COLORS[(i || 0) % COLORS.length];
const ROW_LABELS = ['Fast sicher', 'Wahrscheinlich', 'Gut möglich', 'Eher selten', 'Sehr selten'];

/** Kurskurve als SVG */
function spark(values, w = 120, h = 32, stroke) {
  if (!values || values.length < 2) values = [values?.[0] ?? 50, values?.[0] ?? 50];
  const min = 0;
  const max = 100;
  const step = w / (values.length - 1);
  const pts = values.map((v, i) => `${(i * step).toFixed(1)},${(h - ((v - min) / (max - min)) * (h - 4) - 2).toFixed(1)}`);
  const up = values[values.length - 1] >= values[0];
  const col = stroke || (up ? '#36d399' : '#ff5d73');
  return `<svg class="spark" viewBox="0 0 ${w} ${h}" width="${w}" height="${h}" preserveAspectRatio="none"><polyline points="${pts.join(' ')}" fill="none" stroke="${col}" stroke-width="2.2" stroke-linejoin="round" stroke-linecap="round" vector-effect="non-scaling-stroke"/></svg>`;
}

function deltaHtml(d) {
  if (!d) return '<span class="delta flat">±0</span>';
  return `<span class="delta ${d > 0 ? 'up' : 'down'}">${d > 0 ? '▲' : '▼'}${Math.abs(d)}</span>`;
}

function vibrate(p) {
  try {
    if (navigator.vibrate) navigator.vibrate(p);
  } catch {
    /* egal */
  }
}

function toast(text, kind = '') {
  let box = document.querySelector('.toasts');
  if (!box) {
    box = document.createElement('div');
    box.className = 'toasts';
    document.body.appendChild(box);
  }
  const el = document.createElement('div');
  el.className = `toast ${kind}`;
  el.innerHTML = text;
  box.appendChild(el);
  setTimeout(() => el.classList.add('out'), 3600);
  setTimeout(() => el.remove(), 4200);
}

/** Inhalt nur ersetzen, wenn er sich geändert hat (Animationen & Eingaben bleiben stabil) */
function setHtml(el, html) {
  if (!el) return;
  if (el._html !== html) {
    el._html = html;
    el.innerHTML = html;
  }
}

// ---------- Klänge (selbst erzeugt mit WebAudio – keine fremden Aufnahmen) ----------

const Sound = (() => {
  let ctx = null;
  let master = null;
  let muted = false;
  let volume = 0.7;
  try {
    muted = localStorage.getItem('pb-muted') === '1';
    const v = parseFloat(localStorage.getItem('pb-volume'));
    if (!Number.isNaN(v)) volume = v;
  } catch {
    /* kein Speicher */
  }

  function ac() {
    if (!ctx) {
      const AC = window.AudioContext || window.webkitAudioContext;
      if (!AC) return null;
      ctx = new AC();
      master = ctx.createGain();
      master.gain.value = muted ? 0 : volume;
      master.connect(ctx.destination);
    }
    if (ctx.state === 'suspended') ctx.resume();
    return ctx;
  }

  function unlocked() {
    return !!ctx && ctx.state === 'running';
  }

  function setMuted(m) {
    muted = m;
    try {
      localStorage.setItem('pb-muted', m ? '1' : '0');
    } catch {
      /* egal */
    }
    if (master) master.gain.value = m ? 0 : volume;
  }

  function setVolume(v) {
    volume = v;
    try {
      localStorage.setItem('pb-volume', String(v));
    } catch {
      /* egal */
    }
    if (master && !muted) master.gain.value = v;
  }

  function tone(freq, start, dur, type = 'sine', gain = 0.3, endFreq) {
    const c = ac();
    if (!c) return;
    const o = c.createOscillator();
    const g = c.createGain();
    o.type = type;
    o.frequency.setValueAtTime(freq, c.currentTime + start);
    if (endFreq) o.frequency.exponentialRampToValueAtTime(endFreq, c.currentTime + start + dur);
    g.gain.setValueAtTime(0.0001, c.currentTime + start);
    g.gain.exponentialRampToValueAtTime(gain, c.currentTime + start + 0.01);
    g.gain.exponentialRampToValueAtTime(0.0001, c.currentTime + start + dur);
    o.connect(g).connect(master);
    o.start(c.currentTime + start);
    o.stop(c.currentTime + start + dur + 0.05);
  }

  function noise(start, dur, gain = 0.2, filterFreq = 2000, endFilter, type = 'bandpass') {
    const c = ac();
    if (!c) return;
    const len = Math.floor(c.sampleRate * dur);
    const buf = c.createBuffer(1, len, c.sampleRate);
    const d = buf.getChannelData(0);
    for (let i = 0; i < len; i++) d[i] = Math.random() * 2 - 1;
    const src = c.createBufferSource();
    src.buffer = buf;
    const f = c.createBiquadFilter();
    f.type = type;
    f.frequency.setValueAtTime(filterFreq, c.currentTime + start);
    if (endFilter) f.frequency.exponentialRampToValueAtTime(endFilter, c.currentTime + start + dur);
    const g = c.createGain();
    g.gain.setValueAtTime(gain, c.currentTime + start);
    g.gain.exponentialRampToValueAtTime(0.0001, c.currentTime + start + dur);
    src.connect(f).connect(g).connect(master);
    src.start(c.currentTime + start);
  }

  /** Glocke: Grundton + unharmonische Obertöne, lang ausklingend */
  function bellStrike(t, base) {
    [1, 2.41, 3.0, 4.2, 5.4].forEach((m, i) => tone(base * m, t, 2.4 - i * 0.35, 'sine', 0.22 / (i + 1)));
  }

  const play = {
    bell() {
      bellStrike(0, 660);
      bellStrike(0.45, 660);
      bellStrike(0.9, 660);
    },
    flip() {
      noise(0, 0.35, 0.25, 600, 4000);
      tone(220, 0.28, 0.15, 'triangle', 0.25, 440);
      tone(880, 0.36, 0.25, 'sine', 0.18);
    },
    cash() {
      noise(0, 0.08, 0.25, 6000, 6000, 'highpass');
      tone(2093, 0.03, 0.18, 'square', 0.08);
      tone(2637, 0.12, 0.45, 'sine', 0.25);
      tone(3136, 0.12, 0.6, 'sine', 0.12);
    },
    buzzer() {
      tone(110, 0, 0.7, 'sawtooth', 0.22);
      tone(116, 0, 0.7, 'sawtooth', 0.22);
    },
    eil() {
      [0, 0.16, 0.32].forEach((t, i) => tone(i === 2 ? 1175 : 880, t, 0.14, 'square', 0.1));
    },
    crash() {
      tone(440, 0, 1.2, 'sawtooth', 0.2, 55);
      noise(0.1, 1.2, 0.3, 300, 80, 'lowpass');
    },
    vote() {
      tone(784, 0, 0.18, 'triangle', 0.25);
      tone(1046, 0.18, 0.3, 'triangle', 0.25);
    },
    drum() {
      for (let i = 0; i < 28; i++) noise(i * (0.11 - i * 0.002), 0.08, 0.18 + i * 0.006, 180, 180, 'lowpass');
      noise(2.4, 1.4, 0.35, 5000, 2000, 'highpass');
      tone(98, 2.4, 0.6, 'sine', 0.4, 60);
    },
    win() {
      [523, 659, 784, 1046].forEach((f, i) => tone(f, i * 0.1, 0.35, 'triangle', 0.22));
    },
    tick() {
      tone(1800, 0, 0.03, 'square', 0.05);
    },
    pop() {
      tone(600, 0, 0.12, 'sine', 0.2, 1200);
    },
  };

  return { play, unlock: ac, unlocked, setMuted, setVolume, isMuted: () => muted, volume: () => volume };
})();
