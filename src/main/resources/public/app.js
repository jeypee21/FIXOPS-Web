
const $ = (s) => document.querySelector(s);

const esc = (v) => String(v ?? '').replace(/[&<>"']/g, c => ({
    '&': '&amp;',
    '<': '&lt;',
    '>': '&gt;',
    '"': '&quot;',
    "'": '&#39;'
}[c]));

const money = (v) => '₱' + Number(v || 0).toLocaleString('en-PH', {
    minimumFractionDigits: 2,
    maximumFractionDigits: 2
});

const day = (v) => String(v ?? '').slice(0, 10);

const STATUSES = ['Pending', 'In Progress', 'Completed'];

let editingId = null;
let currentTrackingNumber = "";

/* ---------- API ---------- */

async function api(url, opt = {}) {
    const res = await fetch(url, {
        headers: { 'Content-Type': 'application/json' },
        ...opt
    });

    const data = await res.json().catch(() => ({}));

    if (res.status === 401 && !url.includes('/api/login')) {
        location.href = 'login.html';
        throw new Error('Please log in');
    }

    if (!res.ok) {
        throw new Error(data.error || 'Something went wrong');
    }

    return data;
}

/* ---------- TOAST ---------- */

function toast(msg, isErr) {
    const t = $('#toast');

    t.textContent = msg;
    t.className = 'toast show' + (isErr ? ' err' : '');

    setTimeout(() => t.className = 'toast', 2600);
}

const badge = (s) =>
    `<span class="badge ${esc(s)}">${esc(s)}</span>`;

/* ---------- ICON REFRESH ---------- */

function refreshIcons() {
    if (window.lucide) {
        lucide.createIcons();
    }
}

/* ---------- NAVIGATION ---------- */

const TITLES = {
    dashboard: 'Dashboard',
    customers: 'Customers',
    repairs: 'Repairs',
    repairTracking: 'Repair Tracking',
    repairHistory: 'Repair History',
    reports: 'Reports & Analytics',
    billing: 'Billing & Payment',
    inventory: 'Inventory Management',
    securitySettings: 'Security Settings',
    activityLogs: 'Activity Logs'
};
function showPage(p) {
    document.querySelectorAll('.page').forEach(e =>
        e.classList.toggle('active', e.id === p)
    );

    document.querySelectorAll('.nav').forEach(b =>
        b.classList.toggle('active', b.dataset.page === p)
    );

    if (TITLES[p]) {
        $('#pageTitle').textContent = TITLES[p];
    }

    if (p === 'dashboard') loadDashboard();

    loadNotifications();

    if (p === 'customers') loadCustomers();

    if (p === 'repairs') {
        loadRepairs();
        loadCustomerOptions();
    }

    if (p === 'repairTracking') loadRepairTracking();
    if (p === 'repairHistory') loadRepairHistory();
    if (p === 'reports') loadReports();
    if (p === 'billing') loadBilling();
    if (p === 'inventory') loadInventory();
    if (p === 'securitySettings') load2FAStatus();
    if (p === 'activityLogs') loadActivityLogs();

    refreshIcons();
}

document.querySelectorAll('.nav').forEach(b => {
    b.onclick = () => showPage(b.dataset.page);
});

/* ---------- DASHBOARD ---------- */

async function loadDashboard() {
    try {
        const d = await api('/api/dashboard');

        const items = [
            ['Customers', d.customers, '#22e1ff'],
            ['Repairs', d.repairs, '#ff2e97'],
            ['Pending', d.pending, '#ffb020'],
            ['In Progress', d.inProgress, '#7a5cff'],
            ['Completed', d.completed, '#39ff88'],
            ['Total Cost', money(d.totalCost), '#22e1ff']
        ];

        $('#cards').innerHTML = items.map(i =>
            `<div class="card" style="--c:${i[2]}">
                <div class="t">${i[0]}</div>
                <div class="v">${esc(i[1])}</div>
            </div>`
        ).join('');

        $('#recentBody').innerHTML = d.recent.length
            ? d.recent.map(r =>
                `<tr>
                    <td>${r.repair_id}</td>
                    <td>${esc(r.customer_name)}</td>
                    <td>${esc(r.device_type)}</td>
                    <td>${badge(r.repair_status)}</td>
                    <td>${money(r.repair_cost)}</td>
                </tr>`
            ).join('')
            : `<tr>
                <td colspan="5" class="empty">No repairs yet</td>
            </tr>`;

        refreshIcons();

    } catch (e) {
        toast(e.message, true);
    }
}

/* ---------- CUSTOMERS ---------- */

