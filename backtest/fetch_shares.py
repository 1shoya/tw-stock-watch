"""抓目前上市（證交所）與上櫃（櫃買中心）公司的已發行普通股數 → shares.json
不在這兩份名單裡的（已下市、轉興櫃）一律不納入回測。用法：python backtest/fetch_shares.py"""
import json, os, urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))


def get(url):
    with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "tw-stock-watch-backtest"}), timeout=60) as r:
        return json.load(r)


def main():
    out = {}
    for x in get("https://openapi.twse.com.tw/v1/opendata/t187ap03_L"):
        n = x.get("已發行普通股數或TDR原股發行股數", "").replace(",", "")
        if n.isdigit():
            out[x["公司代號"].strip()] = ["twse", int(n)]
    for x in get("https://www.tpex.org.tw/openapi/v1/mopsfin_t187ap03_O"):
        n = str(x.get("IssueShares", "")).replace(",", "")
        if n.isdigit():
            out[x["SecuritiesCompanyCode"].strip()] = ["tpex", int(n)]
    json.dump(out, open(os.path.join(HERE, "shares.json"), "w"), indent=0, sort_keys=True)
    print(len(out), sum(1 for v in out.values() if v[1] >= 50_000_000))


if __name__ == "__main__":
    main()
