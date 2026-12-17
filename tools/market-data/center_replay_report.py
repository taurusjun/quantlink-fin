#!/usr/bin/env python3
"""Sets the panel's replayed centre beside the research's own, as one HTML page.

Input is the JSON-lines file `CenterReplayTest` writes (one line per centre
minute of the Java engine, fed tick by tick from the research L1 export), and
the research checkout. For every Java minute the research centre of the same
minute is read from what the research itself persisted (`dgrid_<day>.npz` of
the m17 segment) and evaluated with the research's own `quoting.d_center.DCenter`
— nothing of the research is recomputed or re-implemented here.

The page has three parts:

  * a per-day table: minutes on each side, how many line up, and the centre,
    z and theta_c differences (vol points);
  * time series of the at-the-money centre, z and theta_c, Java against research;
  * a minute viewer: the market's bid/ask vols, the display curve, and the two
    centres with their +/- theta_c bands.

    python tools/market-data/center_replay_report.py \
        --root D:/Research/option_market_making_bt \
        --replay backend/runtime-runner/build/replay/pl2612.center.jsonl \
        --out backend/runtime-runner/build/replay/pl2612.center.html
"""
from __future__ import annotations

import argparse
import json
import sys
from datetime import datetime, timedelta, timezone
from pathlib import Path

