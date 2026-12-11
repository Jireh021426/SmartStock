(function () {
    "use strict";

    const form = document.getElementById("batchDeliveryForm");
    const lines = document.getElementById("batchLines");
    const add = document.getElementById("addDeliveryLine");
    const stockIn = form.elements.type.value === "STOCK_IN";
    const prototype = lines.rows[0].cloneNode(true);
    const lineCount = document.getElementById("deliveryLineCount");
    const totalWeight = document.getElementById("deliveryWeight");
    const totalCost = document.getElementById("deliveryCost");
    const pesos = new Intl.NumberFormat("en-PH", { style: "currency", currency: "PHP" });
    const kilos = new Intl.NumberFormat("en-PH");

    function formatCost(centavos) {
        return pesos.formatToParts(centavos / 100n)
            .map(part => part.type === "fraction" ? String(centavos % 100n).padStart(2, "0") : part.value)
            .join("");
    }

    function decimalUnits(input, digits) {
        // Match BigDecimal's scale limit, including submitted trailing zeroes.
        const [mantissa, exponent = "0"] = input.value.toLowerCase().split("e");
        const scale = (mantissa.split(".")[1]?.length || 0) - Number(exponent);
        input.setCustomValidity(scale > digits ? "Use up to " + digits + " decimal places." : "");
        return input.validity.valid ? BigInt(Math.round(input.valueAsNumber * 10 ** digits)) : 0n;
    }

    function updateTotals() {
        let grams = 0n;
        let centavos = 0n;
        let missingLossCost = false;
        for (const row of lines.rows) {
            const weight = decimalUnits(row.querySelector('[data-field="weightKg"]'), 3);
            grams += weight;
            if (stockIn) {
                const cost = decimalUnits(row.querySelector('[data-field="purchaseCostPerKg"]'), 2);
                // Round per line, as the server does for individual stock movements.
                const preview = row.querySelector('.batch-new-preview');
                if (preview) preview.textContent = row.querySelector('[data-field="newProductName"]').value ? 'New product · Selling price: ' + (cost > 0n ? formatCost(cost + 1000n) + '/kg' : 'enter cost') : '';
                const subtotal = (weight * cost + 500n) / 1000n;
                centavos += subtotal;
                row.querySelector(".lineSubtotal").value = formatCost(subtotal);
            } else if (weight > 0n) {
                const product = row.querySelector('[data-field="productId"]');
                const cost = Number(product.selectedOptions[0]?.dataset.lossCost);
                if (Number.isFinite(cost) && cost > 0) {
                    centavos += (weight * BigInt(Math.round(cost * 100)) + 500n) / 1000n;
                } else {
                    missingLossCost = true;
                }
            }
        }
        lineCount.textContent = lines.rows.length;
        const fraction = String(grams % 1000n).padStart(3, "0").replace(/0+$/, "");
        totalWeight.textContent = kilos.format(grams / 1000n) + (fraction ? "." + fraction : "") + " kg";
        totalCost.textContent = missingLossCost ? "\u2014" : formatCost(centavos);
    }

    function indexRows() {
        const count = lines.rows.length;
        Array.from(lines.rows).forEach((row, index) => {
            row.querySelectorAll("[data-field]").forEach(field => {
                field.name = "lines[" + index + "]." + field.dataset.field;
                field.id = "deliveryLine" + index + "-" + field.dataset.field;
            });
            const cost = row.querySelector('[data-field="purchaseCostPerKg"]');
            if (cost) {
                const source = row.querySelector(".batch-cost-source");
                source.id = cost.id + "-source";
                cost.setAttribute("aria-describedby", source.id);
            }
            const remove = row.querySelector(".remove-delivery-line");
            remove.disabled = count === 1;
            remove.setAttribute("aria-label", "Remove product line " + (index + 1));
        });
        add.disabled = count >= 256;
    }

    add.addEventListener("click", () => {
        const row = prototype.cloneNode(true);
        row.querySelectorAll("[data-field]").forEach(field => {
            field.value = "";
            field.removeAttribute("value");
        });
        row.querySelectorAll(".batch-error").forEach(error => error.remove());
        lines.appendChild(row);
        indexRows();
        setupRow(row);
        updateTotals();
        row.querySelector('[role="combobox"]').focus();
    });

    lines.addEventListener("click", event => {
        const remove = event.target.closest(".remove-delivery-line");
        if (!remove || lines.rows.length === 1) return;
        const row = remove.closest("tr");
        const next = row.nextElementSibling || row.previousElementSibling;
        costStates.get(row)?.request?.abort();
        row.remove();
        indexRows();
        updateTotals();
        next.querySelector('[role="combobox"]').focus();
    });

    const supplier = document.getElementById("supplierId");
    const businessDate = document.getElementById("businessDate");
    const location = document.getElementById("locationId");
    const costStates = new WeakMap();
    let stock = null;
    let stockRequest;
    let active = null;
    let matches = [];
    let highlighted = -1;

    const popup = document.createElement("div");
    popup.id = "batchProductOptions";
    popup.className = "batch-product-options";
    popup.setAttribute("role", "listbox");
    popup.setAttribute("aria-label", "Products");
    popup.hidden = true;
    document.body.appendChild(popup);
    popup.addEventListener("mousedown", event => event.preventDefault());

    function lookupUrl(base, params) {
        const url = new URL(base, document.baseURI);
        url.search = new URLSearchParams(params);
        return url;
    }

    async function refreshStock() {
        stockRequest?.abort();
        stock = null;
        if (active) showOptions(false);
        if (!location.value) return;
        const request = new AbortController();
        stockRequest = request;
        try {
            const response = await fetch(lookupUrl(form.dataset.stockUrl, {locationId: location.value}), {signal: request.signal});
            if (response.ok) {
                const balances = await response.json();
                if (request.signal.aborted) return;
                stock = balances;
                if (active) showOptions(false);
            }
        } catch {
            // Product search remains available if the stock lookup is unavailable.
        }
    }

    async function suggestCost(row) {
        if (!stockIn) return;
        const state = costStates.get(row);
        state.request?.abort();
        const request = new AbortController();
        state.request = request;
        if (!state.manual) state.field.value = "";
        state.source.textContent = state.manual ? "Manual cost" : "";
        state.suggestion = "";
        updateTotals();
        const productId = row.querySelector('[data-field="productId"]').value;
        if (!productId || !businessDate.value) return;
        const params = {productId, businessDate: businessDate.value};
        if (supplier.value) params.supplierId = supplier.value;
        try {
            const response = await fetch(lookupUrl(form.dataset.costUrl, params), {signal: request.signal});
            if (response.status === 204) {
                if (!request.signal.aborted && !state.manual) state.source.textContent = "No purchase history";
                return;
            }
            if (!response.ok) throw new Error("Purchase history request failed");
            const cost = await response.json();
            if (request.signal.aborted || !row.isConnected) return;
            if (!state.manual) state.field.value = cost.costPerKg;
            const source = cost.supplier || "Supplier unavailable";
            const label = cost.fallback ? " (fallback)" : "";
            state.suggestion = "Suggested " + pesos.format(cost.costPerKg) + " | " + source + label + " | " + cost.businessDate;
            state.source.textContent = state.manual ? "Manual cost | " + state.suggestion : state.suggestion;
            updateTotals();
        } catch {
            if (!request.signal.aborted && !state.manual) state.source.textContent = "Purchase history unavailable";
        }
    }

    function positionOptions() {
        if (!active) return;
        const rect = active.input.getBoundingClientRect();
        if (rect.bottom < 0 || rect.top > innerHeight || !rect.width) {
            closeOptions();
            return;
        }
        const width = Math.min(Math.max(255, rect.width), document.documentElement.clientWidth - 16);
        const below = innerHeight - rect.bottom - 8;
        const above = rect.top - 8;
        const useAbove = below < 190 && above > below;
        popup.style.width = width + "px";
        popup.style.left = Math.max(8, Math.min(rect.left, document.documentElement.clientWidth - width - 8)) + "px";
        popup.style.maxHeight = Math.min(290, Math.max(36, useAbove ? above : below)) + "px";
        popup.style.top = (useAbove ? Math.max(8, rect.top - popup.offsetHeight - 4) : rect.bottom + 4) + "px";
    }

    function showOptions(reset) {
        if (!active) return;
        const search = active.search.trim().toLowerCase().split(/\s+/);
        matches = Array.from(active.select.options).filter(option => option.value &&
            search.every(term => (option.text + " " + (option.dataset.sku || "")).toLowerCase().includes(term)));
        if (reset || highlighted >= matches.length) highlighted = -1;
        popup.replaceChildren();
        for (const [index, option] of matches.entries()) {
            const item = document.createElement("div");
            item.id = "batchProductOption" + index;
            item.className = "batch-product-option";
            item.setAttribute("role", "option");
            item.setAttribute("aria-selected", String(highlighted === index));
            const name = document.createElement("strong");
            name.textContent = option.text;
            const details = document.createElement("small");
            details.textContent = option.dataset.sku || "";
            if (stock !== null) details.textContent += " | " + (stock[option.value] ?? 0) + " kg available";
            item.append(name, details);
            item.addEventListener("click", () => choose(option));
            popup.appendChild(item);
        }
        if (!matches.length) {
            const empty = document.createElement("div");
            empty.className = "batch-product-option";
            empty.textContent = stockIn ? "Type the new product name, then press Tab to continue" : "No matching products";
            popup.appendChild(empty);
        }
        popup.hidden = false;
        active.input.setAttribute("aria-expanded", "true");
        if (highlighted < 0) active.input.removeAttribute("aria-activedescendant");
        if (reset) popup.scrollTop = 0;
        positionOptions();
    }

    function closeOptions() {
        if (!active) return;
        active.input.setAttribute("aria-expanded", "false");
        active.input.removeAttribute("aria-activedescendant");
        popup.hidden = true;
        active = null;
    }

    function choose(option) {
        const {input, select} = active;
        const changed = select.value !== option.value;
        select.value = option.value;
        const newName = select.closest("tr").querySelector('[data-field="newProductName"]');
        if (newName) newName.value = "";
        input.value = option.text;
        input.setCustomValidity("");
        closeOptions();
        if (changed) {
            suggestCost(select.closest("tr"));
            updateTotals();
        }
    }

    function setupRow(row) {
        const select = row.querySelector('[data-field="productId"]');
        const input = document.createElement("input");
        input.type = "text";
        input.required = true;
        input.placeholder = stockIn ? "Search or type new product..." : "Search product or SKU";
        input.autocomplete = "off";
        input.setAttribute("role", "combobox");
        input.setAttribute("aria-autocomplete", "list");
        input.setAttribute("aria-controls", popup.id);
        input.setAttribute("aria-expanded", "false");
        select.required = false;
        select.hidden = true;
        select.before(input);
        const newName = row.querySelector('[data-field="newProductName"]');
        const committedName = () => select.value ? select.selectedOptions[0].text : (newName?.value || "");
        const commitTyped = () => {
            if (!stockIn) return;
            const typed = input.value.trim();
            const exact = Array.from(select.options).filter(o => o.value && (o.text.toLowerCase() === typed.toLowerCase() || (o.dataset.sku || '').toLowerCase() === typed.toLowerCase()));
            if (exact.length === 1) { active = state; choose(exact[0]); return; }
            if (exact.length > 1) { input.setCustomValidity('Select the correct existing product'); return; }
            const changed = !!select.value;
            select.value = '';
            newName.value = typed;
            input.setCustomValidity(typed.length > 255 ? 'Use at most 255 characters' : '');
            if (changed) suggestCost(row);
            updateTotals();
        };
        input.value = committedName();
        const state = {input, select, search: ""};
        const open = () => {
            if (active === state) return;
            closeOptions();
            active = state;
            state.search = "";
            showOptions(true);
        };
        input.addEventListener("focus", () => { input.select(); open(); });
        input.addEventListener("click", open);
        input.addEventListener("input", () => {
            active = state;
            state.search = input.value;
            input.setCustomValidity(!stockIn && input.value ? "Select a product from the results." : "");
            if (stockIn) commitTyped();
            if (active === state) showOptions(true);
        });
        const restore = () => {
            input.value = committedName();
            input.setCustomValidity("");
            if (active === state) closeOptions();
        };
        input.addEventListener("blur", () => { if (stockIn) { commitTyped(); if (active === state) closeOptions(); } else restore(); });
        input.addEventListener("keydown", event => {
            if (event.key === "Escape") {
                if (active === state) event.preventDefault();
                restore();
            } else if (event.key === "Enter" && active === state) {
                event.preventDefault();
                if (matches[highlighted] || (!stockIn && matches.length === 1)) choose(matches[highlighted] || matches[0]);
                else if (stockIn) { commitTyped(); closeOptions(); }
            } else if (event.key === "Tab" && active === state && matches[highlighted]) {
                choose(matches[highlighted]);
            } else if (event.key === "ArrowDown" || event.key === "ArrowUp") {
                event.preventDefault();
                open();
                if (matches.length === 0) return;
                if (highlighted >= 0) popup.children[highlighted].setAttribute("aria-selected", "false");
                highlighted = event.key === "ArrowDown"
                    ? Math.min(highlighted + 1, matches.length - 1)
                    : highlighted <= 0 ? matches.length - 1 : highlighted - 1;
                const option = popup.children[highlighted];
                option.setAttribute("aria-selected", "true");
                input.setAttribute("aria-activedescendant", option.id);
                option.scrollIntoView({block: "nearest"});
            }
        });
        if (stockIn) {
            const field = row.querySelector('[data-field="purchaseCostPerKg"]');
            const state = {field, source: row.querySelector(".batch-cost-source"), manual: !!field.value};
            costStates.set(row, state);
            field.addEventListener("input", () => {
                state.manual = true;
                state.source.textContent = state.suggestion ? "Manual cost | " + state.suggestion : "Manual cost";
            });
            suggestCost(row);
        }
    }

    form.addEventListener("input", updateTotals);
    form.addEventListener("change", updateTotals);
    location.addEventListener("change", refreshStock);
    [supplier, businessDate].filter(Boolean).forEach(field => field.addEventListener("change", () => {
        Array.from(lines.rows).forEach(suggestCost);
    }));
    window.addEventListener("resize", positionOptions);
    window.addEventListener("scroll", event => {
        if (event.target !== popup) positionOptions();
    }, true);
    indexRows();
    Array.from(lines.rows).forEach(setupRow);
    refreshStock();
    updateTotals();
})();
