const sb = window.FloodWatchAuth.client;

function setLoginPasswordVisible(visible) {
  document.getElementById('adminPassword').type = visible ? 'text' : 'password';
  const toggle = document.getElementById('toggleLoginPassword');
  toggle.textContent = visible ? 'Hide' : 'Show';
  toggle.setAttribute('aria-label', visible ? 'Hide password' : 'Show password');
  toggle.setAttribute('aria-pressed', String(visible));
}
document.getElementById('toggleLoginPassword').addEventListener('click', () => {
  setLoginPasswordVisible(document.getElementById('adminPassword').type === 'password');
});

let currentTab = 'PENDING';
let selectedSeverity = 'ADVISORY';
let allReports = { PENDING: [], VERIFIED: [], DISMISSED: [], INVALID_IMAGE: [], INVALID_INFORMATION: [], WITHDRAWN: [], ARCHIVE: [], TRASH: [] };
let reportsRealtimeChannel = null;
let alertsRealtimeChannel = null;
let realtimeRefreshTimer = null;

// Theme preference is shared by the login and dashboard toggles.
const THEME_STORAGE_KEY = 'floodwatch-admin-theme';

function getActiveTheme() {
  return document.documentElement.dataset.theme === 'dark' ? 'dark' : 'light';
}

function syncThemeControls() {
  const isDark = getActiveTheme() === 'dark';
  const nextThemeLabel = isDark ? 'Switch to light mode' : 'Switch to dark mode';

  document.querySelectorAll('.theme-toggle').forEach(button => {
    button.setAttribute('aria-label', nextThemeLabel);
    button.title = nextThemeLabel;
    const label = button.querySelector('.theme-label');
    if (label) label.textContent = isDark ? 'Light mode' : 'Dark mode';
  });
}

function toggleTheme() {
  const nextTheme = getActiveTheme() === 'dark' ? 'light' : 'dark';
  document.documentElement.dataset.theme = nextTheme;
  try { localStorage.setItem(THEME_STORAGE_KEY, nextTheme); } catch (_) { /* storage may be unavailable */ }
  syncThemeControls();
}

// ── VERIFY MODAL ──────────────────────────────────────────────
let pendingVerifyId = null;

function openVerifyModal(id) {
  pendingVerifyId = id;
  document.getElementById('verifyModal').classList.add('open');
}

function closeVerifyModal() {
  pendingVerifyId = null;
  document.getElementById('verifyModal').classList.remove('open');
}

async function confirmVerify(category) {
  if (!pendingVerifyId) return;
  const id = pendingVerifyId;
  closeVerifyModal();

  const { error } = await sb.from('flood_reports')
    .update({ status: category })
    .eq('id', id);

  if (error) { showToast('Error: ' + error.message, 'error'); return; }

  const labels = {
    VERIFIED: '✅ Report verified!',
    DISMISSED: '❌ Report dismissed',
    INVALID_IMAGE: '🖼️ Marked as Invalid Image',
    INVALID_INFORMATION: '📋 Marked as Invalid Information'
  };
  showToast(labels[category] || 'Updated', 'success');
  loadAllReports();
}

// ── AUTH ──────────────────────────────────────────────────────
async function adminLogin() {
  const email = document.getElementById('adminEmail').value.trim();
  const password = document.getElementById('adminPassword').value;
  const status = document.getElementById('loginError');
  const button = document.getElementById('adminSignIn');
  status.textContent = '';
  if (!email || !password) {
    status.textContent = 'Please fill in all fields.';
    return;
  }
  button.disabled = true;
  button.textContent = 'Signing in...';
  try {
    const { error } = await sb.auth.signInWithPassword({ email, password });
    if (error) throw error;
    await enterAdminDashboard();
  } catch (error) {
    await sb.auth.signOut({ scope: 'local' }).catch(() => {});
    status.textContent = error.message || 'Unable to sign in. Please try again.';
  } finally {
    document.getElementById('adminPassword').value = '';
    setLoginPasswordVisible(false);
    button.disabled = false;
    button.textContent = 'Sign In';
  }
}

async function enterAdminDashboard() {
  const { data, error } = await sb.auth.getUser();
  if (error) throw error;
  if (!data.user?.email_confirmed_at || !await window.FloodWatchAuth.isAdmin()) {
    throw new Error('This account does not have admin access. Residents must use the mobile app. If setup is pending, reopen your setup link to activate your account.');
  }
  document.getElementById('adminEmailDisplay').textContent = data.user.email;
  await window.FloodWatchOfficials.refreshAccess();
  showDashboard();
}

async function logout() {
  clearReportImages();
  window.FloodWatchOfficials.clear();
  if (reportsRealtimeChannel) await sb.removeChannel(reportsRealtimeChannel);
  if (alertsRealtimeChannel) await sb.removeChannel(alertsRealtimeChannel);
  await sb.auth.signOut();
  location.reload();
}