async function loadCustomers() {
    try {
        const rows = await api(
            '/api/customers?search=' +
            encodeURIComponent($('#custSearch').value)
        );

        $('#custBody').innerHTML = rows.length
            ? rows.map(c =>
                `<tr>
                    <td>${c.customer_id}</td>
                    <td>${esc(c.customer_name)}</td>
                    <td>${esc(c.phone)}</td>
                    <td>${esc(c.address)}</td>
                    <td>
                        <button class="btn sm"
                            data-id="${c.customer_id}"
                            data-name="${esc(c.customer_name)}"
                            data-phone="${esc(c.phone)}"
                            data-address="${esc(c.address)}"
                            onclick="editCustomer(this)">
                            Edit
                        </button>

                        <button class="btn sm ghost"
                            data-id="${c.customer_id}"
                            data-name="${esc(c.customer_name)}"
                            onclick="showHistory(this)">
                            History
                        </button>

                        <button class="btn sm del"
                            onclick="deleteCustomer(${c.customer_id})">
                            Delete
                        </button>
                    </td>
                </tr>`
            ).join('')
            : `<tr>
                <td colspan="5" class="empty">No customers found</td>
            </tr>`;

        refreshIcons();

    } catch (e) {
        toast(e.message, true);
    }
}

function editCustomer(btn) {
    const id = btn.dataset.id;

    editingId = id;

    $('#cName').value = btn.dataset.name;
    $('#cPhone').value = btn.dataset.phone;
    $('#cAddress').value = btn.dataset.address;

    $('#custFormTitle').textContent = 'Update Customer #' + id;
    $('#custSave').textContent = 'Update';

    window.scrollTo({
        top: 0,
        behavior: 'smooth'
    });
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

    const body = JSON.stringify({
        name: $('#cName').value.trim(),
        phone: $('#cPhone').value.trim(),
        address: $('#cAddress').value.trim()
    });

    try {
        const r = editingId
            ? await api('/api/customers/' + editingId, {
                method: 'PUT',
                body
            })
            : await api('/api/customers', {
                method: 'POST',
                body
            });

        toast(r.message);

        clearCustomerForm();
        loadCustomers();

    } catch (err) {
        toast(err.message, true);
    }
};

async function deleteCustomer(id) {
    if (!confirm('Delete customer #' + id + '?')) return;

    try {
        toast(
            (await api('/api/customers/' + id, {
                method: 'DELETE'
            })).message
        );

        loadCustomers();

    } catch (e) {
        toast(e.message, true);
    }
}

async function showHistory(btn) {
    const id = btn.dataset.id;
    const name = btn.dataset.name;

    try {
        const rows = await api('/api/customers/' + id + '/repairs');

        $('#modalTitle').textContent = 'Repair History – ' + name;

        $('#modalBody').innerHTML = rows.length
            ? rows.map(r =>
                `<tr>
                    <td>${r.repair_id}</td>
                    <td>${esc(r.device_type)}</td>
                    <td>${esc(r.problem_description)}</td>
                    <td>${badge(r.repair_status)}</td>
                    <td>${money(r.repair_cost)}</td>
                    <td>${day(r.repair_date)}</td>
                </tr>`
            ).join('')
            : `<tr>
                <td colspan="6" class="empty">
                    No repair history found
                </td>
            </tr>`;

        $('#modal').classList.remove('hidden');

        refreshIcons();

    } catch (e) {
        toast(e.message, true);
    }
}

$('#modalClose').onclick = () =>
    $('#modal').classList.add('hidden');

$('#modal').onclick = (e) => {
    if (e.target.id === 'modal') {
        $('#modal').classList.add('hidden');
    }
};

/* ---------- REPAIRS ---------- */

async function loadCustomerOptions() {
    try {
        const rows = await api('/api/customers');

        $('#rCustomer').innerHTML =
            '<option value="">Select customer...</option>' +
            rows.map(c =>
                `<option value="${c.customer_id}">
                    ${c.customer_id} – ${esc(c.customer_name)}
                </option>`
            ).join('');

    } catch (e) {
        toast(e.message, true);
    }
}
async function loadRepairs() {
    try {
        const rows = await api(
            '/api/repairs?search=' +
            encodeURIComponent($('#repSearch').value)
        );

        $('#repBody').innerHTML = rows.length
            ? rows.map(r =>
                `<tr>
                    <td>${r.repair_id}</td>

                    <td>
                        ${esc(r.customer_name)}
                        <small style="color:var(--muted)">
                            (#${r.customer_id})
                        </small>
                    </td>

                    <td>${esc(r.device_type)}</td>

                    <td>${esc(r.problem_description)}</td>

                    <td>
                        <select onchange="setStatus(${r.repair_id}, this.value)">
                            ${STATUSES.map(s =>
                    `<option ${s === r.repair_status ? 'selected' : ''}>
                                    ${s}
                                </option>`
                ).join('')}
                        </select>
                    </td>

                    <td>${money(r.repair_cost)}</td>

                    <td>${day(r.repair_date)}</td>

                    <td>
                        <button class="btn sm del"
                            onclick="deleteRepair(${r.repair_id})">
                            Delete
                        </button>
                    </td>
                </tr>`
            ).join('')
            : `<tr>
                <td colspan="8" class="empty">No repairs found</td>
            </tr>`;

        refreshIcons();

    } catch (e) {
        toast(e.message, true);
    }
}

$('#repSearch').oninput = loadRepairs;

