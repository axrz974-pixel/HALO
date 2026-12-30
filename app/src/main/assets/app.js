const $ = s => document.querySelector(s), A = window.Android;
const PLAY = '<svg viewBox="0 0 24 24"><path d="M8 4v16l13-8z"/></svg>', PAUSE = '<svg viewBox="0 0 24 24"><path d="M6 4h4v16H6zM14 4h4v16h-4z"/></svg>';
const HEART = '<svg viewBox="0 0 24 24"><path d="M12 21s-8-5.2-8-11a4.5 4.5 0 018-2.8A4.5 4.5 0 0120 10c0 5.8-8 11-8 11z"/></svg>';
let T = JSON.parse(A.library());
let pref = null; try { pref = localStorage.getItem("halo-layout") } catch (e) {}
const watch = pref ? pref === "watch" : !!A.isWatch(); let moved = 0, downT = 0;
const setLayout = v => { try { localStorage.setItem("halo-layout", v); sessionStorage.setItem("halo-hint", v) } catch (e) {} location.reload() };
if (watch) {
  document.documentElement.dataset.watch = "1";
  // The watch layout is drawn 240 wide; scale it to whatever the real screen reports.
  const fit = () => { const k = innerWidth / 240, b = document.body.style; if (Math.abs(k - 1) < .05) { b.cssText = ""; return } b.width = "240px"; b.height = (innerHeight / k) + "px"; b.transform = "scale(" + k + ")"; b.transformOrigin = "0 0" };
  fit(); addEventListener("resize", fit);
}
let cur = T[0], playing = false, el = 0, mood = "All", q = "", shuf = false, likes = new Set(), scrub = false, ang = 0, la = 0, lastT = 0, tm;
try { likes = new Set(JSON.parse(localStorage.getItem("halo-likes") || "[]")) } catch (e) {}
const save = () => { try { localStorage.setItem("halo-likes", JSON.stringify([...likes])) } catch (e) {} };
const arm = $("#arm"), dk = $("#rec"), rp = $("#rp");
function setP(p) {
  playing = p; $("#app").classList.toggle("playing", p); $("#pp").innerHTML = p ? PAUSE : PLAY; $("#pp").setAttribute("aria-label", p ? "Pause" : "Play");
  arm.style.transition = "transform 1.1s cubic-bezier(.35,.7,.2,1)"; clearTimeout(tm); tm = setTimeout(() => arm.style.transition = "none", 1150);
}
function toggle() { if (playing) { A.pause(); setP(false) } else { A.play(); setP(true) } }
const fmt = s => Math.floor(s / 60) + ":" + String(Math.floor(s % 60)).padStart(2, "0");
const esc = s => String(s).replace(/[&<>"]/g, c => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" }[c]));
const key = t => t.uri || t.id;
const act = t => mood === "Files" && t.uri
  ? '<button class="hb" data-x="' + t.id + '" aria-label="Remove ' + esc(t.name) + '"><svg viewBox="0 0 24 24"><path d="M6 6l12 12M18 6L6 18"/></svg></button>'
  : '<button class="hb' + (likes.has(key(t)) ? " on" : "") + '" data-h="' + t.id + '" aria-label="Like ' + esc(t.name) + '">' + HEART + '</button>';
