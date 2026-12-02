"""技術指標（全部只用當天以前的資料，沒有偷看未來）。定義與 App 的 Indicators.kt 一致。"""
import numpy as np
import pandas as pd


def sma(x, n):
    return pd.Series(x).rolling(n).mean().to_numpy()


def ema(x, n):
    return pd.Series(x).ewm(span=n, adjust=False).mean().to_numpy()


def kd(h, l, c, n=9):
    """台灣常用 KD(9,3,3)：RSV 以 1/3 平滑成 K，K 再平滑成 D，起始值 50"""
    hh = pd.Series(h).rolling(n).max().to_numpy()
    ll = pd.Series(l).rolling(n).min().to_numpy()
    rsv = np.where(hh > ll, (c - ll) / np.where(hh > ll, hh - ll, 1) * 100, 50.0)
    k = np.full(len(c), np.nan); d = np.full(len(c), np.nan)
    pk = pd_ = 50.0
    for i in range(len(c)):
        if np.isnan(hh[i]):
            continue
        pk = pk * 2 / 3 + rsv[i] / 3
        pd_ = pd_ * 2 / 3 + pk / 3
        k[i], d[i] = pk, pd_
    return k, d


def macd(c, f=12, s=26, sig=9):
    dif = ema(c, f) - ema(c, s)
    dea = ema(dif, sig)
    return dif, dea


def rsi(c, n=14):
    """Wilder RSI"""
    d = np.diff(c, prepend=np.nan)
    up = pd.Series(np.where(d > 0, d, 0.0)).ewm(alpha=1 / n, adjust=False).mean()
    dn = pd.Series(np.where(d < 0, -d, 0.0)).ewm(alpha=1 / n, adjust=False).mean()
    r = (100 - 100 / (1 + up / dn.replace(0, np.nan))).fillna(100).to_numpy().copy()
    r[:n] = np.nan
    return r


def boll(c, n=20, k=2.0):
    s = pd.Series(c)
    m = s.rolling(n).mean(); sd = s.rolling(n).std(ddof=0)
    return (m - k * sd).to_numpy(), m.to_numpy(), (m + k * sd).to_numpy()


def swings(h, l, k):
    """回傳 (是否擺動高點, 是否擺動低點)，與 Patterns.kt 的 swingHighs/swingLows 同定義。
    第 i 根要等到第 i+k 根收盤才確認，使用時必須限制 i <= t-k。"""
    n = len(h)
    sh = np.zeros(n, bool); sl = np.zeros(n, bool)
    for i in range(k, n - k):
        wh = h[i - k:i + k + 1]; wl = l[i - k:i + k + 1]
        sh[i] = h[i] >= wh.max() and (h[i - k:i] < h[i]).all()
        sl[i] = l[i] <= wl.min() and (l[i - k:i] > l[i]).all()
    return sh, sl
