# Plan: Build the Stock Trading Simulation System (PoC)

## Context
The design is finished. [architecture.md](architecture.md), [design-patterns.md](design-patterns.md) and the UML ([uml/class-diagram.puml](uml/class-diagram.puml) plus `uml/components/parts/*.iuml`) describe 3 services, RabbitMQ, 7 patterns, a REST API and a public market-data API. No code exists yet. This plan turns that design into a working, tested, Docker Compose deployable system. The open decisions in architecture.md are now settled:
- **Stack:** Java 21 + Spring Boot 3 (Spring AMQP, Spring Web, Spring Data JPA), Maven multi-module, JUnit 5 + Testcontainers.
- **Public API:** Alpaca Market Data v2 (free plan, `feed=iex`).
- **Dashboard:** a static HTML/JS page served by API & Portfolio.
- **DB:** PostgreSQL 16.

The UML class and method names are the contract. Implement them exactly. Any addition is listed under "Design gaps" and reflected back into the UML.

## Repository layout
```
pom.xml                         (parent: Java 21, Spring Boot BOM)
shared/                         (plain jar: parts/shared.iuml)
market-data-service/            (Spring Boot app, port 8081)
trading-service/                (Spring Boot app, no web server)
api-portfolio-service/          (Spring Boot app, port 8080, dashboard at /)
docker-compose.yml              (rabbitmq:3-management, postgres:16, 3 services)
.env.example                    (ALPACA_KEY_ID, ALPACA_SECRET_KEY)
```
Base package `edu.stocksim.<module>`, with subpackages that mirror the UML packages (`screening`, `engine`, `rules`, ...).

## Module plan (UML → code)

### 1. `shared` (parts/shared.iuml)
- Enums `TradingMode`, `TradingIntent`, `BarInterval` (with `isIntraday()` and `allowedFor(intent)` for the interval rules table), `Signal`, `OrderSide`, `TradeStatus`.
- Records `PriceBar`, `Trade`, `SessionConfig`, `RuleSpec` (JSON tree: `{type: AND|OR|PRICE_DROP|..., params, children}`).
- Message DTOs: `BarMessage{sessionId, bar}`, `OrderMessage{orderId, sessionId, side, ticker, qty, price, simTime}`, `PriceProcessedMessage{sessionId, ticker, time, close}`, `CandidatesMessage`, `TradeResultMessage`.
- `MessagePublisher` and `RabbitMqPublisher` (wraps `RabbitTemplate`, exchange `trading`, Jackson JSON converter).
- `RabbitTopology` constants: the exchange, the 6 routing keys and the queue names.
- Observer: `BarObserver`, `TradeObserver`, and `BarFeed` (the Subject).
  - `BarFeed` stores the current **`Channel` and the delivery tag**, because the ack must go to the bars container's channel even when the results thread calls `release()`.
  - **Only `BarFeed` acks, and only once per bar.** After notifying observers it acks unless `held` is set. `release()` acks only if `held` is true, then clears it. So on a HOLD, `finishBar()` → `release()` does nothing, and the bar is never acked twice (a second ack gives PRECONDITION_FAILED and closes the channel).

### 2. `market-data-service` (parts/market-data.iuml), Adapter
- `PublicStockApiClient` (Adaptee) uses `RestClient` against `https://data.alpaca.markets/v2/stocks/{sym}/bars` with the `APCA-API-KEY-ID`/`APCA-API-SECRET-KEY` headers. It follows `next_page_token` to get past the 1000-bar limit. `fetchLatest` calls `/bars/latest`.
- `HistoricalDataAdapter` and `LiveDataAdapter` implement `MarketDataSource`:
  - `toApiInterval`: 1m→`1Min`, 5m→`5Min`, 15m→`15Min`, 1h→`1Hour`, 1d→`1Day`.
  - `toPriceBar`: maps Alpaca `t,o,h,l,c,v`.
  - `supports()`: historical rejects ranges that end in the future or have start ≥ end. Live accepts every interval. Each check returns a `SupportCheck` with a reason.
- `CapabilitiesController`: `GET /capabilities/check?interval&start&end&mode`.
- `MarketDataPublisher`: `@RabbitListener` on `md.session` (bound to `session.started`).
  - `replay()` fetches every ticker, **merges all bars and sorts them by (time, ticker)**, then publishes each one as a `BarMessage` to `market.bars`.
  - `streamLive()` uses a scheduled task per session that polls `getLatest` once per interval and publishes only bars it has not sent before.

### 3. `trading-service` (screening, engine, rules)
- **Rules (Composite):**
  - `TradingCondition`, `CompositeCondition`, `AndCondition`/`OrCondition`, and the leaves `PriceDropCondition`, `VolumeIncreaseCondition`, `MomentumImprovesCondition`.
  - `RuleFactory.fromSpec(RuleSpec)` builds the tree.
- **Engine context:**
  - `PriceHistory` stores only bars already received.
  - `MarketContext` provides `current()`, `sma()` and `momentum()`, computed only from those bars.
- **Strategy:**
  - `TradingStrategy` and `RuleBasedStrategy.decide()`, with the owned→sell and else→buy logic from the UML note.
  - `MovingAverageCrossoverStrategy`, `MomentumStrategy` and `CustomRuleStrategy` each build their buy and sell rule trees.
  - A `StrategyFactory` maps `strategyName` plus `rules` to a strategy.
