// Itachi Universe — Official Web App (Cloudflare Pages + Encrypted Worker Proxy + Android Native Bridge)
const API_BASE = localStorage.getItem("itachi_api_base") || "https://itachi-backend.onrender.com";
const NATIVE = (typeof window !== "undefined" && window.ItachiNative && typeof window.ItachiNative.isNative === "function") ? window.ItachiNative : null;
function syncNativeTokens() {
  if (!NATIVE) return;
  try { NATIVE.syncTokens(state.token || "", state.adminToken || ""); } catch (_) {}
}

// ---- Persistent Web Device ID (localStorage + Cookie + IndexedDB) ----
function genDeviceId() {
  const chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
  const grp = (n) => Array.from({ length: n }, () => chars[Math.floor(Math.random() * chars.length)]).join("");
  return `WEB-${grp(4)}-${grp(4)}`;
}

function getCookie(name) {
  const m = document.cookie.match(new RegExp("(?:^|; )" + name + "=([^;]*)"));
  return m ? decodeURIComponent(m[1]) : "";
}

function setCookie(name, val) {
  document.cookie = `${name}=${encodeURIComponent(val)}; max-age=315360000; path=/; SameSite=Lax`;
}

function getWebDeviceId() {
  try {
    if (NATIVE && typeof NATIVE.deviceId === "function") {
      const ndid = (NATIVE.deviceId() || "").trim();
      if (ndid.length >= 6) {
        localStorage.setItem("itachi_web_device_id", ndid);
        return ndid;
      }
    }
  } catch {}
  let id = localStorage.getItem("itachi_web_device_id") || getCookie("itachi_web_did");
  if (!id || id.length < 8) {
    id = genDeviceId();
  }
  localStorage.setItem("itachi_web_device_id", id);
  setCookie("itachi_web_did", id);
  return id;
}

if (typeof window !== "undefined") {
  window.ItachiOnNativeSync = (did) => {
    if (did && did.length >= 6 && state.deviceId !== did) {
      state.deviceId = did;
      localStorage.setItem("itachi_web_device_id", did);
      render();
    }
  };
  window.ItachiHandleBack = () => {
    if (state.player) { closePlayer(); return true; }
    if (state.pdfModal) { state.pdfModal = null; render(); return true; }
    if (state.navPath && state.navPath.length > 0) { state.navPath.pop(); render(); return true; }
    if (state.tab === "downloader" && state.dlSubTab === "saved") { state.dlSubTab = "download"; render(); return true; }
    if (state.tab !== "home") { state.tab = "home"; render(); return true; }
    return false;
  };
}

// ---- State ----
const state = {
  tab: "home", // home | library | downloader | settings | about | admin
  deviceId: getWebDeviceId(),
  token: localStorage.getItem("itachi_token") || "",
  adminToken: localStorage.getItem("itachi_admin_token") || "",
  premium: false,
  batches: [],
  loadingCatalog: false,
  catalogError: "",
  announce: null,
  about: null,
  config: {},
  // Navigation inside Library/Home
  navPath: [], // [{type:'batch'|'subject'|'unit', item}]
  searchQuery: "",
  // Downloader state
  dlSubTab: "download", // download | saved
  dlUrl: "",
  dlBusy: false,
  dlResult: null,
  dlQualityIdx: 0,
  dlError: "",
  dlTxtUrls: [],
  dlTxtSelected: new Set(),
  savedStreams: JSON.parse(localStorage.getItem("itachi_saved_streams") || "[]"),
  // Player modal state
  player: null, // { title, protectedCourse, loading, error, streams, activeIdx, url, kind, audioUrl, encrypted }
  pdfModal: null, // { title, url }
  // Admin state
  adminSubTab: "control", // control | keys
  adminStats: null,
  adminKeys: [],
  adminKeyQuery: "",
  adminConfigDraft: null,
  adminBusy: false,
};

let activeHls = null;

// ---- Helpers ----
function cfgBool(k, def = true) {
  return typeof state.config[k] === "boolean" ? state.config[k] : def;
}
function cfgStr(k, def = "") {
  const v = state.config[k];
  return typeof v === "string" && v.trim() ? v : def;
}
function cfgText(k, def) {
  const t = state.config.texts || {};
  return typeof t[k] === "string" && t[k].trim() ? t[k] : def;
}

function esc(s) {
  return String(s ?? "")
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;");
}

function fmtDur(sec) {
  const t = Math.max(0, Math.floor(sec || 0));
  if (!t) return "";
  const h = Math.floor(t / 3600);
  const m = Math.floor((t % 3600) / 60);
  const s = t % 60;
  return h > 0
    ? `${h}:${String(m).padStart(2, "0")}:${String(s).padStart(2, "0")}`
    : `${String(m).padStart(2, "0")}:${String(s).padStart(2, "0")}`;
}

function toast(msg) {
  const root = document.getElementById("toast-root");
  if (!root) return;
  const el = document.createElement("div");
  el.className = "toast";
  el.textContent = msg;
  root.appendChild(el);
  setTimeout(() => el.remove(), 3000);
}

async function api(method, path, body = null, { admin = false } = {}) {
  const headers = { "Content-Type": "application/json" };
  const tok = admin ? state.adminToken : state.token;
  if (tok) headers["Authorization"] = `Bearer ${tok}`;
  const resp = await fetch(`${API_BASE}${path}`, {
    method,
    headers,
    body: body ? JSON.stringify(body) : undefined,
  });
  let data = null;
  const txt = await resp.text();
  try {
    data = txt ? JSON.parse(txt) : null;
  } catch {
    data = { detail: txt };
  }
  if (!resp.ok) {
    const err = new Error((data && (data.detail || data.message)) || `Server error (${resp.status})`);
    err.status = resp.status;
    throw err;
  }
  return data;
}

function applyTheme() {
  const theme = localStorage.getItem("itachi_theme") || "dark";
  const accent = localStorage.getItem("itachi_accent") || "crimson";
  document.body.className = `theme-${theme} accent-${accent}`;
}

// ---- Data Loaders ----
async function loadConfig() {
  try {
    state.config = await api("GET", "/app-config");
    document.title = cfgText("app_name", "Itachi Universe");
    render();
  } catch {}
}

async function loadCatalog() {
  state.loadingCatalog = true;
  state.catalogError = "";
  render();
  try {
    const data = await api("GET", "/catalog");
    state.premium = !!data.premium;
    state.batches = data.batches || [];
  } catch (e) {
    state.catalogError = e.message || "Could not load catalog.";
  } finally {
    state.loadingCatalog = false;
    render();
  }
}

async function loadMeta() {
  try {
    const ann = await api("GET", "/announce");
    if (ann && ann.text) state.announce = ann;
  } catch {}
  try {
    state.about = await api("GET", "/about");
  } catch {}
  render();
}

// ---- Auth Actions ----
async function activateKey(keyStr) {
  if (!keyStr.trim()) return toast("Enter your premium key.");
  try {
    const res = await api("POST", "/activate", { key: keyStr.trim(), device_id: state.deviceId });
    state.token = res.token;
    localStorage.setItem("itachi_token", res.token);
    toast("Premium activated on this browser!");
    await loadCatalog();
    state.tab = "home";
    render();
  } catch (e) {
    toast(e.message);
  }
}

