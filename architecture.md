# Architecture

Stock Trading Simulation System: a **proof of concept** for distributed paper trading, built around **7 design patterns**. Three services communicate through **RabbitMQ**. The dashboard uses our own **REST API**, and market data comes from an open **public stock API**.

## Overview

```
                                 Dashboard (UI)
                                      │ REST
                                      ▼
┌───────────────┐  REST: interval  ┌───────────────────────┐
│  Market Data  │◄─────────────────│   API & Portfolio     │──► Database
│   Service     │   supported?     │   Service             │
│  (Adapter)    │                  │ (REST API, Command,   │
└─┬──────┬───▲──┘                  │  validation, P&L)     │
  │ HTTP │   │                     └──────┬──────────▲─────┘
  ▼      │   │                            │          │
Public   │   │ session.started            │          │ trade.orders,
Stock    │   │                            │          │ price.processed,
API      │ market.bars                    │          │ screening.candidates
         ▼   │              session.started,         │
                            trade.result  ▼          │
       ┌──────────────────────────────────────────────────────┐
       │          RabbitMQ  (topic exchange: trading)         │
       └─────────────────────┬──────────────────▲─────────────┘
        market.bars,         │                  │  trade.orders, price.processed,
        session.started,     ▼                  │  screening.candidates
        trade.result   ┌─────────────────────────────┐
                       │       Trading Service       │
                       │  (Screening, Strategy,      │
                       │   Composite, Observer)      │
                       └─────────────────────────────┘
```

## Service Boundaries and Data Responsibilities

Each service owns one job and its data. No service reads another service's data directly. Everything goes through RabbitMQ, apart from two REST calls: the dashboard's calls to our API, and one interval check.

| Service | Responsibility | Owns (data) | Talks to | Patterns |
|---|---|---|---|---|
| **Market Data** | Gets prices from the public API, checks which intervals the API supports, publishes bars | API key, response cache, the API's interval limits | Public API (HTTP), RabbitMQ, small REST endpoint | Adapter |
| **Trading** | Chooses stocks to buy and decides buy, hold or sell | In-memory price history, candidates, strategy, cash and holdings view | RabbitMQ only | Template Method, Chain of Responsibility, Strategy, Composite, Observer |
| **API & Portfolio** | Our REST API; executes and records trades; values holdings at the latest processed prices | **Database:** sessions, portfolios, positions, trades; latest processed prices (in memory) | Dashboard (REST), Market Data (REST), RabbitMQ | Command, Observer |

### 1. Market Data Service
- The only service that calls the **public stock API**.
- **Adapter:** `HistoricalDataAdapter` and `LiveDataAdapter` both turn the API's raw JSON into `PriceBar` objects behind one `MarketDataSource` interface. Nothing downstream knows which mode is running.
- **Bar interval:** every session has an interval, `1m`, `5m`, `15m`, `1h` or `1d`. The adapter maps it to the API's own parameter.
- **Interval check:** `supports(interval, start, end)` answers whether the chosen API can provide that interval for that date range. It is exposed as `GET /capabilities/check`, and the API & Portfolio service calls it before it creates a session. Each adapter knows its API's limits; for example, yfinance has 1-minute data only for about the last 30 days.
- On `session.started`, it publishes the session's bars to `market.bars` for **every ticker in the session**:
  - **Historical mode:** replays the date range in time order.
  - **Live mode:** polls the API at the chosen interval and publishes each new bar.
- **Fails loudly:** if a ticker's bars cannot be fetched, or the range has no bars at all, the session fails (`session.failed`) and nothing is replayed. A ticker with no bars is not an error when other tickers have data; it is logged as a warning. In live mode, one failed poll is retried, but 3 failed polls in a row fail the session. Once a session has failed anywhere, Market Data stops publishing its bars.

