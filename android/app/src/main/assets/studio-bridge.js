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

// ── Model Proyek / Cabang (V4.0) ──────────────────────────────────────────────
// Proyek = folder workspaces/<proyek> dengan project.json {"type":"project"}.
// Cabang = workspace biasa (workspaces/<proyek>__<cabang>) dengan field parent.
// Workspace lama tanpa parent tetap sah: diperlakukan sebagai Proyek dengan
// satu Cabang bernama sama, tanpa memindahkan atau menghapus data apa pun.

const STAGE_ORDER = ['script', 'scenes', 'assets', 'voice', 'render'];
const STAGE_LABELS = { script: 'Naskah', scenes: 'Scene', assets: 'Bahan', voice: 'Voiceover', render: 'Render' };

function slugifyName(raw) {
  return String(raw || '').trim().replace(/[^a-zA-Z0-9_-]+/g, '_').replace(/^_+|_+$/g, '');
}

function branchWorkspaceName(projectName, branchName) {
  const p = slugifyName(projectName);
  const b = slugifyName(branchName);
  if (!p || !b) throw new Error('Nama proyek atau cabang tidak valid');
  return `${p}__${b}`;
}

function readWorkspaceRaw(wsName) {
  const clean = path.basename(String(wsName || ''));
  const wsPath = path.join(WORKSPACES_DIR, clean);
  if (!clean || !fs.existsSync(wsPath) || !fs.statSync(wsPath).isDirectory()) return null;
  const projPath = path.join(wsPath, 'project.json');
  let project = {};
  if (fs.existsSync(projPath)) {
    try { project = JSON.parse(fs.readFileSync(projPath, 'utf8')) || {}; } catch (_) { project = {}; }
  }
  return { name: clean, path: wsPath, project };
}

/** Tulis project.json secara atomik: file sementara di folder sama lalu rename. */
function writeProjectJsonAtomic(wsPath, projectData) {
  const projPath = path.join(wsPath, 'project.json');
  const tmpPath = `${projPath}.${process.pid}.${Date.now()}.tmp`;
  try {
    fs.writeFileSync(tmpPath, JSON.stringify(projectData, null, 2));
    fs.renameSync(tmpPath, projPath);
  } catch (err) {
    try { fs.unlinkSync(tmpPath); } catch (_) {}
    throw err;
  }
}

/**
 * Satu-satunya jalur tulis pilihan agen per proyek (endpoint
 * /api/projects/:id/agent). Baca-ubah-tulis atomik agar field lain utuh.
 */
function normalizeAgentSelection(raw) {
  const sel = raw && typeof raw === 'object' ? raw : {};
  const levels = ['auto', 'off', 'low', 'medium', 'high'];
  const thinking = String(sel.thinking || 'auto').toLowerCase();
  return {
    agent: String(sel.agent || 'auto').toLowerCase(),
    model: String(sel.model || ''),
    auto_free: sel.auto_free === undefined ? true : Boolean(sel.auto_free),
    thinking: levels.includes(thinking) ? thinking : 'auto',
    paid_confirmed: Array.isArray(sel.paid_confirmed) ? sel.paid_confirmed.map(String) : [],
  };
}

function saveAgentSelection(projectName, selection) {
  const raw = readWorkspaceRaw(projectName);
  if (!raw) return null;
  const next = {
    ...raw.project,
    agent_selection: selection,
    updated_at: new Date().toISOString(),
  };
  writeProjectJsonAtomic(raw.path, next);
  return next.agent_selection;
}

function projectProgress(project) {
  const p = project || {};
  const doneFlags = {
    script: Boolean(p.script_done) || Boolean(p.script && String(p.script).trim()),
    scenes: Array.isArray(p.scenes) && p.scenes.length > 0,
    assets: Array.isArray(p.scenes) && p.scenes.some((s) => s && (s.visual || s.visual_file || s.source_type === 'graphic')),
    voice: Boolean((p.audio || {}).vo_file),
    render: Boolean(p.output_file),
  };
  // Proyek yang sudah maju melewati sebuah tahap dianggap menyelesaikannya.
  const currentIdx = Math.max(0, STAGE_ORDER.indexOf(p.stage || 'script'));
  for (let i = 0; i < currentIdx; i++) doneFlags[STAGE_ORDER[i]] = true;
  const done = STAGE_ORDER.filter((k) => doneFlags[k]).length;
  const stage = p.stage || 'script';
  const stageIdx = Math.max(0, STAGE_ORDER.indexOf(stage));
  return {
    stage,
    stage_label: STAGE_LABELS[stage] || 'Naskah',
    done,
    total: 5,
    label: `${STAGE_LABELS[stage] || 'Naskah'} · ${stageIdx + 1} dari 5`,
  };
}

function normalizeNiche(value) {
  return String(value || '').trim().toLowerCase();
}

function readProjectRecord(projectName) {
  const raw = readWorkspaceRaw(projectName);
  if (!raw) return null;
  return raw;
}

function listBranchesOf(projectName) {
  const raw = readWorkspaceRaw(projectName);
  if (!raw) return [];
  const isRecord = raw.project && raw.project.type === 'project';
  if (!isRecord) {
    // Workspace lama: cabang tunggal dengan nama sama.
    return [{
      workspace: raw.name,
      branch: raw.name,
      parent: raw.name,
      niche: raw.project.niche || '',
      legacy: true,
      project: raw.project,
    }];
  }
  const branches = [];
  let entries = [];
  try { entries = fs.readdirSync(WORKSPACES_DIR, { withFileTypes: true }); } catch (_) {}
  for (const ent of entries) {
    if (!ent.isDirectory()) continue;
    const child = readWorkspaceRaw(ent.name);
    if (!child) continue;
    if (String(child.project.parent || '') !== raw.name) continue;
    branches.push({
      workspace: child.name,
      branch: child.project.branch || child.name,
      parent: raw.name,
      niche: child.project.niche || raw.project.niche || '',
      legacy: false,
      project: child.project,
    });
  }
  branches.sort((a, b) => String(a.branch).localeCompare(String(b.branch)));
  return branches;
}

function ensureProjectRecord(projectName, opts = {}) {
  const clean = slugifyName(projectName);
  if (!clean) throw new Error('Nama proyek tidak valid');
  const wsPath = path.join(WORKSPACES_DIR, clean);
  fs.mkdirSync(wsPath, { recursive: true });
  const projPath = path.join(wsPath, 'project.json');
  let current = {};
  if (fs.existsSync(projPath)) {
    try { current = JSON.parse(fs.readFileSync(projPath, 'utf8')) || {}; } catch (_) { current = {}; }
  }
  const merged = {
    version: 1,
    type: 'project',
    name: clean,
    niche: opts.niche !== undefined ? String(opts.niche || '') : String(current.niche || ''),
    rules: opts.rules !== undefined ? String(opts.rules || '') : String(current.rules || ''),
    references: Array.isArray(opts.references) ? opts.references : (current.references || []),
    agent_selection: opts.agent_selection || current.agent_selection || { agent: 'auto', model: '' },
    updated_at: new Date().toISOString(),
    ...current,
    type: 'project',
    name: clean,
  };
  if (opts.niche !== undefined) merged.niche = String(opts.niche || '');
  if (opts.rules !== undefined) merged.rules = String(opts.rules || '');
  fs.writeFileSync(projPath, JSON.stringify(merged, null, 2));
  return { name: clean, path: wsPath, project: merged };
}

// Pilihan agen hanya ditulis lewat saveAgentSelection(); createBranch hanya
// mewarisi nilai saat cabang dibuat, bukan jalur tulis kedua.
function createBranch(projectName, branchName, opts = {}) {
  const parentRaw = readWorkspaceRaw(projectName);
  if (!parentRaw) throw new Error(`Proyek "${projectName}" tidak ditemukan`);
  const isRecord = parentRaw.project && parentRaw.project.type === 'project';
  if (!isRecord) {
    throw new Error(`"${projectName}" adalah workspace lama tanpa Proyek induk; ubah dulu atau buat proyek baru`);
  }
  const parent = parentRaw.project;
  const cleanBranch = slugifyName(branchName || 'Cabang 1');
  if (!cleanBranch) throw new Error('Nama cabang tidak valid');
  const wsName = branchWorkspaceName(parentRaw.name, cleanBranch);
  const wsPath = path.join(WORKSPACES_DIR, wsName);
  if (fs.existsSync(wsPath)) throw new Error(`Cabang "${cleanBranch}" sudah ada di proyek ini`);

  for (const sub of ['scripts', 'assets', 'audio', 'renders', 'output']) {
    fs.mkdirSync(path.join(wsPath, sub), { recursive: true });
  }

  const project = {
    version: 1,
    name: wsName,
    project_id: parentRaw.name,
    cabang_id: wsName,
    parent: parentRaw.name,
    branch: cleanBranch,
    niche: opts.niche !== undefined ? String(opts.niche || '') : String(parent.niche || ''),
    rules: opts.rules !== undefined ? String(opts.rules || '') : String(parent.rules || ''),
    references: opts.inherit_references === false ? [] : (parent.references || []),
    aspect_ratio: opts.aspect_ratio || '9:16',
    stage: 'script',
    scenes: [],
    audio: { vo_file: null, bgm_file: null, bgm_volume: 0.18 },
    output_file: null,
    agent_selection: opts.agent_selection || parent.agent_selection || { agent: 'auto', model: '' },
    brief: opts.brief || null,
    updated_at: new Date().toISOString(),
  };
  fs.writeFileSync(path.join(wsPath, 'project.json'), JSON.stringify(project, null, 2));
  return { name: wsName, path: wsPath, project };
}

function projectSummaryFor(projectName) {
  const raw = readWorkspaceRaw(projectName);
  if (!raw) return null;
  const isRecord = raw.project && raw.project.type === 'project';
  if (!isRecord) {
    const progress = projectProgress(raw.project);
    return {
      name: raw.name,
      project_id: raw.name,
      is_project: true,
      legacy: true,
      niche: raw.project.niche || '',
      rules: raw.project.rules || '',
      references: raw.project.references || [],
      branch_count: 1,
      branches: [{ workspace: raw.name, branch: raw.name }],
      progress,
      project: raw.project,
    };
  }
  const branches = listBranchesOf(raw.name);
  const progresses = branches.map((b) => projectProgress(b.project));
  const best = progresses.sort((a, b) => b.done - a.done)[0] || projectProgress({});
  return {
    name: raw.name,
    project_id: raw.name,
    is_project: true,
    legacy: false,
    niche: raw.project.niche || '',
    rules: raw.project.rules || '',
    references: raw.project.references || [],
    branch_count: branches.length,
    branches: branches.map((b) => ({ workspace: b.workspace, branch: b.branch })),
    progress: best,
    project: raw.project,
  };
}

// ── Layout Nyata: Workspace -> Banyak Project -> 1 Hasil Jadi ────────────────
// workspaces/<workspace>/workspace.json + workspaces/<workspace>/projects/<id>/
// {project.json, chat.json, raw/, final/}. Workspace lama (flat) tetap dibaca.

const NESTED_PROJECT_DIRS = ['raw', 'final'];

function workspaceDirOf(wsName) {
  return path.join(WORKSPACES_DIR, slugifyName(wsName));
}

function readJsonSafe(filePath) {
  try { return JSON.parse(fs.readFileSync(filePath, 'utf8')) || {}; } catch (_) { return {}; }
}

function ensureWorkspaceMeta(wsName, opts = {}) {
  const clean = slugifyName(wsName);
  if (!clean) throw new Error('Nama workspace tidak valid');
  const dir = path.join(WORKSPACES_DIR, clean);
  fs.mkdirSync(path.join(dir, 'projects'), { recursive: true });
  const metaPath = path.join(dir, 'workspace.json');
  const current = readJsonSafe(metaPath);
  const pick = (key, fallback) => (opts[key] !== undefined ? String(opts[key] || '') : String(current[key] || fallback || ''));
  const next = {
    version: 1,
    id: clean,
    name: pick('name', clean) || clean,
    niche: pick('niche', ''),
    style: pick('style', ''),
    aspect_ratio: pick('aspect_ratio', '9:16'),
    forbidden_styles: pick('forbidden_styles', ''),
    naming_rule: pick('naming_rule', 'tanpa label Eps otomatis; pakai judul topik nyata'),
    updated_at: new Date().toISOString(),
  };
  fs.writeFileSync(metaPath, JSON.stringify(next, null, 2));
  return { id: clean, dir, meta: next };
}

