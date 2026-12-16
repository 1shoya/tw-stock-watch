"""整理 pattern_check.py 的結果 → results_patterns/summary.md、app.json（App 用的有效期與統計）"""
import json, os
import numpy as np
import pandas as pd

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, "results_patterns")
SPLIT = "2017-01-01"
NAMES = {"wbottom": "W底", "cup": "杯柄", "triangle": "三角收斂（向上）", "mtop": "M頭（做空）"}
SLN = {"pattern": "型態停損", "pivot3": "關鍵價-3%", "pct8": "進場-8%", "pct15": "進場-15%"}


def pct(x):
    return "—" if x is None or (isinstance(x, float) and np.isnan(x)) else f"{x * 100:.0f}%"


def sp(x):
    return f"{x * 100:+.1f}%"


def tpn(f):
    return "不設" if f is None or f != f else ("目標價" if f == 1.0 else f"關鍵價＋高度×{f}")


def main():
    raw = pd.read_pickle(os.path.join(OUT, "rows.pkl"))
    rows, V = raw["rows"], raw["variants"]
    df = pd.DataFrame([{k: v for k, v in r.items() if k != "res"} for r in rows])
    R = np.vstack([r["res"] for r in rows])
    df["is_"] = df["date"] < SPLIT
    L = []
    app = {}
    L.append("# 型態雷達驗證（關鍵價、目標價、停損停利、有效期）\n")
    L.append(f"資料：2007-01-01～{df['date'].max()} 全上市櫃（{df['code'].nunique()} 檔，排除已下市，有存活者偏差、結果偏樂觀），還原權息日K，"
             "含手續費與證交稅。訊號＝收盤第一次突破關鍵價，隔天開盤進場。前段 2007～2016 用來挑規則，後段 2017～ 為樣本外驗證。\n")
    for pat in ["wbottom", "cup", "triangle", "mtop"]:
        m = (df["pat"] == pat).to_numpy()
        d = df[m]
        if not len(d):
            continue
        Rm = R[m]
        L.append(f"\n## {NAMES[pat]}（{len(d)} 次訊號）\n")
        # ---- 目標價達成 ----
        full = d[d["full"]]
        hit_first = full["t2tgt"].notna() & (full["t2stop"].isna() | (full["t2tgt"] < full["t2stop"]))
        stop_first = full["t2stop"].notna() & (full["t2tgt"].isna() | (full["t2stop"] <= full["t2tgt"]))
        days = full.loc[hit_first, "t2tgt"].astype(float)
        q = days.quantile([0.5, 0.75, 0.9]).to_dict() if len(days) else {}
        # 有效期：過了第 W 天還沒達標，之後（250 日內、先於停損）再達標的機率
        cond = []
        for W in (10, 20, 30, 40, 60, 90, 120):
            alive = full[(full["t2tgt"].isna() | (full["t2tgt"] > W)) & (full["t2stop"].isna() | (full["t2stop"] > W))]
            later = alive["t2tgt"].notna() & (alive["t2stop"].isna() | (alive["t2tgt"] < alive["t2stop"]))
            cond.append((W, len(alive), float(later.mean()) if len(alive) else np.nan))
        win_is = full[full["is_"]]
        hf_is = win_is["t2tgt"].notna() & (win_is["t2stop"].isna() | (win_is["t2tgt"] < win_is["t2stop"]))
        d90 = float(win_is.loc[hf_is, "t2tgt"].quantile(0.9)) if hf_is.any() else 60
        L.append(f"- 目標價（關鍵價＋型態高度）在停損前達成：**{pct(hit_first.mean())}**；先碰停損 {pct(stop_first.mean())}；250 日內都沒碰到 {pct(1 - hit_first.mean() - stop_first.mean())}")
        L.append(f"- 達標所需交易日：中位數 {q.get(0.5, 0):.0f} 日、75% 在 {q.get(0.75, 0):.0f} 日內、90% 在 {q.get(0.9, 0):.0f} 日內（前段算出的 90% 分位：{d90:.0f} 日）")
        L.append("- 過了第 N 日還沒達標也沒停損，之後才達標的機率：" + "、".join(f"{W} 日後 {pct(p)}（{n} 筆）" for W, n, p in cond))
        rr = (d["reward"] / d["risk"]).median()
        L.append(f"- 進場時的報酬風險比（到目標 ÷ 到型態停損）中位數 {rr:.2f}；到型態停損的距離中位數 {pct(d['risk'].median())}")
        # ---- 突破後回測 ----
        tb = d["tb"]
        sub = full.assign(hf=hit_first)
        L.append(f"- 突破後 20 日內回測關鍵價：{pct(tb.mean())}；有回測的最後達標 {pct(sub[sub['tb']]['hf'].mean())}、沒回測的 {pct(sub[~sub['tb']]['hf'].mean())}")
        # ---- 達標後 ----
        post = pd.DataFrame([p for p in d["post"] if p])
        if len(post):
            L.append(f"- 達標之後（{len(post)} 筆）：20 日內再多走 10% 以上 {pct((post['ext20'] >= 0.10).mean())}、60 日內 {pct((post['ext60'] >= 0.10).mean())}；"
                     f"20 日內跌回關鍵價 {pct(post['back20'].mean())}、60 日內 {pct(post['back60'].mean())}；達標後 20 日收盤相對目標價中位數 {sp(post['r20'].median())}、60 日 {sp(post['r60'].median())}")
        # ---- 達標後才進場 ----
        late = d["late"].dropna()
        L.append(f"- 目標已達成才進場（舊版 App 仍顯示「突破」的情況）持有 20 日：{len(late)} 筆，勝率 {pct((late > 0).mean())}、平均 {sp(late.mean())}；"
                 f"對照突破隔天進場持有 20 日：勝率 {pct((d['fresh20'] > 0).mean())}、平均 {sp(d['fresh20'].mean())}")
        # ---- 停損停利組合 ----
        isx, oos = d["is_"].to_numpy(), ~d["is_"].to_numpy()
        tab = []
        for k, (f, s, hd) in enumerate(V):
            a, b = Rm[isx, k], Rm[oos, k]
            if len(a) < 50 or len(b) < 50:
                continue
            tab.append(dict(k=k, f=f, s=s, hd=hd, n_is=len(a), w_is=(a > 0).mean(), m_is=a.mean(),
                            n_o=len(b), w_o=(b > 0).mean(), m_o=b.mean(),
                            pf_o=b[b > 0].sum() / max(1e-9, -b[b <= 0].sum())))
        tab = pd.DataFrame(tab)
        if not len(tab):
            continue
        cur = tab[(tab["f"] == 1.0) & (tab["s"] == "pattern") & (tab["hd"] == 60)]
        best = tab.sort_values("m_is", ascending=False).head(1)
        hw = tab[tab["m_is"] > 0].sort_values("w_is", ascending=False).head(1)
        hw_any = tab.sort_values("w_is", ascending=False).head(1)
        L.append("\n| 規則 | 停利 | 停損 | 最長持有 | 前段勝率 | 前段平均 | **後段勝率** | **後段平均** | 後段獲利因子 | 後段筆數 |")
        L.append("|---|---|---|---:|---:|---:|---:|---:|---:|---:|")
        for lab, x in (("App 原設定", cur), ("前段期望值最高", best), ("前段勝率最高（且期望值>0）", hw), ("前段勝率最高（不管期望值）", hw_any)):
            if not len(x):
                continue
            x = x.iloc[0]
            L.append(f"| {lab} | {tpn(x.f)} | {SLN[x.s]} | {x.hd} 日 | {pct(x.w_is)} | {sp(x.m_is)} | **{pct(x.w_o)}** | **{sp(x.m_o)}** | {x.pf_o:.2f} | {x.n_o} |")
        ge90 = tab[tab["w_o"] >= 0.9]
        L.append(f"\n後段勝率 ≥ 90% 的組合：{len(ge90)} 個" + ("" if not len(ge90) else
                 "（" + "；".join(f"{tpn(r.f)}/{SLN[r.s]}/{r.hd}日 勝率 {pct(r.w_o)} 平均 {sp(r.m_o)}" for r in ge90.head(3).itertuples()) + "）"))
        bx = best.iloc[0]
        app[pat] = dict(valid_days=int(round(d90)), hit=float(hit_first.mean()), stop_first=float(stop_first.mean()),
                        median_days=float(q.get(0.5, 0)), tb=float(tb.mean()),
                        post_ext20=float((post["ext20"] >= 0.10).mean()) if len(post) else None,
                        post_back20=float(post["back20"].mean()) if len(post) else None,
                        post_back60=float(post["back60"].mean()) if len(post) else None,
                        best=dict(tp=None if bx.f != bx.f else bx.f, sl=bx.s, hold=int(bx.hd), win_oos=float(bx.w_o), avg_oos=float(bx.m_o)),
                        cur=dict(win_oos=float(cur.iloc[0].w_o), avg_oos=float(cur.iloc[0].m_o)) if len(cur) else None)
    open(os.path.join(OUT, "summary.md"), "w", encoding="utf-8").write("\n".join(L) + "\n")
    json.dump(app, open(os.path.join(OUT, "app.json"), "w", encoding="utf-8"), ensure_ascii=False, indent=1)
    print("\n".join(L))


if __name__ == "__main__":
    main()