### 2. Trading Service
- **Observer:** the `TradingEngine` subscribes to incoming bars through `BarFeed`.
- On `session.started`, it picks the screener for the user's intent and builds the strategy.
- **Template Method:** every screener follows the same workflow (filter → score → rank). Long-term, short-term and day-trading screeners change only the checks and the scoring.
- **Chain of Responsibility:** each stock passes through screening checks (liquidity → price range → trend). Any check can reject it.
- **Strategy:** the buy/hold/sell algorithm can be swapped. Options are moving-average crossover, momentum, or a custom rule set.
- **Composite:** every strategy is built from AND/OR rule trees, for example `AND(PriceDrop, OR(VolumeIncrease, MomentumImproves))`.
- **Only the stock whose bar arrived is evaluated.** Other stocks keep their last decision until their own next bar, so no decision is ever made on a stale price.
  - **If we own it:** apply its **sell rule**, even if it no longer passes screening.
  - **If we don't own it and it is a screening candidate:** apply its **buy rule**.
  - **Otherwise:** do nothing.

  Screening is only for finding stocks to buy, never for deciding sells.
- **Waits for trade results:** after it sends an order, the engine does not process the next bar until a `trade.result` has come back for every order it sent. It then knows exactly what it owns.
  - The bar queue delivers one bar at a time (prefetch 1, manual ack), and a bar is acknowledged only once it is fully processed. So while results are outstanding, RabbitMQ holds the next bar back.
  - `trade.result` arrives on its **own queue and consumer**, so the result handler still runs while the engine waits.
  - On a hold, no order is sent, so the bar finishes at once and the next bar arrives as normal.
- **Finishing a bar:** once a bar's results are all in, or straight away on a hold, the engine:
  1. publishes `price.processed` (ticker, time, close) for Portfolio's valuation;
  2. acknowledges the bar.

  Portfolio's prices therefore never run ahead of the bars Trading has processed.
- **Order sizing:** a buy spends a fixed fraction of cash, and a sell closes the whole position. Because the engine waits for results, its cash and holdings are always current. Portfolio is still the final check.
- **Order IDs** are built from session, ticker, bar time and side. If a bar is redelivered after a crash, the same order ID is sent again, and Portfolio does not execute it twice.
- **A failure stops the session; nothing is skipped silently.** The session fails if any of these happens:
  - a bar can't be read or processed (for example, the strategy throws);
  - an order or a price can't be published;
  - a trade result can't be applied;
  - the strategy is invalid;
  - `session.started` doesn't arrive within `ORPHAN_TIMEOUT`.

  When a session fails, its engine stops and releases any bar it is holding, so no other session is blocked. The engine is marked stopped before the bar is released, so the next bar can't reach it first. Trading publishes `session.failed` with the reason. The session's later bars are acknowledged without being processed.

### 3. API & Portfolio Service
- **Our REST API** for the dashboard, and the **only service with a database**.
- **Creating a session:** `POST /sessions` checks that the interval suits the intent and that the API supports it, then saves the session and a portfolio with the starting balance, then publishes `session.started`.
- **Command:** each `trade.orders` message becomes a `BuyOrder` or `SellOrder` object. The order is queued (RabbitMQ), executed (`OrderExecutor`), and logged (the `trades` table).
- **Validation:** a buy that costs more than the available cash, or a sell of more shares than are held, is recorded as `REJECTED`. Cash and positions never go negative.
- **One transaction per order:** the portfolio update and the trade record are saved together.
- **Duplicate orders:** if an `order_id` was already processed, the order isn't executed again; the stored result is re-sent instead, so a Trading Service that is waiting for it never gets stuck.
- **Observer:**
  - After each order, `OrderExecutor` notifies its trade observers. `TradeResultPublisher` sends `trade.result` back to the Trading Service, and `TradeLogger` writes an audit log.
  - **Price updates:** the service does **not** subscribe to `market.bars`, because its own queue could reach the last historical price while Trading is still on earlier bars. Instead, `PerformanceTracker` keeps the latest price from each `price.processed` that Trading sends.
  - `price.processed` arrives on the same queue as `trade.orders`, from the same publisher, so a bar's price always arrives after that bar's orders.
- **Realized profit and loss** is stored on the portfolio, in the same transaction as the sell. A re-sent result for a duplicate order therefore can't count it twice.
- **Holdings stay current without trades:** `GET /portfolio` values each holding at the latest processed price. It shows:
  - cash;
  - for each holding: shares, average cost, latest price, market value and unrealized profit or loss;
  - realized profit or loss;
  - total equity.