- **Screening:**
  - Template Method: `StockScreener.screen()` is `final` and runs filter → score → rank. `LongTermScreener`, `ShortTermScreener` and `DayTradingScreener` override `buildChain()` and `score()`.
  - Chain of Responsibility: `ScreenCheck` with `LiquidityCheck` → `PriceRangeCheck` → `TrendCheck`. Each screener uses its own thresholds.
- **`TradingEngine`** (Observer): one instance per session, held in a `TradingEngineRegistry` keyed by `sessionId`. It follows the TradingEngine note exactly:
  - `onBar`: add the bar to history, rescreen every N bars and publish `screening.candidates`, then evaluate **only** this bar's ticker.
  - If the signal is BUY or SELL: size the order (`buyFraction × cash / price`, or the whole position) and use orderId `session|ticker|barTime|side`. **Do these steps in this order:** add the id to `awaitingResults`, call `feed.hold()`, then publish `trade.orders`. A fast `trade.result` then always finds its id.
  - **Thread safety:** the bars thread and the results thread both change engine state, so `onBar`, `onTradeResult` and `finishBar` are `synchronized` on the engine.
  - `onTradeResult`: ignore unknown ids, update cash and positions, and call `finishBar()` when `awaitingResults` is empty.
  - `finishBar()`: publish `price.processed`, then `feed.release()`.
- **Listener containers** (Spring AMQP, `AcknowledgeMode.MANUAL`):
  - `trading.bars` has prefetch 1 and concurrency 1. `BarFeed` handles it; the listener returns without acking.
  - `trading.results` is a **separate container** and never blocks.
  - `trading.session` is a separate container. A bar for a session that is not known yet is held. It is not acked until `session.started` arrives, and then it is replayed into the new engine.

### 4. `api-portfolio-service` (parts/portfolio.iuml), REST + Command + Observer
- JPA entities and Flyway migration `V1__init.sql` match the data model in architecture.md (`trades.order_id UNIQUE`). `PortfolioRepository` and `TradeRepository` are adapters over Spring Data repositories.
- **Creating a session:**
  - `SessionController` serves the 4 endpoints.
  - `SessionService.start()` runs `validateInterval`: `BarInterval.allowedFor(intent)` first, then `MarketDataClient.check()` over REST. It returns `400` with a reason on failure.
  - It saves the session and its portfolio, then publishes `session.started`.
- **Command:**
  - `OrderCommand`, `TradeOrder`, `BuyOrder` and `SellOrder`. `execute(Portfolio)` returns a FILLED or REJECTED `Trade`.
  - `Portfolio` (Receiver) has `canBuy`/`canSell`/`buy` (weighted average cost)/`sell` (adds to `realizedPnl`).
  - `OrderExecutor` (Invoker + Subject) listens on `portfolio.orders`, which is bound to **both** `trade.orders` and `price.processed`, with concurrency 1 so messages stay in order. It dispatches on message type.
  - `execute()`: `@Transactional`. `findByOrderId` → if found, re-notify with the stored trade. Otherwise run the command and save the portfolio and trade together. Observers are notified **after commit**, through `TransactionSynchronization`.
- **Observers:**
  - `TradeResultPublisher` publishes `trade.result`.
  - `TradeLogger` writes an SLF4J audit log.
- **Valuation and candidates:**
  - `PerformanceTracker` keeps `latestPrices` keyed by `(sessionId, ticker)`. `report()` builds `PortfolioView`: cash; per holding shares, avg cost, latest price, market value and unrealized P&L; realized P&L; equity.
  - `CandidateStore` listens on `portfolio.candidates`.
- **Dashboard:** `src/main/resources/static/index.html` + `app.js`.
  - A form for balance, mode, intent, interval, tickers, dates, strategy and an optional rules JSON.
  - Tables for candidates, portfolio and trades, refreshed every 2 seconds.

## Design gaps to resolve while building (small additions; update the UML to match)
1. `market.bars` needs a `sessionId`, so it carries a `BarMessage{sessionId, bar}` envelope. Other messages carry a `sessionId` too.
2. `TradingEngine` exists per session, so add `TradingEngineRegistry`. Because the bar queue is shared with prefetch 1, sessions are processed one after another. That is acceptable for the PoC; add it to Simplifications.
3. MA-crossover and momentum sells need leaves beyond the three in the UML. Add `SmaCrossCondition(short, long, above|below)` and `MomentumBelowCondition(period)`.
4. `PerformanceTracker.latestPrices` should be keyed per session, not per ticker only.
5. Historical replay has no end marker. That is acceptable: the dashboard just shows the final state once the bars stop.

## Verification
- `mvn verify`: all unit tests, then the Testcontainers acceptance tests (Docker must be running).
- `docker compose up --build` with `.env` holding the Alpaca keys. Then:
  - Open `http://localhost:8080`. Start a historical, long-term, `1d` session on AAPL, MSFT and NVDA for 2024. Watch candidates, trades and equity fill in.
  - `curl -X POST localhost:8080/sessions` with day trading + `1d`: expect `400`.
  - Start a live day-trading `1m` session during market hours. Bars and the valuation should update every minute.
  - The RabbitMQ management UI (`localhost:15672`) shows the 6 queues and an unacked bar while orders are outstanding.