$('#repForm').onsubmit = async (e) => {
    e.preventDefault();

    try {
        const r = await api('/api/repairs', {
            method: 'POST',
            body: JSON.stringify({
                customerId: $('#rCustomer').value,
                deviceType: $('#rDevice').value.trim(),
                problem: $('#rProblem').value.trim(),
                cost: $('#rCost').value
            })
        });

        toast(r.message);

        $('#repForm').reset();

        loadRepairs();

        if (r.trackingNumber) {
            showTrackingSuccess(r.trackingNumber);
        }

    } catch (err) {
        toast(err.message, true);
    }
};

async function setStatus(id, status) {
    try {
        toast(
            (await api('/api/repairs/' + id + '/status', {
                method: 'PUT',
                body: JSON.stringify({ status })
            })).message
        );

    } catch (e) {
        toast(e.message, true);
    }
}

async function deleteRepair(id) {
    if (!confirm('Delete repair #' + id + '?')) return;

    try {
        toast(
            (await api('/api/repairs/' + id, {
                method: 'DELETE'
            })).message
        );

        loadRepairs();

    } catch (e) {
        toast(e.message, true);
    }
}

/* ---------- LOGOUT ---------- */

$('#logoutBtn').onclick = async () => {
    try {
        await api('/api/logout', {
            method: 'POST'
        });
    } catch (e) {
        /* Ignore logout errors */
    }

    location.href = 'login.html';
};

/* ---------- CURRENT ADMIN ---------- */

api('/api/me')
    .then(u => {
        $('#whoami').textContent = u.username;
        showPage('dashboard');
    })
    .catch(() => {
        // API handles unauthorized sessions
    });

/* ---------- REPAIR TRACKING SUCCESS MODAL ---------- */

function showTrackingSuccess(trackingNumber) {
    currentTrackingNumber = trackingNumber;

    $('#successTrackingNumber').textContent = trackingNumber;

    $('#trackingSuccessModal').classList.remove('hidden');
}

$('#copyTrackingBtn').onclick = async () => {
    try {
        await navigator.clipboard.writeText(currentTrackingNumber);

        toast('Tracking number copied!');

    } catch (error) {
        toast('Unable to copy tracking number', true);
    }
};

$('#openTrackingBtn').onclick = () => {
    if (!currentTrackingNumber) return;

    window.location.href =
        'track.html?trackingNumber=' +
        encodeURIComponent(currentTrackingNumber);
};

$('#closeTrackingModal').onclick = () => {
    $('#trackingSuccessModal').classList.add('hidden');
};

/* ---------- COPY REPAIR TRACKING NUMBER ---------- */

async function copyRepairTracking(trackingNumber) {
    try {
        await navigator.clipboard.writeText(trackingNumber);

        toast('Tracking number copied!');

    } catch (e) {
        toast('Unable to copy tracking number', true);
    }
}

/* ---------- REPAIR TRACKING MENU ---------- */

async function loadRepairTracking() {
    try {
        const search = $('#trackingSearch').value.trim();

        const rows = await api(
            '/api/repairs?search=' + encodeURIComponent(search)
        );

        const pending = rows.filter(r => r.repair_status === 'Pending').length;
        const inProgress = rows.filter(r => r.repair_status === 'In Progress').length;
        const completed = rows.filter(r => r.repair_status === 'Completed').length;

        $('#trackingSummary').innerHTML = `
            <div class="cards">
                <div class="card" style="--c:#22e1ff">
                    <div class="t">Total Tracked</div>
                    <div class="v">${rows.length}</div>
                </div>

                <div class="card" style="--c:#ffb020">
                    <div class="t">Pending</div>
                    <div class="v">${pending}</div>
                </div>

                <div class="card" style="--c:#7a5cff">
                    <div class="t">In Progress</div>
                    <div class="v">${inProgress}</div>
                </div>

                <div class="card" style="--c:#39ff88">
                    <div class="t">Completed</div>
                    <div class="v">${completed}</div>
                </div>
            </div>
        `;

        $('#trackingBody').innerHTML = rows.length
            ? rows.map(r => `
                <tr>
                    <td>${esc(r.tracking_number || 'N/A')}</td>
                    <td>${esc(r.customer_name)}</td>
                    <td>${esc(r.device_type)}</td>
                    <td>${badge(r.repair_status)}</td>
                    <td>${day(r.repair_date)}</td>
                    <td>
                        <button class="btn sm"
                            onclick="viewTrackingDetails(${r.repair_id})">
                            View
                        </button>

                        ${r.tracking_number ? `
                            <button class="btn sm ghost"
                                onclick="copyRepairTracking('${esc(r.tracking_number)}')">
                                Copy
                            </button>
                        ` : ''}
                    </td>
                </tr>
            `).join('')
            : `
                <tr>
                    <td colspan="6" class="empty">
                        No tracking records found
                    </td>
                </tr>
            `;

        refreshIcons();

    } catch (e) {
        toast(e.message, true);
    }
}

/* ---------- TRACKING SEARCH ---------- */

$('#trackingSearch').oninput = loadRepairTracking;