- Keeps the latest `screening.candidates` for each session, and every stock that was ever selected with its most recent score, rank and date, for the dashboard. A replay can end on a screening that selects nothing, so the latest list alone would hide the stocks that were picked and traded.
- **Session status:** each session is `RUNNING` until any service reports `session.failed`. It is then `FAILED`, with the service that failed, the reason and the time. The first failure is kept. `GET /sessions/{id}/status` returns this, and the dashboard shows a red "Simulation stopped" banner with the reason and stops polling.
  - If an order or price message still fails after its retries, the session fails instead of the message being dropped. That `session.failed` also releases the bar Trading holds while it waits for that order's result.
  - If `session.started` can't be published, the saved session is marked `FAILED` and `POST /sessions` returns `503`, instead of a session that shows as running while nothing happens.
  - An order still queued when its session fails is not executed. It is recorded as `REJECTED`, and cash and holdings stay as they were. Trades completed before the failure are kept.

## Communication Flow

```
Dashboard      API & Portfolio          RabbitMQ         Market Data          Trading
   │ POST /sessions  │                     │                  │                   │
   ├────────────────►│ GET /capabilities/check ──────────────►│ interval OK?      │
   │                 │◄───────────────────────────────────────┤ yes / no (400)    │
   │                 │ save session +      │                  │                   │
   │                 │ portfolio (balance) │                  │                   │
   │                 ├─ session.started ──►├─────────────────►│──────────────────►│ pick screener,
   │                 │                     │                  │ fetch bars        │ build strategy
   │                 │                     │◄── market.bars ──┤ (time order)      │
   │                 │                     ├─────────────────────────────────────►│ 1 bar at a time:
   │                 │                     │                  │                   │ history, screen,
   │                 │◄─ screening.cand. ──┤◄─────────────────────────────────────┤ THIS stock only:
   │                 │◄── trade.orders ────┤◄─────────────────────────────────────┤ sell rule if owned,
   │                 │ execute (1 tx)      │                  │                   │ buy rule if candidate
   │                 ├── trade.result ────►├─────────────────────────────────────►│ ...waits, bar not acked
   │                 │                     │                  │                   │ update cash/holdings
   │                 │◄─ price.processed ──┤◄─────────────────────────────────────┤ finish bar
   │                 │ (update valuation)  │                  │                   │ → ack bar → next bar
   │ GET /portfolio  │                     │                  │                   │
   ├────────────────►│ valued at latest processed prices      │                   │
```

### RabbitMQ messages

All messages go through one topic exchange, `trading`. Each consumer has its own durable queue.

| Routing key | From | To | Contents |
|---|---|---|---|
| `session.started` | API & Portfolio | Market Data, Trading | session id, mode, intent, **interval**, tickers, dates, balance, strategy + rules |
| `market.bars` | Market Data | Trading | one `PriceBar` |
| `screening.candidates` | Trading | API & Portfolio | ranked candidate stocks |
| `trade.orders` | Trading | API & Portfolio | order id, side, ticker, quantity, price |
| `price.processed` | Trading | API & Portfolio (**same queue as `trade.orders`**) | ticker, time, close of a bar Trading has finished |
| `trade.result` | API & Portfolio | Trading | order id, `FILLED` / `REJECTED`, quantity, cash after |
| `session.failed` | any service | all three (`md.failures`, `trading.failures`, `portfolio.failures`) | session id, the service that failed, reason, time |

Queue settings in the Trading Service:
- **Bar queue:** prefetch 1 and manual ack. A bar is acknowledged only after all of its orders have results.
- **Session and result queues:** separate consumers, so they are never blocked by a waiting bar.
- If a bar arrives before its session's settings, the engine waits for `session.started` before processing it.
- **Failure queue:** `trading.failures` receives `session.failed` from every service.

**Listener failures (all services):** a `@RabbitListener` that throws is retried. If it still fails, `FailSessionRecoverer` reads the message's `sessionId` and fails that session. A failing message is never dropped silently or redelivered forever.

API & Portfolio's order queue is bound to both `trade.orders` and `price.processed`. Both come from Trading, so they arrive in the order they were sent.

