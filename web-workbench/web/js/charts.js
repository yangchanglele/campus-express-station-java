(() => {
  'use strict';

  const { el, svgEl } = window.StationCore;

  function addDaysIso(isoDate, offset) {
    const [y, m, d] = isoDate.split('-').map(Number);
    const dt = new Date(Date.UTC(y, m - 1, d + offset));
    const mm = String(dt.getUTCMonth() + 1).padStart(2, '0');
    const dd = String(dt.getUTCDate()).padStart(2, '0');
    return { full: `${dt.getUTCFullYear()}-${mm}-${dd}`, short: `${mm}/${dd}` };
  }

  function buildTrendChart(report) {
    const defaultSummary = `累计 ${report.total30Days} 件 · 今日 ${report.todayCount} 件`;
    const summaryEl = el('span', { className: 'stat2-panel-sub', text: defaultSummary });

    const W = 1080, H = 180, L = 58, R = W - 20, T = 12, B = H - 28;
    const days = report.days;
    const peak = Math.max(1, ...days);
    const step = peak <= 12 ? 3 : Math.ceil(peak / 4);
    const maxY = Math.max(15, Math.ceil((peak * 1.25) / step) * step);
    const tickCount = Math.round(maxY / step);
    const stride = (R - L) / Math.max(1, days.length - 1);

    const xs = [], ys = [];
    for (let i = 0; i < days.length; i++) {
      xs.push(L + stride * i);
      ys.push(B - (days[i] * (B - T)) / maxY);
    }

    let selected = -1;
    const svg = svgEl('svg', { className: 'chart-svg', viewBox: `0 0 ${W} ${H}`, role: 'img', 'aria-label': '近 30 天入库量趋势图' });

    for (let i = 0; i <= tickCount; i++) {
      const val = i * step;
      const y = B - ((B - T) * val) / maxY;
      svg.appendChild(svgEl('line', { x1: L, y1: y, x2: R, y2: y, stroke: '#C8CDD3', 'stroke-width': 0.85, 'stroke-dasharray': '2.5 2.5' }));
      svg.appendChild(svgEl('line', { x1: L, y1: y, x2: L + 6, y2: y, stroke: '#000000', 'stroke-width': 1.15 }));
      svg.appendChild(svgEl('line', { x1: R - 6, y1: y, x2: R, y2: y, stroke: '#000000', 'stroke-width': 1.15 }));
      svg.appendChild(svgEl('text', { x: L - 9, y: y + 4.2, 'text-anchor': 'end', fill: '#000000', 'font-family': 'Times New Roman, serif', 'font-size': 12.5, 'font-weight': 700 }, val));
    }

    for (let i = 0; i < days.length; i++) {
      if (i % 5 === 0 || i === days.length - 1) {
        const d = addDaysIso(report.firstDate, i);
        svg.appendChild(svgEl('line', { x1: xs[i], y1: T, x2: xs[i], y2: B, stroke: '#C8CDD3', 'stroke-width': 0.85, 'stroke-dasharray': '2.5 2.5' }));
        svg.appendChild(svgEl('line', { x1: xs[i], y1: B, x2: xs[i], y2: B - 6, stroke: '#000000', 'stroke-width': 1.15 }));
        svg.appendChild(svgEl('line', { x1: xs[i], y1: T, x2: xs[i], y2: T + 6, stroke: '#000000', 'stroke-width': 1.15 }));
        svg.appendChild(svgEl('text', { x: xs[i], y: B + 19, 'text-anchor': 'middle', fill: '#000000', 'font-family': 'Times New Roman, serif', 'font-size': 12.5, 'font-weight': 700 }, d.short));
      }
    }

    const cursorLine = svgEl('line', { x1: xs[days.length - 1], y1: T, x2: xs[days.length - 1], y2: B, stroke: '#9B1C1C', 'stroke-width': 1.1, 'stroke-dasharray': '3 3', opacity: 0 });
    svg.appendChild(cursorLine);
    const linePts = xs.map((x, i) => `${x.toFixed(1)},${ys[i].toFixed(1)}`).join(' ');
    svg.appendChild(svgEl('polyline', { points: linePts, fill: 'none', stroke: '#000000', 'stroke-width': 1.85, 'stroke-linejoin': 'miter' }));
    for (let i = 0; i < days.length; i++) {
      svg.appendChild(svgEl('circle', { cx: xs[i], cy: ys[i], r: 3.4, fill: '#FFFFFF', stroke: '#000000', 'stroke-width': 1.55 }));
    }

    const activeRing = svgEl('circle', { cx: xs[days.length - 1], cy: ys[days.length - 1], r: 5.8, fill: 'none', stroke: '#9B1C1C', 'stroke-width': 1.6, opacity: 0 });
    const activeDot = svgEl('circle', { cx: xs[days.length - 1], cy: ys[days.length - 1], r: 2.8, fill: '#9B1C1C', opacity: 0 });
    svg.appendChild(activeRing);
    svg.appendChild(activeDot);

    svg.appendChild(svgEl('rect', { x: L, y: T, width: R - L, height: B - T, fill: 'none', stroke: '#000000', 'stroke-width': 1.35 }));

    const midY = (T + B) / 2;
    svg.appendChild(svgEl('text', {
      x: 17, y: midY, 'text-anchor': 'middle',
      transform: `rotate(-90 17 ${midY})`,
      fill: '#000000', 'font-family': 'LXGW WenKai, serif', 'font-size': 13, 'font-weight': 700,
    }, '日入库量（件）'));

    svg.appendChild(svgEl('rect', { x: L + 10, y: T + 7, width: 224, height: 24, fill: '#FFFFFF', stroke: '#000000', 'stroke-width': 1.0 }));
    svg.appendChild(svgEl('line', { x1: L + 18, y1: T + 19, x2: L + 44, y2: T + 19, stroke: '#000000', 'stroke-width': 1.8 }));
    svg.appendChild(svgEl('circle', { cx: L + 31, cy: T + 19, r: 3.2, fill: '#FFFFFF', stroke: '#000000', 'stroke-width': 1.5 }));
    svg.appendChild(svgEl('text', { x: L + 52, y: T + 23.5, fill: '#000000', 'font-family': 'LXGW WenKai, serif', 'font-size': 12.5, 'font-weight': 700 }, `近 30 日入库（累计 ${report.total30Days} 件）`));

    function updateCursor(idx) {
      selected = idx;
      if (idx >= 0) {
        activeRing.setAttribute('cx', xs[idx]);
        activeRing.setAttribute('cy', ys[idx]);
        activeRing.setAttribute('opacity', 1);
        activeDot.setAttribute('cx', xs[idx]);
        activeDot.setAttribute('cy', ys[idx]);
        activeDot.setAttribute('opacity', 1);
        cursorLine.setAttribute('x1', xs[idx]);
        cursorLine.setAttribute('x2', xs[idx]);
        cursorLine.setAttribute('opacity', 1);
        const d = addDaysIso(report.firstDate, idx);
        summaryEl.textContent = `${d.full} 入库 ${days[idx]} 件`;
        summaryEl.className = 'stat2-panel-sub is-active';
      } else {
        activeRing.setAttribute('opacity', 0);
        activeDot.setAttribute('opacity', 0);
        cursorLine.setAttribute('opacity', 0);
        summaryEl.textContent = defaultSummary;
        summaryEl.className = 'stat2-panel-sub';
      }
    }

    for (let i = 0; i < days.length; i++) {
      const hit = svgEl('rect', {
        x: Math.max(L - 6, L + (i - 0.5) * stride), y: T, width: stride, height: B - T, fill: 'transparent', style: 'cursor:pointer',
      });
      const d = addDaysIso(report.firstDate, i);
      hit.appendChild(svgEl('title', null, `${d.full} 入库 ${days[i]} 件`));
      hit.addEventListener('mouseenter', () => updateCursor(i));
      hit.addEventListener('click', () => updateCursor(i));
      svg.appendChild(hit);
    }
    svg.addEventListener('mouseleave', () => updateCursor(-1));

    const panel = el('div', { className: 'stat2-grid-top', tabindex: '0' },
      el('div', { className: 'stat2-panel-head' },
        el('span', { className: 'stat2-panel-title', text: '近 30 天包裹入库趋势' }),
        summaryEl
      ),
      svg
    );
    panel.addEventListener('keydown', (e) => {
      if (e.key === 'ArrowLeft') { e.preventDefault(); updateCursor(selected < 0 ? 28 : Math.max(0, selected - 1)); }
      else if (e.key === 'ArrowRight') { e.preventDefault(); updateCursor(selected < 0 ? 0 : Math.min(29, selected + 1)); }
      else if (e.key === 'Escape') { updateCursor(-1); }
    });
    return panel;
  }

  function buildRankingChart(report, deps) {
    const defaultSummary = `共 ${report.waitingCount} 件待取`;
    const summaryEl = el('span', { className: 'stat2-panel-sub', text: defaultSummary });
    const panel = el('div', { className: 'stat2-panel' },
      el('div', { className: 'stat2-panel-head' },
        el('span', { className: 'stat2-panel-title', text: '在库滞留时长前十' }),
        summaryEl
      )
    );

    const items = (report.top || []).slice(0, 10);
    if (items.length === 0) {
      panel.appendChild(el('div', { className: 'table-empty' },
        el('div', { className: 'table-empty-title', text: '暂无待取包裹' })
      ));
      return panel;
    }

    const rowH = 18.5;
    const W = 540, L = 98, R = 444, T = 8, B = T + items.length * rowH + 6, H = B + 23;
    const maxMin = Math.max(1, items[0].ageMinutes);
    const svg = svgEl('svg', { className: 'chart-svg', viewBox: `0 0 ${W} ${H}`, role: 'img', 'aria-label': '在库滞留时长前十排行' });

    for (const frac of [0.25, 0.5, 0.75]) {
      const xx = L + (R - L) * frac;
      svg.appendChild(svgEl('line', { x1: xx, y1: T, x2: xx, y2: B, stroke: '#CBD5E1', 'stroke-width': 0.85, 'stroke-dasharray': '2.5 2.5' }));
    }

    items.forEach((p, i) => {
      const yy = T + 4 + i * rowH;
      const bw = Math.max(4, ((R - L - 8) * p.ageMinutes) / maxMin);
      const col = p.overdue ? '#9B1C1C' : '#1A1A1A';
      const durTxt = p.ageMinutes >= 1440
        ? `${Math.floor(p.ageMinutes / 1440)}天${String(Math.floor((p.ageMinutes % 1440) / 60)).padStart(2, '0')}时`
        : `${Math.max(1, Math.floor(p.ageMinutes / 60))}小时`;

      const g = svgEl('g', { style: 'cursor:pointer' });
      g.appendChild(svgEl('title', null, `${p.tracking}（货位 ${p.slotId}）滞留 ${deps.formatDuration(p.ageMinutes)}`));
      g.appendChild(svgEl('text', { x: L - 8, y: yy + 10.2, 'text-anchor': 'end', fill: '#000000', 'font-family': 'Times New Roman, Georgia, serif', 'font-size': 12, 'font-weight': 700 }, p.tracking));
      g.appendChild(svgEl('rect', { x: L, y: yy, width: bw, height: 12, fill: col, stroke: '#000000', 'stroke-width': 0.9 }));
      g.appendChild(svgEl('text', { x: R + 8, y: yy + 10.2, fill: p.overdue ? '#9B1C1C' : '#000000', 'font-family': 'LXGW WenKai, serif', 'font-size': 11.5, 'font-weight': 700 }, durTxt));
      g.addEventListener('mouseenter', () => {
        summaryEl.textContent = `货位 ${p.slotId} · ${p.overdue ? '已超时' : '免费期内'} · 点击查详情`;
        summaryEl.className = 'stat2-panel-sub is-active';
      });
      g.addEventListener('mouseleave', () => {
        summaryEl.textContent = defaultSummary;
        summaryEl.className = 'stat2-panel-sub';
      });
      g.addEventListener('click', () => deps.onSelectTracking(p.tracking));
      svg.appendChild(g);
    });

    svg.appendChild(svgEl('rect', { x: L, y: T, width: R - L, height: B - T, fill: 'none', stroke: '#000000', 'stroke-width': 1.3 }));
    svg.appendChild(svgEl('text', { x: (L + R) / 2, y: B + 17.5, 'text-anchor': 'middle', fill: '#000000', 'font-family': 'LXGW WenKai, serif', 'font-size': 12, 'font-weight': 700 }, '滞留时长（深红=已超时，纯黑=免费期内）'));
    panel.appendChild(svg);
    return panel;
  }

  function buildUsageChart(report, weightedRatio, deps) {
    const defaultSummary = `全站加权利用率 ${(weightedRatio * 100).toFixed(1)}%`;
    const summaryEl = el('span', { className: 'stat2-panel-sub', text: defaultSummary });
    const panel = el('div', { className: 'stat2-panel' },
      el('div', { className: 'stat2-panel-head' },
        el('span', { className: 'stat2-panel-title', text: '各货区货架利用率（已占 / 启用）' }),
        summaryEl
      )
    );

    const zones = report.zones || [];
    if (zones.length === 0) {
      panel.appendChild(el('div', { className: 'table-empty' },
        el('div', { className: 'table-empty-title', text: '暂无已启用货位' })
      ));
      return panel;
    }

    const W = 490, H = 224, L = 54, R = W - 18, T = 10, B = H - 32;
    const svg = svgEl('svg', { className: 'chart-svg', viewBox: `0 0 ${W} ${H}`, role: 'img', 'aria-label': '各区货架利用率柱状图' });

    for (let i = 0; i <= 4; i++) {
      const y = B - ((B - T) * i) / 4;
      svg.appendChild(svgEl('line', { x1: L, y1: y, x2: R, y2: y, stroke: '#CBD5E1', 'stroke-width': 0.85, 'stroke-dasharray': '2.5 2.5' }));
      svg.appendChild(svgEl('line', { x1: L, y1: y, x2: L + 5, y2: y, stroke: '#000000', 'stroke-width': 1.15 }));
      svg.appendChild(svgEl('line', { x1: R - 5, y1: y, x2: R, y2: y, stroke: '#000000', 'stroke-width': 1.15 }));
      svg.appendChild(svgEl('text', { x: L - 8, y: y + 4.2, 'text-anchor': 'end', fill: '#000000', 'font-family': 'Times New Roman, serif', 'font-size': 12.5, 'font-weight': 700 }, `${i * 25}%`));
    }

    const avgY = B - (B - T) * Math.min(1, Math.max(0, weightedRatio));
    svg.appendChild(svgEl('line', { x1: L, y1: avgY, x2: R, y2: avgY, stroke: '#9B1C1C', 'stroke-width': 1.45, 'stroke-dasharray': '5 3' }));

    const stride = (R - L) / zones.length;
    const barW = Math.min(54, Math.round(stride * 0.52));

    zones.forEach((z, idx) => {
      const cx = L + (idx + 0.5) * stride;
      const barH = Math.round((B - T) * z.ratio);
      const pctText = (z.ratio * 100).toFixed(1) + '%';
      const g = svgEl('g', { style: 'cursor:pointer' });
      g.appendChild(svgEl('title', null, `${z.name}：占用 ${z.occupied} / 启用 ${z.capacity}（${pctText}）`));

      let barRect = null;
      if (z.occupied > 0) {
        const drawH = Math.max(6, barH);
        barRect = svgEl('rect', { x: cx - barW / 2, y: B - drawH, width: barW, height: drawH, fill: '#1A1A1A', stroke: '#000000', 'stroke-width': 1.15 });
        g.appendChild(barRect);
      }

      if (barH >= 30) {
        const insideY = B - barH / 2 + 4.5;
        g.appendChild(svgEl('text', { x: cx, y: insideY, 'text-anchor': 'middle', fill: '#FFFFFF', 'font-family': 'Times New Roman, serif', 'font-size': 13, 'font-weight': 700 }, pctText));
      } else {
        const aboveY = Math.min(B - barH - 8, avgY - 8);
        g.appendChild(svgEl('rect', { x: cx - 22, y: aboveY - 12, width: 44, height: 15, fill: '#FFFFFF' }));
        g.appendChild(svgEl('text', { x: cx, y: aboveY, 'text-anchor': 'middle', fill: '#000000', 'font-family': 'Times New Roman, serif', 'font-size': 12.5, 'font-weight': 700 }, pctText));
      }

      g.appendChild(svgEl('text', { x: cx, y: B + 20, 'text-anchor': 'middle', fill: '#000000', 'font-family': 'LXGW WenKai, serif', 'font-size': 12.5, 'font-weight': 700 }, `${z.name} ${z.occupied}/${z.capacity}`));

      g.addEventListener('mouseenter', () => {
        if (barRect) barRect.setAttribute('fill', '#880000');
        summaryEl.textContent = `${z.name}  ${z.occupied}/${z.capacity}（${pctText}）· 点击查货架`;
        summaryEl.className = 'stat2-panel-sub is-active';
      });
      g.addEventListener('mouseleave', () => {
        if (barRect) barRect.setAttribute('fill', '#1A1A1A');
        summaryEl.textContent = defaultSummary;
        summaryEl.className = 'stat2-panel-sub';
      });
      g.addEventListener('click', () => deps.onSelectZone(z.name));
      svg.appendChild(g);
    });

    const legW = 166;
    svg.appendChild(svgEl('rect', { x: R - legW - 8, y: T + 7, width: legW, height: 24, fill: '#FFFFFF', stroke: '#000000', 'stroke-width': 1.0 }));
    svg.appendChild(svgEl('line', { x1: R - legW, y1: T + 19, x2: R - legW + 24, y2: T + 19, stroke: '#9B1C1C', 'stroke-width': 1.5, 'stroke-dasharray': '4 2.5' }));
    svg.appendChild(svgEl('text', { x: R - legW + 30, y: T + 23.5, fill: '#000000', 'font-family': 'LXGW WenKai, serif', 'font-size': 12, 'font-weight': 700 }, `加权总利用 ${(weightedRatio * 100).toFixed(1)}%`));

    svg.appendChild(svgEl('rect', { x: L, y: T, width: R - L, height: B - T, fill: 'none', stroke: '#000000', 'stroke-width': 1.35 }));
    panel.appendChild(svg);
    return panel;
  }

  function renderAnalyticsPage(container, report, counts, deps) {
    if (!report) return;
    let totOcc = 0, totCap = 0;
    for (const z of (report.zones || [])) {
      totOcc += z.occupied;
      totCap += z.capacity;
    }
    const weightedPct = totCap > 0 ? ((totOcc * 100) / totCap).toFixed(1) : '0.0';

    const kpiBar = el('div', { className: 'analytics-kpi-bar' },
      el('div', { className: 'analytics-kpi-title', text: '数据统计分析' }),
      el('div', { className: 'analytics-kpi-metrics' },
        el('span', null, '近 30 天入库 ', el('b', { text: String(report.total30Days) }), ' 件'),
        el('span', null, '今日入库 ', el('b', { text: String(report.todayCount) }), ' 件'),
        el('span', null, '在库待取 ', el('b', { text: String(report.waitingCount) }), ' 件'),
        el('span', null, '已超时 ', el('b', { className: counts.late > 0 ? 'is-alert' : '', text: String(counts.late) }), ' 件'),
        el('span', null, '加权总利用率 ', el('b', { text: `${weightedPct}%` }))
      )
    );

    const wrap = el('div', { className: 'analytics-wrap' },
      kpiBar,
      buildTrendChart(report),
      el('div', { className: 'stat2-grid-lower' },
        buildRankingChart(report, deps),
        buildUsageChart(report, totCap > 0 ? totOcc / totCap : 0, deps)
      )
    );
    container.appendChild(wrap);
  }

  window.StationCharts = { renderAnalyticsPage, addDaysIso };
})();
