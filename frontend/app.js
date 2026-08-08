const API_URL = 'http://localhost:8080/api';
let authToken = localStorage.getItem('token');
let currentUsername = localStorage.getItem('username');
let tasks = [];
let currentFilter = 'all';
let currentVersion = 0;
let isPolling = false;

// DOM Elements
const authSection = id('auth-section');
const dashSection = id('dashboard-section');
const loginBtn = id('toggle-login');
const registerBtn = id('toggle-register');
const loginForm = id('login-form');
const registerForm = id('register-form');
const tasksContainer = id('tasks-container');
const taskModal = id('task-modal');
const taskForm = id('task-form');
const deleteModal = id('delete-modal');
const searchInput = id('search-input');
const displayUsername = id('display-username');
const userAvatar = id('user-avatar');

// Helper to get element
function id(str) { return document.getElementById(str); }

// Initialization
function init() {
    if (authToken && currentUsername) {
        showDashboard();
    } else {
        showAuth();
    }
    setupEventListeners();
}

// Event Listeners
function setupEventListeners() {
    // Auth Toggle
    loginBtn.addEventListener('click', () => {
        loginBtn.classList.add('active');
        registerBtn.classList.remove('active');
        loginForm.classList.add('active');
        registerForm.classList.remove('active');
    });

    registerBtn.addEventListener('click', () => {
        registerBtn.classList.add('active');
        loginBtn.classList.remove('active');
        registerForm.classList.add('active');
        loginForm.classList.remove('active');
    });

    // Auth Forms
    loginForm.addEventListener('submit', handleLogin);
    registerForm.addEventListener('submit', handleRegister);

    // Logout
    id('logout-btn').addEventListener('click', () => {
        localStorage.removeItem('token');
        localStorage.removeItem('username');
        authToken = null;
        currentUsername = null;
        isPolling = false;
        showAuth();
    });

    // Navigation Filters
    document.querySelectorAll('.nav-item').forEach(nav => {
        nav.addEventListener('click', (e) => {
            e.preventDefault();
            document.querySelectorAll('.nav-item').forEach(n => n.classList.remove('active'));
            nav.classList.add('active');
            currentFilter = nav.dataset.filter;
            renderTasks();
        });
    });

    // Search
    searchInput.addEventListener('input', () => {
        renderTasks();
    });

    // Modal
    id('add-task-btn').addEventListener('click', () => {
        taskForm.reset();
        id('task-id').value = '';
        id('modal-title').innerText = 'Add New Task';
        taskModal.classList.add('active');
    });

    id('close-modal').addEventListener('click', () => {
        taskModal.classList.remove('active');
    });

    id('cancel-delete').addEventListener('click', () => {
        deleteModal.classList.remove('active');
        deleteModal.removeAttribute('data-task-id');
    });

    id('confirm-delete').addEventListener('click', async () => {
        const taskId = deleteModal.getAttribute('data-task-id');
        if (taskId) {
            await deleteTask(taskId);
            deleteModal.classList.remove('active');
        }
    });

    // Task Form Submit
    taskForm.addEventListener('submit', async (e) => {
        e.preventDefault();
        const tid = id('task-id').value;
        const title = id('task-title').value;
        const desc = id('task-desc').value;
        const status = document.querySelector('input[name="task-status"]:checked').value;

        if (tid) {
            await updateTask(tid, title, desc, status);
        } else {
            await createTask(title, desc, status);
        }
        taskModal.classList.remove('active');
    });
}

// Toast Notifications
function showToast(message, type = 'success') {
    const container = id('toast-container');
    const toast = document.createElement('div');
    toast.className = `toast toast-${type}`;

    const icon = type === 'success' ? 'ri-checkbox-circle-fill success' : 'ri-error-warning-fill error';
    toast.innerHTML = `<i class="${icon}"></i> <span>${message}</span>`;

    container.appendChild(toast);
    setTimeout(() => {
        toast.style.animation = 'fadeOutRight 0.3s forwards';
        setTimeout(() => toast.remove(), 300);
    }, 3000);
}

// Display switching
function showAuth() {
    authSection.classList.add('active');
    dashSection.classList.remove('active');
}

function showDashboard() {
    authSection.classList.remove('active');
    dashSection.classList.add('active');
    displayUsername.innerText = currentUsername;
    userAvatar.innerText = currentUsername.charAt(0).toUpperCase();
    if (!isPolling) {
        currentVersion = 0;
        pollTasks();
    }
}

// API Calls
async function apiCall(endpoint, method = 'GET', body = null) {
    const headers = { 'Content-Type': 'application/json' };
    if (authToken) headers['Authorization'] = `Bearer ${authToken}`;

    try {
        const res = await fetch(`${API_URL}${endpoint}`, {
            method,
            headers,
            body: body ? JSON.stringify(body) : null
        });
        const data = await res.json();

        if (!res.ok) {
            if (res.status === 401) {
                localStorage.clear();
                showAuth();
                throw new Error('Session expired');
            }
            throw new Error(data.error || 'Something went wrong');
        }
        return data;
    } catch (err) {
        showToast(err.message, 'error');
        throw err;
    }
}

