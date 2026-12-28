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

  const state = {
    token: sessionStorage.getItem(STORAGE_TOKEN_KEY) || '',
    snapshot: null,
    page: 'PARCEL',
    busy: false,
    names: new Map(),
    kinds: new Map(),
    occupied: new Map(),
    activeDelegations: new Map(),
    latestDelegations: new Map(),
    openCases: new Map(),
    latestCases: new Map(),
    openPoolByParcel: new Map(),
    creditByStudent: new Map(),
    tableUi: {}, // page -> { q, filterIdx, sortCol, sortDir, selectedKey }
    noticeTab: 'SMS', // 'SMS' | 'NOTICE'
    activeTableCtx: null,
    dbHealth: { status: 'checking', mode: '数据库连接', latencyMs: null, canResetDemo: false },
  };

  function railLabel(key) {
    if (isStudent() && key === 'PARCEL') return '我的';
    if (key === 'WALLET' && !isStudent()) return '收银';
    if (key === 'STUDENT' && isAdmin()) return '账号';
    return PAGES[key]?.short || PAGES[key]?.label || key;
  }

  function updateHealthBadges() {
    const h = state.dbHealth;
    document.querySelectorAll('[data-db-health]').forEach((btn) => {
      const sq = btn.querySelector('.db-health-square');
      const txt = btn.querySelector('.db-health-text');
      const meta = btn.querySelector('.db-health-meta');
      if (sq) {
        sq.className = 'db-health-square ' + (h.status === 'online' ? 'is-online' : h.status === 'offline' ? 'is-offline' : 'is-checking');
      }
      if (txt) {
        const stateText = h.status === 'online' ? '在线' : h.status === 'offline' ? '连接断开' : '检测中…';
        txt.textContent = `${h.mode} · ${stateText}`;
      }
      if (meta) {
        meta.textContent = (h.status === 'online' && h.latencyMs != null) ? `${h.latencyMs} ms` : '';
        meta.hidden = !(h.status === 'online' && h.latencyMs != null);
      }
      btn.title = h.status === 'online'
        ? `数据库连接正常（往返 ${h.latencyMs ?? '—'} ms），点击立即重测`
        : h.status === 'offline'
          ? '数据库连接不可达，点击重试连通性检测'
          : '正在检测数据库连接状态…';
    });
    document.querySelectorAll('[data-reset-demo-btn]').forEach((btn) => {
      btn.hidden = !h.canResetDemo;
    });
  }

  let healthReqSeq = 0;
  let healthPollTimer = null;

  function ensureHealthPolling() {
    if (healthPollTimer != null) return;
    healthPollTimer = setInterval(() => {
      if (document.visibilityState === 'visible') {
        probeDbHealth(true);
      }
    }, 30000);
  }

  async function probeDbHealth(silent = false) {
    const seq = ++healthReqSeq;
    if (!silent) {
      state.dbHealth = { ...state.dbHealth, status: 'checking' };
      updateHealthBadges();
    }
    const t0 = performance.now();
    const ctrl = typeof AbortController !== 'undefined' ? new AbortController() : null;
    const timer = ctrl ? setTimeout(() => ctrl.abort(), 4500) : null;
    try {
      const res = await fetch('api/health', { cache: 'no-store', signal: ctrl ? ctrl.signal : undefined });
      const data = await res.json().catch(() => null);
      if (seq !== healthReqSeq) return;
      const rtt = Math.max(1, Math.round(performance.now() - t0));
      if (res.ok && data && data.ok) {
        state.dbHealth = {
          status: 'online',
          mode: data.mode || state.dbHealth.mode || '数据库连接',
          latencyMs: typeof data.latencyMs === 'number' ? data.latencyMs : rtt,
          canResetDemo: Boolean(data.canResetDemo),
        };
      } else {
        state.dbHealth = {
          status: 'offline',
          mode: (data && data.mode) || state.dbHealth.mode || '数据库连接',
          latencyMs: null,
          canResetDemo: data && typeof data.canResetDemo === 'boolean' ? data.canResetDemo : state.dbHealth.canResetDemo,
        };
      }
    } catch {
      if (seq !== healthReqSeq) return;
      state.dbHealth = {
        status: 'offline',
        mode: state.dbHealth.mode || '数据库连接',
        latencyMs: null,
        canResetDemo: state.dbHealth.canResetDemo,
      };
    } finally {
      if (timer != null) clearTimeout(timer);
    }
    updateHealthBadges();
  }

  function buildDbHealthBadge() {
    const h = state.dbHealth;
    const sqClass = h.status === 'online' ? 'is-online' : h.status === 'offline' ? 'is-offline' : 'is-checking';
    const stateText = h.status === 'online' ? '在线' : h.status === 'offline' ? '连接断开' : '检测中…';
    return el('button', {
      type: 'button',
      className: 'db-health-pill',
      'data-db-health': '1',
      title: '点击重新检测数据库连通状态',
      onClick: () => probeDbHealth(),
    },
      el('span', { className: `db-health-square ${sqClass}`, 'aria-hidden': 'true' }),
      el('span', { className: 'db-health-text', text: `${h.mode} · ${stateText}` }),
      el('span', {
        className: 'db-health-meta',
        hidden: !(h.status === 'online' && h.latencyMs != null),
        text: h.latencyMs != null ? `${h.latencyMs} ms` : '',
      })
    );
  }

  const appRoot = document.getElementById('app');
  const modalDialog = document.getElementById('modalDialog');
  const modalForm = document.getElementById('modalForm');
  const modalTitle = document.getElementById('modalTitle');
  const modalBody = document.getElementById('modalBody');
  const modalError = document.getElementById('modalError');
  const modalFoot = document.getElementById('modalFoot');
  const modalCloseBtn = document.getElementById('modalCloseBtn');
  const navDrawer = document.getElementById('navDrawer');
  const navDrawerContent = document.getElementById('navDrawerContent');
  const busyOverlay = document.getElementById('busyOverlay');
  const busyText = document.getElementById('busyText');
  const photoLightbox = document.getElementById('photoLightbox');
  const photoLightboxTitle = document.getElementById('photoLightboxTitle');
  const photoLightboxImg = document.getElementById('photoLightboxImg');
  const photoLightboxMeta = document.getElementById('photoLightboxMeta');
  const photoLightboxClose = document.getElementById('photoLightboxClose');

  if (photoLightboxClose && photoLightbox) {
    photoLightboxClose.addEventListener('click', () => { if (photoLightbox.open) photoLightbox.close(); });
    photoLightbox.addEventListener('click', (e) => { if (e.target === photoLightbox) photoLightbox.close(); });
  }

  // ==================== DOM & Icon Helpers ====================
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

  function setBusy(flag, message = '正在处理…') {
    state.busy = flag;
    busyText.textContent = message;
    busyOverlay.hidden = !flag;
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

  function nameOf(id) {
    if (!id) return '—';
    return state.names.get(id) || id;
  }

  function kindOf(id) {
    return state.kinds.get(id) || id;
  }

  function whoOf(id) {
    if (!id) return '—';
    return state.names.has(id) ? `${state.names.get(id)}  ${id}` : id;
  }

  function isStudent() {
    return state.snapshot?.actor?.role === 'STUDENT';
  }

  function isAdmin() {
    return state.snapshot?.actor?.role === 'ADMIN';
  }

  function pageTitle(key) {
    if (isStudent() && key === 'PARCEL') return '我的包裹';
    if (isStudent() && key === 'NOTICE') return '我的通知';
    if (key === 'OUTBOUND') return isStudent() ? '在线寄件' : '寄件出站';
    if (key === 'WALLET') return isStudent() ? '校园钱包' : '钱包收银';
    if (key === 'STUDENT') return isAdmin() ? '账号管理' : '学生名录';
    if (key === 'SMS_LOGS') return '手机短信审计台账';
    return PAGES[key]?.label || key;
  }

  function walletCentsOf(userId) {
    const u = (state.snapshot?.users || []).find((x) => x.id === userId);
    if (u && typeof u.walletCents === 'number') return u.walletCents;
    if (state.snapshot?.actor?.id === userId) return Number(state.snapshot.actor.walletCents || 0);
    return 0;
  }

  function resolveActiveStudent(raw) {
    const q = String(raw || '').trim().toLowerCase();
    if (!q || !state.snapshot) return null;
    const byId = state.snapshot.users.find((u) => u.active && u.role === 'STUDENT' && u.id.toLowerCase() === q);
    if (byId) return byId;
    const byName = state.snapshot.users.filter((u) => u.active && u.role === 'STUDENT' && u.name.toLowerCase() === q);
    return byName.length === 1 ? byName[0] : null;
  }

  function buildStudentDatalist(listId, excludeId = '') {
    const ex = String(excludeId || '').toLowerCase();
    return el('datalist', { id: listId },
      (state.snapshot?.users || [])
        .filter((u) => u.active && u.role === 'STUDENT' && u.id.toLowerCase() !== ex)
        .map((u) => el('option', { value: u.id, label: `${u.name}（${u.id}）` }))
    );
  }

  function availablePages() {
    if (isStudent()) {
      return ['PARCEL', 'DELEGATED', 'POOL', 'OUTBOUND', 'WALLET', 'NOTICE'];
    }
    if (isAdmin()) {
      return ['PARCEL', 'OVERDUE', 'OUTBOUND', 'WALLET', 'POOL', 'CHART', 'NOTICE', 'LOG', 'STUDENT', 'SLOT', 'TYPE'];
    }
    // 站员（STAFF）最小权限工作台：与财务/收银台账严格隔离
    return ['PARCEL', 'OVERDUE', 'OUTBOUND', 'POOL', 'CHART', 'NOTICE', 'LOG', 'STUDENT', 'SLOT', 'TYPE'];
  }

  function indexSnapshot(snap) {
    state.snapshot = snap;
    state.names.clear();
    state.kinds.clear();
    state.occupied.clear();
    state.activeDelegations.clear();
    state.latestDelegations.clear();
    state.openCases.clear();
    state.latestCases.clear();
    state.openPoolByParcel.clear();
    state.creditByStudent.clear();
    for (const u of snap.users) state.names.set(u.id, u.name);
    for (const k of snap.kinds) state.kinds.set(k.id, k.name);
    for (const p of snap.parcels) {
      if (p.waiting) state.occupied.set(p.slotId, p);
    }
    for (const d of (snap.delegations || [])) {
      if (!state.latestDelegations.has(d.parcelId)) state.latestDelegations.set(d.parcelId, d);
      if (d.active && !state.activeDelegations.has(d.parcelId)) state.activeDelegations.set(d.parcelId, d);
    }
    for (const pc of (snap.cases || [])) {
      if (!state.latestCases.has(pc.parcelId)) state.latestCases.set(pc.parcelId, pc);
      if (pc.open && !state.openCases.has(pc.parcelId)) state.openCases.set(pc.parcelId, pc);
    }
    for (const po of (snap.poolOrders || [])) {
      if (po.open && po.parcelId > 0 && !state.openPoolByParcel.has(po.parcelId)) {
        state.openPoolByParcel.set(po.parcelId, po);
      }
    }
    for (const cs of (snap.credits || [])) {
      state.creditByStudent.set(cs.studentId, cs);
    }
    if (!availablePages().includes(state.page)) state.page = 'PARCEL';
  }

  function openPoolOf(parcelId) {
    return state.openPoolByParcel.get(parcelId) || null;
  }

  function creditOf(studentId) {
    return state.creditByStudent.get(studentId) || {
      studentId,
      studentName: nameOf(studentId),
      score: 100,
      completedCount: 0,
      cancelledCount: 0,
      penaltyCount: 0,
      tier: '信用良好',
      canClaimPool: true,
    };
  }

  function activeDelegationOf(parcelId) {
    return state.activeDelegations.get(parcelId) || null;
  }

  function latestDelegationOf(parcelId) {
    return state.latestDelegations.get(parcelId) || null;
  }

  function openCaseOf(parcelId) {
    return state.openCases.get(parcelId) || null;
  }

  function latestCaseOf(parcelId) {
    return state.latestCases.get(parcelId) || null;
  }

  // ==================== API Client ====================
  async function api(path, options = {}) {
    const headers = { ...(options.headers || {}) };
    if (state.token) headers['Authorization'] = 'Bearer ' + state.token;
    if (options.body !== undefined) headers['Content-Type'] = 'application/json; charset=utf-8';
    const res = await fetch(path, {
      method: options.method || 'GET',
      headers,
      body: options.body !== undefined ? JSON.stringify(options.body) : undefined,
      cache: 'no-store',
    });
    let payload = null;
    try {
      payload = await res.json();
    } catch {
      payload = null;
    }
    if (!res.ok) {
      const msg = (payload && payload.error) ? payload.error : `请求失败（HTTP ${res.status}）`;
      const err = new Error(msg);
      err.status = res.status;
      throw err;
    }
    return payload;
  }

  function clearSession(noticeMsg) {
    state.token = '';
    state.snapshot = null;
    state.tableUi = {};
    state.activeTableCtx = null;
    sessionStorage.removeItem(STORAGE_TOKEN_KEY);
    renderLogin(noticeMsg || '');
  }

  async function doLogout() {
    const tok = state.token;
    clearSession('');
    if (tok) {
      try {
        await fetch('api/logout', { method: 'POST', headers: { Authorization: 'Bearer ' + tok } });
      } catch {
        // ignore network error on logout
      }
    }
  }

  async function refreshSnapshot(silent = false) {
    if (!state.token || state.busy) return;
    if (!silent) setBusy(true, '正在刷新数据…');
    try {
      const snap = await api('api/snapshot');
      indexSnapshot(snap);
      renderShell();
    } catch (err) {
      if (err.status === 401) {
        clearSession(err.message || '会话已失效，请重新登录');
      } else {
        showMessage('操作提示', '刷新失败，仍显示上次读取的数据。请按 F5 重试。\n' + err.message);
      }
    } finally {
      if (!silent) setBusy(false);
    }
  }

  async function runMutation(busyLabel, requestFn) {
    setBusy(true, busyLabel || '正在提交…');
    try {
      const data = await requestFn();
      if (data && data.relogin) {
        setBusy(false);
        clearSession('');
        showMessage('操作成功', data.message || '已完成重置，请重新登录。');
        return;
      }
      if (data && data.snapshot) {
        indexSnapshot(data.snapshot);
        renderShell();
      }
      setBusy(false);
      if (data && data.message) {
        showMessage('操作成功', data.message);
      }
    } catch (err) {
      setBusy(false);
      if (err.status === 401) {
        clearSession(err.message || '请重新登录');
      } else {
        showMessage('操作提示', err.message || '操作失败，请稍后重试');
      }
    }
  }

  // ==================== Modal System (<dialog>) ====================
  let currentModalCancel = null;
  let currentModalSubmit = null;

  modalCloseBtn.addEventListener('click', () => {
    if (modalDialog.open) modalDialog.close('cancel');
  });

  modalDialog.addEventListener('cancel', () => {
    if (currentModalCancel) currentModalCancel();
  });

  modalForm.addEventListener('submit', (e) => {
    e.preventDefault();
    if (currentModalSubmit) currentModalSubmit();
  });

  function openModal({ title, bodyNodes, primaryText, cancelText = null, onSubmit, wide = false, primaryAccent = false }) {
    modalTitle.textContent = title;
    modalBody.innerHTML = '';
    modalError.textContent = '';
    modalFoot.innerHTML = '';
    modalDialog.classList.toggle('is-wide', !!wide);

    bodyNodes.forEach((n) => { if (n) modalBody.appendChild(n); });

    const closeResolve = () => {
      currentModalSubmit = null;
      currentModalCancel = null;
      if (modalDialog.open) modalDialog.close();
    };

    if (cancelText) {
      modalFoot.appendChild(el('button', {
        type: 'button',
        className: 'btn',
        text: cancelText,
        onClick: () => closeResolve(),
      }));
    }

    const submitBtn = el('button', {
      type: 'submit',
      className: primaryAccent ? 'btn btn-crimson' : 'btn btn-primary',
      text: primaryText || '关闭',
    });
    modalFoot.appendChild(submitBtn);

    currentModalCancel = () => {
      currentModalSubmit = null;
      currentModalCancel = null;
    };

    currentModalSubmit = () => {
      if (!onSubmit) {
        closeResolve();
        return;
      }
      const res = onSubmit({
        setError(msg, fieldEl) {
          modalBody.querySelectorAll('.is-error').forEach((x) => x.classList.remove('is-error'));
          modalError.textContent = msg || '';
          if (msg && fieldEl) {
            fieldEl.classList.add('is-error');
            fieldEl.focus();
            if (typeof fieldEl.select === 'function') fieldEl.select();
          }
        },
        close: closeResolve,
      });
      if (res === true) closeResolve();
    };

    if (modalDialog.open) modalDialog.close();
    modalDialog.showModal();

    const firstInput = modalBody.querySelector('input:not([readonly]):not([type="checkbox"]), select');
    if (firstInput) firstInput.focus();
    else submitBtn.focus();
  }

  function showMessage(title, message) {
    openModal({
      title,
      primaryText: '确定',
      bodyNodes: [el('div', { className: 'modal-message', text: message })],
    });
  }

  function detailRow(key, val) {
    return el('div', { className: 'detail-row' },
      el('div', { className: 'detail-row-key', text: key }),
      el('div', { className: 'detail-row-val', text: val == null || val === '' ? '—' : String(val) })
    );
  }

  function highlightRow(title, val, isText = false) {
    return el('div', { className: 'highlight-row' },
      el('div', { className: 'highlight-row-key', text: title }),
      el('div', { className: 'highlight-row-val' + (isText ? ' is-text' : ''), text: String(val) })
    );
  }

  function formField({ label, input, required = false }) {
    const lbl = el('label', null, label, required ? el('span', { className: 'req', text: '*' }) : null);
    if (input.id) lbl.setAttribute('for', input.id);
    return el('div', { className: 'form-field' }, lbl, input);
  }

  function showInfoDialog(title, pairs) {
    const nodes = [];
    for (let i = 0; i < pairs.length; i += 2) {
      nodes.push(detailRow(pairs[i], pairs[i + 1]));
    }
    openModal({ title, primaryText: '关闭', bodyNodes: nodes });
  }

  // ==================== Login Screen ====================
  function renderLogin(initialError = '') {
    appRoot.innerHTML = '';

    const accountInput = el('input', {
      id: 'loginAccount',
      type: 'text',
      className: 'login-box-input',
      placeholder: '请输入学号或工作账号',
      autocomplete: 'username',
    });
    const clearAccBtn = el('button', {
      type: 'button',
      className: 'input-action-btn',
      title: '清空账号',
      'aria-label': '清空账号',
      hidden: true,
      onClick: () => {
        accountInput.value = '';
        clearAccBtn.hidden = true;
        hintEl.textContent = '';
        accountInput.focus();
      },
    }, icon('clear', 14, '#000000'));

    const pwdInput = el('input', {
      id: 'loginPassword',
      type: 'password',
      className: 'login-box-input',
      placeholder: '请输入登录口令',
      autocomplete: 'current-password',
    });
    const togglePwdBtn = el('button', {
      type: 'button',
      className: 'input-action-btn',
      title: '显示或隐藏密码',
      'aria-label': '显示或隐藏密码',
      onClick: () => {
        pwdInput.type = pwdInput.type === 'password' ? 'text' : 'password';
        pwdInput.focus();
      },
    }, icon('eye', 15, '#000000'));

    const hintEl = el('div', { className: 'login-hint', role: 'alert', text: initialError });
    const submitBtn = el('button', {
      type: 'submit',
      className: 'btn-login-submit',
    }, el('span', { text: '登录系统' }), el('span', { style: { letterSpacing: '0' }, text: '→' }));

    const resetErr = () => {
      hintEl.textContent = '';
      hintEl.classList.remove('is-ok');
      accountInput.classList.remove('is-error');
      pwdInput.classList.remove('is-error');
      clearAccBtn.hidden = accountInput.value.length === 0;
    };
    accountInput.addEventListener('input', resetErr);
    pwdInput.addEventListener('input', resetErr);

    const presets = [
      { label: '学生 01', id: '20250001', secret: 'Student123' },
      { label: '学生 02', id: '20250002', secret: 'Student123' },
      { label: '站员', id: 'staff', secret: 'Staff123' },
      { label: '管理员', id: 'admin', secret: 'Admin123' },
    ];
    const presetButtons = presets.map((p) => el('button', {
      type: 'button',
      className: 'preset-link btn-preset',
      title: `填入账号 ${p.id}`,
      text: p.label,
      onClick: () => {
        accountInput.value = p.id;
        pwdInput.value = p.secret;
        resetErr();
        pwdInput.focus();
        pwdInput.select();
      },
    }));

    const setLoginBusy = (flag) => {
      submitBtn.disabled = flag;
      submitBtn.innerHTML = flag ? '正在验证…' : '<span>登录系统</span><span style="letter-spacing:0">→</span>';
      accountInput.readOnly = flag;
      pwdInput.readOnly = flag;
      registerLinkBtn.disabled = flag;
      resetLinkBtn.disabled = flag;
      presetButtons.forEach((b) => { b.disabled = flag; });
    };

    const showLoginFeedback = (id, msg, isOk = true) => {
      if (id) {
        accountInput.value = id;
        clearAccBtn.hidden = false;
      }
      pwdInput.value = '';
      hintEl.classList.toggle('is-ok', !!isOk);
      hintEl.textContent = msg || '';
      accountInput.classList.remove('is-error');
      pwdInput.classList.remove('is-error');
      pwdInput.focus();
    };

    const registerLinkBtn = el('button', {
      type: 'button',
      className: 'preset-link auth-link-primary',
      text: '新同学注册',
      onClick: () => openRegisterModal((data) => {
        state.token = data.token;
        sessionStorage.setItem(STORAGE_TOKEN_KEY, data.token);
        state.page = 'PARCEL';
        state.tableUi = {};
        indexSnapshot(data.snapshot);
        renderShell();
        if (data.message) showMessage('注册成功', data.message);
      }),
    });

    const resetLinkBtn = el('button', {
      type: 'button',
      className: 'preset-link auth-link-secondary',
      text: '忘记密码？',
      onClick: () => openResetPasswordModal((resetId, msg) => {
        showLoginFeedback(resetId, msg || '口令已重置，请使用新口令登录。', true);
      }),
    });

    const authLinksRow = el('div', { className: 'login-auth-links' },
      el('span', { className: 'login-auth-left' },
        el('span', { text: '没有账号？' }),
        registerLinkBtn
      ),
      resetLinkBtn
    );

    const form = el('form', {
      className: 'login-form',
      novalidate: true,
      onSubmit: async (e) => {
        e.preventDefault();
        hintEl.classList.remove('is-ok');
        const id = accountInput.value.trim();
        const password = pwdInput.value;
        if (!id) {
          hintEl.textContent = '请输入学号或工作账号';
          accountInput.classList.add('is-error');
          accountInput.focus();
          return;
        }
        if (!password) {
          hintEl.textContent = '请输入登录口令';
          pwdInput.classList.add('is-error');
          pwdInput.focus();
          return;
        }
        setLoginBusy(true);
        setBusy(true, '正在读取驿站数据…');
        try {
          const data = await api('api/login', { method: 'POST', body: { id, password } });
          state.token = data.token;
          sessionStorage.setItem(STORAGE_TOKEN_KEY, data.token);
          state.page = 'PARCEL';
          state.tableUi = {};
          indexSnapshot(data.snapshot);
          setBusy(false);
          renderShell();
        } catch (err) {
          setBusy(false);
          setLoginBusy(false);
          hintEl.classList.remove('is-ok');
          hintEl.textContent = err.message || '账号或密码不正确';
          pwdInput.classList.add('is-error');
          pwdInput.focus();
          pwdInput.select();
        }
      },
    },
      el('div', { className: 'login-field' },
        el('label', { for: 'loginAccount', text: '学号 / 工作账号' }),
        el('div', { className: 'login-input-wrap' }, accountInput, clearAccBtn)
      ),
      el('div', { className: 'login-field' },
        el('label', { for: 'loginPassword', text: '登录口令' }),
        el('div', { className: 'login-input-wrap' }, pwdInput, togglePwdBtn)
      ),
      hintEl,
      submitBtn,
      authLinksRow,
      el('div', { className: 'login-presets-row' },
        el('span', { text: '快捷填入：' }),
        ...presetButtons
      )
    );

    const topBar = el('header', { className: 'login-topbar' },
      el('div', { className: 'login-inst' },
        el('img', { className: 'login-emblem', src: 'assets/zzu-emblem.png?v=9', alt: '郑州大学校徽' }),
        el('img', { className: 'login-emblem', src: 'assets/csai-emblem.png?v=9', alt: '计算机与人工智能学院院徽' }),
        el('span', { className: 'login-inst-name', text: '郑州大学 · 计算机与人工智能学院' })
      ),
      buildDbHealthBadge()
    );

    const stage = el('div', { className: 'login-stage' },
      el('img', {
        className: 'login-skyline-bg',
        src: 'assets/zzu-skyline-uhd.svg?v=9',
        alt: '郑州大学校园天际线',
        decoding: 'sync',
        fetchpriority: 'high',
      }),
      el('section', { className: 'login-card' },
        el('h1', { className: 'login-card-title', text: '校园快递驿站系统' }),
        el('div', { className: 'login-card-sub', text: '面向对象原理与语言 · 统一身份核验' }),
        form
      )
    );

    // Strictly ZERO bottom-left PBKDF2 corner tag!
    const footer = el('footer', { className: 'login-footer' },
      el('span', { text: '202515040128 杨常乐 · 软件工程（卓越工程师）1班' })
    );

    appRoot.appendChild(el('div', { className: 'vi-top-ribbon', 'aria-hidden': 'true' }));
    appRoot.appendChild(el('main', { className: 'login-screen' }, topBar, stage, footer));
    probeDbHealth();
    ensureHealthPolling();
    accountInput.focus();
  }

  // ==================== Navigation Drawer (Narrow Viewports) ====================
  function computeLiveCounts() {
    const snap = state.snapshot;
    const actor = snap.actor;
    const student = isStudent();
    const todayPrefix = (snap.now || '').slice(0, 10);
    let today = 0, pending = 0, late = 0, warning = 0, myOwn = 0, myDel = 0;
    for (const p of snap.parcels) {
      if (student && p.studentId !== actor.id && p.delegateId !== actor.id) continue;
      if ((p.arrived || '').startsWith(todayPrefix)) today++;
      if (p.waiting) {
        pending++;
        if (student && p.studentId === actor.id) myOwn++;
        if (student && p.delegateId === actor.id) myDel++;
        if (p.overdue) late++;
        if (p.statusLabel === '已超时' || p.statusLabel === '即将超时') warning++;
      }
    }
    let handoverTodo = 0, delegateTodo = 0, disputed = 0;
    for (const d of state.activeDelegations.values()) {
      if (d.status === 'DISPUTED') disputed++;
      if (student) {
        const isOwner = d.ownerId === actor.id;
        const isDel = d.delegateId === actor.id;
        if ((isOwner && (d.status === 'DELIVERED' || d.status === 'DISPUTED'))
            || (isDel && (d.status === 'PENDING_ACCEPT' || d.status === 'PICKED' || d.status === 'DISPUTED'))) {
          handoverTodo++;
        }
        if (isDel && (d.status === 'PENDING_ACCEPT' || d.status === 'PICKED' || d.status === 'DISPUTED')) {
          delegateTodo++;
        }
      }
    }
    const openCaseCount = state.openCases.size;
    const openPoolCount = (snap.poolOrders || []).filter((po) => po.open).length;
    const pendingOutbound = (snap.outbounds || []).filter((o) => (
      student ? (o.status === 'CREATED' || o.status === 'WEIGHED')
        : (o.status === 'CREATED' || o.status === 'WEIGHED' || o.status === 'PAID')
    )).length;
    const pendingPayment = (snap.payments || []).filter((po) => po.pending).length;
    const myWalletCents = student ? walletCentsOf(actor.id) : 0;
    const zoneMap = new Map();
    for (const s of snap.slots) {
      if (!s.active) continue;
      const cur = zoneMap.get(s.zone) || { zone: s.zone, occ: 0, cap: 0 };
      cur.cap++;
      if (state.occupied.has(s.id)) cur.occ++;
      zoneMap.set(s.zone, cur);
    }
    const zones = Array.from(zoneMap.values()).sort((a, b) => a.zone.localeCompare(b.zone, 'zh-CN'));
    return {
      today, pending, late, warning, myOwn, myDel, handoverTodo, delegateTodo, disputed,
      openCaseCount, openPoolCount, pendingOutbound, pendingPayment, myWalletCents, zones,
    };
  }

  function pageBadgeCount(key, counts) {
    if (key === 'OVERDUE') return counts.warning;
    if (key === 'DELEGATED') return counts.delegateTodo;
    if (key === 'POOL') return counts.openPoolCount;
    if (key === 'OUTBOUND') return counts.pendingOutbound;
    if (key === 'WALLET') return counts.pendingPayment;
    return 0;
  }

  function buildDrawerContent(counts) {
    const actor = state.snapshot.actor;
    const pages = availablePages();

    const list = el('div', { className: 'drawer-list', role: 'navigation', 'aria-label': '页面导航' });
    for (const key of pages) {
      const active = state.page === key;
      const badgeNum = pageBadgeCount(key, counts);
      const suffix = badgeNum > 0 ? `(${badgeNum})` : '';
      list.appendChild(el('button', {
        type: 'button',
        className: 'drawer-item' + (active ? ' is-active' : ''),
        'aria-current': active ? 'page' : null,
        onClick: () => {
          if (navDrawer.open) navDrawer.close();
          if (state.page !== key) {
            state.page = key;
            renderShell();
          }
        },
      }, el('span', { text: pageTitle(key) }), suffix ? el('span', { className: 'tab-count is-alert', text: suffix }) : null));
    }

    const top = el('div', null,
      el('div', { className: 'drawer-brand' },
        el('img', { src: 'assets/zzu-emblem.png?v=9', alt: '' }),
        el('span', { text: '校园快递驿站' })
      ),
      list
    );

    const foot = el('div', { className: 'drawer-foot' },
      el('div', { text: `${nameOf(actor.id)}（${isStudent() ? actor.roleLabel : actor.id}）` }),
      el('div', { className: 'drawer-foot-btns' },
        el('button', {
          type: 'button',
          className: 'btn',
          text: '个人资料',
          onClick: () => {
            if (navDrawer.open) navDrawer.close();
            openProfileDialog();
          },
        }),
        el('button', {
          type: 'button',
          className: 'btn',
          text: '修改密码',
          onClick: () => {
            if (navDrawer.open) navDrawer.close();
            openPasswordDialog();
          },
        }),
        el('button', {
          type: 'button',
          className: 'btn',
          text: '退出登录',
          onClick: () => {
            if (navDrawer.open) navDrawer.close();
            doLogout();
          },
        })
      )
    );

    return [top, foot];
  }

  navDrawer.addEventListener('click', (e) => {
    if (e.target === navDrawer) navDrawer.close();
  });

  // ==================== Main Workspace Shell ====================
  function renderShell() {
    appRoot.innerHTML = '';
    state.activeTableCtx = null;

    const snap = state.snapshot;
    const actor = snap.actor;
    const counts = computeLiveCounts();

    const menuBtn = el('button', {
      type: 'button',
      className: 'btn menu-btn',
      title: '打开页面导航',
      onClick: () => {
        navDrawerContent.innerHTML = '';
        buildDrawerContent(counts).forEach((n) => navDrawerContent.appendChild(n));
        navDrawer.showModal();
      },
    }, icon('menu', 15, '#000000'), '导航');

    // Slim 72px vertical navigation rail
    const navPages = availablePages();
    const railItems = navPages.map((key) => {
      const active = state.page === key;
      const badgeNum = pageBadgeCount(key, counts);
      const badge = badgeNum > 0 ? `(${badgeNum})` : '';
      return el('button', {
        type: 'button',
        className: 'rail-item' + (active ? ' is-active' : ''),
        title: pageTitle(key),
        'aria-current': active ? 'page' : null,
        onClick: () => {
          if (state.page !== key) {
            state.page = key;
            renderShell();
          }
        },
      },
        el('span', { text: railLabel(key) }),
        badge ? el('span', { className: 'rail-badge', text: badge }) : null
      );
    });

    const navRail = el('aside', { className: 'nav-rail', 'aria-label': '主功能导航栏' },
      el('div', { className: 'rail-top' },
        el('div', { className: 'rail-emblem-stack' },
          el('div', { className: 'rail-emblem-wrap', title: '郑州大学' },
            el('img', { src: 'assets/zzu-emblem.png?v=9', alt: '郑州大学校徽' })
          ),
          el('div', { className: 'rail-emblem-wrap', title: '计算机与人工智能学院' },
            el('img', { src: 'assets/csai-emblem.png?v=9', alt: '计算机与人工智能学院院徽' })
          )
        ),
        el('nav', { className: 'rail-nav-list' + (navPages.length > 9 ? ' is-dense' : '') }, ...railItems)
      ),
      el('div', { className: 'rail-motto-wrap', title: '院训：计往开来 智行合一' },
        el('img', { className: 'rail-motto-img', src: 'assets/csai-motto-vertical-white.png?v=9', alt: '计往开来 智行合一' })
      )
    );

    // Top Breadcrumb + Inline KPI Header
    const rightBtns = [
      isStudent()
        ? el('span', { className: 'header-actor', title: whoOf(actor.id) },
            `${nameOf(actor.id)}（`, el('span', { className: 'cell-num', text: actor.id }), '）')
        : el('span', { className: 'header-actor', title: whoOf(actor.id), text: `值班：${nameOf(actor.id)}` }),
      el('button', { type: 'button', className: 'header-link-btn', text: '刷新', title: '刷新当前数据 (F5)', onClick: () => refreshSnapshot(false) }),
      el('button', { type: 'button', className: 'header-link-btn', text: '资料', title: '维护联系电话与提醒邮箱', onClick: openProfileDialog }),
      el('button', { type: 'button', className: 'header-link-btn', text: '改密', title: '修改当前账号密码', onClick: openPasswordDialog }),
    ];
    if (isAdmin()) {
      rightBtns.push(el('button', {
        type: 'button',
        className: 'header-link-btn',
        'data-reset-demo-btn': '1',
        hidden: !state.dbHealth.canResetDemo,
        text: '重置演示',
        title: '恢复初始 196 条演示台账（仅管理员）',
        onClick: openResetDemoDialog,
      }));
    }
    rightBtns.push(el('button', { type: 'button', className: 'header-link-btn', text: '退出', title: '退出当前登录会话', onClick: doLogout }));

    const myCredit = isStudent() ? creditOf(actor.id) : null;
    const kpiItems = isStudent()
      ? [
          el('span', null, '待取包裹 ', el('span', { className: 'kpi-num', text: String(counts.myOwn) })),
          el('span', { text: '|' }),
          el('span', null, '受托代取 ', el('span', { className: 'kpi-num', text: String(counts.myDel) })),
          el('span', { text: '|' }),
          el('span', null, '待交接/确认 ', el('span', { className: 'kpi-num' + (counts.handoverTodo > 0 ? ' is-alert' : ''), text: String(counts.handoverTodo) })),
          el('span', { text: '|' }),
          el('span', null, '信用 ', el('span', {
            className: 'kpi-num' + (myCredit.canClaimPool ? '' : ' is-alert'),
            style: { cursor: 'pointer', textDecoration: 'underline' },
            title: '点击查看代取信用画像与明细流水',
            text: `${myCredit.score}分`,
            onClick: () => openCreditDialog(actor.id),
          })),
          el('span', { text: '|' }),
          el('span', null, '余额 ', el('span', {
            className: 'kpi-num',
            style: { cursor: 'pointer', textDecoration: 'underline', color: counts.myWalletCents > 0 ? '#15803D' : '#9B1C1C' },
            title: '点击进入校园钱包充值与流水明细',
            text: yuan(counts.myWalletCents),
            onClick: () => { state.page = 'WALLET'; renderShell(); },
          })),
        ]
      : [
          el('span', null, '今日入库 ', el('span', { className: 'kpi-num', text: String(counts.today) })),
          el('span', { text: '|' }),
          el('span', null, '在库 ', el('span', { className: 'kpi-num', text: String(counts.pending) })),
          el('span', { text: '|' }),
          el('span', null, '已超时 ', el('span', { className: 'kpi-num' + (counts.late > 0 ? ' is-alert' : ''), text: String(counts.late) })),
          ...(counts.pendingOutbound > 0 ? [
            el('span', { text: '|' }),
            el('span', null, '待办寄件 ', el('span', { className: 'kpi-num', style: { cursor: 'pointer', textDecoration: 'underline' }, text: String(counts.pendingOutbound), onClick: () => { state.page = 'OUTBOUND'; renderShell(); } })),
          ] : []),
          ...(isAdmin() && counts.pendingPayment > 0 ? [
            el('span', { text: '|' }),
            el('span', { style: { color: '#9B1C1C' } }, '待审收银 ', el('span', { className: 'kpi-num is-alert', style: { cursor: 'pointer', textDecoration: 'underline' }, text: String(counts.pendingPayment), onClick: () => { state.page = 'WALLET'; renderShell(); } })),
          ] : []),
          ...(counts.disputed > 0 ? [
            el('span', { text: '|' }),
            el('span', { style: { color: '#9B1C1C' } }, '交接异常 ', el('span', { className: 'kpi-num is-alert', text: String(counts.disputed) })),
          ] : []),
          ...(counts.openCaseCount > 0 ? [
            el('span', { text: '|' }),
            el('span', { style: { color: '#9B1C1C' } }, '异常/退件 ', el('span', { className: 'kpi-num is-alert', text: String(counts.openCaseCount) })),
          ] : []),
        ];

    const topHeader = el('header', { className: 'top-header' },
      el('div', { className: 'top-header-left' },
        menuBtn,
        el('h1', { className: 'breadcrumb-title', text: `校园快递驿站 / ${pageTitle(state.page)}` }),
        el('div', { className: 'kpi-inline' }, ...kpiItems)
      ),
      el('div', { className: 'top-header-right' }, ...rightBtns)
    );

    const content = el('section', { className: 'page-content' });
    switch (state.page) {
      case 'PARCEL':
      case 'DELEGATED':
      case 'OVERDUE':
        renderParcelsPage(content);
        break;
      case 'POOL':
        renderPoolPage(content);
        break;
      case 'OUTBOUND':
        renderOutboundPage(content);
        break;
      case 'WALLET':
        renderWalletPage(content);
        break;
      case 'CHART':
        renderAnalyticsPage(content);
        break;
      case 'STUDENT':
        renderStudentsPage(content);
        break;
      case 'SLOT':
        renderSlotsPage(content);
        break;
      case 'TYPE':
        renderKindsPage(content);
        break;
      case 'NOTICE':
        renderNoticesPage(content);
        break;
      case 'LOG':
        renderEventsPage(content);
        break;
    }

    // Bottom Status Bar: Zone Utilization + Live MySQL Square Badge
    const zoneEls = [];
    if (!isStudent() && counts.zones.length > 0) {
      let totOcc = 0, totCap = 0;
      counts.zones.forEach((z, idx) => {
        totOcc += z.occ;
        totCap += z.cap;
        if (idx > 0) zoneEls.push(el('span', { className: 'zone-sep', text: '|' }));
        zoneEls.push(el('span', { className: 'zone-chip' }, z.zone, el('b', { text: `${z.occ}/${z.cap}` })));
      });
      const pct = totCap > 0 ? ((totOcc * 100) / totCap).toFixed(1) : '0.0';
      zoneEls.push(el('span', { text: `（容量加权总利用率 ${pct}%）` }));
    } else {
      zoneEls.push(el('span', { text: '郑州大学校园快递驿站' }));
    }

    const syncShort = snap.now && snap.now.length === 19 ? snap.now.slice(5) : (snap.now || '');
    const statusFooter = el('footer', { className: 'status-footer' },
      el('div', { className: 'zone-strip' }, ...zoneEls),
      el('div', { className: 'footer-right-group' },
        syncShort ? el('span', null, '同步于 ', el('span', { className: 'cell-num', text: syncShort })) : null,
        buildDbHealthBadge()
      )
    );

    const workspaceMain = el('div', { className: 'workspace-main' }, topHeader, content, statusFooter);
    appRoot.appendChild(el('div', { className: 'vi-top-ribbon', 'aria-hidden': 'true' }));
    appRoot.appendChild(el('div', { className: 'shell-root' }, navRail, workspaceMain));
    ensureHealthPolling();
    if (state.dbHealth.status === 'checking') probeDbHealth();
  }

  // ==================== Generic Data Table ====================
  function getUiState(pageKey) {
    if (!state.tableUi[pageKey]) {
      state.tableUi[pageKey] = { q: '', filterIdx: 0, sortCol: -1, sortDir: 1, selectedKey: null };
    }
    return state.tableUi[pageKey];
  }

  function isNumericCol(label) {
    return ['运单号', '取件码', '学号', '费用', '应收费用', '货位', '联系电话', '发送时间', '操作时间', '入库时间', '免费截止'].includes(label);
  }

  function isRightAlignedCol(label) {
    return label.includes('费用') || label.includes('单价') || label.includes('时长');
  }

  function numericValue(str) {
    const cleaned = String(str || '').replace(/[^0-9.]/g, '');
    return cleaned ? parseFloat(cleaned) : 0;
  }

  function parseTsMs(ts) {
    if (!ts) return NaN;
    return Date.parse(String(ts).replace(' ', 'T'));
  }

  function renderParcelRetentionCell(p, nowMs) {
    const del = activeDelegationOf(p.id);
    const latest = latestDelegationOf(p.id);
    const oc = openCaseOf(p.id);
    if (!p.waiting) {
      if (p.returned) {
        return el('span', { className: 'retention-cell' },
          el('span', { className: 'status-text-plain', text: '已拒收退回' }),
          el('span', { className: 'delegate-tag is-warn', text: '退回快递' })
        );
      }
      if (p.cleared) {
        return el('span', { className: 'retention-cell' },
          el('span', { className: 'status-text-plain', text: '已滞留清架' }),
          el('span', { className: 'delegate-tag', text: '清架归档' })
        );
      }
      const wrap = el('span', { className: 'retention-cell' },
        el('span', { className: 'status-text-plain', text: '已出库' })
      );
      if (del) {
        if (del.status === 'DISPUTED') {
          wrap.appendChild(el('span', { className: 'delegate-tag is-red', text: '交接异常' }));
        } else if (del.status === 'DELIVERED') {
          wrap.appendChild(el('span', { className: 'delegate-tag is-warn', text: '待确认收货' }));
        } else if (del.status === 'PICKED') {
          wrap.appendChild(el('span', { className: 'delegate-tag', text: '待拍照交接' }));
        }
      } else if (latest && latest.status === 'CONFIRMED') {
        wrap.appendChild(el('span', { className: 'delegate-tag is-ok', text: '已签收' }));
      } else if (latest && latest.status === 'RESOLVED') {
        wrap.appendChild(el('span', { className: 'delegate-tag', text: '已仲裁' }));
      }
      return wrap;
    }
    const arrMs = parseTsMs(p.arrived);
    const deadMs = parseTsMs(p.deadline);
    const totalFreeMs = Math.max(1, deadMs - arrMs);
    const elapsedMs = Math.max(0, nowMs - arrMs);

    let barClass = 'is-ok';
    let lblClass = '';
    const rawPct = Math.min(100, Math.max(0, Math.round((elapsedMs * 100) / totalFreeMs)));
    let barPct = Math.max(3, rawPct);
    let text = `免费期 ${rawPct}%`;

    if (p.overdue || p.statusLabel === '已超时') {
      barClass = 'is-overdue';
      lblClass = 'is-overdue';
      const overMs = Math.max(0, nowMs - deadMs);
      barPct = 100;
      if (overMs < 3600000) {
        const mins = Math.max(1, Math.floor(overMs / 60000));
        text = `超期 ${mins}分钟`;
      } else {
        const totalHours = Math.floor(overMs / 3600000);
        const d = Math.floor(totalHours / 24);
        const h = totalHours % 24;
        text = d > 0 ? `超期 ${d}天${String(h).padStart(2, '0')}时` : `超期 ${h}小时`;
      }
    } else if (p.statusLabel === '即将超时') {
      barClass = 'is-warn';
      lblClass = 'is-warn';
      barPct = Math.max(85, Math.min(99, rawPct));
      text = `即将超时 ${rawPct}%`;
    }

    const wrap = el('span', { className: 'retention-cell' },
      el('span', { className: 'ret-track', 'aria-hidden': 'true' },
        el('span', { className: `ret-fill ${barClass}`, style: { width: `${barPct}%` } })
      ),
      el('span', { className: `ret-label ${lblClass}`, text })
    );
    if (oc && oc.caseType === 'DAMAGE_HOLD') {
      wrap.appendChild(el('span', { className: 'delegate-tag is-red', text: '破损挂起' }));
    } else if (oc && oc.caseType === 'RETURN_REQUEST') {
      wrap.appendChild(el('span', { className: 'delegate-tag is-warn', text: '申请拒收' }));
    } else if (del && del.status === 'PENDING_ACCEPT') {
      wrap.appendChild(el('span', { className: 'delegate-tag is-warn', text: '待接单' }));
    } else if (del && del.status === 'ACCEPTED') {
      wrap.appendChild(el('span', { className: 'delegate-tag', text: '已接单' }));
    } else if (openPoolOf(p.id)) {
      wrap.appendChild(el('span', { className: 'delegate-tag is-warn', text: '广场待抢' }));
    } else if (p.delegated) {
      wrap.appendChild(el('span', { className: 'delegate-tag', text: '已委托' }));
    }
    return wrap;
  }

  function renderStatusCell(raw) {
    if (raw === '已超时' || raw === '已停用' || raw === '已取消' || raw === '发送失败' || raw === '无手机号跳过') {
      return el('span', { className: 'status-seal is-red', text: raw });
    }
    if (raw === '即将超时' || raw === '已委托' || raw === '已核价·待支付' || raw === '待支付/待确认' || raw === '待验视称重' || raw === '仿真收件箱') {
      return el('span', { className: 'status-seal is-amber', text: raw });
    }
    if (raw === '待取件' || raw === '使用中' || raw === '已启用' || raw === '已支付·待揽收' || raw === '已支付入账' || raw === '快递员已揽收' || raw === '已真发送达') {
      return el('span', { className: 'status-seal is-ok', text: raw });
    }
    return el('span', { className: 'status-text-plain', text: raw });
  }

  function buildDataTable(container, cfg) {
    const ui = getUiState(cfg.pageKey);
    if (ui.filterIdx >= (cfg.options?.length || 0)) ui.filterIdx = 0;

    // Toolbar
    const searchInput = el('input', {
      type: 'text',
      className: 'text-input search-input',
      placeholder: cfg.hint,
      value: ui.q,
      title: cfg.hint + ' (Ctrl+F)',
      'aria-label': cfg.hint,
    });
    const clearSearchBtn = el('button', {
      type: 'button',
      className: 'input-action-btn',
      title: '清空搜索',
      'aria-label': '清空搜索',
      hidden: !ui.q,
      onClick: () => {
        searchInput.value = '';
        ui.q = '';
        clearSearchBtn.hidden = true;
        refreshTable();
        searchInput.focus();
      },
    }, icon('clear', 13, '#000000'));

    const searchBox = el('div', { className: 'search-box' },
      el('span', { className: 'search-leading' }, icon('search', 15, '#000000')),
      searchInput,
      clearSearchBtn
    );

    const leftControls = el('div', { className: 'toolbar-left' }, searchBox);
    let filterSelect = null;
    if (cfg.options && cfg.options.length > 0) {
      filterSelect = el('select', { className: 'select-input filter-select', 'aria-label': '按状态筛选' },
        cfg.options.map((opt, idx) => el('option', { value: String(idx), text: opt, selected: idx === ui.filterIdx }))
      );
      filterSelect.addEventListener('change', () => {
        ui.filterIdx = Number(filterSelect.value);
        refreshTable();
      });
      leftControls.appendChild(filterSelect);
    }

    const recordButtons = [];
    const actionsEl = el('div', { className: 'toolbar-actions' });
    for (const act of cfg.actions) {
      const btn = el('button', {
        type: 'button',
        className: 'btn' + (act.primary ? ' btn-primary' : ''),
        disabled: !!act.requiresRecord,
        onClick: () => {
          if (act.requiresRecord) {
            const rec = getSelectedRecord();
            if (!rec) {
              showMessage('选择记录', '请先选择一条记录。');
              return;
            }
            act.run(rec);
          } else {
            act.run(getVisibleRows);
          }
        },
      }, act.glyph ? icon(act.glyph, 15, act.primary ? '#FFFFFF' : '#000000') : null, el('span', { text: act.label }));
      if (act.requiresRecord) recordButtons.push(btn);
      actionsEl.appendChild(btn);
    }

    const toolbar = el('div', { className: 'table-toolbar' }, leftControls, actionsEl);
    container.appendChild(toolbar);

    // Table frame
    const thead = el('thead');
    const tbody = el('tbody');
    const tableEl = el('table', { className: 'data-table', tabindex: '0', 'aria-label': pageTitle(cfg.pageKey) }, thead, tbody);
    const scrollBox = el('div', { className: 'table-scroll' }, tableEl);
    const emptyBox = el('div', { className: 'table-empty', hidden: true });
    const totalSpan = el('span');
    const hintSpan = el('span', { className: 'footer-hint', text: '双击或按回车查看详情，点击列名排序' });
    const footer = el('div', { className: 'table-footer' }, totalSpan, hintSpan);
    const frame = el('div', { className: 'table-frame' }, scrollBox, emptyBox, footer);
    container.appendChild(frame);

    let visibleRows = [];

    function getVisibleRows() {
      return visibleRows;
    }

    function getSelectedRecord() {
      const hit = visibleRows.find((r) => r.key === ui.selectedKey);
      return hit ? hit.item : null;
    }

    function updateActionButtons() {
      const hasSel = visibleRows.some((r) => r.key === ui.selectedKey);
      recordButtons.forEach((b) => { b.disabled = !hasSel; });
    }

    function renderHeader() {
      thead.innerHTML = '';
      const tr = el('tr');
      cfg.columns.forEach((colName, cIdx) => {
        const right = isRightAlignedCol(colName);
        const sorted = ui.sortCol === cIdx;
        const th = el('th', {
          className: (right ? 'is-right' : '') + (sorted ? ' is-sorted' : ''),
          title: colName.includes('费用')
            ? '在库包裹显示按刷新时间估算的费用，已出库包裹显示实收金额'
            : '点击列名按升序或降序排列',
          onClick: () => {
            if (ui.sortCol === cIdx) {
              if (ui.sortDir === 1) ui.sortDir = -1;
              else { ui.sortCol = -1; ui.sortDir = 1; }
            } else {
              ui.sortCol = cIdx;
              ui.sortDir = 1;
            }
            refreshTable();
          },
        }, colName, sorted ? el('span', { className: 'sort-caret', text: ui.sortDir === 1 ? '▲' : '▼' }) : null);
        tr.appendChild(th);
      });
      if (cfg.rowActions) {
        tr.appendChild(el('th', { className: 'col-actions-head', text: '快捷操作' }));
      }
      thead.appendChild(tr);
    }

    function refreshTable() {
      renderHeader();
      const q = ui.q.trim().toLowerCase();
      const opt = cfg.options && ui.filterIdx > 0 ? cfg.options[ui.filterIdx] : null;

      visibleRows = cfg.rows.filter((r) => {
        const stateOk = !opt || (cfg.filterRule
          ? cfg.filterRule(r.item, opt)
          : r.cells[cfg.statusCol] === opt);
        return stateOk && (!q || r.searchText.includes(q));
      });

      if (ui.sortCol >= 0) {
        const c = ui.sortCol;
        const dir = ui.sortDir;
        const byNum = isRightAlignedCol(cfg.columns[c]);
        visibleRows = [...visibleRows].sort((a, b) => {
          const va = a.cells[c] || '';
          const vb = b.cells[c] || '';
          const cmp = byNum
            ? numericValue(va) - numericValue(vb)
            : va.localeCompare(vb, 'zh-CN', { numeric: true });
          return cmp * dir;
        });
      }

      if (!visibleRows.some((r) => r.key === ui.selectedKey)) {
        ui.selectedKey = null;
      }

      tbody.innerHTML = '';
      if (visibleRows.length === 0) {
        scrollBox.hidden = true;
        emptyBox.hidden = false;
        emptyBox.innerHTML = '';
        emptyBox.appendChild(el('div', {
          className: 'table-empty-title',
          text: cfg.rows.length === 0 ? '暂无记录' : '没有匹配的记录',
        }));
        emptyBox.appendChild(el('div', {
          className: 'table-empty-help',
          text: cfg.rows.length === 0
            ? cfg.emptyMessage
            : (ui.filterIdx > 0 ? '可选择首项取消状态筛选，或更换搜索内容。' : '请更换关键词，或清空搜索框查看全部记录。'),
        }));
      } else {
        scrollBox.hidden = false;
        emptyBox.hidden = true;
        const frag = document.createDocumentFragment();
        for (const r of visibleRows) {
          const extraRowCls = cfg.rowClass ? cfg.rowClass(r.item) : '';
          const tr = el('tr', {
            className: [extraRowCls, r.key === ui.selectedKey ? 'is-selected' : ''].filter(Boolean).join(' '),
            'data-key': r.key,
            onClick: () => {
              ui.selectedKey = r.key;
              tbody.querySelectorAll('tr.is-selected').forEach((x) => x.classList.remove('is-selected'));
              tr.classList.add('is-selected');
              updateActionButtons();
            },
            onDblclick: () => {
              ui.selectedKey = r.key;
              if (cfg.onDetail) cfg.onDetail(r.item);
            },
          });

          r.cells.forEach((rawVal, cIdx) => {
            const colName = cfg.columns[cIdx];
            const raw = rawVal == null ? '' : String(rawVal);
            const isStatus = cIdx === cfg.statusCol && raw !== '';
            const td = document.createElement('td');
            td.title = raw;
            const classes = [];
            if (isRightAlignedCol(colName)) classes.push('is-right');
            if (isNumericCol(colName)) classes.push('cell-num');
            if (cIdx === 0) classes.push('cell-strong');
            if (colName === '通知内容' || colName === '详细内容' || colName === '短信正文' || colName === '摘要说明') classes.push('col-wrap');
            if (colName.includes('费用') && raw !== '¥0.00' && raw !== '—') classes.push('cell-fee-alert');
            if (classes.length) td.className = classes.join(' ');

            const customNode = cfg.renderCell ? cfg.renderCell(cIdx, r.item, raw) : null;
            if (customNode) {
              td.appendChild(customNode);
            } else if (colName === '取件码' && /^[0-9]{6}$/.test(raw)) {
              td.appendChild(el('span', { className: 'cell-code', text: raw }));
            } else if (colName === '取件码' && raw === '待接单') {
              td.appendChild(el('span', { className: 'cell-code-locked', text: raw }));
            } else if (isStatus) {
              td.appendChild(renderStatusCell(raw));
            } else if (colName === '入库时间' || colName === '免费截止') {
              td.textContent = shortDate(raw);
            } else {
              td.textContent = raw;
            }
            tr.appendChild(td);
          });

          if (cfg.rowActions) {
            const actTd = el('td', { className: 'row-actions-cell' });
            for (const btnSpec of cfg.rowActions(r.item)) {
              actTd.appendChild(el('button', {
                type: 'button',
                className: 'row-btn' + (btnSpec.kind ? ` is-${btnSpec.kind}` : ''),
                text: btnSpec.label,
                onClick: (ev) => {
                  ev.stopPropagation();
                  ui.selectedKey = r.key;
                  btnSpec.run(r.item);
                },
              }));
            }
            tr.appendChild(actTd);
          }

          frag.appendChild(tr);
        }
        tbody.appendChild(frag);
      }

      const syncShort = state.snapshot.now && state.snapshot.now.length === 19
        ? state.snapshot.now.slice(5) : (state.snapshot.now || '');
      totalSpan.textContent = (visibleRows.length === cfg.rows.length
        ? `共 ${visibleRows.length} 条记录`
        : `已筛选 ${visibleRows.length} 条，共 ${cfg.rows.length} 条`)
        + (syncShort ? ` · 同步于 ${syncShort}` : '');
      hintSpan.hidden = visibleRows.length === 0;
      updateActionButtons();
    }

    searchInput.addEventListener('input', () => {
      ui.q = searchInput.value;
      clearSearchBtn.hidden = !ui.q;
      refreshTable();
    });

    tableEl.addEventListener('keydown', (e) => {
      if (visibleRows.length === 0) return;
      const idx = visibleRows.findIndex((r) => r.key === ui.selectedKey);
      if (e.key === 'ArrowDown') {
        e.preventDefault();
        const next = idx < 0 ? 0 : Math.min(visibleRows.length - 1, idx + 1);
        ui.selectedKey = visibleRows[next].key;
        refreshTable();
        const rowEl = tbody.children[next];
        if (rowEl) rowEl.scrollIntoView({ block: 'nearest' });
      } else if (e.key === 'ArrowUp') {
        e.preventDefault();
        const next = idx < 0 ? 0 : Math.max(0, idx - 1);
        ui.selectedKey = visibleRows[next].key;
        refreshTable();
        const rowEl = tbody.children[next];
        if (rowEl) rowEl.scrollIntoView({ block: 'nearest' });
      } else if (e.key === 'Enter' && idx >= 0 && cfg.onDetail) {
        e.preventDefault();
        cfg.onDetail(visibleRows[idx].item);
      }
    });

    refreshTable();
    state.activeTableCtx = {
      focusSearch: () => { searchInput.focus(); searchInput.select(); },
    };
  }

  // ==================== CSV Export (RFC-4180 + UTF-8 BOM) ====================
  function csvCell(val) {
    const s = val == null ? '' : String(val);
    if (!/[",\r\n]/.test(s)) return s;
    return '"' + s.replace(/"/g, '""') + '"';
  }

  function exportTableCsv(prefix, columns, rows) {
    const lines = [columns.map(csvCell).join(',')];
    for (const r of rows) {
      lines.push(r.cells.map(csvCell).join(','));
    }
    const content = '\uFEFF' + lines.join('\r\n') + '\r\n';
    const blob = new Blob([content], { type: 'text/csv;charset=utf-8' });
    const stamp = (state.snapshot.now || '').replace(/[-:\s]/g, '').slice(0, 12);
    const filename = `${prefix}-${stamp || 'export'}.csv`;
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = filename;
    document.body.appendChild(a);
    a.click();
    a.remove();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
    showMessage('导出成功', `已导出 ${rows.length} 条可见记录至 ${filename}（UTF-8 CSV）。`);
  }

  // ==================== 9 Workspace Pages ====================
  function renderParcelsPage(container) {
    const snap = state.snapshot;
    const actor = snap.actor;
    const student = isStudent();
    const delegatedPage = state.page === 'DELEGATED';
    const warningPage = state.page === 'OVERDUE';
    const todayPrefix = (snap.now || '').slice(0, 10);

    const all = snap.parcels.filter((p) => {
      if (!student) return true;
      return delegatedPage ? p.delegateId === actor.id : p.studentId === actor.id;
    });

    const columns = [
      '运单号',
      student ? '取件码' : '收件人',
      '类型',
      '货位',
      '免费截止',
      '滞留进度',
      delegatedPage ? '委托人' : '代取人',
      '应收费用',
    ];

    const nowMs = parseTsMs(snap.now) || Date.now();
    const rows = [];
    for (const p of all) {
      if (warningPage && p.statusLabel !== '已超时' && p.statusLabel !== '即将超时') continue;
      const latest = latestDelegationOf(p.id);
      const latestCase = latestCaseOf(p.id);
      const codeDisp = !p.waiting ? '已失效' : (p.code ? p.code : '待接单');
      const cells = [
        p.tracking,
        student ? codeDisp : nameOf(p.studentId),
        kindOf(p.kindId),
        p.slotId,
        fullDate(p.deadline),
        p.statusLabel,
        nameOf(delegatedPage ? p.studentId : p.delegateId),
        yuan(p.feeCents),
      ];
      const delExtra = latest ? `${latest.statusLabel} ${latest.targetLocation || ''} ${latest.actualLocation || ''}` : '';
      const caseExtra = latestCase ? `${latestCase.caseTypeLabel} ${latestCase.statusLabel} ${latestCase.reason || ''}` : '';
      const extra = `${whoOf(p.studentId)} ${whoOf(p.delegateId)} ${whoOf(p.pickerId)} ${p.kindId} ${fullDate(p.arrived)} ${fullDate(p.picked)} ${delExtra} ${caseExtra}`;
      rows.push({
        key: String(p.id),
        item: p,
        cells,
        searchText: (cells.join(' ') + ' ' + extra).toLowerCase(),
      });
    }

    const actions = [];
    if (!student) {
      if (warningPage) {
        actions.push({ label: '一键邮箱提醒', glyph: 'notice', primary: true, requiresRecord: false, run: openBatchReminderDialog });
        if (isAdmin()) actions.push({ label: 'QQ邮箱配置', glyph: 'edit', requiresRecord: false, run: openMailConfigDialog });
        actions.push({ label: '邮件记录', requiresRecord: false, run: openEmailLogDialog });
        actions.push({ label: '导出 CSV', glyph: 'export', requiresRecord: false, run: (getVis) => exportTableCsv('超时预警', columns, getVis()) });
      } else {
        actions.push({ label: '扫码/合单核销', requiresRecord: false, run: openQuickCheckoutDialog });
        actions.push({ label: '新件入库上架', glyph: 'plus', primary: true, requiresRecord: false, run: openReceiveDialog });
        actions.push({ label: '批量入库', glyph: 'plus', requiresRecord: false, run: openBatchReceiveDialog });
        actions.push({
          label: '打印贴纸',
          requiresRecord: false,
          run: (getVis) => {
            const waitingIds = getVis().map((r) => r.item).filter((p) => p.waiting).slice(0, 20).map((p) => p.id);
            if (!waitingIds.length) { showMessage('操作提示', '当前可见列表中没有可打印贴纸的在库包裹。'); return; }
            openShelfLabelsDialog(waitingIds, `在库包裹离线二维码货架贴纸（共 ${waitingIds.length} 张）`);
          },
        });
        actions.push({ label: '导出 CSV', glyph: 'export', requiresRecord: false, run: (getVis) => exportTableCsv('包裹台账', columns, getVis()) });
      }
    } else if (state.page === 'PARCEL') {
      actions.push({ label: '信用画像', requiresRecord: false, run: () => openCreditDialog(actor.id) });
      actions.push({ label: '个人资料/邮箱', glyph: 'notice', requiresRecord: false, run: openProfileDialog });
    }

    buildDataTable(container, {
      pageKey: state.page,
      hint: student ? '搜索运单号、取件码、地点或姓名' : '搜索运单号、姓名、学号或货位',
      columns,
      statusCol: 5,
      options: warningPage
        ? ['所有预警', '已超时', '即将超时']
        : ['全部状态', '全部在库', '待取件', '即将超时', '已超时', '异常/退件', '委托中', '交接进行中', '交接异常', '已出库', '已拒收退回', '已滞留清架'],
      filterRule: (p, opt) => {
        const del = activeDelegationOf(p.id);
        const oc = openCaseOf(p.id);
        if (opt === '全部在库') return p.waiting;
        if (opt === '异常/退件') return Boolean(oc || p.returned || p.cleared);
        if (opt === '委托中') return p.delegated;
        if (opt === '交接进行中') return Boolean(del && ['PENDING_ACCEPT', 'ACCEPTED', 'PICKED', 'DELIVERED'].includes(del.status));
        if (opt === '交接异常') return Boolean(del && del.status === 'DISPUTED');
        return opt === p.statusLabel;
      },
      rows,
      actions,
      rowClass: (p) => {
        const del = activeDelegationOf(p.id);
        const oc = openCaseOf(p.id);
        if ((del && del.status === 'DISPUTED') || (oc && oc.caseType === 'DAMAGE_HOLD')) return 'row-is-overdue';
        if ((del && del.status === 'DELIVERED') || (oc && oc.caseType === 'RETURN_REQUEST')) return 'row-is-warn';
        if (!p.waiting) return '';
        return (p.overdue || p.statusLabel === '已超时') ? 'row-is-overdue' : p.statusLabel === '即将超时' ? 'row-is-warn' : '';
      },
      renderCell: (cIdx, p) => (cIdx === 5 ? renderParcelRetentionCell(p, nowMs) : null),
      rowActions: (p) => {
        const list = [];
        const del = activeDelegationOf(p.id);
        const oc = openCaseOf(p.id);
        if (student) {
          if (state.page === 'PARCEL') {
            if (p.waiting) {
              if (oc && oc.caseType === 'DAMAGE_HOLD') {
                list.push({ label: '看破损图', kind: 'accent', run: openParcelDetail });
                list.push({ label: '申退', run: openRequestReturnDialog });
              } else if (oc && oc.caseType === 'RETURN_REQUEST') {
                list.push({ label: '凭证', kind: 'primary', run: openPickupVoucherDialog });
                if (!oc.hasPhoto) list.push({ label: '撤回拒收', run: openCancelReturnDialog });
              } else {
                list.push({ label: '凭证', kind: 'primary', run: openPickupVoucherDialog });
                if (p.delegated) {
                  list.push({ label: '改地点', run: openEditInstructionDialog });
                  list.push({ label: '改派', run: openDelegateDialog });
                  list.push({ label: '撤销', run: openRevokeDialog });
                } else if (openPoolOf(p.id)) {
                  const po = openPoolOf(p.id);
                  list.push({ label: '撤回挂单', run: () => openCancelPoolDialog(po) });
                } else {
                  list.push({ label: '委托代取', run: openDelegateDialog });
                  list.push({ label: '发至广场', run: openPublishPoolDialog });
                  list.push({ label: '拒收', run: openRequestReturnDialog });
                }
              }
            } else if (del && del.ownerId === actor.id) {
              if (del.status === 'DELIVERED') {
                list.push({ label: '看图签收', kind: 'accent', run: openConfirmReceiptDialog });
                list.push({ label: '异常', run: openReportDisputeDialog });
              } else if (del.status === 'PICKED') {
                list.push({ label: '确认收货', kind: 'primary', run: openConfirmReceiptDialog });
                list.push({ label: '改地点', run: openEditInstructionDialog });
                list.push({ label: '催交接', run: triggerRemindHandover });
                list.push({ label: '异常', run: openReportDisputeDialog });
              }
            }
          } else if (state.page === 'DELEGATED') {
            if (p.waiting) {
              if (del && del.status === 'PENDING_ACCEPT') {
                list.push({ label: '接受委托', kind: 'accent', run: openAcceptDelegationDialog });
                list.push({ label: '退回', run: openDeclineDelegationDialog });
              } else {
                list.push({ label: '凭证', kind: 'primary', run: openPickupVoucherDialog });
                list.push({ label: '退回', run: openDeclineDelegationDialog });
              }
            } else if (del && del.delegateId === actor.id) {
              if (del.status === 'PICKED') {
                list.push({ label: '拍照交付', kind: 'accent', run: openDeliverDelegationDialog });
              } else if (del.status === 'DELIVERED') {
                list.push({ label: '重传凭证', run: openDeliverDelegationDialog });
                list.push({ label: '催确认', run: triggerRemindHandover });
              }
            }
          }
        } else {
          if (p.waiting) {
            if (oc && oc.caseType === 'DAMAGE_HOLD') {
              list.push({ label: '异常处置', kind: 'accent', run: openResolveExceptionDialog });
              list.push({ label: '换位', run: openRelocateDialog });
            } else if (oc && oc.caseType === 'RETURN_REQUEST') {
              list.push({ label: '核验退件', kind: 'accent', run: openConfirmReturnDialog });
              list.push({ label: '核验出库', run: openCheckoutDialog });
            } else {
              list.push({ label: '核验出库', kind: 'primary', run: openCheckoutDialog });
              if (warningPage) {
                list.push({ label: '发短信', run: (item) => openSendParcelSmsDialog(item, true) });
                list.push({ label: '发邮件', run: openSingleParcelMailDialog });
                const overHours = p.overdue ? Math.floor((nowMs - parseTsMs(p.deadline)) / 3600000) : 0;
                if (isAdmin() && overHours >= 72) {
                  list.push({ label: '清架', run: openClearStaleDialog });
                }
              } else {
                list.push({ label: '发短信', run: (item) => openSendParcelSmsDialog(item, false) });
                list.push({ label: '换位', run: openRelocateDialog });
                list.push({ label: '破损', run: openReportExceptionDialog });
              }
            }
          } else if (isAdmin() && del && del.status === 'DISPUTED') {
            list.push({ label: '处理异常', kind: 'accent', run: openResolveDisputeDialog });
          }
        }
        list.push({ label: '详情', run: openParcelDetail });
        return list;
      },
      onDetail: openParcelDetail,
      emptyMessage: state.page === 'DELEGATED'
        ? '收到同学的委托后，可在这里查看取件码。'
        : warningPage
          ? '没有已超时或两小时内到期的在库包裹。'
          : student
            ? '包裹到站后，这里会显示货位和取件码。'
            : '使用“新件入库上架”登记第一件包裹。',
    });

    if (warningPage) {
      const ms = snap.mailStatus || {};
      const eng = ms.engine || {};
      const sentCnt = (snap.reminders || []).filter((r) => r.status === 'SENT').length;
      const summaryText = isAdmin()
        ? `QQ 邮箱到期提醒：${ms.summary || '1265466664@qq.com (smtp.qq.com:465)'} · 提前 ${ms.leadHours || 2} 小时预警 · 已送达 ${sentCnt} 封 · 异步线程 ${eng.dispatcherState || 'NEW'}（wait/notify 队列 ${eng.queuedNow || 0}/${eng.capacity || 64}）`
        : `QQ 邮箱到期提醒：提前 ${ms.leadHours || 2} 小时自动预警 · 已送达 ${sentCnt} 封（通道参数由管理员统一维护）`;
      container.appendChild(el('div', {
        className: 'page-footnote',
        text: summaryText,
      }));
    } else if (student && state.page === 'PARCEL') {
      const self = snap.users.find((u) => u.id === actor.id) || actor;
      const smsCnt = (snap.smsLogs || []).length;
      const phonePart = self.phone
        ? ` · 短信手机号 ${self.phone}（收件箱 ${smsCnt} 条）`
        : ' · 尚未登记短信手机号（点击「资料」补充）';
      const mailNote = self.email
        ? `已绑定提醒邮箱：${self.email}${phonePart}`
        : `尚未绑定提醒邮箱：点击右上角「个人资料/邮箱」绑定 QQ 邮箱${phonePart}`;
      container.appendChild(el('div', {
        className: 'page-footnote' + (self.email ? '' : ' is-warn'),
        text: mailNote,
      }));
    }
  }

  function renderPoolPage(container) {
    const snap = state.snapshot;
    const actor = snap.actor;
    const student = isStudent();
    const myCredit = student ? creditOf(actor.id) : null;

    container.appendChild(el('div', { className: 'pool-privacy-banner' },
      el('span', {
        text: student
          ? `隐私最小化保护：公开挂单仅展示宿舍片区、货区、快递类型与酬谢；姓名、学号、运单号、门牌与 6 位取件码在抢单前严格隐藏，抢单由行锁防并发超卖。`
          : `公开代取广场监管视图：实时查看全校挂单、抢单归属与发单/接单信用分；抢单成功后自动转入两阶段安全代取（拍照/4 位交接码/仲裁）。`,
      }),
      student
        ? el('button', {
            type: 'button',
            className: 'btn',
            text: `我的信用 ${myCredit.score} 分 · ${myCredit.tier}`,
            onClick: () => openCreditDialog(actor.id),
          })
        : el('button', {
            type: 'button',
            className: 'btn',
            text: '全校学生信用榜单',
            onClick: () => openCreditDialog(null),
          })
    ));

    const columns = ['单号', '宿舍片区', '货区 / 类型', '交付方式', '顺路酬谢', '发单人信用', '状态', '发布时间'];
    const rows = (snap.poolOrders || []).map((po) => {
      const ownerDisp = po.mine
        ? `本人发单（${po.ownerCreditScore}分）`
        : (!student ? `${po.ownerName} · ${po.ownerCreditScore}分` : `匿名同学 · ${po.ownerCreditScore}分`);
      const cells = [
        `#${po.id}`,
        po.dormArea,
        `${po.zoneHint ? `${po.zoneHint} · ` : ''}${po.kindName}`,
        po.deliveryModeLabel,
        po.rewardNote,
        ownerDisp,
        po.statusLabel,
        shortDate(po.createdAt),
      ];
      const extra = `${po.tracking || ''} ${po.ownerId || ''} ${po.ownerName || ''} ${po.ownerNote || ''} ${po.targetLocation || ''}`;
      return { key: String(po.id), item: po, cells, searchText: (cells.join(' ') + ' ' + extra).toLowerCase() };
    });

    const detail = (po) => showInfoDialog(`公开代取挂单 #${po.id}`, [
      '宿舍片区', po.dormArea,
      '货区 / 类型', `${po.zoneHint || '—'} · ${po.kindName}`,
      '交付方式', po.deliveryModeLabel,
      '顺路酬谢', po.rewardNote,
      '包裹备注', po.ownerNote || '无',
      '发单人信用', `${po.ownerCreditScore} 分`,
      '当前状态', po.statusLabel,
      '详细地点 / 运单', po.tracking ? `${po.tracking} · ${po.targetLocation}` : '（抢单成功后自动向唯一胜出者解锁）',
      '发布时间', fullDate(po.createdAt),
    ]);

    const actions = [];
    if (student) {
      actions.push({ label: '我的信用流水', primary: true, requiresRecord: false, run: () => openCreditDialog(actor.id) });
    } else {
      actions.push({ label: '全校信用榜单', primary: true, requiresRecord: false, run: () => openCreditDialog(null) });
    }

    buildDataTable(container, {
      pageKey: 'POOL',
      hint: '搜宿舍片区、货区、类型或状态',
      columns,
      statusCol: 6,
      options: ['全部挂单', '待抢单', '已被抢单接取', '发单人已撤单'],
      rows,
      actions,
      rowClass: (po) => (po.open ? 'row-is-warn' : ''),
      rowActions: (po) => {
        const list = [];
        if (po.open) {
          if (student && !po.mine) {
            list.push({ label: '抢单接取', kind: 'accent', run: openClaimPoolDialog });
          }
          if (po.mine || !student) {
            list.push({ label: '撤回挂单', run: openCancelPoolDialog });
          }
        }
        list.push({ label: '详情', run: detail });
        return list;
      },
      onDetail: detail,
      emptyMessage: '暂无公开代取广场挂单；学生可在「我的包裹」点击「发至广场」发布顺路代取。',
    });
  }

  function renderStudentsPage(container) {
    if (isAdmin()) {
      const columns = ['账号/学号', '姓名', '角色', '联系电话', '提醒邮箱', '账号状态'];
      const rows = state.snapshot.users
        .filter((u) => u.role === 'STUDENT' || u.role === 'STAFF')
        .map((u) => {
          const roleLabel = u.role === 'STAFF' ? '站员' : '学生';
          const st = u.active ? '已启用' : '已停用';
          const cells = [u.id, u.name, roleLabel, u.phone || '—', u.email || '—', st];
          return { key: u.id, item: u, cells, searchText: cells.join(' ').toLowerCase() };
        });
      const detail = (u) => showInfoDialog('账号详情', [
        '账号/学号', u.id, '姓名', u.name, '角色', u.role === 'STAFF' ? '站员' : '学生',
        '手机', u.phone || '—', '提醒邮箱', u.email || '—',
        '校园余额', u.role === 'STUDENT' ? yuan(u.walletCents || 0) : '—',
        '状态', u.active ? '已启用' : '已停用',
      ]);
      const edit = (u) => (u.role === 'STAFF' ? openStaffDialog(u) : openStudentDialog(u));
      const actions = [
        { label: '详情', requiresRecord: true, run: detail },
        { label: '编辑', glyph: 'edit', requiresRecord: true, run: edit },
        {
          label: '调信用',
          requiresRecord: true,
          run: (u) => {
            if (u.role !== 'STUDENT') { showMessage('操作提示', '仅支持对学生账号调整代取信用分。'); return; }
            openAdjustCreditDialog(u);
          },
        },
        {
          label: '柜台充值',
          requiresRecord: true,
          run: (u) => {
            if (u.role !== 'STUDENT') { showMessage('操作提示', '仅支持为学生账号充值校园余额。'); return; }
            openCounterTopUpDialog(u);
          },
        },
        { label: '新增学生', glyph: 'plus', primary: true, requiresRecord: false, run: () => openStudentDialog(null) },
        { label: '新增站员', glyph: 'plus', requiresRecord: false, run: () => openStaffDialog(null) },
        { label: '导出 CSV', glyph: 'export', requiresRecord: false, run: (getVis) => exportTableCsv('账号管理', columns, getVis()) },
      ];
      buildDataTable(container, {
        pageKey: 'STUDENT',
        hint: '搜学号/工号、姓名、手机号或邮箱',
        columns,
        statusCol: 5,
        options: ['全部账号', '学生', '站员', '已启用', '已停用'],
        filterRule: (u, opt) => (opt === '学生' ? u.role === 'STUDENT'
          : opt === '站员' ? u.role === 'STAFF'
          : opt === '已启用' ? u.active
          : opt === '已停用' ? !u.active : true),
        rows,
        actions,
        onDetail: detail,
        emptyMessage: '点击“新增学生”或“新增站员”登记账号。',
      });
      return;
    }
    const columns = ['学号', '学生姓名', '联系电话', '提醒邮箱', '账号状态'];
    const rows = state.snapshot.users
      .filter((u) => u.role === 'STUDENT')
      .map((u) => {
        const st = u.active ? '已启用' : '已停用';
        const cells = [u.id, u.name, u.phone || '—', u.email || '—', st];
        return { key: u.id, item: u, cells, searchText: cells.join(' ').toLowerCase() };
      });
    const detail = (u) => showInfoDialog('学生信息', ['学号', u.id, '姓名', u.name, '手机', u.phone || '—', '提醒邮箱', u.email || '—', '状态', u.active ? '已启用' : '已停用']);
    buildDataTable(container, {
      pageKey: 'STUDENT',
      hint: '搜学号、姓名、手机号或邮箱',
      columns,
      statusCol: 4,
      options: ['全部状态', '已启用', '已停用'],
      rows,
      actions: [{ label: '详情', requiresRecord: true, run: detail }],
      onDetail: detail,
      emptyMessage: '请联系管理员录入学生基础数据。',
    });
  }

  function renderSlotsPage(container) {
    const columns = ['货位编号', '分区', '适用类型', '状态', '当前运单号'];
    const rows = state.snapshot.slots.map((s) => {
      const p = state.occupied.get(s.id);
      const st = !s.active ? '已停用' : p ? '使用中' : '空闲';
      const cells = [s.id, s.zone, kindOf(s.kindId), st, p ? p.tracking : '—'];
      return { key: s.id, item: s, cells, searchText: (cells.join(' ') + ' ' + s.kindId).toLowerCase() };
    });
    const detail = (s) => {
      const p = state.occupied.get(s.id);
      showInfoDialog('货位详情', ['货位编号', s.id, '分区', s.zone, '适用类型', kindOf(s.kindId), '状态', s.active ? '已启用' : '已停用', '运单', p ? p.tracking : '—']);
    };
    const actions = [{ label: '详情', requiresRecord: true, run: detail }];
    if (isAdmin()) {
      actions.push({ label: '编辑', glyph: 'edit', requiresRecord: true, run: (s) => openSlotDialog(s) });
      actions.push({ label: '新增', glyph: 'plus', primary: true, requiresRecord: false, run: () => openSlotDialog(null) });
      actions.push({ label: '批量增位', glyph: 'plus', requiresRecord: false, run: openBatchSlotsDialog });
    }
    actions.push({ label: '导出 CSV', glyph: 'export', requiresRecord: false, run: (getVis) => exportTableCsv('货架管理', columns, getVis()) });
    buildDataTable(container, {
      pageKey: 'SLOT',
      hint: '搜货位、分区、类型或运单',
      columns,
      statusCol: 3,
      options: ['全部状态', '空闲', '使用中', '已停用'],
      rows,
      actions,
      onDetail: detail,
      emptyMessage: isAdmin() ? '点击“新增”或“批量增位”开设货架。' : '请联系管理员录入基础数据。',
    });
  }

  function renderKindsPage(container) {
    const columns = ['类型编号', '类型名称', '免费时长', '超期单价', '状态'];
    const rows = state.snapshot.kinds.map((k) => {
      const st = k.active ? '已启用' : '已停用';
      const cells = [k.id, k.name, `${k.freeHours} 小时`, `${yuan(k.dailyCents)} / 天`, st];
      return { key: k.id, item: k, cells, searchText: cells.join(' ').toLowerCase() };
    });
    const detail = (k) => showInfoDialog('收费标准', [
      '类型编号', k.id,
      '类型名称', k.name,
      '免费时长', `${k.freeHours} 小时`,
      '超期单价', `${yuan(k.dailyCents)} / 天`,
      '计费规则', '超时每满或不足 24 小时均计 1 天。',
      '状态', k.active ? '已启用' : '已停用',
    ]);
    const actions = [{ label: '详情', requiresRecord: true, run: detail }];
    if (isAdmin()) {
      actions.push({ label: '编辑', glyph: 'edit', requiresRecord: true, run: (k) => openKindDialog(k) });
      actions.push({ label: '新增', glyph: 'plus', primary: true, requiresRecord: false, run: () => openKindDialog(null) });
    }
    buildDataTable(container, {
      pageKey: 'TYPE',
      hint: '搜类型编号、名称或单价',
      columns,
      statusCol: 4,
      options: ['全部状态', '已启用', '已停用'],
      rows,
      actions,
      onDetail: detail,
      emptyMessage: isAdmin() ? '点击“新增”登记第一条记录。' : '请联系管理员录入基础数据。',
    });
  }

  function renderNoticesPage(container) {
    const snap = state.snapshot;
    const student = isStudent();
    const smsLogs = snap.smsLogs || [];
    const smsSt = snap.smsStatus || {};
    const notices = snap.notices || [];
    if (state.noticeTab !== 'SMS' && state.noticeTab !== 'NOTICE') {
      state.noticeTab = 'SMS';
    }

    const tabBar = el('div', { className: 'notice-subtabs' },
      el('div', { className: 'notice-tab-group' },
        el('button', {
          type: 'button',
          className: 'notice-tab-btn' + (state.noticeTab === 'SMS' ? ' is-active' : ''),
          text: student ? `手机短信收件箱（${smsLogs.length}）` : `收件人手机短信（${smsLogs.length}）`,
          onClick: () => { state.noticeTab = 'SMS'; renderShell(); },
        }),
        el('button', {
          type: 'button',
          className: 'notice-tab-btn' + (state.noticeTab === 'NOTICE' ? ' is-active' : ''),
          text: `站内消息通知（${notices.length}）`,
          onClick: () => { state.noticeTab = 'NOTICE'; renderShell(); },
        })
      ),
      el('div', { className: 'notice-tab-group' },
        isAdmin() ? el('button', {
          type: 'button',
          className: 'btn',
          text: '短信网关配置',
          onClick: openSmsConfigDialog,
        }) : null
      )
    );
    container.appendChild(tabBar);

    const gwBar = el('div', { className: 'sms-gateway-bar' + (smsSt.configured ? ' is-live' : '') },
      el('span', {
        text: `多通道手机短信网关：${smsSt.summary || '离线仿真手机收件箱'}`,
      }),
      el('span', {
        text: smsSt.configured
          ? `当前真发模式：${smsSt.effectiveProviderLabel || smsSt.effectiveProvider}`
          : (student ? '包裹入库上架自动下发取件码短信' : '未填云密钥时自动降级仿真收件箱（可随时切阿里云/Spug真发）'),
      })
    );
    container.appendChild(gwBar);

    if (state.noticeTab === 'NOTICE') {
      const columns = ['发送时间', '收件人', '通知内容'];
      const rows = notices.map((n) => {
        const cells = [fullDate(n.created), whoOf(n.studentId), n.body];
        return { key: String(n.id), item: n, cells, searchText: cells.join(' ').toLowerCase() };
      });
      const detail = (n) => showInfoDialog('站内通知', ['时间', fullDate(n.created), '收件人', whoOf(n.studentId), '内容', n.body]);
      const actions = [{ label: '查看通知', glyph: 'notice', requiresRecord: true, run: detail }];
      if (!student) {
        actions.push({ label: isAdmin() ? '发布通知' : '发定向通知', glyph: 'plus', primary: true, requiresRecord: false, run: openPublishNoticeDialog });
      }
      buildDataTable(container, {
        pageKey: 'NOTICE',
        hint: '搜通知内容、收件人或日期',
        columns,
        statusCol: -1,
        options: [],
        rows,
        actions,
        onDetail: detail,
        emptyMessage: '入库、委托和取件后，站内通知会显示在这里。',
      });
      return;
    }

    // SMS Tab
    if (student) {
      const self = snap.users.find((u) => u.id === snap.actor.id) || snap.actor;
      const realCnt = smsLogs.filter((r) => r.status === 'SENT').length;
      const simCnt = smsLogs.filter((r) => r.status === 'SIMULATED').length;

      const handset = el('div', { className: 'sms-handset-panel' },
        el('div', { className: 'sms-handset-top' },
          el('span', { text: '收件人手机短信终端' }),
          el('span', { className: 'status-seal ' + (smsSt.configured ? 'is-ok' : 'is-amber'), text: smsSt.configured ? '云短信真发' : '仿真收件箱' })
        ),
        el('div', { className: 'sms-handset-phone', text: self.phone || '未登记手机号' }),
        detailRow('收件学生', `${self.name}（${self.id}）`),
        detailRow('短信签名', `【${smsSt.signName || '郑州大学快递驿站'}】`),
        detailRow('累计收到短信', `${smsLogs.length} 条（真发 ${realCnt} / 仿真 ${simCnt}）`),
        el('div', {
          className: 'form-tip',
          text: self.phone
            ? '包裹入库上架后将自动向您的手机号发送含货位与 6 位取件码的短信；管理员接入阿里云 SMS 或 Spug 网关后将同步真发至您的实体手机。'
            : '您尚未登记 11 位手机号，请点击顶部「资料」补充手机号以便接收取件码短信。',
        }),
        el('button', {
          type: 'button',
          className: 'btn',
          text: '修改绑定手机号',
          onClick: openProfileDialog,
        })
      );

      const listCol = el('div', { className: 'sms-card-list' });
      if (smsLogs.length === 0) {
        listCol.appendChild(el('div', { className: 'sms-msg-card' },
          el('div', { className: 'sms-msg-body', text: '暂无手机短信记录；有新包裹入库上架或驿站发送提醒后，取件码短信会实时显示在此收件箱中。' })
        ));
      } else {
        for (const r of smsLogs) {
          const matchingParcel = r.parcelId ? snap.parcels.find((p) => p.id === r.parcelId && p.waiting) : null;
          listCol.appendChild(el('article', {
            className: 'sms-msg-card' + (r.scene === 'OVERDUE' ? ' is-overdue' : ''),
          },
            el('div', { className: 'sms-msg-head' },
              el('div', { className: 'sms-msg-tags' },
                el('span', { className: 'delegate-tag', text: r.sceneLabel }),
                renderStatusCell(r.statusLabel),
                r.pickupCode ? el('span', { className: 'sms-code-pill', text: `取件码 ${r.pickupCode}` }) : null
              ),
              el('span', { text: fullDate(r.sentAt) })
            ),
            el('div', { className: 'sms-msg-body', text: r.content }),
            el('div', { className: 'sms-msg-foot' },
              el('span', {
                text: `接收号：${r.phone} · 通道：${r.channelLabel}${r.providerMsgId ? ` · 回执 ${r.providerMsgId}` : ''}`,
              }),
              matchingParcel ? el('button', {
                type: 'button',
                className: 'row-btn is-primary',
                text: '打开取件码凭证',
                onClick: () => openPickupVoucherDialog(matchingParcel),
              }) : null
            )
          ));
        }
      }
      container.appendChild(el('div', { className: 'sms-phone-shell' }, handset, listCol));
      return;
    }

    // Staff / Admin SMS Audit Ledger
    const columns = ['发送时间', '收件手机号', '关联运单', '场景', '取件码', '投递通道', '状态', '短信正文'];
    const rows = smsLogs.map((r) => {
      const cells = [
        shortDate(r.sentAt),
        r.phone || '—',
        r.tracking || '—',
        r.sceneLabel,
        r.pickupCode || '—',
        r.channelLabel,
        r.statusLabel,
        r.content,
      ];
      const extra = `${r.studentId || ''} ${whoOf(r.studentId)} ${r.providerMsgId || ''} ${r.detail || ''} ${r.actorId || ''}`;
      return { key: String(r.id), item: r, cells, searchText: (cells.join(' ') + ' ' + extra).toLowerCase() };
    });
    const detail = (r) => showInfoDialog(`手机短信回执 #${r.id}`, [
      '收件手机号', r.phone,
      '关联学生', r.studentId ? whoOf(r.studentId) : '直发手机号',
      '关联运单号', r.tracking || '—',
      '短信场景', r.sceneLabel,
      '取件码', r.pickupCode || '—',
      '投递通道', r.channelLabel,
      '投递状态', r.statusLabel,
      '网关回执号', r.providerMsgId || '—',
      '短信正文', r.content,
      '详细回执说明', r.detail || '—',
      '触发经办 / 时间', `${whoOf(r.actorId)} · ${fullDate(r.sentAt)}`,
    ]);
    const actions = [
      ...(isAdmin() ? [{ label: '发手机短信', glyph: 'plus', primary: true, requiresRecord: false, run: () => openSendCustomSmsDialog('', '') }] : []),
      { label: '查看回执', glyph: 'notice', requiresRecord: true, run: detail },
      { label: '导出 CSV', glyph: 'export', requiresRecord: false, run: (getVis) => exportTableCsv('手机短信审计台账', columns, getVis()) },
    ];
    buildDataTable(container, {
      pageKey: 'SMS_LOGS',
      hint: '搜手机号、运单号、取件码或正文',
      columns,
      statusCol: 6,
      options: ['全部状态', '已真发送达', '仿真收件箱', '发送失败', '无手机号跳过'],
      rows,
      actions,
      rowClass: (r) => (r.status === 'FAILED' || r.status === 'SKIPPED' ? 'row-is-overdue' : r.status === 'SIMULATED' ? 'row-is-warn' : ''),
      onDetail: detail,
      emptyMessage: isAdmin()
        ? '包裹入库上架后将自动向收件人发送取件码短信，也可在上方点击「发手机短信」即时触发。'
        : '包裹入库上架后将自动向收件人发送取件码短信；站员可在包裹台账或超时预警页对在库件按模板重发短信。',
    });
  }

  function renderEventsPage(container) {
    const columns = ['操作时间', '操作人', '操作类型', '详细内容'];
    const rows = state.snapshot.events.map((e) => {
      const cells = [fullDate(e.created), whoOf(e.actorId), e.action, e.detail];
      return { key: String(e.id), item: e, cells, searchText: cells.join(' ').toLowerCase() };
    });
    const detail = (e) => showInfoDialog('操作详情', ['操作时间', fullDate(e.created), '操作人', whoOf(e.actorId), '操作', e.action, '内容', e.detail]);
    buildDataTable(container, {
      pageKey: 'LOG',
      hint: '搜操作人、操作类型或内容',
      columns,
      statusCol: -1,
      options: [],
      rows,
      actions: [{ label: '导出 CSV', glyph: 'export', requiresRecord: false, run: (getVis) => exportTableCsv('操作日志', columns, getVis()) }],
      onDetail: detail,
      emptyMessage: '完成业务操作后，可在这里查看记录。',
    });
  }

  // ==================== Analytics Page (3 Interactive Charts) ====================
  function svgEl(tag, attrs, textContent) {
    const n = document.createElementNS('http://www.w3.org/2000/svg', tag);
    if (attrs) {
      for (const [k, v] of Object.entries(attrs)) {
        if (v != null) n.setAttribute(k === 'className' ? 'class' : k, String(v));
      }
    }
    if (textContent != null) n.textContent = String(textContent);
    return n;
  }

  function formatDuration(ageMin) {
    if (ageMin < 60) return `${ageMin} 分钟`;
    if (ageMin < 1440) return `${Math.floor(ageMin / 60)} 小时 ${ageMin % 60} 分`;
    return `${Math.floor(ageMin / 1440)} 天 ${Math.floor((ageMin % 1440) / 60)} 小时`;
  }

  function addDaysIso(isoDate, delta) {
    const [y, m, d] = isoDate.split('-').map(Number);
    const dt = new Date(Date.UTC(y, m - 1, d + delta));
    const mm = String(dt.getUTCMonth() + 1).padStart(2, '0');
    const dd = String(dt.getUTCDate()).padStart(2, '0');
    return { full: `${dt.getUTCFullYear()}-${mm}-${dd}`, short: `${mm}/${dd}` };
  }

  // ==================== Analytics Page ====================
  function renderAnalyticsPage(container) {
    const report = state.snapshot.analytics;
    if (!report) return;

    const counts = computeLiveCounts();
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
        buildRankingChart(report),
        buildUsageChart(report, totCap > 0 ? totOcc / totCap : 0)
      )
    );
    container.appendChild(wrap);
  }

  function buildTrendChart(report) {
    const defaultSummary = `累计 ${report.total30Days} 件 · 今日 ${report.todayCount} 件`;
    const summaryEl = el('span', { className: 'stat2-panel-sub', text: defaultSummary });

    const W = 1080, H = 180, L = 58, R = W - 20, T = 12, B = H - 28;
    const days = report.days;
    const peak = Math.max(1, ...days);
    // Guarantee clean headroom above max data point so upper-left boxed legend NEVER overlaps line/dots!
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

    // Horizontal dotted grid + inward major ticks on left & right spines
    for (let i = 0; i <= tickCount; i++) {
      const val = i * step;
      const y = B - ((B - T) * val) / maxY;
      svg.appendChild(svgEl('line', { x1: L, y1: y, x2: R, y2: y, stroke: '#C8CDD3', 'stroke-width': 0.85, 'stroke-dasharray': '2.5 2.5' }));
      svg.appendChild(svgEl('line', { x1: L, y1: y, x2: L + 6, y2: y, stroke: '#000000', 'stroke-width': 1.15 }));
      svg.appendChild(svgEl('line', { x1: R - 6, y1: y, x2: R, y2: y, stroke: '#000000', 'stroke-width': 1.15 }));
      svg.appendChild(svgEl('text', { x: L - 9, y: y + 4.2, 'text-anchor': 'end', fill: '#000000', 'font-family': 'Times New Roman, serif', 'font-size': 12.5, 'font-weight': 700 }, val));
    }

    // Vertical dotted grid + inward major ticks on bottom & top spines
    for (let i = 0; i < days.length; i++) {
      if (i % 5 === 0 || i === days.length - 1) {
        const d = addDaysIso(report.firstDate, i);
        svg.appendChild(svgEl('line', { x1: xs[i], y1: T, x2: xs[i], y2: B, stroke: '#C8CDD3', 'stroke-width': 0.85, 'stroke-dasharray': '2.5 2.5' }));
        svg.appendChild(svgEl('line', { x1: xs[i], y1: B, x2: xs[i], y2: B - 6, stroke: '#000000', 'stroke-width': 1.15 }));
        svg.appendChild(svgEl('line', { x1: xs[i], y1: T, x2: xs[i], y2: T + 6, stroke: '#000000', 'stroke-width': 1.15 }));
        svg.appendChild(svgEl('text', { x: xs[i], y: B + 19, 'text-anchor': 'middle', fill: '#000000', 'font-family': 'Times New Roman, serif', 'font-size': 12.5, 'font-weight': 700 }, d.short));
      }
    }

    // Pure-black MATLAB polyline + hollow white-fill black-stroke markers
    const cursorLine = svgEl('line', { x1: xs[days.length - 1], y1: T, x2: xs[days.length - 1], y2: B, stroke: '#9B1C1C', 'stroke-width': 1.1, 'stroke-dasharray': '3 3', opacity: 0 });
    svg.appendChild(cursorLine);
    const linePts = xs.map((x, i) => `${x.toFixed(1)},${ys[i].toFixed(1)}`).join(' ');
    svg.appendChild(svgEl('polyline', { points: linePts, fill: 'none', stroke: '#000000', 'stroke-width': 1.85, 'stroke-linejoin': 'miter' }));
    for (let i = 0; i < days.length; i++) {
      svg.appendChild(svgEl('circle', { cx: xs[i], cy: ys[i], r: 3.4, fill: '#FFFFFF', stroke: '#000000', 'stroke-width': 1.55 }));
    }

    // Active hover marker (hidden by default until hovered, clean static print look!)
    const activeRing = svgEl('circle', { cx: xs[days.length - 1], cy: ys[days.length - 1], r: 5.8, fill: 'none', stroke: '#9B1C1C', 'stroke-width': 1.6, opacity: 0 });
    const activeDot = svgEl('circle', { cx: xs[days.length - 1], cy: ys[days.length - 1], r: 2.8, fill: '#9B1C1C', opacity: 0 });
    svg.appendChild(activeRing);
    svg.appendChild(activeDot);

    // 4-side pure-black MATLAB bounding box
    svg.appendChild(svgEl('rect', { x: L, y: T, width: R - L, height: B - T, fill: 'none', stroke: '#000000', 'stroke-width': 1.35 }));

    // Rotated Y-axis label in LXGW WenKai
    const midY = (T + B) / 2;
    svg.appendChild(svgEl('text', {
      x: 17, y: midY, 'text-anchor': 'middle',
      transform: `rotate(-90 17 ${midY})`,
      fill: '#000000', 'font-family': 'LXGW WenKai, serif', 'font-size': 13, 'font-weight': 700,
    }, '日入库量（件）'));

    // Sharp white-fill black-bordered upper-left MATLAB legend (strictly above data points)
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

  function buildRankingChart(report) {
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
      g.appendChild(svgEl('title', null, `${p.tracking}（货位 ${p.slotId}）滞留 ${formatDuration(p.ageMinutes)}`));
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
      g.addEventListener('click', () => {
        const full = (state.snapshot.parcels || []).find((x) => x.tracking === p.tracking);
        if (full) openParcelDetail(full);
      });
      svg.appendChild(g);
    });

    svg.appendChild(svgEl('rect', { x: L, y: T, width: R - L, height: B - T, fill: 'none', stroke: '#000000', 'stroke-width': 1.3 }));
    svg.appendChild(svgEl('text', { x: (L + R) / 2, y: B + 17.5, 'text-anchor': 'middle', fill: '#000000', 'font-family': 'LXGW WenKai, serif', 'font-size': 12, 'font-weight': 700 }, '滞留时长（深红=已超时，纯黑=免费期内）'));
    panel.appendChild(svg);
    return panel;
  }

  function buildUsageChart(report, weightedRatio) {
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

    // Weighted-average red dashed reference line drawn BEFORE bars or behind white inside-bar labels — ZERO text collision!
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

      // Put bold white percentage cleanly centered INSIDE the dark bar (avoiding 50% dashed line completely!)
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
      g.addEventListener('click', () => {
        if (!isStudent()) {
          getUiState('SLOT').q = z.name;
          state.page = 'SLOT';
          renderShell();
        }
      });
      svg.appendChild(g);
    });

    // Crisp upper-right white-fill black-bordered MATLAB legend
    const legW = 166;
    svg.appendChild(svgEl('rect', { x: R - legW - 8, y: T + 7, width: legW, height: 24, fill: '#FFFFFF', stroke: '#000000', 'stroke-width': 1.0 }));
    svg.appendChild(svgEl('line', { x1: R - legW, y1: T + 19, x2: R - legW + 24, y2: T + 19, stroke: '#9B1C1C', 'stroke-width': 1.5, 'stroke-dasharray': '4 2.5' }));
    svg.appendChild(svgEl('text', { x: R - legW + 30, y: T + 23.5, fill: '#000000', 'font-family': 'LXGW WenKai, serif', 'font-size': 12, 'font-weight': 700 }, `加权总利用 ${(weightedRatio * 100).toFixed(1)}%`));

    svg.appendChild(svgEl('rect', { x: L, y: T, width: R - L, height: B - T, fill: 'none', stroke: '#000000', 'stroke-width': 1.35 }));
    panel.appendChild(svg);
    return panel;
  }

  // ==================== All Action Dialogs ====================
  function activeStudentById(id) {
    const clean = (id || '').trim().toLowerCase();
    return state.snapshot.users.find((u) => u.active && u.role === 'STUDENT' && u.id.toLowerCase() === clean) || null;
  }

  // ==================== Delegation Photo Helpers & Lightbox ====================
  const activePhotoUrls = [];
  function revokeTrackedPhotoUrls() {
    while (activePhotoUrls.length > 0) {
      try { URL.revokeObjectURL(activePhotoUrls.pop()); } catch {}
    }
  }
  modalDialog.addEventListener('close', revokeTrackedPhotoUrls);

  function openPhotoLightbox(imgUrl, title, meta) {
    if (!photoLightbox || !photoLightboxImg) return;
    photoLightboxTitle.textContent = title || '现场送达照片';
    photoLightboxImg.src = imgUrl;
    photoLightboxMeta.textContent = meta || '';
    if (photoLightbox.open) photoLightbox.close();
    photoLightbox.showModal();
  }

  function buildAuthedProofPhotoBox(d) {
    const shortSha = (d.proofSha256 || '').length > 16 ? d.proofSha256.slice(0, 16) + '…' : (d.proofSha256 || '');
    const sizeKb = d.proofSize ? `${(d.proofSize / 1024).toFixed(1)} KB` : '';
    const stage = el('div', { className: 'proof-photo-stage' },
      el('span', { style: { fontSize: '12.5px', fontWeight: '700' }, text: '正在安全加载现场照片…' })
    );
    const box = el('div', { className: 'proof-photo-box' },
      el('div', { className: 'proof-photo-head' },
        el('span', { text: `现场放置照片存证${sizeKb ? `（${sizeKb}）` : ''}` }),
        shortSha ? el('span', { className: 'proof-photo-sha', text: `SHA256: ${shortSha}` }) : null
      ),
      stage
    );

    fetch(`api/delegations/photo?id=${encodeURIComponent(d.id)}`, {
      headers: state.token ? { Authorization: 'Bearer ' + state.token } : {},
      cache: 'no-store',
    }).then((res) => {
      if (!res.ok) throw new Error(`HTTP ${res.status}`);
      return res.blob();
    }).then((blob) => {
      const url = URL.createObjectURL(blob);
      activePhotoUrls.push(url);
      const img = el('img', {
        className: 'proof-photo-img',
        src: url,
        alt: `运单 ${d.tracking} 现场送达照片`,
        title: '点击查看高清原图',
        onClick: () => openPhotoLightbox(
          url,
          `现场送达照片 · ${d.tracking}`,
          `放置位置：${d.actualLocation || d.targetLocation || '—'} ｜ 上传时间：${fullDate(d.deliveredAt)} ｜ SHA256：${d.proofSha256 || '—'}`
        ),
      });
      stage.innerHTML = '';
      stage.appendChild(img);
    }).catch(() => {
      stage.innerHTML = '';
      stage.appendChild(el('span', { style: { color: '#9B1C1C', fontSize: '12.5px', fontWeight: '700' }, text: '现场照片加载失败，请刷新重试' }));
    });
    return box;
  }

  function compressImageFileToJpeg(file) {
    return new Promise((resolve, reject) => {
      if (!file || !file.type || !file.type.startsWith('image/')) {
        reject(new Error('请选择有效的图片文件（JPG / PNG / WebP）'));
        return;
      }
      const reader = new FileReader();
      reader.onerror = () => reject(new Error('读取本地照片失败'));
      reader.onload = () => {
        const img = new Image();
        img.onerror = () => reject(new Error('照片解码失败，请重新拍照或更换图片'));
        img.onload = () => {
          const encode = (maxEdge, quality) => {
            const scale = Math.min(1, maxEdge / Math.max(img.width, img.height));
            const w = Math.max(1, Math.round(img.width * scale));
            const h = Math.max(1, Math.round(img.height * scale));
            const canvas = document.createElement('canvas');
            canvas.width = w;
            canvas.height = h;
            const ctx = canvas.getContext('2d');
            ctx.fillStyle = '#FFFFFF';
            ctx.fillRect(0, 0, w, h);
            ctx.drawImage(img, 0, 0, w, h);
            const dataUrl = canvas.toDataURL('image/jpeg', quality);
            const comma = dataUrl.indexOf(',');
            const b64 = comma >= 0 ? dataUrl.slice(comma + 1) : dataUrl;
            const bytes = Math.floor((b64.length * 3) / 4);
            return { dataUrl, bytes, width: w, height: h };
          };
          let res = encode(1280, 0.78);
          if (res.bytes > 480 * 1024) res = encode(960, 0.68);
          if (res.bytes > 480 * 1024) res = encode(760, 0.60);
          if (res.bytes > 510 * 1024) {
            reject(new Error('压缩后照片仍超过 512 KB，请换一张分辨率更低的照片'));
            return;
          }
          resolve(res);
        };
        img.src = String(reader.result || '');
      };
      reader.readAsDataURL(file);
    });
  }

  function buildDeliveryModeSelect(id, selected = 'DROP_OFF') {
    return el('select', { id, className: 'select-input' },
      el('option', { value: 'DROP_OFF', text: '放至指定地点（需拍照留证）', selected: selected !== 'FACE_TO_FACE' }),
      el('option', { value: 'FACE_TO_FACE', text: '当面交接（4 位交接码 / 确认）', selected: selected === 'FACE_TO_FACE' })
    );
  }

  function buildQuickLocationChips(inputEl) {
    const presets = ['宿舍门口鞋柜', '宿舍 1 楼快递架', '宿管值班台', '教学楼/实验室工位'];
    return el('div', { className: 'quick-chips-row' },
      presets.map((txt) => el('button', {
        type: 'button',
        className: 'quick-chip',
        text: `+${txt}`,
        onClick: () => {
          inputEl.value = `${txt}（请补充楼栋/房号）`;
          inputEl.focus();
          inputEl.select();
        },
      }))
    );
  }

  function appendDelegationDetailNodes(nodes, d) {
    nodes.push(el('div', { className: 'delegation-section-head' },
      el('span', { text: '代取安全交接链路' }),
      el('span', { className: 'delegate-tag' + (d.status === 'DISPUTED' ? ' is-red' : d.status === 'DELIVERED' || d.status === 'PENDING_ACCEPT' ? ' is-warn' : d.status === 'CONFIRMED' ? ' is-ok' : ''), text: d.statusLabel })
    ));
    nodes.push(detailRow('交付方式', d.deliveryModeLabel));
    if (d.targetLocation) nodes.push(detailRow('约定放置地点', d.targetLocation));
    if (d.ownerNote) nodes.push(detailRow('收件人备注', d.ownerNote));
    if (d.feeNote) nodes.push(detailRow('费用/时间约定', d.feeNote));
    if (d.ownerPhone) nodes.push(detailRow('收件人电话', d.ownerPhone));
    if (d.delegatePhone) nodes.push(detailRow('代取人电话', d.delegatePhone));
    if (d.delegateReply) nodes.push(detailRow('受托人留言', d.delegateReply));
    if (d.handoverCode && d.active) nodes.push(highlightRow('4 位当面交接核验码', d.handoverCode));
    if (d.actualLocation) nodes.push(highlightRow('实际放置位置', d.actualLocation, true));
    if (d.deliveryNote) nodes.push(detailRow('送达说明', d.deliveryNote));
    nodes.push(detailRow('发起 / 接单', `${fullDate(d.createdAt)}  /  ${fullDate(d.acceptedAt)}`));
    if (d.pickedAt || d.deliveredAt) {
      nodes.push(detailRow('代取出库 / 送达', `${fullDate(d.pickedAt)}  /  ${fullDate(d.deliveredAt)}`));
    }
    if (d.confirmedAt) {
      nodes.push(detailRow('收件人签收时间', fullDate(d.confirmedAt)));
      if (d.confirmNote) nodes.push(detailRow('签收留言', d.confirmNote));
    }
    if (d.hasPhoto) {
      nodes.push(buildAuthedProofPhotoBox(d));
    }
    if (d.disputeReason) {
      nodes.push(el('div', { className: 'dispute-banner', text: `交接异常申诉（${fullDate(d.disputedAt)}）：${d.disputeReason}` }));
    }
    if (d.resolvedAt) {
      nodes.push(detailRow('仲裁经办 / 时间', `${whoOf(d.resolvedBy)} · ${fullDate(d.resolvedAt)}`));
      nodes.push(detailRow('驿站仲裁结论', d.resolutionNote));
    }
  }

  function buildAuthedCasePhotoBox(pc) {
    const shortSha = pc.proofSha256 && pc.proofSha256.length > 16 ? pc.proofSha256.slice(0, 16) + '…' : (pc.proofSha256 || '');
    const sizeKb = pc.proofSize ? `${(pc.proofSize / 1024).toFixed(1)} KB` : '';
    const stage = el('div', { className: 'proof-photo-stage' },
      el('span', { style: { fontSize: '12.5px', color: '#334155' }, text: '正在安全拉取破损/异常现场照片存证…' })
    );
    const box = el('div', { className: 'proof-photo-box' },
      el('div', { className: 'proof-photo-head' },
        el('span', { style: { color: '#9B1C1C' }, text: `破损/异常现场照片存证${sizeKb ? `（${sizeKb}）` : ''}` }),
        shortSha ? el('span', { className: 'proof-photo-sha', text: `SHA256: ${shortSha}` }) : null
      ),
      stage
    );
    fetch(`api/cases/photo?id=${encodeURIComponent(pc.id)}`, {
      headers: state.token ? { Authorization: 'Bearer ' + state.token } : {},
      cache: 'no-store',
    }).then(async (res) => {
      if (!res.ok) throw new Error('暂无法加载异常现场照片');
      const blob = await res.blob();
      const url = URL.createObjectURL(blob);
      const img = el('img', {
        className: 'proof-photo-img',
        src: url,
        alt: `异常件 ${pc.tracking} 现场照片`,
        onClick: () => openPhotoLightbox(url, `破损/异常现场存证 · ${pc.tracking}`,
          `SHA256: ${pc.proofSha256 || '—'} · 大小 ${sizeKb || '—'}`),
      });
      stage.innerHTML = '';
      stage.appendChild(img);
    }).catch((err) => {
      stage.innerHTML = '';
      stage.appendChild(el('span', { style: { fontSize: '12.5px', color: '#9B1C1C' }, text: err.message || '照片暂不可查看' }));
    });
    return box;
  }

  function appendCaseDetailNodes(nodes, pc) {
    nodes.push(el('div', { className: 'delegation-section-head' },
      el('span', { style: { color: '#9B1C1C' }, text: `逆向/异常件处置工单 · ${pc.caseTypeLabel}` }),
      el('span', { className: 'delegate-tag' + (pc.caseType === 'DAMAGE_HOLD' && pc.open ? ' is-red' : ' is-warn'), text: pc.statusLabel })
    ));
    nodes.push(detailRow('发起人 / 时间', `${whoOf(pc.openedBy)} · ${fullDate(pc.openedAt)}`));
    if (pc.reason) nodes.push(el('div', { className: 'case-banner', text: `异常/退件说明：${pc.reason}` }));
    if (pc.hasPhoto) nodes.push(buildAuthedCasePhotoBox(pc));
    if (pc.handledAt) {
      nodes.push(detailRow('站方经办 / 时间', `${whoOf(pc.handledBy)} · ${fullDate(pc.handledAt)}`));
      if (pc.handleNote) nodes.push(detailRow('处置结论', pc.handleNote));
    }
  }

  function openParcelDetail(p) {
    const del = latestDelegationOf(p.id);
    const pc = latestCaseOf(p.id);
    const nodes = [
      detailRow('运单号', p.tracking),
      detailRow('收件人', whoOf(p.studentId)),
      detailRow('类型及货位', `${kindOf(p.kindId)}   /   ${p.slotId}`),
    ];
    if (isStudent() && p.waiting) {
      if (p.code) nodes.push(highlightRow('有效取件码', p.code));
      else nodes.push(detailRow('取件码状态', '受托人确认接单后自动解锁'));
    }
    nodes.push(
      detailRow('代取人', whoOf(p.delegateId)),
      detailRow('入库时间', fullDate(p.arrived)),
      detailRow('免费截止', fullDate(p.deadline)),
      detailRow('入库时标准', `免费 ${p.freeHours} 小时，超时 ${yuan(p.dailyCents)} / 天`)
    );
    if (!p.waiting) {
      const dispTxt = p.returned ? '已退回快递员' : p.cleared ? '站方滞留清架归档' : whoOf(p.pickerId);
      nodes.push(
        detailRow(p.returned || p.cleared ? '处置结果' : '实际取件人', dispTxt),
        detailRow(p.returned || p.cleared ? '办结时间' : '出库时间', fullDate(p.picked))
      );
      if (!p.returned && !p.cleared && (p.paidCents > 0 || p.waivedCents > 0)) {
        nodes.push(detailRow('收款渠道', p.payChannelLabel || p.payChannel || '现金'));
        if (p.waivedCents > 0) {
          nodes.push(detailRow('管理员减免', `${yuan(p.waivedCents)}${p.waiveReason ? `（${p.waiveReason}）` : ''}`));
        }
      }
    }
    nodes.push(highlightRow(p.waiting ? '预估费用' : '实收费用', yuan(p.feeCents)));
    if (pc) {
      appendCaseDetailNodes(nodes, pc);
    }
    if (del) {
      appendDelegationDetailNodes(nodes, del);
    }
    if (p.waiting) {
      nodes.push(el('div', { className: 'form-tip', text: '从免费截止时间起，每满或不足 24 小时计 1 天。金额以实际出库时核算为准。' }));
    }
    openModal({ title: '包裹详情', primaryText: '关闭', wide: Boolean(del || pc), bodyNodes: nodes });
  }

  function openPasswordDialog() {
    const oldIn = el('input', { id: 'pwdOld', type: 'password', className: 'text-input', autocomplete: 'current-password' });
    const newIn = el('input', { id: 'pwdNew', type: 'password', className: 'text-input', placeholder: '6 至 64 位', autocomplete: 'new-password' });
    const cfmIn = el('input', { id: 'pwdCfm', type: 'password', className: 'text-input', autocomplete: 'new-password' });

    openModal({
      title: '修改密码',
      primaryText: '保存密码',
      cancelText: '取消',
      bodyNodes: [
        detailRow('当前账号', state.snapshot.actor.id),
        formField({ label: '原密码', input: oldIn, required: true }),
        formField({ label: '新密码', input: newIn, required: true }),
        formField({ label: '确认新密码', input: cfmIn, required: true }),
      ],
      onSubmit({ setError, close }) {
        const oldPassword = oldIn.value;
        const newPassword = newIn.value;
        const confirmPassword = cfmIn.value;
        if (!oldPassword) { setError('请填写原密码', oldIn); return false; }
        if (newPassword === oldPassword) { setError('新密码不能与原密码相同', newIn); return false; }
        if (!newPassword.trim() || newPassword.length < 6 || newPassword.length > 64) {
          setError('密码须为 6 至 64 位，不能全为空格', newIn); return false;
        }
        if (newPassword !== confirmPassword) { setError('两次输入的新密码不一致，请重新确认', cfmIn); return false; }
        close();
        runMutation('正在提交…', () => api('api/password', { method: 'POST', body: { oldPassword, newPassword } }));
        return false;
      },
    });
  }

  function openReceiveDialog() {
    const activeKinds = state.snapshot.kinds.filter((k) => k.active);
    if (activeKinds.length === 0) {
      showMessage('操作提示', '请先启用至少一种快递类型');
      return;
    }
    const trackingIn = el('input', { id: 'rcvTracking', type: 'text', className: 'text-input', placeholder: '例如 SF123456789 或 XY20261218' });
    const dlId = 'rcvStudentList';
    const studentIn = el('input', { id: 'rcvStudent', type: 'text', list: dlId, className: 'text-input', placeholder: '输入学号或姓名（如 20250001 或 林一帆）' });
    const studentMatch = el('div', { className: 'form-tip', style: { marginTop: '-6px', marginBottom: '4px' } });
    const kindSel = el('select', { id: 'rcvKind', className: 'select-input' },
      activeKinds.map((k) => el('option', { value: k.id, text: `${k.name}   /   ${k.id}`, selected: k.id === 'NORMAL' }))
    );
    const keepChk = el('input', { type: 'checkbox', checked: false });
    const ratePreview = el('div', { className: 'rate-preview' });

    const refreshRate = () => {
      const k = activeKinds.find((x) => x.id === kindSel.value);
      if (!k) return;
      const total = state.snapshot.slots.filter((s) => s.active && s.kindId === k.id).length;
      const busy = state.snapshot.parcels.filter((p) => p.waiting && p.kindId === k.id).length;
      const free = Math.max(0, total - busy);
      ratePreview.textContent = `免费 ${k.freeHours} 小时 · 超期 ${yuan(k.dailyCents)}/天 · 空闲货位 ${free}/${total}`;
    };
    kindSel.addEventListener('change', refreshRate);
    refreshRate();

    studentIn.addEventListener('input', () => {
      const stu = resolveActiveStudent(studentIn.value);
      studentMatch.textContent = stu
        ? `已匹配收件人：${stu.name}（${stu.id}）${stu.email ? ' · 已绑邮箱' : ' · 未绑邮箱'}`
        : (studentIn.value.trim() ? '提示：请输入准确的活跃学生学号或唯一姓名' : '');
    });

    openModal({
      title: '入库上架',
      primaryText: '确认入库',
      cancelText: '取消',
      bodyNodes: [
        formField({ label: '运单号', input: trackingIn, required: true }),
        formField({ label: '收件学生（学号或姓名）', input: studentIn, required: true }),
        buildStudentDatalist(dlId),
        studentMatch,
        formField({ label: '快递类型', input: kindSel }),
        ratePreview,
        el('label', { className: 'checkbox-row' }, keepChk, el('span', { text: '入库成功后继续录入下一件（高峰连录）' })),
        el('div', { className: 'form-tip', text: '系统按最小负载策略自动选区并生成 6 位取件码，入库后自动发送站内通知。' }),
      ],
      onSubmit({ setError, close }) {
        const tracking = trackingIn.value.trim();
        const targetStu = resolveActiveStudent(studentIn.value);
        const kindId = kindSel.value;
        if (!tracking) { setError('请填写运单号', trackingIn); return false; }
        if (tracking.length > 40 || !/^[A-Za-z0-9_-]+$/.test(tracking)) {
          setError('运单号仅支持字母、数字、下划线和短横线（最多 40 位）', trackingIn); return false;
        }
        if (state.snapshot.parcels.some((p) => p.tracking.toLowerCase() === tracking.toLowerCase())) {
          setError('此运单号已登记，请核对包裹', trackingIn); return false;
        }
        if (!targetStu) {
          setError('请填写已启用的收件学生学号或唯一姓名', studentIn); return false;
        }
        const continueIntake = keepChk.checked;
        close();
        setBusy(true, '正在入库上架…');
        api('api/parcels/receive', { method: 'POST', body: { tracking, studentId: targetStu.id, kindId } })
          .then((data) => {
            if (data.snapshot) indexSnapshot(data.snapshot);
            setBusy(false);
            renderShell();
            if (continueIntake) {
              openReceiveDialog();
            } else if (data.message) {
              showMessage('操作成功', data.message);
            }
          })
          .catch((err) => {
            setBusy(false);
            showMessage('操作提示', err.message || '入库失败，请重试');
          });
        return false;
      },
    });
  }

  function openQuickCheckoutDialog() {
    const queryIn = el('input', {
      id: 'quickChkQuery',
      type: 'text',
      className: 'text-input',
      placeholder: '扫描电子取件二维码，或输入 6 位取件码 / 运单号 / 学号',
      autocomplete: 'off',
    });
    const camStatus = el('div', { className: 'otp-status is-info', hidden: true });
    const camBox = el('div', { className: 'scanner-video-box', hidden: true });
    let camStream = null;
    let camTimer = null;
    const stopCam = () => {
      if (camTimer) { clearInterval(camTimer); camTimer = null; }
      if (camStream) { camStream.getTracks().forEach((t) => t.stop()); camStream = null; }
      camBox.hidden = true;
      camBox.innerHTML = '';
    };
    const camBtn = el('button', {
      type: 'button',
      className: 'btn',
      text: '开启摄像头扫二维码',
      onClick: async () => {
        if (camStream) { stopCam(); camStatus.hidden = true; return; }
        if (!('BarcodeDetector' in window) || !navigator.mediaDevices?.getUserMedia) {
          camStatus.hidden = false;
          camStatus.className = 'otp-status is-info';
          camStatus.textContent = '当前浏览器不支持原生摄像头扫码，请使用 USB 扫码枪直扫或手动粘贴二维码核验串。';
          return;
        }
        try {
          const detector = new window.BarcodeDetector({ formats: ['qr_code'] });
          camStream = await navigator.mediaDevices.getUserMedia({ video: { facingMode: 'environment' } });
          const video = el('video', { autoplay: true, muted: true, playsinline: true });
          video.srcObject = camStream;
          camBox.innerHTML = '';
          camBox.appendChild(video);
          camBox.hidden = false;
          camStatus.hidden = false;
          camStatus.className = 'otp-status';
          camStatus.textContent = '摄像头已开启，请将学生电子取件二维码对准取景框…';
          camTimer = setInterval(async () => {
            if (!camStream || video.readyState < 2) return;
            try {
              const codes = await detector.detect(video);
              if (codes && codes.length > 0 && codes[0].rawValue) {
                queryIn.value = codes[0].rawValue.trim();
                stopCam();
                camStatus.textContent = '已识别电子取件二维码，正在聚合核验…';
                modalForm.requestSubmit();
              }
            } catch { /* ignore transient frame error */ }
          }, 300);
        } catch (err) {
          stopCam();
          camStatus.hidden = false;
          camStatus.className = 'otp-status is-warn';
          camStatus.textContent = '无法打开摄像头：' + (err.message || '请检查权限或改用扫码枪输入');
        }
      },
    });
    modalDialog.addEventListener('close', stopCam, { once: true });

    let busyLookup = false;
    openModal({
      title: '扫码 / 同人多件合单核销（Ctrl+K）',
      primaryText: '扫码核验并聚合清单',
      cancelText: '取消',
      primaryAccent: true,
      bodyNodes: [
        formField({ label: '电子取件二维码 / 取件码 / 运单号 / 学号', input: queryIn, required: true }),
        el('div', { className: 'photo-upload-bar' }, camBtn),
        camStatus,
        camBox,
        el('div', {
          className: 'form-tip',
          text: '支持 USB 扫码枪扫学生电子取件二维码（ZZUEXP|V1|...），或输 6 位取件码、运单号、学号一次聚合该取件人名下全部本人件与已接单代取件进行单事务打包出库。',
        }),
      ],
      onSubmit({ setError, close }) {
        if (busyLookup) return false;
        const query = queryIn.value.trim();
        if (!query) { setError('请扫描二维码或输入取件码、运单号、学号', queryIn); return false; }
        busyLookup = true;
        stopCam();
        setBusy(true, '正在核验扫码并聚合待领包裹…');
        api('api/parcels/bundle', { method: 'POST', body: { query } })
          .then((data) => {
            busyLookup = false;
            setBusy(false);
            close();
            if (data.bundle) openBatchCheckoutDialog(data.bundle);
            else showMessage('操作提示', '未匹配到待领包裹，请核对后重试。');
          })
          .catch((err) => {
            busyLookup = false;
            setBusy(false);
            setError(err.message || '未匹配到待领包裹', queryIn);
          });
        return false;
      },
    });
  }

  function openBatchCheckoutDialog(bundle) {
    if (!bundle.items || bundle.items.length === 0) {
      showMessage('操作提示', `${bundle.picker.name}（${bundle.picker.id}）当前名下没有待领包裹。`);
      return;
    }
    const listWrap = el('div', { className: 'batch-list' });
    const countSpan = el('span');
    const amtSpan = el('span', { className: 'batch-summary-amt' });
    const checkboxes = [];
    const chSel = buildCounterChannelSelect('batchPayChannel', 'CASH', true, bundle.picker.walletCents || 0);
    const waiveIn = el('input', { id: 'batchWaiveYuan', type: 'text', className: 'text-input', value: '', placeholder: '减免金额（元，如 1.00，留空为不减免）' });
    const waiveReasonIn = el('input', { id: 'batchWaiveReason', type: 'text', className: 'text-input', placeholder: '减免原因（填写减免金额时必填 4 字以上）' });

    const parseWaiveCents = () => {
      if (!isAdmin()) return 0;
      const s = waiveIn.value.trim();
      if (!s || !/^[0-9]{1,4}(\.[0-9]{1,2})?$/.test(s)) return 0;
      return Math.round(parseFloat(s) * 100);
    };

    const updateTotals = () => {
      let cnt = 0, total = 0;
      for (const entry of checkboxes) {
        if (entry.cb.checked) { cnt++; total += entry.item.feeCents; }
      }
      const w = Math.min(total, parseWaiveCents());
      const net = Math.max(0, total - w);
      countSpan.textContent = `已选 ${cnt} 件（可领 ${bundle.pickableCount} / 共 ${bundle.items.length} 件在库）`;
      amtSpan.textContent = w > 0 ? `${yuan(net)}（已减 ${yuan(w)}）` : yuan(net);
    };
    waiveIn.addEventListener('input', updateTotals);

    for (const item of bundle.items) {
      const cb = el('input', { type: 'checkbox', checked: item.pickable, disabled: !item.pickable });
      cb.addEventListener('change', updateTotals);
      checkboxes.push({ cb, item });
      const isTrigger = bundle.triggerParcelId && item.parcelId === bundle.triggerParcelId;
      const roleTag = item.delegated
        ? el('span', { className: 'delegate-tag', text: `代取 · 原收件:${item.ownerName}` })
        : el('span', { className: 'delegate-tag is-ok', text: '本人件' });
      const row = el('label', {
        className: 'batch-row' + (isTrigger ? ' is-trigger' : '') + (!item.pickable ? ' is-blocked' : ''),
      },
        cb,
        el('div', { className: 'batch-row-main' },
          el('div', { className: 'batch-row-top' },
            el('span', null, `${item.tracking} · 货位 ${item.slotId} · ${item.kindName} `, roleTag),
            el('span', { className: 'cell-num', text: yuan(item.feeCents) })
          ),
          el('div', { className: 'batch-row-sub', text: `免费截止 ${fullDate(item.deadline)}${item.overdue ? '（已超时）' : ''}` }),
          !item.pickable ? el('div', { className: 'batch-row-block', text: `暂不可合单：${item.blockReason}` }) : null
        )
      );
      listWrap.appendChild(row);
    }
    updateTotals();

    const summaryBar = el('div', { className: 'batch-summary-bar' },
      countSpan,
      el('span', null, '净应收：', amtSpan)
    );

    const bodyNodes = [
      detailRow('核验来源', bundle.matchSource),
      detailRow('实际领件学生', `${bundle.picker.name}（${bundle.picker.id}） · 余额 ${yuan(bundle.picker.walletCents || 0)}`),
      detailRow('核算基准时刻', fullDate(bundle.asOf)),
      listWrap,
    ];
    if (bundle.totalPickableCents > 0) {
      bodyNodes.push(formField({ label: '超期费收款渠道', input: chSel }));
      if (isAdmin()) {
        bodyNodes.push(el('div', { className: 'waive-box' },
          el('div', { style: { fontSize: '12.5px', fontWeight: '700' }, text: '管理员专属 · 超期保管费减免（选填）' }),
          el('div', { className: 'form-grid-2' },
            formField({ label: '减免金额（元）', input: waiveIn }),
            formField({ label: '减免原因（4–160 字）', input: waiveReasonIn })
          )
        ));
      }
    }
    bodyNodes.push(
      summaryBar,
      el('div', {
        className: 'form-tip',
        text: '确认后在单笔排他写锁事务内原子核销全部已勾选包裹；支持校园余额实时扣款与多渠道收款，任一包裹冲突或余额不足整批自动回滚。',
      })
    );

    openModal({
      title: '同人多件原子打包核销',
      primaryText: '确认合单出库',
      cancelText: '取消',
      wide: true,
      primaryAccent: true,
      bodyNodes,
      onSubmit({ setError, close }) {
        const parcelIds = [];
        let rawTotalCents = 0;
        for (const entry of checkboxes) {
          if (entry.cb.checked) {
            parcelIds.push(entry.item.parcelId);
            rawTotalCents += entry.item.feeCents;
          }
        }
        if (parcelIds.length === 0) { setError('请至少勾选 1 件可领包裹'); return false; }
        let waiveCents = 0;
        const waiveReason = waiveReasonIn.value.trim();
        if (isAdmin() && waiveIn.value.trim()) {
          if (!/^[0-9]{1,4}(\.[0-9]{1,2})?$/.test(waiveIn.value.trim())) {
            setError('减免金额格式不正确（最多两位小数）', waiveIn); return false;
          }
          waiveCents = Math.round(parseFloat(waiveIn.value.trim()) * 100);
          if (waiveCents > rawTotalCents) { setError('减免金额不能超过已勾选包裹的应收总额', waiveIn); return false; }
          if (waiveCents > 0 && (waiveReason.length < 4 || waiveReason.length > 160)) {
            setError('执行超期费减免须填写 4 至 160 字原因', waiveReasonIn); return false;
          }
        }
        const expectedTotalCents = rawTotalCents - waiveCents;
        const payChannel = chSel.value;
        close();
        runMutation(`正在原子合单核销 ${parcelIds.length} 件包裹…`, () => api('api/parcels/checkout-batch', {
          method: 'POST',
          body: { pickerId: bundle.picker.id, parcelIds, expectedTotalCents, payChannel, waiveCents, waiveReason },
        }));
        return false;
      },
    });
  }

  function openCheckoutDialog(p, prefillCode = '') {
    if (!p.waiting) {
      showMessage('操作提示', '该包裹已出库。');
      return;
    }
    const del = activeDelegationOf(p.id);
    const delegateReady = Boolean(p.delegateId && (!del || del.status === 'ACCEPTED'));
    const delStateText = !p.delegateId
      ? '无委托'
      : (del && del.status === 'PENDING_ACCEPT'
        ? `${whoOf(p.delegateId)}（待接单，暂不可代取）`
        : `${whoOf(p.delegateId)}（已接单·可代取）`);

    const pickerIn = el('input', { id: 'chkPicker', type: 'text', className: 'text-input', placeholder: '核验学生证上的学号' });
    const codeIn = el('input', { id: 'chkCode', type: 'text', className: 'text-input', value: prefillCode || '', placeholder: '输入 6 位数字取件码', inputmode: 'numeric', maxlength: '6' });
    const amount = p.feeCents;
    const ownerBal = walletCentsOf(p.studentId);
    const chSel = buildCounterChannelSelect('chkPayChannel', 'CASH', true, ownerBal);
    const waiveIn = el('input', { id: 'chkWaiveYuan', type: 'text', className: 'text-input', placeholder: '减免金额（元，如 1.00，选填）' });
    const waiveReasonIn = el('input', { id: 'chkWaiveReason', type: 'text', className: 'text-input', placeholder: '减免原因（填写减免金额时必填 4 字以上）' });
    const amtRow = highlightRow('本次应收金额', yuan(amount));
    const amtValEl = amtRow.querySelector('.highlight-row-val');

    const updateNetHint = () => {
      if (!isAdmin() || amount <= 0 || !amtValEl) return;
      const s = waiveIn.value.trim();
      const wc = (/^[0-9]{1,4}(\.[0-9]{1,2})?$/.test(s)) ? Math.min(amount, Math.round(parseFloat(s) * 100)) : 0;
      amtValEl.textContent = wc > 0 ? `${yuan(amount - wc)}（已减 ${yuan(wc)}）` : yuan(amount);
    };
    waiveIn.addEventListener('input', updateNetHint);

    const quickFillRow = el('div', { className: 'quick-fill-row' },
      el('button', {
        type: 'button',
        className: 'preset-link',
        text: `填入本人(${p.studentId})`,
        onClick: () => { pickerIn.value = p.studentId; codeIn.focus(); },
      }),
      delegateReady ? el('button', {
        type: 'button',
        className: 'preset-link',
        text: `填入代取人(${p.delegateId})`,
        onClick: () => { pickerIn.value = p.delegateId; codeIn.focus(); },
      }) : (p.delegateId ? el('span', { style: { color: '#9B1C1C', fontWeight: '700' }, text: '代取人尚未确认接单，暂仅支持本人自取' }) : null)
    );

    // Two-column checkout verification dialog
    const leftVoucher = el('div', { className: 'modal3-left' },
      el('div', { className: 'modal3-col-tag', text: '包裹核对信息' }),
      detailRow('运单号', p.tracking),
      detailRow('货位 / 类型', `${p.slotId} · ${kindOf(p.kindId)}`),
      detailRow('收件人', `${whoOf(p.studentId)}（余额 ${yuan(ownerBal)}）`),
      detailRow('代取授权', delStateText),
      detailRow('免费截止', fullDate(p.deadline)),
      detailRow('收费标准', `免费 ${p.freeHours} 小时 · 超期 ${yuan(p.dailyCents)}/天`),
      amtRow
    );

    const rightInput = el('div', { className: 'modal3-right' },
      el('div', { className: 'modal3-col-tag', text: '取件人信息核验' }),
      formField({ label: '实际取件人学号', input: pickerIn, required: true }),
      quickFillRow,
      formField({ label: '6 位有效取件码', input: codeIn, required: true }),
      amount > 0 ? formField({ label: '收款渠道（校园余额按取件人扣款）', input: chSel }) : null,
      el('div', {
        className: 'form-tip',
        text: '请当面核对取件人学生证学号及应收费用。若为代取出库，系统将自动进入“待拍照交付”环节并生成 4 位当面交接码发给收件人。',
      })
    );

    const bodyNodes = [el('div', { className: 'modal3-split' }, leftVoucher, rightInput)];
    if (amount > 0 && isAdmin()) {
      bodyNodes.push(el('div', { className: 'waive-box' },
        el('div', { style: { fontSize: '12.5px', fontWeight: '700' }, text: '管理员专属 · 超期保管费减免（选填）' }),
        el('div', { className: 'form-grid-2' },
          formField({ label: '减免金额（元）', input: waiveIn }),
          formField({ label: '减免原因（4–160 字）', input: waiveReasonIn })
        )
      ));
    }

    openModal({
      title: '核验出库',
      primaryText: amount > 0 ? '确认收款并出库' : '确认出库',
      cancelText: '取消',
      wide: true,
      primaryAccent: true,
      bodyNodes,
      onSubmit({ setError, close }) {
        const pickerId = pickerIn.value.trim();
        const code = codeIn.value.trim();
        const isSelf = pickerId.toLowerCase() === p.studentId.toLowerCase();
        const isDel = Boolean(p.delegateId && pickerId.toLowerCase() === p.delegateId.toLowerCase());
        if (!isSelf && !isDel) {
          setError('请核对学生证，取件人须为收件人或有效代取人', pickerIn); return false;
        }
        if (isDel && !delegateReady) {
          setError('代取人尚未在「代取任务」确认接单，暂不可代取', pickerIn); return false;
        }
        if (!/^[0-9]{6}$/.test(code)) {
          setError('请填写 6 位数字取件码', codeIn); return false;
        }
        let waiveCents = 0;
        const waiveReason = waiveReasonIn.value.trim();
        if (amount > 0 && isAdmin() && waiveIn.value.trim()) {
          if (!/^[0-9]{1,4}(\.[0-9]{1,2})?$/.test(waiveIn.value.trim())) {
            setError('减免金额格式不正确（最多两位小数）', waiveIn); return false;
          }
          waiveCents = Math.round(parseFloat(waiveIn.value.trim()) * 100);
          if (waiveCents > amount) { setError(`减免金额不能超过本次应收 ${yuan(amount)}`, waiveIn); return false; }
          if (waiveCents > 0 && (waiveReason.length < 4 || waiveReason.length > 160)) {
            setError('执行超期费减免须填写 4 至 160 字原因', waiveReasonIn); return false;
          }
        }
        const expectedCents = amount - waiveCents;
        const payChannel = chSel.value;
        close();
        runMutation('正在提交…', () => api('api/parcels/checkout', {
          method: 'POST',
          body: { tracking: p.tracking, code, pickerId, expectedCents, payChannel, waiveCents, waiveReason },
        }));
        return false;
      },
    });
  }

  function openPickupVoucherDialog(p) {
    if (!p.waiting) { showMessage('操作提示', '该包裹已出库。'); return; }
    if (!p.code) {
      showMessage('操作提示', '该代取委托尚未确认接单，请先点击「接受委托」解锁 6 位取件码与电子二维码。');
      return;
    }
    const del = activeDelegationOf(p.id);
    const actorId = state.snapshot.actor.id;
    const qrPayloadFallback = `ZZUEXP|V1|${p.tracking}|${p.code}`;
    let liveQrPayload = qrPayloadFallback;
    const copyText = `【郑州大学校园快递驿站取件凭证】运单 ${p.tracking}｜货位 ${p.slotId}｜取件码 ${p.code}`
      + `${del && del.targetLocation ? `｜约定地点 ${del.targetLocation}` : ''}｜免费截止 ${fullDate(p.deadline)}`;
    const copyFeedback = el('div', { className: 'otp-status' });
    const qrSvgWrap = el('div', { className: 'qr-svg-wrap' },
      el('span', { style: { fontSize: '12px', color: '#334155', textAlign: 'center' }, text: '生成二维码…' })
    );
    const payloadCodeEl = el('div', { className: 'qr-payload-code', text: qrPayloadFallback });
    const qrCard = el('div', { className: 'qr-voucher-card' },
      qrSvgWrap,
      el('div', { className: 'qr-voucher-meta' },
        el('div', { className: 'qr-voucher-title', text: '电子取件二维码（标准 QR · 离线生成）' }),
        el('div', { className: 'qr-voucher-desc', text: '到站向值班站员出示此二维码，扫码枪或摄像头一扫即可自动验码并一键合并同人全部待取包裹。' }),
        payloadCodeEl
      )
    );
    api(`api/parcels/qr?id=${encodeURIComponent(p.id)}`).then((res) => {
      if (res && res.svg) {
        qrSvgWrap.innerHTML = res.svg;
        if (res.payload) { liveQrPayload = res.payload; payloadCodeEl.textContent = res.payload; }
      }
    }).catch((err) => {
      qrSvgWrap.innerHTML = '';
      qrSvgWrap.appendChild(el('span', { style: { fontSize: '11.5px', color: '#9B1C1C', textAlign: 'center' }, text: err.message || '二维码暂不可用' }));
    });

    const copyBtn = el('button', {
      type: 'button',
      className: 'btn',
      text: '复制取件凭证发给同学',
      onClick: async () => {
        try {
          await navigator.clipboard.writeText(copyText);
          copyFeedback.className = 'otp-status';
          copyFeedback.textContent = '已复制到剪贴板，可直接粘贴发给代取同学。';
        } catch {
          copyFeedback.className = 'otp-status is-info';
          copyFeedback.textContent = copyText;
        }
      },
    });
    const copyQrBtn = el('button', {
      type: 'button',
      className: 'btn',
      text: '复制二维码核验串',
      onClick: async () => {
        try {
          await navigator.clipboard.writeText(liveQrPayload);
          copyFeedback.className = 'otp-status';
          copyFeedback.textContent = `已复制二维码核验串（${liveQrPayload}），可在柜台「扫码/合单核销」直接核验。`;
        } catch {
          copyFeedback.className = 'otp-status is-info';
          copyFeedback.textContent = liveQrPayload;
        }
      },
    });
    const nodes = [
      detailRow('运单号', p.tracking),
      detailRow('收件人', whoOf(p.studentId)),
      p.delegateId ? detailRow('当前代取人', whoOf(p.delegateId)) : null,
      del ? detailRow('代取状态', del.statusLabel) : null,
      del && del.targetLocation ? detailRow('约定放置地点', del.targetLocation) : null,
      del && del.ownerNote ? detailRow('收件人备注', del.ownerNote) : null,
      del && del.ownerPhone && actorId !== del.ownerId ? detailRow('收件人电话', del.ownerPhone) : null,
      del && del.delegatePhone && actorId === del.ownerId ? detailRow('代取人电话', del.delegatePhone) : null,
      highlightRow(`货位 ${p.slotId} · 取件码`, p.code),
      qrCard,
      detailRow('免费截止', fullDate(p.deadline)),
      detailRow('当前预估费用', `${yuan(p.feeCents)}（${p.statusLabel}）`),
      el('div', { className: 'photo-upload-bar', style: { marginTop: '10px' } }, copyBtn, copyQrBtn),
      copyFeedback,
      el('div', { className: 'form-tip', text: '前往驿站取件时请出示上方二维码或 6 位取件码与本人学生证。' }),
    ];
    openModal({
      title: '电子取件凭证（含离线二维码）',
      primaryText: '关闭',
      wide: true,
      bodyNodes: nodes,
      onSubmit({ close }) { close(); return false; },
    });
  }

  function openRequestReturnDialog(p) {
    if (!p.waiting) { showMessage('操作提示', '该包裹已出库或已退回。'); return; }
    const oc = openCaseOf(p.id);
    const reasonIn = el('textarea', {
      id: 'retReason',
      rows: 3,
      className: 'text-input',
      style: { height: 'auto' },
      placeholder: '请至少填写 4 个字的拒收原因（如：买错商品已联系商家原路退回）',
    });
    const chips = el('div', { className: 'quick-chips-row' },
      ['买错商品无需签收，申请原路拒收', '外包装明显破损，申请拒收退回', '已与卖家协商重发，请退回快递员'].map((txt) => el('button', {
        type: 'button',
        className: 'quick-chip',
        text: txt.slice(0, 8),
        onClick: () => { reasonIn.value = txt; reasonIn.focus(); },
      }))
    );
    openModal({
      title: '申请拒收退件',
      primaryText: '提交拒收申请',
      cancelText: '取消',
      primaryAccent: true,
      bodyNodes: [
        detailRow('运单号 / 货位', `${p.tracking} · ${p.slotId}`),
        oc && oc.caseType === 'DAMAGE_HOLD' ? el('div', { className: 'case-banner', text: `当前异常说明：${oc.reason}` }) : null,
        formField({ label: '拒收原因说明', input: reasonIn, required: true }),
        chips,
        el('div', { className: 'form-tip', text: '提交后待站员核验并交接快递员退回即可自动释放货位并免除保管费；站方处理前您可随时撤回。' }),
      ],
      onSubmit({ setError, close }) {
        const reason = reasonIn.value.trim();
        if (reason.length < 4 || reason.length > 180) { setError('请填写 4 至 180 字的具体拒收原因', reasonIn); return false; }
        close();
        runMutation('正在提交拒收退件申请…', () => api('api/cases/return-request', {
          method: 'POST',
          body: { parcelId: p.id, reason },
        }));
        return false;
      },
    });
  }

  function openCancelReturnDialog(p) {
    openModal({
      title: '撤回拒收退件申请',
      primaryText: '确认撤回',
      cancelText: '取消',
      bodyNodes: [
        detailRow('运单号 / 货位', `${p.tracking} · ${p.slotId}`),
        el('div', { className: 'form-tip', text: '撤回后包裹将恢复正常待取状态，您可继续凭原取件码或二维码领取。' }),
      ],
      onSubmit({ close }) {
        close();
        runMutation('正在撤回拒收申请…', () => api('api/cases/return-cancel', {
          method: 'POST',
          body: { parcelId: p.id },
        }));
        return false;
      },
    });
  }

  function openConfirmReturnDialog(p) {
    const oc = openCaseOf(p.id);
    if (!oc || oc.caseType !== 'RETURN_REQUEST') {
      showMessage('操作提示', '该包裹当前没有待核验的拒收退件申请。');
      return;
    }
    const noteIn = el('input', {
      id: 'cfmRetNote',
      type: 'text',
      className: 'text-input',
      value: '已核验面单并交接快递员原路退回',
      placeholder: '请填写退回交接说明（4–180 字）',
    });
    openModal({
      title: '核验学生拒收并退回快递员',
      primaryText: '确认退回并释位',
      cancelText: '取消',
      wide: Boolean(oc.hasPhoto),
      primaryAccent: true,
      bodyNodes: [
        detailRow('运单号 / 收件人', `${p.tracking} · ${whoOf(p.studentId)}`),
        detailRow('所在货位 / 类型', `${p.slotId} · ${kindOf(p.kindId)}`),
        el('div', { className: 'case-banner', text: `学生拒收原因（${fullDate(oc.openedAt)}）：${oc.reason}` }),
        oc.hasPhoto ? buildAuthedCasePhotoBox(oc) : null,
        formField({ label: '退回交接备注', input: noteIn, required: true }),
        el('div', { className: 'form-tip', text: '确认后立即释放货位与取件码、免除超期费用、自动终止关联代取委托并通知收件学生。' }),
      ],
      onSubmit({ setError, close }) {
        const handleNote = noteIn.value.trim();
        if (handleNote.length < 4 || handleNote.length > 180) { setError('请填写 4 至 180 字的退回交接备注', noteIn); return false; }
        close();
        runMutation('正在核验退回并释放货位…', () => api('api/cases/return-confirm', {
          method: 'POST',
          body: { parcelId: p.id, handleNote },
        }));
        return false;
      },
    });
  }

  function openReportExceptionDialog(p) {
    if (!p.waiting) { showMessage('操作提示', '只能对在库包裹登记破损/异常挂起。'); return; }
    const reasonIn = el('textarea', {
      id: 'excReason',
      rows: 3,
      className: 'text-input',
      style: { height: 'auto' },
      placeholder: '请描述破损/漏液/面单模糊等具体异常（4–180 字）',
    });
    const chips = el('div', { className: 'quick-chips-row' },
      ['外箱角部挤压变形破损，已现场拍照暂挂', '生鲜件包装渗水漏液，请学生核验或拒收', '快递面单严重破损字迹模糊，待收件人核对'].map((txt) => el('button', {
        type: 'button',
        className: 'quick-chip',
        text: txt.slice(0, 8),
        onClick: () => { reasonIn.value = txt; reasonIn.focus(); },
      }))
    );
    let selectedPhotoDataUrl = '';
    const fileIn = el('input', { type: 'file', accept: 'image/*', capture: 'environment', className: 'photo-file-input' });
    const albumIn = el('input', { type: 'file', accept: 'image/*', className: 'photo-file-input' });
    const photoStatus = el('div', { className: 'photo-status-line is-warn', text: '尚未上传照片（登记破损/异常件必须拍照存证）' });
    const previewStage = el('div', { className: 'proof-photo-stage' },
      el('span', { style: { fontSize: '12.5px', color: '#4B5563' }, text: '拍摄或选择包裹破损/异常现场照片后在此预览' })
    );
    const pickHandler = async (inp) => {
      const file = inp.files && inp.files[0];
      inp.value = '';
      if (!file) return;
      photoStatus.className = 'photo-status-line';
      photoStatus.textContent = '正在压缩异常现场照片…';
      try {
        const res = await compressImageFileToJpeg(file);
        selectedPhotoDataUrl = res.dataUrl;
        photoStatus.textContent = `照片已就绪（${res.width}×${res.height}，${(res.bytes / 1024).toFixed(1)} KB）`;
        previewStage.innerHTML = '';
        previewStage.appendChild(el('img', { className: 'proof-photo-img', src: res.dataUrl, alt: '破损现场照片预览' }));
      } catch (err) {
        selectedPhotoDataUrl = '';
        photoStatus.className = 'photo-status-line is-warn';
        photoStatus.textContent = err.message || '图片处理失败';
      }
    };
    fileIn.addEventListener('change', () => pickHandler(fileIn));
    albumIn.addEventListener('change', () => pickHandler(albumIn));

    openModal({
      title: '登记破损/异常件拍照挂起',
      primaryText: '拍照挂起并通知学生',
      cancelText: '取消',
      wide: true,
      primaryAccent: true,
      bodyNodes: [
        detailRow('运单号 / 收件人', `${p.tracking} · ${whoOf(p.studentId)}`),
        detailRow('所在货位 / 类型', `${p.slotId} · ${kindOf(p.kindId)}`),
        formField({ label: '异常情况说明', input: reasonIn, required: true }),
        chips,
        el('div', { className: 'proof-photo-box' },
          el('div', { className: 'proof-photo-head' }, el('span', { text: '破损/异常现场照片（自动压缩 ≤ 512 KB · 魔数校验 + SHA-256）' })),
          el('div', { className: 'photo-upload-bar' },
            el('button', { type: 'button', className: 'btn btn-primary', text: '现场拍照', onClick: () => fileIn.click() }),
            el('button', { type: 'button', className: 'btn', text: '从本地选图', onClick: () => albumIn.click() }),
            fileIn,
            albumIn
          ),
          photoStatus,
          previewStage
        ),
        el('div', { className: 'form-tip', text: '挂起后该件在现场验货解挂或办理退件前将被禁止直接核销出库，系统同步推送通知给收件学生。' }),
      ],
      onSubmit({ setError, close }) {
        const reason = reasonIn.value.trim();
        if (reason.length < 4 || reason.length > 180) { setError('请填写 4 至 180 字的具体异常说明', reasonIn); return false; }
        if (!selectedPhotoDataUrl) { setError('登记破损/异常件必须上传一张现场照片存证'); return false; }
        close();
        runMutation('正在上传异常照片并挂起包裹…', () => api('api/cases/exception', {
          method: 'POST',
          body: { parcelId: p.id, reason, photoBase64: selectedPhotoDataUrl },
        }));
        return false;
      },
    });
  }

  function openResolveExceptionDialog(p) {
    const oc = openCaseOf(p.id);
    if (!oc || oc.caseType !== 'DAMAGE_HOLD') {
      showMessage('操作提示', '该包裹当前不处于破损/异常挂起状态。');
      return;
    }
    const modeSel = el('select', { id: 'resExcMode', className: 'select-input' },
      el('option', { value: 'RELEASE', text: '验货无误 · 解除挂起（恢复正常待取）' }),
      el('option', { value: 'RETURN', text: '确认破损 · 退回快递员（释放货位并免除费用）' })
    );
    const noteIn = el('input', {
      id: 'resExcNote',
      type: 'text',
      className: 'text-input',
      placeholder: '录入现场验货结果或退回交接单号（4–180 字）',
    });
    openModal({
      title: '处置破损/异常挂起件',
      primaryText: '确认处置结论',
      cancelText: '取消',
      wide: true,
      primaryAccent: true,
      bodyNodes: [
        detailRow('运单号 / 收件人', `${p.tracking} · ${whoOf(p.studentId)}`),
        detailRow('所在货位 / 类型', `${p.slotId} · ${kindOf(p.kindId)}`),
        el('div', { className: 'case-banner', text: `异常登记（${fullDate(oc.openedAt)} · ${whoOf(oc.openedBy)}）：${oc.reason}` }),
        oc.hasPhoto ? buildAuthedCasePhotoBox(oc) : null,
        formField({ label: '处置方式', input: modeSel }),
        formField({ label: '处置结论说明', input: noteIn, required: true }),
      ],
      onSubmit({ setError, close }) {
        const handleNote = noteIn.value.trim();
        if (handleNote.length < 4 || handleNote.length > 180) { setError('请填写 4 至 180 字的处置结论', noteIn); return false; }
        const returnToCourier = modeSel.value === 'RETURN';
        close();
        runMutation('正在提交异常处置结论…', () => api('api/cases/exception-resolve', {
          method: 'POST',
          body: { parcelId: p.id, returnToCourier, handleNote },
        }));
        return false;
      },
    });
  }

  function openClearStaleDialog(p) {
    const nowMs = parseTsMs(state.snapshot.now) || Date.now();
    const overHours = p.overdue ? Math.floor((nowMs - parseTsMs(p.deadline)) / 3600000) : 0;
    const noteIn = el('input', {
      id: 'clrStaleNote',
      type: 'text',
      className: 'text-input',
      value: '长期滞留超期无人认领，管理员统一清架退回分拨中心',
      placeholder: '请填写清架归档说明（4–180 字）',
    });
    openModal({
      title: '长期滞留件清架归档（仅管理员）',
      primaryText: '确认清架释位',
      cancelText: '取消',
      primaryAccent: true,
      bodyNodes: [
        detailRow('运单号 / 收件人', `${p.tracking} · ${whoOf(p.studentId)}`),
        detailRow('所在货位 / 超期时长', `${p.slotId} · 已超期 ${overHours} 小时`),
        formField({ label: '清架归档说明', input: noteIn, required: true }),
        el('div', { className: 'form-tip', text: '仅允许管理员对超期满 72 小时的僵尸包裹执行清架归档，清架后立刻释放货位并免除超期费、写入审计日志。' }),
      ],
      onSubmit({ setError, close }) {
        const handleNote = noteIn.value.trim();
        if (handleNote.length < 4 || handleNote.length > 180) { setError('请填写 4 至 180 字的清架归档说明', noteIn); return false; }
        close();
        runMutation('正在清架归档并释放货位…', () => api('api/cases/stale-clear', {
          method: 'POST',
          body: { parcelId: p.id, handleNote },
        }));
        return false;
      },
    });
  }

  function openRelocateDialog(p) {
    if (!p.waiting) { showMessage('操作提示', '该包裹已出库。'); return; }
    const freeSlots = state.snapshot.slots.filter((s) => s.active && s.kindId === p.kindId && s.id !== p.slotId && !state.occupied.has(s.id));
    if (freeSlots.length === 0) {
      showMessage('操作提示', `当前没有同类型（${kindOf(p.kindId)}）的其它空闲货位可供移库。`);
      return;
    }
    const slotSel = el('select', { id: 'relocSlot', className: 'select-input' },
      freeSlots.map((s) => el('option', { value: s.id, text: `${s.id}（${s.zone} · 空闲）` }))
    );
    const reasonIn = el('input', { id: 'relocReason', type: 'text', className: 'text-input', value: '货架整理调位', placeholder: '移库原因（选填，最多 80 字）' });
    openModal({
      title: '移库换位',
      primaryText: '确认换位',
      cancelText: '取消',
      bodyNodes: [
        detailRow('运单号 / 收件人', `${p.tracking} · ${whoOf(p.studentId)}`),
        detailRow('当前货位 / 类型', `${p.slotId} · ${kindOf(p.kindId)}`),
        formField({ label: '目标空闲货位', input: slotSel, required: true }),
        formField({ label: '移库原因', input: reasonIn }),
        el('div', { className: 'form-tip', text: '原子更换货位并自动向收件人与代取人发送站内换位通知，原 6 位取件码不变。' }),
      ],
      onSubmit({ setError, close }) {
        const reason = reasonIn.value.trim();
        if (reason.length > 80) { setError('移库原因不能超过 80 个字符', reasonIn); return false; }
        close();
        runMutation('正在移库换位…', () => api('api/parcels/relocate', {
          method: 'POST',
          body: { parcelId: p.id, targetSlotId: slotSel.value, reason },
        }));
        return false;
      },
    });
  }

  function openAcceptDelegationDialog(p) {
    if (!p.waiting) { showMessage('操作提示', '该包裹已出库。'); return; }
    const del = activeDelegationOf(p.id);
    if (!del || del.status !== 'PENDING_ACCEPT') {
      showMessage('操作提示', '当前包裹不处于待接单状态，请刷新查看。');
      return;
    }
    const replyIn = el('input', { id: 'accReply', type: 'text', className: 'text-input', placeholder: '选填接单留言（如：下午 17:30 下课顺路帮你带回）' });
    openModal({
      title: '接受代取委托',
      primaryText: '确认接单',
      cancelText: '取消',
      primaryAccent: true,
      bodyNodes: [
        detailRow('运单号', p.tracking),
        detailRow('委托同学', whoOf(p.studentId)),
        del.ownerPhone ? detailRow('收件人电话', del.ownerPhone) : null,
        detailRow('类型及货位', `${kindOf(p.kindId)} · ${p.slotId}`),
        detailRow('免费截止', fullDate(p.deadline)),
        detailRow('期望交付方式', del.deliveryModeLabel),
        highlightRow('约定放置地点', del.targetLocation || '—', true),
        del.ownerNote ? detailRow('收件人备注', del.ownerNote) : null,
        del.feeNote ? detailRow('费用/时间约定', del.feeNote) : null,
        formField({ label: '接单回复（选填）', input: replyIn }),
        el('div', { className: 'form-tip', text: '确认接单后系统将为您解锁 6 位有效取件码；从驿站取件后，请按约定地点交付并拍照上传送达凭证。' }),
      ],
      onSubmit({ setError, close }) {
        const replyNote = replyIn.value.trim();
        if (replyNote.length > 160) { setError('接单留言不能超过 160 个字符', replyIn); return false; }
        close();
        runMutation('正在确认接单…', () => api('api/parcels/accept-delegation', {
          method: 'POST',
          body: { parcelId: p.id, replyNote },
        }));
        return false;
      },
    });
  }

  function openDeclineDelegationDialog(p) {
    if (!p.waiting) { showMessage('操作提示', '该包裹已出库。'); return; }
    const reasonIn = el('input', { id: 'decReason', type: 'text', className: 'text-input', placeholder: '选填退回原因（如：今日不在校 / 课满来不及）' });
    openModal({
      title: '退回代取委托',
      primaryText: '确认退回',
      cancelText: '取消',
      bodyNodes: [
        detailRow('运单号', p.tracking),
        detailRow('委托同学', whoOf(p.studentId)),
        detailRow('所在货位', p.slotId),
        formField({ label: '退回原因（选填）', input: reasonIn }),
        el('div', { className: 'form-tip', text: '退回后您将不再拥有代取权限，系统立即轮换新的 6 位取件码并通知原收件人自行领取或改派。' }),
      ],
      onSubmit({ setError, close }) {
        const reason = reasonIn.value.trim();
        if (reason.length > 160) { setError('退回原因不能超过 160 个字符', reasonIn); return false; }
        close();
        runMutation('正在退回委托…', () => api('api/parcels/decline-delegation', {
          method: 'POST',
          body: { parcelId: p.id, reason },
        }));
        return false;
      },
    });
  }

  function openEditInstructionDialog(p) {
    const del = activeDelegationOf(p.id);
    if (!del || !['PENDING_ACCEPT', 'ACCEPTED', 'PICKED'].includes(del.status)) {
      showMessage('操作提示', '当前代取状态不支持修改交付地点。');
      return;
    }
    const modeSel = buildDeliveryModeSelect('editDelMode', del.deliveryMode);
    const locIn = el('input', { id: 'editDelLoc', type: 'text', className: 'text-input', value: del.targetLocation || '', placeholder: '如：菊园 3 号楼 412 门口鞋柜上' });
    const noteIn = el('input', { id: 'editDelNote', type: 'text', className: 'text-input', value: del.ownerNote || '', placeholder: '如：生鲜放阴凉处 / 易碎品轻放（选填）' });
    const feeIn = el('input', { id: 'editDelFee', type: 'text', className: 'text-input', value: del.feeNote || '', placeholder: '如：今日 20:00 前 / 超期费事后结清（选填）' });
    const shareChk = el('input', { type: 'checkbox', checked: Boolean(del.sharePhone) });

    openModal({
      title: '修改代取交付约定',
      primaryText: '保存并通知代取人',
      cancelText: '取消',
      bodyNodes: [
        detailRow('运单号 / 代取人', `${p.tracking} · ${whoOf(del.delegateId)}`),
        detailRow('当前阶段', del.statusLabel),
        formField({ label: '期望交付方式', input: modeSel }),
        formField({ label: '约定放置/送达地点', input: locIn, required: true }),
        buildQuickLocationChips(locIn),
        formField({ label: '交付备注（选填）', input: noteIn }),
        formField({ label: '费用/时间约定（选填）', input: feeIn }),
        el('label', { className: 'checkbox-row' }, shareChk, el('span', { text: '在本次活跃代取期间向代取人显示我的联系电话' })),
        el('div', { className: 'form-tip', text: '保存后将立刻通过站内通知告知代取同学最新的放置地点与注意事项。' }),
      ],
      onSubmit({ setError, close }) {
        const targetLocation = locIn.value.trim();
        const ownerNote = noteIn.value.trim();
        const feeNote = feeIn.value.trim();
        if (!targetLocation || targetLocation.length > 120) { setError('约定放置/送达地点应为 1 至 120 个字符', locIn); return false; }
        if (ownerNote.length > 200) { setError('交付备注不能超过 200 个字符', noteIn); return false; }
        if (feeNote.length > 80) { setError('费用与时间约定不能超过 80 个字符', feeIn); return false; }
        close();
        runMutation('正在更新交付约定…', () => api('api/delegations/instruction', {
          method: 'POST',
          body: { parcelId: p.id, deliveryMode: modeSel.value, targetLocation, ownerNote, feeNote, sharePhone: shareChk.checked },
        }));
        return false;
      },
    });
  }

  function openDeliverDelegationDialog(p) {
    const del = activeDelegationOf(p.id);
    if (!del || !['PICKED', 'DELIVERED'].includes(del.status)) {
      showMessage('操作提示', '仅在已从驿站代取出库、收件人确认收货前可提交送达凭证。');
      return;
    }
    const modeSel = buildDeliveryModeSelect('dlvMode', del.deliveryMode);
    const actualLocIn = el('input', {
      id: 'dlvActualLoc',
      type: 'text',
      className: 'text-input',
      value: del.actualLocation || del.targetLocation || '',
      placeholder: '精确说明实际放置位置（如：412 门右侧鞋柜上层）',
    });
    const codeIn = el('input', {
      id: 'dlvHandoverCode',
      type: 'text',
      inputmode: 'numeric',
      maxlength: '4',
      className: 'text-input',
      placeholder: '当面交接时填收件人的 4 位交接码（填对直接完成签收）',
    });
    const codeFieldWrap = formField({ label: '4 位当面交接核验码（选填）', input: codeIn });
    const noteIn = el('input', {
      id: 'dlvNote',
      type: 'text',
      className: 'text-input',
      value: del.deliveryNote || '',
      placeholder: '选填送达说明（如：已放门口右侧鞋柜并套防尘袋）',
    });

    let selectedPhotoDataUrl = '';
    const fileIn = el('input', {
      id: 'dlvPhotoFile',
      type: 'file',
      accept: 'image/*',
      capture: 'environment',
      className: 'photo-file-input',
    });
    const albumIn = el('input', {
      id: 'dlvPhotoAlbum',
      type: 'file',
      accept: 'image/*',
      className: 'photo-file-input',
    });
    const photoStatus = el('div', {
      className: 'photo-status-line' + (del.hasPhoto ? '' : ' is-warn'),
      text: del.hasPhoto ? '已有历史现场照片（重拍或选图将更新凭证）' : '尚未拍照/选图（放至指定地点时必须上传现场照片）',
    });
    const previewStage = el('div', { className: 'proof-photo-stage' },
      el('span', { style: { fontSize: '12.5px', color: '#4B5563' }, text: del.hasPhoto ? '当前将保留已有照片，可点击上方按钮重拍覆盖' : '拍摄或选择快递放置现场照片后在此预览' })
    );

    const handlePhotoPicked = async (inputEl) => {
      const file = inputEl.files && inputEl.files[0];
      inputEl.value = '';
      if (!file) return;
      photoStatus.className = 'photo-status-line';
      photoStatus.textContent = '正在自动压缩清晰现场照片…';
      try {
        const res = await compressImageFileToJpeg(file);
        selectedPhotoDataUrl = res.dataUrl;
        photoStatus.className = 'photo-status-line';
        photoStatus.textContent = `照片已就绪（${res.width}×${res.height}，压缩后 ${(res.bytes / 1024).toFixed(1)} KB）`;
        previewStage.innerHTML = '';
        previewStage.appendChild(el('img', {
          className: 'proof-photo-img',
          src: res.dataUrl,
          alt: '待上传现场照片预览',
          onClick: () => openPhotoLightbox(res.dataUrl, '待上传现场照片预览', `尺寸 ${res.width}×${res.height} · ${(res.bytes / 1024).toFixed(1)} KB`),
        }));
      } catch (err) {
        selectedPhotoDataUrl = '';
        photoStatus.className = 'photo-status-line is-warn';
        photoStatus.textContent = err.message || '图片处理失败';
      }
    };
    fileIn.addEventListener('change', () => handlePhotoPicked(fileIn));
    albumIn.addEventListener('change', () => handlePhotoPicked(albumIn));

    const photoBar = el('div', { className: 'photo-upload-bar' },
      el('button', { type: 'button', className: 'btn btn-primary', text: '现场拍照上传', onClick: () => fileIn.click() }),
      el('button', { type: 'button', className: 'btn', text: '从相册/本地选图', onClick: () => albumIn.click() }),
      el('button', {
        type: 'button',
        className: 'btn',
        text: '清除新图',
        onClick: () => {
          selectedPhotoDataUrl = '';
          photoStatus.className = 'photo-status-line' + (del.hasPhoto ? '' : ' is-warn');
          photoStatus.textContent = del.hasPhoto ? '将保留原有现场照片' : '尚未选择照片';
          previewStage.innerHTML = '';
          previewStage.appendChild(el('span', { style: { fontSize: '12.5px', color: '#4B5563' }, text: '已清除本次新选图片' }));
        },
      }),
      fileIn,
      albumIn
    );

    const syncModeUi = () => {
      codeFieldWrap.hidden = modeSel.value !== 'FACE_TO_FACE';
    };
    modeSel.addEventListener('change', syncModeUi);
    syncModeUi();

    openModal({
      title: '提交代取送达凭证（拍照留证）',
      primaryText: '提交送达凭证',
      cancelText: '取消',
      wide: true,
      primaryAccent: true,
      bodyNodes: [
        detailRow('运单号 / 收件人', `${p.tracking} · ${whoOf(del.ownerId)}`),
        del.ownerPhone ? detailRow('收件人电话', del.ownerPhone) : null,
        highlightRow('收件人期望地点', del.targetLocation || '—', true),
        del.ownerNote ? detailRow('收件人备注', del.ownerNote) : null,
        formField({ label: '实际交付方式', input: modeSel }),
        formField({ label: '实际放置/交接位置', input: actualLocIn, required: true }),
        codeFieldWrap,
        formField({ label: '送达留言（选填）', input: noteIn }),
        el('div', { className: 'proof-photo-box' },
          el('div', { className: 'proof-photo-head' }, el('span', { text: '现场放置照片（自动压缩 ≤ 512 KB · SHA-256 防篡改存证）' })),
          photoBar,
          photoStatus,
          previewStage
        ),
        el('div', { className: 'form-tip', text: '放置指定地点请务必清晰拍出包裹与周边门牌/参照物；当面交接可输入收件人 4 位交接码直接一步签收。' }),
      ],
      onSubmit({ setError, close }) {
        const actualMode = modeSel.value;
        const actualLocation = actualLocIn.value.trim();
        const deliveryNote = noteIn.value.trim();
        const handoverCode = actualMode === 'FACE_TO_FACE' ? codeIn.value.trim() : '';
        const hasPhoto = Boolean(selectedPhotoDataUrl || del.hasPhoto);
        if (!actualLocation || actualLocation.length > 120) { setError('请准确填写实际放置/交接位置（1–120 字）', actualLocIn); return false; }
        if (deliveryNote.length > 200) { setError('送达留言不能超过 200 个字符', noteIn); return false; }
        if (handoverCode && !/^[0-9]{4}$/.test(handoverCode)) { setError('当面交接核验码应为 4 位数字', codeIn); return false; }
        if (actualMode === 'DROP_OFF' && !hasPhoto) {
          setError('放置到指定地点时必须拍照或选图上传现场放置凭证'); return false;
        }
        if (actualMode === 'FACE_TO_FACE' && !handoverCode && !hasPhoto && !deliveryNote) {
          setError('当面交接未输入 4 位交接码时，请上传照片或填写交付说明', noteIn); return false;
        }
        close();
        runMutation('正在上传送达凭证与照片…', () => api('api/delegations/deliver', {
          method: 'POST',
          body: { parcelId: p.id, actualMode, actualLocation, deliveryNote, handoverCode, photoBase64: selectedPhotoDataUrl },
        }));
        return false;
      },
    });
  }

  function openConfirmReceiptDialog(p) {
    const del = activeDelegationOf(p.id);
    if (!del || !['PICKED', 'DELIVERED'].includes(del.status)) {
      showMessage('操作提示', '当前包裹不处于待确认收货状态。');
      return;
    }
    const noteIn = el('input', { id: 'cfmRecNote', type: 'text', className: 'text-input', placeholder: '选填收货留言（如：已拿到，谢谢同学！）' });
    const nodes = [
      detailRow('运单号 / 代取人', `${p.tracking} · ${whoOf(del.delegateId)}`),
      detailRow('当前交接状态', del.statusLabel),
      del.delegatePhone ? detailRow('代取人电话', del.delegatePhone) : null,
      del.handoverCode ? highlightRow('4 位当面交接核验码', del.handoverCode) : null,
      del.actualLocation ? highlightRow('实际放置位置', del.actualLocation, true) : detailRow('约定放置地点', del.targetLocation),
      del.deliveryNote ? detailRow('代取人留言', del.deliveryNote) : null,
      del.deliveredAt ? detailRow('送达时间', fullDate(del.deliveredAt)) : null,
      del.hasPhoto ? buildAuthedProofPhotoBox(del) : null,
      formField({ label: '签收留言（选填）', input: noteIn }),
      el('div', { style: { display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: '8px', flexWrap: 'wrap' } },
        el('span', { style: { fontSize: '12px', color: '#4B5563' }, text: '按照片位置未找到或包裹破损？' }),
        el('button', {
          type: 'button',
          className: 'preset-link',
          style: { color: '#9B1C1C' },
          text: '反馈交接异常 →',
          onClick: () => openReportDisputeDialog(p),
        })
      ),
    ];
    openModal({
      title: '查验凭证并确认收货',
      primaryText: '确认已收到包裹',
      cancelText: '取消',
      wide: true,
      primaryAccent: true,
      bodyNodes: nodes,
      onSubmit({ setError, close }) {
        const confirmNote = noteIn.value.trim();
        if (confirmNote.length > 160) { setError('签收留言不能超过 160 个字符', noteIn); return false; }
        close();
        runMutation('正在确认收货…', () => api('api/delegations/confirm', {
          method: 'POST',
          body: { parcelId: p.id, confirmNote },
        }));
        return false;
      },
    });
  }

  function openReportDisputeDialog(p) {
    const del = activeDelegationOf(p.id);
    if (!del || !['PICKED', 'DELIVERED'].includes(del.status)) {
      showMessage('操作提示', '当前包裹状态不可发起交接异常申诉。');
      return;
    }
    const reasonIn = el('textarea', { id: 'dspReason', rows: 3, className: 'text-input', style: { height: 'auto' }, placeholder: '请至少填写 4 个字的具体异常情况（如：按照片位置去找没有发现包裹）' });
    const chips = el('div', { className: 'quick-chips-row' },
      ['按照片位置未找到包裹', '外包装明显破损', '放错楼栋或寝室', '代取后久未交付'].map((tag) => el('button', {
        type: 'button',
        className: 'quick-chip',
        text: tag,
        onClick: () => { reasonIn.value = `${tag}，请求驿站协助核查。`; reasonIn.focus(); },
      }))
    );
    openModal({
      title: '反馈代取交接异常',
      primaryText: '提交异常申诉',
      cancelText: '取消',
      primaryAccent: true,
      bodyNodes: [
        detailRow('运单号 / 代取人', `${p.tracking} · ${whoOf(del.delegateId)}`),
        del.actualLocation ? detailRow('申报放置位置', del.actualLocation) : null,
        formField({ label: '异常情况说明', input: reasonIn, required: true }),
        chips,
        el('div', { className: 'form-tip', text: '提交后将冻结本次交接单并标记为「交接异常」，通知代取人并推送至驿站工作台核查仲裁。' }),
      ],
      onSubmit({ setError, close }) {
        const reason = reasonIn.value.trim();
        if (reason.length < 4 || reason.length > 200) { setError('请填写 4 至 200 字的具体异常说明', reasonIn); return false; }
        close();
        runMutation('正在提交异常申诉…', () => api('api/delegations/dispute', {
          method: 'POST',
          body: { parcelId: p.id, reason },
        }));
        return false;
      },
    });
  }

  function triggerRemindHandover(p) {
    runMutation('正在发送交接提醒…', () => api('api/delegations/remind', {
      method: 'POST',
      body: { parcelId: p.id },
    }));
  }

  function openResolveDisputeDialog(p) {
    const del = activeDelegationOf(p.id);
    if (!del || del.status !== 'DISPUTED') {
      showMessage('操作提示', '该包裹当前没有待仲裁的交接异常申诉。');
      return;
    }
    const resIn = el('textarea', { id: 'resNote', rows: 3, className: 'text-input', style: { height: 'auto' }, placeholder: '录入站方调取监控/核对照片后的仲裁处理结论（4–200 字）' });
    const penSel = el('select', { id: 'resPenalty', className: 'select-input' },
      el('option', { value: '0', text: '无责不扣分（0 分）' }),
      el('option', { value: '5', text: '轻微疏忽（代取人信用 -5 分）' }),
      el('option', { value: '15', text: '严重违约 / 丢件责任（代取人信用 -15 分）' })
    );
    openModal({
      title: '处理代取交接异常（站方仲裁）',
      primaryText: '确认结案',
      cancelText: '取消',
      wide: true,
      primaryAccent: true,
      bodyNodes: [
        detailRow('运单号', p.tracking),
        detailRow('收件人 / 电话', `${whoOf(del.ownerId)}${del.ownerPhone ? ` · ${del.ownerPhone}` : ''}`),
        detailRow('代取人 / 电话', `${whoOf(del.delegateId)}${del.delegatePhone ? ` · ${del.delegatePhone}` : ''}`),
        detailRow('约定 / 实际位置', `${del.targetLocation || '—'}  →  ${del.actualLocation || '未提交'}`),
        el('div', { className: 'dispute-banner', text: `收件人申诉原因（${fullDate(del.disputedAt)}）：${del.disputeReason}` }),
        del.hasPhoto ? buildAuthedProofPhotoBox(del) : null,
        formField({ label: '站方处理结论', input: resIn, required: true }),
        formField({ label: '代取责任扣分', input: penSel }),
        el('div', { className: 'form-tip', text: '结案后异常状态将关闭，处理结论与信用分变动将双向通知收件人与代取人并永久归档日志。' }),
      ],
      onSubmit({ setError, close }) {
        const resolutionNote = resIn.value.trim();
        const delegatePenalty = Number(penSel.value || 0);
        if (resolutionNote.length < 4 || resolutionNote.length > 200) { setError('请填写 4 至 200 字的处理结论', resIn); return false; }
        close();
        runMutation('正在仲裁结案…', () => api('api/delegations/resolve', {
          method: 'POST',
          body: { parcelId: p.id, resolutionNote, delegatePenalty },
        }));
        return false;
      },
    });
  }

  function openProfileDialog() {
    const self = state.snapshot.users.find((u) => u.id === state.snapshot.actor.id) || state.snapshot.actor;
    const phoneIn = el('input', { id: 'profPhone', type: 'tel', className: 'text-input', value: self.phone || '', placeholder: '11 位手机号，可留空' });
    const emailIn = el('input', { id: 'profEmail', type: 'email', className: 'text-input', value: self.email || '', placeholder: '例如 1265466664@qq.com（用于临期提醒与找回密码）' });
    openModal({
      title: '个人资料与提醒设置',
      primaryText: '保存资料',
      cancelText: '取消',
      bodyNodes: [
        detailRow('当前账号', `${self.id} · ${self.name}`),
        formField({ label: '联系电话（选填）', input: phoneIn }),
        formField({ label: '提醒邮箱（选填）', input: emailIn }),
        el('div', { className: 'form-tip', text: '绑定邮箱后，包裹临期或超期时将由 1265466664@qq.com 自动发送提醒；学生账号亦可用该邮箱找回密码。' }),
      ],
      onSubmit({ setError, close }) {
        const phone = phoneIn.value.trim();
        const email = emailIn.value.trim();
        if (phone && !/^[0-9]{11}$/.test(phone)) { setError('手机号须为 11 位数字或留空', phoneIn); return false; }
        if (email && !/^[^\s@]+@[^\s@]+\.[^\s@]{2,}$/.test(email)) { setError('请输入有效邮箱地址或留空', emailIn); return false; }
        close();
        runMutation('正在保存个人资料…', () => api('api/me/profile', { method: 'POST', body: { phone, email } }));
        return false;
      },
    });
  }

  function openStaffDialog(current) {
    const create = !current;
    const idIn = el('input', { id: 'staffId', type: 'text', className: 'text-input', value: create ? '' : current.id, readonly: !create, placeholder: '站员工号，如 staff02' });
    const nameIn = el('input', { id: 'staffName', type: 'text', className: 'text-input', value: create ? '' : current.name, placeholder: '值班站员姓名' });
    const phoneIn = el('input', { id: 'staffPhone', type: 'tel', className: 'text-input', value: create ? '' : (current.phone || ''), placeholder: '11 位手机号' });
    const emailIn = el('input', { id: 'staffEmail', type: 'email', className: 'text-input', value: create ? '' : (current.email || ''), placeholder: '工作邮箱（选填）' });
    const pwdIn = el('input', { id: 'staffPwd', type: 'password', className: 'text-input', placeholder: create ? '6 至 64 位初始口令' : '留空保留原密码' });
    const activeChk = el('input', { type: 'checkbox', checked: create || current.active });
    openModal({
      title: create ? '新增站员账号' : '编辑站员账号',
      primaryText: '保存',
      cancelText: '取消',
      bodyNodes: [
        formField({ label: '站员工号', input: idIn, required: create }),
        formField({ label: '姓名', input: nameIn, required: true }),
        formField({ label: '联系电话（选填）', input: phoneIn }),
        formField({ label: '联系邮箱（选填）', input: emailIn }),
        formField({ label: create ? '初始密码' : '重置密码（选填）', input: pwdIn, required: create }),
        el('label', { className: 'checkbox-row' }, activeChk, el('span', { text: '启用站员账号（停用后立即踢出在线会话）' })),
        el('div', { className: 'form-tip', text: '站员可办理入库、核销、移库换位、催取发信与发布站内通知，无权修改系统 SMTP 授权码与货架费率。' }),
      ],
      onSubmit({ setError, close }) {
        const id = idIn.value.trim();
        const name = nameIn.value.trim();
        const phone = phoneIn.value.trim();
        const email = emailIn.value.trim();
        const password = pwdIn.value;
        if (create) {
          if (!/^[A-Za-z0-9_-]{1,32}$/.test(id)) { setError('站员工号仅支持字母、数字、下划线和短横线（最多 32 位）', idIn); return false; }
          if (state.snapshot.users.some((u) => u.id.toLowerCase() === id.toLowerCase())) { setError('该工号或账号已存在', idIn); return false; }
        }
        if (!name || name.length > 40) { setError('站员姓名应为 1 至 40 个字符', nameIn); return false; }
        if (phone && !/^[0-9]{11}$/.test(phone)) { setError('手机号须为 11 位数字或留空', phoneIn); return false; }
        if (email && !/^[^\s@]+@[^\s@]+\.[^\s@]{2,}$/.test(email)) { setError('请输入有效邮箱地址或留空', emailIn); return false; }
        if ((create || password) && (!password.trim() || password.length < 6 || password.length > 64)) {
          setError('密码须为 6 至 64 位，不能全为空格', pwdIn); return false;
        }
        close();
        runMutation('正在保存站员账号…', () => api('api/staff', {
          method: 'POST',
          body: { id, name, phone, email, active: activeChk.checked, password, create },
        }));
        return false;
      },
    });
  }

  function openBatchSlotsDialog() {
    const activeKinds = state.snapshot.kinds.filter((k) => k.active);
    if (activeKinds.length === 0) { showMessage('操作提示', '请先启用至少一种快递类型'); return; }
    const preIn = el('input', { id: 'bsPre', type: 'text', className: 'text-input', value: 'E', placeholder: '前缀，如 E（将生成 E-01…）' });
    const zoneIn = el('input', { id: 'bsZone', type: 'text', className: 'text-input', value: 'E 区', placeholder: '分区名称，如 E 区' });
    const kindSel = el('select', { id: 'bsKind', className: 'select-input' },
      activeKinds.map((k) => el('option', { value: k.id, text: `${k.name}   /   ${k.id}`, selected: k.id === 'NORMAL' }))
    );
    const startIn = el('input', { id: 'bsStart', type: 'number', min: '1', max: '999', className: 'text-input', value: '1' });
    const cntIn = el('input', { id: 'bsCount', type: 'number', min: '1', max: '50', className: 'text-input', value: '8' });
    openModal({
      title: '批量新增货位',
      primaryText: '批量生成',
      cancelText: '取消',
      bodyNodes: [
        formField({ label: '货位前缀', input: preIn, required: true }),
        formField({ label: '所属分区', input: zoneIn, required: true }),
        formField({ label: '适用类型', input: kindSel }),
        formField({ label: '起始编号（1–999）', input: startIn, required: true }),
        formField({ label: '新增数量（1–50）', input: cntIn, required: true }),
        el('div', { className: 'form-tip', text: '单事务原子批量生成整排货位，若任一编号冲突将自动整批回滚。' }),
      ],
      onSubmit({ setError, close }) {
        const prefix = preIn.value.trim();
        const zone = zoneIn.value.trim();
        const startNo = parseInt(startIn.value, 10);
        const count = parseInt(cntIn.value, 10);
        if (!/^[\u4e00-\u9fffA-Za-z0-9_]{1,10}$/.test(prefix)) { setError('前缀仅支持 1–10 位汉字/字母/数字/下划线', preIn); return false; }
        if (!zone || zone.length > 20) { setError('分区应为 1 至 20 个字符', zoneIn); return false; }
        if (!Number.isInteger(startNo) || startNo < 1 || startNo > 999) { setError('起始编号须为 1 至 999 整数', startIn); return false; }
        if (!Number.isInteger(count) || count < 1 || count > 50) { setError('单次数量须为 1 至 50 整数', cntIn); return false; }
        close();
        runMutation('正在批量生成货位…', () => api('api/slots/batch', {
          method: 'POST',
          body: { prefix, zone, kindId: kindSel.value, startNo, count },
        }));
        return false;
      },
    });
  }

  function openPublishNoticeDialog() {
    const canBroadcast = isAdmin();
    const dlId = 'noticeStudentList';
    const targetIn = el('input', {
      id: 'ntTarget',
      type: 'text',
      list: dlId,
      className: 'text-input',
      value: canBroadcast ? 'ALL' : '',
      placeholder: canBroadcast ? '填 ALL 广播全部活跃学生，或输入学号/姓名' : '输入活跃学生学号或姓名（站员仅可发送定向通知）',
    });
    const bodyIn = el('textarea', {
      id: 'ntBody',
      rows: 4,
      className: 'text-input',
      placeholder: canBroadcast
        ? '例如：期末周 12 月 28 日起营业时间延长至 22:00，请同学们错峰取件。'
        : '例如：您的易碎包裹已放至柜台内侧，请凭取件码到站核验领取。',
    });
    openModal({
      title: canBroadcast ? '发布站内通知 / 全站公告' : '发送学生定向站内通知',
      primaryText: '立即发送',
      cancelText: '取消',
      bodyNodes: [
        formField({ label: canBroadcast ? '通知对象（ALL 或学号/姓名）' : '收件学生（学号或姓名）', input: targetIn, required: true }),
        buildStudentDatalist(dlId),
        formField({ label: '通知内容', input: bodyIn, required: true }),
        el('div', {
          className: 'form-tip',
          text: canBroadcast
            ? '填 ALL 可一键广播给全部活跃学生；填写具体学号或姓名可定向发送提醒。'
            : '站员仅可向具体收件学生发送一对一定向站内通知；全站群发公告仅限管理员发布。',
        }),
      ],
      onSubmit({ setError, close }) {
        const rawTarget = targetIn.value.trim();
        const body = bodyIn.value.trim();
        let finalTarget = 'ALL';
        if (!rawTarget || rawTarget.toUpperCase() === 'ALL') {
          if (!canBroadcast) {
            setError('仅管理员有权发布全站群发公告，站员请填写具体学生学号或姓名', targetIn);
            return false;
          }
        } else {
          const stu = resolveActiveStudent(rawTarget);
          if (!stu) {
            setError(canBroadcast ? '请填 ALL（全员）或准确的活跃学生学号/唯一姓名' : '请填写准确的活跃学生学号或唯一姓名', targetIn);
            return false;
          }
          finalTarget = stu.id;
        }
        if (!body || body.length > 240) { setError('通知内容须为 1 至 240 个字符', bodyIn); return false; }
        close();
        runMutation('正在发送站内通知…', () => api('api/notices', {
          method: 'POST',
          body: { targetStudentId: finalTarget, body },
        }));
        return false;
      },
    });
  }

  function openDelegateDialog(p) {
    if (!p.waiting) {
      showMessage('操作提示', '该包裹已出库。');
      return;
    }
    const existing = activeDelegationOf(p.id);
    const dlId = 'dlgStudentList';
    const studentIn = el('input', { id: 'dlgStudent', type: 'text', list: dlId, className: 'text-input', placeholder: '输入代取同学学号或姓名（如 20250002）' });
    const modeSel = buildDeliveryModeSelect('dlgMode', existing ? existing.deliveryMode : 'DROP_OFF');
    const locIn = el('input', { id: 'dlgTargetLoc', type: 'text', className: 'text-input', value: existing ? (existing.targetLocation || '') : '', placeholder: '如：菊园 3 号楼 412 门口鞋柜上' });
    const noteIn = el('input', { id: 'dlgOwnerNote', type: 'text', className: 'text-input', value: existing ? (existing.ownerNote || '') : '', placeholder: '如：易碎轻放 / 放好拍张照告诉我（选填）' });
    const feeIn = el('input', { id: 'dlgFeeNote', type: 'text', className: 'text-input', value: existing ? (existing.feeNote || '') : '', placeholder: '如：今日 20:00 前 / 如有超期费我事后结清（选填）' });
    const shareChk = el('input', { type: 'checkbox', checked: !existing || Boolean(existing.sharePhone) });

    const nodes = [detailRow('运单号', p.tracking)];
    if (p.delegateId) nodes.push(detailRow('原代取人', whoOf(p.delegateId)));
    nodes.push(
      formField({ label: '代取同学（学号或姓名）', input: studentIn, required: true }),
      buildStudentDatalist(dlId, state.snapshot.actor.id),
      formField({ label: '期望交付方式', input: modeSel }),
      formField({ label: '约定放置/送达地点', input: locIn, required: true }),
      buildQuickLocationChips(locIn),
      formField({ label: '交付备注（选填）', input: noteIn }),
      formField({ label: '费用/时间约定（选填）', input: feeIn }),
      el('label', { className: 'checkbox-row' }, shareChk, el('span', { text: '仅在本次有效代取期间向代取人显示我的联系电话' })),
      el('div', { className: 'form-tip', text: '安全机制：发出邀请后须待受托人在「代取任务」确认接单才会解锁 6 位取件码；取件后对方须拍照上传放置位置供您签收。' })
    );

    openModal({
      title: '委托代取',
      primaryText: '核对姓名',
      cancelText: '取消',
      bodyNodes: nodes,
      onSubmit({ setError, close }) {
        const target = resolveActiveStudent(studentIn.value);
        const deliveryMode = modeSel.value;
        const targetLocation = locIn.value.trim();
        const ownerNote = noteIn.value.trim();
        const feeNote = feeIn.value.trim();
        const sharePhone = shareChk.checked;
        if (!target || target.id.toLowerCase() === state.snapshot.actor.id.toLowerCase()) {
          setError('请填写另一名已启用学生的学号或唯一姓名', studentIn); return false;
        }
        if (p.delegateId && target.id.toLowerCase() === p.delegateId.toLowerCase()) {
          setError('该同学已是当前代取人，请核对学号', studentIn); return false;
        }
        if (!targetLocation || targetLocation.length > 120) {
          setError('请填写约定放置/送达地点（1 至 120 个字符）', locIn); return false;
        }
        if (ownerNote.length > 200) { setError('交付备注不能超过 200 个字符', noteIn); return false; }
        if (feeNote.length > 80) { setError('费用与时间约定不能超过 80 个字符', feeIn); return false; }
        close();
        const modeText = deliveryMode === 'FACE_TO_FACE' ? '当面交接（4 位交接码 / 确认）' : '放至指定地点（需拍照留证）';
        openModal({
          title: '核对代取人',
          primaryText: '确认委托',
          cancelText: '取消',
          primaryAccent: true,
          bodyNodes: [
            detailRow('运单号', p.tracking),
            highlightRow('授权给', whoOf(target.id), true),
            detailRow('交付方式', modeText),
            detailRow('约定放置地点', targetLocation),
            ownerNote ? detailRow('交付备注', ownerNote) : null,
            el('div', {
              className: 'form-tip',
              text: p.delegateId
                ? '确认后原取件码立即失效，并向新受托人发出代取邀请，待对方确认接单后生效。'
                : '确认后将向对方发出代取邀请（暂不泄露取件码），待对方点击确认接单后自动下发取件码。',
            }),
          ],
          onSubmit({ close: closeReview }) {
            closeReview();
            runMutation('正在提交…', () => api('api/parcels/delegate', {
              method: 'POST',
              body: { parcelId: p.id, delegateId: target.id, deliveryMode, targetLocation, ownerNote, feeNote, sharePhone },
            }));
            return false;
          },
        });
        return false;
      },
    });
  }

  function openRevokeDialog(p) {
    if (!p.waiting) { showMessage('操作提示', '该包裹已出库。'); return; }
    if (!p.delegateId) { showMessage('操作提示', '当前包裹没有委托。'); return; }
    openModal({
      title: '撤销委托',
      primaryText: '确认撤销',
      cancelText: '取消',
      bodyNodes: [
        detailRow('运单号', p.tracking),
        detailRow('代取人', whoOf(p.delegateId)),
        el('div', { className: 'form-tip', text: '撤销将使原取件码失效。新码可在“我的包裹”中查看。' }),
      ],
      onSubmit({ close }) {
        close();
        runMutation('正在提交…', () => api('api/parcels/delegate', {
          method: 'POST',
          body: { parcelId: p.id, delegateId: null },
        }));
        return false;
      },
    });
  }

  function openStudentDialog(current) {
    const create = !current;
    const idIn = el('input', { id: 'stuId', type: 'text', className: 'text-input', value: create ? '' : current.id, readonly: !create, placeholder: '例如 20250016' });
    const nameIn = el('input', { id: 'stuName', type: 'text', className: 'text-input', value: create ? '' : current.name });
    const phoneIn = el('input', { id: 'stuPhone', type: 'text', className: 'text-input', value: create ? '' : (current.phone || ''), placeholder: '11 位手机号' });
    const emailIn = el('input', { id: 'stuEmail', type: 'email', className: 'text-input', value: create ? '' : (current.email || ''), placeholder: '例如 1265466664@qq.com' });
    const passIn = el('input', { id: 'stuPass', type: 'password', className: 'text-input', placeholder: create ? '6 至 64 位' : '留空保留原密码' });
    const activeChk = el('input', { type: 'checkbox', checked: create || current.active });

    openModal({
      title: create ? '新增学生' : '编辑学生',
      primaryText: '保存',
      cancelText: '取消',
      bodyNodes: [
        formField({ label: '学号', input: idIn, required: create }),
        formField({ label: '姓名', input: nameIn, required: true }),
        formField({ label: '联系电话（选填）', input: phoneIn }),
        formField({ label: '提醒邮箱（选填）', input: emailIn }),
        formField({ label: create ? '初始密码' : '重置密码（选填）', input: passIn, required: create }),
        el('label', { className: 'checkbox-row' }, activeChk, el('span', { text: '启用学生账号' })),
      ],
      onSubmit({ setError, close }) {
        const id = idIn.value.trim();
        const name = nameIn.value.trim();
        const phone = phoneIn.value.trim();
        const email = emailIn.value.trim();
        const password = passIn.value;
        if (create) {
          if (!id || id.length > 32 || !/^[A-Za-z0-9_-]+$/.test(id)) {
            setError('学号仅支持字母、数字、下划线和短横线（最多 32 位）', idIn); return false;
          }
          if (state.snapshot.users.some((u) => u.id.toLowerCase() === id.toLowerCase())) {
            setError('该学号或账号已存在，请核对学号', idIn); return false;
          }
        }
        if (!name || name.length > 40) { setError('姓名应为 1 至 40 个字符', nameIn); return false; }
        if (phone && !/^[0-9]{11}$/.test(phone)) { setError('请输入 11 位手机号或留空', phoneIn); return false; }
        if (email && !/^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}$/.test(email)) {
          setError('请输入有效邮箱地址或留空', emailIn); return false;
        }
        if ((create || password.length > 0) && (!password.trim() || password.length < 6 || password.length > 64)) {
          setError('密码须为 6 至 64 位，不能全为空格', passIn); return false;
        }
        close();
        runMutation('正在提交…', () => api('api/students', {
          method: 'POST',
          body: { id, name, phone, email, password, active: activeChk.checked, create },
        }));
        return false;
      },
    });
  }

  function openMailConfigDialog() {
    const ms = state.snapshot.mailStatus || {};
    const hostIn = el('input', { type: 'text', className: 'text-input', value: ms.host || 'smtp.qq.com', placeholder: 'smtp.qq.com' });
    const portIn = el('input', { type: 'number', className: 'text-input', value: String(ms.port || 465), placeholder: '465' });
    const fromIn = el('input', { type: 'email', className: 'text-input', value: ms.fromAddress || '1265466664@qq.com', placeholder: '1265466664@qq.com' });
    const passIn = el('input', { type: 'password', className: 'text-input', placeholder: ms.configured ? '已配置授权码（留空保持不变）' : '请输入 16 位 QQ 邮箱 SMTP 授权码' });
    const leadIn = el('input', { type: 'number', className: 'text-input', value: String(ms.leadHours || 2), placeholder: '默认 2 小时' });
    const intervalIn = el('input', { type: 'number', className: 'text-input', value: String(ms.scanIntervalSec || 60), placeholder: '默认 60 秒' });
    const autoChk = el('input', { type: 'checkbox', checked: Boolean(ms.autoEnabled) });
    const persistChk = el('input', { type: 'checkbox', checked: false });
    const testChk = el('input', { type: 'checkbox', checked: false });
    const testToIn = el('input', { type: 'email', className: 'text-input', value: ms.fromAddress || '1265466664@qq.com', placeholder: '测试收件邮箱' });

    openModal({
      title: 'QQ 邮箱提醒通道配置',
      primaryText: '保存配置',
      cancelText: '取消',
      bodyNodes: [
        formField({ label: 'SMTP 服务器', input: hostIn, required: true }),
        formField({ label: 'SMTPS 端口', input: portIn, required: true }),
        formField({ label: '统一发件 QQ 邮箱', input: fromIn, required: true }),
        formField({ label: '16 位 QQ 邮箱授权码（选填）', input: passIn }),
        formField({ label: '提前提醒窗口（小时）', input: leadIn, required: true }),
        formField({ label: '后台自动巡检周期（秒）', input: intervalIn, required: true }),
        el('label', { className: 'checkbox-row' }, autoChk, el('span', { text: '开启后台守护线程定时巡检到期包裹' })),
        el('label', { className: 'checkbox-row' }, persistChk, el('span', { text: '保存到本机用户主目录私有配置（不写入代码库）' })),
        formField({ label: '测试收件邮箱（选填）', input: testToIn }),
        el('label', { className: 'checkbox-row' }, testChk, el('span', { text: '保存后立即发送测试邮件验证 SMTPS 通道' })),
        el('div', { className: 'modal-tip', text: '与 Hub 站统一使用 1265466664@qq.com 经 smtp.qq.com:465 (TLS) 发送。发送走独立异步消费者线程，不阻塞业务请求。' }),
      ],
      onSubmit({ setError, close }) {
        const host = hostIn.value.trim();
        const port = parseInt(portIn.value.trim(), 10);
        const fromAddress = fromIn.value.trim();
        const leadHours = parseInt(leadIn.value.trim(), 10);
        const scanIntervalSec = parseInt(intervalIn.value.trim(), 10);
        if (!host) { setError('请填写 SMTP 服务器', hostIn); return false; }
        if (!Number.isFinite(port) || port < 1 || port > 65535) { setError('端口须为 1 至 65535', portIn); return false; }
        if (!/^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}$/.test(fromAddress)) { setError('发件 QQ 邮箱格式不正确', fromIn); return false; }
        if (!Number.isFinite(leadHours) || leadHours < 1 || leadHours > 72) { setError('提前提醒窗口须为 1 至 72 小时', leadIn); return false; }
        if (!Number.isFinite(scanIntervalSec) || scanIntervalSec < 10 || scanIntervalSec > 3600) { setError('巡检周期须为 10 至 3600 秒', intervalIn); return false; }
        close();
        runMutation(testChk.checked ? '正在保存并发送测试邮件…' : '正在保存邮箱配置…', () => api('api/mail/config', {
          method: 'POST',
          body: {
            host, port, username: fromAddress, fromAddress,
            password: passIn.value.trim(),
            leadHours, autoEnabled: autoChk.checked, scanIntervalSec,
            persistLocal: persistChk.checked,
            sendTest: testChk.checked, testEmail: testToIn.value.trim(),
          },
        }));
        return false;
      },
    });
  }

  function openBatchReminderDialog() {
    const ms = state.snapshot.mailStatus || {};
    openModal({
      title: '批量发送到期邮箱提醒',
      primaryText: '开始扫描并投递',
      cancelText: '取消',
      primaryAccent: true,
      bodyNodes: [
        detailRow('发件通道', ms.summary || '1265466664@qq.com (smtp.qq.com:465)'),
        detailRow('扫描范围', `全部已超时及 ${ms.leadHours || 2} 小时内即将到期在库包裹`),
        detailRow('并发机制', 'wait()/notifyAll() 有界生产者-消费者队列 + 异步 SMTPS'),
        detailRow('去重约束', 'email_reminders.dedupe_key 可空唯一键（同阶段不重复骚扰）'),
        el('div', {
          className: 'modal-tip',
          text: ms.configured
            ? '确认后将立刻扫描全部待提醒包裹，由后台投递线程从 1265466664@qq.com 异步发送至各同学邮箱并写入审计台账。'
            : '当前未配置 16 位 QQ 邮箱授权码：请先点“QQ邮箱配置”填入授权码，或继续运行演练查看跳过日志。',
        }),
      ],
      onSubmit({ close }) {
        close();
        runMutation('正在经异步线程扫描并投递 QQ 邮箱提醒…', () => api('api/reminders/scan', { method: 'POST', body: {} }));
        return false;
      },
    });
  }

  function openSingleParcelMailDialog(p) {
    const stu = state.snapshot.users.find((u) => u.id === p.studentId);
    const ms = state.snapshot.mailStatus || {};
    const emailIn = el('input', {
      type: 'email',
      className: 'text-input',
      value: (stu && stu.email) || '',
      placeholder: '输入收件人 QQ 邮箱，例如 xxx@qq.com',
    });
    openModal({
      title: '单件包裹 QQ 邮箱催取',
      primaryText: '立即发送',
      cancelText: '取消',
      primaryAccent: true,
      bodyNodes: [
        detailRow('运单 / 货位', `${p.tracking} · ${p.slotId}`),
        detailRow('收件人', whoOf(p.studentId)),
        detailRow('免费截止', fullDate(p.deadline)),
        detailRow('统一发件箱', ms.fromAddress || '1265466664@qq.com'),
        formField({ label: '目标收件邮箱', input: emailIn, required: true }),
        el('div', { className: 'modal-tip', text: '邮件将附带货位号、6 位取件码与当前预估滞留费，并由后台投递线程异步发送。' }),
      ],
      onSubmit({ setError, close }) {
        const email = emailIn.value.trim();
        if (!/^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}$/.test(email)) {
          setError('请输入有效的目标收件邮箱', emailIn); return false;
        }
        close();
        runMutation('正在通过 QQ 邮箱 SMTPS 发送催取提醒…', () => api('api/reminders/send', {
          method: 'POST',
          body: { parcelId: p.id, email },
        }));
        return false;
      },
    });
  }

  function openBindOwnEmailDialog() {
    const self = state.snapshot.users.find((u) => u.id === state.snapshot.actor.id) || state.snapshot.actor;
    const emailIn = el('input', {
      type: 'email',
      className: 'text-input',
      value: self.email || '',
      placeholder: '例如 1265466664@qq.com（留空取消）',
    });
    openModal({
      title: '绑定到期提醒邮箱',
      primaryText: '保存邮箱',
      cancelText: '取消',
      bodyNodes: [
        detailRow('当前学号', `${self.id} · ${self.name}`),
        formField({ label: '提醒邮箱（选填）', input: emailIn }),
        el('div', { className: 'modal-tip', text: '快件即将超过免费保管期或已超期时，驿站会从 1265466664@qq.com 发送提醒到该邮箱。' }),
      ],
      onSubmit({ setError, close }) {
        const email = emailIn.value.trim();
        if (email && !/^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}$/.test(email)) {
          setError('请输入有效邮箱地址或留空', emailIn); return false;
        }
        close();
        runMutation('正在保存提醒邮箱…', () => api('api/me/email', { method: 'POST', body: { email } }));
        return false;
      },
    });
  }

  function openEmailLogDialog() {
    const list = state.snapshot.reminders || [];
    const nodes = list.length === 0
      ? [el('div', { className: 'modal-tip', text: '暂无 QQ 邮箱到期提醒投递记录。点击“一键邮箱提醒”或行内“发邮件”即可触发。' })]
      : list.slice(0, 14).map((r) => detailRow(
          `${fullDate(r.sentAt)} · ${r.tracking}`,
          `[${r.stageLabel} / ${r.statusLabel}] → ${r.recipientEmail}（${r.detail}）`
        ));
    openModal({
      title: `QQ 邮箱提醒投递记录（共 ${list.length} 条）`,
      primaryText: '关闭',
      wide: true,
      bodyNodes: nodes,
      onSubmit({ close }) { close(); return false; },
    });
  }

  function openSlotDialog(current) {
    const create = !current;
    if (state.snapshot.kinds.length === 0) {
      showMessage('操作提示', '请先添加快递类型'); return;
    }
    const idIn = el('input', { id: 'slotId', type: 'text', className: 'text-input', value: create ? '' : current.id, readonly: !create, placeholder: '例如 A-13' });
    const zoneIn = el('input', { id: 'slotZone', type: 'text', className: 'text-input', value: create ? '' : current.zone, placeholder: '例如 A 区' });
    const kindSel = el('select', { id: 'slotKind', className: 'select-input' },
      state.snapshot.kinds.map((k) => el('option', {
        value: k.id,
        text: `${k.name}   /   ${k.id}${k.active ? '' : '（已停用）'}`,
        selected: k.id === (create ? 'NORMAL' : current.kindId),
      }))
    );
    const activeChk = el('input', { type: 'checkbox', checked: create || current.active });

    openModal({
      title: create ? '新增货位' : '编辑货位',
      primaryText: '保存',
      cancelText: '取消',
      bodyNodes: [
        formField({ label: '货位编号', input: idIn, required: create }),
        formField({ label: '分区', input: zoneIn, required: true }),
        formField({ label: '适用类型', input: kindSel }),
        el('label', { className: 'checkbox-row' }, activeChk, el('span', { text: '启用货位' })),
      ],
      onSubmit({ setError, close }) {
        const id = idIn.value.trim();
        const zone = zoneIn.value.trim();
        const kindId = kindSel.value;
        if (create) {
          if (!/^[\u4e00-\u9fffA-Za-z0-9_-]{1,24}$/.test(id)) {
            setError('货位编号须为 1 至 24 位汉字、字母、数字或短横线、下划线', idIn); return false;
          }
          if (state.snapshot.slots.some((s) => s.id.toLowerCase() === id.toLowerCase())) {
            setError('该货位编号已存在', idIn); return false;
          }
        }
        if (!zone || zone.length > 20) { setError('分区应为 1 至 20 个字符', zoneIn); return false; }
        const selectedKind = state.snapshot.kinds.find((k) => k.id === kindId);
        if (activeChk.checked && selectedKind && !selectedKind.active) {
          setError('请选择已启用的快递类型', kindSel); return false;
        }
        close();
        runMutation('正在提交…', () => api('api/slots', {
          method: 'POST',
          body: { id, zone, kindId, active: activeChk.checked, create },
        }));
        return false;
      },
    });
  }

  function parseYuanToCents(str) {
    const s = str.trim();
    if (!/^[0-9]{1,4}(\.[0-9]{1,2})?$/.test(s)) return null;
    const [intPart, decPart = ''] = s.split('.');
    const cents = parseInt(intPart, 10) * 100 + parseInt(decPart.padEnd(2, '0'), 10);
    return cents <= 100000 ? cents : null;
  }

  function openKindDialog(current) {
    const create = !current;
    const idIn = el('input', { id: 'kindId', type: 'text', className: 'text-input', value: create ? '' : current.id, readonly: !create, placeholder: '字母、数字、下划线或短横线' });
    const nameIn = el('input', { id: 'kindName', type: 'text', className: 'text-input', value: create ? '' : current.name, placeholder: '类型名称' });
    const hoursIn = el('input', { id: 'kindHours', type: 'text', className: 'text-input', value: create ? '48' : String(current.freeHours), placeholder: '0 至 8760 小时' });
    const feeIn = el('input', { id: 'kindFee', type: 'text', className: 'text-input', value: create ? '1.00' : yuanPlain(current.dailyCents), placeholder: '0 至 1000 元' });
    const activeChk = el('input', { type: 'checkbox', checked: create || current.active });

    openModal({
      title: create ? '新增类型与收费' : '编辑类型与收费',
      primaryText: '保存',
      cancelText: '取消',
      bodyNodes: [
        formField({ label: '类型编号', input: idIn, required: create }),
        formField({ label: '类型名称', input: nameIn, required: true }),
        formField({ label: '免费时长（小时）', input: hoursIn, required: true }),
        formField({ label: '日费用（元）', input: feeIn, required: true }),
        el('label', { className: 'checkbox-row' }, activeChk, el('span', { text: '启用快递类型' })),
        el('div', { className: 'form-tip', text: '超时每满或不足 24 小时计 1 天。新标准仅适用于之后入库的包裹。' }),
      ],
      onSubmit({ setError, close }) {
        const id = idIn.value.trim();
        const name = nameIn.value.trim();
        const hoursStr = hoursIn.value.trim();
        const cents = parseYuanToCents(feeIn.value);
        if (create) {
          if (!id || id.length > 20 || !/^[A-Za-z0-9_-]+$/.test(id)) {
            setError('类型编号仅支持字母、数字、下划线和短横线（最多 20 位）', idIn); return false;
          }
          if (state.snapshot.kinds.some((k) => k.id.toLowerCase() === id.toLowerCase())) {
            setError('该类型编号已存在，请核对编号', idIn); return false;
          }
        }
        if (!name || name.length > 30) { setError('类型名称应为 1 至 30 个字符', nameIn); return false; }
        if (state.snapshot.kinds.some((k) => k.name.toLowerCase() === name.toLowerCase() && k.id.toLowerCase() !== id.toLowerCase())) {
          setError('该类型名称已存在', nameIn); return false;
        }
        if (!/^[0-9]{1,4}$/.test(hoursStr) || parseInt(hoursStr, 10) > 8760) {
          setError('免费时长须为 0 至 8760 之间的整数', hoursIn); return false;
        }
        if (cents === null) {
          setError('日费用应为 0 至 1000 元，最多保留两位小数', feeIn); return false;
        }
        close();
        runMutation('正在提交…', () => api('api/kinds', {
          method: 'POST',
          body: { id, name, freeHours: parseInt(hoursStr, 10), dailyCents: cents, active: activeChk.checked, create },
        }));
        return false;
      },
    });
  }

  function createOtpControls(codeId, sendAction) {
    const codeIn = el('input', {
      id: codeId,
      type: 'text',
      inputmode: 'numeric',
      maxlength: 6,
      className: 'text-input',
      placeholder: '请输入 6 位数字验证码',
      autocomplete: 'one-time-code',
    });
    const statusEl = el('div', { className: 'otp-status', role: 'status', 'aria-live': 'polite' });
    let timerId = null;

    const sendBtn = el('button', {
      type: 'button',
      className: 'btn otp-send-btn',
      text: '获取验证码',
      onClick: async () => {
        if (sendBtn.disabled) return;
        statusEl.className = 'otp-status is-info';
        statusEl.textContent = '正在经 QQ 邮箱 SMTPS 发送验证码…';
        sendBtn.disabled = true;
        sendBtn.textContent = '发送中…';
        try {
          const res = await sendAction();
          statusEl.className = 'otp-status';
          statusEl.textContent = res.message || `验证码已发往 ${res.email}（${res.ttlMinutes || 5} 分钟内有效）`;
          let remain = Math.max(10, Number(res.cooldownSeconds) || 60);
          sendBtn.textContent = `${remain}s 后重发`;
          if (timerId) clearInterval(timerId);
          timerId = setInterval(() => {
            remain -= 1;
            if (remain <= 0 || !document.body.contains(sendBtn)) {
              clearInterval(timerId);
              timerId = null;
              sendBtn.disabled = false;
              sendBtn.textContent = '重新获取';
            } else {
              sendBtn.textContent = `${remain}s 后重发`;
            }
          }, 1000);
          codeIn.focus();
        } catch (err) {
          statusEl.className = 'otp-status is-error';
          statusEl.textContent = err.message || '验证码发送失败，请稍后重试';
          sendBtn.disabled = false;
          sendBtn.textContent = '获取验证码';
        }
      },
    });

    const row = el('div', { className: 'otp-row' }, codeIn, sendBtn);
    return { codeIn, row, statusEl, cleanup: () => { if (timerId) clearInterval(timerId); } };
  }

  function openRegisterModal(onRegistered) {
    const idIn = el('input', { id: 'regId', type: 'text', className: 'text-input', placeholder: '例如 202515040128（至少 3 位字母或数字）', autocomplete: 'username' });
    const nameIn = el('input', { id: 'regName', type: 'text', className: 'text-input', placeholder: '请输入真实姓名' });
    const phoneIn = el('input', { id: 'regPhone', type: 'tel', className: 'text-input', placeholder: '11 位手机号，可留空' });
    const emailIn = el('input', { id: 'regEmail', type: 'email', className: 'text-input', placeholder: '例如 1265466664@qq.com（用于验证码与临期提醒）', autocomplete: 'email' });
    const pwdIn = el('input', { id: 'regPwd', type: 'password', className: 'text-input', placeholder: '6 至 64 位登录口令', autocomplete: 'new-password' });
    const pwd2In = el('input', { id: 'regPwd2', type: 'password', className: 'text-input', placeholder: '再次输入登录口令', autocomplete: 'new-password' });

    const otp = createOtpControls('regCode', async () => {
      const id = idIn.value.trim();
      const email = emailIn.value.trim();
      if (!/^[A-Za-z0-9_-]{3,32}$/.test(id)) throw new Error('学号须为 3 至 32 位字母、数字、下划线或短横线');
      if (!/^[^\s@]+@[^\s@]+\.[^\s@]{2,}$/.test(email)) throw new Error('请先填写有效的 QQ 或校园邮箱地址');
      return api('api/auth/register/code', { method: 'POST', body: { id, email } });
    });

    let submitting = false;
    openModal({
      title: '新同学自助注册',
      primaryText: '确认注册并登录',
      cancelText: '取消',
      primaryAccent: true,
      bodyNodes: [
        formField({ label: '学生学号', input: idIn, required: true }),
        formField({ label: '姓名', input: nameIn, required: true }),
        formField({ label: '手机号（选填）', input: phoneIn }),
        formField({ label: '提醒邮箱', input: emailIn, required: true }),
        formField({ label: '邮箱验证码', input: otp.row, required: true }),
        otp.statusEl,
        formField({ label: '登录口令', input: pwdIn, required: true }),
        formField({ label: '确认口令', input: pwd2In, required: true }),
        el('div', {
          className: 'form-tip',
          text: '验证码由 1265466664@qq.com 经 QQ 邮箱 SMTPS 发送（5 分钟有效、单次消费）；注册后角色固定为学生并自动绑定临期提醒邮箱。',
        }),
      ],
      onSubmit({ setError, close }) {
        if (submitting) return false;
        const id = idIn.value.trim();
        const name = nameIn.value.trim();
        const phone = phoneIn.value.trim();
        const email = emailIn.value.trim();
        const code = otp.codeIn.value.trim();
        const password = pwdIn.value;
        const password2 = pwd2In.value;

        if (!/^[A-Za-z0-9_-]{3,32}$/.test(id)) { setError('学号须为 3 至 32 位字母、数字、下划线或短横线', idIn); return false; }
        if (!name || name.length > 40) { setError('姓名应为 1 至 40 个字符', nameIn); return false; }
        if (phone && !/^[0-9]{11}$/.test(phone)) { setError('手机号应为 11 位数字，或留空', phoneIn); return false; }
        if (!/^[^\s@]+@[^\s@]+\.[^\s@]{2,}$/.test(email)) { setError('请输入有效邮箱地址', emailIn); return false; }
        if (!/^[0-9]{6}$/.test(code)) { setError('请输入 6 位数字邮箱验证码', otp.codeIn); return false; }
        if (!password.trim() || password.length < 6 || password.length > 64) { setError('登录口令须为 6 至 64 位，不能全为空格', pwdIn); return false; }
        if (password !== password2) { setError('两次输入的登录口令不一致', pwd2In); return false; }

        submitting = true;
        setError('');
        setBusy(true, '正在核验邮箱并创建学生账号…');
        api('api/auth/register', {
          method: 'POST',
          body: { id, name, phone, email, code, password },
        }).then((data) => {
          submitting = false;
          setBusy(false);
          otp.cleanup();
          close();
          if (onRegistered) onRegistered(data);
        }).catch((err) => {
          submitting = false;
          setBusy(false);
          setError(err.message || '注册失败，请检查输入信息后重试', otp.codeIn);
        });
        return false;
      },
    });
  }

  function openResetPasswordModal(onResetOk) {
    const idIn = el('input', { id: 'resetId', type: 'text', className: 'text-input', placeholder: '请输入已注册的学生学号', autocomplete: 'username' });
    const emailIn = el('input', { id: 'resetEmail', type: 'email', className: 'text-input', placeholder: '请输入该学号已绑定的提醒邮箱', autocomplete: 'email' });
    const pwdIn = el('input', { id: 'resetPwd', type: 'password', className: 'text-input', placeholder: '设置新的登录口令（6 至 64 位）', autocomplete: 'new-password' });
    const pwd2In = el('input', { id: 'resetPwd2', type: 'password', className: 'text-input', placeholder: '再次输入新口令', autocomplete: 'new-password' });

    const otp = createOtpControls('resetCode', async () => {
      const id = idIn.value.trim();
      const email = emailIn.value.trim();
      if (!/^[A-Za-z0-9_-]{1,32}$/.test(id)) throw new Error('请先填写有效的学生学号');
      if (!/^[^\s@]+@[^\s@]+\.[^\s@]{2,}$/.test(email)) throw new Error('请先填写该学号已绑定的邮箱地址');
      return api('api/auth/reset/code', { method: 'POST', body: { id, email } });
    });

    let submitting = false;
    openModal({
      title: '学生账号找回密码',
      primaryText: '验证并重置口令',
      cancelText: '取消',
      bodyNodes: [
        formField({ label: '学生学号', input: idIn, required: true }),
        formField({ label: '已绑定邮箱', input: emailIn, required: true }),
        formField({ label: '邮箱验证码', input: otp.row, required: true }),
        otp.statusEl,
        formField({ label: '新登录口令', input: pwdIn, required: true }),
        formField({ label: '确认新口令', input: pwd2In, required: true }),
        el('div', {
          className: 'form-tip',
          text: '仅支持学生账号通过已绑定提醒邮箱自助重置口令；管理员/站员账号请联系系统维护人员。重置后旧登录会话立即失效。',
        }),
      ],
      onSubmit({ setError, close }) {
        if (submitting) return false;
        const id = idIn.value.trim();
        const email = emailIn.value.trim();
        const code = otp.codeIn.value.trim();
        const newPassword = pwdIn.value;
        const newPassword2 = pwd2In.value;

        if (!/^[A-Za-z0-9_-]{1,32}$/.test(id)) { setError('请输入有效的学生学号', idIn); return false; }
        if (!/^[^\s@]+@[^\s@]+\.[^\s@]{2,}$/.test(email)) { setError('请输入已绑定的有效邮箱地址', emailIn); return false; }
        if (!/^[0-9]{6}$/.test(code)) { setError('请输入 6 位数字邮箱验证码', otp.codeIn); return false; }
        if (!newPassword.trim() || newPassword.length < 6 || newPassword.length > 64) { setError('新口令须为 6 至 64 位，不能全为空格', pwdIn); return false; }
        if (newPassword !== newPassword2) { setError('两次输入的新口令不一致', pwd2In); return false; }

        submitting = true;
        setError('');
        setBusy(true, '正在核验验证码并重置登录口令…');
        api('api/auth/reset', {
          method: 'POST',
          body: { id, email, code, newPassword },
        }).then((data) => {
          submitting = false;
          setBusy(false);
          otp.cleanup();
          close();
          if (onResetOk) onResetOk(id, data.message);
        }).catch((err) => {
          submitting = false;
          setBusy(false);
          setError(err.message || '重置口令失败，请核对信息后重试', otp.codeIn);
        });
        return false;
      },
    });
  }

  // ==================== v5 Modals: Batch Receive, Offline QR Shelf Labels, Public Pool & Credit ====================
  function openBatchReceiveDialog() {
    const activeKinds = state.snapshot.kinds.filter((k) => k.active);
    if (!activeKinds.length) { showMessage('操作提示', '没有启用的快递类型，请先启用类型。'); return; }
    const defKindSel = el('select', { id: 'batchDefKind', className: 'select-input' },
      activeKinds.map((k) => el('option', { value: k.id, selected: k.id === 'NORMAL', text: `${k.name}（${k.id}）` }))
    );
    const area = el('textarea', {
      id: 'batchReceiveInput',
      className: 'batch-textarea',
      placeholder: '每行一条：运单号, 学号[, 类型]\n例如：\nSF2026122801, 20250001, NORMAL\nYT2026122802, 20250002, FRESH\nJD2026122803, 20250003, LARGE',
    });
    const tools = el('div', { className: 'quick-chips-row' },
      el('button', {
        type: 'button',
        className: 'quick-chip',
        text: '填入 4 条早高峰演示清单',
        onClick: () => {
          const ts = String(Date.now()).slice(-4);
          area.value = `运单号, 学号, 类型\nBATCH${ts}A, 20250001, NORMAL\nBATCH${ts}B, 20250002, NORMAL\nBATCH${ts}C, 20250003, FRESH\nBATCH${ts}D, 20250004, LARGE`;
          area.focus();
        },
      }),
      el('button', {
        type: 'button',
        className: 'quick-chip',
        text: '清空',
        onClick: () => { area.value = ''; area.focus(); },
      })
    );

    openModal({
      title: '批量入库上架（早高峰极速分位 + 贴纸打印）',
      primaryText: '批量入库并生成贴纸',
      cancelText: '取消',
      wide: true,
      primaryAccent: true,
      bodyNodes: [
        formField({ label: '默认快递类型（2 列输入时使用）', input: defKindSel }),
        formField({ label: '批量入库清单（支持 CSV / 制表符 / 空格分隔，单批最多 50 件）', input: area, required: true }),
        tools,
        el('div', { className: 'form-tip', text: '单事务原子提交：后台按 LeastLoadedZone 实时均衡分配货位并校验每行学号/运单唯一性，任一行错误整批回滚；成功后自动打开离线二维码货架贴纸打印页。' }),
      ],
      onSubmit({ setError, close }) {
        const rawText = area.value.trim();
        if (!rawText) { setError('请粘贴或录入至少 1 条“运单号, 学号[, 类型]”记录', area); return false; }
        const defaultKindId = defKindSel.value;
        close();
        setBusy(true, '正在原子校验并批量上架…');
        api('api/parcels/receive-batch', {
          method: 'POST',
          body: { rawText, defaultKindId },
        }).then((data) => {
          setBusy(false);
          if (data && data.snapshot) {
            indexSnapshot(data.snapshot);
            renderShell();
          }
          const ids = Array.isArray(data?.parcelIds) ? data.parcelIds : [];
          if (ids.length) {
            openShelfLabelsDialog(ids, `新入库批次离线二维码货架贴纸（共 ${ids.length} 张）`, data.message);
          } else {
            showMessage('批量入库成功', data?.message || '批量入库完成。');
          }
        }).catch((err) => {
          setBusy(false);
          showMessage('批量入库已回滚', err.message || '批量入库失败，请检查清单内容后重试。');
        });
        return false;
      },
    });
  }

  function openShelfLabelsDialog(parcelIds, title, bannerMsg = '') {
    setBusy(true, '正在离线生成 ISO/IEC 18004 二维码货架贴纸…');
    api('api/parcels/shelf-labels', {
      method: 'POST',
      body: { parcelIds, title },
    }).then((data) => {
      setBusy(false);
      const html = data.html || '';
      const previewHtml = html.replace(/<div class="bar">[\s\S]*?<\/div><div class="grid">/, '<div class="grid">');
      const iframe = el('iframe', {
        className: 'label-preview-frame',
        title: title || '离线二维码货架贴纸预览',
        sandbox: 'allow-same-origin allow-modals',
      });
      iframe.srcdoc = previewHtml;
      const bodyNodes = [];
      if (bannerMsg) {
        bodyNodes.push(el('div', { className: 'pool-privacy-banner', text: bannerMsg }));
      }
      bodyNodes.push(iframe);
      bodyNodes.push(el('div', { className: 'form-tip', text: '每张贴纸均离线内嵌纯黑白矢量 ISO/IEC 18004 二维码（ZZUEXP|V1|运单号|取件码），零外链依赖，支持 A4 / 热敏纸直接打印。' }));
      openModal({
        title: title || '离线二维码货架贴纸预览',
        primaryText: '立即打印贴纸',
        cancelText: '关闭',
        wide: true,
        primaryAccent: true,
        bodyNodes,
        onSubmit() {
          try {
            if (iframe.contentWindow) {
              iframe.contentWindow.focus();
              iframe.contentWindow.print();
              return false;
            }
          } catch {
            // fallback to blob window
          }
          const blob = new Blob([html], { type: 'text/html;charset=utf-8' });
          const url = URL.createObjectURL(blob);
          window.open(url, '_blank');
          setTimeout(() => URL.revokeObjectURL(url), 15000);
          return false;
        },
      });
    }).catch((err) => {
      setBusy(false);
      showMessage('生成贴纸失败', err.message || '无法生成货架贴纸');
    });
  }

  function openPublishPoolDialog(p) {
    if (!p.waiting) { showMessage('操作提示', '该包裹已出库，无法发布至公开广场。'); return; }
    const areaIn = el('input', { id: 'poolDormArea', type: 'text', className: 'text-input', value: '菊园片区', placeholder: '公开可见的宿舍片区（如 菊园片区 / 松园片区）' });
    const areaChips = el('div', { className: 'quick-chips-row' },
      ['菊园片区', '松园片区', '柳园片区', '荷园片区', '核心教学区'].map((a) => el('button', {
        type: 'button',
        className: 'quick-chip',
        text: a,
        onClick: () => { areaIn.value = a; areaIn.focus(); },
      }))
    );
    const modeSel = buildDeliveryModeSelect('poolDelMode', 'DROP_OFF');
    const locIn = el('input', { id: 'poolTargetLoc', type: 'text', className: 'text-input', placeholder: '仅抢单成功后向代取人解锁（如：菊园 3 号楼 412 门口鞋柜）' });
    const rewardIn = el('input', { id: 'poolReward', type: 'text', className: 'text-input', value: '顺路酬谢 2 元', placeholder: '如：顺路酬谢 2 元 / 请喝冰红茶（最多 80 字）' });
    const noteIn = el('input', { id: 'poolNote', type: 'text', className: 'text-input', placeholder: '选填包裹特征/轻放提示（勿写具体房号与隐私）' });
    const shareChk = el('input', { type: 'checkbox', checked: true });

    openModal({
      title: '发布至校内公开代取广场',
      primaryText: '确认公开挂单',
      cancelText: '取消',
      primaryAccent: true,
      bodyNodes: [
        detailRow('运单号 / 货位', `${p.tracking} · ${p.slotId}（${kindOf(p.kindId)}）`),
        formField({ label: '公开宿舍片区（抢单前仅展示此片区）', input: areaIn, required: true }),
        areaChips,
        formField({ label: '期望交付方式', input: modeSel }),
        formField({ label: '详细放置/送达地点（抢单前严格隐藏）', input: locIn, required: true }),
        buildQuickLocationChips(locIn),
        formField({ label: '顺路酬谢说明', input: rewardIn }),
        formField({ label: '包裹备注（选填）', input: noteIn }),
        el('label', { className: 'checkbox-row' }, shareChk, el('span', { text: '仅在有人抢单成功后向该代取人临时显示我的联系电话' })),
        el('div', { className: 'form-tip', text: '隐私最小化保护：公开广场严格隐藏您的姓名、学号、运单号、详细门牌与 6 位取件码；有同学抢单成功后自动转入两阶段安全代取（拍照留证 + 4 位交接码 + 签收/仲裁）。' }),
      ],
      onSubmit({ setError, close }) {
        const dormArea = areaIn.value.trim();
        const targetLocation = locIn.value.trim();
        const rewardNote = rewardIn.value.trim();
        const ownerNote = noteIn.value.trim();
        if (!dormArea || dormArea.length > 60) { setError('请填写 1 至 60 字的公开宿舍片区', areaIn); return false; }
        if (!targetLocation || targetLocation.length > 120) { setError('请填写 1 至 120 字的详细放置地点', locIn); return false; }
        if (rewardNote.length > 80) { setError('酬谢说明不能超过 80 个字符', rewardIn); return false; }
        if (ownerNote.length > 200) { setError('包裹备注不能超过 200 个字符', noteIn); return false; }
        close();
        runMutation('正在发布至公开代取广场…', () => api('api/pool/publish', {
          method: 'POST',
          body: {
            parcelId: p.id,
            dormArea,
            deliveryMode: modeSel.value,
            targetLocation,
            ownerNote,
            rewardNote,
            sharePhone: shareChk.checked,
          },
        }));
        return false;
      },
    });
  }

  function openClaimPoolDialog(po) {
    const my = creditOf(state.snapshot.actor.id);
    const replyIn = el('input', { id: 'claimReply', type: 'text', className: 'text-input', value: '正在去驿站路上，顺路帮你带回', placeholder: '给发单同学的抢单留言（选填，最多 160 字）' });
    openModal({
      title: `公开代取广场 · 抢单接取（#${po.id}）`,
      primaryText: my.canClaimPool ? '立即抢单接取' : '信用不足（< 60 分）',
      cancelText: '取消',
      primaryAccent: true,
      bodyNodes: [
        detailRow('目标宿舍片区', po.dormArea),
        detailRow('货区 / 快递类型', `${po.zoneHint || '驿站货架'} · ${po.kindName}`),
        detailRow('期望交付方式', po.deliveryModeLabel),
        highlightRow('顺路酬谢说明', po.rewardNote, true),
        po.ownerNote ? detailRow('发单人提示', po.ownerNote) : null,
        detailRow('发单人代取信用', `${po.ownerCreditScore} 分`),
        detailRow('您的当前信用分', `${my.score} 分（${my.tier} · 抢单门槛 ≥ 60 分）`),
        formField({ label: '抢单留言（选填）', input: replyIn }),
        el('div', { className: 'form-tip', text: '抢单由服务端 station_lock 行锁原子防超卖；抢单成功立即转入您的「代取任务」并解锁 6 位取件码与详细送达门牌。按时完单信用 +3 分，接单后反悔退回 -2 分。' }),
      ],
      onSubmit({ setError, close }) {
        if (!my.canClaimPool) { setError(`您当前代取信用分 ${my.score} 分（低于 60 分门槛），暂限制参与公开抢单`); return false; }
        const replyNote = replyIn.value.trim();
        if (replyNote.length > 160) { setError('抢单留言不能超过 160 个字符', replyIn); return false; }
        close();
        runMutation('正在行锁并发抢单…', () => api('api/pool/claim', {
          method: 'POST',
          body: { poolOrderId: po.id, replyNote },
        }));
        return false;
      },
    });
  }

  function openCancelPoolDialog(po) {
    openModal({
      title: `撤回公开代取挂单（#${po.id}）`,
      primaryText: '确认撤回',
      cancelText: '取消',
      bodyNodes: [
        detailRow('目标宿舍片区', po.dormArea),
        po.tracking ? detailRow('运单号', po.tracking) : null,
        detailRow('顺路酬谢', po.rewardNote),
        el('div', { className: 'form-tip', text: '撤回后该单立即从校内公开代取广场下架，包裹保持在库待自取或定向委托。' }),
      ],
      onSubmit({ close }) {
        close();
        runMutation('正在撤回挂单…', () => api('api/pool/cancel', {
          method: 'POST',
          body: { poolOrderId: po.id },
        }));
        return false;
      },
    });
  }

  function openCreditDialog(studentId) {
    if (studentId) {
      const cs = creditOf(studentId);
      const logs = (state.snapshot.creditLogs || []).filter((r) => r.studentId === studentId).slice(0, 20);
      const listBox = el('div', { className: 'credit-log-list' });
      if (!logs.length) {
        listBox.appendChild(el('div', { className: 'credit-log-row', text: '暂无信用分变动流水（默认初始基准分 100 分；完成代取签收 +3 分，接单后反悔退回 -2 分）。' }));
      } else {
        for (const r of logs) {
          const sign = r.delta > 0 ? `+${r.delta}` : String(r.delta);
          listBox.appendChild(el('div', { className: 'credit-log-row' },
            el('span', { className: 'credit-delta ' + (r.delta >= 0 ? 'is-pos' : 'is-neg'), text: sign }),
            el('span', { style: { flex: '1' }, text: `${r.reason}${r.refTracking ? `（${r.refTracking}）` : ''} → ${r.scoreAfter} 分` }),
            el('span', { className: 'cell-num', style: { fontSize: '12px' }, text: shortDate(r.createdAt) })
          ));
        }
      }
      openModal({
        title: `代取信用画像 · ${cs.studentName}（${cs.studentId}）`,
        primaryText: '关闭',
        wide: true,
        bodyNodes: [
          el('div', { className: 'credit-hero' },
            el('div', null,
              el('div', { style: { fontSize: '12px', fontWeight: '700' }, text: '当前校内代取信用分' }),
              el('div', { className: 'credit-score-big' + (cs.canClaimPool ? '' : ' is-low'), text: `${cs.score} 分` })
            ),
            el('div', { style: { textAlign: 'right' } },
              el('span', { className: 'credit-tier-badge', text: cs.tier }),
              el('div', { style: { fontSize: '12px', marginTop: '4px' }, text: `完单 ${cs.completedCount} 次 · 反悔 ${cs.cancelledCount} 次 · 扣责 ${cs.penaltyCount} 次` })
            )
          ),
          listBox,
          el('div', { className: 'form-tip', text: '信用规则：初始 100 分（上限 200）；按时签收 +3 分、已接单后退回 -2 分、异常仲裁按责扣分；≥ 110 分获「金牌代取」，低于 60 分自动限制公开广场抢单。' }),
        ],
        onSubmit({ close }) { close(); return false; },
      });
      return;
    }

    const listBox = el('div', { className: 'credit-log-list', style: { maxHeight: '360px' } });
    const allCredits = state.snapshot.credits || [];
    for (let i = 0; i < allCredits.length; i++) {
      const cs = allCredits[i];
      const row = el('div', { className: 'credit-log-row' },
        el('span', { className: 'cell-num', style: { minWidth: '30px', fontWeight: '700' }, text: `#${i + 1}` }),
        el('span', { style: { flex: '1', fontWeight: '700' }, text: `${cs.studentName}（${cs.studentId}）` }),
        el('span', { className: 'credit-tier-badge', text: cs.tier }),
        el('span', { className: 'cell-num', style: { minWidth: '58px', textAlign: 'right', fontWeight: '800' }, text: `${cs.score} 分` }),
        el('span', { style: { fontSize: '12px', minWidth: '115px', textAlign: 'right' }, text: `完单 ${cs.completedCount} / 扣责 ${cs.penaltyCount}` })
      );
      if (isAdmin()) {
        row.appendChild(el('button', {
          type: 'button',
          className: 'row-btn',
          text: '调整',
          onClick: () => {
            const u = state.snapshot.users.find((x) => x.id === cs.studentId);
            if (u) openAdjustCreditDialog(u);
          },
        }));
      }
      listBox.appendChild(row);
    }
    openModal({
      title: '全校学生代取信用榜单',
      primaryText: '关闭',
      wide: true,
      bodyNodes: [
        listBox,
        el('div', { className: 'form-tip', text: '初始基准分 100 分；≥ 110 分为金牌代取，＜ 60 分自动禁止参与公开代取广场抢单。管理员可对个案申诉执行可审计的信用分调整。' }),
      ],
      onSubmit({ close }) { close(); return false; },
    });
  }

  function openAdjustCreditDialog(u) {
    const cs = creditOf(u.id);
    const deltaIn = el('input', { id: 'adjCreditDelta', type: 'number', min: -50, max: 50, step: 1, className: 'text-input', value: '5', placeholder: '非零整数（-50 至 +50）' });
    const reasonIn = el('input', { id: 'adjCreditReason', type: 'text', className: 'text-input', placeholder: '填写 4–140 字调整原因（如：拾金不昧表扬 / 申诉核实修复）' });
    openModal({
      title: `调整学生代取信用分 · ${u.name}`,
      primaryText: '确认调整',
      cancelText: '取消',
      primaryAccent: true,
      bodyNodes: [
        detailRow('学生账号', `${u.name}（${u.id}）`),
        detailRow('当前信用分', `${cs.score} 分 · ${cs.tier}`),
        formField({ label: '调整分值（-50 至 +50，正数加分、负数扣分）', input: deltaIn, required: true }),
        formField({ label: '调整原因（写入不可篡改信用流水与审计日志）', input: reasonIn, required: true }),
      ],
      onSubmit({ setError, close }) {
        const delta = Number(deltaIn.value);
        const reason = reasonIn.value.trim();
        if (!Number.isInteger(delta) || delta === 0 || delta < -50 || delta > 50) { setError('请输入 -50 至 +50 之间的非零整数', deltaIn); return false; }
        if (reason.length < 4 || reason.length > 140) { setError('请填写 4 至 140 字的调整原因', reasonIn); return false; }
        close();
        runMutation('正在调整学生信用分…', () => api('api/credits/adjust', {
          method: 'POST',
          body: { studentId: u.id, delta, reason },
        }));
        return false;
      },
    });
  }

  // ==================== v6 Pages & Modals: Outbound Shipping, Campus Wallet & Alipay Sandbox ====================
  const PROVINCES = [
    '河南省', '北京市', '上海市', '江苏省', '浙江省', '广东省', '山东省', '湖北省',
    '陕西省', '四川省', '湖南省', '河北省', '安徽省', '福建省', '重庆市', '天津市',
    '新疆维吾尔自治区', '西藏自治区', '青海省', '海南省', '内蒙古自治区',
  ];
  const CARRIERS = ['顺丰速运', '中通快递', '圆通速递', '韵达快递', '申通快递', '京东快递', '邮政EMS'];

  function buildCounterChannelSelect(id, selected = 'CASH', includeWallet = true, walletCents = null) {
    const opts = [];
    if (includeWallet) {
      const balTip = walletCents == null ? '' : `（当前余额 ${yuan(walletCents)}）`;
      opts.push({ value: 'WALLET', text: `校园余额实时扣款${balTip}` });
    }
    opts.push(
      { value: 'WECHAT_COUNTER', text: '柜台微信扫码' },
      { value: 'ALIPAY_COUNTER', text: '柜台支付宝扫码' },
      { value: 'CAMPUS_CARD', text: '校园一卡通' },
      { value: 'CASH', text: '现金' }
    );
    return el('select', { id, className: 'select-input' },
      opts.map((o) => el('option', { value: o.value, text: o.text, selected: o.value === selected }))
    );
  }

  function buildSelectOptions(id, values, selected) {
    return el('select', { id, className: 'select-input' },
      values.map((v) => el('option', { value: v, text: v, selected: v === selected }))
    );
  }

  function renderOutboundPage(container) {
    const snap = state.snapshot;
    const student = isStudent();
    const list = snap.outbounds || [];
    const rule = snap.shippingRule || '省内首重 ¥8+¥2/kg · 跨省首重 ¥12+¥4/kg · 偏远首重 ¥18+¥6/kg · 顺丰 +¥6 / EMS +¥2 · 可选保价 +¥2';

    const banner = el('div', { className: 'pool-privacy-banner' },
      el('span', { text: student
        ? `在线寄件流程：在线预约下单 → 带件至驿站开箱验视称重 → 校园余额 / 支付宝沙箱扫码支付 → 签发运单号与离线二维码面单 → 快递员揽收`
        : `出站寄件台账：待验视 ${list.filter((o) => o.status === 'CREATED').length} 单 · 待支付 ${list.filter((o) => o.status === 'WEIGHED').length} 单 · 待揽收 ${list.filter((o) => o.status === 'PAID').length} 单` }),
      el('span', { className: 'cell-num', text: student ? `当前余额 ${yuan(walletCentsOf(snap.actor.id))}` : `总计 ${list.length} 单` })
    );
    container.appendChild(banner);

    const columns = [
      '寄件单号',
      student ? '出站运单号' : '寄件学生',
      '快递',
      '收件人 / 目的省',
      '物品 / 重量',
      '核定运费',
      '支付渠道',
      '状态',
    ];
    const rows = list.map((o) => {
      const wt = o.actualWeightGrams > 0
        ? `${(o.actualWeightGrams / 1000).toFixed(2)}kg(实称)`
        : `${(o.estWeightGrams / 1000).toFixed(2)}kg(预估)`;
      const cells = [
        o.orderNo,
        student ? (o.trackingNo || '支付后签发') : nameOf(o.studentId),
        o.carrier,
        `${o.recipientName} · ${o.destProvince}`,
        `${o.itemCategory} · ${wt}`,
        yuan(o.feeCents),
        o.payChannelLabel || '—',
        o.statusLabel,
      ];
      const searchText = [
        ...cells, o.trackingNo, whoOf(o.studentId), o.recipientPhone, o.destAddress, o.studentNote, o.courierNote,
      ].join(' ').toLowerCase();
      return { key: String(o.id), item: o, cells, searchText };
    });

    const actions = student
      ? [
          { label: '在线下单寄件', glyph: 'plus', primary: true, requiresRecord: false, run: openCreateOutboundDialog },
          { label: '运费试算', requiresRecord: false, run: openEstimateShippingDialog },
          { label: '钱包充值', requiresRecord: false, run: openRechargeWalletDialog },
        ]
      : [
          { label: '运费试算', requiresRecord: false, run: openEstimateShippingDialog },
          { label: '导出 CSV', glyph: 'export', requiresRecord: false, run: (getVis) => exportTableCsv('出站寄件台账', columns, getVis()) },
        ];

    buildDataTable(container, {
      pageKey: 'OUTBOUND',
      hint: '搜寄件单号、运单号、收件人或省份',
      columns,
      statusCol: 7,
      options: ['全部状态', '待验视称重', '已核价·待支付', '已支付·待揽收', '快递员已揽收', '已取消'],
      rows,
      actions,
      rowClass: (o) => (o.status === 'WEIGHED' ? 'is-warn' : ''),
      onDetail: openOutboundDetailDialog,
      rowActions: (o) => {
        const acts = [];
        if (student) {
          if (o.status === 'WEIGHED') {
            acts.push({ label: '立即支付', kind: 'accent', run: openPayOutboundDialog });
            acts.push({ label: '取消', run: openCancelOutboundDialog });
          } else if (o.status === 'CREATED') {
            acts.push({ label: '取消预约', run: openCancelOutboundDialog });
          } else if (o.status === 'PAID') {
            acts.push({ label: '打印面单', kind: 'primary', run: openOutboundWaybillDialog });
            acts.push({ label: '取消退款', run: openCancelOutboundDialog });
          } else if (o.status === 'SHIPPED') {
            acts.push({ label: '打印面单', kind: 'primary', run: openOutboundWaybillDialog });
          }
        } else {
          if (o.status === 'CREATED') {
            acts.push({ label: '验视核价', kind: 'accent', run: openWeighOutboundDialog });
            acts.push({ label: '取消', run: openCancelOutboundDialog });
          } else if (o.status === 'WEIGHED') {
            acts.push({ label: '柜台收款', kind: 'accent', run: openPayOutboundDialog });
            acts.push({ label: '重称', run: openWeighOutboundDialog });
            acts.push({ label: '取消', run: openCancelOutboundDialog });
          } else if (o.status === 'PAID') {
            acts.push({ label: '快递揽收', kind: 'primary', run: openDispatchOutboundDialog });
            acts.push({ label: '面单', run: openOutboundWaybillDialog });
            if (isAdmin()) acts.push({ label: '取消退款', run: openCancelOutboundDialog });
          } else if (o.status === 'SHIPPED') {
            acts.push({ label: '打印面单', run: openOutboundWaybillDialog });
          }
        }
        acts.push({ label: '详情', run: openOutboundDetailDialog });
        return acts;
      },
      emptyMessage: student
        ? '点击右上角「在线下单寄件」预约寄递，到站验视称重后即可余额或支付宝沙箱结算。'
        : '暂无学生寄件预约单；学生在线预约后将出现在此台账待开箱验视与称重核价。',
    });

    container.appendChild(el('div', {
      className: 'page-footnote',
      text: `运费计价规则（ShippingFeePolicy）：${rule} · 取消已支付未揽收寄件单自动原路退回校园余额。`,
    }));
  }

  function renderWalletPage(container) {
    const snap = state.snapshot;
    const student = isStudent();
    if (!student && !isAdmin()) {
      state.page = 'PARCEL';
      renderShell();
      return;
    }
    const payments = snap.payments || [];
    const alipay = snap.alipayStatus || { configured: false, summary: '未配置（柜台审核降级模式）' };

    if (student) {
      const bal = walletCentsOf(snap.actor.id);
      const pendingCount = payments.filter((p) => p.pending).length;
      const hero = el('div', { className: 'wallet-hero' },
        el('div', null,
          el('div', { style: { fontSize: '12px', fontWeight: '700' }, text: `我的校园驿站余额（${snap.actor.name} · ${snap.actor.id}）` }),
          el('div', { className: 'wallet-balance-big', text: yuan(bal) })
        ),
        el('div', { style: { textAlign: 'right' } },
          el('span', { className: 'credit-tier-badge', text: alipay.configured ? '支付宝官方沙箱已连通' : '支付宝沙箱未配 · 柜台审核降级' }),
          el('div', { style: { fontSize: '12px', fontWeight: '700', marginTop: '4px' }, text: `待支付订单 ${pendingCount} 笔 · 支持超期费实时扣款与寄件秒付` })
        )
      );
      container.appendChild(hero);
    } else {
      const pendingList = payments.filter((p) => p.pending);
      const paidList = payments.filter((p) => p.paid);
      const paidTotal = paidList.reduce((acc, p) => acc + (p.amountCents || 0), 0);
      const rechargeTotal = paidList.filter((p) => p.bizType === 'RECHARGE').reduce((acc, p) => acc + (p.amountCents || 0), 0);
      const shipPickupTotal = paidList.filter((p) => p.bizType !== 'RECHARGE').reduce((acc, p) => acc + (p.amountCents || 0), 0);
      const totalStudentWallet = (snap.users || []).filter((u) => u.role === 'STUDENT').reduce((acc, u) => acc + (u.walletCents || 0), 0);

      const grid = el('div', { className: 'finance-kpi-grid' },
        el('div', { className: 'finance-kpi-card' + (pendingList.length > 0 ? ' is-warn' : '') },
          el('div', { className: 'finance-kpi-label', text: '待审核 / 待支付单' }),
          el('div', { className: 'finance-kpi-val' + (pendingList.length > 0 ? ' is-alert' : ''), text: `${pendingList.length} 笔` }),
          el('div', { className: 'finance-kpi-sub', text: '柜台核验收款后即时幂等入账' })
        ),
        el('div', { className: 'finance-kpi-card is-hi' },
          el('div', { className: 'finance-kpi-label', text: '累计实收总额' }),
          el('div', { className: 'finance-kpi-val', text: yuan(paidTotal) }),
          el('div', { className: 'finance-kpi-sub', text: `充值 ${yuan(rechargeTotal)} · 寄件/超期 ${yuan(shipPickupTotal)}` })
        ),
        el('div', { className: 'finance-kpi-card' },
          el('div', { className: 'finance-kpi-label', text: '全校学生余额沉淀' }),
          el('div', { className: 'finance-kpi-val', text: yuan(totalStudentWallet) }),
          el('div', { className: 'finance-kpi-sub', text: `共 ${(snap.walletLogs || []).length} 条不可篡改资金流水` })
        ),
        el('div', { className: 'finance-kpi-card' },
          el('div', { className: 'finance-kpi-label', text: '支付宝官方沙箱通道' }),
          el('div', { className: 'finance-kpi-val', style: { fontSize: '14px' }, text: alipay.configured ? '已配置 RSA2 网关' : '柜台审核降级' }),
          el('div', { className: 'finance-kpi-sub', text: alipay.configured ? `AppID ${alipay.appId || '已设'}` : '管理员可配置个人免费沙箱' })
        )
      );
      container.appendChild(grid);
    }

    const columns = ['支付单号', '学生', '业务类型', '金额', '支付渠道', '状态', '摘要说明', '创建时间'];
    const rows = payments.map((po) => {
      const cells = [
        po.outTradeNo,
        nameOf(po.studentId),
        po.bizTypeLabel,
        yuan(po.amountCents),
        po.channelLabel,
        po.statusLabel,
        po.subject,
        shortDate(po.createdAt),
      ];
      const searchText = [...cells, whoOf(po.studentId), po.gatewayTradeNo, po.note, po.qrCode].join(' ').toLowerCase();
      return { key: po.outTradeNo, item: po, cells, searchText };
    });

    const actions = student
      ? [
          { label: '在线余额充值', glyph: 'plus', primary: true, requiresRecord: false, run: openRechargeWalletDialog },
          { label: '余额流水明细', requiresRecord: false, run: () => openWalletLedgerDialog(snap.actor.id) },
        ]
      : [
          { label: '柜台余额充值', glyph: 'plus', primary: true, requiresRecord: false, run: () => openCounterTopUpDialog(null) },
          { label: '余额流水总账', requiresRecord: false, run: () => openWalletLedgerDialog(null) },
          ...(isAdmin() ? [
            { label: '个人收款码配置', glyph: 'edit', requiresRecord: false, run: openPersonalPayConfigDialog },
            { label: '支付宝沙箱配置', glyph: 'edit', requiresRecord: false, run: openAlipayConfigDialog },
          ] : []),
          { label: '导出 CSV', glyph: 'export', requiresRecord: false, run: (getVis) => exportTableCsv('钱包收银对账单', columns, getVis()) },
        ];

    const detail = (po) => showInfoDialog(`支付单详情 · ${po.outTradeNo}`, [
      '商户支付单号', po.outTradeNo,
      '学生账号', whoOf(po.studentId),
      '业务类型', po.bizTypeLabel,
      '充值 / 实付金额', po.amountAdjusted ? `${yuan(po.amountCents)}（防撞单实付 ${yuan(po.payableCents)}）` : yuan(po.amountCents),
      '支付渠道', po.channelLabel,
      '当前状态', po.statusLabel,
      '交易 / 核验流水号', po.gatewayTradeNo || '—',
      '摘要说明', po.subject,
      '备注', po.note || '—',
      '创建 / 入账时间', `${fullDate(po.createdAt)}  /  ${fullDate(po.paidAt)}`,
    ]);

    buildDataTable(container, {
      pageKey: 'WALLET',
      hint: '搜支付单号、学生、渠道或说明',
      columns,
      statusCol: 5,
      options: ['全部状态', '待支付/待确认', '已支付入账', '已取消', '已原路退款'],
      rows,
      actions,
      rowClass: (po) => (po.pending ? 'is-warn' : ''),
      onDetail: detail,
      rowActions: (po) => {
        const acts = [];
        if (po.pending) {
          if (student) {
            acts.push({ label: '付款码', kind: 'accent', run: openPaymentQrDialog });
            if (po.channel === 'ALIPAY_SANDBOX') {
              acts.push({ label: '查单', kind: 'primary', run: pollPaymentOrder });
            }
            acts.push({ label: '取消', run: openCancelPaymentDialog });
          } else {
            acts.push({ label: '核验收款', kind: 'accent', run: openConfirmPaymentDialog });
            if (po.channel === 'ALIPAY_SANDBOX' && alipay.configured) {
              acts.push({ label: '查单', run: pollPaymentOrder });
            }
            acts.push({ label: '取消', run: openCancelPaymentDialog });
          }
        }
        acts.push({ label: '详情', run: detail });
        return acts;
      },
      emptyMessage: student
        ? '暂无充值或消费支付单；点击「在线余额充值」可通过支付宝官方沙箱或柜台审核入账。'
        : '暂无待审核或历史收银单；可点击「柜台余额充值」为学生即时入账。',
    });

    const pp = snap.personalPayStatus || {};
    const qrReadyText = [
      pp.hasAlipayQr ? '个人支付宝实码已就绪' : '支付宝实码待上传',
      pp.hasWechatQr ? '个人微信实码已就绪' : '微信实码待上传',
    ].join(' / ');
    container.appendChild(el('div', {
      className: 'page-footnote',
      text: `个人收款码自动核验：${qrReadyText}（精确到分防撞单 + 2 秒自动轮询 + 站长手机快捷指令/邮件一键放行） · 支付宝沙箱：${alipay.summary}`,
    }));
  }

  function openEstimateShippingDialog() {
    const provSel = buildSelectOptions('estProv', PROVINCES, '北京市');
    const carrierSel = buildSelectOptions('estCarrier', CARRIERS, '中通快递');
    const gramsIn = el('input', { id: 'estGrams', type: 'number', min: 1, max: 50000, className: 'text-input', value: '1500' });
    const insChk = el('input', { type: 'checkbox', checked: false });
    const amtSpan = el('span', { className: 'fee-live-amt', text: '计算中…' });

    const recalc = async () => {
      const w = parseInt(gramsIn.value, 10);
      if (!Number.isFinite(w) || w < 1 || w > 50000) { amtSpan.textContent = '重量须 1–50000g'; return; }
      try {
        const res = await api('api/outbound/estimate', {
          method: 'POST',
          body: { destProvince: provSel.value, weightGrams: w, carrier: carrierSel.value, insured: insChk.checked },
        });
        amtSpan.textContent = yuan(res.feeCents);
      } catch {
        amtSpan.textContent = '试算失败';
      }
    };
    provSel.addEventListener('change', recalc);
    carrierSel.addEventListener('change', recalc);
    insChk.addEventListener('change', recalc);
    gramsIn.addEventListener('input', recalc);
    recalc();

    openModal({
      title: '出站寄件运费试算（ShippingFeePolicy）',
      primaryText: '关闭',
      bodyNodes: [
        formField({ label: '目的省份', input: provSel }),
        formField({ label: '承运快递公司', input: carrierSel }),
        formField({ label: '物品重量（克，如 1500 = 1.5kg）', input: gramsIn }),
        el('label', { className: 'checkbox-row' }, insChk, el('span', { text: '附加基础保价服务（+¥2.00）' })),
        el('div', { className: 'fee-live-bar' }, el('span', { text: '阶梯核定预估运费' }), amtSpan),
        el('div', { className: 'form-tip', text: state.snapshot.shippingRule || '省内首重 ¥8+¥2/kg · 跨省首重 ¥12+¥4/kg · 偏远首重 ¥18+¥6/kg · 顺丰 +¥6 / EMS +¥2 · 可选保价 +¥2' }),
      ],
      onSubmit({ close }) { close(); return false; },
    });
  }

  function openCreateOutboundDialog() {
    const rNameIn = el('input', { id: 'obName', type: 'text', className: 'text-input', placeholder: '收件人真实姓名' });
    const rPhoneIn = el('input', { id: 'obPhone', type: 'tel', className: 'text-input', placeholder: '收件人 11 位手机号' });
    const provSel = buildSelectOptions('obProv', PROVINCES, '北京市');
    const addrIn = el('input', { id: 'obAddr', type: 'text', className: 'text-input', placeholder: '精确到市/区/街道/门牌号' });
    const catIn = el('input', { id: 'obCat', type: 'text', className: 'text-input', value: '教材/图书', placeholder: '如：教材图书 / 换季衣物 / 数码配件' });
    const carrierSel = buildSelectOptions('obCarrier', CARRIERS, '中通快递');
    const gramsIn = el('input', { id: 'obGrams', type: 'number', min: 1, max: 50000, className: 'text-input', value: '1200' });
    const insChk = el('input', { type: 'checkbox', checked: false });
    const noteIn = el('input', { id: 'obNote', type: 'text', className: 'text-input', placeholder: '寄件备注（选填，如：轻拿轻放 / 需要纸箱）' });
    const amtSpan = el('span', { className: 'fee-live-amt', text: '¥16.00' });

    let estTimer = null;
    const recalc = () => {
      clearTimeout(estTimer);
      estTimer = setTimeout(async () => {
        const w = parseInt(gramsIn.value, 10);
        if (!Number.isFinite(w) || w < 1 || w > 50000) { amtSpan.textContent = '—'; return; }
        try {
          const res = await api('api/outbound/estimate', {
            method: 'POST',
            body: { destProvince: provSel.value, weightGrams: w, carrier: carrierSel.value, insured: insChk.checked },
          });
          amtSpan.textContent = yuan(res.feeCents);
        } catch { /* ignore */ }
      }, 80);
    };
    provSel.addEventListener('change', recalc);
    carrierSel.addEventListener('change', recalc);
    insChk.addEventListener('change', recalc);
    gramsIn.addEventListener('input', recalc);
    recalc();

    openModal({
      title: '学生在线寄件预约下单',
      primaryText: '提交寄件预约',
      cancelText: '取消',
      wide: true,
      primaryAccent: true,
      bodyNodes: [
        el('div', { className: 'form-grid-2' },
          formField({ label: '收件人姓名', input: rNameIn, required: true }),
          formField({ label: '收件人电话', input: rPhoneIn, required: true })
        ),
        el('div', { className: 'form-grid-2' },
          formField({ label: '目的省份', input: provSel }),
          formField({ label: '承运快递', input: carrierSel })
        ),
        formField({ label: '详细收件地址', input: addrIn, required: true }),
        el('div', { className: 'form-grid-2' },
          formField({ label: '物品类别', input: catIn, required: true }),
          formField({ label: '预估重量（克，1–50000）', input: gramsIn, required: true })
        ),
        el('label', { className: 'checkbox-row' }, insChk, el('span', { text: '附加基础保价服务（+¥2.00）' })),
        formField({ label: '寄件备注（选填）', input: noteIn }),
        el('div', { className: 'fee-live-bar' },
          el('span', { text: '实时预估阶梯运费（到站以实称重量为准）' }),
          amtSpan
        ),
        el('div', { className: 'form-tip', text: '下单后请携带未封口物品到驿站柜台，由站员完成违禁品开箱验视与实称核价，随后可使用校园余额或支付宝沙箱付款并打印热敏面单。' }),
      ],
      onSubmit({ setError, close }) {
        const recipientName = rNameIn.value.trim();
        const recipientPhone = rPhoneIn.value.trim();
        const destAddress = addrIn.value.trim();
        const itemCategory = catIn.value.trim();
        const estWeightGrams = parseInt(gramsIn.value, 10);
        const studentNote = noteIn.value.trim();
        if (!recipientName || recipientName.length > 40) { setError('请填写 1 至 40 字的收件人姓名', rNameIn); return false; }
        if (!/^[0-9-]{7,20}$/.test(recipientPhone)) { setError('请填写有效的收件人联系电话（7–20 位数字）', rPhoneIn); return false; }
        if (!destAddress || destAddress.length > 180) { setError('请填写详细收件地址（最多 180 字）', addrIn); return false; }
        if (!itemCategory || itemCategory.length > 40) { setError('请填写物品类别', catIn); return false; }
        if (!Number.isFinite(estWeightGrams) || estWeightGrams < 1 || estWeightGrams > 50000) {
          setError('预估重量须在 1 至 50000 克之间', gramsIn); return false;
        }
        if (studentNote.length > 160) { setError('寄件备注不能超过 160 字', noteIn); return false; }
        close();
        runMutation('正在提交寄件预约单…', () => api('api/outbound/create', {
          method: 'POST',
          body: {
            recipientName, recipientPhone, destProvince: provSel.value, destAddress,
            itemCategory, carrier: carrierSel.value, estWeightGrams, insured: insChk.checked, studentNote,
          },
        }));
        return false;
      },
    });
  }

  function openWeighOutboundDialog(o) {
    const carrierSel = buildSelectOptions('wCarrier', CARRIERS, o.carrier);
    const gramsIn = el('input', { id: 'wGrams', type: 'number', min: 1, max: 50000, className: 'text-input', value: String(o.actualWeightGrams > 0 ? o.actualWeightGrams : o.estWeightGrams) });
    const insChk = el('input', { type: 'checkbox', checked: Boolean(o.insured) });
    const inspChk = el('input', { type: 'checkbox', checked: Boolean(o.inspected) });
    const amtSpan = el('span', { className: 'fee-live-amt', text: yuan(o.feeCents) });

    const recalc = async () => {
      const w = parseInt(gramsIn.value, 10);
      if (!Number.isFinite(w) || w < 1 || w > 50000) { amtSpan.textContent = '—'; return; }
      try {
        const res = await api('api/outbound/estimate', {
          method: 'POST',
          body: { destProvince: o.destProvince, weightGrams: w, carrier: carrierSel.value, insured: insChk.checked },
        });
        amtSpan.textContent = yuan(res.feeCents);
      } catch { /* ignore */ }
    };
    carrierSel.addEventListener('change', recalc);
    insChk.addEventListener('change', recalc);
    gramsIn.addEventListener('input', recalc);
    recalc();

    openModal({
      title: `柜台开箱验视与实称核价 · ${o.orderNo}`,
      primaryText: '确认验视并核价',
      cancelText: '取消',
      primaryAccent: true,
      bodyNodes: [
        detailRow('寄件学生', whoOf(o.studentId)),
        detailRow('收件人 / 目的省', `${o.recipientName}（${o.recipientPhone}） · ${o.destProvince}`),
        detailRow('物品 / 预估重量', `${o.itemCategory} · ${o.estWeightGrams}g`),
        formField({ label: '承运快递', input: carrierSel }),
        formField({ label: '电子秤实称重量（克）', input: gramsIn, required: true }),
        el('label', { className: 'checkbox-row' }, insChk, el('span', { text: '附加基础保价服务（+¥2.00）' })),
        el('label', { className: 'checkbox-row', style: { color: '#9B1C1C' } }, inspChk, el('span', { text: '【强制合规】已完成开箱安全验视，确认无易燃易爆/管制违禁品' })),
        el('div', { className: 'fee-live-bar' }, el('span', { text: '核定实收运费' }), amtSpan),
      ],
      onSubmit({ setError, close }) {
        const actualWeightGrams = parseInt(gramsIn.value, 10);
        if (!Number.isFinite(actualWeightGrams) || actualWeightGrams < 1 || actualWeightGrams > 50000) {
          setError('实称重量须在 1 至 50000 克之间', gramsIn); return false;
        }
        if (!inspChk.checked) {
          setError('根据寄递安全规范，必须先完成违禁品开箱验视并勾选确认', inspChk); return false;
        }
        close();
        runMutation('正在核价并通知学生支付…', () => api('api/outbound/weigh', {
          method: 'POST',
          body: {
            orderId: o.id,
            actualWeightGrams,
            inspected: true,
            carrier: carrierSel.value,
            insured: insChk.checked,
          },
        }));
        return false;
      },
    });
  }

  function openPayOutboundDialog(o) {
    const bal = walletCentsOf(o.studentId);
    const alipayLive = Boolean(state.snapshot.alipayStatus?.configured);
    const opts = [
      { value: 'WALLET', text: `校园余额实时扣款（当前余额 ${yuan(bal)}）` },
      { value: 'ALIPAY_SANDBOX', text: alipayLive ? '支付宝官方沙箱扫码支付（实时验签出单）' : '支付宝沙箱/扫码支付单（未配密钥自动降级柜台审核）' },
    ];
    if (!isStudent()) {
      opts.push(
        { value: 'WECHAT_COUNTER', text: '柜台微信扫码已收款' },
        { value: 'ALIPAY_COUNTER', text: '柜台支付宝扫码已收款' },
        { value: 'CAMPUS_CARD', text: '校园一卡通已扣款' },
        { value: 'CASH', text: '现金已收款' }
      );
    }
    const chSel = el('select', { id: 'obPayCh', className: 'select-input' },
      opts.map((x) => el('option', { value: x.value, text: x.text }))
    );

    openModal({
      title: `支付寄件运费 · ${o.orderNo}`,
      primaryText: '确认支付',
      cancelText: '取消',
      primaryAccent: true,
      bodyNodes: [
        detailRow('寄件人 / 校园余额', `${whoOf(o.studentId)} · ${yuan(bal)}`),
        detailRow('承运快递 / 目的省', `${o.carrier} · ${o.destProvince}（实称 ${o.actualWeightGrams}g）`),
        highlightRow('核定应付运费', yuan(o.feeCents)),
        formField({ label: '支付方式', input: chSel }),
        el('div', { className: 'form-tip', text: '使用校园余额或柜台收款确认后立即签发标准出站运单号（ZZUS...）并可打印离线二维码热敏面单；取消未揽收寄件自动原路退回钱包。' }),
      ],
      onSubmit({ close }) {
        const channel = chSel.value;
        close();
        setBusy(true, '正在处理寄件支付…');
        api('api/outbound/pay', { method: 'POST', body: { orderId: o.id, channel } })
          .then((data) => {
            setBusy(false);
            if (data.snapshot) {
              indexSnapshot(data.snapshot);
              renderShell();
            }
            if (data.payment && data.payment.pending) {
              openPaymentQrDialog(data.payment);
            } else {
              showMessage('支付成功', data.message || '寄件运费已结算并签发出站单号。');
            }
          })
          .catch((err) => {
            setBusy(false);
            showMessage('支付提示', err.message || '支付失败，请重试');
          });
        return false;
      },
    });
  }

  function openDispatchOutboundDialog(o) {
    const noteIn = el('input', {
      id: 'obDispNote',
      type: 'text',
      className: 'text-input',
      value: `${o.carrier}驻校揽收员已扫描揽收出站`,
      placeholder: '填写快递员姓名或揽收批次备注（2–160 字）',
    });
    openModal({
      title: `交接快递员揽收出站 · ${o.trackingNo}`,
      primaryText: '确认已揽收出站',
      cancelText: '取消',
      primaryAccent: true,
      bodyNodes: [
        detailRow('寄件单号 / 出站运单', `${o.orderNo} · ${o.trackingNo}`),
        detailRow('承运快递 / 目的省', `${o.carrier} · ${o.destProvince}`),
        formField({ label: '揽收交接备注', input: noteIn, required: true }),
      ],
      onSubmit({ setError, close }) {
        const courierNote = noteIn.value.trim();
        if (courierNote.length < 2 || courierNote.length > 160) { setError('请填写 2 至 160 字的揽收交接备注', noteIn); return false; }
        close();
        runMutation('正在登记快递员揽收…', () => api('api/outbound/dispatch', {
          method: 'POST',
          body: { orderId: o.id, courierNote },
        }));
        return false;
      },
    });
  }

  function openCancelOutboundDialog(o) {
    const reasonIn = el('input', {
      id: 'obCancelReason',
      type: 'text',
      className: 'text-input',
      value: '暂不寄递，申请取消订单',
      placeholder: '取消原因（选填，最多 160 字）',
    });
    const paidRefundTip = o.status === 'PAID'
      ? el('div', {
          className: 'pool-privacy-banner',
          text: (o.payChannel === 'WALLET' || o.payChannel === 'ALIPAY_SANDBOX')
            ? `自动原路退款：取消后实付运费 ${yuan(o.feeCents)} 将原子退回学生校园余额并记入 REFUND 流水。`
            : `线下退款提示：该单通过「${o.payChannelLabel}」收款，取消后请在柜台办理原渠道线下退款 ${yuan(o.feeCents)}。`,
        })
      : null;

    openModal({
      title: `取消寄件单 · ${o.orderNo}`,
      primaryText: o.status === 'PAID' ? '确认取消并退款' : '确认取消',
      cancelText: '返回',
      bodyNodes: [
        detailRow('当前状态', o.statusLabel),
        paidRefundTip,
        formField({ label: '取消原因', input: reasonIn }),
      ],
      onSubmit({ setError, close }) {
        const reason = reasonIn.value.trim();
        if (reason.length > 160) { setError('取消原因不能超过 160 字', reasonIn); return false; }
        close();
        runMutation('正在取消寄件单…', () => api('api/outbound/cancel', {
          method: 'POST',
          body: { orderId: o.id, reason },
        }));
        return false;
      },
    });
  }

  function openOutboundDetailDialog(o) {
    showInfoDialog(`出站寄件单详情 · ${o.orderNo}`, [
      '寄件单号', o.orderNo,
      '出站运单号', o.trackingNo || '支付后签发',
      '当前状态', o.statusLabel,
      '寄件学生', whoOf(o.studentId),
      '承运快递', o.carrier + (o.insured ? '（含保价）' : ''),
      '收件人', `${o.recipientName}（${o.recipientPhone}）`,
      '目的地址', `${o.destProvince} ${o.destAddress}`,
      '物品类别', o.itemCategory,
      '预估 / 实称重量', `${o.estWeightGrams}g  /  ${o.actualWeightGrams > 0 ? o.actualWeightGrams + 'g' : '待称重'}`,
      '开箱验视', o.inspected ? '已通过违禁品开箱验视' : '待柜台验视',
      '核定运费', yuan(o.feeCents),
      '支付渠道', o.payChannelLabel || '—',
      '寄件备注', o.studentNote || '—',
      '揽收/取消备注', o.courierNote || '—',
      '下单 / 核价时间', `${fullDate(o.createdAt)}  /  ${fullDate(o.weighedAt)}`,
      '支付 / 揽收时间', `${fullDate(o.paidAt)}  /  ${fullDate(o.shippedAt)}`,
    ]);
  }

  function openOutboundWaybillDialog(o) {
    setBusy(true, '正在生成离线二维码热敏面单…');
    api(`api/outbound/waybill?id=${encodeURIComponent(o.id)}`)
      .then((data) => {
        setBusy(false);
        const html = data.html || '';
        const iframe = el('iframe', {
          className: 'waybill-preview-frame',
          title: `出站电子面单 · ${o.trackingNo || o.orderNo}`,
          sandbox: 'allow-same-origin allow-modals',
        });
        iframe.srcdoc = html;
        openModal({
          title: `离线二维码热敏寄件面单 · ${o.trackingNo || o.orderNo}`,
          primaryText: '立即打印热敏面单',
          cancelText: '关闭',
          wide: true,
          primaryAccent: true,
          bodyNodes: [
            iframe,
            el('div', { className: 'form-tip', text: `纯 JDK 离线生成 100×150mm 热敏面单，内嵌标准 ISO/IEC 18004 二维码（ZZUOUT|V1|${o.trackingNo}|${o.orderNo}）与开箱验视章，零外链依赖。` }),
          ],
          onSubmit() {
            try {
              if (iframe.contentWindow) {
                iframe.contentWindow.focus();
                iframe.contentWindow.print();
                return false;
              }
            } catch { /* fallback */ }
            const blob = new Blob([html], { type: 'text/html;charset=utf-8' });
            const url = URL.createObjectURL(blob);
            window.open(url, '_blank');
            setTimeout(() => URL.revokeObjectURL(url), 15000);
            return false;
          },
        });
      })
      .catch((err) => {
        setBusy(false);
        showMessage('面单生成失败', err.message || '无法生成出站寄件面单');
      });
  }

  function openRechargeWalletDialog() {
    const pp = state.snapshot.personalPayStatus || {};
    const amtIn = el('input', { id: 'rechAmt', type: 'text', className: 'text-input', value: '10.00', placeholder: '充值金额（¥0.01 至 ¥2000.00）' });
    const chips = el('div', { className: 'quick-chips-row' },
      [
        ['0.01', '¥0.01 (1分体验)'],
        ['0.10', '¥0.10'],
        ['1.00', '¥1'],
        ['5.00', '¥5'],
        ['10.00', '¥10'],
        ['20.00', '¥20'],
        ['50.00', '¥50'],
      ].map(([v, lbl]) => el('button', {
        type: 'button',
        className: 'quick-chip',
        text: lbl,
        onClick: () => { amtIn.value = v; amtIn.focus(); },
      }))
    );
    const alipayLive = Boolean(state.snapshot.alipayStatus?.configured);
    const chSel = el('select', { id: 'rechCh', className: 'select-input' },
      el('option', {
        value: 'ALIPAY_COUNTER',
        text: pp.hasAlipayQr
          ? '个人支付宝收款码（已上传实码 · 精确金额自动秒到账）'
          : '个人支付宝收款码（扫码转账 · 自动核验入账）',
      }),
      el('option', {
        value: 'WECHAT_COUNTER',
        text: pp.hasWechatQr
          ? '个人微信收款码（已上传实码 · 精确金额自动秒到账）'
          : '个人微信收款码（扫码转账 · 自动核验入账）',
      }),
      el('option', {
        value: 'ALIPAY_SANDBOX',
        text: alipayLive ? '支付宝官方沙箱扫码（当面付 precreate + 查单/回调）' : '支付宝官方沙箱（未配密钥自动降级柜台审核）',
      }),
      el('option', { value: 'CAMPUS_CARD', text: '校园一卡通柜台充值' }),
      el('option', { value: 'CASH', text: '柜台现金充值' })
    );
    const noteIn = el('input', { id: 'rechNote', type: 'text', className: 'text-input', placeholder: '充值备注（选填，最多 160 字）' });

    openModal({
      title: '校园余额钱包在线充值',
      primaryText: '立即前往扫码收银台',
      cancelText: '取消',
      primaryAccent: true,
      bodyNodes: [
        detailRow('当前可用余额', yuan(walletCentsOf(state.snapshot.actor.id))),
        formField({ label: '充值金额（元，最低支持 ¥0.01 一分钱体验）', input: amtIn, required: true }),
        chips,
        formField({ label: '选择收款方式', input: chSel }),
        formField({ label: '备注（选填）', input: noteIn }),
        el('div', {
          className: 'form-tip',
          text: '选择个人支付宝/微信收款码后，系统在 5 分钟窗口内自动分配全站唯一的精确应付金额（防撞单），收银台每 2 秒自动检测付款状态，到账即刻自动充值余额。',
        }),
      ],
      onSubmit({ setError, close }) {
        const raw = amtIn.value.trim();
        if (!/^[0-9]{1,4}(\.[0-9]{1,2})?$/.test(raw)) { setError('请输入有效金额（最多两位小数）', amtIn); return false; }
        const amountCents = Math.round(parseFloat(raw) * 100);
        if (amountCents < 1 || amountCents > 200000) { setError('单次充值金额须在 ¥0.01 至 ¥2000.00 之间', amtIn); return false; }
        const channel = chSel.value;
        const note = noteIn.value.trim();
        close();
        setBusy(true, '正在锁定精确应付金额并打开收银台…');
        api('api/wallet/recharge', { method: 'POST', body: { amountCents, channel, note } })
          .then((data) => {
            setBusy(false);
            if (data.snapshot) {
              indexSnapshot(data.snapshot);
              renderShell();
            }
            if (data.payment) openPaymentQrDialog(data.payment);
            else showMessage('充值单已创建', data.message || '请前往钱包收银查看。');
          })
          .catch((err) => {
            setBusy(false);
            showMessage('充值单创建失败', err.message || '无法创建充值单');
          });
        return false;
      },
    });
  }

  function openPaymentQrDialog(po) {
    const pp = state.snapshot.personalPayStatus || {};
    const isPersonal = Boolean(po.personalQr || po.channel === 'ALIPAY_COUNTER' || po.channel === 'WECHAT_COUNTER');
    const isLiveAlipay = Boolean(po.qrCode && /^https?:\/\//i.test(po.qrCode));
    const hasUploadedPersonalQr = (po.channel === 'ALIPAY_COUNTER' && pp.hasAlipayQr)
      || (po.channel === 'WECHAT_COUNTER' && pp.hasWechatQr);
    const payCents = po.payableCents > 0 ? po.payableCents : po.amountCents;
    const payYuanPlain = (payCents / 100).toFixed(2);

    const qrBox = el('div', { className: 'pay-qr-box' });
    if (isPersonal && hasUploadedPersonalQr) {
      const sha = po.channel === 'ALIPAY_COUNTER' ? (pp.alipaySha || '') : (pp.wechatSha || '');
      const imgUrl = `api/pay/personal/qr?channel=${encodeURIComponent(po.channel)}&token=${encodeURIComponent(state.token)}&v=${encodeURIComponent(sha.slice(0, 10))}`;
      qrBox.appendChild(el('img', {
        className: 'cashier-qr-img',
        src: imgUrl,
        alt: `${po.channelLabel}个人收款码`,
      }));
    } else if (po.qrSvg) {
      qrBox.innerHTML = po.qrSvg;
    } else {
      qrBox.appendChild(el('span', { style: { fontSize: '12px', textAlign: 'center' }, text: po.qrCode || '无二维码载荷' }));
    }

    const countdownEl = el('span', { className: 'mono-num' });
    const liveStatusText = el('span', {
      text: isPersonal ? '正在等待付款到账（每 2 秒自动核验中…）' : '待支付/待确认',
    });
    const liveBar = el('div', { className: 'cashier-live-bar' },
      el('span', null, el('span', { className: 'cashier-live-dot' }), liveStatusText),
      countdownEl
    );
    const copyFeedback = el('div', { className: 'otp-status' });
    const stageWrap = el('div', { style: { display: 'flex', flexDirection: 'column', gap: '10px' } });

    const fmtSec = (sec) => {
      const s = Math.max(0, Math.floor(sec));
      const m = String(Math.floor(s / 60)).padStart(2, '0');
      const r = String(s % 60).padStart(2, '0');
      return `${m}:${r}`;
    };

    let remSec = Number.isFinite(po.remainingSeconds) ? po.remainingSeconds : 0;
    const updateCountdown = () => {
      if (!isPersonal || !po.expiresAt) {
        countdownEl.textContent = '';
        return;
      }
      countdownEl.textContent = remSec > 0 ? `剩余有效时间 ${fmtSec(remSec)}` : '订单已超时关闭';
    };
    updateCountdown();

    const notifyBtn = (po.pending && isPersonal) ? el('button', {
      type: 'button',
      className: 'btn btn-crimson',
      text: '我已扫码付款 · 加速通知核验',
      onClick: async () => {
        notifyBtn.disabled = true;
        copyFeedback.textContent = '正在向站长手机发送一键核验提醒…';
        try {
          const r = await api('api/pay/personal/notify-owner', {
            method: 'POST',
            body: { outTradeNo: po.outTradeNo },
          });
          copyFeedback.textContent = r.message || '已通知站长手机核验，确认后 2 秒内自动到账！';
        } catch (err) {
          copyFeedback.textContent = err.message || '通知发送失败，请稍候重试';
        } finally {
          setTimeout(() => { notifyBtn.disabled = false; }, 3500);
        }
      },
    }) : null;

    const btnBar = el('div', { className: 'photo-upload-bar' },
      notifyBtn,
      po.pending && po.channel === 'ALIPAY_SANDBOX' ? el('button', {
        type: 'button',
        className: 'btn btn-crimson',
        text: '我已支付 · 主动查单入账',
        onClick: () => {
          if (modalDialog.open) modalDialog.close();
          pollPaymentOrder(po);
        },
      }) : null,
      el('button', {
        type: 'button',
        className: 'btn',
        text: `复制应付金额 ¥${payYuanPlain}`,
        onClick: async () => {
          try {
            await navigator.clipboard.writeText(payYuanPlain);
            copyFeedback.textContent = `已复制精确应付金额：${payYuanPlain}`;
          } catch {
            copyFeedback.textContent = `应付金额：${payYuanPlain}`;
          }
        },
      }),
      el('button', {
        type: 'button',
        className: 'btn',
        text: '复制支付单号',
        onClick: async () => {
          try {
            await navigator.clipboard.writeText(po.outTradeNo);
            copyFeedback.textContent = `已复制支付单号：${po.outTradeNo}`;
          } catch {
            copyFeedback.textContent = po.outTradeNo;
          }
        },
      })
    );

    const amtHero = el('div', { className: 'cashier-amt-hero' },
      el('div', null,
        el('div', { style: { fontSize: '12.5px', fontWeight: '700' }, text: po.amountAdjusted ? `防撞单精确应付金额（实到账 ${yuan(po.amountCents)}）` : '请严格支付以下精确金额' }),
        po.amountAdjusted ? el('div', { style: { fontSize: '11.5px', marginTop: '2px' }, text: '为自动识别您的转账，请按此分位金额支付，系统仍按原额入账' }) : null
      ),
      el('div', { className: 'cashier-amt-num', text: yuan(payCents) })
    );

    const badgeText = isPersonal
      ? (hasUploadedPersonalQr ? `站长真实${po.channelLabel}码 · 自动核验` : `${po.channelLabel}（待管理员上传实码）`)
      : (isLiveAlipay ? '支付宝官方沙箱当面付 QR' : '柜台核验付款凭证 QR');

    const guideText = isPersonal
      ? (hasUploadedPersonalQr
        ? `请使用手机${po.channel === 'ALIPAY_COUNTER' ? '支付宝' : '微信'}扫描左侧站长收款码，严格输入金额 ¥${payYuanPlain} 完成付款；付款后可点击下方「我已扫码付款」加速推送站长手机，本窗口每 2 秒自动检测并在到账瞬间自动刷新余额。`
        : '管理员尚未上传该渠道的个人收款码图片（请由管理员进入「钱包收银 → 个人收款码配置」上传真实收款码），或出示当前单号由柜台核验入账。')
      : (isLiveAlipay
        ? '请打开「支付宝沙箱版」App 扫描左侧二维码付款；支付成功后可点击下方主动查单或等待异步回调入账。'
        : `当前为柜台核验模式：请向值班站员出示单号 ${po.outTradeNo} 完成线下支付，站员在「钱包收银」点击核验收款即刻幂等入账。`);

    stageWrap.appendChild(amtHero);
    if (po.pending && isPersonal) stageWrap.appendChild(liveBar);
    stageWrap.appendChild(el('div', { className: 'pay-qr-stage' },
      qrBox,
      el('div', { className: 'pay-qr-meta' },
        el('span', { className: 'pay-qr-badge', text: badgeText }),
        el('div', { text: guideText }),
        el('div', { className: 'qr-payload-code', text: `${po.outTradeNo} · 实付 ¥${payYuanPlain}` })
      )
    ));
    stageWrap.appendChild(btnBar);
    stageWrap.appendChild(copyFeedback);
    if (po.note) stageWrap.appendChild(el('div', { className: 'form-tip', text: po.note }));

    let pollTimer = null;
    let tickTimer = null;
    let pollBusy = false;
    const stopAllTimers = () => {
      if (pollTimer) { clearInterval(pollTimer); pollTimer = null; }
      if (tickTimer) { clearInterval(tickTimer); tickTimer = null; }
    };

    const showSettledState = (st) => {
      stopAllTimers();
      stageWrap.innerHTML = '';
      stageWrap.appendChild(el('div', { className: 'cashier-success-card' },
        el('div', { className: 'cashier-success-title', text: '✓ 支付成功！校园余额已自动到账' }),
        el('div', { style: { fontSize: '15px', fontWeight: '700' }, text: `本次入账 +${yuan(st.payment.amountCents)} · 当前可用余额 ${yuan(st.walletCents)}` }),
        el('div', { style: { fontSize: '12.5px' }, text: `支付单号 ${st.payment.outTradeNo} · ${st.payment.channelLabel} · 流水 ${st.payment.gatewayTradeNo || '已入账'}` })
      ));
      api('api/snapshot').then((snap) => {
        if (snap && snap.actor) {
          indexSnapshot(snap);
          renderShell();
        }
      }).catch(() => {});
    };

    if (po.pending) {
      tickTimer = setInterval(() => {
        if (!modalDialog.open) { stopAllTimers(); return; }
        if (remSec > 0) {
          remSec -= 1;
          updateCountdown();
        }
      }, 1000);

      pollTimer = setInterval(async () => {
        if (!modalDialog.open) { stopAllTimers(); return; }
        if (pollBusy) return;
        pollBusy = true;
        try {
          const st = await api(`api/pay/status?outTradeNo=${encodeURIComponent(po.outTradeNo)}`);
          if (Number.isFinite(st.remainingSeconds)) {
            remSec = st.remainingSeconds;
            updateCountdown();
          }
          if (st.paid) {
            showSettledState(st);
          } else if (st.expired || st.status === 'CANCELLED') {
            stopAllTimers();
            liveStatusText.textContent = '该笔订单已超时或被取消，请关闭窗口重新发起充值';
          }
        } catch {
          // 忽略瞬时网络抖动，下轮继续轮询
        } finally {
          pollBusy = false;
        }
      }, 2000);
    }

    openModal({
      title: `在线收银台 · ${po.outTradeNo}`,
      primaryText: '关闭',
      wide: true,
      bodyNodes: [
        detailRow('商户支付单号', po.outTradeNo),
        detailRow('业务类型 / 渠道', `${po.bizTypeLabel} · ${po.channelLabel}`),
        stageWrap,
      ],
      onSubmit({ close }) { stopAllTimers(); close(); return false; },
    });
    modalDialog.addEventListener('close', stopAllTimers, { once: true });
  }

  function openPersonalPayConfigDialog() {
    const cur = state.snapshot.personalPayStatus || {};
    const statusBox = el('div', { className: 'otp-status' });

    const buildQrUploadCard = (channel, label, hasQr, sha, updatedAt) => {
      const thumbBox = el('div', { className: 'personal-qr-thumb-box' });
      const renderThumb = (present, curSha) => {
        thumbBox.innerHTML = '';
        if (present) {
          thumbBox.appendChild(el('img', {
            src: `api/pay/personal/qr?channel=${encodeURIComponent(channel)}&token=${encodeURIComponent(state.token)}&v=${encodeURIComponent((curSha || String(Date.now())).slice(0, 12))}`,
            alt: `${label}预览`,
          }));
        } else {
          thumbBox.appendChild(el('span', { style: { fontSize: '12px', textAlign: 'center' }, text: `尚未上传${label}\n支持 PNG / JPG / WebP（≤1MB）` }));
        }
      };
      renderThumb(hasQr, sha);

      const fileIn = el('input', { type: 'file', accept: 'image/png,image/jpeg,image/webp', hidden: true });
      const uploadBtn = el('button', {
        type: 'button',
        className: 'btn btn-navy',
        text: hasQr ? `更换${label}` : `上传${label}`,
        onClick: () => fileIn.click(),
      });
      const delBtn = el('button', {
        type: 'button',
        className: 'btn',
        text: '清除',
        disabled: !hasQr,
        onClick: async () => {
          try {
            const res = await api('api/pay/personal/config', {
              method: 'POST',
              body: { action: 'delete_qr', channel },
            });
            if (res.snapshot) { indexSnapshot(res.snapshot); renderShell(); }
            renderThumb(false, '');
            delBtn.disabled = true;
            uploadBtn.textContent = `上传${label}`;
            statusBox.textContent = res.message || `已清除${label}`;
          } catch (err) {
            statusBox.textContent = err.message || '清除失败';
          }
        },
      });

      fileIn.addEventListener('change', () => {
        const f = fileIn.files && fileIn.files[0];
        if (!f) return;
        if (f.size > 1024 * 1024) {
          statusBox.textContent = '收款码图片不能超过 1 MB，请先裁剪压缩后再上传';
          fileIn.value = '';
          return;
        }
        const reader = new FileReader();
        reader.onload = async () => {
          try {
            statusBox.textContent = `正在校验并上传${label}…`;
            const res = await api('api/pay/personal/config', {
              method: 'POST',
              body: { action: 'upload_qr', channel, qrBase64: String(reader.result || '') },
            });
            if (res.snapshot) { indexSnapshot(res.snapshot); renderShell(); }
            const nextPp = state.snapshot.personalPayStatus || {};
            const nextSha = channel === 'ALIPAY_COUNTER' ? nextPp.alipaySha : nextPp.wechatSha;
            renderThumb(true, nextSha || String(Date.now()));
            delBtn.disabled = false;
            uploadBtn.textContent = `更换${label}`;
            statusBox.textContent = res.message || `${label}上传成功！`;
          } catch (err) {
            statusBox.textContent = err.message || '上传失败';
          } finally {
            fileIn.value = '';
          }
        };
        reader.readAsDataURL(f);
      });

      return el('div', { className: 'personal-qr-card' },
        el('div', { className: 'personal-qr-card-head' },
          el('span', { text: label }),
          el('span', { className: 'tag-seal ' + (hasQr ? 'is-blue' : 'is-yellow'), text: hasQr ? '已上传' : '未上传' })
        ),
        thumbBox,
        el('div', { style: { fontSize: '11.5px' }, text: updatedAt ? `更新于 ${updatedAt}` : '上传后学生端收银台立即生效' }),
        el('div', { className: 'photo-upload-bar' }, uploadBtn, delBtn, fileIn)
      );
    };

    const urlIn = el('input', { type: 'text', className: 'text-input', value: cur.callbackUrl || '', readOnly: true });
    const tokIn = el('input', { type: 'text', className: 'text-input', value: cur.callbackToken || '', readOnly: true });
    const emailIn = el('input', { id: 'ppOwnerEmail', type: 'email', className: 'text-input', value: cur.ownerEmail || '', placeholder: '接收一键放行邮件的站长邮箱（留空默认用系统 QQ 邮箱）' });
    const baseIn = el('input', { id: 'ppBaseUrl', type: 'url', className: 'text-input', value: cur.publicBaseUrl || 'https://39.107.82.193/express' });
    const expIn = el('input', { id: 'ppExpMin', type: 'number', min: 2, max: 30, className: 'text-input', value: String(cur.expireMinutes || 5) });
    const autoEmailChk = el('input', { type: 'checkbox', checked: Boolean(cur.autoEmailOnOrder) });
    const persistChk = el('input', { type: 'checkbox', checked: false });
    const simTextIn = el('input', { id: 'ppSimText', type: 'text', className: 'text-input', value: '支付宝收款到账0.01元', placeholder: '输入模拟收款通知文本，如：支付宝收款到账0.01元 / 微信支付收款19.99元' });

    const copyBtn = (label, getVal) => el('button', {
      type: 'button',
      className: 'btn',
      text: label,
      onClick: async () => {
        try {
          await navigator.clipboard.writeText(getVal());
          statusBox.textContent = `已复制：${label}`;
        } catch {
          statusBox.textContent = getVal();
        }
      },
    });

    const rotateBtn = el('button', {
      type: 'button',
      className: 'btn',
      text: '轮换新密钥',
      onClick: async () => {
        try {
          const res = await api('api/pay/personal/config', {
            method: 'POST',
            body: { action: 'rotate_token', persistLocal: persistChk.checked },
          });
          if (res.snapshot) {
            indexSnapshot(res.snapshot);
            tokIn.value = res.snapshot.personalPayStatus?.callbackToken || '';
            renderShell();
          }
          statusBox.textContent = res.message || '密钥已轮换';
        } catch (err) {
          statusBox.textContent = err.message || '轮换失败';
        }
      },
    });

    const simBtn = el('button', {
      type: 'button',
      className: 'btn btn-crimson',
      text: '触发模拟自动回调',
      onClick: async () => {
        try {
          statusBox.textContent = '正在执行自动回调验签与精确金额匹配…';
          const res = await api('api/pay/personal/test-callback', {
            method: 'POST',
            body: { text: simTextIn.value.trim() },
          });
          if (res.snapshot) { indexSnapshot(res.snapshot); renderShell(); }
          statusBox.textContent = res.message || '回调匹配入账成功！';
        } catch (err) {
          statusBox.textContent = err.message || '未匹配到有效待付单';
        }
      },
    });

    const recipeBox = el('div', { className: 'shortcut-recipe-box' },
      el('div', { style: { fontWeight: '800' }, text: 'iPhone 手机自动化 / 快捷指令 1 分钟接入说明（无须装第三方 App）' }),
      el('div', { text: '① 零配置方案（推荐）：学生扫码后点「我已扫码付款」，系统秒推带 10 分钟一次性 HMAC-SHA256 签名的卡片到你 iPhone QQ 邮箱，点一下按钮即可免登录秒入账，学生网页 2 秒自动跳支付成功。' }),
      el('div', { text: '② 全自动 / 桌面 1 键快捷指令：在 iPhone「快捷指令」新建「获取 URL 内容」（方法 POST、请求头 X-Callback-Token 填上方密钥、请求体 JSON 如下），挂到「收到银行动账信息」自动运行，或放到桌面一键输入金额触发：' }),
      el('pre', { text: `POST ${cur.callbackUrl || 'https://39.107.82.193/express/api/pay/personal/callback'}\nHeader: X-Callback-Token: <上方回调密钥>\nBody (JSON): {"text": "支付宝收款到账0.01元"}` })
    );

    openModal({
      title: '个人收款码与自动核验配置（支付宝 / 微信实码）',
      primaryText: '保存自动核验参数',
      cancelText: '关闭',
      wide: true,
      primaryAccent: true,
      bodyNodes: [
        el('div', { className: 'personal-qr-grid' },
          buildQrUploadCard('ALIPAY_COUNTER', '个人支付宝收款码', cur.hasAlipayQr, cur.alipaySha, cur.alipayUpdatedAt),
          buildQrUploadCard('WECHAT_COUNTER', '个人微信收款码', cur.hasWechatQr, cur.wechatSha, cur.wechatUpdatedAt)
        ),
        statusBox,
        el('div', { className: 'waive-box' },
          el('div', { style: { fontSize: '12.5px', fontWeight: '800' }, text: '自动核验回调与 iPhone 通知参数' }),
          formField({ label: '自动回调 Webhook 地址', input: urlIn }),
          formField({ label: '回调鉴权密钥（X-Callback-Token / HMAC-SHA256，绝不入库）', input: tokIn }),
          el('div', { className: 'photo-upload-bar' },
            copyBtn('复制回调地址', () => urlIn.value),
            copyBtn('复制回调密钥', () => tokIn.value),
            rotateBtn
          ),
          el('div', { className: 'form-grid-2' },
            formField({ label: '站长 iPhone 通知邮箱（QQ 邮箱）', input: emailIn }),
            formField({ label: '防撞单有效窗口（分钟，2–30）', input: expIn })
          ),
          formField({ label: '公网访问基址（用于生成站长手机一键放行链接）', input: baseIn }),
          el('label', { className: 'checkbox-row' }, autoEmailChk, el('span', { text: '学生发起个人扫码充值单时立即自动发邮件给站长（不勾选则由学生点「我已付款」触发）' })),
          el('label', { className: 'checkbox-row' }, persistChk, el('span', { text: '同步保存参数至本机私有配置（~/.campus-express-personal-pay.properties）' }))
        ),
        recipeBox,
        el('div', { className: 'waive-box' },
          el('div', { style: { fontSize: '12.5px', fontWeight: '800' }, text: '联调测试：模拟手机收到收款通知（真实走回调验签 + 金额匹配入账）' }),
          el('div', { className: 'form-grid-2' },
            formField({ label: '收款通知原文', input: simTextIn }),
            el('div', { style: { display: 'flex', alignItems: 'flex-end', paddingBottom: '2px' } }, simBtn)
          )
        ),
      ],
      onSubmit({ close }) {
        const expMin = parseInt(expIn.value, 10) || 5;
        close();
        runMutation('正在保存个人收款码自动核验参数…', () => api('api/pay/personal/config', {
          method: 'POST',
          body: {
            ownerEmail: emailIn.value.trim(),
            publicBaseUrl: baseIn.value.trim(),
            expireMinutes: expMin,
            autoEmailOnOrder: autoEmailChk.checked,
            persistLocal: persistChk.checked,
          },
        }));
        return false;
      },
    });
  }

  function openCounterTopUpDialog(preselect) {
    const dlId = 'topUpStudentList';
    const stuIn = el('input', { id: 'topUpStu', type: 'text', list: dlId, className: 'text-input', value: preselect ? preselect.id : '', placeholder: '输入学生学号或姓名（如 20250001）' });
    const amtIn = el('input', { id: 'topUpAmt', type: 'text', className: 'text-input', value: '50.00', placeholder: '充值金额（¥1.00 至 ¥2000.00）' });
    const chSel = buildCounterChannelSelect('topUpCh', 'WECHAT_COUNTER', false);
    const noteIn = el('input', { id: 'topUpNote', type: 'text', className: 'text-input', value: '柜台扫码收款充值', placeholder: '充值备注（选填，最多 160 字）' });

    openModal({
      title: '柜台为学生校园钱包充值',
      primaryText: '确认收款并入账',
      cancelText: '取消',
      primaryAccent: true,
      bodyNodes: [
        formField({ label: '收款学生（学号或姓名）', input: stuIn, required: true }),
        buildStudentDatalist(dlId),
        formField({ label: '充值金额（元）', input: amtIn, required: true }),
        formField({ label: '柜台收款渠道', input: chSel }),
        formField({ label: '充值备注（选填）', input: noteIn }),
        el('div', { className: 'form-tip', text: '确认后在写锁事务内原子增加学生校园余额、写入不可篡改 wallet_ledger 资金流水并向学生发送站内到账通知。' }),
      ],
      onSubmit({ setError, close }) {
        const stu = resolveActiveStudent(stuIn.value);
        if (!stu) { setError('请填写有效的活跃学生学号或唯一姓名', stuIn); return false; }
        const raw = amtIn.value.trim();
        if (!/^[0-9]{1,4}(\.[0-9]{1,2})?$/.test(raw)) { setError('请输入有效金额（最多两位小数）', amtIn); return false; }
        const amountCents = Math.round(parseFloat(raw) * 100);
        if (amountCents < 100 || amountCents > 200000) { setError('单次充值须在 ¥1.00 至 ¥2000.00 之间', amtIn); return false; }
        const channel = chSel.value;
        const note = noteIn.value.trim();
        close();
        runMutation('正在柜台入账充值…', () => api('api/wallet/topup', {
          method: 'POST',
          body: { studentId: stu.id, amountCents, channel, note },
        }));
        return false;
      },
    });
  }

  function openConfirmPaymentDialog(po) {
    const chSel = buildCounterChannelSelect('cfmPayCh', 'WECHAT_COUNTER', false);
    const noteIn = el('input', { id: 'cfmPayNote', type: 'text', className: 'text-input', value: '柜台核验实收无误', placeholder: '收款核验备注（选填，最多 160 字）' });
    openModal({
      title: `柜台核验收款确认 · ${po.outTradeNo}`,
      primaryText: '确认已收款并入账',
      cancelText: '取消',
      primaryAccent: true,
      bodyNodes: [
        detailRow('支付单号 / 学生', `${po.outTradeNo} · ${whoOf(po.studentId)}`),
        detailRow('业务类型 / 摘要', `${po.bizTypeLabel} · ${po.subject}`),
        highlightRow('待确认收款金额', yuan(po.amountCents)),
        formField({ label: '实际收款渠道', input: chSel }),
        formField({ label: '核验备注（选填）', input: noteIn }),
        el('div', { className: 'form-tip', text: '幂等防重：每笔待支付单仅可确认入账一次；确认后充值单立即入账校园余额，寄件单立即签发标准出站单号。' }),
      ],
      onSubmit({ close }) {
        const channel = chSel.value;
        const note = noteIn.value.trim();
        close();
        runMutation('正在核验并幂等入账…', () => api('api/pay/confirm', {
          method: 'POST',
          body: { outTradeNo: po.outTradeNo, channel, note },
        }));
        return false;
      },
    });
  }

  function openCancelPaymentDialog(po) {
    openModal({
      title: `取消待支付订单 · ${po.outTradeNo}`,
      primaryText: '确认取消',
      cancelText: '返回',
      bodyNodes: [
        detailRow('支付单号', po.outTradeNo),
        detailRow('金额 / 摘要', `${yuan(po.amountCents)} · ${po.subject}`),
      ],
      onSubmit({ close }) {
        close();
        runMutation('正在取消支付单…', () => api('api/pay/cancel', {
          method: 'POST',
          body: { outTradeNo: po.outTradeNo },
        }));
        return false;
      },
    });
  }

  function pollPaymentOrder(po) {
    runMutation('正在向支付宝官方沙箱主动查单…', () => api('api/pay/poll', {
      method: 'POST',
      body: { outTradeNo: po.outTradeNo },
    }));
  }

  function openWalletLedgerDialog(studentId) {
    const logs = (state.snapshot.walletLogs || [])
      .filter((r) => !studentId || r.studentId === studentId)
      .slice(0, 30);
    const listBox = el('div', { className: 'credit-log-list', style: { maxHeight: '340px' } });
    if (!logs.length) {
      listBox.appendChild(el('div', { className: 'credit-log-row', text: '暂无校园钱包资金变动流水。' }));
    } else {
      for (const r of logs) {
        const sign = r.deltaCents >= 0 ? `+${yuan(r.deltaCents)}` : `-${yuan(Math.abs(r.deltaCents))}`;
        listBox.appendChild(el('div', { className: 'credit-log-row' },
          el('span', { className: 'credit-delta ' + (r.deltaCents >= 0 ? 'is-pos' : 'is-neg'), style: { minWidth: '72px' }, text: sign }),
          el('span', { style: { flex: '1' }, text: `${studentId ? '' : `[${r.studentId}] `}${r.bizTypeLabel}（${r.channelLabel}）· ${r.note || r.refNo} → 余额 ${yuan(r.balanceAfter)}` }),
          el('span', { className: 'cell-num', style: { fontSize: '12px' }, text: shortDate(r.createdAt) })
        ));
      }
    }
    const nodes = [];
    if (studentId) {
      nodes.push(highlightRow('当前校园钱包可用余额', yuan(walletCentsOf(studentId))));
    }
    nodes.push(listBox);
    nodes.push(el('div', { className: 'form-tip', text: '所有充值、超期费余额扣款、寄件运费结算与退单退款均以分为单位整数记账并留存不可篡改流水。' }));
    openModal({
      title: studentId ? '我的校园钱包余额流水' : '全站校园钱包资金流水总账',
      primaryText: '关闭',
      wide: true,
      bodyNodes: nodes,
      onSubmit({ close }) { close(); return false; },
    });
  }

  function openAlipayConfigDialog() {
    const cur = state.snapshot.alipayStatus || {};
    const gwIn = el('input', { id: 'aliGw', type: 'text', className: 'text-input', value: cur.gatewayUrl || 'https://openapi-sandbox.dl.alipaydev.com/gateway.do' });
    const appIdIn = el('input', { id: 'aliAppId', type: 'text', className: 'text-input', value: cur.appId || '', placeholder: '支付宝开放平台沙箱 AppID（如 90210001xxxxxxxx）' });
    const notifyIn = el('input', { id: 'aliNotify', type: 'text', className: 'text-input', value: cur.notifyUrl || '', placeholder: '公网回调 URL（选填，如 https://你的域名/express/api/pay/alipay/notify）' });
    const privIn = el('textarea', {
      id: 'aliPriv',
      className: 'batch-textarea',
      style: { minHeight: '72px' },
      placeholder: cur.hasPrivateKey ? '已配置应用私钥（留空保持不变，输入新私钥则覆盖）' : '粘贴支付宝开放平台沙箱「应用私钥（PKCS8 RSA2）」',
    });
    const pubIn = el('textarea', {
      id: 'aliPub',
      className: 'batch-textarea',
      style: { minHeight: '72px' },
      placeholder: cur.hasPublicKey ? '已配置支付宝公钥（留空保持不变，输入新公钥则覆盖）' : '粘贴支付宝开放平台沙箱「支付宝公钥（RSA2 X509）」',
    });
    const sbChk = el('input', { type: 'checkbox', checked: cur.sandbox !== false });
    const persistChk = el('input', { type: 'checkbox', checked: false });

    openModal({
      title: '支付宝官方沙箱（纯 JDK RSA2）通道配置',
      primaryText: '保存通道配置',
      cancelText: '取消',
      wide: true,
      primaryAccent: true,
      bodyNodes: [
        detailRow('当前通道状态', cur.summary || '未配置'),
        formField({ label: '开放平台网关地址', input: gwIn, required: true }),
        el('div', { className: 'form-grid-2' },
          formField({ label: '应用 AppID', input: appIdIn }),
          formField({ label: '异步回调地址（选填）', input: notifyIn })
        ),
        formField({ label: '应用 RSA2 私钥（PKCS8，绝不落库/不回显）', input: privIn }),
        formField({ label: '支付宝 RSA2 公钥（X509，用于回调验签）', input: pubIn }),
        el('label', { className: 'checkbox-row' }, sbChk, el('span', { text: '沙箱测试环境（openapi-sandbox.dl.alipaydev.com）' })),
        el('label', { className: 'checkbox-row' }, persistChk, el('span', { text: '同步持久化至本机用户目录私有配置（~/.campus-express-alipay.properties，严禁提交仓库）' })),
        el('div', { className: 'form-tip', text: '个人开发者零营业执照即可在支付宝开放平台免费开通沙箱：复制 AppID、应用私钥（PKCS8）与支付宝公钥填入此处，即可使用「支付宝沙箱版」App 真实扫码付款并验签入账。' }),
      ],
      onSubmit({ setError, close }) {
        const gatewayUrl = gwIn.value.trim();
        if (!gatewayUrl) { setError('请填写支付宝开放平台网关地址', gwIn); return false; }
        close();
        runMutation('正在保存支付宝沙箱通道配置…', () => api('api/pay/alipay-config', {
          method: 'POST',
          body: {
            gatewayUrl,
            appId: appIdIn.value.trim(),
            notifyUrl: notifyIn.value.trim(),
            appPrivateKey: privIn.value.trim(),
            alipayPublicKey: pubIn.value.trim(),
            sandbox: sbChk.checked,
            persistLocal: persistChk.checked,
          },
        }));
        return false;
      },
    });
  }

  function openSendParcelSmsDialog(p, overdueDefault = false) {
    if (!p.waiting) {
      showMessage('操作提示', '仅支持为仍在库待取的包裹发送手机短信。');
      return;
    }
    const canOverridePhone = isAdmin();
    const owner = (state.snapshot.users || []).find((u) => u.id === p.studentId);
    const ownerPhone = (owner && owner.phone) || '';
    if (!canOverridePhone && !/^1[3-9][0-9]{9}$/.test(ownerPhone)) {
      showMessage('操作提示', '该收件学生尚未登记有效 11 位手机号，站员不可手填陌生号码；请提醒学生在「资料」中补充手机号或联系管理员处理。');
      return;
    }
    const smsSt = state.snapshot.smsStatus || {};
    const sceneSel = el('select', { id: 'smsParcelScene', className: 'select-input' },
      el('option', { value: 'ARRIVAL', text: '入库取件码短信（货位 + 6 位取件码）', selected: !overdueDefault }),
      el('option', { value: 'OVERDUE', text: '到期/超期催取短信（含当前预估费用）', selected: Boolean(overdueDefault) })
    );
    const phoneIn = canOverridePhone ? el('input', {
      id: 'smsParcelPhone',
      type: 'text',
      className: 'text-input',
      value: ownerPhone,
      placeholder: '11 位中国大陆手机号（管理员可临时改为本人手机号真机测试）',
      maxlength: '11',
    }) : null;
    openModal({
      title: `向收件人发送手机短信 · ${p.tracking}`,
      primaryText: '立即发送短信',
      cancelText: '取消',
      primaryAccent: true,
      bodyNodes: [
        detailRow('包裹 / 货位 / 取件码', `${p.tracking} · ${p.slotId} · ${p.code || '—'}`),
        detailRow('收件学生', whoOf(p.studentId)),
        detailRow('当前生效通道', `${smsSt.effectiveProviderLabel || '离线仿真手机收件箱'}（签名【${smsSt.signName || '郑州大学快递驿站'}】）`),
        formField({ label: '短信场景模板', input: sceneSel }),
        canOverridePhone
          ? formField({ label: '收件人 11 位手机号', input: phoneIn, required: true })
          : detailRow('收件人预留手机号', `${ownerPhone}（站员仅限向预留号码按模板重发）`),
        el('div', {
          className: 'form-tip',
          text: '外部短信 HTTP 请求严格执行在写锁之外；若已接入阿里云 SMS 或 Spug/HTTP 网关将真实送达该手机号，未配置密钥时自动投递至站内仿真手机收件箱并写入 sms_logs 审计台账。',
        }),
      ],
      onSubmit({ setError, close }) {
        let overridePhone = '';
        let displayPhone = ownerPhone;
        if (canOverridePhone) {
          overridePhone = phoneIn.value.trim();
          if (!/^1[3-9][0-9]{9}$/.test(overridePhone)) {
            setError('请输入有效的 11 位中国大陆手机号（以 1 开头）', phoneIn);
            return false;
          }
          displayPhone = overridePhone;
        }
        const scene = sceneSel.value;
        close();
        runMutation(`正在向 ${displayPhone} 发送手机短信…`, () => api('api/sms/parcel', {
          method: 'POST',
          body: { parcelId: p.id, phone: overridePhone, scene },
        }));
        return false;
      },
    });
  }

  function openSendCustomSmsDialog(preStudentId = '', prePhone = '') {
    const smsSt = state.snapshot.smsStatus || {};
    const students = (state.snapshot.users || []).filter((u) => u.role === 'STUDENT' && u.active);
    const stuSel = el('select', { id: 'smsCustomStu', className: 'select-input' },
      el('option', { value: '', text: '— 不关联学生（仅按下方手机号直发）—' }),
      ...students.map((u) => el('option', {
        value: u.id,
        text: `${u.name}（${u.id}${u.phone ? ` · ${u.phone}` : ' · 未填手机'}）`,
        selected: u.id === preStudentId,
      }))
    );
    const phoneIn = el('input', {
      id: 'smsCustomPhone',
      type: 'text',
      className: 'text-input',
      value: prePhone || '',
      placeholder: '11 位中国大陆手机号（选择学生后自动带出，也可直接输入）',
      maxlength: '11',
    });
    stuSel.addEventListener('change', () => {
      const picked = students.find((u) => u.id === stuSel.value);
      if (picked && picked.phone) phoneIn.value = picked.phone;
    });
    const bodyIn = el('textarea', {
      id: 'smsCustomBody',
      className: 'batch-textarea',
      style: { minHeight: '84px' },
      placeholder: '输入短信正文（最多 180 字，将自动补齐短信签名）',
    });
    bodyIn.value = '您好，您有快递包裹在郑州大学校园驿站待领取，请携带有效取件码或扫码凭证到站办理。';

    openModal({
      title: '向收件人发送自定义手机短信',
      primaryText: '发送短信',
      cancelText: '取消',
      primaryAccent: true,
      bodyNodes: [
        detailRow('当前短信通道', smsSt.summary || '离线仿真手机收件箱'),
        formField({ label: '选择收件学生（选填）', input: stuSel }),
        formField({ label: '收件人 11 位手机号', input: phoneIn, required: true }),
        formField({ label: '短信正文内容（最多 180 字）', input: bodyIn, required: true }),
        el('div', {
          className: 'form-tip',
          text: `系统将自动补充前缀签名【${smsSt.signName || '郑州大学快递驿站'}】；所有发送回执均记入 sms_logs 与操作日志。`,
        }),
      ],
      onSubmit({ setError, close }) {
        const phone = phoneIn.value.trim();
        const content = bodyIn.value.trim();
        if (!/^1[3-9][0-9]{9}$/.test(phone)) {
          setError('请输入有效的 11 位中国大陆手机号', phoneIn);
          return false;
        }
        if (!content || content.length > 180) {
          setError('短信正文不能为空且不能超过 180 个字符', bodyIn);
          return false;
        }
        const studentId = stuSel.value;
        close();
        runMutation(`正在向 ${phone} 发送短信…`, () => api('api/sms/custom', {
          method: 'POST',
          body: { studentId, phone, content },
        }));
        return false;
      },
    });
  }

  function openSmsConfigDialog() {
    const cur = state.snapshot.smsStatus || {};
    const provSel = el('select', { id: 'smsCfgProvider', className: 'select-input' },
      el('option', { value: 'SIMULATED', text: 'SIMULATED · 离线仿真手机收件箱（默认零门槛，免云密钥）', selected: (cur.provider || 'SIMULATED') === 'SIMULATED' }),
      el('option', { value: 'ALIYUN', text: 'ALIYUN · 阿里云 SMS（纯 JDK HMAC-SHA1 直连）', selected: cur.provider === 'ALIYUN' }),
      el('option', { value: 'HTTP_WEBHOOK', text: 'HTTP_WEBHOOK · 通用 HTTP / Spug 推送助手短信网关', selected: cur.provider === 'HTTP_WEBHOOK' })
    );
    const signIn = el('input', { id: 'smsCfgSign', type: 'text', className: 'text-input', value: cur.signName || '郑州大学快递驿站', placeholder: '如：恒创联众（号码认证赠送签名）或郑州大学快递驿站' });
    const aliEpIn = el('input', { id: 'smsCfgAliEp', type: 'text', className: 'text-input', value: cur.aliyunEndpoint || 'https://dypnsapi.aliyuncs.com' });
    const aliKeyIn = el('input', { id: 'smsCfgAliKey', type: 'text', className: 'text-input', value: cur.aliyunAccessKeyId || '', placeholder: '阿里云 AccessKeyId' });
    const aliSecIn = el('input', {
      id: 'smsCfgAliSec',
      type: 'password',
      className: 'text-input',
      placeholder: cur.hasAliyunSecret ? '已配置 AccessKeySecret（留空保持不变）' : '阿里云 AccessKeySecret（绝不落库/不回显）',
    });
    const aliTplIn = el('input', { id: 'smsCfgAliTpl', type: 'text', className: 'text-input', value: cur.aliyunTemplateCode || '', placeholder: '号码认证赠送模板 100001 或普通模板 SMS_154950909' });
    const hookUrlIn = el('input', { id: 'smsCfgHookUrl', type: 'text', className: 'text-input', value: cur.webhookUrl || '', placeholder: '如 https://push.spug.cc/send/<your_key> 或自定义 HTTP 短信地址' });
    const hookTokIn = el('input', {
      id: 'smsCfgHookTok',
      type: 'password',
      className: 'text-input',
      placeholder: cur.hasWebhookToken ? '已配置 Bearer Token（留空保持不变）' : '选填：Authorization Bearer Token',
    });
    const autoChk = el('input', { type: 'checkbox', checked: cur.autoOnReceive !== false });
    const persistChk = el('input', { type: 'checkbox', checked: false });
    const testPhoneIn = el('input', { id: 'smsCfgTestPhone', type: 'text', className: 'text-input', placeholder: '选填：11 位测试手机号（填写后可点下方按钮立即测发一条）', maxlength: '11' });

    const aliyunBox = el('div', { className: 'waive-box' },
      el('div', { style: { fontSize: '12.5px', fontWeight: '800' }, text: '阿里云 SMS 参数（纯 JDK HMAC-SHA1，无需第三方 SDK）' }),
      el('div', { className: 'form-grid-2' },
        formField({ label: 'AccessKeyId', input: aliKeyIn }),
        formField({ label: 'AccessKeySecret', input: aliSecIn })
      ),
      el('div', { className: 'form-grid-2' },
        formField({ label: '短信模板 Code', input: aliTplIn }),
        formField({ label: 'API 端点 URL', input: aliEpIn })
      )
    );

    const hookBox = el('div', { className: 'waive-box' },
      el('div', { style: { fontSize: '12.5px', fontWeight: '800' }, text: '通用 HTTP / Spug 推送助手短信网关参数' }),
      formField({ label: 'Webhook URL（支持 POST JSON 或 {phone}/{code}/{content} 占位符）', input: hookUrlIn }),
      formField({ label: '鉴权令牌 Bearer Token（选填）', input: hookTokIn })
    );

    const syncVisibility = () => {
      aliyunBox.hidden = provSel.value !== 'ALIYUN';
      hookBox.hidden = provSel.value !== 'HTTP_WEBHOOK';
    };
    provSel.addEventListener('change', syncVisibility);
    syncVisibility();

    const buildPayload = (sendTest) => ({
      provider: provSel.value,
      signName: signIn.value.trim() || '郑州大学快递驿站',
      aliyunEndpoint: aliEpIn.value.trim() || 'https://dysmsapi.aliyuncs.com',
      aliyunAccessKeyId: aliKeyIn.value.trim(),
      aliyunAccessKeySecret: aliSecIn.value.trim(),
      aliyunTemplateCode: aliTplIn.value.trim(),
      webhookUrl: hookUrlIn.value.trim(),
      webhookToken: hookTokIn.value.trim(),
      autoOnReceive: autoChk.checked,
      persistLocal: persistChk.checked,
      sendTest,
      testPhone: testPhoneIn.value.trim(),
    });

    const testBtn = el('button', {
      type: 'button',
      className: 'btn',
      text: '保存并发送测试短信',
      onClick: () => {
        const ph = testPhoneIn.value.trim();
        if (!/^1[3-9][0-9]{9}$/.test(ph)) {
          const errEl = document.getElementById('modalError');
          if (errEl) errEl.textContent = '请先在下方填写有效的 11 位测试手机号后再发送测试短信';
          testPhoneIn.focus();
          return;
        }
        if (modalDialog.open) modalDialog.close();
        runMutation(`正在保存配置并向 ${ph} 发送测试短信…`, () => api('api/sms/config', {
          method: 'POST',
          body: buildPayload(true),
        }));
      },
    });

    openModal({
      title: '多通道手机短信网关配置（纯 JDK 零 SDK）',
      primaryText: '保存网关配置',
      cancelText: '取消',
      wide: true,
      primaryAccent: true,
      bodyNodes: [
        detailRow('当前通道状态', cur.summary || '离线仿真手机收件箱'),
        el('div', { className: 'form-grid-2' },
          formField({ label: '短信运行通道', input: provSel, required: true }),
          formField({ label: '短信签名名称', input: signIn, required: true })
        ),
        aliyunBox,
        hookBox,
        el('label', { className: 'checkbox-row' }, autoChk, el('span', { text: '包裹入库上架（单件 / 批量）后自动向收件人手机号发送取件码短信' })),
        el('label', { className: 'checkbox-row' }, persistChk, el('span', { text: '同步持久化至本机用户目录私有配置（~/.campus-express-sms.properties，严禁提交仓库）' })),
        el('div', { className: 'form-grid-2' },
          formField({ label: '联调测试手机号（选填）', input: testPhoneIn }),
          el('div', { style: { display: 'flex', alignItems: 'flex-end', paddingBottom: '2px' } }, testBtn)
        ),
        el('div', {
          className: 'form-tip',
          text: '个人免营业执照真发推荐：① 阿里云「号码认证服务 · 短信认证」端点填 https://dypnsapi.aliyuncs.com、模板填 100001、签名填系统赠送签名，纯 JDK 自动走 SendSmsVerifyCode 给任意 11 位手机号下发 6 位取件码；② 也兼容阿里云普通 SendSms（dysmsapi）与 HTTP/Spug Webhook。密钥绝不入库、绝不提交仓库。',
        }),
      ],
      onSubmit({ setError, close }) {
        if (!signIn.value.trim()) { setError('请填写短信签名名称', signIn); return false; }
        close();
        runMutation('正在保存多通道短信网关配置…', () => api('api/sms/config', {
          method: 'POST',
          body: buildPayload(false),
        }));
        return false;
      },
    });
  }

  function openResetDemoDialog() {
    openModal({
      title: '重置演示数据库',
      primaryText: '确认重置',
      cancelText: '取消',
      bodyNodes: [
        el('div', {
          className: 'modal-message',
          text: '将清空本次演示期间新增或修改的所有记录，恢复初始 196 条包裹台账与全部默认账号密码。\n\n重置耗时约 8～12 秒，完成后需重新登录。',
        }),
      ],
      onSubmit({ close }) {
        close();
        runMutation('正在重置 196 条演示台账…', () => api('api/reset-demo', { method: 'POST', body: {} }));
        return false;
      },
    });
  }

  // ==================== Global Keyboard Shortcuts ====================
  document.addEventListener('keydown', (e) => {
    if (!state.snapshot || modalDialog.open || navDrawer.open) return;
    if (e.key === 'F5') {
      e.preventDefault();
      refreshSnapshot(false);
    } else if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'f') {
      if (state.activeTableCtx) {
        e.preventDefault();
        state.activeTableCtx.focusSearch();
      }
    } else if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'k') {
      if (!isStudent()) {
        e.preventDefault();
        openQuickCheckoutDialog();
      }
    }
  });

  // ==================== Boot ====================
  async function init() {
    if (state.token) {
      setBusy(true, '正在恢复会话…');
      try {
        const snap = await api('api/snapshot');
        indexSnapshot(snap);
        setBusy(false);
        renderShell();
        return;
      } catch {
        setBusy(false);
        state.token = '';
        sessionStorage.removeItem(STORAGE_TOKEN_KEY);
      }
    }
    renderLogin('');
  }

  init();
})();
