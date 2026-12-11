# Session 1

## prompt 1
make a claude.md file with these
Project Context: 

A Stock Trading Simulation System helps users explore stocks and practice trading with virtual money. It uses historical and real-time market data to support long-term investing, short-term trading, and day trading. Users can test strategies, see how their portfolios respond to price changes, and compare results without risking real money.

Application Requirements: 
1.	Allow paper trading on historical data without using future information.
2.	Retrieve historical and live stock data reliably.
3.	Decide when to buy, hold, or sell a stock.
4.	Adjust stock selection and trading strategy based on the user’s intent—long-term investing, short-term trading, or day trading.
5.	Execute simulated trades using virtual money, preventing purchases beyond available cash and sales beyond owned shares.
6.	Track and display cash, stock holdings, trade history, and profit or loss.
7.	Allow users to set their starting virtual balance and select historical simulation or live paper trading. 

Use Cases: 

1.	Start paper trading: Set a virtual balance and choose historical or live market data.
2.	Select trading intent: Choose long-term investing, short-term trading, or day trading.
3.	Identify stocks: View stocks that pass screening checks for the selected intent.
4.	Choose a strategy: Select the algorithm used to make buy, hold, or sell decisions.
5.	Combine trading conditions: Use AND/OR conditions to define trading rules (Composite).
6.	Run paper trades: Execute simulated buys and sells using a common interface for historical and live data (Adapter).
7.	Review performance: View cash, holdings, trade history, and profit or loss.
Project Requirements:
1.	Build a distributed application.
2.	Include a public API call, your own REST API, and Apache Kafka or RabbitMQ.

## prompt 2 

make a design patterns .md
Structural: 
1.	Adapter: convert historical and live market data into a format for the trading system to understand and use. 
2.	Composite: Treats a trading condition and a group of conditions the same way, allowing for rules like “buy when price drops and either trading value increases or momentum improves ”
Behavioral: 
1.	Strategy: Allows different buy hold and sell algorithms within a trading mode 
2.	Template: defines a consistent stock – selection workflow while allowing filtering and scoring steps to vary 
3.	Observer: notifies trading logic or portfolio when prices change, or a trade executes
4.	Command: Buy and sell requests se they can be queued executed or logged 
5.	Chain of responsibility passes stocks through screen checks, where each check can reject or pass the stock forward

## prompt 3 

lets discuss the architecture for this system, i have attached a sketch i made for high-level architecture
/Users/pranavsharma/Downloads/IMG_56FF053913AE-1.jpeg

## prompt 4

whats faster to integrate with kafka or rabbitmq?

## prompt 5 

wite architeture.md with the rabbitmq

## prompt 6 
using PlantUML make a UML class diagram for this Stock Trading Simulation   based on our requirements, distribute sytems architecture and design patterns files

## prompt 7
create seperate uml diagrams for each component cleanly so i can review it

## prompt 8 
fix these
1. after placing a trade wait for the result before processing the next bar so it knows what it owns. hold should continue normally and the result handler should still be able to run
2. screening is for finding stocks to buy. keep checking stocks we already own for sell decisions even if they no longer pass screening
3. give the portfolio price updates so it can show current holdings and profit or loss even when no trades happen
4. day trading needs intraday historical data, not just daily prices. add an interval option and check that the api supports it
update the architecture and umls to match

# Session 2

## prompt 9 
Using the UML files, architecture.md and design- pattern.md plan this application and save the plan as an md file (plan mode)

## prompt 10 
scaffold Maven modules, shared domain and infra

## prompt 11
Alpaca adapter, capabilities check, bar publisher build these 

## prompt 12
rules and strategies and screening

## prompt 13 
add the trading engine, bar/result consumers and order flow

## prompt 14
API & Portfolio: the REST API, order execution, the dashboard, Docker Compose and the acceptance tests

# Session 3 

## prompt 15
the log says PriceProcessedMessage isnt in the trusted packages. Json.java only trusts edu.stocksim.shared but the message is in edu.stocksim.shared.messages. looks like subpackages arent included automatically. fix the trusted package config and add a test through the actual spring message converter so we catch this next time

## prompt 16
add these edge case tests, keep them focused on our requirements
1. buying with exactly enough cash succeeds; buying beyond it is rejected
2. selling all owned shares succeeds; selling more than owned is rejected
3. zero or negative quantities and invalid prices are rejected
4. receiving the same order twice changes cash and holdings only once
5. HOLD continues to the next bar without waiting for a trade result
6. BUY or SELL waits for its result before processing the next bar; a rejected trade also releases it
7. owned stocks still get checked for selling after failing screening
8. duplicate or older price bars dont trigger another trade
9. insufficient history returns HOLD instead of crashing
10. portfolio value changes with prices even when no trades happen, without using future prices
11. invalid or empty rule trees and fractional periods are rejected
12. day trading with daily data is rejected

# session 4 - reactoring 

## prompt 17 
get context of the current state of the applcation using uml diagram and docs 
for rich and  high level context and then use relevent code for deeper context 

## prompt 18 
if processing a bar fails, stop that simulation and show the error instead of skipping it or leaving it stuck. and add relevent tests for it 

any error should be loud instead of silent

## prompt 19 
make the UI presentation-ready not just functional. use a clean layout with consistent spacing, readable text and clear buttons. separate setup, stock/strategy preview and results into obvious sections. show selected stocks with their selection reasons and the chosen strategy with its explanation. display portfolio totals in clear cards and holdingsor trades in readable tables. provide visible loading, error and completion feedback. remove irrelevant fields, raw JSON and confusing controls. make the demo setup work with one clik, then clearly show the next action. keep it simple—no extra pages or features.

# prompt 20 
add a read me file with proper setup instructions including but not limited to docker setup, how to get alpaca api, etc 