function projectDirOf(wsName, projectId) {
  return path.join(workspaceDirOf(wsName), 'projects', slugifyName(projectId));
}

function listWorkspaceProjects(wsName) {
  const wsDir = workspaceDirOf(wsName);
  const meta = readJsonSafe(path.join(wsDir, 'workspace.json'));
  const projectsDir = path.join(wsDir, 'projects');
  const out = [];
  if (fs.existsSync(projectsDir)) {
    let entries = [];
    try { entries = fs.readdirSync(projectsDir, { withFileTypes: true }); } catch (_) {}
    for (const ent of entries) {
      if (!ent.isDirectory() || ent.name.startsWith('.')) continue;
      const pDir = path.join(projectsDir, ent.name);
      const proj = readJsonSafe(path.join(pDir, 'project.json'));
      const rawFiles = listRealFiles(path.join(pDir, 'raw'));
      const finalFiles = listRealFiles(path.join(pDir, 'final'));
      out.push({
        id: ent.name,
        project_id: ent.name,
        workspace: slugifyName(wsName),
        title: proj.title || proj.name || ent.name,
        niche: proj.niche || meta.niche || '',
        status: proj.status || 'draft',
        model: proj.model || '',
        aspect_ratio: proj.aspect_ratio || meta.aspect_ratio || '9:16',
        raw_count: rawFiles.length,
        final_count: finalFiles.length,
        final_files: finalFiles,
        updated_at: proj.updated_at || '',
      });
    }
  }
  out.sort((a, b) => String(b.updated_at).localeCompare(String(a.updated_at)));
  return out;
}

function listRealFiles(dir, limit = 200) {
  if (!dir || !fs.existsSync(dir)) return [];
  const out = [];
  try {
    for (const name of fs.readdirSync(dir).sort()) {
      if (name.startsWith('.')) continue;
      const full = path.join(dir, name);
      try {
        if (fs.statSync(full).isFile()) out.push(name);
      } catch (_) {}
      if (out.length >= limit) break;
    }
  } catch (_) {}
  return out;
}

function createWorkspaceProject(wsName, opts = {}) {
  const ws = ensureWorkspaceMeta(wsName, {});
  const title = String(opts.title || opts.name || '').trim();
  if (!title) throw new Error('Judul project tidak boleh kosong');
  const id = slugifyName(opts.id || title);
  if (!id) throw new Error('Judul project tidak valid');
  const pDir = projectDirOf(ws.id, id);
  if (fs.existsSync(pDir)) throw new Error(`Project "${id}" sudah ada di workspace ini`);
  for (const sub of NESTED_PROJECT_DIRS) {
    fs.mkdirSync(path.join(pDir, sub), { recursive: true });
  }
  const project = {
    version: 1,
    id,
    workspace: ws.id,
    title,
    niche: String(opts.niche || ws.meta.niche || ''),
    status: 'draft',
    model: String(opts.model || ''),
    agent_selection: { agent: 'auto', model: String(opts.model || '') },
    aspect_ratio: String(opts.aspect_ratio || ws.meta.aspect_ratio || '9:16'),
    created_at: new Date().toISOString(),
    updated_at: new Date().toISOString(),
  };
  fs.writeFileSync(path.join(pDir, 'project.json'), JSON.stringify(project, null, 2));
  if (!fs.existsSync(path.join(pDir, 'chat.json'))) {
    fs.writeFileSync(path.join(pDir, 'chat.json'), JSON.stringify({ version: 1, messages: [] }, null, 2));
  }
  return { ...project, path: pDir };
}

/**
 * Galeri KHUSUS satu Workspace (tidak pernah membaca workspace lain).
 * kind: final (default) = folder final/ tiap project, raw = folder raw/,
 * all = keduanya. Setiap item membawa project + project_title asalnya.
 */
function workspaceGallery(wsName, kind) {
  const requested = String(kind || 'final').toLowerCase();
  const mode = ['final', 'raw', 'all'].includes(requested) ? requested : 'final';
  const wsDir = workspaceDirOf(wsName);
  const wsId = slugifyName(wsName);
  const items = [];
  const addFiles = (dir, projectId, projectTitle, fileKind) => {
    for (const name of listRealFiles(dir)) {
      items.push({
        workspace: wsId,
        project: projectId,
        project_title: projectTitle,
        kind: fileKind,
        name,
        path: path.join(dir, name),
      });
    }
  };
  const projectsDir = path.join(wsDir, 'projects');
  if (fs.existsSync(projectsDir)) {
    let entries = [];
    try { entries = fs.readdirSync(projectsDir, { withFileTypes: true }); } catch (_) {}
    for (const ent of entries) {
      if (!ent.isDirectory() || ent.name.startsWith('.')) continue;
      const pDir = path.join(projectsDir, ent.name);
      const meta = readJsonSafe(path.join(pDir, 'project.json'));
      const title = String(meta.title || meta.name || ent.name);
      if (mode === 'final' || mode === 'all') addFiles(path.join(pDir, 'final'), ent.name, title, 'final');
      if (mode === 'raw' || mode === 'all') addFiles(path.join(pDir, 'raw'), ent.name, title, 'raw');
    }
  }
  if (mode === 'final' || mode === 'all') {
    // Workspace lama: render/output di akar workspace tetap tampil.
    addFiles(path.join(wsDir, 'renders'), wsId, wsName, 'legacy_render');
    addFiles(path.join(wsDir, 'output'), wsId, wsName, 'legacy_output');
  }
  return items;
}

/** Hapus satu file galeri; hanya boleh di dalam workspace yang disebut. */
function deleteWorkspaceGalleryFile(wsName, filePath) {
  const wsDir = path.resolve(workspaceDirOf(wsName));
  const target = path.resolve(String(filePath || ''));
  const prefix = wsDir + path.sep;
  if (!target.startsWith(prefix)) {
    throw new Error('File berada di luar workspace ini');
  }
  const rel = path.relative(wsDir, target).replace(/\\/g, '/');
  const allowed = /^projects\/[^/]+\/(final|raw)\//.test(rel) || /^(renders|output)\//.test(rel);
  if (!allowed) throw new Error('Hanya file galeri (final/raw/renders/output) yang bisa dihapus');
  if (!fs.existsSync(target) || !fs.statSync(target).isFile()) {
    throw new Error('File galeri tidak ditemukan');
  }
  fs.unlinkSync(target);
  return { deleted: rel };
}

/** Workspace baru: dibuat hanya dari aksi nyata user (bukan agen). */
function createNestedWorkspace(opts = {}) {
  const name = String(opts.name || opts.title || '').trim();
  if (!name) throw new Error('Nama workspace tidak boleh kosong');
  const id = slugifyName(opts.id || name);
  if (!id) throw new Error('Nama workspace tidak valid');
  const metaPath = path.join(WORKSPACES_DIR, id, 'workspace.json');
  if (fs.existsSync(metaPath)) throw new Error(`Workspace "${id}" sudah ada`);
  const fields = normalizeWorkspaceFields({ ...opts, name });
  if (fields.forbidden_styles) fields.forbidden_styles = fields.forbidden_styles.join(', ');
  const ws = ensureWorkspaceMeta(id, fields);
  const meta = readJsonSafe(metaPath);
  if (fields.target_audience !== undefined) meta.target_audience = fields.target_audience;
  if (fields.rules !== undefined) meta.rules = fields.rules;
  if (fields.forbidden_styles !== undefined) meta.forbidden_styles = fields.forbidden_styles;
  if (fields.naming_rule !== undefined) meta.naming_rule = fields.naming_rule;
  meta.created_at = meta.created_at || new Date().toISOString();
  fs.writeFileSync(metaPath, JSON.stringify(meta, null, 2));
  return { id, ...meta };
}

function normalizeWorkspaceFields(raw = {}) {
  const out = {};
  const textKeys = ['name', 'niche', 'target_audience', 'style', 'aspect_ratio', 'naming_rule'];
  for (const key of textKeys) {
    if (raw[key] === undefined) continue;
    out[key] = String(raw[key] || '').trim();
  }
  const listKeys = ['rules', 'forbidden_styles'];
  for (const key of listKeys) {
    if (raw[key] === undefined) continue;
    if (Array.isArray(raw[key])) {
      out[key] = raw[key].map((v) => String(v || '').trim()).filter(Boolean);
    } else {
      out[key] = String(raw[key] || '').split(/[,;\n]/).map((v) => v.trim()).filter(Boolean);
    }
  }
  if (out.aspect_ratio && !['16:9', '9:16', '1:1', '4:5'].includes(out.aspect_ratio)) {
    out.aspect_ratio = '9:16';
  }
  return out;
}

/** Usulan agen disimpan sebagai draf; workspace.json TIDAK disentuh. */
function savePendingProposal(wsName, proposal, source = 'agent') {
  const id = slugifyName(wsName || (proposal && proposal.workspace) || '');
  if (!id) throw new Error('Workspace tujuan usulan tidak jelas');
  const dir = path.join(WORKSPACES_DIR, id);
  fs.mkdirSync(path.join(dir, 'projects'), { recursive: true });
  const fields = normalizeWorkspaceFields(proposal || {});
  delete fields.workspace;
  const record = {
    version: 1,
    workspace: id,
    source,
    is_new: !fs.existsSync(path.join(dir, 'workspace.json')),
    fields,
    created_at: new Date().toISOString(),
  };
  fs.writeFileSync(path.join(dir, 'proposal.json'), JSON.stringify(record, null, 2));
  return record;
}

function readPendingProposal(wsName) {
  const id = slugifyName(wsName);
  if (!id) return null;
  const file = path.join(WORKSPACES_DIR, id, 'proposal.json');
  if (!fs.existsSync(file)) return null;
  const record = readJsonSafe(file);
  return record && record.fields ? record : null;
}

/** Satu-satunya jalur tulis workspace.json dari usulan agen. */
function applyWorkspaceProposal(wsName, rawFields = {}) {
  const id = slugifyName(wsName);
  if (!id) throw new Error('Workspace tidak valid');
  const pending = readPendingProposal(id) || {};
  const merged = { ...(pending.fields || {}), ...normalizeWorkspaceFields(rawFields) };
  if (!String(merged.name || '').trim()) throw new Error('Nama workspace wajib diisi sebelum disimpan');
  const dir = path.join(WORKSPACES_DIR, id);
  fs.mkdirSync(path.join(dir, 'projects'), { recursive: true });
  const metaPath = path.join(dir, 'workspace.json');
  const current = readJsonSafe(metaPath);
  const next = {
    ...current,
    version: 1,
    id,
    name: String(merged.name).trim(),
    niche: merged.niche !== undefined ? merged.niche : (current.niche || ''),
    target_audience: merged.target_audience !== undefined ? merged.target_audience : (current.target_audience || ''),
    style: merged.style !== undefined ? merged.style : (current.style || ''),
    aspect_ratio: merged.aspect_ratio || current.aspect_ratio || '9:16',
    forbidden_styles: merged.forbidden_styles !== undefined
      ? merged.forbidden_styles.join(', ')
      : (current.forbidden_styles || ''),
    naming_rule: merged.naming_rule || current.naming_rule || 'tanpa label Eps otomatis; pakai judul topik nyata',
    rules: merged.rules !== undefined ? merged.rules : (current.rules || []),
    updated_at: new Date().toISOString(),
  };
  if (!next.created_at) next.created_at = new Date().toISOString();
  fs.writeFileSync(metaPath, JSON.stringify(next, null, 2));
  try { fs.unlinkSync(path.join(dir, 'proposal.json')); } catch (_) {}
  return next;
}

