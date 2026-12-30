(function () {
    'use strict';

    var row = document.getElementById('direction-row');
    if (!row) {
        return;
    }
    document.querySelectorAll('input[name="type"]').forEach(function (radio) {
        radio.addEventListener('change', function () {
            row.classList.toggle('hidden', radio.value !== 'CORRECTION' || !radio.checked);
        });
        if (radio.checked) {
            row.classList.toggle('hidden', radio.value !== 'CORRECTION');
        }
    });

    // A double click sends the form once. The server also checks this, for a lost or repeated request.
    var form = row.closest('form');
    var sent = false;
    form.addEventListener('submit', function (e) {
        if (sent) {
            e.preventDefault();
        }
        sent = true;
    });
    window.addEventListener('pageshow', function () {
        sent = false;
    });
})();