/* ---------- VIEW TRACKING DETAILS ---------- */

async function viewTrackingDetails(id) {
    try {
        const rows = await api('/api/repairs');

        const repair = rows.find(
            r => Number(r.repair_id) === Number(id)
        );

        if (!repair) {
            toast('Repair record not found', true);
            return;
        }

        const status = String(repair.repair_status || 'Pending')
            .trim()
            .toLowerCase();

        let currentStep = 0;

        if (status === 'received' || status === 'pending') {
            currentStep = 0;
        } else if (status === 'in progress') {
            currentStep = 1;
        } else if (status === 'testing') {
            currentStep = 2;
        } else if (status === 'completed') {
            currentStep = 3;
        }

        // Repair information
        $('#trackingDetailNumber').textContent =
            repair.tracking_number || 'N/A';

        $('#trackingDetailCustomer').textContent =
            repair.customer_name || 'N/A';

        $('#trackingDetailDevice').textContent =
            repair.device_type || 'N/A';

        $('#trackingDetailDate').textContent =
            day(repair.repair_date);

        // Timeline
        const steps = document.querySelectorAll(
            '#trackingDetailsModal .tracking-step'
        );

        steps.forEach((step, index) => {
            step.classList.remove('active', 'completed');

            if (index < currentStep) {
                step.classList.add('completed');
            } else if (index === currentStep) {
                step.classList.add('active');
            }
        });

        // Status message
        const messages = {
            'pending': 'Your repair has been received and is waiting for processing.',
            'received': 'Your device has been received by our repair shop.',
            'in progress': "Your repair is currently being worked on. We'll notify you when it's ready.",
            'testing': 'Your device is currently undergoing testing.',
            'completed': 'Your repair is completed! Your device is ready.'
        };

        $('#trackingStatusMessage').textContent =
            messages[status] ||
            'Your repair status is currently being updated.';

        // Copy button
        $('#trackingDetailCopy').onclick = () => {
            if (repair.tracking_number) {
                copyRepairTracking(repair.tracking_number);
            } else {
                toast('No tracking number available', true);
            }
        };

        // Show new tracking modal
        $('#trackingDetailsModal').classList.remove('hidden');

        refreshIcons();

    } catch (e) {
        toast(e.message, true);
    }
}

/* ---------- TRACKING DETAILS MODAL BUTTONS ---------- */

$('#trackingDetailsX').onclick = () => {
    $('#trackingDetailsModal').classList.add('hidden');
};

$('#trackingDetailsClose').onclick = () => {
    $('#trackingDetailsModal').classList.add('hidden');
};

/* ---------- REPAIR HISTORY ---------- */

async function loadRepairHistory() {
    try {
        const search = $('#historySearch').value.trim();

        const rows = await api(
            '/api/repairs?search=' + encodeURIComponent(search)
        );

        const pending = rows.filter(
            r => r.repair_status === 'Pending'
        ).length;

        const inProgress = rows.filter(
            r => r.repair_status === 'In Progress'
        ).length;

        const completed = rows.filter(
            r => r.repair_status === 'Completed'
        ).length;

        $('#historySummary').innerHTML = `
            <div class="cards">
                <div class="card" style="--c:#22e1ff">
                    <div class="t">Total Repairs</div>
                    <div class="v">${rows.length}</div>
                </div>

                <div class="card" style="--c:#ffb020">
                    <div class="t">Pending</div>
                    <div class="v">${pending}</div>
                </div>

                <div class="card" style="--c:#7a5cff">
                    <div class="t">In Progress</div>
                    <div class="v">${inProgress}</div>
                </div>

                <div class="card" style="--c:#39ff88">
                    <div class="t">Completed</div>
                    <div class="v">${completed}</div>
                </div>
            </div>
        `;

        $('#historyBody').innerHTML = rows.length
            ? rows.map(r => `
                <tr>
                    <td>${esc(r.repair_id)}</td>
                    <td>${esc(r.tracking_number || 'N/A')}</td>
                    <td>${esc(r.customer_name)}</td>
                    <td>${esc(r.device_type)}</td>
                    <td>${esc(r.problem_description)}</td>
                    <td>${badge(r.repair_status)}</td>
                    <td>${money(r.repair_cost)}</td>
                    <td>${day(r.repair_date)}</td>
                    <td>
                        <button class="btn sm"
                            onclick="viewTrackingDetails(${r.repair_id})">
                            View
                        </button>
                    </td>
                </tr>
            `).join('')
            : `
                <tr>
                    <td colspan="9" class="empty">
                        No repair history found
                    </td>
                </tr>
            `;

        refreshIcons();

    } catch (e) {
        toast(e.message, true);
    }
}

/* ---------- REPAIR HISTORY SEARCH ---------- */

$('#historySearch').oninput = loadRepairHistory;

/* ---------- REPORTS & ANALYTICS ---------- */

