(() => {
  'use strict';

  const STORAGE_TOKEN_KEY = 'campus_station_token';

  const PAGES = {
    PARCEL: { key: 'PARCEL', label: '包裹台账', short: '台账', glyph: 'parcel' },
    DELEGATED: { key: 'DELEGATED', label: '代取任务', short: '代取', glyph: 'delegation' },
    POOL: { key: 'POOL', label: '代取广场', short: '广场', glyph: 'delegation' },
    OUTBOUND: { key: 'OUTBOUND', label: '在线寄件', short: '寄件', glyph: 'parcel' },
    WALLET: { key: 'WALLET', label: '钱包收银', short: '钱包', glyph: 'type' },
    OVERDUE: { key: 'OVERDUE', label: '超时预警', short: '预警', glyph: 'warning' },
    CHART: { key: 'CHART', label: '数据统计', short: '统计', glyph: 'chart' },
    NOTICE: { key: 'NOTICE', label: '通知短信', short: '通知', glyph: 'notice' },
    LOG: { key: 'LOG', label: '操作日志', short: '日志', glyph: 'log' },
    STUDENT: { key: 'STUDENT', label: '学生管理', short: '学生', glyph: 'student' },
    SLOT: { key: 'SLOT', label: '货架管理', short: '货架', glyph: 'shelf' },
    TYPE: { key: 'TYPE', label: '类型费率', short: '费率', glyph: 'type' },
  };

  // SVG icon paths shared with desktop workbench (24x24 viewBox)
  const ICONS = {
    logo: '<rect x="3" y="3" width="18" height="18" rx="4"/><line x1="3" y1="9" x2="21" y2="9"/><line x1="9" y1="3" x2="9" y2="9"/><line x1="15" y1="3" x2="15" y2="9"/><polyline points="8 15 11 18 16 12"/>',
    menu: '<line x1="3" y1="6" x2="21" y2="6"/><line x1="3" y1="12" x2="21" y2="12"/><line x1="3" y1="18" x2="21" y2="18"/>',
    log: '<rect x="4" y="2" width="16" height="20" rx="2"/><line x1="8" y1="7" x2="16" y2="7"/><line x1="8" y1="12" x2="16" y2="12"/><line x1="8" y1="17" x2="13" y2="17"/>',
    parcel: '<polyline points="2 7 12 2 22 7 22 17 12 22 2 17 2 7 12 12 22 7"/><line x1="12" y1="12" x2="12" y2="22"/><line x1="7" y1="4.5" x2="17" y2="9.5"/>',
    delegation: '<polyline points="3 8 21 8 16 3"/><polyline points="21 16 3 16 8 21"/>',
    notice: '<rect x="2" y="4" width="20" height="16" rx="2"/><polyline points="2 6 12 13 22 6"/>',
    chart: '<polyline points="3 3 3 21 22 21"/><line x1="8" y1="17" x2="8" y2="11"/><line x1="14" y1="17" x2="14" y2="5"/><line x1="20" y1="17" x2="20" y2="8"/>',
    student: '<circle cx="12" cy="7" r="4"/><path d="M4 20a8 8 0 0 1 16 0"/>',
    shelf: '<rect x="3" y="3" width="7" height="7" rx="1.5"/><rect x="14" y="3" width="7" height="7" rx="1.5"/><rect x="3" y="14" width="7" height="7" rx="1.5"/><rect x="14" y="14" width="7" height="7" rx="1.5"/>',
    type: '<polygon points="3 3 13 3 21 11 11 21 3 13 3 3"/><circle cx="8.5" cy="8.5" r="1.5"/>',
    warning: '<circle cx="12" cy="12" r="10"/><polyline points="12 6 12 12 16 14"/>',
    plus: '<line x1="4" y1="12" x2="20" y2="12"/><line x1="12" y1="4" x2="12" y2="20"/>',
    pickup: '<rect x="3" y="3" width="18" height="18" rx="2"/><polyline points="7 12 10.5 15.5 17 9"/>',
    edit: '<polygon points="3 21 4 15 17 2 22 7 9 20 3 21"/><line x1="14" y1="5" x2="19" y2="10"/>',
    search: '<circle cx="10.5" cy="10.5" r="6.5"/><line x1="15.5" y1="15.5" x2="21" y2="21"/>',
    export: '<polyline points="4 15 4 20 20 20 20 15"/><line x1="12" y1="3" x2="12" y2="15"/><polyline points="7 10 12 15 17 10"/>',
    refresh: '<path d="M20.5 12a8.5 8.5 0 1 1-2.5-6.05"/><polyline points="20 2 20 7 14 7"/>',
    eye: '<path d="M2 12s3.5-6 10-6 10 6 10 6-3.5 6-10 6-10-6-10-6z"/><circle cx="12" cy="12" r="2.8"/>',
    clear: '<line x1="6" y1="6" x2="18" y2="18"/><line x1="18" y1="6" x2="6" y2="18"/>',
    reset: '<polyline points="1 4 1 10 7 10"/><path d="M3.51 15a9 9 0 1 0 2.13-9.36L1 10"/>',
  };

  function icon(name, size = 16, color = 'currentColor') {
    const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
    svg.setAttribute('class', 'svg-icon');
    svg.setAttribute('width', String(size));
    svg.setAttribute('height', String(size));
    svg.setAttribute('viewBox', '0 0 24 24');
    svg.setAttribute('fill', 'none');
    svg.setAttribute('stroke', color);
    svg.setAttribute('stroke-width', '1.75');
    svg.setAttribute('stroke-linecap', 'round');
    svg.setAttribute('stroke-linejoin', 'round');
    svg.setAttribute('aria-hidden', 'true');
    svg.innerHTML = ICONS[name] || ICONS.parcel;
    return svg;
  }

  function el(tag, attrs, ...children) {
    const node = document.createElement(tag);
    if (attrs) {
      for (const [k, v] of Object.entries(attrs)) {
        if (v == null || v === false) continue;
        if (k === 'className') node.className = v;
        else if (k === 'text') node.textContent = v;
        else if (k === 'style' && typeof v === 'object') Object.assign(node.style, v);
        else if (k.startsWith('on') && typeof v === 'function') node.addEventListener(k.slice(2).toLowerCase(), v);
        else if (v === true) node.setAttribute(k, '');
        else node.setAttribute(k, String(v));
      }
    }
    for (const child of children) {
      if (child == null || child === false) continue;
      if (typeof child === 'string' || typeof child === 'number') {
        node.appendChild(document.createTextNode(String(child)));
      } else if (Array.isArray(child)) {
        child.forEach((c) => { if (c != null) node.appendChild(typeof c === 'string' ? document.createTextNode(c) : c); });
      } else {
        node.appendChild(child);
      }
    }
    return node;
  }

  function svgEl(tag, attrs, text) {
    const node = document.createElementNS('http://www.w3.org/2000/svg', tag);
    if (attrs) {
      for (const [k, v] of Object.entries(attrs)) {
        if (v != null) node.setAttribute(k === 'className' ? 'class' : k, String(v));
      }
    }
    if (text != null) node.textContent = String(text);
    return node;
  }

  function yuan(cents) {
    const num = Number(cents || 0);
    return '¥' + (num / 100).toFixed(2);
  }

  function yuanPlain(cents) {
    return (Number(cents || 0) / 100).toFixed(2);
  }

  function shortDate(ts) {
    if (!ts) return '—';
    return ts.length === 19 ? ts.slice(5, 16) : ts;
  }

  function fullDate(ts) {
    return ts || '—';
  }

  function detectCarrier(tracking) {
    const t = String(tracking || '').trim().toUpperCase();
    if (!t) return '其他快递';
    if (t.startsWith('SF')) return '顺丰速运';
    if (t.startsWith('JD')) return '京东物流';
    if (t.startsWith('YT')) return '圆通速递';
    if (t.startsWith('ZTO') || t.startsWith('ZT')) return '中通快递';
    if (t.startsWith('STO') || t.startsWith('ST')) return '申通快递';
    if (t.startsWith('YD')) return '韵达快递';
    if (t.startsWith('JT')) return '极兔速递';
    if (t.startsWith('EMS') || t.startsWith('EA') || t.startsWith('EB') || t.startsWith('EE')) return '邮政EMS';
    if (t.startsWith('DB') || t.startsWith('DPK')) return '德邦快递';
    if (t.startsWith('ZZU') || t.startsWith('DEMO') || t.startsWith('HIST')) return '校内驿站';
    if (/^[0-9]{10,16}$/.test(t)) {
      if (t.startsWith('73') || t.startsWith('75') || t.startsWith('78')) return '中通快递';
      if (t.startsWith('77')) return '申通快递';
      if (t.startsWith('31') || t.startsWith('43') || t.startsWith('46')) return '韵达快递';
      if (t.startsWith('10') || t.startsWith('11') || t.startsWith('98')) return '邮政EMS';
    }
    return '其他快递';
  }

  /**
   * 通过 Authorization / X-Station-Token Header 安全拉取鉴权图片并转为 Blob URL，
   * 彻底消灭 URL Query `?token=...` 泄露至访问日志与浏览器历史的风险。
   */
  function loadAuthedImageInto(container, url, token, opts = {}) {
    const { alt = '图片', className = '', activeUrls = null, fallbackText = '图片加载失败' } = opts;
    container.innerHTML = '';
    container.appendChild(el('span', { style: { fontSize: '12px', textAlign: 'center' }, text: '正在安全加载…' }));
    const headers = token ? { Authorization: 'Bearer ' + token, 'X-Station-Token': token } : {};
    fetch(url, { headers, cache: 'no-store' })
      .then((res) => {
        if (!res.ok) throw new Error(`HTTP ${res.status}`);
        return res.blob();
      })
      .then((blob) => {
        const blobUrl = URL.createObjectURL(blob);
        if (Array.isArray(activeUrls)) activeUrls.push(blobUrl);
        container.innerHTML = '';
        container.appendChild(el('img', {
          className,
          src: blobUrl,
          alt,
        }));
      })
      .catch(() => {
        container.innerHTML = '';
        container.appendChild(el('span', { style: { fontSize: '12px', textAlign: 'center', color: '#9B1C1C' }, text: fallbackText }));
      });
  }

  window.StationCore = {
    STORAGE_TOKEN_KEY,
    PAGES,
    ICONS,
    icon,
    el,
    svgEl,
    yuan,
    yuanPlain,
    shortDate,
    fullDate,
    detectCarrier,
    loadAuthedImageInto,
  };
})();
