// Dashboard for the Stock Trading Simulator. Talks only to our REST API (same origin).
// Every value from the server goes through esc() or textContent.
"use strict";

// ---- What the services do, in plain words (mirrors architecture.md and the Java classes) ----

const INTERVALS = {                       // allowed bar sizes per intent
  LONG_TERM: ["1d"],
  SHORT_TERM: ["1h", "1d"],
  DAY_TRADING: ["1m", "5m", "15m", "1h"],
};
const INTERVAL_NAMES = { "1m": "1-minute", "5m": "5-minute", "15m": "15-minute", "1h": "Hourly", "1d": "Daily" };
const INTENT_NAMES = { LONG_TERM: "Long-term investing", SHORT_TERM: "Short-term trading", DAY_TRADING: "Day trading" };
const STRATEGY_NAMES = { "ma-crossover": "Moving-average crossover", momentum: "Momentum", custom: "Custom AND/OR rules" };

// StrategyFactory: periods per intent.
const MA_PERIODS = { LONG_TERM: [20, 50], SHORT_TERM: [10, 30], DAY_TRADING: [5, 20] };
const MOMENTUM_PERIOD = { LONG_TERM: 20, SHORT_TERM: 10, DAY_TRADING: 5 };

// Screeners (LongTermScreener, ShortTermScreener, DayTradingScreener): the checks every
// selected stock passed, and how its score reads. Scores are ratios (0.031 = 3.1%).
const SCREENS = {
  LONG_TERM: {
    trend: 50,
    criteria: (u) => `Every selected stock trades at least 100,000 shares a day on average (20 ${u.plural}), ` +
      `costs $5 or more, and closes above its ${u.adj(50)} average.`,
    reason: (c, u) => `Price is <b>${pct(c.score, true)}</b> above its ${u.adj(50)} average: a steady uptrend.`,
  },
  SHORT_TERM: {
    trend: 20,
    criteria: (u) => `Every selected stock trades at least 20,000 shares per ${u.one} on average (10 ${u.plural}), ` +
      `costs $5 or more, and closes above its ${u.adj(20)} average.`,
    reason: (c, u) => c.score > 0
      ? `Up <b>${pct(c.score, true)}</b> over the last ${u.span(10)} and above its ${u.adj(20)} average: strong recent momentum.`
      : `Above its ${u.adj(20)} average (uptrend), though <b>${pct(c.score, true)}</b> over the last ${u.span(10)}: momentum was fading.`,
  },
  DAY_TRADING: {
    trend: 10,
    criteria: (u) => `Every selected stock trades at least 1,000 shares per ${u.one} on average (20 ${u.plural}), ` +
      `costs $1 or more, and closes above its ${u.adj(10)} average.`,
    reason: (c, u) => `Activity score <b>${num(c.score, 4)}</b> (typical price swing × how busy it is now) ` +
      `while above its ${u.adj(10)} average: it moves enough to day-trade.`,
  },
};

// Example custom rules, shown when "Custom AND/OR rules" is picked.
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

// One-click demo: the bundled fixture stocks (MARKET_DATA_SOURCE=fixture) over 2024.
const DEMO = {
  balance: 100000, mode: "HISTORICAL", intent: "SHORT_TERM", interval: "1d", strategy: "momentum",
  tickers: "AAA, BBB, CCC, DDD", start_date: "2024-01-01", end_date: "2024-12-31",
};

const POLL_MS = 2000;
const IDLE_POLLS_TO_FINISH = 4;          // a replay with no new prices for ~8 s has finished

// The open session, and what polling has seen of it.
let sessionId = null, session = null, timer = null, stopped = false;
let lastSignature = "", unchangedPolls = 0, sawPrices = false;

// ---- Small helpers ----

const $ = (sel) => document.querySelector(sel);
const form = $("#session-form");
const esc = (s) => String(s).replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
const isNum = (n) => typeof n === "number" && Number.isFinite(n);
const money = (n) => isNum(n) ? n.toLocaleString("en-US", { style: "currency", currency: "USD" }) : "–";
const num = (n, d = 2) => isNum(n) ? n.toLocaleString("en-US", { minimumFractionDigits: d, maximumFractionDigits: d }) : "–";
const pct = (ratio, sign = false) => isNum(ratio) ? `${sign && ratio > 0 ? "+" : ""}${num(ratio * 100, 1)}%` : "–";
const signedMoney = (n) => isNum(n) && n > 0 ? `+${money(n)}` : money(n);
const tone = (n) => (isNum(n) && n > 0 ? "up" : isNum(n) && n < 0 ? "down" : "");

