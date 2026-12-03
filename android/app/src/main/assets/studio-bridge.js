'use strict';

process.on('uncaughtException', (err) => {
  console.error('[BRIDGE_UNCAUGHT]', err);
});

process.on('unhandledRejection', (reason) => {
  console.error('[BRIDGE_UNHANDLED]', reason);
});

const http = require('http');
const { spawn, execFile } = require('child_process');
const util = require('util');
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');

const execFileAsync = util.promisify(execFile);

const PORT = parseInt(process.env.PORT || '18950', 10);
const HOST = '127.0.0.1';

const HOME_DIR = process.env.HOME || '/tmp';
const PREFIX_DIR = process.env.PREFIX || '/usr';

const CONTENT_STUDIO_DIR = path.join(HOME_DIR, 'ContentStudio');
const WORKSPACES_DIR = path.join(CONTENT_STUDIO_DIR, 'workspaces');
const SESSIONS_DIR = path.join(HOME_DIR, '.contentstudio', 'sessions');
const STATE_FILE = path.join(HOME_DIR, '.contentstudio', 'state.json');
const CHANNELS_FILE = path.join(CONTENT_STUDIO_DIR, 'channels.json');
const PATTERNS_FILE = path.join(CONTENT_STUDIO_DIR, 'patterns.json');
const LIBRARY_DIR = path.join(CONTENT_STUDIO_DIR, 'library');
const LIBRARY_CATEGORIES = ['video', 'audio', 'image', 'other'];

const ANTIGRAVITY_BIN = path.join(PREFIX_DIR, 'bin', 'antigravity');
const AUTH_MARKER_FILE = path.join(HOME_DIR, '.antigravity_auth_ok');
const PTY_BRIDGE_PATH = path.join(HOME_DIR, 'pty-bridge.py');
const PTY_BRIDGE_FALLBACK = path.join(__dirname, 'pty-bridge.py');

fs.mkdirSync(SESSIONS_DIR, { recursive: true });
fs.mkdirSync(WORKSPACES_DIR, { recursive: true });
for (const cat of LIBRARY_CATEGORIES) {
  fs.mkdirSync(path.join(LIBRARY_DIR, cat), { recursive: true });
}

// Cleanup legacy sample skills from user storage if present
try {
  const legacyDir = path.join(CONTENT_STUDIO_DIR, '.agents', 'skills', 'hok_insights-director');
  if (fs.existsSync(legacyDir)) {
    fs.rmSync(legacyDir, { recursive: true, force: true });
  }
} catch (e) {
  // Silent catch
}

let activeChatProc = null;

// ── Registry proses latar belakang per (workspace, project) ──────────────────
// Dipakai /api/run/status agar Android bisa menyambung kembali ke proses yang
// masih berjalan setelah layar chat ditutup, tanpa balasan nyasar ke Project lain.
const activeRuns = new Map();

function runKeyFor(workspace, project) {
  return `${String(workspace || '').trim()}::${String(project || '').trim()}`;
}

function registerRun(key, info) {
  if (!key) return;
  activeRuns.set(key, {
    key,
    workspace: String((info && info.workspace) || ''),
    project: String((info && info.project) || ''),
    label: String((info && info.label) || ''),
    status: String((info && info.status) || 'running'),
    started_at: Date.now(),
  });
}

function updateRunStatus(key, status) {
  const run = activeRuns.get(key);
  if (run) run.status = String(status || 'running');
}

function clearRun(key) {
  if (key) activeRuns.delete(key);
}

function listActiveRuns(workspace, project) {
  const ws = String(workspace || '').trim();
  const proj = String(project || '').trim();
  const now = Date.now();
  const runs = [];
  for (const run of activeRuns.values()) {
    if (ws && run.workspace !== ws) continue;
    if (proj && run.project !== proj) continue;
    runs.push({
      ...run,
      active: true,
      elapsed_ms: Math.max(0, now - run.started_at),
    });
  }
  return runs;
}
let activeAuthProc = null;
const renderJobs = new Map();
let lastAuthError = null;

function getAntigravityEnv(isAuthMode = false) {
  const env = {
    ...process.env,
    HOME: HOME_DIR,
    BRIDGE_PORT: String(PORT),
    XDG_CONFIG_HOME: path.join(HOME_DIR, '.config'),
    XDG_DATA_HOME: path.join(HOME_DIR, '.local', 'share'),
    SSL_CERT_FILE: path.join(PREFIX_DIR, 'etc', 'tls', 'cert.pem'),
    TERM: isAuthMode ? 'xterm-256color' : 'dumb',
    NO_COLOR: isAuthMode ? '0' : '1',
    FORCE_COLOR: '0',
    // Log sub-proses harus langsung terlihat di kartu thinking, tanpa tertahan buffer.
    PYTHONUNBUFFERED: '1',
  };

  // Jangan pasang ANTIGRAVITY_SAFECLIS_SOURCE saat auth mode
  if (isAuthMode) {
    delete env.ANTIGRAVITY_SAFECLIS_SOURCE;
  } else {
    env.ANTIGRAVITY_SAFECLIS_SOURCE = '1';
  }

  return env;
}

function resolvePythonBin() {
  const candidates = [
    path.join(PREFIX_DIR, 'bin', 'python3'),
    path.join(PREFIX_DIR, 'bin', 'python'),
    '/data/user/0/com.agy/files/usr/bin/python3',
    '/data/user/0/com.agy/files/usr/bin/python',
    'python3',
    'python',
  ];
  for (const c of candidates) {
    if (c.startsWith('/') && fs.existsSync(c)) return c;
  }
  return 'python3';
}

function resolvePtyBridge() {
  const candidates = [
    PTY_BRIDGE_PATH,
    PTY_BRIDGE_FALLBACK,
    path.join(HOME_DIR, 'pty-bridge.py'),
    path.join(__dirname, 'pty-bridge.py'),
    '/data/user/0/com.agy/files/pty-bridge.py',
  ];
  for (const c of candidates) {
    if (c && fs.existsSync(c)) return c;
  }
  return null;
}

