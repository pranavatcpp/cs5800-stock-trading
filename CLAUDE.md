# CLAUDE.md

Guidance for Claude Code when working in this repository.

## Project Context

A **Stock Trading Simulation System** helps users explore stocks and practice trading with virtual money. It uses historical and real-time market data to support long-term investing, short-term trading, and day trading. Users can test strategies, see how their portfolios respond to price changes, and compare results without risking real money.

## Application Requirements

1. Allow paper trading on historical data **without using future information** (no look-ahead bias).
2. Retrieve historical and live stock data reliably.
3. Decide when to buy, hold, or sell a stock.
4. Adjust stock selection and trading strategy based on the user's intent: long-term investing, short-term trading, or day trading.
5. Execute simulated trades using virtual money, **preventing purchases beyond available cash and sales beyond owned shares**.
6. Track and display cash, stock holdings, trade history, and profit or loss.
7. Allow users to set their starting virtual balance and select historical simulation or live paper trading.

## Use Cases

1. **Start paper trading:** Set a virtual balance and choose historical or live market data.
2. **Select trading intent:** Choose long-term investing, short-term trading, or day trading.
3. **Identify stocks:** View stocks that pass screening checks for the selected intent.
4. **Choose a strategy:** Select the algorithm used to make buy, hold, or sell decisions.
5. **Combine trading conditions:** Use AND/OR conditions to define trading rules (**Composite** pattern).
6. **Run paper trades:** Execute simulated buys and sells using a common interface for historical and live data (**Adapter** pattern).
7. **Review performance:** View cash, holdings, trade history, and profit or loss.

## Project Requirements

1. Build a **distributed application**.
2. Include:
   - a **public API** call (market data source),
   - **your own REST API**,
   - **Apache Kafka or RabbitMQ** (message broker between services).