function setValue(el, text, n) {
  el.textContent = text;
  el.className = tone(n);
}

/** Words for one bar of this interval: "20-day average", "over the last 10 days". */
function units(interval) {
  const word = interval === "1d" ? "day" : interval === "1h" ? "hour" : "bar";
  return {
    one: word === "bar" ? `${INTERVAL_NAMES[interval] || ""} bar`.trim() : word,
    plural: `${word}s`,
    adj: (n) => `${n}-${word}`,
    span: (n) => (Number(n) === 1 ? word : `${n} ${word}s`),
  };
}

function formatDate(iso, interval) {
  if (!iso) return "–";
  const d = new Date(iso);
  const opts = { timeZone: "UTC", year: "numeric", month: "short", day: "numeric" };
  if (interval && interval !== "1d") Object.assign(opts, { hour: "2-digit", minute: "2-digit", hour12: false });
  return d.toLocaleString("en-US", opts) + (interval && interval !== "1d" ? " UTC" : "");
}

async function getJson(path, options) {
  const res = await fetch(path, options);
  const json = await res.json().catch(() => ({}));
  if (!res.ok) throw new Error(json.error || `The server answered ${res.status}`);
  return json;
}

// ---- Step 1: setup form ----

function refreshIntervals() {
  const sel = form.interval, keep = sel.value;
  const allowed = INTERVALS[form.intent.value];
  sel.innerHTML = allowed.map((i) => `<option value="${i}">${INTERVAL_NAMES[i]}</option>`).join("");
  sel.value = allowed.includes(keep) ? keep : allowed[allowed.length - 1];
  sel.disabled = allowed.length === 1;    // long-term investing is daily only: nothing to choose
}

function refreshVisibility() {
  $("#rules-box").hidden = form.strategy.value !== "custom";
  document.querySelector(".dates").hidden = form.mode.value !== "HISTORICAL";
}

/** The session the form describes, in the shape POST /sessions expects. */
function formConfig() {
  const historical = form.mode.value === "HISTORICAL";
  const cfg = {
    balance: Number(form.balance.value),
    mode: form.mode.value,
    intent: form.intent.value,
    interval: form.interval.value,
    tickers: form.tickers.value.split(",").map((t) => t.trim().toUpperCase()).filter(Boolean),
    strategy: form.strategy.value,
  };
  if (historical) {
    cfg.start_date = `${form.start_date.value}T00:00:00Z`;
    cfg.end_date = `${form.end_date.value}T23:59:59Z`;
  }
  if (cfg.strategy === "custom") {
    try { cfg.rules = JSON.parse(form.rules.value); } catch (err) { cfg.rulesError = err.message; }
  }
  return cfg;
}

/** A friendly message for anything the server would reject, or null. */
function checkForm(cfg) {
  if (!(cfg.balance > 0)) return "Enter a starting balance above $0.";
  if (cfg.tickers.length === 0) return "Enter at least one ticker, for example AAPL.";
  if (cfg.mode === "HISTORICAL") {
    if (!form.start_date.value || !form.end_date.value) return "Choose both a start and an end date.";
    if (form.start_date.value > form.end_date.value) return "The start date must be before the end date.";
  }
  if (cfg.rulesError) return `The custom rules are not valid JSON: ${cfg.rulesError}`;
  return null;
}

function loadDemo() {
  form.balance.value = DEMO.balance;
  form.mode.value = DEMO.mode;
  form.intent.value = DEMO.intent;
  refreshIntervals();
  form.interval.value = DEMO.interval;
  form.strategy.value = DEMO.strategy;
  form.tickers.value = DEMO.tickers;
  form.start_date.value = DEMO.start_date;
  form.end_date.value = DEMO.end_date;
  refreshVisibility();
  $("#form-error").textContent = "";
  $("#demo-note").hidden = false;
  if (!sessionId) renderPreview(formConfig());
  const start = $("#start-btn");
  start.classList.add("next");
  start.scrollIntoView({ behavior: "smooth", block: "center" });
  start.focus({ preventScroll: true });
}

