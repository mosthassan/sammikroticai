(() => {
  'use strict';

  const state = {
    authenticated: false,
    username: '',
    csrfToken: '',
    filter: 'all',
    search: '',
    overview: null,
    sse: null,
    pollTimer: null,
    countdownTimer: null,
    busyRouters: new Set(),
    ttlDraft: new Map(),
    serverClockOffsetMs: 0,
  };

  const el = {
    loginView: document.getElementById('login-view'),
    loginForm: document.getElementById('login-form'),
    loginUser: document.getElementById('login-username'),
    loginPass: document.getElementById('login-password'),
    loginError: document.getElementById('login-error'),
    loginSubmit: document.getElementById('login-submit'),
    togglePass: document.getElementById('toggle-password'),

    dashView: document.getElementById('dashboard-view'),
    livePill: document.getElementById('live-indicator'),
    liveText: document.getElementById('live-indicator-text'),
    lastUpdated: document.getElementById('last-updated'),
    btnProbeAll: document.getElementById('btn-probe-all'),
    btnRefreshSvc: document.getElementById('btn-refresh-services'),
    btnLogout: document.getElementById('btn-logout'),

    vpsHost: document.getElementById('vps-hostname'),
    vpsLoad: document.getElementById('vps-load'),
    vpsRamPct: document.getElementById('vps-ram-pct'),
    vpsRamBar: document.getElementById('vps-ram-bar'),
    vpsRamDetail: document.getElementById('vps-ram-detail'),
    vpsUptime: document.getElementById('vps-uptime'),
    vpsTunnels: document.getElementById('vps-tunnels'),
    servicesGrid: document.getElementById('services-grid'),
    externalLinks: document.getElementById('external-links'),

    kpiTotal: document.getElementById('kpi-total'),
    kpiProtoSplit: document.getElementById('kpi-proto-split'),
    kpiOpen: document.getElementById('kpi-open'),
    kpiIssues: document.getElementById('kpi-issues'),
    kpiBridges: document.getElementById('kpi-bridges'),

    searchInput: document.getElementById('search-input'),
    filterChips: document.getElementById('filter-chips'),
    fcAll: document.getElementById('fc-all'),
    fcOpen: document.getElementById('fc-open'),
    fcBridge: document.getElementById('fc-bridge'),
    fcWg: document.getElementById('fc-wg'),
    fcSstp: document.getElementById('fc-sstp'),
    fcIssue: document.getElementById('fc-issue'),

    tbody: document.getElementById('routers-tbody'),
    cards: document.getElementById('routers-cards'),
    emptyState: document.getElementById('empty-state'),
    emptyText: document.getElementById('empty-state-text'),
    toasts: document.getElementById('toast-container'),
  };

  function escapeHtml(raw) {
    return String(raw ?? '')
      .replace(/&/g, '&amp;')
      .replace(/</g, '&lt;')
      .replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;')
      .replace(/'/g, '&#39;');
  }

  function showToast(message, type = 'info') {
    const node = document.createElement('div');
    node.className = `toast ${type}`;
    node.textContent = message;
    el.toasts.appendChild(node);
    window.setTimeout(() => {
      node.style.opacity = '0';
      node.style.transition = 'opacity 0.2s ease';
      window.setTimeout(() => node.remove(), 220);
    }, 3400);
  }

  async function apiRequest(url, options = {}) {
    const headers = Object.assign({}, options.headers || {});
    const method = (options.method || 'GET').toUpperCase();
    if (options.body !== undefined && !headers['Content-Type']) {
      headers['Content-Type'] = 'application/json';
    }
    if (method !== 'GET' && method !== 'HEAD' && state.csrfToken) {
      headers['X-Ops-CSRF'] = state.csrfToken;
    }

    const res = await fetch(url, Object.assign({ credentials: 'same-origin' }, options, { headers }));
    let data = null;
    try {
      data = await res.json();
    } catch (_) {
      data = null;
    }

    if (res.status === 401 && url !== '/ops/api/login' && url !== '/ops/api/me') {
      handleSessionExpired();
      throw new Error((data && data.error) || 'انتهت الجلسة، يرجى إعادة تسجيل الدخول.');
    }
    if (!res.ok) {
      throw new Error((data && data.error) || `خطأ في الخادم (${res.status})`);
    }
    return data;
  }

  function handleSessionExpired() {
    disconnectLiveUpdates();
    state.authenticated = false;
    state.csrfToken = '';
    state.overview = null;
    el.dashView.classList.add('hidden');
    el.loginView.classList.remove('hidden');
  }

  function setButtonLoading(btn, isLoading) {
    if (!btn) return;
    btn.disabled = isLoading;
    const spinner = btn.querySelector('.spinner');
    if (spinner) spinner.classList.toggle('hidden', !isLoading);
  }

  function setLiveStatus(mode, text) {
    el.livePill.className = `status-pill status-${mode}`;
    el.liveText.textContent = text;
  }

  function formatTimeClock(epochMs) {
    if (!epochMs) return '--:--:--';
    const d = new Date(epochMs);
    return d.toLocaleTimeString('en-GB', { hour12: false });
  }

  function formatUptime(sec) {
    if (!sec || sec <= 0) return 'غير متاح';
    const days = Math.floor(sec / 86400);
    const hours = Math.floor((sec % 86400) / 3600);
    const mins = Math.floor((sec % 3600) / 60);
    if (days > 0) return `${days} يوم · ${hours} س`;
    if (hours > 0) return `${hours} س · ${mins} د`;
    return `${mins} دقيقة`;
  }

  function formatAge(sec) {
    if (sec === undefined || sec === null || sec < 0) return 'لا توجد مصافحة';
    if (sec < 60) return `منذ ${sec} ث`;
    const mins = Math.floor(sec / 60);
    if (mins < 60) return `منذ ${mins} د`;
    const hours = Math.floor(mins / 60);
    return `منذ ${hours} س`;
  }

  function formatRemaining(expiresAtMs) {
    if (!expiresAtMs) return '';
    const nowMs = Date.now() + state.serverClockOffsetMs;
    const diffSec = Math.max(0, Math.floor((expiresAtMs - nowMs) / 1000));
    const mins = Math.floor(diffSec / 60);
    const secs = diffSec % 60;
    return `${String(mins).padStart(2, '0')}:${String(secs).padStart(2, '0')}`;
  }

  function copyToClipboard(text, label) {
    if (navigator.clipboard && navigator.clipboard.writeText) {
      navigator.clipboard.writeText(text).then(() => {
        showToast(`تم نسخ ${label}: ${text}`, 'success');
      }).catch(() => fallbackCopy(text, label));
    } else {
      fallbackCopy(text, label);
    }
  }

  function fallbackCopy(text, label) {
    const ta = document.createElement('textarea');
    ta.value = text;
    ta.setAttribute('readonly', '');
    ta.style.position = 'fixed';
    ta.style.opacity = '0';
    document.body.appendChild(ta);
    ta.select();
    try {
      document.execCommand('copy');
      showToast(`تم نسخ ${label}: ${text}`, 'success');
    } catch (_) {
      showToast('تعذر النسخ تلقائياً، يرجى النسخ يدوياً.', 'error');
    } finally {
      ta.remove();
    }
  }

  function portBadgeHtml(portObj) {
    const status = (portObj && portObj.status) || 'unknown';
    const lat = portObj && portObj.latencyMs ? ` · ${portObj.latencyMs}ms` : '';
    const title = portObj && portObj.error ? ` title="${escapeHtml(portObj.error)}"` : '';
    switch (status) {
      case 'open':
        return `<span class="port-badge port-open"${title}><span class="dot dot-emerald"></span>مفتوح${escapeHtml(lat)}</span>`;
      case 'timeout':
        return `<span class="port-badge port-timeout"${title}><span class="dot dot-amber"></span>مهلة منتهية</span>`;
      case 'refused':
        return `<span class="port-badge port-refused"${title}><span class="dot dot-rose"></span>مغلق</span>`;
      case 'offline':
        return `<span class="port-badge port-offline"${title}><span class="dot dot-muted"></span>غير متصل</span>`;
      default:
        return `<span class="port-badge port-unknown"><span class="dot dot-muted"></span>بانتظار الفحص</span>`;
    }
  }

  function shortApiHtml(apiObj) {
    const st = (apiObj && apiObj.status) || 'unknown';
    if (st === 'open') {
      return `<span>API 8728: <strong style="color:var(--emerald)">مفتوح</strong> (${escapeHtml(apiObj.latencyMs || 1)}ms)</span>`;
    }
    if (st === 'timeout') {
      return `<span>API 8728: <strong style="color:var(--amber)">مهلة</strong></span>`;
    }
    if (st === 'refused') {
      return `<span>API 8728: <strong style="color:var(--rose)">مغلق</strong></span>`;
    }
    if (st === 'offline') {
      return `<span>API 8728: غير متصل</span>`;
    }
    return `<span>API 8728: -</span>`;
  }

  function bridgeCellHtml(r) {
    const wb = r.winboxSession;
    if (!wb) {
      const selectedTtl = state.ttlDraft.get(r.routerId) || 60;
      const busy = state.busyRouters.has(r.routerId);
      return `
        <div class="bridge-box">
          <span class="mono-text">لا يوجد جسر نشط</span>
          <div class="open-bridge-inline">
            <select class="ttl-select" data-ttl-for="${escapeHtml(r.routerId)}" aria-label="مدة الجسر">
              <option value="30"${selectedTtl === 30 ? ' selected' : ''}>30 د</option>
              <option value="60"${selectedTtl === 60 ? ' selected' : ''}>60 د</option>
              <option value="120"${selectedTtl === 120 ? ' selected' : ''}>120 د</option>
            </select>
            <button type="button" class="btn btn-cyan btn-xs" data-action="open-wb" data-id="${escapeHtml(r.routerId)}"${busy ? ' disabled' : ''}>
              فتح جسر WinBox
            </button>
          </div>
        </div>
      `;
    }

    let lockHtml = '';
    if (!wb.firstIpLockEnabled) {
      lockHtml = `<span class="lock-pill lock-off">⚠ قفل IP الأول معطّل</span>`;
    } else if (wb.lockedClientIp) {
      lockHtml = `<span class="lock-pill lock-bound" dir="ltr">🔒 ${escapeHtml(wb.lockedClientIp)}</span>`;
    } else {
      lockHtml = `<span class="lock-pill lock-armed">🔓 بانتظار أول IP</span>`;
    }

    const activeConns = Number(wb.activeClientConns || 0);
    const maxConns = Number(wb.maxConcurrentConns || 3);
    const remain = formatRemaining(wb.expiresAtEpochMs);

    return `
      <div class="bridge-box">
        <div class="bridge-addr-row">
          <span class="bridge-addr">${escapeHtml(wb.winboxAddress)}</span>
        </div>
        ${lockHtml}
        <div class="sub-meta">
          <span>متبقي: <strong class="mono-text js-countdown" data-exp="${escapeHtml(wb.expiresAtEpochMs)}" dir="ltr">${escapeHtml(remain)}</strong></span>
          <span>·</span>
          <span>اتصالات: <strong class="mono-text" dir="ltr">${activeConns}/${maxConns}</strong></span>
        </div>
      </div>
    `;
  }

  function actionsHtml(r) {
    const busy = state.busyRouters.has(r.routerId);
    const dis = busy ? ' disabled' : '';
    const idAttr = escapeHtml(r.routerId);
    const parts = [
      `<button type="button" class="btn btn-ghost btn-xs" data-action="probe" data-id="${idAttr}"${dis}>${busy ? 'جارٍ...' : 'فحص 8291'}</button>`,
    ];

    if (r.winboxSession) {
      const wb = r.winboxSession;
      parts.push(
        `<button type="button" class="btn btn-cyan btn-xs" data-action="copy-wb" data-addr="${escapeHtml(wb.winboxAddress)}">نسخ العنوان</button>`
      );
      parts.push(
        `<button type="button" class="btn btn-amber btn-xs" data-action="reset-lock" data-id="${idAttr}"${dis}>فك القفل</button>`
      );
      if (wb.firstIpLockEnabled) {
        parts.push(
          `<button type="button" class="btn btn-ghost btn-xs" data-action="toggle-lock" data-enabled="false" data-id="${idAttr}"${dis}>تعطيل القفل</button>`
        );
      } else {
        parts.push(
          `<button type="button" class="btn btn-emerald btn-xs" data-action="toggle-lock" data-enabled="true" data-id="${idAttr}"${dis}>تفعيل القفل</button>`
        );
      }
      parts.push(
        `<button type="button" class="btn btn-danger-ghost btn-xs" data-action="close-wb" data-id="${idAttr}"${dis}>إغلاق</button>`
      );
    }

    return `<div class="actions-stack">${parts.join('')}</div>`;
  }

  function renderHealth(health) {
    if (!health) return;
    const vps = health.vps || {};
    el.vpsHost.textContent = vps.hostname || 'VPS';
    el.vpsLoad.textContent = `${Number(vps.load1 || 0).toFixed(2)} / ${Number(vps.load5 || 0).toFixed(2)}`;

    const pct = Math.max(0, Math.min(100, Number(vps.memUsedPct || 0)));
    el.vpsRamPct.textContent = vps.memTotalMb ? `${pct}%` : 'N/A';
    el.vpsRamBar.style.width = `${pct}%`;
    el.vpsRamBar.classList.toggle('warn', pct >= 85);
    el.vpsRamDetail.textContent = vps.memTotalMb ? `${vps.memUsedMb} MB / ${vps.memTotalMb} MB` : 'Linux /proc غير متاح';

    el.vpsUptime.textContent = formatUptime(vps.uptimeSec);
    el.vpsTunnels.textContent = `${vps.activeTunnels || 0} WS · ${vps.activeWinbox || 0} WB`;

    const services = Array.isArray(health.services) ? health.services : [];
    el.servicesGrid.innerHTML = services.map((s) => {
      const cls = s.status === 'up' ? 'up' : (s.status === 'down' ? 'down' : '');
      const dotCls = s.status === 'up' ? 'dot-emerald' : (s.status === 'down' ? 'dot-rose' : 'dot-muted');
      const meta = s.status === 'up'
        ? (s.latencyMs ? `${s.latencyMs}ms` : (s.detail || 'OK'))
        : (s.detail || s.status);
      return `
        <div class="service-pill ${cls}" title="${escapeHtml(s.target || '')}">
          <span class="dot ${dotCls}"></span>
          <span class="service-name">${escapeHtml(s.label || s.id)}</span>
          <span class="service-meta" dir="ltr">${escapeHtml(meta)}</span>
        </div>
      `;
    }).join('');

    const links = Array.isArray(health.externalLinks) ? health.externalLinks : [];
    el.externalLinks.innerHTML = links.map((lnk) => `
      <a class="ext-link" href="${escapeHtml(lnk.url)}" target="_blank" rel="noopener noreferrer">
        <span>${escapeHtml(lnk.label)}</span>
        <span aria-hidden="true">↗</span>
      </a>
    `).join('');
  }

  function applyFilter(routers) {
    const q = state.search.trim().toLowerCase();
    return routers.filter((r) => {
      const proto = String(r.protocol || '').toUpperCase();
      const wbStatus = (r.winboxPort && r.winboxPort.status) || 'unknown';
      const hasBridge = !!r.winboxSession;

      if (state.filter === 'open' && wbStatus !== 'open') return false;
      if (state.filter === 'bridge' && !hasBridge) return false;
      if (state.filter === 'wg' && proto !== 'WIREGUARD') return false;
      if (state.filter === 'sstp' && proto !== 'SSTP') return false;
      if (state.filter === 'issue' && wbStatus !== 'timeout' && wbStatus !== 'refused' && wbStatus !== 'offline') return false;

      if (!q) return true;
      const haystack = [
        r.routerName,
        r.routerId,
        r.ownerUid,
        r.tunnelIp,
        r.protocol,
        wbStatus,
        r.winboxSession ? r.winboxSession.winboxAddress : '',
        r.winboxSession ? String(r.winboxSession.port) : '',
        r.winboxSession ? r.winboxSession.lockedClientIp : '',
      ].join(' ').toLowerCase();
      return haystack.includes(q);
    });
  }

  function renderRouters() {
    if (!state.overview) return;
    const all = Array.isArray(state.overview.routers) ? state.overview.routers : [];
    const summary = state.overview.summary || {};

    el.kpiTotal.textContent = summary.totalRouters || 0;
    el.kpiProtoSplit.textContent = `${summary.wireGuardCount || 0} WG · ${summary.sstpCount || 0} SSTP`;
    el.kpiOpen.textContent = summary.winboxOpen || 0;
    el.kpiIssues.textContent = summary.offlineOrErr || 0;
    el.kpiBridges.textContent = summary.activeWinbox || 0;

    el.fcAll.textContent = all.length;
    el.fcOpen.textContent = summary.winboxOpen || 0;
    el.fcBridge.textContent = summary.activeWinbox || 0;
    el.fcWg.textContent = summary.wireGuardCount || 0;
    el.fcSstp.textContent = summary.sstpCount || 0;
    el.fcIssue.textContent = summary.offlineOrErr || 0;

    const filtered = applyFilter(all);
    if (filtered.length === 0) {
      el.tbody.innerHTML = '';
      el.cards.innerHTML = '';
      el.emptyState.classList.remove('hidden');
      el.emptyText.textContent = all.length === 0
        ? 'لا توجد راوترات مقترنة على السيرفر حالياً.'
        : 'لا توجد راوترات مطابقة للبحث أو الفلتر المحدد.';
      return;
    }
    el.emptyState.classList.add('hidden');

    el.tbody.innerHTML = filtered.map((r) => {
      const name = r.routerName || 'راوتر بدون اسم';
      const isWG = String(r.protocol || '').toUpperCase() === 'WIREGUARD';
      const protoBadge = isWG
        ? '<span class="badge badge-wg">WireGuard</span>'
        : '<span class="badge badge-sstp">SSTP</span>';
      const wsBadge = r.hasActiveWs ? '<span class="badge badge-ws">WS نشط</span>' : '';
      const wgMeta = isWG
        ? `<div class="sub-meta"><span>المصافحة: ${escapeHtml(formatAge(r.wgHandshakeAgeSec))}</span></div>`
        : '';

      return `
        <tr>
          <td>
            <div class="router-name">${escapeHtml(name)} ${wsBadge}</div>
            <div class="router-id-row">
              <span class="mono-text" dir="ltr">${escapeHtml(r.routerId)}</span>
              <button type="button" class="btn btn-ghost btn-xs" data-action="copy-id" data-id="${escapeHtml(r.routerId)}" title="نسخ معرّف الراوتر">نسخ</button>
            </div>
          </td>
          <td>
            <div>${protoBadge}</div>
            <div class="sub-meta"><span class="mono-text" dir="ltr">${escapeHtml(r.tunnelIp)}</span></div>
            ${wgMeta}
          </td>
          <td>
            ${portBadgeHtml(r.winboxPort)}
            <div class="sub-meta">${shortApiHtml(r.apiPort)}</div>
          </td>
          <td>${bridgeCellHtml(r)}</td>
          <td>${actionsHtml(r)}</td>
        </tr>
      `;
    }).join('');

    el.cards.innerHTML = filtered.map((r) => {
      const name = r.routerName || 'راوتر بدون اسم';
      const isWG = String(r.protocol || '').toUpperCase() === 'WIREGUARD';
      const protoBadge = isWG
        ? '<span class="badge badge-wg">WireGuard</span>'
        : '<span class="badge badge-sstp">SSTP</span>';
      const wsBadge = r.hasActiveWs ? '<span class="badge badge-ws">WS نشط</span>' : '';

      return `
        <article class="router-mobile-card">
          <div class="mc-head">
            <div>
              <div class="router-name">${escapeHtml(name)} ${wsBadge}</div>
              <span class="mono-text" dir="ltr">${escapeHtml(r.routerId)}</span>
            </div>
            ${protoBadge}
          </div>
          <div class="mc-grid">
            <div>
              <span class="mc-label">عنوان النفق</span>
              <span class="mono-text" dir="ltr">${escapeHtml(r.tunnelIp)}</span>
            </div>
            <div>
              <span class="mc-label">منفذ WinBox 8291</span>
              ${portBadgeHtml(r.winboxPort)}
            </div>
          </div>
          <div>
            <span class="mc-label">جسر WinBox وقفل IP الأول</span>
            ${bridgeCellHtml(r)}
          </div>
          ${actionsHtml(r)}
        </article>
      `;
    }).join('');
  }

  function applyOverview(data) {
    if (!data) return;
    state.overview = data;
    if (data.serverTimeEpochMs) {
      state.serverClockOffsetMs = data.serverTimeEpochMs - Date.now();
    }
    el.lastUpdated.textContent = formatTimeClock(data.serverTimeEpochMs || Date.now());
    renderHealth(data.health);
    renderRouters();
  }

  async function loadOverview() {
    try {
      const data = await apiRequest('/ops/api/overview');
      applyOverview(data);
    } catch (err) {
      showToast(err.message || 'تعذر تحميل البيانات.', 'error');
    }
  }

  async function refreshServicesOnly() {
    setButtonLoading(el.btnRefreshSvc, true);
    try {
      const health = await apiRequest('/ops/api/services');
      if (state.overview) state.overview.health = health;
      renderHealth(health);
      showToast('تم تحديث حالة خدمات السيرفر.', 'success');
    } catch (err) {
      showToast(err.message || 'تعذر تحديث حالة الخدمات.', 'error');
    } finally {
      setButtonLoading(el.btnRefreshSvc, false);
    }
  }

  function connectLiveUpdates() {
    disconnectLiveUpdates();
    setLiveStatus('connecting', 'جارٍ الاتصال...');

    if (typeof EventSource !== 'undefined') {
      const es = new EventSource('/ops/api/stream', { withCredentials: true });
      state.sse = es;

      es.addEventListener('overview', (evt) => {
        setLiveStatus('live', 'بث حي (SSE)');
        try {
          applyOverview(JSON.parse(evt.data));
        } catch (_) {}
      });

      es.onopen = () => {
        setLiveStatus('live', 'بث حي (SSE)');
      };

      es.onerror = () => {
        setLiveStatus('offline', 'إعادة الاتصال...');
      };
    } else {
      setLiveStatus('connecting', 'تحديث تلقائي');
      state.pollTimer = window.setInterval(loadOverview, 15000);
    }

    state.countdownTimer = window.setInterval(() => {
      document.querySelectorAll('.js-countdown').forEach((node) => {
        const exp = Number(node.dataset.exp || 0);
        if (exp > 0) node.textContent = formatRemaining(exp);
      });
    }, 1000);
  }

  function disconnectLiveUpdates() {
    if (state.sse) {
      state.sse.close();
      state.sse = null;
    }
    if (state.pollTimer) {
      window.clearInterval(state.pollTimer);
      state.pollTimer = null;
    }
    if (state.countdownTimer) {
      window.clearInterval(state.countdownTimer);
      state.countdownTimer = null;
    }
  }

  function enterDashboard(sessionData) {
    state.authenticated = true;
    state.username = sessionData.username || '';
    state.csrfToken = sessionData.csrfToken || '';
    el.loginView.classList.add('hidden');
    el.dashView.classList.remove('hidden');
    loadOverview();
    connectLiveUpdates();
  }

  async function withRouterBusy(routerId, fn) {
    if (state.busyRouters.has(routerId)) return;
    state.busyRouters.add(routerId);
    renderRouters();
    try {
      await fn();
    } finally {
      state.busyRouters.delete(routerId);
      renderRouters();
    }
  }

  async function handleActionClick(evt) {
    const btn = evt.target.closest('button[data-action]');
    if (!btn) return;
    const action = btn.dataset.action;
    const routerId = btn.dataset.id || '';

    if (action === 'copy-wb') {
      copyToClipboard(btn.dataset.addr || '', 'عنوان WinBox');
      return;
    }
    if (action === 'copy-id') {
      copyToClipboard(routerId, 'معرّف الراوتر');
      return;
    }

    if (action === 'probe') {
      await withRouterBusy(routerId, async () => {
        try {
          const updated = await apiRequest(`/ops/api/routers/${encodeURIComponent(routerId)}/probe`, { method: 'POST' });
          if (state.overview && Array.isArray(state.overview.routers)) {
            const idx = state.overview.routers.findIndex((x) => x.routerId === routerId);
            if (idx >= 0) state.overview.routers[idx] = updated;
          }
          const st = (updated.winboxPort && updated.winboxPort.status) || 'unknown';
          if (st === 'open') {
            showToast(`منفذ 8291 مفتوح (${updated.winboxPort.latencyMs || 1}ms)`, 'success');
          } else if (st === 'timeout') {
            showToast(`منفذ 8291: انتهت المهلة (Timed Out)`, 'info');
          } else if (st === 'refused') {
            showToast(`منفذ 8291: مغلق (Connection Refused)`, 'error');
          } else {
            showToast(`الراوتر غير متصل بالنفق حالياً`, 'error');
          }
        } catch (err) {
          showToast(err.message || 'فشل فحص الراوتر.', 'error');
        }
      });
      return;
    }

    if (action === 'open-wb') {
      const ttlMinutes = state.ttlDraft.get(routerId) || 60;
      await withRouterBusy(routerId, async () => {
        try {
          const wb = await apiRequest(`/ops/api/routers/${encodeURIComponent(routerId)}/winbox/open`, {
            method: 'POST',
            body: JSON.stringify({ ttlMinutes }),
          });
          showToast(`تم فتح جسر WinBox: ${wb.winboxAddress}`, 'success');
          await loadOverview();
        } catch (err) {
          showToast(err.message || 'تعذر فتح جسر WinBox.', 'error');
        }
      });
      return;
    }

    if (action === 'reset-lock') {
      await withRouterBusy(routerId, async () => {
        try {
          await apiRequest(`/ops/api/routers/${encodeURIComponent(routerId)}/winbox/reset-lock`, { method: 'POST' });
          showToast('تم فك قفل الـ IP الأول وإعادة تفعيله لأول اتصال جديد.', 'success');
          await loadOverview();
        } catch (err) {
          showToast(err.message || 'تعذر فك القفل.', 'error');
        }
      });
      return;
    }

    if (action === 'toggle-lock') {
      const enabled = btn.dataset.enabled === 'true';
      await withRouterBusy(routerId, async () => {
        try {
          await apiRequest(`/ops/api/routers/${encodeURIComponent(routerId)}/winbox/toggle-lock`, {
            method: 'POST',
            body: JSON.stringify({ enabled }),
          });
          showToast(enabled ? 'تمت إعادة تفعيل قفل الـ IP الأول.' : 'تم تعطيل قفل الـ IP الأول مؤقتاً.', 'success');
          await loadOverview();
        } catch (err) {
          showToast(err.message || 'تعذر تغيير حالة القفل.', 'error');
        }
      });
      return;
    }

    if (action === 'close-wb') {
      await withRouterBusy(routerId, async () => {
        try {
          await apiRequest(`/ops/api/routers/${encodeURIComponent(routerId)}/winbox`, { method: 'DELETE' });
          showToast('تم إغلاق جسر WinBox.', 'info');
          await loadOverview();
        } catch (err) {
          showToast(err.message || 'تعذر إغلاق جسر WinBox.', 'error');
        }
      });
    }
  }

  function handleTtlChange(evt) {
    const sel = evt.target.closest('select[data-ttl-for]');
    if (!sel) return;
    const routerId = sel.dataset.ttlFor;
    const val = Number(sel.value || 60);
    state.ttlDraft.set(routerId, val);
  }

  function bindEvents() {
    el.togglePass.addEventListener('click', () => {
      const isPass = el.loginPass.type === 'password';
      el.loginPass.type = isPass ? 'text' : 'password';
    });

    el.loginForm.addEventListener('submit', async (evt) => {
      evt.preventDefault();
      el.loginError.classList.add('hidden');
      const username = el.loginUser.value.trim();
      const password = el.loginPass.value;
      if (!username || !password) {
        el.loginError.textContent = 'يرجى إدخال اسم المستخدم وكلمة المرور.';
        el.loginError.classList.remove('hidden');
        return;
      }

      setButtonLoading(el.loginSubmit, true);
      try {
        const res = await apiRequest('/ops/api/login', {
          method: 'POST',
          body: JSON.stringify({ username, password }),
        });
        el.loginPass.value = '';
        enterDashboard(res);
      } catch (err) {
        el.loginError.textContent = err.message || 'فشل تسجيل الدخول.';
        el.loginError.classList.remove('hidden');
      } finally {
        setButtonLoading(el.loginSubmit, false);
      }
    });

    el.btnLogout.addEventListener('click', async () => {
      try {
        await apiRequest('/ops/api/logout', { method: 'POST' });
      } catch (_) {}
      handleSessionExpired();
    });

    el.btnProbeAll.addEventListener('click', async () => {
      setButtonLoading(el.btnProbeAll, true);
      try {
        const data = await apiRequest('/ops/api/routers/probe-all', { method: 'POST' });
        applyOverview(data);
        showToast('اكتمل فحص جميع الراوترات.', 'success');
      } catch (err) {
        showToast(err.message || 'فشل الفحص الجماعي.', 'error');
      } finally {
        setButtonLoading(el.btnProbeAll, false);
      }
    });

    el.btnRefreshSvc.addEventListener('click', refreshServicesOnly);

    el.searchInput.addEventListener('input', () => {
      state.search = el.searchInput.value;
      renderRouters();
    });

    el.filterChips.addEventListener('click', (evt) => {
      const chip = evt.target.closest('button[data-filter]');
      if (!chip) return;
      state.filter = chip.dataset.filter || 'all';
      el.filterChips.querySelectorAll('.chip').forEach((c) => c.classList.toggle('active', c === chip));
      renderRouters();
    });

    el.tbody.addEventListener('click', handleActionClick);
    el.cards.addEventListener('click', handleActionClick);
    el.tbody.addEventListener('change', handleTtlChange);
    el.cards.addEventListener('change', handleTtlChange);
  }

  async function bootstrap() {
    bindEvents();
    try {
      const me = await apiRequest('/ops/api/me');
      if (me && me.authenticated) {
        enterDashboard(me);
        return;
      }
    } catch (_) {
      // Not authenticated yet; stay on login screen.
    }
    el.loginView.classList.remove('hidden');
    el.loginUser.focus();
  }

  bootstrap();
})();