function showDashboard() {
  document.getElementById('loginScreen').style.display = 'none';
  document.getElementById('dashboard').style.display = 'block';
  loadAllReports();
  loadActiveAlerts();
  alertHistory.refresh();
  setupRealtimeRefresh();
}

function setupRealtimeRefresh() {
  if (!reportsRealtimeChannel) {
    reportsRealtimeChannel = sb.channel('admin-report-refresh')
      .on('postgres_changes', { event: '*', schema: 'public', table: 'flood_reports' }, () => {
        clearTimeout(realtimeRefreshTimer);
        realtimeRefreshTimer = setTimeout(loadAllReports, 250);
      })
      .subscribe();
  }
  if (!alertsRealtimeChannel) {
    alertsRealtimeChannel = sb.channel('admin-alert-refresh')
      .on('postgres_changes', { event: '*', schema: 'public', table: 'flood_alerts' }, () => {
        loadActiveAlerts();
        alertHistory.refresh();
      })
      .subscribe();
  }
}

// ── REPORTS ───────────────────────────────────────────────────
async function loadAllReports() {
  const { data, error } = await sb
    .from('flood_reports')
    .select('*')
    .order('created_at', { ascending: false });

  if (error) { showToast('Error loading reports', 'error'); return; }

  const activeReports = data.filter(r => !r.deleted_at && !r.archived_at);
  allReports.PENDING             = activeReports.filter(r => normalizeStatus(r.status) === 'PENDING');
  allReports.VERIFIED            = activeReports.filter(r => normalizeStatus(r.status) === 'VERIFIED');
  allReports.DISMISSED           = activeReports.filter(r => normalizeStatus(r.status) === 'DISMISSED');
  allReports.INVALID_IMAGE       = activeReports.filter(r => normalizeStatus(r.status) === 'INVALID_IMAGE');
  allReports.INVALID_INFORMATION = activeReports.filter(r => normalizeStatus(r.status) === 'INVALID_INFORMATION');
  allReports.WITHDRAWN           = activeReports.filter(r => normalizeStatus(r.status) === 'WITHDRAWN');
  allReports.ARCHIVE             = data.filter(r => !r.deleted_at && Boolean(r.archived_at));
  allReports.TRASH               = data.filter(r => Boolean(r.deleted_at));

  const historyCount = allReports.DISMISSED.length + allReports.INVALID_IMAGE.length +
    allReports.INVALID_INFORMATION.length + allReports.WITHDRAWN.length;

  document.getElementById('statPending').textContent      = allReports.PENDING.length;
  document.getElementById('statVerified').textContent     = allReports.VERIFIED.length;
  document.getElementById('statHistory').textContent      = historyCount;
  document.getElementById('tabCountPending').textContent  = allReports.PENDING.length;
  document.getElementById('tabCountVerified').textContent = allReports.VERIFIED.length;
  document.getElementById('tabCountHistory').textContent  = historyCount;
  document.getElementById('tabCountArchive').textContent  = allReports.ARCHIVE.length;
  document.getElementById('tabCountTrash').textContent    = allReports.TRASH.length;

  renderReports(currentTab);
}