function formEdited() {
  $("#demo-note").hidden = true;
  $("#start-btn").classList.remove("next");
  $("#form-error").textContent = "";
  if (!sessionId) renderPreview(formConfig());
}

form.intent.addEventListener("change", refreshIntervals);
form.strategy.addEventListener("change", refreshVisibility);
form.mode.addEventListener("change", refreshVisibility);
form.addEventListener("input", formEdited);
form.addEventListener("change", formEdited);
$("#demo-btn").addEventListener("click", loadDemo);
// The step pills at the top jump to their section (not links: the URL hash holds the session id).
document.querySelectorAll(".steps li").forEach((li) => {
  const go = () => $(`#${li.dataset.section}`).scrollIntoView({ behavior: "smooth", block: "start" });
  li.addEventListener("click", go);
  li.addEventListener("keydown", (e) => { if (e.key === "Enter" || e.key === " ") { e.preventDefault(); go(); } });
});
form.rules.value = JSON.stringify(EXAMPLE_RULES, null, 2);

form.addEventListener("submit", async (e) => {
  e.preventDefault();
  const cfg = formConfig();
  const problem = checkForm(cfg);
  if (problem) {
    $("#form-error").textContent = problem;
    if (cfg.rulesError) $("#rules-box").open = true;
    return;
  }
  const btn = $("#start-btn");
  btn.disabled = true;
  btn.innerHTML = `<span class="spinner"></span>Starting…`;
  $("#form-error").textContent = "";
  try {
    const json = await getJson("/sessions", {
      method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(cfg),
    });
    $("#demo-note").hidden = true;
    btn.classList.remove("next");
    history.replaceState(null, "", `#${json.sessionId}`);
    await openSession(json.sessionId);
    $("#preview").scrollIntoView({ behavior: "smooth", block: "start" });
  } catch (err) {
    $("#form-error").textContent = `Could not start the simulation: ${err.message}`;
  } finally {
    btn.disabled = false;
    btn.textContent = sessionId ? "Start another simulation" : "Start simulation";
  }
});

// ---- Step 2: stocks & strategy ----

/** A rule tree as readable HTML. AND/OR groups become "all of" / "any of" lists. */
function describeRule(spec, u) {
  if (!spec || !spec.type) return "–";
  const p = spec.params || {};
  const type = String(spec.type).toUpperCase();
  if (type === "AND" || type === "OR") {
    const label = type === "AND" ? "ALL of these (AND)" : "ANY of these (OR)";
    const items = (spec.children || []).map((c) => `<li>${describeRule(c, u)}</li>`).join("");
    return `<span class="op">${label}</span><ul>${items}</ul>`;
  }
  const n = (v, d) => esc(v == null ? d : v);
  switch (type) {
    case "PRICE_DROP": {
      const back = (p.lookback || 1) === 1 ? `the previous ${u.one}` : `${u.span(p.lookback)} ago`;
      return `price falls at least ${n(p.pct, 0)}% from ${back}`;
    }
    case "VOLUME_INCREASE": return `volume is at least ${n(p.pct, 0)}% above its ${u.adj(n(p.period, 5))} average`;
    case "MOMENTUM_IMPROVES": return `the ${u.adj(n(p.period, "?"))} price change is improving`;
    case "MOMENTUM_ABOVE": return p.threshold
      ? `the ${u.adj(n(p.period, "?"))} price change is above ${esc(pct(p.threshold))}`
      : `the price is higher than ${u.span(n(p.period, "?"))} ago`;
    case "MOMENTUM_BELOW": return p.threshold
      ? `the ${u.adj(n(p.period, "?"))} price change is below ${esc(pct(p.threshold))}`
      : `the price is lower than ${u.span(n(p.period, "?"))} ago`;
    case "SMA_CROSS_ABOVE": return `the ${u.adj(n(p.short, "?"))} average crosses above the ${u.adj(n(p.long, "?"))} average`;
    case "SMA_CROSS_BELOW": return `the ${u.adj(n(p.short, "?"))} average crosses below the ${u.adj(n(p.long, "?"))} average`;
    default: return `${esc(spec.type)} (unknown rule)`;
  }
}