function stripAnsi(str) {
  if (!str) return '';
  return String(str)
    .replace(/\x1B\[[0-9;?]*[ -/]*[@-~]/g, '')
    .replace(/\x1B[@-Z\\-_]/g, '');
}

function cleanStderr(rawStderr) {
  const clean = stripAnsi(rawStderr || '');
  const lines = clean.split(/\r?\n/);
  const kept = [];

  for (const line of lines) {
    const trimmed = line.trim();
    if (!trimmed) continue;
    if (trimmed.includes('logging before google.Init')) continue;
    if (trimmed.includes('Initialized Android local timezone')) continue;
    kept.push(trimmed);
  }

  return kept.join('\n').trim();
}

function readState() {
  try {
    if (fs.existsSync(STATE_FILE)) {
      return JSON.parse(fs.readFileSync(STATE_FILE, 'utf8'));
    }
  } catch (_) {}
  return { active_session_id: '', active_workspace: '' };
}

function writeState(state) {
  try {
    fs.mkdirSync(path.dirname(STATE_FILE), { recursive: true });
    fs.writeFileSync(STATE_FILE, JSON.stringify(state, null, 2));
  } catch (_) {}
}

function listSessions() {
  fs.mkdirSync(SESSIONS_DIR, { recursive: true });
  const files = fs.readdirSync(SESSIONS_DIR).filter((f) => f.endsWith('.json'));
  const sessions = [];
  for (const f of files) {
    try {
      const data = JSON.parse(fs.readFileSync(path.join(SESSIONS_DIR, f), 'utf8'));
      const count = Array.isArray(data.messages) ? data.messages.length : 0;
      if (count === 0) continue;
      sessions.push({
        id: data.id,
        title: data.title || 'Sesi Baru',
        workspace: data.workspace || '',
        created_at: data.created_at || 0,
        updated_at: data.updated_at || 0,
        message_count: count,
      });
    } catch (_) {}
  }
  sessions.sort((a, b) => (b.updated_at || 0) - (a.updated_at || 0));
  return sessions;
}

function loadSession(id) {
  const safeId = path.basename(String(id || ''));
  if (!safeId) return null;
  const filePath = path.join(SESSIONS_DIR, `${safeId}.json`);
  if (!fs.existsSync(filePath)) return null;
  try {
    return JSON.parse(fs.readFileSync(filePath, 'utf8'));
  } catch (_) {
    return null;
  }
}

function saveSession(session) {
  const safeId = path.basename(String(session.id));
  const filePath = path.join(SESSIONS_DIR, `${safeId}.json`);
  fs.writeFileSync(filePath, JSON.stringify(session, null, 2));
}

function createSession(title, workspace = '') {
  const id = `ses_${Date.now()}_${crypto.randomBytes(2).toString('hex')}`;
  const now = Date.now();
  const session = {
    id,
    title: title || 'Sesi Baru',
    workspace: workspace || '',
    created_at: now,
    updated_at: now,
    messages: [],
  };
  saveSession(session);
  const st = readState();
  st.active_session_id = id;
  if (workspace) {
    st.active_workspace = workspace;
  }
  writeState(st);
  return session;
}

function ensureActiveSession(workspace = '') {
  const st = readState();
  if (st.active_session_id) {
    const existing = loadSession(st.active_session_id);
    if (existing) {
      if (workspace && !existing.workspace) {
        existing.workspace = workspace;
        saveSession(existing);
      }
      return existing;
    }
  }
  const all = listSessions();
  if (all.length > 0) {
    const first = loadSession(all[0].id);
    if (first) {
      st.active_session_id = first.id;
      writeState(st);
      return first;
    }
  }
  return createSession('Sesi Baru', workspace);
}

function sendJson(res, statusCode, data) {
  const body = JSON.stringify(data);
  res.writeHead(statusCode, {
    'Content-Type': 'application/json; charset=utf-8',
    'Content-Length': Buffer.byteLength(body),
  });
  res.end(body);
}

function readJsonBody(req) {
  return new Promise((resolve, reject) => {
    let raw = '';
    req.on('data', (chunk) => {
      raw += chunk;
      if (raw.length > 2 * 1024 * 1024) {
        reject(new Error('Body terlalu besar'));
      }
    });
    req.on('end', () => {
      if (!raw.trim()) return resolve({});
      try {
        resolve(JSON.parse(raw));
      } catch (e) {
        reject(e);
      }
    });
    req.on('error', reject);
  });
}

// ── Workspace & File Management ─────────────────────────────────────────────

function countFilesRecursive(dir) {
  let count = 0;
  let latestMtime = 0;
  if (!fs.existsSync(dir)) return { count, latestMtime };

  try {
    const entries = fs.readdirSync(dir, { withFileTypes: true });
    for (const ent of entries) {
      const full = path.join(dir, ent.name);
      if (ent.isDirectory()) {
        const sub = countFilesRecursive(full);
        count += sub.count;
        if (sub.latestMtime > latestMtime) latestMtime = sub.latestMtime;
      } else if (ent.isFile()) {
        count++;
        try {
          const st = fs.statSync(full);
          if (st.mtimeMs > latestMtime) latestMtime = st.mtimeMs;
        } catch (_) {}
      }
    }
  } catch (_) {}

  return { count, latestMtime };
}

// ── Living Patterns ─────────────────────────────────────────────────────────

const DEFAULT_PATTERNS = [
  {
    id: 'fast-hook-twist',
    name: 'Fast Hook-Twist',
    aspect_ratio: '9:16',
    beats_count: 4,
    total_duration: 13.0,
    beats: [
      { role: 'Hook', duration: 2.5 },
      { role: 'Setup', duration: 4.0 },
      { role: 'Twist', duration: 4.0 },
      { role: 'Close', duration: 2.5 },
    ],
  },
  {
    id: 'visual-breather',
    name: 'Visual Breather',
    aspect_ratio: '9:16',
    beats_count: 4,
    total_duration: 16.0,
    beats: [
      { role: 'Open Visual', duration: 5.0 },
      { role: 'Short Beat', duration: 3.0 },
      { role: 'Main Visual', duration: 4.5 },
      { role: 'Outro', duration: 3.5 },
    ],
  },
  {
    id: '3-beat-breakdown',
    name: '3-Beat Breakdown',
    aspect_ratio: '9:16',
    beats_count: 5,
    total_duration: 17.0,
    beats: [
      { role: 'Hook', duration: 2.5 },
      { role: 'Point 1', duration: 4.0 },
      { role: 'Point 2', duration: 4.0 },
      { role: 'Point 3', duration: 4.0 },
      { role: 'Wrap', duration: 2.5 },
    ],
  },
];

function readPatterns() {
  try {
    if (fs.existsSync(PATTERNS_FILE)) {
      const data = JSON.parse(fs.readFileSync(PATTERNS_FILE, 'utf8'));
      if (Array.isArray(data)) {
        return data.map((p) => {
          const beats = Array.isArray(p.beats) ? p.beats : [];
          const totalDur = beats.reduce((sum, b) => sum + (parseFloat(b.duration) || 0), 0);
          return {
            id: p.id,
            name: p.name || 'Pola Ritme',
            aspect_ratio: p.aspect_ratio || '9:16',
            beats_count: beats.length,
            total_duration: parseFloat(totalDur.toFixed(1)),
            beats,
          };
        });
      }
    }
  } catch (_) {}

  try {
    fs.mkdirSync(path.dirname(PATTERNS_FILE), { recursive: true });
    fs.writeFileSync(PATTERNS_FILE, JSON.stringify(DEFAULT_PATTERNS, null, 2));
  } catch (_) {}
  return DEFAULT_PATTERNS;
}

function writePatterns(list) {
  try {
    fs.mkdirSync(path.dirname(PATTERNS_FILE), { recursive: true });
    fs.writeFileSync(PATTERNS_FILE, JSON.stringify(list, null, 2));
  } catch (_) {}
}

function createPattern(data) {
  const name = String(data.name || '').trim();
  if (!name) {
    throw new Error('Nama pola tidak boleh kosong');
  }
  const patterns = readPatterns();
  const id = `pat_${Date.now()}_${crypto.randomBytes(2).toString('hex')}`;
  const beats = Array.isArray(data.beats)
    ? data.beats.map((b, idx) => ({
        role: String(b.role || `Beat ${idx + 1}`).trim(),
        duration: Math.max(0.5, parseFloat(b.duration) || 3.0),
      }))
    : [];
  const totalDur = beats.reduce((sum, b) => sum + b.duration, 0);
  const newPat = {
    id,
    name,
    aspect_ratio: data.aspect_ratio === '16:9' ? '16:9' : '9:16',
    beats_count: beats.length,
    total_duration: parseFloat(totalDur.toFixed(1)),
    beats,
  };
  patterns.push(newPat);
  writePatterns(patterns);
  return newPat;
}

// ── Cross-Session Project & Global Memory ────────────────────────────────────

function getMemoryFilePath(project) {
  if (project) {
    const cleanP = path.basename(String(project).trim());
    return path.join(WORKSPACES_DIR, cleanP, 'memory.json');
  }
  return path.join(CACHE_DIR, 'user_preferences.json');
}

function readMemory(project) {
  const filePath = getMemoryFilePath(project);
  try {
    if (fs.existsSync(filePath)) {
      const data = JSON.parse(fs.readFileSync(filePath, 'utf8'));
      if (Array.isArray(data)) return data;
    }
  } catch (_) {}
  return [];
}

function writeMemory(project, list) {
  const filePath = getMemoryFilePath(project);
  try {
    fs.mkdirSync(path.dirname(filePath), { recursive: true });
    const tmp = filePath + '.tmp';
    fs.writeFileSync(tmp, JSON.stringify(list, null, 2), 'utf8');
    fs.renameSync(tmp, filePath);
  } catch (_) {}
}

function deletePattern(id) {
  const patterns = readPatterns();
  const filtered = patterns.filter((p) => p.id !== id);
  if (filtered.length === patterns.length) {
    throw new Error(`Pola "${id}" tidak ditemukan`);
  }
  writePatterns(filtered);
  return { deleted: id };
}

function saveWorkspaceAsPattern(wsName, body) {
  const cleanWs = path.basename(wsName);
  const proj = readWorkspaceProject(cleanWs);
  const scenes = Array.isArray(proj.scenes) ? proj.scenes : [];
  if (scenes.length === 0) {
    throw new Error('Project belum memiliki adegan untuk disimpan sebagai pola');
  }

  // Wajib STRIP: narration, prompt, visual_file (ambil murni beat_role & duration)
  const beats = scenes.map((s, idx) => ({
    role: String(s.beat_role || s.title || `Beat ${idx + 1}`).trim(),
    duration: Math.max(0.5, parseFloat(s.duration) || 3.0),
  }));

  const patName = String((body && body.name) ? body.name : `${proj.name || cleanWs} Pattern`).trim();
  return createPattern({
    name: patName,
    aspect_ratio: proj.aspect_ratio || '9:16',
    beats,
  });
}

function applyPatternToWorkspace(wsName, body) {
  const cleanWs = path.basename(wsName);
  const proj = readWorkspaceProject(cleanWs);
  let targetBeats = [];

  if (body && Array.isArray(body.beats) && body.beats.length > 0) {
    targetBeats = body.beats;
  } else if (body && body.pattern_id) {
    const patterns = readPatterns();
    const found = patterns.find((p) => p.id === body.pattern_id);
    if (!found) throw new Error(`Pola dengan ID "${body.pattern_id}" tidak ditemukan`);
    targetBeats = found.beats;
  } else {
    throw new Error('Pattern ID atau beats wajib disertakan');
  }

  if (!Array.isArray(proj.scenes)) {
    proj.scenes = [];
  }

  // Menerapkan susunan durasi & beat_role tanpa merusak naskah/aset yang sudah ada
  for (let i = 0; i < targetBeats.length; i++) {
    const beat = targetBeats[i];
    const dur = Math.max(0.5, parseFloat(beat.duration) || 3.0);
    const role = String(beat.role || `Beat ${i + 1}`).trim();

    if (proj.scenes[i]) {
      proj.scenes[i].beat_role = role;
      proj.scenes[i].duration = dur;
      if (!proj.scenes[i].title) {
        proj.scenes[i].title = role;
      }
    } else {
      proj.scenes.push({
        id: `sc_${Date.now()}_${i + 1}`,
        title: role,
        beat_role: role,
        duration: dur,
        narration: '',
        visual_file: null,
        transition: 'none',
      });
    }
  }

  writeWorkspaceProject(cleanWs, proj);
  return proj;
}

// ── Channel Hub & DNA Evolution ─────────────────────────────────────────────

const DEFAULT_VOICE_PROFILE = {
  voice: 'en-US-BrianMultilingualNeural',
  rate: '+0%',
  pitch: '+0Hz',
  master_preset: 'natural',
};

function normalizeVoiceProfile(vp, fallback) {
  const base = fallback || DEFAULT_VOICE_PROFILE;
  const src = (vp && typeof vp === 'object') ? vp : {};
  return {
    voice: String(src.voice || base.voice || DEFAULT_VOICE_PROFILE.voice).trim(),
    rate: String(src.rate || base.rate || DEFAULT_VOICE_PROFILE.rate).trim(),
    pitch: String(src.pitch || base.pitch || DEFAULT_VOICE_PROFILE.pitch).trim(),
    master_preset: String(src.master_preset || base.master_preset || DEFAULT_VOICE_PROFILE.master_preset).trim(),
  };
}

function readChannels() {
  try {
    if (fs.existsSync(CHANNELS_FILE)) {
      const data = JSON.parse(fs.readFileSync(CHANNELS_FILE, 'utf8'));
      if (Array.isArray(data)) {
        return data.map((c) => {
          if (!c.dna || typeof c.dna !== 'object') {
            c.dna = {
              learned_traits: [],
              reference_notes: c.style_notes || '',
              avg_scene_duration: 3.5,
              style_summary: c.tone || '',
              voice_profile: { ...DEFAULT_VOICE_PROFILE },
            };
          } else {
            if (!Array.isArray(c.dna.learned_traits)) c.dna.learned_traits = [];
            if (typeof c.dna.reference_notes !== 'string') c.dna.reference_notes = '';
            if (typeof c.dna.avg_scene_duration !== 'number') c.dna.avg_scene_duration = 3.5;
            if (typeof c.dna.style_summary !== 'string') c.dna.style_summary = '';
            c.dna.voice_profile = normalizeVoiceProfile(c.dna.voice_profile);
          }
          return c;
        });
      }
    }
  } catch (_) {}
  return [];
}

function writeChannels(list) {
  try {
    fs.mkdirSync(path.dirname(CHANNELS_FILE), { recursive: true });
    fs.writeFileSync(CHANNELS_FILE, JSON.stringify(list, null, 2));
  } catch (_) {}
}

function createChannel(data) {
  const name = String(data.name || '').trim();
  if (!name) {
    throw new Error('Nama channel tidak boleh kosong');
  }
  const channels = readChannels();
  const id = `chan_${Date.now()}_${crypto.randomBytes(2).toString('hex')}`;
  const newChan = {
    id,
    name,
    niche: String(data.niche || '').trim(),
    target_audience: String(data.target_audience || '').trim(),
    aspect_ratio: data.aspect_ratio === '16:9' ? '16:9' : '9:16',
    tone: String(data.tone || '').trim(),
    visual_rules: String(data.visual_rules || data.visualRules || data.style_notes || '').trim(),
    subtitle_style: String(data.subtitle_style || data.subtitleStyle || '').trim(),
    style_notes: String(data.style_notes || data.visual_rules || '').trim(),
    dna: {
      learned_traits: Array.isArray(data.dna && data.dna.learned_traits) ? data.dna.learned_traits : [],
      reference_notes: String((data.dna && data.dna.reference_notes) || data.reference_notes || data.style_notes || '').trim(),
      avg_scene_duration: typeof (data.dna && data.dna.avg_scene_duration) === 'number' ? data.dna.avg_scene_duration : 3.5,
      style_summary: String((data.dna && data.dna.style_summary) || data.tone || '').trim(),
      voice_profile: normalizeVoiceProfile(data.dna && data.dna.voice_profile),
    },
    created_at: Date.now(),
  };
  channels.push(newChan);
  writeChannels(channels);
  return newChan;
}

function updateChannel(id, data) {
  const channels = readChannels();
  const idx = channels.findIndex((c) => c.id === id);
  if (idx === -1) {
    throw new Error(`Channel "${id}" tidak ditemukan`);
  }
  const existing = channels[idx];
  const updated = {
    ...existing,
    name: data.name !== undefined ? String(data.name).trim() : existing.name,
    niche: data.niche !== undefined ? String(data.niche).trim() : existing.niche,
    target_audience: data.target_audience !== undefined ? String(data.target_audience).trim() : existing.target_audience,
    aspect_ratio: data.aspect_ratio === '16:9' ? '16:9' : (data.aspect_ratio === '9:16' ? '9:16' : existing.aspect_ratio),
    tone: data.tone !== undefined ? String(data.tone).trim() : existing.tone,
    visual_rules: data.visual_rules !== undefined ? String(data.visual_rules).trim() : (data.visualRules !== undefined ? String(data.visualRules).trim() : existing.visual_rules || existing.style_notes || ''),
    subtitle_style: data.subtitle_style !== undefined ? String(data.subtitle_style).trim() : (data.subtitleStyle !== undefined ? String(data.subtitleStyle).trim() : existing.subtitle_style || ''),
    style_notes: data.style_notes !== undefined ? String(data.style_notes).trim() : (data.visual_rules !== undefined ? String(data.visual_rules).trim() : existing.style_notes || ''),
    dna: {
      learned_traits: Array.isArray(data.dna && data.dna.learned_traits) ? data.dna.learned_traits : (existing.dna && existing.dna.learned_traits ? existing.dna.learned_traits : []),
      reference_notes: String((data.dna && data.dna.reference_notes) || (existing.dna && existing.dna.reference_notes) || '').trim(),
      avg_scene_duration: typeof (data.dna && data.dna.avg_scene_duration) === 'number' ? data.dna.avg_scene_duration : (existing.dna && typeof existing.dna.avg_scene_duration === 'number' ? existing.dna.avg_scene_duration : 3.5),
      style_summary: String((data.dna && data.dna.style_summary) || (existing.dna && existing.dna.style_summary) || '').trim(),
      voice_profile: normalizeVoiceProfile(data.dna && data.dna.voice_profile, existing.dna && existing.dna.voice_profile),
    },
    updated_at: Date.now(),
  };
  channels[idx] = updated;
  writeChannels(channels);
  return updated;
}

function deleteChannel(id) {
  const channels = readChannels();
  const filtered = channels.filter((c) => c.id !== id);
  if (filtered.length === channels.length) {
    throw new Error(`Channel "${id}" tidak ditemukan`);
  }
  writeChannels(filtered);
  return { deleted: id };
}

function localHeuristicDnaExtraction(referenceText) {
  const text = String(referenceText || '').trim();
  const lower = text.toLowerCase();

  let avgDur = 3.5;
  if (lower.includes('short') || lower.includes('tiktok') || lower.includes('reels') || lower.includes('cepat') || lower.includes('fast')) {
    avgDur = 2.8;
  } else if (lower.includes('panjang') || lower.includes('tutorial') || lower.includes('dokumenter') || lower.includes('deep dive') || lower.includes('explainer')) {
    avgDur = 4.8;
  }

  const traits = [];
  if (lower.includes('hook') || lower.includes('pancing')) {
    traits.push('Hook tajam dan visual punch dalam 3 detik awal');
  } else {
    traits.push('Pembuka langsung to-the-point tanpa intro panjang');
  }

  if (lower.includes('cepat') || lower.includes('dinamis') || lower.includes('ritme')) {
    traits.push('Pacing dinamis dengan pergantian visual setiap 2-3 detik');
  } else {
    traits.push('Pacing teratur menyesuaikan penekanan kata kunci naskah');
  }

  if (lower.includes('sub') || lower.includes('teks') || lower.includes('caption')) {
    traits.push('Tipografi tegas di area tengah bawah dengan penekanan kata');
  } else {
    traits.push('Visual bersih fokus pada kontras subjek utama');
  }

  const summary = text.length > 120 ? text.slice(0, 117) + '...' : (text || 'Gaya konten dinamis');

  return {
    style_summary: summary,
    reference_notes: text.slice(0, 1000),
    avg_scene_duration: avgDur,
    learned_traits: traits,
  };
}

async function extractChannelDna(channelId, refText) {
  const channels = readChannels();
  const chan = channels.find((c) => c.id === channelId);
  if (!chan) throw new Error(`Channel "${channelId}" tidak ditemukan`);

  const text = String(refText || '').trim();
  if (!text) throw new Error('Teks referensi tidak boleh kosong');

  let extracted = null;

  if (fs.existsSync(ANTIGRAVITY_BIN)) {
    try {
      const prompt = `Analisis teks referensi ini dan berikan ringkasan DNA gaya konten dalam format JSON murni:
{
  "style_summary": "1 kalimat ringkasan gaya",
  "reference_notes": "catatan referensi",
  "avg_scene_duration": 3.2,
  "learned_traits": ["trait visual", "trait tempo", "trait audio"]
}
HANYA kembalikan JSON tanpa markdown.
Teks referensi:
${text.slice(0, 2000)}`;

      const { stdout } = await new Promise((resolve, reject) => {
        let p = null;
        const timer = setTimeout(() => {
          if (p) try { p.kill('SIGTERM'); } catch (_) {}
          reject(new Error('Timeout'));
        }, 25000);

        try {
          p = spawn(ANTIGRAVITY_BIN, ['--dangerously-skip-permissions', '-p', prompt], {
            env: getAntigravityEnv(false),
            cwd: HOME_DIR,
          });
          let out = '';
          p.stdout.on('data', (d) => { out += d.toString('utf8'); });
          p.on('close', (code) => {
            clearTimeout(timer);
            if (code === 0) resolve({ stdout: out });
            else reject(new Error(`Antigravity exit code ${code}`));
          });
          p.on('error', (err) => {
            clearTimeout(timer);
            reject(err);
          });
        } catch (e) {
          clearTimeout(timer);
          reject(e);
        }
      });

      const cleanJson = stripAnsi(stdout).replace(/```json/g, '').replace(/```/g, '').trim();
      const match = cleanJson.match(/\{[\s\S]*\}/);
      if (match) {
        extracted = JSON.parse(match[0]);
      }
    } catch (_) {}
  }

  if (!extracted) {
    extracted = localHeuristicDnaExtraction(text);
  }

  if (!chan.dna) {
    chan.dna = { learned_traits: [], reference_notes: '', avg_scene_duration: 3.5, style_summary: '' };
  }
  chan.dna.reference_notes = extracted.reference_notes || text.slice(0, 1000);
  chan.dna.style_summary = extracted.style_summary || chan.dna.style_summary || '';
  chan.dna.avg_scene_duration = typeof extracted.avg_scene_duration === 'number' ? extracted.avg_scene_duration : 3.5;
  if (Array.isArray(extracted.learned_traits)) {
    for (const t of extracted.learned_traits) {
      if (t && !chan.dna.learned_traits.includes(t)) {
        chan.dna.learned_traits.push(t);
      }
    }
  }

  writeChannels(channels);
  return chan;
}

function promoteWorkspaceDna(wsName) {
  const cleanWs = path.basename(wsName);
  const proj = readWorkspaceProject(cleanWs);
  if (!proj) throw new Error(`Workspace "${cleanWs}" tidak ditemukan`);

  const channels = readChannels();
  let chan = proj.channel_id ? channels.find((c) => c.id === proj.channel_id) : null;
  if (!chan && channels.length > 0) {
    chan = channels[0];
    proj.channel_id = chan.id;
    writeWorkspaceProject(cleanWs, proj);
  }
  if (!chan) throw new Error('Belum ada channel untuk menampung DNA proyek ini');

  if (!chan.dna) {
    chan.dna = { learned_traits: [], reference_notes: '', avg_scene_duration: 3.5, style_summary: '' };
  }

  const scenes = Array.isArray(proj.scenes) ? proj.scenes : [];
  const count = scenes.length;
  const totalDur = scenes.reduce((sum, s) => sum + (parseFloat(s.duration) || 0), 0);
  const avgDur = count > 0 ? parseFloat((totalDur / count).toFixed(1)) : 3.5;
  const roles = scenes.map((s) => s.beat_role || 'Beat').join(' -> ');
  const trait = `Pola ${count} adegan (ritme rata-rata ${avgDur}s): ${roles.slice(0, 90)}`;

  if (!chan.dna.learned_traits.includes(trait)) {
    chan.dna.learned_traits.unshift(trait);
  }
  chan.dna.avg_scene_duration = avgDur;
  writeChannels(channels);

  return { channel: chan, dna: chan.dna, learned_trait: trait, avg_scene_duration: avgDur };
}

async function syncVoDuration(wsName) {
  const cleanWs = path.basename(wsName);
  const proj = readWorkspaceProject(cleanWs);
  if (!proj) throw new Error(`Workspace "${cleanWs}" tidak ditemukan`);

  const wsPath = path.join(WORKSPACES_DIR, cleanWs);
  let voPath = (proj.audio && proj.audio.vo_file) ? proj.audio.vo_file : null;
  if (voPath && !path.isAbsolute(voPath)) {
    voPath = path.join(wsPath, voPath);
  }

  if (!voPath || !fs.existsSync(voPath)) {
    const candidates = [
      path.join(wsPath, 'voiceover.m4a'),
      path.join(wsPath, 'voiceover.mp3'),
      path.join(wsPath, 'voiceover.wav'),
      path.join(wsPath, 'audio', 'voiceover.m4a'),
      path.join(wsPath, 'audio', 'voiceover.mp3'),
    ];
    for (const cand of candidates) {
      if (fs.existsSync(cand) && fs.statSync(cand).isFile()) {
        voPath = cand;
        proj.audio = proj.audio || {};
        proj.audio.vo_file = path.relative(wsPath, cand);
        break;
      }
    }
    if (!voPath || !fs.existsSync(voPath)) {
      const audioSub = path.join(wsPath, 'audio');
      if (fs.existsSync(audioSub)) {
        const audioFiles = fs.readdirSync(audioSub)
          .filter((f) => ['.mp3', '.m4a', '.wav', '.aac'].includes(path.extname(f).toLowerCase()))
          .sort((a, b) => fs.statSync(path.join(audioSub, b)).mtimeMs - fs.statSync(path.join(audioSub, a)).mtimeMs);
        if (audioFiles.length > 0) {
          voPath = path.join(audioSub, audioFiles[0]);
          proj.audio = proj.audio || {};
          proj.audio.vo_file = path.join('audio', audioFiles[0]);
        }
      }
    }
  }

  if (!voPath || !fs.existsSync(voPath)) {
    throw new Error('Belum ada file rekaman VO di audio project atau direktori workspace');
  }

  const ffprobeBin = fs.existsSync(path.join(PREFIX_DIR, 'bin', 'ffprobe')) ? path.join(PREFIX_DIR, 'bin', 'ffprobe') : 'ffprobe';
  let totalVoSec = 0;
  try {
    const { stdout } = await execFileAsync(ffprobeBin, [
      '-v', 'error',
      '-show_entries', 'format=duration',
      '-of', 'default=noprint_wrappers=1:nokey=1',
      voPath,
    ]);
    totalVoSec = Math.max(1.0, parseFloat(stdout.trim()) || 0);
  } catch (probeErr) {
    throw new Error(`Gagal membaca durasi audio VO: ${probeErr.message}`);
  }

  if (totalVoSec <= 0) {
    throw new Error('Durasi file VO tidak valid atau kosong');
  }

  const scenes = Array.isArray(proj.scenes) ? proj.scenes : [];
  if (scenes.length === 0) {
    return { status: 'ok', total_duration: totalVoSec, scenes: [] };
  }

  const wordCounts = scenes.map((sc) => {
    const text = String(sc.narration || sc.text || '').trim();
    if (!text) return 0;
    return text.split(/\s+/).filter(Boolean).length;
  });
  const totalWords = wordCounts.reduce((a, b) => a + b, 0);

  if (totalWords > 0) {
    let accumulated = 0;
    for (let i = 0; i < scenes.length; i++) {
      if (i === scenes.length - 1) {
        const remaining = Math.max(1.0, parseFloat((totalVoSec - accumulated).toFixed(1)));
        scenes[i].duration = remaining;
      } else {
        const ratio = wordCounts[i] > 0 ? (wordCounts[i] / totalWords) : (1 / (totalWords * 2));
        const dur = Math.max(1.0, parseFloat((ratio * totalVoSec).toFixed(1)));
        scenes[i].duration = dur;
        accumulated += dur;
      }
    }
  } else {
    const perScene = Math.max(1.0, parseFloat((totalVoSec / scenes.length).toFixed(1)));
    let accumulated = 0;
    for (let i = 0; i < scenes.length; i++) {
      if (i === scenes.length - 1) {
        scenes[i].duration = Math.max(1.0, parseFloat((totalVoSec - accumulated).toFixed(1)));
      } else {
        scenes[i].duration = perScene;
        accumulated += perScene;
      }
    }
  }

  writeWorkspaceProject(cleanWs, proj);
  return { status: 'ok', total_duration: totalVoSec, audio_duration: totalVoSec, scenes: proj.scenes };
}

function buildLocalPublishKitFallback(cleanWs, proj, scriptContent, chan) {
  const scenes = Array.isArray(proj.scenes) ? proj.scenes : [];
  const firstNarration = scenes.map((s) => String(s.narration || s.text || '').trim()).find(Boolean) || '';
  const baseTitle = (proj.title || proj.name || cleanWs || 'Video Project').trim();
  let title = baseTitle;
  if (firstNarration) {
    const firstSentence = firstNarration.split(/[.!?]/)[0].trim();
    if (firstSentence.length >= 12 && firstSentence.length <= 75) {
      title = firstSentence;
    } else if (firstSentence.length > 75) {
      title = firstSentence.slice(0, 72) + '...';
    }
  }
  const allNarration = scenes.map((s) => String(s.narration || s.text || '').trim()).filter(Boolean).join(' ');
  const bodyText = (scriptContent || allNarration || baseTitle).trim();
  const description = bodyText.length > 350 ? bodyText.slice(0, 347) + '...' : bodyText;

  const stopWords = new Set(['yang', 'dan', 'di', 'ke', 'dari', 'ini', 'itu', 'untuk', 'dengan', 'pada', 'adalah', 'atau', 'juga', 'the', 'and', 'for', 'with', 'this', 'that', 'from', 'into', 'your']);
  const words = (title + ' ' + bodyText + ' ' + ((chan && chan.name) || ''))
    .toLowerCase()
    .replace(/[^a-z0-9\s]/g, ' ')
    .split(/\s+/)
    .filter((w) => w.length >= 4 && !stopWords.has(w));
  const uniqueTags = [];
  for (const w of words) {
    const tag = '#' + w;
    if (!uniqueTags.includes(tag)) {
      uniqueTags.push(tag);
      if (uniqueTags.length >= 8) break;
    }
  }
  if (uniqueTags.length === 0) {
    uniqueTags.push('#shorts', '#reels', '#contentstudio');
  }
  return {
    title,
    description: description || `${title}`,
    tags: uniqueTags.join(' '),
  };
}

async function generatePublishKit(wsName) {
  const cleanWs = path.basename(wsName);
  const wsPath = path.join(WORKSPACES_DIR, cleanWs);
  const proj = readWorkspaceProject(cleanWs);
  if (!proj) throw new Error(`Workspace "${cleanWs}" tidak ditemukan`);

  const scriptPath = path.join(wsPath, 'scripts', 'main.txt');
  let scriptContent = '';
  if (fs.existsSync(scriptPath)) {
    try { scriptContent = fs.readFileSync(scriptPath, 'utf8').trim(); } catch (_) {}
  }

  const scenes = Array.isArray(proj.scenes) ? proj.scenes : [];
  const scenesNarration = scenes.map((s, idx) => `Scene ${idx + 1}: ${(s.narration || s.text || '').trim()}`).filter((l) => !l.endsWith(':')).join('\n');
  const combinedText = (scriptContent || scenesNarration || proj.title || cleanWs).slice(0, 2500);

  const channels = readChannels();
  const chan = proj.channel_id ? channels.find((c) => c.id === proj.channel_id) : null;
  const dnaSummary = chan && chan.dna ? (chan.dna.style_summary || '') : '';

  let kit = null;
  if (fs.existsSync(ANTIGRAVITY_BIN) && combinedText.trim()) {
    try {
      const prompt = `Buatkan metadata publikasi sosial media (Title yang menarik, Description singkat padat, dan Tags/Hashtags relevan) berdasarkan naskah proyek ini.
${dnaSummary ? 'Gaya Channel: ' + dnaSummary : ''}
Naskah/Proyek:
${combinedText}

Kembalikan HANYA JSON murni tanpa markdown:
{
  "title": "Judul video maksimal 70 karakter",
  "description": "Deskripsi 2-3 kalimat yang kuat",
  "tags": "#tag1 #tag2 #tag3 #tag4 #tag5"
}`;
      const { stdout } = await new Promise((resolve, reject) => {
        let p = null;
        const timer = setTimeout(() => {
          if (p) try { p.kill('SIGTERM'); } catch (_) {}
          reject(new Error('Timeout'));
        }, 25000);
        try {
          p = spawn(ANTIGRAVITY_BIN, ['--dangerously-skip-permissions', '-p', prompt], {
            env: getAntigravityEnv(false),
            cwd: HOME_DIR,
          });
          let out = '';
          p.stdout.on('data', (d) => { out += d.toString('utf8'); });
          p.on('close', (code) => {
            clearTimeout(timer);
            if (code === 0) resolve({ stdout: out });
            else reject(new Error(`Exit ${code}`));
          });
          p.on('error', (err) => {
            clearTimeout(timer);
            reject(err);
          });
        } catch (e) {
          clearTimeout(timer);
          reject(e);
        }
      });
      const cleanJson = stripAnsi(stdout).replace(/```json/g, '').replace(/```/g, '').trim();
      const match = cleanJson.match(/\{[\s\S]*\}/);
      if (match) {
        const parsed = JSON.parse(match[0]);
        if (parsed && (parsed.title || parsed.description)) {
          kit = {
            title: String(parsed.title || proj.title || cleanWs).trim(),
            description: String(parsed.description || '').trim(),
            tags: Array.isArray(parsed.tags) ? parsed.tags.join(' ') : String(parsed.tags || '').trim(),
          };
        }
      }
    } catch (_) {}
  }

  if (!kit) {
    kit = buildLocalPublishKitFallback(cleanWs, proj, scriptContent, chan);
  }

  kit.updated_at = Date.now();
  proj.publish_kit = kit;
  writeWorkspaceProject(cleanWs, proj);
  return kit;
}

// ── Workspace & Project Management ──────────────────────────────────────────

function readWorkspaceProject(wsName) {
  const cleanName = path.basename(String(wsName || ''));
  const wsPath = path.join(WORKSPACES_DIR, cleanName);
  if (!cleanName || !fs.existsSync(wsPath)) {
    throw new Error(`Workspace "${wsName}" tidak ditemukan`);
  }
  const projPath = path.join(wsPath, 'project.json');
  if (fs.existsSync(projPath)) {
    try {
      const parsed = JSON.parse(fs.readFileSync(projPath, 'utf8'));
      if (parsed && typeof parsed === 'object') {
        if (!parsed.version) parsed.version = 1;
        if (!parsed.name && parsed.title) parsed.name = parsed.title;
        if (!parsed.aspect_ratio) parsed.aspect_ratio = '9:16';
        if (!parsed.stage) parsed.stage = 'script';
        if (!Array.isArray(parsed.scenes)) parsed.scenes = [];
        if (!parsed.audio) parsed.audio = { vo_file: null, bgm_file: null, bgm_volume: 0.18 };
        return parsed;
      }
    } catch (_) {}
  }
  const defProj = {
    version: 1,
    name: cleanName,
    channel_id: null,
    aspect_ratio: '9:16',
    stage: 'script',
    scenes: [],
    audio: {
      vo_file: null,
      bgm_file: null,
      bgm_volume: 0.18,
    },
    output_file: null,
    updated_at: new Date().toISOString(),
  };
  try {
    fs.writeFileSync(projPath, JSON.stringify(defProj, null, 2));
  } catch (_) {}
  return defProj;
}

function writeWorkspaceProject(wsName, projectData) {
  const cleanName = path.basename(String(wsName || ''));
  const wsPath = path.join(WORKSPACES_DIR, cleanName);
  if (!cleanName || !fs.existsSync(wsPath)) {
    throw new Error(`Workspace "${wsName}" tidak ditemukan`);
  }
  const projPath = path.join(wsPath, 'project.json');
  let current = {};
  if (fs.existsSync(projPath)) {
    try { current = JSON.parse(fs.readFileSync(projPath, 'utf8')); } catch (_) {}
  }

  const merged = {
    version: 1,
    name: cleanName,
    channel_id: null,
    aspect_ratio: '9:16',
    stage: 'script',
    scenes: [],
    audio: { vo_file: null, bgm_file: null, bgm_volume: 0.18 },
    output_file: null,
    ...current,
    ...projectData,
    name: cleanName,
    updated_at: new Date().toISOString(),
  };
  fs.writeFileSync(projPath, JSON.stringify(merged, null, 2));
  return merged;
}

// ── Asset Library ───────────────────────────────────────────────────────────

function listLibraryAssets(filterCategory = null) {
  const result = [];
  const categories = filterCategory && LIBRARY_CATEGORIES.includes(filterCategory)
    ? [filterCategory]
    : LIBRARY_CATEGORIES;

  for (const cat of categories) {
    const dir = path.join(LIBRARY_DIR, cat);
    if (!fs.existsSync(dir)) continue;
    try {
      const files = fs.readdirSync(dir, { withFileTypes: true });
      for (const f of files) {
        if (!f.isFile()) continue;
        const full = path.join(dir, f.name);
        try {
          const st = fs.statSync(full);
          result.push({
            name: f.name,
            category: cat,
            size: st.size,
            mtime: st.mtimeMs,
            path: full,
            rel_path: `library/${cat}/${f.name}`,
          });
        } catch (_) {}
      }
    } catch (_) {}
  }
  result.sort((a, b) => b.mtime - a.mtime);
  return result;
}

function deleteLibraryAsset(category, fileName) {
  const safeCat = path.basename(String(category || ''));
  const safeName = path.basename(String(fileName || ''));
  if (!safeCat || !safeName || !LIBRARY_CATEGORIES.includes(safeCat)) {
    throw new Error('Kategori atau nama file library tidak valid');
  }
  const target = path.join(LIBRARY_DIR, safeCat, safeName);
  if (!fs.existsSync(target)) {
    throw new Error(`File "${safeName}" tidak ditemukan di library/${safeCat}`);
  }
  fs.unlinkSync(target);
  return { deleted: safeName, category: safeCat };
}

function copyLibraryAssetToWorkspace(category, fileName, wsName, targetDir = null) {
  const safeCat = path.basename(String(category || ''));
  const safeName = path.basename(String(fileName || ''));
  const cleanWs = path.basename(String(wsName || ''));

  if (!safeCat || !LIBRARY_CATEGORIES.includes(safeCat)) throw new Error('Kategori library tidak valid');
  if (!safeName) throw new Error('Nama file library tidak valid');
  if (!cleanWs) throw new Error('Workspace belum ditentukan');
  const wsPath = path.join(WORKSPACES_DIR, cleanWs);
  if (!fs.existsSync(wsPath)) throw new Error(`Workspace "${cleanWs}" tidak ditemukan`);

  const srcFile = path.join(LIBRARY_DIR, safeCat, safeName);
  if (!fs.existsSync(srcFile) || !fs.statSync(srcFile).isFile()) throw new Error(`File library "${safeName}" tidak ditemukan`);

  const sub = targetDir || (safeCat === 'audio' ? 'audio' : 'assets');
  const destDir = path.join(wsPath, sub);
  fs.mkdirSync(destDir, { recursive: true });

  let finalName = safeName;
  let destFile = path.join(destDir, finalName);
  if (fs.existsSync(destFile)) {
    const ext = path.extname(safeName);
    const base = path.basename(safeName, ext);
    let counter = 1;
    while (fs.existsSync(path.join(destDir, `${base}_${counter}${ext}`))) {
      counter++;
    }
    finalName = `${base}_${counter}${ext}`;
    destFile = path.join(destDir, finalName);
  }

  fs.copyFileSync(srcFile, destFile);
  return {
    copied: finalName,
    filename: finalName,
    name: finalName,
    original_name: safeName,
    source: srcFile,
    target: destFile,
    workspace: cleanWs,
    rel_path: `${sub}/${finalName}`,
  };
}

function listWorkspaces() {
  fs.mkdirSync(WORKSPACES_DIR, { recursive: true });
  const entries = fs.readdirSync(WORKSPACES_DIR, { withFileTypes: true });
  const list = [];

  for (const ent of entries) {
    if (!ent.isDirectory()) continue;
    const wsName = ent.name;
    const wsPath = path.join(WORKSPACES_DIR, wsName);
    const { count, latestMtime } = countFilesRecursive(wsPath);

    let dirMtime = 0;
    try {
      dirMtime = fs.statSync(wsPath).mtimeMs;
    } catch (_) {}

    let project = null;
    try {
      const projPath = path.join(wsPath, 'project.json');
      if (fs.existsSync(projPath)) {
        project = JSON.parse(fs.readFileSync(projPath, 'utf8'));
      }
    } catch (_) {}

    list.push({
      name: wsName,
      path: wsPath,
      files_count: count,
      updated_at: Math.max(dirMtime, latestMtime),
      project: project || {
        version: 1,
        name: wsName,
        channel_id: null,
        aspect_ratio: '9:16',
        stage: 'script',
        scenes: [],
        audio: { vo_file: null, bgm_file: null, bgm_volume: 0.18 },
        output_file: null,
        updated_at: new Date().toISOString(),
      },
    });
  }

  list.sort((a, b) => b.updated_at - a.updated_at);
  return list;
}

function createWorkspace(rawName, channelId = null) {
  const cleanName = String(rawName || '')
    .trim()
    .replace(/[^a-zA-Z0-9_-]/g, '_');

  if (!cleanName) {
    throw new Error('Nama workspace tidak valid');
  }

  const wsPath = path.join(WORKSPACES_DIR, cleanName);
  const subdirs = ['scripts', 'assets', 'audio', 'output'];

  fs.mkdirSync(wsPath, { recursive: true });
  for (const sub of subdirs) {
    fs.mkdirSync(path.join(wsPath, sub), { recursive: true });
  }

  let aspectRatio = '9:16';
  let matchedChannelId = null;
  if (channelId) {
    const channels = readChannels();
    const chan = channels.find((c) => c.id === channelId);
    if (chan) {
      matchedChannelId = chan.id;
      aspectRatio = chan.aspect_ratio || '9:16';
    }
  }

  const proj = {
    version: 1,
    name: cleanName,
    channel_id: matchedChannelId,
    aspect_ratio: aspectRatio,
    stage: 'script',
    scenes: [],
    audio: {
      vo_file: null,
      bgm_file: null,
      bgm_volume: 0.18,
    },
    output_file: null,
    updated_at: new Date().toISOString(),
  };
  try {
    fs.writeFileSync(path.join(wsPath, 'project.json'), JSON.stringify(proj, null, 2));
  } catch (_) {}

  return {
    name: cleanName,
    path: wsPath,
    subdirs,
    project: proj,
  };
}

function deleteWorkspace(rawName) {
  const cleanName = path.basename(String(rawName || '')).trim();
  if (!cleanName || cleanName === '.' || cleanName === '..') {
    throw new Error('Nama workspace tidak valid');
  }
  const wsPath = path.resolve(WORKSPACES_DIR, cleanName);
  const baseWsDir = path.resolve(WORKSPACES_DIR);
  if (wsPath !== baseWsDir && !wsPath.startsWith(baseWsDir + path.sep)) {
    throw new Error('Akses direktori di luar workspaces dilarang');
  }
  if (!fs.existsSync(wsPath) || !fs.statSync(wsPath).isDirectory()) {
    throw new Error(`Workspace "${cleanName}" tidak ditemukan`);
  }
  fs.rmSync(wsPath, { recursive: true, force: true });
  const st = readState();
  if (st.active_workspace === cleanName) {
    st.active_workspace = '';
    writeState(st);
  }
  return { deleted: cleanName };
}

function scanWorkspaceFiles(wsName) {
  const cleanName = path.basename(String(wsName || ''));
  const wsPath = path.join(WORKSPACES_DIR, cleanName);

  if (!cleanName || !fs.existsSync(wsPath) || !fs.statSync(wsPath).isDirectory()) {
    return null;
  }

  const result = [];

  function walk(currentDir) {
    let entries = [];
    try {
      entries = fs.readdirSync(currentDir, { withFileTypes: true });
    } catch (_) {
      return;
    }

    for (const ent of entries) {
      if (ent.name.startsWith('.')) continue;
      const full = path.join(currentDir, ent.name);
      const rel = path.relative(wsPath, full);

      if (ent.isDirectory()) {
        walk(full);
      } else if (ent.isFile()) {
        let size = 0;
        let mtime = 0;
        try {
          const st = fs.statSync(full);
          size = st.size;
          mtime = st.mtimeMs;
        } catch (_) {}

        let category = 'other';
        const lowerRel = rel.toLowerCase();
        if (lowerRel.startsWith('scripts/') || lowerRel.endsWith('.py') || lowerRel.endsWith('.sh') || lowerRel.endsWith('.json')) {
          category = 'scripts';
        } else if (lowerRel.startsWith('audio/') || lowerRel.endsWith('.m4a') || lowerRel.endsWith('.mp3') || lowerRel.endsWith('.wav') || lowerRel.endsWith('.aac')) {
          category = 'audio';
        } else if (lowerRel.startsWith('output/')) {
          category = 'output';
        } else if (lowerRel.startsWith('assets/') || lowerRel.endsWith('.mp4') || lowerRel.endsWith('.jpg') || lowerRel.endsWith('.jpeg') || lowerRel.endsWith('.png') || lowerRel.endsWith('.webp')) {
          category = 'assets';
        }

        result.push({
          name: ent.name,
          rel_path: rel,
          size,
          category,
          updated_at: mtime,
        });
      }
    }
  }

  walk(wsPath);
  result.sort((a, b) => b.updated_at - a.updated_at);
  return result;
}


// ── Media Indexer & Streamer (V3.5) ─────────────────────────────────────────
const MEDIA_EXT = new Set(['.mp4','.mov','.webm','.jpg','.jpeg','.png','.webp','.mp3','.wav','.m4a']);
const DOC_EXT = new Set(['.txt','.json','.srt','.ass','.md']);

function mediaTypeForExt(ext) {
  ext = ext.toLowerCase();
  if (['.mp4','.mov','.webm'].includes(ext)) return 'video';
  if (['.jpg','.jpeg','.png','.webp'].includes(ext)) return 'image';
  if (['.mp3','.wav','.m4a'].includes(ext)) return 'audio';
  if (DOC_EXT.has(ext)) return 'doc';
  return null;
}

function mediaCategoryForRel(rel) {
  const lower = rel.toLowerCase();
  if (lower.includes('/renders/') || lower.startsWith('renders/')) return 'render';
  if (lower.includes('/scenes/') || lower.startsWith('scenes/')) return 'scene';
  if (lower.includes('/audio/') || lower.startsWith('audio/')) return 'audio';
  if (lower.includes('/assets/') || lower.startsWith('assets/')) return 'asset';
  if (DOC_EXT.has(path.extname(lower))) return 'doc';
  return 'asset';
}

// Prioritas saat ada salinan identik (nama + ukuran sama) di subfolder berbeda.
function mediaCategoryPriority(category) {
  if (category === 'render') return 0;
  if (category === 'scene') return 1;
  if (category === 'asset') return 2;
  if (category === 'audio') return 3;
  return 4;
}

const IGNORED_MEDIA_DIRS = new Set(['tmp', '__pycache__', 'qa_frames', 'thumbs']);
const THUMB_DIR = path.join(CONTENT_STUDIO_DIR, '.cache', 'thumbs');
const thumbInflight = new Map();
const MEDIA_DELETE_ROOTS = ['workspaces', 'library', 'assets'];

function scanMediaFiles(projectFilter) {
  const items = [];
  const cleanProject = projectFilter ? path.basename(String(projectFilter).trim()) : '';
  const roots = [];

  // Global library/media
  roots.push({ base: LIBRARY_DIR, project: '', rootLabel: 'library' });
  // Global assets
  roots.push({ base: path.join(CONTENT_STUDIO_DIR, 'assets'), project: '', rootLabel: 'assets' });

  // Workspaces
  if (fs.existsSync(WORKSPACES_DIR)) {
    const wsEntries = fs.readdirSync(WORKSPACES_DIR, { withFileTypes: true });
    for (const ent of wsEntries) {
      if (!ent.isDirectory()) continue;
      const wsName = ent.name;
      if (cleanProject && wsName !== cleanProject) continue;
      const wsPath = path.join(WORKSPACES_DIR, wsName);
      roots.push({ base: wsPath, project: wsName, rootLabel: 'workspace' });
    }
  }

  for (const root of roots) {
    if (!fs.existsSync(root.base) || !fs.statSync(root.base).isDirectory()) continue;
    walkMedia(root.base, root.base, root.project, items);
  }

  // Deduplikasi: satu item per path kanonik, lalu buang salinan identik
  // (nama + ukuran sama persis) dalam scope proyek yang sama, dengan
  // prioritas renders/ > scenes/ > assets/.
  const seenPaths = new Set();
  const bySignature = new Map();
  for (const item of items) {
    if (seenPaths.has(item.relativePath)) continue;
    seenPaths.add(item.relativePath);
    const signature = `${item.project}|${item.name}|${item.sizeBytes}`;
    const prev = bySignature.get(signature);
    if (!prev) {
      bySignature.set(signature, item);
      continue;
    }
    const prevRank = mediaCategoryPriority(prev.category);
    const nextRank = mediaCategoryPriority(item.category);
    if (nextRank < prevRank || (nextRank === prevRank && item.updatedAt > prev.updatedAt)) {
      bySignature.set(signature, item);
    }
  }

  // Sort newest first
  const deduped = Array.from(bySignature.values());
  deduped.sort((a, b) => b.updatedAt - a.updatedAt);
  return deduped;
}

function walkMedia(currentDir, baseDir, project, items) {
  let entries = [];
  try { entries = fs.readdirSync(currentDir, { withFileTypes: true }); } catch (_) { return; }
  for (const ent of entries) {
    if (ent.name.startsWith('.')) continue;
    const full = path.join(currentDir, ent.name);
    if (ent.isDirectory()) {
      if (IGNORED_MEDIA_DIRS.has(ent.name.toLowerCase())) continue;
      walkMedia(full, baseDir, project, items);
    } else if (ent.isFile()) {
      const ext = path.extname(ent.name).toLowerCase();
      const type = mediaTypeForExt(ext);
      if (!type) continue;
      let stat = null;
      try { stat = fs.statSync(full); } catch (_) { continue; }
      const rel = path.relative(baseDir, full).replace(/\\/g, '/');
      // Build a project-scoped relative path for stream: root-relative under ContentStudio? We'll store absolute-ish relative.
      // Stream path should be relative to CONTENT_STUDIO_DIR when possible, else relative to HOME? We'll store path relative to CONTENT_STUDIO_DIR if inside; otherwise relative to HOME_DIR.
      let streamRel = full;
      if (full.startsWith(CONTENT_STUDIO_DIR + path.sep)) {
        streamRel = path.relative(CONTENT_STUDIO_DIR, full).replace(/\\/g, '/');
      } else if (full.startsWith(HOME_DIR + path.sep)) {
        streamRel = path.relative(HOME_DIR, full).replace(/\\/g, '/');
      } else {
        streamRel = full.replace(/\\/g, '/');
      }
      const id = crypto.createHash('md5').update(full).digest('hex');
      const streamUrl = '/api/media/stream?path=' + encodeURIComponent(streamRel);
      items.push({
        id,
        name: ent.name,
        type,
        category: mediaCategoryForRel(rel),
        project: project || '',
        relativePath: streamRel,
        sizeBytes: stat.size,
        updatedAt: stat.mtimeMs,
        streamUrl,
        thumbUrl: type === 'video'
          ? '/api/media/thumb?path=' + encodeURIComponent(streamRel)
          : (type === 'image' ? streamUrl : ''),
      });
    }
  }
}

function resolveSafeMediaPath(relPath) {
  if (!relPath) return null;
  let decoded;
  try { decoded = decodeURIComponent(relPath); } catch (_) { decoded = relPath; }
  // Normalize separators
  decoded = decoded.replace(/\\/g, '/');
  // Remove leading slashes
  decoded = decoded.replace(/^\/+/, '');
  // Prevent traversal
  const parts = decoded.split('/');
  if (parts.some(p => p === '..' || p === '' && false)) {
    // allow single empty? no
  }
  if (decoded.includes('..')) return null;
  // Candidate bases
  const candidates = [CONTENT_STUDIO_DIR, HOME_DIR];
  for (const base of candidates) {
    const full = path.resolve(base, decoded);
    const baseResolved = path.resolve(base);
    if (full === baseResolved) continue;
    if (!full.startsWith(baseResolved + path.sep)) continue;
    if (!fs.existsSync(full) || !fs.statSync(full).isFile()) continue;
    return full;
  }
  return null;
}

function handleMediaIndex(req, res, urlObj) {
  const project = urlObj.searchParams.get('project') || '';
  const items = scanMediaFiles(project);
  return sendJson(res, 200, { items });
}

function handleMediaStream(req, res, urlObj) {
  const p = urlObj.searchParams.get('path');
  const full = resolveSafeMediaPath(p);
  if (!full) {
    res.statusCode = 403;
    res.end('Forbidden');
    return;
  }
  const ext = path.extname(full).toLowerCase();
  const mimeMap = {
    '.mp4': 'video/mp4', '.mov': 'video/quicktime', '.webm': 'video/webm',
    '.jpg': 'image/jpeg', '.jpeg': 'image/jpeg', '.png': 'image/png', '.webp': 'image/webp',
    '.mp3': 'audio/mpeg', '.wav': 'audio/wav', '.m4a': 'audio/mp4',
    '.txt': 'text/plain; charset=utf-8', '.json': 'application/json', '.srt': 'text/plain; charset=utf-8',
    '.ass': 'text/plain; charset=utf-8', '.md': 'text/markdown; charset=utf-8',
  };
  const contentType = mimeMap[ext] || 'application/octet-stream';
  const stat = fs.statSync(full);
  const total = stat.size;
  const range = req.headers.range;
  if (range) {
    const m = range.match(/bytes=(\d+)-(\d*)/);
    if (m) {
      const start = parseInt(m[1], 10);
      const end = m[2] ? parseInt(m[2], 10) : total - 1;
      if (start >= total || end >= total || start > end) {
        res.statusCode = 416;
        res.setHeader('Content-Range', `bytes */${total}`);
        res.end();
        return;
      }
      const chunkSize = end - start + 1;
      res.statusCode = 206;
      res.setHeader('Content-Type', contentType);
      res.setHeader('Accept-Ranges', 'bytes');
      res.setHeader('Content-Range', `bytes ${start}-${end}/${total}`);
      res.setHeader('Content-Length', chunkSize);
      const stream = fs.createReadStream(full, { start, end });
      stream.pipe(res);
      return;
    }
  }
  res.statusCode = 200;
  res.setHeader('Content-Type', contentType);
  res.setHeader('Accept-Ranges', 'bytes');
  res.setHeader('Content-Length', total);
  const stream = fs.createReadStream(full);
  stream.pipe(res);
}

function resolveFfmpegBin() {
  const candidates = [
    path.join(PREFIX_DIR, 'bin', 'ffmpeg'),
    '/data/user/0/com.agy/files/usr/bin/ffmpeg',
  ];
  for (const c of candidates) {
    if (fs.existsSync(c)) return c;
  }
  return 'ffmpeg';
}

function thumbCachePathFor(fullPath, mtimeMs) {
  const hash = crypto
    .createHash('md5')
    .update(`${fullPath}:${Math.round(mtimeMs || 0)}`)
    .digest('hex');
  return path.join(THUMB_DIR, `${hash}.jpg`);
}

function sendJpegFile(res, filePath) {
  try {
    const buf = fs.readFileSync(filePath);
    res.writeHead(200, {
      'Content-Type': 'image/jpeg',
      'Content-Length': buf.length,
      'Cache-Control': 'public, max-age=86400',
    });
    res.end(buf);
  } catch (_) {
    res.statusCode = 404;
    res.end('Not found');
  }
}

// Ambil satu frame video lewat ffmpeg. JSON keyframes pada AV1/fade-in sering
// menghasilkan kotak hitam, jadi detik ke-1 dipakai dulu lalu fallback ke 0.
function extractVideoThumb(fullPath, outPath) {
  const bin = resolveFfmpegBin();
  const seekSteps = ['00:00:01', '00:00:00'];

  return new Promise((resolve) => {
    function attempt(idx) {
      if (idx >= seekSteps.length) return resolve(false);
      const args = [
        '-hide_banner', '-loglevel', 'error', '-y',
        '-ss', seekSteps[idx],
        '-i', fullPath,
        '-frames:v', '1',
        '-vf', 'scale=360:-1',
        '-q:v', '5',
        outPath,
      ];
      execFile(bin, args, { timeout: 20000 }, (err) => {
        let ok = false;
        try {
          ok = !err && fs.existsSync(outPath) && fs.statSync(outPath).size > 0;
        } catch (_) {
          ok = false;
        }
        if (ok) return resolve(true);
        try {
          if (fs.existsSync(outPath)) fs.unlinkSync(outPath);
        } catch (_) {}
        attempt(idx + 1);
      });
    }
    attempt(0);
  });
}

async function handleMediaThumb(req, res, urlObj) {
  const rel = urlObj.searchParams.get('path');
  const full = resolveSafeMediaPath(rel);
  if (!full) {
    res.statusCode = 403;
    res.end('Forbidden');
    return;
  }

  const type = mediaTypeForExt(path.extname(full).toLowerCase());
  if (type === 'image') {
    return handleMediaStream(req, res, urlObj);
  }
  if (type !== 'video') {
    res.statusCode = 415;
    res.end('Unsupported media type');
    return;
  }

  let stat = null;
  try {
    stat = fs.statSync(full);
  } catch (_) {
    res.statusCode = 404;
    res.end('Not found');
    return;
  }

  const cachePath = thumbCachePathFor(full, stat.mtimeMs);
  try {
    if (fs.existsSync(cachePath) && fs.statSync(cachePath).size > 0) {
      return sendJpegFile(res, cachePath);
    }
  } catch (_) {}

  try {
    fs.mkdirSync(THUMB_DIR, { recursive: true });
  } catch (_) {}

  let pending = thumbInflight.get(cachePath);
  if (!pending) {
    pending = extractVideoThumb(full, cachePath).finally(() => thumbInflight.delete(cachePath));
    thumbInflight.set(cachePath, pending);
  }

  const ok = await pending;
  if (!ok || !fs.existsSync(cachePath)) {
    res.statusCode = 500;
    res.end('Gagal membuat thumbnail video');
    return;
  }
  return sendJpegFile(res, cachePath);
}

function resolveDeletableMediaPath(relPath) {
  if (!relPath) return null;
  let decoded;
  try {
    decoded = decodeURIComponent(String(relPath));
  } catch (_) {
    decoded = String(relPath);
  }
  decoded = decoded.replace(/\\/g, '/').replace(/^\/+/, '');
  if (!decoded || decoded.includes('..') || decoded.includes('\0')) return null;

  const baseResolved = path.resolve(CONTENT_STUDIO_DIR);
  const full = path.resolve(baseResolved, decoded);
  if (full === baseResolved || !full.startsWith(baseResolved + path.sep)) return null;

  const topDir = decoded.split('/')[0];
  if (!MEDIA_DELETE_ROOTS.includes(topDir)) return null;

  try {
    if (!fs.existsSync(full) || !fs.statSync(full).isFile()) return null;
  } catch (_) {
    return null;
  }
  return { full, rel: path.relative(baseResolved, full).replace(/\\/g, '/') };
}

async function handleMediaDelete(req, res) {
  let body;
  try {
    body = await readJsonBody(req);
  } catch (_) {
    return sendJson(res, 400, { ok: false, error: 'JSON tidak valid', deleted: [], failed: [] });
  }

  const paths = Array.isArray(body.paths) ? body.paths : [];
  if (paths.length === 0) {
    return sendJson(res, 400, { ok: false, error: 'Daftar paths kosong', deleted: [], failed: [] });
  }

  const deleted = [];
  const failed = [];

  for (const rawPath of paths) {
    const target = resolveDeletableMediaPath(rawPath);
    if (!target) {
      failed.push({ path: String(rawPath), error: 'Path tidak diizinkan' });
      continue;
    }
    try {
      try {
        const st = fs.statSync(target.full);
        const cache = thumbCachePathFor(target.full, st.mtimeMs);
        if (fs.existsSync(cache)) fs.unlinkSync(cache);
      } catch (_) {}
      fs.unlinkSync(target.full);
      deleted.push(target.rel);
    } catch (e) {
      failed.push({ path: String(rawPath), error: e.message });
    }
  }

  return sendJson(res, 200, { ok: failed.length === 0, deleted, failed });
}

// ── Auth Handlers ───────────────────────────────────────────────────────────

function handleAuthStart(res) {
  if (activeAuthProc) {
    try { activeAuthProc.kill('SIGTERM'); } catch (_) {}
    activeAuthProc = null;
  }

  lastAuthError = null;

  if (!fs.existsSync(ANTIGRAVITY_BIN)) {
    lastAuthError = `Binary Antigravity tidak ditemukan di ${ANTIGRAVITY_BIN}`;
    return sendJson(res, 500, { status: 'error', error: lastAuthError });
  }

  const ptyHelper = resolvePtyBridge();
  let proc;
  const authEnv = getAntigravityEnv(true);

  if (ptyHelper && fs.existsSync(ptyHelper)) {
    const pythonBin = resolvePythonBin();
    proc = spawn(pythonBin, [ptyHelper, ANTIGRAVITY_BIN, '-p', 'ping'], {
      env: authEnv,
      cwd: HOME_DIR,
      stdio: ['pipe', 'pipe', 'pipe'],
    });
  } else {
    proc = spawn(ANTIGRAVITY_BIN, ['-p', 'ping'], {
      env: authEnv,
      cwd: HOME_DIR,
      stdio: ['pipe', 'pipe', 'pipe'],
    });
  }

  activeAuthProc = proc;

  let responded = false;
  let combinedOutput = '';

  const urlRegex = /(https:\/\/accounts\.google\.com\/o\/oauth2\/auth[^\s'"]+)/;

  function checkForAuthUrl(chunk) {
    if (responded) return;
    combinedOutput += chunk.toString('utf8');
    const match = combinedOutput.match(urlRegex);
    if (match) {
      responded = true;
      clearTimeout(authTimeout);
      const authUrl = match[1].trim();
      sendJson(res, 200, { status: 'ok', auth_url: authUrl });
    }
  }

  proc.stdout.on('data', checkForAuthUrl);
  proc.stderr.on('data', checkForAuthUrl);

  const authTimeout = setTimeout(() => {
    if (!responded) {
      responded = true;
      if (activeAuthProc === proc) {
        try { proc.kill('SIGTERM'); } catch (_) {}
        activeAuthProc = null;
      }
      lastAuthError = 'Timeout 90 detik: URL login OAuth tidak ditemukan dari Antigravity CLI.';
      sendJson(res, 500, { status: 'error', error: lastAuthError });
    }
  }, 90000);

  proc.on('close', (code) => {
    clearTimeout(authTimeout);
    if (activeAuthProc === proc) {
      activeAuthProc = null;
    }

    if (code === 0) {
      try {
        fs.writeFileSync(AUTH_MARKER_FILE, String(Date.now()));
      } catch (_) {}
      lastAuthError = null;

      if (!responded) {
        responded = true;
        sendJson(res, 200, { status: 'already_authenticated', authenticated: true, auth_url: '' });
      }
    } else {
      const cleanErr = cleanStderr(combinedOutput) || `Antigravity CLI keluar dengan kode ${code}`;
      lastAuthError = cleanErr;

      if (!responded) {
        responded = true;
        sendJson(res, 400, { status: 'error', error: cleanErr });
      }
    }
  });

  proc.on('error', (err) => {
    clearTimeout(authTimeout);
    if (activeAuthProc === proc) {
      activeAuthProc = null;
    }
    lastAuthError = err.message;
    if (!responded) {
      responded = true;
      sendJson(res, 500, { status: 'error', error: `Gagal menjalankan Antigravity PTY: ${err.message}` });
    }
  });
}

async function handleAuthCode(req, res) {
  let body;
  try {
    body = await readJsonBody(req);
  } catch (e) {
    return sendJson(res, 400, { status: 'error', error: 'JSON tidak valid' });
  }

  const code = String(body.code || '').trim();
  if (!code) {
    return sendJson(res, 400, { status: 'error', error: 'Kode autentikasi tidak boleh kosong' });
  }

  if (
    !activeAuthProc ||
    !activeAuthProc.stdin ||
    activeAuthProc.stdin.destroyed ||
    !activeAuthProc.stdin.writable
  ) {
    return sendJson(res, 400, {
      status: 'error',
      error: 'Tidak ada proses login yang sedang aktif. Silakan tekan tombol Login Akun Google terlebih dahulu.',
    });
  }

  const proc = activeAuthProc;
  let procOut = '';
  let procErr = '';

  const onDataOut = (c) => { procOut += c.toString('utf8'); };
  const onDataErr = (c) => { procErr += c.toString('utf8'); };
  proc.stdout.on('data', onDataOut);
  proc.stderr.on('data', onDataErr);

  try {
    proc.stdin.write(code + '\n');
  } catch (err) {
    return sendJson(res, 500, {
      status: 'error',
      error: `Gagal menulis kode ke stdin Antigravity: ${err.message}`,
    });
  }

  let finished = false;
  const timeoutTimer = setTimeout(() => {
    if (!finished) {
      finished = true;
      if (activeAuthProc === proc) {
        try { proc.kill('SIGTERM'); } catch (_) {}
        activeAuthProc = null;
      }
      lastAuthError = 'Konfirmasi kode autentikasi timed out (90 detik).';
      sendJson(res, 400, { status: 'error', error: lastAuthError });
    }
  }, 90000);

  const cleanupListeners = () => {
    clearTimeout(timeoutTimer);
    try {
      proc.stdout.removeListener('data', onDataOut);
      proc.stderr.removeListener('data', onDataErr);
    } catch (_) {}
  };

  proc.once('close', (exitCode) => {
    if (finished) return;
    finished = true;
    cleanupListeners();

    if (exitCode === 0) {
      try {
        fs.writeFileSync(AUTH_MARKER_FILE, String(Date.now()));
      } catch (_) {}
      lastAuthError = null;
      return sendJson(res, 200, { status: 'ok', authenticated: true });
    } else {
      const cleanErr = cleanStderr(procErr) || stripAnsi(procOut).trim() || `Autentikasi gagal dengan exit code ${exitCode}`;
      lastAuthError = cleanErr;
      return sendJson(res, 400, { status: 'error', error: cleanErr });
    }
  });

  proc.once('error', (err) => {
    if (finished) return;
    finished = true;
    cleanupListeners();
    lastAuthError = err.message;
    return sendJson(res, 400, { status: 'error', error: err.message });
  });
}

// ── Audio Studio (TTS & Mastering) ─────────────────────────────────────────

function ensureEdgeTts() {
  return new Promise((resolve) => {
    const pythonBin = resolvePythonBin();
    const checkProc = spawn(pythonBin, ['-c', 'import edge_tts'], {
      env: getAntigravityEnv(false),
    });
    checkProc.on('close', (code) => {
      if (code === 0) return resolve(true);
      console.log('[studio-bridge] edge_tts tidak ditemukan, mencoba auto-install via pip...');
      const pipProc = spawn(pythonBin, ['-m', 'pip', 'install', '--no-cache-dir', '--break-system-packages', 'edge-tts'], {
        env: getAntigravityEnv(false),
      });
      pipProc.on('close', (pipCode) => {
        if (pipCode === 0) return resolve(true);
        const pipProc2 = spawn(pythonBin, ['-m', 'pip', 'install', '--no-cache-dir', 'edge-tts'], {
          env: getAntigravityEnv(false),
        });
        pipProc2.on('close', (pipCode2) => resolve(pipCode2 === 0));
        pipProc2.on('error', () => resolve(false));
      });
      pipProc.on('error', () => resolve(false));
    });
    checkProc.on('error', () => resolve(false));
  });
}

async function handleTts(req, res) {
  let body;
  try {
    body = await readJsonBody(req);
  } catch (e) {
    return sendJson(res, 400, { status: 'error', error: 'JSON tidak valid' });
  }

  const workspace = path.basename(String(body.workspace || '').trim());
  const text = String(body.text || '').trim();

  if (!workspace) {
    return sendJson(res, 400, { status: 'error', error: 'Workspace belum dipilih' });
  }
  if (!text) {
    return sendJson(res, 400, { status: 'error', error: 'Teks naskah kosong' });
  }

  const wsPath = path.join(WORKSPACES_DIR, workspace);
  if (!fs.existsSync(wsPath)) {
    return sendJson(res, 404, { status: 'error', error: `Workspace "${workspace}" tidak ditemukan` });
  }

  const audioDir = path.join(wsPath, 'audio');
  fs.mkdirSync(audioDir, { recursive: true });

  // Khusus Multilingual Neural - Dilarang keras pakai Ardi atau Gadis
  const allowedVoices = {
    'brian': 'en-US-BrianMultilingualNeural',
    'en-us-brianmultilingualneural': 'en-US-BrianMultilingualNeural',
    'andrew': 'en-US-AndrewMultilingualNeural',
    'en-us-andrewmultilingualneural': 'en-US-AndrewMultilingualNeural',
    'remy': 'fr-FR-RemyMultilingualNeural',
    'fr-fr-remymultilingualneural': 'fr-FR-RemyMultilingualNeural',
    'emma': 'en-US-EmmaMultilingualNeural',
    'en-us-emmamultilingualneural': 'en-US-EmmaMultilingualNeural',
    'ava': 'en-US-AvaMultilingualNeural',
    'en-us-avamultilingualneural': 'en-US-AvaMultilingualNeural',
  };

  const voiceKey = String(body.voice || '').trim().toLowerCase();
  const voice = allowedVoices[voiceKey] || 'en-US-BrianMultilingualNeural';

  const rate = String(body.rate || '+0%').trim();
  const pitch = String(body.pitch || '+0Hz').trim();

  await ensureEdgeTts();

  const tmpDir = path.join(CONTENT_STUDIO_DIR, 'tmp');
  fs.mkdirSync(tmpDir, { recursive: true });
  const tmpTxt = path.join(tmpDir, `tmp_tts_${Date.now()}_${crypto.randomBytes(3).toString('hex')}.txt`);
  const outName = `tts_${Date.now()}.mp3`;
  const outMp3 = path.join(audioDir, outName);

  try {
    fs.writeFileSync(tmpTxt, text, 'utf8');
  } catch (err) {
    return sendJson(res, 500, { status: 'error', error: `Gagal membuat file sementara: ${err.message}` });
  }

  const pythonBin = resolvePythonBin();
  // WAJIB gunakan --rate=... dan --pitch=... agar nilai negatif tidak tertukar sebagai argumen CLI
  const args = [
    '-m',
    'edge_tts',
    '--voice', voice,
    `--rate=${rate}`,
    `--pitch=${pitch}`,
    '--file', tmpTxt,
    '--write-media', outMp3,
  ];

  const proc = spawn(pythonBin, args, {
    env: getAntigravityEnv(false),
    cwd: CONTENT_STUDIO_DIR,
  });

  let procErr = '';
  proc.stderr.on('data', (d) => { procErr += d.toString('utf8'); });

  proc.on('close', (code) => {
    try { fs.unlinkSync(tmpTxt); } catch (_) {}
    if (code === 0 && fs.existsSync(outMp3) && fs.statSync(outMp3).size > 0) {
      const st = fs.statSync(outMp3);
      return sendJson(res, 200, {
        status: 'ok',
        file: {
          name: outName,
          rel_path: `audio/${outName}`,
          size: st.size,
          path: outMp3,
        },
      });
    } else {
      const errClean = cleanStderr(procErr) || `edge-tts selesai dengan kode ${code}`;
      return sendJson(res, 500, { status: 'error', error: `Gagal membuat TTS: ${errClean}` });
    }
  });

  proc.on('error', (err) => {
    try { fs.unlinkSync(tmpTxt); } catch (_) {}
    return sendJson(res, 500, { status: 'error', error: `Gagal menjalankan edge-tts: ${err.message}` });
  });
}

async function handleAudioMaster(req, res) {
  let body;
  try {
    body = await readJsonBody(req);
  } catch (e) {
    return sendJson(res, 400, { status: 'error', error: 'JSON tidak valid' });
  }

  const workspace = path.basename(String(body.workspace || '').trim());
  const relOrFileName = String(body.file || '').trim();

  if (!workspace) {
    return sendJson(res, 400, { status: 'error', error: 'Workspace belum dipilih' });
  }
  if (!relOrFileName) {
    return sendJson(res, 400, { status: 'error', error: 'Parameter file audio kosong' });
  }

  const wsPath = path.join(WORKSPACES_DIR, workspace);
  if (!fs.existsSync(wsPath)) {
    return sendJson(res, 404, { status: 'error', error: `Workspace "${workspace}" tidak ditemukan` });
  }

  let inputPath = path.resolve(wsPath, relOrFileName);
  if (!fs.existsSync(inputPath)) {
    inputPath = path.resolve(wsPath, 'audio', path.basename(relOrFileName));
  }
  if (!fs.existsSync(inputPath) || !fs.statSync(inputPath).isFile()) {
    return sendJson(res, 404, { status: 'error', error: `File audio input tidak ditemukan: ${relOrFileName}` });
  }

  const ext = path.extname(inputPath);
  const baseName = path.basename(inputPath, ext);
  // Hindari nama ganda _master_master.m4a
  const cleanBase = baseName.replace(/(_master)+$/, '');
  const outName = `${cleanBase}_master.m4a`;
  const outputPath = path.join(path.dirname(inputPath), outName);

  const ffmpegBin = path.join(PREFIX_DIR, 'bin', 'ffmpeg');
  const targetFfmpeg = fs.existsSync(ffmpegBin) ? ffmpegBin : 'ffmpeg';

  const preset = String(body.preset || 'natural').trim().toLowerCase();
  let filterChain = 'highpass=f=80,afftdn=nf=-25,acompressor=threshold=-18dB:ratio=2.5:attack=5:release=50,loudnorm=I=-14:TP=-1.5:LRA=11';
  if (preset === 'deep_doc') {
    filterChain = 'highpass=f=70,afftdn=nf=-25,equalizer=f=120:t=q:w=1:g=3,equalizer=f=3000:t=q:w=1:g=1.5,acompressor=threshold=-16dB:ratio=4:attack=5:release=60,loudnorm=I=-14:TP=-1.5:LRA=11';
  } else if (preset === 'crisp_reels') {
    filterChain = 'highpass=f=100,afftdn=nf=-25,equalizer=f=4000:t=q:w=1:g=3,acompressor=threshold=-16dB:ratio=3.5:attack=2:release=40,loudnorm=I=-13:TP=-1.0:LRA=9';
  }

  const args = [
    '-y',
    '-i', inputPath,
    '-vn',
    '-af', filterChain,
    '-c:a', 'aac',
    '-b:a', '192k',
    outputPath,
  ];

  const proc = spawn(targetFfmpeg, args, {
    env: getAntigravityEnv(false),
    cwd: wsPath,
  });

  let procErr = '';
  proc.stderr.on('data', (d) => { procErr += d.toString('utf8'); });

  proc.on('close', (code) => {
    if (code === 0 && fs.existsSync(outputPath) && fs.statSync(outputPath).size > 0) {
      const st = fs.statSync(outputPath);
      const relOut = path.relative(wsPath, outputPath);
      return sendJson(res, 200, {
        status: 'ok',
        file: {
          name: outName,
          rel_path: relOut,
          size: st.size,
          path: outputPath,
        },
      });
    } else {
      const errClean = cleanStderr(procErr) || `FFmpeg selesai dengan kode ${code}`;
      return sendJson(res, 500, { status: 'error', error: `Gagal mastering audio: ${errClean}` });
    }
  });

  proc.on('error', (err) => {
    return sendJson(res, 500, { status: 'error', error: `Gagal menjalankan FFmpeg: ${err.message}` });
  });
}

// ── FFmpeg Auto-Render Pipeline ─────────────────────────────────────────────

function formatSrtTime(sec) {
  const totalMs = Math.max(0, Math.round(sec * 1000));
  const hrs = Math.floor(totalMs / 3600000);
  const mins = Math.floor((totalMs % 3600000) / 60000);
  const secs = Math.floor((totalMs % 60000) / 1000);
  const ms = totalMs % 1000;
  return `${String(hrs).padStart(2, '0')}:${String(mins).padStart(2, '0')}:${String(secs).padStart(2, '0')},${String(ms).padStart(3, '0')}`;
}

// Peta rasio -> resolusi render untuk 4 rasio produksi (bukan hanya 16:9 / 9:16).
function resolveRenderDimensions(aspectRatio, resolution) {
  const ratio = String(aspectRatio || '9:16').replace(/\s+/g, '');
  const high = String(resolution || '').toLowerCase() === '1080p';
  const table = {
    '16:9': high ? [1920, 1080] : [1280, 720],
    '9:16': high ? [1080, 1920] : [720, 1280],
    '1:1': high ? [1080, 1080] : [720, 720],
    '4:5': high ? [1080, 1350] : [864, 1080],
  };
  const dims = table[ratio] || table['9:16'];
  return { width: dims[0], height: dims[1], ratio: table[ratio] ? ratio : '9:16' };
}

async function executeRenderPipeline(cleanWs, proj, options, job) {
  const wsPath = path.join(WORKSPACES_DIR, cleanWs);
  const ffmpegBin = fs.existsSync(path.join(PREFIX_DIR, 'bin', 'ffmpeg')) ? path.join(PREFIX_DIR, 'bin', 'ffmpeg') : 'ffmpeg';
  const tmpDir = path.join(wsPath, '.tmp_render');

  try {
    fs.rmSync(tmpDir, { recursive: true, force: true });
    fs.mkdirSync(tmpDir, { recursive: true });

    const requestedRatio = String((options && options.aspect_ratio) || proj.aspect_ratio || '9:16');
    const dims = resolveRenderDimensions(requestedRatio, options && options.resolution);
    const is169 = (dims.ratio === '16:9');
    const targetW = dims.width;
    const targetH = dims.height;

    const scenes = Array.isArray(proj.scenes) ? proj.scenes : [];
    if (scenes.length === 0) {
      throw new Error('Tambahkan minimal 1 adegan sebelum render');
    }

    job.step = 'Mempersiapkan adegan...';
    job.progress = 10;

    const segmentFiles = [];

    // 1. Process each scene into uniform 30fps MP4 segment
    for (let i = 0; i < scenes.length; i++) {
      const scene = scenes[i];
      const duration = Math.max(0.5, parseFloat(scene.duration) || 4.0);
      const segPath = path.join(tmpDir, `seg_${i}.mp4`);
      segmentFiles.push(segPath);

      job.step = `Memproses adegan ${i + 1} dari ${scenes.length}...`;
      job.progress = Math.round(10 + ((i + 0.5) / scenes.length) * 50);

      let visualPath = null;
      if (scene.visual && typeof scene.visual === 'string' && scene.visual.trim() && scene.visual !== 'Empty Visual') {
        const candidate1 = path.join(wsPath, scene.visual.trim());
        const candidate2 = path.join(wsPath, 'assets', scene.visual.trim());
        const candidate3 = path.join(LIBRARY_DIR, scene.visual.trim());
        if (fs.existsSync(candidate1) && fs.statSync(candidate1).isFile()) {
          visualPath = candidate1;
        } else if (fs.existsSync(candidate2) && fs.statSync(candidate2).isFile()) {
          visualPath = candidate2;
        } else if (fs.existsSync(candidate3) && fs.statSync(candidate3).isFile()) {
          visualPath = candidate3;
        }
      }

      if (visualPath) {
        const ext = path.extname(visualPath).toLowerCase();
        const isImage = ['.jpg', '.jpeg', '.png', '.webp', '.bmp'].includes(ext);

        if (isImage) {
          if (options && options.motion) {
            const numFrames = Math.max(1, Math.round(duration * 30));
            const vf = `zoompan=z='min(zoom+0.0015,1.15)':x='iw/2-(iw/zoom/2)':y='ih/2-(ih/zoom/2)':d=${numFrames}:s=${targetW}x${targetH}:fps=30,setsar=1`;
            try {
              await execFileAsync(ffmpegBin, [
                '-y',
                '-loop', '1',
                '-i', visualPath,
                '-vf', vf,
                '-t', String(duration),
                '-pix_fmt', 'yuv420p',
                '-c:v', 'libx264',
                '-preset', 'ultrafast',
                '-crf', '23',
                '-an',
                segPath,
              ], { cwd: wsPath });
            } catch (_) {
              // Fallback to static scale/crop if zoompan fails
              const fallbackVf = `scale=${targetW}:${targetH}:force_original_aspect_ratio=increase,crop=${targetW}:${targetH},setsar=1`;
              await execFileAsync(ffmpegBin, [
                '-y',
                '-loop', '1',
                '-i', visualPath,
                '-t', String(duration),
                '-vf', fallbackVf,
                '-r', '30',
                '-pix_fmt', 'yuv420p',
                '-c:v', 'libx264',
                '-preset', 'ultrafast',
                '-crf', '23',
                '-an',
                segPath,
              ], { cwd: wsPath });
            }
          } else {
            const vf = `scale=${targetW}:${targetH}:force_original_aspect_ratio=increase,crop=${targetW}:${targetH},setsar=1`;
            await execFileAsync(ffmpegBin, [
              '-y',
              '-loop', '1',
              '-i', visualPath,
              '-t', String(duration),
              '-vf', vf,
              '-r', '30',
              '-pix_fmt', 'yuv420p',
              '-c:v', 'libx264',
              '-preset', 'ultrafast',
              '-crf', '23',
              '-an',
              segPath,
            ], { cwd: wsPath });
          }
        } else {
          // Video input
          const vf = `scale=${targetW}:${targetH}:force_original_aspect_ratio=increase,crop=${targetW}:${targetH},setsar=1`;
          await execFileAsync(ffmpegBin, [
            '-y',
            '-stream_loop', '-1',
            '-i', visualPath,
            '-t', String(duration),
            '-vf', vf,
            '-r', '30',
            '-pix_fmt', 'yuv420p',
            '-c:v', 'libx264',
            '-preset', 'ultrafast',
            '-crf', '23',
            '-an',
            segPath,
          ], { cwd: wsPath });
        }
      } else {
        // Dark canvas for empty visual
        await execFileAsync(ffmpegBin, [
          '-y',
          '-f', 'lavfi',
          '-i', `color=c=0x101014:s=${targetW}x${targetH}:d=${duration}:r=30`,
          '-pix_fmt', 'yuv420p',
          '-c:v', 'libx264',
          '-preset', 'ultrafast',
          '-crf', '23',
          '-an',
          segPath,
        ], { cwd: wsPath });
      }
    }

    // 2. Concat segments
    job.step = 'Menggabungkan segmen video...';
    job.progress = 65;

    const concatTxtPath = path.join(tmpDir, 'concat.txt');
    const concatLines = segmentFiles.map((f) => `file '${f.replace(/'/g, "'\\''")}'`).join('\n');
    fs.writeFileSync(concatTxtPath, concatLines, 'utf8');

    const mergedVideoPath = path.join(tmpDir, 'merged.mp4');
    try {
      await execFileAsync(ffmpegBin, [
        '-y',
        '-f', 'concat',
        '-safe', '0',
        '-i', concatTxtPath,
        '-c', 'copy',
        mergedVideoPath,
      ], { cwd: wsPath });
    } catch (_) {
      await execFileAsync(ffmpegBin, [
        '-y',
        '-f', 'concat',
        '-safe', '0',
        '-i', concatTxtPath,
        '-c:v', 'libx264',
        '-preset', 'ultrafast',
        '-crf', '23',
        '-an',
        mergedVideoPath,
      ], { cwd: wsPath });
    }

    let currentVideoPath = mergedVideoPath;

    // 3. Generate subtitles (.srt) & burn-in if requested
    job.step = 'Membuat naskah subtitle (.srt)...';
    job.progress = 75;

    const rendersDir = path.join(wsPath, 'renders');
    fs.mkdirSync(rendersDir, { recursive: true });
    const srtPath = path.join(rendersDir, 'subtitles.srt');

    let srtContent = '';
    let cumSec = 0;
    scenes.forEach((sc, idx) => {
      const dur = Math.max(0.5, parseFloat(sc.duration) || 4.0);
      const startStr = formatSrtTime(cumSec);
      const endStr = formatSrtTime(cumSec + dur);
      cumSec += dur;
      const narration = (sc.narration || sc.text || '').trim();
      if (narration) {
        srtContent += `${idx + 1}\n${startStr} --> ${endStr}\n${narration}\n\n`;
      }
    });
    fs.writeFileSync(srtPath, srtContent, 'utf8');

    if (options && options.burn_subtitles && srtContent.trim()) {
      job.step = 'Burn-in subtitle ke video...';
      job.progress = 80;
      const subbedVideoPath = path.join(tmpDir, 'subbed.mp4');
      const escapedSrt = srtPath.replace(/\\/g, '/').replace(/:/g, '\\:');
      const defaultSubPreset = is169 ? 'bottom_169' : 'safe_916';
      const subPreset = String((options && options.subtitle_preset) || defaultSubPreset).trim().toLowerCase();
      let subStyle = 'FontSize=18,PrimaryColour=&H00FFFFFF,OutlineColour=&H00000000,Outline=2,Alignment=2,MarginV=45';
      if (subPreset === 'safe_916') {
        subStyle = 'FontSize=18,PrimaryColour=&H00FFFFFF,OutlineColour=&H00000000,Outline=2,Alignment=2,MarginV=180';
      } else if (subPreset === 'center_bold') {
        subStyle = 'FontSize=21,Bold=1,PrimaryColour=&H00FFFFFF,OutlineColour=&H00000000,Outline=2,Alignment=5,MarginV=0';
      }
      const subVf = `subtitles='${escapedSrt}':force_style='${subStyle}'`;
      try {
        await execFileAsync(ffmpegBin, [
          '-y',
          '-i', currentVideoPath,
          '-vf', subVf,
          '-c:v', 'libx264',
          '-preset', 'ultrafast',
          '-crf', '23',
          '-an',
          subbedVideoPath,
        ], { cwd: wsPath });
        if (fs.existsSync(subbedVideoPath) && fs.statSync(subbedVideoPath).size > 0) {
          currentVideoPath = subbedVideoPath;
        }
      } catch (subErr) {
        job.step = 'Burn-in subtitle dilewati, melanjutkan mixing audio...';
      }
    }

    // 4. Audio Mixing (VO + BGM)
    job.step = 'Mixing audio (VO & BGM)...';
    job.progress = 88;

    let voPath = null;
    if (proj.audio && proj.audio.vo_file) {
      const c1 = path.join(wsPath, 'audio', proj.audio.vo_file);
      const c2 = path.join(wsPath, proj.audio.vo_file);
      if (fs.existsSync(c1) && fs.statSync(c1).isFile()) voPath = c1;
      else if (fs.existsSync(c2) && fs.statSync(c2).isFile()) voPath = c2;
    }

    let bgmPath = null;
    if (proj.audio && proj.audio.bgm_file) {
      const c1 = path.join(wsPath, 'audio', proj.audio.bgm_file);
      const c2 = path.join(wsPath, proj.audio.bgm_file);
      const c3 = path.join(LIBRARY_DIR, 'audio', proj.audio.bgm_file);
      if (fs.existsSync(c1) && fs.statSync(c1).isFile()) bgmPath = c1;
      else if (fs.existsSync(c2) && fs.statSync(c2).isFile()) bgmPath = c2;
      else if (fs.existsSync(c3) && fs.statSync(c3).isFile()) bgmPath = c3;
    }

    const bgmVol = (proj.audio && proj.audio.bgm_volume != null) ? Number(proj.audio.bgm_volume) : 0.18;
    const autoDuck = !!(proj.audio && proj.audio.auto_duck);

    const timestamp = Date.now();
    const finalName = `final_${timestamp}.mp4`;
    const finalOutPath = path.join(rendersDir, finalName);

    if (voPath && bgmPath) {
      const filterComplex = autoDuck
        ? `[2:a]volume=${bgmVol}[bgm];[bgm][1:a]sidechaincompress=threshold=0.1:ratio=5:attack=20:release=300[ducked];[1:a][ducked]amix=inputs=2:duration=first:dropout_transition=2[aout]`
        : `[2:a]volume=${bgmVol}[bgm];[1:a][bgm]amix=inputs=2:duration=first:dropout_transition=2[aout]`;

      try {
        await execFileAsync(ffmpegBin, [
          '-y',
          '-i', currentVideoPath,
          '-i', voPath,
          '-stream_loop', '-1',
          '-i', bgmPath,
          '-filter_complex', filterComplex,
          '-map', '0:v',
          '-map', '[aout]',
          '-c:v', 'copy',
          '-c:a', 'aac',
          '-b:a', '192k',
          '-shortest',
          finalOutPath,
        ], { cwd: wsPath });
      } catch (_) {
        const fallbackFilter = `[2:a]volume=${bgmVol}[bgm];[1:a][bgm]amix=inputs=2:duration=first:dropout_transition=2[aout]`;
        await execFileAsync(ffmpegBin, [
          '-y',
          '-i', currentVideoPath,
          '-i', voPath,
          '-stream_loop', '-1',
          '-i', bgmPath,
          '-filter_complex', fallbackFilter,
          '-map', '0:v',
          '-map', '[aout]',
          '-c:v', 'copy',
          '-c:a', 'aac',
          '-b:a', '192k',
          '-shortest',
          finalOutPath,
        ], { cwd: wsPath });
      }
    } else if (voPath) {
      await execFileAsync(ffmpegBin, [
        '-y',
        '-i', currentVideoPath,
        '-i', voPath,
        '-map', '0:v',
        '-map', '1:a',
        '-c:v', 'copy',
        '-c:a', 'aac',
        '-b:a', '192k',
        '-shortest',
        finalOutPath,
      ], { cwd: wsPath });
    } else if (bgmPath) {
      await execFileAsync(ffmpegBin, [
        '-y',
        '-i', currentVideoPath,
        '-stream_loop', '-1',
        '-i', bgmPath,
        '-filter:a', `volume=${bgmVol}`,
        '-map', '0:v',
        '-map', '1:a',
        '-c:v', 'copy',
        '-c:a', 'aac',
        '-b:a', '192k',
        '-shortest',
        finalOutPath,
      ], { cwd: wsPath });
    } else {
      await execFileAsync(ffmpegBin, [
        '-y',
        '-i', currentVideoPath,
        '-f', 'lavfi',
        '-i', 'anullsrc=channel_layout=stereo:sample_rate=44100',
        '-map', '0:v',
        '-map', '1:a',
        '-c:v', 'copy',
        '-c:a', 'aac',
        '-b:a', '192k',
        '-shortest',
        finalOutPath,
      ], { cwd: wsPath });
    }

    if (!fs.existsSync(finalOutPath) || fs.statSync(finalOutPath).size === 0) {
      throw new Error('File output video akhir tidak terbuat');
    }

    const st = fs.statSync(finalOutPath);

    proj.output_file = `renders/${finalName}`;
    proj.stage = 'render';
    writeWorkspaceProject(cleanWs, proj);

    fs.rmSync(tmpDir, { recursive: true, force: true });

    job.status = 'done';
    job.progress = 100;
    job.step = 'Render selesai';
    job.output_file = `renders/${finalName}`;
    job.size = st.size;
    job.error = null;
  } catch (err) {
    fs.rmSync(tmpDir, { recursive: true, force: true });
    job.status = 'error';
    job.error = err.message || 'Render gagal';
    job.step = 'Gagal: ' + (err.message || 'Render error');
  }
}


// ── Unified Agent Hub V3.7 helpers ──────────────────────────────────────────

function studioPythonEnv() {
  return {
    ...getAntigravityEnv(false),
    CONTENTSTUDIO_ROOT: CONTENT_STUDIO_DIR,
    PYTHONPATH: CONTENT_STUDIO_DIR,
  };
}

function runStudioPython(args, timeoutMs = 60000) {
  return new Promise((resolve, reject) => {
    execFileAsync(resolvePythonBin(), args, {
      cwd: CONTENT_STUDIO_DIR,
      env: studioPythonEnv(),
      timeout: timeoutMs,
      maxBuffer: 12 * 1024 * 1024,
    }).then((out) => {
      try {
        resolve(JSON.parse((out.stdout || '').trim()));
      } catch (e) {
        reject(new Error((out.stdout || out.stderr || 'Output bukan JSON').slice(0, 400)));
      }
    }).catch((err) => {
      reject(new Error(String(err.stderr || err.message || 'Python gagal').slice(0, 400)));
    });
  });
}

function buildHubCatalog() {
  return runStudioPython(['-m', 'engine.provider_config', 'models', '--full'], 45000)
    .then((catalog) => runStudioPython(['-m', 'engine.usage_tracker', 'status'], 45000)
      .then((usage) => ({ catalog, usage })));
}

function readRawBody(req, limitBytes) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let total = 0;
    req.on('data', (chunk) => {
      total += chunk.length;
      if (total > limitBytes) {
        reject(new Error('Ukuran lampiran melebihi batas'));
        try { req.destroy(); } catch (_) {}
        return;
      }
      chunks.push(chunk);
    });
    req.on('end', () => resolve(Buffer.concat(chunks)));
    req.on('error', reject);
  });
}

