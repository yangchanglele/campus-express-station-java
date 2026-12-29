"""Regenerate the connection reuse and query comparison from the original CSV."""
import argparse
import csv
import json
import os
from pathlib import Path

import matplotlib as mpl
mpl.use('Agg')
import matplotlib.pyplot as plt
from matplotlib import font_manager
import pymupdf

root = Path(__file__).resolve().parents[1]
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--font', type=Path, required=True, help='Path to LXGWWenKai-Regular.ttf')
parser.add_argument('--out', type=Path, default=root / 'build' / 'benchmarks')
args = parser.parse_args()
args.out.mkdir(parents=True, exist_ok=True)
os.environ.setdefault('SOURCE_DATE_EPOCH', '1798502400')
font_manager.fontManager.addfont(args.font)
family = font_manager.FontProperties(fname=args.font).get_name()
mpl.rcParams.update({
    'font.family': [family, 'DejaVu Sans'], 'font.size': 8.35,
    'pdf.fonttype': 42, 'svg.fonttype': 'none', 'svg.hashsalt': 'station-v10',
    'axes.linewidth': 0.68, 'axes.axisbelow': True, 'axes.unicode_minus': False,
    'grid.linestyle': (0, (1.2, 2.1)), 'grid.color': '#A1A1A1', 'grid.linewidth': .47,
    'xtick.direction': 'in', 'ytick.direction': 'in', 'xtick.major.width': .62,
    'ytick.major.width': .62, 'xtick.major.size': 3.2, 'ytick.major.size': 3.2,
})
with (root / 'bench_data/exp6_v10_pool_index.csv').open(encoding='utf-8-sig', newline='') as f:
    rows = list(csv.DictReader(f))
pool = {(int(r['threads']), r['variant']): r for r in rows if r['section'] == 'POOL'}
indexes = {(r['metric_name'][:2], r['variant']): r for r in rows if r['section'] == 'INDEX'}
assert len(pool) == 8 and len(indexes) == 12
navy, black = '#17517D', '#121212'
fig = plt.figure(figsize=(168 / 25.4, 108 / 25.4))
threads = (1, 4, 8, 16)
for left, field, title, unit, ticks, limit, fmt in (
        (.097, 'throughput_ops_s', '(a)  读取事务吞吐量', '吞吐量（次 / 秒）',
         [0, 4500, 9000, 13500, 18000], 20500, '.0f'),
        (.602, 'p95_ms', '(b)  读取事务 P95', '响应时间（ms）',
         [0, 3, 6, 9, 12], 13.7, '.3f')):
    ax = fig.add_axes((left, .625, .376, .284))
    for variant, label, color, marker, ls in (
            ('SHORT_CONN', '短连接', black, 's', '--'), ('JDK_POOL', '连接复用', navy, 'o', '-')):
        values = [float(pool[(c, variant)][field]) for c in threads]
        ax.plot(threads, values, label=label, color=color, lw=1.24, marker=marker,
                markerfacecolor='white' if ls == '--' else color, ms=4.05, ls=ls, mew=.9)
        ax.annotate(format(values[-1], fmt), (16, values[-1]), xytext=(0, 4.9),
                    textcoords='offset points', color=color, ha='center', fontsize=7.6,
                    bbox=dict(fc='white',ec='none',pad=.38), zorder=8)
    ax.set(ylim=(0, limit), xlim=(-.2, 18.55), xticks=threads, yticks=ticks, ylabel=unit)
    ax.grid(axis='y')
    ax.tick_params(top=True, right=True, labelsize=7.8)
    ax.set_xlabel('并发线程数', labelpad=1.4)
    fig.text(left + .188, .483, title, va='center', ha='center', fontsize=8.7)
    if field == 'p95_ms':
        fig.legend(*ax.get_legend_handles_labels(), loc='upper center',
                   bbox_to_anchor=(.51, 1.003), ncol=2, frameon=False, columnspacing=2.0)
ax = fig.add_axes((.183, .154, .772, .261))
names = ['历史包裹', '超期扫描', '站内通知', '操作日志', '短信记录', '过期订单']
pos = list(range(5, -1, -1))
for variant, label, h, color, face, hatch in (
        ('V8_NO_INDEX', '增设前', .192, black, 'white', '////'),
        ('V9_9_INDEXES', '增设后', -.192, navy, navy, None)):
    values = [float(indexes[('Q' + str(q), variant)]['p50_ms']) * 1000 for q in range(1, 7)]
    ax.barh([y + h for y in pos], values, height=.327, color=face, edgecolor=color,
            lw=.7, label=label, hatch=hatch)
    for y, value in zip(pos, values):
        ax.text(value + .39, y + h, format(value, '.1f'), color=color,
                ha='left', va='center', fontsize=7.45,
                bbox=dict(fc='white',ec='none',pad=.37), zorder=8)
ax.set(xlim=(0, 32.5), ylim=(-.62, 5.62), xticks=[0, 5, 10, 15, 20, 25, 30])
ax.set_yticks(pos, ['Q%d  %s' % (q, name) for q, name in enumerate(names, 1)])
ax.set_xlabel('单次查询 P50（μs）', labelpad=1.35)
ax.tick_params(axis='x', top=True, labelsize=7.8)
ax.tick_params(axis='y', length=0, pad=5)
ax.legend(loc='upper right', framealpha=1, fancybox=False, edgecolor='black',
          fontsize=7.6, handlelength=1.8, handleheight=.79, borderpad=.37, labelspacing=.32)
ax.grid(axis='x')
fig.text(.51, .023, '(c)  增设 9 个辅助索引前后的查询中位数（每组 120 次）',
         ha='center', va='center', fontsize=8.75)
stem = args.out / 'fig49'
for ext in ('pdf', 'svg', 'png'):
    fig.savefig(stem.with_suffix('.' + ext), dpi=600)
plt.close(fig)
with pymupdf.open(stem.with_suffix('.pdf')) as doc:
    for suffix, colors, dpi in [('pdf_preview', pymupdf.csRGB, 350),
                                ('gray_preview', pymupdf.csGRAY, 350),
                                ('readme', pymupdf.csRGB, 190)]:
        doc[0].get_pixmap(dpi=dpi, colorspace=colors).save(args.out / ('fig49_' + suffix + '.png'))
    assert '\ufffd' not in doc[0].get_text()
(args.out / 'fig49_data.json').write_text(json.dumps(rows, ensure_ascii=False, indent=2) + '\n',
                                          encoding='utf-8')