async function handleLogin(e) {
    e.preventDefault();
    const username = id('login-username').value;
    const password = id('login-password').value;
    try {
        const res = await apiCall('/login', 'POST', { username, password });
        if (res.token) {
            authToken = res.token;
            currentUsername = username;
            localStorage.setItem('token', authToken);
            localStorage.setItem('username', currentUsername);
            showToast('Login successful!');
            showDashboard();
            loginForm.reset();
        }
    } catch (err) { }
}

async function handleRegister(e) {
    e.preventDefault();
    const username = id('register-username').value;
    const password = id('register-password').value;
    try {
        await apiCall('/register', 'POST', { username, password });
        showToast('Registration successful! Please login.');
        registerForm.reset();
        loginBtn.click();
    } catch (err) { }
}

async function pollTasks() {
    if (!authToken) { isPolling = false; return; }
    isPolling = true;
    try {
        const res = await apiCall('/tasks?version=' + currentVersion);
        if (res && res.version) {
            tasks = res.tasks || [];
            currentVersion = res.version;
            renderTasks();
        }
    } catch (err) {
        await new Promise(resolve => setTimeout(resolve, 3000));
    }
    if (authToken) {
        setTimeout(pollTasks, 100); // small delay to avoid recursion overflow/blocking
    } else {
        isPolling = false;
    }
}

async function fetchTasks() {
    // Left empty since pollTasks continuously fetches data dynamically now
}

async function createTask(title, description, status) {
    try {
        const newTask = await apiCall('/tasks', 'POST', { title, description, status });
        newTask.status = status; // override in case server ignored it on post (it's hardcoded to 'todo' on create in java backend, wait let's just refetch)
        showToast('Task created');
        await fetchTasks();
    } catch (err) { }
}

async function updateTask(id, title, description, status) {
    try {
        await apiCall('/tasks', 'PUT', { id, title, description, status });
        showToast('Task updated');
        await fetchTasks();
    } catch (err) { }
}

async function deleteTask(id) {
    try {
        await apiCall(`/tasks?id=${id}`, 'DELETE');
        showToast('Task deleted');
        await fetchTasks();
    } catch (err) { }
}

// Rendering
function renderTasks() {
    const searchTerm = searchInput.value.toLowerCase();

    let filteredTasks = tasks.filter(t => {
        const matchesFilter = currentFilter === 'all' || t.status === currentFilter;
        const matchesSearch = t.title.toLowerCase().includes(searchTerm) || t.description.toLowerCase().includes(searchTerm);
        return matchesFilter && matchesSearch;
    });

    tasksContainer.innerHTML = '';

    if (filteredTasks.length === 0) {
        tasksContainer.innerHTML = `
            <div style="grid-column: 1 / -1; text-align: center; color: var(--text-secondary); padding-top: 50px;">
                <i class="ri-inbox-line" style="font-size: 3rem; opacity: 0.5; margin-bottom: 10px; display: block;"></i>
                <p>No tasks found.</p>
            </div>`;
        return;
    }

    filteredTasks.forEach(t => {
        const card = document.createElement('div');
        card.className = 'task-card';

        let statusBadge = '';
        if (t.status === 'todo') statusBadge = '<span class="badge todo">To Do</span>';
        else if (t.status === 'in_progress') statusBadge = '<span class="badge in_progress">In Progress</span>';
        else if (t.status === 'done') statusBadge = '<span class="badge done">Done</span>';

        card.innerHTML = `
            <div class="task-header">
                <div class="task-title">${escapeHTML(t.title)}</div>
                <div class="task-actions">
                    <button class="edit-btn" title="Edit"><i class="ri-pencil-line"></i></button>
                    <button class="del-btn" title="Delete"><i class="ri-delete-bin-line"></i></button>
                </div>
            </div>
            <div class="task-desc">${escapeHTML(t.description || 'No description')}</div>
            <div class="task-footer">
                ${statusBadge}
                
                <div style="font-size: 0.8rem; color: var(--text-secondary);">
                    <i class="ri-time-line"></i> Task
                </div>
            </div>
        `;

        // Edit button
        card.querySelector('.edit-btn').addEventListener('click', () => {
            id('task-id').value = t.id;
            id('task-title').value = t.title;
            id('task-desc').value = t.description;
            id(`status-${t.status.replace('_', '-')}`).checked = true;
            id('modal-title').innerText = 'Edit Task';
            taskModal.classList.add('active');
        });

        // Delete button
        card.querySelector('.del-btn').addEventListener('click', () => {
            deleteModal.setAttribute('data-task-id', t.id);
            deleteModal.classList.add('active');
        });

        tasksContainer.appendChild(card);
    });
}

function escapeHTML(str) {
    if (!str) return '';
    return str.replace(/[&<>'"]/g,
        tag => ({
            '&': '&amp;',
            '<': '&lt;',
            '>': '&gt;',
            "'": '&#39;',
            '"': '&quot;'
        }[tag]));
}

// Start app
init();
