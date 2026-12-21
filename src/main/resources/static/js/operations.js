(() => {
    const page = document.querySelector("main[data-operations]");
    if (!page) return;

    // Use the shared search for long mobile lists. Desktop grids always include a search slot.
    const desktop = matchMedia("(min-width: 1100px)");
    function setupSearch() {
        if (!desktop.matches) return;
        for (const select of page.querySelectorAll('select[data-option-search="products"]')) {
            const label = select.closest("label");
            if (!label || select.dataset.searchReady) continue;
            select.dataset.searchReady = "true";
            const search = document.createElement("input");
            search.type = "search";
            search.placeholder = "Search products";
            search.setAttribute("aria-label", search.placeholder);
            const wrapper = document.createElement("label");
            wrapper.className = "ops-search";
            if (!page.classList.contains("sale-entry-page")) wrapper.append(search.placeholder);
            wrapper.append(search);
            label.before(wrapper);
            const options = Array.from(select.options).filter(option => option.value && !option.hidden);
            function filter() {
                const term = search.value.trim().toLocaleLowerCase();
                for (const option of options) {
                    option.hidden = !option.selected && !option.text.toLocaleLowerCase().includes(term);
                }
            }
            search.addEventListener("input", filter);
            select.addEventListener("change", filter);
            search.addEventListener("keydown", event => {
                if (event.key === "Enter") {
                    event.preventDefault();
                    select.focus();
                }
            });
        }
    }
    setupSearch();
    desktop.addEventListener("change", setupSearch);

    // Never store CSRF tokens or replace server-owned IDs. Review notes belong to one closing.
    const forms = page.querySelectorAll("form[data-restore-on-error]");
    if (!forms.length) return;
    const key = "smartstock:pending:" + location.pathname;
    let draft;
    try {
        const pending = sessionStorage.getItem(key);
        sessionStorage.removeItem(key);
        if (pending && page.querySelector('[role="alert"]')) draft = JSON.parse(pending);
    } catch { /* Keep server defaults if storage is unavailable. */ }

    for (const form of forms) {
        const record = form.elements.namedItem("id")?.value || "";
        const fields = form.querySelectorAll("select[name], textarea[name], input[name]:not([type=hidden],[type=checkbox])");
        if (draft?.action === form.action && draft.record === record && Date.now() - draft.time < 120000) {
            for (const field of fields) {
                const value = draft.values[field.name];
                if (typeof value !== "string") continue;
                if (field.options && ![...field.options].some(option => option.value === value)) continue;
                field.value = value;
                field.dispatchEvent(new Event("change", { bubbles: true }));
            }
        }
        // Navigation's shared POST lock protects the submitter and its decision value.
        form.addEventListener("submit", event => {
            if (event.defaultPrevented) return;
            const values = Object.fromEntries(Array.from(fields, field => [field.name, field.value]));
            try {
                sessionStorage.setItem(key, JSON.stringify({ action: form.action, record, time: Date.now(), values }));
            } catch { /* Storage restrictions must never block submission. */ }
        });
    }
})();