/** Pisahkan blok [WORKSPACE_PROPOSAL] dari teks jawaban agen. */
function parseWorkspaceProposal(text) {
  const raw = String(text || '');
  const marker = '[WORKSPACE_PROPOSAL]';
  const idx = raw.indexOf(marker);
  if (idx < 0) return { text: raw, proposal: null };
  let start = raw.indexOf('{', idx + marker.length);
  if (start < 0) return { text: raw, proposal: null };
  let depth = 0;
  let end = -1;
  let inString = false;
  let escaped = false;
  for (let i = start; i < raw.length; i += 1) {
    const ch = raw[i];
    if (inString) {
      if (escaped) escaped = false;
      else if (ch === '\\') escaped = true;
      else if (ch === '"') inString = false;
      continue;
    }
    if (ch === '"') { inString = true; continue; }
    if (ch === '{') depth += 1;
    if (ch === '}') {
      depth -= 1;
      if (depth === 0) { end = i + 1; break; }
    }
  }
  if (end < 0) return { text: raw, proposal: null };
  let proposal = null;
  try { proposal = JSON.parse(raw.slice(start, end)); } catch (_) { proposal = null; }
  if (!proposal || typeof proposal !== 'object') return { text: raw, proposal: null };
  const cleaned = (raw.slice(0, idx) + raw.slice(end)).replace(/\n{3,}/g, '\n\n').trim();
  return { text: cleaned, proposal };
}

function readProjectChat(wsName, projectId) {
  const dir = projectDirOf(wsName, projectId);
  const chat = readJsonSafe(path.join(dir, 'chat.json'));
  const messages = Array.isArray(chat.messages) ? chat.messages : [];
  return {
    workspace: slugifyName(wsName),
    project: slugifyName(projectId),
    exists: fs.existsSync(path.join(dir, 'project.json')),
    messages: messages.map((m) => ({
      role: m.role === 'assistant' ? 'assistant' : 'user',
      content: String(m.content || ''),
      at: m.at || '',
      provider: m.provider || '',
      model: m.model || '',
    })),
  };
}

/** chat.json per project: riwayat nyata, bukan state UI sementara. */
function appendProjectChat(wsName, projectId, role, content, meta) {
  if (!wsName) return;
  try {
    const dir = projectId ? projectDirOf(wsName, projectId) : workspaceDirOf(wsName);
    fs.mkdirSync(dir, { recursive: true });
    const chatPath = path.join(dir, 'chat.json');
    const chat = readJsonSafe(chatPath);
    chat.version = 1;
    if (!Array.isArray(chat.messages)) chat.messages = [];
    chat.messages.push({
      role: role === 'assistant' ? 'assistant' : 'user',
      content: String(content || '').slice(0, 20000),
      at: new Date().toISOString(),
      provider: (meta && (meta.actualProvider || meta.provider)) || '',
      model: (meta && (meta.actualModel || meta.model)) || '',
    });
    chat.messages = chat.messages.slice(-200);
    fs.writeFileSync(chatPath, JSON.stringify(chat, null, 2));
    if (projectId) {
      const projPath = path.join(dir, 'project.json');
      if (fs.existsSync(projPath)) {
        const proj = readJsonSafe(projPath);
        if (proj.status !== 'selesai') proj.status = 'proses';
        proj.updated_at = new Date().toISOString();
        fs.writeFileSync(projPath, JSON.stringify(proj, null, 2));
      }
    }
  } catch (_) {}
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

    const isBranch = Boolean(project && project.parent);
    const isRecord = Boolean(project && project.type === 'project');
    let summary = null;
    try { summary = projectSummaryFor(wsName); } catch (_) { summary = null; }
    list.push({
      name: wsName,
      path: wsPath,
      files_count: count,
      updated_at: Math.max(dirMtime, latestMtime),
      parent: (project && project.parent) || null,
      project_id: isBranch ? project.parent : wsName,
      cabang_id: isBranch ? wsName : wsName,
      niche: (project && project.niche) || '',
      is_project: Boolean(summary && summary.is_project),
      is_branch: isBranch,
      is_project_record: isRecord,
      branch_count: summary ? summary.branch_count : 1,
      progress: summary ? summary.progress : projectProgress(project || {}),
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

function deleteWorkspace(rawName, options = {}) {
  const cleanName = path.basename(String(rawName || '')).trim();
  if (!cleanName || cleanName === '.' || cleanName === '..') {
    throw new Error('Nama workspace tidak valid');
  }
  const target = readWorkspaceRaw(cleanName);
  if (target && target.project && target.project.type === 'project') {
    const branches = listBranchesOf(cleanName);
    if (!options.include_branches) {
      const err = new Error(`Proyek "${cleanName}" berisi ${branches.length} cabang. Konfirmasi jumlah isi sebelum menghapus.`);
      err.code = 'confirmation_required';
      err.branches = branches.map((b) => ({ workspace: b.workspace, branch: b.branch }));
      err.branch_count = branches.length;
      throw err;
    }
    for (const b of branches) {
      const branchPath = path.join(WORKSPACES_DIR, b.workspace);
      try { fs.rmSync(branchPath, { recursive: true, force: true }); } catch (_) {}
    }
  }
  const wsPath = path.resolve(WORKSPACES_DIR, cleanName);
  const baseWsDir = path.resolve(WORKSPACES_DIR);
  if (wsPath !== baseWsDir && !wsPath.startsWith(baseWsDir + path.sep)) {
    throw new Error('Akses direktori di luar workspaces dilarang');
  }
  if (fs.existsSync(wsPath)) {
    fs.rmSync(wsPath, { recursive: true, force: true });
  }

  // Bersihkan entri terkait di library/topic_history.json
  const topicPath = path.join(LIBRARY_DIR, 'topic_history.json');
  if (fs.existsSync(topicPath)) {
    try {
      const rawTopics = JSON.parse(fs.readFileSync(topicPath, 'utf8'));
      if (Array.isArray(rawTopics)) {
        const filtered = rawTopics.filter(t => (t.project || t.workspace) !== cleanName);
        fs.writeFileSync(topicPath, JSON.stringify(filtered, null, 2), 'utf8');
      } else if (rawTopics && Array.isArray(rawTopics.history)) {
        rawTopics.history = rawTopics.history.filter(t => (t.project || t.workspace) !== cleanName);
        fs.writeFileSync(topicPath, JSON.stringify(rawTopics, null, 2), 'utf8');
      }
    } catch (_) {}
  }

  // Bersihkan sessions yang merujuk workspace ini di library/sessions/
  if (fs.existsSync(SESSIONS_DIR)) {
    try {
      const sessionFiles = fs.readdirSync(SESSIONS_DIR);
      for (const sf of sessionFiles) {
        if (!sf.endsWith('.json')) continue;
        const sfPath = path.join(SESSIONS_DIR, sf);
        try {
          const sess = JSON.parse(fs.readFileSync(sfPath, 'utf8'));
          if (sess.workspace === cleanName) {
            fs.unlinkSync(sfPath);
          }
        } catch (_) {}
      }
    } catch (_) {}
  }

  const st = readState();
  if (st.active_workspace === cleanName) {
    st.active_workspace = '';
    writeState(st);
  }
  return { deleted: cleanName, workspaces: listWorkspaces() };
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

function scanBranchMedia(branchDir) {
  const MEDIA_EXTS = new Set(['.mp4', '.mov', '.mkv', '.jpg', '.jpeg', '.png', '.webp', '.mp3', '.wav', '.m4a']);
  const VIDEO_EXTS = new Set(['.mp4', '.mov', '.mkv']);
  const AUDIO_EXTS = new Set(['.mp3', '.wav', '.m4a']);
  const IMAGE_EXTS = new Set(['.jpg', '.jpeg', '.png', '.webp']);
  const JUNK_DIRS = new Set(['_attachments', 'cache', 'tmp', 'temp', 'segments', 'contact_sheet', '.git', '__pycache__', 'references', 'thumbs']);
  const RAW_SUBDIRS = new Set(['assets', 'raw', 'clips', 'audio', 'images']);
  const FINISHED_SUBDIRS = new Set(['output', 'exports', 'final', 'renders']);
  const finished = [];
  const raw = [];

  function getMediaType(ext) {
    if (VIDEO_EXTS.has(ext)) return 'video';
    if (AUDIO_EXTS.has(ext)) return 'audio';
    if (IMAGE_EXTS.has(ext)) return 'image';
    return null;
  }

  function isJunkFile(fname) {
    const lower = fname.toLowerCase();
    if (lower.startsWith('seg_') || lower.startsWith('temp_') || lower.startsWith('thumb_') ||
        lower.startsWith('preview_tmp') || lower.startsWith('.')) return true;
    return !MEDIA_EXTS.has(path.extname(lower));
  }

  function scanDir(dir, relPath) {
    let entries = [];
    try { entries = fs.readdirSync(dir, { withFileTypes: true }); } catch (_) { return; }
    for (const ent of entries) {
      if (ent.name.startsWith('.')) continue;
      const full = path.join(dir, ent.name);
      const entRel = relPath ? `${relPath}/${ent.name}` : ent.name;
      if (ent.isDirectory()) {
        if (JUNK_DIRS.has(ent.name.toLowerCase())) continue;
        scanDir(full, entRel);
      } else if (ent.isFile()) {
        if (isJunkFile(ent.name)) continue;
        const ext = path.extname(ent.name).toLowerCase();
        const type = getMediaType(ext);
        if (!type) continue;
        let stat;
        try { stat = fs.statSync(full); } catch (_) { continue; }
        const relToStudio = path.relative(CONTENT_STUDIO_DIR, full).replace(/\\/g, '/');
        const streamUrl = `/api/media/stream?path=${encodeURIComponent(relToStudio)}`;
        const thumbUrl = type === 'video'
          ? `/api/media/thumb?path=${encodeURIComponent(relToStudio)}`
          : (type === 'image' ? streamUrl : '');
        const item = {
          id: crypto.createHash('md5').update(full).digest('hex'),
          name: ent.name,
          path: relToStudio,
          fullPath: full,
          type,
          size: stat.size,
          modifiedAt: stat.mtimeMs,
          streamUrl,
          thumbUrl,
        };
        const topDir = entRel.includes('/') ? entRel.split('/')[0].toLowerCase() : '';
        const isFinalNamed = ent.name.toLowerCase().startsWith('final') ||
                             ent.name.toLowerCase().startsWith('export_') ||
                             ent.name.toLowerCase().startsWith('render_');
        if (FINISHED_SUBDIRS.has(topDir) || (!topDir && isFinalNamed && type === 'video')) {
          finished.push(item);
        } else {
          raw.push(item);
        }
      }
    }
  }

  scanDir(branchDir, '');
  finished.sort((a, b) => b.modifiedAt - a.modifiedAt);
  raw.sort((a, b) => b.modifiedAt - a.modifiedAt);
  return { finished, raw };
}

// Galeri berjenjang: Proyek -> Cabang -> (Hasil Jadi | Bahan Mentah).
// Tidak pernah menggabungkan file antar cabang dalam satu daftar.
function buildGalleryTree() {
  const groups = new Map();

  function ensureGroup(projectId, projectName, updatedAt, niche) {
    if (!groups.has(projectId)) {
      groups.set(projectId, {
        projectId,
        projectName: projectName || projectId,
        niche: niche || '',
        updatedAt: updatedAt || 0,
        coverThumb: '',
        finishedCount: 0,
        rawCount: 0,
        branches: [],
      });
    }
    return groups.get(projectId);
  }

  if (fs.existsSync(WORKSPACES_DIR)) {
    let entries = [];
    try { entries = fs.readdirSync(WORKSPACES_DIR, { withFileTypes: true }); } catch (_) {}
    for (const ent of entries) {
      if (!ent.isDirectory() || ent.name.startsWith('.') || ent.name === '_attachments') continue;
      const raw = readWorkspaceRaw(ent.name);
      if (!raw) continue;
      const project = raw.project || {};
      const isBranch = Boolean(project.parent);
      const isRecord = project.type === 'project';
      if (isRecord) {
        ensureGroup(raw.name, project.name || raw.name, project.updated_at || 0, project.niche || '');
        continue;
      }
      if (isBranch) {
        const parentRaw = readWorkspaceRaw(project.parent);
        const parentRecord = parentRaw ? parentRaw.project : {};
        const group = ensureGroup(
          project.parent,
          parentRecord.name || project.parent,
          project.updated_at || 0,
          project.niche || parentRecord.niche || '',
        );
        const media = scanBranchMedia(raw.path);
        const cover = (media.finished[0] && media.finished[0].thumbUrl) ||
          (media.raw.find((r) => r.thumbUrl) || {}).thumbUrl || '';
        group.branches.push({
          branchId: raw.name,
          branchName: project.branch || raw.name,
          workspace: raw.name,
          niche: project.niche || group.niche,
          projectId: project.parent,
          cabangId: raw.name,
          finishedCount: media.finished.length,
          rawCount: media.raw.length,
          coverThumb: cover,
          finished: media.finished,
          raw: media.raw,
        });
        group.finishedCount += media.finished.length;
        group.rawCount += media.raw.length;
        if (!group.coverThumb) group.coverThumb = cover;
        group.updatedAt = Math.max(group.updatedAt, project.updated_at ? new Date(project.updated_at).getTime() : 0);
        continue;
      }
      // Workspace lama: satu Proyek dengan satu Cabang bernama sama.
      const group = ensureGroup(raw.name, project.name || raw.name, project.updated_at || 0, project.niche || '');
      const media = scanBranchMedia(raw.path);
      const cover = (media.finished[0] && media.finished[0].thumbUrl) ||
        (media.raw.find((r) => r.thumbUrl) || {}).thumbUrl || '';
      group.branches.push({
        branchId: raw.name,
        branchName: raw.name,
        workspace: raw.name,
        niche: project.niche || '',
        projectId: raw.name,
        cabangId: raw.name,
        legacy: true,
        finishedCount: media.finished.length,
        rawCount: media.raw.length,
        coverThumb: cover,
        finished: media.finished,
        raw: media.raw,
      });
      group.finishedCount += media.finished.length;
      group.rawCount += media.raw.length;
      if (!group.coverThumb) group.coverThumb = cover;
    }
  }

  let projects = Array.from(groups.values());
  for (const p of projects) {
    p.branches.sort((a, b) => String(a.branchName).localeCompare(String(b.branchName)));
  }
  projects.sort((a, b) => (b.updatedAt || 0) - (a.updatedAt || 0));

  const general = [];
  const libMediaDir = path.join(LIBRARY_DIR, 'media');
  const targetLib = fs.existsSync(libMediaDir) ? libMediaDir : LIBRARY_DIR;
  if (fs.existsSync(targetLib)) {
    function scanLib(dir) {
      let entries = [];
      try { entries = fs.readdirSync(dir, { withFileTypes: true }); } catch (_) { return; }
      for (const ent of entries) {
        if (ent.name.startsWith('.')) continue;
        const full = path.join(dir, ent.name);
        if (ent.isDirectory()) {
          if (['sessions'].includes(ent.name.toLowerCase())) continue;
          scanLib(full);
        } else if (ent.isFile()) {
          const ext = path.extname(ent.name).toLowerCase();
          if (!['.mp4', '.mov', '.mkv', '.jpg', '.jpeg', '.png', '.webp', '.mp3', '.wav', '.m4a'].includes(ext)) continue;
          let stat;
          try { stat = fs.statSync(full); } catch (_) { continue; }
          const relToStudio = path.relative(CONTENT_STUDIO_DIR, full).replace(/\\/g, '/');
          const streamUrl = `/api/media/stream?path=${encodeURIComponent(relToStudio)}`;
          const type = ['.mp4', '.mov', '.mkv'].includes(ext) ? 'video'
            : ['.mp3', '.wav', '.m4a'].includes(ext) ? 'audio' : 'image';
          const thumbUrl = type === 'video'
            ? `/api/media/thumb?path=${encodeURIComponent(relToStudio)}`
            : (type === 'image' ? streamUrl : '');
          general.push({
            id: crypto.createHash('md5').update(full).digest('hex'),
            name: ent.name,
            path: relToStudio,
            fullPath: full,
            type,
            size: stat.size,
            modifiedAt: stat.mtimeMs,
            streamUrl,
            thumbUrl,
          });
        }
      }
    }
    scanLib(targetLib);
    general.sort((a, b) => b.modifiedAt - a.modifiedAt);
  }

  return { projects, general };
}

function handleMediaIndex(req, res, urlObj) {
  const tree = buildGalleryTree();
  const flat = [];
  for (const p of tree.projects) {
    for (const b of (p.branches || [])) {
      for (const f of b.finished) {
        flat.push({
          id: f.id,
          name: f.name,
          type: f.type,
          category: 'render',
          project: p.projectId,
          project_id: p.projectId,
          cabang_id: b.cabangId || b.branchId,
          branch: b.branchName,
          relativePath: f.path,
          sizeBytes: f.size,
          updatedAt: f.modifiedAt,
          streamUrl: f.streamUrl,
          thumbUrl: f.thumbUrl,
        });
      }
      for (const r of b.raw) {
        flat.push({
          id: r.id,
          name: r.name,
          type: r.type,
          category: 'asset',
          project: p.projectId,
          project_id: p.projectId,
          cabang_id: b.cabangId || b.branchId,
          branch: b.branchName,
          relativePath: r.path,
          sizeBytes: r.size,
          updatedAt: r.modifiedAt,
          streamUrl: r.streamUrl,
          thumbUrl: r.thumbUrl,
        });
      }
    }
  }
  for (const g of tree.general) {
    flat.push({
      id: g.id,
      name: g.name,
      type: g.type,
      category: 'general',
      project: '',
      relativePath: g.path,
      sizeBytes: g.size,
      updatedAt: g.modifiedAt,
      streamUrl: g.streamUrl,
      thumbUrl: g.thumbUrl,
    });
  }
  return sendJson(res, 200, {
    status: 'ok',
    projects: tree.projects,
    general: tree.general,
    items: flat,
  });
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

  const tree = buildGalleryTree();
  return sendJson(res, 200, { ok: failed.length === 0, deleted, failed, ...tree });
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
      lastAuthError = 'Timeout 15 detik: URL login OAuth tidak ditemukan dari Antigravity CLI.';
      sendJson(res, 500, { status: 'error', error: lastAuthError });
    }
  }, 15000);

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
      lastAuthError = 'Konfirmasi kode autentikasi timed out (25 detik).';
      sendJson(res, 400, { status: 'error', error: lastAuthError });
    }
  }, 25000);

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

