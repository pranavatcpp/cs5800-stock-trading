# Refactoring Summary

This document covers the refactoring done after the first working version (the "proof of concept"), driven by prompts 17–20 in [prompts.md](prompts.md), plus one review follow-up. For each change it states what the code did **before**, what it does **after**, and why the result is cleaner, easier to maintain, or better separated.

| # | Prompt | Area | Result |
|---|---|---|---|
| 17 | Gather context from UML, docs and code | none | No code change: the starting point for the refactoring below |
| 18 | Failures must stop the simulation, loudly | All three services, shared module | One failure path for the whole system; no silent skips, no stuck simulations |
| n/a | Review follow-up: two race conditions | Trading engine, order executor | A failed session can't process another bar or execute queued orders |
| 19 | Presentation-ready dashboard | Dashboard, one read-only endpoint | Three clear sections, plain-English explanations, visible states |
| 20 | Setup instructions | Docs | [README.md](README.md) with Docker, Alpaca keys and troubleshooting |

Tests: **177 → 207**, all passing (`mvn verify`).

---

## 1. Failures are loud (prompt 18)

### Before

Each service handled errors on its own, usually by logging them and moving on. The user saw nothing, and the simulation either carried on with missing data or stopped moving with no explanation.

| Where | What happened on an error |
|---|---|
| `BarFeed.onMessage` (shared) | Logged the exception and acked the bar: **the bar was silently skipped** and the simulation continued without it. |
| `TradingEngine.sendOrder` | If sending an order failed, it logged it and **treated the bar as a hold**: the trade silently never happened. |
| `TradingEngineRegistry` | A session with an invalid strategy, or whose `session.started` never arrived, was **"abandoned"**: its bars were skipped forever, logged only at ERROR. |
| `MarketDataPublisher.replay` | If a ticker's data couldn't be fetched, it **skipped the ticker** and replayed the rest. If nothing could be fetched, the replay sent nothing and the dashboard waited forever. |
| Live polling | A failed poll was logged at WARN and **retried forever**. |
| RabbitMQ listeners | A message whose handler threw was retried, then **dropped** by the broker's default behaviour. |
| Dashboard | No way to tell a failed simulation from a slow one. |

```java
// BarFeed, before: the failure is logged and the bar is acked, so it is simply gone
} catch (RuntimeException e) {
    log.error("Failed to process bar (delivery {})", currentDelivery, e);
}
```

The deeper problem was **duplication without a shared idea of failure**: every service had its own way of "giving up", none of them told the other services, and nothing reached the user.

### After

There is now **one failure path**, defined once in the `shared` module and used by every service:

```
  any service hits an unrecoverable error
                 │
                 ▼
   SessionFailureReporter.report(sessionId, reason, cause)      (shared)
     1. logs "SESSION FAILED <id> (<service>): <reason>" at ERROR
     2. runs an optional local hook (Portfolio records it in the DB first)
     3. publishes session.failed  ──▶  RabbitMQ (topic exchange "trading")
                                          │
         ┌────────────────────────────────┼─────────────────────────────────┐
         ▼                                ▼                                 ▼
  Market Data                        Trading                          API & Portfolio
  stops the replay / live poll       stops the engine,                marks the session FAILED
  (md.failures)                      releases any held bar            (failed_by, error, failed_at)
                                     (trading.failures)               (portfolio.failures)
                                                                            │
                                                                            ▼
                                                     GET /sessions/{id}/status → red banner
```

| New piece | Module | Responsibility |
|---|---|---|
| `SessionFailedMessage` | shared | The `session.failed` payload: session, service, reason, time |
| `SessionFailureReporter` | shared | Log, run the local hook, publish. Never throws, so reporting a failure can't cause another one. |
| `FailSessionRecoverer` | shared | Plugged into Spring's listener retry: after 3 failed attempts, it fails the message's session instead of dropping the message |
| `SessionStatus`, `V2__session_status.sql` | api-portfolio | `RUNNING` or `FAILED`, with who failed, why and when. The first failure wins. |
| `GET /sessions/{id}/status` | api-portfolio | Lets the dashboard show the failure |