### REST API

**Ours (API & Portfolio):**

| Method | Path | Purpose |
|---|---|---|
| `POST` | `/sessions` | Start: `{ balance, mode, intent, interval, tickers, start_date?, end_date?, strategy, rules? }`. `400` if the interval doesn't suit the intent or the API doesn't support it. `503` if Market Data is down or the session could not be started (the session is then marked `FAILED`) |
| `GET` | `/sessions/{id}/status` | `RUNNING`, or `FAILED` with `failedBy`, `error` and `failedAt` |
| `GET` | `/sessions/{id}/candidates` | Stocks that passed the latest screening |
| `GET` | `/sessions/{id}/selections` | Every stock selected so far: `ticker`, `score`, `rank`, `asOf`, and `current` (still selected) |
| `GET` | `/sessions/{id}/portfolio` | Cash, holdings at the latest prices, realized and unrealized profit and loss, equity |
| `GET` | `/sessions/{id}/trades` | Trade history (filled and rejected) |

**Internal (Market Data):**

| Method | Path | Purpose |
|---|---|---|
| `GET` | `/capabilities/check?interval&start&end&mode` | Whether the API supports this interval and range, with a reason if not |

### Interval rules

| Intent | Allowed intervals |
|---|---|
| Long-term investing | `1d` |
| Short-term trading | `1h`, `1d` |
| Day trading | `1m`, `5m`, `15m`, `1h` (intraday only) |

## Failures Are Loud

No error is skipped silently, and no error leaves a session stuck. A service that hits an error it can't recover from does three things:
1. logs `SESSION FAILED <id> (<service>): <reason>` at ERROR;
2. publishes `session.failed`;
3. stops the session locally.

Every service listens for `session.failed`:
- **Trading** releases a bar it holds for that session and ignores the session's later bars and results.
- **Market Data** stops its replay or live polling.
- **API & Portfolio** marks the session `FAILED`, which the dashboard shows with the reason.

Other sessions keep running.

## No Look-Ahead (historical mode)

**The queue is the clock.** Market Data publishes bars in time order, and the Trading Service reads them one at a time. When it decides on bar `t`, it has never seen bar `t+1`, and it doesn't move to bar `t+1` until bar `t`'s trades are settled. Every order is priced at the close of the bar that triggered it.

Portfolio values holdings only at prices that Trading has finished processing, so the dashboard never shows a price from the simulation's future.

## Why This Architecture

- **Split along responsibilities:** getting data, making decisions, and handling money are separate concerns, so each becomes its own service. Each can be changed, tested or replaced on its own; for example, a new data provider only touches Market Data.
- **RabbitMQ between services:** services don't call each other directly, so a slow or restarting service doesn't block the others. Messages wait in durable queues.
- **Queue order gives no look-ahead for free:** an ordered queue, read one bar at a time, replaces a separate simulation clock. Holding back the bar's ack keeps the engine in step with its trade results.
- **One service owns the money:** only API & Portfolio touches the database, so the rules about cash and shares are enforced in one place, inside one transaction per trade.
- **Three services, not more:** enough to show real distribution, while staying small enough to build, test and demo as a proof of concept.

## Use Case → Where It Happens

| Use case | Where |
|---|---|
| 1. Start paper trading | `POST /sessions` → interval check → `session.started` |
| 2. Select trading intent | `intent` + `interval` fields → Trading picks the screener for that intent |
| 3. Identify stocks | Screening (Template Method + Chain of Responsibility) → `GET /candidates`, `GET /selections` |
| 4. Choose a strategy | `strategy` field → Strategy pattern |
| 5. Combine trading conditions | `rules` field → Composite rule tree |
| 6. Run paper trades | Adapter (historical or live) → engine (sell owned, buy candidates) → Command → `OrderExecutor` |
| 7. Review performance | `GET /portfolio` (valued at the latest processed prices), `GET /trades` |

## Data Model (API & Portfolio database)

- `sessions(id, mode, intent, bar_interval, tickers, strategy, rules_json, starting_balance, start_date, end_date, created_at, status, failed_by, error, failed_at)`
- `portfolios(session_id, cash, realized_pnl)`
- `positions(session_id, ticker, quantity, avg_cost)`
- `trades(trade_id, session_id, order_id UNIQUE, side, ticker, quantity, price, sim_time, status, cash_after, executed_at)`