function renderReports(tab) {
  const list = document.getElementById('reportsList');
  clearReportImages();

  let reports;
  if (tab === 'HISTORY') {
    reports = [
      ...(allReports.DISMISSED || []),
      ...(allReports.INVALID_IMAGE || []),
      ...(allReports.INVALID_INFORMATION || []),
      ...(allReports.WITHDRAWN || [])
    ]
      .sort((a, b) => new Date(b.created_at) - new Date(a.created_at));
  } else if (tab === 'ARCHIVE') {
    reports = [...(allReports.ARCHIVE || [])]
      .sort((a, b) => new Date(b.archived_at) - new Date(a.archived_at));
  } else if (tab === 'TRASH') {
    reports = [...(allReports.TRASH || [])]
      .sort((a, b) => new Date(b.deleted_at) - new Date(a.deleted_at));
  } else {
    reports = allReports[tab] || [];
  }

  if (!reports.length) {
    const labels = { PENDING: 'pending', VERIFIED: 'verified', HISTORY: 'history', ARCHIVE: 'archived', TRASH: 'trashed' };
    list.innerHTML = `<div class="empty-state"><div class="icon" aria-hidden="true"><svg width="30" height="30" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.5" stroke-linejoin="round"><path d="M7 4h7l4 4v12H7zM14 4v5h4m-8 4h5m-5 3h5"/></svg></div><p>No ${labels[tab] || tab.toLowerCase()} reports</p>${tab === 'PENDING' ? '<small>New reports from residents will appear here for review.</small>' : ''}</div>`;
    return;
  }

  const statusBadgeClass = s => {
    if (s === 'VERIFIED')            return 'badge-verified';
    if (s === 'DISMISSED')           return 'badge-dismissed';
    if (s === 'INVALID_IMAGE')       return 'badge-invalid';
    if (s === 'INVALID_INFORMATION') return 'badge-invalid';
    if (s === 'WITHDRAWN')           return 'badge-dismissed';
    return 'badge-pending';
  };

  const statusLabel = s => {
    if (s === 'DISMISSED')           return '❌ Dismissed';
    if (s === 'INVALID_IMAGE')       return '🖼️ Invalid Image';
    if (s === 'INVALID_INFORMATION') return '📋 Invalid Info';
    if (s === 'WITHDRAWN')           return '↩ Withdrawn by reporter';
    return s;
  };

  list.innerHTML = reports.map(r => {
    const safeId = encodeURIComponent(String(r.id || ''));
    const safeImageUrl = sanitizeImageUrl(r.image_url);

    const severity = Math.min(Math.max(Number(r.severity) || 0, 0), 4);
    const hasWheelAnalysis = r.wheel_estimated_depth_cm != null;
    return `
  <div class="report-card">
    <div class="report-card-header">
      <div class="report-meta">
        <span class="badge ${tab === 'TRASH' ? 'badge-trash' : tab === 'ARCHIVE' ? 'badge-archive' : statusBadgeClass(normalizeStatus(r.status))}">${escapeHtml(tab === 'TRASH' ? `Trashed · ${statusLabel(normalizeStatus(r.status))}` : tab === 'ARCHIVE' ? `Archived · ${statusLabel(normalizeStatus(r.status))}` : statusLabel(normalizeStatus(r.status)))}</span>
        ${severity ? `<span class="severity-dot sev-${severity}"></span>` : ''}
      </div>
      <span class="report-date">${formatDate(tab === 'TRASH' ? r.deleted_at : tab === 'ARCHIVE' ? r.archived_at : r.created_at)}</span>
    </div>
    <div class="report-content">
      ${safeImageUrl || hasWheelAnalysis ? `<div class="report-media">
      ${safeImageUrl ? `
        <img class="report-thumb"
          data-photo="${escapeAttribute(safeImageUrl)}"
          alt="Report photo"
          referrerpolicy="no-referrer"
          onclick="if (this.hasAttribute('src')) openLightbox(this.src)"
          onerror="this.style.display='none'"/>
      ` : ''}
        ${hasWheelAnalysis ? `
          <div class="wheel-analysis-info">
            <strong>🛞 Wheel Analysis</strong>
            <span>Estimated depth: ${escapeHtml(Number(r.wheel_estimated_depth_cm).toFixed(1))} cm</span>
            ${r.wheel_submerged_percent != null ? `<span>Submerged: ${escapeHtml(Number(r.wheel_submerged_percent).toFixed(1))}%</span>` : ''}
            ${r.wheel_count != null ? `<span>Wheels found: ${escapeHtml(String(r.wheel_count))}</span>` : ''}
            ${r.wheel_confidence != null ? `<span>Confidence: ${escapeHtml((Number(r.wheel_confidence) * 100).toFixed(1))}%</span>` : ''}
            <small>Experimental estimate; verify actual conditions.</small>
          </div>
        ` : ''}
      </div>` : ''}
      <div class="report-info">
        <div class="report-flood-level">💧 ${escapeHtml(r.flood_level || 'Unknown Level')}</div>
        <div class="report-address">📍 ${escapeHtml(r.address || 'No address provided')}</div>
        ${r.description ? `<div class="report-description">${escapeHtml(r.description)}</div>` : ''}
      </div>
    </div>
    ${tab === 'PENDING' ? `
      <div class="report-actions">
        <button class="btn-verify" onclick="openVerifyModal(decodeURIComponent('${safeId}'))">✅ Verify / Categorize</button>
      </div>` : ''}
    ${tab === 'VERIFIED' ? `
      <div class="report-actions">
        <button class="btn-verify" onclick="updateReport(decodeURIComponent('${safeId}'), 'PENDING')">↩️ Unverify</button>
        <button class="btn-archive" onclick="archiveReport(decodeURIComponent('${safeId}'))">📦 Archive</button>
      </div>` : ''}
    ${tab === 'HISTORY' ? `
      <div class="report-actions">
        ${normalizeStatus(r.status) !== 'WITHDRAWN' ? `<button class="btn-verify" onclick="updateReport(decodeURIComponent('${safeId}'), 'PENDING')">↩️ Restore</button>` : ''}
        <button class="btn-archive" onclick="archiveReport(decodeURIComponent('${safeId}'))">📦 Archive</button>
        ${normalizeStatus(r.status) !== 'WITHDRAWN' ? `<button class="btn-dismiss" onclick="moveReportToTrash(decodeURIComponent('${safeId}'))">🗑️ Trash</button>` : ''}
      </div>` : ''}
    ${tab === 'ARCHIVE' ? `
      <div class="report-actions">
        <button class="btn-verify" onclick="unarchiveReport(decodeURIComponent('${safeId}'))">↩️ Unarchive</button>
        <button class="btn-dismiss" onclick="moveReportToTrash(decodeURIComponent('${safeId}'))">🗑️ Move to Trash</button>
      </div>` : ''}
    ${tab === 'TRASH' ? `
      <div class="report-actions">
        <button class="btn-verify" onclick="restoreTrashedReport(decodeURIComponent('${safeId}'))">↩️ Restore Report</button>
        <button class="btn-dismiss" onclick="permanentlyDeleteReport(decodeURIComponent('${safeId}'))">🗑️ Delete Permanently</button>
      </div>` : ''}
  </div>`;
  }).join('');
  loadReportImages(list);

}

