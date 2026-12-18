const password = document.getElementById('login-password');
const toggle = document.getElementById('login-password-toggle');

toggle.hidden = false;
toggle.addEventListener('click', () => {
    const showPassword = password.type === 'password';
    password.type = showPassword ? 'text' : 'password';
    toggle.firstElementChild.textContent = showPassword ? 'Hide' : 'Show';
});

if (window.location.protocol === 'https:') {
    document.getElementById('login-secure').hidden = false;
}

const help = document.getElementById('login-help');
const resetInfo = document.getElementById('reset-info');
resetInfo.hidden = true;
help.hidden = false;
help.addEventListener('click', () => {
    resetInfo.hidden = !resetInfo.hidden;
    help.setAttribute('aria-expanded', String(!resetInfo.hidden));
});

// This preference never stores a password, token or authenticated session.
const username = document.getElementById('login-username');
const remember = document.getElementById('login-remember');
const rememberInfo = document.getElementById('remember-info');
const preference = 'smartstock.login.username';
try {
    const saved = localStorage.getItem(preference);
    if (saved && !username.value) username.value = saved;
    remember.checked = Boolean(saved);
    rememberInfo.hidden = !remember.checked;
    remember.closest('label').hidden = false;
    remember.addEventListener('change', () => {
        rememberInfo.hidden = !remember.checked;
        if (!remember.checked) localStorage.removeItem(preference);
    });
    username.form.addEventListener('submit', () => {
        if (!remember.checked) return;
        try {
            localStorage.setItem(preference, username.value);
        } catch {
            // Storage can be unavailable in private browsing. Allow login to continue.
        }
    });
} catch {
    // Leave the optional preference hidden when browser storage is blocked.
}
