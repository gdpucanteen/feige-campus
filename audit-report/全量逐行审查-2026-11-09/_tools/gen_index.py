# -*- coding: utf-8 -*-
"""Generate single-file index.html for the audit delivery root. Reads real CSVs."""
import csv, json, os, glob, html as ihtml

ROOT = r"C:\Users\Admin\Desktop\feige-campus\audit-report\全量逐行审查-2026-11-09"

def read_csv(path):
    with open(path, encoding="utf-8-sig", newline="") as f:
        return list(csv.DictReader(f))

findings = read_csv(os.path.join(ROOT, "findings.csv"))
ledger = read_csv(os.path.join(ROOT, "01-覆盖账本.csv"))

# counts
sev_order = ["P0", "P1", "P2", "P3"]
sev_counts = {s: 0 for s in sev_order}
disp_counts = {"A": 0, "B": 0, "C": 0}
slice_counts = {}
for r in findings:
    sev = (r.get("severity") or "").strip().upper()
    if sev in sev_counts:
        sev_counts[sev] += 1
    d = (r.get("disposition") or "").strip().upper()
    if d in disp_counts:
        disp_counts[d] += 1
    sl = (r.get("slice") or "").strip()
    slice_counts[sl] = slice_counts.get(sl, 0) + 1

# coverage from ledger
total_files = len(ledger)
complete = sum(1 for r in ledger if (r.get("status") or "").strip() == "完整读")
partial = sum(1 for r in ledger if (r.get("status") or "").strip() == "部分读")
unread = sum(1 for r in ledger if (r.get("status") or "").strip() == "未读")

# Embed findings as JS array (escape via json, safe inside <script> as long as no </script>)
def js_safe(s):
    return json.dumps(s, ensure_ascii=False)

findings_js = []
for r in findings:
    findings_js.append({
        "id": (r.get("id") or "").strip(),
        "slice": (r.get("slice") or "").strip(),
        "module": (r.get("module") or "").strip(),
        "sev": (r.get("severity") or "").strip().upper(),
        "disp": (r.get("disposition") or "").strip().upper(),
        "file": (r.get("file") or "").strip(),
        "line": (r.get("line_range") or "").strip(),
        "title": (r.get("title") or "").strip(),
        "problem": (r.get("problem") or "").strip(),
        "impact": (r.get("impact") or "").strip(),
        "rec": (r.get("recommendation") or "").strip(),
        "evidence": (r.get("evidence") or "").strip(),
    })

# Build deliverable directory rows (top-level + parts)
def rel(p):
    return os.path.relpath(p, ROOT).replace("\\", "/")

def count_lines(p):
    try:
        with open(p, encoding="utf-8-sig", errors="replace") as f:
            return sum(1 for _ in f)
    except Exception:
        return 0

# top-level files
top_files = []
for name in sorted(os.listdir(ROOT)):
    p = os.path.join(ROOT, name)
    if os.path.isfile(p) and name.lower().endswith((".md", ".csv")):
        top_files.append((name, rel(p), count_lines(p)))

# parts deliverables: group by slice prefix
parts_dir = os.path.join(ROOT, "parts")
part_files = []
if os.path.isdir(parts_dir):
    for name in sorted(os.listdir(parts_dir)):
        if name.lower().endswith((".md", ".csv")):
            p = os.path.join(parts_dir, name)
            part_files.append((name, rel(p), count_lines(p)))

# short descriptions per known file
DESC = {
    "00-总览.md": "一句话结论、四线判定、Top10 动作、证据边界（79.45% 覆盖）",
    "00-审查计划与代理分配表.md": "34 个审查单元 + wave2/wave3 课题的分配、状态与产物前缀",
    "findings.md": "合并 findings 台账的 Markdown 可读版（与 findings.csv 同数据）",
    "findings.csv": "合并 findings 台账（183 条，本索引的数据源）",
    "01-覆盖账本.csv": "逐文件覆盖账本：已读/未读/行号/verdict/审查人（2843 行）",
    "小程序-交互元素清单.md": "小程序 v2 逐页逐交互元素清单（预期/实现/异常态）",
    "PC后台-交互元素清单.md": "PC 后台 v2 逐页逐交互元素清单",
    "PM-决策清单.md": "需 PM 拍板的 B 类条目汇总",
}