async function updateReport(id, status) {
  const { error } = await sb.from('flood_reports').update({ status }).eq('id', id);
  if (error) { showToast('Error: ' + error.message, 'error'); return; }
  showToast('Updated!', 'success');
  loadAllReports();
}


function switchTab(status, el) {
  currentTab = status;
  document.querySelectorAll('.tab').forEach(t => t.classList.remove('active'));
  el.classList.add('active');
  renderReports(status);
}

async function moveReportToTrash(id) {
  if (!confirm('Move this report to Trash? Its image will be kept and the report can be restored later.')) return;
  const { data, error } = await sb.rpc('soft_delete_report', { p_report_id: id });
  if (error) { showToast('Error: ' + error.message, 'error'); return; }
  if (!data) { showToast('Report was already moved or could not be found.', 'error'); return; }
  showToast('🗑️ Report moved to Trash. Image kept.', 'success');
  loadAllReports();
}

async function restoreTrashedReport(id) {
  const { data, error } = await sb.rpc('restore_trashed_report', { p_report_id: id });
  if (error) { showToast('Error: ' + error.message, 'error'); return; }
  if (!data) { showToast('Report is not in Trash or could not be found.', 'error'); return; }
  showToast('↩️ Report and image restored!', 'success');
  loadAllReports();
}

async function archiveReport(id) {
  const { data, error } = await sb.rpc('archive_report', { p_report_id: id });
  if (error) { showToast('Error: ' + error.message, 'error'); return; }
  if (!data) { showToast('Report was already archived or could not be found.', 'error'); return; }
  showToast('📦 Report archived. Image kept.', 'success');
  loadAllReports();
}

async function unarchiveReport(id) {
  const { data, error } = await sb.rpc('unarchive_report', { p_report_id: id });
  if (error) { showToast('Error: ' + error.message, 'error'); return; }
  if (!data) { showToast('Report is not archived or could not be found.', 'error'); return; }
  showToast('↩️ Report returned from Archive.', 'success');
  loadAllReports();
}

async function permanentlyDeleteReport(id) {
  const confirmed = confirm(
    'Permanently delete this report record? This cannot be undone. Only reports already in Trash can be permanently deleted.'
  );
  if (!confirmed) return;

  const { data, error } = await sb.rpc('permanently_delete_trashed_report', { p_report_id: id });
  if (error) { showToast('Error: ' + error.message, 'error'); return; }
  if (!data) { showToast('Move the report to Trash before deleting it permanently.', 'error'); return; }
  showToast('🗑️ Report permanently deleted.', 'success');
  loadAllReports();
}

// ── ALERTS ────────────────────────────────────────────────────
// Alert workspace: use the same draft, server RPC and realtime channel in every view.
const levels = ['ADVISORY', 'WATCH', 'WARNING', 'CRITICAL'];
const byId = id => document.getElementById(id);
const manilaTime = new Intl.DateTimeFormat('en-US', {
  timeZone: 'Asia/Manila', month: 'short', day: 'numeric', hour: 'numeric', minute: '2-digit'
});
const formatTime = date => manilaTime.format(date);
const labelFor = level => level[0] + level.slice(1).toLowerCase();
const draftHours = () => Number(byId('alertExpiryHours').value);

function selectSeverity(sev, el) {
  selectedSeverity = sev;
  document.querySelectorAll('.sev-option').forEach(option => {
    option.classList.toggle('selected', option === el);
    option.setAttribute('aria-pressed', String(option === el));
  });
  updatePreview();
}

function updatePreview() {
  const title = byId('alertTitle').value;
  const message = byId('alertMessage').value;
  byId('titleCount').textContent = title.length + ' / 200';
  byId('messageCount').textContent = message.length.toLocaleString('en-US') + ' / 2,000';
  byId('notice').className = 'notice tone-' + levels.indexOf(selectedSeverity);
  byId('previewLevel').textContent = labelFor(selectedSeverity);
  byId('previewTitle').textContent = title.trim() || 'Your alert title';
  byId('previewText').textContent = message.trim() || 'Your message will appear here as you type.';
  byId('expiryHint').textContent = 'If posted now, expires ' + formatTime(Date.now() + draftHours()*3600000) + ' PHT';
}