How each earlier problem is handled now:

| Where | After |
|---|---|
| `BarFeed` | Reports the failure for the bar's session (read from the raw JSON, so even an unreadable bar names its session), then acks it so the queue keeps moving. |
| `TradingEngine` | No error is swallowed. An order that can't be sent fails the session. |
| `TradingEngineRegistry` | "Abandoned" is replaced by **failed**: an invalid strategy, a missing `session.started`, or a bar that throws fails that session with a clear reason. Other sessions keep running. |
| `MarketDataPublisher` | A fetch error fails the session before anything is published. "No data for any ticker in this range" fails it too. Live mode fails after 3 failed polls in a row. |
| `SessionService` | If `session.started` can't be sent, it records the failure and returns `503`, not a session that never runs. |
| Dashboard | Shows a red banner with the reason, the service and the time, and stops polling. |

```java
// TradingEngineRegistry, after: one bar failing fails its session, with a reason the user can read
try {
    engine.onBar(bar);
} catch (RuntimeException e) {
    fail(id, "could not process the " + bar.ticker() + " bar at " + bar.time() + ": " + ..., e);
}
```

### Why it is better

- **Single responsibility, defined once.** "What happens when a session fails" lives in one class (`SessionFailureReporter`) instead of being re-invented in five places. Each service only decides *what its own reaction is* (stop the replay, stop the engine, mark the row).
- **Loose coupling is kept.** Services still don't call each other. The failure travels as one more message (`session.failed`) on the same exchange, and each service has its own queue for it.
- **Correctness.** No bar is skipped silently, so no simulation finishes with results that quietly ignore missing data. No bar is left held, so one broken session can't block the others that share the bar queue.
- **Observability.** Every failure ends in the same ERROR line in the logs and the same status in the API, so it is easy to find and test.

---

## 2. Two race conditions (review follow-up)

### A bar could slip through after a failure

**Before:** `finishBar()` released the bar in a `finally` block. If publishing `price.processed` failed, the bar was acked *before* the registry marked the engine stopped, so RabbitMQ could deliver the next bar to an engine that was about to stop.

**After:** the engine's entry points catch the error and call `stop()` **while still holding the engine's lock**. `stop()` marks the engine stopped and only then releases the bar, before the error is re-thrown to the registry.

```java
public synchronized void onBar(PriceBar bar) {
    if (stopped) { return; }
    try { handleBar(bar); }
    catch (RuntimeException e) { stop(); throw e; }   // stopped BEFORE the bar is released
}
```

### Queued orders could execute after a failure

**Before:** `OrderExecutor` never checked the session's status. Orders already waiting in `trade.orders` when a session failed still changed its cash and holdings.

**After:** before executing, the executor checks the status. For a `FAILED` session the order is saved as `REJECTED` and the portfolio is untouched. The duplicate check runs first, so trades completed **before** the failure are kept, and a re-delivered copy still gets its stored result.

**Why it is better:** "failed" now means the same thing everywhere: no new bars and no new trades. Both fixes have tests that fail on the old code.

---

## 3. Presentation-ready dashboard (prompt 19)

### Before

One form and one results card, built for testing rather than for a user:

- a raw JSON text box for custom rules, and the session UUID on screen;
- candidates shown as a bare ticker and a number such as `0.0312`, with no explanation;
- no description of what the chosen strategy does;
- a status pill that said "idle (no new bars)" when a replay had actually finished;
- errors only in a small pill.

### After

`index.html`, `style.css` and `app.js` are reorganised around the three things a user does:

