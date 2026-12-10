// Dashboard for the Stock Trading Simulator. Talks only to our REST API (same origin).
"use strict";

const INTERVALS = {                       // interval rules (architecture.md)
  LONG_TERM: ["1d"],
  SHORT_TERM: ["1h", "1d"],
  DAY_TRADING: ["1m", "5m", "15m", "1h"],
};
const EXAMPLE_RULES = {
  buy: { type: "AND", children: [
    { type: "PRICE_DROP", params: { pct: 1 } },
    { type: "OR", children: [
      { type: "VOLUME_INCREASE", params: { pct: 20, period: 5 } },
      { type: "MOMENTUM_IMPROVES", params: { period: 5 } },
    ] },
  ] },
  sell: { type: "MOMENTUM_BELOW", params: { period: 10 } },
};
const POLL_MS = 2000;

const $ = (sel) => document.querySelector(sel);
const form = $("#session-form");
const money = (n) => n == null ? "–" : n.toLocaleString(undefined, { style: "currency", currency: "USD" });
const num = (n, d = 2) => n == null ? "–" : n.toLocaleString(undefined, { minimumFractionDigits: d, maximumFractionDigits: d });
const signed = (el, n, fmt = money) => { el.textContent = fmt(n); el.className = n > 0 ? "up" : n < 0 ? "down" : ""; };
const esc = (s) => String(s).replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));

let sessionId = null, timer = null, lastSignature = "", unchangedPolls = 0;

function refreshIntervals() {
  const sel = form.interval, keep = sel.value;
  const allowed = INTERVALS[form.intent.value];
  sel.innerHTML = allowed.map((i) => `<option>${i}</option>`).join("");
  sel.value = allowed.includes(keep) ? keep : allowed[allowed.length - 1];
}

function refreshVisibility() {
  $("#rules-box").hidden = form.strategy.value !== "custom";
  const historical = form.mode.value === "HISTORICAL";
  document.querySelectorAll(".dates").forEach((l) => { l.hidden = !historical; });
}

form.intent.addEventListener("change", refreshIntervals);
form.strategy.addEventListener("change", refreshVisibility);
form.mode.addEventListener("change", refreshVisibility);
form.rules.value = JSON.stringify(EXAMPLE_RULES, null, 2);
$("#fixture-btn").addEventListener("click", () => {
  form.tickers.value = "AAA, BBB, CCC, DDD";
  form.start_date.value = "2024-01-01";
  form.end_date.value = "2024-12-31";
});
refreshIntervals();
refreshVisibility();

form.addEventListener("submit", async (e) => {
  e.preventDefault();
  $("#form-error").textContent = "";
  const historical = form.mode.value === "HISTORICAL";
  const body = {
    balance: Number(form.balance.value),
    mode: form.mode.value,
    intent: form.intent.value,
    interval: form.interval.value,
    tickers: form.tickers.value.split(",").map((t) => t.trim()).filter(Boolean),
    strategy: form.strategy.value,
  };
  if (historical) {
    body.start_date = `${form.start_date.value}T00:00:00Z`;
    body.end_date = `${form.end_date.value}T23:59:59Z`;
  }
  if (form.strategy.value === "custom") {
    try { body.rules = JSON.parse(form.rules.value); }
    catch (err) { $("#form-error").textContent = `Rules are not valid JSON: ${err.message}`; return; }
  }
  const btn = form.querySelector("button[type=submit]");
  btn.disabled = true;
  try {
    const res = await fetch("/sessions", {
      method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body),
    });
    const json = await res.json().catch(() => ({}));
    if (!res.ok) throw new Error(json.error || `HTTP ${res.status}`);
    location.hash = json.sessionId;
    openSession(json.sessionId);
  } catch (err) {
    $("#form-error").textContent = err.message;
  } finally {
    btn.disabled = false;
  }
});

async function openSession(id) {
  sessionId = id;
  lastSignature = ""; unchangedPolls = 0;
  $("#failure").hidden = true;
  $("#session").hidden = false;
  $("#session-id").textContent = id.slice(0, 8);
  $("#session-id").title = id;
  try {
    const s = await getJson(`/sessions/${id}`);
    const range = s.mode === "HISTORICAL" ? ` · ${s.startDate.slice(0, 10)} → ${s.endDate.slice(0, 10)}` : "";
    $("#session-desc").textContent =
      `${s.mode.toLowerCase()} · ${s.intent.replace("_", " ").toLowerCase()} · ${s.interval} · ${s.strategyName} · ${s.tickers.join(", ")}${range}`;
  } catch (err) {
    $("#session-desc").textContent = err.message;
  }
  clearInterval(timer);
  await poll();
  timer = setInterval(poll, POLL_MS);
}

