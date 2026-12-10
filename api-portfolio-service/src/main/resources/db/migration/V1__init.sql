-- API & Portfolio database (architecture.md, "Data Model").
-- "interval" is a SQL keyword, so the column is bar_interval.

CREATE TABLE sessions (
    id               VARCHAR(64)   PRIMARY KEY,
    mode             VARCHAR(16)   NOT NULL,
    intent           VARCHAR(16)   NOT NULL,
    bar_interval     VARCHAR(16)   NOT NULL,
    tickers          VARCHAR(1000) NOT NULL,
    strategy         VARCHAR(64)   NOT NULL,
    rules_json       VARCHAR(10000),
    starting_balance DOUBLE PRECISION NOT NULL,
    start_date       TIMESTAMP WITH TIME ZONE,
    end_date         TIMESTAMP WITH TIME ZONE,
    created_at       TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE portfolios (
    session_id   VARCHAR(64) PRIMARY KEY REFERENCES sessions (id),
    cash         DOUBLE PRECISION NOT NULL CHECK (cash >= 0),
    realized_pnl DOUBLE PRECISION NOT NULL
);

CREATE TABLE positions (
    session_id VARCHAR(64) NOT NULL REFERENCES portfolios (session_id),
    ticker     VARCHAR(16) NOT NULL,
    quantity   INTEGER     NOT NULL CHECK (quantity > 0),
    avg_cost   DOUBLE PRECISION NOT NULL,
    PRIMARY KEY (session_id, ticker)
);

CREATE TABLE trades (
    trade_id    VARCHAR(64)  PRIMARY KEY,
    session_id  VARCHAR(64)  NOT NULL REFERENCES sessions (id),
    order_id    VARCHAR(255) NOT NULL UNIQUE,
    side        VARCHAR(8)   NOT NULL,
    ticker      VARCHAR(16)  NOT NULL,
    quantity    INTEGER      NOT NULL,
    price       DOUBLE PRECISION NOT NULL,
    sim_time    TIMESTAMP WITH TIME ZONE,
    status      VARCHAR(16)  NOT NULL,
    cash_after  DOUBLE PRECISION NOT NULL,
    executed_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX trades_session_idx ON trades (session_id, sim_time);