async function loadReports() {
    try {
        const rows = await api('/api/repairs');

        const total = rows.length;
        const pending = rows.filter(r => r.repair_status === 'Pending').length;
        const inProgress = rows.filter(r => r.repair_status === 'In Progress').length;
        const completed = rows.filter(r => r.repair_status === 'Completed').length;

        const revenue = rows
            .filter(r => r.repair_status === 'Completed')
            .reduce((sum, r) => sum + Number(r.repair_cost || 0), 0);

        $('#reportSummary').innerHTML = `
            <div class="cards">
                <div class="card" style="--c:#22e1ff">
                    <div class="t">Total Repairs</div>
                    <div class="v">${total}</div>
                </div>

                <div class="card" style="--c:#ffb020">
                    <div class="t">Pending Repairs</div>
                    <div class="v">${pending}</div>
                </div>

                <div class="card" style="--c:#7a5cff">
                    <div class="t">In Progress</div>
                    <div class="v">${inProgress}</div>
                </div>

                <div class="card" style="--c:#39ff88">
                    <div class="t">Completed</div>
                    <div class="v">${completed}</div>
                </div>

                <div class="card" style="--c:#ff2e97">
                    <div class="t">Total Revenue</div>
                    <div class="v">${money(revenue)}</div>
                </div>
            </div>
        `;

        // Monthly reports for the last 6 months
        const months = [];

        for (let i = 5; i >= 0; i--) {
            const date = new Date();
            date.setDate(1);
            date.setMonth(date.getMonth() - i);

            const key = `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, '0')}`;

            months.push({
                key,
                label: date.toLocaleDateString('en-US', {
                    month: 'short',
                    year: 'numeric'
                }),
                repairs: 0,
                revenue: 0
            });
        }

        rows.forEach(r => {
            const dateKey = String(r.repair_date || '').substring(0, 7);
            const month = months.find(m => m.key === dateKey);

            if (month) {
                month.repairs++;

                if (r.repair_status === 'Completed') {
                    month.revenue += Number(r.repair_cost || 0);
                }
            }
        });

        // Monthly repairs chart
        const maxRepairs = Math.max(1, ...months.map(m => m.repairs));

        $('#monthlyRepairsChart').innerHTML = months.map(m => `
            <div style="margin:15px 0;">
                <div style="display:flex;justify-content:space-between;margin-bottom:6px;">
                    <span>${esc(m.label)}</span>
                    <strong>${m.repairs} repairs</strong>
                </div>
                <div style="background:#08061a;height:12px;border-radius:10px;overflow:hidden;">
                    <div style="width:${m.repairs / maxRepairs * 100}%;height:100%;background:#22e1ff;border-radius:10px;"></div>
                </div>
            </div>
        `).join('');

        // Monthly revenue chart
        const maxRevenue = Math.max(1, ...months.map(m => m.revenue));

        $('#monthlyRevenueChart').innerHTML = months.map(m => `
            <div style="margin:15px 0;">
                <div style="display:flex;justify-content:space-between;margin-bottom:6px;">
                    <span>${esc(m.label)}</span>
                    <strong>${money(m.revenue)}</strong>
                </div>
                <div style="background:#08061a;height:12px;border-radius:10px;overflow:hidden;">
                    <div style="width:${m.revenue / maxRevenue * 100}%;height:100%;background:#ff2e97;border-radius:10px;"></div>
                </div>
            </div>
        `).join('');

        // Repair status chart
        const statuses = [
            { label: 'Pending', count: pending, color: '#ffb020' },
            { label: 'In Progress', count: inProgress, color: '#7a5cff' },
            { label: 'Completed', count: completed, color: '#39ff88' }
        ];

        $('#repairStatusChart').innerHTML = statuses.map(s => `
            <div style="margin:15px 0;">
                <div style="display:flex;justify-content:space-between;margin-bottom:6px;">
                    <span>${s.label}</span>
                    <strong>${s.count}</strong>
                </div>
                <div style="background:#08061a;height:12px;border-radius:10px;overflow:hidden;">
                    <div style="width:${total ? s.count / total * 100 : 0}%;height:100%;background:${s.color};border-radius:10px;"></div>
                </div>
            </div>
        `).join('');

        refreshIcons();

    } catch (e) {
        toast(e.message, true);
    }
}

/* ---------- BILLING & PAYMENT ---------- */

