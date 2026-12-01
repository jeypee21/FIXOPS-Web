const $ = (s) => document.querySelector(s);
const esc = (v) => String(v ?? '').replace(/[&<>"']/g, c => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
const money = (v) => '₱' + Number(v || 0).toLocaleString('en-PH', {minimumFractionDigits: 2, maximumFractionDigits: 2});
const day = (v) => String(v ?? '').slice(0, 10);
const STATUSES = ['Pending', 'In Progress', 'Completed'];
let editingId = null;

async function api(url, opt = {}) {
    const res = await fetch(url, {headers: {'Content-Type': 'application/json'}, ...opt});
    const data = await res.json().catch(() => ({}));
    if (res.status === 401 && !url.includes('/api/login')) { location.href = 'login.html'; throw new Error('Please log in'); }
    if (!res.ok) throw new Error(data.error || 'Something went wrong');
    return data;
}
function toast(msg, isErr) {
    const t = $('#toast');
    t.textContent = msg;
    t.className = 'toast show' + (isErr ? ' err' : '');
    setTimeout(() => t.className = 'toast', 2600);
}
const badge = (s) => `<span class="badge ${esc(s)}">${esc(s)}</span>`;

/* ---------- NAV ---------- */
const TITLES = {dashboard: 'Dashboard', customers: 'Customers', repairs: 'Repairs'};
function showPage(p) {
    document.querySelectorAll('.page').forEach(e => e.classList.toggle('active', e.id === p));
    document.querySelectorAll('.nav').forEach(b => b.classList.toggle('active', b.dataset.page === p));
    $('#pageTitle').textContent = TITLES[p];
    if (p === 'dashboard') loadDashboard();
    if (p === 'customers') loadCustomers();
    if (p === 'repairs') { loadRepairs(); loadCustomerOptions(); }
}
document.querySelectorAll('.nav').forEach(b => b.onclick = () => showPage(b.dataset.page));

/* ---------- DASHBOARD ---------- */
async function loadDashboard() {
    try {
        const d = await api('/api/dashboard');
        const items = [
            ['Customers', d.customers, '#22e1ff'], ['Repairs', d.repairs, '#ff2e97'],
            ['Pending', d.pending, '#ffb020'], ['In Progress', d.inProgress, '#7a5cff'],
            ['Completed', d.completed, '#39ff88'], ['Total Cost', money(d.totalCost), '#22e1ff']
        ];
        $('#cards').innerHTML = items.map(i =>
            `<div class="card" style="--c:${i[2]}"><div class="t">${i[0]}</div><div class="v">${esc(i[1])}</div></div>`).join('');
        $('#recentBody').innerHTML = d.recent.length ? d.recent.map(r =>
                `<tr><td>${r.repair_id}</td><td>${esc(r.customer_name)}</td><td>${esc(r.device_type)}</td><td>${badge(r.repair_status)}</td><td>${money(r.repair_cost)}</td></tr>`).join('')
            : '<tr><td colspan="5" class="empty">No repairs yet</td></tr>';
    } catch (e) { toast(e.message, true); }
}

/* ---------- CUSTOMERS ---------- */
async function loadCustomers() {
    try {
        const rows = await api('/api/customers?search=' + encodeURIComponent($('#custSearch').value));
        $('#custBody').innerHTML = rows.length ? rows.map(c =>
                `<tr><td>${c.customer_id}</td><td>${esc(c.customer_name)}</td><td>${esc(c.phone)}</td><td>${esc(c.address)}</td>
       <td><button class="btn sm" data-id="${c.customer_id}" data-name="${esc(c.customer_name)}" data-phone="${esc(c.phone)}" data-address="${esc(c.address)}" onclick="editCustomer(this)">Edit</button>
           <button class="btn sm ghost" data-id="${c.customer_id}" data-name="${esc(c.customer_name)}" onclick="showHistory(this)">History</button>
           <button class="btn sm del" onclick="deleteCustomer(${c.customer_id})">Delete</button></td></tr>`).join('')
            : '<tr><td colspan="5" class="empty">No customers found</td></tr>';
    } catch (e) { toast(e.message, true); }
}
function editCustomer(btn) {
    const id = btn.dataset.id;
    editingId = id;
    $('#cName').value = btn.dataset.name; $('#cPhone').value = btn.dataset.phone; $('#cAddress').value = btn.dataset.address;
    $('#custFormTitle').textContent = 'Update Customer #' + id;
    $('#custSave').textContent = 'Update';
    window.scrollTo({top: 0, behavior: 'smooth'});
}
function clearCustomerForm() {
    editingId = null;
    $('#custForm').reset();
    $('#custFormTitle').textContent = 'Add Customer';
    $('#custSave').textContent = 'Save';
}
$('#custClear').onclick = clearCustomerForm;
$('#custSearch').oninput = loadCustomers;
$('#custForm').onsubmit = async (e) => {
    e.preventDefault();
    const body = JSON.stringify({name: $('#cName').value.trim(), phone: $('#cPhone').value.trim(), address: $('#cAddress').value.trim()});
    try {
        const r = editingId ? await api('/api/customers/' + editingId, {method: 'PUT', body}) : await api('/api/customers', {method: 'POST', body});
        toast(r.message); clearCustomerForm(); loadCustomers();
    } catch (err) { toast(err.message, true); }
};
async function deleteCustomer(id) {
    if (!confirm('Delete customer #' + id + '?')) return;
    try { toast((await api('/api/customers/' + id, {method: 'DELETE'})).message); loadCustomers(); }
    catch (e) { toast(e.message, true); }
}
async function showHistory(btn) {
    const id = btn.dataset.id, name = btn.dataset.name;
    try {
        const rows = await api('/api/customers/' + id + '/repairs');
        $('#modalTitle').textContent = 'Repair History – ' + name;
        $('#modalBody').innerHTML = rows.length ? rows.map(r =>
                `<tr><td>${r.repair_id}</td><td>${esc(r.device_type)}</td><td>${badge(r.repair_status)}</td><td>${money(r.repair_cost)}</td><td>${day(r.repair_date)}</td></tr>`).join('')
            : '<tr><td colspan="5" class="empty">No repair history found</td></tr>';
        $('#modal').classList.remove('hidden');
    } catch (e) { toast(e.message, true); }
}
$('#modalClose').onclick = () => $('#modal').classList.add('hidden');
$('#modal').onclick = (e) => { if (e.target.id === 'modal') $('#modal').classList.add('hidden'); };

/* ---------- REPAIRS ---------- */
async function loadCustomerOptions() {
    try {
        const rows = await api('/api/customers');
        $('#rCustomer').innerHTML = '<option value="">Select customer...</option>' +
            rows.map(c => `<option value="${c.customer_id}">${c.customer_id} – ${esc(c.customer_name)}</option>`).join('');
    } catch (e) { toast(e.message, true); }
}
async function loadRepairs() {
    try {
        const rows = await api('/api/repairs?search=' + encodeURIComponent($('#repSearch').value));
        $('#repBody').innerHTML = rows.length ? rows.map(r =>
                `<tr><td>${r.repair_id}</td><td>${esc(r.customer_name)} <small style="color:var(--muted)">(#${r.customer_id})</small></td><td>${esc(r.device_type)}</td><td>${esc(r.problem_description)}</td>
       <td><select onchange="setStatus(${r.repair_id}, this.value)">${STATUSES.map(s => `<option ${s === r.repair_status ? 'selected' : ''}>${s}</option>`).join('')}</select></td>
       <td>${money(r.repair_cost)}</td><td>${day(r.repair_date)}</td>
       <td><button class="btn sm del" onclick="deleteRepair(${r.repair_id})">Delete</button></td></tr>`).join('')
            : '<tr><td colspan="8" class="empty">No repairs found</td></tr>';
    } catch (e) { toast(e.message, true); }
}
$('#repSearch').oninput = loadRepairs;
$('#repForm').onsubmit = async (e) => {
    e.preventDefault();
    try {
        const r = await api('/api/repairs', {method: 'POST', body: JSON.stringify({
                customerId: $('#rCustomer').value, deviceType: $('#rDevice').value.trim(),
                problem: $('#rProblem').value.trim(), cost: $('#rCost').value})});
        toast(r.message); $('#repForm').reset(); loadRepairs();
    } catch (err) { toast(err.message, true); }
};
async function setStatus(id, status) {
    try { toast((await api('/api/repairs/' + id + '/status', {method: 'PUT', body: JSON.stringify({status})})).message); }
    catch (e) { toast(e.message, true); }
}
async function deleteRepair(id) {
    if (!confirm('Delete repair #' + id + '?')) return;
    try { toast((await api('/api/repairs/' + id, {method: 'DELETE'})).message); loadRepairs(); }
    catch (e) { toast(e.message, true); }
}

$('#logoutBtn').onclick = async () => {
    try { await api('/api/logout', {method: 'POST'}); } catch (e) { /* ignore */ }
    location.href = 'login.html';
};
api('/api/me').then(u => { $('#whoami').textContent = u.username; showPage('dashboard'); }).catch(() => {});