function runCliAction(args, timeoutMs = 120000) {
  return runStudioPython(['engine/studio_cli.py', ...args], timeoutMs);
}

// ── Kunci provider (V3.9): galat kunci kosong punya kode sendiri ──

function workspaceDirExists(name) {
  return fs.existsSync(path.join(WORKSPACES_DIR, path.basename(name)));
}

async function providerConfiguredMap() {
  try {
    const settings = await runStudioPython(['engine/provider_config.py', 'settings'], 30000);
    return (settings && settings.configured) || {};
  } catch (_) {
    return {};
  }
}

function anyProviderConfigured(configured, candidates) {
  return candidates.some((p) => Boolean(configured[p]));
}

function sendMissingKey(res, provider) {
  return sendJson(res, 400, {
    status: 'error',
    code: 'missing_api_key',
    provider,
    error: `Kunci ${provider} belum diisi`,
  });
}

async function missingWorkerKeys() {
  const configured = await providerConfiguredMap();
  const media = getMediaConfig() || {};
  const missing = [];
  if (!configured.gemini) missing.push('gemini');
  if (!configured.openai) missing.push('openai');
  if (!media.pexelsConfigured) missing.push('pexels');
  if (!media.pixabayConfigured) missing.push('pixabay');
  return missing;
}

function cliMissingKeyProvider(result) {
  const text = `${(result && (result.message || result.error)) || ''}`;
  if (!/api[_ ]?key|kunci/i.test(text)) return null;
  if (/GEMINI_API_KEY/i.test(text)) return 'gemini';
  if (/OPENAI_API_KEY/i.test(text)) return 'openai';
  return 'gemini';
}

