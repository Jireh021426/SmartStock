(() => {
    const form = document.querySelector("main[data-operations] form[data-restore-on-error]");
    if (!form) return;

    // Both controllers redirect on failure. Carry editable fields across that one redirect only.
    const key = "smartstock:pending:" + form.action;
    const fields = [...form.querySelectorAll("select[name], input[name]:not([type=hidden])")];
    try {
        const pending = sessionStorage.getItem(key);
        sessionStorage.removeItem(key);
        if (pending && form.closest("main").querySelector('[role="alert"]')) {
            const { time, values } = JSON.parse(pending);
            if (Date.now() - time < 120000) {
                for (const field of fields) {
                    const value = values[field.name];
                    if (typeof value !== "string") continue;
                    if (field.options && ![...field.options].some(option => option.value === value)) continue;
                    field.value = value;
                    field.dispatchEvent(new Event("change", { bubbles: true }));
                }
            }
        }
    } catch { /* Storage may be disabled. Keep the server-rendered defaults. */ }

    // The shared navigation's submit lock handles repeat clicks.
    form.addEventListener("submit", event => {
        if (event.defaultPrevented) return;
        const values = Object.fromEntries(fields.map(field => [field.name, field.value]));
        try {
            sessionStorage.setItem(key, JSON.stringify({ time: Date.now(), values }));
        } catch { /* A storage restriction must never block submission. */ }
    });
})();