# Build directory HTML rows
def dir_row(title, path, lines, desc=""):
    d = DESC.get(title, desc)
    return f'<tr><td class="t-title">{ihtml.escape(title)}</td><td>{ihtml.escape(d)}</td><td class="t-path"><a href="{ihtml.escape(path)}">{ihtml.escape(path)}</a></td><td class="num">{lines}</td></tr>'

top_rows = "\n".join(dir_row(n, p, l) for n, p, l in top_files)
part_rows = "\n".join(dir_row(n, p, l) for n, p, l in part_files)

# Slice filter options (from findings)
slices = sorted(slice_counts.keys())
slice_opts = "".join(f'<option value="{ihtml.escape(s)}">{ihtml.escape(s)}（{slice_counts[s]}）</option>' for s in slices)

# counts text
p0, p1, p2, p3 = sev_counts["P0"], sev_counts["P1"], sev_counts["P2"], sev_counts["P3"]
da, db, dc = disp_counts["A"], disp_counts["B"], disp_counts["C"]

# line verdicts from overview (hardcoded from 00-总览.md, which itself is evidence)
lines_verdict = [
    ("二手闲置", "有条件可上线", "无 P0/P1 阻断；P2 竞态与体验项排期"),
    ("跑腿", "暂缓 · PM 拍板后可上线", "3 条 P1：众包 vs 自营口径、计价无分项、取消费无预估"),
    ("论坛社区", "补完 2 条 P1 后可上线", "热榜可自刷；被处置方无申诉入口（未并入合并表）"),
    ("会员付费", "窄口径补 2 条 P1 可上线", "会员费退款无发起路径；后台查不到 VIP 单"),
]
lv_html = "\n".join(
    f'<div class="line-card"><div class="line-name">{ihtml.escape(n)}</div><div class="line-verdict">{ihtml.escape(v)}</div><div class="line-note">{ihtml.escape(nt)}</div></div>'
    for n, v, nt in lines_verdict
)

DATA_JSON = json.dumps(findings_js, ensure_ascii=False)
# guard against </script>
DATA_JSON = DATA_JSON.replace("</", "<\\/")