async function loginPassword(pw) {
  if (!pw.trim()) return toast("Enter your password.");
  try {
    const res = await api("POST", "/login", { device_id: state.deviceId, password: pw });
    state.token = res.token;
    localStorage.setItem("itachi_token", res.token);
    toast("Logged in! Single-session lock active.");
    await loadCatalog();
    state.tab = "home";
    render();
  } catch (e) {
    toast(e.message);
  }
}

async function adminLogin(pw) {
  if (!pw.trim()) return toast("Enter admin code.");
  try {
    const res = await api("POST", "/admin/login", { password: pw, device_id: state.deviceId });
    state.adminToken = res.token;
    localStorage.setItem("itachi_admin_token", res.token);
    toast("Admin unlocked!");
    state.tab = "admin";
    loadAdminData();
    render();
  } catch (e) {
    toast(e.message);
  }
}

// ---- Protected Course Player (Encrypted Cloudflare Worker, NO DOWNLOAD) ----
async function openCourseLecture(lec) {
  if (!lec.free && !state.premium) {
    toast("Premium key required for this lecture.");
    state.tab = "settings";
    render();
    return;
  }
  state.player = {
    title: lec.title,
    protectedCourse: true,
    loading: true,
    error: "",
    streams: [],
    activeIdx: 0,
    url: "",
    kind: "mp4",
    audioUrl: "",
    encrypted: false,
  };
  render();
  try {
    const data = await api("GET", `/web/play/${lec.id}`);
    let playUrl = data.url || "";
    if (playUrl.startsWith("/")) playUrl = `${API_BASE}${playUrl}`;
    state.player = {
      ...state.player,
      loading: false,
      streams: data.streams || [],
      activeIdx: Math.max(0, (data.streams || []).findIndex((s) => s.url === data.url)),
      url: playUrl,
      kind: data.kind || "mp4",
      audioUrl: data.audio_url || "",
      encrypted: !!data.encrypted,
    };
    render();
    mountVideoElement();
  } catch (e) {
    state.player.loading = false;
    state.player.error = e.message || "Could not start encrypted stream.";
    render();
  }
}

function openDownloaderPlayer(title, url, kind = "mp4", audioUrl = "", fallbackUrl = "") {
  state.player = {
    title,
    protectedCourse: false,
    loading: false,
    error: "",
    streams: [],
    activeIdx: 0,
    url,
    kind,
    audioUrl: "",
    encrypted: false,
  };
  render();
  mountVideoElement();
}

function closePlayer() {
  if (activeHls) {
    activeHls.destroy();
    activeHls = null;
  }
  state.player = null;
  render();
}

function mountVideoElement() {
  if (activeHls) {
    activeHls.destroy();
    activeHls = null;
  }
  const vid = document.getElementById("itachi-video");
  if (!vid || !state.player || !state.player.url) return;
  const u = state.player.url;
  const isHls = state.player.kind === "hls" || u.toLowerCase().includes(".m3u8") || u.includes("/dl/hls/");

  if (state.player.protectedCourse) {
    vid.setAttribute("controlsList", "nodownload noplaybackrate");
    vid.setAttribute("disablePictureInPicture", "true");
    vid.oncontextmenu = (e) => e.preventDefault();
  }

  if (isHls && window.Hls && window.Hls.isSupported()) {
    activeHls = new window.Hls({ maxBufferLength: 20, maxMaxBufferLength: 40 });
    activeHls.loadSource(u);
    activeHls.attachMedia(vid);
    activeHls.on(window.Hls.Events.MANIFEST_PARSED, () => vid.play().catch(() => {}));
  } else {
    vid.src = u;
    vid.play().catch(() => {});
  }
}