const vis = () => T.filter(t => (mood === "All" || (mood === "Liked" ? likes.has(key(t)) : t.mood === mood)) && (t.name + " " + t.artist).toLowerCase().includes(q));
function ui() {
  document.documentElement.style.setProperty("--ac", cur.color); $("#tn").textContent = cur.name; $("#ta").textContent = cur.artist;
  $("#lab").innerHTML = "<span>" + cur.mood + "</span><small>" + (cur.bpm ? cur.bpm + " BPM" : cur.dur ? fmt(cur.dur) : "LINK") + "</small>"; $("#lk").classList.toggle("on", likes.has(key(cur))); render();
  if (watch) { const c = document.querySelector(".row.cur"); if (c) c.scrollIntoView({ block: "nearest" }) }
}
function load(i, go) { cur = T[i]; el = 0; A.load(i); ui(); if (go) { A.play(); setP(true) } }
function next(d) { let l = vis(); if (!l.length) l = T; let k = l.indexOf(cur); k = shuf ? Math.floor(Math.random() * l.length) : (k + d + l.length) % l.length; load(l[k].id, true) }
function render() {
  $("#list").innerHTML = vis().map((t, n) => `<div class="row${t === cur ? " cur" : ""}" data-i="${t.id}"><span class="ix">${t === cur ? '<div class="eq"><s></s><s></s><s></s></div>' : n + 1}</span><div class="rt"><b>${esc(t.name)}</b><small>${esc(t.artist)}</small></div><span class="bp">${t.bpm || (t.dur ? fmt(t.dur) : "link")}</span>${act(t)}</div>`).join("") || '<p class="empty">No tracks here yet. Like a few and they will land here.</p>';
  document.querySelectorAll("#chips button").forEach(b => b.classList.toggle("on", b.textContent === mood));
  A.queue(JSON.stringify(vis().map(t => t.id)));
}
$("#chips").innerHTML = ["All", "Night", "Focus", "Dream", "Dance", "Files", "Liked"].map(m => `<button>${m}</button>`).join("");
$("#chips").onclick = e => { if (e.target.tagName === "BUTTON") { mood = e.target.textContent; render() } };
$("#q").oninput = e => { q = e.target.value.toLowerCase().trim(); render() };
$("#list").onclick = e => {
  const h = e.target.closest("[data-h]");
  const x = e.target.closest("[data-x]"); if (x) { const t = T[+x.dataset.x]; if (cur === t) { A.pause(); setP(false) } A.remove(t.uri); return }
  if (h) { const k = key(T[+h.dataset.h]); likes.has(k) ? likes.delete(k) : likes.add(k); save(); ui(); return }
  const r = e.target.closest("[data-i]"); if (r) load(+r.dataset.i, true);
};
$("#pp").onclick = toggle; $("#nx").onclick = () => next(1);
$("#pv").onclick = () => { if (el > 4) { el = 0; A.seek(0); return } next(-1) };
$("#sh").onclick = () => { shuf = !shuf; $("#sh").classList.toggle("on", shuf); A.shuffle(shuf) };
$("#lk").onclick = () => { likes.has(key(cur)) ? likes.delete(key(cur)) : likes.add(key(cur)); save(); ui() };
$("#vol").oninput = e => A.volume(+e.target.value); A.volume(+$("#vol").value);
const dark = () => { const r = document.documentElement; return r.dataset.theme ? r.dataset.theme === "dark" : matchMedia("(prefers-color-scheme:dark)").matches };
const tl = () => $("#th").textContent = dark() ? "Light" : "Dark";
$("#th").onclick = () => { document.documentElement.dataset.theme = dark() ? "light" : "dark"; tl() }; tl();
// Spin the record: backward rewinds, forward fast-forwards; releasing resumes playback from that point.
const ga = e => { const r = dk.getBoundingClientRect(); return Math.atan2(e.clientY - (r.top + r.height / 2), e.clientX - (r.left + r.width / 2)) };
let down = false, holdT, net = 0, sx = 0, sy = 0;
const stopHold = () => { clearTimeout(holdT); $("#deck").classList.remove("holding") };
const mv = e => {
  const a = ga(e); let d = a - la; if (d > Math.PI) d -= 2 * Math.PI; if (d < -Math.PI) d += 2 * Math.PI; la = a;
  const dg = d * 180 / Math.PI; net += dg;
  if (!scrub) { if (Math.hypot(e.clientX - sx, e.clientY - sy) < 10 || Math.abs(net) < 6) return; scrub = true; stopHold(); A.scrub(true); lastT = performance.now(); return }
  const now = performance.now(), dt = Math.max(1, now - lastT) / 1000; lastT = now;
  ang += dg; el = Math.min((cur.dur || 1e9) - .2, Math.max(0, el + dg / 360 * 8)); A.scratch(Math.abs(dg) / dt);
};
// Hold the record still for 5 seconds to switch between the phone and watch layouts; turn it to scrub.
dk.onpointerdown = e => {
  dk.setPointerCapture(e.pointerId); net = 0; sx = e.clientX; sy = e.clientY; downT = performance.now(); down = true; la = ga(e); lastT = downT; dk.onpointermove = mv;
  $("#deck").classList.add("holding"); holdT = setTimeout(() => setLayout(watch ? "phone" : "watch"), 5000);
};
const rel = () => {
  if (!down) return; down = false; dk.onpointermove = null; stopHold();
  if (scrub) { scrub = false; A.seek(el); A.scrub(false) } else if (watch && performance.now() - downT < 350) toggle();
};
dk.onpointerup = rel; dk.onpointercancel = rel;
const cv = $("#cv"), x = cv.getContext("2d"); let dpr = 1;
function size() { dpr = Math.min(devicePixelRatio || 1, 2); cv.width = Math.round(cv.clientWidth * dpr); cv.height = Math.round(cv.clientHeight * dpr) }
addEventListener("resize", size); size();
let last = performance.now(); const N = 64, sm = new Array(N).fill(0);
function frame(now) {
  const dt = Math.min((now - last) / 1000, .1); last = now;
  if (playing && !scrub) { el = A.position(); if (cur.uri && !cur.dur) { const d = A.duration(); if (d > 0) cur.dur = d } ang += dt * 100; }
  const p = cur.dur ? Math.min(1, el / cur.dur) : 0; $("#pg").style.width = p * 100 + "%"; if (watch) rp.style.strokeDashoffset = 298.45 * (1 - p); $("#t1").textContent = fmt(el); $("#t2").textContent = cur.dur ? fmt(cur.dur) : "--:--";
  arm.style.transform = "rotate(" + (playing ? 169 - 20 * p : 88) + "deg)"; dk.style.transform = "rotate(" + ang + "deg)";
  const W = cv.width, H = cv.height, mu = watch ? "" : getComputedStyle(document.body).getPropertyValue("--mut").trim(), sx = W / N, raw = playing && !scrub && !watch ? A.spectrum() : "", sp = raw ? raw.split(",") : null;
  x.clearRect(0, 0, W, H);
  for (let i = 0; i < (watch ? 0 : N); i++) { sm[i] += ((sp ? +sp[i] : playing && !scrub ? .1 + .2 * Math.abs(Math.sin(now / 420 + i * .55) * Math.sin(now / 910 + i * .21)) : 0) - sm[i]) * .35; const bh = Math.max(2 * dpr, sm[i] * H); x.fillStyle = sm[i] > .06 ? cur.color : mu; x.fillRect(i * sx, (H - bh) / 2, sx * .4, bh) }
  requestAnimationFrame(frame);
}
$("#add").onclick = () => A.addSongs();
const go = () => { const v = $("#url").value.trim(); if (!v) return; $("#url").value = ""; $("#url").blur(); onStatus("Opening link..."); A.addLink(v) };
$("#linkf").onsubmit = e => { e.preventDefault(); go() };
$("#url").onpaste = () => setTimeout(go, 60);
window.onLinkAdded = u => { const t = T.find(x => x.uri === u); if (t) load(t.id, true) };
window.onLibrary = s => { T = JSON.parse(s); const c = T.find(t => cur.uri ? t.uri === cur.uri : t.id === cur.id); if (c) cur = c; else { cur = T[0]; el = 0; A.load(0) } ui() };
window.onStatus = m => { $("#ta").textContent = m };
window.onError = m => { $("#ta").textContent = m; setTimeout(ui, 3500) };
window.onSeek = t => { el = t };
window.onCrown = px => { if (watch) $("#list").scrollTop += px };
addEventListener("wheel", e => { if (watch) { $("#list").scrollTop += e.deltaY * (e.deltaMode ? 24 : 1); e.preventDefault() } }, { passive: false });
addEventListener("keydown", e => { if (watch && (e.key === "ArrowDown" || e.key === "ArrowUp")) { $("#list").scrollTop += e.key === "ArrowDown" ? 40 : -40; e.preventDefault() } });
$("#wadd").onclick = () => A.addSongs();
// Backup way out of the watch layout: hold the "Songs" title for 2 seconds.
{ let lp; const h = $("#wh"); h.onpointerdown = () => { lp = setTimeout(() => setLayout("phone"), 2000) }; h.onpointerup = h.onpointercancel = h.onpointerleave = () => clearTimeout(lp) }
const inField = e => { const t = e.target.nodeType === 1 ? e.target : e.target.parentElement; return t && t.closest("input") };
document.addEventListener("contextmenu", e => { if (!inField(e)) e.preventDefault() });
document.addEventListener("selectstart", e => { if (!inField(e)) e.preventDefault() });
window.onTrack = id => { if (!T[id]) return; cur = T[id]; el = 0; ui(); setP(true) };
const st = JSON.parse(A.state());
if (st.id >= 0 && T[st.id]) { cur = T[st.id]; el = A.position() }
ui(); setP(st.id >= 0 && st.playing); requestAnimationFrame(frame);
try {
  const h = sessionStorage.getItem("halo-hint");
  if (h) { sessionStorage.removeItem("halo-hint"); onError(h === "watch" ? "Hold record 5s to go back" : "Hold record 5s for watch") }
} catch (e) {}
