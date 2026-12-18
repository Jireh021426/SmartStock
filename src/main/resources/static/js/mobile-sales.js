(() => {
    const mobile = matchMedia('(max-width: 1099px)');
    const link = document.querySelector('#sales-report-link');
    const container = document.querySelector('.mobile-comparisons');

    // Keep the dashboard's period, breakdown tables and chart calculations together.
    async function loadComparisons() {
        if (!mobile.matches) return;
        mobile.removeEventListener('change', loadComparisons);
        try {
            const response = await fetch(link.href);
            if (!response.ok || response.redirected) return;
            const page = new DOMParser().parseFromString(await response.text(), 'text/html');
            const charts = page.querySelector('#sales-comparisons');
            const period = page.querySelector('.dashboard-period');
            if (!charts || !period) return;
            const caption = document.createElement('strong');
            caption.textContent = period.textContent;
            container.append(caption, charts);
            await import('./dashboard-charts-reference.js?v=1');
        } catch {
            // The authorized report link and any loaded tables remain available.
        }
    }
    mobile.addEventListener('change', loadComparisons);
    loadComparisons();
})();