// ── Chat Stream Handler (Connected to ContentStudio Kitchen) ────────────────


// ── Unified Agent Hub Chat (V3.7): operator.py → llm_hub.py ────────────────

async function handleHubChat(req, res, body, userMsg) {
  const chatMode = String(body.mode || 'director').toLowerCase();
  const attachments = Array.isArray(body.attachments) ? body.attachments.map(String).filter(Boolean) : [];
  const provider = String(body.provider || 'auto').toLowerCase();
  const model = body.model ? String(body.model) : '';
  const effort = body.effort ? String(body.effort) : '';
  const requestedSession = String(body.session_id || body.sessionId || '').trim();

  const reqWs = body.workspace ? path.basename(String(body.workspace).trim()) : '';
  let session = requestedSession ? loadSession(requestedSession) : null;
  if (!session) {
    session = ensureActiveSession(reqWs);
  } else if (reqWs && session.workspace !== reqWs) {
    session.workspace = reqWs;
  }

  const st = readState();
  st.active_session_id = session.id;
  if (reqWs) st.active_workspace = reqWs;
  writeState(st);

  session.messages.push({ role: 'user', content: userMsg, timestamp: Date.now() });
  if (session.title === 'Sesi Baru' && session.messages.length === 1) {
    session.title = userMsg.slice(0, 45).trim() || 'Sesi Baru';
  }
  session.updated_at = Date.now();
  saveSession(session);

  res.writeHead(200, {
    'Content-Type': 'text/event-stream; charset=utf-8',
    'Cache-Control': 'no-cache',
    'Connection': 'keep-alive',
  });

  function emit(obj) {
    if (!res.writableEnded) {
      res.write(`data: ${JSON.stringify(obj)}\n\n`);
    }
  }

  function emitStatus(step, detail = '', kind = 'step') {
    const label = detail ? `${step} (${detail})` : step;
    emit({ type: 'status', kind, text: label, step, detail });
  }

  emitStatus('Menyiapkan Agent Hub');

  const heartbeatTimer = setInterval(() => {
    if (!res.writableEnded) {
      try { res.write(': keep-alive\n\n'); } catch (_) {}
    }
  }, 15000);
  if (typeof heartbeatTimer.unref === 'function') heartbeatTimer.unref();

  const activeWorkspace = session.workspace || st.active_workspace || '';
  const args = ['-m', 'engine.operator', '--hub-chat', userMsg, '--mode', chatMode,
    '--provider', provider || 'auto', '--session-id', session.id];
  if (model) args.push('--model', model);
  if (effort) args.push('--effort', effort);
  if (activeWorkspace) args.push('--workspace', activeWorkspace);
  // Project aktif: chat.json terisolasi milik Project (bukan sesi Beranda).
  const reqProject = body.project ? path.basename(String(body.project).trim()) : '';
  if (reqProject) args.push('--project', reqProject);
  for (const file of attachments) args.push('--file', file);

  const proc = spawn(resolvePythonBin(), args, {
    cwd: CONTENT_STUDIO_DIR,
    env: studioPythonEnv(),
  });
  activeChatProc = proc;
  const hubRunKey = runKeyFor(activeWorkspace, reqProject);
  registerRun(hubRunKey, {
    workspace: activeWorkspace,
    project: reqProject,
    label: reqProject || activeWorkspace || 'Beranda',
    status: 'running',
  });

  const CHAT_PROCESS_TIMEOUT_MS = 900000;
  let watchdog = setTimeout(() => {
    if (activeChatProc === proc) {
      emitStatus('Batas waktu proses tercapai', 'menghentikan proses', 'error');
      try { proc.kill('SIGTERM'); } catch (_) {}
    }
  }, CHAT_PROCESS_TIMEOUT_MS);
  if (typeof watchdog.unref === 'function') watchdog.unref();

  let stdoutText = '';
  let stderrBuffer = '';
  let stderrAll = '';
  let metaSent = null;

  function stopTimers() {
    clearInterval(heartbeatTimer);
    if (watchdog) {
      clearTimeout(watchdog);
      watchdog = null;
    }
  }

  function handleStderrLine(rawLine) {
    const line = stripAnsi(rawLine).trim();
    if (!line) return;
    if (line.startsWith('[META]')) {
      const rawJson = line.replace(/^\[META\]\s*/, '').trim();
      try {
        const meta = JSON.parse(rawJson);
        metaSent = meta;
        if (!res.writableEnded) {
          res.write(`event: meta\ndata: ${JSON.stringify(meta)}\n\n`);
        }
        emit({ type: 'meta', ...meta });
      } catch (_) {}
      return;
    }
    if (line.startsWith('[THINK]')) {
      const thought = line.replace(/^\[THINK\]\s*/, '').slice(0, 220);
      if (thought) emitStatus(thought, '', 'thought');
      return;
    }
    if (line.startsWith('[STEP]')) {
      const step = line.replace(/^\[STEP\]\s*/, '').slice(0, 180);
      if (step) emitStatus(step, '', 'step');
      return;
    }
    if (line.startsWith('[ERR]')) {
      emitStatus(line.replace(/^\[ERR\]\s*/, '').slice(0, 220), '', 'error');
    }
  }

  proc.stdout.on('data', (chunk) => {
    const text = stripAnsi(chunk.toString('utf8'));
    if (!text) return;
    stdoutText += text;
    emit({ type: 'delta', text });
  });

  proc.stderr.on('data', (chunk) => {
    const text = stripAnsi(chunk.toString('utf8'));
    stderrAll += text;
    stderrBuffer += text;
    const lines = stderrBuffer.split(/\r?\n/);
    stderrBuffer = lines.pop() || '';
    for (const line of lines) handleStderrLine(line);
  });

  function cleanup() {
    stopTimers();
    if (activeChatProc === proc) activeChatProc = null;
    clearRun(hubRunKey);
  }
  const onClose = () => {
    stopTimers();
    if (activeChatProc === proc) {
      try { proc.kill('SIGTERM'); } catch (_) {}
      activeChatProc = null;
    }
    clearRun(hubRunKey);
  };
  req.once('close', onClose);
  res.once('close', onClose);

  proc.on('exit', (code) => {
    cleanup();
    if (stderrBuffer) handleStderrLine(stderrBuffer);
    const finalReply = stripAnsi(stdoutText).trim();
    const errTail = cleanStderr(stderrAll).split('\n').slice(-4).join(' ').slice(0, 500);

    if (code === 0 && finalReply) {
      session.messages.push({ role: 'assistant', content: finalReply, timestamp: Date.now(), meta: metaSent });
      session.updated_at = Date.now();
      saveSession(session);
      emit({ type: 'done', text: finalReply, session_id: session.id, meta: metaSent });
    } else {
      const fallback = finalReply || errTail || `Agent Hub keluar dengan kode ${code}`;
      session.messages.push({ role: 'assistant', content: fallback, timestamp: Date.now() });
      session.updated_at = Date.now();
      saveSession(session);
      emit({ type: 'error', text: fallback, session_id: session.id });
    }
    if (!res.writableEnded) res.end();
  });

  proc.on('error', (err) => {
    cleanup();
    emit({ type: 'error', text: `Gagal menjalankan Agent Hub: ${stripAnsi(err.message)}` });
    if (!res.writableEnded) res.end();
  });
}

