# Stock Trading Simulator: Distributed Application

Final project, **Part 2: Distributed Application**, for Advanced Software Engineering (CS 5800).

A paper-trading simulator: practise trading stocks with virtual money on historical or live market data, without risking real money. It is built as three Spring Boot services that talk through **RabbitMQ**, with market data from the public **Alpaca Market Data API** and a dashboard on **our own REST API**.

## About the application

- Start a simulation with a virtual starting balance, on a **historical replay** or **live** market data.
- Pick a trading intent (**long-term investing**, **short-term trading** or **day trading**) and the tickers to consider.
- The simulator **screens** the tickers and shows which ones were selected and why.
- A **strategy** decides when to buy, hold or sell: moving-average crossover, momentum, or your own rules combined with AND / OR.
- Trades execute with virtual money and never spend more cash, or sell more shares, than you have.
- Decisions only use prices up to the current bar, so there is no look-ahead bias.
- The dashboard shows cash, holdings, trade history, and profit or loss. If anything goes wrong, the simulation stops and shows the reason.

## Architecture at a glance

```
 Browser ──REST──▶ API & Portfolio ──REST (interval check)──▶ Market Data ──HTTPS──▶ Alpaca (public API)
                        │  ▲                                      │
                        ▼  │            RabbitMQ (topic exchange "trading")
                   PostgreSQL   ◀── trade.result, price.processed, screening.candidates ── Trading
                                 ── session.started, trade.orders ──▶                ◀── market.bars ── Market Data
```

| Service | Port | Job |
|---|---|---|
| `api-portfolio-service` | 8080 | Our REST API and the dashboard; executes trades and stores sessions, portfolios and trades in PostgreSQL |
| `market-data-service` | 8081 | Fetches bars from Alpaca (or the demo fixtures) and publishes them one at a time |
| `trading-service` | none | Screens stocks and runs the strategy; sends buy and sell orders |
| RabbitMQ | 5672, 15672 | Message broker between the services |
| PostgreSQL | 5432 | Database, owned by API & Portfolio only |

The full design, message flow and data responsibilities are in [architecture.md](architecture.md).

## Documentation

| Document | Contents |
|---|---|
| [CLAUDE.md](CLAUDE.md) | Project context, requirements and use cases |
| [architecture.md](architecture.md) | Services, communication flow, data responsibilities, failures, REST API, decisions |
| [design-patterns.md](design-patterns.md) | The design patterns used and why each fits |
| [plan.md](plan.md) | The build plan |
| [refactoring.md](refactoring.md) | Refactoring summary: before, after, and the design benefit |
| [uml/](uml/) | UML class diagrams per service, as PlantUML sources with PNG and SVG renders |
| [prompts.md](prompts.md) | Prompts and AI-assisted instructions used during development |

## Design patterns

| Pattern | Where | Why |
|---|---|---|
| Adapter | `HistoricalDataAdapter`, `LiveDataAdapter` (`MarketDataSource`) | Historical and live data look the same to the rest of the system |
| Composite | `trading-service` `rules/` | One condition and an AND/OR group of conditions are used the same way |
| Strategy | `trading-service` `engine/` | Swappable buy/hold/sell algorithms |
| Template Method | `StockScreener` | A fixed filter → score → rank workflow with intent-specific steps |
| Chain of Responsibility | `ScreenCheck` and its checks | Each screening check rejects a stock or passes it on |
| Observer | `BarFeed`, price and trade listeners | Trading and Portfolio react when a price arrives or a trade executes |
| Command | `OrderCommand`, `TradeOrder`, `OrderExecutor` | Buy and sell requests are objects that can be queued, executed and logged |

---

## Setup

### 1. Prerequisites