/** Name, summary and buy/sell rules of the strategy, for this intent and bar size. */
function describeStrategy(cfg) {
  const u = units(cfg.interval);
  const name = cfg.strategy;
  if (name === "momentum") {
    const n = MOMENTUM_PERIOD[cfg.intent];
    return {
      summary: "Rides stocks that are already rising and speeding up, and gets out once the rise is over.",
      buy: `the price is higher than ${u.span(n)} ago <span class="op">AND</span> that gain is bigger than it was one ${u.one} earlier`,
      sell: `the price drops below where it was ${u.span(n)} ago`,
    };
  }
  if (name === "custom") {
    if (cfg.rulesError || !cfg.rules) {
      return { summary: "Your own buy and sell rules, combined with AND / OR.", buy: "rules are not valid JSON yet", sell: "–" };
    }
    return {
      summary: "Your own buy and sell rules, combined with AND / OR. Every rule in an AND group must hold; one is enough in an OR group.",
      buy: describeRule(cfg.rules.buy, u),
      sell: describeRule(cfg.rules.sell, u),
    };
  }
  const [s, l] = MA_PERIODS[cfg.intent];
  return {
    summary: `Follows the trend. The ${u.adj(s)} average price reacts faster than the ${u.adj(l)} average, so a crossing signals a change of direction.`,
    buy: `the ${u.adj(s)} average crosses above the ${u.adj(l)} average (an uptrend starts)`,
    sell: `the ${u.adj(s)} average crosses back below the ${u.adj(l)} average (the uptrend ends)`,
  };
}

/** Section 2 from a session config (the form before starting, the server's copy after). */
function renderPreview(cfg) {
  const u = units(cfg.interval);
  const st = describeStrategy(cfg);
  $("#strategy-name").textContent = STRATEGY_NAMES[cfg.strategy] || cfg.strategy;
  $("#strategy-summary").textContent = st.summary;
  $("#strategy-buy").innerHTML = st.buy;
  $("#strategy-sell").innerHTML = st.sell;
  $("#strategy-note").textContent = "It only buys stocks that passed screening, never spends more cash or sells more shares " +
    "than you have, and decides using prices up to the current bar only.";
  $("#screen-criteria").textContent = `${INTENT_NAMES[cfg.intent]}: ${SCREENS[cfg.intent].criteria(u)}`;
  if (!sessionId) {
    const list = cfg.tickers.length ? cfg.tickers.join(", ") : "your tickers";
    emptyRow("#candidates", 3, `Start the simulation to screen ${list}.`);
  }
}

/** Every stock screening picked during the run (GET /selections), with why and when. */
function renderSelections(list, cfg) {
  const u = units(cfg.interval);
  const screen = SCREENS[cfg.intent];
  if (list.length === 0) {
    emptyRow("#candidates", 3, sawPrices
      ? `No stock has passed screening yet. Screening needs ${u.span(screen.trend)} of prices and runs again every few ${u.plural}.`
      : `Waiting for prices. Screening needs ${u.span(screen.trend)} of history first.`);
    return;
  }
  const rows = list.map((s) => {
    const when = s.current
      ? `<span class="tag filled">Selected now · rank ${esc(s.rank)}</span>`
      : `<span class="tag muted">Last selected ${esc(formatDate(s.asOf, cfg.interval))}</span>`;
    return `<tr><td class="ticker">${esc(s.ticker)}</td>
      <td class="reason">${screen.reason(s, u)}</td><td>${when}</td></tr>`;
  });
  const picked = new Set(list.map((s) => s.ticker));
  const never = cfg.tickers.filter((t) => !picked.has(t));
  if (never.length) {
    rows.push(`<tr><td colspan="3" class="reason">Never selected: <b>${esc(never.join(", "))}</b> ` +
      `(did not pass every check above, or had no data).</td></tr>`);
  }
  $("#candidates tbody").innerHTML = rows.join("");
}

// ---- Step 3: results ----

function emptyRow(table, cols, text) {
  $(`${table} tbody`).innerHTML = `<tr class="empty"><td colspan="${cols}">${esc(text)}</td></tr>`;
}

function setStatus(text, kind) {
  $("#status").textContent = text;
  $("#status").className = `pill ${kind}`;
}

