/*
 * The register. Everything that changes the cart waits in one queue and is sent in order, one request at a time,
 * so no scan, tap or typed amount is lost on a slow network. The answer is the whole cart panel. It is shown part by
 * part, because a field that is being typed in must not be replaced.
 */
(function () {
    'use strict';

    var panel = document.getElementById('cart-panel');
    var results = document.getElementById('results-area');
    var scanInput = document.getElementById('scan-input');
    if (!panel || !results || !scanInput) {
        return;
    }

    var TYPING_PAUSE = 300;
    var queue = [];          // jobs that are not sent yet
    var current = null;      // the job that is being sent
    var answer = null;       // how the server answered it
    var leaving = false;     // the server sent the browser to another page
    var newParts = {};       // parts of the newest cart that are not shown yet, by id
    var pointerDown = false;

    /* ---------- The queue ---------- */
    function send(job) {
        queue.push(job);
        next();
    }

    function next() {
        if (current || leaving || queue.length === 0) {
            return;
        }
        current = queue.shift();
        answer = null;
        htmx.ajax('POST', current.url, {
            source: panel,
            target: current.scan ? results : panel,
            swap: 'innerHTML',
            values: current.values || {}
        }).then(finish, finish);
    }

    function finish() {
        var job = current;
        current = null;
        if (!leaving) {
            if (!answer || !answer.status) {
                window.showToast('No answer from the server. Check the cart before you go on.', 'error');
            }
            if (job.scan && !(answer && answer.ok)) {
                window.showToast('"' + job.scan + '" may be missing in the cart.', 'error');
            }
            if (job.whenDone) {
                job.whenDone();
            }
        }
        next();
        showParts();
    }

    panel.addEventListener('htmx:afterRequest', function (e) {
        if (e.detail.elt === panel) {
            var xhr = e.detail.xhr;
            answer = {status: xhr.status, ok: e.detail.successful};
            leaving = leaving || !!xhr.getResponseHeader('HX-Redirect');
        }
    });

    /* ---------- Showing the answer ---------- */
    panel.addEventListener('htmx:beforeSwap', function (e) {
        if (e.detail.target !== panel || !e.detail.shouldSwap) {
            return;
        }
        e.detail.shouldSwap = false;
        if (e.detail.xhr.getResponseHeader('HX-Reswap') !== 'none') {
            var template = document.createElement('template');
            template.innerHTML = e.detail.serverResponse;
            keepParts(template.content);
        }
    });

    // A scan answers with the product list and the cart.
    document.body.addEventListener('htmx:oobBeforeSwap', function (e) {
        if (e.detail.target === panel) {
            e.detail.shouldSwap = false;
            keepParts(e.detail.fragment);
        }
    });

    function keepParts(cart) {
        cart.querySelectorAll('[data-cart-part]').forEach(function (part) {
            newParts[part.id] = part;
        });
        showParts();
    }

    function showParts() {
        if (pointerDown) {
            return; // replacing a button between press and release would lose the click
        }
        Object.keys(newParts).forEach(function (id) {
            var shown = document.getElementById(id);
            var isList = shown.getAttribute('data-cart-part') === 'list';
            // The amounts wait until everything is sent, or an older answer would flash up in between.
            if (isInUse(shown) || (!isList && (current || queue.length > 0))) {
                return;
            }
            var part = newParts[id];
            delete newParts[id];
            var scrolled = shown.scrollTop;
            shown.replaceWith(part);
            part.scrollTop = scrolled;
        });
    }

    function isInUse(part) {
        var el = document.activeElement;
        if (!el || !part.contains(el) || !el.matches('input, select')) {
            return false;
        }
        return el.name !== 'qty' || el.value !== el.defaultValue;
    }

    document.addEventListener('pointerdown', function () {
        pointerDown = true;
    }, true);
    ['pointerup', 'pointercancel'].forEach(function (type) {
        document.addEventListener(type, function () {
            setTimeout(function () { // the click comes right after the release
                pointerDown = false;
                showParts();
            }, 50);
        }, true);
    });
    panel.addEventListener('focusout', function () {
        setTimeout(showParts, 0);
    });

    /* ---------- Buttons: Add, plus, minus, remove, cash or card, complete ---------- */
    document.addEventListener('click', function (e) {
        var button = e.target.closest('button');
        if (!button || button.disabled) {
            return;
        }
        if (button.hasAttribute('data-checkout')) {
            completeSale(button);
        } else if (button.hasAttribute('data-post')) {
            send({url: button.getAttribute('data-post')});
        }
    });

    function completeSale(button) {
        var spinner = document.createElement('span');
        spinner.className = 'spinner';
        button.disabled = true;
        button.prepend(spinner);
        send({
            url: button.getAttribute('data-checkout'),
            // Read at the click: the server refuses the sale when this is not the total any more.
            values: {
                checkoutKey: document.getElementById('checkoutKey').value,
                expectedTotal: document.getElementById('expectedTotal').value
            },
            whenDone: function () {
                button.disabled = false;
                spinner.remove();
            }
        });
    }

    /* ---------- Fields: quantity, discount, cash ---------- */
    var typing = new WeakMap();
    var sent = new WeakMap();

    function sendField(field) {
        clearTimeout(typing.get(field));
        if (sent.get(field) === field.value) {
            return;
        }
        sent.set(field, field.value);
        var values = {};
        values[field.name] = field.value;
        if (field.name === 'discountValue') {
            values.discountType = panel.querySelector('[name="discountType"]').value;
        }
        if (field.name === 'qty') {
            field.defaultValue = field.value;
        }
        send({url: field.getAttribute('data-post'), values: values});
    }

    panel.addEventListener('input', function (e) {
        if (e.target.hasAttribute('data-while-typing')) {
            clearTimeout(typing.get(e.target));
            typing.set(e.target, setTimeout(sendField, TYPING_PAUSE, e.target));
        }
    });
    panel.addEventListener('change', function (e) {
        if (e.target.hasAttribute('data-post')) {
            sendField(e.target);
            if (e.target.matches('select')) {
                e.target.blur(); // the answer switches the value field next to it on or off
            }
        }
    });

    /* ---------- Scan box ---------- */
    document.getElementById('scan-form').addEventListener('submit', function (e) {
        e.preventDefault();
    });

    scanInput.addEventListener('keydown', function (e) {
        if (e.key !== 'Enter') {
            return;
        }
        e.preventDefault();
        var term = scanInput.value.trim();
        scanInput.value = ''; // at once: the next barcode may already be coming
        if (term) {
            htmx.trigger(scanInput, 'htmx:abort');
            send({url: scanInput.form.getAttribute('action'), values: {q: term}, scan: term, whenDone: function () {
                afterScan(term);
            }});
        }
    });

    function scanWaiting() {
        return (current && current.scan) || queue.some(function (job) {
            return job.scan;
        });
    }

    function afterScan(term) {
        if (scanWaiting()) {
            return;
        }
        if (scanInput.value) {
            htmx.trigger(scanInput, 'search'); // typed while the scan was on its way
        } else if (results.querySelector('[data-searched]')) {
            scanInput.value = term; // not a barcode or SKU: keep the text with its results
            if (document.activeElement === scanInput) {
                scanInput.select(); // the next scan replaces it
            }
        }
    }

    // The search while typing waits for the scan: both fill the same product list.
    scanInput.addEventListener('htmx:beforeRequest', function (e) {
        if (scanWaiting()) {
            e.preventDefault();
        }
    });

    // A scanner types like a keyboard. After a tap on a button its digits must still reach the scan box.
    document.addEventListener('keydown', function (e) {
        var el = document.activeElement;
        if (e.key.length === 1 && e.key !== ' ' && !e.ctrlKey && !e.metaKey && !e.altKey
                && !el.matches('input, select, textarea') && !document.querySelector('dialog[open]')) {
            scanInput.focus();
        }
    });
})();