function reviewDraft() {
  const title = byId('alertTitle').value.trim();
  const message = byId('alertMessage').value.trim();
  if (!title || !message) {
    byId(title ? 'alertMessage' : 'alertTitle').focus();
    showToast('Please fill in title and message', 'error');
    return;
  }
  byId('reviewTitle').textContent = title;
  byId('reviewText').textContent = message;
  byId('reviewLevel').textContent = labelFor(selectedSeverity) + ' · Expires after ' +
    byId('alertExpiryHours').selectedOptions[0].textContent;
  byId('confirmPost').showModal();
}

async function postAlert() {
  const dialog = byId('confirmPost');
  const btn = byId('reviewAlert');
  if (!dialog.open || btn.disabled) return;
  dialog.close();
  const title = byId('alertTitle').value.trim();
  const message = byId('alertMessage').value.trim();
  if (!title || !message) return;
  const controls = document.querySelectorAll('.alert-form :is(input,textarea,button,select)');
  controls.forEach(el => el.disabled = true);
  btn.setAttribute('aria-busy', 'true');
  try {
    const { error } = await sb.rpc('post_flood_alert_with_expiry', {
      p_title: title, p_message: message, p_severity: selectedSeverity, p_hours: draftHours()
    });
    if (error) throw error;
    showToast('Alert posted! Expires in ' + byId('alertExpiryHours').selectedOptions[0].textContent + '.', 'success');
    byId('alertTitle').value = '';
    byId('alertMessage').value = '';
    updatePreview();
    loadActiveAlerts();
  } catch (error) {
    showToast('Error: ' + error.message, 'error');
  } finally {
    controls.forEach(el => el.disabled = false);
    btn.removeAttribute('aria-busy');
  }
}

let alerts = [];
let alertStatus = 'loading';
let alertRequest = 0;
let expiryTimer;
const inDashboard = () => byId('dashboard').style.display === 'block';

async function loadActiveAlerts() {
  if (!inDashboard()) return;
  const request = ++alertRequest;
  try {
    const { data, error } = await sb.from('flood_alerts').select('*')
      .eq('is_active', true).gt('expires_at', new Date().toISOString())
      .order('created_at', { ascending: false });
    if (request !== alertRequest || !inDashboard()) return;
    if (error) throw error;
    alerts = data || [];
    alertStatus = 'ready';
  } catch {
    if (request !== alertRequest || !inDashboard()) return;
    alertStatus = 'error';
  }
  renderAlerts();
}

function updateTimers() {
  clearTimeout(expiryTimer);
  if (!inDashboard() || alertStatus !== 'ready') return;
  const now = Date.now();
  let delay = 30000;
  for (const a of alerts) {
    const left = Date.parse(a.expires_at) - now;
    if (left <= 0) return renderAlerts();
    delay = Math.min(delay, left, left < 60000 ? 1000 : 30000);
  }
  document.querySelectorAll('#activeAlertsList .time-left').forEach(row => {
    const end = Number(row.dataset.end);
    const total = end - Number(row.dataset.start);
    const remaining = Math.max(0, end - now);
    const minutes = Math.ceil(remaining / 60000);
    const label = remaining < 60000 ? Math.ceil(remaining / 1000) + 's' :
      (minutes >= 60 ? Math.floor(minutes/60) + 'h ' : '') + minutes%60 + 'm';
    row.querySelector('span').textContent = label + ' remaining';
    row.querySelector('progress').value = total > 0 ? Math.min(1, remaining / total) : 0;
  });
  if (alerts.length) expiryTimer = setTimeout(updateTimers, delay);
}