async function getJson(path) {
  const res = await fetch(path);
  const json = await res.json().catch(() => ({}));
  if (!res.ok) throw new Error(json.error || `HTTP ${res.status}`);
  return json;
}

async function poll() {
  if (!sessionId) return;
  const id = sessionId;
  try {
    const [status, p, trades, candidates] = await Promise.all([
      getJson(`/sessions/${id}/status`),
      getJson(`/sessions/${id}/portfolio`),
      getJson(`/sessions/${id}/trades`),
      getJson(`/sessions/${id}/candidates`),
    ]);
    if (id !== sessionId) return;           // another session was opened meanwhile
    renderPortfolio(p);
    renderTrades(trades);
    renderCandidates(candidates);
    if (status.status === "FAILED") {       // stopped for good: show why and stop polling
      showFailure(status);
      return;
    }
    // Historical replays end when prices stop moving; say so instead of "running" forever.
    const signature = `${p.pricesAsOf}|${trades.length}`;
    unchangedPolls = signature === lastSignature ? unchangedPolls + 1 : 0;
    lastSignature = signature;
    const idle = unchangedPolls >= 3;
    $("#status").textContent = idle ? "idle (no new bars)" : "running";
    $("#status").className = idle ? "pill idle" : "pill";
  } catch (err) {
    $("#status").textContent = `error: ${err.message}`;
    $("#status").className = "pill failed";
  }
}

function showFailure(s) {
  clearInterval(timer);
  timer = null;
  $("#status").textContent = "failed";
  $("#status").className = "pill failed";
  $("#failure-reason").textContent = s.error || "unknown error";
  const when = s.failedAt ? ` at ${s.failedAt.replace("T", " ").replace(/\.\d+Z$|Z$/, " UTC")}` : "";
  $("#failure-meta").textContent = `Reported by ${s.failedBy || "unknown service"}${when}. ` +
    "The results below are as of the moment it stopped.";
  $("#failure").hidden = false;
}

function renderPortfolio(p) {
  $("#equity").textContent = money(p.equity);
  $("#cash").textContent = money(p.cash);
  signed($("#realized"), p.realizedPnl);
  signed($("#unrealized"), p.unrealizedPnl);
  signed($("#return"), p.totalReturnPct, (n) => `${num(n)}%`);
  $("#asof").textContent = p.pricesAsOf ? p.pricesAsOf.replace("T", " ").replace(":00Z", "Z") : "–";
  const rows = p.holdings.map((h) => `<tr>
      <td>${esc(h.ticker)}</td><td>${h.shares}</td><td>${num(h.avgCost)}</td><td>${num(h.latestPrice)}</td>
      <td>${money(h.marketValue)}</td><td class="${h.unrealizedPnl >= 0 ? "up" : "down"}">${money(h.unrealizedPnl)}</td></tr>`);
  $("#holdings tbody").innerHTML = rows.join("") || `<tr class="empty"><td colspan="6">No holdings</td></tr>`;
}

function renderTrades(trades) {
  $("#trade-count").textContent = `(${trades.length})`;
  const rows = [...trades].reverse().map((t) => `<tr class="${t.status === "REJECTED" ? "rejected" : ""}">
      <td>${esc((t.simTime || "").replace("T", " ").replace(":00Z", "Z"))}</td>
      <td class="${t.side === "BUY" ? "up" : "down"}">${t.side}</td><td>${esc(t.ticker)}</td><td>${t.quantity}</td>
      <td>${num(t.price)}</td><td>${t.status}</td><td>${money(t.cashAfter)}</td></tr>`);
  $("#trades tbody").innerHTML = rows.join("") || `<tr class="empty"><td colspan="7">No trades yet</td></tr>`;
}

function renderCandidates(list) {
  const rows = list.map((c, i) => `<tr><td>${i + 1}</td><td>${esc(c.ticker)}</td><td>${num(c.score, 4)}</td></tr>`);
  $("#candidates tbody").innerHTML = rows.join("") || `<tr class="empty"><td colspan="3">None yet (screening needs some history)</td></tr>`;
}

if (location.hash.length > 1) openSession(location.hash.slice(1));
