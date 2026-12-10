# Design Patterns

## Structural

1. **Adapter:** Converts historical and live market data into a format the trading system can understand and use.
2. **Composite:** Treats a single trading condition and a group of conditions the same way, allowing rules like "buy when price drops **and** either trading value increases **or** momentum improves."

## Behavioral

1. **Strategy:** Allows different buy, hold, and sell algorithms within a trading mode.
2. **Template Method:** Defines a consistent stock-selection workflow while allowing the filtering and scoring steps to vary.
3. **Observer:** Notifies the trading logic or portfolio when prices change or a trade executes.
4. **Command:** Wraps buy and sell requests as objects so they can be queued, executed, or logged.
5. **Chain of Responsibility:** Passes stocks through screening checks, where each check can reject the stock or pass it forward.