Latest processed prices are kept in memory, and rebuilt from the next `price.processed` messages after a restart.

## Testing

- **Unit tests** (at least one per pattern, plus the key rules):
  - Adapter: raw JSON → `PriceBar` for daily and intraday data; `supports()` rejects intervals the API can't provide;
  - Chain of Responsibility: a check rejects or passes a stock;
  - Template Method: each screener ranks correctly;
  - Composite: AND/OR trees evaluate correctly;
  - Strategy: each strategy returns the right signal;
  - Command: buy and sell change cash and positions; a duplicate order ID doesn't execute twice;
  - Observer: trade and bar observers are notified;
  - engine: only the stock whose bar arrived is evaluated;
  - engine: a stock we own is checked for a sell even when it isn't a candidate;
  - engine: `price.processed` is published only after the bar's results are in;
  - engine: the next bar isn't processed until every order has a result;
  - engine: the history never contains future bars;
  - failures: a failing bar, order, price or result fails the session, releases the held bar, and leaves other sessions running.
- **Acceptance tests** (one per use case): start a historical session on a small fixed data set, then check:
  - the candidates, the trades, and the final cash and holdings;
  - buys beyond cash and sells beyond owned shares are rejected;
  - portfolio value changes as prices move even with no trades, and never uses a price Trading hasn't processed yet;
  - a day-trading session with a `1d` interval returns `400`;
  - a strategy that throws, a database that fails, or a range with no data each show `FAILED` with the reason, and no bar is left stuck.

## Simplifications (proof of concept)

- Orders fill at the close of the signal bar. A real exchange would fill at the next available price.
- No outbox pattern and no crash recovery for in-flight messages. These are future work.
- Latest processed prices for portfolio valuation are kept in memory.
- Day-trading positions aren't force-closed at the end of each day.
- All sessions share one bar queue with prefetch 1, so sessions are processed one bar at a time, one after another.
- A bar whose session the Trading Service doesn't know (for example, it restarted and lost the session) is held for up to `ORPHAN_TIMEOUT` (60 s). Then that session **fails** with that reason, so it can't block other sessions. A failed session is never resumed.
- If RabbitMQ itself is unreachable, `session.failed` can't be published. The failure is still logged at ERROR. API & Portfolio still records its own failures in the database first.
- If API & Portfolio is down, Trading waits for trade results; there is no timeout. The orders wait in a durable queue and are processed when the service is back.
- A historical replay has no end marker; the dashboard shows the final state once bars stop arriving.

## Decisions

- **Stack:** Java 21 and Spring Boot 3.5 for all three services (Spring AMQP, Spring Web, Spring Data JPA, Flyway). Maven multi-module: `shared`, `market-data-service`, `trading-service`, `api-portfolio-service`, `acceptance-tests`.
- **Public stock API:** Alpaca Market Data v2, free plan, `feed=iex`. A `fixture` source (`MARKET_DATA_SOURCE=fixture`) serves fixed demo bars for AAA, BBB, CCC and DDD in 2024 without API keys.
- **Database:** PostgreSQL 16. The `interval` column is named `bar_interval`, because `interval` is an SQL keyword.
- **Dashboard:** a static HTML/JS page served by API & Portfolio at `/`, in three sections: **Set up** (with a one-click demo setup using the fixture stocks), **Stocks & strategy** (the strategy and its buy/sell rules in plain words, and each selected stock with why it was selected), and **Results** (progress, totals, holdings and trades). It shows loading, error, failed and complete states. A historical replay counts as complete once no new prices arrive for about 8 seconds.
- **Deployment:** Docker Compose with the 3 services, RabbitMQ and PostgreSQL.

## Running

```
cp .env.example .env        # add Alpaca keys, or set MARKET_DATA_SOURCE=fixture
docker compose up --build   # dashboard: http://localhost:8080, RabbitMQ UI: http://localhost:15672
mvn verify                  # unit + acceptance tests (PostgreSQL tests run only if Docker is available)
```
