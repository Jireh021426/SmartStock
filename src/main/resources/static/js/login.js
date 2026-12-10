const password = document.getElementById('login-password');
const toggle = document.getElementById('login-password-toggle');

toggle.hidden = false;
toggle.addEventListener('click', () => {
    const showPassword = password.type === 'password';
    password.type = showPassword ? 'text' : 'password';
    toggle.firstElementChild.textContent = showPassword ? 'Hide' : 'Show';
});