function showBanner(kind, title, text = "", meta = "") {
  const b = $("#banner");
  b.className = `notice ${kind}`;
  $("#banner-title").textContent = title;
  $("#banner-text").textContent = text;
  $("#banner-meta").textContent = meta;
  b.hidden = false;
}

function setSteps(started) {
  $("#step-1").className = started ? "done" : "active";
  $("#step-2").className = started ? "active" : "";
  $("#step-3").className = started ? "active" : "";
}

function resetResults() {
  for (const id of ["#equity", "#cash", "#realized", "#unrealized", "#return"]) setValue($(id), "–");
  $("#start-bal").textContent = "";
  $("#trade-count").textContent = "";
  $("#banner").hidden = true;
  $("#progress").hidden = true;
  emptyRow("#holdings", 6, "Waiting for the first prices…");
  emptyRow("#trades", 8, "Waiting for the first prices…");
}

async function openSession(id) {
  clearInterval(timer);
  timer = null;
  sessionId = id;
  session = null;
  lastSignature = ""; unchangedPolls = 0; sawPrices = false; stopped = false;
  resetResults();
  setSteps(true);
  setStatus("Loading…", "running");
  try {
    session = await getJson(`/sessions/${encodeURIComponent(id)}`);
  } catch (err) {
    if (id !== sessionId) return;
    setStatus("Not found", "failed");
    showBanner("error", "Could not open this simulation", err.message);
    return;
  }
  if (id !== sessionId) return;
  const cfg = {
    mode: session.mode, intent: session.intent, interval: session.interval, tickers: session.tickers,
    strategy: (session.strategyName || "ma-crossover").toLowerCase(), rules: session.rules,
  };
  session.view = cfg;
  renderPreview(cfg);
  $("#preview-hint").textContent = "How this simulation picks stocks and trades them.";
  const when = session.mode === "HISTORICAL"
    ? `Historical replay, ${formatDate(session.startDate)} – ${formatDate(session.endDate)}`
    : "Live paper trading";
  $("#session-desc").textContent = `${when} · ${INTENT_NAMES[session.intent]} · ` +
    `${INTERVAL_NAMES[session.interval] || session.interval} prices · ${session.tickers.join(", ")}`;
  $("#start-bal").textContent = `Started with ${money(session.startingBalance)}`;
  $("#start-btn").textContent = "Start another simulation";
  await poll();
  if (id === sessionId && timer === null && !stopped) timer = setInterval(poll, POLL_MS);
}

async function poll() {
  if (!sessionId || !session) return;
  const id = sessionId, base = `/sessions/${encodeURIComponent(id)}`;
  try {
    const [status, p, trades, selections] = await Promise.all([
      getJson(`${base}/status`), getJson(`${base}/portfolio`), getJson(`${base}/trades`), getJson(`${base}/selections`),
    ]);
    if (id !== sessionId) return;                 // another session was opened meanwhile
    stopped = false;
    sawPrices = sawPrices || Boolean(p.pricesAsOf);
    renderPortfolio(p);
    renderTrades(trades);
    renderSelections(selections, session.view);
    if (status.status === "FAILED") { showFailure(status); return; }
    showProgress(p, trades);
  } catch (err) {
    if (id !== sessionId) return;
    setStatus("Connection problem", "warn");
    showBanner("warn", "Can't reach the server right now", `${err.message}. Retrying every few seconds…`);
  }
}

/** Running, waiting or finished, with a progress bar for historical replays. */
function showProgress(p, trades) {
  const signature = `${p.pricesAsOf}|${trades.length}`;
  unchangedPolls = signature === lastSignature ? unchangedPolls + 1 : 0;
  lastSignature = signature;
  $("#banner").hidden = true;

  if (!p.pricesAsOf) {
    setStatus("Waiting for market data…", "running");
    return;
  }
  const historical = session.mode === "HISTORICAL";
  if (historical) {
    const start = Date.parse(session.startDate), end = Date.parse(session.endDate), now = Date.parse(p.pricesAsOf);
    const share = Math.max(0, Math.min(1, (now - start) / (end - start)));
    $("#progress").hidden = false;
    $("#progress-fill").style.width = `${Math.round(share * 100)}%`;
    $("#progress-text").textContent = `Replayed up to ${formatDate(p.pricesAsOf, session.interval)}`;
  }
  const finished = historical && unchangedPolls >= IDLE_POLLS_TO_FINISH;
  $("#progress").classList.toggle("complete", finished);
  if (finished) {
    $("#progress-fill").style.width = "100%";
    setStatus("Complete", "done");
    const r = p.totalReturnPct;
    showBanner("ok", "Simulation complete",
      `Final value ${money(p.equity)} (${isNum(r) ? `${r > 0 ? "+" : ""}${num(r)}%` : "–"}) after ${trades.length} trade${trades.length === 1 ? "" : "s"}. ` +
      `The replay finished with prices up to ${formatDate(p.pricesAsOf, session.interval)}.`,
      "Change the setup above and press Start another simulation to compare.");
  } else {
    setStatus(historical ? "Running" : "Live: running", "running");
  }
}