| Tool | Version | Needed for |
|---|---|---|
| [Docker Desktop](https://www.docker.com/products/docker-desktop/) | recent, with Docker Compose v2 | Running the whole app (required) |
| Java (JDK) | 21 | Only for running tests or the services outside Docker |
| Maven | 3.9+ | Only for running tests or the services outside Docker |
| An Alpaca account | free | Real market data (optional: a demo mode needs no account) |

Check Docker is running:

```bash
docker --version
docker compose version
```

### 2. Get the code

```bash
git clone https://github.com/pranavatcpp/cs5800-stock-trading.git
cd cs5800-stock-trading
```

### 3. Get free Alpaca API keys

The app reads stock prices from the [Alpaca Market Data API](https://docs.alpaca.markets/docs/about-market-data-api). The free plan is enough. No money and no identity check are needed for paper trading.

1. Go to **https://alpaca.markets** and click **Sign Up**. On the "Alpaca has an API for you" page, choose **"Stock trading for individuals and business accounts"**.
2. Confirm your email and log in at **https://app.alpaca.markets**.
3. At the top left, make sure the account switcher says **Paper Trading**. You don't need to open a live account.
4. On the Home page, find the **API Keys** box on the right and click **Generate New Keys**.
5. Copy the **Key** and the **Secret**. The secret is shown only once; if you lose it, generate new keys.

> The **Endpoint** shown in that box (`paper-api.alpaca.markets`) is for trading and is **not** used here. The app uses the market data endpoint `https://data.alpaca.markets`, which is already configured.

Optional check that your keys work (replace the two values):

```bash
curl -H "APCA-API-KEY-ID: YOUR_KEY" -H "APCA-API-SECRET-KEY: YOUR_SECRET" \
  "https://data.alpaca.markets/v2/stocks/AAPL/bars?timeframe=1Day&start=2024-01-02T00:00:00Z&end=2024-01-05T00:00:00Z&feed=iex"
```

A JSON list of `bars` means the keys work. `403` or `401` means the key or secret is wrong.

### 4. Configure `.env`

```bash
cp .env.example .env
```

Open `.env` and fill in your keys:

```properties
MARKET_DATA_SOURCE=alpaca
ALPACA_KEY_ID=your key
ALPACA_SECRET_KEY=your secret
ALPACA_FEED=iex
```

`.env` is git-ignored, so your keys are never committed. Don't put them anywhere else.

**No Alpaca account?** Set `MARKET_DATA_SOURCE=fixture` instead. The app then uses built-in demo prices for four made-up stocks, **AAA, BBB, CCC and DDD**, in 2024 (daily bars; AAA and BBB also have 5-minute bars). Real tickers such as AAPL don't work in this mode.

### 5. Start everything with Docker

```bash
docker compose up --build
```

The first build downloads Maven dependencies and takes a few minutes. Later starts are much faster. Add `-d` to run it in the background.

When it's up:

| What | Address |
|---|---|
| **Dashboard** | http://localhost:8080 |
| RabbitMQ management UI | http://localhost:15672 (user `guest`, password `guest`) |
| Market Data service | http://localhost:8081 |
| PostgreSQL | `localhost:5432`, database `stocksim`, user `stocksim`, password `stocksim` |

Check that all five containers are running:

```bash
docker compose ps
```

### 6. Run a simulation

1. Open **http://localhost:8080**.
2. **Set up:** enter a starting balance, choose **Historical replay**, a date range, an intent, a strategy and some tickers (for example `AAPL, MSFT, NVDA`, 2024-01-01 to 2024-12-31).
   - In fixture mode, click **Load demo setup** instead. It fills in everything for the demo stocks.
3. Click **Start simulation**.
4. **Stocks & strategy** explains the strategy's buy and sell rules, and lists each selected stock with why it was selected.
5. **Results** shows progress, total value, return, cash, profit and loss, holdings and every trade. A year of daily bars replays in a few seconds and then shows **Simulation complete**.

Allowed bar sizes per intent:

| Intent | Bar sizes |
|---|---|
| Long-term investing | daily |
| Short-term trading | hourly, daily |
| Day trading | 1, 5 and 15 minutes, hourly |

**Live paper trading** polls Alpaca for new bars while the market is open (US market hours). Outside those hours it waits for new data.

### 7. Stop or reset

```bash
docker compose down        # stop; keeps the database
docker compose down -v     # stop and delete all saved sessions and trades
```

---

## Running the tests

The project has unit tests in every module and end-to-end acceptance tests in `acceptance-tests/`.

```bash
mvn verify
```

The tests use an in-memory broker and H2, so they need **no** Alpaca keys and no running RabbitMQ. The PostgreSQL repository tests use Testcontainers and run only when Docker is available; they're skipped otherwise.

Run one module's tests:

```bash
mvn -pl trading-service -am test
```

## Running the services without Docker (optional)

Useful for debugging a single service in an IDE. Start only RabbitMQ and PostgreSQL in Docker, then run the three services on your machine:

```bash
docker compose up -d rabbitmq postgres
mvn -DskipTests package

# in three terminals, from the project root (load your .env first: set -a; . ./.env; set +a)
java -jar market-data-service/target/market-data-service-0.1.0-SNAPSHOT-exec.jar
java -jar trading-service/target/trading-service-0.1.0-SNAPSHOT-exec.jar
java -jar api-portfolio-service/target/api-portfolio-service-0.1.0-SNAPSHOT-exec.jar
```

The defaults point at `localhost` for RabbitMQ, PostgreSQL and the Market Data service, so nothing else needs configuring. After changing the dashboard files in `api-portfolio-service/src/main/resources/static/`, rebuild and restart API & Portfolio.

## Configuration

All settings are environment variables, read from `.env` by Docker Compose.

| Variable | Default | Meaning |
|---|---|---|
| `MARKET_DATA_SOURCE` | `alpaca` | `alpaca` for real data, `fixture` for the built-in demo stocks |
| `ALPACA_KEY_ID`, `ALPACA_SECRET_KEY` | empty | Your Alpaca keys (needed for `alpaca`) |
| `ALPACA_FEED` | `iex` | Alpaca data feed; `iex` is the one the free plan allows |
| `BUY_FRACTION` | `0.2` | Share of available cash spent on each buy |
| `RESCREEN_EVERY` | `5` | Re-run screening every N bars |
| `ORPHAN_TIMEOUT` | `60s` | How long Trading waits for an unknown session before failing it |
| `POSTGRES_DB`, `POSTGRES_USER`, `POSTGRES_PASSWORD` | `stocksim` | Database settings |

## REST API

Served by API & Portfolio on port 8080. The dashboard uses only these endpoints.

| Method | Path | Returns |
|---|---|---|
| `POST` | `/sessions` | `201` with `{"sessionId": ...}`; `400` if the setup is invalid; `503` if the simulation can't start |
| `GET` | `/sessions/{id}` | The session's settings |
| `GET` | `/sessions/{id}/status` | `RUNNING`, or `FAILED` with which service failed, why and when |
| `GET` | `/sessions/{id}/portfolio` | Cash, holdings, profit and loss, total value |
| `GET` | `/sessions/{id}/trades` | Every trade, oldest first |
| `GET` | `/sessions/{id}/candidates` | Stocks that passed the latest screening |
| `GET` | `/sessions/{id}/selections` | Every stock selected so far, with its latest score and date |

Example:

```bash
curl -X POST http://localhost:8080/sessions -H "Content-Type: application/json" -d '{
  "balance": 100000, "mode": "HISTORICAL", "intent": "SHORT_TERM", "interval": "1d",
  "tickers": ["AAPL", "MSFT", "NVDA"], "strategy": "momentum",
  "start_date": "2024-01-01T00:00:00Z", "end_date": "2024-12-31T23:59:59Z"
}'
```

## Troubleshooting

| Problem | Fix |
|---|---|
| `port is already allocated` when starting | Another program uses 8080, 8081, 5432, 5672 or 15672 (often a local RabbitMQ or PostgreSQL). Stop it, or change the left-hand port numbers under `ports:` in `docker-compose.yml`. |
| "no 1d market data for [AAPL, …]" | In fixture mode only AAA–DDD exist: use **Load demo setup**, or switch to `MARKET_DATA_SOURCE=alpaca` with keys. In Alpaca mode, check the tickers and that the dates are in the past. |
| "could not fetch … 1d bars" with 401/403 | The Alpaca keys are missing or wrong. Check `.env`, then run `docker compose up -d --force-recreate market-data`. |
| Changed `.env` but nothing changed | Containers read `.env` when they're created: `docker compose up -d --force-recreate`. |
| The page looks old or buttons don't respond | Hard-refresh the browser (Cmd + Shift + R on macOS, Ctrl + Shift + R on Windows). |
| A simulation shows **Stopped: error** | The red banner shows which service failed and why. Fix the cause and start a new simulation; failed ones don't resume. |
| See what a service is doing | `docker compose logs -f market-data` (or `trading`, `api-portfolio`). |

## Project layout

```
shared/                 Messages, domain types, RabbitMQ topology, failure reporting (used by all services)
market-data-service/    Alpaca client, demo fixtures, historical replay and live polling
trading-service/        Screening, strategies, AND/OR rules, trading engine
api-portfolio-service/  REST API, order execution, portfolio, database migrations, dashboard (static/)
acceptance-tests/       End-to-end use-case and failure tests across all services
uml/                    PlantUML diagrams and renders
scripts/                Fixture data generator
```
