(() => {
 const rows = document.getElementById('batch-audit-rows');
 const template = document.getElementById('batch-audit-row');
 if (!rows || !template) return;
 const addButton = document.getElementById('batch-audit-add');
 function update() {
   const count = rows.children.length;
   const complete = Array.from(rows.children).filter(row =>
     row.querySelector('select').value && row.querySelector('input[name="countedKg"]').validity.valid
   ).length;
   const progress = document.getElementById('batch-audit-progress');
   const message = complete + ' of ' + count + ' entered';
   if (progress.textContent !== message) progress.textContent = message;
   addButton.disabled = count >= 200;
   rows.querySelectorAll('.batch-remove').forEach(button => { button.disabled = count === 1; });
 }
 function add(focus) {
   if (rows.children.length >= 200) return;
   const row = template.content.firstElementChild.cloneNode(true);
   row.querySelector('.batch-remove').addEventListener('click', () => {
     if (rows.children.length === 1) return;
     const next = row.nextElementSibling || row.previousElementSibling;
     row.remove();
     update();
     next.querySelector('select').focus();
   });
   rows.append(row);
   row.dispatchEvent(new Event('smartstock:fields-added', { bubbles: true }));
   update();
   if (focus) row.querySelector('input[type="search"], select').focus();
 }
 addButton.addEventListener('click', () => add(true));
 rows.addEventListener('input', update);
 rows.addEventListener('change', update);
 add(false);
})();