function renderAlerts() {
  if (!inDashboard()) return;
  const now = Date.now();
  alerts = alerts.filter(a => Date.parse(a.expires_at) > now && a.is_active !== false);
  const full = location.hash === '#published';
  const filter = full && byId('severityFilter').value;
  const term = full && byId('alertSearch').value.trim().toLowerCase();
  const shown = alerts.filter(a => (!filter || filter === a.severity) &&
    (!term || [a.title,a.message].some(value => String(value || '').toLowerCase().includes(term))));
  const list = byId('activeAlertsList');
  const ready = alertStatus === 'ready';
  byId('statAlerts').textContent = ready ? alerts.length : '—';
  levels.forEach((level,i) => {
    byId('count'+i).textContent = ready ? alerts.filter(a => a.severity === level).length : '—';
  });
  byId('matchCount').textContent = ready ? shown.length : '—';
  if (!ready || !shown.length) {
    list.replaceChildren();
    const status = document.createElement('div');
    status.className = 'alert-state';
    status.textContent = !ready ? (alertStatus === 'loading' ? 'Loading alerts…' : 'Could not load alerts.') :
      alerts.length ? 'No alerts match your filters.' : 'No active alerts';
    list.append(status);
    if (alertStatus === 'error' || (ready && alerts.length)) {
      const action = document.createElement('button');
      action.type = 'button';
      action.textContent = ready ? 'Clear filters' : 'Try again';
      action.onclick = ready ? () => {
        byId('severityFilter').value = byId('alertSearch').value = '';
        renderAlerts();
      } : loadActiveAlerts;
      status.append(action);
    }
  } else {
    list.innerHTML = shown.map(a => {
      const title = escapeHtml(a.title || 'Untitled alert');
      const level = a.severity || 'ADVISORY';
      const message = String(a.message || '');
      const start = Date.parse(a.created_at);
      const end = Date.parse(a.expires_at);
      return `<article class="alert-item tone-${levels.indexOf(level)}">
        <div class="alert-item-info">
          <span class="level">${escapeHtml(labelFor(level))}</span>
          <h3 class="title">${title}</h3>
          <p class="msg">${escapeHtml(!full && message.length > 80 ? message.slice(0,80)+'…' : message)}</p>
          ${full ? `<div class="timestamps"><span>Posted <b>${Number.isFinite(start) ? formatTime(start) : '—'}</b></span><span>Expires <b>${formatTime(end)}</b></span></div>` : ''}
        </div>
        ${full ? `<div class="time-left" data-start="${start}" data-end="${end}"><span></span><progress aria-label="Alert time remaining" max="1"></progress></div>` : ''}
        <button type="button" class="btn-deactivate" aria-label="Deactivate: ${escapeAttribute(a.title)}">Deactivate</button>
      </article>`;
    }).join('');
    list.querySelectorAll('.btn-deactivate').forEach((button,i) => {
      button.onclick = () => deactivateAlert(shown[i].id);
    });
  }
  updateTimers();
}

byId('alertSearch').addEventListener('input', renderAlerts);
byId('severityFilter').addEventListener('change', renderAlerts);
byId('reviewAlert').addEventListener('click', reviewDraft);
byId('cancelPost').addEventListener('click', () => byId('confirmPost').close());
byId('publishNow').addEventListener('click', postAlert);
document.querySelector('.alert-form').addEventListener('input', updatePreview);
window.addEventListener('hashchange', () => {
  byId('confirmPost').close();
  updatePreview();
  renderAlerts();
  alertHistory.refresh();
});
document.addEventListener('visibilitychange', () => {
  if (!document.hidden && inDashboard()) {
    updatePreview();
    updateTimers();
    alertHistory.refresh();
  }
});
updatePreview();
setInterval(() => { if (inDashboard() && location.hash === '#publish') updatePreview(); }, 30000);


async function deactivateAlert(id) {
  const { error } = await sb.from('flood_alerts').update({ is_active: false }).eq('id', id);
  if (error) { showToast('Error: ' + error.message, 'error'); return; }
  showToast('Alert deactivated', '');
  loadActiveAlerts();
  alertHistory.refresh();
}