// ---- Downloader Tab Logic ----
function extractUrlFromText(text) {
  const m = String(text || "").match(/https?:\/\/[^\s<>"')\]}]+/i);
  return m ? m[0].replace(/[.,;:!?]+$/, "") : "";
}

async function checkDownloadUrl(raw) {
  const clean = extractUrlFromText(raw || state.dlUrl);
  if (!clean) return toast("Paste a valid http/https link.");
  state.dlUrl = clean;
  state.dlBusy = true;
  state.dlError = "";
  state.dlResult = null;
  render();
  try {
    const res = await api("POST", "/dl/extract", { url: clean });
    state.dlResult = res;
    state.dlQualityIdx = 0;
  } catch (e) {
    state.dlError = e.message || "Extraction failed.";
  } finally {
    state.dlBusy = false;
    render();
  }
}

function saveCurrentToPlaylist() {
  const r = state.dlResult;
  if (!r || !r.formats || !r.formats.length) return;
  const q = r.formats[state.dlQualityIdx] || r.formats[0];
  const item = {
    id: `${Date.now()}`,
    title: r.title || "Saved Video",
    site: r.site || "Web",
    thumbnail: r.thumbnail || "",
    sourceUrl: state.dlUrl,
    streamUrl: q.direct_url || (q.stream_url ? `${API_BASE}${q.stream_url}` : ""),
    quality: q.label || "Auto",
    kind: q.kind || "mp4",
  };
  state.savedStreams = [item, ...state.savedStreams.filter((x) => x.sourceUrl !== item.sourceUrl)].slice(0, 100);
  localStorage.setItem("itachi_saved_streams", JSON.stringify(state.savedStreams));
  toast("Saved to playlist!");
  render();
}

// ---- Admin Panel Logic ----
async function loadAdminData() {
  if (!state.adminToken) return;
  state.adminBusy = true;
  render();
  try {
    const [stats, keys, cfg] = await Promise.all([
      api("GET", "/admin/stats", null, { admin: true }),
      api("GET", `/admin/keys?q=${encodeURIComponent(state.adminKeyQuery)}`, null, { admin: true }),
      api("GET", "/admin/app-config", null, { admin: true }),
    ]);
    state.adminStats = stats;
    state.adminKeys = keys || [];
    state.adminConfigDraft = structuredClone(cfg);
    state.config = cfg;
  } catch (e) {
    toast(e.message || "Admin load failed.");
    if (e.status === 401 || e.status === 403) {
      state.adminToken = "";
      localStorage.removeItem("itachi_admin_token");
    }
  } finally {
    state.adminBusy = false;
    render();
  }
}

async function saveAdminConfig() {
  if (!state.adminConfigDraft) return;
  state.adminBusy = true;
  render();
  try {
    const saved = await api("PUT", "/admin/app-config", state.adminConfigDraft, { admin: true });
    state.config = saved;
    state.adminConfigDraft = structuredClone(saved);
    toast("Live config published to App & Website!");
  } catch (e) {
    toast(e.message);
  } finally {
    state.adminBusy = false;
    render();
  }
}

// ---- Renderers ----
function renderFolderGrid(items, type) {
  if (!items.length) return `<div class="card sub">Nothing here yet.</div>`;
  return `<div class="grid">${items
    .map((it, idx) => {
      const thumb = it.thumb_v ? `<img src="${API_BASE}/thumb/${type}/${it.id}?v=${esc(it.thumb_v)}" alt="" />` : esc((it.name || "B")[0].toUpperCase());
      const meta =
        type === "batch"
          ? `${(it.subjects || []).length} subjects • ${(it.lectures || []).length} direct lectures`
          : type === "subject"
          ? `${(it.units || []).length} units • ${(it.lectures || []).length} lectures`
          : `${(it.lectures || []).length} lectures`;
      return `
        <div class="folder-card" data-open-type="${type}" data-open-idx="${idx}">
          <div class="folder-thumb">${thumb}</div>
          <div style="min-width:0;flex:1">
            <div style="font-weight:800;font-size:15px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis">${esc(it.name)}</div>
            <div class="sub">${meta}</div>
          </div>
        </div>`;
    })
    .join("")}</div>`;
}

function renderLectureList(lectures) {
  if (!lectures.length) return "";
  return lectures
    .map((l) => {
      const locked = !l.free && !state.premium;
      const dur = fmtDur(l.duration);
      return `
        <div class="lec-card">
          <div class="lec-thumb" data-play-lec="${l.id}">
            <img src="${API_BASE}/media/${l.id}/thumb?v=${esc(l.thumb_v || "")}" onerror="this.style.display='none'" alt="" />
            ${dur ? `<span class="dur-pill">${dur}</span>` : ""}
          </div>
          <div style="min-width:0;flex:1">
            <div style="font-weight:700;font-size:14px">${esc(l.title)}</div>
            <div class="row" style="margin-top:8px">
              ${l.has_video ? `<button class="btn sm" data-play-lec="${l.id}">${locked ? "🔒 Unlock" : "▶ " + esc(cfgText("play_btn", "Play"))}</button>` : ""}
              ${l.has_pdf ? `<button class="btn sm outline" data-open-pdf="${l.id}">${esc(cfgText("open_pdf_btn", "Open PDF"))}</button>` : ""}
              ${!locked && l.has_video && cfgBool("enable_lecture_downloads", true) ? `<button class="btn sm soft" data-dl-lec="${l.id}">⬇ Download</button>` : ""}
              ${l.free ? `<span class="badge teal">FREE</span>` : ""}
            </div>
          </div>
        </div>`;
    })
    .join("");
}

function renderBrowseArea() {
  if (state.loadingCatalog && !state.batches.length) {
    return `<div class="card">Loading batches...</div>`;
  }
  if (state.catalogError && !state.batches.length) {
    return `<div class="card"><div class="sub">${esc(state.catalogError)}</div><button class="btn sm" id="retry-catalog" style="margin-top:10px">Try Again</button></div>`;
  }
  if (state.searchQuery.trim()) {
    const q = state.searchQuery.trim().toLowerCase();
    const hits = [];
    for (const b of state.batches) {
      for (const l of b.lectures || []) if (l.title.toLowerCase().includes(q)) hits.push(l);
      for (const s of b.subjects || []) {
        for (const l of s.lectures || []) if (l.title.toLowerCase().includes(q)) hits.push(l);
        for (const u of s.units || []) {
          for (const l of u.lectures || []) if (l.title.toLowerCase().includes(q)) hits.push(l);
        }
      }
    }
    return `<div class="section-title">Search Results (${hits.length})</div>${hits.length ? renderLectureList(hits) : `<div class="card sub">No matching lectures.</div>`}`;
  }

  if (!state.navPath.length) {
    return renderFolderGrid(state.batches, "batch");
  }

  const crumbs = `<div class="crumbs">
    <span class="crumb" data-crumb="-1">All Batches</span>
    ${state.navPath.map((n, i) => `<span>/</span><span class="crumb" data-crumb="${i}">${esc(n.item.name)}</span>`).join("")}
  </div>`;

  const cur = state.navPath[state.navPath.length - 1];
  let body = "";
  if (cur.type === "batch") {
    if ((cur.item.subjects || []).length) body += `<div class="section-title">Subjects</div>${renderFolderGrid(cur.item.subjects, "subject")}`;
    if ((cur.item.lectures || []).length) body += `<div class="section-title">Lectures</div>${renderLectureList(cur.item.lectures)}`;
  } else if (cur.type === "subject") {
    if ((cur.item.units || []).length) body += `<div class="section-title">Units</div>${renderFolderGrid(cur.item.units, "unit")}`;
    if ((cur.item.lectures || []).length) body += `<div class="section-title">Lectures</div>${renderLectureList(cur.item.lectures)}`;
  } else {
    body += `<div class="section-title">Lectures</div>${renderLectureList(cur.item.lectures || [])}`;
  }
  return crumbs + (body || `<div class="card sub">No content in this folder.</div>`);
}

function renderHome() {
  return `
    <div class="page-head">
      <div>
        <div class="sub">${esc(cfgText("home_greeting", "Welcome back"))}</div>
        <h1>${esc(cfgText("app_name", "Itachi Universe"))}</h1>
      </div>
      <span class="badge ${state.premium ? "teal" : ""}">${esc(state.premium ? cfgText("badge_premium", "PREMIUM") : cfgText("badge_demo", "DEMO"))}</span>
    </div>

    <div style="margin-bottom:14px">
      <input class="input" id="home-search" placeholder="${esc(cfgText("home_search_hint", "Search lectures"))}" value="${esc(state.searchQuery)}" />
    </div>

    ${state.announce && state.announce.text ? `
      <div class="card" style="background:var(--primary-soft);border-color:var(--primary);margin-bottom:14px">
        <div style="font-weight:700;font-size:14px">${esc(state.announce.text)}</div>
        ${state.announce.link ? `<a href="${esc(state.announce.link)}" target="_blank" rel="noopener" style="font-size:12.5px;font-weight:700;display:inline-block;margin-top:6px">Open Link →</a>` : ""}
      </div>` : ""}

    ${!state.premium && cfgBool("enable_demo_mode", true) ? `
      <div class="card" style="margin-bottom:14px">
        <div style="font-weight:800;font-size:15px">${esc(cfgText("home_demo_title", "You are in Demo Mode"))}</div>
        <div class="sub" style="margin:4px 0 10px">${esc(cfgText("home_demo_subtitle", "Only free lectures are unlocked. Activate your premium key to unlock everything."))}</div>
        <button class="btn sm" id="goto-activate">Activate Premium Key</button>
      </div>` : ""}

    <div class="section-title">${esc(cfgText("home_batches_title", "Your batches"))}</div>
    ${renderBrowseArea()}
  `;
}

function renderLibrary() {
  return `
    <div class="page-head"><h1>${esc(cfgText("library_title", "Library"))}</h1></div>
    ${renderBrowseArea()}
  `;
}

function renderDownloader() {
  const allowTxt = cfgBool("enable_txt_import", true);
  const allowSaved = cfgBool("enable_saved_tab", true);
  const allowCopy = cfgBool("enable_copy_stream_url", true);
  const r = state.dlResult;
  const fmts = (r && r.formats) || [];
  const chosen = fmts[state.dlQualityIdx] || fmts[0];

  return `
    <div class="page-head">
      <div>
        <h1>${esc(cfgText("downloader_title", "Downloader"))}</h1>
        <div class="sub">${esc(cfgText("downloader_subtitle", "YouTube, TikTok, RedNote, Douyin, Kuaishou, TeraBox, Telegram & 1000+ sites"))}</div>
      </div>
      ${NATIVE ? `<button class="btn sm soft" id="dl-head-offline">📱 Downloads</button>` : ""}
    </div>

    <div class="seg-bar">
      <button class="seg-btn ${state.dlSubTab === "download" ? "active" : ""}" data-dl-tab="download">Download</button>
      ${allowSaved ? `<button class="seg-btn ${state.dlSubTab === "saved" ? "active" : ""}" data-dl-tab="saved">Saved (${state.savedStreams.length})</button>` : ""}
    </div>

    ${state.dlSubTab === "download" ? `
      <div class="card col">
        <input class="input" id="dl-url-input" placeholder="${esc(cfgText("downloader_hint", "Paste any video link or share text..."))}" value="${esc(state.dlUrl)}" />
        <div class="row">
          <button class="btn" id="dl-check-btn" ${state.dlBusy ? "disabled" : ""}>${state.dlBusy ? "Checking Link..." : esc(cfgText("downloader_check_btn", "Check Link"))}</button>
          ${allowTxt ? `<label class="btn outline" style="cursor:pointer">Load .txt<input type="file" id="dl-txt-file" accept=".txt,text/plain" style="display:none" /></label>` : ""}
          ${state.dlUrl ? `<button class="btn soft" id="dl-clear-btn">Clear</button>` : ""}
        </div>
        ${state.dlError ? `<div style="color:var(--danger);font-size:13px;font-weight:600">${esc(state.dlError)}</div>` : ""}
      </div>

      ${state.dlTxtUrls.length ? `
        <div class="card col" style="margin-top:12px">
          <div class="row" style="justify-content:space-between">
            <strong>Batch .txt Links (${state.dlTxtSelected.size}/${state.dlTxtUrls.length})</strong>
            <button class="btn sm soft" id="txt-clear">Close</button>
          </div>
          ${state.dlTxtUrls.map((u, idx) => `
            <div class="row" style="justify-content:space-between;padding:4px 0;border-bottom:1px solid var(--border)">
              <span style="font-size:12px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;flex:1">${esc(u)}</span>
              <button class="btn sm outline" data-txt-check="${idx}">Check</button>
            </div>`).join("")}
        </div>` : ""}

      ${r && chosen ? `
        <div class="card col" style="margin-top:12px">
          <div class="row" style="align-items:flex-start">
            ${r.thumbnail ? `<img src="${esc(r.thumbnail)}" style="width:120px;height:74px;object-fit:cover;border-radius:12px" alt="" />` : ""}
            <div style="flex:1;min-width:180px">
              <div style="font-weight:800;font-size:15px">${esc(r.title || "Video")}</div>
              <div class="sub">${esc(r.site || "Media")} ${r.duration ? "• " + fmtDur(r.duration) : ""}</div>
            </div>
          </div>
          <div class="row">
            ${fmts.map((f, i) => `<button class="btn sm ${i === state.dlQualityIdx ? "" : "soft"}" data-dl-qual="${i}">${esc(f.label || f.ext || "Auto")}${f.size ? " (" + esc(f.size) + ")" : ""}</button>`).join("")}
          </div>
          <div class="row">
            <button class="btn" id="dl-play-btn">▶ Play</button>
            ${NATIVE ? `<button class="btn outline" id="dl-native-btn">⬇ Download (Background)</button>` : `<a class="btn outline" href="${esc(chosen.download_url ? API_BASE + chosen.download_url : chosen.direct_url)}" target="_blank" rel="noopener" download>⬇ Download</a>`}
            ${NATIVE ? `<button class="btn soft" id="open-native-downloads">📱 Offline Files</button>` : ""}
            ${allowCopy ? `<button class="btn soft" id="dl-copy-btn">Copy Stream URL</button>` : ""}
            ${allowSaved ? `<button class="btn soft" id="dl-save-btn">+ Save Stream URL</button>` : ""}
          </div>
        </div>` : ""}
    ` : `
      <div class="card col" style="margin-bottom:12px">
        <div style="font-weight:700;font-size:14px">+ Save Custom Stream URL</div>
        <input class="input" id="custom-save-title" placeholder="Title (optional, e.g. Lecture / Video)" />
        <input class="input" id="custom-save-url" placeholder="Paste direct stream or page URL..." />
        <button class="btn sm" id="custom-save-btn">Save to Playlist</button>
      </div>
      ${state.savedStreams.length ? state.savedStreams.map((it, idx) => `
        <div class="card col" style="margin-bottom:10px">
          <div style="font-weight:700;font-size:14px">${esc(it.title)}</div>
          <div class="sub">${esc(it.site || "Stream")} • ${esc(it.quality || "HD")}</div>
          <div class="row">
            <button class="btn sm" data-saved-play="${idx}">▶ Play</button>
            <button class="btn sm outline" data-saved-dl="${idx}">⬇ Download</button>
            <button class="btn sm soft" data-saved-copy="${idx}">Copy URL</button>
            <button class="btn sm outline" data-saved-refresh="${idx}">Refresh</button>
            <button class="btn sm danger" data-saved-del="${idx}">Remove</button>
          </div>
        </div>`).join("") : `<div class="card sub">No saved stream URLs yet. Check any link and click "+ Save Stream URL" or add one above.</div>`}
    `}
  `;
}

function renderSettings() {
  const theme = localStorage.getItem("itachi_theme") || "dark";
  const accent = localStorage.getItem("itachi_accent") || "crimson";
  return `
    <div class="page-head"><h1>${esc(cfgText("settings_title", "Settings"))}</h1></div>

    <div class="section-title">Account & Single-Device Lock</div>
    <div class="card col">
      <div class="row" style="justify-content:space-between">
        <div>
          <div style="font-weight:700">${NATIVE ? "Android Device ID" : "Device ID"}</div>
          <div class="sub">${esc(state.deviceId)} (bound to 1 active session)</div>
        </div>
        <button class="btn sm soft" id="copy-did">Copy ID</button>
      </div>
      <div class="sep"></div>
      ${state.premium ? `
        <div class="row" style="justify-content:space-between">
          <span class="badge teal">PREMIUM ACTIVE</span>
          <button class="btn sm danger" id="btn-logout">Log Out</button>
        </div>` : `
        <div class="row">
          <input class="input" id="key-input" placeholder="XXXX-XXXX-XXXX-XXXX" style="flex:1;min-width:180px" />
          <button class="btn" id="btn-activate">Activate Key</button>
        </div>
        <div class="row">
          <input class="input" id="pw-input" type="password" placeholder="Or login with password" style="flex:1;min-width:180px" />
          <button class="btn outline" id="btn-pw-login">Login</button>
        </div>
        <a href="${esc(cfgStr("admin_telegram_url", "https://t.me/Use_r_tg"))}" target="_blank" rel="noopener" class="sub" style="font-weight:700">Need a Premium Key? Message Admin on Telegram →</a>`}
    </div>

    <div class="section-title">Appearance</div>
    <div class="card col">
      <div class="toggle-row">
        <div><strong>Dark Mode</strong><div class="sub">Switch between dark and light surface</div></div>
        <label class="switch"><input type="checkbox" id="theme-toggle" ${theme === "dark" ? "checked" : ""} /><span class="slider"></span></label>
      </div>
      <div class="row">
        ${["crimson", "indigo", "emerald", "amber"].map((a) => `<button class="btn sm ${accent === a ? "" : "soft"}" data-accent="${a}">${a[0].toUpperCase() + a.slice(1)}</button>`).join("")}
      </div>
    </div>

    <div class="section-title">Owner Access</div>
    <div class="card row">
      ${state.adminToken ? `
        <button class="btn" id="open-admin-tab">Open Admin Panel</button>
        <button class="btn danger" id="admin-logout">Admin Logout</button>` : `
        <input class="input" id="admin-pw-input" type="password" placeholder="Admin secret code" style="flex:1" />
        <button class="btn outline" id="btn-admin-login">Admin Login</button>`}
    </div>
  `;
}

function renderAbout() {
  const a = state.about || { name: "Itachi Universe", tagline: "", sections: [] };
  return `
    <div class="page-head"><h1>About</h1></div>
    <div class="card col">
      <div style="font-size:20px;font-weight:900">${esc(a.name || "Itachi Universe")}</div>
      ${a.tagline ? `<div class="sub">${esc(a.tagline)}</div>` : ""}
      ${(a.sections || []).map((sec) => `
        <div class="sep"></div>
        <div style="font-weight:800;font-size:15px">${esc(sec.title)}</div>
        <div class="sub" style="white-space:pre-line">${esc(sec.body)}</div>
        ${(sec.links || []).length ? `<div class="row">${sec.links.map((lk) => `<a class="btn sm soft" href="${esc(lk.url)}" target="_blank" rel="noopener">${esc(lk.label)}</a>`).join("")}</div>` : ""}
      `).join("")}
    </div>
  `;
}

function renderAdmin() {
  if (!state.adminToken) return `<div class="card">Please log in from Settings → Owner Access.</div>`;
  const d = state.adminConfigDraft || state.config || {};
  const t = d.texts || {};
  const toggleSpec = [
    ["block_screenshots_global", "Block Screenshots Globally (App)"],
    ["block_player_screenshots", "Block Player & PDF Screenshots (App)"],
    ["show_player_watermark", "Show Floating Watermark (App & Web)"],
    ["enable_player2", "Enable Player 2 (HD Stream)"],
    ["force_player_mode", "Force Default Player Globally"],
    ["enable_downloader", "Enable Downloader Tab (App & Web)"],
    ["enable_lecture_downloads", "Enable Lecture Offline Downloads (App)"],
    ["enable_gallery_export", "Enable Save to Gallery"],
    ["enable_txt_import", "Enable .txt Batch Import"],
    ["enable_saved_tab", "Enable Saved Playlist Tab"],
    ["enable_copy_stream_url", "Enable Copy Stream URL (Downloader)"],
    ["enable_demo_mode", "Show Demo Mode Card"],
    ["cf_encrypt_lectures", "Cloudflare Encrypt Lectures (AES-256)"],
    ["cf_encrypt_downloader", "Cloudflare Encrypt Downloader"],
    ["web_shell_enabled", "Enable Hybrid Live Web Shell"],
    ["maintenance_mode", "Maintenance Mode (Locks Non-Admin Users)"],
  ];

  return `
    <div class="page-head">
      <div>
        <h1>Admin Control Center</h1>
        <div class="sub">Changes publish live to both Android App & Website</div>
      </div>
      <button class="btn sm soft" id="admin-reload">Reload</button>
    </div>

    ${NATIVE ? `
      <div class="card col" style="margin-bottom:14px">
        <div style="font-weight:800;font-size:14px">Original Admin Panel Tools</div>
        <div class="row">
          <button class="btn sm" data-adm-native="content">📚 Batches & Lectures</button>
          <button class="btn sm soft" data-adm-native="panel">🔑 Keys & Devices</button>
          <button class="btn sm soft" data-adm-native="control">🎛 App Control</button>
          <button class="btn sm soft" data-adm-native="cookies">🍪 Cookies</button>
          <button class="btn sm soft" data-adm-native="about">📢 About & Notices</button>
          <button class="btn sm soft" data-adm-native="study">📖 Study Hub</button>
          <button class="btn sm soft" data-adm-native="console">🖥 Console</button>
        </div>
      </div>` : ""}

    <div class="seg-bar">
      <button class="seg-btn ${state.adminSubTab === "control" ? "active" : ""}" data-adm-tab="control">Live App Control</button>
      <button class="seg-btn ${state.adminSubTab === "keys" ? "active" : ""}" data-adm-tab="keys">Premium Keys (${state.adminKeys.length})</button>
    </div>

    ${state.adminSubTab === "control" ? `
      <div class="card col">
        ${toggleSpec.map(([k, lbl]) => `
          <div class="toggle-row">
            <span style="font-size:13.5px;font-weight:600">${lbl}</span>
            <label class="switch"><input type="checkbox" data-cfg-bool="${k}" ${d[k] ? "checked" : ""} /><span class="slider"></span></label>
          </div>`).join("")}
        <div class="sep"></div>
        <label class="sub">Custom Watermark Text (blank = Device ID)</label>
        <input class="input" data-cfg-str="watermark_text" value="${esc(d.watermark_text || "")}" />
        <label class="sub">App Header Name</label>
        <input class="input" data-cfg-text="app_name" value="${esc(t.app_name || "Itachi Universe")}" />
        <label class="sub">Maintenance Message</label>
        <input class="input" data-cfg-str="maintenance_message" value="${esc(d.maintenance_message || "")}" />
        <label class="sub">Hybrid Web Shell URL (e.g. https://itachiuniverse.vercel.app/)</label>
        <input class="input" data-cfg-str="web_shell_url" placeholder="https://itachiuniverse.vercel.app/" value="${esc(d.web_shell_url || "")}" />
        <label class="sub">Admin Telegram URL</label>
        <input class="input" data-cfg-str="admin_telegram_url" value="${esc(d.admin_telegram_url || "")}" />
        <button class="btn" id="admin-save-cfg" ${state.adminBusy ? "disabled" : ""}>Save & Publish Live</button>
      </div>
    ` : `
      <div class="card col">
        <div class="row">
          <input class="input" id="new-key-days" type="number" value="30" placeholder="Days" style="width:90px" />
          <input class="input" id="new-key-note" placeholder="Student note" style="flex:1" />
          <button class="btn" id="btn-create-key">+ Create Key</button>
        </div>
        <div class="sep"></div>
        ${state.adminKeys.slice(0, 40).map((k) => `
          <div class="row" style="justify-content:space-between;padding:8px 0;border-bottom:1px solid var(--border)">
            <div>
              <div style="font-weight:800;font-size:13.5px">${esc(k.key)} ${k.revoked ? '<span class="badge">REVOKED</span>' : ""}</div>
              <div class="sub">Device: ${esc(k.device_id || "Unclaimed")} • Exp: ${esc((k.expires_at || "").slice(0, 10))} ${k.note ? "• " + esc(k.note) : ""}</div>
            </div>
            <div class="row">
              <button class="btn sm soft" data-key-reset="${esc(k.key)}">Reset Device</button>
              <button class="btn sm danger" data-key-toggle="${esc(k.key)}" data-key-rev="${k.revoked ? "1" : "0"}">${k.revoked ? "Restore" : "Revoke"}</button>
            </div>
          </div>`).join("")}
      </div>
    `}
  `;
}

function renderPdfModal() {
  const pm = state.pdfModal;
  if (!pm) return "";
  const viewerUrl = `https://docs.google.com/gview?embedded=true&url=${encodeURIComponent(pm.url)}`;
  return `
    <div class="modal-backdrop" id="pdf-backdrop">
      <div class="pdf-modal">
        <div class="row" style="justify-content:space-between;padding:12px 16px;border-bottom:1px solid var(--border)">
          <div style="min-width:0;flex:1">
            <div style="font-weight:800;font-size:15px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis">${esc(pm.title || "PDF Notes")}</div>
            <div class="sub">Online PDF Viewer</div>
          </div>
          <div class="row">
            <a class="btn sm soft" href="${esc(pm.url)}" target="_blank" rel="noopener">⬇ Download</a>
            <button class="btn sm soft" id="close-pdf">✕ Close</button>
          </div>
        </div>
        <iframe class="pdf-frame" src="${esc(viewerUrl)}" allow="fullscreen"></iframe>
      </div>
    </div>
  `;
}

function renderPlayerModal() {
  const p = state.player;
  if (!p) return "";
  const wmText = cfgStr("watermark_text", "") || state.deviceId;
  return `
    <div class="modal-backdrop" id="player-backdrop">
      <div class="player-modal">
        <div class="row" style="justify-content:space-between;padding:12px 16px;border-bottom:1px solid var(--border)">
          <div style="min-width:0;flex:1">
            <div style="font-weight:800;font-size:15px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis">${esc(p.title)}</div>
            <div class="sub">${p.protectedCourse ? (p.encrypted ? "🔒 Encrypted Cloudflare Stream • Download Blocked" : "🔒 Protected Course Stream") : "Downloader Preview Player"}</div>
          </div>
          <button class="btn sm soft" id="close-player">✕ Close</button>
        </div>
        <div class="player-stage" oncontextmenu="return false">
          ${p.loading ? `<div style="height:100%;display:flex;align-items:center;justify-content:center;color:#fff">Decrypting secure stream...</div>`
          : p.error ? `<div style="height:100%;display:flex;align-items:center;justify-content:center;color:#f87171;padding:20px;text-align:center">${esc(p.error)}</div>`
          : `<video id="itachi-video" controls playsinline ${p.protectedCourse ? 'controlsList="nodownload noplaybackrate" disablePictureInPicture' : ""}></video>
             ${p.protectedCourse && cfgBool("show_player_watermark", true) ? `<div class="watermark">${esc(wmText)}</div>` : ""}`}
        </div>
        ${p.streams && p.streams.length > 1 ? `
          <div class="row" style="padding:10px 16px;background:var(--surface-2)">
            <span class="sub" style="font-weight:700">Quality:</span>
            ${p.streams.map((st, idx) => `<button class="btn sm ${idx === p.activeIdx ? "" : "soft"}" data-switch-qual="${idx}">${esc(st.label)}</button>`).join("")}
          </div>` : ""}
      </div>
    </div>
  `;
}

function render() {
  const root = document.getElementById("app");
  if (!root) return;

  // Maintenance lock for non-admins
  if (!state.adminToken && cfgBool("maintenance_mode", false)) {
    root.innerHTML = `
      <div style="min-height:100vh;display:flex;align-items:center;justify-content:center;padding:24px;text-align:center">
        <div class="card col" style="max-width:420px">
          <h2 style="margin:0">${esc(cfgStr("maintenance_title", "App Under Maintenance"))}</h2>
          <p class="sub">${esc(cfgStr("maintenance_message", "We are upgrading servers. Please check back shortly."))}</p>
          <button class="btn" id="maint-retry">Check Again</button>
        </div>
      </div>`;
    document.getElementById("maint-retry")?.addEventListener("click", loadConfig);
    return;
  }

  const showDl = cfgBool("enable_downloader", true);
  if (!showDl && state.tab === "downloader") state.tab = "home";

  const navItems = [
    ["home", "🏠", cfgText("tab_home", "Home")],
    ["library", "📚", cfgText("tab_library", "Library")],
    ...(showDl ? [["downloader", "⬇", cfgText("tab_downloader", "Downloader")]] : []),
    ["settings", "⚙", cfgText("tab_settings", "Settings")],
    ["about", "ℹ", cfgText("tab_about", "About")],
    ...(state.adminToken ? [["admin", "🛡", cfgText("tab_admin", "Admin")]] : []),
  ];

  let mainHtml = "";
  if (state.tab === "home") mainHtml = renderHome();
  else if (state.tab === "library") mainHtml = renderLibrary();
  else if (state.tab === "downloader") mainHtml = renderDownloader();
  else if (state.tab === "settings") mainHtml = renderSettings();
  else if (state.tab === "about") mainHtml = renderAbout();
  else mainHtml = renderAdmin();

  root.innerHTML = `
    <div class="shell">
      <aside class="sidebar">
        <div class="brand-box">
          <span class="brand-title">${esc(cfgText("app_name", "Itachi Universe"))}</span>
          <span class="badge ${state.premium ? "teal" : ""}">${state.premium ? "PRO" : "DEMO"}</span>
        </div>
        ${navItems.map(([id, ic, lbl]) => `<button class="nav-btn ${state.tab === id ? "active" : ""}" data-tab="${id}"><span>${ic}</span><span>${esc(lbl)}</span></button>`).join("")}
      </aside>
      <main class="main-area">${mainHtml}</main>
    </div>
    <nav class="mobile-nav">
      ${navItems.map(([id, ic, lbl]) => `<button class="mnav-btn ${state.tab === id ? "active" : ""}" data-tab="${id}"><span>${ic}</span><span>${esc(lbl)}</span></button>`).join("")}
    </nav>
    ${renderPlayerModal()}${renderPdfModal()}
  `;

  bindEvents();
}

function bindEvents() {
  document.querySelectorAll("[data-tab]").forEach((el) => {
    el.addEventListener("click", () => {
      state.tab = el.dataset.tab;
      if (state.tab === "admin" && !state.adminConfigDraft) loadAdminData();
      render();
    });
  });

  document.getElementById("retry-catalog")?.addEventListener("click", loadCatalog);
  document.getElementById("goto-activate")?.addEventListener("click", () => { state.tab = "settings"; render(); });
  document.getElementById("home-search")?.addEventListener("input", (e) => {
    state.searchQuery = e.target.value;
    render();
    const inp = document.getElementById("home-search");
    if (inp) { inp.focus(); inp.setSelectionRange(inp.value.length, inp.value.length); }
  });

  document.querySelectorAll("[data-open-type]").forEach((el) => {
    el.addEventListener("click", () => {
      const type = el.dataset.openType;
      const idx = Number(el.dataset.openIdx);
      if (type === "batch") state.navPath = [{ type: "batch", item: state.batches[idx] }];
      else if (type === "subject") state.navPath.push({ type: "subject", item: state.navPath[state.navPath.length - 1].item.subjects[idx] });
      else if (type === "unit") state.navPath.push({ type: "unit", item: state.navPath[state.navPath.length - 1].item.units[idx] });
      render();
    });
  });

  document.querySelectorAll("[data-crumb]").forEach((el) => {
    el.addEventListener("click", () => {
      const i = Number(el.dataset.crumb);
      state.navPath = i < 0 ? [] : state.navPath.slice(0, i + 1);
      render();
    });
  });

  document.querySelectorAll("[data-play-lec]").forEach((el) => {
    el.addEventListener("click", () => {
      const id = Number(el.dataset.playLec);
      const lec = findLectureById(id);
      if (lec) openCourseLecture(lec);
    });
  });

  document.querySelectorAll("[data-open-pdf]").forEach((el) => {
    el.addEventListener("click", async () => {
      const id = Number(el.dataset.openPdf);
      const lec = findLectureById(id);
      try {
        const res = await api("GET", `/play/${id}/pdf`);
        const url = res.kind === "link" ? res.url : `${API_BASE}/media/${id}/pdf`;
        state.pdfModal = { title: lec ? `${lec.title} (PDF)` : "PDF Notes", url };
        render();
      } catch (e) { toast(e.message); }
    });
  });
  document.getElementById("close-pdf")?.addEventListener("click", () => { state.pdfModal = null; render(); });
  document.getElementById("pdf-backdrop")?.addEventListener("click", (e) => { if (e.target.id === "pdf-backdrop") { state.pdfModal = null; render(); } });

  // Lecture Download button
  document.querySelectorAll("[data-dl-lec]").forEach((el) => {
    el.addEventListener("click", async () => {
      const id = Number(el.dataset.dlLec);
      const lec = findLectureById(id);
      toast("Fetching lecture download link...");
      try {
        const data = await api("GET", `/web/play/${id}`);
        let u = data.url || "";
        if (u.startsWith("/")) u = `${API_BASE}${u}`;
        if (!u) { toast("No downloadable stream found"); return; }
        if (NATIVE && typeof NATIVE.downloadMedia === "function") {
          NATIVE.downloadMedia(lec?.title || "Lecture", "Itachi Lecture", "HD", "mp4", u, u, u, 0, "video");
        } else {
          window.open(u, "_blank", "noopener");
        }
      } catch (e) { toast(e.message || "Download failed"); }
    });
  });

  // Downloader Header Offline Downloads + Custom Save Stream URL + Saved Download/Copy
  document.getElementById("dl-head-offline")?.addEventListener("click", () => {
    if (NATIVE && typeof NATIVE.openDownloads === "function") NATIVE.openDownloads();
  });
  document.getElementById("custom-save-btn")?.addEventListener("click", () => {
    const t = (document.getElementById("custom-save-title")?.value || "").trim() || "Saved Stream";
    const u = (document.getElementById("custom-save-url")?.value || "").trim();
    if (!u || !u.startsWith("http")) { toast("Paste a valid http/https URL"); return; }
    state.savedStreams.unshift({
      title: t,
      site: "Custom",
      quality: "Direct",
      pageUrl: u,
      directUrl: u,
      downloadUrl: u,
      kind: u.includes(".m3u8") ? "hls" : "mp4",
      savedAt: Date.now(),
    });
    localStorage.setItem("itachi_saved_streams", JSON.stringify(state.savedStreams));
    toast("Stream URL saved!");
    render();
  });
  document.querySelectorAll("[data-saved-dl]").forEach((el) => {
    el.addEventListener("click", () => {
      const it = state.savedStreams[Number(el.dataset.savedDl)];
      if (!it) return;
      const u = it.downloadUrl || it.directUrl || it.pageUrl || "";
      if (!u) { toast("No download URL"); return; }
      if (NATIVE && typeof NATIVE.downloadMedia === "function") {
        NATIVE.downloadMedia(it.title || "Video", it.site || "Saved", it.quality || "HD", "mp4", it.directUrl || u, it.directUrl || u, u, 0, "video");
      } else {
        window.open(u, "_blank", "noopener");
      }
    });
  });
  document.querySelectorAll("[data-saved-copy]").forEach((el) => {
    el.addEventListener("click", async () => {
      const it = state.savedStreams[Number(el.dataset.savedCopy)];
      const u = it?.directUrl || it?.pageUrl || "";
      if (!u) return;
      try { await navigator.clipboard.writeText(u); toast("Stream URL copied!"); } catch { toast("Copy failed"); }
    });
  });

  // Original Native Admin Tools launchers
  document.querySelectorAll("[data-adm-native]").forEach((el) => {
    el.addEventListener("click", () => {
      syncNativeTokens();
      if (NATIVE && typeof NATIVE.openAdminScreen === "function") {
        NATIVE.openAdminScreen(el.dataset.admNative);
      }
    });
  });

  // Downloader events
  document.querySelectorAll("[data-dl-tab]").forEach((el) => el.addEventListener("click", () => { state.dlSubTab = el.dataset.dlTab; render(); }));
  document.getElementById("dl-url-input")?.addEventListener("input", (e) => { state.dlUrl = e.target.value; });
  document.getElementById("dl-check-btn")?.addEventListener("click", () => checkDownloadUrl(state.dlUrl));
  document.getElementById("dl-clear-btn")?.addEventListener("click", () => { state.dlUrl = ""; state.dlResult = null; state.dlError = ""; render(); });
  document.getElementById("dl-txt-file")?.addEventListener("change", async (e) => {
    const f = e.target.files?.[0];
    if (!f) return;
    const text = await f.text();
    const urls = [...new Set((text.match(/https?:\/\/[^\s<>"')\]}]+/gi) || []))];
    state.dlTxtUrls = urls;
    state.dlTxtSelected = new Set(urls);
    toast(`Loaded ${urls.length} URLs from .txt`);
    render();
  });
  document.getElementById("txt-clear")?.addEventListener("click", () => { state.dlTxtUrls = []; render(); });
  document.querySelectorAll("[data-txt-check]").forEach((el) => el.addEventListener("click", () => checkDownloadUrl(state.dlTxtUrls[Number(el.dataset.txtCheck)])));
  document.querySelectorAll("[data-dl-qual]").forEach((el) => el.addEventListener("click", () => { state.dlQualityIdx = Number(el.dataset.dlQual); render(); }));
  document.getElementById("dl-play-btn")?.addEventListener("click", () => {
    const f = state.dlResult?.formats?.[state.dlQualityIdx];
    if (!f) return;
    const orig = f.direct_url || (f.stream_url?.startsWith("http") ? f.stream_url : `${API_BASE}${f.stream_url || ""}`);
    const fb = f.stream_url ? (f.stream_url.startsWith("http") ? f.stream_url : `${API_BASE}${f.stream_url}`) : "";
    openDownloaderPlayer(state.dlResult.title || "Video", orig, f.kind || "mp4", state.dlResult.audio_url || "", fb);
  });
  document.getElementById("dl-native-btn")?.addEventListener("click", () => {
    const r = state.dlResult;
    const f = r?.formats?.[state.dlQualityIdx];
    if (!r || !f || !NATIVE) return;
    const toAbs = (u) => !u ? "" : (u.startsWith("http") ? u : `${API_BASE}${u}`);
    NATIVE.downloadMedia(
      r.title || "Video",
      r.site || "Web",
      f.label || "HD",
      f.ext || "mp4",
      toAbs(f.direct_url || ""),
      toAbs(f.stream_url || ""),
      toAbs(f.download_url || ""),
      Number(f.expires_at || 0),
      r.media_type || "video",
    );
  });
  document.getElementById("open-native-downloads")?.addEventListener("click", () => {
    if (NATIVE) NATIVE.openDownloads();
  });
  document.getElementById("dl-copy-btn")?.addEventListener("click", () => {
    const f = state.dlResult?.formats?.[state.dlQualityIdx];
    if (!f) return;
    navigator.clipboard.writeText(f.direct_url || `${API_BASE}${f.stream_url}`);
    toast("Original Stream URL copied!");
  });
  document.getElementById("dl-save-btn")?.addEventListener("click", saveCurrentToPlaylist);
  document.querySelectorAll("[data-saved-play]").forEach((el) => el.addEventListener("click", () => {
    const it = state.savedStreams[Number(el.dataset.savedPlay)];
    if (it) openDownloaderPlayer(it.title, it.streamUrl, it.kind);
  }));
  document.querySelectorAll("[data-saved-refresh]").forEach((el) => el.addEventListener("click", () => {
    const it = state.savedStreams[Number(el.dataset.savedRefresh)];
    if (it) { state.dlSubTab = "download"; checkDownloadUrl(it.sourceUrl); }
  }));
  document.querySelectorAll("[data-saved-del]").forEach((el) => el.addEventListener("click", () => {
    state.savedStreams.splice(Number(el.dataset.savedDel), 1);
    localStorage.setItem("itachi_saved_streams", JSON.stringify(state.savedStreams));
    render();
  }));

  // Settings events
  document.getElementById("copy-did")?.addEventListener("click", () => { navigator.clipboard.writeText(state.deviceId); toast("Browser Device ID copied!"); });
  document.getElementById("btn-activate")?.addEventListener("click", () => activateKey(document.getElementById("key-input")?.value || ""));
  document.getElementById("btn-pw-login")?.addEventListener("click", () => loginPassword(document.getElementById("pw-input")?.value || ""));
  document.getElementById("btn-logout")?.addEventListener("click", () => {
    state.token = ""; state.premium = false; localStorage.removeItem("itachi_token"); toast("Logged out."); loadCatalog();
  });
  document.getElementById("theme-toggle")?.addEventListener("change", (e) => {
    localStorage.setItem("itachi_theme", e.target.checked ? "dark" : "light"); applyTheme(); render();
  });
  document.querySelectorAll("[data-accent]").forEach((el) => el.addEventListener("click", () => {
    localStorage.setItem("itachi_accent", el.dataset.accent); applyTheme(); render();
  }));
  document.getElementById("btn-admin-login")?.addEventListener("click", () => adminLogin(document.getElementById("admin-pw-input")?.value || ""));
  document.getElementById("open-admin-tab")?.addEventListener("click", () => { state.tab = "admin"; loadAdminData(); render(); });
  document.getElementById("admin-logout")?.addEventListener("click", () => {
    state.adminToken = ""; localStorage.removeItem("itachi_admin_token"); state.tab = "home"; render();
  });

  // Admin events
  document.getElementById("admin-reload")?.addEventListener("click", loadAdminData);
  document.querySelectorAll("[data-adm-tab]").forEach((el) => el.addEventListener("click", () => { state.adminSubTab = el.dataset.admTab; render(); }));
  document.querySelectorAll("[data-cfg-bool]").forEach((el) => el.addEventListener("change", () => {
    if (!state.adminConfigDraft) state.adminConfigDraft = structuredClone(state.config);
    state.adminConfigDraft[el.dataset.cfgBool] = el.checked;
  }));
  document.querySelectorAll("[data-cfg-str]").forEach((el) => el.addEventListener("input", () => {
    if (!state.adminConfigDraft) state.adminConfigDraft = structuredClone(state.config);
    state.adminConfigDraft[el.dataset.cfgStr] = el.value;
  }));
  document.querySelectorAll("[data-cfg-text]").forEach((el) => el.addEventListener("input", () => {
    if (!state.adminConfigDraft) state.adminConfigDraft = structuredClone(state.config);
    if (!state.adminConfigDraft.texts) state.adminConfigDraft.texts = {};
    state.adminConfigDraft.texts[el.dataset.cfgText] = el.value;
  }));
  document.getElementById("admin-save-cfg")?.addEventListener("click", saveAdminConfig);
  document.getElementById("btn-create-key")?.addEventListener("click", async () => {
    const days = Number(document.getElementById("new-key-days")?.value || 30);
    const note = document.getElementById("new-key-note")?.value || "";
    try {
      const k = await api("POST", "/admin/keys", { device_id: "", days, note }, { admin: true });
      navigator.clipboard?.writeText(k.key);
      toast(`Created & copied key: ${k.key}`);
      loadAdminData();
    } catch (e) { toast(e.message); }
  });
  document.querySelectorAll("[data-key-reset]").forEach((el) => el.addEventListener("click", async () => {
    try {
      await api("POST", `/admin/keys/${el.dataset.keyReset}/device`, { device_id: "" }, { admin: true });
      toast("Device unbound!"); loadAdminData();
    } catch (e) { toast(e.message); }
  }));
  document.querySelectorAll("[data-key-toggle]").forEach((el) => el.addEventListener("click", async () => {
    const act = el.dataset.keyRev === "1" ? "restore" : "revoke";
    try {
      await api("POST", `/admin/keys/${el.dataset.keyToggle}/${act}`, null, { admin: true });
      toast(`Key ${act}d!`); loadAdminData();
    } catch (e) { toast(e.message); }
  }));

  // Player modal events
  document.getElementById("close-player")?.addEventListener("click", closePlayer);
  document.querySelectorAll("[data-switch-qual]").forEach((el) => el.addEventListener("click", () => {
    const idx = Number(el.dataset.switchQual);
    const st = state.player?.streams?.[idx];
    if (!st) return;
    state.player.activeIdx = idx;
    state.player.url = st.url;
    state.player.kind = st.kind || "mp4";
    render();
    mountVideoElement();
  }));
}

function findLectureById(id) {
  for (const b of state.batches) {
    for (const l of b.lectures || []) if (l.id === id) return l;
    for (const s of b.subjects || []) {
      for (const l of s.lectures || []) if (l.id === id) return l;
      for (const u of s.units || []) {
        for (const l of u.lectures || []) if (l.id === id) return l;
      }
    }
  }
  return null;
}

// ---- Boot ----
applyTheme();
render();
loadConfig();
loadCatalog();
loadMeta();
