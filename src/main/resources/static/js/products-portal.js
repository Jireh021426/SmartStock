(() => {
    const desktop = matchMedia('(min-width: 1100px)');
    const sidebar = document.querySelector('.ss-sidebar');
    sidebar.append(document.querySelector('#inventory-unit'));

    const link = document.querySelector('#add-product');
    const dialog = document.querySelector('#product-dialog');
    if (!link || !dialog) return;

    const body = dialog.querySelector('.product-dialog-body');
    dialog.querySelector('[data-dismiss]').addEventListener('click', () => dialog.close());
    dialog.addEventListener('close', () => body.replaceChildren());

    // Load the server's form, including its current field constraints and CSRF token.
    // Normal form submission retains the full-page validation and redirect workflow.
    link.addEventListener('click', async event => {
        if (!desktop.matches || event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) return;
        event.preventDefault();
        if (link.hasAttribute('aria-busy')) return;
        link.setAttribute('aria-busy', 'true');
        try {
            const response = await fetch(link.href, {cache: 'no-store'});
            if (!response.ok || response.redirected) throw new Error('Form unavailable');
            const page = new DOMParser().parseFromString(await response.text(), 'text/html');
            const form = page.querySelector('form.product-entry-form');
            if (!form || !form.querySelector('[name="_csrf"]')) throw new Error('Incomplete product form');
            const actions = document.createElement('div');
            actions.className = 'catalog-form-actions';
            const cancel = document.createElement('button');
            cancel.type = 'button';
            cancel.textContent = 'Cancel';
            cancel.addEventListener('click', () => dialog.close());
            actions.append(cancel, form.querySelector('[type="submit"]'));
            form.append(actions);
            body.replaceChildren(form);
            dialog.showModal();
            form.querySelector('#sku').focus();
        } catch {
            window.location.assign(link.href);
        } finally {
            link.removeAttribute('aria-busy');
        }
    });
})();