| Section | Shows |
|---|---|
| **1 · Set up** | Grouped fields (Money & data, Trading style, Stocks), one main **Start simulation** button, and **Load demo setup**, which fills everything in one click and then highlights Start. Custom rules are in a collapsed "advanced" editor. |
| **2 · Stocks & strategy** | The strategy in plain English, for example *"Buy when the 10-day average crosses above the 30-day average"*. Custom AND/OR rules are shown as "ALL of these / ANY of these" lists. Each selected stock is shown with **why** it was selected, for example *"Up +3.1% over the last 10 days and above its 20-day average"*. |
| **3 · Results** | Progress bar, total value / return / cash / profit-and-loss cards, readable holdings and trades tables, and clear **Running**, **Complete**, **Stopped: error** and **Connection problem** states. |

Inside `app.js` the code is split the same way (setup form → preview → results), and all the "plain words" live in small tables (`SCREENS`, `MA_PERIODS`, `MOMENTUM_PERIOD`) that mirror the Java screeners and `StrategyFactory`. Every value from the server goes through `textContent` or `esc()`.

**One backend change was needed.** A year of daily bars replays in about two seconds, and the last screening often selects nothing, so the existing `GET /candidates` (latest screening only) left "Selected stocks" empty even though stocks had been picked and traded. `CandidateStore` now also remembers each stock's most recent selection, served read-only at `GET /sessions/{id}/selections`. `/candidates` is unchanged.

**Why it is better:** the page follows the use cases in order (set up → identify stocks / choose strategy → review performance), explains the system's decisions instead of showing raw values, and always tells the user what is happening and what to do next.

---

## 4. Setup documentation (prompt 20)

**Before:** setup was three commands at the end of `architecture.md`.

**After:** [README.md](README.md) covers prerequisites, getting free Alpaca keys step by step, `.env`, `docker compose`, running a simulation, tests, running without Docker, every setting, the REST API, and troubleshooting for the problems hit during development.

---

## How the final code works, from request to response

1. **Start.** The dashboard sends `POST /sessions`. API & Portfolio validates the setup, asks Market Data (REST) whether the interval is available, saves the session as `RUNNING`, and publishes `session.started`. If that publish fails, the session is marked `FAILED` and the API returns `503`.
2. **Market data.** Market Data fetches the bars from Alpaca (Adapter) and publishes them one at a time on `market.bars`. If nothing can be fetched, it reports `session.failed` instead.
3. **Trading.** `BarFeed` (Observer) receives one bar at a time (prefetch 1, manual ack). The session's `TradingEngine` re-screens every few bars (Template Method + Chain of Responsibility), publishing `screening.candidates`. It asks the strategy (Strategy + Composite rules) to buy, sell or hold, and publishes `trade.orders`. The bar stays un-acked until every trade result is back, so the next bar can't arrive early (no look-ahead).
4. **Execution.** API & Portfolio turns each order into a command (Command) and executes it against the portfolio. It rejects anything beyond available cash or owned shares, and anything for a failed session. It saves the trade and publishes `trade.result`.
5. **Finish the bar.** Trading publishes `price.processed` (so Portfolio values holdings only at processed prices) and acks the bar. The next bar is delivered.
6. **Dashboard.** It polls `/status`, `/portfolio`, `/trades` and `/selections` every 2 seconds and renders the three sections.
7. **On any failure**, at any step, the service reports `session.failed`. Every service stops that session, and the dashboard shows the reason.

## Tests added

| Area | Tests |
|---|---|
| Shared | `FailSessionRecovererTest` (3), new `BarFeedTest` cases, `SessionFailedMessage` serialisation |
| Trading | A failed bar stops only its session; order and price publish failures; a bar slipping in at the moment of ack is not processed; external failures release held and pending bars; an unreadable bar fails its session |
| Market Data | Fetch failure, empty range, one empty ticker is fine, a session failed elsewhere stops the replay, live mode fails after 3 polls in a row |
| API & Portfolio | Status `RUNNING` → `FAILED`; first failure kept; `503` on start failure; queued order rejected after failure while completed trades are kept; `/selections` keeps stocks the latest screening dropped |
| Acceptance | `FailureAcceptanceTest`: a throwing strategy, a database failure and an unknown ticker each fail their session with the right service and reason, while a healthy session finishes |