function buildHubCatalog() {
  return runStudioPython(['engine/provider_config.py', 'models', '--full'], 45000)
    .then((catalog) => runStudioPython(['engine/usage_tracker.py', 'status'], 45000)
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
  let provider = String(body.provider || 'auto').toLowerCase();
  let model = body.model ? String(body.model) : '';
  if (provider === 'auto' || !provider) {
    provider = 'auto';
    model = 'smart-auto';
  }
  const effort = body.effort ? String(body.effort) : '';
  // Lampiran milik permintaan ini. Tanpa ini, `for (const file of attachments)`
  // di bawah melempar ReferenceError dan stream chat menggantung.
  const attachments = Array.isArray(body.attachments)
    ? body.attachments.map(String).filter(Boolean)
    : [];
  const requestedSession = String(body.session_id || body.sessionId || '').trim();
  const reqWs = body.workspace ? path.basename(String(body.workspace).trim()) : '';
  const reqProject = body.project ? path.basename(String(body.project).trim()) : '';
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
  if (reqWs) appendProjectChat(reqWs, reqProject, 'user', userMsg);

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

  const heartbeatTimer = setInterval(() => {
    if (!res.writableEnded) {
      try { res.write(': keep-alive\n\n'); } catch (_) {}
    }
  }, 15000);
  if (typeof heartbeatTimer.unref === 'function') heartbeatTimer.unref();

  const activeWorkspace = session.workspace || st.active_workspace || '';
  emitStatus('Menyiapkan mesin...');

  if (activeChatProc) {
    try { activeChatProc.kill('SIGTERM'); } catch (_) {}
    activeChatProc = null;
  }

  const args = ['engine/operator.py', '--hub-chat', userMsg, '--mode', chatMode,
    '--provider', provider || 'auto', '--session-id', session.id];
  if (model) args.push('--model', model);
  if (effort) args.push('--effort', effort);
  // Pilihan manual (provider eksplisit atau tombol ulangi) TIDAK boleh ditimpa Auto.
  if (body.forceManual || (provider && provider !== 'auto')) args.push('--force-manual');
  if (activeWorkspace) args.push('--workspace', activeWorkspace);
  if (reqProject) args.push('--project', reqProject);
  for (const file of attachments) args.push('--file', file);

  const proc = spawn(resolvePythonBin(), args, {
    cwd: CONTENT_STUDIO_DIR,
    env: studioPythonEnv(),
  });
  activeChatProc = proc;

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
        // Peringatan data satu kali untuk provider yang mencatat prompt (Kilo).
        try {
          const notice = String(meta.dataNotice || '');
          if (notice) {
            const noticeState = readState();
            const shown = noticeState.shown_data_notices || {};
            if (!shown[meta.provider]) {
              noticeState.shown_data_notices = { ...shown, [meta.provider]: true };
              writeState(noticeState);
              emit({ type: 'data_warning', provider: meta.provider, text: notice });
            }
          }
        } catch (_) {}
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
  }
  const onClose = () => {
    stopTimers();
    if (activeChatProc === proc) {
      try { proc.kill('SIGTERM'); } catch (_) {}
      activeChatProc = null;
    }
  };
  req.once('close', onClose);
  res.once('close', onClose);

  proc.on('exit', (code) => {
    cleanup();
    if (stderrBuffer) handleStderrLine(stderrBuffer);
    const finalReply = stripAnsi(stdoutText).trim();
    const errTail = cleanStderr(stderrAll).split('\n').slice(-4).join(' ').slice(0, 500);

    if (code === 0 && finalReply && !(metaSent && metaSent.action === 'open_api_keys')) {
      // Kartu usulan workspace: disimpan sebagai draf, BUKAN ditulis ke disk.
      const parsed = parseWorkspaceProposal(finalReply);
      const cleanReply = parsed.text || finalReply;
      if (parsed.proposal) {
        const targetWs = reqWs || String(parsed.proposal.workspace || '').trim();
        let saved = null;
        try {
          if (targetWs) saved = savePendingProposal(targetWs, parsed.proposal, 'agent');
        } catch (_) { saved = null; }
        emit({
          type: 'workspace_proposal',
          workspace: targetWs || '',
          proposal: saved ? saved.fields : normalizeWorkspaceFields(parsed.proposal),
          is_new: saved ? Boolean(saved.is_new) : true,
          applied: false,
        });
      }
      session.messages.push({ role: 'assistant', content: cleanReply, timestamp: Date.now(), meta: metaSent });
      session.updated_at = Date.now();
      saveSession(session);
      if (activeWorkspace) appendProjectChat(activeWorkspace, reqProject, 'assistant', cleanReply, metaSent);
      emit({ type: 'done', text: cleanReply, session_id: session.id, meta: metaSent });
    } else {
      const fallback = finalReply || (metaSent && metaSent.notice) || errTail || `Agent Hub keluar dengan kode ${code}`;
      session.messages.push({ role: 'assistant', content: fallback, timestamp: Date.now() });
      session.updated_at = Date.now();
      saveSession(session);
      emit({
        type: 'error',
        text: fallback,
        session_id: session.id,
        action: (metaSent && metaSent.action) || '',
        actionLabel: (metaSent && metaSent.actionLabel) || '',
        cause: (metaSent && metaSent.cause) || '',
      });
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

  // V3.8: Semua percakapan memakai Unified Agent Hub (Auto router + live verification).
  const hubRequested = true;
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
  };
  req.once('close', onClientClose);
  res.once('close', onClientClose);

  proc.on('exit', (code) => {
    stopChatTimers();
    if (activeChatProc === proc) activeChatProc = null;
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


// ── Ide, Brief, dan Penerimaan Proyek/Cabang (V4.0) ──────────────────────────

const REFERENCE_URL_RE = /^https?:\/\/[^\s]+$/i;

function sanitizeUrls(values) {
  const raw = Array.isArray(values) ? values : String(values || '').split(/\s+/);
  const out = [];
  for (const value of raw) {
    const url = String(value || '').trim();
    if (!url) continue;
    if (!REFERENCE_URL_RE.test(url)) continue;
    if (!out.includes(url)) out.push(url);
    if (out.length >= 3) break;
  }
  return out;
}

function detectPlatform(text) {
  const t = String(text || '').toLowerCase();
  if (t.includes('tiktok')) return 'TikTok';
  if (t.includes('instagram') || t.includes('reels')) return 'Instagram Reels';
  if (t.includes('youtube') || t.includes('shorts')) return 'YouTube Shorts';
  return 'TikTok';
}

function buildIdeaBrief(idea, opts = {}) {
  const text = String(idea || '').trim();
  const words = text.split(/\s+/).filter(Boolean);
  const title = words.slice(0, 9).join(' ') || 'Ide baru';
  const platform = opts.platform || detectPlatform(text);
  const longForm = /long|panjang|menit|podcast|bab/i.test(text) || words.length > 90;
  const aspect = opts.aspect_ratio || (platform === 'YouTube Shorts' ? '9:16' : '9:16');
  const duration = longForm ? '8-12 menit' : '45-60 detik';
  const style = opts.style || (/vlog|daily|harian/i.test(text) ? 'Vlog personal, hangat' :
    /edukasi|tips|cara|tutorial/i.test(text) ? 'Edukasi cepat, tegas' : 'Naratif sinematik');
  const points = [];
  const source = String(opts.points_hint || text);
  const chunks = source.split(/[.;\n]/).map((x) => x.trim()).filter((x) => x.length > 3);
  for (let i = 0; i < 3; i++) {
    points.push(chunks[i] || ['Hook yang langsung menusuk', 'Bukti atau demo yang konkret', 'Ajakan aksi yang jelas'][i]);
  }
  return {
    title: title.charAt(0).toUpperCase() + title.slice(1),
    platform,
    format: longForm ? 'long' : 'short',
    aspect_ratio: aspect,
    duration,
    style,
    points,
    niche: String(opts.niche || '').trim(),
    idea: text,
    references: Array.isArray(opts.references) ? opts.references : [],
    agent: opts.agent || 'auto',
    model: opts.model || '',
    automatic: opts.automatic === true,
  };
}

function findProjectByNiche(niche) {
  const target = normalizeNiche(niche);
  if (!target) return '';
  for (const ws of listWorkspaces()) {
    if (!ws.is_project) continue;
    if (normalizeNiche(ws.niche) === target) return ws.name;
  }
  return '';
}

function acceptIdeaBrief(body = {}) {
  const idea = String(body.idea || '').trim();
  if (!idea) throw new Error('Ide tidak boleh kosong');
  const brief = body.brief && typeof body.brief === 'object'
    ? body.brief
    : buildIdeaBrief(idea, body);
  const requestedProject = slugifyName(body.project_id || body.project || '');
  const niche = String(brief.niche || body.niche || '').trim();
  const branchName = slugifyName(body.branch_name || brief.title || 'Cabang 1').slice(0, 48) || 'Cabang 1';
  const references = Array.isArray(body.references) ? body.references : [];

  if (requestedProject) {
    const branch = createBranch(requestedProject, branchName, {
      niche: niche || undefined,
      brief,
      aspect_ratio: brief.aspect_ratio || '9:16',
      references: references.map((r) => (typeof r === 'string' ? { url: r } : r)),
      inherit_references: false,
    });
    return {
      status: 'ok',
      project_id: requestedProject,
      workspace: branch.name,
      branch: branch.project.branch,
      brief,
      created: 'branch',
    };
  }

  const projectName = slugifyName(body.project_name || brief.title || 'Proyek Baru').slice(0, 48) || 'Proyek Baru';
  if (readWorkspaceRaw(projectName)) {
    throw new Error(`Proyek "${projectName}" sudah ada`);
  }
  ensureProjectRecord(projectName, {
    niche,
    rules: String(body.rules || ''),
    references: references.map((r) => (typeof r === 'string' ? { url: r } : r)),
  });
  const branch = createBranch(projectName, branchName, {
    niche,
    brief,
    aspect_ratio: brief.aspect_ratio || '9:16',
    references: references.map((r) => (typeof r === 'string' ? { url: r } : r)),
    inherit_references: false,
  });
  return {
    status: 'ok',
    project_id: projectName,
    workspace: branch.name,
    branch: branch.project.branch,
    brief,
    created: 'project',
  };
}

// ── Referensi Tautan (Fase 4) ────────────────────────────────────────────────

const REFERENCE_CACHE_DIR = path.join(CONTENT_STUDIO_DIR, '.cache', 'references');
const referenceJobs = new Map();

function referenceHash(url) {
  return crypto.createHash('md5').update(String(url)).digest('hex');
}

function readCachedDna(url) {
  try {
    const file = path.join(REFERENCE_CACHE_DIR, `${referenceHash(url)}.json`);
    if (!fs.existsSync(file)) return null;
    const data = JSON.parse(fs.readFileSync(file, 'utf8'));
    return data && data.dna ? data : null;
  } catch (_) {
    return null;
  }
}

function writeCachedDna(url, dna) {
  try {
    fs.mkdirSync(REFERENCE_CACHE_DIR, { recursive: true });
    fs.writeFileSync(
      path.join(REFERENCE_CACHE_DIR, `${referenceHash(url)}.json`),
      JSON.stringify({ url, dna, cached_at: new Date().toISOString() }, null, 2),
    );
  } catch (_) {}
}

function dnaSummary(dna) {
  const parts = [];
  if (dna.aspect_ratio) parts.push(dna.aspect_ratio);
  if (dna.duration_seconds) parts.push(`${Math.round(dna.duration_seconds)} dtk`);
  if (dna.pacing) parts.push(dna.pacing);
  if (dna.audio_style) parts.push(dna.audio_style);
  return parts.join(' · ');
}

function pacingLabel(cuts, duration) {
  if (!duration || duration <= 0) return 'tidak diketahui';
  const perMinute = (cuts || 0) / (duration / 60);
  if (!cuts) return 'tenang';
  if (perMinute >= 24) return 'sangat cepat';
  if (perMinute >= 12) return 'cepat';
  if (perMinute >= 5) return 'sedang';
  return 'lambat';
}

function newestFileIn(dir) {
  try {
    const files = fs.readdirSync(dir, { withFileTypes: true })
      .filter((e) => e.isFile() && !e.name.startsWith('.'))
      .map((e) => path.join(dir, e.name))
      .map((full) => {
        try { return { full, mtime: fs.statSync(full).mtimeMs }; } catch (_) { return null; }
      })
      .filter(Boolean)
      .sort((a, b) => b.mtime - a.mtime);
    return files.length ? files[0].full : '';
  } catch (_) {
    return '';
  }
}

async function runPythonBin(args, timeoutMs) {
  return execFileAsync(resolvePythonBin(), args, {
    cwd: CONTENT_STUDIO_DIR,
    env: studioPythonEnv(),
    timeout: timeoutMs,
    maxBuffer: 12 * 1024 * 1024,
  });
}

async function analyzeOneReference(url, project, aspectRatio) {
  const cached = readCachedDna(url);
  if (cached) {
    return { url, dna: cached.dna, cached: true, summary: dnaSummary(cached.dna) };
  }
  // Seam pengujian offline: CI tidak punya ffmpeg/yt-dlp maupun jaringan keluar.
  if (process.env.CONTENTSTUDIO_REFERENCE_OFFLINE === '1') {
    const dna = {
      url,
      title: String(url).split('/').pop() || url,
      aspect_ratio: aspectRatio || '9:16',
      duration_seconds: 30,
      pacing: 'cepat',
      audio_style: 'audio aktif (musik/narasi)',
      format_scale: 'short',
      mechanics_summary: 'Rasio 9:16, pacing cepat, 12 potongan terdeteksi.',
      visual_style_anchor: 'mengikuti pola referensi',
      source: 'reference_dna',
    };
    writeCachedDna(url, dna);
    return { url, dna, cached: false, summary: dnaSummary(dna) };
  }

  const hash = referenceHash(url);
  const workDir = path.join(REFERENCE_CACHE_DIR, hash);
  fs.mkdirSync(workDir, { recursive: true });
  const mediaDir = path.join(workDir, 'media');
  fs.mkdirSync(mediaDir, { recursive: true });

  await runPythonBin(
    ['engine/fetch.py', 'media', url, '--out', mediaDir, '--max-height', '360', '--section', '0-45'],
    90000,
  );
  const mediaFile = newestFileIn(mediaDir);
  if (!mediaFile) throw new Error('Unduhan referensi tidak menghasilkan file');

  let probe = {};
  try {
    await runPythonBin(['engine/inspect.py', 'probe', mediaFile, '--out', workDir], 45000);
    const probePath = path.join(workDir, 'probe.json');
    if (fs.existsSync(probePath)) probe = JSON.parse(fs.readFileSync(probePath, 'utf8'));
  } catch (_) {}

  let cuts = 0;
  try {
    await runPythonBin(['engine/inspect.py', 'signals', mediaFile, '--out', workDir], 45000);
    const sigPath = path.join(workDir, 'signals.json');
    if (fs.existsSync(sigPath)) {
      const sig = JSON.parse(fs.readFileSync(sigPath, 'utf8'));
      cuts = Array.isArray(sig.scenes) ? sig.scenes.length : (Array.isArray(sig.scene_changes) ? sig.scene_changes.length : 0);
    }
  } catch (_) {}

  const duration = Number(probe.duration || (probe.video || {}).duration || 0);
  const ratio = String(((probe.video || {}).aspect_ratio) || aspectRatio || '9:16');
  const hasAudio = Boolean(probe.has_audio);
  const dna = {
    url,
    title: path.basename(mediaFile),
    aspect_ratio: ratio,
    duration_seconds: Math.round(duration * 10) / 10,
    pacing: pacingLabel(cuts, duration),
    audio_style: hasAudio ? 'audio aktif (musik/narasi)' : 'tanpa audio',
    format_scale: duration > 180 ? 'long' : 'short',
    mechanics_summary: `Rasio ${ratio}, pacing ${pacingLabel(cuts, duration)}, ${cuts || 0} potongan terdeteksi dalam ${Math.round(duration)} detik.`,
    visual_style_anchor: 'mengikuti pola referensi',
    source: 'reference_dna',
  };
  writeCachedDna(url, dna);

  if (project) {
    const raw = readWorkspaceRaw(project);
    if (raw) {
      const refs = Array.isArray(raw.project.references) ? raw.project.references.slice() : [];
      if (!refs.some((r) => (r && r.url) === url)) {
        refs.push({ url, title: dna.title, dna, dna_summary: dnaSummary(dna) });
        raw.project.references = refs;
        raw.project.updated_at = new Date().toISOString();
        try {
          fs.writeFileSync(path.join(raw.path, 'project.json'), JSON.stringify(raw.project, null, 2));
        } catch (_) {}
      }
    }
  }

  return { url, dna, cached: false, summary: dnaSummary(dna) };
}

async function runReferenceJob(job) {
  job.status = 'running';
  for (const url of job.urls) {
    if (job.cancelled) break;
    try {
      const result = await analyzeOneReference(url, job.project, job.aspect_ratio);
      job.results.push(result);
    } catch (e) {
      const message = String(e.stderr || e.message || 'Referensi gagal dianalisis');
      job.errors.push({
        url,
        error: message.slice(0, 240),
        can_update_ytdlp: /yt.?dlp|download|unsupported url|http error/i.test(message),
      });
    }
  }
  job.status = job.cancelled ? 'cancelled' : 'done';
  job.finished_at = Date.now();
}

function startReferenceJob(body = {}) {
  const urls = sanitizeUrls(body.urls || body.url);
  if (!urls.length) throw new Error('Masukkan 1-3 tautan http(s) yang valid');
  const jobId = `ref_${Date.now()}_${crypto.randomBytes(2).toString('hex')}`;
  const job = {
    id: jobId,
    urls,
    project: path.basename(String(body.project || '')),
    aspect_ratio: String(body.aspect_ratio || '9:16'),
    status: 'queued',
    results: [],
    errors: [],
    cancelled: false,
    created_at: Date.now(),
  };
  referenceJobs.set(jobId, job);
  runReferenceJob(job).catch((e) => {
    job.status = 'error';
    job.errors.push({ url: '', error: String(e.message || e).slice(0, 240), can_update_ytdlp: false });
  });
  return job;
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
    let coreSha = process.env.CONTENTSTUDIO_CORE_SHA256 || '';
    if (!coreSha) {
      try {
        const marker = path.join(CONTENT_STUDIO_DIR, '.core_sha256');
        if (fs.existsSync(marker)) coreSha = fs.readFileSync(marker, 'utf8').trim();
      } catch (_) {}
    }
    return sendJson(res, 200, {
      status: 'ok',
      pid: process.pid,
      core_sha256: coreSha,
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

  // ── Cabang (Fase 2) ──────────────────────────────────────────────────────
  const wsBranchesMatch = pathname.match(/^\/workspaces\/([^\/]+)\/branches$/);
  if (wsBranchesMatch && req.method === 'GET') {
    const projectName = decodeURIComponent(wsBranchesMatch[1]);
    const summary = projectSummaryFor(projectName);
    if (!summary) {
      return sendJson(res, 404, { status: 'error', error: `Proyek "${projectName}" tidak ditemukan` });
    }
    const branches = listBranchesOf(projectName).map((b) => ({
      workspace: b.workspace,
      branch: b.branch,
      parent: b.parent,
      niche: b.niche,
      legacy: b.legacy,
      progress: projectProgress(b.project),
      project_id: b.parent,
      cabang_id: b.workspace,
    }));
    return sendJson(res, 200, {
      status: 'ok',
      project_id: projectName,
      niche: summary.niche,
      rules: summary.rules,
      references: summary.references,
      branch_count: branches.length,
      branches,
    });
  }
  if (wsBranchesMatch && req.method === 'POST') {
    const projectName = decodeURIComponent(wsBranchesMatch[1]);
    let body = {};
    try { body = await readJsonBody(req); } catch (_) {}
    try {
      const branch = createBranch(projectName, body.name || body.branch || body.title, {
        niche: body.niche,
        rules: body.rules,
        inherit_references: body.inherit_references !== false,
        aspect_ratio: body.aspect_ratio,
        brief: body.brief,
      });
      return sendJson(res, 200, {
        status: 'ok',
        project_id: projectName,
        workspace: branch.name,
        branch: branch.project.branch,
        project: branch.project,
      });
    } catch (e) {
      return sendJson(res, 400, { status: 'error', error: e.message || 'Gagal membuat cabang' });
    }
  }

  // ── Workspace -> Banyak Project + Galeri per Workspace ────────────────────
  if (req.method === 'GET' && pathname === '/api/workspaces') {
    fs.mkdirSync(WORKSPACES_DIR, { recursive: true });
    const rows = [];
    let entries = [];
    try { entries = fs.readdirSync(WORKSPACES_DIR, { withFileTypes: true }); } catch (_) {}
    for (const ent of entries) {
      if (!ent.isDirectory() || ent.name.startsWith('.')) continue;
      const dir = path.join(WORKSPACES_DIR, ent.name);
      const meta = readJsonSafe(path.join(dir, 'workspace.json'));
      const projects = listWorkspaceProjects(ent.name);
      rows.push({
        id: ent.name,
        name: meta.name || ent.name,
        niche: meta.niche || '',
        style: meta.style || '',
        aspect_ratio: meta.aspect_ratio || '9:16',
        project_count: projects.length,
        final_count: projects.reduce((n, p) => n + p.final_count, 0),
        projects,
      });
    }
    rows.sort((a, b) => String(a.name).localeCompare(String(b.name)));
    return sendJson(res, 200, { status: 'ok', workspaces: rows });
  }

  if (req.method === 'POST' && pathname === '/api/workspaces') {
    let body = {};
    try { body = await readJsonBody(req); } catch (_) {}
    try {
      const created = createNestedWorkspace(body);
      return sendJson(res, 200, { status: 'ok', workspace: created });
    } catch (e) {
      return sendJson(res, 400, { status: 'error', error: e.message || 'Gagal membuat workspace' });
    }
  }

  const wsProjectChatMatch = pathname.match(/^\/api\/workspaces\/([^\/]+)\/projects\/([^\/]+)\/chat$/);
  if (req.method === 'GET' && wsProjectChatMatch) {
    const wsName = decodeURIComponent(wsProjectChatMatch[1]);
    const projectId = decodeURIComponent(wsProjectChatMatch[2]);
    try {
      return sendJson(res, 200, { status: 'ok', ...readProjectChat(wsName, projectId) });
    } catch (e) {
      return sendJson(res, 500, { status: 'error', error: e.message || 'Gagal membaca riwayat chat' });
    }
  }

  const wsProposalMatch = pathname.match(/^\/api\/workspaces\/([^\/]+)\/proposal(\/apply)?$/);
  if (wsProposalMatch) {
    const wsName = decodeURIComponent(wsProposalMatch[1]);
    const isApply = Boolean(wsProposalMatch[2]);
    if (req.method === 'GET' && !isApply) {
      return sendJson(res, 200, {
        status: 'ok',
        workspace: slugifyName(wsName),
        proposal: readPendingProposal(wsName),
      });
    }
    if (req.method === 'POST') {
      let body = {};
      try { body = await readJsonBody(req); } catch (_) {}
      try {
        if (isApply) {
          // Hanya di sini workspace.json benar-benar ditulis.
          const fields = body.fields || body.proposal || body;
          const applied = applyWorkspaceProposal(wsName, fields);
          return sendJson(res, 200, { status: 'ok', workspace: applied });
        }
        const saved = savePendingProposal(wsName, body.fields || body.proposal || body, 'user_revision');
        return sendJson(res, 200, { status: 'ok', proposal: saved });
      } catch (e) {
        return sendJson(res, 400, { status: 'error', error: e.message || 'Gagal memproses usulan workspace' });
      }
    }
  }

  const wsProjectsMatch = pathname.match(/^\/api\/workspaces\/([^\/]+)\/projects$/);
  if (wsProjectsMatch) {
    const wsName = decodeURIComponent(wsProjectsMatch[1]);
    if (req.method === 'GET') {
      return sendJson(res, 200, {
        status: 'ok',
        workspace: slugifyName(wsName),
        projects: listWorkspaceProjects(wsName),
      });
    }
    if (req.method === 'POST') {
      let body = {};
      try { body = await readJsonBody(req); } catch (_) {}
      try {
        const created = createWorkspaceProject(wsName, body);
        return sendJson(res, 200, { status: 'ok', project: created });
      } catch (e) {
        return sendJson(res, 400, { status: 'error', error: e.message || 'Gagal membuat project' });
      }
    }
  }

  const wsGalleryMatch = pathname.match(/^\/api\/workspaces\/([^\/]+)\/gallery$/);
  if (req.method === 'GET' && wsGalleryMatch) {
    const wsName = decodeURIComponent(wsGalleryMatch[1]);
    const kind = new URL(req.url, `http://${req.headers.host || 'localhost'}`).searchParams.get('kind') || 'final';
    try {
      return sendJson(res, 200, {
        status: 'ok',
        workspace: slugifyName(wsName),
        kind,
        items: workspaceGallery(wsName, kind),
      });
    } catch (e) {
      return sendJson(res, 500, { status: 'error', error: e.message || 'Gagal membaca galeri' });
    }
  }

  const wsGalleryDeleteMatch = pathname.match(/^\/api\/workspaces\/([^\/]+)\/gallery\/delete$/);
  if (req.method === 'POST' && wsGalleryDeleteMatch) {
    const wsName = decodeURIComponent(wsGalleryDeleteMatch[1]);
    let body = {};
    try { body = await readJsonBody(req); } catch (_) {}
    try {
      const result = deleteWorkspaceGalleryFile(wsName, body.path);
      return sendJson(res, 200, { status: 'ok', ...result });
    } catch (e) {
      return sendJson(res, 400, { status: 'error', error: e.message || 'Gagal menghapus file' });
    }
  }

  // ── Proyek, Ide & Brief (Fase 1-2) ───────────────────────────────────────
  if (req.method === 'GET' && pathname === '/api/projects') {
    const projects = [];
    for (const ws of listWorkspaces()) {
      if (!ws.is_project) continue;
      try {
        const summary = projectSummaryFor(ws.name);
        if (summary) projects.push(summary);
      } catch (_) {}
    }
    const niches = Array.from(new Set(projects.map((p) => p.niche).filter(Boolean)));
    return sendJson(res, 200, { status: 'ok', projects, niches });
  }

  if (req.method === 'POST' && pathname === '/api/projects') {
    let body = {};
    try { body = await readJsonBody(req); } catch (_) {}
    try {
      const name = slugifyName(body.name || body.title || '');
      if (!name) throw new Error('Nama proyek tidak valid');
      if (readWorkspaceRaw(name)) throw new Error(`Proyek "${name}" sudah ada`);
      ensureProjectRecord(name, {
        niche: body.niche || '',
        rules: body.rules || '',
        references: Array.isArray(body.references) ? body.references : [],
      });
      const branch = createBranch(name, body.branch_name || name, {
        niche: body.niche || '',
        rules: body.rules || '',
      });
      return sendJson(res, 200, {
        status: 'ok',
        project_id: name,
        workspace: branch.name,
        branch: branch.project.branch,
        project: projectSummaryFor(name),
      });
    } catch (e) {
      return sendJson(res, 400, { status: 'error', error: e.message || 'Gagal membuat proyek' });
    }
  }

  const projApiMatch = pathname.match(/^\/api\/projects\/([^\/]+)$/);
  if (projApiMatch && req.method === 'PUT') {
    const projectName = decodeURIComponent(projApiMatch[1]);
    let body = {};
    try { body = await readJsonBody(req); } catch (_) {}
    const raw = readWorkspaceRaw(projectName);
    if (!raw) return sendJson(res, 404, { status: 'error', error: `Proyek "${projectName}" tidak ditemukan` });
    if (raw.project.type !== 'project') {
      return sendJson(res, 400, { status: 'error', error: 'Workspace lama tidak punya berkas Proyek induk' });
    }
    if (body.niche !== undefined) raw.project.niche = String(body.niche || '');
    if (body.rules !== undefined) raw.project.rules = String(body.rules || '');
    if (Array.isArray(body.references)) raw.project.references = body.references;
    raw.project.updated_at = new Date().toISOString();
    try {
      fs.writeFileSync(path.join(raw.path, 'project.json'), JSON.stringify(raw.project, null, 2));
      return sendJson(res, 200, { status: 'ok', project: projectSummaryFor(projectName) });
    } catch (e) {
      return sendJson(res, 500, { status: 'error', error: e.message || 'Gagal menyimpan proyek' });
    }
  }

  if (projApiMatch && req.method === 'DELETE') {
    const projectName = decodeURIComponent(projApiMatch[1]);
    let body = {};
    try { body = await readJsonBody(req); } catch (_) {}
    try {
      const result = deleteWorkspace(projectName, { include_branches: body.include_branches === true });
      return sendJson(res, 200, { status: 'ok', ...result });
    } catch (e) {
      if (e.code === 'confirmation_required') {
        return sendJson(res, 409, {
          status: 'error',
          code: 'confirmation_required',
          error: e.message,
          branch_count: e.branch_count || 0,
          branches: e.branches || [],
        });
      }
      return sendJson(res, 400, { status: 'error', error: e.message || 'Gagal menghapus proyek' });
    }
  }

  if (req.method === 'POST' && pathname === '/api/ideas/brief') {
    let body = {};
    try { body = await readJsonBody(req); } catch (_) {}
    const idea = String(body.idea || '').trim();
    if (!idea) return sendJson(res, 400, { status: 'error', error: 'Ide tidak boleh kosong' });
    const urls = sanitizeUrls(body.urls || body.references || []);
    const niche = String(body.niche || '').trim();
    const references = urls.map((u) => {
      const cached = readCachedDna(u);
      return cached
        ? { url: u, dna: cached.dna, summary: dnaSummary(cached.dna) }
        : { url: u, summary: 'sedang dianalisis' };
    });

    // Brief dibuat Agent Hub dengan model kuat (aturan Auto: Brief = kuat).
    let generated = null;
    try {
      const args = ['engine/agent_hub.py', 'brief', '--idea', idea];
      if (niche) args.push('--niche', niche);
      if (references.length) args.push('--references-json', JSON.stringify(references));
      generated = await runStudioPython(args, 60000);
    } catch (e) {
      generated = { status: 'fallback', automatic: true, error: String(e.message || '').slice(0, 200) };
    }

    let brief;
    if (generated && generated.status === 'ok' && generated.brief && typeof generated.brief === 'object') {
      brief = {
        ...generated.brief,
        niche,
        idea,
        references,
        agent: generated.agent || body.agent || 'auto',
        model: String(generated.model || ''),
        automatic: false,
      };
    } else {
      brief = buildIdeaBrief(idea, {
        niche,
        aspect_ratio: body.aspect_ratio,
        platform: body.platform,
        style: body.style,
        references,
        agent: body.agent || 'auto',
        automatic: true,
      });
      brief.note = 'Draf otomatis';
    }
    const sameNicheProject = findProjectByNiche(brief.niche);
    return sendJson(res, 200, {
      status: 'ok',
      brief,
      automatic: brief.automatic === true,
      agent: brief.agent || 'auto',
      model: brief.model || '',
      suggestion: sameNicheProject
        ? `Niche sama dengan proyek "${sameNicheProject}". Tambahkan sebagai cabang di proyek itu, atau buat proyek baru.`
        : 'Belum ada proyek dengan niche ini. Buat proyek baru.',
      same_niche_project: sameNicheProject,
      reference_urls: urls,
    });
  }

  if (req.method === 'POST' && pathname === '/api/ideas/accept') {
    let body = {};
    try { body = await readJsonBody(req); } catch (_) {}
    try {
      const result = acceptIdeaBrief(body);
      const st = readState();
      st.active_workspace = result.workspace;
      writeState(st);
      return sendJson(res, 200, result);
    } catch (e) {
      return sendJson(res, 400, { status: 'error', error: e.message || 'Gagal membuat proyek/cabang' });
    }
  }

  // ── Agent Hub (Fase 3) ───────────────────────────────────────────────────
  if (req.method === 'GET' && pathname === '/api/agents') {
    try {
      const projectArg = String(urlObj.searchParams.get('project') || '').trim();
      const args = ['engine/agent_hub.py', 'agents'];
      if (projectArg) args.push('--workspace', path.basename(projectArg));
      const payload = await runStudioPython(args, 60000);
      return sendJson(res, 200, payload);
    } catch (e) {
      return sendJson(res, 500, { status: 'error', error: e.message || 'Gagal memuat Agent Hub', agents: [] });
    }
  }

  // K5: status tiap provider + alasan model terpilih, siap disalin.
  if (req.method === 'GET' && pathname === '/api/agent/diagnostics') {
    try {
      const projectArg = String(urlObj.searchParams.get('project') || '').trim();
      const args = ['engine/agent_hub.py', 'diagnostics'];
      if (projectArg) args.push('--workspace', path.basename(projectArg));
      const payload = await runStudioPython(args, 30000);
      return sendJson(res, 200, payload);
    } catch (e) {
      return sendJson(res, 500, { status: 'error', error: e.message || 'Gagal memuat diagnosa',
        providers: [], text: '' });
    }
  }

  const projAgentMatch = pathname.match(/^\/api\/projects\/([^\/]+)\/agent$/);
  if (projAgentMatch) {
    const projectName = decodeURIComponent(projAgentMatch[1]);
    if (req.method === 'GET') {
      const raw = readWorkspaceRaw(projectName);
      if (!raw) return sendJson(res, 404, { status: 'error', error: 'Proyek tidak ditemukan' });
      const selection = normalizeAgentSelection(raw.project.agent_selection);
      return sendJson(res, 200, { status: 'ok', project_id: projectName, selection });
    }
    if (req.method === 'POST') {
      let body = {};
      try { body = await readJsonBody(req); } catch (_) {}
      const current = normalizeAgentSelection((readWorkspaceRaw(projectName) || {}).project?.agent_selection);
      const selection = normalizeAgentSelection({ ...current, ...body });
      if (body.confirm_paid) {
        // Konfirmasi berbayar dicatat SATU kali per model, per proyek.
        const key = `${selection.agent}/${selection.model}`;
        if (!selection.paid_confirmed.includes(key)) selection.paid_confirmed.push(key);
      }
      try {
        const saved = saveAgentSelection(projectName, selection);
        if (!saved) return sendJson(res, 404, { status: 'error', error: 'Proyek tidak ditemukan' });
        return sendJson(res, 200, { status: 'ok', project_id: projectName, selection: saved });
      } catch (e) {
        return sendJson(res, 500, { status: 'error', error: e.message || 'Gagal menyimpan pilihan agen' });
      }
    }
  }

  // ── Antrean tunda otomatis (Fase D) ──────────────────────────────────────
  if (req.method === 'GET' && pathname === '/api/agent/queue') {
    try {
      const status = await runStudioPython(['engine/request_queue.py'], 30000);
      return sendJson(res, 200, { status: 'ok', ...status });
    } catch (e) {
      return sendJson(res, 200, { status: 'ok', waiting: 0, running: 0, message: '', items: [] });
    }
  }

  if (req.method === 'POST' && pathname === '/api/agent/queue/cancel') {
    let body = {};
    try { body = await readJsonBody(req); } catch (_) {}
    const args = ['engine/request_queue.py', 'cancel'];
    if (body && body.id) args.push(String(body.id));
    try {
      const result = await runStudioPython(args, 30000);
      return sendJson(res, 200, { status: 'ok', ...result });
    } catch (e) {
      return sendJson(res, 200, { status: 'ok', cancelled: 0 });
    }
  }

  // Kirim tepat satu panggilan untuk item yang sudah waktunya.
  if (req.method === 'POST' && pathname === '/api/agent/queue/drain') {
    try {
      const result = await runStudioPython(['engine/request_queue.py', 'drain'], 240000);
      return sendJson(res, 200, { status: 'ok', ...result });
    } catch (e) {
      return sendJson(res, 200, { status: 'ok', sent: 0, error: e.message || '' });
    }
  }

  // ── Riwayat panggilan (Fase E) ───────────────────────────────────────────
  if (req.method === 'GET' && pathname === '/api/agent/history') {
    try {
      const data = await runStudioPython(['engine/call_history.py'], 30000);
      return sendJson(res, 200, { status: 'ok', ...data });
    } catch (e) {
      return sendJson(res, 200, { status: 'ok', count: 0, entries: [], summary: '' });
    }
  }

  if (req.method === 'GET' && pathname === '/api/agent/history/summary') {
    try {
      const data = await runStudioPython(['engine/call_history.py', 'summary'], 30000);
      return sendJson(res, 200, { status: 'ok', ...data });
    } catch (e) {
      return sendJson(res, 200, { status: 'ok', summary: 'Belum ada panggilan model.' });
    }
  }

  if (req.method === 'POST' && pathname === '/api/settings/providers/test-model') {
    let body = {};
    try { body = await readJsonBody(req); } catch (_) {}
    const provider = String(body.provider || '').toLowerCase().trim();
    if (!provider) return sendJson(res, 400, { ok: false, error: 'Provider tidak ditentukan' });
    try {
      const result = await runStudioPython(
        ['engine/agent_hub.py', 'test-model', '--provider', provider, '--model', String(body.model || '')],
        60000,
      );
      return sendJson(res, 200, result);
    } catch (e) {
      return sendJson(res, 200, { ok: false, provider, error: e.message || 'Tes model gagal' });
    }
  }

  // ── Referensi Tautan (Fase 4) ────────────────────────────────────────────
  if (req.method === 'POST' && pathname === '/api/references/resolve') {
    let body = {};
    try { body = await readJsonBody(req); } catch (_) {}
    try {
      const job = startReferenceJob(body);
      return sendJson(res, 200, { status: 'ok', job_id: job.id, urls: job.urls });
    } catch (e) {
      return sendJson(res, 400, { status: 'error', error: e.message || 'Tautan referensi tidak valid' });
    }
  }

  const refJobMatch = pathname.match(/^\/api\/references\/([^\/]+)$/);
  if (refJobMatch && req.method === 'GET' && refJobMatch[1] !== 'cache') {
    const job = referenceJobs.get(refJobMatch[1]);
    if (!job) return sendJson(res, 404, { status: 'error', error: 'Pekerjaan referensi tidak ditemukan' });
    return sendJson(res, 200, {
      status: 'ok',
      job_id: job.id,
      state: job.status,
      results: job.results,
      errors: job.errors,
      urls: job.urls,
      cancelled: job.cancelled,
    });
  }

  const refCancelMatch = pathname.match(/^\/api\/references\/([^\/]+)\/cancel$/);
  if (refCancelMatch && req.method === 'POST') {
    const job = referenceJobs.get(refCancelMatch[1]);
    if (!job) return sendJson(res, 404, { status: 'error', error: 'Pekerjaan referensi tidak ditemukan' });
    job.cancelled = true;
    return sendJson(res, 200, { status: 'ok', job_id: job.id, state: job.cancelled ? 'cancelled' : job.status });
  }

  if (req.method === 'GET' && pathname === '/api/references/cache') {
    const url = urlObj.searchParams.get('url') || '';
    const cached = url ? readCachedDna(url) : null;
    return sendJson(res, 200, {
      status: 'ok',
      cached: Boolean(cached),
      dna: cached ? cached.dna : null,
      summary: cached ? dnaSummary(cached.dna) : '',
    });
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

  // ── Script & Scene Actions (V3.9): setiap endpoint hanya memanggil studio_cli.py ──
  const wsScriptMatch = pathname.match(/^\/workspaces\/([^\/]+)\/script$/);
  if (req.method === 'PUT' && wsScriptMatch) {
    const cleanName = path.basename(decodeURIComponent(wsScriptMatch[1]));
    if (!workspaceDirExists(cleanName)) {
      return sendJson(res, 404, { status: 'error', error: `Workspace "${cleanName}" tidak ditemukan` });
    }
    let body = {};
    try { body = await readJsonBody(req); } catch (_) {}
    const text = String(body.text || '');
    if (!text.trim()) {
      return sendJson(res, 400, { status: 'error', error: 'Naskah tidak boleh kosong' });
    }
    try {
      const result = await runCliAction(['script', 'set', '--project', cleanName, '--text', text], 60000);
      return sendJson(res, result.status === 'ok' ? 200 : 400, result);
    } catch (e) {
      return sendJson(res, 500, { status: 'error', error: e.message || 'Gagal menyimpan naskah' });
    }
  }

  const wsSplitMatch = pathname.match(/^\/workspaces\/([^\/]+)\/script\/split-scenes$/);
  if (req.method === 'POST' && wsSplitMatch) {
    const cleanName = path.basename(decodeURIComponent(wsSplitMatch[1]));
    if (!workspaceDirExists(cleanName)) {
      return sendJson(res, 404, { status: 'error', error: `Workspace "${cleanName}" tidak ditemukan` });
    }
    try {
      const result = await runCliAction(['script', 'split-scenes', '--project', cleanName], 120000);
      return sendJson(res, result.status === 'ok' ? 200 : 400, result);
    } catch (e) {
      return sendJson(res, 500, { status: 'error', error: e.message || 'Gagal memecah scene' });
    }
  }

  const wsRegenMatch = pathname.match(/^\/workspaces\/([^\/]+)\/scenes\/([^\/]+)\/regenerate$/);
  if (req.method === 'POST' && wsRegenMatch) {
    const cleanName = path.basename(decodeURIComponent(wsRegenMatch[1]));
    const sceneId = decodeURIComponent(wsRegenMatch[2]);
    if (!workspaceDirExists(cleanName)) {
      return sendJson(res, 404, { status: 'error', error: `Workspace "${cleanName}" tidak ditemukan` });
    }
    let body = {};
    try { body = await readJsonBody(req); } catch (_) {}
    const prompt = String(body.prompt || '').trim();
    // Tanpa kunci pun masih ada jalur Pollinations & grafis lokal, jadi jangan
    // blokir di precheck. Kunci yang kurang hanya dilaporkan bila akhirnya gagal.
    try {
      if (prompt) {
        const promptResult = await runCliAction(
          ['scene', 'set-prompt', '--project', cleanName, '--id', sceneId, '--prompt', prompt],
          60000,
        );
        if (promptResult.status === 'error') {
          return sendJson(res, 400, promptResult);
        }
      }
      const generated = await runCliAction(
        ['generate-media', '--project', cleanName, '--scene-id', sceneId, '--write-visual'],
        180000,
      );
      if (generated.status === 'error') {
        return sendJson(res, 400, {
          status: 'error',
          error: String(generated.message || 'Regenerate scene gagal').slice(0, 300),
          workers_missing: await missingWorkerKeys(),
          detail: generated,
        });
      }
      return sendJson(res, 200, {
        status: 'ok',
        project: cleanName,
        scene_id: sceneId,
        prompt: prompt || undefined,
        generate: generated,
      });
    } catch (e) {
      return sendJson(res, 500, { status: 'error', error: e.message || 'Regenerate scene gagal' });
    }
  }

  const wsResolveMatch = pathname.match(/^\/workspaces\/([^\/]+)\/assets\/resolve$/);
  if (req.method === 'POST' && wsResolveMatch) {
    const cleanName = path.basename(decodeURIComponent(wsResolveMatch[1]));
    if (!workspaceDirExists(cleanName)) {
      return sendJson(res, 404, { status: 'error', error: `Workspace "${cleanName}" tidak ditemukan` });
    }
    let body = {};
    try { body = await readJsonBody(req); } catch (_) {}
    // Worker grafis lokal & aset lokal tetap tersedia tanpa kunci, jadi
    // resolve-assets tidak diblokir oleh precheck kunci.
    const args = ['resolve-assets', '--project', cleanName];
    if (body.force === true) args.push('--force');
    if (body.scene !== undefined && body.scene !== null && String(body.scene).trim() !== '') {
      args.push('--scene', String(body.scene));
    }
    try {
      const result = await runCliAction(args, 240000);
      if (result.status === 'error') {
        return sendJson(res, 400, {
          ...result,
          error: String(result.message || result.error || 'Resolusi aset gagal').slice(0, 300),
          workers_missing: await missingWorkerKeys(),
        });
      }
      return sendJson(res, 200, result);
    } catch (e) {
      return sendJson(res, 500, { status: 'error', error: e.message || 'Resolusi aset gagal' });
    }
  }

  const wsFilesMatch = pathname.match(/^\/workspaces\/([^\/]+)\/files$/);
  if (req.method === 'GET' && wsFilesMatch) {
    const wsName = decodeURIComponent(wsFilesMatch[1]);
    const files = scanWorkspaceFiles(wsName);
    if (!files) {
      return sendJson(res, 404, { status: 'error', error: `Workspace "${wsName}" tidak ditemukan` });
    }
    const raw = readWorkspaceRaw(wsName);
    const projectId = (raw && raw.project && raw.project.parent) || wsName;
    const cabangId = wsName;
    const tagged = files.map((f) => ({ ...f, project_id: projectId, cabang_id: cabangId }));
    return sendJson(res, 200, {
      status: 'ok',
      workspace: wsName,
      project_id: projectId,
      cabang_id: cabangId,
      files: tagged,
    });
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
    const requestedRatio = String((body && (body.ratio || body.aspect_ratio)) || '').trim();
    if (requestedRatio) {
      body.aspect_ratio = requestedRatio;
      proj.aspect_ratio = requestedRatio;
      try { writeWorkspaceProject(cleanName, proj); } catch (_) {}
    }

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


  // ── Unified Agent Hub Endpoints (V3.8) ────────────────────────────────────
  if (req.method === 'GET' && pathname === '/api/models') {
    try {
      const { catalog, usage } = await buildHubCatalog();
      const verifiedProviders = (catalog.providers || []).filter((p) => {
        if (p.id === 'antigravity') return true;
        return Array.isArray(p.models) && p.models.length > 0;
      });
      return sendJson(res, 200, {
        status: 'ok',
        auto: { provider: 'auto', label: 'Auto (Terbaik per Tugas)' },
        active_provider: catalog.active_provider,
        active_model: catalog.active_model,
        reasoning_effort: catalog.reasoning_effort,
        fallback_order: catalog.fallback_order,
        providers: verifiedProviders,
        quota: usage.providers || {},
        usage_day: usage.day || '',
        usage_month: usage.month || '',
        last_sync: usage.last_sync || '',
      });
    } catch (e) {
      return sendJson(res, 500, { status: 'error', error: e.message });
    }
  }

  if (req.method === 'POST' && pathname === '/api/settings/providers/test') {
    let body;
    try { body = await readJsonBody(req); } catch (_) { return sendJson(res, 400, { ok: false, error: 'JSON tidak valid' }); }
    const provider = String(body.provider || '').toLowerCase().trim();
    const key = String(body.api_key || body.key || '').trim();
    const baseUrl = String(body.base_url || '').trim();
    const modelId = String(body.model_id || body.model || '').trim();
    const args = ['engine/provider_config.py', 'test-provider', '--provider', provider];
    if (key) args.push('--key', key);
    if (baseUrl) args.push('--base-url', baseUrl);
    if (modelId) args.push('--model-id', modelId);
    try {
      const result = await runStudioPython(args, 30000);
      return sendJson(res, 200, result);
    } catch (e) {
      return sendJson(res, 200, { ok: false, error: e.message || 'Gagal memverifikasi provider' });
    }
  }

  // Tes live manual: verifikasi semua provider yang kuncinya terisi.
  if (req.method === 'POST' && pathname === '/api/models/verify') {
    try {
      const result = await runStudioPython(['engine/provider_config.py', 'verify-all'], 120000);
      return sendJson(res, 200, result);
    } catch (e) {
      return sendJson(res, 500, { status: 'error', error: e.message || 'Verifikasi model gagal' });
    }
  }

  if (req.method === 'POST' && pathname === '/api/models/refresh') {
    try {
      const result = await runStudioPython(['engine/usage_tracker.py', 'refresh'], 90000);
      let modelsRefresh = null;
      try {
        modelsRefresh = await runStudioPython(['engine/model_discovery.py', 'refresh-all'], 120000);
      } catch (err) {
        modelsRefresh = { status: 'error', error: err.message || 'Daftar model gagal disegarkan' };
      }
      return sendJson(res, 200, { status: 'ok', ...result, models_refresh: modelsRefresh });
    } catch (e) {
      return sendJson(res, 500, { status: 'error', error: e.message });
    }
  }

  if (req.method === 'GET' && pathname === '/api/settings/providers') {
    try {
      const settings = await runStudioPython(['engine/provider_config.py', 'settings'], 30000);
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
        ['engine/provider_config.py', 'save-settings', '--json', JSON.stringify(body)], 30000);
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

  // ── Media Indexer & Streamer Endpoints (V3.8) ──────────────────────────────
  if (req.method === 'GET' && (pathname === '/api/gallery/tree' || pathname === '/api/media' || pathname === '/api/media/index')) {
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

  if ((req.method === 'POST' && pathname === '/api/media/delete') || (req.method === 'DELETE' && pathname === '/api/media')) {
    handleMediaDelete(req, res).catch(() => {
      try {
        sendJson(res, 500, { ok: false, error: 'Gagal menghapus media', deleted: [], failed: [] });
      } catch (_) {}
    });
    return;
  }

  // ── Projects API Alias (V3.8) ─────────────────────────────────────────────
  if (req.method === 'GET' && pathname === '/api/projects') {
    return sendJson(res, 200, { status: 'ok', projects: listWorkspaces() });
  }

  const projApiDeleteMatch = pathname.match(/^\/api\/projects\/([^\/]+)$/);
  if (req.method === 'DELETE' && projApiDeleteMatch) {
    const wsName = decodeURIComponent(projApiDeleteMatch[1]);
    try {
      const result = deleteWorkspace(wsName);
      return sendJson(res, 200, { status: 'ok', ...result });
    } catch (e) {
      return sendJson(res, 400, { status: 'error', error: e.message || 'Gagal menghapus proyek' });
    }
  }

  return sendJson(res, 404, { status: 'error', error: 'Endpoint tidak ditemukan' });
});

if (require.main === module) {
  server.keepAliveTimeout = 65000;
  server.headersTimeout = 66000;
  server.listen(PORT, HOST, () => {
    console.log(`[studio-bridge] listening on http://${HOST}:${PORT}`);
    // Provider tanpa kunci (Kilo anonim) butuh daftar model: isi sekali saat
    // mulai hanya bila cache kosong/kedaluwarsa. Tidak memblokir server.
    try {
      if (process.env.CONTENTSTUDIO_BOOT_REFRESH !== '0') {
        Promise.resolve(runStudioPython(['engine/model_discovery.py', 'boot-refresh'], 60000))
          .catch(() => {});
      }
    } catch (_) {}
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
