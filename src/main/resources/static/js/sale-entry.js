(function () {
    "use strict";

    const form = document.getElementById("saleEntryForm");
    const location = document.getElementById("locationId");
    const cashier = document.getElementById("cashierId");
    const product = document.getElementById("productId");
    const weight = document.getElementById("weightKg");
    const weightError = document.getElementById("saleWeightError");
    const customer = document.getElementById("customerId");
    const customerSection = document.getElementById("customerSection");
    const qrButton = document.getElementById("saleGcashQr");
    const save = document.getElementById("saveSale");
    const paymentLabels = { CASH: "Cash", GCASH: "GCash", CREDIT: "Utang" };
    const pesos = new Intl.NumberFormat("en-PH", { style: "currency", currency: "PHP" });
    const kilograms = new Intl.NumberFormat("en-PH", { maximumFractionDigits: 3 });
    const empty = "\u2014";

    const summaryProduct = document.getElementById("summaryProduct");
    const summaryPrice = document.getElementById("summaryPrice");
    const summaryWeight = document.getElementById("summaryWeight");
    const summaryPayment = document.getElementById("summaryPayment");
    const summaryTotal = document.getElementById("summaryTotal");
    const summaryLabel = document.getElementById("summaryTotalLabel");
    const summaryCollected = document.getElementById("summaryCollected");

    function previewTotal(price, kg) {
        // Whole centavos and grams keep the preview's half-up rounding aligned with the receipt.
        const centavosPerKg = BigInt(Math.round(price * 100));
        const grams = BigInt(Math.round(kg * 1000));
        const totalCentavos = (centavosPerKg * grams + 500n) / 1000n;
        return pesos.formatToParts(totalCentavos / 100n).map(part =>
            part.type === "fraction"
                ? String(totalCentavos % 100n).padStart(2, "0")
                : part.value
        ).join("");
    }

    function update() {
        const payment = form.elements.paymentMethod.value;
        const credit = payment === "CREDIT";
        customerSection.hidden = !credit;
        customer.disabled = !credit;
        customer.required = credit;
        qrButton.hidden = payment !== "GCASH";

        if (cashier) {
            const assignedStall = cashier.selectedOptions[0]?.dataset.locationId;
            const mismatch = assignedStall && location.value && assignedStall !== location.value;
            document.getElementById("saleStallError").hidden = !mismatch;
            location.setCustomValidity(mismatch ? "Select the stall assigned to this cashier." : "");
        }

        const option = product.selectedOptions[0];
        const price = Number(option?.dataset.price);
        const kg = weight.valueAsNumber;
        const [mantissa, exponent = "0"] = weight.value.toLowerCase().split("e");
        const decimalPlaces = (mantissa.split(".")[1]?.length || 0) - Number(exponent);
        weight.setCustomValidity(decimalPlaces > 3 ? weightError.textContent : "");
        const validWeight = weight.validity.valid && Number.isFinite(kg);
        weightError.hidden = validWeight || (weight.value === "" && !weight.validity.badInput);
        const validPrice = Number.isFinite(price);

        summaryProduct.textContent = option?.dataset.productName || empty;
        summaryPrice.textContent = validPrice ? pesos.format(price) : empty;
        summaryWeight.textContent = validWeight ? kilograms.format(kg) + " kg" : empty;
        summaryPayment.textContent = paymentLabels[payment] || empty;
        summaryLabel.textContent = credit ? "Amount on credit" : "Total to collect";
        const total = validWeight && validPrice ? previewTotal(price, kg) : empty;
        if (summaryTotal.textContent !== total) {
            summaryTotal.textContent = total;
        }
        summaryCollected.hidden = !credit;
        save.disabled = !location.value || !form.checkValidity();
    }

    form.querySelectorAll("[data-weight]").forEach(button => {
        button.addEventListener("click", () => {
            const increment = Number(button.dataset.weight);
            const currentGrams = Math.round((Number.isFinite(weight.valueAsNumber) ? weight.valueAsNumber : 0) * 1000);
            weight.value = increment ? ((Math.max(0, currentGrams) + increment * 1000) / 1000).toFixed(3) : "";
            weight.focus();
            update();
        });
    });

    cashier?.addEventListener("change", () => {
        location.value = cashier.selectedOptions[0]?.dataset.locationId || "";
    });
    form.addEventListener("input", update);
    form.addEventListener("change", update);
    window.addEventListener("pageshow", update);
    update();
})();