function showFailure(s) {
  clearInterval(timer);
  timer = null;
  stopped = true;
  setStatus("Stopped: error", "failed");
  const when = s.failedAt ? ` at ${formatDate(s.failedAt, "1m")}` : "";
  if (!sawPrices) {
    const none = "Nothing happened before the simulation stopped.";
    emptyRow("#holdings", 6, none);
    emptyRow("#trades", 8, none);
    emptyRow("#candidates", 3, "No stock was screened before the simulation stopped.");
  }
  showBanner("error", "The simulation stopped because of an error", s.error || "Unknown error",
    `Reported by ${s.failedBy || "an unknown service"}${when}. The results below are from the moment it stopped.`);
}

function renderPortfolio(p) {
  setValue($("#equity"), money(p.equity));
  setValue($("#cash"), money(p.cash));
  setValue($("#realized"), signedMoney(p.realizedPnl), p.realizedPnl);
  setValue($("#unrealized"), signedMoney(p.unrealizedPnl), p.unrealizedPnl);
  const r = p.totalReturnPct;
  setValue($("#return"), isNum(r) ? `${r > 0 ? "+" : ""}${num(r)}%` : "–", r);
  if (!p.pricesAsOf) return;                   // keep "Waiting for the first prices…"
  const rows = p.holdings.map((h) => `<tr>
      <td class="ticker">${esc(h.ticker)}</td><td class="r">${num(h.shares, 0)}</td><td class="r">${money(h.avgCost)}</td>
      <td class="r">${money(h.latestPrice)}</td><td class="r">${money(h.marketValue)}</td>
      <td class="r ${tone(h.unrealizedPnl)}">${signedMoney(h.unrealizedPnl)}</td></tr>`);
  if (rows.length) $("#holdings tbody").innerHTML = rows.join("");
  else emptyRow("#holdings", 6, "No stocks held right now: everything is in cash.");
}

function renderTrades(trades) {
  $("#trade-count").textContent = trades.length ? `${trades.length} trade${trades.length === 1 ? "" : "s"}, newest first` : "";
  if (trades.length === 0) {
    if (sawPrices) emptyRow("#trades", 8, "No trades yet. The strategy is waiting for a buy signal.");
    return;
  }
  const interval = session ? session.interval : "1d";
  const rows = [...trades].reverse().map((t) => {
    const buy = t.side === "BUY", filled = t.status === "FILLED";
    const result = filled ? `<span class="tag filled">Done</span>`
      : `<span class="tag rejected" title="Not enough cash or shares, or the simulation had stopped">Rejected</span>`;
    return `<tr>
      <td>${esc(formatDate(t.simTime, interval))}</td>
      <td><span class="tag ${buy ? "buy" : "sell"}">${buy ? "Buy" : "Sell"}</span></td>
      <td class="ticker">${esc(t.ticker)}</td><td class="r">${num(t.quantity, 0)}</td><td class="r">${money(t.price)}</td>
      <td class="r">${money(t.quantity * t.price)}</td><td>${result}</td><td class="r">${money(t.cashAfter)}</td></tr>`;
  });
  $("#trades tbody").innerHTML = rows.join("");
}

// ---- Start ----

refreshIntervals();
refreshVisibility();
renderPreview(formConfig());
emptyRow("#holdings", 6, "Your holdings appear here once the simulation runs.");
emptyRow("#trades", 8, "Your trades appear here once the simulation runs.");
if (location.hash.length > 1) openSession(location.hash.slice(1));