CST = timezone(timedelta(hours=8))
# the research keys frames on Beijing wall-clock time written as UTC; the panel on real epoch
BEIJING_MS = 8 * 3600 * 1000
# the viewer keeps one minute in VIEW_EVERY; the table and the series use all of them
VIEW_EVERY = 5
MAX_DRAWN_THETA = 0.10
ECHARTS = Path(__file__).resolve().parents[2] / "web" / "node_modules" / "echarts" / "dist" / "echarts.min.js"


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--root", required=True, help="option_market_making_bt checkout")
    parser.add_argument("--replay", required=True, help="JSON lines written by CenterReplayTest")
    parser.add_argument("--out", required=True, help="HTML page to write")
    args = parser.parse_args()

    root = Path(args.root)
    sys.path.insert(0, str(root))
    sys.path.insert(0, str(root / "scripts"))
    import numpy as np
    import pandas as pd

    import d_build_v3 as v3
    from quoting import d_store
    from quoting.d_center import DCenter

    lines = Path(args.replay).read_text(encoding="utf-8").splitlines()
    header = json.loads(lines[0])
    records = [json.loads(line) for line in lines[1:] if line.strip()]
    minutes = [r for r in records if r.get("kind") == "center"]
    java_frames = {int(r["atMs"]) + BEIJING_MS: r for r in records if r.get("kind") == "frame"}
    kgrid = np.asarray(header["k"], float)
    chain = header["chainId"]
    product = "".join(ch for ch in chain if ch.isalpha())
    ym = chain[len(product):]
    plan = v3.plan_segment(product, ym)

    research: dict[str, DCenter] = {}
    for tag in plan.all:
        path = Path(d_store.npz_path(plan.fp_b34, ym, tag))
        if path.exists():
            research[tag] = DCenter.from_npz(path)
    research_ms = {tag: set((dc.ts // 1_000_000).tolist()) for tag, dc in research.items()}

    # Stage 1: the per-minute instant curve (research B2 frames) against the
    # Java centre's own frame of the same minute. This is where any input
    # difference would show first, before the EMA smooths it.
    scols = [f"s_{j}" for j in range(kgrid.size)]
    near = np.abs(kgrid) <= 0.10
    atm0 = int(np.argmin(np.abs(kgrid)))
    frame_stats: dict[str, dict] = {}
    research_instant: dict[int, np.ndarray] = {}
    # every minute both sides fitted, for the "large difference" section
    worst_frames: list[dict] = []
    for tag in plan.all:
        path = Path(d_store.b2_frames_path(plan.fp_b2, ym, tag))
        if not path.exists():
            continue
        b2 = pd.read_parquet(path)
        b2 = b2[b2["has_data"]]
        st = dict(research=len(b2), java=0, valid=0, validSame=0, normal=0, normalSame=0, atm=[], near=[])
        for r in b2.itertuples(index=False):
            if bool(r.valid):
                research_instant[int(r.ts) // 1_000_000] = np.array([getattr(r, c) for c in scols], float)
            j = java_frames.get(int(r.ts) // 1_000_000)
            if j is None:
                continue
            st["java"] += 1
            jv, rv = bool(j.get("valid")), bool(r.valid)
            st["valid"] += 1
            st["validSame"] += jv == rv
            if jv and rv:
                st["normal"] += 1
                st["normalSame"] += bool(j["normal"]) == bool(r.frame_normal)
                s = np.array([getattr(r, c) for c in scols], float)
                ji = np.asarray(j["instant"], float)
                st["atm"].append(abs(ji[atm0] - s[atm0]))
                gap = np.abs(ji - s)
                st["near"].append(float(np.max(gap[near])))
                where = int(np.flatnonzero(near)[np.argmax(gap[near])])
                worst_frames.append(dict(day=tag, at=int(r.ts) // 1_000_000 - BEIJING_MS,
                                         near=float(np.max(gap[near])), k=float(kgrid[where]),
                                         atm=float(gap[atm0])))
        frame_stats[tag] = st

    def label(ms: int) -> str:
        return datetime.fromtimestamp(ms / 1000, CST).strftime("%m-%d %H:%M")

    per_day: dict[str, dict] = {}
    series = dict(t=[], cenJ=[], cenR=[], zJ=[], zR=[], thJ=[], thR=[], status=[])
    viewer = []
    worst_centres: list[dict] = []
    atm = int(np.argmin(np.abs(kgrid)))
    for index, m in enumerate(minutes):
        day = m["tradingDay"].replace("-", "")
        at = int(m["atMs"])
        cen = np.asarray(m["center"], float)
        theta = np.asarray(m["thetaC"], float)
        stats = per_day.setdefault(day, dict(java=0, research=len(research_ms.get(day, ())),
                                             matched=0, cen=[], cenAtm=[], z=[], th=[],
                                             status=m["status"]))
        stats["java"] += 1
        stats["status"] = m["status"]
        dc = research.get(day)
        at_research = at + BEIJING_MS
        matched = dc is not None and at_research in research_ms[day]
        quotes = m.get("quotes", [])
        forward = float(m["forward"])
        ks = [float(np.log(q[0] / forward)) for q in quotes]
        lo = max(kgrid[0], min(ks) if ks else kgrid[0])
        hi = min(kgrid[-1], max(ks) if ks else kgrid[-1])
        inside = (kgrid >= lo) & (kgrid <= hi)
        cen_r = th_r = None
        z_r = None
        if matched:
            ratio = np.exp(kgrid)
            cen_r = dc.center_at(ratio, at_research)
            th_r = dc.band_at(ratio, at_research)
            z_r = float(dc.z[int(dc._idx(at_research))])
            diff = np.abs(cen - cen_r)[inside]
            stats["matched"] += 1
            stats["cen"].append(float(np.max(diff)) if diff.size else np.nan)
            if diff.size:
                full = np.where(inside, np.abs(cen - cen_r), -1.0)
                worst_centres.append(dict(day=day, at=at, gap=float(np.max(diff)),
                                          k=float(kgrid[int(np.argmax(full))]),
                                          atm=abs(float(cen[atm] - cen_r[atm]))))
            stats["cenAtm"].append(abs(float(cen[atm] - cen_r[atm])))
            stats["z"].append(abs(float(m["z"]) - z_r))
            stats["th"].append(abs(float(theta[atm] - th_r[atm])))
        series["t"].append(label(at))
        series["status"].append(m["status"])
        series["cenJ"].append(round(float(cen[atm]) * 100, 4))
        series["cenR"].append(round(float(cen_r[atm]) * 100, 4) if matched else None)
        series["zJ"].append(round(float(m["z"]), 4))
        series["zR"].append(round(z_r, 4) if matched else None)
        series["thJ"].append(round(float(theta[atm]) * 100, 4))
        series["thR"].append(round(float(th_r[atm]) * 100, 4) if matched else None)

        if index % VIEW_EVERY == 0:
            strikes = forward * np.exp(kgrid)
            keep = np.where(inside | ((kgrid >= lo - 0.03) & (kgrid <= hi + 0.03)))[0]

            def curve(values, sign=0.0, band=None):
                out = []
                for i in keep:
                    if band is not None and not (band[i] <= MAX_DRAWN_THETA):
                        out.append([round(float(strikes[i]), 2), None])
                        continue
                    v = values[i] + (sign * band[i] if band is not None else 0.0)
                    out.append([round(float(strikes[i]), 2), round(float(v) * 100, 3)])
                return out

            frame = dict(t=label(at), status=m["status"], z=m["z"], zR=z_r, forward=forward,
                         records=m.get("records"),
                         quotes=[[q[0], q[1], None if q[2] is None else round(q[2] * 100, 3),
                                  None if q[3] is None else round(q[3] * 100, 3)] for q in quotes],
                         cenJ=curve(cen), upJ=curve(cen, 1, theta), dnJ=curve(cen, -1, theta))
            if matched:
                frame.update(cenR=curve(cen_r), upR=curve(cen_r, 1, th_r), dnR=curve(cen_r, -1, th_r))
            # the minute frame that fed the EMA, on each side
            jf = java_frames.get(at_research)
            if jf and jf.get("instant") is not None:
                frame["instJ"] = curve(np.asarray(jf["instant"], float))
                frame["normalJ"] = jf.get("normal")
            ri = research_instant.get(at_research)
            if ri is not None:
                frame["instR"] = curve(ri)
            viewer.append(frame)

    def pct(values, q):
        clean = [v for v in values if v == v]
        return round(float(np.quantile(clean, q)) * 100, 4) if clean else None

    table = []
    for day in sorted(per_day):
        s = per_day[day]
        f = frame_stats.get(day, {})
        table.append(dict(
            fJava=f.get("java"), fResearch=f.get("research"),
            fValid=f"{f['validSame']}/{f['valid']}" if f else None,
            fNormal=f"{f['normalSame']}/{f['normal']}" if f else None,
            fAtm=pct(f.get("atm", []), 0.5), fNear=pct(f.get("near", []), 0.5),
            fNearP90=pct(f.get("near", []), 0.9),
            day=day, status=s["status"], java=s["java"], research=s["research"],
                          matched=s["matched"],
                          cenMed=pct(s["cen"], 0.5), cenP95=pct(s["cen"], 0.95),
                          atmMed=pct(s["cenAtm"], 0.5),
                          zMed=round(float(np.median(s["z"])), 4) if s["z"] else None,
                          thMed=pct(s["th"], 0.5)))

    # how many minutes fall in each size of difference, per day, in vol points
    edges = [0.5, 1.0, 5.0]
    names = ["≤0.5", "0.5–1", "1–5", ">5"]

    def buckets(rows, key):
        days = sorted({r["day"] for r in rows})
        counts = {n: [0] * len(days) for n in names}
        for r in rows:
            v = r[key] * 100
            n = names[sum(v > e for e in edges)]
            counts[n][days.index(r["day"])] += 1
        return dict(days=days, names=names, counts=counts)

    expiry_ms = None
    if header.get("expiry"):
        # options stop trading at 15:00 Beijing time on the expiry day
        expiry_ms = int(datetime.fromisoformat(header["expiry"] + "T15:00:00").replace(tzinfo=CST)
                        .timestamp() * 1000)

    def top(rows, key, count=40):
        out = []
        for r in sorted(rows, key=lambda r: -r[key])[:count]:
            hours = None if expiry_ms is None else round((expiry_ms - r["at"]) / 3_600_000, 1)
            out.append(dict(t=label(r["at"]), gap=round(r[key] * 100, 2), k=round(r["k"], 3),
                            atm=round(r["atm"] * 100, 3), hours=hours,
                            view=min(range(len(viewer)), key=lambda i: abs(viewer_ms[i] - r["at"]))
                            if viewer else None))
        return out

    viewer_ms = [m["atMs"] for i, m in enumerate(minutes) if i % VIEW_EVERY == 0]
    large = dict(frames=buckets(worst_frames, "near"), centres=buckets(worst_centres, "gap"),
                 topFrames=top(worst_frames, "near"), topCentres=top(worst_centres, "gap"),
                 totals=dict(frames=len(worst_frames), centres=len(worst_centres),
                             framesOver1=sum(r["near"] > 0.01 for r in worst_frames),
                             framesOver5=sum(r["near"] > 0.05 for r in worst_frames),
                             centresOver1=sum(r["gap"] > 0.01 for r in worst_centres),
                             centresOver5=sum(r["gap"] > 0.05 for r in worst_centres)))

    payload = dict(chain=chain, large=large, expiry=header.get("expiry"), table=table, series=series,
                   viewer=viewer, viewEvery=VIEW_EVERY,
                   researchDays=sorted(research), source=str(Path(args.replay).name))
    html = PAGE.replace("/*ECHARTS*/", ECHARTS.read_text(encoding="utf-8")) \
               .replace("/*DATA*/null", json.dumps(payload, separators=(",", ":")))
    out = Path(args.out)
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(html, encoding="utf-8")
    matched = sum(r["matched"] for r in table)
    print(f"{len(minutes)} Java minutes, {matched} matched with research, "
          f"{len(viewer)} viewer frames -> {out} ({out.stat().st_size // 1024} KB)")
    for row in table:
        print("  {day} {status:8s} frames valid {fValid} normal {fNormal} instant ATM {fAtm} "
              "near {fNear}/{fNearP90} | centre minutes {matched}/{java}  max|d| {cenMed}/{cenP95}  "
              "ATM {atmMed}  z {zMed}  thetaATM {thMed}".format(**row))
    return 0


PAGE = r"""<!DOCTYPE html>
<html lang="zh-CN"><head><meta charset="utf-8">
<title>中枢回放对照</title>
<style>
 body{font:13px/1.5 system-ui,"Microsoft YaHei",sans-serif;margin:16px 24px;color:#16213a;background:#f3f5f9}
 h1{font-size:18px;margin:0 0 4px} h2{font-size:15px;margin:20px 0 6px}
 .card{background:#fff;border:1px solid #e2e7ef;border-radius:8px;padding:12px 14px;margin-bottom:14px}
 table{border-collapse:collapse;font-variant-numeric:tabular-nums} td,th{padding:3px 9px;border-bottom:1px solid #eef1f5;text-align:right}
 th{color:#5d6b80;font-weight:600} td:first-child,th:first-child{text-align:left}
 .muted{color:#5d6b80} .chart{width:100%;height:300px} #view{height:460px}
 .bar{display:flex;gap:12px;align-items:center;flex-wrap:wrap} input[type=range]{flex:1;min-width:300px}
 .READY{color:#2e9e6b} .WARMING{color:#b7791f}
</style></head><body>
<h1 id="title"></h1>
<div class="muted" id="sub"></div>
<div class="card"><h2>逐日对照（vol 点，Java 减研究，绝对值）</h2>
<div class="muted">左半是每分钟的<b>即时曲线</b>（研究 B2 帧 vs Java 中枢自己的帧），右半是<b>中枢</b>（研究 dgrid vs Java）。“帧 valid/normal 一致”= 两边判定相同的分钟数 / 两边都有数据的分钟数。中枢 max|Δ|：每分钟在当分钟报价覆盖的 k 范围内取最大偏差，再取当日中位 / p95；其余为当日中位。研究前 5 天是预热日，中枢不落盘，所以只有帧对照。</div>
<table id="table"></table></div>
<div class="card"><h2>大差异分钟：有多少、在哪天、在哪个 k</h2>
<div class="muted" id="largeSub"></div>
<div style="display:flex;gap:14px;flex-wrap:wrap">
 <div style="flex:1;min-width:420px"><b>即时曲线</b>（每分钟帧，|k|≤0.1 内最大差）<div id="bFrames" class="chart"></div></div>
 <div style="flex:1;min-width:420px"><b>中枢</b>（当分钟报价覆盖的 k 范围内最大差）<div id="bCentres" class="chart"></div></div>
</div>
<div style="display:flex;gap:14px;flex-wrap:wrap">
 <div style="flex:1;min-width:420px"><b>即时曲线差最大的 40 分钟</b>（点一行跳到下面的逐分钟查看）<table id="topFrames"></table></div>
 <div style="flex:1;min-width:420px"><b>中枢差最大的 40 分钟</b><table id="topCentres"></table></div>
</div></div>
<div class="card"><h2>平值中枢（IV %）</h2><div id="cen" class="chart"></div></div>
<div class="card"><h2>z</h2><div id="z" class="chart"></div></div>
<div class="card"><h2>平值 θc（vol 点）</h2><div id="th" class="chart"></div></div>
<div class="card"><h2>逐分钟查看</h2>
<div class="bar"><button id="prev">◀</button><input id="slider" type="range" min="0" value="0"><button id="next">▶</button><span id="info"></span></div>
<div id="view"></div></div>
<script>/*ECHARTS*/</script>
<script>
const D=/*DATA*/null;
document.getElementById('title').textContent=`${D.chain} 中枢回放：Java 面板 vs 研究仓 m17`;
document.getElementById('sub').textContent=`到期 ${D.expiry} · 源 ${D.source} · 研究落盘天数 ${D.researchDays.length} · 查看器每 ${D.viewEvery} 分钟一帧`;
const cols=[['day','交易日'],['status','状态'],['fValid','帧 valid 一致'],['fNormal','normal 一致'],['fAtm','即时曲线 ATM |Δ|'],['fNear','即时 |k|≤0.1 max|Δ|'],['fNearP90','p90'],['java','中枢分钟'],['matched','对上研究'],['cenMed','中枢 max|Δ| 中位'],['cenP95','p95'],['atmMed','中枢 ATM |Δ|'],['zMed','z |Δ|'],['thMed','θc ATM |Δ|']];
const t=document.getElementById('table');
t.innerHTML='<tr>'+cols.map(c=>`<th>${c[1]}</th>`).join('')+'</tr>'+D.table.map(r=>'<tr>'+cols.map(c=>`<td class="${c[0]==='status'?r.status:''}">${r[c[0]]??'—'}</td>`).join('')+'</tr>').join('');
function line(id,a,b,name){const c=echarts.init(document.getElementById(id));c.setOption({animation:false,tooltip:{trigger:'axis'},legend:{data:['Java',name]},grid:{left:50,right:20,top:30,bottom:60},
 xAxis:{type:'category',data:D.series.t},yAxis:{type:'value',scale:true},dataZoom:[{type:'inside'},{type:'slider'}],
 series:[{name:'Java',type:'line',symbol:'none',data:a,itemStyle:{color:'#7c3aed'},lineStyle:{width:1.4,color:'#7c3aed'}},{name:name,type:'line',symbol:'none',data:b,connectNulls:false,itemStyle:{color:'#e08a1e'},lineStyle:{width:1.4,color:'#e08a1e',type:'dashed'}}]});return c}
line('cen',D.series.cenJ,D.series.cenR,'研究');line('z',D.series.zJ,D.series.zR,'研究');line('th',D.series.thJ,D.series.thR,'研究');
const view=echarts.init(document.getElementById('view'));const slider=document.getElementById('slider');slider.max=D.viewer.length-1;
function L(name,data,color,width,type){return {name,type:'line',symbol:'none',data,connectNulls:false,itemStyle:{color},lineStyle:{color,width,type}}}
function pts(f,call,side){return f.quotes.filter(q=>q[1]===call&&q[side]!=null).map(q=>[q[0],q[side]])}
function show(i){const f=D.viewer[i];document.getElementById('info').textContent=`${f.t} · ${f.status} · z ${f.z}${f.zR!=null?' / 研究 '+f.zR.toFixed(3):' / 研究无'} · F ${f.forward} · 样本 ${f.records}${f.normalJ===false?' · 本分钟非 normal（不进标定样本）':''}`;
 const s=[{name:'Call 买',type:'scatter',symbolSize:6,data:pts(f,1,2),itemStyle:{color:'#2e9e6b'}},{name:'Put 买',type:'scatter',symbolSize:6,data:pts(f,0,2),itemStyle:{color:'#1f5fc4'}},
  {name:'Call 卖',type:'scatter',symbol:'triangle',symbolSize:7,data:pts(f,1,3),itemStyle:{color:'#e08a1e'}},{name:'Put 卖',type:'scatter',symbol:'triangle',symbolSize:7,data:pts(f,0,3),itemStyle:{color:'#d64545'}},
  L('当分钟即时 Java',f.instJ||[],'#0f766e',1.6,'solid'),L('当分钟即时 研究',f.instR||[],'#14b8a6',1.4,[4,3]),
  L('中枢 Java',f.cenJ,'#7c3aed',2.2,'solid'),L('±θc Java',f.upJ,'#7c3aed',1,'dashed'),L('±θc Java',f.dnJ,'#7c3aed',1,'dashed')];
 if(f.cenR){s.push(L('中枢 研究',f.cenR,'#e08a1e',1.6,[6,3]),L('±θc 研究',f.upR,'#e08a1e',1,'dotted'),L('±θc 研究',f.dnR,'#e08a1e',1,'dotted'))}
 const vols=f.quotes.flatMap(q=>[q[2],q[3]]).filter(v=>v!=null).sort((a,b)=>a-b);const lo=vols.length?vols[Math.floor(vols.length*0.05)]:0,hi=vols.length?vols[Math.floor(vols.length*0.95)]:100;
 view.setOption({animation:false,tooltip:{trigger:'item'},legend:{top:0},grid:{left:50,right:20,top:40,bottom:40},xAxis:{type:'value',scale:true,name:'行权价'},
  yAxis:{type:'value',scale:true,name:'IV %',min:Math.max(0,Math.floor(lo-4)),max:Math.ceil(hi+4)},series:s},{notMerge:true})}
slider.oninput=()=>show(+slider.value);document.getElementById('prev').onclick=()=>{slider.value=Math.max(0,+slider.value-1);show(+slider.value)};
document.getElementById('next').onclick=()=>{slider.value=Math.min(D.viewer.length-1,+slider.value+1);show(+slider.value)};
const firstReady=D.viewer.findIndex(f=>f.cenR);slider.value=firstReady<0?0:firstReady;show(+slider.value);
const G=D.large,T=G.totals;
document.getElementById('largeSub').textContent=`即时曲线：两边都有效的 ${T.frames} 分钟里，差 >1 vol 点 ${T.framesOver1} 分钟、>5 vol 点 ${T.framesOver5} 分钟。中枢：对上研究的 ${T.centres} 分钟里，差 >1 vol 点 ${T.centresOver1} 分钟、>5 vol 点 ${T.centresOver5} 分钟。k 为差最大处的 ln(K/F)；距到期为距到期日 15:00 的小时数。`;
const BC={'≤0.5':'#c9d3e3','0.5–1':'#8fb3e6','1–5':'#e0a43a','>5':'#d64545'};
function stack(id,b){const c=echarts.init(document.getElementById(id));c.setOption({animation:false,tooltip:{trigger:'axis'},legend:{top:0},grid:{left:44,right:10,top:30,bottom:50},
 xAxis:{type:'category',data:b.days.map(d=>d.slice(4)),axisLabel:{rotate:60}},yAxis:{type:'value',name:'分钟'},
 series:b.names.map(n=>({name:n+' vol 点',type:'bar',stack:'s',data:b.counts[n],itemStyle:{color:BC[n]}}))});return c}
const bars=[stack('bFrames',G.frames),stack('bCentres',G.centres)];
function topTable(id,rows){const el=document.getElementById(id);
 el.innerHTML='<tr><th>时间</th><th>最大差</th><th>k</th><th>ATM 差</th><th>距到期 h</th></tr>'+rows.map(r=>`<tr data-v="${r.view}" style="cursor:pointer"><td>${r.t}</td><td>${r.gap}</td><td>${r.k}</td><td>${r.atm}</td><td>${r.hours??'—'}</td></tr>`).join('');
 el.querySelectorAll('tr[data-v]').forEach(tr=>tr.onclick=()=>{slider.value=tr.dataset.v;show(+slider.value);document.getElementById('view').scrollIntoView({block:'center'})})}
topTable('topFrames',G.topFrames);topTable('topCentres',G.topCentres);
window.onresize=()=>{view.resize();bars.forEach(b=>b.resize())};
</script></body></html>
"""

if __name__ == "__main__":
    sys.exit(main())
