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
        updateTotals();
        row.querySelector("select").focus();
    });

    lines.addEventListener("click", event => {
        const remove = event.target.closest(".remove-delivery-line");
        if (!remove || lines.rows.length === 1) return;
        const row = remove.closest("tr");
        const next = row.nextElementSibling || row.previousElementSibling;
        row.remove();
        indexRows();
        updateTotals();
        next.querySelector("select").focus();
    });

    form.addEventListener("input", updateTotals);
    form.addEventListener("change", updateTotals);
    indexRows();
    updateTotals();
})();