// This view reads immutable snapshots. Never infer an end reason from an
// expiry date: old alerts may have been manually stopped before expiry.
const alertHistory = (() => {
  const reasons = { expired: 'Expired', manual: 'Manually deactivated', unknown: '—' };
  const buttons = [...document.querySelectorAll('.history-stats button')];
  const list = byId('historyRows');
  const status = byId('historyStatus');
  const search = byId('historySearch');
  const severity = byId('historySeverity');
  const date = byId('historyDate');
  const pageSize = 10;
  const dateTime = new Intl.DateTimeFormat('en-US', {
    timeZone:'Asia/Manila', year:'numeric', month:'short', day:'numeric', hour:'numeric', minute:'2-digit'
  });
  const dayKey = new Intl.DateTimeFormat('sv-SE', {
    timeZone:'Asia/Manila', year:'numeric', month:'2-digit', day:'2-digit'
  });
  const stamp = value => Number.isFinite(Date.parse(value)) ? dateTime.format(new Date(value)) : 'Not recorded';
  let rows = [], reason = '', page = 0, request = 0;

  function rowMarkup(row) {
    const key = Object.hasOwn(reasons, row.end_reason) ? row.end_reason : 'unknown';
    const level = levels.includes(row.severity) ? row.severity : null;
    return `<details data-event="${escapeAttribute(row.history_id)}">
      <summary class="history-grid">
        <strong>${escapeHtml(row.title || 'Untitled alert')}</strong>
        <span class="level tone-${levels.indexOf(level)}">${level ? labelFor(level) : '—'}</span>
        <span class="history-date" data-label="Posted">${stamp(row.created_at)}</span>
        <span class="history-reason ${key}">${reasons[key]}</span>
        <span class="history-date" data-label="Deactivated">${stamp(row.deactivated_at)}</span>
      </summary>
      <div class="history-body"><p>${escapeHtml(row.message || 'No message recorded.')}</p>
        <small>Scheduled expiry: ${stamp(row.expires_at)}</small>
      </div>
    </details>`;
  }

  function render() {
    const term = search.value.trim().toLowerCase();
    const matches = rows.filter(row =>
      (!term || [row.title,row.message].some(value => String(value || '').toLowerCase().includes(term))) &&
      (!severity.value || row.severity === severity.value) &&
      (!date.value || row.postedDay === date.value));
    for (const button of buttons) {
      const filter = button.dataset.reason;
      button.setAttribute('aria-pressed', String(reason === filter));
      button.querySelector('strong').textContent = filter ? matches.filter(r => r.end_reason === filter).length : matches.length;
    }
    const filtered = reason ? matches.filter(r => r.end_reason === reason) : matches;
    page = Math.max(0, Math.min(page, Math.ceil(filtered.length / pageSize) - 1));
    const start = page * pageSize;
    const visible = filtered.slice(start, start + pageSize);
    const expanded = new Set([...list.querySelectorAll('details[open]')].map(el => el.dataset.event));
    list.innerHTML = visible.map(rowMarkup).join('');
    for (const item of list.children) item.open = expanded.has(item.dataset.event);
    byId('historyPrev').disabled = page === 0;
    byId('historyNext').disabled = start + pageSize >= filtered.length;
    status.textContent = visible.length ? `${start+1}–${start+visible.length} of ${filtered.length} alerts`
      : rows.length ? 'No matching alerts. Try resetting the filters.' : 'No past alerts yet.';
  }

  function filter() {
    page = 0;
    render();
  }

  function clear() {
    request++;
    rows = [];
    search.value = severity.value = date.value = reason = '';
    filter();
  }

  async function refresh() {
    const current = ++request;
    if (!inDashboard() || location.hash !== '#alert-history') return;
    status.textContent = 'Loading history…';
    const result = [];
    try {
      // Cursor-based batches avoid skipping rows when new alerts end during a read.
      for (;;) {
        let query = sb.from('flood_alert_history')
          .select('history_id,title,message,severity,created_at,expires_at,deactivated_at,end_reason')
          .order('history_id', { ascending:false }).limit(200);
        if (result.length) query = query.lt('history_id', result[result.length-1].history_id);
        const { data, error } = await query;
        if (current !== request || !inDashboard()) return;
        if (error) throw error;
        result.push(...data);
        if (data.length < 200) break;
      }
      rows = result.map(row => ({...row, postedDay: Number.isFinite(Date.parse(row.created_at))
        ? dayKey.format(new Date(row.created_at)) : ''}));
      render();
    } catch {
      if (current !== request) return;
      status.textContent = rows.length ? 'Refresh failed. Showing previous results.' : 'Could not load alerts. Select Refresh history to try again.';
    }
  }

  for (const button of buttons) button.onclick = () => { reason = button.dataset.reason; filter(); };
  search.oninput = severity.onchange = date.onchange = filter;
  byId('clearHistoryFilters').onclick = () => {
    search.value = severity.value = date.value = reason = '';
    filter();
  };
  function movePage(step) {
    page += step;
    render();
    list.querySelector('summary')?.focus({preventScroll:true});
    list.scrollIntoView({block:'start'});
  }
  byId('historyPrev').onclick = () => movePage(-1);
  byId('historyNext').onclick = () => movePage(1);
  byId('refreshHistory').onclick = refresh;
  return { clear, refresh };
})();

// ── LIGHTBOX ──────────────────────────────────────────────────
function openLightbox(url) {
  const lightbox = document.getElementById('lightbox');
  const img      = document.getElementById('lightboxImg');

  img.style.opacity = '0';
  img.style.transform = 'scale(0.95)';
  img.src = '';
  lightbox.classList.add('open');

  const newImg = new Image();
  newImg.onload = () => {
    img.src = url;
    requestAnimationFrame(() => {
      img.style.transition = 'opacity 0.3s ease, transform 0.3s ease';
      img.style.opacity = '1';
      img.style.transform = 'scale(1)';
    });
  };
  newImg.onerror = () => {
    img.src = url;
    img.style.opacity = '1';
    img.style.transform = 'scale(1)';
  };
  newImg.src = url;
}

function closeLightbox() {
  const lightbox = document.getElementById('lightbox');
  const img      = document.getElementById('lightboxImg');

  img.style.transition = 'opacity 0.2s ease, transform 0.2s ease';
  img.style.opacity = '0';
  img.style.transform = 'scale(0.95)';

  setTimeout(() => {
    lightbox.classList.remove('open');
    img.src = '';
    img.style.transition = '';
    img.style.opacity = '0';
    img.style.transform = 'scale(0.95)';
  }, 200);
}

// ── UTILS ─────────────────────────────────────────────────────
function formatDate(str) {
  if (!str) return '';
  const date = new Date(str);
  if (Number.isNaN(date.getTime())) return '';
  return date.toLocaleDateString('en-PH', {
    month: 'short', day: 'numeric', year: 'numeric'
  });
}

function normalizeStatus(value) {
  return String(value || 'PENDING').trim().toUpperCase();
}