async function loadBilling() {
    try {
        const search = $('#billingSearch').value.trim();

        const rows = await api(
            '/api/billing?search=' + encodeURIComponent(search)
        );

        const totalCost = rows.reduce(
            (sum, r) => sum + Number(r.repair_cost || 0), 0
        );

        const totalPaid = rows.reduce(
            (sum, r) => sum + Number(r.amount_paid || 0), 0
        );

        const totalBalance = rows.reduce(
            (sum, r) => sum + Number(r.balance || 0), 0
        );

        $('#billingSummary').innerHTML = `
            <div class="cards">
                <div class="card" style="--c:#22e1ff">
                    <div class="t">Total Repair Cost</div>
                    <div class="v">${money(totalCost)}</div>
                </div>

                <div class="card" style="--c:#39ff88">
                    <div class="t">Total Payments</div>
                    <div class="v">${money(totalPaid)}</div>
                </div>

                <div class="card" style="--c:#ffb020">
                    <div class="t">Remaining Balance</div>
                    <div class="v">${money(totalBalance)}</div>
                </div>
            </div>
        `;

        $('#billingBody').innerHTML = rows.length
            ? rows.map(r => `
                <tr>
                    <td>${esc(r.tracking_number || 'N/A')}</td>
                    <td>${esc(r.customer_name)}</td>
                    <td>${esc(r.device_type)}</td>
                    <td>${money(r.repair_cost)}</td>
                    <td>${money(r.amount_paid)}</td>
                    <td>${money(r.balance)}</td>
                    <td>${badge(r.payment_status)}</td>
                    <td>
                        
 
<button class="btn sm"
    onclick="selectBillingRepair(${Number(r.repair_id)})">
    Pay
</button>

<button class="btn sm"
    onclick="printReceipt(${Number(r.repair_id)})">
    <i data-lucide="printer"></i>
    Print
</button>


                    </td>
                </tr>
            `).join('')
            : `
                <tr>
                    <td colspan="8" class="empty">
                        No billing records found
                    </td>
                </tr>
            `;

        refreshIcons();

    } catch (e) {
        toast(e.message, true);
    }
}


/* ---------- SELECT REPAIR FOR PAYMENT ---------- */

function selectBillingRepair(id) {
    $('#paymentRepairId').value = id;
    $('#paymentAmount').focus();
}


/* ---------- PAYMENT FORM SUBMISSION ---------- */

$('#paymentForm').onsubmit = async (e) => {
    e.preventDefault();

    const repairId = $('#paymentRepairId').value;
    const amount = $('#paymentAmount').value;
    const paymentMethod = $('#paymentMethod').value;

    try {
        const result = await api('/api/payments', {
            method: 'POST',
            body: JSON.stringify({
                repairId,
                amount,
                paymentMethod
            })
        });

        toast(result.message);

        $('#paymentForm').reset();

        await loadBilling();

    } catch (e) {
        toast(e.message, true);
    }
};


/* ---------- BILLING SEARCH ---------- */

$('#billingSearch').oninput = loadBilling;


// ---------- INVENTORY MANAGEMENT ----------

async function loadInventory() {
    try {
        const search = $('#inventorySearch').value.trim();

        const rows = await api(
            '/api/inventory?search=' + encodeURIComponent(search)
        );

        const totalParts = rows.length;
        const totalStock = rows.reduce(
            (sum, item) => sum + Number(item.quantity || 0), 0
        );
        const lowStock = rows.filter(
            item => Number(item.quantity) <= Number(item.min_stock)
        ).length;

        $('#inventorySummary').innerHTML = `
            <div class="cards">
                <div class="card" style="--c:#22e1ff">
                    <div class="t">Total Parts</div>
                    <div class="v">${totalParts}</div>
                </div>
                <div class="card" style="--c:#39ff88">
                    <div class="t">Total Stock Units</div>
                    <div class="v">${totalStock}</div>
                </div>
                <div class="card" style="--c:#ffb020">
                    <div class="t">Low Stock Items</div>
                    <div class="v">${lowStock}</div>
                </div>
            </div>`;

        $('#inventoryBody').innerHTML = rows.length
            ? rows.map(item => {
                const isLow = Number(item.quantity) <= Number(item.min_stock);

                return `
                    <tr>
                        <td>${esc(item.part_name)}</td>
                        <td>${esc(item.category)}</td>
                        <td>${esc(item.quantity)}</td>
                        <td>${money(item.purchase_price)}</td>
                        <td>${money(item.selling_price)}</td>
                        <td>${isLow
                    ? badge('Low Stock')
                    : badge('In Stock')
                }</td>
                        <td>
                            <button class="btn sm"
                                onclick="editInventory(${Number(item.part_id)})">
                                Edit
                            </button>
                            <button class="btn sm danger"
                                onclick="deleteInventory(${Number(item.part_id)})">
                                Delete
                            </button>
                        </td>
                    </tr>`;
            }).join('')
            : `<tr><td colspan="7" class="empty">No inventory records found</td></tr>`;

        refreshIcons();

    } catch (e) {
        toast(e.message, true);
    }
}

// INVENTORY SEARCH
$('#inventorySearch').oninput = loadInventory;


// ADD NEW INVENTORY PART
$('#inventoryForm').onsubmit = async (e) => {
    e.preventDefault();

    const partName = $('#partName').value.trim();
    const category = $('#partCategory').value.trim();
    const quantity = $('#partQuantity').value;
    const purchasePrice = $('#partPurchasePrice').value;
    const sellingPrice = $('#partSellingPrice').value;

    try {
        const result = await api('/api/inventory', {
            method: 'POST',
            body: JSON.stringify({
                partName,
                category,
                quantity,
                purchasePrice,
                sellingPrice
            })
        });

        toast(result.message);

        $('#inventoryForm').reset();

        await loadInventory();

    } catch (e) {
        toast(e.message, true);
    }
};