async function handleChat(req, res) {
  let body;
  try {
    body = await readJsonBody(req);
  } catch (e) {
    return sendJson(res, 400, { status: 'error', error: 'JSON tidak valid' });
  }

  const userMsg = String(body.message || '').trim();
  if (!userMsg) {
    return sendJson(res, 400, { status: 'error', error: 'Pesan kosong' });
  }

  // V3.7: semua percakapan baru memakai Unified Agent Hub (auto router + handoff).
  const hubRequested = body.hub === true || body.hub === 'true' ||
    ['auto', 'gemini', 'groq', 'mistral', 'zai', 'cohere', 'nvidia', 'sambanova',
      'cloudflare', 'openrouter', 'antigravity', 'cline', 'custom'].includes(String(body.provider || '').toLowerCase());
  if (hubRequested) {
    return handleHubChat(req, res, body, userMsg);
  }

  const chatMode = String(body.mode || 'director').toLowerCase();
  const attachments = Array.isArray(body.attachments) ? body.attachments.map(String).filter(Boolean) : [];

  let modeInstruction = 'Mode SUTRADARA: Pimpin seluruh proses produksi secara otonom menggunakan `python3 engine/studio_cli.py`.';
  if (chatMode === 'scriptwriter') {
    modeInstruction = 'Mode PENULIS NASKAH: Fokus menyusun naskah dan alur cerita dengan hook kuat di detik awal, narasi berbobot, dan pemecahan adegan terstruktur.';
  } else if (chatMode === 'researcher') {
    modeInstruction = 'Mode PENELITI: Cari bahan referensi akurat, perburuan media via `python3 engine/media_fetcher.py search`, dan kurasi footage terbaik.';
  } else if (chatMode === 'fast') {
    modeInstruction = 'Mode CEPAT: Jalankan aksi sesingkat mungkin secara langsung, ringkas tanpa penjelasan panjang.';
  }

  let modeAndAttachmentPrefix = `[Mode: ${chatMode.toUpperCase()} - ${modeInstruction}]\n`;
  if (attachments.length > 0) {
    modeAndAttachmentPrefix += `[Lampiran Media Pengguna (${attachments.length} file):\n${attachments.map((f, i) => `  ${i + 1}. ${f}`).join('\n')}]\n`;
  }

  if (!fs.existsSync(ANTIGRAVITY_BIN)) {
    return sendJson(res, 500, { status: 'error', error: `Binary Antigravity tidak ditemukan di ${ANTIGRAVITY_BIN}` });
  }

  const reqWs = body.workspace ? path.basename(String(body.workspace).trim()) : '';
  let session = body.session_id ? loadSession(body.session_id) : null;
  if (!session) {
    session = ensureActiveSession(reqWs);
  } else if (reqWs && session.workspace !== reqWs) {
    session.workspace = reqWs;
  }

  const st = readState();
  st.active_session_id = session.id;
  if (reqWs) {
    st.active_workspace = reqWs;
  }
  writeState(st);

  session.messages.push({
    role: 'user',
    content: userMsg,
    timestamp: Date.now(),
  });
  if (session.title === 'Sesi Baru' && session.messages.length === 1) {
    session.title = userMsg.slice(0, 45).trim() || 'Sesi Baru';
  }
  session.updated_at = Date.now();
  saveSession(session);

  res.writeHead(200, {
    'Content-Type': 'text/event-stream; charset=utf-8',
    'Cache-Control': 'no-cache',
    'Connection': 'keep-alive',
  });

  function emit(obj) {
    if (!res.writableEnded) {
      res.write(`data: ${JSON.stringify(obj)}\n\n`);
    }
  }

  function emitStatus(step, detail = '', kind = 'step') {
    const label = detail ? `${step} (${detail})` : step;
    emit({ type: 'status', kind, text: label, step, detail });
  }

  emitStatus('Menghubungkan engine lokal');

  // Heartbeat SSE: koneksi Android tidak boleh putus karena idle (120-140 detik) saat agent bekerja.
  const heartbeatTimer = setInterval(() => {
    if (!res.writableEnded) {
      try { res.write(': keep-alive\n\n'); } catch (_) {}
    }
  }, 15000);
  if (typeof heartbeatTimer.unref === 'function') heartbeatTimer.unref();

  // Batas waktu proses child minimal 10 menit (600000 ms) untuk operator.py / CLI berat.
  const CHAT_PROCESS_TIMEOUT_MS = 600000;
  let chatWatchdogTimer = null;
  const stopChatTimers = () => {
    clearInterval(heartbeatTimer);
    if (chatWatchdogTimer) {
      clearTimeout(chatWatchdogTimer);
      chatWatchdogTimer = null;
    }
  };

  // Susun instruksi dengan konteks dapur produksi, channel, dan workspace project
  const activeWorkspace = session.workspace || st.active_workspace || '';
  emitStatus('Memuat konteks proyek & skill', activeWorkspace || '');
  let wsContextPrefix = modeAndAttachmentPrefix;
  let wsPath = '';

  if (activeWorkspace) {
    wsPath = path.join(WORKSPACES_DIR, activeWorkspace);
    if (fs.existsSync(wsPath)) {
      let chanInfo = '';
      let projInfo = '';
      try {
        const proj = readWorkspaceProject(activeWorkspace);
        projInfo = `[Project File: "${wsPath}/project.json" | Stage: "${proj.stage || 'script'}" | Aspect Ratio: "${proj.aspect_ratio || '9:16'}" | Scenes: ${Array.isArray(proj.scenes) ? proj.scenes.length : 0}]\n` +
          `[Scene Schema: [{"id": "scene_1", "title": "Hook", "beat_role": "Hook", "duration": 2.5, "narration": "...", "prompt": "...", "visual": "assets/...", "transition": "none"}]]\n`;
        if (proj.channel_id) {
          const channels = readChannels();
          const matchedChan = channels.find((c) => c.id === proj.channel_id);
          if (matchedChan) {
            const dnaObj = matchedChan.dna || {};
            chanInfo = `[Channel DNA: Name="${matchedChan.name}", Aspect Ratio="${matchedChan.aspect_ratio}", Avg Scene Duration=${dnaObj.avg_scene_duration || 3.5}s, Learned Traits=${JSON.stringify(dnaObj.learned_traits || [])}]\n`;
          }
        }
      } catch (_) {}

      let memInfo = '';
      try {
        const pMems = readMemory(activeWorkspace);
        const gMems = readMemory('');
        const combined = [
          ...pMems.map((m) => `[Proyek:${m.category || 'decision'}] ${m.note}`),
          ...gMems.map((m) => `[Global:${m.category || 'decision'}] ${m.note}`)
        ];
        if (combined.length > 0) {
          memInfo = `[Project Cross-Session Memory & Rules:\n${combined.slice(-10).map((c) => `  * ${c}`).join('\n')}]\n`;
        }
      } catch (_) {}

      let rawPrefix = modeAndAttachmentPrefix +
        `[Konteks Workspace: "${activeWorkspace}" | Path: "${wsPath}"]\n` +
        chanInfo +
        projInfo +
        memInfo +
        `Anda beroperasi di workspace ini. Anda dapat langsung menggunakan 'python3 engine/studio_cli.py' atau memodifikasi file "${wsPath}/project.json" atau "${wsPath}/scripts/main.txt". Simpan file script ke "${wsPath}/scripts", aset ke "${wsPath}/assets", audio ke "${wsPath}/audio", dan render ke "${wsPath}/renders".\n\n`;
      if (rawPrefix.length > 2500) {
        rawPrefix = rawPrefix.slice(0, 2490) + '...\n\n';
      }
      wsContextPrefix = rawPrefix;
    }
  }

  const previousTurns = session.messages.slice(0, -1);
  const recentHistory = previousTurns.slice(-6);
  let promptToSend = userMsg;
  if (recentHistory.length > 0) {
    const historyLines = [];
    let historyChars = 0;
    for (let i = recentHistory.length - 1; i >= 0; i--) {
      const m = recentHistory[i];
      const roleStr = m.role === 'user' ? 'USER' : 'ASSISTANT';
      const cleanContent = String(m.content || '').slice(0, 2000);
      const line = `${roleStr}: ${cleanContent}`;
      if (historyChars + line.length > 5000 && historyLines.length > 0) {
        break;
      }
      historyLines.unshift(line);
      historyChars += line.length;
    }
    if (historyLines.length > 0) {
      promptToSend = `${wsContextPrefix}Konteks percakapan sebelumnya:\n${historyLines.join('\n')}\n\nInstruksi terbaru USER:\n${userMsg}`;
    } else if (wsContextPrefix) {
      promptToSend = `${wsContextPrefix}${userMsg}`;
    }
  } else if (wsContextPrefix) {
    promptToSend = `${wsContextPrefix}${userMsg}`;
  }

  if (activeChatProc) {
    try { activeChatProc.kill('SIGTERM'); } catch (_) {}
    activeChatProc = null;
  }

  // Parameter antigravity: cwd ke $HOME/ContentStudio agar membaca AGENTS.md, .agents/skills, dan engine/
  const workingDir = fs.existsSync(CONTENT_STUDIO_DIR) ? CONTENT_STUDIO_DIR : HOME_DIR;
  const cliArgs = [];
  cliArgs.push('--dangerously-skip-permissions');

  if (wsPath && fs.existsSync(wsPath)) {
    cliArgs.push('--add-dir', wsPath);
  }
  cliArgs.push('-p', promptToSend);

  emitStatus('Memproses permintaan ke model AI');

  const proc = spawn(ANTIGRAVITY_BIN, cliArgs, {
    env: getAntigravityEnv(false),
    cwd: workingDir,
  });
  activeChatProc = proc;
  const legacyProject = body.project ? path.basename(String(body.project).trim()) : '';
  const legacyRunKey = runKeyFor(reqWs, legacyProject);
  registerRun(legacyRunKey, {
    workspace: reqWs,
    project: legacyProject,
    label: legacyProject || reqWs || 'Beranda',
    status: 'running',
  });

  chatWatchdogTimer = setTimeout(() => {
    if (activeChatProc === proc) {
      emitStatus('Batas waktu proses tercapai (10 menit)', 'menghentikan proses');
      killProcessSafely(proc);
    }
  }, CHAT_PROCESS_TIMEOUT_MS);

  let fullOutput = '';
  let errOutput = '';
  let stderrLineBuffer = '';
  let stdoutBuffer = '';
  let firstTokenEmitted = false;
  const CHAT_MARKERS = ['[UI_SYNC]', '[ACTION_PLAN]', '[SUGGESTIONS]'];

  function emitDeltaText(text) {
    if (!text) return;
    fullOutput += text;
    if (!firstTokenEmitted) {
      firstTokenEmitted = true;
      emitStatus('Menyusun jawaban');
    }
    emit({ type: 'delta', text });
  }

  // Teks yang aman dikirim dari sisa baris: tahan bila ujungnya masih potongan awal marker.
  function safeStdoutCut() {
    const bracketIdx = stdoutBuffer.lastIndexOf('[');
    if (bracketIdx === -1) return stdoutBuffer.length;
    const frag = stdoutBuffer.slice(bracketIdx);
    if (frag.length <= 24 && CHAT_MARKERS.some((m) => m.startsWith(frag))) return bracketIdx;
    return stdoutBuffer.length;
  }

  function handleStdoutLine(rawLine) {
    const line = stripAnsi(rawLine);
    const trimmed = line.trim();
    if (!trimmed) {
      if (fullOutput) emitDeltaText('\n');
      return;
    }
    if (trimmed.startsWith('[UI_SYNC]')) {
      const payloadStr = trimmed.replace(/^\[UI_SYNC\]\s*/, '').trim();
      const sepIdx = payloadStr.indexOf(':');
      const scope = sepIdx !== -1 ? payloadStr.slice(0, sepIdx).trim() : 'all';
      const target = sepIdx !== -1 ? payloadStr.slice(sepIdx + 1).trim() : payloadStr;
      if (!res.writableEnded) {
        res.write(`event: ui_sync\ndata: ${JSON.stringify({ scope, target })}\n\n`);
      }
      emit({ type: 'ui_sync', scope, target });
    } else if (trimmed.startsWith('[ACTION_PLAN]')) {
      const rawJson = trimmed.replace(/^\[ACTION_PLAN\]\s*/, '').trim();
      try {
        const planObj = JSON.parse(rawJson);
        if (!res.writableEnded) {
          res.write(`event: action_plan\ndata: ${JSON.stringify(planObj)}\n\n`);
        }
        emit({ type: 'action_plan', ...planObj });
      } catch (_) {}
    } else if (trimmed.startsWith('[SUGGESTIONS]')) {
      const rawJson = trimmed.replace(/^\[SUGGESTIONS\]\s*/, '').trim();
      try {
        const sugArr = JSON.parse(rawJson);
        if (Array.isArray(sugArr)) {
          if (!res.writableEnded) {
            res.write(`event: suggestions\ndata: ${JSON.stringify({ suggestions: sugArr })}\n\n`);
          }
          emit({ type: 'suggestions', suggestions: sugArr });
        }
      } catch (_) {}
    } else {
      emitDeltaText(line + '\n');
    }
  }

  proc.stdout.on('data', (chunk) => {
    stdoutBuffer += stripAnsi(chunk.toString('utf8'));

    // Kirim hanya baris yang utuh: marker [SUGGESTIONS] / [ACTION_PLAN] tidak pernah terpotong.
    let nlIdx = stdoutBuffer.indexOf('\n');
    while (nlIdx !== -1) {
      const line = stdoutBuffer.slice(0, nlIdx);
      stdoutBuffer = stdoutBuffer.slice(nlIdx + 1);
      handleStdoutLine(line);
      nlIdx = stdoutBuffer.indexOf('\n');
    }

    // Sisa baris panjang tanpa newline tetap streaming, kecuali bagian yang mirip awal marker.
    if (stdoutBuffer.length > 600) {
      const cut = safeStdoutCut();
      if (cut > 0) {
        const safe = stdoutBuffer.slice(0, cut);
        stdoutBuffer = stdoutBuffer.slice(cut);
        emitDeltaText(safe);
      }
    }
  });

  // Blacklist noise internal Go/gRPC/absl agar tidak pernah sampai ke kartu thinking.
  function isNoiseLogLine(line) {
    if (line.includes('logging before google.Init')) return true;
    if (line.includes('server_zerog.go')) return true;
    if (/^[IWEF]\d{4}\s+\d{2}:\d{2}:\d{2}/.test(line)) return true;
    if (line.includes('absl::InitializeLog')) return true;
    if (line.includes('WARNING: All log messages before')) return true;
    if (line.includes('ERROR: logging before')) return true;
    return false;
  }

  // Rapikan log aktivitas nyata jadi 1 baris ringkas (maks ~90 karakter), buang stack trace.
  function normalizeLogLine(rawLine) {
    const line = stripAnsi(rawLine).replace(/\s+/g, ' ').trim();
    if (line.length < 3) return '';
    if (isNoiseLogLine(line)) return '';
    if (/^Traceback\b/.test(line)) return '';
    if (/^File "/.test(line)) return '';
    if (/^at\s/.test(line)) return '';
    if (/^\^+$/.test(line)) return '';
    if (line.includes('Traceback (most recent call last)')) return '';
    return line.length > 90 ? `${line.slice(0, 89)}...` : line;
  }

  // Alur pikir naratif boleh lebih panjang, tetap bebas noise & stack trace.
  function normalizeThoughtLine(rawLine) {
    const line = stripAnsi(rawLine).replace(/\s+/g, ' ').trim();
    if (line.length < 2) return '';
    if (isNoiseLogLine(line)) return '';
    if (/^Traceback\b/.test(line)) return '';
    if (/^File "/.test(line)) return '';
    if (/^at\s/.test(line)) return '';
    if (/^\^+$/.test(line)) return '';
    if (line.includes('Traceback (most recent call last)')) return '';
    return line.length > 220 ? `${line.slice(0, 219)}...` : line;
  }

  proc.stderr.on('data', (chunk) => {
    const text = chunk.toString('utf8');
    errOutput += text;
    stderrLineBuffer += stripAnsi(text);
    const lines = stderrLineBuffer.split(/\r?\n/);
    stderrLineBuffer = lines.pop() || '';
    for (const rawLine of lines) {
      const line = rawLine.trim();
      if (!line) continue;
      if (line.startsWith('[UI_SYNC]')) {
        const payloadStr = line.replace(/^\[UI_SYNC\]\s*/, '').trim();
        const sepIdx = payloadStr.indexOf(':');
        const scope = sepIdx !== -1 ? payloadStr.slice(0, sepIdx).trim() : 'all';
        const target = sepIdx !== -1 ? payloadStr.slice(sepIdx + 1).trim() : payloadStr;
        if (!res.writableEnded) {
          res.write(`event: ui_sync\ndata: ${JSON.stringify({ scope, target })}\n\n`);
        }
        emit({ type: 'ui_sync', scope, target });
      } else if (line.startsWith('[THINK]')) {
        const thought = normalizeThoughtLine(line.replace(/^\[THINK\]\s*/, ''));
        if (thought) emitStatus(thought, '', 'thought');
      } else if (line.startsWith('[STEP]')) {
        const stepLine = normalizeLogLine(line.replace(/^\[STEP\]\s*/, ''));
        if (stepLine) emitStatus(stepLine, '', 'step');
      } else if (line.startsWith('[TOOL]')) {
        const toolLine = normalizeLogLine(line.replace(/^\[TOOL\]\s*/, ''));
        if (toolLine) emitStatus(toolLine, '', 'step');
      } else {
        // Log aktivitas nyata dari stderr anak proses (CLI, media engine, dsb).
        const logLine = normalizeLogLine(line);
        if (logLine) emitStatus(logLine, '', 'step');
      }
    }
  });

  function killProcessSafely(p) {
    if (!p) return;
    try {
      p.kill('SIGTERM');
      const timer = setTimeout(() => {
        try {
          if (!p.killed) p.kill('SIGKILL');
        } catch (_) {}
      }, 1000);
      p.once('exit', () => clearTimeout(timer));
    } catch (_) {}
  }

  const onClientClose = () => {
    stopChatTimers();
    if (activeChatProc === proc) {
      killProcessSafely(proc);
      activeChatProc = null;
    }
    clearRun(legacyRunKey);
  };
  req.once('close', onClientClose);
  res.once('close', onClientClose);

  proc.on('exit', (code) => {
    stopChatTimers();
    if (activeChatProc === proc) activeChatProc = null;
    clearRun(legacyRunKey);
    if (stdoutBuffer) {
      handleStdoutLine(stdoutBuffer);
      stdoutBuffer = '';
    }

    const cleanStdout = stripAnsi(fullOutput)
      .split(/\r?\n/)
      .filter((l) => !l.trim().startsWith('[UI_SYNC]') && !l.trim().startsWith('[ACTION_PLAN]') && !l.trim().startsWith('[SUGGESTIONS]'))
      .join('\n')
      .trim();
    const cleanErr = cleanStderr(errOutput);

    // Cek jika proses meminta autentikasi (sesi berakhir)
    if (
      cleanStdout.includes('Authentication required') ||
      cleanErr.includes('Authentication required')
    ) {
      try { fs.unlinkSync(AUTH_MARKER_FILE); } catch (_) {}
      const authErrMsg = 'Sesi login berakhir. Silakan login ulang.';
      emit({ type: 'error', text: authErrMsg, session_id: session.id, auth_required: true });
      if (!res.writableEnded) res.end();
      return;
    }

    if (code === 0) {
      let finalReply = cleanStdout;
      if (!finalReply) {
        if (cleanErr) {
          finalReply = `[Error/Stderr Antigravity]: ${cleanErr}`;
        } else {
          finalReply = '[Peringatan] Antigravity menyelesaikan proses tanpa output teks.';
        }
      }
      session.messages.push({
        role: 'assistant',
        content: finalReply,
        timestamp: Date.now(),
      });
      session.updated_at = Date.now();
      saveSession(session);

      if (!cleanStdout && cleanErr) {
        emit({ type: 'error', text: finalReply, session_id: session.id });
      } else {
        emit({ type: 'done', text: finalReply, session_id: session.id });
      }
    } else {
      const errorDetail = cleanErr || cleanStdout || `Antigravity CLI keluar dengan kode ${code}`;
      const finalReply = `[Error kode ${code}] ${errorDetail}`;
      session.messages.push({
        role: 'assistant',
        content: finalReply,
        timestamp: Date.now(),
      });
      session.updated_at = Date.now();
      saveSession(session);

      emit({ type: 'error', text: finalReply, session_id: session.id });
    }
    if (!res.writableEnded) res.end();
  });

  proc.on('error', (err) => {
    stopChatTimers();
    if (activeChatProc === proc) activeChatProc = null;
    const cleanMsg = stripAnsi(err.message);
    emit({ type: 'error', text: `Gagal menjalankan Antigravity: ${cleanMsg}` });
    if (!res.writableEnded) res.end();
  });
}

// ── Media Engine & Stock Operations ─────────────────────────────────────────

const MEDIA_KEYS_FILE = path.join(CONTENT_STUDIO_DIR, '.cache', 'media_keys.json');

function getMediaConfig() {
  let keys = { pexelsKey: '', pixabayKey: '' };
  try {
    if (fs.existsSync(MEDIA_KEYS_FILE)) {
      keys = JSON.parse(fs.readFileSync(MEDIA_KEYS_FILE, 'utf8'));
    }
  } catch (_) {}

  const binDir = path.join(CONTENT_STUDIO_DIR, '.cache', 'bin');
  const ytdlpFile = path.join(binDir, 'yt-dlp');
  const ytdlpReady = (fs.existsSync(ytdlpFile) && fs.statSync(ytdlpFile).size > 10000) ||
    fs.existsSync(path.join(PREFIX_DIR, 'bin', 'yt-dlp'));

  return {
    pexelsConfigured: !!(keys && keys.pexelsKey && keys.pexelsKey.trim()),
    pixabayConfigured: !!(keys && keys.pixabayKey && keys.pixabayKey.trim()),
    ytdlpReady: !!ytdlpReady,
    wikimediaActive: true,
    active: true,
  };
}

function saveMediaConfig(data) {
  fs.mkdirSync(path.dirname(MEDIA_KEYS_FILE), { recursive: true });
  let existing = {};
  try {
    if (fs.existsSync(MEDIA_KEYS_FILE)) {
      existing = JSON.parse(fs.readFileSync(MEDIA_KEYS_FILE, 'utf8'));
    }
  } catch (_) {}
  const merged = {
    ...existing,
    pexelsKey: typeof data.pexelsKey === 'string' ? data.pexelsKey.trim() : (existing.pexelsKey || ''),
    pixabayKey: typeof data.pixabayKey === 'string' ? data.pixabayKey.trim() : (existing.pixabayKey || ''),
    updated_at: new Date().toISOString(),
  };
  fs.writeFileSync(MEDIA_KEYS_FILE, JSON.stringify(merged, null, 2));
  return getMediaConfig();
}

async function searchMedia(body) {
  const pythonBin = resolvePythonBin();
  const fetcherScript = path.join(CONTENT_STUDIO_DIR, 'engine', 'media_fetcher.py');
  if (!fs.existsSync(fetcherScript)) {
    throw new Error('Script media_fetcher.py tidak ditemukan di engine/');
  }

  const query = String(body.query || '').trim();
  if (!query) throw new Error('Query pencarian tidak boleh kosong');

  const source = String(body.source || 'auto').trim();
  const type = String(body.type || 'video').trim();
  const orientation = String(body.orientation || 'all').trim();
  const limit = Math.max(1, Math.min(20, parseInt(body.limit || '8', 10)));

  const args = [
    fetcherScript, 'search',
    '--query', query,
    '--source', source,
    '--type', type,
    '--orientation', orientation,
    '--limit', String(limit)
  ];

  const env = getAntigravityEnv(false);
  env.BRIDGE_PORT = String(PORT);

  const { stdout } = await execFileAsync(pythonBin, args, { env, cwd: CONTENT_STUDIO_DIR, timeout: 45000 });
  const cleanOut = stripAnsi(stdout).trim();
  try {
    return JSON.parse(cleanOut);
  } catch (e) {
    return [];
  }
}

async function downloadMedia(body) {
  const pythonBin = resolvePythonBin();
  const fetcherScript = path.join(CONTENT_STUDIO_DIR, 'engine', 'media_fetcher.py');
  if (!fs.existsSync(fetcherScript)) {
    throw new Error('Script media_fetcher.py tidak ditemukan di engine/');
  }

  const url = String(body.url || '').trim();
  if (!url) throw new Error('URL unduhan tidak boleh kosong');

  const args = [fetcherScript, 'download', '--url', url];
  if (body.filename) args.push('--filename', String(body.filename).trim());
  if (body.project) args.push('--project', path.basename(String(body.project).trim()));
  if (body.audioOnly || body.audio_only) args.push('--audio-only');
  if (body.start) args.push('--start', String(body.start).trim());
  if (body.end) args.push('--end', String(body.end).trim());

  const env = getAntigravityEnv(false);
  env.BRIDGE_PORT = String(PORT);

  // Timeout aman 10 menit (600.000 ms) untuk video panjang
  const { stdout } = await execFileAsync(pythonBin, args, { env, cwd: CONTENT_STUDIO_DIR, timeout: 600000 });
  const cleanOut = stripAnsi(stdout).trim();
  try {
    return JSON.parse(cleanOut);
  } catch (e) {
    return { status: 'ok', raw: cleanOut };
  }
}

async function updateYtdlp() {
  const pythonBin = resolvePythonBin();
  const fetcherScript = path.join(CONTENT_STUDIO_DIR, 'engine', 'media_fetcher.py');
  if (!fs.existsSync(fetcherScript)) {
    throw new Error('Script media_fetcher.py tidak ditemukan di engine/');
  }

  const env = getAntigravityEnv(false);
  env.BRIDGE_PORT = String(PORT);

  const { stdout } = await execFileAsync(pythonBin, [fetcherScript, 'update-ytdlp'], { env, cwd: CONTENT_STUDIO_DIR, timeout: 90000 });
  const cleanOut = stripAnsi(stdout).trim();
  try {
    return JSON.parse(cleanOut);
  } catch (e) {
    return { status: 'ok', raw: cleanOut };
  }
}

function listStudioSkills() {
  const skills = [];
  const searchDirs = [
    path.join(CONTENT_STUDIO_DIR, '.agents', 'skills'),
    path.join(HOME_DIR, '.gemini', 'antigravity-app', 'builtin', 'skills'),
  ];
  const seenIds = new Set();

  for (const sDir of searchDirs) {
    if (!fs.existsSync(sDir)) continue;
    try {
      const entries = fs.readdirSync(sDir, { withFileTypes: true });
      for (const entry of entries) {
        if (!entry.isDirectory()) continue;
        const skillName = entry.name;
        if (seenIds.has(skillName)) continue;
        const skillMd = path.join(sDir, skillName, 'SKILL.md');
        let title = skillName;
        let desc = 'Antigravity specialized agent skill';
        if (fs.existsSync(skillMd)) {
          try {
            const raw = fs.readFileSync(skillMd, 'utf8');
            const nameMatch = raw.match(/^name:\s*(.+)$/m);
            const descMatch = raw.match(/^description:\s*(.+)$/m);
            if (nameMatch) title = nameMatch[1].trim();
            if (descMatch) desc = descMatch[1].trim();
          } catch (_) {}
        }
        seenIds.add(skillName);
        skills.push({
          id: skillName,
          name: title,
          description: desc,
          path: path.relative(CONTENT_STUDIO_DIR, path.join(sDir, skillName)) || skillName,
          enabled: true,
        });
      }
    } catch (_) {}
  }
  return skills;
}

function listMcpServers() {
  const mcpList = [];
  const possibleConfigs = [
    path.join(HOME_DIR, '.gemini', 'config', 'mcp_config.json'),
    path.join(HOME_DIR, '.config', 'antigravity', 'mcp_config.json'),
  ];

  for (const cfgPath of possibleConfigs) {
    if (!fs.existsSync(cfgPath)) continue;
    try {
      const raw = fs.readFileSync(cfgPath, 'utf8');
      const parsed = JSON.parse(raw);
      const servers = parsed.mcpServers || {};
      for (const [id, srv] of Object.entries(servers)) {
        mcpList.push({
          id,
          name: id,
          type: srv.serverUrl ? 'Remote' : 'Local CLI',
          target: srv.serverUrl || (srv.command ? `${srv.command} ${(srv.args || []).join(' ')}` : ''),
          status: 'Configured',
        });
      }
      if (mcpList.length > 0) break;
    } catch (_) {}
  }

  if (mcpList.length === 0) {
    const mcpFolder = path.join(HOME_DIR, '.gemini', 'antigravity-app', 'mcp');
    if (fs.existsSync(mcpFolder)) {
      try {
        const dirs = fs.readdirSync(mcpFolder, { withFileTypes: true });
        for (const d of dirs) {
          if (d.isDirectory()) {
            mcpList.push({
              id: d.name,
              name: d.name,
              type: 'Tool Server',
              target: path.join(mcpFolder, d.name),
              status: 'Ready',
            });
          }
        }
      } catch (_) {}
    }
  }

  return mcpList;
}

// ── HTTP Router ─────────────────────────────────────────────────────────────

const server = http.createServer(async (req, res) => {
  req.on('error', () => {});
  res.on('error', () => {});
  const urlObj = new URL(req.url, `http://${HOST}:${PORT}`);
  const pathname = urlObj.pathname;

  if (req.method === 'GET' && pathname === '/health') {
    const st = readState();
    const active = ensureActiveSession();
    const authenticated = fs.existsSync(AUTH_MARKER_FILE);
    return sendJson(res, 200, {
      status: 'ok',
      engine: 'antigravity',
      authenticated: authenticated,
      logged_in: authenticated,
      auth_in_progress: Boolean(activeAuthProc),
      active_session_id: active.id,
      active_workspace: st.active_workspace || '',
      last_auth_error: lastAuthError,
      antigravity_installed: fs.existsSync(ANTIGRAVITY_BIN),
      pty_bridge_available: Boolean(resolvePtyBridge()),
    });
  }

  // ── Auth Endpoints ────────────────────────────────────────────────────────
  if (req.method === 'POST' && pathname === '/auth/start') {
    return handleAuthStart(res);
  }

  if (req.method === 'POST' && pathname === '/auth/cancel') {
    if (activeAuthProc) {
      try { activeAuthProc.kill('SIGTERM'); } catch (_) {}
      activeAuthProc = null;
    }
    lastAuthError = null;
    return sendJson(res, 200, { status: 'ok', cancelled: true });
  }

  if (req.method === 'POST' && pathname === '/auth/code') {
    return handleAuthCode(req, res);
  }

  // ── Channels Endpoints ────────────────────────────────────────────────────
  if (req.method === 'GET' && pathname === '/channels') {
    const channels = readChannels();
    return sendJson(res, 200, { status: 'ok', channels });
  }

  if (req.method === 'POST' && pathname === '/channels') {
    let body = {};
    try { body = await readJsonBody(req); } catch (_) {}
    try {
      const chan = createChannel(body);
      return sendJson(res, 200, { status: 'ok', channel: chan });
    } catch (e) {
      return sendJson(res, 400, { status: 'error', error: e.message || 'Gagal membuat channel' });
    }
  }

  const chanMatch = pathname.match(/^\/channels\/([^\/]+)$/);
  if (req.method === 'PUT' && chanMatch) {
    const chanId = decodeURIComponent(chanMatch[1]);
    let body = {};
    try { body = await readJsonBody(req); } catch (_) {}
    try {
      const updated = updateChannel(chanId, body);
      return sendJson(res, 200, { status: 'ok', channel: updated });
    } catch (e) {
      return sendJson(res, 400, { status: 'error', error: e.message || 'Gagal memperbarui channel' });
    }
  }

  if (req.method === 'DELETE' && chanMatch) {
    const chanId = decodeURIComponent(chanMatch[1]);
    try {
      const result = deleteChannel(chanId);
      return sendJson(res, 200, { status: 'ok', ...result });
    } catch (e) {
      return sendJson(res, 400, { status: 'error', error: e.message || 'Gagal menghapus channel' });
    }
  }

  const chanDnaMatch = pathname.match(/^\/channels\/([^\/]+)\/extract-dna$/);
  if (req.method === 'POST' && chanDnaMatch) {
    const chanId = decodeURIComponent(chanDnaMatch[1]);
    let body = {};
    try { body = await readJsonBody(req); } catch (_) {}
    try {
      const updated = await extractChannelDna(chanId, body.reference_text || body.text || '');
      return sendJson(res, 200, { status: 'ok', channel: updated });
    } catch (e) {
      return sendJson(res, 400, { status: 'error', error: e.message || 'Gagal mengekstrak DNA channel' });
    }
  }

  // ── Workspace Endpoints ───────────────────────────────────────────────────
  if (req.method === 'GET' && pathname === '/workspaces') {
    const workspaces = listWorkspaces();
    const st = readState();
    return sendJson(res, 200, {
      status: 'ok',
      active_workspace: st.active_workspace || '',
      workspaces,
    });
  }

  if (req.method === 'POST' && pathname === '/workspaces') {
    let body = {};
    try { body = await readJsonBody(req); } catch (_) {}
    try {
      const created = createWorkspace(body.name, body.channel_id || body.channelId || null);
      const st = readState();
      st.active_workspace = created.name;
      writeState(st);
      return sendJson(res, 200, { status: 'ok', workspace: created });
    } catch (e) {
      return sendJson(res, 400, { status: 'error', error: e.message || 'Gagal membuat workspace' });
    }
  }

  const wsProjMatch = pathname.match(/^\/workspaces\/([^\/]+)\/project$/);
  if (req.method === 'GET' && wsProjMatch) {
    const wsName = decodeURIComponent(wsProjMatch[1]);
    try {
      const proj = readWorkspaceProject(wsName);
      return sendJson(res, 200, { status: 'ok', workspace: wsName, project: proj });
    } catch (e) {
      return sendJson(res, 404, { status: 'error', error: e.message || 'Gagal membaca project.json' });
    }
  }

  if (req.method === 'PUT' && wsProjMatch) {
    const wsName = decodeURIComponent(wsProjMatch[1]);
    let body = {};
    try { body = await readJsonBody(req); } catch (_) {}
    try {
      const updated = writeWorkspaceProject(wsName, body.project || body);
      return sendJson(res, 200, { status: 'ok', workspace: wsName, project: updated });
    } catch (e) {
      return sendJson(res, 400, { status: 'error', error: e.message || 'Gagal menyimpan project.json' });
    }
  }

  const wsFilesMatch = pathname.match(/^\/workspaces\/([^\/]+)\/files$/);
  if (req.method === 'GET' && wsFilesMatch) {
    const wsName = decodeURIComponent(wsFilesMatch[1]);
    const files = scanWorkspaceFiles(wsName);
    if (!files) {
      return sendJson(res, 404, { status: 'error', error: `Workspace "${wsName}" tidak ditemukan` });
    }
    return sendJson(res, 200, { status: 'ok', workspace: wsName, files });
  }

  const wsDeleteMatch = pathname.match(/^\/workspaces\/([^\/]+)$/);
  if (req.method === 'DELETE' && wsDeleteMatch) {
    const wsName = decodeURIComponent(wsDeleteMatch[1]);
    try {
      const result = deleteWorkspace(wsName);
      return sendJson(res, 200, { status: 'ok', ...result });
    } catch (e) {
      return sendJson(res, 400, { status: 'error', error: e.message || 'Gagal menghapus workspace' });
    }
  }

  const wsRenderMatch = pathname.match(/^\/workspaces\/([^\/]+)\/render$/);
  if (req.method === 'POST' && wsRenderMatch) {
    const wsName = decodeURIComponent(wsRenderMatch[1]);
    const cleanName = path.basename(wsName);
    const wsPath = path.join(WORKSPACES_DIR, cleanName);
    if (!fs.existsSync(wsPath)) {
      return sendJson(res, 404, { status: 'error', error: `Workspace "${cleanName}" tidak ditemukan` });
    }

    let proj;
    try {
      proj = readWorkspaceProject(cleanName);
    } catch (e) {
      return sendJson(res, 400, { status: 'error', error: e.message || 'Gagal membaca project.json' });
    }

    if (!Array.isArray(proj.scenes) || proj.scenes.length === 0) {
      return sendJson(res, 400, { status: 'error', error: 'Tambahkan minimal 1 adegan sebelum render' });
    }

    const existingJob = renderJobs.get(cleanName);
    if (existingJob && existingJob.status === 'running') {
      return sendJson(res, 200, { status: 'ok', job_id: existingJob.id, message: 'Render job already running' });
    }

    let body = {};
    try { body = await readJsonBody(req); } catch (_) {}

    const job = {
      id: `render_${Date.now()}_${Math.random().toString(36).substring(2, 6)}`,
      workspace: cleanName,
      status: 'running',
      progress: 5,
      step: 'Memulai pipeline render...',
      output_file: null,
      size: 0,
      error: null,
      created_at: new Date().toISOString(),
    };
    renderJobs.set(cleanName, job);

    executeRenderPipeline(cleanName, proj, body, job).catch((err) => {
      job.status = 'error';
      job.error = err.message || 'Render error';
      job.step = 'Gagal: ' + (err.message || 'Render error');
    });

    return sendJson(res, 200, { status: 'ok', job_id: job.id, message: 'Render job started' });
  }

  const wsRenderStatusMatch = pathname.match(/^\/workspaces\/([^\/]+)\/render\/status$/);
  if (req.method === 'GET' && wsRenderStatusMatch) {
    const wsName = decodeURIComponent(wsRenderStatusMatch[1]);
    const cleanName = path.basename(wsName);
    const job = renderJobs.get(cleanName);
    if (!job) {
      return sendJson(res, 200, {
        status: 'idle',
        progress: 0,
        step: 'Belum ada proses render',
        output_file: null,
        size: 0,
        error: null,
      });
    }
    return sendJson(res, 200, job);
  }

  const wsSavePatMatch = pathname.match(/^\/workspaces\/([^\/]+)\/save-as-pattern$/);
  if (req.method === 'POST' && wsSavePatMatch) {
    const wsName = decodeURIComponent(wsSavePatMatch[1]);
    let body = {};
    try { body = await readJsonBody(req); } catch (_) {}
    try {
      const pat = saveWorkspaceAsPattern(wsName, body);
      return sendJson(res, 200, { status: 'ok', pattern: pat });
    } catch (e) {
      return sendJson(res, 400, { status: 'error', error: e.message || 'Gagal menyimpan pola dari proyek' });
    }
  }

  const wsApplyPatMatch = pathname.match(/^\/workspaces\/([^\/]+)\/apply-pattern$/);
  if (req.method === 'POST' && wsApplyPatMatch) {
    const wsName = decodeURIComponent(wsApplyPatMatch[1]);
    let body = {};
    try { body = await readJsonBody(req); } catch (_) {}
    try {
      const updatedProj = applyPatternToWorkspace(wsName, body);
      return sendJson(res, 200, { status: 'ok', project: updatedProj, scenes: updatedProj.scenes || [] });
    } catch (e) {
      return sendJson(res, 400, { status: 'error', error: e.message || 'Gagal menerapkan pola ke proyek' });
    }
  }

  const wsPromoteDnaMatch = pathname.match(/^\/workspaces\/([^\/]+)\/promote-dna$/);
  if (req.method === 'POST' && wsPromoteDnaMatch) {
    const wsName = decodeURIComponent(wsPromoteDnaMatch[1]);
    try {
      const result = promoteWorkspaceDna(wsName);
      return sendJson(res, 200, { status: 'ok', ...result });
    } catch (e) {
      return sendJson(res, 400, { status: 'error', error: e.message || 'Gagal mempromosikan ritme ke DNA channel' });
    }
  }

  const wsSyncVoMatch = pathname.match(/^\/workspaces\/([^\/]+)\/sync-vo-duration$/);
  if (req.method === 'POST' && wsSyncVoMatch) {
    const wsName = decodeURIComponent(wsSyncVoMatch[1]);
    try {
      const result = await syncVoDuration(wsName);
      return sendJson(res, 200, result);
    } catch (e) {
      return sendJson(res, 400, { status: 'error', error: e.message || 'Gagal sinkronisasi durasi audio VO' });
    }
  }

  const wsPubKitMatch = pathname.match(/^\/workspaces\/([^\/]+)\/publish-kit$/);
  if (req.method === 'POST' && wsPubKitMatch) {
    const wsName = decodeURIComponent(wsPubKitMatch[1]);
    try {
      const kit = await generatePublishKit(wsName);
      return sendJson(res, 200, { status: 'ok', publish_kit: kit });
    } catch (e) {
      return sendJson(res, 400, { status: 'error', error: e.message || 'Gagal membuat Publish Kit' });
    }
  }

  // ── Living Patterns Endpoints ─────────────────────────────────────────────
  if (req.method === 'GET' && pathname === '/patterns') {
    const patterns = readPatterns();
    return sendJson(res, 200, { status: 'ok', patterns });
  }

  if (req.method === 'POST' && pathname === '/patterns') {
    let body = {};
    try { body = await readJsonBody(req); } catch (_) {}
    try {
      const created = createPattern(body);
      return sendJson(res, 200, { status: 'ok', pattern: created });
    } catch (e) {
      return sendJson(res, 400, { status: 'error', error: e.message || 'Gagal membuat pola ritme' });
    }
  }

  const patDeleteMatch = pathname.match(/^\/patterns\/([^\/]+)$/);
  if (req.method === 'DELETE' && patDeleteMatch) {
    const patId = decodeURIComponent(patDeleteMatch[1]);
    try {
      const result = deletePattern(patId);
      return sendJson(res, 200, { status: 'ok', ...result });
    } catch (e) {
      return sendJson(res, 400, { status: 'error', error: e.message || 'Gagal menghapus pola ritme' });
    }
  }

  // ── Asset Library Endpoints ───────────────────────────────────────────────
  if (req.method === 'GET' && pathname === '/library') {
    const category = urlObj.searchParams.get('category');
    const assets = listLibraryAssets(category);
    return sendJson(res, 200, { status: 'ok', assets });
  }

  const libDeleteMatch = pathname.match(/^\/library\/([^\/]+)\/([^\/]+)$/);
  if (req.method === 'DELETE' && libDeleteMatch) {
    const cat = decodeURIComponent(libDeleteMatch[1]);
    const name = decodeURIComponent(libDeleteMatch[2]);
    try {
      const result = deleteLibraryAsset(cat, name);
      return sendJson(res, 200, { status: 'ok', ...result });
    } catch (e) {
      return sendJson(res, 400, { status: 'error', error: e.message || 'Gagal menghapus aset library' });
    }
  }

  if (req.method === 'POST' && pathname === '/library/copy-to-workspace') {
    let body = {};
    try { body = await readJsonBody(req); } catch (_) {}
    try {
      const result = copyLibraryAssetToWorkspace(
        body.category,
        body.file_name || body.fileName || body.filename || body.name,
        body.workspace,
        body.target_dir
      );
      return sendJson(res, 200, { status: 'ok', ...result });
    } catch (e) {
      return sendJson(res, 400, { status: 'error', error: e.message || 'Gagal menyalin aset ke workspace' });
    }
  }

  // ── Sessions Endpoints ────────────────────────────────────────────────────
  if (req.method === 'GET' && pathname === '/sessions') {
    const st = readState();
    const sessions = listSessions();
    return sendJson(res, 200, {
      status: 'ok',
      active_session_id: st.active_session_id || (sessions[0] ? sessions[0].id : ''),
      active_workspace: st.active_workspace || '',
      sessions,
    });
  }

  if (req.method === 'GET' && pathname.startsWith('/sessions/')) {
    const id = pathname.slice('/sessions/'.length);
    const ses = loadSession(id);
    if (!ses) return sendJson(res, 404, { status: 'error', error: 'Sesi tidak ditemukan' });
    const st = readState();
    st.active_session_id = ses.id;
    if (ses.workspace) st.active_workspace = ses.workspace;
    writeState(st);
    return sendJson(res, 200, { status: 'ok', session: ses });
  }

  if (req.method === 'POST' && pathname === '/sessions') {
    let body = {};
    try { body = await readJsonBody(req); } catch (_) {}
    if (body.id) {
      const existing = loadSession(body.id);
      if (existing) {
        const st = readState();
        st.active_session_id = existing.id;
        if (existing.workspace) st.active_workspace = existing.workspace;
        writeState(st);
        return sendJson(res, 200, { status: 'ok', session: existing });
      }
    }
    const created = createSession(body.title || 'Sesi Baru', body.workspace || '');
    return sendJson(res, 200, { status: 'ok', session: created });
  }

  if (req.method === 'DELETE' && pathname.startsWith('/sessions/')) {
    const id = path.basename(pathname.slice('/sessions/'.length));
    const filePath = path.join(SESSIONS_DIR, `${id}.json`);
    if (fs.existsSync(filePath)) {
      fs.unlinkSync(filePath);
    }
    const st = readState();
    if (st.active_session_id === id) {
      st.active_session_id = '';
      writeState(st);
    }
    return sendJson(res, 200, { status: 'ok', deleted: id });
  }


  // ── Unified Agent Hub Endpoints (V3.7) ────────────────────────────────────
  if (req.method === 'GET' && pathname === '/api/models') {
    try {
      const { catalog, usage } = await buildHubCatalog();
      return sendJson(res, 200, {
        status: 'ok',
        auto: { provider: 'auto', label: 'Auto (Terbaik per Tugas)' },
        active_provider: catalog.active_provider,
        active_model: catalog.active_model,
        reasoning_effort: catalog.reasoning_effort,
        auto_fallback: catalog.auto_fallback,
        fallback_order: catalog.fallback_order,
        providers: catalog.providers,
        quota: usage.providers || {},
        usage_day: usage.day || '',
        usage_month: usage.month || '',
        last_sync: usage.last_sync || '',
      });
    } catch (e) {
      return sendJson(res, 500, { status: 'error', error: e.message });
    }
  }

  if (req.method === 'POST' && pathname === '/api/models/refresh') {
    try {
      const result = await runStudioPython(['-m', 'engine.usage_tracker', 'refresh'], 90000);
      return sendJson(res, 200, { status: 'ok', ...result });
    } catch (e) {
      return sendJson(res, 500, { status: 'error', error: e.message });
    }
  }

  if (req.method === 'GET' && pathname === '/api/settings/providers') {
    try {
      const settings = await runStudioPython(['-m', 'engine.provider_config', 'settings'], 30000);
      const { catalog, usage } = await buildHubCatalog();
      return sendJson(res, 200, {
        status: 'ok', ...settings, providers: catalog.providers,
        quota: usage.providers || {}, last_sync: usage.last_sync || '',
      });
    } catch (e) {
      return sendJson(res, 500, { status: 'error', error: e.message });
    }
  }

  if (req.method === 'POST' && pathname === '/api/settings/providers') {
    let body;
    try { body = await readJsonBody(req); } catch (_) { return sendJson(res, 400, { status: 'error', error: 'JSON tidak valid' }); }
    try {
      const saved = await runStudioPython(
        ['-m', 'engine.provider_config', 'save-settings', '--json', JSON.stringify(body)], 30000);
      return sendJson(res, 200, { status: 'ok', ...saved });
    } catch (e) {
      return sendJson(res, 500, { status: 'error', error: e.message });
    }
  }

  if (req.method === 'POST' && pathname === '/api/upload-attachment') {
    const rawName = String(req.headers['x-file-name'] || query.name || 'lampiran');
    const baseName = path.basename(rawName).replace(/[^A-Za-z0-9._-]/g, '_').slice(0, 80) || 'lampiran';
    const ext = path.extname(baseName).toLowerCase();
    const allowed = ['.jpg', '.jpeg', '.png', '.webp', '.gif', '.bmp', '.heic', '.mp4', '.mov', '.mkv', '.webm', '.avi'];
    if (!allowed.includes(ext)) {
      return sendJson(res, 400, { status: 'error', error: 'Format lampiran tidak didukung' });
    }
    try {
      const buf = await readRawBody(req, 25 * 1024 * 1024);
      if (!buf || buf.length === 0) {
        return sendJson(res, 400, { status: 'error', error: 'File kosong' });
      }
      const attachDir = path.join(WORKSPACES_DIR, '_attachments');
      fs.mkdirSync(attachDir, { recursive: true });
      const stored = `${Date.now()}_${baseName}`;
      const fullPath = path.join(attachDir, stored);
      fs.writeFileSync(fullPath, buf);
      return sendJson(res, 200, {
        status: 'ok',
        path: fullPath,
        relative_path: path.join('workspaces', '_attachments', stored),
        name: baseName,
        kind: ['.mp4', '.mov', '.mkv', '.webm', '.avi'].includes(ext) ? 'video' : 'image',
        size: buf.length,
      });
    } catch (e) {
      return sendJson(res, 500, { status: 'error', error: e.message });
    }
  }

  // ── Chat Endpoints ────────────────────────────────────────────────────────
  if (req.method === 'POST' && pathname === '/chat/stop') {
    if (activeChatProc) {
      try {
        const p = activeChatProc;
        p.kill('SIGTERM');
        const timer = setTimeout(() => {
          try { if (!p.killed) p.kill('SIGKILL'); } catch (_) {}
        }, 1000);
        p.once('exit', () => clearTimeout(timer));
      } catch (_) {}
      activeChatProc = null;
    }
    return sendJson(res, 200, { status: 'ok', stopped: true });
  }

  if (req.method === 'POST' && pathname === '/chat') {
    return handleChat(req, res);
  }

  // ── Media Engine & Stock Endpoints ─────────────────────────────────────────
  if (req.method === 'GET' && pathname === '/media/config') {
    const cfg = getMediaConfig();
    return sendJson(res, 200, { status: 'ok', ...cfg });
  }

  if (req.method === 'POST' && pathname === '/media/config') {
    let body;
    try { body = await readJsonBody(req); } catch (_) { return sendJson(res, 400, { status: 'error', error: 'JSON tidak valid' }); }
    const updated = saveMediaConfig(body);
    return sendJson(res, 200, { status: 'ok', ...updated });
  }

  if (req.method === 'POST' && pathname === '/media/search') {
    let body;
    try { body = await readJsonBody(req); } catch (_) { return sendJson(res, 400, { status: 'error', error: 'JSON tidak valid' }); }
    try {
      const items = await searchMedia(body);
      return sendJson(res, 200, { status: 'ok', items });
    } catch (e) {
      return sendJson(res, 500, { status: 'error', error: e.message });
    }
  }

  if (req.method === 'POST' && pathname === '/media/download') {
    let body;
    try { body = await readJsonBody(req); } catch (_) { return sendJson(res, 400, { status: 'error', error: 'JSON tidak valid' }); }
    try {
      const result = await downloadMedia(body);
      return sendJson(res, 200, { status: 'ok', ...result });
    } catch (e) {
      return sendJson(res, 500, { status: 'error', error: e.message });
    }
  }

  if (req.method === 'POST' && pathname === '/media/update-ytdlp') {
    try {
      const result = await updateYtdlp();
      return sendJson(res, 200, { status: 'ok', ...result });
    } catch (e) {
      return sendJson(res, 500, { status: 'error', error: e.message });
    }
  }

  // ── Memory Endpoints (Cross-Session Project & Global) ─────────────────────
  if (req.method === 'GET' && pathname === '/memory') {
    const qProject = query.project ? path.basename(String(query.project).trim()) : '';
    const globalMem = readMemory('');
    const projectMem = qProject ? readMemory(qProject) : [];
    return sendJson(res, 200, { status: 'ok', project: qProject, projectMemory: projectMem, globalMemory: globalMem });
  }

  if (req.method === 'POST' && pathname === '/memory') {
    let body;
    try {
      body = await readJsonBody(req);
    } catch (_) {
      return sendJson(res, 400, { status: 'error', error: 'JSON tidak valid' });
    }
    const qProject = body.project ? path.basename(String(body.project).trim()) : '';
    const note = String(body.note || '').trim();
    if (!note) {
      return sendJson(res, 400, { status: 'error', error: 'Catatan memori kosong' });
    }
    const cat = ['decision', 'style', 'rejected', 'fact'].includes(body.category) ? body.category : 'decision';
    const entry = {
      id: `mem_${Date.now()}`,
      note,
      category: cat,
      createdAt: new Date().toISOString()
    };
    const items = readMemory(qProject);
    items.push(entry);
    writeMemory(qProject, items);
    return sendJson(res, 200, { status: 'ok', project: qProject, entry });
  }

  if (req.method === 'DELETE' && pathname === '/memory') {
    let body = {};
    try {
      body = await readJsonBody(req);
    } catch (_) {}
    const qProject = (body.project || query.project) ? path.basename(String(body.project || query.project).trim()) : '';
    const memId = String(body.id || query.id || '').trim();
    if (!memId) {
      return sendJson(res, 400, { status: 'error', error: 'ID memori kosong' });
    }
    let items = readMemory(qProject);
    items = items.filter((m) => m.id !== memId);
    writeMemory(qProject, items);
    return sendJson(res, 200, { status: 'ok', project: qProject, removed_id: memId });
  }

  // ── Extensions: Skills & MCP Endpoints ────────────────────────────────────
  if (req.method === 'GET' && pathname === '/extensions/skills') {
    const skills = listStudioSkills();
    return sendJson(res, 200, { status: 'ok', skills });
  }

  if (req.method === 'GET' && pathname === '/extensions/mcp') {
    const mcp = listMcpServers();
    return sendJson(res, 200, { status: 'ok', mcp });
  }

  // ── Media Indexer & Streamer Endpoints (V3.5) ──────────────────────────────
  if (req.method === 'GET' && pathname === '/api/media/index') {
    return handleMediaIndex(req, res, urlObj);
  }

  if (req.method === 'GET' && pathname === '/api/media/stream') {
    return handleMediaStream(req, res, urlObj);
  }

  if (req.method === 'GET' && pathname === '/api/media/thumb') {
    handleMediaThumb(req, res, urlObj).catch((err) => {
      try {
        res.statusCode = 500;
        res.end(`Gagal membuat thumbnail: ${err.message}`);
      } catch (_) {}
    });
    return;
  }

  if (req.method === 'POST' && pathname === '/api/media/delete') {
    handleMediaDelete(req, res).catch(() => {
      try {
        sendJson(res, 500, { ok: false, error: 'Gagal menghapus media', deleted: [], failed: [] });
      } catch (_) {}
    });
    return;
  }

  // ── V3.7 Referensi Jangkar, Project, Chat Isolasi, Galeri, Siap Upload ────
  // Semua endpoint di bawah mendelegasikan ke engine/studio_cli.py (sumber
  // kebenaran tunggal: engine/workspace_anchor.py). Tidak ada logika tulis
  // langsung ke workspace.json dari JS.
  const runAnchorCli = async (args, timeoutMs = 60000) => {
    try {
      const out = await runStudioPython(['-m', 'engine.studio_cli', 'ws', ...args], timeoutMs);
      if (out && typeof out === 'object') return out;
      return { status: 'error', error: 'Output CLI tidak valid' };
    } catch (e) {
      return { status: 'error', error: e.message || 'Gagal menjalankan CLI' };
    }
  };
  const wsParam = () => String(urlObj.searchParams.get('workspace') || '').trim();
  const projParam = () => String(urlObj.searchParams.get('project') || '').trim();

  if (req.method === 'GET' && pathname === '/api/workspace') {
    if (!wsParam()) return sendJson(res, 400, { status: 'error', error: 'Parameter workspace wajib' });
    return sendJson(res, 200, await runAnchorCli(['--action', 'workspace-get', '--workspace', wsParam()]));
  }

  // Simpan Aturan Workspace dari form edit (satu-satunya jalur tulis aturan)
  if (req.method === 'POST' && pathname === '/api/workspace/rules') {
    let body = {};
    try { body = await readJsonBody(req); } catch (_) { return sendJson(res, 400, { status: 'error', error: 'JSON tidak valid' }); }
    const ws = String(body.workspace || wsParam() || '').trim();
    if (!ws) return sendJson(res, 400, { status: 'error', error: 'Parameter workspace wajib' });
    return sendJson(res, 200, await runAnchorCli(['--action', 'workspace-rules-save', '--workspace', ws,
      '--rules', String(body.rules || '')]));
  }

  // CRUD Referensi Jangkar (opsional, terisolasi per Workspace)
  if (req.method === 'GET' && pathname === '/api/workspace/anchor') {
    if (!wsParam()) return sendJson(res, 400, { status: 'error', error: 'Parameter workspace wajib' });
    return sendJson(res, 200, await runAnchorCli(['--action', 'anchor-list', '--workspace', wsParam()]));
  }

  if (req.method === 'POST' && pathname === '/api/workspace/anchor') {
    let body = {};
    try { body = await readJsonBody(req); } catch (_) { return sendJson(res, 400, { status: 'error', error: 'JSON tidak valid' }); }
    const ws = String(body.workspace || wsParam() || '').trim();
    if (!ws) return sendJson(res, 400, { status: 'error', error: 'Parameter workspace wajib' });
    const args = ['--action', 'anchor-add', '--workspace', ws,
      '--source-url', String(body.source_url || body.url || ''),
      '--source-title', String(body.source_title || body.title || ''),
      '--transcript', String(body.transcript || ''),
      '--transcript-mode', String(body.transcript_mode || 'narasi'),
      '--domain', String(body.domain || ''),
      '--mechanics', String(body.mechanics || ''),
      '--presentation-style', String(body.presentation_style || '')];
    if (body.confirmed) args.push('--confirmed');
    return sendJson(res, 200, await runAnchorCli(args));
  }

  const anchorMatch = pathname.match(/^\/api\/workspace\/anchor\/([^\/]+)$/);
  if (anchorMatch && (req.method === 'PUT' || req.method === 'DELETE')) {
    const anchorId = decodeURIComponent(anchorMatch[1]);
    let body = {};
    try { body = await readJsonBody(req); } catch (_) {}
    const ws = String(body.workspace || wsParam() || '').trim();
    if (!ws) return sendJson(res, 400, { status: 'error', error: 'Parameter workspace wajib' });
    if (req.method === 'DELETE') {
      return sendJson(res, 200, await runAnchorCli(['--action', 'anchor-remove', '--workspace', ws, '--anchor-id', anchorId]));
    }
    const args = ['--action', 'anchor-edit', '--workspace', ws, '--anchor-id', anchorId];
    for (const [key, flag] of [['transcript', '--transcript'], ['transcript_mode', '--transcript-mode'],
      ['domain', '--domain'], ['mechanics', '--mechanics'], ['presentation_style', '--presentation-style']]) {
      if (body[key] !== undefined && body[key] !== null) args.push(flag, String(body[key]));
    }
    if (body.confirmed) args.push('--confirmed');
    return sendJson(res, 200, await runAnchorCli(args));
  }

  // Project per Workspace (anti-eps) + chat.json terisolasi
  if (req.method === 'GET' && pathname === '/api/workspace/projects') {
    if (!wsParam()) return sendJson(res, 400, { status: 'error', error: 'Parameter workspace wajib' });
    return sendJson(res, 200, await runAnchorCli(['--action', 'project-list', '--workspace', wsParam()]));
  }

  if (req.method === 'POST' && pathname === '/api/workspace/projects') {
    let body = {};
    try { body = await readJsonBody(req); } catch (_) { return sendJson(res, 400, { status: 'error', error: 'JSON tidak valid' }); }
    const ws = String(body.workspace || wsParam() || '').trim();
    const project = String(body.project || body.name || '').trim();
    if (!ws || !project) return sendJson(res, 400, { status: 'error', error: 'workspace & project wajib' });
    return sendJson(res, 200, await runAnchorCli(['--action', 'project-create', '--workspace', ws, '--project', project]));
  }

  // Ubah nama / hapus Project (menu "..." di daftar Project Workspace)
  if (req.method === 'POST' && pathname === '/api/workspace/project/rename') {
    let body = {};
    try { body = await readJsonBody(req); } catch (_) { return sendJson(res, 400, { status: 'error', error: 'JSON tidak valid' }); }
    const ws = String(body.workspace || wsParam() || '').trim();
    const project = String(body.project || '').trim();
    const newName = String(body.new_name || body.name || '').trim();
    if (!ws || !project || !newName) return sendJson(res, 400, { status: 'error', error: 'workspace, project & new_name wajib' });
    return sendJson(res, 200, await runAnchorCli(['--action', 'project-rename', '--workspace', ws,
      '--project', project, '--new-name', newName]));
  }

  if (req.method === 'POST' && pathname === '/api/workspace/project/delete') {
    let body = {};
    try { body = await readJsonBody(req); } catch (_) { return sendJson(res, 400, { status: 'error', error: 'JSON tidak valid' }); }
    const ws = String(body.workspace || wsParam() || '').trim();
    const project = String(body.project || '').trim();
    if (!ws || !project) return sendJson(res, 400, { status: 'error', error: 'workspace & project wajib' });
    return sendJson(res, 200, await runAnchorCli(['--action', 'project-delete', '--workspace', ws,
      '--project', project]));
  }

  if (req.method === 'GET' && pathname === '/api/workspace/chat') {
    if (!wsParam() || !projParam()) return sendJson(res, 400, { status: 'error', error: 'workspace & project wajib' });
    return sendJson(res, 200, await runAnchorCli(['--action', 'chat-load', '--workspace', wsParam(), '--project', projParam()]));
  }

  if (req.method === 'POST' && pathname === '/api/workspace/chat') {
    let body = {};
    try { body = await readJsonBody(req); } catch (_) { return sendJson(res, 400, { status: 'error', error: 'JSON tidak valid' }); }
    const ws = String(body.workspace || wsParam() || '').trim();
    const project = String(body.project || projParam() || '').trim();
    if (!ws || !project) return sendJson(res, 400, { status: 'error', error: 'workspace & project wajib' });
    return sendJson(res, 200, await runAnchorCli(['--action', 'chat-append', '--workspace', ws,
      '--project', project, '--role', String(body.role || 'user'), '--content', String(body.content || '')]));
  }

  // Sesi Beranda (tanpa Workspace) terisolasi
  if (req.method === 'GET' && pathname === '/api/home/chat') {
    return sendJson(res, 200, await runAnchorCli(['--action', 'home-chat-load']));
  }

  if (req.method === 'POST' && pathname === '/api/home/chat') {
    let body = {};
    try { body = await readJsonBody(req); } catch (_) { return sendJson(res, 400, { status: 'error', error: 'JSON tidak valid' }); }
    return sendJson(res, 200, await runAnchorCli(['--action', 'home-chat-append',
      '--role', String(body.role || 'user'), '--content', String(body.content || '')]));
  }

  // Kartu Usulan Workspace: simpan draf → konfirmasi (satu-satunya jalur tulis)
  if (req.method === 'POST' && pathname === '/api/workspace/proposal') {
    let body = {};
    try { body = await readJsonBody(req); } catch (_) { return sendJson(res, 400, { status: 'error', error: 'JSON tidak valid' }); }
    const ws = String(body.workspace || wsParam() || '').trim();
    if (!ws) return sendJson(res, 400, { status: 'error', error: 'Parameter workspace wajib' });
    return sendJson(res, 200, await runAnchorCli(['--action', 'proposal-save', '--workspace', ws,
      '--proposal-json', JSON.stringify(body.proposal || body)]));
  }

  if (req.method === 'POST' && pathname === '/api/workspace/proposal/confirm') {
    let body = {};
    try { body = await readJsonBody(req); } catch (_) {}
    const ws = String(body.workspace || wsParam() || '').trim();
    if (!ws) return sendJson(res, 400, { status: 'error', error: 'Parameter workspace wajib' });
    return sendJson(res, 200, await runAnchorCli(['--action', 'proposal-confirm', '--workspace', ws]));
  }

  // TINGKAT 2 — Galeri terisolasi per Workspace + Album + paginasi (24/item)
  if (req.method === 'GET' && pathname === '/api/workspace/gallery') {
    if (!wsParam()) return sendJson(res, 400, { status: 'error', error: 'Parameter workspace wajib' });
    return sendJson(res, 200, await runAnchorCli(['--action', 'gallery', '--workspace', wsParam(),
      '--album', String(urlObj.searchParams.get('album') || ''),
      '--kind', String(urlObj.searchParams.get('kind') || 'all'),
      '--media-type', String(urlObj.searchParams.get('type') || urlObj.searchParams.get('media_type') || ''),
      '--project', projParam(), '--ratio', String(urlObj.searchParams.get('ratio') || ''),
      '--offset', String(urlObj.searchParams.get('offset') || '0'),
      '--limit', String(urlObj.searchParams.get('limit') || '24')]));
  }

  // TINGKAT 1 — Galeri Umum lintas Workspace + library media bersama + Album
  if (req.method === 'GET' && pathname === '/api/gallery/global') {
    return sendJson(res, 200, await runAnchorCli(['--action', 'gallery-global',
      '--album', String(urlObj.searchParams.get('album') || ''),
      '--kind', String(urlObj.searchParams.get('kind') || 'all'),
      '--workspace', String(urlObj.searchParams.get('workspace') || ''),
      '--media-type', String(urlObj.searchParams.get('type') || urlObj.searchParams.get('media_type') || ''),
      '--ratio', String(urlObj.searchParams.get('ratio') || ''),
      '--offset', String(urlObj.searchParams.get('offset') || '0'),
      '--limit', String(urlObj.searchParams.get('limit') || '24')]));
  }

  // TINGKAT 3 — Media Project (milik + referensi bahan yang dipakai)
  if (req.method === 'GET' && pathname === '/api/workspace/project/media') {
    if (!wsParam() || !projParam()) return sendJson(res, 400, { status: 'error', error: 'workspace & project wajib' });
    return sendJson(res, 200, await runAnchorCli(['--action', 'project-media', '--workspace', wsParam(), '--project', projParam()]));
  }

  // Pakai bahan bersama di Project lain TANPA menyalin file fisik
  if (req.method === 'POST' && pathname === '/api/gallery/reuse') {
    let body = {};
    try { body = await readJsonBody(req); } catch (_) { return sendJson(res, 400, { status: 'error', error: 'JSON tidak valid' }); }
    const source = String(body.source_path || body.path || '').trim();
    const targetWs = String(body.target_workspace || body.workspace || '').trim();
    const targetProject = String(body.target_project || body.project || '').trim();
    if (!source || !targetWs || !targetProject) {
      return sendJson(res, 400, { status: 'error', error: 'source_path, target_workspace & target_project wajib' });
    }
    return sendJson(res, 200, await runAnchorCli(['--action', 'gallery-reuse',
      '--source-path', source, '--target-workspace', targetWs, '--target-project', targetProject]));
  }

  // Laporan referensi sebelum hapus fisik (dipakai dialog proteksi)
  if (req.method === 'GET' && pathname === '/api/gallery/references') {
    const source = String(urlObj.searchParams.get('path') || urlObj.searchParams.get('source_path') || '').trim();
    if (!source) return sendJson(res, 400, { status: 'error', error: 'path wajib' });
    return sendJson(res, 200, await runAnchorCli(['--action', 'gallery-references', '--source-path', source]));
  }

  // Proteksi hapus: cek referensi dulu (detach vs delete_permanent)
  if (req.method === 'DELETE' && pathname === '/api/gallery/media') {
    let body = {};
    try { body = await readJsonBody(req); } catch (_) {}
    const paths = Array.isArray(body.paths) ? body.paths : (body.path ? [body.path] : []);
    const ws = String(body.workspace || wsParam() || '').trim();
    const project = String(body.project || projParam() || '').trim();
    const mode = String(body.mode || 'delete_permanent').trim();
    if (!paths.length) return sendJson(res, 400, { status: 'error', error: 'paths wajib' });
    return sendJson(res, 200, await runAnchorCli(['--action', 'gallery-delete',
      '--workspace', ws, '--project', project, '--mode', mode,
      '--paths', JSON.stringify(paths)]));
  }

  // Tool agen ON-DEMAND: cari bahan mentah saat dibutuhkan (tanpa suntik prompt)
  if (req.method === 'GET' && pathname === '/api/gallery/search') {
    return sendJson(res, 200, await runAnchorCli(['--action', 'gallery-search',
      '--query', String(urlObj.searchParams.get('q') || urlObj.searchParams.get('query') || ''),
      '--scope', String(urlObj.searchParams.get('scope') || 'workspace'),
      '--workspace', String(urlObj.searchParams.get('workspace') || wsParam() || ''),
      '--project', String(urlObj.searchParams.get('project') || projParam() || ''),
      '--media-type', String(urlObj.searchParams.get('type') || ''),
      '--limit', String(urlObj.searchParams.get('limit') || '12')]));
  }

  // Output Siap Upload (Judul / Deskripsi / Tag)
  if (req.method === 'GET' && pathname === '/api/workspace/publish-kit') {
    if (!wsParam() || !projParam()) return sendJson(res, 400, { status: 'error', error: 'workspace & project wajib' });
    return sendJson(res, 200, await runAnchorCli(['--action', 'publish-kit-get', '--workspace', wsParam(), '--project', projParam()]));
  }

  if (req.method === 'POST' && pathname === '/api/workspace/publish-kit') {
    let body = {};
    try { body = await readJsonBody(req); } catch (_) { return sendJson(res, 400, { status: 'error', error: 'JSON tidak valid' }); }
    const ws = String(body.workspace || wsParam() || '').trim();
    const project = String(body.project || projParam() || '').trim();
    if (!ws || !project) return sendJson(res, 400, { status: 'error', error: 'workspace & project wajib' });
    return sendJson(res, 200, await runAnchorCli(['--action', 'publish-kit-save', '--workspace', ws, '--project', project,
      '--title', String(body.title || ''), '--description', String(body.description || ''), '--tags', String(body.tags || '')]));
  }

  // Jembatan Beranda → Project baru di target Workspace
  if (req.method === 'POST' && pathname === '/api/workspace/bridge') {
    let body = {};
    try { body = await readJsonBody(req); } catch (_) { return sendJson(res, 400, { status: 'error', error: 'JSON tidak valid' }); }
    const ws = String(body.workspace || wsParam() || '').trim();
    const content = String(body.content || body.prompt || '').trim();
    if (!ws || !content) return sendJson(res, 400, { status: 'error', error: 'workspace & content wajib' });
    return sendJson(res, 200, await runAnchorCli(['--action', 'bridge', '--workspace', ws, '--content', content,
      '--role', String(body.role || 'user')]));
  }

  // Kontrol STOP (pembatalan proses) — flag dibaca operator/agent di tiap langkah
  if (req.method === 'POST' && pathname === '/api/run/stop') {
    let body = {};
    try { body = await readJsonBody(req); } catch (_) {}
    const scope = String(body.scope || body.workspace || wsParam() || 'default').trim() || 'default';
    const flag = await runAnchorCli(['--action', 'stop', '--workspace', scope]);
    // Hanya hentikan proses milik scope ini; run Project lain tidak boleh ikut mati.
    const scopedRuns = scope === 'all' ? [...activeRuns.values()] : listActiveRuns(scope, '');
    const shouldKill = scope === 'all' || scopedRuns.length > 0 || activeRuns.size === 0;
    if (shouldKill && activeChatProc) {
      try {
        const p = activeChatProc;
        p.kill('SIGTERM');
        const timer = setTimeout(() => { try { if (!p.killed) p.kill('SIGKILL'); } catch (_) {} }, 1000);
        p.once('exit', () => clearTimeout(timer));
      } catch (_) {}
      activeChatProc = null;
    }
    for (const run of scopedRuns) clearRun(run.key);
    return sendJson(res, 200, { status: 'ok', stopped: true, scope, killed_process: shouldKill, flag });
  }

  if (req.method === 'GET' && pathname === '/api/run/stop') {
    const scope = String(urlObj.searchParams.get('scope') || urlObj.searchParams.get('workspace') || 'default').trim() || 'default';
    return sendJson(res, 200, await runAnchorCli(['--action', 'stop-status', '--workspace', scope]));
  }

  // Status proses latar belakang per (workspace, project): dipakai Android untuk
  // menyambung kembali ke progres yang masih berjalan tanpa balasan nyasar.
  if (req.method === 'GET' && pathname === '/api/run/status') {
    const ws = String(urlObj.searchParams.get('workspace') || '').trim();
    const project = String(urlObj.searchParams.get('project') || '').trim();
    const scope = String(urlObj.searchParams.get('scope') || ws || 'default').trim() || 'default';
    let stopFlag = {};
    try {
      stopFlag = await runAnchorCli(['--action', 'stop-status', '--workspace', scope], 15000);
    } catch (_) {
      stopFlag = { status: 'error', error: 'stop-status tidak tersedia' };
    }
    const runs = listActiveRuns(ws, project);
    return sendJson(res, 200, {
      status: 'ok',
      running: runs.length > 0,
      state: runs.length > 0 ? 'running' : 'stopped',
      workspace: ws,
      project: project,
      runs,
      stop_flag: stopFlag,
    });
  }

  if (req.method === 'POST' && pathname === '/api/run/resume') {
    let body = {};
    try { body = await readJsonBody(req); } catch (_) {}
    const scope = String(body.scope || body.workspace || wsParam() || 'default').trim() || 'default';
    return sendJson(res, 200, await runAnchorCli(['--action', 'resume', '--workspace', scope]));
  }

  // Konfirmasi konten sensitif: cek → setujui/tolak (setuju = eksekusi penuh)
  if (req.method === 'POST' && pathname === '/api/sensitive/confirm') {
    let body = {};
    try { body = await readJsonBody(req); } catch (_) { return sendJson(res, 400, { status: 'error', error: 'JSON tidak valid' }); }
    if (body.token) {
      const args = ['--action', 'sensitive-resolve', '--token', String(body.token)];
      if (body.approved) args.push('--approve');
      return sendJson(res, 200, await runAnchorCli(args));
    }
    const args = ['--action', 'sensitive-check', '--text', String(body.text || ''),
      '--workspace', String(body.workspace || ''), '--project', String(body.project || '')];
    return sendJson(res, 200, await runAnchorCli(args));
  }

  // Jalur pembeda klise vs kreatif + retensi + karakter platform
  if (req.method === 'GET' && pathname === '/api/creative/brief') {
    return sendJson(res, 200, await runAnchorCli(['--action', 'creative-brief',
      '--text', String(urlObj.searchParams.get('topic') || ''),
      '--format-scale', String(urlObj.searchParams.get('format_scale') || urlObj.searchParams.get('formatScale') || 'short'),
      '--platform', String(urlObj.searchParams.get('platform') || '')]));
  }

  // Status Runtime/Agen/CLI jujur (binari, login, koneksi)
  if (req.method === 'GET' && pathname === '/api/runtime/verify') {
    return sendJson(res, 200, await runAnchorCli(['--action', 'runtime']));
  }

  return sendJson(res, 404, { status: 'error', error: 'Endpoint tidak ditemukan' });
});

if (require.main === module) {
  server.keepAliveTimeout = 65000;
  server.headersTimeout = 66000;
  server.listen(PORT, HOST, () => {
    console.log(`[studio-bridge] listening on http://${HOST}:${PORT}`);
  });
}

module.exports = {
  stripAnsi,
  cleanStderr,
  resolveRenderDimensions,
  listWorkspaces,
  createWorkspace,
  deleteWorkspace,
  scanWorkspaceFiles,
  readChannels,
  writeChannels,
  createChannel,
  updateChannel,
  deleteChannel,
  readWorkspaceProject,
  writeWorkspaceProject,
  listLibraryAssets,
  deleteLibraryAsset,
  copyLibraryAssetToWorkspace,
  handleTts,
  handleAudioMaster,
  readPatterns,
  writePatterns,
  createPattern,
  deletePattern,
  saveWorkspaceAsPattern,
  applyPatternToWorkspace,
  extractChannelDna,
  promoteWorkspaceDna,
  syncVoDuration,
  generatePublishKit,
  listStudioSkills,
  listMcpServers,
  getMediaConfig,
  saveMediaConfig,
  searchMedia,
  downloadMedia,
  updateYtdlp,
  readMemory,
  writeMemory,
};
