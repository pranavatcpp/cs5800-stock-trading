#!/usr/bin/env python3
"""Generates the deterministic fixture market data (Alpaca bar JSON) used by the
'fixture' market-data source and the acceptance tests. Re-run to regenerate:

    python3 scripts/generate_fixtures.py

Tickers (all fictional):
  AAA  liquid, rising with ~40-day swings      -> crossovers, passes screening
  BBB  liquid, oscillating with a slow decline -> mixed signals
  CCC  rising but illiquid (~8k shares/day)    -> never passes the liquidity check
  DDD  liquid but a penny stock (< $5)         -> never passes the price-range check
"""
import datetime as dt
import json
import math
import pathlib

OUT = pathlib.Path(__file__).resolve().parent.parent / "market-data-service/src/main/resources/fixtures"


class Lcg:
    """Tiny deterministic random generator, so the data never changes between runs."""

    def __init__(self, seed):
        self.state = seed

    def uniform(self):
        self.state = (1103515245 * self.state + 12345) % (2 ** 31)
        return self.state / 2 ** 31 - 0.5   # [-0.5, 0.5)


def business_days(start, end):
    d = start
    while d <= end:
        if d.weekday() < 5:
            yield d
        d += dt.timedelta(days=1)


def bar(t, close, prev_close, volume, rnd):
    o = prev_close
    hi = max(o, close) * (1 + 0.004 + abs(rnd.uniform()) * 0.01)
    lo = min(o, close) * (1 - 0.004 - abs(rnd.uniform()) * 0.01)
    return {"t": t, "o": round(o, 4), "h": round(hi, 4), "l": round(lo, 4), "c": round(close, 4),
            "v": int(volume), "n": int(volume / 100), "vw": round((hi + lo + close) / 3, 4)}


PRICE = {
    "AAA": lambda i, r: 100 * (1 + 0.0015 * i) + 8 * math.sin(2 * math.pi * i / 40) + 1.5 * r.uniform(),
    "BBB": lambda i, r: 80 + 10 * math.sin(2 * math.pi * i / 30 + 1) - 0.03 * i + 1.2 * r.uniform(),
    "CCC": lambda i, r: 30 + 0.1 * i + 0.5 * r.uniform(),
    "DDD": lambda i, r: 2.5 + 0.004 * i + 0.05 * r.uniform(),
}
VOLUME = {"AAA": 1_200_000, "BBB": 900_000, "CCC": 8_000, "DDD": 2_000_000}


def write(symbol, timeframe, bars):
    path = OUT / f"{symbol}-{timeframe}.json"
    path.write_text(json.dumps({"bars": bars, "symbol": symbol, "next_page_token": None}, indent=0) + "\n")
    print(f"{path.name}: {len(bars)} bars")


def daily(symbol, seed):
    rnd = Lcg(seed)
    bars, prev = [], None
    days = list(business_days(dt.date(2024, 1, 2), dt.date(2024, 12, 31)))
    for i, d in enumerate(days):
        close = PRICE[symbol](i, rnd)
        prev = close if prev is None else prev
        vol = VOLUME[symbol] * (1 + 0.6 * rnd.uniform())
        bars.append(bar(f"{d.isoformat()}T05:00:00Z", close, prev, vol, rnd))
        prev = close
    write(symbol, "1Day", bars)


def intraday(symbol, seed):
    """5-minute bars for one trading week (09:30-16:00 ET = 14:30-21:00 UTC in March, pre-DST)."""
    rnd = Lcg(seed)
    bars, prev, i = [], None, 0
    for d in business_days(dt.date(2024, 3, 4), dt.date(2024, 3, 8)):
        start = dt.datetime(d.year, d.month, d.day, 14, 30)
        for k in range(78):
            t = start + dt.timedelta(minutes=5 * k)
            close = PRICE[symbol](i / 8, rnd)
            prev = close if prev is None else prev
            vol = VOLUME[symbol] / 78 * (1 + 0.8 * rnd.uniform())
            bars.append(bar(t.strftime("%Y-%m-%dT%H:%M:%SZ"), close, prev, vol, rnd))
            prev, i = close, i + 1
    write(symbol, "5Min", bars)


if __name__ == "__main__":
    OUT.mkdir(parents=True, exist_ok=True)
    for n, s in enumerate(["AAA", "BBB", "CCC", "DDD"]):
        daily(s, 1000 + n)
    for n, s in enumerate(["AAA", "BBB"]):
        intraday(s, 2000 + n)