function escapeHtml(value) {
  return String(value ?? '')
    .replaceAll('&', '&amp;')
    .replaceAll('<', '&lt;')
    .replaceAll('>', '&gt;')
    .replaceAll('"', '&quot;')
    .replaceAll("'", '&#039;');
}

function escapeAttribute(value) {
  return escapeHtml(value).replaceAll('`', '&#096;');
}

// Keep the database URL as a stable reference, not a public download.
// Only request storage keys from the configured project. No tokens in DOM.
let reportObserver;
const reportBlobs = new Set();
let reportGeneration = 0;
function clearReportImages() {
  reportGeneration++;
  if (document.getElementById('lightbox')?.classList.contains('open') &&
      document.getElementById('dashboard').style.display === 'none') closeLightbox();
  reportObserver?.disconnect();
  for (const url of reportBlobs) URL.revokeObjectURL(url);
  reportBlobs.clear();
}

function sanitizeImageUrl(value) {
  if (!value) return '';
  try {
    const url = new URL(String(value));
    if (url.origin !== new URL(sb.supabaseUrl).origin || url.username || url.password) return '';
    const prefix = '/storage/v1/object/public/flood-reports/';
    if (!url.pathname.startsWith(prefix)) return '';
    const key = url.pathname.slice(prefix.length);
    return /^[a-zA-Z0-9_-]+\/[a-zA-Z0-9_-]+[.][a-zA-Z0-9]+$/.test(key) ? key : '';
  } catch (_) { return ''; }
}

async function showReportImage(img, generation) {
  const key = img.dataset.photo;
  if (generation !== reportGeneration || !img.isConnected) return;
  try {
    const { data, error } = await sb.storage.from('flood-reports').download(key);
    if (generation !== reportGeneration || !img.isConnected) return;
    if (error || !data) throw new Error('Unavailable');
    const url = URL.createObjectURL(data);
    reportBlobs.add(url);
    img.src = url;
  } catch (_) {
    img.alt = 'Photo unavailable. Refresh to retry.';
  }
}

function loadReportImages(list) {
  const generation = reportGeneration;
  if ('IntersectionObserver' in window) {
    reportObserver = new IntersectionObserver((entries, observer) => {
      for (const entry of entries) if (entry.isIntersecting) {
        observer.unobserve(entry.target);
        showReportImage(entry.target, generation);
      }
    }, {rootMargin: '240px'});
  }
  for (const img of list.querySelectorAll('img[data-photo]')) {
    if (reportObserver) reportObserver.observe(img);
    else showReportImage(img, generation);
  }
}

function showToast(msg, type) {
  const t = document.getElementById('toast');
  t.textContent = msg;
  t.className = `toast ${type} show`;
  setTimeout(() => t.className = 'toast', 3000);
}

// ── INIT ──────────────────────────────────────────────────────
// All restored sessions are re-checked against the database, never an email list.
async function initializeAdminLogin() {
  try {
    const { data, error } = await sb.auth.getSession();
    if (error) throw error;
    if (data.session) await enterAdminDashboard();
  } catch (error) {
    await sb.auth.signOut({ scope: 'local' }).catch(() => {});
    document.getElementById('loginError').textContent = error.message;
  }
  const { data, error } = await sb.rpc('admin_registration_open');
  document.getElementById('createAdminAccount').hidden = !error && data === false;
}

document.addEventListener('DOMContentLoaded', () => {
  syncThemeControls();
  initializeAdminLogin();

  // RLS revokes writes immediately. Recheck visible sessions to also remove
  // stale dashboard/management UI after deactivation or role transfer.
  let checkingAccess = false;
  async function recheckAccess() {
    if (checkingAccess || document.getElementById('dashboard').style.display !== 'block') return;
    checkingAccess = true;
    try {
      if (!await window.FloodWatchAuth.isAdmin()) throw new Error('Admin access is no longer active. Contact your Main Admin.');
      await window.FloodWatchOfficials.refreshAccess();
    } catch (error) {
      window.FloodWatchOfficials.clear();
      document.getElementById('dashboard').style.display = 'none';
      document.getElementById('loginScreen').style.display = 'flex';
      clearReportImages();
      document.getElementById('reportsList').replaceChildren();
      ++alertRequest;
      clearTimeout(expiryTimer);
      alerts = [];
      alertStatus = 'loading';
      alertHistory.clear();
      byId('confirmPost').close();
      document.getElementById('activeAlertsList').replaceChildren();
      document.getElementById('loginError').textContent = error.message;
    } finally { checkingAccess = false; }
  }
  window.addEventListener('focus', recheckAccess);
  setInterval(recheckAccess, 60000);

  document.getElementById('adminPassword').addEventListener('keydown', e => {
    if (e.key === 'Enter') adminLogin();
  });

  document.addEventListener('keydown', e => {
    if (e.key === 'Escape') closeLightbox();
  });
});