HTML = f"""<!doctype html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>飞鸽校园 V2 · 全量逐行审查索引（2026-11-09）</title>
<style>
:root {{
  --ink:#1f2329; --muted:#646a73; --line:#e5e6eb; --bg:#f7f8fa;
  --dark:#1d2733; --dark2:#283442;
  --p0:#d83931; --p1:#e8730c; --p2:#d4a017; --p3:#8a9099;
  --ok:#2ea121;
}}
* {{ box-sizing:border-box; }}
body {{ margin:0; font-family:"Microsoft YaHei","PingFang SC",system-ui,sans-serif; color:var(--ink); background:var(--bg); font-size:14px; line-height:1.6; }}
header {{ background:var(--dark); color:#eef1f4; padding:24px 28px; }}
header h1 {{ margin:0 0 6px; font-size:22px; font-weight:600; }}
header .sub {{ color:#aeb6c2; font-size:13px; }}
.boundary {{ background:#fff7e6; border:1px solid #f0d9a8; color:#7a5b12; padding:10px 16px; font-size:13px; }}
.wrap {{ max-width:1200px; margin:0 auto; padding:20px 24px 60px; }}
.cards {{ display:grid; grid-template-columns:repeat(auto-fit,minmax(220px,1fr)); gap:12px; margin:18px 0; }}
.card {{ background:#fff; border:1px solid var(--line); border-radius:8px; padding:14px 16px; }}
.card .k {{ color:var(--muted); font-size:12px; }}
.card .v {{ font-size:24px; font-weight:600; margin-top:2px; }}
.card .d {{ font-size:12px; color:var(--muted); margin-top:4px; }}
.verdict-go {{ border-left:4px solid var(--p1); }}
.verdict-go .v {{ color:var(--p1); font-size:18px; }}
.sev-p0 {{ color:var(--p0); }} .sev-p1 {{ color:var(--p1); }} .sev-p2 {{ color:var(--p2); }} .sev-p3 {{ color:var(--p3); }}
.lines {{ display:grid; grid-template-columns:repeat(auto-fit,minmax(240px,1fr)); gap:10px; margin:14px 0; }}
.line-card {{ background:#fff; border:1px solid var(--line); border-radius:8px; padding:12px 14px; border-top:3px solid var(--p1); }}
.line-name {{ font-weight:600; }}
.line-verdict {{ color:var(--p1); font-size:13px; margin:2px 0; }}
.line-note {{ color:var(--muted); font-size:12px; }}
h2 {{ font-size:17px; margin:28px 0 10px; border-left:3px solid var(--dark); padding-left:8px; }}
details {{ background:#fff; border:1px solid var(--line); border-radius:8px; margin-bottom:10px; }}
details summary {{ padding:10px 14px; cursor:pointer; font-weight:600; }}
details table {{ width:100%; border-collapse:collapse; }}
table td, table th {{ padding:6px 10px; border-bottom:1px solid var(--line); vertical-align:top; }}
table tr:nth-child(even) {{ background:#fafbfc; }}
.t-path a {{ color:#2456c8; text-decoration:none; }}
.t-path a:hover {{ text-decoration:underline; }}
.num {{ text-align:right; font-variant-numeric:tabular-nums; color:var(--muted); white-space:nowrap; }}
.t-title {{ font-weight:500; white-space:nowrap; }}
.filters {{ display:flex; flex-wrap:wrap; gap:8px; align-items:center; background:#fff; border:1px solid var(--line); border-radius:8px; padding:10px 12px; margin:10px 0; }}
.filters input[type=search] {{ flex:1; min-width:220px; padding:6px 10px; border:1px solid var(--line); border-radius:6px; font-size:14px; }}
.filters select {{ padding:6px 8px; border:1px solid var(--line); border-radius:6px; background:#fff; }}
.filters label {{ font-size:12px; color:var(--muted); }}
#count-label {{ font-size:12px; color:var(--muted); }}
table.findings {{ width:100%; border-collapse:collapse; background:#fff; }}
table.findings th {{ background:#f0f2f5; text-align:left; cursor:pointer; user-select:none; white-space:nowrap; }}
table.findings th:hover {{ background:#e6e9ee; }}
table.findings td {{ border-bottom:1px solid var(--line); padding:8px 10px; vertical-align:top; }}
table.findings tr:nth-child(even) {{ background:#fafbfc; }}
.badge {{ display:inline-block; padding:1px 8px; border-radius:10px; font-size:11px; font-weight:600; color:#fff; }}
.b-p0 {{ background:var(--p0); }} .b-p1 {{ background:var(--p1); }} .b-p2 {{ background:var(--p2); }} .b-p3 {{ background:var(--p3); }}
.b-d {{ background:#e5e6eb; color:#444; }}
.fid {{ font-family:Consolas,Menlo,monospace; font-size:12px; color:var(--muted); white-space:nowrap; }}
.ftitle {{ font-weight:500; }}
.fpath {{ font-family:Consolas,Menlo,monospace; font-size:11px; color:var(--muted); word-break:break-all; }}
.detail-row td {{ background:#f2f6ff !important; padding:12px 16px; }}
.detail-grid {{ display:grid; grid-template-columns:repeat(auto-fit,minmax(280px,1fr)); gap:10px; }}
.detail-grid .seg {{ font-size:13px; }}
.detail-grid .seg b {{ color:var(--dark); }}
.detail-grid .ev {{ background:#fff; border-left:3px solid var(--line); padding:4px 8px; font-family:Consolas,monospace; font-size:12px; white-space:pre-wrap; word-break:break-all; }}
footer {{ color:var(--muted); font-size:12px; padding:20px 0; }}
</style>
</head>
<body>
<header>
  <h1>飞鸽校园 V2 · 全量逐行审查交付索引</h1>
  <div class="sub">基准 HEAD cc65c494c + 工作树 285 个未提交改动 ｜ 2026-11-09 ｜ 四条业务线（二手/跑腿/论坛/会员）同口径审查</div>
</header>
<div class="boundary">
  <b>证据边界：</b>逐行覆盖率 79.45%（应读 2,991 文件 / 674,406 行，已读 535,786 行；1,121 文件未逐行读完，由 GAP 批次补齐）。L3 仅做了空库迁移 161/161、staging 健康检查、outbox/inbox 与 RabbitMQ 积压观测、网关冒烟；<b>未做</b>真实支付扣款/退款/打款、已认证业务端点冒烟、小程序真机 E2E、新集群部署演练。本索引所有数字均来自交付根真实 csv/md，未新增判断。
</div>
<div class="wrap">

  <h2>结论卡片</h2>
  <div class="cards">
    <div class="card verdict-go">
      <div class="k">能否上线</div>
      <div class="v">不能原样全量直接上线</div>
      <div class="d">无 P0 资损/越权硬伤；修完合并表 8 条 P1 + 发布前置项，按 1–3 校窄口径可上线做生意</div>
    </div>
    <div class="card">
      <div class="k">P0 / P1 / P2 / P3</div>
      <div class="v"><span class="sev-p0">{p0}</span> / <span class="sev-p1">{p1}</span> / <span class="sev-p2">{p2}</span> / <span class="sev-p3">{p3}</span></div>
      <div class="d">处置：A 可直接修 {da} ｜ B 需 PM 决策 {db} ｜ C 需外部环境验证 {dc}（另：论坛切片另报 2 条 P1 未并入合并表）</div>
    </div>
    <div class="card">
      <div class="k">逐行覆盖率</div>
      <div class="v">79.45%</div>
      <div class="d">账本 {total_files} 行：完整读 {complete}、部分读 {partial}、未读 {unread}</div>
    </div>
    <div class="card">
      <div class="k">findings 总数</div>
      <div class="v">{len(findings_js)}</div>
      <div class="d">来自 findings.csv（本页内嵌为 JS，下方可筛选/搜索/排序）</div>
    </div>
  </div>

  <h2>四线上线判定</h2>
  <div class="lines">{lv_html}</div>

  <h2>交付物目录（可折叠）</h2>
  <details open>
    <summary>交付根文件（{len(top_files)} 份）</summary>
    <table>
      <thead><tr><th>文件</th><th>说明</th><th>相对路径</th><th class="num">行数</th></tr></thead>
      <tbody>{top_rows}</tbody>
    </table>
  </details>
  <details>
    <summary>parts/ 切片产物（{len(part_files)} 份）</summary>
    <table>
      <thead><tr><th>文件</th><th>说明</th><th>相对路径</th><th class="num">行数</th></tr></thead>
      <tbody>{part_rows}</tbody>
    </table>
  </details>

  <h2>findings 浏览器（{len(findings_js)} 条，内嵌自 findings.csv）</h2>
  <div class="filters">
    <label>严重度</label>
    <select id="f-sev"><option value="">全部</option><option value="P0">P0</option><option value="P1">P1</option><option value="P2">P2</option><option value="P3">P3</option></select>
    <label>处置</label>
    <select id="f-disp"><option value="">全部</option><option value="A">A 可直接修</option><option value="B">B 需 PM 决策</option><option value="C">C 需外部环境</option></select>
    <label>切片/业务线</label>
    <select id="f-slice"><option value="">全部</option>{slice_opts}</select>
    <label>模块</label>
    <input type="text" id="f-module" placeholder="模块关键字（如 支付/订单）">
    <input type="search" id="f-q" placeholder="关键字搜索：标题/问题/影响/文件/证据…">
    <span id="count-label"></span>
  </div>
  <table class="findings" id="ftab">
    <thead><tr>
      <th data-k="sev">严重度</th>
      <th data-k="id">ID ↕</th>
      <th data-k="slice">切片 ↕</th>
      <th data-k="module">模块 ↕</th>
      <th data-k="title">标题 ↕</th>
      <th data-k="disp">处置 ↕</th>
      <th data-k="file">位置 ↕</th>
    </tr></thead>
    <tbody id="fbody"></tbody>
  </table>

  <footer>
    本页为单文件零依赖索引；数据生成自 findings.csv / 01-覆盖账本.csv / 00-总览.md。逐条证据请点击行展开；行号回指仓库源码。
  </footer>
</div>

<script>
var DATA = {DATA_JSON};
var state = {{ sortK:'id', sortAsc:true }};
function sevClass(s) {{ return 'b-'+(s||'p3').toLowerCase(); }}
function rowHtml(r, i) {{
  var disp = r.disp ? '<span class="badge b-d">'+r.disp+'</span>' : '';
  return '<tr data-i="'+i+'">'
    +'<td><span class="badge '+sevClass(r.sev)+'">'+(r.sev||'?')+'</span></td>'
    +'<td class="fid">'+esc(r.id)+'</td>'
    +'<td>'+esc(r.slice)+'</td>'
    +'<td>'+esc(r.module)+'</td>'
    +'<td class="ftitle">'+esc(r.title)+'</td>'
    +'<td>'+disp+'</td>'
    +'<td class="fpath">'+esc(r.file)+(r.line?':'+esc(r.line):'')+'</td>'
    +'</tr>';
}}
function detailHtml(r) {{
  return '<td colspan="7"><div class="detail-grid">'
    +'<div class="seg"><b>现象：</b>'+esc(r.problem)+'</div>'
    +'<div class="seg"><b>影响：</b>'+esc(r.impact)+'</div>'
    +'<div class="seg"><b>建议：</b>'+esc(r.rec)+'</div>'
    +'<div class="seg"><b>证据原文：</b><div class="ev">'+esc(r.evidence)+'</div></div>'
    +'</div></td>';
}}
function esc(s) {{ return (s==null?'':String(s)).replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;'); }}
function filtered() {{
  var sev=document.getElementById('f-sev').value;
  var disp=document.getElementById('f-disp').value;
  var sl=document.getElementById('f-slice').value;
  var mod=document.getElementById('f-module').value.trim().toLowerCase();
  var q=document.getElementById('f-q').value.trim().toLowerCase();
  return DATA.map(function(r,i){{return {{r:r,i:i}}}}).filter(function(o){{
    var r=o.r;
    if(sev && r.sev!==sev) return false;
    if(disp && r.disp!==disp) return false;
    if(sl && r.slice!==sl) return false;
    if(mod && (r.module||'').toLowerCase().indexOf(mod)<0) return false;
    if(q) {{
      var hay=[r.id,r.slice,r.module,r.title,r.problem,r.impact,r.rec,r.file,r.line,r.evidence].join(' ').toLowerCase();
      if(hay.indexOf(q)<0) return false;
    }}
    return true;
  }});
}}
function render() {{
  var arr=filtered();
  var k=state.sortK, asc=state.sortAsc?1:-1;
  arr.sort(function(a,b){{
    var va=(a.r[k]||''), vb=(b.r[k]||'');
    if(k==='sev') {{ va=a.r.sev; vb=b.r.sev; var order={{P0:0,P1:1,P2:2,P3:3}}; return (order[va]-order[vb])*asc; }}
    if(va<vb) return -1*asc; if(va>vb) return 1*asc; return 0;
  }});
  var html='';
  arr.forEach(function(o){{ html+=rowHtml(o.r,o.i); }});
  if(!arr.length) html='<tr><td colspan="7" style="color:#888;padding:20px">无匹配记录</td></tr>';
  document.getElementById('fbody').innerHTML=html;
  document.getElementById('count-label').textContent='显示 '+arr.length+' / '+DATA.length+' 条';
  // bind click
  Array.prototype.forEach.call(document.querySelectorAll('#fbody tr[data-i]'), function(tr){{
    tr.addEventListener('click', function(){{
      var i=parseInt(tr.getAttribute('data-i'),10);
      var next=tr.nextElementSibling;
      if(next && next.classList.contains('detail-row')) {{ next.remove(); return; }}
      var d=document.createElement('tr'); d.className='detail-row'; d.innerHTML=detailHtml(DATA[i]);
      tr.parentNode.insertBefore(d, tr.nextSibling);
    }});
  }});
}}
Array.prototype.forEach.call(document.querySelectorAll('#f-sev,#f-disp,#f-slice,#f-module,#f-q'), function(el){{
  el.addEventListener('input', render); el.addEventListener('change', render);
}});
Array.prototype.forEach.call(document.querySelectorAll('#ftab th[data-k]'), function(th){{
  th.addEventListener('click', function(){{
    var k=th.getAttribute('data-k');
    if(state.sortK===k) state.sortAsc=!state.sortAsc; else {{ state.sortK=k; state.sortAsc=true; }}
    render();
  }});
}});
render();
</script>
</body>
</html>
"""

out = os.path.join(ROOT, "index.html")
with open(out, "w", encoding="utf-8") as f:
    f.write(HTML)

# validation: parse embedded JSON back, and count
import re
m = re.search(r"var DATA = (\[.*?\]);\n", HTML, re.S)
assert m, "DATA not found"
loaded = json.loads(m.group(1).replace("<\\/", "</"))
assert len(loaded) == len(findings), (len(loaded), len(findings))
print("OK", out)
print("size_bytes", os.path.getsize(out))
print("findings_embedded", len(loaded))
print("sev", sev_counts, "disp", disp_counts)
print("ledger_rows", total_files, "complete", complete, "partial", partial, "unread", unread)
print("top_files", len(top_files), "part_files", len(part_files))