// EDIT INVENTORY PART
async function editInventory(id) {
    try {
        const rows = await api('/api/inventory');
        const item = rows.find(r => Number(r.part_id) === Number(id));

        if (!item) {
            toast('Inventory part not found', true);
            return;
        }

        const partName = prompt('Part Name:', item.part_name);
        if (partName === null) return;

        const category = prompt('Category:', item.category);
        if (category === null) return;

        const quantity = prompt('Quantity:', item.quantity);
        if (quantity === null) return;

        const purchasePrice = prompt('Purchase Price:', item.purchase_price);
        if (purchasePrice === null) return;

        const sellingPrice = prompt('Selling Price:', item.selling_price);
        if (sellingPrice === null) return;

        const result = await api('/api/inventory/' + id, {
            method: 'PUT',
            body: JSON.stringify({
                partName,
                category,
                quantity,
                purchasePrice,
                sellingPrice
            })
        });

        toast(result.message);
        await loadInventory();

    } catch (e) {
        toast(e.message, true);
    }
}

                                // DELETE INVENTORY PART
async function deleteInventory(id) {
    const confirmed = confirm(
        'Are you sure you want to delete this inventory part?'
    );

    if (!confirmed) return;

    try {
        const result = await api('/api/inventory/' + id, {
            method: 'DELETE'
        });

        toast(result.message);
        await loadInventory();

    } catch (e) {
        toast(e.message, true);
    }
}

                   /* ---------- PRINTABLE RECEIPT ---------- */

async function printReceipt(id) {
    try {
        const rows = await api('/api/repairs');
        const repair = rows.find(r => Number(r.repair_id) === Number(id));

        if (!repair) {
            toast('Repair record not found', true);
            return;
        }

        const billingRows = await api('/api/billing');
        const billing = billingRows.find(
            r => Number(r.repair_id) === Number(id)
        );

        if (!billing) {
            toast('Billing record not found', true);
            return;
        }

        const receiptWindow = window.open('', '_blank');

        if (!receiptWindow) {
            toast('Please allow pop-ups to print the receipt', true);
            return;
        }

        const receiptNumber = `FX-RECEIPT-${String(id).padStart(5, '0')}`;

        const customerName = esc(repair.customer_name || 'N/A');
        const trackingNumber = esc(repair.tracking_number || 'N/A');
        const device = esc(repair.device_type || 'N/A');
        const problem = esc(repair.problem_description || 'N/A');
        const repairDate = esc(day(repair.repair_date));
        const repairCost = money(billing.repair_cost);
        const amountPaid = money(billing.amount_paid);
        const balance = money(billing.balance);
        const paymentStatus = esc(billing.payment_status || 'Unpaid');

        receiptWindow.document.write(`
            <!DOCTYPE html>
            <html>
            <head>
                <title>${receiptNumber}</title>
                <style>
                    body {
                        font-family: Arial, sans-serif;
                        background: white;
                        color: #222;
                        padding: 30px;
                    }

                    .receipt {
                        max-width: 650px;
                        margin: auto;
                        border: 1px solid #ddd;
                        padding: 30px;
                    }

                    h1 {
                        text-align: center;
                        color: #111;
                        margin-bottom: 5px;
                    }

                    .subtitle {
                        text-align: center;
                        color: #666;
                        margin-bottom: 25px;
                    }

                    .line {
                        border-top: 1px solid #ddd;
                        margin: 20px 0;
                    }

                    .row {
                        display: flex;
                        justify-content: space-between;
                        gap: 15px;
                        margin: 12px 0;
                    }

                    .total {
                        font-size: 22px;
                        font-weight: bold;
                    }

                    .footer {
                        text-align: center;
                        margin-top: 35px;
                        color: #666;
                    }

                    @media print {
                        body { padding: 0; }
                        .receipt { border: none; }
                    }
                </style>
            </head>

            <body>
                <div class="receipt">
                    <h1>FIXOPS</h1>
                    <div class="subtitle">
                        COMPUTER REPAIR SERVICE RECEIPT
                    </div>

                    <div class="line"></div>

                    <div class="row">
                        <span>Receipt No.</span>
                        <strong>${receiptNumber}</strong>
                    </div>

                    <div class="row">
                        <span>Date</span>
                        <strong>${repairDate}</strong>
                    </div>

                    <div class="row">
                        <span>Tracking Number</span>
                        <strong>${trackingNumber}</strong>
                    </div>

                    <div class="line"></div>

                    <h3>Customer Information</h3>

                    <div class="row">
                        <span>Customer</span>
                        <strong>${customerName}</strong>
                    </div>

                    <div class="row">
                        <span>Device</span>
                        <strong>${device}</strong>
                    </div>

                    <div class="row">
                        <span>Problem</span>
                        <strong>${problem}</strong>
                    </div>

                    <div class="line"></div>

                    <h3>Payment Details</h3>

                    <div class="row">
                        <span>Repair Cost</span>
                        <strong>${repairCost}</strong>
                    </div>

                    <div class="row">
                        <span>Amount Paid</span>
                        <strong>${amountPaid}</strong>
                    </div>

                    <div class="row">
                        <span>Remaining Balance</span>
                        <strong>${balance}</strong>
                    </div>

                    <div class="row">
                        <span>Payment Status</span>
                        <strong>${paymentStatus}</strong>
                    </div>

                    <div class="line"></div>

                    <div class="row total">
                        <span>Total Repair Cost</span>
                        <span>${repairCost}</span>
                    </div>

                    <div class="footer">
                        <strong>Thank you for choosing FIXOPS!</strong>
                        <p>We appreciate your trust in our service.</p>
                    </div>
                </div>

                <script>
                    window.onload = function() {
                        window.print();
                    };
                <\/script>
            </body>
            </html>
        `);

        receiptWindow.document.close();

    } catch (e) {
        toast(e.message, true);
    }
}
           // ---------- ACTIVITY LOGS ----------

