(() => {
 const rows = document.getElementById('batch-audit-rows');
 const template = document.getElementById('batch-audit-row');
 if (!rows || !template) return;
 function add() {
   if (rows.children.length >= 200) return;
   const row = template.content.firstElementChild.cloneNode(true);
   row.querySelector('.batch-remove').addEventListener('click', () => { if (rows.children.length > 1) row.remove(); });
   rows.append(row);
 }
 document.getElementById('batch-audit-add').addEventListener('click', add);
 add();
})();