let activityLogsData = [];

async function loadActivityLogs() {
    try {
        activityLogsData = await api('/api/activity-logs');

        renderActivityLogs();

        $('#activitySearch').oninput = renderActivityLogs;

    } catch (e) {
        toast(e.message, true);
    }
}

function renderActivityLogs() {

    const search = ($('#activitySearch').value || '').toLowerCase();

    const filtered = activityLogsData.filter(log =>
        String(log.admin_username || '').toLowerCase().includes(search) ||
        String(log.action || '').toLowerCase().includes(search) ||
        String(log.details || '').toLowerCase().includes(search)
    );

    if (filtered.length === 0) {
        $('#activityLogsBody').innerHTML = `
            <tr>
                <td colspan="4">No activity logs found.</td>
            </tr>
        `;
        return;
    }

    $('#activityLogsBody').innerHTML = filtered.map(log => {

        const date = log.created_at
            ? new Date(log.created_at).toLocaleString()
            : 'N/A';

        return `
            <tr>
                <td>${esc(log.admin_username)}</td>
                <td>${esc(log.action)}</td>
                <td>${esc(log.details || 'N/A')}</td>
                <td>${esc(date)}</td>
            </tr>
        `;

    }).join('');
}
// ---------- NOTIFICATIONS ----------

let notificationsData = [];

// LOAD NOTIFICATIONS
async function loadNotifications() {
    try {
        notificationsData = await api('/api/notifications');
        renderNotifications();
    } catch (e) {
        toast(e.message, true);
    }
}

// RENDER NOTIFICATIONS
function renderNotifications() {

    const unread = notificationsData.filter(n => !n.is_read).length;

    const locations = [
        {
            btn: 'dashboardNotificationBtn',
            count: 'dashboardNotificationCount',
            total: 'dashboardNotificationTotal',
            list: 'dashboardNotificationList'
        }
    ];

    locations.forEach(loc => {

        const count = document.getElementById(loc.count);
        const total = document.getElementById(loc.total);
        const list = document.getElementById(loc.list);

        if (!count || !total || !list) return;

        count.textContent = unread;
        count.style.display = unread === 0 ? 'none' : 'flex';
        total.textContent = unread + ' new';

        if (notificationsData.length === 0) {
            list.innerHTML = `
            <div class="notification-empty">
                No notifications yet.
            </div>
        `;
            return;
        }

        list.innerHTML = notificationsData.map(n => {

            const date = n.created_at
                ? new Date(n.created_at).toLocaleString()
                : 'N/A';

            return `
            <div class="notification-item ${n.is_read ? '' : 'unread'}"
                 data-id="${Number(n.notification_id)}">

                <div class="notification-item-content">
                    <strong>${esc(n.title)}</strong>
                    <p>${esc(n.message)}</p>
                    <small>${esc(date)}</small>
                </div>

                ${n.is_read ? '' : '<span class="unread-dot"></span>'}

            </div>
        `;
        }).join('');
    });
}

// TOGGLE DASHBOARD NOTIFICATION
document.getElementById('dashboardNotificationBtn').onclick = async () => {

    const dropdown = document.getElementById('dashboardNotificationDropdown');

    dropdown.classList.toggle('hidden');

    if (!dropdown.classList.contains('hidden')) {
        await loadNotifications();
    }
};

// MARK NOTIFICATION AS READ AND CLOSE DROPDOWNS
async function markNotificationAsRead(e) {

    const item = e.target.closest('.notification-item');

    if (!item) return;

    const id = item.dataset.id;

    document.getElementById('notificationDropdown')?.classList.add('hidden');
    document.getElementById('dashboardNotificationDropdown')?.classList.add('hidden');

    try {
        await api(`/api/notifications/${id}/read`, {
            method: 'PUT'
        });

        await loadNotifications();

    } catch (e) {
        toast(e.message, true);
    }
}

document.getElementById('dashboardNotificationList').onclick = markNotificationAsRead;

        // AUTO REFRESH NOTIFICATIONS EVERY 10 SECONDS
setInterval(() => {
    loadNotifications();
}, 10000);